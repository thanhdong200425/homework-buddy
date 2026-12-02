// OWNER: server-core. Mounted at /api/device: GET /bootstrap (BootstrapAnswer, CONTRACT §9).
// A fresh install asks for this before it creates the sample profiles.
// Only profiles, READY lessons, their review items and READY variants, reward grants and the feed cursor:
// no PIN, no history.
import { asc, eq, sql } from "drizzle-orm";
import { Hono } from "hono";
import type { z } from "zod";
import type { BootstrapAnswer, ReviewItemDto, RewardGrantDto, Subject as SubjectSchema } from "../../shared/api";
import type { Db } from "../db/client";
import { changeFeed, lessons, profiles, reviewItems, rewardGrants } from "../db/schema";
import type { AppEnv } from "../env";
import { kidLook } from "../profile-look";
import { loadReviewVariants } from "./pull";

const DAY_MS = 86_400_000;

export const bootstrapRoutes = new Hono<AppEnv>();

bootstrapRoutes.get("/bootstrap", async (c) => c.json(await loadBootstrap(c.get("db"))));

/** Everything a new install needs. Exported for tests. */
export async function loadBootstrap(db: Db): Promise<BootstrapAnswer> {
  const [profileRows, lessonRows, itemRows, grantRows, cursorRows, variantRows] = await Promise.all([
    db
      .select({ id: profiles.id, nickname: profiles.nickname, grade: profiles.grade, animal: profiles.animal, color: profiles.color })
      .from(profiles)
      .orderBy(asc(profiles.id)),
    db.select().from(lessons).where(eq(lessons.status, "READY")).orderBy(asc(lessons.createdAt), asc(lessons.id)),
    db
      .select({ item: reviewItems })
      .from(reviewItems)
      .innerJoin(lessons, eq(lessons.id, reviewItems.lessonId))
      .where(eq(lessons.status, "READY"))
      .orderBy(asc(reviewItems.lessonId), asc(reviewItems.position)),
    // Every grant, used and not used (CONTRACT §15): a new install keeps the child's rewards.
    db.select().from(rewardGrants).orderBy(asc(rewardGrants.earnedAt), asc(rewardGrants.id)),
    db.select({ seq: sql<string | null>`max(${changeFeed.seq})` }).from(changeFeed),
    // CONTRACT.md §18: READY variants only (the tablet never sees PENDING or REJECTED ones).
    loadReviewVariants(db),
  ]);

  return {
    profiles: profileRows.map((p) => ({ id: p.id, nickname: p.nickname, grade: p.grade, ...kidLook(p.animal, p.color) })),
    lessons: lessonRows.map((l) => ({
      id: l.id,
      profileId: l.profileId,
      subject: l.subject as Subject,
      title: l.title,
      sourceText: l.sourceText,
      extracted: l.extracted,
      createdAt: l.createdAt.getTime(),
      submittedAt: l.submittedAt?.getTime() ?? null,
      reviewedAt: l.reviewedAt?.getTime() ?? null,
    })),
    items: itemRows.map(({ item }) => toItemDto(item)),
    grants: grantRows.map(toGrantDto),
    cursor: Number(cursorRows[0]?.seq ?? 0),
    reviewVariants: variantRows,
  };
}

type Subject = z.infer<typeof SubjectSchema>;
type ReviewItemRow = typeof reviewItems.$inferSelect;
type GrantRow = typeof rewardGrants.$inferSelect;

function toGrantDto(g: GrantRow): RewardGrantDto {
  return {
    grantId: g.id,
    profileId: g.profileId,
    emoji: g.emoji,
    title: g.title,
    streakDays: g.streakDays,
    earnedOn: epochDay(g.earnedOn),
    earnedAt: g.earnedAt.getTime(),
    usedAt: g.usedAt?.getTime() ?? null,
  };
}

function toItemDto(r: ReviewItemRow): ReviewItemDto {
  return {
    id: r.id,
    lessonId: r.lessonId,
    profileId: r.profileId,
    position: r.position,
    question: r.question,
    answer: r.answer,
    hint: r.hint,
    criteria: r.criteria,
    sourceQuote: r.sourceQuote,
    origin: r.origin as ReviewItemDto["origin"],
    box: r.box,
    dueDate: r.dueDate === null ? null : epochDay(r.dueDate),
    lastResultCorrect: r.lastResultCorrect,
    createdOrder: r.createdOrder,
    // SIMILAR items: the root item of the group (CONTRACT.md §16). The tablet's review picks one card per group.
    similarOf: r.similarOf,
    ...(r.retired || r.skipRevision > 0
      ? {
          queue: {
            itemId: r.id,
            retired: r.retired,
            skipRevision: r.skipRevision,
            skippedRevision: r.skippedRevision,
            retiredByParent: r.retiredByParent,
          },
        }
      : {}),
    // CONTRACT.md §18: needed for bonus cards after a new install.
    everWrong: r.everWrong,
    bonusDate: r.bonusDate === null ? null : epochDay(r.bonusDate),
  };
}

/** "YYYY-MM-DD" → days since 1970-01-01 (the Room column format). */
export function epochDay(date: string): number {
  return Math.round(Date.parse(`${date}T00:00:00Z`) / DAY_MS);
}
