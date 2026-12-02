// English lessons (CONTRACT.md §19): runs the server's real EXTRACT_LESSON task on English textbook photos,
// then about 10 GRADE_REVIEW calls with the English prompt (grade_review_en_v1), with the REAL Claude API.
//
// MANUAL ONLY. It costs money (about $0.05–0.10 with Haiku 5.5). It does nothing without ANTHROPIC_API_KEY,
// and no test or CI step runs it.
//
//   ANTHROPIC_API_KEY=... EVAL_IMAGES=<folder with 1–4 page photos> npm run eval:english
//
// Env: EVAL_IMAGES (a folder; the first 4 .png/.jpg files by name are one lesson), ENGLISH_FOCUS
// (default SPEAKING), EVAL_GRADE (default 4), ANTHROPIC_BASE_URL (optional, for the mock server).
//
// Differences from the Worker: images are sent as base64 without resizing (the Worker sends signed URLs),
// and there is no taskId, budget, grounding check or ai_calls row. Prompt, schema, max_tokens, model and
// answer handling are the same code (src/worker/ai/*).
import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { hasVietnamese, parseMarkup } from "../src/shared/english-level";
import { anthropicFor, buildParams, callStructured } from "../src/worker/ai/client";
import { costMicroUsd, HAIKU_5_5 } from "../src/worker/ai/cost";
import { englishFocusOf, SYSTEM_PROMPT } from "../src/worker/ai/prompts";
import type { PromptName } from "../src/worker/ai/prompts";
import { EXTRACT_LESSON_TASK, GRADE_REVIEW_EN_TASK } from "../src/worker/ai/task-defs";
import type { GradeReviewInput } from "../src/worker/ai/task-defs";

const promptsDir = path.resolve(import.meta.dirname, "../src/worker/ai/prompts");
const loadPrompt = (name: PromptName) => readFileSync(path.join(promptsDir, `${name}.md`), "utf8");

type GradeCase = {
  question: string;
  expected: string;
  answer: string;
  source: "VOICE" | "TYPED";
  want: "CORRECT" | "INCORRECT";
};

const LESSON_TEXT = "What time is it?\nIt's eight thirty.\nWhat time do you get up?\nI get up at six o'clock.\nMonday";

// Cases that the tablet cannot settle locally (no exact match), so they reach the AI.
const GRADE_CASES: GradeCase[] = [
  { question: "{en:Monday} nghĩa là gì?", expected: "thứ Hai", answer: "ngày thứ hai", source: "VOICE", want: "CORRECT" },
  { question: "{en:Monday} nghĩa là gì?", expected: "thứ Hai", answer: "chủ nhật", source: "VOICE", want: "INCORRECT" },
  { question: "{en:Monday} nghĩa là gì?", expected: "thứ Hai", answer: "Monday", source: "TYPED", want: "INCORRECT" },
  { question: "{en:apple} nghĩa là gì?", expected: "quả táo", answer: "trái táo", source: "TYPED", want: "CORRECT" },
  { question: "“Thứ Hai” tiếng Anh là từ gì?", expected: "Monday", answer: "Mondey", source: "TYPED", want: "INCORRECT" },
  { question: "“Thứ Hai” tiếng Anh là từ gì?", expected: "Monday", answer: "thứ hai", source: "VOICE", want: "INCORRECT" },
  {
    question: "🎧 Cô hỏi: {nghe:What time is it?} Em trả lời.",
    expected: "It's eight thirty",
    answer: "it is eight thirty",
    source: "VOICE",
    want: "CORRECT",
  },
  {
    question: "🎧 Cô hỏi: {nghe:What time is it?} Em trả lời.",
    expected: "It's eight thirty",
    answer: "it's nine o'clock",
    source: "VOICE",
    want: "INCORRECT",
  },
  {
    question: "Sắp xếp thành câu: {en:time / it / What / is}",
    expected: "What time is it",
    answer: "what time it is",
    source: "TYPED",
    want: "INCORRECT",
  },
  {
    question: "Nghe rồi đọc to câu này: {nghe:I get up at six o'clock.} {en:I get up at six o'clock.}",
    expected: "I get up at six o'clock",
    answer: "I get up at six oclock",
    source: "VOICE",
    want: "CORRECT",
  },
];

