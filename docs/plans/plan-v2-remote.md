# Plan v2: homework-buddy — quản lý từ xa (Cloudflare Worker + Neon + web dashboard)

> Plan v1 (M0–M4, đã xong): `docs/plans/plan-v1.md`.

## Context

- v1 (M0–M4) đã xong và được cài lên tablet ngày 2026-11-11. Hiện tại:
  - Mọi dữ liệu chỉ nằm trên tablet.
  - Chế độ anh/chị chỉ có trên tablet.
  - API key Claude và token Telegram nằm trong APK.
- Bạn muốn quản lý hai em từ thiết bị khác:
  - Xem lịch sử, lỗi, streak và thống kê của từng em qua internet.
  - Duyệt bài, xử lý câu "gọi anh/chị", sửa hồ sơ và PIN.
- Bạn sắp gọi thêm backend cho các tính năng khác. Vì vậy app **không được gọi Claude trực tiếp nữa**: mọi lần gọi AI phải đi qua Worker.
- Kết quả mong muốn:
  - Một Cloudflare Worker gói free chứa cả web và API.
  - Dữ liệu nằm trong Neon Postgres, ảnh nằm trong R2.
  - Dữ liệu được đồng bộ ngay. Nếu Wi-Fi rớt một lúc, dữ liệu của em không mất: tablet tự gửi lại khi có mạng.

## Goal

- Tạo `server/` (TypeScript). Đây là 1 Cloudflare Worker gồm API (Hono) và web dashboard (React + Vite).
- AI:
  - Chuyển prompt và schema lên Worker.
  - Tablet chỉ gọi các endpoint theo việc: đọc bài, đọc lại 1 câu, chấm, trích bài học, chấm câu ôn.
  - Bỏ anthropic-java khỏi app.
- Đồng bộ:
  - Tablet đẩy lên: buổi làm bài, câu hỏi, lần thử, ảnh, câu cần anh/chị, bài học, buổi ôn, lỗi app.
  - Web gửi xuống: duyệt hoặc từ chối bài, xử lý câu khó, sửa hồ sơ, đổi PIN.
- Web: lịch sử, thống kê, streak, lỗi, duyệt bài, 3 nút xử lý câu khó, cài đặt.
- Ngoài phạm vi:
  - App trên điện thoại và push FCM. Telegram vẫn là kênh báo tin.
  - Nhiều tài khoản trên web.
  - Sửa bài đã duyệt, và nút "đọc lại bài" trên web.
  - Khôi phục lịch sử các buổi làm bài về tablet sau khi cài lại app. Lịch sử vẫn còn trên web. App chỉ lấy lại hồ sơ, bài đã duyệt, lịch ôn, câu đang chờ và PIN.
  - Workers Paid và domain riêng.

## Decisions

| Câu hỏi | Quyết định | Vì sao |
|---|---|---|
| Quản lý từ đâu | Web dashboard, chỉ mình bạn dùng | Bạn chọn. Không cần cài thêm app |
| Hosting | 1 Worker gói free, host cả web (static assets) và API | Bạn chọn. Static assets không tính vào 100k request/ngày |
| Database | Neon free (AWS Singapore, 1 GB) qua Hyperdrive (free 100k query/ngày). **Tắt cache của Hyperdrive** | Bạn chọn. Hyperdrive chỉ là connection pool, không phải database. Nếu bật cache, web và tablet có thể đọc dữ liệu cũ |
| Ảnh | R2, bucket `hb-photos`. Lifecycle rule xóa ảnh sau 90 ngày. Chữ và thống kê giữ mãi | Bạn chọn |
| Đăng nhập web | Tự làm Google Sign-In. Worker kiểm tra ID token bằng `jose` + Google JWKS, chỉ cho 1 email. Sau đó tạo session cookie HttpOnly | Bạn chọn |
| Tablet đăng nhập | Device token đặt lúc build (`local.properties` → BuildConfig). Server chỉ lưu SHA-256 của token. Thu hồi được trên web | Bạn chọn. Token này chỉ gọi được các việc đã định sẵn, không gọi Claude tự do |
| Gọi Claude | Chỉ Worker gọi, bằng SDK chính thức `@anthropic-ai/sdk`. Model `claude-haiku-5-5`, structured outputs, effort LOW như cũ | Bạn chọn. Key Claude và token Telegram rời khỏi APK |
| Prompt | Chuyển từ `app/src/main/assets/prompts/` sang `server/src/worker/ai/prompts/`. Web và tablet dùng chung 1 bản | Bạn chọn: nút "chấm lại bằng AI" trên web dùng cùng prompt |
| Giới hạn 10 ms CPU của Worker free | Worker **không đọc dữ liệu ảnh**. Tablet upload ảnh vào R2 trước, rồi gọi AI với id ảnh. Worker gửi Claude một URL có chữ ký, sống 10 phút, và Claude tự tải ảnh | Parse hoặc base64 vài MB ảnh có thể tốn hơn 10 ms → lỗi 1102. Upload dạng stream gần như không tốn CPU |
| Chặn tiêu quá tay | Mỗi ngày tối đa N lần gọi AI (mặc định 300) và tối đa $5 mỗi tháng. Kiểm tra trong Postgres trước mỗi lần gọi. Thêm spend limit trên Anthropic Console | Token nằm trong APK. Nếu bị lộ thì vẫn không tiêu quá được |
| Chế độ anh/chị trên tablet | Giữ lại. Quyết định nào tới server trước thì thắng. Bên tới sau thấy "đã xử lý rồi" | Bạn chọn |
| Quyết định trên tablet được gửi khi nào | Gửi lên server **ngay**, rồi tablet áp dụng câu trả lời của server. Không có hàng đợi offline. Mất mạng thì báo "Chưa gửi được, kiểm tra mạng rồi thử lại" | Bạn nói: khi học, tablet luôn có mạng. Cách này không bao giờ làm mất lần ôn của em, và bỏ được cả một hàng đợi |
| Dữ liệu của em được gửi khi nào | Gửi **ngay** (khoảng 2 giây sau mỗi thay đổi). Outbox chỉ là lưới an toàn khi Wi-Fi rớt vài phút | Bạn muốn sync luôn. Outbox giữ dữ liệu khi mất mạng ngắn, để không mất bài của em |
| Tablet nhận quyết định từ web khi nào | Mỗi 15 giây khi app đang mở. Worker đọc "con trỏ mới nhất" trong Workers KV trước, chỉ hỏi Postgres khi có thay đổi | Duyệt trên web xong là em ôn được gần như ngay. KV không làm Neon thức dậy |
| Id của câu hỏi ôn | Worker tạo id và chạy `LessonGrounding` ngay khi trích bài. Tablet lưu đúng các id đó. Tablet chỉ đồng bộ lịch ôn (`box`, `dueDate`, `lastResultCorrect`) | Nếu tablet tự tạo id mới mỗi lần đọc lại bài, server sẽ có câu trùng |
| Cài lại app | Trước khi tạo hồ sơ mẫu, app gọi `GET /api/device/bootstrap`: lấy lại hồ sơ, bài đã duyệt (kèm lịch ôn), câu đang chờ, PIN, con trỏ hiện tại | Nếu không, web sẽ thấy 4 em và lịch ôn bị mất |
| Xử lý câu khó trên web | Đủ 3 nút: Đúng, Sai + ghi chú, Sửa chữ rồi chấm lại bằng AI | Bạn chọn |
| Đổi PIN từ web | Trình duyệt tính salt + PBKDF2-SHA256 (120.000 vòng, 32 byte, giống `PinHasher`). Chỉ gửi salt + hash, không gửi PIN | Server không biết PIN |
| Telegram | Worker gửi khi tablet đồng bộ lên một câu cần anh/chị hoặc một bài chờ duyệt. Tin có link tới dashboard. Tin gửi lỗi thì đặt cờ trong KV. Cron 15 phút chỉ đọc cờ đó, có cờ mới hỏi Postgres | Token rời khỏi APK. Cron không làm Neon thức dậy (Neon free có 100 CU-giờ/tháng) |
| Streak và thống kê | Server tự tính từ các buổi đã đồng bộ. Bản TS của `StreakCalculator` dùng chung 1 file test case JSON với bản Kotlin | Hai bản phải cho cùng kết quả |
| "Error" | Câu em làm sai (đã có trong dữ liệu) + lỗi app: lỗi AI (Worker tự ghi), crash, lỗi mạng (tablet ghi rồi đồng bộ) | Bạn chọn |
| Domain | `homework-buddy.<account>.workers.dev` | Bạn chọn |
| Code | `server/` trong repo homework-buddy. Hono + React/Vite + Drizzle (driver `postgres` qua Hyperdrive). Test bằng Vitest + PGlite | Bạn chọn. PGlite là Postgres chạy trong process test, không cần Docker |
| Git | `git init` + commit local, không push | Bạn chọn |

