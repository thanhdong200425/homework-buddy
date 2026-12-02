// English review markup and level (CONTRACT.md §19). Pure functions, used by the Worker and the web.
// The tablet has the same rules in core/text/SpokenText.kt. Both test files use the same examples,
// so keep them in sync when a rule changes.

/** One part of a text with markup. */
export type MarkupPart =
  | { kind: "plain"; text: string }
  /** {en:text}: English text the child sees. */
  | { kind: "en"; text: string }
  /** {nghe:text}: English text the app only speaks. */
  | { kind: "nghe"; text: string }
  /** {chon:a|b|c}: 2 to 4 options the child taps. */
  | { kind: "chon"; options: string[] };

/** The 3 formats. The body has no braces, so markup is never nested. */
const MARKUP = /\{(en|nghe|chon):([^{}]*)\}/g;

export const MIN_CHOICES = 2;
export const MAX_CHOICES = 4;

/** The part for one match, or null when the body is not valid (then the text stays plain). */
function partOf(kind: string, body: string): MarkupPart | null {
  if (kind === "chon") {
    const options = body.split("|").map((o) => o.trim());
    if (options.length < MIN_CHOICES || options.length > MAX_CHOICES || options.some((o) => o === "")) return null;
    return { kind: "chon", options };
  }
  const text = body.trim();
  if (text === "") return null;
  return kind === "en" ? { kind: "en", text } : { kind: "nghe", text };
}

/**
 * Splits a text into plain parts and markup parts.
 * - A brace that does not match a format (for example "{en:abc" or "{chon:on}") stays plain text.
 * - Plain parts next to each other are joined into one.
 */
export function parseMarkup(text: string): MarkupPart[] {
  const parts: MarkupPart[] = [];
  const addPlain = (plain: string) => {
    if (plain === "") return;
    const last = parts[parts.length - 1];
    if (last?.kind === "plain") last.text += plain;
    else parts.push({ kind: "plain", text: plain });
  };
  let from = 0;
  for (const match of text.matchAll(MARKUP)) {
    const index = match.index;
    addPlain(text.slice(from, index));
    const part = partOf(match[1] as string, match[2] as string);
    if (part === null) addPlain(match[0]);
    else parts.push(part);
    from = index + match[0].length;
  }
  addPlain(text.slice(from));
  return parts;
}

/** true when the text has a valid {chon:...} with 2 to 4 options. */
export function hasChoice(text: string): boolean {
  return parseMarkup(text).some((part) => part.kind === "chon");
}

/**
 * Vietnamese letters after NFD: breve (ă), circumflex (â ê ô), horn (ơ ư) and the 5 tone marks
 * (grave, acute, tilde, hook above, dot below). đ/Đ has no NFD form, so it is checked on its own.
 */
const VIETNAMESE_MARK = /[̛̣̀́̂̃̆̉]/;

/**
 * true when the text has a Vietnamese letter or tone mark.
 * Known limit: Vietnamese without marks ("ba") counts as English. The prompts ask for full tone marks.
 */
export function hasVietnamese(text: string): boolean {
  return /[đĐ]/.test(text) || VIETNAMESE_MARK.test(text.normalize("NFD"));
}

/**
 * How hard an English card is, 1 (easiest) to 4. Only for the order inside a session.
 * - 1: the question has a valid {chon:...} (the child taps a button).
 * - 2: the answer is Vietnamese (English → Vietnamese).
 * - 4: the answer is English with 3 or more words (a sentence).
 * - 3: else (one or two English words).
 */
export function englishLevel(question: string, answer: string): 1 | 2 | 3 | 4 {
  if (hasChoice(question)) return 1;
  if (hasVietnamese(answer)) return 2;
  // Any run of spaces, also no-break and other Unicode spaces. The tablet splits words the same way.
  const words = answer.split(/[\s\p{Z}]+/u).filter((w) => w !== "");
  return words.length >= 3 ? 4 : 3;
}
