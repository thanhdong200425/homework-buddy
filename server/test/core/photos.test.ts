import { Hono } from "hono";
import type { Db } from "../../src/worker/db/client";
import type { AppEnv } from "../../src/worker/env";
import { devicePhotoRoutes, imageRoutes, photoExists, signedImageUrl, webPhotoRoutes } from "../../src/worker/photos";
import { fakeEnv, mountForTest } from "../helpers/fakes";
import { throwingDb } from "./rows";

const db: Db = throwingDb(); // Photo routes never touch Postgres.
const device = { id: "00000000-0000-4000-8000-000000000001", name: "Tab" };
const JPEG = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 1, 2, 3, 0xff, 0xd9]);

function put(id: string, o: { body?: BodyInit | null; type?: string; length?: string | null } = {}) {
  const headers = new Headers({ "Content-Type": o.type ?? "image/jpeg" });
  const body = o.body === undefined ? JPEG : o.body;
  const length = o.length === undefined ? String(JPEG.byteLength) : o.length;
  if (length !== null) headers.set("Content-Length", length);
  return new Request(`http://worker/api/device/photos/${id}`, {
    method: "PUT",
    headers,
    body,
    ...(body instanceof ReadableStream ? { duplex: "half" } : {}),
  } as RequestInit);
}

const stream = (bytes: Uint8Array) => new Response(bytes).body!;

describe("PUT /api/device/photos/:id", () => {
  const app = mountForTest(devicePhotoRoutes, "/api/device", { db, device });

  it("streams the body into R2 and answers 204; the same id overwrites", async () => {
    const env = fakeEnv();
    const putSpy = vi.spyOn(env.PHOTOS, "put");
    const res = await app.request(put("p_1-A"), undefined, env);
    expect(res.status).toBe(204);
    // The Worker passes the stream on; it never reads the bytes itself.
    expect(putSpy.mock.calls[0]![1]).toBeInstanceOf(ReadableStream);
    expect(env.PHOTOS.objects.get("photos/p_1-A.jpg")).toEqual({ bytes: JPEG, contentType: "image/jpeg" });

    const second = new Uint8Array([0xff, 0xd8, 9, 9]);
    const again = await app.request(put("p_1-A", { body: second, length: "4" }), undefined, env);
    expect(again.status).toBe(204);
    expect(env.PHOTOS.objects.get("photos/p_1-A.jpg")!.bytes).toEqual(second);
    expect(env.PHOTOS.objects.size).toBe(1);
  });

  it.each([
    ["no Content-Length", put("p1", { body: stream(JPEG), length: null })],
    ["Content-Length over 8 MB", put("p1", { length: "8388609" })],
    ["Content-Length not a number", put("p1", { length: "12abc" })],
    ["Content-Length 0", put("p1", { body: null, length: "0" })],
    ["wrong Content-Type", put("p1", { type: "image/png" })],
    ["bad id (dot)", put("bad.id")],
    ["bad id (65 chars)", put("a".repeat(65))],
  ])("answers 400 INVALID_BODY for %s and stores nothing", async (_name, req) => {
    const env = fakeEnv();
    const res = await app.request(req, undefined, env);
    expect(res.status).toBe(400);
    expect(await res.json()).toMatchObject({ code: "INVALID_BODY" });
    expect(env.PHOTOS.objects.size).toBe(0);
  });

  it("accepts exactly 8 MB by Content-Length", async () => {
    const env = fakeEnv();
    const res = await app.request(put("p1", { length: "8388608" }), undefined, env);
    expect(res.status).toBe(204);
  });
});

