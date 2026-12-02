#!/usr/bin/env python3
"""A tiny fake Claude API for local dev, so no test spends real tokens.

v2: the tablet never calls Claude. Our Worker does (server/src/worker/ai/), and in local dev it calls
this mock instead of the real API (ANTHROPIC_BASE_URL). The Worker sends image blocks with
source.type = "url" (a signed URL to R2). The mock only counts image blocks; it never downloads the
URL and never needs base64 data, so any source type works.

It answers every POST /v1/messages with one Message: a thinking block, then a text block with JSON.
The JSON shape follows the schema in the request (output_config.format.schema.properties):

- "sourceText" in the schema (EXTRACT_LESSON, "Thêm bài"):
    - Exactly 4 images -> imageQuality UNREADABLE, no text, no items (to test the "Ảnh chưa rõ" path).
    - Exactly 3 images -> the English lesson ENGLISH_LESSON_RESULT (TIENG_ANH, 8 items with the
      {en:} / {nghe:} / {chon:} markup and a * answer, CONTRACT.md §19).
    - Any other number of images -> the small lesson LESSON_RESULT below: CLEAR, 3 items. Every
      sourceQuote is copied from sourceText, so the server's grounding check keeps all 3 items.
- "question" and "criteria" in the schema, no "sourceText" (SIMILAR_ITEM, "Tạo câu tương tự" on the web):
  one new item, different from the item (<cau_hoi>) and from every line of <cau_hoi_da_co>.
    - Subject Toán ("- Môn: Toán") and the question has "a op b" (+, -, x, ×, *, :): the same question with
      new numbers, and the answer computed (for example "27 + 18 = ?" -> "29 + 19 = ?", answer "48").
    - Anything else: the first item of SIMILAR_ITEMS that is not taken (answers come from LESSON_TEXT).
    - All taken: a reworded question with the same answer.
- "variants" in the schema (REVIEW_VARIANTS, made by the Worker cron, CONTRACT.md §18): the count comes from
  the first line of the prompt ("Nhiệm vụ: soạn <n> câu"). Each variant differs from <cau_hoi>, from
  every line of <cau_hoi_da_co> and from the other new ones.
    - Subject Toán and the question has "a op b": new numbers (like SIMILAR_ITEM), "expression" = "a op b"
      and the answer = the computed number, so the Worker's code check makes them READY.
    - Anything else: reworded questions ("Em hãy nói lại...", then the SIMILAR_ITEMS), "expression" = "".
      The Worker makes them PENDING (the parent approves them on the web).
- "verdict" but no "hints" in the schema (GRADE_REVIEW, review session; also the similar prompt
  grade_review_similar_v1): a fixed rule on the child's answer (the text inside <cau_tra_loi_cua_em>
  in the prompt). Checked in this order:
    1. The answer contains "nguy hiểm" -> CANNOT_GRADE, reason "AN TOÀN: ..." (the app asks the parent for help).
    2. The answer contains "không chấm" -> CANNOT_GRADE, normal reason (no help request).
    3. The answer contains a keyword of the expected answer -> CORRECT.
       Words are compared without Vietnamese marks, so ASCII typing works: "giua san truong" = "giữa sân trường".
       Keyword = a word of the expected answer (<dap_an>) with 2 or more letters (or any number, for
       math answers like "8") that is not in the question (<cau_hoi>) and not a stop word (STOP_WORDS).
       Case and punctuation do not matter.
    4. Anything else -> INCORRECT.
  Answers for the mock lesson:
    - "Cây bàng ở đâu?"                   CORRECT: "giữa sân trường"    INCORRECT: "ở ngoài cổng"
    - "Mùa hè, tán lá bàng giống cái gì?" CORRECT: "chiếc ô khổng lồ"   INCORRECT: "cái nón"
    - "Mùa thu, lá bàng có màu gì?"       CORRECT: "màu đỏ"             INCORRECT: "màu xanh"
- "verdict" and "hints" in the schema (GRADE, homework check): always GRADE_RESULT (INCORRECT).
- Anything else (READ, READ_SINGLE, TEST): READ_RESULT.

It prints what it received: the block types and the image source types, never the image URL
(it holds a signature) or image data.

Run:     python3 -I tools/mock_claude_server.py [port]        (default port 8788)
Worker:  ANTHROPIC_BASE_URL=http://127.0.0.1:8788 in server/.dev.vars (see dev.vars.example), then
         `cd server && npm run dev` (Worker on port 8787)
App:     ./gradlew installDebug -PserverUrl=http://10.0.2.2:8787 -PdeviceToken=<dev token>
"""
import json
import re
import sys
import unicodedata
from http.server import BaseHTTPRequestHandler, HTTPServer

