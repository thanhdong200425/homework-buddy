// OWNER: server-core. Photo upload, signed image URLs for Claude, photos for the web (CONTRACT §4).
// The Worker never reads image bytes (10 ms CPU limit): bodies are streamed into and out of R2.
import { eq } from "drizzle-orm";
import { Hono } from "hono";
import { base64url, fromBase64url } from "./auth/crypto";
import { lessonPages } from "./db/schema";
import type { AppEnv, Env } from "./env";
import { fail } from "./http/errors";

const PHOTO_ID = /^[A-Za-z0-9_-]{1,64}$/;
const MAX_PHOTO_BYTES = 8_388_608; // 8 MB
const URL_LIFETIME_SECONDS = 600;

/** R2 key of a photo. */
export function photoKey(photoId: string): string {
  return `photos/${photoId}.jpg`;
}

/** Mounted at /api/device: PUT /photos/:id */
export const devicePhotoRoutes = new Hono<AppEnv>();
/** Mounted at /: GET /img/:id/:exp/:sig (for Claude only, no auth, signature checked) */
export const imageRoutes = new Hono<AppEnv>();
/** Mounted at /api/web: GET /photos/:id */
export const webPhotoRoutes = new Hono<AppEnv>();

devicePhotoRoutes.put("/photos/:id", async (c) => {
  const id = c.req.param("id");
  if (!PHOTO_ID.test(id)) return fail(c, "INVALID_BODY", "Bad photo id");
  if (mediaType(c.req.header("Content-Type")) !== "image/jpeg") {
    return fail(c, "INVALID_BODY", "Content-Type must be image/jpeg");
  }
  const length = contentLength(c.req.header("Content-Length"));
  if (length === null) return fail(c, "INVALID_BODY", "Content-Length is required");
  if (length < 1 || length > MAX_PHOTO_BYTES) return fail(c, "INVALID_BODY", "Photo must be 1 byte to 8 MB");
  const body = c.req.raw.body;
  if (!body) return fail(c, "INVALID_BODY", "Empty body");

  // Stream straight into R2. The same id again overwrites the object.
  await c.env.PHOTOS.put(photoKey(id), body, { httpMetadata: { contentType: "image/jpeg" } });
  return c.body(null, 204);
});

imageRoutes.get("/img/:id/:exp/:sig", async (c) => {
  const { id, exp, sig } = c.req.param();
  // index.ts sets `now` only for /api/*, so this route has its own fallback.
  const now = (c.get("now") as (() => Date) | undefined)?.() ?? new Date();
  if (!(await signatureOk(c.env, id, exp, sig, now))) return fail(c, "FORBIDDEN", "Bad or expired image link");
  return (await streamPhoto(c.env, id, "no-store")) ?? fail(c, "NOT_FOUND", "No such photo");
});

webPhotoRoutes.get("/photos/:id", async (c) => {
  const id = c.req.param("id");
  if (!PHOTO_ID.test(id)) return fail(c, "NOT_FOUND", "No such photo");
  // Grok Bot (CONTRACT.md §21) sees lesson page photos only, never check-session (homework) photos.
  if (c.var.session?.role === "bot") {
    const [page] = await c.var.db.select({ id: lessonPages.id }).from(lessonPages).where(eq(lessonPages.id, id)).limit(1);
    if (!page) return fail(c, "FORBIDDEN", "Not for the bot");
  }
  // R2 lifecycle deletes photos after 90 days: then this is a 404 and the web shows "Ảnh đã hết hạn".
  return (await streamPhoto(c.env, id, "private, max-age=3600")) ?? fail(c, "NOT_FOUND", "No such photo");
});

/** `${env.PUBLIC_ORIGIN}/img/<id>/<exp>/<sig>`, valid 10 minutes from now. */
export async function signedImageUrl(env: Env, photoId: string, now: Date): Promise<string> {
  const exp = Math.floor(now.getTime() / 1000) + URL_LIFETIME_SECONDS;
  const key = await hmacKey(env.IMAGE_URL_SECRET);
  const sig = await crypto.subtle.sign("HMAC", key, signedText(photoId, exp));
  const origin = env.PUBLIC_ORIGIN.replace(/\/+$/, "");
  return `${origin}/img/${photoId}/${exp}/${base64url(new Uint8Array(sig))}`;
}

/** True when photos/<id>.jpg exists in R2. */
export async function photoExists(env: Env, photoId: string): Promise<boolean> {
  if (!PHOTO_ID.test(photoId)) return false;
  return (await env.PHOTOS.head(photoKey(photoId))) !== null;
}

/** The R2 object as a streamed JPEG answer, or null when it is gone. */
async function streamPhoto(env: Env, id: string, cacheControl: string): Promise<Response | null> {
  const object = await env.PHOTOS.get(photoKey(id));
  if (!object) return null;
  return new Response(object.body, {
    headers: { "Content-Type": "image/jpeg", "Cache-Control": cacheControl },
  });
}

/** exp must be in the future and sig must be our HMAC of "<id>.<exp>". */
async function signatureOk(env: Env, id: string, exp: string, sig: string, now: Date): Promise<boolean> {
  if (!PHOTO_ID.test(id) || !/^\d{1,12}$/.test(exp)) return false;
  const expSeconds = Number(exp);
  if (expSeconds < Math.floor(now.getTime() / 1000)) return false;
  const sigBytes = fromBase64url(sig);
  if (!sigBytes || sigBytes.byteLength !== 32) return false;
  // Only the one canonical spelling: the last base64url character has 2 unused bits, so 4 spellings
  // decode to the same bytes. Not a security hole (same HMAC), but one URL per signature is cleaner.
  if (base64url(sigBytes) !== sig) return false;
  // crypto.subtle.verify compares in constant time.
  return crypto.subtle.verify("HMAC", await hmacKey(env.IMAGE_URL_SECRET), sigBytes, signedText(id, expSeconds));
}

function signedText(id: string, exp: number): Uint8Array {
  return new TextEncoder().encode(`${id}.${exp}`);
}

function hmacKey(secret: string): Promise<CryptoKey> {
  return crypto.subtle.importKey("raw", new TextEncoder().encode(secret), { name: "HMAC", hash: "SHA-256" }, false, [
    "sign",
    "verify",
  ]);
}

/** "image/jpeg; charset=x" → "image/jpeg". */
function mediaType(header: string | undefined): string {
  return (header ?? "").split(";")[0]!.trim().toLowerCase();
}

/** A plain decimal Content-Length, or null when it is missing or not a number. */
function contentLength(header: string | undefined): number | null {
  if (header === undefined || !/^\d{1,10}$/.test(header.trim())) return null;
  return Number(header.trim());
}
