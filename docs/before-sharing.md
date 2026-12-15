# Before sharing or selling the app

Status on 2026-11-12: **family use only**. One tablet, one parent account, one Telegram chat.
Some shortcuts below are OK only for that. Do every "Must" item before anyone outside the
family gets the APK, the web link, or a paid plan.

## Must

1. **Rotate the old secrets.**
   - The Claude API key and the Telegram bot token were built into the v1 APK (2026-11-11).
     v2 does not contain them, but the Worker still uses the same values.
   - Claude Console → new key → `npx wrangler secret put ANTHROPIC_API_KEY` → delete the old key.
   - @BotFather → `/token` → `npx wrangler secret put TELEGRAM_BOT_TOKEN`.
   - Remove `claude.apiKey` and `telegram.botToken` from `local.properties` (v2 does not read them).
2. **Real release signing key.**
   - The release build is signed with this Mac's debug keystore (`app/build.gradle.kts`,
     `signingConfig = signingConfigs.getByName("debug")`).
   - Make a real upload key before the first public build, and keep a backup.
   - A new key cannot update an app that was signed with the old key. The family tablet would need
     an uninstall: the tablet loses its local data. The server keeps the history, and bootstrap brings
     back profiles, approved lessons and the review schedule. Plan this switch.
3. **Per-user sign-in for the tablet.**
   - Today one device token is built into the APK (`local.properties` → BuildConfig). Anyone with the
     APK can call the AI routes until the daily/monthly budget stops them.
   - Needed: a sign-in or pairing step per family, and tokens per device made by the server.
4. **More than one family.**
   - The web allows one Google email (`ALLOWED_EMAIL`), and Telegram has one chat id.
   - The tables have no family/tenant id. Every query would need one.
5. **Children's data and the law.**
   - Privacy policy, parental consent, data export and deletion.
   - Anthropic's usage policy for products used by minors: AI disclosure (done in the app), safety
     prompt (done), monitoring (ai_calls), and a public page about compliance (not done).
   - Use nicknames, not real names (Telegram messages and the web show the nickname).
   - Photos are kept 90 days in R2 (lifecycle rule `photos-90d`). Say this in the policy.
   - Grok Bot (`docs/decisions/grok-bot.md`) reads lesson photos and text on the web dashboard.
     That sends children's homework pages to xAI, which may use third-party models. xAI's consumer
     terms say Grok is not for children under 13. Turn the bot off, or get consent and say it in the
     policy, before sharing.
6. **Google sign-in app.** It is in "Testing". Publishing needs a homepage, a privacy policy and terms,
   and maybe Google verification.
7. **Free plan limits.** Workers 10 ms CPU per request, Neon 100 CU-hours per month, KV 1000 writes per
   day, Hyperdrive 100k queries per day. Move to paid plans before real users.

## Nice to have

- Telegram per parent (or push notifications) instead of one bot chat.
- A version code that goes up with each release (today it stays 1, and `adb install -r` is used).