## Kiến trúc

```
Tablet ──HTTPS, Bearer device token──▶ Worker /api/device/*  (ảnh, AI, sync push/pull)
Trình duyệt ──HTTPS, session cookie──▶ Worker /api/web/*  +  web React (static assets)
Worker ──Hyperdrive──▶ Neon Postgres (Singapore)
Worker ──binding──▶ R2 hb-photos (tự xóa sau 90 ngày)
Worker ──fetch──▶ api.anthropic.com (key trong Worker secret)
Claude ──GET /img/:id/:exp/:sig──▶ Worker ──▶ R2   (URL có chữ ký, sống 10 phút)
Worker ──fetch──▶ api.telegram.org
Worker ──binding──▶ Workers KV (con trỏ mới nhất, cờ "Telegram chưa gửi được")
Cron mỗi 15 phút ──▶ đọc cờ trong KV ──(có cờ)──▶ gửi lại Telegram
```

## Các phase

- **P0** — Commit code hiện tại.
- **P1** — Backend nền + AI qua Worker. Sau P1, APK không còn key Claude hay token Telegram.
- **P2** — Đồng bộ tablet → server + lịch sử trên web.
- **P3** — Quyết định từ web → tablet + thống kê + cài đặt.

### Chạy song song để nhanh hơn (bạn yêu cầu)

1. **Tôi** viết contract cho **cả 3 phase cùng lúc**, để các agent không phải chờ nhau:
   - `server/CONTRACT.md`, `S/shared/api.ts`, `A/core/remote/Dtos.kt`.
   - Schema DB `S/worker/db/schema.ts` và `A/core/sync/SyncTables.kt`.
   - Các file test case dùng chung: streak, arithmetic, grounding.
   - Khung `server/` (package.json, wrangler, vite, tsconfig).
2. **6 agent Opus chạy song song.** Mỗi agent chỉ sửa file của mình:

| Agent | Việc | File sở hữu |
|---|---|---|
| server-core | Đăng nhập Google, session, device token, upload ảnh + URL có chữ ký, ngân sách, Telegram + cron, bootstrap | `S/worker/{auth,photos,notify}/`, `S/worker/ai/budget.ts`, `S/worker/sync/bootstrap.ts` |
| server-ai | 5 việc AI, prompt, schema JSON, `grounding.ts`, `arithmetic.ts`, `streak.ts`, eval | `S/worker/ai/` (trừ budget), `S/worker/stats/streak.ts`, `server/eval/` |
| server-sync | Push, pull, quyết định, `change_feed` + KV, câu SQL thống kê, API cho web | `S/worker/sync/` (trừ bootstrap), `S/worker/decisions.ts`, `S/worker/web/`, `S/worker/stats/queries.ts` |
| web | Toàn bộ React dashboard. Dùng API giả theo contract cho tới khi server xong | `S/web/` |
| android-ai | `BackendClient`, `HomeworkAi`, bỏ SDK + secrets + NotifyWorker, build config, AddLesson nhận item có id, `ErrorReporter` | `A/core/remote/`, `A/core/ai/`, `A/feature/help/`, `A/feature/review/AddLesson*`, `app/build.gradle.kts` |
| android-sync | `MIGRATION_3_4` + trigger, `SyncWorker`, `Bootstrap`, `PullApplier`, `ParentViewModel` gửi quyết định ngay, `PinStore.setHash` | `A/core/data/`, `A/core/sync/`, `A/feature/parent/` |

3. Các file dùng chung (`AppContainer.kt`, `HomeworkBuddyApp.kt`, `MainActivity.kt`, `S/worker/index.ts`): chỉ **tôi** sửa khi ghép. Agent ghi lại phần nó cần thêm vào đó.
4. **Tôi** ghép, chạy tất cả test, rồi verify theo thứ tự P1 → P2 → P3. Mỗi phase: `verify-change-android` (worker Sonnet) + screenshot web. Bạn nói "done" thì mới sang phase sau.
- 6 agent, dưới giới hạn 10.
- Đổi lại: tốn nhiều token cùng một lúc hơn. Nếu bạn muốn đổi gì ở P1 sau khi xem, phần P2/P3 đã viết có thể phải sửa theo.

## Files

`A/` = `app/src/main/kotlin/com/dong/homeworkbuddy/`. `S/` = `server/src/`.

| Path | Thay đổi |
|---|---|
| `server/package.json`, `wrangler.jsonc`, `vite.config.ts`, `drizzle.config.ts`, `tsconfig*.json` | Tạo mới |
| `server/CONTRACT.md`, `S/shared/api.ts` | Contract: endpoint, body (zod), mã lỗi, luật sync |
| `S/worker/index.ts` | Hono app, mount routes, handler `scheduled` |
| `S/worker/db/schema.ts`, `server/drizzle/*.sql` | Bảng Postgres + migration |
| `S/worker/auth/{google,session,device}.ts` | Đăng nhập web, session, device token |
| `S/worker/photos.ts` | Upload ảnh, URL có chữ ký, xem ảnh trên web |
| `S/worker/ai/{client,tasks,budget,cost,grounding}.ts`, `S/worker/ai/schemas/*.json`, `S/worker/ai/prompts/*.md` | 5 việc AI, grounding, giới hạn chi tiêu, log chi phí. Schema là file JSON tĩnh |
| `S/worker/sync/{push,pull,bootstrap,tables}.ts`, `S/worker/decisions.ts` | Đồng bộ 2 chiều. Mọi quyết định (web và tablet) đi qua `decisions.ts` |
| `S/worker/web/*.ts` | API cho web |
| `S/worker/stats/{queries,streak}.ts` | Thống kê, streak |
| `S/worker/notify/telegram.ts` | Tin Telegram (copy text từ `TelegramNotifier.kt`) |
| `S/web/**` | React dashboard |
| `server/test/**`, `server/test/fixtures/streak-cases.json` | Test |
| `server/eval/reading-eval.ts` | Thay `ReadingEvalTest.kt`, dùng đúng prompt của server |
| `A/core/remote/BackendClient.kt` | Mới: OkHttp + kotlinx, token, map lỗi sang `AppError` |
| `A/core/ai/HomeworkAi.kt`, `AiTypes.kt` | Gọi Worker. `PreparedImage` có `photoId` + `jpeg: ByteArray` thay cho base64 |
| `A/core/ai/{ClaudeClient,ClaudeClientFactory,PromptStore,CostTable}.kt`, `assets/prompts/` | Xóa (chuyển lên server) |
| `A/core/data/Migrations.kt`, `AppDatabase.kt` | `MIGRATION_3_4`: bảng sync + trigger. Callback `onCreate` tạo trigger |
| `A/core/sync/**` | Mới: `SyncTables`, `SyncWorker`, `PullApplier`, `SyncScheduler`, `Bootstrap` |
| `A/core/common/ErrorReporter.kt` | Mới: ghi lỗi app + crash |
| `A/feature/help/{TelegramNotifier,NotifyWorker,WorkManagerHelpScheduler}.kt`, `A/feature/review/{LessonNotifyWorker,WorkManagerLessonScheduler}.kt` | Xóa. Server gửi Telegram |
| `A/feature/parent/*` | Quyết định gửi lên server ngay (`POST /api/device/decisions`), rồi áp dụng câu trả lời. Thông báo "đã xử lý trên web". `PinStore.setHash` |
| `A/feature/review/LessonGrounding.kt` | Chuyển sang `S/worker/ai/grounding.ts`, dùng chung file test case |
| `A/feature/review/AddLessonViewModel.kt` | Lưu các item (đã có id) mà Worker trả về, không tự grounding nữa |
| `app/build.gradle.kts` | Bỏ `CLAUDE_*`, `TELEGRAM_*`. Thêm `SERVER_URL`, `DEVICE_TOKEN` |
| `gradle/libs.versions.toml` | Bỏ `anthropic-java` |
| `tools/mock_claude_server.py` | Giữ. `wrangler dev` gọi nó qua `ANTHROPIC_BASE_URL` (nó đã đếm block ảnh, không quan tâm loại source) |
| `CLAUDE.md`, `README.md` | Cập nhật kiến trúc, lệnh, cách setup Cloudflare |

