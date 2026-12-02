// OWNER: server-ai. The prompt files, bundled into the Worker as text. The first 6 are copies of the
// tablet's v1 prompts. similar_item_v1 and grade_review_similar_v1 are server-only (CONTRACT.md §16),
// grade_review_en_v1 too (§19).
// eval/ reads the same files from disk instead (tsx has no "?raw").
import extractLesson from "./prompts/extract_lesson_v1.md?raw";
import gradeReviewEn from "./prompts/grade_review_en_v1.md?raw";
import gradeReviewSimilar from "./prompts/grade_review_similar_v1.md?raw";
import gradeReview from "./prompts/grade_review_v1.md?raw";
import grade from "./prompts/grade_v1.md?raw";
import generateReviewItems from "./prompts/generate_review_items_v1.md?raw";
import readSingle from "./prompts/read_single_v1.md?raw";
import reviewVariants from "./prompts/review_variants_v1.md?raw";
import read from "./prompts/read_v1.md?raw";
import similarItem from "./prompts/similar_item_v1.md?raw";
import system from "./prompts/system_child_safety.md?raw";
import type { PromptName } from "./prompts";

export const PROMPT_TEXT: Record<PromptName, string> = {
  system_child_safety: system,
  read_v1: read,
  read_single_v1: readSingle,
  grade_v1: grade,
  extract_lesson_v1: extractLesson,
  grade_review_v1: gradeReview,
  grade_review_en_v1: gradeReviewEn,
  similar_item_v1: similarItem,
  grade_review_similar_v1: gradeReviewSimilar,
  generate_review_items_v1: generateReviewItems,
  review_variants_v1: reviewVariants,
};
