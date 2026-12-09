// Adds a course's announcement feed through the same handler the library uses. A feed the member
// already has is left alone, so their sharing choice is never overwritten.
import { NextResponse } from "next/server";
import { POST as saveFeed } from "@/app/api/course-feeds/route";
import { connectorHeaders as headers, connectorMember } from "@/lib/connector-auth";
import { serverTimetable } from "@/lib/connector-timetable";
import { runAsMember } from "@/lib/member-context";
import { termsForCourse } from "@/lib/school-connect";
import { createClient } from "@/lib/supabase/server";

export const maxDuration = 300;

export async function POST(request: Request) {
  const member = await connectorMember(request);
  if ("response" in member) return member.response;
  const body = await request.json().catch(() => null) as { code?: unknown; feedUrl?: unknown; share?: unknown } | null;
  if (typeof body?.code !== "string" || typeof body.feedUrl !== "string" || typeof body.share !== "boolean") {
    return NextResponse.json({ error: "Invalid course" }, { status: 400, headers });
  }
  const { code, feedUrl, share } = body;
  return runAsMember(member.token, async () => {
    const terms = termsForCourse(code, await serverTimetable(member.userId));
    // Not in the timetable (yet): the extension offers it again on a later sync.
    if (!terms.length) return NextResponse.json({ result: "not_in_timetable" }, { headers });
    const supabase = await createClient();
    const { data: feeds, error } = await supabase.rpc("get_my_course_feeds");
    if (error) return NextResponse.json({ error: "Try again later" }, { status: 503, headers });
    const mine = (feeds ?? []) as Array<{ term_id: string; course_code: string }>;
    if (mine.some((feed) => feed.course_code === code && terms.includes(feed.term_id))) return NextResponse.json({ result: "already" }, { headers });
    for (const termId of terms) {
      const response = await saveFeed(new Request(new URL("/api/course-feeds", request.url), {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ action: "save", termId, courseCode: code, url: feedUrl, share }),
      }));
      if (response.ok) return NextResponse.json({ result: "saved" }, { headers });
      const failure = await response.json().catch(() => ({})) as { code?: string };
      if (failure.code === "wrong_term") continue;
      // 4xx other than "too soon" will not change by retrying.
      if (response.status < 500 && response.status !== 429) return NextResponse.json({ result: "refused" }, { headers });
      return NextResponse.json({ error: "Try again later" }, { status: 503, headers });
    }
    return NextResponse.json({ result: "refused" }, { headers });
  });
}
