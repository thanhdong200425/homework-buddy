import { eq } from "drizzle-orm";
import { Hono } from "hono";
import { DB_STEP_TIMEOUT_MS } from "../../src/worker/ai/tasks";
import { sha256Hex } from "../../src/worker/auth/crypto";
import { DEVICE_KV_TTL_S } from "../../src/worker/auth/device-cache";
import { listDevices, revokeDevice } from "../../src/worker/auth/devices";
import { requireDevice } from "../../src/worker/auth/middleware";
import type { Db } from "../../src/worker/db/client";
import { devices } from "../../src/worker/db/schema";
import type { AppEnv } from "../../src/worker/env";
import { createTestDb } from "../helpers/db";
import { fakeEnv, mountForTest } from "../helpers/fakes";
import { freshDb } from "./rows";

const TOKEN = "dGhpcy1pcy1hLXRlc3QtdG9rZW4tb2YtMzItYnl0ZXM";
const KV_DEVICE = { id: "0c4f2b8e-2f6e-4a8b-9a51-6a1f1f8f3b11", name: "Tab S10 FE" };

async function addDevice(db: Db, token: string, revokedAt: Date | null = null) {
  const [row] = await db
    .insert(devices)
    .values({ name: "Tab S10 FE", tokenHash: await sha256Hex(token), revokedAt })
    .returning({ id: devices.id });
  return row!.id;
}

function appWith(db: Db, now: () => Date) {
  const routes = new Hono<AppEnv>();
  routes.use("*", requireDevice);
  routes.get("/ping", (c) => c.json(c.get("device")));
  return mountForTest(routes, "/api/device", { db, now });
}

const call = (app: ReturnType<typeof appWith>, auth?: string, env = fakeEnv()) =>
  app.request("/api/device/ping", { headers: auth ? { Authorization: auth } : {} }, env);

const kvKey = async (token = TOKEN) => `dev:${await sha256Hex(token)}`;

/** An env whose KV already has the copy of a device for TOKEN. */
async function envWithKvDevice(device = KV_DEVICE) {
  const env = fakeEnv();
  env.HB_KV.data.set(await kvKey(), JSON.stringify(device));
  return env;
}

// Child text and the token must never reach a log line.
const pgError = () => Object.assign(new Error(`could not extend file, params: ${TOKEN}`), { code: "53100" });

/** Never settles (a network that went silent). Builder calls return the same object. */
const never: unknown = new Proxy(() => {}, {
  get: (_target, prop) => (prop === "then" ? () => {} : () => never),
  apply: () => never,
});

/**
 * The real db, but one method fails like Postgres ("throw") or never answers ("hang").
 * `called` resolves when the broken method is first used (the 3 s timer is already running then).
 */
function brokenDb(base: Db, method: "select" | "update", mode: "throw" | "hang"): { db: Db; called: Promise<void> } {
  let markCalled = () => {};
  const called = new Promise<void>((resolve) => (markCalled = resolve));
  const db = new Proxy(base, {
    get(target, prop, receiver) {
      if (prop !== method) return Reflect.get(target, prop, receiver);
      return () => {
        markCalled();
        if (mode === "throw") throw pgError();
        return never;
      };
    },
  });
  return { db, called };
}

/** A query builder that runs only after `before()` resolves. Builder calls keep the delay. */
function delayed<T extends object>(builder: T, before: () => Promise<void>): T {
  return new Proxy(builder, {
    get(target, prop, receiver) {
      const value: unknown = Reflect.get(target, prop, receiver);
      if (prop === "then") {
        return (ok: (v: unknown) => unknown, ko: (e: unknown) => unknown) =>
          before().then(() => (target as unknown as PromiseLike<unknown>).then(ok, ko));
      }
      if (typeof value !== "function") return value;
      return (...args: unknown[]) => {
        const out: unknown = (value as (...a: unknown[]) => unknown).apply(target, args);
        return out !== null && typeof out === "object" ? delayed(out, before) : out;
      };
    },
  });
}

