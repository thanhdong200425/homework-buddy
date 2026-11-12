// Prompt filling (port of PromptTemplates), the static schemas and the cost table.
import { describe, expect, it } from "vitest";
import { costMicroUsd, HAIKU_5_5 } from "../../src/worker/ai/cost";
import { PROMPT_TEXT } from "../../src/worker/ai/prompt-text";
import { fillPrompt, PROMPT_NAMES } from "../../src/worker/ai/prompts";
import { SCHEMAS } from "../../src/worker/ai/schemas";
import {
  EXTRACT_LESSON_TASK,
  GRADE_REVIEW_TASK,
  GRADE_TASK,
  READ_SINGLE_TASK,
  READ_TASK,
} from "../../src/worker/ai/task-defs";

const TASK_ID = "11111111-1111-4111-8111-111111111111";

describe("fillPrompt", () => {
  it("replaces every placeholder, also repeated ones", () => {
    expect(fillPrompt("{{A}} và {{B}}, lại {{A}}", { A: "1", B: "2" })).toBe("1 và 2, lại 1");
  });

  it("throws when a value is missing (a bug in our code)", () => {
    expect(() => fillPrompt("{{A}} {{MISSING}}", { A: "1" })).toThrow(/MISSING/);
  });

  it("inserts values as plain text ($ has no special meaning)", () => {
    expect(fillPrompt("x {{A}} y", { A: "$& $1 $$" })).toBe("x $& $1 $$ y");
  });

  it("leaves {{lowercase}} alone, like the Kotlin regex", () => {
    expect(fillPrompt("{{a}} {{A}}", { A: "1" })).toBe("{{a}} 1");
  });
});

describe("prompt files", () => {
  it("has the 6 files, none empty", () => {
    for (const name of PROMPT_NAMES) expect(PROMPT_TEXT[name].length).toBeGreaterThan(100);
  });
});

