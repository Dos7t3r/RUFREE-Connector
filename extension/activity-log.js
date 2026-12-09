// The Activity page's record: what this extension actually asked the school for, and what it sent to
// RUFREE. It is kept only in this browser (chrome.storage.local), holds paths, counts and sizes but
// never page content, file names, feed links or the account token, and can be cleared at any time.
const KEY = "activity";
const KEEP = 150;

// Course and file numbers are replaced so the same kind of request groups into one line.
export const generic = (path) => path.replace(/\/\d+(?=\/|\?|$| )/g, "/:id");

let queue = Promise.resolve();
const add = (entry) => (queue = queue.then(async () => {
  const list = (await chrome.storage.local.get(KEY))[KEY] ?? [];
  list.push({ at: Date.now(), ...entry });
  await chrome.storage.local.set({ [KEY]: list.slice(-KEEP) });
}).catch(() => {}));

/** One reading of a school site: the paths requested, grouped, with how many times each. */
export function recordRead(site, trail) {
  if (!Array.isArray(trail) || !trail.length) return Promise.resolve();
  const counts = new Map();
  for (const path of trail) {
    if (typeof path !== "string") continue;
    const key = generic(path);
    counts.set(key, (counts.get(key) || 0) + 1);
  }
  return add({ kind: "read", site, requests: [...counts].map(([path, count]) => ({ path, count })) });
}

/** One upload to RUFREE: which endpoint, and a short description without the content. */
export function recordUpload(endpoint, body) {
  let detail = "";
  if (body instanceof FormData) {
    const file = body.get("file");
    detail = `file ${file?.size ?? 0} bytes`;
  } else if (endpoint === "timetable") {
    detail = `calendar ${String(body?.ics || "").length} characters`;
  } else if (endpoint === "assignments") {
    detail = `${Array.isArray(body?.assignments) ? body.assignments.length : 0} assignment names and due times`;
  } else if (endpoint === "course") {
    detail = `announcement feed link, share ${body?.share === true ? "on" : "off"}`;
  }
  return add({ kind: "upload", endpoint, detail });
}

export const activityLog = async () => ((await chrome.storage.local.get(KEY))[KEY] ?? []).slice().reverse();
export const clearActivity = () => (queue = queue.then(() => chrome.storage.local.remove(KEY)));
