// OWNER: server-sync. Mounted at /api/web (session required): kids, history, stats, lessons, help,
// profiles, pin, devices, ai usage.
import { Hono } from "hono";
import type { AppEnv } from "../env";

export const webRoutes = new Hono<AppEnv>();
