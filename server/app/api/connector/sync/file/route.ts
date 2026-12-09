// Uploads a syllabus through the same handler as the library, so format, size, timetable, duplicate
// and storage-quota rules are the same. Its dates still wait for the member to confirm them.
import { NextResponse } from "next/server";
import { POST as uploadMaterial } from "@/app/api/materials/route";
import { connectorHeaders as headers, connectorMember } from "@/lib/connector-auth";
import { serverTimetable } from "@/lib/connector-timetable";
import { runAsMember } from "@/lib/member-context";
import { termsForCourse } from "@/lib/school-connect";

export const maxDuration = 300;

export async function POST(request: Request) {
  const member = await connectorMember(request);
  if ("response" in member) return member.response;
  const form = await request.formData().catch(() => null);
  const file = form?.get("file");
  const code = form?.get("courseCode");
  if (!(file instanceof File) || typeof code !== "string") return NextResponse.json({ error: "Invalid file" }, { status: 400, headers });
  // The same names the extension is allowed to read.
  if (!/syllab|outline|schedule/i.test(file.name)) return NextResponse.json({ result: "refused" }, { headers });
  return runAsMember(member.token, async () => {
    const [termId] = termsForCourse(code, await serverTimetable(member.userId));
    if (!termId) return NextResponse.json({ result: "not_in_timetable" }, { headers });
    const upload = new FormData();
    upload.set("file", file);
    upload.set("courseCode", code);
    upload.set("termId", termId);
    const response = await uploadMaterial(new Request(new URL("/api/materials", request.url), { method: "POST", body: upload }));
    if (response.ok) return NextResponse.json({ result: "saved" }, { headers });
    if (response.status < 500) return NextResponse.json({ result: "refused" }, { headers });
    return NextResponse.json({ error: "Try again later" }, { status: 503, headers });
  });
}
