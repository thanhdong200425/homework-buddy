// grantRewards (CONTRACT.md §15) through the real push route: PGlite, real streak code.
// November 2026: Mon 2, Mon 9, Mon 16, Mon 23. NOW = Thu 2026-11-12 10:00 Vietnam time.
import { asc, eq } from "drizzle-orm";
import { PushAnswer, type PushRow } from "../../src/shared/api";
import type { Db } from "../../src/worker/db/client";
import * as s from "../../src/worker/db/schema";
import { earnedDay, grantRewards } from "../../src/worker/rewards/grants";
import { applyPush } from "../../src/worker/sync/push";
import { syncRoutes } from "../../src/worker/sync/routes";
import { epochDay } from "../../src/worker/sync/bootstrap";
import { fakeCtx, fakeEnv, mountForTest } from "../helpers/fakes";
import { DEVICE, DEVICE_ID, INSTALL, jsonInit, NOW, pushBody, resetDb, room, testDeps, U } from "../sync/support";

vi.mock("../../src/worker/notify/telegram", () => ({ messageFor: vi.fn(async () => null), queueNotification: vi.fn() }));

const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
const R1 = uuid(1);
const R2 = uuid(2);

let db: Db;
let env: ReturnType<typeof fakeEnv>;
let seq = 0;
let now: Date;

beforeEach(async () => {
  db = await resetDb();
  env = fakeEnv();
  seq = 0;
  now = NOW;
  vi.clearAllMocks();
  for (const id of ["p1", "p2"]) {
    await db.insert(s.profiles).values({ id, nickname: id === "p1" ? "Bin" : "Na", grade: 2, srcInstall: INSTALL, srcSeq: 1 });
  }
});

/** Epoch millis of [hour]:00 Vietnam time on [day]. */
const vn = (day: string, hour = 10) => Date.parse(`${day}T00:00:00Z`) + (hour - 7) * 3_600_000;

/** Moves the test clock to 20:00 Vietnam time on [day]: the push comes soon after the session. */
const todayIs = (day: string) => {
  now = new Date(vn(day, 20));
};

/** A finished check session on that Vietnam day. */
const done = (day: string, profileId = "p1"): PushRow =>
  U("check_sessions", room.checkSession(`cs-${profileId}-${day}`, profileId, { startedAt: vn(day), completedAt: vn(day) + 600_000 }), ++seq);

async function addReward(id: string, o: { days: number; created: string; emoji?: string; title?: string; profileId?: string }) {
  const createdAt = new Date(o.created);
  await db.insert(s.rewards).values({
    id,
    profileId: o.profileId ?? "p1",
    emoji: o.emoji ?? "🍦",
    title: o.title ?? "Ăn kem",
    streakDays: o.days,
    createdAt,
    updatedAt: createdAt,
  });
}

function app(database: Db = db) {
  return mountForTest(syncRoutes, "/api/device", { db: database, device: DEVICE, now: () => now });
}

async function push(rows: PushRow[], database: Db = db) {
  const res = await app(database).request("/api/device/sync/push", jsonInit("POST", pushBody(rows)), env, fakeCtx().ctx);
  expect(res.status).toBe(200);
  return PushAnswer.parse(await res.json()).acked;
}

const pushDays = (...days: string[]) => push(days.map((d) => done(d)));
const grants = () => db.select().from(s.rewardGrants).orderBy(asc(s.rewardGrants.runStart), asc(s.rewardGrants.streakDays));
const feed = () => db.select().from(s.changeFeed).orderBy(asc(s.changeFeed.seq));

/** A db that records which top-level methods were used (and can make one of them fail). */
function spyDb(failOn?: string) {
  const used: string[] = [];
  const proxy = new Proxy(db, {
    get(target, prop, receiver) {
      used.push(String(prop));
      if (prop === failOn) throw new TypeError("db down");
      const value = Reflect.get(target, prop, receiver);
      return typeof value === "function" ? value.bind(target) : value;
    },
  });
  return { db: proxy, used };
}

