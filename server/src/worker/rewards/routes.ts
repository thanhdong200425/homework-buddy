// OWNER: server-sync. Mounted at /api/web (session + CSRF from index.ts): the parent's rewards
// (CONTRACT.md §15). Shapes: the "Rewards" part of src/shared/web-api.ts.
// - Plain writes, not decisions: the tablet never gets reward definitions, only grants.
// - The browser makes the reward id, so a retried create answers the saved row (no second reward).
// - Delete = archived_at. Grants that the child earned stay, and keep their own copy of the texts.
// - Create and edit check the child's streak at once (grantRewards). So a run that already reaches
//   the reward gets the grant now, not only after the next push. Delete does not grant.
import { and, asc, desc, eq, isNull, sql } from "drizzle-orm";
import { Hono, type Context } from "hono";
import { z } from "zod";
import { type KidRewards, type RewardDto, type RewardGrantRow, WebRewardCreate, WebRewardUpdate } from "../../shared/web-api";
import type { Db } from "../db/client";
import { profiles, rewardGrants, rewards } from "../db/schema";
import { errorName } from "../decisions";
import { depsOf } from "../deps";
import type { AppEnv } from "../env";
import { fail } from "../http/errors";
import { readJson } from "../sync/routes";
import { grantRewards } from "./grants";

type Out<T extends z.ZodType> = z.infer<T>;
type RewardRow = typeof rewards.$inferSelect;
type GrantRow = typeof rewardGrants.$inferSelect;

/** Reward bodies are tiny (an emoji, a title of at most 60 characters, a number). */
const MAX_BODY_BYTES = 4 * 1024;

export const rewardWebRoutes = new Hono<AppEnv>();

rewardWebRoutes.get("/kids/:profileId/rewards", async (c) => {
  const db = c.var.db;
  const profileId = c.req.param("profileId");
  if (!(await profileExists(db, profileId))) return fail(c, "NOT_FOUND", "Unknown profile");
  const [rewardRows, grantRows] = await Promise.all([
    db
      .select()
      .from(rewards)
      .where(and(eq(rewards.profileId, profileId), isNull(rewards.archivedAt)))
      .orderBy(asc(rewards.createdAt), asc(rewards.id)),
    db
      .select()
      .from(rewardGrants)
      .where(eq(rewardGrants.profileId, profileId))
      .orderBy(desc(rewardGrants.earnedAt), asc(rewardGrants.id)),
  ]);
  const answer: Out<typeof KidRewards> = { rewards: rewardRows.map(rewardDto), grants: grantRows.map(grantRow) };
  return c.json(answer);
});

rewardWebRoutes.post("/rewards", async (c) => {
  const body = await bodyOf(c, WebRewardCreate);
  const fields = body && trimmed(body);
  if (!body || !fields) return fail(c, "INVALID_BODY", "Bad reward body");
  const db = c.var.db;
  if (!(await profileExists(db, body.profileId))) return fail(c, "NOT_FOUND", "Unknown profile");
  const now = c.var.now();
  await db
    .insert(rewards)
    .values({ id: body.id, profileId: body.profileId, ...fields, createdAt: now, updatedAt: now })
    .onConflictDoNothing({ target: rewards.id });
  // The same id again (a retry after a lost answer): the saved row, not the new body.
  const [row] = await db.select().from(rewards).where(eq(rewards.id, body.id));
  if (!row) return fail(c, "INTERNAL", "Reward not saved");
  // A retry runs the check again. That is safe: the unique (reward_id, run_start) keeps one grant.
  await grantNow(c, row.profileId);
  return c.json(rewardDto(row));
});

rewardWebRoutes.patch("/rewards/:id", async (c) => {
  const id = c.req.param("id");
  // rewards.id is a uuid column: another text would be a Postgres error, so it is simply unknown.
  if (!isUuid(id)) return fail(c, "NOT_FOUND", "Unknown reward");
  const body = await bodyOf(c, WebRewardUpdate);
  const fields = body && trimmed(body);
  if (!fields) return fail(c, "INVALID_BODY", "Bad reward body");
  const [row] = await c.var.db
    .update(rewards)
    .set({ ...fields, updatedAt: c.var.now() })
    .where(and(eq(rewards.id, id), isNull(rewards.archivedAt)))
    .returning();
  if (!row) return fail(c, "NOT_FOUND", "Unknown reward");
  await grantNow(c, row.profileId);
  return c.json(rewardDto(row));
});

rewardWebRoutes.delete("/rewards/:id", async (c) => {
  const id = c.req.param("id");
  if (!isUuid(id)) return fail(c, "NOT_FOUND", "Unknown reward");
  // One statement: an archived reward keeps its first archived_at, so deleting twice is fine.
  const rows = await c.var.db
    .update(rewards)
    .set({ archivedAt: sql`coalesce(${rewards.archivedAt}, ${c.var.now().toISOString()}::timestamptz)` })
    .where(eq(rewards.id, id))
    .returning({ id: rewards.id });
  if (rows.length === 0) return fail(c, "NOT_FOUND", "Unknown reward");
  return c.body(null, 204);
});

/**
 * Grants the rewards that the child's current run already reaches (CONTRACT.md §15).
 * An error is only logged (the error name): the reward is saved, so the answer stays 200.
 * The next push with a finished session, or the next edit, tries again.
 */
async function grantNow(c: Context<AppEnv>, profileId: string): Promise<void> {
  try {
    await grantRewards(depsOf(c), [profileId]);
  } catch (err) {
    console.error("reward_grant_failed", errorName(err));
  }
}

// ---------------------------------------------------------------------------------------------
// Helpers (small copies of the ones in web/routes.ts, so the two files do not depend on each other)
// ---------------------------------------------------------------------------------------------

/** Body checked with a web-api.ts schema. null = not JSON, too large, or the wrong shape. */
async function bodyOf<T extends z.ZodType>(c: Context<AppEnv>, schema: T): Promise<z.infer<T> | null> {
  const body = await readJson(c.req.raw, MAX_BODY_BYTES);
  if (!body.ok) return null;
  const parsed = schema.safeParse(body.value);
  return parsed.success ? parsed.data : null;
}

/** emoji and title trimmed. null = one of them is empty after the trim (for example only spaces). */
function trimmed(body: { emoji: string; title: string; streakDays: number }) {
  const emoji = body.emoji.trim();
  const title = body.title.trim();
  if (emoji === "" || title === "") return null;
  return { emoji, title, streakDays: body.streakDays };
}

function isUuid(id: string): boolean {
  return z.uuid().safeParse(id).success;
}

async function profileExists(db: Db, id: string): Promise<boolean> {
  const rows = await db.select({ id: profiles.id }).from(profiles).where(eq(profiles.id, id));
  return rows.length > 0;
}

function rewardDto(r: RewardRow): Out<typeof RewardDto> {
  return {
    id: r.id,
    profileId: r.profileId,
    emoji: r.emoji,
    title: r.title,
    streakDays: r.streakDays,
    createdAt: r.createdAt.toISOString(),
    updatedAt: r.updatedAt.toISOString(),
  };
}

function grantRow(g: GrantRow): Out<typeof RewardGrantRow> {
  return {
    id: g.id,
    rewardId: g.rewardId,
    emoji: g.emoji,
    title: g.title,
    streakDays: g.streakDays,
    runStart: g.runStart,
    earnedOn: g.earnedOn,
    earnedAt: g.earnedAt.toISOString(),
    usedAt: g.usedAt?.toISOString() ?? null,
  };
}
