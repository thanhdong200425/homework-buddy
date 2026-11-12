// OWNER: server-ai. Small copies of Kotlin string functions, so the TS ports give the same results
// as the Kotlin code on the tablet.
//
// Why not String.prototype.trim(): JS and Kotlin do not agree on what "whitespace" is.
// Kotlin (JVM) Char.isWhitespace() = Character.isWhitespace(c) || Character.isSpaceChar(c):
// the Unicode separators Zs, Zl, Zp, plus \t \n \u000B \f \r and \u001C–\u001F.
// JS trim() also removes ﻿, and it keeps \u001C–\u001F.

const KOTLIN_WHITESPACE = /[\t\n\u000B\f\r\u001C-\u001F\p{Zs}\p{Zl}\p{Zp}]/u;

/** Kotlin `Char.isWhitespace()`. */
export function isKotlinWhitespace(ch: string): boolean {
  return KOTLIN_WHITESPACE.test(ch);
}

/** Kotlin `String.trimStart()`. */
export function ktTrimStart(text: string): string {
  let start = 0;
  while (start < text.length && isKotlinWhitespace(text.charAt(start))) start++;
  return text.substring(start);
}

/** Kotlin `String.trimEnd()`. */
export function ktTrimEnd(text: string): string {
  let end = text.length;
  while (end > 0 && isKotlinWhitespace(text.charAt(end - 1))) end--;
  return text.substring(0, end);
}

/** Kotlin `String.trim()`. */
export function ktTrim(text: string): string {
  return ktTrimEnd(ktTrimStart(text));
}

/** Kotlin `String.isBlank()`: empty, or only whitespace. */
export function ktIsBlank(text: string): boolean {
  for (let i = 0; i < text.length; i++) {
    if (!isKotlinWhitespace(text.charAt(i))) return false;
  }
  return true;
}

/** Kotlin `String.ifBlank { fallback }`. */
export function ktIfBlank(text: string, fallback: string): string {
  return ktIsBlank(text) ? fallback : text;
}
