// OWNER: server-core. Mounted at /api/device: GET /bootstrap (BootstrapAnswer, CONTRACT §9).
// A fresh install asks for this before it creates the sample profiles.
// Only profiles, READY lessons, their review items and the feed cursor: no PIN, no history.
import { asc, eq, sql } from "drizzle-orm";
import { Hono } from "hono";
import type { z } from "zod";
import type { BootstrapAnswer, ReviewItemDto, Subject as SubjectSchema } from "../../shared/api";
import type { Db } from "../db/client";
import { changeFeed, lessons, profiles, reviewItems } from "../db/schema";
import type { AppEnv } from "../env";

const DAY_MS = 86_400_000;

export const bootstrapRoutes = new Hono<AppEnv>();

bootstrapRoutes.get("/bootstrap", async (c) => c.json(await loadBootstrap(c.get("db"))));

/** Everything a new install needs. Exported for tests. */
export async function loadBootstrap(db: Db): Promise<BootstrapAnswer> {
  const [profileRows, lessonRows, itemRows, cursorRows] = await Promise.all([
    db
      .select({ id: profiles.id, nickname: profiles.nickname, grade: profiles.grade })
      .from(profiles)
      .orderBy(asc(profiles.id)),
    db.select().from(lessons).where(eq(lessons.status, "READY")).orderBy(asc(lessons.createdAt), asc(lessons.id)),
    db
      .select({ item: reviewItems })
      .from(reviewItems)
      .innerJoin(lessons, eq(lessons.id, reviewItems.lessonId))
      .where(eq(lessons.status, "READY"))
      .orderBy(asc(reviewItems.lessonId), asc(reviewItems.position)),
    db.select({ seq: sql<string | null>`max(${changeFeed.seq})` }).from(changeFeed),
  ]);

  return {
    profiles: profileRows,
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
    cursor: Number(cursorRows[0]?.seq ?? 0),
  };
}

type Subject = z.infer<typeof SubjectSchema>;
type ReviewItemRow = typeof reviewItems.$inferSelect;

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
  };
}

/** "YYYY-MM-DD" → days since 1970-01-01 (the Room column format). */
export function epochDay(date: string): number {
  return Math.round(Date.parse(`${date}T00:00:00Z`) / DAY_MS);
}
