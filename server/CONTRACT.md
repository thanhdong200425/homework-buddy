# homework-buddy v2 contract

The rules every agent follows. Shapes are in code:

- `server/src/shared/api.ts` — device API, AI results, decisions, sync (zod).
- `server/src/shared/web-api.ts` — web dashboard API (zod).
- `server/src/worker/db/schema.ts` — Postgres tables (Drizzle). Migration: `server/drizzle/`.
- `app/src/main/kotlin/com/dong/homeworkbuddy/core/remote/Backend.kt` — the tablet's client interface.

Plan: `docs/plans/plan-v2-remote.md`. If the plan and this file differ, this file wins. If both are
silent, do not invent product behavior: write the question in your report.

Do not change the 4 files above, `server/src/worker/index.ts`, `server/package.json`, or the
Android shared files (`AppContainer.kt`, `HomeworkBuddyApp.kt`, `MainActivity.kt`,
`gradle/libs.versions.toml`). Write what you need changed there in your final report.

## 1. Ownership

> §16 (similar questions, explain requests) has its own owners: see the agent prompts of 2026-11-13.

| Agent | Owns (create/edit only these) |
|---|---|
| server-core | `src/worker/auth/**`, `src/worker/photos.ts`, `src/worker/ai/budget.ts`, `src/worker/notify/**`, `src/worker/sync/bootstrap.ts`, `scripts/**`, tests `test/core/**` |
| server-ai | `src/worker/ai/**` (not `budget.ts`), `src/worker/grading/**`, `src/worker/stats/streak.ts`, `eval/**`, `test/fixtures/**`, tests `test/ai/**`, Kotlin `app/src/test/.../shared/SharedFixturesTest.kt` |
| server-sync | `src/worker/sync/**` (not `bootstrap.ts`), `src/worker/decisions.ts`, `src/worker/web/**`, `src/worker/stats/queries.ts`, tests `test/sync/**` |
| web | `src/web/**`, `index.html`, tests `test/web/**` |
| android-ai | `core/remote/**` (not `Backend.kt`), `core/ai/**`, `core/common/CrashFiles.kt` (new), `feature/help/**`, `feature/review/AddLesson*`, `feature/review/LessonGrounding*` (delete), `feature/review/*Notify*`, `feature/debug/**`, `app/build.gradle.kts`, `tools/mock_claude_server.py`, their tests |
| android-sync | `core/data/**`, `core/sync/**`, `feature/parent/**`, `feature/check/RoomCheckRepository.kt` (bootstrap before seeding), their tests incl. `androidTest` |

Stub files from the contract step say `OWNER:` at the top. Keep their exported names and
signatures; replace the bodies.

## 2. Auth

- **Device:** `Authorization: Bearer <token>`. Token = 32 random bytes, base64url. Server stores
  hex SHA-256 in `devices.token_hash`. Revoked or unknown → `401 DEVICE_REVOKED` / `401 UNAUTHENTICATED`.
  `requireDevice` updates `devices.last_seen_at` at most once per minute (fewer DB writes).
  - `last_seen_at` is best effort: a failed or slow (> 3 s) UPDATE is logged and the request goes on.
- **Pull exception: KV first** (`requireDeviceKvFirst`, only `GET /api/device/sync/pull`):
  - Read KV `dev:<token hash>` first. A valid copy → go on as that device. No Postgres query, no `last_seen_at` write.
  - No key, a bad value or a KV error → the normal `requireDevice` checks below (Postgres first).
    If the DB then fails → `503 AI_BUSY` at once (KV was already read, so no second read).
  - No key or a bad value, and Postgres says the device is valid → write the KV copy again in the same
    request ("pull refresh", see "KV copy of a device" below). So the next pulls hit KV again.
  - A KV read error → no pull refresh. Why: in a KV outage every read fails, and we must not write on every pull.
  - Why: with an unchanged `head`, the whole pull then needs no Postgres, so Neon can sleep while the app is open (§8).
  - Revoke window: a revoked tablet can still **pull** for about 60 s (KV is eventually consistent).
    Push, AI, decisions, photos and bootstrap read Postgres first, so they refuse it at once.
  - `last_seen_at` ("Thấy lần cuối" on the web) moves only with the other device routes or with a pull
    that missed KV. A tablet that only pulls does not move it. `last_sync_at` is written by push only (§6).
- **Device auth when Postgres is down** (DB first, KV only when the DB fails):
  - `requireDevice` looks up `devices` by token hash in Postgres. It waits at most 3 s (`withDbTimeout`).
  - DB says no row → `401 UNAUTHENTICATED`. DB says revoked → `401 DEVICE_REVOKED`. Never use KV for these.
  - DB throws or takes longer than 3 s → read KV `dev:<token hash>`. Found → go on as that device
    (same `c.var.device`). Not found, a bad value, or a KV error → `503 AI_BUSY` ("server busy, try later").
  - **Never answer 401 because the DB failed.** Why: the tablet maps 401 to `MissingConfig`. After a
    reinstall, `MissingConfig` makes it create sample profiles, and that made duplicate children on the server.
  - A missing or malformed `Authorization` header is still `401` (no DB is needed to know that).
- **KV copy of a device:** key `dev:<hex SHA-256 of the token>`, value `{ "id": <device id>, "name": <name> }`,
  `expirationTtl` 7 days. Never the raw token.
  - Written in two cases only (the KV free plan allows 1000 writes per day):
    1. **Daily:** the request whose `last_seen_at` UPDATE moves it from null or an earlier
       Asia/Ho_Chi_Minh day to today. The UPDATE has this condition in its WHERE, so only one request
       wins. So: at most 1 daily KV write per device per day.
    2. **Pull refresh:** a pull that found no key (or a bad value) and a valid device in Postgres.
  - The daily UPDATE also needs `revoked_at IS NULL`. Why: a revoke between our SELECT and the UPDATE must not
    get its deleted key written again (the pull route would then accept the revoked tablet for 7 days).
    Known small window: a revoke that runs fully between this UPDATE and the KV put (a few ms) still gets its key back.
  - A failed daily UPDATE or a KV write error writes nothing. The key from an earlier day still lives up to 7 days.
  - Pull refresh order: KV put first, then
    `UPDATE devices SET last_seen_at = now WHERE id = ? AND revoked_at IS NULL RETURNING id`.
    - A row → done. A later revoke deletes the key after our put.
    - No row → a revoke came after our SELECT → delete the key again. The request still goes on (it passed auth).
    - Why this order: after every put, a delete follows when a revoke happens at any time (the revoke's
      delete or ours). So the pull refresh never brings back the key of a revoked device.
    - The put fails → logged, the request goes on, the normal `last_seen_at` rule runs.
    - The UPDATE fails → logged, the key stays (the SELECT said "valid" a moment ago).
  - Pull refresh writes: 1 put per pull that found no key. The next pull hits KV, so this is rare
    (KV eviction, a new token, a local dev restart). KV is eventually consistent: a pull that reaches
    another Cloudflare location in the next ~60 s may miss and write once more.
    Worst case (KV keeps saying "no key" after each put, not expected): 1 write per pull.
  - A pull with a KV hit does not refresh the key. The first non-pull request of a day does. If only
    pulls happen for 7 days, the key expires; the next pull uses Postgres once and writes it again.
  - Revoke (`POST /api/web/devices/:id/revoke`) deletes the key in the same request (`RETURNING token_hash`).
    Revoke needs Postgres. A KV error → `500`; trying again is safe (the first `revoked_at` stays).
  - KV is eventually consistent: other Cloudflare locations can still read a deleted key for about
    60 s. So a just-revoked tablet may still pull for about a minute. While the DB is down, it may
    also pass on the other device routes for about a minute.
- **What works with the DB down and a KV hit:** photo upload (R2 only, §4) and the AI routes (§5).
  Sync push, pull with new changes, decisions and bootstrap answer `5xx`; the tablet retries later and
  its outbox keeps the data. Pull with an unchanged KV `head` needs no DB (§8).
- `requireWebSession` (web) has no fallback: the web dashboard needs Postgres.
- **Web:** Google Identity Services ID token → `POST /api/web/auth/google`. Verify with `jose`
  (`createRemoteJWKSet("https://www.googleapis.com/oauth2/v3/certs")`), `aud = GOOGLE_CLIENT_ID`,
  `iss ∈ {accounts.google.com, https://accounts.google.com}`, `email_verified = true`,
  `email` equals `ALLOWED_EMAIL` (case-insensitive). Then cookie
  `hb_session=<32 random bytes base64url>; HttpOnly; Secure; SameSite=Lax; Path=/; Max-Age=2592000`.
  `web_sessions.id_hash` = hex SHA-256. Local dev on `http://localhost` may drop `Secure`.
- **CSRF:** every non-GET `/api/web/*` request (also `/auth/logout`) needs header `X-HB: 1` and an
  `Origin` equal to `PUBLIC_ORIGIN` (or `http://localhost:8787` when `PUBLIC_ORIGIN` is localhost).
  Else `403 FORBIDDEN`.
- `index.ts` applies `deviceAuth` to `/api/device/*`: `requireDeviceKvFirst` for `GET /api/device/sync/pull`,
  `requireDevice` for every other device route (only one of them runs). It applies `requireWebSession`
  to `/api/web/*` except `/api/web/auth/*`. Routers assume `c.var.device` / `c.var.session` are set.

## 3. Errors

- Envelope `{ code, message, ...extra }`, status from `ERROR_STATUS` (`src/worker/http/errors.ts`).
  Use `fail(c, code, message)`.
