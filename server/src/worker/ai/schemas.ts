// OWNER: server-ai. Static JSON schemas for structured outputs. Copies of JsonSchemas.read,
// JsonSchemas.grade, LessonJsonSchemas.extract and LessonJsonSchemas.reviewGrade (Kotlin):
// same property order, every field in "required", additionalProperties = false.
// similar_item.json (= SimilarItem in api.ts) and review_variants.json (CONTRACT.md §18) are server-only:
// the tablet never runs those tasks.
// Why static files: no zod → JSON schema conversion per request (Worker CPU limit).
import extractLesson from "./schemas/extract_lesson.json";
import gradeReview from "./schemas/grade_review.json";
import grade from "./schemas/grade.json";
import read from "./schemas/read.json";
import reviewVariants from "./schemas/review_variants.json";
import similarItem from "./schemas/similar_item.json";

export type JsonSchema = { [key: string]: unknown };

export const SCHEMAS = {
  read: read as JsonSchema,
  grade: grade as JsonSchema,
  extractLesson: extractLesson as JsonSchema,
  gradeReview: gradeReview as JsonSchema,
  similarItem: similarItem as JsonSchema,
  reviewVariants: reviewVariants as JsonSchema,
};
