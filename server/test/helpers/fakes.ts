// Fakes for Worker bindings and helpers to mount one router in a test app.
import { Hono } from "hono";
import type { Hono as HonoType } from "hono";
import type { Db } from "../../src/worker/db/client";
import type { AppEnv, DeviceCtx, Env, WebSessionCtx } from "../../src/worker/env";

/** In-memory KV with the methods we use (get/put/delete). */
export class FakeKv {
  readonly data = new Map<string, string>();
  async get(key: string): Promise<string | null> {
    return this.data.get(key) ?? null;
  }
  /** expirationTtl of each put that had one (the fake does not expire keys). */
  readonly ttl = new Map<string, number>();
  async put(key: string, value: string, options?: { expirationTtl?: number }): Promise<void> {
    this.data.set(key, value);
    if (options?.expirationTtl !== undefined) this.ttl.set(key, options.expirationTtl);
    else this.ttl.delete(key);
  }
  async delete(key: string): Promise<void> {
    this.data.delete(key);
  }
}

/** In-memory R2 with the methods we use (put/get/head/delete). */
export class FakeR2 {
  readonly objects = new Map<string, { bytes: Uint8Array; contentType?: string }>();
  async put(key: string, value: ReadableStream | ArrayBuffer | Uint8Array | string, options?: { httpMetadata?: { contentType?: string } }) {
    const bytes =
      typeof value === "string"
        ? new TextEncoder().encode(value)
        : value instanceof Uint8Array
          ? value
          : value instanceof ArrayBuffer
            ? new Uint8Array(value)
            : new Uint8Array(await new Response(value).arrayBuffer());
    this.objects.set(key, { bytes, contentType: options?.httpMetadata?.contentType });
    return { key, size: bytes.byteLength };
  }
  async head(key: string) {
    const o = this.objects.get(key);
    return o ? { key, size: o.bytes.byteLength, httpMetadata: { contentType: o.contentType } } : null;
  }
  async get(key: string) {
    const o = this.objects.get(key);
    if (!o) return null;
    return {
      key,
      size: o.bytes.byteLength,
      httpMetadata: { contentType: o.contentType },
      body: new Response(o.bytes).body,
      arrayBuffer: async () => o.bytes.buffer.slice(o.bytes.byteOffset, o.bytes.byteOffset + o.bytes.byteLength),
    };
  }
  async delete(key: string) {
    this.objects.delete(key);
  }
}

export function fakeEnv(overrides: Partial<Env> = {}): Env & { HB_KV: FakeKv; PHOTOS: FakeR2 } {
  return {
    HYPERDRIVE: { connectionString: "postgres://unused" } as unknown as Hyperdrive,
    PHOTOS: new FakeR2(),
    HB_KV: new FakeKv(),
    ASSETS: { fetch: async () => new Response("asset") } as unknown as Fetcher,
    ANTHROPIC_API_KEY: "test-key",
    TELEGRAM_BOT_TOKEN: "test-bot",
    TELEGRAM_CHAT_ID: "123",
    GOOGLE_CLIENT_ID: "test-client-id.apps.googleusercontent.com",
    ALLOWED_EMAIL: "owner@example.com",
    IMAGE_URL_SECRET: "test-image-secret",
    PUBLIC_ORIGIN: "https://hb.example.workers.dev",
    AI_DAILY_CALL_LIMIT: "300",
    AI_MONTHLY_USD_LIMIT: "5",
    ...overrides,
  } as Env & { HB_KV: FakeKv; PHOTOS: FakeR2 };
}

/** ExecutionContext that keeps waitUntil promises, so a test can await them with `drain()`. */
export function fakeCtx() {
  const pending: Promise<unknown>[] = [];
  const ctx = {
    waitUntil: (p: Promise<unknown>) => {
      pending.push(p);
    },
    passThroughOnException: () => {},
    props: {},
  } as unknown as ExecutionContext;
  return { ctx, drain: async () => void (await Promise.allSettled(pending.splice(0))) };
}

export interface MountOptions {
  db: Db;
  now?: () => Date;
  device?: DeviceCtx;
  /** role defaults to "owner". */
  session?: Omit<WebSessionCtx, "role"> & { role?: WebSessionCtx["role"] };
  anthropic?: AppEnv["Variables"]["anthropic"];
}

/**
 * A test app with one router mounted at `path`, and the per-request values that index.ts and the
 * auth middleware would set. Use `app.request(url, init, env, ctx)`.
 */
export function mountForTest(routes: HonoType<AppEnv>, path: string, opts: MountOptions) {
  const app = new Hono<AppEnv>();
  app.use("*", async (c, next) => {
    c.set("db", opts.db);
    c.set("closeDb", async () => {});
    c.set("now", opts.now ?? (() => new Date()));
    if (opts.device) c.set("device", opts.device);
    if (opts.session) c.set("session", { role: "owner", ...opts.session });
    if (opts.anthropic) c.set("anthropic", opts.anthropic);
    await next();
  });
  app.route(path, routes);
  return app;
}