- Messages are for logs and the web; never put child text, secrets or SQL in them.
- Logs (`console.*`): only error names, codes, ids and numbers. Never child text, tokens, emails.
- Tablet mapping: see `Backend.kt`.

## 4. Photos (server-core)

- `PUT /api/device/photos/:id` — `Content-Type: image/jpeg`, `Content-Length` required, ≤ 8 MB
  (8 388 608), id matches `^[A-Za-z0-9_-]{1,64}$`. Else `400 INVALID_BODY`. Stream the body:
  `env.PHOTOS.put("photos/<id>.jpg", c.req.raw.body, { httpMetadata: { contentType: "image/jpeg" } })`.
  Never read the bytes (10 ms CPU). Same id again overwrites. Answer `204`.
- `signedImageUrl(env, id, now)` → `${PUBLIC_ORIGIN}/img/<id>/<exp>/<sig>`; `exp` = unix seconds,
  now + 600; `sig` = base64url(HMAC-SHA256(`IMAGE_URL_SECRET`, `"<id>.<exp>"`)).
- `GET /img/:id/:exp/:sig` — expired or bad sig → `403`. Missing → `404`. Else stream the object,
  `Content-Type: image/jpeg`, `Cache-Control: no-store`. No auth (Claude fetches it).
- `GET /api/web/photos/:id` — session; stream with `Cache-Control: private, max-age=3600`; `404` when
  gone (R2 lifecycle deletes `photos/` after 90 days).
- `photoExists(env, id)` — `env.PHOTOS.head(...) !== null`.

## 5. AI tasks (server-ai)

Routes under `/api/device/ai/` (bodies in `api.ts`):

| Route | Kind | Prompt | Images (in this order) | max_tokens | Result |
|---|---|---|---|---|---|
| `read` | READ | `read_v1` | task photos, then answer photos | 12000 | `ReadResult` |
| `read-single` | READ_SINGLE | `read_single_v1` | the one photo | 6000 | `ReadResult` |
| `grade` | GRADE | `grade_v1` | none | 4000 | `GradeResult` |
| `extract-lesson` | EXTRACT_LESSON | `extract_lesson_v1` | pages in order | 16000 | `LessonExtract` (grounded, ids) |
| `grade-review` | GRADE_REVIEW | `grade_review_v1` | none | 3000 | `ReviewGrade` |

- Copy the 6 prompt files from `app/src/main/assets/prompts/` to `src/worker/ai/prompts/` unchanged.
  Fill placeholders exactly like `PromptTemplates` in `core/ai/PromptStore.kt` (same defaults
  "(không có)", "(em chưa trả lời)", the Vietnamese subject names). System prompt =
  `system_child_safety.md` for every task.
- Schemas: static JSON files in `src/worker/ai/schemas/` equal to `JsonSchemas` /
  `LessonJsonSchemas` in Kotlin (`additionalProperties: false`, every field required, extract
  `origin` only BOOK/GENERATED). No zod→JSON-schema conversion per request.
- Request: `@anthropic-ai/sdk`, `messages.create`, model **`claude-haiku-5-5` only** (no setting, no
  fallback), `output_config: { effort: "low", format: { type: "json_schema", schema } }`,
  `{ timeout: 120_000, maxRetries: 1 }`. Images: `{ type: "image", source: { type: "url", url } }`
  with `signedImageUrl`. Text block last. No temperature/top_p/top_k. Build the client per request
  (`c.var.anthropic` in tests); `baseURL: env.ANTHROPIC_BASE_URL` when set.
- Answer handling: `stop_reason === "refusal"` → `AI_REFUSED`; `"max_tokens"` → `AI_TRUNCATED`;
  read only `text` blocks (ignore thinking); `JSON.parse` + zod → else `AI_BAD_RESPONSE`.
  SDK errors: 429 → `AI_RATE_LIMITED`; 5xx/overloaded/connection/timeout → `AI_BUSY`; other → `AI_BAD_RESPONSE`.
- Cost: `cost_micro_usd` = round((input × 100 000 + output × 500 000) / 1 000 000); when input >
  100 000 tokens use 500 000 / 2 500 000 (copy of `CostTable.kt`).
- **Before calling Claude** (normal status codes):
  1. zod body → `400 INVALID_BODY`.
  2. `ai_calls` by `task_id`: finished ok → answer the saved result again (200 envelope, same usage);
     running (`ok IS NULL`, created < 5 min ago, `RUNNING_WINDOW_MS`) → `409 TASK_RUNNING`; failed or
     stale → run again (update the same row). Why 5 min: longer than the worst SDK time
     (120 s × 2 attempts), so a retry never starts a second billed call while the first one runs.
  3. every photo exists (`photoExists`) → else `409 PHOTO_MISSING`.
  4. `reserveAiCall(deps)` → `"exceeded"` → `429 BUDGET_EXCEEDED`.
  5. insert/update the `ai_calls` row with `ok = NULL`.
- **Postgres error or timeout on the AI path** (the kids can still work when Neon is down):
  - Each DB step waits at most 3 s (`DB_STEP_TIMEOUT_MS`, `withDbTimeout` in `ai/tasks.ts`). An error
    or a timeout never stops the task.
  - Step 2 (lookup) fails → skip steps 4 and 5. Claude is called with no `ai_calls` row, so this call
    has no idempotency and is not saved.
  - Step 3 (photos, R2) always runs: a missing photo is still `409 PHOTO_MISSING`.
  - Step 4 (budget) takes longer than 3 s → counts as `"ok"`, skip step 5 (no row).
    `reserveAiCall` itself answers `"ok"` on a Postgres error (§11).
  - Step 5 (insert/update the row) fails → Claude is called with no row.
  - The final `ai_calls` save fails → the child still gets the answer. The row stays `ok = NULL`
    and becomes stale after 5 min.
  - `extract-lesson`: the `lesson_drafts` upsert must work (the web review needs it). An error or
    timeout there → `{ ok: false, code: "INTERNAL" }`.
  - Log: `ai_db_step_failed <step> <kind> <taskId> <ErrorName[:code]>`. Never the error message
    (drizzle puts SQL values, so child text, into it).
- **Then** answer `200` with a streamed body: write `" "` every 20 s while waiting, then one JSON
  line: `{ ok: true, result, usage }` or `{ ok: false, code, message }`. Set `c.set("dbHeld", true)`
  and call `c.var.closeDb()` when the stream ends. Update `ai_calls` (tokens, cost, duration, ok,
  error_code, result, finished_at) before closing.
- `extract-lesson`: ground the raw result with `grounding.ts` (port of `LessonGrounding.kt`: NFC,
  lowercase, non-letter/digit/mark → space, quote must match whole words, blank question/answer/quote
  dropped, max 8), give each item `id = crypto.randomUUID()`, upsert `lesson_drafts` by `lessonId`
  (replace items), then answer. UNREADABLE results are also stored (items empty).
- `runGrade(deps, input)` — the `grade` task for the `help.regrade` decision (taskId
  `"decision:<decisionId>"`, deviceId null for web). Same budget and logging.
- Usage `model` = the model id that answered (`message.model`).

## 6. Sync push (server-sync) — `POST /api/device/sync/push`

- Body `PushRequest`, ≤ 100 rows, ≤ 128 KB (`Content-Length` check before parsing; else `400`).
- `row` keys are the Room column names; values as SQLite stores them (epoch millis INTEGER,
  booleans 0/1, enums TEXT, `*Json` columns are JSON text, `dueDate` = epoch day). Every row also
  has `_rowid`. Validate each table's row with zod; a bad row is **not acked** and is logged by
  table+id only (so the tablet keeps it and we can fix the server).
- Apply in one transaction, tables in this order: profiles, check_sessions, review_sessions,
  lessons, app_events, photos, questions, lesson_pages, review_items, attempts, review_attempts,
  help_requests. Deletes after upserts, in reverse order.
- **Newer-only:** write a row only when the stored `src_install` differs from `installId`, or the
  stored `src_seq` < `seq`. Older rows are acked and ignored.
- Ack key `${table}:${id}:${seq}` for every stored or ignored row.

| Table | Upsert writes | Delete |
|---|---|---|
| profiles | insert only (nickname, grade) — existing row unchanged | ignored |
| check_sessions, review_sessions | all columns | allowed |
| photos | id, session_id, kind (no path) | allowed |
| questions | all columns (`mathJson`→math, `unsureJson`→unsure, `confirmedMathJson`→confirmed_math, `hintsJson`→hints, booleans) | allowed (re-read makes new ids) |
| attempts, review_attempts, app_events | all columns | allowed |
| help_requests | kid columns: profile, session, question, reason, created_at, seen_by_kid; `status` only while the server row is OPEN and the tablet says OPEN. Never the decision columns on update. An insert with status ≠ OPEN is v1 data: see "Adopt v1 data" below. `notifyResult`/`notifiedAt` are ignored | ignored |
| lessons | kid columns: subject, title, source_text, extracted, created_at, submitted_at; on insert also status (PENDING_REVIEW, or READY/REJECTED only from bootstrap/backfill rows). Never `status`/`reviewed_at` on update | ignored |
| lesson_pages | insert only, `page_order = _rowid` | ignored |
| review_items | an existing id: box, due_date (epoch day → date), last_result_correct, retired and skipped_revision (§17). An unknown id with the whole row: see "Adopt v1 data" below. An unknown id in the old schedule-only shape: nothing | ignored |

