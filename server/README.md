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

## One-time setup (the owner does this in the dashboards)

1. **Neon** (neon.com, free plan): project `homework-buddy`, region AWS Singapore.
   - Branch `main` = production. Create branch `dev` for local work and the debug app.
   - Copy the two connection strings (keep them private).
2. **Migrations**: `DATABASE_URL="<dev string>" npm run db:migrate`, then the same with the main string.
3. **Hyperdrive**, cache off (otherwise the web and the tablet can read old data):

   ```bash
   npx wrangler login
   npx wrangler hyperdrive create hb-db --connection-string="<neon main string>" --caching-disabled
   ```

   Put the id in `wrangler.jsonc` → `hyperdrive[0].id`. For local dev, set the shell variable
   `CLOUDFLARE_HYPERDRIVE_LOCAL_CONNECTION_STRING_HYPERDRIVE="<neon dev string>"`.
4. **R2**: create bucket `hb-photos`. Settings → Object lifecycle rules → prefix `photos/`, delete
   objects after 90 days.
5. **KV**: `npx wrangler kv namespace create hb-kv` → put the id in `wrangler.jsonc`.
6. **Google Cloud** → APIs & Services → Credentials → OAuth client ID, type "Web application".
   Authorized JavaScript origins: `https://homework-buddy.<account>.workers.dev` and
   `http://localhost:8787`. Copy the client id.
7. **Secrets** (`npx wrangler secret put <NAME>`):
   - `ANTHROPIC_API_KEY` — a **new** key, only for the Worker.
   - `TELEGRAM_BOT_TOKEN` — a **new** token (BotFather → /revoke the old one, it was inside the APK).
   - `TELEGRAM_CHAT_ID`, `GOOGLE_CLIENT_ID`, `ALLOWED_EMAIL` (your Google email),
     `IMAGE_URL_SECRET` (any long random string).
8. `wrangler.jsonc` → `vars.PUBLIC_ORIGIN` = your workers.dev URL.
9. **Anthropic Console**: set a monthly spend limit.
10. Device token for the tablet: `DATABASE_URL="<main string>" npm run device:create -- --name "Tab S10 FE"`,
    then put `server.url=https://homework-buddy.<account>.workers.dev` and `server.deviceToken=<token>` in
    the app's `local.properties`. The debug app uses a token made on the `dev` branch.
11. After the tablet runs the new app: delete the old Claude key in the Console.

## Free plan limits to watch

- Workers: 100k requests/day, **10 ms CPU per request**. Error 1102 = CPU limit. Fix: Workers Paid ($5/month), no code change.
- Hyperdrive: 100k queries/day. KV: 100k reads and 1k writes per day.
- Neon: 1 GB per project, 100 CU-hours per month. Check the Usage page after the first week.
- R2: 10 GB storage.
