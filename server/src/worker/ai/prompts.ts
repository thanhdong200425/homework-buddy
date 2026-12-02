// OWNER: server-ai. Port of PromptNames and PromptTemplates (core/ai/PromptStore.kt).
// Pure functions: no file access, so the Worker, the tests and eval/ use the same code.
import { ktIfBlank } from "../grading/kotlin-text";

/** Prompt file names in prompts/. The version is in the name; change it when the meaning changes. */
export const PROMPT_NAMES = [
  "system_child_safety",
  "read_v1",
  "read_single_v1",
  "grade_v1",
  "extract_lesson_v1",
  "grade_review_v1",
  // Server-only (CONTRACT.md §19): grading an English review answer.
  "grade_review_en_v1",
  // Server-only (CONTRACT.md §16): "Tạo câu tương tự", and grading a SIMILAR item.
  "similar_item_v1",
  "grade_review_similar_v1",
  "generate_review_items_v1",
  // Server-only (CONTRACT.md §18): the variants that the cron makes.
  "review_variants_v1",
] as const;
export type PromptName = (typeof PROMPT_NAMES)[number];

/** Which English items the lesson prompts make (CONTRACT.md §19). */
export type EnglishFocus = "SPEAKING" | "SKILLS";

/** Values from the Worker config that some prompts need. Prompts that do not need them ignore them. */
export interface PromptContext {
  englishFocus: EnglishFocus;
}

/** The ENGLISH_FOCUS var as an EnglishFocus. Missing or any other value = "SKILLS". */
export function englishFocusOf(raw: string | undefined): EnglishFocus {
  return raw?.trim() === "SPEAKING" ? "SPEAKING" : "SKILLS";
}

/** The system prompt of every task. */
export const SYSTEM_PROMPT: PromptName = "system_child_safety";

const PLACEHOLDER = /\{\{([A-Z_]+)\}\}/g;
const NONE = "(không có)";
const NO_ANSWER = "(em chưa trả lời)";

/**
 * Replaces every `{{KEY}}` with `values[KEY]`.
 * A missing key is a bug in our code, not a user error, so it throws at once (tests catch it).
 */
export function fillPrompt(template: string, values: Record<string, string>): string {
  const missing = new Set<string>();
  for (const match of template.matchAll(PLACEHOLDER)) {
    const key = match[1] as string;
    if (!(key in values)) missing.add(key);
  }
  if (missing.size > 0) throw new Error(`Prompt values missing: ${[...missing].join(", ")}`);
  // A replacer function inserts the value as plain text ("$" has no special meaning), like Kotlin.
  return template.replace(PLACEHOLDER, (_all, key: string) => values[key] as string);
}

export function readText(template: string, taskCount: number, answerCount: number, grade: number): string {
  return fillPrompt(template, {
    TASK_COUNT: String(taskCount),
    ANSWER_COUNT: String(answerCount),
    GRADE: String(grade),
  });
}

export function readSingleText(template: string, label: string, type: string, taskText: string, grade: number): string {
  return fillPrompt(template, {
    LABEL: label,
    TYPE: type,
    TASK_TEXT: ktIfBlank(taskText, NONE),
    GRADE: String(grade),
  });
}

export function gradeText(
  template: string,
  grade: number,
  type: string,
  taskText: string,
  passageText: string,
  answer: string,
): string {
  return fillPrompt(template, {
    GRADE: String(grade),
    TYPE: type,
    TASK_TEXT: ktIfBlank(taskText, NONE),
    PASSAGE_TEXT: ktIfBlank(passageText, NONE),
    ANSWER: ktIfBlank(answer, NO_ANSWER),
  });
}

export function extractLessonText(template: string, pageCount: number, grade: number, ctx: PromptContext): string {
  return fillPrompt(template, {
    PAGE_COUNT: String(pageCount),
    GRADE: String(grade),
    ENGLISH_FOCUS: ctx.englishFocus,
  });
}

export interface ReviewGradeInput {
  grade: number;
  subject: string;
  lessonTitle: string;
  lessonText: string;
  question: string;
  expectedAnswer: string;
  criteria: string;
  sourceQuote: string;
  answer: string;
  /** Missing = an older app. Only grade_review_en_v1 uses it. */
  answerSource?: "VOICE" | "TYPED" | undefined;
}

/** ANSWER_SOURCE in grade_review_en_v1: how the child gave the answer, in Vietnamese. */
export function answerSourceForPrompt(source: ReviewGradeInput["answerSource"]): string {
  if (source === "VOICE") return "giọng nói";
  if (source === "TYPED") return "gõ phím";
  return "không rõ";
}

