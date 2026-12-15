# homework-buddy

Android tablet app (Kotlin + Jetpack Compose) for two children in grade 2 and grade 4.
They photograph their homework, Claude Haiku 5.5 reads and grades it, and they fix mistakes.
Family use only, on one shared Samsung Galaxy Tab S10 FE.
v2 adds `server/`: one Cloudflare Worker (free plan) with the API and a web dashboard for the
older sibling, Neon Postgres (Hyperdrive) and R2 for photos.

- Plans: `docs/plans/plan-v1.md` (M0–M4, done), `docs/plans/plan-v2-remote.md` (v2),
  `docs/plans/plan-rewards.md` (streak rewards, `server/CONTRACT.md` §15),
  similar questions + "Nhờ anh/chị giải thích" (`server/CONTRACT.md` §16).
- v2 rules for the API, sync and decisions: `server/CONTRACT.md` (it wins over the plan).
- Decisions and test results: `~/MyApps/active/homework-checker-test/DECISIONS.md`.

## Rules

- Family use only for now. If the user talks about sharing the app, giving it to another family, or
  selling it, first remind them of `docs/before-sharing.md` (rotate the old keys, real signing key,
  per-user sign-in, children's data rules).
- Do not invent product behavior. If the plan does not say it, ask.
- Errors are values: repositories and clients return `AppResult<T>` (`core/common/AppResult.kt`).
  Never throw across layers.
- Add or update tests for every changed behavior.
- Secrets: the app's `local.properties` (not in git) has `server.url` and `server.deviceToken`.
  The Claude key, Telegram token, Google client id and HMAC secret live only in Worker secrets
  (`wrangler secret put`) and in `server/.dev.vars` for local dev (not in git). Never print them,
  log them, or put them in code.
- The app never calls Claude or Telegram. Every AI request goes to the Worker
  (`server/src/worker/ai/`), which calls Claude and logs it in `ai_calls`. The tablet logs the
  returned usage in `ai_call_logs` through `HomeworkAi`. The only HTTP path is `core/remote/Backend`.
- Children's data: photos go to R2 and are deleted after 90 days. Telegram messages (sent by the
  Worker) contain no photos and no real names. Logs hold only ids, codes and numbers.
- Model: only Claude Haiku 5.5 (`claude-haiku-5-5`). The user decided this. Do not add another model,
  a model setting, or a fallback to another model (not even Sonnet for hard photos).
  - Grok Bot (`docs/decisions/grok-bot.md`) is an outside reviewer. It signs in to the web dashboard
    like a person. The app and the Worker never call Grok; the Worker only calls its routine webhook.
- No free chat with the AI. The app only shows fields from structured outputs.
- Dates and "today" use `Asia/Ho_Chi_Minh` through `AppClock`. Never use the device zone directly.
- Versions: only use versions in `gradle/libs.versions.toml`. Do not bump versions in a drive-by.
- OkHttp stays on 4.12.0 (the app's only HTTP client). A bump is its own change.
- Sync: SQLite triggers fill `sync_outbox` (see `core/sync/SyncTables.kt`). A new Room table that the
  server needs must get triggers and a server mirror table (contract change).

## Done check

```bash
./gradlew assembleDebug testDebugUnitTest spotlessCheck
cd server && npm run verify      # when server/ changed: typecheck + vitest + build
```

Then run the app on the `Galaxy_Tab_S10_FE` emulator, and on the real tablet at the end of a milestone.

## Commands

- Application ID: `com.dong.homeworkbuddy` (debug: `com.dong.homeworkbuddy.debug`).
- Unit tests: `./gradlew testDebugUnitTest`
- Instrumented tests (Room, on a device): `./gradlew connectedDebugAndroidTest`
  - It uninstalls the app at the end. Install again before you test by hand.
- Lint: `./gradlew lintDebug`
- Spotless check: `./gradlew spotlessCheck` (fix with `spotlessApply`)
- Install on a device: `./gradlew installDebug`
- Test without spending money (debug only): fake Claude + local Worker.

  ```bash
  python3 -I tools/mock_claude_server.py 8788          # fake Claude, in another terminal
  cd server && npm run dev                              # Worker + web on :8787 (needs server/.dev.vars, see server/README.md)
  ./gradlew installDebug -PserverUrl=http://10.0.2.2:8787 -PdeviceToken=<dev token>
  adb shell pm grant com.dong.homeworkbuddy.debug android.permission.ACCESS_LOCAL_NETWORK
  adb shell pm grant com.dong.homeworkbuddy.debug android.permission.CAMERA
  ```

  Android 17 blocks private addresses (10.0.2.2) without `ACCESS_LOCAL_NETWORK`: the connection just hangs.

## Style

- Single `:app` module. Packages: `core/*` and `feature/<name>`.
- One flat `UiState` per screen as `StateFlow`, one-shot events as a `Channel` turned into a `Flow`,
  collected with `collectAsStateWithLifecycle`.
- Tests: JUnit4, kotlinx-coroutines-test, Turbine, MockWebServer.
- Commits: Conventional Commits with a scope, for example `feat(check): …`.
- Code comments and docs in simple English (B1–B2).

## Finish rules

- Target branch: main
- Finish by: merge on this Mac (no PR)
- Push: no, the user pushes
- After merge: remove the worktree and delete the branch
