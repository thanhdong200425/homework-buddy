// The child's friend and color (CONTRACT.md §20), read from the profiles text columns.
import { Animal, KidColor } from "../shared/api";

export type KidLook = { animal: Animal | null; color: KidColor | null };

/**
 * The look of a profile row. Both values are set, or both are null (no friend yet).
 * Why the check: the columns are plain text. A value that is not in the enum (or only one of the two)
 * must not break bootstrap or the web pages, so it is read as "no friend yet".
 */
export function kidLook(animal: string | null, color: string | null): KidLook {
  const a = Animal.safeParse(animal);
  const c = KidColor.safeParse(color);
  return a.success && c.success ? { animal: a.data, color: c.data } : { animal: null, color: null };
}
