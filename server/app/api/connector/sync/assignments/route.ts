// Assignment names and due times from the member's Quercus, via the extension.
import { NextResponse } from "next/server";
import { connectorHeaders as headers, connectorMember } from "@/lib/connector-auth";
import { runAsMember } from "@/lib/member-context";
import { readAssignmentList, saveQuercusAssignments } from "@/lib/quercus-assignments";

export async function POST(request: Request) {
  const member = await connectorMember(request);
  if ("response" in member) return member.response;
  const list = readAssignmentList(await request.json().catch(() => null));
  if (!list) return NextResponse.json({ error: "Invalid assignment list" }, { status: 400, headers });
  return runAsMember(member.token, async () => {
    try {
      return NextResponse.json(await saveQuercusAssignments(member.userId, list), { headers });
    } catch {
      return NextResponse.json({ error: "Try again later" }, { status: 503, headers });
    }
  });
}
