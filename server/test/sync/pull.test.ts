import { sql } from "drizzle-orm";
import { PullAnswer } from "../../src/shared/api";
import type { Db } from "../../src/worker/db/client";
import * as s from "../../src/worker/db/schema";
import { applyDecision, PIN_FLAG_KEY } from "../../src/worker/decisions";
import { grantRewards } from "../../src/worker/rewards/grants";
import { syncRoutes } from "../../src/worker/sync/routes";
import { fakeCtx, fakeEnv, mountForTest } from "../helpers/fakes";
import { DEVICE, DEVICE_ID, NOW, q, resetDb, testDeps } from "./support";

vi.mock("../../src/worker/grading/arithmetic", () => import("./fakes/arithmetic"));
vi.mock("../../src/worker/ai/tasks", () => ({ runGrade: vi.fn() }));
vi.mock("../../src/worker/notify/telegram", () => ({ messageFor: vi.fn(), queueNotification: vi.fn() }));

const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;

let db: Db;
let env: ReturnType<typeof fakeEnv>;

beforeEach(async () => {
  db = await resetDb();
  env = fakeEnv();
  await db.insert(s.profiles).values({ id: "p1", nickname: "Bin", grade: 2, srcInstall: "i", srcSeq: 1 });
});

/** A database that fails on any use: proves that a request did not query Postgres. */
const noDb = new Proxy({} as Db, {
  get() {
    throw new Error("Postgres was used");
  },
});

async function pull(after: string | number, database: Db = db) {
  const app = mountForTest(syncRoutes, "/api/device", { db: database, device: DEVICE, now: () => NOW });
  return app.request(`/api/device/sync/pull?after=${after}`, { method: "GET" }, env, fakeCtx().ctx);
}

async function pullOk(after: number, database: Db = db) {
  const res = await pull(after, database);
  expect(res.status).toBe(200);
  return PullAnswer.parse(await res.json());
}

const profileUpdate = (n: number, source = "web") =>
  applyDecision(testDeps(db, env), { kind: "profile.update", decisionId: uuid(n), profileId: "p1", nickname: `N${n}`, grade: 2 }, source);

