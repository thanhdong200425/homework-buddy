// OWNER: server-core. Mounted at /api/device: GET /bootstrap (BootstrapAnswer).
import { Hono } from "hono";
import type { AppEnv } from "../env";

export const bootstrapRoutes = new Hono<AppEnv>();
