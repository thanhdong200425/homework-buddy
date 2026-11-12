// OWNER: server-core. Mounted at /api/web/auth (no session needed).
import { Hono } from "hono";
import type { AppEnv } from "../env";

export const authRoutes = new Hono<AppEnv>();