describe("prompt text of the 5 tasks", () => {
  const noPlaceholderLeft = (text: string) => expect(text).not.toMatch(/\{\{[A-Z_]+\}\}/);

  it("read: task and answer photo counts and the grade", () => {
    const text = READ_TASK.text(PROMPT_TEXT.read_v1, { taskId: TASK_ID, taskPhotoIds: ["t1", "t2"], answerPhotoIds: ["a1", "a2", "a3"], grade: 4 });
    noPlaceholderLeft(text);
    expect(text).toContain("- 2 ảnh đầu: trang ĐỀ");
    expect(text).toContain("- 3 ảnh sau: trang BÀI LÀM");
    expect(text).toContain("Em học lớp 4.");
  });

  it("read-single: label, type, task text, and '(không có)' for a blank task text", () => {
    const text = READ_SINGLE_TASK.text(PROMPT_TEXT.read_single_v1, {
      taskId: TASK_ID,
      photoId: "p1",
      label: "Bài 2a",
      type: "FILL_BLANK",
      taskText: "  ",
      grade: 2,
    });
    noPlaceholderLeft(text);
    expect(text).toContain("- Nhãn: Bài 2a");
    expect(text).toContain("- Loại: FILL_BLANK");
    expect(text).toContain("- Đề: (không có)");
    expect(text).toContain("Em học lớp 2.");
    expect(text).toContain('"label" = "Bài 2a", "type" = "FILL_BLANK"');
  });

  it("grade: defaults '(không có)' and '(em chưa trả lời)'", () => {
    const text = GRADE_TASK.text(PROMPT_TEXT.grade_v1, { grade: 2, type: "READING", taskText: "", passageText: " ", answer: "\n" });
    noPlaceholderLeft(text);
    expect(text).toContain("- Lớp: 2 (sách");
    expect(text).toContain("- Loại câu: READING");
    expect(text).toContain("- Đề: (không có)");
    expect(text).toContain("- Đoạn đọc (nếu có): (không có)");
    expect(text).toContain("- Câu trả lời của em: (em chưa trả lời)");
  });

  it("grade: real values", () => {
    const text = GRADE_TASK.text(PROMPT_TEXT.grade_v1, { grade: 4, type: "WORD_PROBLEM", taskText: "Đề bài", passageText: "Đoạn", answer: "45 quả" });
    expect(text).toContain("- Đề: Đề bài");
    expect(text).toContain("- Đoạn đọc (nếu có): Đoạn");
    expect(text).toContain("- Câu trả lời của em: 45 quả");
  });

  it("extract-lesson: page count and grade", () => {
    const text = EXTRACT_LESSON_TASK.text(PROMPT_TEXT.extract_lesson_v1, { taskId: TASK_ID, lessonId: "L1", photoIds: ["p1", "p2", "p3"], grade: 2 });
    noPlaceholderLeft(text);
    expect(text).toContain("- 3 ảnh: các trang in");
    expect(text).toContain("- Em học lớp 2.");
    expect(text).toContain("dễ hiểu với em lớp 2.");
  });

  it("grade-review: Vietnamese subject name, values in their tags, defaults", () => {
    const base = {
      taskId: TASK_ID,
      grade: 4,
      lessonTitle: "Bài 3",
      lessonText: "Nội dung bài.",
      question: "Câu hỏi?",
      expectedAnswer: "Đáp án.",
      criteria: "Tiêu chí.",
      sourceQuote: "Trích dẫn.",
      answer: "Em trả lời.",
    };
    const text = GRADE_REVIEW_TASK.text(PROMPT_TEXT.grade_review_v1, { ...base, subject: "LICH_SU_DIA_LI" });
    noPlaceholderLeft(text);
    expect(text).toContain("- Môn: Lịch sử và Địa lí");
    expect(text).toContain("- Bài: Bài 3");
    expect(text).toContain("<cau_hoi>Câu hỏi?</cau_hoi>");
    expect(text).toContain("<dap_an>Đáp án.</dap_an>");
    expect(text).toContain("<tieu_chi>Tiêu chí.</tieu_chi>");
    expect(text).toContain("<trich_dan>Trích dẫn.</trich_dan>");
    expect(text).toContain("Em trả lời.");

    const blank = GRADE_REVIEW_TASK.text(PROMPT_TEXT.grade_review_v1, {
      ...base,
      subject: "KHAC",
      lessonTitle: "",
      question: " ",
      expectedAnswer: "",
      criteria: "",
      sourceQuote: "",
      answer: "",
    });
    expect(blank).toContain("- Môn: Môn khác");
    expect(blank).toContain("- Bài: (không có)");
    expect(blank).toContain("<cau_hoi>(không có)</cau_hoi>");
    expect(blank).toContain("<trich_dan>(không có)</trich_dan>");
    expect(blank).toContain("(em chưa trả lời)");
  });

  it("grade-review: every subject has a Vietnamese name", () => {
    const names = {
      TIENG_VIET: "Tiếng Việt",
      TOAN: "Toán",
      TU_NHIEN_XA_HOI: "Tự nhiên và Xã hội",
      KHOA_HOC: "Khoa học",
      LICH_SU_DIA_LI: "Lịch sử và Địa lí",
      DAO_DUC: "Đạo đức",
      TIENG_ANH: "Tiếng Anh",
      KHAC: "Môn khác",
    } as const;
    for (const [subject, name] of Object.entries(names)) {
      const text = GRADE_REVIEW_TASK.text(PROMPT_TEXT.grade_review_v1, {
        taskId: TASK_ID,
        grade: 2,
        subject: subject as keyof typeof names,
        lessonTitle: "t",
        lessonText: "x",
        question: "q",
        expectedAnswer: "a",
        criteria: "c",
        sourceQuote: "s",
        answer: "y",
      });
      expect(text).toContain(`- Môn: ${name}\n`);
    }
  });
});

// Builders like JsonSchemas.obj/string/enumOf/arrayOf in Schemas.kt. JSON.stringify keeps key order,
// so the comparison also checks the property order.
const str = () => ({ type: "string" });
const enumOf = (values: string[]) => ({ type: "string", enum: values });
const arr = (items: object) => ({ type: "array", items });
const obj = (...fields: [string, object][]) => ({
  type: "object",
  properties: Object.fromEntries(fields),
  required: fields.map(([name]) => name),
  additionalProperties: false,
});
const VERDICT = ["CORRECT", "INCORRECT", "CANNOT_GRADE"];
const QUALITY = ["CLEAR", "BLURRY", "UNREADABLE"];

