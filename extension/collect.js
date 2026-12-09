// The only code that reads the school sites (docs/architecture/school-connect.md). Each function is
// injected into a page of its own site, so it must stay self-contained. GET only; the list of paths
// here is the whole list: no grades, fees, messages or submissions. Every result carries `trail`, the
// paths actually requested, which the Activity page shows so a member can check this file's claim.

export async function collectAcorn() {
  const path = "/sws/rest/timetable/export-iCalEvents";
  const response = await fetch(path);
  const ics = await response.text();
  if (!response.ok || !ics.startsWith("BEGIN:VCALENDAR")) return { ok: false, status: response.status, trail: [path] };
  return { ok: true, ics, trail: [path] };
}

export async function collectQuercus() {
  const trail = [];
  const api = async (path) => {
    trail.push(path);
    const response = await fetch(path, { headers: { Accept: "application/json" } });
    const text = await response.text();
    try {
      return { status: response.status, body: response.ok ? JSON.parse(text.replace(/^while\(1\);/, "")) : null };
    } catch {
      return { status: response.status, body: null };
    }
  };
  const profile = await api("/api/v1/users/self/profile");
  const list = await api("/api/v1/courses?enrollment_state=active&per_page=50");
  if (!Array.isArray(list.body)) return { ok: false, status: list.status, trail };

  const courses = [];
  for (const course of list.body) {
    // Lecture shells only: training courses and tutorial copies carry nothing we need.
    const match = /^([A-Z]{3}(?:\d{3}[HY]\d|[A-D]\d{2}[HY]3)) \S+ LEC\d+/.exec(course.course_code || "");
    if (!match) continue;
    const id = Number(course.id);
    trail.push(`/courses/${id}/announcements`);
    const page = await (await fetch(`/courses/${id}/announcements`)).text();
    const feed = /feeds\/announcements\/enrollment_[A-Za-z0-9-]+\.atom/.exec(page);

    const modules = await api(`/api/v1/courses/${id}/modules?include[]=items&per_page=50`);
    const detail = await api(`/api/v1/courses/${id}?include[]=syllabus_body`);
    const ids = new Set(
      (Array.isArray(modules.body) ? modules.body : [])
        .flatMap((module) => module.items || [])
        .filter((item) => item.type === "File" && /syllab|outline|schedule/i.test(item.title))
        .map((item) => String(item.content_id)),
    );
    for (const link of (detail.body?.syllabus_body || "").matchAll(/\/files\/(\d+)/g)) ids.add(link[1]);

    const files = [];
    for (const fileId of ids) {
      const file = await api(`/api/v1/courses/${id}/files/${fileId}`);
      const name = file.body?.display_name || "";
      if (!file.body?.url || !/syllab|outline|schedule/i.test(name)) continue;
      files.push({ id: fileId, name, size: file.body.size, type: file.body["content-type"] });
    }
    // Names and due times only; submissions and grades are never asked for.
    const work = await api(`/api/v1/courses/${id}/assignments?per_page=100`);
    const assignments = Array.isArray(work.body)
      ? work.body.filter((item) => item.due_at && item.name).map((item) => ({ id: Number(item.id), title: item.name.slice(0, 200), dueAt: item.due_at }))
      : null;
    const complete = Array.isArray(work.body) && work.body.length < 100;
    courses.push({ id, code: match[1], feedUrl: feed ? `${location.origin}/${feed[0]}` : null, files, assignments, complete });
  }
  return { ok: true, calendarUrl: profile.body?.calendar?.ics || null, courses, trail };
}

/**
 * Reads one course file as base64. The caller names ids only, never a URL, and the same name filter
 * applies, so this cannot be used to read other pages. The school may redirect the download elsewhere.
 */
export async function readQuercusFile(courseId, fileId, maxBytes) {
  const trail = [];
  if (!Number.isSafeInteger(courseId) || !/^\d+$/.test(String(fileId))) return { ok: false, error: "bad_request", trail };
  try {
    trail.push(`/api/v1/courses/${courseId}/files/${fileId}`);
    const meta = await fetch(`/api/v1/courses/${courseId}/files/${fileId}`, { headers: { Accept: "application/json" } });
    if (!meta.ok) return { ok: false, error: `http_${meta.status}`, trail };
    const file = JSON.parse((await meta.text()).replace(/^while\(1\);/, ""));
    if (!/syllab|outline|schedule/i.test(file.display_name || "") || !file.url) return { ok: false, error: "not_a_syllabus", trail };
    if (new URL(file.url).origin !== location.origin) return { ok: false, error: "unexpected_origin", trail };
    trail.push(`${new URL(file.url).pathname} (file download)`);
    const response = await fetch(file.url);
    if (!response.ok) return { ok: false, error: `http_${response.status}`, trail };
    const bytes = new Uint8Array(await response.arrayBuffer());
    if (bytes.length > maxBytes) return { ok: false, error: "too_large", trail };
    let binary = "";
    for (let i = 0; i < bytes.length; i += 0x8000) binary += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
    return { ok: true, bytes: bytes.length, base64: btoa(binary), trail };
  } catch (error) {
    return { ok: false, error: error?.name || "failed", trail };
  }
}
