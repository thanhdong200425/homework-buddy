// OWNER: server-ai. Port of feature/character/StreakCalculator.kt (same results, shared fixtures in
// test/fixtures/streak-cases.json; the Kotlin SharedFixturesTest reads the same file).

const DAY_MS = 86_400_000;
const VIETNAM_OFFSET_MS = 7 * 3_600_000; // Asia/Ho_Chi_Minh is UTC+7, no daylight saving time.

/** "YYYY-MM-DD" → days since 1970-01-01. Throws on a bad date (a bug in the caller). */
function epochDay(date: string): number {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(date);
  if (!m) throw new Error("streak: bad date");
  const ms = Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3]));
  // Date.UTC accepts "2026-02-31" and moves it to March. Check that the date really exists.
  if (new Date(ms).toISOString().slice(0, 10) !== date) throw new Error("streak: bad date");
  return ms / DAY_MS;
}

/** Saturday or Sunday. */
function isWeekend(day: number): boolean {
  const weekday = new Date(day * DAY_MS).getUTCDay(); // 0 = Sunday, 6 = Saturday
  return weekday === 0 || weekday === 6;
}

/**
 * The streak from finished sessions (port of StreakCalculator.current).
 * doneDays and today are Vietnam dates "YYYY-MM-DD".
 *
 * Rules, walking back day by day from today:
 * - Today not done yet: no break, start from yesterday (today is still in progress). Today done: +1.
 * - Monday to Friday not done: the streak ends there.
 * - Saturday or Sunday not done: skip it (no break, no +1). Saturday or Sunday done: +1.
 */
export function currentStreak(doneDays: ReadonlySet<string>, today: string): number {
  const done = new Set<number>();
  for (const d of doneDays) done.add(epochDay(d));
  if (done.size === 0) return 0;
  // Stop at the earliest done day. Every day before it is not done, so it cannot add to the streak.
  const earliest = Math.min(...done);
  const todayDay = epochDay(today);
  let streak = done.has(todayDay) ? 1 : 0;
  for (let day = todayDay - 1; day >= earliest; day--) {
    if (done.has(day)) streak++;
    else if (isWeekend(day)) continue;
    else break;
  }
  return streak;
}

/** One streak run: done days with no missed Monday–Friday between them. days[0] = start. */
export interface StreakRun {
  start: string;
  days: string[];
}

/**
 * All streak runs, oldest first (rewards, CONTRACT.md §15). Same rules as currentStreak:
 * - A Monday to Friday that is not done, between two done days, ends a run.
 * - A Saturday or Sunday that is not done does not end a run. A done weekend day is in the run (+1).
 * So while the streak is still going, the last run has currentStreak days.
 */
export function streakRuns(doneDays: ReadonlySet<string>): StreakRun[] {
  const sorted = [...doneDays].map((d) => ({ day: epochDay(d), text: d })).sort((a, b) => a.day - b.day);
  const runs: StreakRun[] = [];
  let current: StreakRun | null = null;
  let previous = 0;
  for (const { day, text } of sorted) {
    if (current !== null && !missedWeekday(previous, day)) {
      current.days.push(text);
    } else {
      current = { start: text, days: [text] };
      runs.push(current);
    }
    previous = day;
  }
  return runs;
}

/**
 * True when the run is still going on [today] (Vietnam date "YYYY-MM-DD"), with the same rules as currentStreak:
 * - Today not done yet is no break (today is still in progress).
 * - A Saturday or Sunday that is not done is skipped. A Monday to Friday that is not done ends the run.
 * So the run is alive when no Monday to Friday lies strictly between its last day and today.
 * Then currentStreak(doneDays, today) = run.days.length for the latest run.
 * A last day after today (for example the tablet clock is a little ahead) also counts as alive.
 */
export function runIsAlive(run: StreakRun, today: string): boolean {
  const last = run.days.at(-1);
  if (last === undefined) return false;
  return !missedWeekday(epochDay(last), epochDay(today));
}

/** True when a Monday to Friday lies strictly between the two days. At most 3 steps: 3 days in a row always hold one. */
function missedWeekday(from: number, to: number): boolean {
  for (let day = from + 1; day < to; day++) {
    if (!isWeekend(day)) return true;
  }
  return false;
}

/** The Vietnam date "YYYY-MM-DD" of an instant (port of AppClock.dateOf). */
export function vietnamDate(instant: Date): string {
  return new Date(instant.getTime() + VIETNAM_OFFSET_MS).toISOString().slice(0, 10);
}
