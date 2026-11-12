# homework-buddy

Android tablet app (Kotlin + Jetpack Compose) for two children in grade 2 and grade 4.
They photograph their homework, Claude Haiku 5.5 reads and grades it, and they fix mistakes.
Family use only, on one shared Samsung Galaxy Tab S10 FE.

- Plan: `~/.claude/plans/gleaming-dancing-planet.md` (milestones M0–M4).
- Decisions and test results: `~/MyApps/homework-checker-test/DECISIONS.md`.

## Rules

- Do not invent product behavior. If the plan does not say it, ask.
- Errors are values: repositories and clients return `AppResult<T>` (`core/common/AppResult.kt`).
  Never throw across layers.
- Add or update tests for every changed behavior.
- Secrets live only in `local.properties` (not in git): `claude.apiKey`, `telegram.botToken`,
  `telegram.chatId`. Never print them, log them, or put them in code.
- The Claude key ships inside the APK on purpose (no backend). Keep the Claude account balance
  small and set a spend limit.
- Children's data: photos stay on the tablet. Telegram messages contain no photos and no real names.
- Every AI request goes through `ClaudeClient` and is logged by `AiCallLogger`.
- Model: only Claude Haiku 5.5 (`claude-haiku-5-5`). The user decided this. Do not add another model,
  a model setting, or a fallback to another model (not even Sonnet for hard photos).
- No free chat with the AI. The app only shows fields from structured outputs.
- Dates and "today" use `Asia/Ho_Chi_Minh` through `AppClock`. Never use the device zone directly.
- Versions: only use versions in `gradle/libs.versions.toml`. Do not bump versions in a drive-by.
- OkHttp stays on 4.12.0, the version anthropic-java is built with.

## Done check

```bash
./gradlew assembleDebug testDebugUnitTest spotlessCheck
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
- Test without a real Claude key (debug only), with the mock server:

  ```bash
  python3 -I tools/mock_claude_server.py 8787          # in another terminal
  ./gradlew installDebug -PclaudeBaseUrl=http://10.0.2.2:8787 -PclaudeApiKey=dummy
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