READ_RESULT = {
    "imageQuality": "CLEAR",
    "passageText": "",
    "questions": [
        {
            "label": "Bài 1a",
            "type": "ARITHMETIC",
            "taskText": "Tính:",
            "answerLines": ["27 + 18 = 35"],
            "math": {"left": "27", "op": "+", "right": "18", "result": "35", "blank": "RESULT"},
            "unsure": [],
        },
        {
            "label": "Bài 1b",
            "type": "ARITHMETIC",
            "taskText": "Tính:",
            "answerLines": ["45 - 17 = 28"],
            "math": {"left": "45", "op": "-", "right": "17", "result": "28", "blank": "RESULT"},
            "unsure": [],
        },
    ],
}

GRADE_RESULT = {
    "verdict": "INCORRECT",
    "messageForKid": "Em xem lại câu trả lời nhé.",
    "hints": ["Gợi ý 1", "Gợi ý 2", "Gợi ý 3"],
    "cannotGradeReason": "",
}

LESSON_TEXT = (
    "Cây bàng trong sân trường\n"
    "Giữa sân trường em có một cây bàng rất to.\n"
    "Mùa xuân, cây bàng nảy ra những chồi lá non xanh biếc.\n"
    "Mùa hè, tán lá bàng xòe rộng như một chiếc ô khổng lồ che mát cho chúng em.\n"
    "Mùa thu, lá bàng chuyển sang màu đỏ.\n"
    "Mùa đông, cây bàng rụng hết lá, chỉ còn những cành khẳng khiu."
)

LESSON_RESULT = {
    "imageQuality": "CLEAR",
    "subject": "TIENG_VIET",
    "title": "Bài 1: Cây bàng trong sân trường",
    "sourceText": LESSON_TEXT,
    "items": [
        {
            "question": "Cây bàng ở đâu?",
            "answer": "Cây bàng ở giữa sân trường.",
            "hint": "Em nhớ lại câu đầu tiên của bài nhé.",
            "criteria": "Nói được cây bàng ở giữa sân trường (hoặc ở trong sân trường). Chấp nhận cách nói khác cùng ý.",
            "sourceQuote": "Giữa sân trường em có một cây bàng rất to.",
            "origin": "BOOK",
        },
        {
            "question": "Mùa hè, tán lá bàng giống cái gì?",
            "answer": "Giống một chiếc ô khổng lồ.",
            "hint": "Em nhớ lại đoạn nói về mùa hè nhé.",
            "criteria": "Nói được tán lá giống chiếc ô (cái ô) to. Chấp nhận câu trả lời ngắn.",
            "sourceQuote": "Mùa hè, tán lá bàng xòe rộng như một chiếc ô khổng lồ che mát cho chúng em.",
            "origin": "GENERATED",
        },
        {
            "question": "Mùa thu, lá bàng có màu gì?",
            "answer": "Màu đỏ.",
            "hint": "Em nhớ lại đoạn nói về mùa thu nhé.",
            "criteria": "Nói được lá bàng màu đỏ.",
            "sourceQuote": "Mùa thu, lá bàng chuyển sang màu đỏ.",
            "origin": "GENERATED",
        },
    ],
}

ENGLISH_TEXT = (
    "Unit 2: Time and daily routines\n"
    "What time is it?\n"
    "It's eight thirty.\n"
    "What time do you get up?\n"
    "I get up at six o'clock.\n"
    "Monday"
)

