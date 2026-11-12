// OWNER: server-core. Device helpers for the web settings routes (server-sync uses them).
import { asc, eq, sql } from "drizzle-orm";
import type { z } from "zod";
import type { DeviceInfo } from "../../shared/web-api";
import type { Db } from "../db/client";
import { devices } from "../db/schema";
import { forgetDevice } from "./device-cache";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** All devices, oldest first. Never the token hash. */
export async function listDevices(db: Db): Promise<z.infer<typeof DeviceInfo>[]> {
  const rows = await db
    .select({
      id: devices.id,
      name: devices.name,
      createdAt: devices.createdAt,
      lastSeenAt: devices.lastSeenAt,
      lastSyncAt: devices.lastSyncAt,
      revokedAt: devices.revokedAt,
    })
    .from(devices)
    .orderBy(asc(devices.createdAt), asc(devices.id));
  return rows.map((r) => ({
    id: r.id,
    name: r.name,
    createdAt: r.createdAt.toISOString(),
    lastSeenAt: r.lastSeenAt?.toISOString() ?? null,
    lastSyncAt: r.lastSyncAt?.toISOString() ?? null,
    revokedAt: r.revokedAt?.toISOString() ?? null,
  }));
}

/**
 * Sets revoked_at = now and deletes the KV copy of the device (CONTRACT §2). false when the id is unknown.
 * A device that is already revoked keeps its first revoked_at (and the answer is true).
 * A KV error throws (the route answers 500). Running it again is safe: revoked_at stays, the delete runs again.
 */
export async function revokeDevice(db: Db, id: string, now: Date, kv: KVNamespace): Promise<boolean> {
  // devices.id is a uuid column: another string would be a Postgres error, not "unknown".
  if (!UUID.test(id)) return false;
  const rows = await db
    .update(devices)
    .set({ revokedAt: sql`coalesce(${devices.revokedAt}, ${now.toISOString()}::timestamptz)` })
    .where(eq(devices.id, id))
    .returning({ tokenHash: devices.tokenHash });
  const row = rows[0];
  if (!row) return false;
  // In the same request: when Postgres is down later, the KV fallback must not accept this device.
  await forgetDevice(kv, row.tokenHash);
  return true;
}
