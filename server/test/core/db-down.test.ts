// The whole Worker app (index.ts wiring) with Postgres down. Device auth uses the KV copy, so the
// kids can still upload photos and get AI answers. Routes that need Postgres answer 5xx, never 401
// (the tablet then retries later; its outbox keeps the data).
import type Anthropic from "@anthropic-ai/sdk";
import { Hono } from "hono";
import { sha256Hex } from "../../src/worker/auth/crypto";
import type { Db } from "../../src/worker/db/client";
import type { AppEnv } from "../../src/worker/env";
import { buildApp } from "../../src/worker/index";
import { fakeAnthropic, message, READ_RESULT } from "../ai/fake-anthropic";
import { createTestDb } from "../helpers/db";
import { fakeCtx, fakeEnv } from "../helpers/fakes";

const TOKEN = "dGhpcy1pcy1hLXRlc3QtdG9rZW4tb2YtMzItYnl0ZXM";
const DEVICE = { id: "0c4f2b8e-2f6e-4a8b-9a51-6a1f1f8f3b11", name: "Tab S10 FE" };
const NOW = new Date("2026-11-12T03:00:00Z");

let down: Db;

beforeAll(async () => {
  // A closed PGlite: every query fails with a real driver error.
  const t = await createTestDb();
  await t.client.close();
  down = t.db;
}, 60_000);

beforeEach(() => {
  vi.spyOn(console, "warn").mockImplementation(() => {});
  vi.spyOn(console, "error").mockImplementation(() => {});
});
afterEach(() => {
  vi.restoreAllMocks();
});

/** buildApp() as in production; only db, clock and the Claude client come from the test. */
function appWith(anthropic: Anthropic) {
  const outer = new Hono<AppEnv>();
  outer.use("*", async (c, next) => {
    c.set("db", down);
    c.set("closeDb", async () => {});
    c.set("now", () => NOW);
    c.set("anthropic", anthropic);
    await next();
  });
  outer.route("/", buildApp());
  return outer;
}

async function envWithKvDevice() {
  const env = fakeEnv();
  env.HB_KV.data.set(`dev:${await sha256Hex(TOKEN)}`, JSON.stringify(DEVICE));
  return env;
}

async function request(app: Hono<AppEnv>, path: string, init: RequestInit, env: ReturnType<typeof fakeEnv>) {
  const { ctx, drain } = fakeCtx();
  const headers = { Authorization: `Bearer ${TOKEN}`, ...(init.headers as Record<string, string> | undefined) };
  const res = await app.request(path, { ...init, headers }, env, ctx);
  const text = await res.text();
  await drain();
  return { status: res.status, text };
}

const json = (body: unknown): RequestInit => {
  const text = JSON.stringify(body);
  return { method: "POST", headers: { "Content-Type": "application/json", "Content-Length": String(text.length) }, body: text };
};

const photo: RequestInit = { method: "PUT", headers: { "Content-Type": "image/jpeg", "Content-Length": "4" }, body: "jpeg" };
const readBody = { taskId: crypto.randomUUID(), taskPhotoIds: ["t1", "t2"], answerPhotoIds: ["a1"], grade: 4 };
const pushBody = { installId: "22222222-2222-4222-8222-222222222222", appVersion: "2.0.0", rows: [] };
const decision = { kind: "lesson.reject", decisionId: "33333333-3333-4333-8333-333333333333", lessonId: "l1" };

describe("Postgres down, KV copy of the device present", () => {
  it("PUT /api/device/photos/:id stores the photo (R2 only)", async () => {
    const env = await envWithKvDevice();
    const { status } = await request(appWith(fakeAnthropic(() => message(READ_RESULT)).client), "/api/device/photos/t1", photo, env);

    expect(status).toBe(204);
    expect(env.PHOTOS.objects.has("photos/t1.jpg")).toBe(true);
  });

  it("POST /api/device/ai/read calls Claude and answers ok", async () => {
    const env = await envWithKvDevice();
    for (const id of ["t1", "t2", "a1"]) await env.PHOTOS.put(`photos/${id}.jpg`, "jpeg");
    const fake = fakeAnthropic(() => message(READ_RESULT));

    const { status, text } = await request(appWith(fake.client), "/api/device/ai/read", json(readBody), env);

    expect(status).toBe(200);
    expect(JSON.parse(text)).toMatchObject({ ok: true, result: READ_RESULT });
    expect(fake.calls).toHaveLength(1);
  });

  it("GET /api/device/sync/pull with an unchanged KV head needs no Postgres", async () => {
    const env = await envWithKvDevice();
    env.HB_KV.data.set("head", "5");

    const { status, text } = await request(appWith(fakeAnthropic(() => message(READ_RESULT)).client), "/api/device/sync/pull?after=5", { method: "GET" }, env);

    expect(status).toBe(200);
    expect(JSON.parse(text)).toEqual({ changes: [], cursor: 5 });
  });

  it("routes that need Postgres answer 5xx, never 401", async () => {
    const env = await envWithKvDevice();
    env.HB_KV.data.set("head", "9");
    const app = appWith(fakeAnthropic(() => message(READ_RESULT)).client);
    const cases: [string, RequestInit][] = [
      ["/api/device/sync/push", json(pushBody)],
      ["/api/device/sync/pull?after=5", { method: "GET" }], // head 9 > 5: reads change_feed
      ["/api/device/decisions", json(decision)],
      ["/api/device/bootstrap", { method: "GET" }],
    ];
    for (const [path, init] of cases) {
      const { status, text } = await request(app, path, init, env);
      expect(status, path).toBeGreaterThanOrEqual(500);
      expect(JSON.parse(text), path).toMatchObject({ code: "INTERNAL" });
    }
  });
});

describe("Postgres down, no KV copy", () => {
  it("every device route answers 503 AI_BUSY (never 401), and Claude is not called", async () => {
    const fake = fakeAnthropic(() => message(READ_RESULT));
    const app = appWith(fake.client);
    for (const [path, init] of [
      ["/api/device/photos/t1", photo],
      ["/api/device/ai/read", json(readBody)],
      ["/api/device/sync/pull?after=5", { method: "GET" }],
    ] as [string, RequestInit][]) {
      const env = fakeEnv();
      const { status, text } = await request(app, path, init, env);
      expect(status, path).toBe(503);
      expect(JSON.parse(text), path).toMatchObject({ code: "AI_BUSY" });
      expect(env.PHOTOS.objects.size).toBe(0);
    }
    expect(fake.calls).toHaveLength(0);
  });
});