describe("requireDevice", () => {
  let db: Db;
  let now: Date;
  let warn: ReturnType<typeof vi.spyOn>;
  beforeEach(async () => {
    db = await freshDb();
    now = new Date("2026-11-12T03:00:00Z");
    warn = vi.spyOn(console, "warn").mockImplementation(() => {});
  });
  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  /** Every console.warn line as one string: no token and no full token hash. */
  const expectSafeLogs = async () => {
    const text = JSON.stringify(warn.mock.calls);
    expect(text).not.toContain(TOKEN);
    expect(text).not.toContain(await sha256Hex(TOKEN));
  };

  it("accepts a known token and sets c.var.device", async () => {
    const id = await addDevice(db, TOKEN);
    const res = await call(appWith(db, () => now), `Bearer ${TOKEN}`);
    expect(res.status).toBe(200);
    expect(await res.json()).toEqual({ id, name: "Tab S10 FE" });
  });

  it("stores only the SHA-256 of the token", async () => {
    await addDevice(db, TOKEN);
    const [row] = await db.select().from(devices);
    expect(row!.tokenHash).toMatch(/^[0-9a-f]{64}$/);
    expect(JSON.stringify(row)).not.toContain(TOKEN);
  });

  it("answers 401 UNAUTHENTICATED for a missing, malformed or unknown token", async () => {
    await addDevice(db, TOKEN);
    const app = appWith(db, () => now);
    for (const auth of [undefined, TOKEN, "Basic abc", "Bearer other-token-value"]) {
      const res = await call(app, auth);
      expect(res.status).toBe(401);
      expect(await res.json()).toMatchObject({ code: "UNAUTHENTICATED" });
    }
  });

  it("answers 401 DEVICE_REVOKED for a revoked device", async () => {
    await addDevice(db, TOKEN, new Date("2026-11-01T00:00:00Z"));
    const res = await call(appWith(db, () => now), `Bearer ${TOKEN}`);
    expect(res.status).toBe(401);
    expect(await res.json()).toMatchObject({ code: "DEVICE_REVOKED" });
  });

  it("writes last_seen_at at most once per minute", async () => {
    const id = await addDevice(db, TOKEN);
    const app = appWith(db, () => now);
    const lastSeen = async () =>
      (await db.select({ t: devices.lastSeenAt }).from(devices).where(eq(devices.id, id)))[0]!.t?.toISOString();

    await call(app, `Bearer ${TOKEN}`);
    expect(await lastSeen()).toBe("2026-11-12T03:00:00.000Z");

    now = new Date("2026-11-12T03:00:59Z");
    await call(app, `Bearer ${TOKEN}`);
    expect(await lastSeen()).toBe("2026-11-12T03:00:00.000Z");

    now = new Date("2026-11-12T03:01:00Z");
    await call(app, `Bearer ${TOKEN}`);
    expect(await lastSeen()).toBe("2026-11-12T03:01:00.000Z");
  });

  describe("KV copy of the device", () => {
    it("is written on the first request of a Vietnam day only, with a 7-day TTL and no raw token", async () => {
      const id = await addDevice(db, TOKEN);
      const env = fakeEnv();
      const put = vi.spyOn(env.HB_KV, "put");
      const app = appWith(db, () => now);

      // 03:00 UTC = 10:00 in Vietnam. last_seen_at is null: first request of the day.
      expect((await call(app, `Bearer ${TOKEN}`, env)).status).toBe(200);
      expect(put).toHaveBeenCalledTimes(1);
      expect(put).toHaveBeenCalledWith(await kvKey(), JSON.stringify({ id, name: "Tab S10 FE" }), {
        expirationTtl: DEVICE_KV_TTL_S,
      });
      expect(DEVICE_KV_TTL_S).toBe(7 * 24 * 3600);
      expect(JSON.stringify([...env.HB_KV.data])).not.toContain(TOKEN);

      // Later the same Vietnam day (23:59): last_seen_at moves, KV is not written again.
      now = new Date("2026-11-12T16:59:00Z");
      expect((await call(app, `Bearer ${TOKEN}`, env)).status).toBe(200);
      expect(put).toHaveBeenCalledTimes(1);

      // 17:00 UTC = 00:00 of the next Vietnam day: one new write.
      now = new Date("2026-11-12T17:00:00Z");
      expect((await call(app, `Bearer ${TOKEN}`, env)).status).toBe(200);
      expect(put).toHaveBeenCalledTimes(2);
    });

    it("two requests at the same time write it once (the conditional UPDATE has one winner)", async () => {
      await addDevice(db, TOKEN);
      const env = fakeEnv();
      const put = vi.spyOn(env.HB_KV, "put");
      // Both requests must read last_seen_at = null before any UPDATE runs: each UPDATE waits until
      // the second request reaches its UPDATE too.
      let arrived = 0;
      let open = () => {};
      const bothHere = new Promise<void>((resolve) => (open = resolve));
      const gate = () => {
        if (++arrived === 2) open();
        return bothHere;
      };
      const gated = new Proxy(db, {
        get(target, prop, receiver) {
          if (prop !== "update") return Reflect.get(target, prop, receiver);
          return (...args: Parameters<Db["update"]>) => delayed(target.update(...args), gate);
        },
      });
      const app = appWith(gated, () => now);

      const answers = await Promise.all([call(app, `Bearer ${TOKEN}`, env), call(app, `Bearer ${TOKEN}`, env)]);

      expect(arrived).toBe(2);

      expect(answers.map((r) => r.status)).toEqual([200, 200]);
      expect(put).toHaveBeenCalledTimes(1);
    });

    it("a revoke between the SELECT and the UPDATE: no KV copy is written again", async () => {
      const id = await addDevice(db, TOKEN);
      const env = fakeEnv();
      // The SELECT saw a valid device. Then the web revokes it (revokeDevice deletes the key)
      // before our UPDATE runs.
      const revokeFirst = async () => {
        await revokeDevice(db, id, new Date("2026-11-12T02:59:59Z"), env.HB_KV);
      };
      const racing = new Proxy(db, {
        get(target, prop, receiver) {
          if (prop !== "update") return Reflect.get(target, prop, receiver);
          return (...args: Parameters<Db["update"]>) => delayed(target.update(...args), revokeFirst);
        },
      });

      const res = await call(appWith(racing, () => now), `Bearer ${TOKEN}`, env);

      // The request passed auth before the revoke, so it goes on. But the key must stay deleted:
      // else the pull route (KV first) would accept the revoked tablet for 7 days.
      expect(res.status).toBe(200);
      expect(env.HB_KV.data.has(await kvKey())).toBe(false);
    });

    it("a KV write error does not fail the request", async () => {
      const id = await addDevice(db, TOKEN);
      const env = fakeEnv();
      vi.spyOn(env.HB_KV, "put").mockRejectedValue(Object.assign(new Error("KV put() limit exceeded"), { code: "KV_LIMIT" }));

      const res = await call(appWith(db, () => now), `Bearer ${TOKEN}`, env);

      expect(res.status).toBe(200);
      expect(warn).toHaveBeenCalledWith("auth_kv_failed", "write", id, "Error:KV_LIMIT");
    });
  });

  describe("last_seen_at is best effort", () => {
    it("a failed UPDATE does not fail the request (and writes no KV copy)", async () => {
      const id = await addDevice(db, TOKEN);
      const env = fakeEnv();
      const { db: failing } = brokenDb(db, "update", "throw");

      const res = await call(appWith(failing, () => now), `Bearer ${TOKEN}`, env);

      expect(res.status).toBe(200);
      expect(await res.json()).toEqual({ id, name: "Tab S10 FE" });
      expect(warn).toHaveBeenCalledWith("auth_db_step_failed", "last_seen", id, "Error:53100");
      expect(env.HB_KV.data.size).toBe(0);
      await expectSafeLogs();
    });

    it("a slow UPDATE stops after DB_STEP_TIMEOUT_MS and the request goes on", async () => {
      vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
      const id = await addDevice(db, TOKEN);
      const { db: slow, called } = brokenDb(db, "update", "hang");

      const pending = call(appWith(slow, () => now), `Bearer ${TOKEN}`);
      await called;
      await vi.advanceTimersByTimeAsync(DB_STEP_TIMEOUT_MS);
      const res = await pending;

      expect(res.status).toBe(200);
      expect(warn).toHaveBeenCalledWith("auth_db_step_failed", "last_seen", id, "DbTimeoutError");
    });
  });

  describe("Postgres down: KV fallback, never 401", () => {
    let down: Db;
    beforeAll(async () => {
      // A closed PGlite: every query fails with a real driver error.
      const t = await createTestDb();
      await t.client.close();
      down = t.db;
    }, 60_000);

    it("KV hit → the request goes on as the KV device", async () => {
      const res = await call(appWith(down, () => now), `Bearer ${TOKEN}`, await envWithKvDevice());

      expect(res.status).toBe(200);
      expect(await res.json()).toEqual(KV_DEVICE);
      expect(warn).toHaveBeenCalledWith("auth_db_step_failed", "lookup", expect.any(String));
      expect(warn).toHaveBeenCalledWith("auth_kv_fallback", "hit", KV_DEVICE.id);
      await expectSafeLogs();
    });

    it("KV miss → 503 AI_BUSY, not 401", async () => {
      const res = await call(appWith(down, () => now), `Bearer ${TOKEN}`, fakeEnv());

      expect(res.status).toBe(503);
      expect(await res.json()).toEqual({ code: "AI_BUSY", message: expect.any(String) });
      expect(warn).toHaveBeenCalledWith("auth_kv_fallback", "miss");
      await expectSafeLogs();
    });

    it("KV read error or a broken KV value → 503, not 401", async () => {
      const failing = fakeEnv();
      vi.spyOn(failing.HB_KV, "get").mockRejectedValue(new Error("KV down"));
      const broken = fakeEnv();
      broken.HB_KV.data.set(await kvKey(), "{not json");
      const wrongShape = fakeEnv();
      wrongShape.HB_KV.data.set(await kvKey(), JSON.stringify({ name: "no id" }));

      for (const env of [failing, broken, wrongShape]) {
        const res = await call(appWith(down, () => now), `Bearer ${TOKEN}`, env);
        expect(res.status).toBe(503);
        expect(await res.json()).toMatchObject({ code: "AI_BUSY" });
      }
      expect(warn).toHaveBeenCalledWith("auth_kv_failed", "read", "Error");
    });

    it("a missing token is still 401 (no DB, no KV needed)", async () => {
      const res = await call(appWith(down, () => now), undefined, await envWithKvDevice());
      expect(res.status).toBe(401);
    });

    it("DB that never answers → KV fallback after DB_STEP_TIMEOUT_MS", async () => {
      vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
      const { db: slow, called } = brokenDb(db, "select", "hang");
      let settled = false;

      const env = await envWithKvDevice();
      const pending = Promise.resolve(call(appWith(slow, () => now), `Bearer ${TOKEN}`, env)).then((r) => {
        settled = true;
        return r;
      });
      await called;
      await vi.advanceTimersByTimeAsync(DB_STEP_TIMEOUT_MS - 1);
      expect(settled).toBe(false);
      await vi.advanceTimersByTimeAsync(1);
      const res = await pending;

      expect(res.status).toBe(200);
      expect(await res.json()).toEqual(KV_DEVICE);
      expect(warn).toHaveBeenCalledWith("auth_db_step_failed", "lookup", "DbTimeoutError");
    });
  });

  describe("the DB answer wins over KV", () => {
    it("revoked in the DB → 401 DEVICE_REVOKED even when a KV copy exists", async () => {
      await addDevice(db, TOKEN, new Date("2026-11-01T00:00:00Z"));
      const res = await call(appWith(db, () => now), `Bearer ${TOKEN}`, await envWithKvDevice());
      expect(res.status).toBe(401);
      expect(await res.json()).toMatchObject({ code: "DEVICE_REVOKED" });
    });

    it("no row in the DB → 401 UNAUTHENTICATED even when a KV copy exists", async () => {
      const res = await call(appWith(db, () => now), `Bearer ${TOKEN}`, await envWithKvDevice());
      expect(res.status).toBe(401);
      expect(await res.json()).toMatchObject({ code: "UNAUTHENTICATED" });
    });
  });
});

