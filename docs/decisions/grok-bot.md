# Grok Bot reviews lessons (2026-12-15)

Todoist: "Tích hợp grok bot vào duyệt đề cho em và duyệt đề ôn hôm nay hoặc tạo câu tương tự".
Rules for the API: `server/CONTRACT.md` §21. Instructions for the bot: `docs/grok-bot/SKILL.md`.

## What Grok Bot is

- Grok Bot (grok.com/product/bot, docs.grok.com) is an xAI "AI teammate" agent with its own cloud
  computer (browser, files, terminal). It is not an API that the Worker calls.
- Routines run on a schedule or on triggers. One trigger is "Webhook": another service calls the
  routine's URL.
- You cannot pick the model. Grok may send work to third-party models on its sub-processor list.
- The owner's Cursor Pro plan ($20) gives access. No extra cost for this feature.
- xAI consumer terms: Grok is not for children under 13. The user of Grok is the owner, not the child.

## Decisions (grilling 2026-12-15)

| Question | Decision |
|---|---|
| How the bot works | It uses a browser like a person, on the normal web dashboard |
| Sign-in | Its own email + password (not Google). PBKDF2 hash in secret `BOT_PASSWORD_HASH`, email in `BOT_EMAIL`. 5 wrong tries → locked 15 min |
| Who types the password into Grok | The owner. Claude never types passwords |
| Rights | Only the lesson pages, photos, approve, reject, flag, variant decide, variant flag. Every other API → 403 |
| What it reviews | New lessons (`PENDING_REVIEW`) and similar questions (variants `PENDING`). Game wrong answers come with feature 3 |
| What it sees | Lesson text + page photos |
| Edits | Lessons: may edit, then approve. The server refuses more than 1/3 changed items (`TOO_MANY_EDITS`). Variants: approve, reject, flag only |
| Record | `decided_by = "web-bot"` (shown as "Grok Bot") + table `bot_actions` with before/after of each changed item |
| When the owner must look | "Cần anh/chị xem" with a category: offensive, absurd (example: "bé 15 tuổi có con 1 tuổi"), unethical, illegal, unsure, too many edits |
| Telegram for a flag | Category + subject + lesson title + link. Never the question text or the bot's note |
| Other Telegram messages when the bot is on | No "new lesson" and no "new similar questions" messages. "Photo not read" messages stay. One message per lesson that waits more than 24 h (the bot did not run) |
| Wake-up | The Worker calls the routine webhook (`GROK_ROUTINE_WEBHOOK_URL`) at most once per 10 min. A skipped or failed call is sent again by the 15-min cron. The routine also has its own daily schedule |
| Where the owner sees bot work | Lesson list badges "Bot duyệt" / "Bot sửa" / "Chờ anh/chị"; lesson page shows the flag and the before/after |
| Bot sign-in place | Link "Đăng nhập bằng email" under the Google button on `/login` |
| Bot off | The bot is on only when `BOT_EMAIL` and `BOT_PASSWORD_HASH` are set. Without them the web works as before |
| Model rule | The app and the Worker still call only Claude Haiku 5.5. Grok Bot is an outside reviewer, like a person |

## Free plan CPU limit (found 2026-12-15, first real run)

- Production logs: web lesson pages and variant decisions use 12–30 ms CPU per request. The Workers
  free plan allows 10 ms, with a short burst allowance.
- The bot's first run (46 decisions, fast clicks) used up the allowance. Then every page answered
  503 (Cloudflare 1102 `exceededCpu`) for a few minutes, for the owner too.
- Owner's choice: slow the bot down, no paid plan. `SKILL.md` "Work slowly": 10 s between actions,
  at most 20 decisions per run, wait 5 min after a 503.
- If 503s still happen: Workers Paid ($5/month) removes the limit with no code change
  (`server/README.md` → "Free plan limits").

## Owner setup (after deploy)

1. Make an email address for the bot and a password of at least 10 characters.
2. In `server/`:

   ```bash
   npm run --silent bot:hash | npx wrangler secret put BOT_PASSWORD_HASH
   ```

   ```bash
   npx wrangler secret put BOT_EMAIL
   ```

3. In Grok Bot: a new routine with the trigger "Webhook" and a daily schedule (for example 19:00).
   Copy its webhook URL.
4. `npx wrangler secret put GROK_ROUTINE_WEBHOOK_URL` (and `GROK_ROUTINE_WEBHOOK_TOKEN` if Grok gives
   a separate secret).
5. Give the routine the text of `docs/grok-bot/SKILL.md`. Type the email and password yourself.

To stop the bot: delete `BOT_EMAIL` or `BOT_PASSWORD_HASH` (`npx wrangler secret delete ...`).
To lock it out at once, also delete its sessions:
`DELETE FROM web_sessions WHERE role = 'bot';`
