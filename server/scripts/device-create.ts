// OWNER: server-core. Creates one device token for a tablet build.
//
//   DATABASE_URL=postgres://... npm run device:create -- --name "Tab S10 FE"
//
// - Makes 32 random bytes (base64url) and prints the token once.
// - Stores only the hex SHA-256 in `devices` (the same hash requireDevice checks).
// - Never prints DATABASE_URL.
import postgres from "postgres";
import { randomToken, sha256Hex } from "../src/worker/auth/crypto";

const MAX_NAME_LENGTH = 60;

/** The value after `--name`, trimmed. null when it is missing or empty. */
function parseName(argv: readonly string[]): string | null {
  const i = argv.indexOf("--name");
  const name = i >= 0 ? argv[i + 1]?.trim() : undefined;
  return name ? name : null;
}

async function main(): Promise<number> {
  const name = parseName(process.argv.slice(2));
  if (!name || name.length > MAX_NAME_LENGTH) {
    console.error(`Usage: npm run device:create -- --name "Tab S10 FE"  (1 to ${MAX_NAME_LENGTH} characters)`);
    return 2;
  }
  const url = process.env.DATABASE_URL;
  if (!url) {
    console.error("DATABASE_URL is not set.");
    return 2;
  }

  const token = randomToken();
  const sql = postgres(url, { max: 1 });
  try {
    const [row] = await sql<{ id: string }[]>`
      insert into devices (name, token_hash) values (${name}, ${await sha256Hex(token)}) returning id`;
    console.log(`Device "${name}" created, id ${row?.id}.`);
    console.log("");
    console.log(`  ${token}`);
    console.log("");
    console.log("This token is shown only once. Put it in local.properties as server.deviceToken.");
    console.log("Do not commit it. To stop it working, revoke the device on the web settings page.");
    return 0;
  } catch (err) {
    console.error("Could not create the device:", (err as Error).name);
    return 1;
  } finally {
    await sql.end({ timeout: 5 });
  }
}

process.exitCode = await main();
