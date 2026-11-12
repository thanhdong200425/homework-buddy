// OWNER: server-core. A KV copy of each valid device (CONTRACT §2). Used first by the pull route, and
// by the other device routes only when Postgres is down.
// Key `dev:<token hash>` → `{ "id": <device id>, "name": <name> }`. Never the raw token.
import { z } from "zod";
import type { DeviceCtx } from "../env";

/**
 * The key lives 7 days. It is written again on the first request of each Vietnam day, and by a pull
 * that found no key (middleware.ts, refreshKvCopy).
 */
export const DEVICE_KV_TTL_S = 7 * 24 * 3600;

/** The hex SHA-256 that devices.token_hash already holds. */
export function deviceKey(tokenHash: string): string {
  return `dev:${tokenHash}`;
}

const CachedDevice = z.object({ id: z.string().min(1), name: z.string() });

/** Writes (or refreshes) the KV copy. Throws on a KV error. */
export async function rememberDevice(kv: KVNamespace, tokenHash: string, device: DeviceCtx): Promise<void> {
  const value = JSON.stringify({ id: device.id, name: device.name });
  await kv.put(deviceKey(tokenHash), value, { expirationTtl: DEVICE_KV_TTL_S });
}

/** The KV copy, or null when there is no key or the value has the wrong shape. Throws on a KV error. */
export async function cachedDevice(kv: KVNamespace, tokenHash: string): Promise<DeviceCtx | null> {
  const text = await kv.get(deviceKey(tokenHash));
  if (text === null) return null;
  try {
    const parsed = CachedDevice.safeParse(JSON.parse(text));
    return parsed.success ? { id: parsed.data.id, name: parsed.data.name } : null;
  } catch {
    return null; // Not JSON.
  }
}

/** Deletes the KV copy (revoke). Throws on a KV error. */
export async function forgetDevice(kv: KVNamespace, tokenHash: string): Promise<void> {
  await kv.delete(deviceKey(tokenHash));
}
