// OWNER: server-sync. Small shared parts of the review variants (CONTRACT.md §18), used by the cron
// (variants.ts), decisions.ts, sync and the web routes. No import of decisions.ts, so there is no cycle.
import { and, asc, eq } from "drizzle-orm";
import type { ReviewVariantDto } from "../../shared/api";
import type { Db } from "../db/client";
import { reviewVariants } from "../db/schema";
import type { Env } from "../env";

/** KV key: "some item may need variants". lesson.approve and variant.decide REJECT set it. */
export const VARIANTS_FLAG = "VARIANTS_PENDING";
/**
 * KV key: the cron set VARIANTS_PENDING once after the first deploy of §18. Why: items approved before
 * this deploy also need variants, and no lesson.approve sets the flag for them.
 */
export const VARIANTS_SEEDED = "VARIANTS_SEEDED_V1";
/** KV key with a 1-hour TTL: the AI budget is used up, so the cron does not open Postgres for a while. */
export const VARIANTS_PAUSED = "VARIANTS_PAUSED";
export const PAUSE_SECONDS = 3600;

type Tx = Parameters<Parameters<Db["transaction"]>[0]>[0];

/** Sets the KV flag. An error is only logged: the decision is saved already. */
export async function markVariantsPending(env: Env): Promise<void> {
  try {
    await env.HB_KV.put(VARIANTS_FLAG, "1");
  } catch (err) {
    console.error("kv_put_failed", VARIANTS_FLAG, err instanceof Error ? err.name : typeof err);
  }
}

/** The columns the tablet gets (ReviewVariantDto). */
export const variantDtoColumns = {
  id: reviewVariants.id,
  itemId: reviewVariants.itemId,
  position: reviewVariants.position,
  question: reviewVariants.question,
  answer: reviewVariants.answer,
  hint: reviewVariants.hint,
  criteria: reviewVariants.criteria,
};

/** All READY variants of one item, by position (the list the tablet keeps). */
export async function readyVariants(db: Db | Tx, itemId: string): Promise<ReviewVariantDto[]> {
  return db
    .select(variantDtoColumns)
    .from(reviewVariants)
    .where(and(eq(reviewVariants.itemId, itemId), eq(reviewVariants.status, "READY")))
    .orderBy(asc(reviewVariants.position), asc(reviewVariants.id));
}