## Steps

### P0 — Commit

```bash
cd ~/MyApps/homework-buddy
git init -b main
git status --short        # check: no local.properties, no build/, no *.apk
git add -A && git commit -m "chore: homework-buddy v1 (M0–M4)"
```

- Chép plan v1 (phụ lục) vào `docs/plans/plan-v1.md` và plan này vào `docs/plans/plan-v2-remote.md` trong cùng commit.
- Chỉ commit local, không push.

### P1.0 — Setup Cloudflare, Neon, Google (bạn làm, tôi hướng dẫn từng bước)

1. Neon: project `homework-buddy`, region AWS Singapore. Branch `main` cho production, branch `dev` cho máy local.
2. Hyperdrive, tắt cache:
   ```bash
   npx wrangler hyperdrive create hb-db --connection-string="<neon main>" --caching-disabled
   ```
3. R2: bucket `hb-photos`. Lifecycle rule: prefix `photos/`, xóa sau 90 ngày. KV namespace `hb-kv`.
4. Google Cloud: OAuth client loại "Web application". Authorized JavaScript origins: `https://homework-buddy.<account>.workers.dev` và `http://localhost:5173`.
5. Secrets (`npx wrangler secret put …`): `ANTHROPIC_API_KEY` (**key mới**), `TELEGRAM_BOT_TOKEN` (**token mới**, đổi qua BotFather), `TELEGRAM_CHAT_ID`, `GOOGLE_CLIENT_ID`, `ALLOWED_EMAIL`, `IMAGE_URL_SECRET`.
   - Why key và token mới: bản cũ đã nằm trong APK. Sau khi tablet dùng bản mới, xóa key cũ trên Console.
6. Anthropic Console: đặt spend limit hằng tháng.
- Tôi không deploy và không tạo tài nguyên cloud nào khi chưa có bạn đồng ý.

```jsonc
// server/wrangler.jsonc
{
  "name": "homework-buddy",
  "main": "src/worker/index.ts",
  "compatibility_flags": ["nodejs_compat"],   // needed by the postgres driver
  "assets": { "directory": "dist/client", "not_found_handling": "single-page-application",
              "run_worker_first": ["/api/*", "/img/*"] },
  "hyperdrive": [{ "binding": "HYPERDRIVE", "id": "<id>", "localConnectionString": "<neon dev>" }],
  "r2_buckets": [{ "binding": "PHOTOS", "bucket_name": "hb-photos" }],
  "kv_namespaces": [{ "binding": "HB_KV", "id": "<id>" }],   // head cursor + Telegram retry flag
  "triggers": { "crons": ["*/15 * * * *"] },
  "vars": { "AI_DAILY_CALL_LIMIT": "300", "AI_MONTHLY_USD_LIMIT": "5" }
}
```

### P1.1 — Contract (tôi viết trước, các agent làm theo)

`server/CONTRACT.md` + `S/shared/api.ts` (zod schema dùng chung cho Worker và web). Kotlin DTO trong `A/core/remote/Dtos.kt` phải khớp.

| Endpoint | Auth | Body → Answer |
|---|---|---|
| `PUT /api/device/photos/:id` | device | `image/jpeg`, phải có `Content-Length` ≤ 8 MB → `204`. Gửi lại cùng id thì ghi đè |
| `POST /api/device/ai/read` | device | `{taskId, taskPhotoIds, answerPhotoIds, grade}` → `ReadResult` |
| `POST /api/device/ai/read-single` | device | `{taskId, photoId, label, type, taskText, grade}` → `ReadResult` |
| `POST /api/device/ai/grade` | device | `{taskId, grade, type, taskText, passageText, answer}` → `GradeResult` |
| `POST /api/device/ai/extract-lesson` | device | `{taskId, lessonId, photoIds, grade}` → `LessonExtract` đã grounding, mỗi item có `id` do server tạo |
| `POST /api/device/ai/grade-review` | device | `{taskId, ...ReviewGradeInput}` → `ReviewGrade` |
| `POST /api/device/decisions` | device | 1 quyết định → `{ok, applied}` hoặc `409 ALREADY_DECIDED` kèm quyết định đã thắng |
| `POST /api/device/sync/push` | device | `{installId, rows}` (≤ 100 dòng, ≤ 128 KB) → `{acked}` |
| `GET /api/device/sync/pull?after=<seq>` | device | → `{changes, cursor}`. Đọc KV trước, không có gì mới thì không hỏi Postgres |
| `GET /api/device/bootstrap` | device | → hồ sơ, bài đã duyệt + item + lịch ôn, câu đang chờ, PIN, con trỏ hiện tại |
| `POST /api/device/notify` | device | Chỉ có trong P1: `{kind, targetId, text}` → `204`. P2 bỏ endpoint này |
| `GET /img/:id/:exp/:sig` | URL có chữ ký | → JPEG (`Content-Type: image/jpeg`, `Cache-Control: no-store`), chỉ cho Claude tải |
| `POST /api/web/auth/google`, `POST /api/web/auth/logout` | – / session | Đăng nhập, đăng xuất |
| `GET /api/web/...` | session | Hồ sơ, lịch sử, chi tiết buổi, thống kê, bài chờ duyệt, câu khó, ảnh, thiết bị, chi phí AI |
| `POST /api/web/lessons/:id/{approve,reject}` | session | Quyết định, có thể trả `409 ALREADY_DECIDED` |
| `POST /api/web/help/:id/{correct,wrong,regrade}` | session | Quyết định. `regrade` gọi Claude rồi mới quyết định |
| `PATCH /api/web/profiles/:id`, `PUT /api/web/pin`, `POST /api/web/devices/:id/revoke` | session | Cài đặt |

