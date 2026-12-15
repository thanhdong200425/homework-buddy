# Homework Buddy

Tablet app for two children (grade 2 and grade 4). They photograph their homework,
Claude Haiku 5.5 reads and grades it, and they fix their mistakes. When the app cannot
help, it shows a popup on the tablet and sends a Telegram message to the older sibling.

## Setup

1. Android Studio with the Android SDK (compileSdk 37).
2. Copy your secrets into `local.properties` (this file is not in git):

   ```properties
   claude.apiKey=sk-ant-...
   telegram.botToken=123456:ABC...
   telegram.chatId=123456789
   ```

   - Use a personal Claude API key with a small balance and a spend limit.
     The key is inside the APK, so never share the APK.
   - Empty values still build. The app then shows "missing config" instead of calling the service.

### Telegram bot (one time)

1. In Telegram, open `@BotFather`, send `/newbot`, and follow the steps. Copy the bot token.
2. Open your new bot and send `/start`.
3. Open `https://api.telegram.org/bot<token>/getUpdates` in a browser.
   Find `"chat":{"id":...}` and copy the number. This is `telegram.chatId`.
4. Put both values in `local.properties`.

The bot only sends text: no photos and no real names.

## Run

```bash
./gradlew assembleDebug testDebugUnitTest spotlessCheck   # done check
emulator -avd Galaxy_Tab_S10_FE                            # tablet emulator
./gradlew installDebug
```

On the emulator, use the debug button "Chọn ảnh từ thư viện" to pick test photos:

```bash
adb push photo.jpg /sdcard/Pictures/
```

## Docs

- Plan: `~/.claude/plans/gleaming-dancing-planet.md`
- Decisions and reading test results: `~/MyApps/active/homework-checker-test/DECISIONS.md`
- Rules for AI agents and contributors: `CLAUDE.md`