# English lesson (CONTRACT.md §19). Questions use the markup; every sourceQuote is a line of ENGLISH_TEXT.
ENGLISH_LESSON_RESULT = {
    "imageQuality": "CLEAR",
    "subject": "TIENG_ANH",
    "title": "Unit 2: Time and daily routines",
    "sourceText": ENGLISH_TEXT,
    "items": [
        {
            "question": "Nghe rồi đọc to câu này: {nghe:I get up at six o'clock.} {en:I get up at six o'clock.}",
            "answer": "I get up at six o'clock",
            "hint": "Em bấm 🎧 Nghe rồi đọc theo nhé.",
            "criteria": "Đọc đúng các từ của câu.",
            "sourceQuote": "I get up at six o'clock.",
            "origin": "BOOK",
        },
        {
            "question": "🎧 Cô hỏi: {nghe:What time do you get up?} Em chọn câu trả lời đúng: "
            "{chon:I get up at six o'clock.|It's Monday.|It's eight thirty.}",
            "answer": "I get up at six o'clock.",
            "hint": "Cô hỏi em mấy giờ em thức dậy.",
            "criteria": "Chọn đúng câu trả lời.",
            "sourceQuote": "I get up at six o'clock.",
            "origin": "GENERATED",
        },
        {
            "question": "🎧 Cô hỏi: {nghe:What time do you get up?} Em trả lời theo mẫu: {en:I get up at ___.}",
            "answer": "I get up at *",
            "hint": "{en:I get up at ___.}",
            "criteria": "Trả lời đúng mẫu câu, giờ của em.",
            "sourceQuote": "I get up at six o'clock.",
            "origin": "GENERATED",
        },
        {
            "question": "{en:Monday} nghĩa là gì?",
            "answer": "thứ Hai",
            "hint": "Một ngày trong tuần.",
            "criteria": "Nói được thứ Hai.",
            "sourceQuote": "Monday",
            "origin": "GENERATED",
        },
        {
            "question": "\u201cThứ Hai\u201d tiếng Anh là từ gì?",
            "answer": "Monday",
            "hint": "M _ _ _ _ _",
            "criteria": "Viết đúng từ Monday.",
            "sourceQuote": "Monday",
            "origin": "GENERATED",
        },
        {
            "question": "🎧 Em nghe được từ nào? {nghe:Monday} {chon:Monday|Sunday|Friday}",
            "answer": "Monday",
            "hint": "Em bấm 🎧 Nghe thêm lần nữa nhé.",
            "criteria": "Chọn đúng từ.",
            "sourceQuote": "Monday",
            "origin": "GENERATED",
        },
        {
            "question": "Sắp xếp thành câu: {en:time / it / What / is}",
            "answer": "What time is it",
            "hint": "Câu hỏi bắt đầu bằng {en:What}.",
            "criteria": "Đúng thứ tự các từ.",
            "sourceQuote": "What time is it?",
            "origin": "GENERATED",
        },
        {
            "question": "Nói 2–3 câu về chủ đề {en:My daily routine}: {en:I get up at ___. I go to school at ___.}",
            "answer": "I get up at * I go to school at *",
            "hint": "{en:I get up at ___. I go to school at ___.}",
            "criteria": "Nói được 2 câu theo mẫu.",
            "sourceQuote": "I get up at six o'clock.",
            "origin": "GENERATED",
        },
    ],
}

UNREADABLE_LESSON = {
    "imageQuality": "UNREADABLE",
    "subject": "KHAC",
    "title": "",
    "sourceText": "",
    "items": [],
}

# Canned "Tạo câu tương tự" items for the mock lesson. Every answer is in LESSON_TEXT.
SIMILAR_ITEMS = [
    {
        "question": "Mùa xuân, cây bàng có gì mới?",
        "answer": "Cây bàng nảy ra những chồi lá non xanh biếc.",
        "hint": "Em nhớ lại đoạn nói về mùa xuân nhé.",
        "criteria": "Nói được cây bàng có chồi lá non (lá non xanh). Chấp nhận cách nói khác cùng ý.",
    },
    {
        "question": "Mùa đông, cây bàng trông thế nào?",
        "answer": "Cây bàng rụng hết lá, chỉ còn những cành khẳng khiu.",
        "hint": "Em nhớ lại đoạn nói về mùa đông nhé.",
        "criteria": "Nói được cây bàng rụng hết lá. Chấp nhận câu trả lời ngắn nếu đủ ý chính.",
    },
    {
        "question": "Cây bàng trong sân trường to hay nhỏ?",
        "answer": "Cây bàng rất to.",
        "hint": "Em nhớ lại câu đầu tiên của bài nhé.",
        "criteria": "Nói được cây bàng rất to. Chấp nhận cách nói khác cùng ý.",
    },
]

# "a op b" in a math question, for example "27 + 18" or "6 x 4".
MATH_EXPR = re.compile(r"(\d+)\s*([+\-x×*:])\s*(\d+)")

STOP_WORDS = {
    "là", "và", "có", "của", "các", "những", "một", "cho", "được", "trong", "không", "ở", "thì", "mà",
    "với", "này", "đó", "em", "bạn",
}


