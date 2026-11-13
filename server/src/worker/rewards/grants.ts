// OWNER: server-sync. Makes reward grants after a push with finished sessions, and after the parent
// creates or edits a reward on the web (CONTRACT.md §15).
// - Only the latest streak run of the child counts: streakRuns(doneDays).at(-1). It must still be
//   alive today (Vietnam date, runIsAlive: same weekend rule as currentStreak). A run that already
//   ended never earns a grant (the user's rule: a smaller streak_days later gives no grant for old runs).
// - A reward qualifies when it is not archived, the run has at least streak_days days, and the run
//   has at least one done day on or after the Vietnam date of its created_at. The whole run counts,
//   also the days before the reward existed (the user's choice on 2026-11-13).
// - earned_on = the later of run.days[streak_days - 1] and the first run day on or after that date.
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
import { runIsAlive, streakRuns, type StreakRun } from "../stats/streak";
import { epochDay } from "../sync/bootstrap";

type RewardRow = typeof rewards.$inferSelect;
type NewGrant = typeof rewardGrants.$inferInsert;

/**
 * Makes the new grants of these children. Safe to run many times (unique reward_id + run_start).
 * The caller catches errors: the push or the reward is saved already. The next push with a finished
 * session, or the next edit of the reward, tries again.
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
  const today = vnDay(now);
  const wanted: NewGrant[] = [];
  for (const [profileId, list] of groupByProfile(active)) {
    const doneDays = (await doneDaysByProfile(deps.db, profileId)).get(profileId) ?? new Set<string>();
    const run = streakRuns(doneDays).at(-1);
    // A run that already ended never earns a grant, also when the parent lowers streak_days later.
    if (!run || !runIsAlive(run, today)) continue;
    for (const r of list) {
      const earnedOn = earnedDay(run, vnDay(r.createdAt), r.streakDays);
      if (earnedOn === null) continue;
      wanted.push({
        rewardId: r.id,
        profileId,
        runStart: run.start,
        earnedOn,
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

/**
 * The day the run earns the reward, or null when it does not earn it (yet).
 * createdDay is the Vietnam date of the reward's created_at. Dates are "YYYY-MM-DD", so text order is date order.
 * - The run needs streakDays days. Days before createdDay count too.
 * - The run needs one day on or after createdDay: the child studied at least once after the reward existed.
 *   So a run that ended before the reward was created never counts.
 */
export function earnedDay(run: StreakRun, createdDay: string, streakDays: number): string | null {
  const reached = run.days[streakDays - 1];
  const firstAfter = run.days.find((day) => day >= createdDay);
  if (reached === undefined || firstAfter === undefined) return null;
  return reached > firstAfter ? reached : firstAfter;
}

function groupByProfile(rows: RewardRow[]): Map<string, RewardRow[]> {
  const map = new Map<string, RewardRow[]>();
  for (const r of rows) map.set(r.profileId, [...(map.get(r.profileId) ?? []), r]);
  return map;
}