- Lỗi: `{ code, message }`. Các mã: `UNAUTHENTICATED`, `DEVICE_REVOKED`, `INVALID_BODY`, `NOT_FOUND`, `PHOTO_MISSING`, `ALREADY_DECIDED`, `TASK_RUNNING`, `BUDGET_EXCEEDED`, `AI_RATE_LIMITED`, `AI_BUSY`, `AI_REFUSED`, `AI_TRUNCATED`, `AI_BAD_RESPONSE`.
- Quyết định (`decisions.ts`, web và tablet dùng chung): `lesson.approve {lessonId, title, subject, items}`, `lesson.reject`, `help.correct`, `help.wrong {note}`, `help.regrade {answer}` (server gọi task `grade` rồi mới quyết định), `profile.update {nickname, grade}`, `pin.set {salt, hash, iterations}` (chỉ web). Mỗi quyết định có `decisionId` (UUID), nên gửi lại an toàn.
- Endpoint AI:
  - Lỗi auth, lỗi body, ảnh thiếu và hết ngân sách trả status thường (401, 400, 409, 429), **trước** khi gọi Claude.
  - Khi đã bắt đầu gọi Claude, Worker trả `200` ngay và ghi một dấu cách mỗi 20 giây. Cuối cùng nó ghi `{ ok: true, result, usage }` hoặc `{ ok: false, code, message }`.
  - Why: trích bài 4 trang có thể lâu hơn 60 giây. Khoảng trắng giữ kết nối sống. JSON cho phép khoảng trắng ở đầu, nên kotlinx vẫn đọc được.
  - Tablet: OkHttp `readTimeout` 30 giây (lớn hơn khoảng 20 giây giữa các dấu cách) và `callTimeout` 130 giây. Worker gọi Claude với timeout 120 giây, như hiện tại.
- `taskId` là UUID do tablet tạo cho mỗi lần gọi, và được dùng lại khi thử lại.
  - Worker lưu kết quả theo `taskId`. Gửi lại cùng `taskId` thì nhận kết quả đã lưu, không gọi Claude lần nữa.
  - Đang chạy thì trả `409 TASK_RUNNING`, và tablet chờ 10 giây rồi thử lại.
  - Why: nếu mạng rớt giữa chừng, Claude vẫn tính tiền lần gọi đó. Thử lại không được tính tiền 2 lần.
- `usage` gồm `{inputTokens, outputTokens, costMicroUsd, durationMs}`. Tablet ghi vào `ai_call_logs` như trước, nên màn "Log AI" vẫn chạy.
- Tablet đổi mã lỗi thành `AppError`: lỗi IO → `Network`; `AI_RATE_LIMITED`, `BUDGET_EXCEEDED` → `RateLimited`; `AI_BUSY`, 5xx → `ServerBusy`; `AI_REFUSED` → `Refused`; `AI_TRUNCATED` → `Truncated`; `UNAUTHENTICATED`, `DEVICE_REVOKED` hoặc token rỗng → `MissingConfig`.

### P1.2 — Worker: ảnh và việc AI (agent server)

```ts
// S/worker/photos.ts
// PUT: stream the body into R2. The Worker never reads the bytes (10 ms CPU limit).
await env.PHOTOS.put(`photos/${id}.jpg`, c.req.raw.body, { httpMetadata: { contentType: "image/jpeg" } });

// Signed URL for Claude: /img/<id>/<exp>/<sig>, sig = base64url(HMAC-SHA256(IMAGE_URL_SECRET, "<id>.<exp>")).
// Lives 10 minutes, long enough for one SDK retry.
export async function signedImageUrl(env: Env, origin: string, id: string): Promise<string>
```

```ts
// S/worker/ai/client.ts — the client is made per request (Workers do not share I/O between requests)
const msg = await anthropic.messages.create(
  {
    model: "claude-haiku-5-5",
    max_tokens: task.maxTokens,
    system: SYSTEM_CHILD_SAFETY,
    messages: [{ role: "user", content: [
      ...urls.map((url) => ({ type: "image" as const, source: { type: "url" as const, url } })),
      { type: "text" as const, text: task.prompt(input) },
    ] }],
    // static JSON schema file, copied from Schemas.kt / LessonSchemas.kt: no conversion per request
    output_config: { effort: "low", format: { type: "json_schema", schema: task.schema } },
  },
  { timeout: 120_000, maxRetries: 1 },
);
// Check stop_reason ("refusal", "max_tokens") first. Then JSON.parse the text block and check it with zod.
```

```sql
-- S/worker/ai/budget.ts: take one call before Claude runs; no row back = BUDGET_EXCEEDED
INSERT INTO ai_budget_daily (day, calls) VALUES ($1, 1)
ON CONFLICT (day) DO UPDATE SET calls = ai_budget_daily.calls + 1
WHERE ai_budget_daily.calls < $2
RETURNING calls;
```

- Kiểm tra thêm tổng chi phí tháng trong `ai_calls` (< `AI_MONTHLY_USD_LIMIT`).
- Ghi mọi lần gọi vào `ai_calls`: kind, phiên bản prompt, token, chi phí, thời gian, ok, mã lỗi.
  - Không lưu nội dung bài làm vào log lỗi. Cách làm này giống Remna: chỉ lưu loại lỗi.
- Ảnh chưa có trong R2 → `409 PHOTO_MISSING`, không gọi Claude.
- Copy 6 file prompt và các schema (`Schemas.kt`, `LessonSchemas.kt`). Output phải giống hệt JSON hiện tại, để tablet decode bằng data class cũ.
- `extract-lesson`:
  - Worker chạy `grounding.ts` (port của `LessonGrounding`: NFC, chữ thường, bỏ ký tự lạ, tối đa 8 item) và gán `id` cho mỗi item.
  - Worker lưu kết quả vào `lesson_drafts(lesson_id, title, subject, source_text, items)`. Đọc lại bài thì dòng này bị thay thế, nên không có câu trùng.
  - Khi dòng `lessons` PENDING_REVIEW tới qua sync, server lấy câu đề xuất từ `lesson_drafts`.
- Ngân sách: nếu Postgres không trả lời được, Worker vẫn cho gọi Claude và ghi cảnh báo vào Workers Logs. Spend limit trên Console vẫn chặn tiền.
  - Why: nếu Neon hết giờ compute, em vẫn chấm bài được.
- Ngay ngày đầu của P1, sau khi bạn đồng ý (khoảng $0.001): gọi thật 1 lần để chắc Anthropic tải được URL `workers.dev`. Nếu không được, phương án dự phòng là Files API.

### P1.3 — Android: gọi Worker thay cho Claude (agent Android)

```kotlin
// A/core/remote/BackendClient.kt
class BackendClient(
    private val http: OkHttpClient,      // readTimeout 30 s, callTimeout 130 s
    private val baseUrl: HttpUrl,
    private val deviceToken: String,
    private val json: Json,
) {
    suspend fun putPhoto(id: String, jpeg: ByteArray): AppResult<Unit>   // body with a known length
    suspend fun <I, O> ai(path: String, body: I, inSer: KSerializer<I>, outSer: KSerializer<O>): AppResult<AiAnswer<O>>
    suspend fun decide(decision: DecisionDto): AppResult<DecisionAnswer>
    suspend fun push(request: PushRequest): AppResult<PushAnswer>
    suspend fun pull(after: Long): AppResult<PullAnswer>
    suspend fun bootstrap(): AppResult<BootstrapAnswer>
}
```

- `HomeworkAi` giữ nguyên các hàm public, nên ViewModel không đổi.
  - Trước mỗi lần gọi AI, nó upload các ảnh chưa có trong `photo_uploads`, rồi gọi endpoint.
- `ImagePreparer.prepare(file)` trả JPEG bytes thay cho base64. `photoId` = tên file (đã là id của `photos` và `lesson_pages`).
- `AiTestScreen` (debug) gọi `/ai/read` với 1 ảnh, như cũ.
- `ReadingEvalTest` chuyển sang `server/eval/reading-eval.ts`. Chỉ chạy bằng tay, khi bạn đồng ý (tốn token).
- `app/build.gradle.kts`: đọc `server.url` và `server.deviceToken` từ `local.properties`. Bản debug có thể ghi đè bằng `-PserverUrl=http://10.0.2.2:8787 -PdeviceToken=dev-token`.
- Tạo device token: `npm run device:create -- --name "Tab S10 FE"`. Script tạo 32 byte ngẫu nhiên, in token ra 1 lần, và chỉ lưu SHA-256 vào bảng `devices`.
- Bản debug dùng token riêng và Neon branch `dev`. Why: `connectedDebugAndroidTest` gỡ app mỗi lần chạy, nên dữ liệu test không được lẫn vào dữ liệu thật của hai em.
- Bỏ `NotifyWorker` và `LessonNotifyWorker` trong cùng bước, nếu không Telegram sẽ gửi 2 lần.
- Không đồng bộ `ai_call_logs` lên server, vì Worker đã tự ghi `ai_calls`. Nếu đồng bộ thì chi phí bị tính 2 lần.