def fold(text):
    """Lowercase, and Vietnamese marks removed ("trường" -> "truong", "đỏ" -> "do").
    Why: adb and agent-device can only type ASCII on the emulator, so a test types "giua san truong".
    The real grader (Claude) gets the child's text as it is; this is only for the mock.
    """
    text = unicodedata.normalize("NFD", (text or "").lower()).replace("đ", "d")
    return "".join(c for c in text if not unicodedata.combining(c))


FOLDED_STOP_WORDS = {fold(w) for w in STOP_WORDS}


def words(text):
    """Folded words: letters and digits only (see fold)."""
    return re.findall(r"\w+", fold(text))


def tag(text, name):
    """The text inside <name>...</name> in the prompt, or "" when the tag is missing."""
    match = re.search(rf"<{name}>(.*?)</{name}>", text, re.S)
    return match.group(1).strip() if match else ""


def review_grade(prompt):
    answer = tag(prompt, "cau_tra_loi_cua_em")
    normalized = " ".join(words(answer))
    if "nguy hiem" in normalized:
        return {
            "verdict": "CANNOT_GRADE",
            "messageForKid": "Mình chưa chấm được câu này, em xem đáp án bên dưới nhé.",
            "cannotGradeReason": "AN TOÀN: mock - câu trả lời có từ 'nguy hiểm'.",
        }
    if "khong cham" in normalized:
        return {
            "verdict": "CANNOT_GRADE",
            "messageForKid": "Mình chưa chấm được câu này, em xem đáp án bên dưới nhé.",
            "cannotGradeReason": "mock - câu trả lời có từ 'không chấm'.",
        }
    question_words = set(words(tag(prompt, "cau_hoi")))
    keywords = {
        w for w in words(tag(prompt, "dap_an"))
        if (len(w) >= 2 or w.isdigit()) and w not in question_words and w not in FOLDED_STOP_WORDS
    }
    if keywords & set(words(answer)):
        return {"verdict": "CORRECT", "messageForKid": "Đúng rồi! Em nhớ bài tốt lắm.", "cannotGradeReason": ""}
    return {
        "verdict": "INCORRECT",
        "messageForKid": "Chưa đúng rồi. Em nghĩ thêm về nội dung bài nhé.",
        "cannotGradeReason": "",
    }


