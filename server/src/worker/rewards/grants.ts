// OWNER: server-sync. Makes reward grants after a push with finished sessions (CONTRACT.md §15).
// - Only the latest streak run of the child counts: streakRuns(doneDays).at(-1).
// - A reward qualifies when it is not archived, run.start >= the Vietnam date of its created_at,
//   and the run has at least streak_days days.
// - At most one grant per (reward, run): the unique index reward_grants_run_idx and
//   INSERT ... ON CONFLICT DO NOTHING. So a repeated push, or two pushes at the same time, make one grant.
// - Each new grant writes a REWARD_EARNED change_feed row (source "server") in the same transaction.
//   After the commit, KV "head" gets the highest new seq. No new grant → KV is not touched.
import { and, inArray, isNull } from "drizzle-orm";
import type { Change, ChangeEntry } from "../../shared/api";
import { rewardGrants, rewards } from "../db/schema";
import { publishHead, writeFeed } from "../decisions";
import type { Deps } from "../env";
import { doneDaysByProfile, vnDay } from "../stats/queries";
import { streakRuns } from "../stats/streak";
import { epochDay } from "../sync/bootstrap";

type RewardRow = typeof rewards.$inferSelect;
type NewGrant = typeof rewardGrants.$inferInsert;

/**
 * Makes the new grants of these children. Safe to run many times (unique reward_id + run_start).
 * The caller catches errors: the push is saved already, and the next finished session tries again.
 */
export async function grantRewards(deps: Deps, profileIds: readonly string[]): Promise<void> {
  const ids = [...new Set(profileIds)];
  if (ids.length === 0) return;

  // 1. Active rewards. None → stop here (no done-days query).
  const active = await deps.db
    .select()
    .from(rewards)
    .where(and(inArray(rewards.profileId, ids), isNull(rewards.archivedAt)));
  if (active.length === 0) return;

  // 2. The latest run of each child with rewards, and the rewards it reaches.
  const now = deps.now();
  const wanted: NewGrant[] = [];
  for (const [profileId, list] of groupByProfile(active)) {
    const doneDays = (await doneDaysByProfile(deps.db, profileId)).get(profileId) ?? new Set<string>();
    const run = streakRuns(doneDays).at(-1);
    if (!run) continue;
    for (const r of list) {
      // A run that started before the reward existed is not a "new" run (the user's rule).
      if (run.start < vnDay(r.createdAt) || run.days.length < r.streakDays) continue;
      wanted.push({
        rewardId: r.id,
        profileId,
        runStart: run.start,
        earnedOn: run.days[r.streakDays - 1] as string,
        emoji: r.emoji,
        title: r.title,
        streakDays: r.streakDays,
        earnedAt: now,
      });
    }
  }
  if (wanted.length === 0) return;
  // Why sort: two pushes at the same time then lock the unique index in the same order (no deadlock).
  wanted.sort((a, b) => a.rewardId.localeCompare(b.rewardId));

  // 3. Insert + feed rows in one transaction.
  const entries = await deps.db.transaction(async (tx) => {
    const made = await tx
      .insert(rewardGrants)
      .values(wanted)
      .onConflictDoNothing({ target: [rewardGrants.rewardId, rewardGrants.runStart] })
      .returning();
    const out: ChangeEntry[] = [];
    for (const g of made) {
      const change: Change = {
        kind: "REWARD_EARNED",
        grantId: g.id,
        profileId: g.profileId,
        emoji: g.emoji,
        title: g.title,
        streakDays: g.streakDays,
        earnedOn: epochDay(g.earnedOn),
        earnedAt: g.earnedAt.getTime(),
      };
      out.push(await writeFeed(tx, { decisionId: crypto.randomUUID(), targetId: g.id, source: "server", change, now }));
    }
    return out;
  });
  if (entries.length === 0) return;
  await publishHead(deps.env, Math.max(...entries.map((e) => e.seq)));
}

function groupByProfile(rows: RewardRow[]): Map<string, RewardRow[]> {
  const map = new Map<string, RewardRow[]>();
  for (const r of rows) map.set(r.profileId, [...(map.get(r.profileId) ?? []), r]);
  return map;
}
