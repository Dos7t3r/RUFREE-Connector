// The member's active timetable on the server, in the shape lib/school-connect compares.
import { listScheduleLibrary } from "@/lib/schedule-import";
import { EVENT_COLUMNS, eventFromRow, type EventRow } from "@/lib/schedule-version-store";
import type { ActiveTimetable } from "@/lib/school-connect";
import { createClient } from "@/lib/supabase/server";

export async function serverTimetable(userId: string): Promise<ActiveTimetable> {
  const supabase = await createClient();
  const library = await listScheduleLibrary(supabase, userId);
  const events: ActiveTimetable["events"] = new Map();
  for (const version of library.versions.filter((item) => item.status === "active" && item.termId)) {
    const { data, error } = await supabase.from("schedule_events").select(EVENT_COLUMNS).eq("owner_id", userId).eq("source_id", version.id);
    if (error) throw error;
    events.set(version.termId!, ((data ?? []) as EventRow[]).map(eventFromRow));
  }
  return { terms: library.terms, events };
}
