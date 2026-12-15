// OWNER: server-core. Password hash for the Grok Bot sign-in (CONTRACT.md §21). WebCrypto only,
// so it runs in the Worker and in Node (scripts/bot-hash.ts).
import { base64url, fromBase64url } from "./crypto";

/** Workers WebCrypto refuses more than 100 000 PBKDF2 rounds. checkPassword accepts up to this. */
export const PBKDF2_MAX_ROUNDS = 100_000;
/**
 * Rounds for a new hash. 100 000 rounds took 8.5 ms on an M-series Mac, too close to the 10 ms CPU
 * limit of the Workers free plan. 20 000 took 1.8 ms. Online guessing is stopped by the login lock
 * (5 tries, then 15 min). The rounds only matter if the hash itself leaks (it is a Worker secret).
 */
export const PBKDF2_ROUNDS = 20_000;
const SALT_BYTES = 16;
const HASH_BITS = 256;
const PREFIX = "pbkdf2-sha256";

/** Format: "pbkdf2-sha256$<rounds>$<saltB64url>$<hashB64url>". */
export async function hashPassword(password: string, salt?: Uint8Array): Promise<string> {
  const s = salt ?? crypto.getRandomValues(new Uint8Array(SALT_BYTES));
  const hash = await derive(password, s, PBKDF2_ROUNDS);
  return `${PREFIX}$${PBKDF2_ROUNDS}$${base64url(s)}$${base64url(hash)}`;
}

/**
 * True when [password] gives the same hash as [stored]. A stored value in a bad format → false.
 * The compare takes the same time for every byte (no early exit).
 */
export async function checkPassword(password: string, stored: string): Promise<boolean> {
  const parts = stored.trim().split("$");
  if (parts.length !== 4 || parts[0] !== PREFIX) return false;
  const rounds = /^\d{1,7}$/.test(parts[1]!) ? Number(parts[1]) : 0;
  if (rounds < 1 || rounds > PBKDF2_MAX_ROUNDS) return false;
  const salt = fromBase64url(parts[2]!);
  const expected = fromBase64url(parts[3]!);
  if (!salt || salt.length === 0 || !expected || expected.length !== HASH_BITS / 8) return false;
  const actual = await derive(password, salt, rounds);
  return sameBytes(actual, expected);
}

async function derive(password: string, salt: Uint8Array, rounds: number): Promise<Uint8Array> {
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(password), "PBKDF2", false, ["deriveBits"]);
  const bits = await crypto.subtle.deriveBits(
    { name: "PBKDF2", hash: "SHA-256", salt: salt as BufferSource, iterations: rounds },
    key,
    HASH_BITS,
  );
  return new Uint8Array(bits);
}

/** Constant-time compare of two byte arrays of the same length. */
function sameBytes(a: Uint8Array, b: Uint8Array): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a[i]! ^ b[i]!;
  return diff === 0;
}
