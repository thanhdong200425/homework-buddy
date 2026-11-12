// OWNER: server-sync. Mounted at /api/device: POST /sync/push, GET /sync/pull, POST /decisions.
import { Hono } from "hono";
import type { AppEnv } from "../env";

export const syncRoutes = new Hono<AppEnv>();
