# English review (grade 4, exam on 14/12)

- Decided: 2026-12-02. Spec: `server/CONTRACT.md` §19. Plan: `docs/plans/plan-english.md` (approved 2026-12-02).
- Problem: the grade 4 child has an English speaking exam on 14/12 and written exams in the week of 22/12.
  The child only knows single easy words.

## Owner's choices

- 2026-12-01: two phases. Speaking until 14/12 (question → answer patterns, a short talk). Skills after that.
- 2026-12-01: an "Ôn Tiếng Anh" button for an English-only session.
- 2026-12-02: English keeps the §18 schedule (3 reviews on 3 days, then retire). No special English rule.
  - So the owner approves about 2 Units a day, not all at once, to keep practice going until 13/12.
- 2026-12-02: a real API test of about $0.10 is allowed after the emulator check.
- 2026-12-02: no Worker deploy and no tablet install until the owner says yes.

## Choices made during the planning (easy to change)

- Markup in the text fields (`{en:}`, `{nghe:}`, `{chon:}`), not a new column. Why: no DB or sync change.
- English rules are CONTRACT §19 (§18 is the variants section).
- Changed prompts keep their `_v1` names. New prompt `grade_review_en_v1`.
- The `englishLevel` rule exists twice (Kotlin and TypeScript). Both sides test the same examples.

## Choices made during the build (easy to change)

- The plan's "80% of the words" rule for VOICE was replaced after the code review: it accepted a wrong word
  ("under" for "on"). Now VOICE only ignores "a", "an", "the" and split words ("o clock"). Anything else → the AI.
- Short forms equal long forms in local grading ("I'm" = "I am"). "its" stays a word of its own.
- A choice tap is right only for the exact option, so "monday" / "Monday" options work.
- `answerSource` is sent only for English cards. Other subjects send the same request as before.
- Local CORRECT message: "Đúng rồi! Em giỏi lắm.". Local INCORRECT has no message (the hint shows).
- "Ôn Tiếng Anh" is a 4th card on the kid menu, next to "Ôn bài". It hides when its count cannot load.
- Choice options are shuffled with the item id as the seed, so the order is the same in every session.
- The web strips the markup for every subject, not only English (other subjects have no markup).
- The mock Claude server returns an English lesson when a lesson has exactly 3 photos (local tests).
- `npm run eval:english` (manual, real API) checks the English prompts on textbook photos.

## Changes after the real API test (2026-12-02)

- Test: 4 Unit 2 pages (Global Success 4) through the production Worker, then 9 grading calls.
- Choice items had other valid times as wrong options ("It's one fifteen" for "What time is it?").
  - Fix: the 3 lesson prompts say that every item must work without the picture, and a choice item has
    only one sensible option.
- Hints pointed at pictures ("Em nhìn vào tranh có đồng hồ 3:15"). The child sees no picture in a review.
  - Fix: the same prompt rule.
- Haiku graded a Vietnamese answer to a read-aloud item as CORRECT.
  - Fix: the language rule comes first in `grade_review_en_v1`, and the tablet marks such an answer
    INCORRECT without an AI call (`EnglishAnswer.isWrongLanguage`).
  - The tablet check needs Vietnamese tone marks. "thu hai" (no marks) still goes to the AI.
- Owner choice: fix the prompts in code (not only in the web editor).

