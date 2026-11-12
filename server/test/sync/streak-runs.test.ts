// streakRuns (rewards, CONTRACT.md §15): the same weekend rule as currentStreak, as a list of runs.
// November 2026: Mon 2, Mon 9, Mon 16, Mon 23.
import { currentStreak, streakRuns } from "../../src/worker/stats/streak";
import * as fake from "./fakes/streak";
import streak from "../fixtures/streak-cases.json";

const runs = (days: string[]) => streakRuns(new Set(days));

describe("streakRuns", () => {
  it("no done days: no runs", () => {
    expect(runs([])).toEqual([]);
  });

  it("a missed Monday to Friday ends the run", () => {
    // Mon 9, Tue 10, (Wed 11 missed), Thu 12, Fri 13
    expect(runs(["2026-11-12", "2026-11-09", "2026-11-13", "2026-11-10"])).toEqual([
      { start: "2026-11-09", days: ["2026-11-09", "2026-11-10"] },
      { start: "2026-11-12", days: ["2026-11-12", "2026-11-13"] },
    ]);
  });

  it("an empty Saturday and Sunday do not end the run; Fri, Mon, Tue is a run of 3", () => {
    expect(runs(["2026-11-13", "2026-11-16", "2026-11-17"])).toEqual([
      { start: "2026-11-13", days: ["2026-11-13", "2026-11-16", "2026-11-17"] },
    ]);
  });

  it("done weekend days are in the run (+1 each)", () => {
    expect(runs(["2026-11-13", "2026-11-14", "2026-11-15", "2026-11-16"])).toEqual([
      { start: "2026-11-13", days: ["2026-11-13", "2026-11-14", "2026-11-15", "2026-11-16"] },
    ]);
  });

  it("a missed Friday ends the run even across the weekend", () => {
    // Thu 12, (Fri 13 missed), Sat 14, Mon 16
    expect(runs(["2026-11-12", "2026-11-14", "2026-11-16"])).toEqual([
      { start: "2026-11-12", days: ["2026-11-12"] },
      { start: "2026-11-14", days: ["2026-11-14", "2026-11-16"] },
    ]);
  });

  it("only weekend days: one run; a run can start on a Saturday", () => {
    expect(runs(["2026-11-14", "2026-11-15"])).toEqual([{ start: "2026-11-14", days: ["2026-11-14", "2026-11-15"] }]);
  });

  it("across a year end, and a long gap starts a new run", () => {
    expect(runs(["2026-12-31", "2027-01-01", "2027-01-04", "2027-03-01"])).toEqual([
      { start: "2026-12-31", days: ["2026-12-31", "2027-01-01", "2027-01-04"] },
      { start: "2027-03-01", days: ["2027-03-01"] },
    ]);
  });

  it("throws on a bad date (a bug in the caller)", () => {
    expect(() => runs(["2026-02-31"])).toThrow();
  });

  describe("streak-cases.json", () => {
    // While the streak is still going (expected > 0), the last run of the done days up to today
    // is the current streak. So a reward and the streak number on the web always agree.
    const going = streak.current.filter((c) => c.expected > 0);

    it("has cases to check", () => {
      expect(going.length).toBeGreaterThan(5);
    });

    it.each(going.map((c) => [c.note, c] as const))("last run = currentStreak: %s", (_note, c) => {
      const upToToday = new Set(c.doneDays.filter((d) => d <= c.today));
      expect(streakRuns(upToToday).at(-1)?.days).toHaveLength(c.expected);
      expect(currentStreak(upToToday, c.today)).toBe(c.expected);
    });

    it.each(streak.current.map((c) => [c.note, c] as const))("the test fake gives the same runs: %s", (_note, c) => {
      expect(fake.streakRuns(new Set(c.doneDays))).toEqual(streakRuns(new Set(c.doneDays)));
    });
  });
});
