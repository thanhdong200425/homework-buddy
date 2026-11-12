// tsconfig.web.json has no Node types (the dashboard runs in a browser). The PIN test only needs
// this one Node function, so we declare it here instead of adding all Node types.
declare module "node:crypto" {
  export function pbkdf2Sync(
    password: string,
    salt: Uint8Array,
    iterations: number,
    keylen: number,
    digest: string,
  ): Uint8Array & { toString(encoding: "base64" | "hex"): string };
}