describe("signedImageUrl and GET /img/:id/:exp/:sig", () => {
  const now = new Date("2026-11-12T03:00:00.500Z");
  let clock = now;
  const app = mountForTest(imageRoutes, "/", { db, now: () => clock });

  async function setup() {
    clock = now;
    const env = fakeEnv();
    await env.PHOTOS.put("photos/p1.jpg", JPEG, { httpMetadata: { contentType: "image/jpeg" } });
    return env;
  }
  const pathOf = (url: string) => new URL(url).pathname;

  it("builds PUBLIC_ORIGIN/img/<id>/<exp>/<sig> with exp = now + 600 s", async () => {
    const url = await signedImageUrl(fakeEnv(), "p1", now);
    const exp = Math.floor(now.getTime() / 1000) + 600;
    expect(url).toMatch(new RegExp(`^https://hb\\.example\\.workers\\.dev/img/p1/${exp}/[A-Za-z0-9_-]{43}$`));
  });

  it("streams the photo for a valid link", async () => {
    const env = await setup();
    const res = await app.request(pathOf(await signedImageUrl(env, "p1", now)), {}, env);
    expect(res.status).toBe(200);
    expect(res.headers.get("Content-Type")).toBe("image/jpeg");
    expect(res.headers.get("Cache-Control")).toBe("no-store");
    expect(new Uint8Array(await res.arrayBuffer())).toEqual(JPEG);
  });

  it("works without c.var.now (index.ts sets it only for /api/*)", async () => {
    const env = await setup();
    const bare = new Hono<AppEnv>().route("/", imageRoutes);
    const res = await bare.request(pathOf(await signedImageUrl(env, "p1", new Date())), {}, env);
    expect(res.status).toBe(200);
  });

  it("answers 403 after 10 minutes", async () => {
    const env = await setup();
    const path = pathOf(await signedImageUrl(env, "p1", now));
    clock = new Date(now.getTime() + 600_000);
    expect((await app.request(path, {}, env)).status).toBe(200);
    clock = new Date(now.getTime() + 601_000);
    const res = await app.request(path, {}, env);
    expect(res.status).toBe(403);
    expect(await res.json()).toMatchObject({ code: "FORBIDDEN" });
  });

  it("answers 403 for a bad signature, another id, another exp or another secret", async () => {
    const env = await setup();
    await env.PHOTOS.put("photos/p2.jpg", JPEG);
    const [, , id, exp, sig] = pathOf(await signedImageUrl(env, "p1", now)).split("/");
    const flipped = (sig![0] === "A" ? "B" : "A") + sig!.slice(1);
    // Same bytes, other spelling: flip one of the 2 unused low bits of the last character.
    const alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    const last = alphabet.indexOf(sig!.slice(-1));
    const sameBytes = sig!.slice(0, -1) + alphabet[last ^ 1];
    for (const path of [
      `/img/${id}/${exp}/${sameBytes}`,
      `/img/${id}/${exp}/${flipped}`,
      `/img/p2/${exp}/${sig}`,
      `/img/${id}/${Number(exp) + 60}/${sig}`,
      `/img/${id}/${exp}/not-base64!`,
      `/img/${id}/${exp}/${sig}x`,
    ]) {
      expect((await app.request(path, {}, env)).status).toBe(403);
    }
    const otherSecret = await signedImageUrl(fakeEnv({ IMAGE_URL_SECRET: "other" }), "p1", now);
    expect((await app.request(pathOf(otherSecret), {}, env)).status).toBe(403);
  });

  it("answers 404 for a valid link to a missing photo", async () => {
    const env = await setup();
    const res = await app.request(pathOf(await signedImageUrl(env, "gone", now)), {}, env);
    expect(res.status).toBe(404);
    expect(await res.json()).toMatchObject({ code: "NOT_FOUND" });
  });
});

describe("GET /api/web/photos/:id and photoExists", () => {
  const app = mountForTest(webPhotoRoutes, "/api/web", { db, session: { email: "owner@example.com" } });

  it("streams the photo with a private cache header", async () => {
    const env = fakeEnv();
    await env.PHOTOS.put("photos/p1.jpg", JPEG);
    const res = await app.request("/api/web/photos/p1", {}, env);
    expect(res.status).toBe(200);
    expect(res.headers.get("Content-Type")).toBe("image/jpeg");
    expect(res.headers.get("Cache-Control")).toBe("private, max-age=3600");
    expect(new Uint8Array(await res.arrayBuffer())).toEqual(JPEG);
  });

  it("answers 404 when the photo is gone (or the id is bad)", async () => {
    const env = fakeEnv();
    for (const path of ["/api/web/photos/gone", "/api/web/photos/bad.id"]) {
      const res = await app.request(path, {}, env);
      expect(res.status).toBe(404);
      expect(await res.json()).toMatchObject({ code: "NOT_FOUND" });
    }
  });

  it("photoExists checks R2 with head()", async () => {
    const env = fakeEnv();
    await env.PHOTOS.put("photos/p1.jpg", JPEG);
    expect(await photoExists(env, "p1")).toBe(true);
    expect(await photoExists(env, "p2")).toBe(false);
    expect(await photoExists(env, "../p1")).toBe(false);
  });
});
