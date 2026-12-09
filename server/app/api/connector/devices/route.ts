// The signed-in member's bound browsers. Row level security keeps each member to their own rows.
import { NextResponse } from "next/server";
import { connectorTokenHash, newConnectorToken } from "@/lib/connector-token";
import { createClient } from "@/lib/supabase/server";

const headers = { "Cache-Control": "private, no-store" };

async function member() {
  const supabase = await createClient();
  const { data: { user } } = await supabase.auth.getUser();
  return { supabase, user };
}

export async function GET() {
  const { supabase, user } = await member();
  if (!user) return NextResponse.json({ error: "Unauthorized" }, { status: 401, headers });
  const { data, error } = await supabase.from("connector_devices").select("id,label,created_at,last_seen_at").order("created_at", { ascending: false });
  if (error) return NextResponse.json({ error: "Could not load connected browsers" }, { status: 500, headers });
  return NextResponse.json({ devices: data }, { headers });
}

/** Binds one browser. The token is returned once and only its hash is kept. */
export async function POST(request: Request) {
  const { supabase, user } = await member();
  if (!user) return NextResponse.json({ error: "Unauthorized" }, { status: 401, headers });
  const body = await request.json().catch(() => null) as { label?: unknown } | null;
  const label = typeof body?.label === "string" ? body.label.trim().slice(0, 60) : "";
  if (!label) return NextResponse.json({ error: "Name this browser" }, { status: 400, headers });
  const token = newConnectorToken();
  const { data, error } = await supabase.from("connector_devices").insert({ token_hash: connectorTokenHash(token), label }).select("id").single();
  if (error) {
    const full = error.message.includes("connector device limit");
    return NextResponse.json({ error: full ? "Too many connected browsers; remove one in Settings" : "Could not connect this browser", code: full ? "limit" : undefined }, { status: full ? 409 : 500, headers });
  }
  return NextResponse.json({ id: data.id, token }, { status: 201, headers });
}

export async function DELETE(request: Request) {
  const { supabase, user } = await member();
  if (!user) return NextResponse.json({ error: "Unauthorized" }, { status: 401, headers });
  const body = await request.json().catch(() => null) as { id?: unknown } | null;
  if (typeof body?.id !== "string") return NextResponse.json({ error: "Choose a browser" }, { status: 400, headers });
  const { error } = await supabase.from("connector_devices").delete().eq("id", body.id);
  if (error) return NextResponse.json({ error: "Could not remove it" }, { status: 500, headers });
  return NextResponse.json({ ok: true }, { headers });
}
