# Product scope and v1 decisions

- Decided: 2026-11-11 (interview with the owner before the project started)
- Moved here from Claude memory on 2026-11-27.

## Product

- Android tablet app. Two children (grade 2 and grade 4) photograph handwritten homework.
  AI reads and grades it. Later they review their lessons.
- The owner is the older sibling, not a parent. Family use only, not for sale.
- Books: "Kết nối tri thức". The task is in the book; the answer is in a separate "vở ô ly"
  notebook.
- Device: one shared Samsung Galaxy Tab S10 FE (10.9", 13 MP rear camera). Two profiles.
- Capture: test both the rear camera (hand-held) and a fixed stand (front camera, the child
  holds the page up).
- Wi-Fi is always on. No offline mode is needed.
- Budget: start with a free tier, then under 100,000 VND/month, up to 300,000 VND/month if the
  app works.
- Review: children add new lessons; the owner reviews them (5–15 minutes a day).
- Help request: a popup on the tablet tells the child to call the owner, plus a push message on
  the owner's phone.
- Voice answers for reading comprehension: yes, in v1.
- Stack: Kotlin + Jetpack Compose.

## AI provider

- Gemini API (AI Studio) terms (from 2026-03-23) forbid apps "directed towards or likely to be
  accessed by" people under 18. Free-tier data may be read by human reviewers. So the owner
  compared providers first.
- Research (2026-11-11):
  - Google Vertex AI also bans apps for under-18 users (Service Terms §20(d)).
  - Cloud Vision OCR has no such clause, but Vietnamese handwriting is "Experimental".
  - OpenAI allows minors with parent consent, but personal data of children under 13 needs Zero
    Data Retention first (needs sales approval).
  - Anthropic allows it with safeguards (AI disclosure, filtering, monitoring). No approval needed.
- Cost estimate for 480 photos + 600 review calls a month: Haiku 5.5 ~$0.57, Sonnet 5.5 ~$11.39,
  gpt-6-luna ~$0.48, gpt-6.1-terra ~$4.83, Gemini 3.1 Flash-Lite ~$1.23 (banned).
- Reading tests:
  - Test 1 (2 compressed Telegram photos, no math): Haiku 4 errors, all marked [?];
    gpt-6-luna 4 errors, none marked. Too small to choose. Details:
    `~/MyApps/homework-checker-test/results/so-sanh-lan-1.md`.
  - Test 2 (15 labeled UIT-HWDB adult images, scored by `scoring/score.py`): Haiku CER 3.3%,
    30/461 words wrong, 0 number errors, 12/27 self-flagged. gpt-6-luna high: CER 3.9%, 31/461,
    2 number errors not flagged, 11/23 flagged. 35 of 47 error words had one model right, so a
    two-reader check would catch at least 74% of errors (self-flagging catches about 45%).
    Report: `~/MyApps/homework-checker-test/results/dataset/so-sanh-dataset.md`.
- Decision: Claude Haiku 5.5 only (`claude-haiku-5-5`). Also logged in
  `~/MyApps/homework-checker-test/DECISIONS.md`. The model rule is in `CLAUDE.md`.
- M0.4 eval (real API, app prompt, 15 images): effort LOW had CER 5.4% ($0.0112), MEDIUM had
  CER 10.1% ($0.0136). Keep LOW.
- Prompt bug found in M0.4: read prompts hid all person names as [tên]. Now only the child's own
  name and school at the top of the page are hidden.

## v1 plan (M0–M4)

- Plan: `~/.claude/plans/gleaming-dancing-planet.md`. Order: M0 setup → M1 check →
  M2 help/Telegram/parent mode → M3 review + voice → M4 character + streak.
- No backend in v1. Review on the tablet in a PIN parent mode.
- Push messages go through a Telegram bot (text only).
- The child confirms the read text of EVERY question before grading.
  - Changed on 2026-12-15 (owner's choice): the app grades every question at once after the read.
    The child then checks only the questions graded wrong, or graded right while the AI was unsure
    (`CheckStep.Recheck`). This screen shows no ✅ / ❌.
  - "Đọc sai, chụp lại" is the only fix there: a new photo is read and graded again as a first grading.
    The child cannot type an answer on this screen.
  - The parent reopen ("App đọc sai bài em", with PIN) still uses the old confirm step.
- Fixes: math on a number pad; Vietnamese text by taking a new photo.
- v1 kept the API key in the app (local.properties → BuildConfig) with a spend limit. This was a
  conscious exception. v2 removed it (see `v2-remote.md`).
- SDK: official anthropic-java 3.8.0. Raw HTTP only if the SDK fails on the device.
- Streak: a day with at least 1 finished check or review session. Only Monday–Friday count.
  Time zone Asia/Ho_Chi_Minh.
- M2: the parent's "Đúng" on a calculation that the code finds wrong first shows a warning dialog
  (`WrongMathWarning`).
- M3: voice = on-device recognition first, else Google online. A wrong review answer gets a hint
  and 1 retry, then the app shows the answer.
- M4: no Blender/3D. A 2D owl drawn in Compose with 5 moods. Big owl + streak on KidMenu, small
  owl in a corner of the flows. CHEER after the first finished session of the day, and at
  milestones 5/10/20/30/50/100.

## Notes

- Work style that worked: one contract file per milestone (`CheckContract.kt`,
  `HelpContract.kt`, `ParentContract.kt`), then 3 parallel agents (data / logic / UI), then
  integrate and run verify-change-android.
- Real tablet (SM-X520, Android 16, One UI 8.5): the real SDK works in debug and release.
  Vietnamese TTS works through Google TTS (Samsung TTS refuses third-party apps). CameraX rear
  camera works.
- Layouts were designed and tested only in landscape. Android 16 with targetSdk 37 ignores
  orientation locks on large screens. Portrait is not tested.