### P1.4 — Telegram trên Worker

- Bảng `notifications(kind, target_id, sent_at, attempts, last_error)`, unique `(kind, target_id)`, nên mỗi việc chỉ gửi 1 tin.
- Cách gửi:
  - Sync push tạo một `help_requests` OPEN hoặc một `lessons` PENDING_REVIEW → thêm 1 dòng → `ctx.waitUntil(sendPending())`.
  - Gửi lỗi → đặt cờ `tg_pending` trong KV.
  - Cron 15 phút: không có cờ thì dừng ngay. Có cờ thì gửi lại các dòng chưa gửi, tối đa 5 lần, rồi xóa cờ khi hết.
- Text copy từ `TelegramNotifier.kt` (`helpMessage`, `pageHelpMessage`, `lessonReviewMessage`, `unreadLessonMessage`, `shortName`) và thêm link dashboard. Chỉ dùng biệt danh, không có ảnh.
- Trong P1, chưa có sync. Tạm thời tablet gọi `POST /api/device/notify` thay cho 2 NotifyWorker cũ. P2 bỏ endpoint này.

### P2.1 — Outbox trên tablet bằng SQLite trigger (agent Android)

`MIGRATION_3_4` thêm các bảng:

```sql
CREATE TABLE sync_outbox (tableName TEXT NOT NULL, rowId TEXT NOT NULL, op TEXT NOT NULL,
                          seq INTEGER NOT NULL, PRIMARY KEY (tableName, rowId));
CREATE TABLE sync_state (id INTEGER PRIMARY KEY CHECK (id = 1), installId TEXT NOT NULL,
                         applying INTEGER NOT NULL, nextSeq INTEGER NOT NULL, pullCursor INTEGER NOT NULL);
CREATE TABLE photo_uploads (photoId TEXT PRIMARY KEY NOT NULL, uploadedAt INTEGER NOT NULL);
CREATE TABLE app_events (id TEXT PRIMARY KEY NOT NULL, profileId TEXT, kind TEXT NOT NULL,
                         detail TEXT NOT NULL, appVersion TEXT NOT NULL, at INTEGER NOT NULL);
CREATE TABLE sync_notices (id TEXT PRIMARY KEY NOT NULL, text TEXT NOT NULL,
                           at INTEGER NOT NULL, seen INTEGER NOT NULL);
```

Các trigger được tạo từ 1 danh sách trong Kotlin:

```kotlin
// A/core/sync/SyncTables.kt
enum class SyncOps { ALL, INSERT_ONLY, SCHEDULE_ONLY }
data class SyncTable(val name: String, val rank: Int, val ops: SyncOps = SyncOps.ALL, val skipWhen: String? = null)
val SYNC_TABLES = listOf(
    SyncTable("profiles", 0, SyncOps.INSERT_ONLY),            // edits go through decisions
    SyncTable("check_sessions", 1), SyncTable("photos", 2),
    SyncTable("questions", 2), SyncTable("attempts", 3), SyncTable("help_requests", 4),
    SyncTable("lessons", 1, skipWhen = "NEW.status = 'DRAFT'"),
    SyncTable("lesson_pages", 2, SyncOps.INSERT_ONLY),         // enqueued when the lesson leaves DRAFT
    SyncTable("review_items", 2, SyncOps.SCHEDULE_ONLY),       // UPDATE OF box, dueDate, lastResultCorrect
    SyncTable("review_sessions", 1), SyncTable("review_attempts", 3), SyncTable("app_events", 1),
)
fun triggerSql(t: SyncTable): List<String>   // used by MIGRATION_3_4 and by Callback.onCreate
```

```sql
-- example, one of the 3 triggers of "attempts"
CREATE TRIGGER sync_attempts_upd AFTER UPDATE ON attempts
WHEN (SELECT applying FROM sync_state WHERE id = 1) = 0
BEGIN
  UPDATE sync_state SET nextSeq = nextSeq + 1 WHERE id = 1;
  -- DELETE + plain INSERT, never INSERT OR REPLACE: Room writes with "UPDATE OR ABORT", and SQLite
  -- uses the outer statement's conflict rule inside the trigger. A second change would then fail.
  DELETE FROM sync_outbox WHERE tableName = 'attempts' AND rowId = NEW.id;
  INSERT INTO sync_outbox (tableName, rowId, op, seq)
  VALUES ('attempts', NEW.id, 'U', (SELECT nextSeq FROM sync_state WHERE id = 1));
END;
```

- Why trigger: không thể quên một chỗ ghi dữ liệu. Có 20+ chỗ ghi (kể cả CASCADE và `replaceForSession`), và SQLite chạy trigger cho cả các dòng bị CASCADE.
  - Đổi lại: logic nằm trong SQL. Schema JSON của Room không có trigger, nên `MigrationTest` phải tự kiểm tra `sqlite_master`.
- `nextSeq` chỉ tăng, không bao giờ quay lại 0. `installId` là UUID tạo khi migrate hoặc khi cài mới.
- Thêm 1 trigger: khi lesson đổi từ DRAFT sang trạng thái khác, đưa luôn các `lesson_pages` của nó vào outbox.
- Không bao giờ đưa lệnh delete của `lesson_pages` và `review_items` vào outbox.
  - Why: khi CASCADE xóa, dòng lesson cha đã mất trước khi trigger của bảng con chạy, nên không kiểm tra được DRAFT.
- `applying`:
  - `PullApplier` bật và tắt nó trong cùng 1 write transaction, nên dữ liệu pull về không bị đẩy ngược lên.
  - `Callback.onOpen` đặt lại về 0. Why: nếu nó bị kẹt ở 1, mọi sync sẽ dừng mà không báo lỗi.
- Backfill: `MIGRATION_3_4` đưa mọi dòng hiện có (trừ DRAFT) vào outbox, để lịch sử từ ngày 2026-11-11 cũng lên server.
- Quyết định của anh/chị trên tablet **không** đi qua outbox (xem P3.2).
- Sửa lỗi có sẵn: `ParentViewModel` cập nhật câu hỏi **trước** khi `resolve`, mà `resolve` chỉ chạy khi OPEN và trả `Unit`. Gộp cả hai vào 1 transaction, có điều kiện OPEN, trả `Boolean`.

### P2.2 — SyncWorker (agent Android)

```kotlin
// A/core/sync/SyncWorker.kt  (CoroutineWorker, network CONNECTED)
// 1. Upload photos not in photo_uploads.
// 2. In ONE read transaction: read ≤ 100 outbox entries (ordered by table rank, then seq) and load
//    each row with SELECT * (generic, column name → JSON value). A missing row is sent as a delete.
//    Why one transaction: otherwise a change between the two reads is sent with old data but the
//    new seq, and then its outbox entry is deleted (a lost update).
// 3. POST /sync/push { installId, rows: [{ table, id, op, seq, row }] }   (≤ 128 KB)
// 4. DELETE FROM sync_outbox WHERE tableName = ? AND rowId = ? AND seq = ?  (only acked entries;
//    an entry changed during the push keeps its new seq and goes in the next push)
// 5. Pull: GET /sync/pull?after=cursor, apply in one transaction with applying = 1, save cursor.
```

