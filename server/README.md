# homework-buddy server

One Cloudflare Worker (free plan) with two parts:

- the API for the tablet (`/api/device/*`) and for the web dashboard (`/api/web/*`), built with Hono;
- the web dashboard (React + Vite), served as static assets.

Data: Neon Postgres through Hyperdrive. Photos: R2 (deleted after 90 days). Rules: `CONTRACT.md`.

## Commands

```bash
npm install
npm run dev          # Worker + web on http://localhost:8787 (emulator: http://10.0.2.2:8787)
npm run verify       # typecheck + tests + build
npm run db:generate  # new migration after a schema change (src/worker/db/schema.ts)
DATABASE_URL=... npm run db:migrate   # apply migrations to a Neon branch (direct URL, not Hyperdrive)
DATABASE_URL=... npm run device:create -- --name "Tab S10 FE"   # prints a new device token once
npm run deploy       # build + wrangler deploy (only with the owner's OK)
```

Local dev without spending money:

```bash
python3 -I ../tools/mock_claude_server.py 8788   # fake Claude
cp dev.vars.example .dev.vars                     # then fill the empty values
npm run dev
```

## One-time setup (checked against the official docs on 2026-11-12)

The owner does the account steps (A). Claude Code can run the B steps after the owner's OK.
Never paste a secret into chat, git or a file inside this repo.

A1. **Cloudflare login**: `npx wrangler login`, then `npx wrangler whoami`. Check your email is verified (My Profile).
A2. **R2**: dashboard → Storage & databases → R2 → Overview → finish the "R2 subscription" checkout
    (free tier: 10 GB, may ask for a card).
A3. **Neon** (console.neon.tech, Free): New Project `homework-buddy`, region AWS Asia Pacific (Singapore),
    Postgres 17. Services: only Postgres (Neon Auth, Data API, storage off). The default branch is `production`.
    Connect → **turn Connection pooling OFF** → copy the direct string (`?sslmode=require`).
    Save it in `~/.config/homework-buddy/neon-main.url` (`chmod 600`). Local dev uses Docker, not Neon.
A4. **Google Auth Platform** (console.developers.google.com/auth/overview), new project → Get started:
    audience External, keep **Testing**. Data Access: add nothing. Clients → Create client → Web application →
    Authorized JavaScript origins: `http://localhost:8787` and later `https://homework-buddy.<subdomain>.workers.dev`.
    No redirect URI. Copy the client id (we do not use the client secret).
A5. **Claude Console** (platform.claude.com): create workspace `homework-buddy`, set its spend limit (a bit
    above `AI_MONTHLY_USD_LIMIT`, for example $8), create a **new** key in that workspace (expiry: Never).
A6. **Telegram**: @BotFather → `/token` → choose the bot → new token. The chat id stays the same.
A7. **Secrets** (in your own terminal, the prompt hides the value): `npx wrangler secret put <NAME>` for
    `ANTHROPIC_API_KEY`, `TELEGRAM_BOT_TOKEN`, `TELEGRAM_CHAT_ID`, `GOOGLE_CLIENT_ID`, `ALLOWED_EMAIL`,
    `IMAGE_URL_SECRET` (any long random string). Each put makes a new version of the Worker.

B1. KV: `npx wrangler kv namespace create hb-kv --binding HB_KV` (writes the id into `wrangler.jsonc`).
B2. R2: `npx wrangler r2 bucket create hb-photos --location apac`, then
    `npx wrangler r2 bucket lifecycle add hb-photos photos-90d photos/ --expire-days 90`.
B3. Hyperdrive, cache off:
    `npx wrangler hyperdrive create hb-db --connection-string="$(cat ~/.config/homework-buddy/neon-main.url)" --caching-disabled --binding HYPERDRIVE`.
    If it fails on `channel_binding=require`, remove that parameter from the string.
B4. Migrations: `DATABASE_URL="$(cat ~/.config/homework-buddy/neon-main.url)" npm run db:migrate`.
B5. `wrangler.jsonc` → `vars.PUBLIC_ORIGIN` = the workers.dev URL. Then `npx wrangler deploy --dry-run`, then
    `npm run deploy`. The first deploy may ask to register a workers.dev subdomain.
B6. Device token for the tablet: `DATABASE_URL="$(cat ~/.config/homework-buddy/neon-main.url)" npm run device:create -- --name "Tab S10 FE"`,
    then `server.url` and `server.deviceToken` in the app's `local.properties` (never printed).
B7. After the tablet runs the new app: delete the old Claude key in the Console.

## Free plan limits to watch

- Workers: 100k requests/day, **10 ms CPU per request** (also per cron run), 50 subrequests. Error 1102 = CPU limit.
  Fix: Workers Paid ($5/month), no code change. Crons: 5 per account. Logs: 200k events/day, kept 3 days.
- Hyperdrive: 100k queries/day, 10 configs. KV: 100k reads and 1k writes per day, 1 GB.
- Neon: 1 GB per project, 100 CU-hours per month, 5 GB egress. Scale to zero after 5 min (fixed on Free).
  When CU-hours run out, the compute stops until next month. Check the Usage page after the first week.
- R2: 10 GB storage, 1M Class A and 10M Class B operations per month.
