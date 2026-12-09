// Called by the extension with its own token: who it is linked to, and unlinking.
import { NextResponse } from "next/server";
import { connectorDevice, connectorHeaders as headers } from "@/lib/connector-auth";

export async function GET(request: Request) {
  const found = await connectorDevice(request);
  if ("response" in found) return found.response;
  const { data: profile, error } = await found.service.from("profiles").select("display_name,username,account_status").eq("user_id", found.device.owner_id).maybeSingle();
  if (error || !profile) return NextResponse.json({ error: "Try again later" }, { status: 503, headers });
  if (profile.account_status !== "active") return NextResponse.json({ error: "This account is not active" }, { status: 403, headers });
  await found.service.from("connector_devices").update({ last_seen_at: new Date().toISOString() }).eq("id", found.device.id);
  return NextResponse.json({ name: profile.display_name || profile.username }, { headers });
}

export async function DELETE(request: Request) {
  const found = await connectorDevice(request);
  if ("response" in found) return found.response;
  const { error } = await found.service.from("connector_devices").delete().eq("id", found.device.id);
  if (error) return NextResponse.json({ error: "Try again later" }, { status: 503, headers });
  return NextResponse.json({ ok: true }, { headers });
}