- Khi nào chạy:
  - Khoảng 2 giây sau khi outbox có dòng mới. App theo dõi bảng `sync_outbox` qua Flow của Room, rồi `enqueueUniqueWork("sync", KEEP)` với network CONNECTED.
  - Pull mỗi 15 giây khi app đang mở, và ngay khi mở chế độ anh/chị.
  - Periodic work 15 phút: chỉ push khi outbox còn dòng, rồi pull.
  - Worker có `Mutex`, nên không có 2 lần push chạy cùng lúc.
- Cài lại app: trước khi tạo 2 hồ sơ mẫu, app gọi `GET /api/device/bootstrap`.
  - Server có hồ sơ → app ghi lại hồ sơ, bài READY + item + lịch ôn, câu đang chờ, PIN (với `applying = 1`), và đặt `pullCursor` = con trỏ hiện tại.
  - Server chưa có gì → tạo 2 hồ sơ mẫu như cũ.

### P2.3 — Server: nhận dữ liệu (agent server)

Luật "ai sở hữu cột nào" (ghi trong `CONTRACT.md`):

| Dữ liệu | Ai quyết định | Luật trên server |
|---|---|---|
| Buổi làm bài, ảnh, `questions`, lần thử, buổi ôn, lần ôn, lỗi app | Tablet | Upsert theo id. Delete được (câu hỏi bị thay id khi đọc lại) |
| `help_requests` | Tablet tạo. Quyết định đóng | Row sync không đổi các cột quyết định: `status`, `verdict`, `fixed_answer`, `message_for_kid`, `hints`, `note`, `decision_id`, `decided_by`, `resolved_at` |
| `lessons` | Tablet tạo. Quyết định đổi `status` | Row sync bỏ qua `status` và `reviewed_at` |
| `review_items` | Server tạo (lúc trích bài và lúc duyệt) | Tablet chỉ gửi `box`, `dueDate`, `lastResultCorrect` của item đã có |
| `profiles` | Tablet tạo 1 lần. Quyết định sửa | Row sync chỉ insert. Sửa đi qua `profile.update` |

- Kết quả anh/chị chấm nằm ở `help_requests`, không ghi đè lên `questions`.
  - Why: nếu không, một dòng `questions` cũ từ tablet có thể ghi đè kết quả trên web, và hai bên lệch nhau mãi.
  - Thống kê lấy kết quả cuối cùng = quyết định trong `help_requests` nếu có, nếu không thì lấy `questions`.
- Mỗi dòng trên server có `src_install` và `src_seq`. Server chỉ ghi một dòng khi `install_id` khác, hoặc khi `seq` mới hơn.
  - Why: 2 lần push có thể tới sai thứ tự. Sau khi cài lại app, `seq` bắt đầu lại từ đầu với `installId` mới.

```sql
-- first decision wins (same for help requests)
UPDATE lessons SET status = 'READY', decision_id = $1, decided_by = $2, reviewed_at = $3
WHERE id = $4 AND status = 'PENDING_REVIEW';
-- 1 row  → replace review_items with the decision's items, add a change_feed row
-- 0 rows → decision_id = $1 already: a retry, answer ok. Else: a conflict, answer the winner
```

- Bảng trên server chỉ có FK tới `profiles`. Các tham chiếu khác là cột thường có index.
  - Why: dữ liệu tới theo nhiều batch, và một quyết định có thể thua. Lịch sử của em không bao giờ bị từ chối vì thiếu dòng cha.
- `change_feed(seq bigserial, kind, payload jsonb, created_at)`: mọi quyết định đã được áp dụng. Mỗi lần ghi thì cập nhật khóa `head` trong KV.
- Mỗi lần push là 1 transaction. Insert nhiều dòng trong 1 câu lệnh, để ít query (giới hạn Hyperdrive 100k/ngày).
- Body push tối đa 128 KB và 100 dòng, để parse JSON vẫn dưới 10 ms CPU.
- Client Postgres được tạo cho mỗi request. Why: Workers không cho dùng chung I/O giữa các request.

### P2.4 — Web: lịch sử (agent web)

- Đăng nhập bằng nút Google → `POST /api/web/auth/google` → cookie `hb_session` (HttpOnly, Secure, SameSite=Lax, 30 ngày). DB chỉ lưu SHA-256 của session id.
- Chống CSRF: mọi request ghi dữ liệu phải có header `X-HB: 1` và `Origin` đúng.
- Trang **Tổng quan**: mỗi em 1 thẻ gồm streak, hôm nay đã học chưa, buổi gần nhất, số bài chờ duyệt, số câu cần anh/chị, và lần tablet đồng bộ gần nhất.
- Trang **Em X → Lịch sử**:
  - Danh sách buổi kiểm tra và buổi ôn.
  - Chi tiết buổi: ảnh, chữ app đọc, chữ em xác nhận, các lần thử, gợi ý đã dùng, kết quả.
  - Ảnh đã quá 90 ngày thì hiện "Ảnh đã hết hạn".

### P3.1 — Quyết định từ web (agent web + agent server)

- **Duyệt bài**: ảnh các trang + danh sách câu AI đề xuất. Sửa câu hỏi, đáp án, gợi ý, tiêu chí. Xóa hoặc thêm câu. Rồi Duyệt hoặc Từ chối. Nếu tablet đã quyết định trước, web hiện "Bài này đã được xử lý trên tablet".
- **Cần anh/chị**: ảnh, chữ app đọc, câu trả lời của em, các lần thử, lý do. Có 3 nút giống `ParentViewModel`:
  - Đúng: phép tính sai thì cảnh báo trước, giống `ArithmeticChecker`. Port sang TS và dùng chung test case.
  - Sai + ghi chú.
  - Sửa chữ rồi chấm lại (`help.regrade`): giống `ParentViewModel.onRegrade`, phép tính được chấm bằng `arithmetic.ts` trước. Không chấm được mới gọi task `grade`. Nếu `CANNOT_GRADE` thì câu vẫn mở.
  - Tablet cũng dùng đúng quyết định `help.regrade` này, nên 2 bên chấm lại giống nhau.
- **Cài đặt**: biệt danh, lớp, đổi PIN, danh sách thiết bị (thu hồi, lần thấy gần nhất), chi phí AI và giới hạn.

### P3.2 — Tablet: quyết định gửi ngay + nhận quyết định từ web (agent Android)

Quyết định trên tablet:

```kotlin
// A/feature/parent/ParentViewModel.kt — e.g. approve
when (val answer = backend.decide(LessonApprove(decisionId, lessonId, title, subject, items))) {
    is AppResult.Ok -> lessons.applyDecided(answer.value.lesson)     // items with the server's ids, applying = 1
    is AppResult.Error -> when (answer.error) {
        is AlreadyDecided -> { lessons.applyDecided(answer.error.winner); notice("Bài này đã được xử lý trên web") }
        else -> message("Chưa gửi được, kiểm tra mạng rồi thử lại")   // nothing changes on the tablet
    }
}
```

- Mọi quyết định trên tablet (duyệt, từ chối, Đúng, Sai, chấm lại, sửa hồ sơ) đều làm như trên.
- Tablet chỉ đổi dữ liệu sau khi server trả lời. Nên không có quyết định nào bị mất hay bị ghi đè.
- "Sửa chữ rồi chấm lại" và "Đọc lại bài" gọi Worker như cũ.

Nhận quyết định từ web:

```kotlin
// A/core/sync/PullApplier.kt — runs inside one Room transaction with applying = 1
when (change) {
    is LessonDecided -> lessons.applyDecided(change.lesson)   // status + items with the server's ids
    is HelpResolved -> help.applyResolution(change)           // question fields + RESOLVED, one transaction
    is ProfileUpdated -> profiles.update(change)
    is PinSet -> pendingPin = change                          // applied after the commit, see below
}
```

