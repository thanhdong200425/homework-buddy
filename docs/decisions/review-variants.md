# Review variants, 3-day schedule, bonus cards

- Decided: 2026-12-02. Spec: `server/CONTRACT.md` §18. Plan: approved in the Claude session on 2026-12-02.
- Problem: the same review question came back word for word for 10+ days (Leitner 1/3/7). From day 3 the
  child remembered the answer and did not think any more. When the parent retired items, a day had only
  1–2 questions.

## Owner's choices

- A card that comes back shows a **variant** (same skill, new numbers or new wording), not the same question.
- Math variants are used at once when code checks the answer. Other subjects wait for "Duyệt" on the web.
- Schedule: 3 reviews on 3 different days, then the card retires. A wrong 3rd review adds 1 more day (max 4).
- A day with fewer than 5 cards is filled with **bonus cards**: only items the child got wrong before.
- Do this before the English plan.

## Choices made during the build (easy to change)

- Review 1 shows the root question. Variants start at review 2. No READY variant → the root again.
- A wrong answer at review 1 or 2 still counts as a review (no reset).
- Old cards keep their current due date. The new rule applies from their next answer.
- 3 variants per item, at most 6 in total (with rejected ones). The Worker cron (every 15 min) makes them.
- Math check: the AI also returns `expression`. Code computes it and compares it with the last number in
  the answer. Wrong → dropped. No operator, or a number that is not in the question → waits for "Duyệt".
- English (`TIENG_ANH`) gets no variants for now.
- Bonus card rules: retired by the schedule (not by the parent), wrong at least once, retired in the last
  14 days, never used as a bonus, has a READY variant, not answered today. At most `5 − due − answered today`.
  A bonus answer never changes the schedule.
- New PENDING variants for a lesson → 1 Telegram message, with no question text.
- After deploy, the cron seeds itself once (`VARIANTS_SEEDED_V1`), so cards already in use also get variants.
- Budget used up → the cron pauses 1 hour (`VARIANTS_PAUSED`), so Neon can sleep.