describe("grantRewards after a push", () => {
  it("a new run of 3 days: one grant, one REWARD_EARNED from the server, and KV head", async () => {
    await addReward(R1, { days: 3, created: "2026-11-09T01:00:00Z" }); // Mon 9, 08:00 Vietnam time
    await pushDays("2026-11-09", "2026-11-10");
    expect(await grants()).toEqual([]);
    expect(env.HB_KV.data.has("head")).toBe(false); // no grant → KV not touched

    await pushDays("2026-11-11");
    const [grant, ...more] = await grants();
    expect(more).toEqual([]);
    expect(grant).toMatchObject({
      rewardId: R1,
      profileId: "p1",
      runStart: "2026-11-09",
      earnedOn: "2026-11-11",
      emoji: "🍦",
      title: "Ăn kem",
      streakDays: 3,
      usedAt: null,
      usedBy: null,
      decisionId: null,
    });
    expect(grant?.earnedAt.toISOString()).toBe(NOW.toISOString());

    const [row, ...others] = await feed();
    expect(others).toEqual([]);
    expect(row).toMatchObject({ kind: "REWARD_EARNED", targetId: grant?.id, source: "server" });
    expect(row?.decisionId).toMatch(/^[0-9a-f-]{36}$/);
    expect(row?.payload).toEqual({
      kind: "REWARD_EARNED",
      grantId: grant?.id,
      profileId: "p1",
      emoji: "🍦",
      title: "Ăn kem",
      streakDays: 3,
      earnedOn: epochDay("2026-11-11"),
      earnedAt: NOW.getTime(),
    });
    expect(env.HB_KV.data.get("head")).toBe(String(row?.seq));
  });

  it("the same push again, or a 4th day in the same run: still one grant", async () => {
    await addReward(R1, { days: 3, created: "2026-11-01T00:00:00Z" });
    const rows = ["2026-11-09", "2026-11-10", "2026-11-11"].map((d) => done(d));
    await push(rows);
    env.HB_KV.data.delete("head");
    await push(rows);
    await pushDays("2026-11-12");
    expect(await grants()).toHaveLength(1);
    expect(await feed()).toHaveLength(1);
    expect(env.HB_KV.data.has("head")).toBe(false); // nothing new → no KV write
  });

  it("a missed weekday, then a new run of 3 days: a second grant", async () => {
    await addReward(R1, { days: 3, created: "2026-10-30T00:00:00Z" });
    todayIs("2026-11-04");
    await pushDays("2026-11-02", "2026-11-03", "2026-11-04"); // Mon–Wed; Thu 5 missed
    todayIs("2026-11-09");
    await pushDays("2026-11-06", "2026-11-09"); // Fri, (weekend), Mon
    expect(await grants()).toHaveLength(1);
    todayIs("2026-11-10");
    await pushDays("2026-11-10");
    expect((await grants()).map((g) => [g.runStart, g.earnedOn])).toEqual([
      ["2026-11-02", "2026-11-04"],
      ["2026-11-06", "2026-11-10"],
    ]);
    expect(await feed()).toHaveLength(2);
  });

  // The rule changed on 2026-11-13 (the user's choice): before, a run that started before the reward
  // day got nothing, and the child had to miss a school day first.
  it("a run that started before the reward day counts too; the next run gets a second grant", async () => {
    // 00:30 on Tue 10 in Vietnam (still Mon 9 in UTC): the reward day is Tue 10.
    await addReward(R1, { days: 3, created: "2026-11-09T17:30:00Z" });
    await pushDays("2026-11-09", "2026-11-10", "2026-11-11");
    expect((await grants()).map((g) => [g.runStart, g.earnedOn])).toEqual([["2026-11-09", "2026-11-11"]]);
    await pushDays("2026-11-13", "2026-11-16", "2026-11-17"); // Thu 12 missed: a new run
    expect((await grants()).map((g) => [g.runStart, g.earnedOn])).toEqual([
      ["2026-11-09", "2026-11-11"],
      ["2026-11-13", "2026-11-17"],
    ]);
    expect(await feed()).toHaveLength(2);
  });

  it("the real case: run Wed 11, Thu 12, Fri 13 and a 3-day reward made on Thu 12 → a grant on Fri 13", async () => {
    await addReward(R1, { days: 3, created: "2026-11-12T03:00:00Z" }); // Thu 12, 10:00 Vietnam time
    await pushDays("2026-11-11", "2026-11-12"); // today is Thu 12
    expect(await grants()).toEqual([]); // only 2 days
    todayIs("2026-11-13");
    await pushDays("2026-11-13");
    const [grant, ...more] = await grants();
    expect(more).toEqual([]);
    expect(grant).toMatchObject({ rewardId: R1, runStart: "2026-11-11", earnedOn: "2026-11-13", streakDays: 3 });
    const [row] = await feed();
    expect(row).toMatchObject({ kind: "REWARD_EARNED", targetId: grant?.id, source: "server" });
    expect(env.HB_KV.data.get("head")).toBe(String(row?.seq));

    // A second call: still one grant and one feed row, and KV is not touched again.
    env.HB_KV.data.delete("head");
    await grantRewards(testDeps(db, env, () => now), ["p1"]);
    expect(await grants()).toHaveLength(1);
    expect(await feed()).toHaveLength(1);
    expect(env.HB_KV.data.has("head")).toBe(false);
  });

  it("a long enough run with no day on or after the reward day: nothing until the child studies again", async () => {
    await addReward(R1, { days: 2, created: "2026-11-11T03:00:00Z" }); // Wed 11
    todayIs("2026-11-11"); // Wed 11 is not done yet: the run is still alive
    await pushDays("2026-11-09", "2026-11-10"); // Mon, Tue: 2 days, both before the reward day
    await grantRewards(testDeps(db, env, () => now), ["p1"]);
    expect(await grants()).toEqual([]);
    expect(env.HB_KV.data.has("head")).toBe(false);

    // Wed 11 is done: the run already had 2 days, so earnedOn is the first day on or after the reward day.
    await pushDays("2026-11-11");
    expect((await grants()).map((g) => [g.runStart, g.earnedOn])).toEqual([["2026-11-09", "2026-11-11"]]);
  });

  it("a run that ended before the reward was made never counts", async () => {
    await addReward(R1, { days: 3, created: "2026-11-09T03:00:00Z" }); // Mon 9
    await pushDays("2026-11-02", "2026-11-03", "2026-11-04"); // Mon–Wed of the week before; Thu 5 missed
    await grantRewards(testDeps(db, env, () => now), ["p1"]);
    expect(await grants()).toEqual([]);
    expect(await feed()).toEqual([]);
  });

  it("a reward made on a day inside the run: earnedOn is the later of the streak day and the reward day", async () => {
    await addReward(R1, { days: 3, created: "2026-11-10T03:00:00Z" }); // Tue 10: day 3 (Wed 11) is later
    await addReward(R2, { days: 2, created: "2026-11-12T03:00:00Z" }); // Thu 12: later than day 2 (Tue 10)
    await pushDays("2026-11-09", "2026-11-10", "2026-11-11", "2026-11-12");
    expect((await grants()).map((g) => [g.rewardId, g.runStart, g.earnedOn])).toEqual([
      [R2, "2026-11-09", "2026-11-12"],
      [R1, "2026-11-09", "2026-11-11"],
    ]);
  });

  it("streakDays larger than the run: nothing, even with days on or after the reward day", async () => {
    await addReward(R1, { days: 4, created: "2026-11-10T03:00:00Z" }); // Tue 10
    await pushDays("2026-11-09", "2026-11-10", "2026-11-11");
    expect(await grants()).toEqual([]);
    await pushDays("2026-11-12");
    expect((await grants()).map((g) => [g.runStart, g.earnedOn])).toEqual([["2026-11-09", "2026-11-12"]]);
  });

  it("an archived reward gets nothing, also when the current run reaches it", async () => {
    await addReward(R1, { days: 2, created: "2026-11-11T03:00:00Z" });
    await db.update(s.rewards).set({ archivedAt: NOW }).where(eq(s.rewards.id, R1));
    await pushDays("2026-11-10", "2026-11-11", "2026-11-12");
    expect(await grants()).toEqual([]);
    expect(await feed()).toEqual([]);
  });

  it("a run that already ended gets nothing, also from a late push; the new run today does", async () => {
    await addReward(R1, { days: 1, created: "2026-11-01T00:00:00Z" });
    // Today is Thu 12. A session of Mon 9 arrives late: Tue 10 and Wed 11 were missed, so that run ended.
    await pushDays("2026-11-09");
    expect(await grants()).toEqual([]);
    expect(env.HB_KV.data.has("head")).toBe(false);
    await pushDays("2026-11-12");
    expect((await grants()).map((g) => [g.runStart, g.earnedOn])).toEqual([["2026-11-12", "2026-11-12"]]);
  });

  it("a run that starts on the reward day counts", async () => {
    await addReward(R1, { days: 2, created: "2026-11-09T16:30:00Z" }); // 23:30 on Mon 9 in Vietnam
    todayIs("2026-11-10");
    await pushDays("2026-11-09", "2026-11-10");
    expect((await grants()).map((g) => [g.runStart, g.earnedOn])).toEqual([["2026-11-09", "2026-11-10"]]);
  });

  it("an archived reward makes no new grant; the earned grant stays", async () => {
    await addReward(R1, { days: 1, created: "2026-11-01T00:00:00Z" });
    todayIs("2026-11-09");
    await pushDays("2026-11-09");
    expect(await grants()).toHaveLength(1);
    await db.update(s.rewards).set({ archivedAt: NOW }).where(eq(s.rewards.id, R1));
    todayIs("2026-11-11");
    await pushDays("2026-11-11"); // Tue 10 missed: a new run
    const list = await grants();
    expect(list.map((g) => g.runStart)).toEqual(["2026-11-09"]);
    expect(list[0]?.usedAt).toBeNull();
  });

  it("two rewards (3 and 5 days): the right earnedOn, and each grant keeps its own copy", async () => {
    await addReward(R1, { days: 3, created: "2026-11-01T00:00:00Z", emoji: "🍦", title: "Ăn kem" });
    await addReward(R2, { days: 5, created: "2026-11-01T00:00:00Z", emoji: "🎮", title: "Chơi game" });
    todayIs("2026-11-06");
    await pushDays("2026-11-02", "2026-11-03", "2026-11-04", "2026-11-05", "2026-11-06");
    const list = await grants();
    expect(list.map((g) => [g.rewardId, g.runStart, g.earnedOn, g.emoji, g.title, g.streakDays])).toEqual([
      [R1, "2026-11-02", "2026-11-04", "🍦", "Ăn kem", 3],
      [R2, "2026-11-02", "2026-11-06", "🎮", "Chơi game", 5],
    ]);
    const rows = await feed();
    expect(rows.map((r) => r.targetId).sort()).toEqual(list.map((g) => g.id).sort());
    expect(env.HB_KV.data.get("head")).toBe(String(Math.max(...rows.map((r) => r.seq))));

    // A later edit on the web does not change the earned grant.
    await db.update(s.rewards).set({ emoji: "🍕", title: "Ăn pizza", streakDays: 2 }).where(eq(s.rewards.id, R1));
    todayIs("2026-11-09");
    await pushDays("2026-11-09");
    expect((await grants()).find((g) => g.rewardId === R1)).toMatchObject({ emoji: "🍦", title: "Ăn kem", streakDays: 3 });
    expect(await grants()).toHaveLength(2);
  });

  it("a smaller streakDays later: only the current run gets a grant, not the old runs", async () => {
    await addReward(R1, { days: 5, created: "2026-11-01T00:00:00Z" });
    todayIs("2026-11-04");
    await pushDays("2026-11-02", "2026-11-03", "2026-11-04"); // 3 days, then Thu 5 missed
    todayIs("2026-11-09");
    await pushDays("2026-11-06", "2026-11-09");
    expect(await grants()).toEqual([]);
    await db.update(s.rewards).set({ streakDays: 2 }).where(eq(s.rewards.id, R1));
    todayIs("2026-11-10");
    await pushDays("2026-11-10");
    expect((await grants()).map((g) => [g.runStart, g.earnedOn, g.streakDays])).toEqual([["2026-11-06", "2026-11-09", 2]]);
  });

  it("Fri, Mon, Tue is a run of 3 (an empty weekend does not break it)", async () => {
    await addReward(R1, { days: 3, created: "2026-11-01T00:00:00Z" });
    todayIs("2026-11-17");
    await pushDays("2026-11-13", "2026-11-16", "2026-11-17");
    expect((await grants()).map((g) => [g.runStart, g.earnedOn])).toEqual([["2026-11-13", "2026-11-17"]]);
  });

  it("review sessions count too, and one push can grant for two children", async () => {
    await addReward(R1, { days: 1, created: "2026-11-01T00:00:00Z" });
    await addReward(R2, { days: 1, created: "2026-11-01T00:00:00Z", profileId: "p2", emoji: "📚", title: "Đọc truyện" });
    await push([
      U("review_sessions", room.reviewSession("rs1", "p1", { startedAt: vn("2026-11-12"), completedAt: vn("2026-11-12") + 60_000 }), ++seq),
      done("2026-11-12", "p2"),
    ]);
    expect((await grants()).map((g) => [g.profileId, g.title]).sort()).toEqual([
      ["p1", "Ăn kem"],
      ["p2", "Đọc truyện"],
    ]);
  });

  it("two pushes at the same time: one grant and one feed row", async () => {
    await addReward(R1, { days: 1, created: "2026-11-01T00:00:00Z" });
    const rows = [done("2026-11-12")];
    await Promise.all([push(rows), push(rows), grantRewards(testDeps(db, env), ["p1"])]);
    expect(await grants()).toHaveLength(1);
    expect(await feed()).toHaveLength(1);
  });

  it("a push without a finished session does not read rewards", async () => {
    await addReward(R1, { days: 1, created: "2026-11-01T00:00:00Z" });
    const spy = spyDb();
    await push([U("check_sessions", room.checkSession("open", "p1", { completedAt: null }), ++seq)], spy.db);
    expect(spy.used).toContain("transaction");
    expect(spy.used).not.toContain("select");
    expect(await grants()).toEqual([]);
  });

  it("a child without an active reward: one rewards query, no done-days query", async () => {
    await addReward(R1, { days: 1, created: "2026-11-01T00:00:00Z", profileId: "p2" });
    const spy = spyDb();
    await push([done("2026-11-12")], spy.db);
    expect(spy.used.filter((p) => p === "select")).toHaveLength(1);
    expect(spy.used).not.toContain("execute"); // doneDaysByProfile is a raw query
  });

  it("an error in grantRewards is logged; the push still answers 200 with every ack", async () => {
    await addReward(R1, { days: 1, created: "2026-11-01T00:00:00Z" });
    const error = vi.spyOn(console, "error").mockImplementation(() => {});
    const rows = [done("2026-11-12")];
    expect(await push(rows, spyDb("select").db)).toEqual(rows.map((r) => `${r.table}:${r.id}:${r.seq}`));
    expect(error.mock.calls).toEqual([["reward_grant_failed", "TypeError"]]);
    expect(await db.select().from(s.checkSessions)).toHaveLength(1);
    expect(await grants()).toEqual([]);
    error.mockRestore();

    // The next push with a finished session makes the grant.
    await push(rows);
    expect(await grants()).toHaveLength(1);
  });

  it("does nothing for an empty list", async () => {
    await grantRewards({ ...testDeps(db, env), db: spyDb("select").db }, []);
    expect(env.HB_KV.data.size).toBe(0);
  });
});

