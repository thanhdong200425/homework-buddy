// OWNER: server-ai. The AI tasks (CONTRACT §5 table, and §16 for SIMILAR_ITEM and the similar
// grade-review prompt): kind, prompt, images in order, max_tokens, schema and result shape.
// Pure data and functions (no DB, no prompt files), so eval/ can use the same definitions as the Worker.
import { z } from "zod";
import {
  ExtractLessonRequest,
  GradeRequest,
  GradeResult,
  GradeReviewRequest,
  LessonExtractRaw,
  ReadRequest,
  ReadResult,
  ReadSingleRequest,
  ReviewGrade,
  SimilarItem,
} from "../../shared/api";
import type { AiKind } from "../../shared/api";
import {
  extractLessonText,
  fillPrompt,
  gradeReviewText,
  gradeText,
  readSingleText,
  readText,
  reviewVariantsText,
  similarItemText,
  subjectForPrompt,
} from "./prompts";
import type { PromptContext, PromptName, ReviewVariantsPromptInput, SimilarItemPromptInput } from "./prompts";
import { SCHEMAS } from "./schemas";
import type { JsonSchema } from "./schemas";

export type { EnglishFocus, PromptContext } from "./prompts";

export interface TaskDef<Req, Res> {
  kind: z.infer<typeof AiKind>;
  /** Also the prompt version stored in ai_calls.prompt_version. */
  prompt: PromptName;
  maxTokens: number;
  schema: JsonSchema;
  /** What Claude must return (checked with zod after JSON.parse). */
  result: z.ZodType<Res>;
  /** Photo ids in the order Claude sees the images. */
  photoIds: (req: Req) => string[];
  /**
   * The text block (the filled prompt). ctx = values from the Worker config (tasks.ts promptContext).
   * Most tasks do not need ctx and leave it out.
   */
  text: (template: string, req: Req, ctx: PromptContext) => string;
}

export type ReadInput = z.infer<typeof ReadRequest>;
export type ReadSingleInput = z.infer<typeof ReadSingleRequest>;
export type GradeInput = Omit<z.infer<typeof GradeRequest>, "taskId" | "type"> & { type: string };
export type ExtractLessonInput = z.infer<typeof ExtractLessonRequest>;
export type GradeReviewInput = z.infer<typeof GradeReviewRequest>;
export type SimilarItemInput = SimilarItemPromptInput;

// Thinking tokens count inside max_tokens, so these leave room above the JSON size (HomeworkAi.kt).
export const READ_TASK: TaskDef<ReadInput, ReadResult> = {
  kind: "READ",
  prompt: "read_v1",
  maxTokens: 12_000,
  schema: SCHEMAS.read,
  result: ReadResult,
  // Task images come first, as the prompt says.
  photoIds: (req) => [...req.taskPhotoIds, ...req.answerPhotoIds],
  text: (t, req) => readText(t, req.taskPhotoIds.length, req.answerPhotoIds.length, req.grade),
};

export const READ_SINGLE_TASK: TaskDef<ReadSingleInput, ReadResult> = {
  kind: "READ_SINGLE",
  prompt: "read_single_v1",
  maxTokens: 6_000,
  schema: SCHEMAS.read,
  result: ReadResult,
  photoIds: (req) => [req.photoId],
  text: (t, req) => readSingleText(t, req.label, req.type, req.taskText, req.grade),
};

export const GRADE_TASK: TaskDef<GradeInput, GradeResult> = {
  kind: "GRADE",
  prompt: "grade_v1",
  maxTokens: 4_000,
  schema: SCHEMAS.grade,
  result: GradeResult,
  photoIds: () => [],
  text: (t, req) => gradeText(t, req.grade, req.type, req.taskText, req.passageText, req.answer),
};

