# Status history

Moved here from Claude memory on 2026-11-27. Newest first.

## 2026-12-15

- Grok Bot reviewer (`docs/decisions/grok-bot.md`, CONTRACT §21) merged into `main` on this Mac.
- Migration `0006_grok_bot.sql` applied to Neon. Worker deployed (version `82cbd985`).
  The bot stays off until the owner sets `BOT_EMAIL` and `BOT_PASSWORD_HASH`.
  Checked after deploy: web page 200, `/me` 401 without a cookie, `/auth/password` 404 (bot off).
- First real bot run (owner's Grok routine): 46 + 3 similar questions approved, and the grade 4
  lesson "Unit 7" (sent from the real tablet) approved with no edits. Webhook ping worked (a held
  ping was sent by the 20:45 cron).
  - Problem 1: web pages use 12–30 ms CPU; fast clicking hit the free plan limit (503, Cloudflare
    1102). Fix: the skill now makes the bot work slowly. The second run had no 503.
  - Problem 2: the daily stale check failed on postgres.js (a Date inside raw sql). Fixed in
    `2e4ee02`, deployed (version `712e9375`). Its first real run is the next day at 20:00 VN.
- Synthetic E2E test (server only, temporary profile "E2E Test" and device, all deleted after):
  2 rendered book pages → upload → Haiku read → push → webhook → Grok Bot. Lesson with 1 wrong
  answer: bot fixed it and approved after 53 s (before/after saved). Lesson with an absurd question:
  bot flagged `ABSURD` after 85 s; the Telegram message was sent in the same second. 0 errors (503).
- Tested: `npm run verify` (975 tests), and locally in the browser with a local Worker and Postgres:
  bot sign-in (wrong password message), bot sees only "Duyệt bài", flag → `REVIEW_FLAG` row without
  the note, 3 edits refused (422), 1 edit approved, owner sees the badge, the flag and the before/after.
- Not tested: a real Grok Bot run, the routine webhook format, Telegram delivery of the new kinds.

- Check flow: no more confirm step for every question (Todoist "duyệt từng câu khi chấm bài").
  The app grades at once, then rechecks only wrong or unsure questions (`CheckStep.Recheck`).
- Merged into `main` on this Mac. No Worker change, no Room change.
- Tested: build, 584 unit tests, spotless, and the emulator `Galaxy_Tab_S10_FE` with the mock Claude
  and a local Worker (Recheck 1/2 for the wrong question, 2/2 for the unsure one, then Results).
- Installed on the real tablet (SM-X520) at 21:10: release of `9adf3c8`, `adb install -r`,
  first install time 2026-11-11 kept. The real app opens with no crash and syncs (2 pulls, 200).
- Tested on the real tablet with a separate debug app (`.debug`), a local Worker
  (`adb reverse tcp:8787`), the mock Claude (one unsure answer) and a synthetic photo. Cost $0.
  The real app and the children's data were not touched. The debug app and the photo were removed.
  - Round 1: Recheck 1/2 (wrong 1a), 2/2 (unsure 1b), then Results 1/2 correct.
  - Round 2: "Đọc sai, chụp lại" on 1a opens the camera for 1a only. The new photo is graded at
    once, 1a is not asked again, and the flow goes on to 1b.
  - The Mac's default adb server could not reach the tablet ("No route to host"). A second adb
    server (`adb -P 5038`) worked.
- Not checked: a real homework page with the real Haiku (the unsure list comes from the real model).

## 2026-12-09

- Three bugs from Todoist are fixed in `4167b73` and are on the real tablet (installed on the owner's request).
  - "App đọc sai bài em" on the fix screen: after the parent PIN, a ❌ question goes back to the
    confirm step and is graded again as a first try.
  - "Kiểm tra" on a typed fix that the code cannot check (for example "21 cm + 19 cm") now asks AI.
    Before, nothing happened.
  - The 🔊 voice reads a blank ("___", "M _ _ _") as a short pause, not "underscore".
- Tested on the real tablet with a separate debug app (`.debug`), a local Worker on the Mac
  (`adb reverse tcp:8787`) and the mock Claude. The real app and its data were not touched.
  The debug app was removed after the test.
  - Local DB `hb-pg-dev` was missing migration 0005. It is applied now (6 migrations).
- The real tablet (SM-X520) was upgraded in place to the release of `4167b73` (same signature,
  `adb install -r`, first install time 2026-11-11 kept). No Room change. It opens with no crash.
  Both streaks are the same before and after the update (24 and 23 days). No Worker change.
- Not checked: the voice itself (the tablet was muted). See `docs/pending-tests.md`.

## 2026-12-02

- The English fixes (`9687308`) are in production. Owner OK on 2026-12-02.
  - Worker deployed: version `29a0efcb`, from `6a5fa69`.
  - The real tablet (SM-X520) was upgraded in place to the release of `6a5fa69` (same signature,
    `adb install -r`, first install time kept). It opens with no crash.
  - The same 9 grading calls on the new Worker: 9 of 9 as expected (about $0.005). The Vietnamese answer
    to a read-aloud item is now INCORRECT.
  - Small problems left: one INCORRECT message showed the whole answer, and one said "nhìn lại đồng hồ"
    (no picture in a review). Not fixed.
  - Not checked again: lesson extraction with the new prompt (it would add a second test draft).
- English review (CONTRACT §19) is in production. Owner OK on 2026-12-02.
  - Worker deployed: version `83c0963f`, from `c742646` (kid look + English). `ENGLISH_FOCUS = SPEAKING`.
  - The real tablet (SM-X520) was upgraded in place to the release of `c742646` (same signature,
    `adb install -r`, first install time kept). It opens with no crash.
  - Real API test (about $0.008): a debug app on the tablet sent 4 Unit 2 pages (Global Success 4) to
    production. Haiku made 8 items in the SPEAKING mix with valid markup. 9 direct grading calls: 8 of 9 as expected.
  - Problems found and fixed in `9687308` (not deployed yet, not on the tablet yet): choice items with other
    valid times as wrong options, hints about pictures, a Vietnamese answer graded CORRECT.
  - The Unit 2 draft from this test waits on the web (lesson `b402d8a2`). Items 3 and 4 have the choice
    problem: fix them in the editor or reject the draft. The debug app and the test photos were removed.
  - Not checked: the en-US voice and the en-US mic on the real tablet, and a real English review session.
- Kid look: zodiac friend + color, new icon, splash and sky (CONTRACT §20) are in production.
  - Neon: migration 0005 applied (6 migrations). The 2 profiles were kept, with no look yet.
  - Worker deployed: version `8650862e`, from `b68ffdd` (rebased onto the English
    work later as `bb47bf0`). It is production + kid look only.
    It does not have the English review work (that deploy waits for the owner's OK).
  - The real tablet (SM-X520) was upgraded in place to the release of `386ebd8` (later `13846f7`).
    Same debug-keystore signature, `adb install -r`, first install time kept. Room 8→9 ran with no
    crash. The welcome islands show the letters and the streaks.
  - By mistake, a `./gradlew installDebug` (no device serial) put the debug app on every connected
    device, the real tablet too (22:23). It was uninstalled from the tablet with the owner's OK.
    Use `adb -s <serial> install` or `ANDROID_SERIAL=<serial> ./gradlew installDebug`.
  - Not checked on the real tablet: a pull with the new Worker (the tablet was locked) and the picker
    save (the children pick their own friend). See `docs/pending-tests.md`.
- English review for the grade 4 exam (CONTRACT §19, plan `docs/plans/plan-english.md`) is built and
  committed on main. Not deployed, not on the real tablet.
  - Checked: 543 unit tests, 42 Room instrumented tests (temp AVD), 891 server tests, lint 0 errors.
  - Emulator with mock Claude and local Worker: add an English lesson (3 photos), approve it, "Ôn Tiếng Anh"
    card, markup, choice cards, local grading (no AI call for exact, `*` and choice answers).
  - Not checked: real Claude on the English prompts (no real key on the Mac), the en-US voice and mic
    (the emulator has neither).
- Review variants, 3-day schedule and bonus cards (`0a8be09`, CONTRACT §18) are in production.
  - Neon: migration 0004 applied (5 migrations). Backfill: 37 items `ever_wrong`, 31 items
    `retired_by_parent`. All 102 items kept.
  - Worker deployed: version `6195a737`. The first cron seeded itself and made variants with real
    Haiku 5.5. The first 6 math variants were all correct (checked by hand), about $0.0009 per item.
  - The real tablet (SM-X520) was upgraded in place to the new release (same debug-keystore
    signature, `adb install -r`, first install time kept). Room 7→8 ran with no crash. The first pull
    after the update used `variants=restore`, then `variants=1` (status 200).
  - Not tested on the real tablet: a review session (it would change the children's schedule).

## 2026-11-12

- v2 P1–P3 approved by the owner.
- 17:42: the real tablet (SM-X520) was upgraded in place from v1 to v2 release (main `1cf2993`,
  same debug-keystore signature). Data was kept. The first push to Neon worked (2 profiles,
  1 check session, 1 review session, 1 READY v1 lesson with 6 adopted items, 1 RESOLVED help).
- The tablet has a Samsung "Custom" mode that blocks the app. It was turned off. The app must be
  allowed in that mode, or it cannot run or sync.
- Another session built "streak rewards" on branch `feat/rewards` (Room v5, drizzle 0001, Worker
  on port 8789). The tablet must run v2 (Room v5) before the parent creates any reward.

## 2026-11-11

- M0: SDK checked on an Android 17 emulator with `tools/mock_claude_server.py`.
- M1: done and approved after verify-change-android passed.
- M2: done. The owner confirmed that the Telegram message arrived on the phone.
- Real tablet smoke test (SM-X520, Android 16): SDK, Google TTS and CameraX work.
- M3: built (contract `feature/review/ReviewContract.kt` + `core/ai/LessonSchemas.kt`, DB v3,
  312 unit tests). Approved. The real-tablet M3 test was moved to `docs/pending-tests.md`.
- M4: built (owl in `feature/character/OwlCharacter.kt` + `owl/*`, streak via
  `RoomStreakSource` + `Streaks`, 373 unit tests). Plan v1 (M0–M4) is complete.
- 21:03: the release build (M0–M4, real Claude Haiku 5.5 + Telegram) was installed on the real
  tablet for the children's first try. DB migration 2→3 worked. App data was cleared. The debug
  app was uninstalled.
- Real API checked on the emulator (debug + release).
