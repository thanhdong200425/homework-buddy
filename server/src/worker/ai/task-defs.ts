// OWNER: server-ai. The 5 AI tasks (CONTRACT §5 table): kind, prompt, images in order, max_tokens,
// schema and result shape. Pure data and functions (no DB, no prompt files), so eval/ can use the
// same definitions as the Worker.
import type { z } from "zod";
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
} from "../../shared/api";
import type { AiKind } from "../../shared/api";
import { extractLessonText, gradeReviewText, gradeText, readSingleText, readText } from "./prompts";
import type { PromptName } from "./prompts";
import { SCHEMAS } from "./schemas";
import type { JsonSchema } from "./schemas";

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
  /** The text block (the filled prompt). */
  text: (template: string, req: Req) => string;
}

export type ReadInput = z.infer<typeof ReadRequest>;
export type ReadSingleInput = z.infer<typeof ReadSingleRequest>;
export type GradeInput = Omit<z.infer<typeof GradeRequest>, "taskId" | "type"> & { type: string };
export type ExtractLessonInput = z.infer<typeof ExtractLessonRequest>;
export type GradeReviewInput = z.infer<typeof GradeReviewRequest>;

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
  text: (t, req) => extractLessonText(t, req.photoIds.length, req.grade),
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
