// Who a /api/connector request is. These routes skip proxy.ts, so the account-status check it does
// for signed-in clients is repeated here.
import { NextResponse } from "next/server";
import { createServiceClient } from "@/lib/ai-server";
import { connectorTokenHash, readConnectorToken } from "@/lib/connector-token";
import { signMemberToken } from "@/lib/member-context";

export const connectorHeaders = { "Cache-Control": "private, no-store" };
const refuse = (error: string, status: number) => ({ response: NextResponse.json({ error }, { status, headers: connectorHeaders }) });

export async function connectorDevice(request: Request) {
  const token = readConnectorToken(request);
  if (!token) return refuse("This browser is no longer connected", 401);
  const service = createServiceClient();
  if (!service) return refuse("Try again later", 503);
  const { data: device, error } = await service.from("connector_devices").select("id,owner_id").eq("token_hash", connectorTokenHash(token)).maybeSingle();
  if (error) return refuse("Try again later", 503);
  if (!device) return refuse("This browser is no longer connected", 401);
  return { service, device: device as { id: string; owner_id: string } };
}

/** For the sync routes: an active account, and a short-lived token to act as that member. */
export async function connectorMember(request: Request) {
  const found = await connectorDevice(request);
  if ("response" in found) return found;
  const { service, device } = found;
  const { data: profile, error } = await service.from("profiles").select("account_status,display_name,username").eq("user_id", device.owner_id).maybeSingle();
  if (error || !profile) return refuse("Try again later", 503);
  if (profile.account_status !== "active") return refuse("This account is not active", 403);
  const secret = process.env.SUPABASE_JWT_SECRET;
  if (!secret) return refuse("Automatic sync is not configured on this server", 503);
  await service.from("connector_devices").update({ last_seen_at: new Date().toISOString() }).eq("id", device.id);
  return { userId: device.owner_id, name: (profile.display_name || profile.username) as string, token: signMemberToken(device.owner_id, secret) };
}