describe("listDevices / revokeDevice", () => {
  it("lists devices with ISO times and no token hash", async () => {
    const db = await freshDb();
    const id = await addDevice(db, TOKEN);
    const list = await listDevices(db);
    expect(list).toEqual([
      { id, name: "Tab S10 FE", createdAt: expect.any(String), lastSeenAt: null, lastSyncAt: null, revokedAt: null },
    ]);
    expect(JSON.stringify(list)).not.toContain("tokenHash");
  });

  it("revokes once and keeps the first revoked_at; unknown ids answer false", async () => {
    const db = await freshDb();
    const kv = fakeEnv().HB_KV;
    const id = await addDevice(db, TOKEN);
    expect(await revokeDevice(db, id, new Date("2026-11-12T03:00:00Z"), kv)).toBe(true);
    expect(await revokeDevice(db, id, new Date("2026-11-13T03:00:00Z"), kv)).toBe(true);
    expect((await listDevices(db))[0]!.revokedAt).toBe("2026-11-12T03:00:00.000Z");

    expect(await revokeDevice(db, "00000000-0000-4000-8000-000000000000", new Date(), kv)).toBe(false);
    expect(await revokeDevice(db, "not-a-uuid", new Date(), kv)).toBe(false);
  });

  it("deletes the KV copy of that device only", async () => {
    const db = await freshDb();
    const env = fakeEnv();
    const id = await addDevice(db, TOKEN);
    await addDevice(db, "another-token");
    env.HB_KV.data.set(await kvKey(), JSON.stringify({ id, name: "Tab S10 FE" }));
    env.HB_KV.data.set(await kvKey("another-token"), JSON.stringify(KV_DEVICE));
    env.HB_KV.data.set("head", "7");

    expect(await revokeDevice(db, id, new Date("2026-11-12T03:00:00Z"), env.HB_KV)).toBe(true);

    expect(env.HB_KV.data.has(await kvKey())).toBe(false);
    expect(env.HB_KV.data.has(await kvKey("another-token"))).toBe(true);
    expect(env.HB_KV.data.get("head")).toBe("7");
  });

  it("a KV error throws (the route answers 500); trying again deletes the key", async () => {
    const db = await freshDb();
    const env = fakeEnv();
    const id = await addDevice(db, TOKEN);
    env.HB_KV.data.set(await kvKey(), JSON.stringify({ id, name: "Tab S10 FE" }));
    vi.spyOn(env.HB_KV, "delete").mockRejectedValueOnce(new Error("KV down"));

    await expect(revokeDevice(db, id, new Date("2026-11-12T03:00:00Z"), env.HB_KV)).rejects.toThrow("KV down");
    expect(env.HB_KV.data.has(await kvKey())).toBe(true);

    expect(await revokeDevice(db, id, new Date("2026-11-12T03:05:00Z"), env.HB_KV)).toBe(true);
    expect(env.HB_KV.data.has(await kvKey())).toBe(false);
    expect((await listDevices(db))[0]!.revokedAt).toBe("2026-11-12T03:00:00.000Z");
    vi.restoreAllMocks();
  });
});
