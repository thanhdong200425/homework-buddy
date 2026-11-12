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
