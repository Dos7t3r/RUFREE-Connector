// Web side of "connect school" (docs/architecture/school-connect.md): talks to the browser extension
// and turns what it read into calls to the existing import APIs.
import { parseIcsCalendar } from "@/lib/ics";
import { compareSchedules, eventsWithinTerm, type AcademicTerm, type ScheduleDiff, type ScheduleVersion } from "@/lib/schedule-versions";
import type { ScheduleEvent } from "@/lib/types";

const CHANNEL = "rufree-school-connect";

export type SchoolFile = { id: string; name: string; size: number; type: string };
export type SchoolCourse = { id: number; code: string; feedUrl: string | null; files: SchoolFile[]; assignments: { id: number; title: string; dueAt: string }[] | null; complete: boolean };
type Failure = { ok: false; login?: boolean; error?: string };

export type ExtensionRequests = {
  ping: { ok: true; version: string; ready: boolean; mode: "auto" | "manual" | null };
  welcome: { ok: true };
  confirmed: { ok: true };
  acorn: { ok: true; ics: string };
  quercus: { ok: true; courses: SchoolCourse[] };
  file: { ok: true; base64: string };
  uninstall: { ok: true };
  pairing: { ok: true; waiting: boolean };
  pair: { ok: true; name: string };
};

export function askExtension<T extends keyof ExtensionRequests>(
  type: T,
  extra: { courseId?: number; fileId?: string; token?: string; share?: boolean; handled?: string[]; timetableOnly?: boolean; assignments?: boolean } = {},
  timeoutMs = 120_000,
): Promise<ExtensionRequests[T] | Failure> {
  const id = crypto.randomUUID();
  return new Promise((resolve) => {
    const finish = (result: ExtensionRequests[T] | Failure) => {
      window.clearTimeout(timer);
      window.removeEventListener("message", listen);
      resolve(result);
    };
    const listen = (event: MessageEvent) => {
      if (event.source !== window || event.origin !== window.location.origin) return;
      const data = event.data;
      if (data?.channel === CHANNEL && data.direction === "response" && data.id === id) finish(data.result ?? { ok: false });
    };
    const timer = window.setTimeout(() => finish({ ok: false, error: "timeout" }), timeoutMs);
    window.addEventListener("message", listen);
    window.postMessage({ channel: CHANNEL, direction: "request", id, type, ...extra }, window.location.origin);
  });
}

async function readJson<T>(response: Response): Promise<T> {
  const body = await response.json().catch(() => ({}));
  if (!response.ok) throw Object.assign(new Error(body.error || `HTTP ${response.status}`), { code: body.code as string | undefined });
  return body as T;
}

export type ActiveTimetable = { terms: AcademicTerm[]; events: Map<string, ScheduleEvent[]> };

/** The member's current timetable, term by term. */
export async function loadActiveTimetable(): Promise<ActiveTimetable> {
  const library = await readJson<{ terms: AcademicTerm[]; versions: ScheduleVersion[] }>(await fetch("/api/schedules", { cache: "no-store" }));
  const events = new Map<string, ScheduleEvent[]>();
  for (const version of library.versions.filter((item) => item.status === "active")) {
    if (!version.termId) continue;
    const detail = await readJson<{ events: ScheduleEvent[] }>(await fetch(`/api/schedule/versions?versionId=${encodeURIComponent(version.id)}`, { cache: "no-store" }));
    events.set(version.termId!, detail.events);
  }
  return { terms: library.terms, events };
}

export type TermChange = { term: AcademicTerm; diff: ScheduleDiff };

/** Terms where the school's export differs from what RUFREE has. Nothing is written. */
export function timetableChanges(ics: string, current: ActiveTimetable): { matched: number; changes: TermChange[] } {
  const incoming = parseIcsCalendar(ics);
  let matched = 0;
  const changes: TermChange[] = [];
  for (const term of current.terms) {
    const events = eventsWithinTerm(incoming, term);
    if (!events.length) continue;
    matched += 1;
    const diff = compareSchedules(current.events.get(term.id) ?? [], events);
    if (diff.added || diff.removed || diff.changed) changes.push({ term, diff });
  }
  return { matched, changes };
}

