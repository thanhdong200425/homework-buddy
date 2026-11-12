// OWNER: server-core. Stub from the contract step; replace the bodies.
import type { MiddlewareHandler } from "hono";
import type { AppEnv } from "../env";

/** /api/device/*: `Authorization: Bearer <token>`, SHA-256 lookup in devices, sets c.var.device. */
export const requireDevice: MiddlewareHandler<AppEnv> = async () => {
  throw new Error("requireDevice: not implemented");
};

/** /api/web/* (not /api/web/auth/*): session cookie, CSRF check on writes, sets c.var.session. */
export const requireWebSession: MiddlewareHandler<AppEnv> = async () => {
  throw new Error("requireWebSession: not implemented");
};
