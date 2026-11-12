// OWNER: server-ai. Port of feature/review/LessonGrounding.kt (shared cases in
// test/fixtures/grounding-cases.json).
//
// Keeps only the review items that the lesson text supports ("Câu không có căn cứ thì bỏ"):
// - Drops an item with a blank question, answer or sourceQuote.
// - Drops an item whose sourceQuote is not inside sourceText, after both are normalized.
// - Keeps at most MAX_ITEMS items, in Claude's order.
// - Why in code and not only in the prompt: Claude sometimes writes a quote that is not in the text.
import type { ExtractedItem, LessonExtractRaw } from "../../shared/api";
import { ktIsBlank } from "../grading/kotlin-text";

export const MAX_ITEMS = 8;

// Java Character.isLetterOrDigit = the letter categories (L) + decimal digits (Nd).
// Combining marks (M) stay too: a tone mark that NFC cannot join to its letter must not split the word.
const KEEP = /^[\p{L}\p{Nd}\p{M}]$/u;

/**
 * NFC, lowercase, every character that is not a letter, a digit or a mark becomes a space, then
 * one space between words. So "Mùa thu,  lá bàng" and "mùa thu lá bàng" are the same.
 */
export function normalize(text: string): string {
  const nfc = text.normalize("NFC").toLowerCase();
  let out = "";
  let lastWasSpace = true;
  for (const ch of nfc) {
    // for...of walks code points, like codePointAt in Kotlin.
    if (KEEP.test(ch)) {
      out += ch;
      lastWasSpace = false;
    } else if (!lastWasSpace) {
      out += " ";
      lastWasSpace = true;
    }
  }
  return out.endsWith(" ") ? out.slice(0, -1) : out;
}

export function groundedItems(extract: Pick<LessonExtractRaw, "sourceText" | "items">): ExtractedItem[] {
  const source = ` ${normalize(extract.sourceText)} `;
  return extract.items
    .filter((item) => {
      const quote = normalize(item.sourceQuote);
      return (
        !ktIsBlank(item.question) &&
        !ktIsBlank(item.answer) &&
        quote.length > 0 &&
        // Spaces on both sides: the quote must start and end at a whole word.
        source.includes(` ${quote} `)
      );
    })
    .slice(0, MAX_ITEMS);
}

export function ground(extract: LessonExtractRaw): LessonExtractRaw {
  return { ...extract, items: groundedItems(extract) };
}
