// OWNER: server-core. Makes the BOT_PASSWORD_HASH secret for Grok Bot (CONTRACT.md §21).
//
//   npm run bot:hash | npx wrangler secret put BOT_PASSWORD_HASH
//
// - Reads the password from stdin. In a terminal the typed text is not shown (echo off).
// - Prints only the hash string on stdout. The prompt goes to stderr, so a pipe gets only the hash.
// - Never prints or saves the password.
import { hashPassword } from "../src/worker/auth/password";

const MIN_LENGTH = 20; // long, because new hashes use only 20 000 rounds (see password.ts)

/** The password from a terminal, with echo off. Enter ends it, Ctrl+C stops the script. */
function readHidden(): Promise<string> {
  return new Promise((resolve) => {
    const stdin = process.stdin;
    process.stderr.write("Bot password (not shown): ");
    stdin.setRawMode(true);
    stdin.resume();
    stdin.setEncoding("utf8");
    let value = "";
    const onData = (chunk: string) => {
      for (const ch of chunk) {
        if (ch === "\r" || ch === "\n" || ch === "\u0004") {
          stdin.setRawMode(false);
          stdin.pause();
          stdin.off("data", onData);
          process.stderr.write("\n");
          resolve(value);
          return;
        }
        if (ch === "\u0003") {
          stdin.setRawMode(false);
          process.stderr.write("\n");
          process.exit(130);
        }
        if (ch === "\u007f" || ch === "\b") value = value.slice(0, -1);
        else value += ch;
      }
    };
    stdin.on("data", onData);
  });
}

/** The password from a pipe: the first line. */
async function readPiped(): Promise<string> {
  const chunks: Buffer[] = [];
  for await (const chunk of process.stdin) chunks.push(chunk as Buffer);
  return Buffer.concat(chunks).toString("utf8").split(/\r?\n/)[0] ?? "";
}

async function main(): Promise<number> {
  const password = process.stdin.isTTY ? await readHidden() : await readPiped();
  if (password.length < MIN_LENGTH) {
    console.error(`The password must have at least ${MIN_LENGTH} characters.`);
    return 2;
  }
  process.stdout.write(`${await hashPassword(password)}\n`);
  return 0;
}

main().then(
  (code) => process.exit(code),
  (err: unknown) => {
    console.error("bot-hash failed:", (err as Error).name);
    process.exit(1);
  },
);
