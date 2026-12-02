import { eq } from "drizzle-orm";
import { BootstrapAnswer } from "../../src/shared/api";
import type { Db } from "../../src/worker/db/client";
import { changeFeed, profiles, reviewItems, reviewVariants, rewardGrants, rewards } from "../../src/worker/db/schema";
import { bootstrapRoutes, epochDay } from "../../src/worker/sync/bootstrap";
import { fakeEnv, mountForTest } from "../helpers/fakes";
import { addLesson, addProfile, freshDb } from "./rows";

const device = { id: "00000000-0000-4000-8000-000000000001", name: "Tab" };

async function addItem(
  db: Db,
  id: string,
  lessonId: string,
  o: { position: number; dueDate?: string | null; origin?: string; similarOf?: string | null },
) {
  await db.insert(reviewItems).values({
    id,
    lessonId,
    profileId: "kid2",
    position: o.position,
    question: `Q ${id}`,
    answer: `A ${id}`,
    hint: "",
    criteria: "",
    sourceQuote: "quote",
    origin: o.origin ?? "BOOK",
    similarOf: o.similarOf ?? null,
    box: 2,
    dueDate: o.dueDate ?? null,
    lastResultCorrect: o.dueDate ? true : null,
    createdOrder: 1_700_000_000_000_000 + o.position,
  });
}

async function get(db: Db) {
  const app = mountForTest(bootstrapRoutes, "/api/device", { db, device });
  const res = await app.request("/api/device/bootstrap", {}, fakeEnv());
  expect(res.status).toBe(200);
  return BootstrapAnswer.parse(await res.json());
}