- **review_items row shape:** the tablet sends the whole Room row (all columns + `_rowid`).
  An older app sent only `id, box, dueDate, lastResultCorrect`. The server accepts both: the other
  columns are optional. A row with a missing column counts as the old shape.

**Adopt v1 data.** A v1 tablet made data before the server existed. `MIGRATION_3_4` sends it as backfill.
These rules let the server keep it. They never touch data that a v2 decision made.

- **review_items, lesson READY with `decision_id IS NULL`** (decided on a v1 tablet):
  - Insert the unknown items with every column (question, answer, hint, criteria, source_quote, origin,
    position, created_order, the schedule, src_install/src_seq). `profile_id` = the lesson's profile.
  - `ON CONFLICT (id) DO NOTHING`: never overwrite an item.
  - Why this is safe: only `lesson.approve` creates items, and it always sets `decision_id`. So such a
    lesson has no server-created item, only items adopted by this rule.
  - A later push of the same id is a known id: only the schedule changes (newer-only).
- **review_items, lesson PENDING_REVIEW with no `lesson_drafts` row** (read by the AI on a v1 tablet):
  - Build the `lesson_drafts` row from these items: the DraftItem fields, the tablet item ids,
    `image_quality = CLEAR`, subject/title/source_text from the lesson, `task_id = "v1-tablet"`.
  - The items of one lesson can come in several pushes. A draft with `task_id = "v1-tablet"` gets the
    new items too (one per id, sorted by the tablet's `position`). Each stored item keeps `position`;
    the web route sends only the DraftItem fields.
  - An AI draft (any other `task_id`) is never changed. Not inserted into review_items: a later
    `lesson.approve` creates them, and it keeps the draft ids (the tablet has the same ids).
- **Other unknown items** (REJECTED, decided by a v2 decision, an AI draft exists): acked and ignored.
- **Unknown lesson:** the items are acked and ignored (logged by item id). Why this is safe: the tablet
  sends lessons (rank 1) before review_items (rank 2) and deletes only acked rows. So the lesson is
  already on the server, or in the same batch (lessons are written first). It is missing only when
  the lesson row itself was not acked (a bad row). Keeping the items unacked would be worse: unacked
  rows stay first in the outbox order and could block every later push.
- The adopting push locks the lesson rows (`FOR UPDATE`) until the commit, so a decision on the same
  lesson runs before or after it, never in the middle.
- **help_requests inserted with status ≠ OPEN** (resolved on a v1 tablet; a v2 tablet always inserts OPEN):
  - `resolved_at` = the tablet's `resolvedAt`, `note` = `parentNote`, `decided_by` = the pushing device id
    (the web shows "trên <device name>").
  - `verdict` from the question's final status when the server has the question: CORRECT → CORRECT,
    INCORRECT → INCORRECT, else null. questions (rank 2) come before help_requests (rank 4).
  - `decision_id` and `question_patch` stay null (the v1 question row already has the final status).
  - Only on insert. Later updates never change these columns.
- Adopting v1 data never queues a Telegram message. (A new PENDING_REVIEW lesson or OPEN request from
  the backfill still gets its normal message, as above.)
- Bootstrap (§9) returns adopted items like any other item of a READY lesson.

- New help request (status OPEN) → `queueNotification({ kind: "HELP", targetId, text: await messageFor(...) })`.
  New lesson PENDING_REVIEW → kind `LESSON_REVIEW` (extracted) or `LESSON_UNREAD` (not extracted).
- `devices.last_sync_at = now` after a push.
- After the commit (and after the notifications): `grantRewards(deps, sessionProfiles)` (§15).
  `sessionProfiles` = profiles of valid check_sessions / review_sessions rows in this push with
  `completedAt` not null. An error is logged (`reward_grant_failed <ErrorName>`) and the push answer
  does not change: the next push with a finished session tries again.

## 7. Decisions (server-sync) — `applyDecision(deps, decision, source)`

- `source` = `"web"` or the device id. Used for `decided_by` and `change_feed.source`.
- **Idempotent:** if `change_feed.decision_id` exists → answer the same `DecisionAnswer` again.
- **First wins:** one conditional UPDATE per kind; 0 rows → `already_decided` with the winning
  change (the change_feed row of the target's current decision). `404 NOT_FOUND` for an unknown target.
- On success, in the same transaction: write `change_feed` (payload = `Change`), then after commit
  `HB_KV.put("head", String(seq))`.

| Kind | Condition | Writes | Change |
|---|---|---|---|
| lesson.approve | `status = PENDING_REVIEW` | status READY, title, subject, reviewed_at, decision_*; replace review_items: id = item.id or new UUID, position = index, box = 1, due_date null, created_order = reviewedAtMillis × 1000 + index (copy of `RoomLessonRepository.approve`) | `LESSON_DECIDED` with items |
| lesson.reject | `status = PENDING_REVIEW` | status REJECTED, reviewed_at, decision_* | `LESSON_DECIDED`, items [] |
| help.correct | `status = OPEN` and has a question | verdict CORRECT, patch `{status: CORRECT, outcome: BY_PARENT, hints: [], messageForKid: "Anh/chị đã xem: em làm đúng rồi!"}`, note "" | `HELP_RESOLVED` |
| help.wrong | `status = OPEN` and has a question | verdict INCORRECT, patch `{status: INCORRECT, outcome: null, hints: <question.hints>, messageForKid: note or "Anh/chị đã xem: câu này chưa đúng."}`, note | `HELP_RESOLVED` |
| help.regrade | `status = OPEN` and has a question | port of `ParentViewModel.regrade`: math types → `checkArithmetic` on the answer put in the blank (port `withAnswer`, `mathLine`, `MathHints.hintsFor`); CANNOT_PARSE or other types → `runGrade`. CORRECT/INCORRECT → patch like `graded(...)`, note "Anh/chị đã sửa chữ app đọc." CANNOT_GRADE or AI error → `applied: false`, nothing written, message "AI vẫn chưa chấm được câu này, anh/chị chọn Đúng hoặc Sai nhé." | `HELP_RESOLVED` |
| help.resolve_page | `status = OPEN` and **no** question | note, verdict null, patch null | `HELP_RESOLVED` |
| profile.update | profile exists (no first-wins: last one wins) | nickname, grade, updated_at | `PROFILE_UPDATED` |
| pin.set | none | nothing but the feed | `PIN_SET` |
| reward.use | tablet only; `reward_grants.used_at IS NULL` | used_at, used_by = device id, decision_id; after commit one Telegram message (§10) | `REWARD_USED` |
| review.manage | web only, review item belongs to a READY lesson | retire the item or queue one skip (§17); RETIRE also sets `retired_by_parent` (§18); no change → `applied: false`, no feed row | `REVIEW_ITEM_MANAGED` |
| variant.decide | web only, variant `status = PENDING` | APPROVE → READY, REJECT → REJECTED, decided_at, decided_by; REJECT and `lesson.approve` set the KV flag `VARIANTS_PENDING` (§18); not PENDING → `applied: false`, no feed row; unknown variant → 404 | `REVIEW_VARIANTS_CHANGED` (all READY variants of the item) |

- The question of a help request = `questions` row by `help_requests.question_id` (kid data). The
  server never changes `questions`; the patch lives in `help_requests.question_patch`.
- `POST /api/device/decisions` → 200 `DecisionAnswer`, 409 `AlreadyDecidedBody`, 404, 400.

## 8. Pull — `GET /api/device/sync/pull?after=<seq>`

1. `head = HB_KV.get("head")`. If `head` exists and `Number(head) <= after` → `{ changes: [], cursor: after }`
   **without any Postgres query** (keeps Neon asleep).
   - Auth for pull reads the KV copy of the device first (§2). So a pull with no news and a KV hit makes
     **0 Postgres queries in total** (auth + pull) and opens no Postgres connection.
     Why no connection: postgres.js connects only on the first query, and closing an unused client does no I/O.
   - Only exception: the KV PIN flag `pin_redact` is due → one UPDATE (once per PIN change, step 3).
   - Before this rule, every pull read `devices` (and wrote `last_seen_at` once per minute), so Neon
     never slept while the app was open.
   - KV per pull with a KV hit: 3 reads (`dev:<token hash>`, `head`, `pin_redact`), 0 writes.
     A KV miss: the same 3 reads plus the Postgres auth of §2, and 1 KV write that puts the device copy
     back (§2 "pull refresh"; no write after a KV read error). The next pull then hits KV again.
   - Budget, 3 h of app use per day: 720 pulls (every 15 s) + about 96 background pulls (every 15 min)
     → about 2,500 KV reads per day. The KV free plan allows 100,000 reads and 1,000 writes per day.
   - With the DB down and a KV hit, this path needs no DB at all.
2. Else `change_feed` rows with `seq > after` and `source != <device id>`, order by seq, limit 200.
   `cursor` = the highest seq looked at (also the caller's own rows), or `after` when none.
3. PIN privacy: set `payload.salt/hash = null` for `PIN_SET` rows with `seq <= after` (the tablet
   already has them). Do it in the same request, it is one UPDATE.

## 9. Bootstrap (server-core) — `GET /api/device/bootstrap`

`BootstrapAnswer`: all profiles, READY lessons, their review_items (dueDate as epoch day, also items adopted from v1, §6), every
reward grant (`grants`, used and not used, §15), cursor = `max(change_feed.seq)` or 0. No PIN, no
history. The tablet saves restored grants with `seenByKid = true` (no popup for old rewards).

## 10. Telegram (server-core)

- Texts: copy `helpMessage`, `pageHelpMessage`, `lessonReviewMessage`, `unreadLessonMessage`,
  `shortName`, `subjectName` from `feature/help/TelegramNotifier.kt`, and add one last line
  `Mở: <PUBLIC_ORIGIN>` (help → `/help/<id>`, lesson → `/lessons/<id>`). Nicknames only, no photos.
- Reward used (kind `REWARD_USED`, target = grant id, one message per grant):
  `🎁 Bé <shortName> vừa dùng phần thưởng: <emoji> <title>` (title trimmed, at most 80 characters),
  link `/kids/<profileId>?tab=rewards`. The title is the parent's text; it is never logged.
- Send: `POST https://api.telegram.org/bot<token>/sendMessage` `{chat_id, text}`; ok → `sent_at`.
  Failure → `attempts + 1`, `last_error` (status only), `HB_KV.put("tg_pending", "1")`.
- Cron: `HB_KV.get("tg_pending")` null → return (no DB). Else resend rows with `sent_at IS NULL AND attempts < 5`,
  delete the flag when none are left.
- `POST /api/device/notify` is not used: leave `notifyRoutes` as an empty router.

## 11. Budget (server-core)

- Daily: `INSERT INTO ai_budget_daily(day, calls) VALUES ($vnToday, 1) ON CONFLICT (day) DO UPDATE
  SET calls = ai_budget_daily.calls + 1 WHERE ai_budget_daily.calls < $limit RETURNING calls` — no
  row → exceeded.
- Monthly: `sum(cost_micro_usd)` of `ai_calls` since the 1st of the Vietnam month ≥ limit × 1 000 000 → exceeded.
- Postgres error → `"ok"` + `console.warn("budget_check_failed")`.

## 12. Stats and streak (server-sync uses server-ai's functions)

- Vietnam time everywhere (`AT TIME ZONE 'Asia/Ho_Chi_Minh'`). Week starts Monday.
- Final result of a check question = `help_requests.question_patch` (latest RESOLVED request of the
  question) if any, else the question's own status/outcome. firstTry = FIRST_TRY; afterHelp =
  AFTER_HINT/AFTER_GUIDANCE; byParent = BY_PARENT; wrong = INCORRECT or NEEDS_HELP.
- Check subject: READING → TIENG_VIET, OTHER → KHAC, others → TOAN. Review subject = lesson subject.
- Review attempt result per (session, item): CORRECT on the first attempt = firstTry; CORRECT later =
  afterHelp; never CORRECT = wrong.
- Streak: `currentStreak(doneDays, today)` from `stats/streak.ts`; doneDays = Vietnam dates of
  `completed_at` of check and review sessions.

## 13. Tablet side

- `Backend` (Kotlin) is the only HTTP path to the Worker. OkHttp stays on 4.12.0. readTimeout 60 s
  (regrade decisions wait for Claude without keep-alive), callTimeout 130 s. `BuildConfig.SERVER_URL`, `BuildConfig.DEVICE_TOKEN` from `local.properties`
  keys `server.url`, `server.deviceToken`; debug overrides `-PserverUrl=… -PdeviceToken=…`.
- taskId: one `UUID` per logical AI call. HomeworkAi reuses it for its own retries (TASK_RUNNING:
  wait 10 s and try again, at most 12 times). A new tap by the child is a new task.
- `core/ai/AiTypes.kt`: `data class PreparedImage(val photoId: String, val jpeg: ByteArray, val width: Int, val height: Int)`;
  `ImagePreparer.prepare(file)` sets `photoId = file.nameWithoutExtension` (the id of `photos` /
  `lesson_pages`). android-sync calls it too, for photos the SyncWorker uploads.
- `LessonAi.extractLesson(lessonId: String, pages: List<PreparedImage>, grade: Int)`. `ExtractedItem`
  gets `val id: String = ""`; the server always fills it. The tablet no longer runs
  `LessonGrounding` (the server does) and stores the items with these ids (AddLessonViewModel, and
  ParentViewModel's re-read).
- ParentViewModel's "Sửa chữ rồi chấm lại" sends the `help.regrade` decision; it no longer calls
  `HomeworkAi.grade` itself.
- Photos: upload the prepared JPEG (ImagePreparer output) before the AI call; remember uploads in
  `photo_uploads` (android-sync creates the table; android-ai uses it through a small
  `PhotoUploads` interface in `core/remote/`, implemented by android-sync in `core/sync/`).
- Decisions on the tablet: call `POST /api/device/decisions` first; change local data only after
  the answer (with `applying = 1`). Network error → message "Chưa gửi được, kiểm tra mạng rồi thử
  lại." and no change. `ALREADY_DECIDED` → apply the winner + notice "Bài này đã được xử lý trên web"
  / "Câu này đã được xử lý trên web".
- Outbox triggers: DELETE + plain INSERT (never INSERT OR REPLACE), `nextSeq` only grows, `applying`
  set/cleared inside the same write transaction and reset to 0 in `onOpen`, triggers created in
  `MIGRATION_3_4` and `Callback.onCreate`, backfill in the migration, no deletes queued for
  lesson_pages/review_items, review_items only on UPDATE OF box/dueDate/lastResultCorrect/retired/skippedRevision, profiles
  only on INSERT, lessons skip DRAFT, DRAFT → other status queues its pages.
- SyncWorker reads outbox + rows in one read transaction (`SELECT rowid AS _rowid, *`, also for
  review_items: the whole row, so the server can adopt v1 items, §6), batches of ≤ 100 rows / ≤ 128 KB,
  deletes only acked entries whose seq is unchanged. The review_items trigger queues local schedule,
  retirement and skip consumption updates (the v1 backfill queues all rows).
- `app_events.detail`: error class name + short code only. Never child text, never a token.
- `core/common/ErrorReporter.kt` (contract): android-sync implements it (`RoomErrorReporter`, table
  `app_events`); android-ai calls it from HomeworkAi/OkHttpBackend failures (kind AI_CLIENT or
  NETWORK) and adds `CrashFiles.kt`: an UncaughtExceptionHandler that writes a small file in
  `filesDir/crash/` (class name only) and `importCrashFiles(reporter)` called at the next start.
- Telegram: the tablet no longer sends anything. The server sends when a help request or a pending
  lesson arrives by sync (§6). `POST /api/device/notify` is NOT used (leave `notifyRoutes` empty).
- Wiring (`AppContainer`, `HomeworkBuddyApp`, `MainActivity`): agents list what they need; the
  integrator adds it. android-sync exposes `SyncScheduler.onForeground()` / `onBackground()` for
  the 15 s pull while the app is open.

## 14. Done check

- server: `cd server && npm run verify` (typecheck + vitest + build). No network in tests.
- Android: `./gradlew testDebugUnitTest lintDebug spotlessCheck` (+ `connectedDebugAndroidTest`
  for `core.data` and `core.sync` on the emulator, integrator runs it).
- Tests never call real Claude, Telegram, Google or Neon.

## 15. Rewards (streak rewards)

Plan: `docs/plans/plan-rewards.md` (agreed with the user on 2026-11-12; the grant rule changed on 2026-11-13, see below).

- **Rewards** (`rewards`, server-only): the parent creates, edits and archives them on the web
  only. Fields: profile, emoji (≤ 16), title (≤ 60), streak_days (1–100). Trimmed on the server;
  empty after trim → `400 INVALID_BODY`. The browser makes the id, so a retried create answers the
  saved row. Delete = `archived_at` (no new grants; earned grants stay usable). Not sent to the
  tablet: the child sees a reward only after earning it.
- Web routes (`src/worker/rewards/routes.ts`, shapes in `web-api.ts`):
  `GET /api/web/kids/:profileId/rewards` → `KidRewards`; `POST /api/web/rewards` → `RewardDto`;
  `PATCH /api/web/rewards/:id` → `RewardDto` (404 when archived); `DELETE /api/web/rewards/:id` → 204.
  POST and PATCH also run the grant check (see "Check on create/edit").
- **Grants** (`reward_grants`, server-only, made by `grantRewards` after a push (§6) and after a
  web create or edit, see "Check on create/edit" below):
  - Only the **latest** streak run of the child counts: `streakRuns(doneDays).at(-1)` (same
    weekend rule as `currentStreak`). doneDays = `doneDaysByProfile` (§12).
  - **Current run only** (added 2026-11-13): the latest run must still be alive today (Vietnam date
    of `deps.now()`): `runIsAlive(run, today)` in `stats/streak.ts`.
    - Alive = no Monday to Friday between the run's last day and today was missed. Today not done
      yet is no break, and an empty Saturday or Sunday is skipped (same rules as `currentStreak`).
      So the run is alive exactly when the streak number is more than 0.
    - A run that already ended never earns a grant, on every path (push, create, edit).
    - Why: the user's rule "a smaller streak_days later gives no grant for old runs". The check on
      create/edit (below) could otherwise grant an ended run. Example: a 3-day reward made Mon 9,
      done Mon 9 and Tue 10, Wed 11 missed, the parent lowers it to 2 days on Thu 12 → no grant.
    - A last day after today (the tablet clock is a little ahead) counts as alive.
  - A reward qualifies when all of these are true:
    - it is not archived;
    - `run.days.length >= streak_days`;
    - the run has at least one done day on or after the Vietnam date of `created_at`.
  - The whole run counts, also the days before the reward existed. The child must study at least
    once on or after the creation day. So a run that ended before that day never counts.
  - `earned_on` = the later of `run.days[streak_days - 1]` and the first run day `>=` the creation
    day (`earnedDay()` in `rewards/grants.ts`).
  - At most one grant per (reward, run): unique `(reward_id, run_start)`, `INSERT … ON CONFLICT DO
    NOTHING`. A later new run can earn the same reward again.
  - Changed on 2026-11-13 (user's choice): the old rule was `run.start >= Vietnam date of created_at`
    and `earned_on = run.days[streak_days - 1]`. With it, a child whose run started before the reward
    got nothing until she missed a school day and started a new run.
    - Example: run 11-11, 11-12, 11-13 and a 3-day reward created on 11-12. Old rule: no grant.
      New rule: a grant with `earned_on` 11-13.
  - The grant copies emoji, title and streak_days. A later edit or archive does not change it.
  - Each new grant writes `change_feed` (`REWARD_EARNED`, source `"server"`, new random decision
    id, target = grant id) in the same transaction; then `head` in KV after the commit.
  - A profile with no active reward → no other query.
- **Check on create/edit** (added 2026-11-13, user's choice): after `POST /api/web/rewards` or
  `PATCH /api/web/rewards/:id` saved the row, the route runs `grantRewards(deps, [profileId])` for
  that child (`grantNow()` in `rewards/routes.ts`).
  - Why: a run that already reaches the reward gets the grant at once, not only after the next push.
    The tablet shows it after its next pull (about 15 s while the app is open).
  - An error there is only logged (`reward_grant_failed <ErrorName>`). The HTTP answer does not
    change. The next push with a finished session, or the next edit, tries again.
  - A retried create with the same id (it answers the saved row) runs the check again. This is safe
    because of the unique `(reward_id, run_start)`.
  - `DELETE` (archive) does not run the check.
- **Use:** decision `reward.use` from the tablet (§7). First use wins. No undo, no expiry.
- **Tablet:** Room table `reward_grants` (v5, `MIGRATION_4_5`), written only from `REWARD_EARNED`,
  `REWARD_USED`, decision answers and bootstrap. **No sync triggers** (not in `SYNC_TABLES`).
  `seenByKid` is tablet-only: KidMenu shows a popup for unseen grants and a "🎁 Phần thưởng (n)"
  button when the child has at least one grant. Using a reward needs the network (decision first,
  local change after the answer, like §13).
- **Rollout:** an old tablet app cannot decode the new Change kinds, so its pull fails. Install
  the new app before the first reward is created.

## 16. Similar questions and "explain" requests

Agreed with the user on 2026-11-13. This section wins over the older sections where they differ.

### 16.1 Product rules

- **"Tạo câu tương tự"** — web only, on the "Duyệt bài" page of a PENDING_REVIEW lesson (`LessonDetailPage`).
  - One button per item. The AI makes one new item from it: math changes the numbers, other subjects ask
    the same idea in another way. The new item is **added** below; the old item stays.
  - The new item has origin `SIMILAR` and `similarOf` = the id of the item it was made from (the "root").
    A similar item made from a SIMILAR item points to the same root.
  - The parent can edit or delete it like any other item. Nothing is saved before "Duyệt".
  - Not on the tablet's parent mode. Not for READY lessons.
- **In a review session (tablet):**
  - A SIMILAR card shows the line "📕 Em gấp sách lại rồi làm nhé!" above the question, with a 🔊 button.
  - Each approved card has its own review schedule. Originals and similar cards can appear together
    when due, up to the existing five-card limit per session. Answering one card does not affect the others.
- **"Nhờ anh/chị giải thích"** — both children, in the review session:
  - The button is on the Feedback step of each card (after the card is done, every outcome).
  - Tapping it does not change the Leitner schedule. The child goes on with the next card.
  - It saves a help request with reason `REVIEW_EXPLAIN` (no Telegram from the tablet; the server sends one
    after the push, §6). An OPEN REVIEW_EXPLAIN request for the same item already exists → no new row,
    the screen shows "sent" too.
  - The parent answers **on the web only**. Two choices: "Viết giải thích" (WRITTEN, text ≤ 1000) or
    "Đã giải thích trực tiếp" (IN_PERSON).
  - WRITTEN: the child sees the explanation on "Anh/chị đã xem" (KidResults) at the next profile tap, with 🔊.
  - IN_PERSON: the child sees nothing.
  - The tablet's parent mode does not list REVIEW_EXPLAIN requests.

### 16.2 Data (shapes: `api.ts`, `web-api.ts`, `schema.ts`, migration `drizzle/0002_similar_explain.sql`)

| Where | Change |
|---|---|
| `ReviewOrigin` | + `SIMILAR` |
| `HelpReason` | + `REVIEW_EXPLAIN` |
| `AiKind` | + `SIMILAR_ITEM` |
| Postgres `review_items` | + `similar_of text` (null) |
| Postgres `help_requests` | + `review_item_id text`, `review_session_id text` (null), index on `review_item_id` |
| Room `review_items` (v6) | + `similarOf TEXT` (null) |
| Room `help_requests` (v6) | + `reviewItemId TEXT`, `reviewSessionId TEXT` (null). `sessionId` and `questionId` stay null for REVIEW_EXPLAIN (sessionId has a foreign key to check_sessions) |
| `DecisionItem` | + `similarOf?` |
| `ReviewItemDto` | + `similarOf` (null or missing = no original item) |
| `GradeReviewRequest` | + `similar?: boolean` |
| `Decision` | + `help.explain { helpId, mode: WRITTEN \| IN_PERSON, note }` |
| `HELP_RESOLVED` | no new field. REVIEW_EXPLAIN: `questionId` null, `questionPatch` null, `note` = the explanation or "" (IN_PERSON) |

- `MIGRATION_5_6` (Room): only `ALTER TABLE … ADD COLUMN`. No foreign keys on the new columns.
  The sync triggers do not change: help_requests and review_items rows are read with `SELECT *`.
  The review_items trigger still fires only on the schedule columns (`similarOf` never changes on the tablet).

### 16.3 Server

- **AI task `SIMILAR_ITEM`** (`ai/`): prompt `similar_item_v1`, schema `similar_item.json` (= `SimilarItem`,
  `additionalProperties: false`, all fields required), no images, `max_tokens` 4000, same Claude rules as §5.
  - `runSimilarItem(deps, { taskId, grade, subject, lessonTitle, lessonText, item, avoid })` like `runGrade`:
    deviceId null, same budget, same `ai_calls` row and idempotency (taskId = the browser's UUID).
  - The prompt asks for: the same skill and difficulty, a different question from the item and from `avoid`,
    a short answer (one sentence, the child answers by voice), a hint without the answer, criteria.
    Math: change the numbers and compute the answer again carefully.
- **`POST /api/web/lessons/:id/similar`** (`WebSimilarRequest` → `WebSimilarAnswer`): unknown lesson → 404.
  Not PENDING_REVIEW → `409 ALREADY_DECIDED` (no `winner`). Grade = the profile's grade. Lesson text = `source_text`.
  AI error → `fail(c, code, message)` with the normal status. The answer is plain JSON (no keep-alive stream).
  An answer with an empty question or answer after trim → `502 AI_BAD_RESPONSE`.
- **`grade-review` with `similar: true`** → prompt `grade_review_similar_v1` (same placeholders and schema as
  `grade_review_v1`). It says: the question is a parent-approved similar question; numbers and words can
  differ from the lesson; grade with the expected answer and the criteria; do not answer CANNOT_GRADE only
  because the question is not in the lesson text. Same `GRADE_REVIEW` kind.
- **`lesson.approve`**: for each SIMILAR item, find the item in the same list whose `id` equals `similarOf`.
  - Found and it is not SIMILAR → `similar_of` = that item's final id (after `itemIds`).
  - Found and it is SIMILAR → use its own resolved root.
  - Not found, or it points to itself → `similar_of` = null (the item stays SIMILAR).
  - Other origins → `similar_of` = null.
  - The change items and bootstrap items carry `similarOf`.
- **`help.explain`** (`POST /api/web/help/:id/explain`, `WebHelpExplain`): condition `status = OPEN` and
  `review_item_id IS NOT NULL`, else 404 (409 when already decided, like §7). Writes status RESOLVED,
  verdict null, patch null, note (WRITTEN: trimmed note, must not be empty → 400; IN_PERSON: ""), decision_*,
  resolved_at. Change `HELP_RESOLVED`. No Telegram.
  - `help.correct`, `help.wrong`, `help.regrade`, `help.resolve_page` on a REVIEW_EXPLAIN request → 404.
- **Push** (§6): help_requests kid columns + `reviewItemId`, `reviewSessionId` (optional in the row, for an
  older app). review_items: `similarOf` is optional in the row; v1 adopt writes it when present.
- **Telegram** (§10): a new OPEN REVIEW_EXPLAIN request →
  `🙋 Bé <shortName> nhờ anh/chị giải thích 1 câu ôn bài (<subject>, "<title>").` (no title → `(<subject>)`;
  subject = the Vietnamese lesson subject name, title trimmed to 80 characters), then the usual
  `Mở: <PUBLIC_ORIGIN>/help/<id>` line. No question text, no child text.
- **Web reads**: `HelpSummary.review` and `HelpDetail.review` (§16.2) for REVIEW_EXPLAIN, else null.
  `LessonDetail.items` carry `similarOf`.

### 16.4 Tablet

- `ReviewOrigin.SIMILAR`, `HelpReason.REVIEW_EXPLAIN`, Room v6 (`MIGRATION_5_6` + `MigrationTest`).
- `LESSON_DECIDED` and bootstrap write `similarOf`. `HELP_RESOLVED` for a REVIEW_EXPLAIN request: resolve with the note.
- The tablet sends `GradeReviewRequest.similar = true` for SIMILAR items and generated items without a source quote (§17).
- `ReviewScheduler` selects due cards independently of `similarOf` (§16.1).
- KidResults: REVIEW_EXPLAIN requests with a non-empty note show the question, the answer and
  "💬 Anh/chị giải thích: …". RESOLVED REVIEW_EXPLAIN requests with an empty note are not shown.

### 16.5 Rollout

- An old tablet app cannot decode origin `SIMILAR` in a pull, so its pull fails. Order:
  1. Run the Postgres migration (`npm run db:migrate`), 2. deploy the Worker, 3. install the new tablet app,
  4. only then approve a lesson with a similar item.

### 16.6 Choices made during the build (2026-11-13)

- A request counts as REVIEW_EXPLAIN when `reason = REVIEW_EXPLAIN` **or** `review_item_id IS NOT NULL`
  (`worker/help-kind.ts`). Why: a REVIEW_EXPLAIN row without an item id (a tablet bug) can still be closed.
- A wrong help kind gives 404 before the 409 check.
- `POST /api/device/decisions` answers 400 for `help.explain` (web only, like `pin.set`).
- `/similar` with a blank question or answer after trim → 400, no AI call. If the AI returns an empty
  question or answer → 502 `AI_BAD_RESPONSE`.
- Push: `review_item_id` / `review_session_id` are updated with `COALESCE`, so a row from an older app never
  clears them.
- Telegram text when the item or the lesson is unknown on the server: `🙋 Bé <shortName> nhờ anh/chị giải
  thích 1 câu ôn bài.` Subject names come from `SubjectLabel.kt` (KHAC = "Khác").
- Web: several items can ask the AI at the same time. Items that are still waiting count toward the 30-item
  limit. "Duyệt" and "Từ chối" are off while any item waits.
- Tablet: the "Ôn bài" count is `ReviewScheduler.available(...).size`, so it always agrees with the session.
  The explain button is in the left column (under the question), so "Câu tiếp theo" always stays on screen.
- A RESOLVED REVIEW_EXPLAIN request with an empty note keeps `seenByKid = false` (it is never shown).

## 17. Review generation and the next session

- On a lesson awaiting approval, `POST /api/web/lessons/:id/generate-review` takes a task ID,
  subject, prompt, existing complete questions and a limit of 1–8. With complete questions in the
  editor, the Worker uses the lesson's photos and the optional prompt. With zero complete questions
  it requires a prompt and sends zero photos. The Worker logs the structured AI call under
  `GENERATE_REVIEW_ITEMS`. The browser appends the result to the editor as GENERATED items.
- On an approved lesson, `POST /api/web/lessons/:lessonId/review-items/:itemId` takes a decision ID
  and `SKIP_NEXT` or `RETIRE`. The Worker writes the item state and its feed event in one transaction.
  A request that changes nothing (the item is already retired, or a skip is already pending) writes
  no feed row and answers `applied: false`, `change: null`; the web page then loads the item again.
  The child's next tablet session after synchronization consumes each pending skip for that child
  (also skips of items that are not due in that session), and its selection and consumption
  are atomic. If every eligible item is skipped, the opening consumes the skips without earning a
  completed session. Opening another session can select the previously skipped items.
- The child's “Ôn hôm nay” tab reads `GET /api/web/kids/:profileId/review-queue`. The endpoint
  returns all active new or due items from READY lessons as of today in Vietnam. It uses the tablet's
  ordering (wrong, new, other due; date and created order within each group; id breaks ties).
  `nextPosition` marks up to 5 items for the next session, excluding pending skips. The preview uses
  the last synchronized schedules. Tablet sessions already open keep their original questions.
  The tablet uses its usual empty review screen if all selected items were skipped.
- An English-only session (§19) consumes only the pending skips of English items.
- The schedule rule changed in §18 (3 reviews on 3 days). A grading failure leaves scheduling to a
  later attempt. Both manual and automatic retirement preserve review history.
- Room v7 and Postgres migration 0003 add `retired`, `skipRevision` and `skippedRevision` (snake case
  on Postgres). The tablet outbox sends local retirement and skip consumption in a review item
  upsert. Server and tablet merge retirement and consumed revisions monotonically. Bootstrap
  includes the state on affected items.
- `/sync/pull?reviewQueue=1` includes `REVIEW_ITEM_MANAGED` changes. Older tablets advance the feed
  cursor past these changes. On upgrade, the tablet requests `reviewQueue=restore` until it has stored
  the current state. Approved lessons and the updated tablet app require Postgres migration 0003 and
  the updated Worker for this feature.

## 18. Review variants, 3-day schedule, bonus cards

Agreed with the user on 2026-12-02. This section wins over §16 and §17 where they differ.
Why: the same question came back word for word for 10+ days, so the child learned the answer by heart.

### 18.1 Product rules

- A review item (the "root") is one kind of exercise. After its first review, the child gets a
  **variant**: a new question of the same skill and difficulty. Math: new numbers. Other subjects:
  the same idea asked another way.
- **Schedule** (`ReviewScheduler.next`): `box` = which review this is.
  - box 1, 2: any result → box + 1, due tomorrow.
  - box 3: correct → retire. Wrong → box 4, due tomorrow.
  - box 4: any result → retire.
  - Correct = `FIRST_TRY` only (unchanged). Every result sets `everWrong = everWrong OR !correct`.
  - Old cards keep their current due date. The new rule applies from their next answer.
- **Which question a card shows** (tablet, chosen when the session opens, fixed for that card in that session):
  - `dueDate == null` (never reviewed) → the root.
  - Else a READY variant of the item: first the ones never shown (lowest `position` first), then the one
    shown longest ago that is not the last shown one. Only one variant and it was the last shown → use it.
    "Shown" = a `review_attempts` row of the item with that `variantId`.
  - No READY variant → the root.
- **Bonus cards** (a short day):
  - `slots = max(0, 5 − dueCount − answeredToday)`. `dueCount` = available non-bonus cards (after pending
    skips are removed). `answeredToday` = distinct item ids with a `review_attempts` row today (Vietnam date).
  - Candidates: `retired AND NOT retiredByParent AND everWrong AND bonusDate IS NULL AND dueDate IS NOT NULL
    AND dueDate >= today − 14`, at least 1 READY variant, and no `review_attempts` row of the item today
    (Vietnam date). Order: `dueDate`, `createdOrder`, `id`.
    - Why the last rule: a card that retires today (after a wrong answer earlier) must not come back the
      same day as a bonus card.
  - The first `slots` candidates come after the due cards. The 5-card session limit covers both.
  - A bonus card always shows a variant (same pick rule). Its answer never changes box, dueDate,
    retired or lastResultCorrect. A final outcome (not SKIPPED / NOT_GRADED) sets `bonusDate = today`
    and `everWrong` when wrong.
  - The KidMenu count and the web "Ôn hôm nay" tab include bonus cards. The web lists them in a group
    "Câu ôn thêm".
- **Variants are made by the Worker cron** (every 15 min, existing trigger):
  - Only when the KV flag `VARIANTS_PENDING` exists. `lesson.approve` and `variant.decide REJECT` set it.
    No item left to work on → delete the flag.
  - First run after the deploy: the KV key `VARIANTS_SEEDED_V1` is missing → the cron sets `VARIANTS_PENDING`,
    then `VARIANTS_SEEDED_V1` (one time). Why: items approved before this deploy also need variants.
  - The KV key `VARIANTS_PAUSED` exists → skip the run, before Postgres is opened. A run that gets
    `BUDGET_EXCEEDED` writes it with `expirationTtl` 3600 (1 hour). Why: the flag stays, and without the pause
    Neon would wake every 15 minutes for the rest of the month.
  - Per run at most 4 items: lesson READY, lesson subject not `TIENG_ANH`, item not retired, fewer than 3
    variants that are not REJECTED, fewer than 6 variants in total, `variant_gen_at` null or older than
    1 hour, `variant_gen_fails < 3`.
  - AI task `REVIEW_VARIANTS` (prompt `review_variants_v1`, no images, max_tokens 6000, budget and
    `ai_calls` like §5, deviceId null, taskId `variants:<itemId>:<variants in total>:<fails>`).
    It asks for `3 − not-REJECTED count` variants, different from the root and from every variant (also REJECTED).
  - Math (`TOAN`): each variant also has `expression`. `checkMathVariant(question, answer, expression)`:
    - PENDING: expression "".
    - DROP (not saved): the expression is invalid, or its result is not the last number in the answer.
    - PENDING: the result matches, but the expression has no operator (one number only), or it has a number
      that is not in the variant question. Numbers use the same rule (whole numbers, "1.250" = 1250).
    - READY: everything else.
    - Other subjects → PENDING.
  - AI error → `variant_gen_fails + 1`. Always set `variant_gen_at = now`.
  - New PENDING variants for a lesson → one Telegram message
    `📝 Có <n> câu ôn mới chờ anh/chị duyệt (<subject>, "<title>").` + the usual `Mở: <PUBLIC_ORIGIN>/lessons/<lessonId>`
    line. No question text.
- **Web approval**: on a READY lesson page, each item lists its variants with "Dùng được" (READY),
  "Chờ duyệt" (PENDING) or "Đã bỏ" (REJECTED). PENDING has "Duyệt" and "Bỏ". The kid page "Ôn hôm nay" tab shows
  "<n> câu ôn mới chờ duyệt" with links when n > 0. No editing of variants.
- **Explain**: a REVIEW_EXPLAIN request on a variant also stores `reviewVariantId`. The web help page and the
  tablet KidResults show the variant's question and answer.
- **Retire from the web** (`review.manage RETIRE`) also sets `retired_by_parent = true`. Such items are never bonus cards.
- English (`TIENG_ANH`) gets no variants for now. So English items keep the 3-day schedule and are never
  bonus cards (§19).

### 18.2 Data

| Where | Change |
|---|---|
| Postgres (migration `0004_review_variants.sql`) | new table `review_variants (id, item_id, profile_id, lesson_id, position, question, answer, hint, criteria, expression default '', status READY\|PENDING\|REJECTED, created_at, decided_at, decided_by)`, index on `item_id` |
| Postgres `review_items` | + `ever_wrong bool default false`, `bonus_date date`, `retired_by_parent bool default false`, `variant_gen_at timestamptz`, `variant_gen_fails int default 0` |
| Postgres `review_attempts` | + `variant_id text` (null) |
| Postgres `help_requests` | + `review_variant_id text` (null) |
| Migration data | `retired_by_parent = true` for items with a `REVIEW_ITEM_MANAGED` feed row whose queue state is retired and that came from a RETIRE decision; `ever_wrong = true` for items with an attempt `verdict = 'INCORRECT'` |
| `api.ts` `ReviewVariantDto` | `{ id, itemId, position, question, answer, hint, criteria }` (READY variants only reach the tablet) |
| `api.ts` `ReviewQueueState` | + `retiredByParent?: boolean` |
| `api.ts` `ReviewItemDto` | + `everWrong?: boolean`, `bonusDate?: number \| null` (epoch day) |
| `api.ts` `Change` | + `{ kind: "REVIEW_VARIANTS_CHANGED", itemId, variants: ReviewVariantDto[] }` = all READY variants of the item, by position (replace) |
| `api.ts` `Decision` | + `{ kind: "variant.decide", decisionId, variantId, action: "APPROVE" \| "REJECT" }` — web only (device decisions → 400) |
| `api.ts` `PullAnswer` | + `reviewVariants?: ReviewVariantDto[]` (all READY variants of READY lessons) |
| `api.ts` `BootstrapAnswer` | + `reviewVariants?: ReviewVariantDto[]`; items carry `everWrong`, `bonusDate`, `queue.retiredByParent` |
| Push `review_items` row | + `everWrong` (0/1), `bonusDate` (epoch day or null), `retiredByParent` (ignored by the server). All optional (older app) |
| Push `review_attempts` row | + `variantId` (optional) |
| Push `help_requests` row | + `reviewVariantId` (optional, `COALESCE` like `review_item_id`) |
| Room v8 (`MIGRATION_7_8`) | new table `review_variants (id PK, itemId, position, question, answer, hint, criteria)` + index on `itemId`, no sync trigger (server owned); `review_items` + `everWrong INTEGER NOT NULL DEFAULT 0`, `bonusDate INTEGER` (null), `retiredByParent INTEGER NOT NULL DEFAULT 0`; `review_attempts` + `variantId TEXT`; `help_requests` + `reviewVariantId TEXT`; `everWrong = 1` from attempts with verdict INCORRECT; the review_items sync trigger also fires on `everWrong` and `bonusDate` |

- Push merge for `review_items`: `ever_wrong = r OR v`, `bonus_date = greatest(r, v)` (null counts as smaller).
  The tablet never writes `retired_by_parent` on the server.
- Pull: `?variants=1` includes `REVIEW_VARIANTS_CHANGED`; without it these rows are skipped and the cursor still
  moves. On upgrade the tablet sends `variants=restore` until it has stored `reviewVariants` once (same as
  `reviewQueue`). `REVIEW_ITEM_MANAGED` carries `retiredByParent`.

### 18.3 Server details (choices made during the build, 2026-12-02)

- Web routes: `POST /api/web/review-variants/:id` (`WebVariantDecide`) → `DecisionAnswer`. `LessonDetail.variants`
  (`WebReviewVariant[]`, every status, READY lessons only). `KidReviewQueue.pendingVariants` (lessons with PENDING
  variants) and `KidReviewQueueItem.bonus`. `HelpDetail.review.variant` (the variant the child saw).
  All new web fields are optional, so an older server or mock still parses.
- `POST /api/device/decisions` answers 400 for `variant.decide` (web only, like `review.manage`).
- Cron (`review/variants.ts`, called from `index.ts` before the Telegram cron):
  - The item is claimed with `variant_gen_at = now` before the AI call (a second run in the same hour skips it).
  - Items are taken oldest first (`created_order`, `id`).
  - It asks for `min(3 − not-REJECTED, 6 − total)` variants, so the total never goes over 6.
  - A variant whose question equals the root or another variant (trim, spaces, case) is not saved.
  - A run that saves nothing (all DROP, or an empty answer) also counts as a failure (`variant_gen_fails + 1`).
    Why: else such an item would cost one AI call every hour for ever.
  - `BUDGET_EXCEEDED` stops the run and writes `VARIANTS_PAUSED` (1 hour). `TASK_RUNNING` skips the item.
    Neither counts as a failure.
  - `REVIEW_VARIANTS_CHANGED` is written only when a new READY variant is saved (PENDING ones change nothing on
    the tablet). Its `decision_id` is a new UUID, `source = "server"`, `target_id` = the item id.
  - The flag is deleted when no item matches the rules without the one-hour wait. Then the cron counts once more
    and puts the flag back when a `lesson.approve` came in between.
  - Telegram: notification kind `VARIANT_REVIEW`, target = the first new PENDING variant of the lesson in that run.
- `variant.decide` works only on a PENDING variant. A READY math variant cannot be rejected on the web for now.
- `review.manage RETIRE` on an item that the schedule retired already changes nothing (`applied: false`), so
  `retired_by_parent` stays false there.
- Pull and bootstrap send `reviewVariants` = READY variants of READY lessons, by item and position.
- The web "review-sessions" page shows the variant question and answer when the attempt has `variant_id`.

### 18.4 Rollout

1. `npm run db:migrate` (0004). 2. Deploy the Worker. 3. Install the new tablet app.
No manual KV step: the first cron run sets `VARIANTS_PENDING` once (`VARIANTS_SEEDED_V1`), so items approved
before the deploy also get variants.
An older tablet still works: it does not send `variants=1`, so it never sees the new change kind, and it keeps
the old 3/7-day schedule until it is updated.

## 19. English lessons (`TIENG_ANH`)

Agreed with the user on 2026-12-02. Plan: `docs/plans/plan-english.md`. Decisions: `docs/decisions/english-review.md`.
Why: the grade 4 child has an English speaking exam on 14/12 and written exams in the week of 22/12, and only
knows single easy words.

### 19.1 Markup in item text

- Allowed in `question`, `hint`, `messageForKid`. `answer` has no markup. Text outside braces is Vietnamese.
- `{en:text}` — shown in another color, spoken in en-US.
- `{nghe:text}` — not shown. A big "🎧 Nghe" button speaks it in en-US.
- `{chon:a|b|c}` — 2 to 4 options, shown as big buttons, shuffled once per card (seed = item id).
  `answer` is exactly one option. 1 option or 5+ options is not valid markup.
- A brace that does not match the format stays plain text. No crash.
- `*` in `answer` = one or more words (personal answers, for example `I'm * years old`).
- Only `TIENG_ANH` lessons render the markup. The web shows question text through `stripMarkup()`
  (`{en:x}` → `x`, `{nghe:x}` → `🎧 x`, `{chon:a|b}` → `[a / b]`); the lesson editor keeps the raw text.
- Level (only for the order inside a session): valid `{chon:}` in the question → 1; Vietnamese letter or tone mark
  in `answer` → 2; English answer with 3+ words → 4; else 3. Tablet `core/text/SpokenText.kt` and server
  `src/shared/english-level.ts` use the same rule and the same test examples.

### 19.2 Tablet

- Mic language per card: `answer` with a Vietnamese letter → vi-VN, else en-US. TTS speaks `{en:}` / `{nghe:}`
  parts in en-US (rate 0.8) and the rest in vi-VN.
- Local grading first (no AI call, no `ai_call_logs` row):
  - Normalized match (case, spaces, punctuation, quotes, short forms "I'm" = "I am"), `|` alternatives,
    `*` wildcard → CORRECT. A word taken by `*` needs a letter or a digit ("___" is not an answer).
  - VOICE: "a", "an", "the" are ignored, and an answer without `*` also matches when only spaces differ
    ("o clock" = "o'clock"). Any other missing or wrong word → the AI decides.
  - Choice tap: right only for the option that equals `answer` exactly; normalized only when no option does.
  - `*` item with no match → INCORRECT locally (hint, second try). Personal answers never go to the AI.
  - English expected answer and an answer with Vietnamese letters → INCORRECT locally (the child must use
    the English words, even when the meaning is right).
  - Choice tap → right or wrong locally, never the AI. Source `CHOICE`.
  - Else → `GRADE_REVIEW` with `answerSource` (VOICE / TYPED).
- Spelling counts for TYPED answers only.
- Order inside a session: the picked due cards are sorted by level (stable; other subjects = 0), bonus cards
  stay last. Which cards are picked does not change. The web "Ôn hôm nay" preview uses the same order.
- "🇬🇧 Ôn Tiếng Anh" on the kid menu opens an English-only session (`openSession(..., subject = TIENG_ANH)`).
  It consumes only the pending skips of English items. The normal session and the web preview do not change.
- English keeps the §18 schedule (3 reviews on 3 days). No variants, so no bonus cards for English.

### 19.3 Server

- `AnswerSource` + `CHOICE` (sync push `review_attempts.source`). Deploy the Worker before the new app.
- `GradeReviewRequest.answerSource?: "VOICE" | "TYPED"` (missing = older app).
- `gradeReviewTaskFor`: `TIENG_ANH` → `grade_review_en_v1` (same schema as `GRADE_REVIEW`); other subjects as before.
- Worker var `ENGLISH_FOCUS` = `SPEAKING` (until the exam on 14/12) or `SKILLS`; missing or other → `SKILLS`.
  `extract_lesson_v1`, `generate_review_items_v1` and `similar_item_v1` use it for the English item mix
  (8 items for English). `TaskDef.text(template, req, ctx)` gets it through `ctx.englishFocus`.
  Every English item must work without the page picture, and a choice item has only one sensible option.
- No schema change: Room stays v8, Postgres stays at 0004.

### 19.4 Rollout

1. Deploy the Worker. 2. Install the new tablet app. 3. Then approve English lessons.
An older tablet shows the markup as raw text and cannot send `CHOICE`.
On 14/12: set `ENGLISH_FOCUS = SKILLS` in `wrangler.jsonc` and deploy.
## 20. Kid look: zodiac friend + color (2026-12-02)

### 20.1 Product rules

- Each child picks one **friend** from the 12 Vietnamese zodiac animals and one **color** from 6.
  - The Vietnamese zodiac has the cat (Mão), not the rabbit.
- Where the child picks: a "Đổi bạn" button on KidMenu. The picker opens by itself when the child
  opens KidMenu and has no friend yet.
- The friend and the color show on the welcome screen (ProfileChooser) and on KidMenu.
- Web: **view only**. It shows the friend next to the child's nickname. The web never sends `profile.look`.
- A child with no friend yet: the tablet shows the first letter of the nickname (as before v19).

### 20.2 Data

- `animal`: `RAT | OX | TIGER | CAT | DRAGON | SNAKE | HORSE | GOAT | MONKEY | ROOSTER | DOG | PIG`, or null.
- `color`: `BLUE | GREEN | ORANGE | PINK | PURPLE | YELLOW`, or null.
- Both are null together, or both are set (the decision always sends both).
- Postgres: `profiles.animal text NULL`, `profiles.color text NULL`. Migration `drizzle/0005_kid_look.sql`.
- Tablet Room: `profiles.animal TEXT NULL`, `profiles.color TEXT NULL` (version 9). The profiles sync
  trigger does not change: row sync stays insert-only, and new rows have null look.
- `BootstrapProfile` gets `animal` and `color` (nullable, default null).

### 20.3 Decision `profile.look` (tablet only)

| Kind | Condition | Writes | Change |
|---|---|---|---|
| profile.look | tablet only; profile exists (no first-wins: last one wins) | animal, color, updated_at | `PROFILE_LOOK_SET` `{profileId, animal, color}` |

- `{kind: "profile.look", decisionId, profileId, animal, color}`. Unknown animal or color → 400.
- From the web route → 400 (like `reward.use`, the web cannot send it).
- Why a separate kind (not more fields on `profile.update`): the parent's nickname edit on the web must not
  reset the child's choice, and the child's choice must not reset a nickname edit.
- `profile.update` and `PROFILE_UPDATED` do not change.
- Web API: the profile objects the dashboard reads get `animal` and `color` (nullable).

### 20.4 Tablet

- KidMenu → "Đổi bạn" → picker → "Xong!" sends `profile.look` online (like `reward.use`).
  - 200 → apply the change to Room, go back to KidMenu.
  - No answer → "Chưa lưu được. Em nhờ anh/chị kiểm tra Wi-Fi nhé." The picker stays open.
  - A retry of the same choice reuses its decisionId. Any other choice gets a new decisionId.
  - Only the last failed choice keeps its id. Why: A fails (the server may have it), B is saved, then A
    again. With the old id the server would answer "A" and keep B, and the next pull would bring B back.
- Pull applies `PROFILE_LOOK_SET` to Room (`UPDATE profiles SET animal, color`).

### 20.5 Rollout

1. `npm run db:migrate` (0005). 2. Deploy the Worker. 3. Install the new tablet app.
An older tablet never sends `profile.look`, so it never gets a `PROFILE_LOOK_SET` row before the update.

## 21. Grok Bot reviewer (2026-12-15)

Decisions and owner setup: `docs/decisions/grok-bot.md`. Bot instructions: `docs/grok-bot/SKILL.md`.
The tablet does not change. The app and the Worker never call Grok.

### 21.1 Bot on / off

- The bot is on only when the Worker secrets `BOT_EMAIL` and `BOT_PASSWORD_HASH` are both set.
- Off: `POST /api/web/auth/password` → 404, bot sessions stop working, and Telegram works as before.
- `BOT_PASSWORD_HASH` = `pbkdf2-sha256$20000$<salt>$<hash>` (base64url). Made by `npm run bot:hash`,
  which asks for a password of 20+ characters.
  - New hashes use 20 000 rounds: 100 000 took 8.5 ms on a Mac, too close to the free plan's 10 ms CPU limit.
  - The check accepts up to 100 000 rounds (the Workers WebCrypto maximum).

### 21.2 Sign-in and role

- `POST /api/web/auth/password` `{email, password}` (same CSRF rule as `/google`) → `Me {email, role: "bot"}`
  + the `hb_session` cookie for 7 days.
  - 401 `UNAUTHENTICATED`: wrong email or password (the same answer for both).
  - 429 `RATE_LIMITED`: 5 wrong tries → locked for 15 min (KV `bot_login_fails`).
- `web_sessions.role`: `owner` (Google login, default) or `bot`. `GET /me` → `{email, role}`.
- Bot sessions may call only these routes. Every other `/api/web/*` route → 403 `FORBIDDEN`:

| Method | Path |
|---|---|
| GET | `/api/web/lessons`, `/api/web/lessons/:id` |
| GET | `/api/web/photos/:id` (lesson page photos only; other photos → 403) |
| POST | `/api/web/lessons/:id/approve`, `/reject`, `/flag` |
| POST | `/api/web/review-variants/:id`, `/api/web/review-variants/:id/flag` |

- Why an allow list: a new owner route stays closed to the bot until someone adds it here.

### 21.3 Decisions by the bot

- Decisions from a bot session use `source = "web-bot"`. `decided_by = "web-bot"`; the web shows "Grok Bot".
  `deviceId` stays null for "web" and "web-bot".
- Lesson approve by the bot, while the lesson is `PENDING_REVIEW`:
  - Changed items = items added, removed, or with a changed `question`, `answer`, `hint`, `criteria`,
    `sourceQuote` or `origin` (trimmed), matched by item id with the draft.
  - More than `floor(draftItems / 3)` changed → 422 `TOO_MANY_EDITS` `{changed, allowed}`. Nothing is written.
  - Title and subject are not counted.
- Every bot approve and reject (lessons and variants) adds a `bot_actions` row
  (`kind`, `lesson_id`, `target_id`, `decision_id` unique, `edited_count`, `changes` = `[{before, after}]`).
- The owner has no edit limit and makes no `bot_actions` rows.

### 21.4 Flags ("Cần anh/chị xem")

- `POST /api/web/lessons/:id/flag` (lesson `PENDING_REVIEW`) and `POST /api/web/review-variants/:id/flag`
  (variant `PENDING`), body `{category, note}` → 201 `OpenFlag`.
  - `category`: `OFFENSIVE | ABSURD | UNETHICAL | ILLEGAL | UNSURE | TOO_MANY_EDITS`. `note`: 1–500 chars.
  - 409 `ALREADY_FLAGGED` (an open flag exists) or `NOT_PENDING` (already decided).
- Table `review_flags`: one open flag per target (partial unique index on open rows), `created_by`.
- Any approve, reject or variant decide of the target (web, bot or tablet) closes its open flag
  (`resolved_at`, `resolved_by`) in the same transaction.
- Lesson list and detail return `openFlag` (the lesson's, or one of its PENDING variants'); each variant
  returns its own `openFlag`. Detail returns `botChanges`. List returns `decidedBy` and `botEditCount`.

### 21.5 Telegram (Worker-only texts)

- `REVIEW_FLAG` (targetId = flag id), only for bot flags:
  `🚩 Bot cần anh/chị xem 1 bài` (or `1 câu ôn` for a variant) `(<subject>, "<title>"): <category>.` + link.
  Never the note or item text.
- When the bot is on: no `LESSON_REVIEW` and no `VARIANT_REVIEW` messages. `LESSON_UNREAD` stays.
- `REVIEW_STALE` (targetId = lesson id): once a day (VN hour 20, KV day key), for read lessons that wait
  more than 24 h with no open flag. At most 20 per run. Only when the bot is on.

### 21.6 Webhook to the Grok routine

- Secrets: `GROK_ROUTINE_WEBHOOK_URL`, optional `GROK_ROUTINE_WEBHOOK_TOKEN` (sent as `Authorization: Bearer`).
- When a new read lesson arrives (sync push) or new PENDING variants are made (variants cron), the Worker
  POSTs `{reason: "LESSON" | "VARIANT", link}`. No ids, no names, no question text.
- At most one POST per 10 min (KV `bot_ping_at`). A skipped or failed POST sets KV `bot_ping_missed`;
  the 15-min cron sends it later. The cron reads only KV for this.
- The daily backup run is a schedule inside the Grok routine, not in the Worker.