/**
 * The child's answer goes inside its own tag in the prompt, so Claude reads it as data, not as a task.
 * grade_review_v1 and grade_review_similar_v1 have no ANSWER_SOURCE; fillPrompt ignores the extra value.
 */
export function gradeReviewText(template: string, input: ReviewGradeInput): string {
  return fillPrompt(template, {
    GRADE: String(input.grade),
    SUBJECT: subjectForPrompt(input.subject),
    LESSON_TITLE: ktIfBlank(input.lessonTitle, NONE),
    LESSON_TEXT: ktIfBlank(input.lessonText, NONE),
    QUESTION: ktIfBlank(input.question, NONE),
    EXPECTED_ANSWER: ktIfBlank(input.expectedAnswer, NONE),
    CRITERIA: ktIfBlank(input.criteria, NONE),
    SOURCE_QUOTE: ktIfBlank(input.sourceQuote, NONE),
    ANSWER: ktIfBlank(input.answer, NO_ANSWER),
    ANSWER_SOURCE: answerSourceForPrompt(input.answerSource),
  });
}

export interface SimilarItemPromptInput {
  grade: number;
  subject: string;
  lessonTitle: string;
  lessonText: string;
  /** The item the parent clicked (its current text on the web page). */
  item: { question: string; answer: string; hint: string; criteria: string; sourceQuote: string };
  /** The other questions on the page. The new question must differ from all of them. */
  avoid: string[];
}

/**
 * similar_item_v1. Every value goes inside its own tag, so Claude reads it as data.
 * AVOID = one question per line ("- ..."), blank ones dropped, "(không có)" when none is left.
 */
export function similarItemText(template: string, input: SimilarItemPromptInput, ctx: PromptContext): string {
  return fillPrompt(template, { ...similarValues(input), ENGLISH_FOCUS: ctx.englishFocus });
}

/** The values of similar_item_v1 (also used by review_variants_v1). */
function similarValues(input: SimilarItemPromptInput): Record<string, string> {
  const avoid = input.avoid
    .map((q) => q.trim().replace(/\s+/g, " "))
    .filter((q) => q !== "")
    .map((q) => `- ${q}`)
    .join("\n");
  return {
    GRADE: String(input.grade),
    SUBJECT: subjectForPrompt(input.subject),
    LESSON_TITLE: ktIfBlank(input.lessonTitle, NONE),
    LESSON_TEXT: ktIfBlank(input.lessonText, NONE),
    QUESTION: ktIfBlank(input.item.question, NONE),
    ANSWER: ktIfBlank(input.item.answer, NONE),
    HINT: ktIfBlank(input.item.hint, NONE),
    CRITERIA: ktIfBlank(input.item.criteria, NONE),
    SOURCE_QUOTE: ktIfBlank(input.item.sourceQuote, NONE),
    AVOID: ktIfBlank(avoid, NONE),
  };
}

export interface ReviewVariantsPromptInput {
  grade: number;
  subject: string;
  lessonTitle: string;
  lessonText: string;
  /** The root item (review_items). */
  item: { question: string; answer: string; hint: string; criteria: string; sourceQuote: string };
  /** The root question and every variant of the item (also REJECTED). The new ones must differ from all. */
  avoid: string[];
  /** How many variants to ask for (1 to 3). */
  count: number;
}

/** review_variants_v1. Same placeholders as similar_item_v1 (without ENGLISH_FOCUS: English gets no variants), plus COUNT. */
export function reviewVariantsText(template: string, input: ReviewVariantsPromptInput): string {
  return fillPrompt(template, { ...similarValues(input), COUNT: String(input.count) });
}

const SUBJECT_NAMES: Record<string, string> = {
  TIENG_VIET: "Tiếng Việt",
  TOAN: "Toán",
  TU_NHIEN_XA_HOI: "Tự nhiên và Xã hội",
  KHOA_HOC: "Khoa học",
  LICH_SU_DIA_LI: "Lịch sử và Địa lí",
  DAO_DUC: "Đạo đức",
  TIENG_ANH: "Tiếng Anh",
  KHAC: "Môn khác",
};

/** The subject as Vietnamese words: Claude reads them better than the enum name. */
export function subjectForPrompt(subject: string): string {
  const name = SUBJECT_NAMES[subject];
  if (name === undefined) throw new Error("Unknown subject");
  return name;
}
