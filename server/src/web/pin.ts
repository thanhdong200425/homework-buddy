// The parent PIN hash, computed in the browser with WebCrypto. The PIN never leaves the browser.
// Same rules as PinHasher.kt on the tablet: PBKDF2-HMAC-SHA256, 16-byte random salt,
// 120 000 iterations, 32-byte key. Salt and hash are sent as standard base64.

export const PIN_ITERATIONS = 120_000;
const SALT_BYTES = 16;
const KEY_BITS = 256;

/**
 * 4 to 6 ASCII digits. Only '0'..'9', like PinHasher.isValidPin: other digit characters
 * (for example "٣") would pass a Unicode digit check, but the tablet number pad cannot type them.
 */
export function isValidPin(pin: string): boolean {
  return /^[0-9]{4,6}$/.test(pin);
}

export function newSalt(): Uint8Array<ArrayBuffer> {
  return crypto.getRandomValues(new Uint8Array(SALT_BYTES));
}

/** PBKDF2-HMAC-SHA256 of [pin]. Java's PBEKeySpec uses the UTF-8 bytes of the PIN, like TextEncoder. */
export async function hashPin(
  pin: string,
  salt: Uint8Array<ArrayBuffer>,
  iterations: number = PIN_ITERATIONS,
): Promise<Uint8Array<ArrayBuffer>> {
  const subtle = crypto.subtle;
  const key = await subtle.importKey("raw", new TextEncoder().encode(pin), "PBKDF2", false, ["deriveBits"]);
  const bits = await subtle.deriveBits({ name: "PBKDF2", hash: "SHA-256", salt, iterations }, key, KEY_BITS);
  return new Uint8Array(bits);
}

/** Standard base64 with padding (what z.base64() accepts). */
export function toBase64(bytes: Uint8Array): string {
  let text = "";
  for (const byte of bytes) text += String.fromCharCode(byte);
  return btoa(text);
}

export function fromBase64(text: string): Uint8Array<ArrayBuffer> {
  const binary = atob(text);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

/** True when [pin] gives [fields.hash] with [fields.salt]. Used to see if a retry has the same PIN. */
export async function pinMatches(pin: string, fields: { salt: string; hash: string; iterations: number }): Promise<boolean> {
  const hash = await hashPin(pin, fromBase64(fields.salt), fields.iterations);
  return toBase64(hash) === fields.hash;
}

/** The body fields of PUT /api/web/pin for a new PIN. */
export async function pinSetFields(pin: string): Promise<{ salt: string; hash: string; iterations: number }> {
  const salt = newSalt();
  const hash = await hashPin(pin, salt, PIN_ITERATIONS);
  return { salt: toBase64(salt), hash: toBase64(hash), iterations: PIN_ITERATIONS };
}
