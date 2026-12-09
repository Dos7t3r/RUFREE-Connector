// Automatic updates (automatic mode only). Nothing is uploaded until the member has confirmed one
// import on RUFREE; after that only items not seen then are sent. The timetable is never changed
// from here: a difference only raises a badge so the member can confirm it.
import { savedAccount } from "./account.js";
import { recordRead, recordUpload } from "./activity-log.js";
import { collectAcorn, collectQuercus, readQuercusFile } from "./collect.js";
import { getSetup } from "./setup.js";

const API = "https://web.rufree.app/api/connector/sync";
export const SITES = { acorn: "https://acorn.utoronto.ca", quercus: "https://q.utoronto.ca" };
const EVERY_MS = 6 * 60 * 60 * 1000;
const DAY_MS = 24 * 60 * 60 * 1000;
// Same limit as the RUFREE library upload (app/api/materials).
export const MAX_FILE_BYTES = 8 * 1024 * 1024;
export const REMINDER_DAYS = [0, 14, 30, 90];
const running = new Set();

const read = async (key, empty) => (await chrome.storage.local.get(key))[key] ?? empty;
const state = () => read("sync", { confirmed: false, share: false, handled: [], lastRun: {}, failures: {}, lastSuccess: null, timetableChanges: 0 });
// Reads again before writing: both sites may be syncing at once.
let queue = Promise.resolve();
const update = (change) => (queue = queue.then(async () => {
  const next = await state();
  change(next);
  await chrome.storage.local.set({ sync: next });
}));
const handle = (key) => update((s) => { if (!s.handled.includes(key)) s.handled.push(key); });

/** What the member should be told about, if anything: badge and popup. */
export async function syncStatus() {
  const { mode } = await getSetup();
  const account = await savedAccount();
  const s = await state();
  const reminderDays = await read("reminderDays", 30);
  let attention = null;
  if (mode === "auto") {
    if (!account) attention = (await read("relink", false)) ? "relink" : null;
    else if (!s.confirmed) attention = "confirm";
    else if (s.timetableChanges > 0) attention = "timetable";
    else if (reminderDays > 0 && Date.now() - s.lastSuccess > reminderDays * DAY_MS) attention = "stale";
  }
  return { ok: true, attention, lastSuccess: s.lastSuccess, reminderDays, syncing: running.size > 0 };
}

export async function refreshBadge() {
  const { attention } = await syncStatus();
  await chrome.action.setBadgeBackgroundColor({ color: "#e8a33d" });
  await chrome.action.setBadgeText({ text: attention ? "!" : "" });
}

export async function setReminder(days) {
  if (!REMINDER_DAYS.includes(days)) return { ok: false };
  await chrome.storage.local.set({ reminderDays: days });
  await refreshBadge();
  return { ok: true };
}

/** The member confirmed an import on RUFREE: remember what they saw there and their sharing choice. */
export async function confirmImport({ share, handled, timetableOnly, assignments }) {
  if (!(await savedAccount())) return { ok: false };
  const keys = Array.isArray(handled) ? handled.filter((key) => /^(feed|file):\d+$/.test(key)) : [];
  await update((s) => {
    s.timetableChanges = 0;
    s.lastSuccess = Date.now();
    if (timetableOnly) return;
    s.confirmed = true;
    s.share = share === true;
    s.assignments = assignments === true;
    s.handled = [...new Set([...s.handled, ...keys])];
  });
  await refreshBadge();
  return { ok: true };
}

async function send(token, path, body) {
  await recordUpload(path, body);
  const form = body instanceof FormData;
  const response = await fetch(`${API}/${path}`, {
    method: "POST",
    headers: { "x-rufree-connector": token, ...(form ? {} : { "Content-Type": "application/json" }) },
    body: form ? body : JSON.stringify(body),
    credentials: "omit",
  });
  if (response.status === 401) {
    // Removed on the web: forget the binding and say so.
    await chrome.storage.local.remove("account");
    await chrome.storage.local.remove("sync");
    await chrome.storage.local.set({ relink: true });
    throw new Error("unlinked");
  }
  if (!response.ok) throw Object.assign(new Error(`http_${response.status}`), { status: response.status });
  return response.json();
}

async function inPage(tabId, func, args = []) {
  const [result] = await chrome.scripting.executeScript({ target: { tabId }, func, args });
  return result?.result;
}

async function sendCourses(tabId, token, courses) {
  const { handled, share, assignments } = await state();
  let complete = true;
  for (const course of courses) {
    const feed = `feed:${course.id}`;
    if (course.feedUrl && !handled.includes(feed)) {
      const { result } = await send(token, "course", { code: course.code, feedUrl: course.feedUrl, share });
      // Not in the timetable yet: leave the whole course for later.
      if (result === "not_in_timetable") continue;
      await handle(feed);
    }
    // Sent on every sync: instructors move due dates. A list that could not be read changes nothing.
    if (assignments && course.assignments) {
      const { result } = await send(token, "assignments", { code: course.code, assignments: course.assignments, complete: course.complete });
      if (result === "not_in_timetable") continue;
    }
    for (const file of course.files) {
      const key = `file:${file.id}`;
      if (handled.includes(key)) continue;
      const content = await inPage(tabId, readQuercusFile, [course.id, file.id, MAX_FILE_BYTES]);
      await recordRead("quercus", content?.trail);
      if (!content?.ok) {
        if (content?.error === "too_large") await handle(key);
        else complete = false;
        continue;
      }
      const form = new FormData();
      const bytes = Uint8Array.from(atob(content.base64), (char) => char.charCodeAt(0));
      form.set("file", new File([bytes], file.name, { type: file.type }));
      form.set("courseCode", course.code);
      try {
        const { result } = await send(token, "file", form);
        if (result !== "not_in_timetable") await handle(key);
      } catch (error) {
        if (error.message === "unlinked") throw error;
        complete = false;
        // Give up on a file the server keeps failing on.
        await update((s) => {
          s.failures[key] = (s.failures[key] || 0) + 1;
          if (s.failures[key] >= 3) s.handled.push(key);
        });
      }
    }
  }
  return complete;
}

/** One site, from a signed-in tab of that site. `force` is the popup's "sync now". */
export async function syncSite(site, tabId, { force = false } = {}) {
  const { mode } = await getSetup();
  const account = await savedAccount();
  if (mode !== "auto" || !account) return { ok: false };
  const s = await state();
  if (!s.confirmed) {
    await refreshBadge();
    return { ok: false };
  }
  if (running.has(site) || (!force && Date.now() - (s.lastRun[site] || 0) < EVERY_MS)) return { ok: false };
  running.add(site);
  try {
    const data = await inPage(tabId, site === "acorn" ? collectAcorn : collectQuercus);
    await recordRead(site, data?.trail);
    // Not signed in there: try again on the next visit.
    if (!data?.ok) return { ok: false };
    let complete = true;
    if (site === "acorn") {
      const { changes } = await send(account.token, "timetable", { ics: data.ics });
      await update((next) => { next.timetableChanges = changes; });
    } else {
      complete = await sendCourses(tabId, account.token, data.courses);
    }
    await update((next) => {
      next.lastRun[site] = Date.now();
      if (complete) next.lastSuccess = Date.now();
    });
    return { ok: true };
  } catch (error) {
    if (error.message === "unlinked") return { ok: false };
    // Server or network trouble: wait a while rather than retrying on every page.
    await update((next) => { next.lastRun[site] = Date.now() - EVERY_MS + 15 * 60 * 1000; });
    return { ok: false };
  } finally {
    running.delete(site);
    await refreshBadge();
  }
}