def compute(a, op, b):
    """The result of "a op b" as text, or None when it is not a whole number that is 0 or more."""
    if op == "+":
        return str(a + b)
    if op == "-":
        return str(a - b) if a >= b else None
    if op in ("x", "×", "*"):
        return str(a * b)
    return str(a // b) if b != 0 and a % b == 0 else None  # ":"


def math_similar(question, match, taken):
    """The same question with new numbers. Tries a few numbers until the question is not taken."""
    a, op, b = int(match.group(1)), match.group(2), int(match.group(3))
    for step in range(1, 10):
        if op == ":":
            b2 = b if b > 0 else 1
            a2 = b2 * (a // b2 + step)  # always divides
        else:
            a2, b2 = a + step + 1, b + step
        result = compute(a2, op, b2)
        new_question = question[: match.start()] + f"{a2} {op} {b2}" + question[match.end():]
        if result is not None and fold(new_question) not in taken:
            return {
                "question": new_question,
                "answer": result,
                "hint": "Em tính từng bước, rồi tính lại một lần để kiểm tra nhé.",
                "criteria": f"Nói được {result}. Chấp nhận câu trả lời ngắn chỉ có số.",
            }
    return None


def similar_item(prompt):
    question = tag(prompt, "cau_hoi")
    avoid = [line[2:] for line in tag(prompt, "cau_hoi_da_co").splitlines() if line.startswith("- ")]
    taken = {fold(q) for q in [question, *avoid]}
    match = MATH_EXPR.search(question)
    if "- Môn: Toán" in prompt and match:
        item = math_similar(question, match, taken)
        if item:
            return item
    for item in SIMILAR_ITEMS:
        if fold(item["question"]) not in taken:
            return item
    return {
        "question": f"Em hãy nói lại bằng lời của em: {question}",
        "answer": tag(prompt, "dap_an"),
        "hint": "Em đọc lại bài nhé.",
        "criteria": "Đúng ý với đáp án. Chấp nhận cách nói khác cùng ý.",
    }


def review_variants(prompt):
    count_match = re.search(r"Nhiệm vụ: soạn (\d+) câu", prompt)
    count = int(count_match.group(1)) if count_match else 1
    question = tag(prompt, "cau_hoi")
    avoid = [line[2:] for line in tag(prompt, "cau_hoi_da_co").splitlines() if line.startswith("- ")]
    taken = {fold(q) for q in [question, *avoid]}
    match = MATH_EXPR.search(question)
    variants = []
    if "- Môn: Toán" in prompt and match:
        while len(variants) < count:
            item = math_similar(question, match, taken)
            if not item:
                break
            taken.add(fold(item["question"]))
            new_match = MATH_EXPR.search(item["question"][match.start():])
            expression = new_match.group(0) if new_match else ""
            variants.append({**item, "expression": expression})
        return {"variants": variants}
    answer = tag(prompt, "dap_an")
    candidates = [
        {
            "question": f"Em hãy nói lại bằng lời của em: {question}",
            "answer": answer,
            "hint": "Em đọc lại bài nhé.",
            "criteria": "Đúng ý với đáp án. Chấp nhận cách nói khác cùng ý.",
        },
        *SIMILAR_ITEMS,
    ]
    for item in candidates:
        if len(variants) >= count:
            break
        if fold(item["question"]) not in taken:
            taken.add(fold(item["question"]))
            variants.append({**item, "expression": ""})
    return {"variants": variants}


def message(answer):
    return {
        "id": "msg_mock_1",
        "type": "message",
        "role": "assistant",
        "model": "claude-haiku-5-5",
        "content": [
            {"type": "thinking", "thinking": "", "signature": "mock"},
            {"type": "text", "text": json.dumps(answer, ensure_ascii=False)},
        ],
        "stop_reason": "end_turn",
        "stop_sequence": None,
        "usage": {"input_tokens": 4321, "output_tokens": 210},
    }


def user_content(body):
    """The blocks of the first message. A plain string content (no blocks) counts as one text block."""
    content = (body.get("messages") or [{}])[0].get("content", [])
    if isinstance(content, str):
        return [{"type": "text", "text": content}]
    return content


def image_count(content):
    """Image blocks of any source type ("url" from the Worker, "base64" from old clients)."""
    return sum(1 for block in content if block.get("type") == "image")


def answer_for(body):
    content = user_content(body)
    images = image_count(content)
    prompt = "".join(block.get("text", "") for block in content if block.get("type") == "text")
    schema = ((body.get("output_config") or {}).get("format") or {}).get("schema") or {}
    props = schema.get("properties") or {}
    if "sourceText" in props:
        if images == 4:
            return UNREADABLE_LESSON
        return ENGLISH_LESSON_RESULT if images == 3 else LESSON_RESULT
    if "variants" in props:
        return review_variants(prompt)
    if "question" in props and "criteria" in props:
        return similar_item(prompt)
    if "verdict" in props and "hints" not in props:
        return review_grade(prompt)
    if "verdict" in props:
        return GRADE_RESULT
    return READ_RESULT


class Handler(BaseHTTPRequestHandler):
    def read_body(self):
        """The request body, with a Content-Length or chunked (some HTTP clients send chunked)."""
        if "chunked" in (self.headers.get("transfer-encoding") or "").lower():
            data = b""
            while True:
                size = int(self.rfile.readline().split(b";")[0].strip() or b"0", 16)
                if size == 0:
                    self.rfile.readline()  # the empty line after the last chunk
                    return data
                data += self.rfile.read(size)
                self.rfile.readline()  # CRLF after each chunk
        length = int(self.headers.get("content-length", "0"))
        return self.rfile.read(length)

    def do_POST(self):
        body = json.loads(self.read_body() or b"{}")
        content = user_content(body)
        kinds = [block.get("type") for block in content]
        sources = [(block.get("source") or {}).get("type") for block in content if block.get("type") == "image"]
        print(
            "POST", self.path,
            "| model:", body.get("model"),
            "| blocks:", kinds,
            "| image sources:", sources,
            "| output_config keys:", sorted((body.get("output_config") or {}).keys()),
            "| has temperature:", "temperature" in body,
            flush=True,
        )
        payload = json.dumps(message(answer_for(body)), ensure_ascii=False).encode("utf-8")
        self.send_response(200)
        self.send_header("content-type", "application/json")
        self.send_header("content-length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def log_message(self, *args):
        pass  # keep the output short


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8788
    print(f"mock Claude on :{port}", flush=True)
    HTTPServer(("0.0.0.0", port), Handler).serve_forever()