async function main() {
  const key = process.env.ANTHROPIC_API_KEY?.trim();
  if (!key) {
    console.log("ANTHROPIC_API_KEY is not set: nothing to do. This eval calls the real Claude API (costs money).");
    return;
  }
  const imageDir = process.env.EVAL_IMAGES;
  if (!imageDir) throw new Error("EVAL_IMAGES must be a folder with 1–4 page photos");
  const grade = Number.parseInt(process.env.EVAL_GRADE ?? "4", 10);
  const ctx = { englishFocus: englishFocusOf(process.env.ENGLISH_FOCUS ?? "SPEAKING") };
  const client = anthropicFor({ env: { ANTHROPIC_API_KEY: key, ANTHROPIC_BASE_URL: process.env.ANTHROPIC_BASE_URL } });
  const system = loadPrompt(SYSTEM_PROMPT);
  let totalCost = 0;

  // 1. EXTRACT_LESSON on the photos.
  const files = readdirSync(imageDir)
    .filter((name) => /\.(jpe?g|png)$/i.test(name))
    .sort()
    .slice(0, 4);
  const images = files.map((name) => ({
    type: "base64" as const,
    media_type: /\.png$/i.test(name) ? ("image/png" as const) : ("image/jpeg" as const),
    data: readFileSync(path.join(imageDir, name)).toString("base64"),
  }));
  const extractText = EXTRACT_LESSON_TASK.text(
    loadPrompt(EXTRACT_LESSON_TASK.prompt),
    { taskId: "eval", lessonId: "eval", photoIds: files, grade },
    ctx,
  );
  const extract = await callStructured(
    client,
    buildParams({ system, images, text: extractText, schema: EXTRACT_LESSON_TASK.schema, maxTokens: EXTRACT_LESSON_TASK.maxTokens, effort: "low" }),
    EXTRACT_LESSON_TASK.result,
  );
  totalCost += costMicroUsd(HAIKU_5_5, extract.inputTokens, extract.outputTokens);
  console.log(`EXTRACT_LESSON (${files.length} photos, ${ctx.englishFocus}): ${extract.ok ? "Ok" : extract.code}, in ${extract.inputTokens}, out ${extract.outputTokens}`);
  if (extract.ok) {
    const lesson = extract.result;
    console.log(`subject ${lesson.subject}, quality ${lesson.imageQuality}, title "${lesson.title}", ${lesson.items.length} items`);
    console.log("sourceText:\n" + lesson.sourceText);
    for (const [i, item] of lesson.items.entries()) {
      const problems = itemProblems(item.question, item.answer, item.hint, item.sourceQuote, lesson.sourceText);
      console.log(`\n#${i + 1} [${item.origin}] ${item.question}`);
      console.log(`   answer: ${item.answer} | hint: ${item.hint}`);
      console.log(`   criteria: ${item.criteria}`);
      console.log(`   quote: ${item.sourceQuote}`);
      if (problems.length > 0) console.log(`   PROBLEMS: ${problems.join("; ")}`);
    }
  }

  // 2. GRADE_REVIEW with the English prompt.
  let agree = 0;
  for (const c of GRADE_CASES) {
    const req: GradeReviewInput = {
      taskId: "eval",
      grade,
      subject: "TIENG_ANH",
      lessonTitle: "Unit 2: Time and daily routines",
      lessonText: LESSON_TEXT,
      question: c.question,
      expectedAnswer: c.expected,
      criteria: "",
      sourceQuote: "",
      answer: c.answer,
      answerSource: c.source,
    };
    const text = GRADE_REVIEW_EN_TASK.text(loadPrompt(GRADE_REVIEW_EN_TASK.prompt), req, ctx);
    const out = await callStructured(
      client,
      buildParams({ system, images: [], text, schema: GRADE_REVIEW_EN_TASK.schema, maxTokens: GRADE_REVIEW_EN_TASK.maxTokens, effort: "low" }),
      GRADE_REVIEW_EN_TASK.result,
    );
    totalCost += costMicroUsd(HAIKU_5_5, out.inputTokens, out.outputTokens);
    const verdict = out.ok ? out.result.verdict : out.code;
    if (verdict === c.want) agree++;
    const msg = out.ok ? out.result.messageForKid : "";
    console.log(`${verdict === c.want ? "OK  " : "DIFF"} ${c.source} "${c.answer}" vs "${c.expected}" → ${verdict} (want ${c.want}) | ${msg}`);
  }
  console.log(`\nGRADE agree ${agree}/${GRADE_CASES.length}`);
  console.log(`TOTAL cost ${totalCost} micro-USD`);
}

/** Checks one extracted item against the §19 markup rules. */
function itemProblems(question: string, answer: string, hint: string, quote: string, sourceText: string): string[] {
  const problems: string[] = [];
  const parts = parseMarkup(question);
  const plainBraces = parts.some((p) => p.kind === "plain" && /[{}]/.test(p.text));
  if (plainBraces) problems.push("broken markup in question");
  if (/[{}]/.test(answer)) problems.push("markup in answer");
  const choice = parts.find((p) => p.kind === "chon");
  if (choice?.kind === "chon" && !choice.options.includes(answer.trim())) problems.push("answer is not one of the options");
  if (answer.includes("*") && choice) problems.push("* in a choice item");
  if (!sourceText.includes(quote.trim())) problems.push("sourceQuote not in sourceText");
  if (/\{(?!en:|nghe:)/.test(hint)) problems.push("unexpected markup in hint");
  if (hasVietnamese(answer) && /[*]/.test(answer)) problems.push("* in a Vietnamese answer");
  return problems;
}

main().catch((err: unknown) => {
  console.error("english-eval failed:", err instanceof Error ? err.name : typeof err);
  process.exitCode = 1;
});
