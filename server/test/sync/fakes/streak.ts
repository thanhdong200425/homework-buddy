// Test fake for server-ai's stats/streak.ts: same rules as StreakCalculator.kt, small and slow is fine.
export function currentStreak(doneDays: ReadonlySet<string>, today: string): number {
  if (doneDays.size === 0) return 0;
  const earliest = [...doneDays].sort()[0] as string;
  const day = new Date(`${today}T00:00:00Z`);
  let streak = doneDays.has(today) ? 1 : 0;
  day.setUTCDate(day.getUTCDate() - 1);
  for (;;) {
    const key = day.toISOString().slice(0, 10);
    if (key < earliest) break;
    const weekend = day.getUTCDay() === 0 || day.getUTCDay() === 6;
    if (doneDays.has(key)) streak++;
    else if (!weekend) break;
    day.setUTCDate(day.getUTCDate() - 1);
  }
  return streak;
}

/** Same rules as streakRuns: a missed Monday–Friday between two done days starts a new run. */
export function streakRuns(doneDays: ReadonlySet<string>): { start: string; days: string[] }[] {
  const runs: { start: string; days: string[] }[] = [];
  let previous: string | null = null;
  for (const key of [...doneDays].sort()) {
    const last = runs[runs.length - 1];
    if (last && previous !== null && !weekdayBetween(previous, key)) last.days.push(key);
    else runs.push({ start: key, days: [key] });
    previous = key;
  }
  return runs;
}

/** Same rules as runIsAlive: no missed Monday–Friday between the run's last day and today. */
export function runIsAlive(run: { days: string[] }, today: string): boolean {
  const last = run.days[run.days.length - 1];
  return last !== undefined && !weekdayBetween(last, today);
}

function weekdayBetween(from: string, to: string): boolean {
  const day = new Date(`${from}T00:00:00Z`);
  day.setUTCDate(day.getUTCDate() + 1);
  while (day.toISOString().slice(0, 10) < to) {
    if (day.getUTCDay() !== 0 && day.getUTCDay() !== 6) return true;
    day.setUTCDate(day.getUTCDate() + 1);
  }
  return false;
}