/** The timetable as it will be after import, so courses can be matched before anything is written. */
export function withIncoming(ics: string, current: ActiveTimetable): ActiveTimetable {
  const incoming = parseIcsCalendar(ics);
  const events = new Map(current.events);
  for (const term of current.terms) {
    const mine = eventsWithinTerm(incoming, term);
    if (mine.length) events.set(term.id, mine);
  }
  return { terms: current.terms, events };
}

export async function importTimetable(ics: string) {
  await readJson(await fetch("/api/schedules", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ ics, fileName: "ACORN (school connect)", activate: true, onlyChanged: true }),
  }));
}

/** Terms whose current timetable has the course, the one running now (or latest started) first. */
export function termsForCourse(code: string, current: ActiveTimetable, today = new Date()): string[] {
  const day = today.toISOString().slice(0, 10);
  const has = (termId: string) => (current.events.get(termId) ?? []).some((event) => (event.courseCode || event.title).toUpperCase().includes(code));
  const found = current.terms.filter((term) => has(term.id));
  const started = found.filter((term) => term.startsOn <= day).sort((a, b) => b.startsOn.localeCompare(a.startsOn));
  const later = found.filter((term) => term.startsOn > day).sort((a, b) => a.startsOn.localeCompare(b.startsOn));
  return [...started, ...later].map((term) => term.id);
}

export type CourseResult = { code: string; feed: "saved" | "already" | "none" | "failed"; files: number; fileErrors: string[]; assignments: number | "failed" };

export async function savedFeeds(): Promise<Set<string>> {
  const state = await readJson<{ feeds: Array<{ term_id: string; course_code: string }> }>(await fetch("/api/course-feeds", { cache: "no-store" }));
  return new Set(state.feeds.map((feed) => `${feed.term_id}:${feed.course_code}`));
}

export async function importCourse(
  course: SchoolCourse,
  termIds: string[],
  options: { share: boolean; fileIds: Set<string>; existing: Set<string>; assignments: boolean },
): Promise<CourseResult> {
  const result: CourseResult = { code: course.code, feed: "none", files: 0, fileErrors: [], assignments: 0 };
  if (options.assignments && course.assignments) {
    try {
      await readJson(await fetch("/api/coursework/quercus", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ code: course.code, assignments: course.assignments, complete: course.complete }),
      }));
      result.assignments = course.assignments.length;
    } catch {
      result.assignments = "failed";
    }
  }
  let termId = termIds[0];
  const already = termIds.find((id) => options.existing.has(`${id}:${course.code}`));
  if (already) {
    // Left untouched: re-saving would overwrite the member's own sharing choice.
    result.feed = "already";
    termId = already;
  } else if (course.feedUrl) {
    result.feed = "failed";
    for (const id of termIds) {
      try {
        await readJson(await fetch("/api/course-feeds", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ action: "save", termId: id, courseCode: course.code, url: course.feedUrl, share: options.share }),
        }));
        result.feed = "saved";
        termId = id;
        break;
      } catch (error) {
        if ((error as { code?: string }).code !== "wrong_term") break;
      }
    }
  }
  for (const file of course.files.filter((item) => options.fileIds.has(item.id))) {
    const read = await askExtension("file", { courseId: course.id, fileId: file.id });
    if (!read.ok) { result.fileErrors.push(file.name); continue; }
    const bytes = Uint8Array.from(atob(read.base64), (char) => char.charCodeAt(0));
    const form = new FormData();
    form.set("file", new File([bytes], file.name, { type: file.type }));
    form.set("courseCode", course.code);
    form.set("termId", termId);
    try {
      await readJson(await fetch("/api/materials", { method: "POST", body: form }));
      result.files += 1;
    } catch {
      result.fileErrors.push(file.name);
    }
  }
  return result;
}