// Up to 4 pages of copied text (about 2,000 words) plus up to 8 items, plus thinking.
export const EXTRACT_LESSON_TASK: TaskDef<ExtractLessonInput, LessonExtractRaw> = {
  kind: "EXTRACT_LESSON",
  prompt: "extract_lesson_v1",
  maxTokens: 16_000,
  schema: SCHEMAS.extractLesson,
  result: LessonExtractRaw,
  // Pages in the order the child took them.
  photoIds: (req) => [...req.photoIds],
  text: (t, req, ctx) => extractLessonText(t, req.photoIds.length, req.grade, ctx),
};

// The answer is 3 short fields. The lesson text is input, so it does not count here.
export const GRADE_REVIEW_TASK: TaskDef<GradeReviewInput, ReviewGrade> = {
  kind: "GRADE_REVIEW",
  prompt: "grade_review_v1",
  maxTokens: 3_000,
  schema: SCHEMAS.gradeReview,
  result: ReviewGrade,
  photoIds: () => [],
  text: (t, req) => gradeReviewText(t, req),
};

/**
 * Same task, kind and schema as GRADE_REVIEW_TASK, another prompt: for an item with origin SIMILAR
 * (CONTRACT.md §16). Its numbers or words can differ from the lesson text, so the v1 prompt could
 * answer CANNOT_GRADE too often.
 */
export const GRADE_REVIEW_SIMILAR_TASK: TaskDef<GradeReviewInput, ReviewGrade> = {
  ...GRADE_REVIEW_TASK,
  prompt: "grade_review_similar_v1",
};

/**
 * Same task, kind and schema as GRADE_REVIEW_TASK, another prompt: for an English item (CONTRACT.md §19).
 * The prompt knows the answer source, because spelling counts only for a typed answer.
 */
export const GRADE_REVIEW_EN_TASK: TaskDef<GradeReviewInput, ReviewGrade> = {
  ...GRADE_REVIEW_TASK,
  prompt: "grade_review_en_v1",
};

/**
 * grade-review:
 * - English (TIENG_ANH) → the English prompt, also for a SIMILAR item.
 * - Else the similar prompt only when the tablet says so. Missing (an older app) = v1.
 */
export function gradeReviewTaskFor(req: GradeReviewInput): TaskDef<GradeReviewInput, ReviewGrade> {
  if (req.subject === "TIENG_ANH") return GRADE_REVIEW_EN_TASK;
  return req.similar === true ? GRADE_REVIEW_SIMILAR_TASK : GRADE_REVIEW_TASK;
}

/**
 * What Claude must return for SIMILAR_ITEM: the 4 texts trimmed, question and answer not empty.
 * Why a check here and not only in runSimilarItem: an empty answer then counts as AI_BAD_RESPONSE in
 * ai_calls (ok = false), so a retry with the same taskId calls Claude again instead of answering
 * the saved empty item.
 */
export const SimilarItemChecked: z.ZodType<SimilarItem> = SimilarItem.transform((it) => ({
  question: it.question.trim(),
  answer: it.answer.trim(),
  hint: it.hint.trim(),
  criteria: it.criteria.trim(),
})).refine((it) => it.question !== "" && it.answer !== "", "empty question or answer");

// One short item (4 fields) plus thinking: the math rule asks Claude to compute and check again.
export const SIMILAR_ITEM_TASK: TaskDef<SimilarItemInput, SimilarItem> = {
  kind: "SIMILAR_ITEM",
  prompt: "similar_item_v1",
  maxTokens: 4_000,
  schema: SCHEMAS.similarItem,
  result: SimilarItemChecked,
  photoIds: () => [],
  text: (t, req, ctx) => similarItemText(t, req, ctx),
};

export interface GenerateReviewInput {
  grade: number;
  subject: string;
  photoIds: string[];
  prompt: string;
  existingQuestions: string[];
  limit: number;
}

/** At most 8 items, the same limit as WebGenerateReviewRequest.limit. */
export const MAX_GENERATED_ITEMS = 8;

/**
 * What Claude must return for GENERATE_REVIEW_ITEMS: a list of items. Each item gets the
 * SimilarItemChecked check on its own.
 * - Drop an item with an empty question or answer, and keep the others.
 * - Keep only the first MAX_GENERATED_ITEMS items (the JSON schema has no maxItems).
 * - Why: one bad item must not throw away the good items of a paid call.
 * - An answer with zero good items is still ok: the editor then says that the AI made no question.
 */
