// OWNER: server-core. Device helpers for the web settings routes (server-sync uses them).
import type { DeviceInfo } from "../../shared/web-api";
import type { Db } from "../db/client";
import type { z } from "zod";

export async function listDevices(_db: Db): Promise<z.infer<typeof DeviceInfo>[]> {
  throw new Error("listDevices: not implemented");
}

/** Sets revoked_at = now. false when the id is unknown. */
export async function revokeDevice(_db: Db, _id: string, _now: Date): Promise<boolean> {
  throw new Error("revokeDevice: not implemented");
}
