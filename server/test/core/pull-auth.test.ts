// KV-first device auth for GET /api/device/sync/pull only (CONTRACT §2, §8), through the real
// index.ts wiring (buildApp). Main goal: a pull with nothing new makes no Postgres query and opens
// no Postgres connection, so Neon can sleep while the app is open. Every other device route still
// reads Postgres first.
import type Anthropic from "@anthropic-ai/sdk";
import { eq, sql } from "drizzle-orm";
import { Hono } from "hono";
import { createServer, type AddressInfo, type Socket } from "node:net";
import { sha256Hex } from "../../src/worker/auth/crypto";
import { DEVICE_KV_TTL_S } from "../../src/worker/auth/device-cache";
import { revokeDevice } from "../../src/worker/auth/devices";
import { createDb, type Db } from "../../src/worker/db/client";
import { devices } from "../../src/worker/db/schema";
import type { AppEnv } from "../../src/worker/env";
import { buildApp } from "../../src/worker/index";
import { fakeAnthropic, message, READ_RESULT } from "../ai/fake-anthropic";
import { fakeCtx, fakeEnv } from "../helpers/fakes";
import { freshDb } from "./rows";

const TOKEN = "dGhpcy1pcy1hLXRlc3QtdG9rZW4tb2YtMzItYnl0ZXM";
const NAME = "Tab S10 FE";
/** 10:00 in Vietnam. */
const NOW = new Date("2026-11-12T03:00:00Z");
const REVOKED_AT = new Date("2026-11-12T02:00:00Z");
/** 09:30 in Vietnam: the same Vietnam day as NOW, so NOW is not the first request of the day. */
const EARLIER_TODAY = new Date("2026-11-12T02:30:00Z");
/** 10 s before NOW: inside the once-per-minute last_seen_at rule. */
const JUST_NOW = new Date("2026-11-12T02:59:50Z");

type TestEnv = ReturnType<typeof fakeEnv>;

let base: Db;
let warn: ReturnType<typeof vi.spyOn>;

beforeEach(async () => {
  base = await freshDb();
  warn = vi.spyOn(console, "warn").mockImplementation(() => {});
  vi.spyOn(console, "error").mockImplementation(() => {});
});
afterEach(() => {
  vi.restoreAllMocks();
});

async function addDevice(revokedAt: Date | null = null): Promise<string> {
  const [row] = await base
    .insert(devices)
    .values({ name: NAME, tokenHash: await sha256Hex(TOKEN), revokedAt })
    .returning({ id: devices.id });
  return row!.id;
}

const kvKey = async () => `dev:${await sha256Hex(TOKEN)}`;

/** An env whose KV has the copy of TOKEN's device and the given head. */
async function envWithKv(device: { id: string; name: string } | null, head: string | null) {
  const env = fakeEnv();
  if (device) env.HB_KV.data.set(await kvKey(), JSON.stringify(device));
  if (head !== null) env.HB_KV.data.set("head", head);
  return env;
}

/**
 * The real db, but it notes every use (select, update, execute, transaction, ...).
 * An empty `used` = the request did not touch Postgres at all.
 */
function counting(db: Db) {
  const used: string[] = [];
  const proxy = new Proxy(db, {
    get(target, prop, receiver) {
      used.push(String(prop));
      return Reflect.get(target, prop, receiver);
    },
  });
  return { db: proxy, used };
}

/** buildApp() as in production; only db, clock and the Claude client come from the test. */
function appWith(db: Db, anthropic: Anthropic = fakeAnthropic(() => message(READ_RESULT)).client) {
  const outer = new Hono<AppEnv>();
  outer.use("*", async (c, next) => {
    c.set("db", db);
    c.set("closeDb", async () => {});
    c.set("now", () => NOW);
    c.set("anthropic", anthropic);
    await next();
  });
  outer.route("/", buildApp());
  return outer;
}

async function request(app: Hono<AppEnv>, path: string, init: RequestInit, env: TestEnv) {
  const { ctx, drain } = fakeCtx();
  const headers = { Authorization: `Bearer ${TOKEN}`, ...(init.headers as Record<string, string> | undefined) };
  const res = await app.request(path, { ...init, headers }, env, ctx);
  const text = await res.text();
  await drain();
  return { status: res.status, body: text ? (JSON.parse(text) as Record<string, unknown>) : null };
}

