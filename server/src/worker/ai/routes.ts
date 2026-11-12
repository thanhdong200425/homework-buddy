// OWNER: server-ai. Mounted at /api/device/ai: read, read-single, grade, extract-lesson, grade-review.
import { Hono } from "hono";
import type { AppEnv } from "../env";

export const aiRoutes = new Hono<AppEnv>();