describe("static schemas (equal to the Kotlin JsonSchemas)", () => {
  it("read", () => {
    const expected = obj(
      ["imageQuality", enumOf(QUALITY)],
      ["passageText", str()],
      [
        "questions",
        arr(
          obj(
            ["label", str()],
            ["type", enumOf(["ARITHMETIC", "FILL_BLANK", "COMPARE", "WORD_PROBLEM", "READING", "OTHER"])],
            ["taskText", str()],
            ["answerLines", arr(str())],
            ["math", obj(["left", str()], ["op", str()], ["right", str()], ["result", str()], ["blank", enumOf(["LEFT", "OP", "RIGHT", "RESULT", "NONE"])])],
            ["unsure", arr(str())],
          ),
        ),
      ],
    );
    expect(JSON.stringify(SCHEMAS.read)).toBe(JSON.stringify(expected));
  });

  it("grade", () => {
    const expected = obj(["verdict", enumOf(VERDICT)], ["messageForKid", str()], ["hints", arr(str())], ["cannotGradeReason", str()]);
    expect(JSON.stringify(SCHEMAS.grade)).toBe(JSON.stringify(expected));
  });

  it("extract lesson: origin is only BOOK or GENERATED", () => {
    const expected = obj(
      ["imageQuality", enumOf(QUALITY)],
      ["subject", enumOf(["TIENG_VIET", "TOAN", "TU_NHIEN_XA_HOI", "KHOA_HOC", "LICH_SU_DIA_LI", "DAO_DUC", "TIENG_ANH", "KHAC"])],
      ["title", str()],
      ["sourceText", str()],
      [
        "items",
        arr(
          obj(
            ["question", str()],
            ["answer", str()],
            ["hint", str()],
            ["criteria", str()],
            ["sourceQuote", str()],
            ["origin", enumOf(["BOOK", "GENERATED"])],
          ),
        ),
      ],
    );
    expect(JSON.stringify(SCHEMAS.extractLesson)).toBe(JSON.stringify(expected));
  });

  it("review grade", () => {
    const expected = obj(["verdict", enumOf(VERDICT)], ["messageForKid", str()], ["cannotGradeReason", str()]);
    expect(JSON.stringify(SCHEMAS.gradeReview)).toBe(JSON.stringify(expected));
  });
});

describe("task table (CONTRACT §5)", () => {
  it("kind, prompt, max_tokens and schema of each task", () => {
    const rows = [READ_TASK, READ_SINGLE_TASK, GRADE_TASK, EXTRACT_LESSON_TASK, GRADE_REVIEW_TASK].map((t) => [t.kind, t.prompt, t.maxTokens]);
    expect(rows).toEqual([
      ["READ", "read_v1", 12000],
      ["READ_SINGLE", "read_single_v1", 6000],
      ["GRADE", "grade_v1", 4000],
      ["EXTRACT_LESSON", "extract_lesson_v1", 16000],
      ["GRADE_REVIEW", "grade_review_v1", 3000],
    ]);
    expect(READ_TASK.schema).toBe(SCHEMAS.read);
    expect(READ_SINGLE_TASK.schema).toBe(SCHEMAS.read);
    expect(GRADE_TASK.schema).toBe(SCHEMAS.grade);
    expect(EXTRACT_LESSON_TASK.schema).toBe(SCHEMAS.extractLesson);
    expect(GRADE_REVIEW_TASK.schema).toBe(SCHEMAS.gradeReview);
  });

  it("image order: task photos, then answer photos", () => {
    expect(READ_TASK.photoIds({ taskId: TASK_ID, taskPhotoIds: ["t1", "t2"], answerPhotoIds: ["a1"], grade: 2 })).toEqual(["t1", "t2", "a1"]);
    expect(GRADE_TASK.photoIds({ grade: 2, type: "OTHER", taskText: "", passageText: "", answer: "" })).toEqual([]);
  });
});

describe("cost table (port of CostTable.kt)", () => {
  it("normal prices: $0.10 / $0.50 per 1M tokens", () => {
    expect(costMicroUsd(HAIKU_5_5, 0, 0)).toBe(0);
    expect(costMicroUsd(HAIKU_5_5, 1000, 200)).toBe(200); // 100 + 100
    expect(costMicroUsd(HAIKU_5_5, 12_345, 2_345)).toBe(2407); // 1234.5 + 1172.5
    expect(costMicroUsd(HAIKU_5_5, 100_000, 1_000_000)).toBe(510_000); // 10,000 + 500,000
  });

  it("rounds half up to the nearest micro-USD", () => {
    expect(costMicroUsd(HAIKU_5_5, 5, 0)).toBe(1); // 0.5
    expect(costMicroUsd(HAIKU_5_5, 4, 0)).toBe(0); // 0.4
    expect(costMicroUsd(HAIKU_5_5, 0, 1)).toBe(1); // 0.5
  });

  it("above 100,000 input tokens: $0.50 / $2.50", () => {
    expect(costMicroUsd(HAIKU_5_5, 100_000, 0)).toBe(10_000);
    expect(costMicroUsd(HAIKU_5_5, 100_001, 0)).toBe(50_001); // 50000.5
    expect(costMicroUsd(HAIKU_5_5, 200_000, 1_000)).toBe(102_500);
    expect(costMicroUsd(HAIKU_5_5, 1_000_000, 1_000_000)).toBe(3_000_000);
  });

  it("another model costs 0 (no price in the table)", () => {
    expect(costMicroUsd("claude-sonnet-5-5", 1000, 1000)).toBe(0);
  });
});