export const GeneratedItemsChecked: z.ZodType<{ items: SimilarItem[] }> = z.object({
  items: z.array(z.unknown()).transform((items) =>
    items
      .flatMap((item) => {
        const checked = SimilarItemChecked.safeParse(item);
        return checked.success ? [checked.data] : [];
      })
      .slice(0, MAX_GENERATED_ITEMS),
  ),
});

export const GENERATE_REVIEW_ITEMS_TASK: TaskDef<GenerateReviewInput, { items: SimilarItem[] }> = {
  kind: "GENERATE_REVIEW_ITEMS",
  prompt: "generate_review_items_v1",
  maxTokens: 8_000,
  schema: {
    type: "object",
    additionalProperties: false,
    required: ["items"],
    properties: { items: { type: "array", items: SCHEMAS.similarItem } },
  },
  result: GeneratedItemsChecked,
  photoIds: (req) => req.photoIds,
  text: (template, req, ctx) => fillPrompt(template, {
    LIMIT: String(req.limit),
    GRADE: String(req.grade),
    SUBJECT: subjectForPrompt(req.subject),
    SOURCE: req.photoIds.length > 0 ? "Dựa vào nội dung học trong các ảnh đính kèm." : "Tạo câu dựa vào hướng dẫn của anh/chị.",
    PROMPT: JSON.stringify(req.prompt),
    EXISTING: JSON.stringify(req.existingQuestions),
    ENGLISH_FOCUS: ctx.englishFocus,
  }),
};

// ---------------------------------------------------------------------------------------------
// REVIEW_VARIANTS (CONTRACT.md §18): new questions of the same kind as a review item, made by the cron.
// ---------------------------------------------------------------------------------------------

export type ReviewVariantsInput = ReviewVariantsPromptInput;

/** One variant from Claude. expression = the math calculation, or "" (other subjects, or not one calculation). */
export const VariantRaw = SimilarItem.extend({ expression: z.string() });
export type VariantRaw = z.infer<typeof VariantRaw>;

/** At most 3 variants per call (the prompt asks for 1 to 3). */
export const MAX_VARIANTS_PER_CALL = 3;

/**
 * What Claude must return for REVIEW_VARIANTS. Like GeneratedItemsChecked:
 * - Trim every text. Drop a variant with an empty question or answer, keep the others.
 * - Keep only the first MAX_VARIANTS_PER_CALL variants (the JSON schema has no maxItems).
 * - Why: one bad variant must not throw away the good ones of a paid call. Zero good variants is
 *   still ok: generateVariants counts it as a failed try.
 */
export const VariantsChecked: z.ZodType<{ variants: VariantRaw[] }> = z.object({
  variants: z.array(z.unknown()).transform((variants) =>
    variants
      .flatMap((variant) => {
        const parsed = VariantRaw.safeParse(variant);
        if (!parsed.success) return [];
        const v = parsed.data;
        const checked = {
          question: v.question.trim(),
          answer: v.answer.trim(),
          hint: v.hint.trim(),
          criteria: v.criteria.trim(),
          expression: v.expression.trim(),
        };
        return checked.question !== "" && checked.answer !== "" ? [checked] : [];
      })
      .slice(0, MAX_VARIANTS_PER_CALL),
  ),
});

// Up to 3 short items with a calculation, plus thinking (the math rule asks Claude to compute twice).
export const REVIEW_VARIANTS_TASK: TaskDef<ReviewVariantsInput, { variants: VariantRaw[] }> = {
  kind: "REVIEW_VARIANTS",
  prompt: "review_variants_v1",
  maxTokens: 6_000,
  schema: SCHEMAS.reviewVariants,
  result: VariantsChecked,
  photoIds: () => [],
  text: (t, req) => reviewVariantsText(t, req),
};
