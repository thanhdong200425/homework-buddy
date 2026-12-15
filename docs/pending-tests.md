# Pending tests

Tests that still need to run. Tests that spend Claude API credit need the user's OK first.

| Test | Device | Cost (Claude API) | Needs | Status |
|---|---|---|---|---|
| M3 on the real tablet: add 1 real lesson (1–4 book pages), approve it, review 3–5 questions by voice | Galaxy Tab S10 FE (real) | about $0.005 | the user's OK; the user or a child speaks; tablet on USB | skipped on 2026-11-11, test later |
| M3 voice: which recognizer the real tablet uses (on-device vi-VN or online Google); parent mode shows it | Galaxy Tab S10 FE (real) | free | tablet on USB | not done |
| M0.4 eval again after the prompt fix (only the child's name becomes [tên]) | Mac (`ReadingEvalTest`) | about $0.011 | the user's OK | not done |
| Reading eval with the children's real notebook photos (with answer labels) | Mac | about $0.01–0.03 | photos from the user + OK | not done |
| M4 owl on the real tablet: smooth animation (no lag next to the camera), looks right at 96–360 dp | Galaxy Tab S10 FE (real) | free | tablet on USB | not done |
| §16 on the real tablet + prod Worker: "Tạo câu tương tự" on 1 real lesson (math and Tiếng Việt), check the AI answer; next day the similar card shows "📕 Em gấp sách lại"; "Nhờ anh/chị giải thích" → Telegram → write the explanation on the web → the child sees it | Galaxy Tab S10 FE (real) + web on the phone | about $0.003 | the user's OK; install the new app on the tablet first (`server/CONTRACT.md` §16.5) | passed on 2026-11-13 (real lesson "Bài 20: Phép cộng (có nhớ)": AI made 45 + 28 = 73, correct; explain request → Telegram sent → written answer on the web → the child saw it on "Anh/chị đã xem"). Cost about $0.006 (extract + similar) |
| §16 on the real tablet, the day after: the similar card of the test lesson shows "📕 Em gấp sách lại rồi làm nhé!" with 🔊, and its root card does not come in the same session | Galaxy Tab S10 FE (real) | about $0.001 (1 grade) | a lesson approved with a similar item the day before | not done |
| §20 kid look on the real tablet + prod Worker: the picker opens by itself the first time, the child picks a friend and a color, "Xong!" saves; the friend shows on the welcome island, on KidMenu and on the web; new icon and splash look right | Galaxy Tab S10 FE (real) + web on the phone | free | migrate 0005 + deploy the Worker first (`server/CONTRACT.md` §20.5) | passed on 2026-12-02 on the tablet: both children picked a friend themselves, the save reached Neon, the friend shows on the welcome island and on "Đổi bạn"; 3 pulls with Worker `8650862e` were OK. Not checked: the friend on the web |
| Voice on blanks: on an English card with "___" or the hint "M _ _ _ _ _", 🔊 makes a short pause and never says "underscore" (fix `4167b73`) | Galaxy Tab S10 FE (real), sound on | free | the release of `4167b73` (installed on 2026-12-09) | not done: the tablet was muted during the test |
| Recheck after grading (2026-12-15): install the new release on the real tablet; check a real page where one answer is wrong: only the wrong or unsure questions show on "Mình xem lại vài câu nhé"; "Đọc sai, chụp lại" reads the new photo and grades it again | Galaxy Tab S10 FE (real) | about $0.005 (1 read + 1 re-read) | the user's OK; tablet on USB | not done: not installed on the real tablet yet |
| Grok Bot end to end: deploy + migration 0006, owner setup (`docs/decisions/grok-bot.md`), add 1 real lesson on the tablet, check the webhook starts the routine, the bot approves or flags, the flag Telegram arrives | Production web + Grok + tablet | about $0.005 (Haiku reads the lesson); Grok is in the Cursor plan | the user's OK for deploy; the user types the bot password into Grok | not run, 2026-12-15 |

Free checks (mock server, emulator) are in `CLAUDE.md` → Commands.
