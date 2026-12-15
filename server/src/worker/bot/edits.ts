// OWNER: server-sync. Grok Bot edit limit and the record of bot work (CONTRACT.md §21).
import type { DecisionItem, DraftItem } from "../../shared/api";
import type { BotItemChange } from "../../shared/web-api";
import type { Db } from "../db/client";
import { botActions } from "../db/schema";

/** The bot may change at most 1/3 of the draft items (rounded down). More → flag TOO_MANY_EDITS. */
export const BOT_MAX_EDIT_RATIO = 1 / 3;

export type BotActionKind = "LESSON_APPROVE" | "LESSON_REJECT" | "VARIANT_APPROVE" | "VARIANT_REJECT" | "FLAG";

/** How many changed items the bot may send for a draft of [draftCount] items. 9 → 3, 2 → 0. */
export function maxBotEdits(draftCount: number): number {
  return Math.floor(draftCount * BOT_MAX_EDIT_RATIO);
}

/** The fields that count as an edit. Texts are compared after trim (the decision trims them too). */
const FIELDS = ["question", "answer", "hint", "criteria", "sourceQuote", "origin"] as const;

/**
 * Items added, removed, or changed, compared by item id with the draft.
 * - An approved item without an id, with an unknown id, or with an id used twice → added.
 * - A draft item that is not in the approved list → removed.
 * - Same id, but another text in one of FIELDS → changed.
 * Order: the approved list first (changed and added), then the removed draft items.
 */
export function itemChanges(draft: readonly DraftItem[], approved: readonly DecisionItem[]): BotItemChange[] {
  const byId = new Map(draft.map((item) => [item.id, item]));
  const used = new Set<string>();
  const changes: BotItemChange[] = [];
  for (const item of approved) {
    const before = item.id !== undefined && !used.has(item.id) ? byId.get(item.id) : undefined;
    if (before === undefined) {
      changes.push({ before: null, after: item });
      continue;
    }
    used.add(before.id);
    if (FIELDS.some((f) => (before[f] ?? "").trim() !== (item[f] ?? "").trim())) changes.push({ before, after: item });
  }
  for (const item of draft) if (!used.has(item.id)) changes.push({ before: item, after: null });
  return changes;
}

/**
 * Saves one bot_actions row. A row for the same decision_id exists already (a replayed decision)
 * → nothing changes. Runs after the decision committed: an error is only logged.
 */
export async function recordBotAction(
  db: Db,
  a: { kind: BotActionKind; lessonId: string; targetId: string; decisionId: string; changes?: BotItemChange[]; now: Date },
): Promise<void> {
  try {
    await db
      .insert(botActions)
      .values({
        id: crypto.randomUUID(),
        kind: a.kind,
        lessonId: a.lessonId,
        targetId: a.targetId,
        decisionId: a.decisionId,
        editedCount: a.changes?.length ?? 0,
        changes: a.changes ?? null,
        createdAt: a.now,
      })
      .onConflictDoNothing({ target: botActions.decisionId });
  } catch (err) {
    console.error("bot_action_failed", a.kind, a.targetId, (err as Error).name);
  }
}
