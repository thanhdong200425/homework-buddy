// OWNER: server-ai. The 6 prompt files (copies of app/src/main/assets/prompts/, unchanged),
// bundled into the Worker as text. eval/ reads the same files from disk instead (tsx has no "?raw").
import extractLesson from "./prompts/extract_lesson_v1.md?raw";
import gradeReview from "./prompts/grade_review_v1.md?raw";
import grade from "./prompts/grade_v1.md?raw";
import readSingle from "./prompts/read_single_v1.md?raw";
import read from "./prompts/read_v1.md?raw";
import system from "./prompts/system_child_safety.md?raw";
import type { PromptName } from "./prompts";

export const PROMPT_TEXT: Record<PromptName, string> = {
  system_child_safety: system,
  read_v1: read,
  read_single_v1: readSingle,
  grade_v1: grade,
  extract_lesson_v1: extractLesson,
  grade_review_v1: gradeReview,
};
