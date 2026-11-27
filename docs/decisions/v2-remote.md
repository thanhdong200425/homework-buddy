# v2: remote management ("quản lý từ xa")

- Decided: 2026-11-12
- Moved here from Claude memory on 2026-11-27.
- Plan: `docs/plans/plan-v2-remote.md`. Contract: `server/CONTRACT.md`.

## Decisions

- Web dashboard only for the owner. Google Sign-In built by us, one allowed email.
- ONE Cloudflare Worker on the free plan hosts the web app (React/Vite) and the API (Hono, TS),
  in `server/`.
- Postgres: Neon free plan (Singapore) through Hyperdrive, with caching OFF.
  - Hyperdrive is only a connection pool, not a database. PlanetScale through Cloudflare has no
    free tier.
- Photos in R2, deleted automatically after 90 days.
- The app never calls Claude directly any more. Prompts and schemas moved to the Worker, because
  more backend features are planned. The Claude key and the Telegram token moved to the Worker.
- Device token is set at build time (local.properties → BuildConfig).
- The web app has all 3 help buttons, including AI regrade.
- Tablet parent mode stays. The first decision wins. Decisions go to the server at once (the
  tablet always has Wi-Fi when the children study).
- Child data is pushed about 2 s after each change, through an SQLite-trigger outbox.
- Stats: correct rate by subject and week, weak question types, app reliability, AI cost, study
  minutes. "Error" means both child mistakes and app errors.
- Domain: workers.dev. Git: commit locally only (repo created 2026-11-12).
- Worker CPU limit (10 ms): the Worker never touches image bytes. The tablet uploads the prepared
  JPEG to R2, and the Worker sends Claude a signed URL (image tokens stay the same).
- Extra fixes in P3: the AI path and device auth keep working when Postgres is down (KV copy of
  the device token; never 401 on a database failure). Home and KidMenu reload after pulled
  changes. Sync pull checks the token in KV first, so Neon can sleep.

## Deploy (2026-11-12)

- URL: https://homework-buddy.thanhdong200425.workers.dev
- Neon project `delicate-boat-63074078` (Singapore, PG 18). Hyperdrive `hb-db` (cache off).
  KV `hb-kv`. R2 `hb-photos` (APAC) with a 90-day rule.
- The owner does the account steps (wrangler login, R2, Neon, Google OAuth client, keys,
  `wrangler secret put`, spend limit). Follow the latest Cloudflare docs.
- No Neon dev branch: local dev uses the Docker Postgres `hb-pg-dev`.
- Web Google login works. A real Claude smoke test passed (Claude fetched the signed image URL).
- The Claude key and Telegram token are the v1 ones. The owner decided not to rotate them for
  now (family use only). Before any sharing, see `docs/before-sharing.md`.
