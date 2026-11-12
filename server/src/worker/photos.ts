// OWNER: server-core. Stub from the contract step; replace the bodies.
import { Hono } from "hono";
import type { AppEnv, Env } from "./env";

/** Mounted at /api/device: PUT /photos/:id */
export const devicePhotoRoutes = new Hono<AppEnv>();
/** Mounted at /: GET /img/:id/:exp/:sig (for Claude only, no auth, signature checked) */
export const imageRoutes = new Hono<AppEnv>();
/** Mounted at /api/web: GET /photos/:id */
export const webPhotoRoutes = new Hono<AppEnv>();

/** `${env.PUBLIC_ORIGIN}/img/<id>/<exp>/<sig>`, valid 10 minutes from now. */
export async function signedImageUrl(_env: Env, _photoId: string, _now: Date): Promise<string> {
  throw new Error("signedImageUrl: not implemented");
}

/** True when photos/<id>.jpg exists in R2. */
export async function photoExists(_env: Env, _photoId: string): Promise<boolean> {
  throw new Error("photoExists: not implemented");
}
