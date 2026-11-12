import { eq } from "drizzle-orm";
import { Hono } from "hono";
import { sha256Hex } from "../../src/worker/auth/crypto";
import { listDevices, revokeDevice } from "../../src/worker/auth/devices";
import { requireDevice } from "../../src/worker/auth/middleware";
import type { Db } from "../../src/worker/db/client";
import { devices } from "../../src/worker/db/schema";
import type { AppEnv } from "../../src/worker/env";
import { fakeEnv, mountForTest } from "../helpers/fakes";
import { freshDb } from "./rows";

const TOKEN = "dGhpcy1pcy1hLXRlc3QtdG9rZW4tb2YtMzItYnl0ZXM";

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

const call = (app: ReturnType<typeof appWith>, auth?: string) =>
  app.request("/api/device/ping", { headers: auth ? { Authorization: auth } : {} }, fakeEnv());

describe("requireDevice", () => {
  let db: Db;
  let now: Date;
  beforeEach(async () => {
    db = await freshDb();
    now = new Date("2026-11-12T03:00:00Z");
  });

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
    const id = await addDevice(db, TOKEN);
    expect(await revokeDevice(db, id, new Date("2026-11-12T03:00:00Z"))).toBe(true);
    expect(await revokeDevice(db, id, new Date("2026-11-13T03:00:00Z"))).toBe(true);
    expect((await listDevices(db))[0]!.revokedAt).toBe("2026-11-12T03:00:00.000Z");

    expect(await revokeDevice(db, "00000000-0000-4000-8000-000000000000", new Date())).toBe(false);
    expect(await revokeDevice(db, "not-a-uuid", new Date())).toBe(false);
  });
});