describe("GET /sync/pull", () => {
  it("KV head not newer than after: empty answer without any Postgres query", async () => {
    await profileUpdate(1);
    const head = Number(env.HB_KV.data.get("head"));
    expect(await pullOk(head, noDb)).toEqual({ changes: [], cursor: head });
    expect(await pullOk(head + 5, noDb)).toEqual({ changes: [], cursor: head + 5 });
  });

  it("head newer: answers the changes after the cursor, in seq order", async () => {
    await profileUpdate(1);
    await profileUpdate(2);
    const answer = await pullOk(0);
    expect(answer.changes.map((c) => c.change)).toEqual([
      { kind: "PROFILE_UPDATED", profileId: "p1", nickname: "N1", grade: 2 },
      { kind: "PROFILE_UPDATED", profileId: "p1", nickname: "N2", grade: 2 },
    ]);
    expect(answer.changes.map((c) => c.decisionId)).toEqual([uuid(1), uuid(2)]);
    expect(answer.cursor).toBe(answer.changes[1]?.seq);
    const next = await pullOk(answer.changes[0]?.seq ?? 0);
    expect(next.changes.map((c) => c.decisionId)).toEqual([uuid(2)]);
  });

  it("skips the caller's own rows, but the cursor moves past them", async () => {
    await profileUpdate(1);
    await profileUpdate(2, DEVICE_ID);
    const answer = await pullOk(0);
    expect(answer.changes.map((c) => c.decisionId)).toEqual([uuid(1)]);
    expect(answer.cursor).toBe(Number(env.HB_KV.data.get("head")));

    const own = await pullOk(answer.changes[0]?.seq ?? 0);
    expect(own.changes).toEqual([]);
    expect(own.cursor).toBe(answer.cursor);
  });

  it("no head in KV (lost or never written): reads Postgres; nothing there keeps the cursor", async () => {
    expect(await pullOk(7)).toEqual({ changes: [], cursor: 7 });
  });

  it("no head in KV: the Postgres pull seeds it, so the next pull makes no query", async () => {
    await profileUpdate(1);
    env.HB_KV.data.delete("head");
    const first = await pullOk(0);
    expect(first.cursor).toBeGreaterThan(0);
    expect(env.HB_KV.data.get("head")).toBe(String(first.cursor));
    expect(await pullOk(first.cursor, noDb)).toEqual({ changes: [], cursor: first.cursor });
  });

  it("at most 200 rows; the cursor is the last row looked at", async () => {
    const payload = { kind: "PROFILE_UPDATED", profileId: "p1", nickname: "N", grade: 2 };
    await db.execute(sql`
      INSERT INTO change_feed (decision_id, kind, target_id, source, payload)
      SELECT gen_random_uuid(), 'PROFILE_UPDATED', 'p1', 'web', ${JSON.stringify(payload)}::jsonb FROM generate_series(1, 205)`);
    env.HB_KV.data.set("head", "205");
    const first = await pullOk(0);
    expect(first.changes).toHaveLength(200);
    expect(first.cursor).toBe(200);
    const second = await pullOk(first.cursor);
    expect(second.changes.map((c) => c.seq)).toEqual([201, 202, 203, 204, 205]);
    expect(second.cursor).toBe(205);
  });

  it("PIN privacy: salt + hash go away after the tablet pulled past the row, even with nothing new", async () => {
    await profileUpdate(1);
    const pin = await applyDecision(
      testDeps(db, env),
      { kind: "pin.set", decisionId: uuid(2), salt: "c2FsdA==", hash: "aGFzaA==", iterations: 120_000 },
      "web",
    );
    if (pin.kind !== "applied" || !pin.answer.change) throw new Error("pin not applied");
    const pinSeq = pin.answer.change.seq;

    const first = await pullOk(0);
    expect(first.changes.at(-1)?.change).toEqual({ kind: "PIN_SET", salt: "c2FsdA==", hash: "aGFzaA==", iterations: 120_000 });
    expect(first.cursor).toBe(pinSeq);
    // Still stored: the tablet has not confirmed it yet (it confirms with the next pull).
    let [row] = await q<{ payload: Record<string, unknown> }>(db, sql`SELECT payload FROM change_feed WHERE seq = ${pinSeq}`);
    expect(row?.payload.hash).toBe("aGFzaA==");

    // Next pull: head == after, so no feed read, but the PIN flag runs one UPDATE.
    expect(await pullOk(first.cursor)).toEqual({ changes: [], cursor: pinSeq });
    [row] = await q<{ payload: Record<string, unknown> }>(db, sql`SELECT payload FROM change_feed WHERE seq = ${pinSeq}`);
    expect(row?.payload).toEqual({ kind: "PIN_SET", salt: null, hash: null, iterations: 120_000 });
    expect(env.HB_KV.data.has(PIN_FLAG_KEY)).toBe(false);

    // From then on the fast path needs no Postgres at all.
    expect(await pullOk(first.cursor, noDb)).toEqual({ changes: [], cursor: pinSeq });
  });

  it("PIN privacy on the Postgres path: rows at or before after are cleared, newer ones are sent whole", async () => {
    const deps = testDeps(db, env);
    const p1 = await applyDecision(deps, { kind: "pin.set", decisionId: uuid(3), salt: "YQ==", hash: "Yg==", iterations: 120_000 }, "web");
    await profileUpdate(4);
    if (p1.kind !== "applied" || !p1.answer.change) throw new Error("pin not applied");
    const answer = await pullOk(p1.answer.change.seq);
    expect(answer.changes.map((c) => c.change.kind)).toEqual(["PROFILE_UPDATED"]);
    const [row] = await q<{ payload: Record<string, unknown> }>(db, sql`SELECT payload FROM change_feed WHERE kind = 'PIN_SET'`);
    expect(row?.payload).toMatchObject({ salt: null, hash: null });
  });

  it("rewards: REWARD_EARNED (source server) reaches the tablet; its own REWARD_USED is skipped", async () => {
    const at = new Date("2026-11-01T00:00:00Z");
    await db.insert(s.rewards).values({ id: uuid(80), profileId: "p1", emoji: "🍦", title: "Ăn kem", streakDays: 1, createdAt: at, updatedAt: at });
    await db.insert(s.checkSessions).values({
      id: "cs1",
      profileId: "p1",
      startedAt: new Date("2026-11-12T02:00:00Z"),
      completedAt: new Date("2026-11-12T02:20:00Z"),
      srcInstall: "i",
      srcSeq: 1,
    });
    await grantRewards(testDeps(db, env), ["p1"]);

    const earned = await pullOk(0);
    expect(earned.changes).toHaveLength(1);
    const change = earned.changes[0]?.change;
    if (change?.kind !== "REWARD_EARNED") throw new Error("expected REWARD_EARNED");
    expect(change).toMatchObject({ profileId: "p1", emoji: "🍦", title: "Ăn kem", streakDays: 1, earnedOn: 20_769, earnedAt: NOW.getTime() });

    const used = await applyDecision(testDeps(db, env), { kind: "reward.use", decisionId: uuid(81), grantId: change.grantId }, DEVICE_ID);
    expect(used.kind).toBe("applied");
    const own = await pullOk(earned.cursor);
    expect(own.changes).toEqual([]); // the tablet got it in the decision answer
    expect(own.cursor).toBe(Number(env.HB_KV.data.get("head")));
    // Another tablet (or a new install with another device id) gets it.
    const other = mountForTest(syncRoutes, "/api/device", { db, device: { id: "other-device", name: "Tab 2" }, now: () => NOW });
    const res = await other.request(`/api/device/sync/pull?after=${earned.cursor}`, { method: "GET" }, env, fakeCtx().ctx);
    expect(PullAnswer.parse(await res.json()).changes.map((c) => c.change)).toEqual([
      { kind: "REWARD_USED", grantId: change.grantId, usedAt: NOW.getTime() },
    ]);
  });

  it("profile.look (CONTRACT.md §20): the tablet that chose skips its own PROFILE_LOOK_SET; another tablet gets it", async () => {
    const look = await applyDecision(
      testDeps(db, env),
      { kind: "profile.look", decisionId: uuid(85), profileId: "p1", animal: "MONKEY", color: "ORANGE" },
      DEVICE_ID,
    );
    expect(look.kind).toBe("applied");
    expect((await pullOk(0)).changes).toEqual([]);
    const other = mountForTest(syncRoutes, "/api/device", { db, device: { id: "other-device", name: "Tab 2" }, now: () => NOW });
    const res = await other.request("/api/device/sync/pull?after=0", { method: "GET" }, env, fakeCtx().ctx);
    expect(PullAnswer.parse(await res.json()).changes.map((c) => c.change)).toEqual([
      { kind: "PROFILE_LOOK_SET", profileId: "p1", animal: "MONKEY", color: "ORANGE" },
    ]);
  });

  describe("review queue (CONTRACT.md §17)", () => {
    async function seedItems() {
      await db.insert(s.lessons).values({
        id: "l1", profileId: "p1", subject: "TOAN", title: "Bài 1", sourceText: "", status: "READY", extracted: true, createdAt: NOW, srcInstall: "i", srcSeq: 1,
      });
      const item = (id: string, position: number, queue: { retired?: boolean; skipRevision?: number; skippedRevision?: number }) => ({
        id, lessonId: "l1", profileId: "p1", position, question: `Q${id}`, answer: "A", hint: "", criteria: "", sourceQuote: "",
        origin: "BOOK", box: 1, dueDate: null, lastResultCorrect: null, createdOrder: position, ...queue,
      });
      await db.insert(s.reviewItems).values([
        item("plain", 0, {}),
        item("retired", 1, { retired: true }),
        item("skipped", 2, { skipRevision: 2, skippedRevision: 1 }),
      ]);
    }
    const pullWith = async (after: number, query: string) => {
      const app = mountForTest(syncRoutes, "/api/device", { db, device: DEVICE, now: () => NOW });
      const res = await app.request(`/api/device/sync/pull?after=${after}&${query}`, { method: "GET" }, env, fakeCtx().ctx);
      expect(res.status).toBe(200);
      return PullAnswer.parse(await res.json());
    };
    const SNAPSHOT = [
      { itemId: "retired", retired: true, skipRevision: 0, skippedRevision: 0, retiredByParent: false },
      { itemId: "skipped", retired: false, skipRevision: 2, skippedRevision: 1, retiredByParent: false },
    ];

    it("restore on the KV fast path: no change rows, but the snapshot of retired and skipped items", async () => {
      await seedItems();
      await profileUpdate(1);
      const head = Number(env.HB_KV.data.get("head"));
      const answer = await pullWith(head, "reviewQueue=restore");
      expect(answer.changes).toEqual([]);
      expect(answer.cursor).toBe(head);
      expect([...(answer.reviewQueue ?? [])].sort((a, b) => a.itemId.localeCompare(b.itemId))).toEqual(SNAPSHOT);
      // Without restore the fast path still makes no Postgres query and sends no snapshot.
      expect(await pullOk(head, noDb)).toEqual({ changes: [], cursor: head });
      expect(await pullWith(head, "reviewQueue=1")).toEqual({ changes: [], cursor: head });
    });

    it("restore sends the snapshot only on the last page (fewer than 200 rows)", async () => {
      await seedItems();
      const payload = { kind: "PROFILE_UPDATED", profileId: "p1", nickname: "N", grade: 2 };
      await db.execute(sql`
        INSERT INTO change_feed (decision_id, kind, target_id, source, payload)
        SELECT gen_random_uuid(), 'PROFILE_UPDATED', 'p1', 'web', ${JSON.stringify(payload)}::jsonb FROM generate_series(1, 205)`);
      env.HB_KV.data.set("head", "205");
      const first = await pullWith(0, "reviewQueue=restore");
      expect(first.changes).toHaveLength(200);
      expect(first.reviewQueue).toBeUndefined();
      const second = await pullWith(first.cursor, "reviewQueue=restore");
      expect(second.changes).toHaveLength(5);
      expect(second.reviewQueue).toHaveLength(2);
    });

    it("an older tablet (no reviewQueue query) never gets REVIEW_ITEM_MANAGED, but its cursor moves past it", async () => {
      await seedItems();
      const managed = await applyDecision(testDeps(db, env), {
        kind: "review.manage", decisionId: uuid(7), lessonId: "l1", itemId: "plain", action: "SKIP_NEXT",
      }, "web");
      expect(managed.kind).toBe("applied");
      const old = await pullOk(0);
      expect(old.changes).toEqual([]);
      expect(old.cursor).toBeGreaterThan(0);
      const upgraded = await pullWith(0, "reviewQueue=1");
      expect(upgraded.changes.map((c) => c.change)).toEqual([
        { kind: "REVIEW_ITEM_MANAGED", queue: { itemId: "plain", retired: false, skipRevision: 1, skippedRevision: 0, retiredByParent: false } },
      ]);
    });
  });

  it("400 for a missing or bad cursor", async () => {
    for (const after of ["", "-1", "abc", "1.5"]) {
      const res = await pull(after, noDb);
      expect(res.status).toBe(400);
    }
  });
});