describe("GET /api/device/bootstrap", () => {
  let db: Db;
  beforeEach(async () => {
    db = await freshDb();
  });

  it("answers empty lists and cursor 0 for an empty server", async () => {
    expect(await get(db)).toEqual({ profiles: [], lessons: [], items: [], grants: [], cursor: 0, reviewVariants: [] });
  });

  it("profiles carry the child's friend and color (CONTRACT.md §20); a bad or half value is read as no friend", async () => {
    await addProfile(db, "kid2", "Bé lớp 2", 2);
    await addProfile(db, "kid4", "Bé lớp 4", 4);
    await addProfile(db, "kidBad", "Bé lạ", 3);
    await addProfile(db, "kidHalf", "Bé nửa", 3);
    await db.update(profiles).set({ animal: "CAT", color: "PURPLE" }).where(eq(profiles.id, "kid2"));
    await db.update(profiles).set({ animal: "RABBIT", color: "PURPLE" }).where(eq(profiles.id, "kidBad"));
    await db.update(profiles).set({ animal: "DOG", color: null }).where(eq(profiles.id, "kidHalf"));

    expect((await get(db)).profiles).toEqual([
      { id: "kid2", nickname: "Bé lớp 2", grade: 2, animal: "CAT", color: "PURPLE" },
      { id: "kid4", nickname: "Bé lớp 4", grade: 4, animal: null, color: null },
      { id: "kidBad", nickname: "Bé lạ", grade: 3, animal: null, color: null },
      { id: "kidHalf", nickname: "Bé nửa", grade: 3, animal: null, color: null },
    ]);
  });

  it("answers all profiles, READY lessons with their items, and the latest feed seq", async () => {
    await addProfile(db, "kid2", "Bé lớp 2", 2);
    await addProfile(db, "kid4", "Bé lớp 4", 4);
    const reviewedAt = new Date("2026-11-11T12:00:00Z");
    await addLesson(db, "ready", { profileId: "kid2", status: "READY", reviewedAt });
    await addLesson(db, "pending", { profileId: "kid2", status: "PENDING_REVIEW" });
    await addLesson(db, "rejected", { profileId: "kid4", status: "REJECTED", reviewedAt });
    await addItem(db, "i2", "ready", { position: 1, dueDate: "2026-11-12" });
    await addItem(db, "i1", "ready", { position: 0 });
    await addItem(db, "other", "rejected", { position: 0 });
    const decision = (n: number) => `00000000-0000-4000-8000-00000000000${n}`;
    await db.insert(changeFeed).values([
      { decisionId: decision(1), kind: "PIN_SET", targetId: "pin", source: "web", payload: { kind: "PIN_SET", salt: "s", hash: "h", iterations: 120000 } },
      { decisionId: decision(2), kind: "PROFILE_UPDATED", targetId: "kid2", source: "web", payload: {} },
    ]);

    const answer = await get(db);
    expect(answer.profiles).toEqual([
      { id: "kid2", nickname: "Bé lớp 2", grade: 2, animal: null, color: null },
      { id: "kid4", nickname: "Bé lớp 4", grade: 4, animal: null, color: null },
    ]);
    expect(answer.lessons).toEqual([
      {
        id: "ready",
        profileId: "kid2",
        subject: "TIENG_VIET",
        title: "Bài 5: Mùa thu",
        sourceText: "Text of the book page",
        extracted: true,
        createdAt: Date.parse("2026-11-10T02:00:00Z"),
        submittedAt: Date.parse("2026-11-10T02:05:00Z"),
        reviewedAt: reviewedAt.getTime(),
      },
    ]);
    expect(answer.items.map((i) => i.id)).toEqual(["i1", "i2"]);
    expect(answer.items[1]).toEqual({
      id: "i2",
      lessonId: "ready",
      profileId: "kid2",
      position: 1,
      question: "Q i2",
      answer: "A i2",
      hint: "",
      criteria: "",
      sourceQuote: "quote",
      origin: "BOOK",
      box: 2,
      dueDate: Date.UTC(2026, 10, 12) / 86_400_000,
      lastResultCorrect: true,
      createdOrder: 1_700_000_000_000_001,
      similarOf: null,
      everWrong: false,
      bonusDate: null,
    });
    expect(answer.items[0]!.dueDate).toBeNull();
    expect(answer.cursor).toBe(2);
    // No PIN in the answer.
    expect(JSON.stringify(answer)).not.toContain("PIN_SET");
  });

  it("items carry similarOf: the root id for a SIMILAR item, null for the others (CONTRACT §16)", async () => {
    await addProfile(db, "kid2", "Bé lớp 2", 2);
    await addLesson(db, "ready", { profileId: "kid2", status: "READY", reviewedAt: new Date("2026-11-11T12:00:00Z") });
    await addItem(db, "root", "ready", { position: 0 });
    await addItem(db, "sim", "ready", { position: 1, origin: "SIMILAR", similarOf: "root" });
    await addItem(db, "lone", "ready", { position: 2, origin: "SIMILAR" });

    const answer = await get(db);
    expect(answer.items.map((i) => [i.id, i.origin, i.similarOf])).toEqual([
      ["root", "BOOK", null],
      ["sim", "SIMILAR", "root"],
      ["lone", "SIMILAR", null],
    ]);
  });

  it("answers READY variants of READY lessons, and the §18 item fields (CONTRACT.md §18)", async () => {
    await addProfile(db, "kid2", "Bé lớp 2", 2);
    await addLesson(db, "ready", { profileId: "kid2", status: "READY", reviewedAt: new Date("2026-11-11T12:00:00Z") });
    await addLesson(db, "pending", { profileId: "kid2", status: "PENDING_REVIEW" });
    await addItem(db, "root", "ready", { position: 0, dueDate: "2026-11-01" });
    await db.update(reviewItems).set({ retired: true, retiredByParent: true, everWrong: true, bonusDate: "2026-11-05" });
    const variant = (id: string, lessonId: string, position: number, status: string) => ({
      id, itemId: "root", profileId: "kid2", lessonId, position, question: `V ${id}`, answer: "7", hint: "h", criteria: "", status,
    });
    await db.insert(reviewVariants).values([
      variant("b", "ready", 2, "READY"),
      variant("a", "ready", 1, "READY"),
      variant("p", "ready", 3, "PENDING"),
      variant("r", "ready", 4, "REJECTED"),
      variant("x", "pending", 1, "READY"),
    ]);

    const answer = await get(db);
    expect(answer.reviewVariants).toEqual([
      { id: "a", itemId: "root", position: 1, question: "V a", answer: "7", hint: "h", criteria: "" },
      { id: "b", itemId: "root", position: 2, question: "V b", answer: "7", hint: "h", criteria: "" },
    ]);
    expect(answer.items[0]).toMatchObject({
      everWrong: true,
      bonusDate: Date.UTC(2026, 10, 5) / 86_400_000,
      queue: { itemId: "root", retired: true, skipRevision: 0, skippedRevision: 0, retiredByParent: true },
    });
  });

  it("answers every reward grant (used and not used), oldest first, with epoch day and epoch millis", async () => {
    await addProfile(db, "kid2", "Bé lớp 2", 2);
    await addProfile(db, "kid4", "Bé lớp 4", 4);
    const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, "0")}`;
    const created = new Date("2026-11-01T00:00:00Z");
    await db.insert(rewards).values([
      { id: uuid(1), profileId: "kid2", emoji: "🍦", title: "Ăn kem", streakDays: 3, createdAt: created, updatedAt: created },
      // An archived reward: its grant is still sent (the child can still use it).
      { id: uuid(2), profileId: "kid4", emoji: "🎮", title: "Chơi game", streakDays: 5, createdAt: created, updatedAt: created, archivedAt: created },
    ]);
    const grant = (id: number, rewardId: number, profileId: string, earnedAt: string, usedAt: string | null) => ({
      id: uuid(id),
      rewardId: uuid(rewardId),
      profileId,
      runStart: "2026-11-09",
      earnedOn: "2026-11-11",
      emoji: rewardId === 1 ? "🍦" : "🎮",
      title: rewardId === 1 ? "Ăn kem" : "Chơi game",
      streakDays: rewardId === 1 ? 3 : 5,
      earnedAt: new Date(earnedAt),
      usedAt: usedAt === null ? null : new Date(usedAt),
      usedBy: usedAt === null ? null : device.id,
    });
    await db.insert(rewardGrants).values([
      grant(12, 2, "kid4", "2026-11-11T05:00:00Z", null),
      grant(11, 1, "kid2", "2026-11-11T03:00:00Z", "2026-11-12T01:00:00Z"),
    ]);

    const answer = await get(db);
    expect(answer.grants).toEqual([
      {
        grantId: uuid(11),
        profileId: "kid2",
        emoji: "🍦",
        title: "Ăn kem",
        streakDays: 3,
        earnedOn: 20_768,
        earnedAt: Date.parse("2026-11-11T03:00:00Z"),
        usedAt: Date.parse("2026-11-12T01:00:00Z"),
      },
      {
        grantId: uuid(12),
        profileId: "kid4",
        emoji: "🎮",
        title: "Chơi game",
        streakDays: 5,
        earnedOn: 20_768,
        earnedAt: Date.parse("2026-11-11T05:00:00Z"),
        usedAt: null,
      },
    ]);
  });

  it("epochDay matches the Room epoch-day column", () => {
    expect(epochDay("1970-01-01")).toBe(0);
    expect(epochDay("2026-11-12")).toBe(20_769);
  });
});
