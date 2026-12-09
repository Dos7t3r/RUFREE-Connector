// Says whether the school's timetable differs from RUFREE's. Writes nothing: the member confirms
// changes on /connect.
import { NextResponse } from "next/server";
import { connectorHeaders as headers, connectorMember } from "@/lib/connector-auth";
import { serverTimetable } from "@/lib/connector-timetable";
import { runAsMember } from "@/lib/member-context";
import { timetableChanges } from "@/lib/school-connect";

export async function POST(request: Request) {
  const member = await connectorMember(request);
  if ("response" in member) return member.response;
  const body = await request.json().catch(() => null) as { ics?: unknown } | null;
  const ics = typeof body?.ics === "string" ? body.ics : "";
  if (!ics.startsWith("BEGIN:VCALENDAR") || ics.length > 2_000_000) return NextResponse.json({ error: "Not a calendar" }, { status: 400, headers });
  return runAsMember(member.token, async () => {
    const { changes } = timetableChanges(ics, await serverTimetable(member.userId));
    const count = changes.reduce((total, { diff }) => total + diff.added + diff.removed + diff.changed, 0);
    return NextResponse.json({ changes: count }, { headers });
  });
}