- `PinStore.setHash(salt, hash, iterations)` mới:
  - Ghi cả 3 giá trị cùng lúc, và xóa `pin_failed_tries` + `pin_locked_until_ms`.
  - Chạy sau khi transaction commit, mỗi `decisionId` chỉ 1 lần.
  - Khi tablet pull với `after` lớn hơn seq của dòng PIN, server xóa salt + hash khỏi `change_feed`. Why: PIN chỉ có 4–6 số, nên hash dễ bị dò ngược.
- Chế độ anh/chị hiện các `sync_notices` chưa xem.

### P3.3 — Thống kê và streak (agent server + agent web)

```sql
-- correct rate by subject and week (check homework); week starts Monday, Vietnam time
SELECT date_trunc('week', s.started_at AT TIME ZONE 'Asia/Ho_Chi_Minh') AS week,
       CASE q.type WHEN 'READING' THEN 'TIENG_VIET' WHEN 'OTHER' THEN 'KHAC' ELSE 'TOAN' END AS subject,
       count(*) FILTER (WHERE q.outcome = 'FIRST_TRY')                      AS first_try,
       count(*) FILTER (WHERE q.outcome IN ('AFTER_HINT', 'AFTER_GUIDANCE')) AS after_help,
       count(*) FILTER (WHERE q.outcome = 'BY_PARENT' OR q.status = 'NEEDS_HELP') AS needs_parent
FROM questions q JOIN check_sessions s ON s.id = q.session_id
WHERE s.profile_id = $1 AND s.completed_at IS NOT NULL
GROUP BY 1, 2 ORDER BY 1;
```

- Kết quả cuối của một câu = quyết định trong `help_requests` (nếu có), nếu không thì `questions.outcome`. Câu SQL thật join thêm `help_requests`.
- Buổi ôn dùng môn của bài học (`lessons.subject`).
- **Dạng bài hay sai**: tỷ lệ sai theo `QuestionType` (kiểm tra bài) và theo bài học (ôn bài). Thêm 5 câu sai nhiều lần nhất.
- **Độ tin cậy của app**: tỷ lệ `readFixedByKid`, số câu `CANNOT_GRADE`, số lỗi AI (`ai_calls.ok = false`), số crash (`app_events`).
- **Chi phí và thời gian học**: tổng `ai_calls.cost` theo ngày và tháng. Số phút học mỗi ngày = `completedAt − startedAt`, mỗi buổi tính tối đa 60 phút.
- **Streak**: `S/worker/stats/streak.ts`, port của `StreakCalculator`. Test của TS và Kotlin cùng đọc `server/test/fixtures/streak-cases.json`.
- Trước khi viết biểu đồ, đọc skill `dataviz`.

## Tests

- `server`, chạy bằng Vitest:
  - `photos.test.ts` → URL ký đúng thì tải được. Sai chữ ký, hết hạn, hoặc id khác → 403.
  - `ai.test.ts` (fake Anthropic):
    - Request dùng image block loại `url`, model `claude-haiku-5-5`, effort `low`, schema JSON tĩnh.
    - `refusal` → `AI_REFUSED`. `max_tokens` → `AI_TRUNCATED`. 429 → `AI_RATE_LIMITED`.
    - Ảnh chưa upload → `409 PHOTO_MISSING`, không gọi Claude.
    - Mỗi lần gọi có 1 dòng `ai_calls`.
    - Cùng `taskId` 2 lần → Claude chỉ được gọi 1 lần. Đang chạy → `409 TASK_RUNNING`.
    - Upstream chậm (fake chờ 50 giây) → body có dấu cách mỗi 20 giây, rồi JSON đúng.
  - `grounding.test.ts` → chạy file test case dùng chung với `LessonGroundingTest` (Kotlin). Mỗi item có id. Đọc lại bài thay toàn bộ `lesson_drafts`.
  - `budget.test.ts` (PGlite) → 2 request cùng lúc không lấy được lần gọi cuối cùng. Vượt giới hạn tháng → `BUDGET_EXCEEDED`. DB lỗi → vẫn cho gọi.
  - `auth.test.ts` → dùng JWK tạo trong test để ký token Google giả:
    - Sai `aud`, sai `iss`, email khác, hoặc `email_verified = false` → 401.
    - Thiếu header CSRF hoặc `Origin` lạ → 403.
    - Token thiết bị đã thu hồi → 401.
  - `photos.test.ts` → thiếu `Content-Length`, quá 8 MB, hoặc không phải `image/jpeg` → 400.
  - `sync-push.test.ts` (PGlite):
    - Gửi lại cùng 1 batch → kết quả giống lần đầu.
    - Batch cũ tới sau batch mới (seq nhỏ hơn) → không ghi đè. `installId` mới → được ghi.
    - Câu hỏi bị thay id → dòng cũ bị xóa.
    - Row sync không đổi cột quyết định của `help_requests`, `lessons.status`, và không sửa `profiles` đã có.
    - `review_items` chỉ nhận 3 cột lịch ôn.
    - Lesson PENDING_REVIEW tới → lấy câu đề xuất từ `lesson_drafts`, thêm 1 dòng `notifications`.
  - `decisions.test.ts`:
    - Web duyệt rồi tablet duyệt → tablet nhận `409 ALREADY_DECIDED` kèm bản đã thắng.
    - Gửi lại cùng `decisionId` → ok, không làm gì thêm.
    - Mỗi quyết định có 1 dòng `change_feed`, và khóa `head` trong KV được cập nhật.
    - `help.regrade` trả `CANNOT_GRADE` → câu vẫn OPEN.
    - Dòng PIN mất salt + hash sau khi tablet pull qua nó.
  - `pull.test.ts` → `head` trong KV không đổi → không có query Postgres nào.
  - `bootstrap.test.ts` → trả đúng hồ sơ, bài READY + item + lịch ôn, câu OPEN, con trỏ.
  - `telegram.test.ts` → mỗi việc chỉ 1 tin. Gửi lỗi → có cờ KV, cron gửi lại. Không có cờ → cron không query Postgres. Text không có tên thật.
  - `streak.test.ts`, `arithmetic.test.ts` → chạy các file fixture dùng chung.
  - `stats.test.ts` → số liệu đúng với một bộ dữ liệu nhỏ có cả buổi lúc 23:30 và 00:30 giờ VN, và có câu được anh/chị chấm lại.
- Android:
  - `MigrationTest.migrate3To4`:
    - Bảng mới có đủ. Mỗi bảng sync có đủ trigger trong `sqlite_master`. Dòng cũ còn nguyên.
    - Backfill: mọi dòng cũ (trừ DRAFT) có trong outbox.
  - `SyncTriggersTest` (androidTest):
    - Insert, update, delete đều tạo dòng outbox.
    - **Update cùng 1 câu hỏi 2 lần qua DAO** → không lỗi, chỉ còn 1 dòng outbox với seq mới.
    - `applying = 1` thì không tạo dòng. Mở lại DB → `applying` về 0.
    - DRAFT bị bỏ qua. DRAFT → PENDING_REVIEW thì các page vào outbox.
    - `review_items` chỉ vào outbox khi đổi `box`, `dueDate` hoặc `lastResultCorrect`.
    - CASCADE của câu hỏi tạo dòng delete cho lần thử. Không có dòng delete nào cho `lesson_pages` và `review_items`.
    - Cài mới (`onCreate`) cũng có trigger.
  - `SyncWorkerTest` (MockWebServer):
    - Chỉ xóa entry đã được ack.
    - Entry đổi trong lúc push thì còn lại.
    - Ảnh được upload trước.
    - Batch ≤ 100 dòng.
  - `PullApplierTest` → mỗi loại change áp đúng. Không tạo dòng outbox. Cursor được lưu. PIN được ghi sau commit, chỉ 1 lần.
  - `BootstrapTest` → server có hồ sơ → không tạo hồ sơ mẫu. Server rỗng → tạo như cũ.
  - `BackendClientTest` (MockWebServer):
    - Body có khoảng trắng ở đầu vẫn decode được.
    - Mỗi mã lỗi ra đúng `AppError`.
    - Header `Authorization` đúng. Ảnh gửi có `Content-Length`.
  - `HomeworkAiTest` → upload ảnh thiếu rồi mới gọi AI. Thử lại dùng cùng `taskId`. `usage` được ghi vào `ai_call_logs`.
  - `ParentViewModelTest`:
    - Quyết định được gửi trước, tablet chỉ đổi dữ liệu sau khi server trả lời.
    - Lỗi mạng → không có gì thay đổi, hiện "Chưa gửi được".
    - `ALREADY_DECIDED` → áp dụng bản đã thắng và hiện thông báo.
  - `StreakCalculatorTest`, `LessonGroundingTest` → đọc thêm các file test case dùng chung.