const GET: RequestInit = { method: "GET" };
const pull = (app: Hono<AppEnv>, env: TestEnv, after = 5) => request(app, `/api/device/sync/pull?after=${after}`, GET, env);

const json = (body: unknown): RequestInit => {
  const text = JSON.stringify(body);
  return { method: "POST", headers: { "Content-Type": "application/json", "Content-Length": String(text.length) }, body: text };
};
const pushBody = { installId: "22222222-2222-4222-8222-222222222222", appVersion: "2.0.0", rows: [] };

const lastSeen = async (id: string) =>
  (await base.select({ t: devices.lastSeenAt }).from(devices).where(eq(devices.id, id)))[0]!.t;

const setLastSeen = (id: string, t: Date) => base.update(devices).set({ lastSeenAt: t }).where(eq(devices.id, id));

/** Every console.warn line as one string: no token and no full token hash. */
const expectSafeLogs = async () => {
  const text = JSON.stringify(warn.mock.calls);
  expect(text).not.toContain(TOKEN);
  expect(text).not.toContain(await sha256Hex(TOKEN));
};

/** A TCP server in place of Postgres: counts the connections that postgres.js opens. It never answers. */
async function countingPostgres() {
  const sockets = new Set<Socket>();
  let connected = () => {};
  const firstConnection = new Promise<void>((resolve) => (connected = resolve));
  const server = createServer((socket) => {
    sockets.add(socket);
    connected();
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address() as AddressInfo;
  return {
    url: `postgres://hb@127.0.0.1:${port}/hb`,
    connections: () => sockets.size,
    firstConnection,
    stop: async () => {
      for (const s of sockets) s.destroy();
      await new Promise((resolve) => server.close(resolve));
    },
  };
}

describe("pull: KV hit", () => {
  it("unchanged head → 200 and zero Postgres use (auth + pull), no last_seen_at write", async () => {
    const id = await addDevice();
    const env = await envWithKv({ id, name: NAME }, "5");
    const get = vi.spyOn(env.HB_KV, "get");
    const put = vi.spyOn(env.HB_KV, "put");
    const del = vi.spyOn(env.HB_KV, "delete");
    const { db, used } = counting(base);

    const res = await pull(appWith(db), env);

    expect(res).toEqual({ status: 200, body: { changes: [], cursor: 5 } });
    expect(used).toEqual([]);
    expect(await lastSeen(id)).toBeNull();
    // KV per pull: the device copy, then head + the PIN flag (pull.ts reads both). No writes.
    expect(get.mock.calls.map((call) => call[0])).toEqual([await kvKey(), "head", "pin_redact"]);
    expect(put).not.toHaveBeenCalled();
    expect(del).not.toHaveBeenCalled();
  });

  it("production wiring (real createDb, no test db): opens no Postgres connection at all", async () => {
    const pg = await countingPostgres();
    try {
      const env = fakeEnv({ HYPERDRIVE: { connectionString: pg.url } as unknown as Hyperdrive });
      env.HB_KV.data.set(await kvKey(), JSON.stringify({ id: "0c4f2b8e-2f6e-4a8b-9a51-6a1f1f8f3b11", name: NAME }));
      env.HB_KV.data.set("head", "5");
      const { ctx, drain } = fakeCtx();

      const res = await buildApp().request("/api/device/sync/pull?after=5", { headers: { Authorization: `Bearer ${TOKEN}` } }, env, ctx);
      expect(res.status).toBe(200);
      expect(await res.json()).toEqual({ changes: [], cursor: 5 });
      await drain(); // index.ts closes the per-request client here.

      expect(pg.connections()).toBe(0);
    } finally {
      await pg.stop();
    }
  });

  it("control: the same client does connect to the counting server when a query runs", async () => {
    const pg = await countingPostgres();
    try {
      const { db, close } = createDb({ HYPERDRIVE: { connectionString: pg.url } as unknown as Hyperdrive });
      const query = db.execute(sql`select 1`).then(
        () => "answered",
        () => "failed",
      );
      await pg.firstConnection;
      await close(); // The server never answers: end() destroys the socket after 1 s.
      expect(await query).toBe("failed");
      expect(pg.connections()).toBe(1);
    } finally {
      await pg.stop();
    }
  });

  it("revoked in the DB → pull still 200 (the ~60 s KV window), but push with the same token → 401", async () => {
    const id = await addDevice(REVOKED_AT);
    const env = await envWithKv({ id, name: NAME }, "5");
    const app = appWith(base);

    expect((await pull(app, env)).status).toBe(200);

    const push = await request(app, "/api/device/sync/push", json(pushBody), env);
    expect(push.status).toBe(401);
    expect(push.body).toMatchObject({ code: "DEVICE_REVOKED" });
  });

  it("a missing token is 401 before any KV read", async () => {
    const env = await envWithKv({ id: "x", name: NAME }, "5");
    const get = vi.spyOn(env.HB_KV, "get");
    const { db, used } = counting(base);
    const { ctx } = fakeCtx();

    const res = await appWith(db).request("/api/device/sync/pull?after=5", GET, env, ctx);

    expect(res.status).toBe(401);
    expect(get).not.toHaveBeenCalled();
    expect(used).toEqual([]);
  });
});

describe("pull: KV miss → requireDevice rules (Postgres first)", () => {
  it("valid device → 200 from Postgres; writes the KV copy; the next pull hits KV", async () => {
    const id = await addDevice();
    const env = await envWithKv(null, "5");
    const first = counting(base);

    expect(await pull(appWith(first.db), env)).toEqual({ status: 200, body: { changes: [], cursor: 5 } });
    expect(first.used).toContain("select");
    expect((await lastSeen(id))?.toISOString()).toBe(NOW.toISOString());
    expect(env.HB_KV.data.get(await kvKey())).toBe(JSON.stringify({ id, name: NAME }));
    expect(warn).toHaveBeenCalledWith("auth_kv_first", "miss");

    const second = counting(base);
    expect(await pull(appWith(second.db), env)).toEqual({ status: 200, body: { changes: [], cursor: 5 } });
    expect(second.used).toEqual([]);
  });

  it("the KV copy has a 7-day TTL", async () => {
    await addDevice();
    const env = await envWithKv(null, "5");
    const put = vi.spyOn(env.HB_KV, "put");

    await pull(appWith(base), env);

    expect(put).toHaveBeenCalledWith(await kvKey(), expect.any(String), { expirationTtl: DEVICE_KV_TTL_S });
  });

  it("revoked in the DB → 401 DEVICE_REVOKED; unknown token → 401 UNAUTHENTICATED; no KV write", async () => {
    await addDevice(REVOKED_AT);
    const env = await envWithKv(null, "5");
    const put = vi.spyOn(env.HB_KV, "put");
    const del = vi.spyOn(env.HB_KV, "delete");
    const revoked = await pull(appWith(base), env);
    expect(revoked.status).toBe(401);
    expect(revoked.body).toMatchObject({ code: "DEVICE_REVOKED" });

    await freshDb();
    const unknown = await pull(appWith(base), env);
    expect(unknown.status).toBe(401);
    expect(unknown.body).toMatchObject({ code: "UNAUTHENTICATED" });

    expect([...env.HB_KV.data.keys()]).toEqual(["head"]);
    expect(put).not.toHaveBeenCalled();
    expect(del).not.toHaveBeenCalled();
  });

  it("a bad KV value or a KV read error → Postgres decides (200 for a valid device)", async () => {
    const id = await addDevice();
    const broken = await envWithKv(null, "5");
    broken.HB_KV.data.set(await kvKey(), "{not json");
    const wrongShape = await envWithKv(null, "5");
    wrongShape.HB_KV.data.set(await kvKey(), JSON.stringify({ name: "no id" }));
    const failing = await envWithKv(null, "5");
    // Only the first read (the device copy) fails; head and the PIN flag still work.
    vi.spyOn(failing.HB_KV, "get").mockRejectedValueOnce(Object.assign(new Error("KV down"), { code: "KV_ERR" }));

    for (const env of [broken, wrongShape, failing]) {
      const { db, used } = counting(base);
      const res = await pull(appWith(db), env);
      expect(res).toEqual({ status: 200, body: { changes: [], cursor: 5 } });
      expect(used).toContain("select");
    }
    expect(warn).toHaveBeenCalledWith("auth_kv_failed", "read", "Error:KV_ERR");
    expect(await lastSeen(id)).not.toBeNull();
  });

  it("revoked in the DB with a bad KV value → still 401 (never the bad value)", async () => {
    await addDevice(REVOKED_AT);
    const env = await envWithKv(null, "5");
    env.HB_KV.data.set(await kvKey(), JSON.stringify({ name: "no id" }));
    expect((await pull(appWith(base), env)).status).toBe(401);
  });

  it("Postgres down too → 503 AI_BUSY (never 401), with one device read only", async () => {
    const pgError = Object.assign(new Error(`params: ${TOKEN}`), { code: "53300" });
    const down = new Proxy({} as Db, {
      get() {
        throw pgError;
      },
    });
    const env = await envWithKv(null, "5");
    const get = vi.spyOn(env.HB_KV, "get");

    const res = await pull(appWith(down), env);

    expect(res.status).toBe(503);
    expect(res.body).toMatchObject({ code: "AI_BUSY" });
    expect(get.mock.calls.map((call) => call[0])).toEqual([await kvKey()]);
    expect(warn).toHaveBeenCalledWith("auth_db_step_failed", "lookup", "Error:53300");
    // Logs: ids and codes only. Never the token or its full hash.
    const logs = JSON.stringify(warn.mock.calls);
    expect(logs).not.toContain(TOKEN);
    expect(logs).not.toContain(await sha256Hex(TOKEN));
  });
});

describe("pull: KV copy lost in the middle of a day → put back at once", () => {
  const kvError = () => Object.assign(new Error("KV down"), { code: "KV_ERR" });

  it("no key, last_seen_at 10 s ago → 200; the copy is written (7-day TTL, id + name); the next pull uses 0 Postgres", async () => {
    const id = await addDevice();
    await setLastSeen(id, JUST_NOW);
    const env = await envWithKv(null, "5");
    const put = vi.spyOn(env.HB_KV, "put");
    const first = counting(base);

    expect(await pull(appWith(first.db), env)).toEqual({ status: 200, body: { changes: [], cursor: 5 } });
    expect(first.used).toContain("select");
    expect(put).toHaveBeenCalledTimes(1);
    expect(put).toHaveBeenCalledWith(await kvKey(), JSON.stringify({ id, name: NAME }), { expirationTtl: DEVICE_KV_TTL_S });
    expect(DEVICE_KV_TTL_S).toBe(7 * 24 * 3600);
    expect(JSON.stringify([...env.HB_KV.data])).not.toContain(TOKEN);
    // The conditional UPDATE also moves last_seen_at (the once-per-minute rule does not apply here).
    expect((await lastSeen(id))?.toISOString()).toBe(NOW.toISOString());
    expect(warn).toHaveBeenCalledWith("auth_kv_first", "refreshed", id);

    const second = counting(base);
    expect(await pull(appWith(second.db), env)).toEqual({ status: 200, body: { changes: [], cursor: 5 } });
    expect(second.used).toEqual([]);
    expect(put).toHaveBeenCalledTimes(1);
    await expectSafeLogs();
  });

  it("a bad KV value → replaced by a good copy", async () => {
    const id = await addDevice();
    await setLastSeen(id, EARLIER_TODAY);
    const env = await envWithKv(null, "5");
    env.HB_KV.data.set(await kvKey(), "{not json");

    expect((await pull(appWith(base), env)).status).toBe(200);
    expect(env.HB_KV.data.get(await kvKey())).toBe(JSON.stringify({ id, name: NAME }));
  });

  it("KV read error (KV outage) → no write on any pull; Postgres still decides (200)", async () => {
    const id = await addDevice();
    await setLastSeen(id, EARLIER_TODAY); // Not the first request of the day: markSeen writes no KV either.
    const env = await envWithKv(null, "5");
    const devKey = await kvKey();
    const realGet = env.HB_KV.get.bind(env.HB_KV);
    // Every read of the device copy fails. head and the PIN flag still work.
    vi.spyOn(env.HB_KV, "get").mockImplementation((key: string) => (key === devKey ? Promise.reject(kvError()) : realGet(key)));
    const put = vi.spyOn(env.HB_KV, "put");

    for (let i = 0; i < 3; i++) {
      expect(await pull(appWith(base), env)).toEqual({ status: 200, body: { changes: [], cursor: 5 } });
    }

    expect(put).not.toHaveBeenCalled();
    expect(env.HB_KV.data.has(devKey)).toBe(false);
    expect(warn).toHaveBeenCalledWith("auth_kv_failed", "read", "Error:KV_ERR");
    // The normal once-per-minute last_seen_at rule still runs.
    expect((await lastSeen(id))?.toISOString()).toBe(NOW.toISOString());
  });

  it("KV read error + revoked in the DB → 401 DEVICE_REVOKED, no write", async () => {
    await addDevice(REVOKED_AT);
    const env = await envWithKv(null, "5");
    vi.spyOn(env.HB_KV, "get").mockRejectedValueOnce(kvError());
    const put = vi.spyOn(env.HB_KV, "put");

    const res = await pull(appWith(base), env);

    expect(res.status).toBe(401);
    expect(res.body).toMatchObject({ code: "DEVICE_REVOKED" });
    expect(put).not.toHaveBeenCalled();
  });

  it("KV write error → still 200; the normal last_seen_at rule runs", async () => {
    const id = await addDevice();
    await setLastSeen(id, EARLIER_TODAY);
    const env = await envWithKv(null, "5");
    vi.spyOn(env.HB_KV, "put").mockRejectedValue(Object.assign(new Error("KV put() limit exceeded"), { code: "KV_LIMIT" }));

    expect(await pull(appWith(base), env)).toEqual({ status: 200, body: { changes: [], cursor: 5 } });

    expect(warn).toHaveBeenCalledWith("auth_kv_failed", "write", id, "Error:KV_LIMIT");
    expect(env.HB_KV.data.has(await kvKey())).toBe(false);
    expect((await lastSeen(id))?.toISOString()).toBe(NOW.toISOString());
  });

  it("the UPDATE after the put fails → still 200; the copy stays (the SELECT said valid)", async () => {
    const id = await addDevice();
    await setLastSeen(id, JUST_NOW);
    const env = await envWithKv(null, "5");
    const pgError = Object.assign(new Error(`params: ${TOKEN}`), { code: "53300" });
    const failingUpdate = new Proxy(base, {
      get(target, prop, receiver) {
        if (prop !== "update") return Reflect.get(target, prop, receiver);
        return () => {
          throw pgError;
        };
      },
    });

    expect(await pull(appWith(failingUpdate), env)).toEqual({ status: 200, body: { changes: [], cursor: 5 } });

    expect(env.HB_KV.data.get(await kvKey())).toBe(JSON.stringify({ id, name: NAME }));
    expect(warn).toHaveBeenCalledWith("auth_db_step_failed", "kv_refresh", id, "Error:53300");
    await expectSafeLogs();
  });

  // The device was valid at our SELECT. Then the web revokes it (revokeDevice deletes the key)
  // right before or right after our put. Both times the key must end up deleted.
  it.each(["before", "after"] as const)("a revoke right %s our put → no KV copy is left", async (when) => {
    const id = await addDevice();
    await setLastSeen(id, EARLIER_TODAY);
    const env = await envWithKv(null, "5");
    const realPut = env.HB_KV.put.bind(env.HB_KV);
    const revoke = () => revokeDevice(base, id, REVOKED_AT, env.HB_KV);
    const put = vi.spyOn(env.HB_KV, "put").mockImplementationOnce(async (key: string, value: string) => {
      if (when === "before") await revoke();
      await realPut(key, value);
      if (when === "after") await revoke();
    });
    const del = vi.spyOn(env.HB_KV, "delete");

    const res = await pull(appWith(base), env);

    // The request passed auth before the revoke, so it goes on (like markSeen).
    expect(res.status).toBe(200);
    expect(put).toHaveBeenCalledTimes(1);
    // One delete by the revoke, one by us (the conditional UPDATE found no row).
    expect(del).toHaveBeenCalledTimes(2);
    expect(env.HB_KV.data.has(await kvKey())).toBe(false);
    expect(warn).toHaveBeenCalledWith("auth_kv_first", "revoked_during_refresh", id);

    // The next pull misses KV, and Postgres says revoked.
    const next = await pull(appWith(base), env);
    expect(next.status).toBe(401);
    expect(next.body).toMatchObject({ code: "DEVICE_REVOKED" });
    expect(put).toHaveBeenCalledTimes(1);
  });
});

describe("other device routes keep Postgres first (KV copy present)", () => {
  it("revoked in the DB → 401 DEVICE_REVOKED on push, decisions, AI, photos and bootstrap", async () => {
    const id = await addDevice(REVOKED_AT);
    const env = await envWithKv({ id, name: NAME }, "5");
    const fake = fakeAnthropic(() => message(READ_RESULT));
    for (const p of ["t1", "t2", "a1"]) await env.PHOTOS.put(`photos/${p}.jpg`, "jpeg");
    const app = appWith(base, fake.client);
    const photosBefore = env.PHOTOS.objects.size;

    const cases: [string, RequestInit][] = [
      ["/api/device/sync/push", json(pushBody)],
      ["/api/device/decisions", json({ kind: "lesson.reject", decisionId: "33333333-3333-4333-8333-333333333333", lessonId: "l1" })],
      ["/api/device/ai/read", json({ taskId: crypto.randomUUID(), taskPhotoIds: ["t1", "t2"], answerPhotoIds: ["a1"], grade: 4 })],
      ["/api/device/photos/p9", { method: "PUT", headers: { "Content-Type": "image/jpeg", "Content-Length": "4" }, body: "jpeg" }],
      ["/api/device/bootstrap", GET],
    ];
    for (const [path, init] of cases) {
      const res = await request(app, path, init, env);
      expect(res.status, path).toBe(401);
      expect(res.body, path).toMatchObject({ code: "DEVICE_REVOKED" });
    }
    expect(fake.calls).toHaveLength(0);
    expect(env.PHOTOS.objects.size).toBe(photosBefore);
  });

  it("valid device: push reads Postgres and writes last_seen_at, as before", async () => {
    const id = await addDevice();
    const env = await envWithKv({ id, name: NAME }, "5");
    const { db, used } = counting(base);

    const res = await request(appWith(db), "/api/device/sync/push", json(pushBody), env);

    expect(res).toEqual({ status: 200, body: { acked: [] } });
    expect(used).toContain("select");
    expect((await lastSeen(id))?.toISOString()).toBe(NOW.toISOString());
  });

  it("valid device, no KV key, not the first request of the day: push writes no KV copy (only pull puts it back)", async () => {
    const id = await addDevice();
    await setLastSeen(id, EARLIER_TODAY);
    const env = await envWithKv(null, "5");
    const put = vi.spyOn(env.HB_KV, "put");

    const res = await request(appWith(base), "/api/device/sync/push", json(pushBody), env);

    expect(res).toEqual({ status: 200, body: { acked: [] } });
    expect(put.mock.calls.map((call) => call[0])).not.toContain(await kvKey());
    expect(env.HB_KV.data.has(await kvKey())).toBe(false);
  });

  it("POST to the pull path is not the pull route: Postgres first", async () => {
    await addDevice(REVOKED_AT);
    const id = (await base.select({ id: devices.id }).from(devices))[0]!.id;
    const env = await envWithKv({ id, name: NAME }, "5");

    const res = await request(appWith(base), "/api/device/sync/pull?after=5", { method: "POST" }, env);

    expect(res.status).toBe(401);
    expect(res.body).toMatchObject({ code: "DEVICE_REVOKED" });
  });
});
