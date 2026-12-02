import type Anthropic from "@anthropic-ai/sdk";
import type { Db } from "./db/client";

/** Bindings and secrets of the Worker (wrangler.jsonc + `wrangler secret put`). */
export interface Env {
  HYPERDRIVE: Hyperdrive;
  PHOTOS: R2Bucket;
  HB_KV: KVNamespace;
  ASSETS: Fetcher;
  ANTHROPIC_API_KEY: string;
  /** Local dev only: the mock Claude server. Empty in production. */
  ANTHROPIC_BASE_URL?: string;
  TELEGRAM_BOT_TOKEN: string;
  TELEGRAM_CHAT_ID: string;
  GOOGLE_CLIENT_ID: string;
  ALLOWED_EMAIL: string;
  /** HMAC key for /img URLs only. Not used for anything else. */
  IMAGE_URL_SECRET: string;
  /** Public origin, for example https://homework-buddy.x.workers.dev. Used in image URLs and Telegram links. */
  PUBLIC_ORIGIN: string;
  AI_DAILY_CALL_LIMIT: string;
  AI_MONTHLY_USD_LIMIT: string;
  /**
   * Which English items the lesson prompts make (CONTRACT.md §19): "SPEAKING" or "SKILLS".
   * Missing or another value = "SKILLS".
   */
  ENGLISH_FOCUS?: string;
}

/** The tablet that called /api/device/* (set by requireDevice). */
export interface DeviceCtx {
  id: string;
  name: string;
}

/** The logged-in web user (set by requireWebSession). */
export interface WebSessionCtx {
  email: string;
}

/**
 * Per-request values. index.ts sets db (and clock); auth middleware sets device or session.
 * Tests set them directly, so handlers never build their own clients.
 */
export interface Vars {
  db: Db;
  /** Closes the per-request Postgres client. index.ts calls it after the response, unless dbHeld is true. */
  closeDb: () => Promise<void>;
  /**
   * A streaming handler (the AI routes) sets this to true and calls closeDb itself when the stream
   * ends, because it still uses the db after the handler returned.
   */
  dbHeld?: boolean;
  now: () => Date;
  device: DeviceCtx;
  session: WebSessionCtx;
  /** Optional override for tests. ai/client.ts builds a real client when it is missing. */
  anthropic?: Anthropic;
}

export type AppEnv = { Bindings: Env; Variables: Vars };

/** What shared functions need, so they can run outside a Hono handler (cron, tests). */
export interface Deps {
  db: Db;
  env: Env;
  now: () => Date;
  waitUntil: (promise: Promise<unknown>) => void;
  anthropic?: Anthropic;
}