## Verification

1. Server: `cd server && npm run verify` (`tsc --noEmit` + `vitest run` + `vite build`).
2. Android: `./gradlew testDebugUnitTest lintDebug spotlessCheck`, rồi `connectedDebugAndroidTest` cho `core.data` và `core.sync` trên emulator.
3. Chạy local cả hệ thống, không tốn token:
   - `python3 tools/mock_claude_server.py --port 8788`.
   - `cd server && npm run dev`: Vite + Worker trên `:8787`, `ANTHROPIC_BASE_URL=http://127.0.0.1:8788`, R2 local, Neon branch `dev`.
   - Bản debug trên emulator Galaxy Tab: `-PserverUrl=http://10.0.2.2:8787 -PdeviceToken=dev-token`.
4. P1: kiểm tra bài trên emulator. Trong log của mock có image block loại `url`, và có dòng `ai_calls`. Gửi "gọi anh/chị" → có 1 dòng `notifications` (local, không gửi Telegram thật).
5. P2:
   - Làm 1 buổi trên emulator → trong vài giây, web local (`http://localhost:5173`, mở bằng Chrome) hiện buổi đó, có ảnh.
   - Tắt Wi-Fi của emulator ở giữa buổi, làm tiếp, bật lại → dữ liệu lên đủ.
   - Gỡ app debug, cài lại → không có hồ sơ thứ 3, thứ 4 trên web. Bài đã duyệt và lịch ôn vẫn còn.
6. P3:
   - Thêm bài trên emulator, duyệt trên web → trong khoảng 15 giây, tablet có "Ôn bài".
   - Duyệt trên web, rồi duyệt cùng bài đó trên tablet → tablet thấy "đã xử lý trên web".
   - Tắt Wi-Fi rồi bấm Duyệt trên tablet → "Chưa gửi được", bài không đổi.
   - Đổi PIN trên web → PIN mới mở được chế độ anh/chị.
   - Bấm 3 nút xử lý câu khó trên web → tablet thấy kết quả.
7. Cuối mỗi phase: skill `verify-change-android` (worker Sonnet) + screenshot trang web. Chờ bạn nói "done".
8. Deploy (khi bạn đồng ý): `npm run db:migrate` (Neon main) → `npm run deploy` → build release với token thật → cài lên tablet.
9. Test thật trên tablet (tốn token, hỏi bạn trước, khoảng $0.01):
   - Kiểm tra 1 trang bài và trích 1 bài học 4 trang. Ghi lại `durationMs` để biết có gần 100 giây không.
   - Xem Workers Logs: CPU time của mỗi loại request.
   - Đăng nhập Google trên điện thoại.
   - Duyệt 1 bài từ điện thoại.
10. Sau khi tablet chạy bản mới: xóa API key Claude cũ trên Console, đổi token Telegram cũ qua BotFather.
11. Sau 1 tuần dùng thật: xem trang Usage của Neon (CU-giờ) và Cloudflare (request, CPU, Hyperdrive, KV).

## Risks

- **Giới hạn 10 ms CPU.** Đây là rủi ro lớn nhất của gói free.
  - Thiết kế đã tránh các việc nặng:
    - Không đụng vào bytes ảnh.
    - Push tối đa 100 dòng / 128 KB.
    - Schema là file JSON tĩnh.
    - Pull đọc KV trước Postgres.
  - `jose` kiểm tra chữ ký RSA bằng WebCrypto, chỉ khi đăng nhập. JWKS được cache trong isolate.
  - PBKDF2 của PIN chạy trong trình duyệt, không chạy trên Worker.
  - Đo bằng Workers Logs (cột CPU time) ở P1 và P2. Nếu có lỗi 1102: chuyển sang Workers Paid $5/tháng (30 s CPU). Phần code không phải đổi.
- **Claude tải ảnh bằng URL.** Nếu Anthropic không tải được URL `workers.dev`, hoặc tải chậm: phương án dự phòng là Files API. Kiểm tra ngay ngày đầu của P1 (khoảng $0.001, hỏi bạn trước).
- **Kết nối chờ lâu.**
  - Đoạn tablet → Worker có dấu cách mỗi 20 giây để giữ kết nối.
  - Đoạn Worker → Anthropic là non-streaming. Nếu trích bài hay quá 90 giây: chuyển việc đó sang streaming và đo CPU.
  - Nếu tablet mất kết nối giữa chừng, Claude vẫn tính tiền lần đó. `taskId` giúp lần thử lại lấy kết quả đã lưu, nếu Worker kịp lưu.
- **Neon free có 100 CU-giờ/tháng.** Hết thì project dừng.
  - Cách giảm: pull đọc KV trước, cron chỉ đọc cờ KV, periodic work chỉ push khi có dữ liệu. Neon chỉ thức khi em đang học hoặc khi bạn mở web.
  - Khi DB lỗi, Worker vẫn cho gọi AI, nên em vẫn chấm bài được.
  - Xem trang Usage sau 1 tuần.
- **Neon tự ngủ.** Request đầu sau khi ngủ chậm thêm khoảng 1 giây. Chấp nhận được.
- **Giới hạn free khác:** Hyperdrive 100k query/ngày, KV 100k lần đọc và 1k lần ghi mỗi ngày. Pull mỗi 15 giây trong 3 giờ là khoảng 720 lần đọc KV. Còn xa giới hạn.
- **Device token nằm trong APK** (bạn chọn).
  - Ai có APK thì gọi được các việc AI, nhưng bị giới hạn 300 lần/ngày và $5/tháng.
  - Thu hồi trên web, rồi build lại với token mới.
- **Mất mạng thì không quyết định được trên tablet.** Bạn nói khi học tablet luôn có mạng. App báo "Chưa gửi được" và không đổi gì.
- **Môn học của buổi kiểm tra bài là đoán** từ `QuestionType` (READING → Tiếng Việt, OTHER → Khác, còn lại → Toán), vì buổi kiểm tra không lưu môn.
- **Streak trên tablet tính từ dữ liệu local.** Sau khi cài lại app, streak trên tablet về 0. Streak trên web vẫn đúng.
- **R2 có thể đòi thêm phương thức thanh toán** khi bật, dù dùng trong mức free. Kiểm tra ở P1.0.
- **Ba logic có 2 bản (Kotlin + TS):** streak, `ArithmeticChecker`, `LessonGrounding`. Chúng có thể khác nhau. File test case dùng chung giữ chúng giống nhau.
- **Cập nhật tài liệu:** `CLAUDE.md` của homework-buddy đang ghi "ảnh chỉ nằm trên tablet" và "chỉ ClaudeClient gọi Claude". Sửa trong P1.
- **Dữ liệu trẻ em lên cloud.**
  - Ảnh tự xóa sau 90 ngày. Không có tên thật, chỉ biệt danh.
  - Neon và R2 ở gần VN (Singapore / tự động).
  - Web chỉ có 1 email được vào.

