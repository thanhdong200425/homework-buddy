# Pending tests

Tests that still need to run. Tests that spend Claude API credit need the user's OK first.

| Test | Device | Cost (Claude API) | Needs | Status |
|---|---|---|---|---|
| M3 on the real tablet: add 1 real lesson (1–4 book pages), approve it, review 3–5 questions by voice | Galaxy Tab S10 FE (real) | about $0.005 | the user's OK; the user or a child speaks; tablet on USB | skipped on 2026-11-11, test later |
| M3 voice: which recognizer the real tablet uses (on-device vi-VN or online Google); parent mode shows it | Galaxy Tab S10 FE (real) | free | tablet on USB | not done |
| M0.4 eval again after the prompt fix (only the child's name becomes [tên]) | Mac (`ReadingEvalTest`) | about $0.011 | the user's OK | not done |
| Reading eval with the children's real notebook photos (with answer labels) | Mac | about $0.01–0.03 | photos from the user + OK | not done |
| M4 owl on the real tablet: smooth animation (no lag next to the camera), looks right at 96–360 dp | Galaxy Tab S10 FE (real) | free | tablet on USB | not done |

Free checks (mock server, emulator) are in `CLAUDE.md` → Commands.