describe("earnedDay", () => {
  // Fri 13, (weekend), Mon 16, Tue 17: one run of 3 days.
  const run = { start: "2026-11-13", days: ["2026-11-13", "2026-11-16", "2026-11-17"] };

  it("the later of day streakDays and the first day on or after the reward day", () => {
    expect(earnedDay(run, "2026-11-01", 3)).toBe("2026-11-17"); // reward made before the run
    expect(earnedDay(run, "2026-11-13", 2)).toBe("2026-11-16"); // made on the first day
    expect(earnedDay(run, "2026-11-14", 1)).toBe("2026-11-16"); // made on Sat 14: the next done day is Mon 16
    expect(earnedDay(run, "2026-11-17", 2)).toBe("2026-11-17"); // made on the last day
  });

  it("null when the run is too short, or has no day on or after the reward day", () => {
    expect(earnedDay(run, "2026-11-01", 4)).toBeNull();
    expect(earnedDay(run, "2026-11-18", 1)).toBeNull();
  });
});

describe("PushResult.sessionProfiles", () => {
  it("lists the profiles of finished sessions only, once each; rows of an unknown profile are not in it", async () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    const result = await applyPush(
      db,
      DEVICE_ID,
      pushBody([
        done("2026-11-11"),
        done("2026-11-12"),
        U("check_sessions", room.checkSession("open", "p2", { completedAt: null }), ++seq),
        U("review_sessions", room.reviewSession("rs-p2", "p2", { completedAt: null }), ++seq),
        done("2026-11-12", "p9"), // unknown profile: not acked, not in the list
      ]),
      NOW,
    );
    expect(result.sessionProfiles).toEqual(["p1"]);
    warn.mockRestore();
  });
});
