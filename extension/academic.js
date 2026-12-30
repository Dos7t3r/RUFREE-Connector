// Programs, course history, final grades and degree progress. Only school.html
// calls this, after the member ticked what to read and pressed the button.
// Nothing here uploads: the result waits in this browser's memory for the one
// RUFREE tab opened for it, where the member checks it and saves what they want.
import { readSchool } from "./academic-page.js";
import { recordRead } from "./activity-log.js";

export const ITEMS = ["programs", "history", "results", "assessment"];
export const DEGREE_ORIGINS = ["https://degreeexplorer.utoronto.ca/*"];
const SITES = {
  acorn: ["https://acorn.utoronto.ca", "https://acorn.utoronto.ca/"],
  degree: ["https://degreeexplorer.utoronto.ca", "https://degreeexplorer.utoronto.ca/degreeExplorer/"],
};
const PATHS = {
  programs: "/sws/rest/subjectpost/subjectposts",
  complete: "/sws/rest/history/academic/complete",
  recent: "/sws/rest/history/academic/recent",
  assessment: "/degreeExplorer/rest/dxStudent/getStudentRecord",
};
// U of T undergraduate scale, one letter per mark from 0 to 100.
const SCALE = [[90, "A+"], [85, "A"], [80, "A-"], [77, "B+"], [73, "B"], [70, "B-"],
  [67, "C+"], [63, "C"], [60, "C-"], [57, "D+"], [53, "D"], [50, "D-"], [0, "F"]];
export const LETTERS = Array.from({ length: 101 }, (_, mark) => SCALE.find(([min]) => mark >= min)[1]);

const KEY = "records";
export const KEEP_MS = 10 * 60 * 1000;

function loaded(tabId) {
  return new Promise((resolve, reject) => {
    const done = (tab) => {
      clearTimeout(timer);
      chrome.tabs.onUpdated.removeListener(listener);
      resolve(tab);
    };
    const listener = (id, change, tab) => {
      if (id === tabId && change.status === "complete") done(tab);
    };
    const timer = setTimeout(() => {
      chrome.tabs.onUpdated.removeListener(listener);
      reject(new Error("timeout"));
    }, 30_000);
    chrome.tabs.onUpdated.addListener(listener);
    chrome.tabs.get(tabId).then((tab) => tab.status === "complete" && done(tab));
  });
}

/** The school tab, in front: the reader refuses a hidden page. Null while the school asks for sign-in. */
async function schoolTab(site) {
  const [origin, landing] = SITES[site];
  const [existing] = await chrome.tabs.query({ url: `${origin}/*` });
  const tab = existing || (await chrome.tabs.create({ url: landing, active: true }));
  await chrome.tabs.update(tab.id, { active: true });
  if (tab.windowId !== undefined) await chrome.windows.update(tab.windowId, { focused: true });
  const ready = await loaded(tab.id);
  return ready.url?.startsWith(`${origin}/`) ? tab.id : null;
}

async function run(route, choices) {
  const site = route === "assessment" ? "degree" : "acorn";
  const tabId = await schoolTab(site);
  if (!tabId) return { status: "login" };
  const [frame] = await chrome.scripting.executeScript({
    target: { tabId }, func: readSchool, args: [route, choices, LETTERS],
  });
  const result = frame?.result || { status: "unavailable" };
  // A session that ran out still shows the old page: reload it so the school can ask for sign-in.
  if (result.status === "login") await chrome.tabs.update(tabId, { url: SITES[site][1] });
  else await recordRead(site, [PATHS[route]]);
  return result;
}

const empty = (value, choices) => (!choices.history || !value.rows?.length) && (!choices.results || !value.grades?.length);

// The full history page first; the recent JSON only when that one cannot be used (as on Android).
async function attempts(choices) {
  let result = await run("complete", choices);
  if (result.status === "ok" && !empty(result.value, choices)) return { ...result, recentOnly: false };
  if (result.status === "login") return result;
  result = await run("recent", choices);
  if (result.status === "ok" && empty(result.value, choices)) return { status: "empty" };
  return { ...result, recentOnly: true };
}

const torontoDate = (at) => new Intl.DateTimeFormat("en-CA", {
  timeZone: "America/Toronto", year: "numeric", month: "2-digit", day: "2-digit",
}).format(at);

/**
 * Reads the ticked items. One that fails does not stop the others. Returns
 * { records, problems: {item: status} }; records holds only what was read.
 */
export async function readRecords(choices, onStep = () => {}) {
  const records = {};
  const problems = {};
  const step = async (items, work) => {
    onStep(items[0]);
    try {
      const result = await work();
      if (result.status === "ok") return result;
      for (const item of items) problems[item] = result.status;
    } catch {
      // Exception messages can carry school addresses. Keep none of them.
      for (const item of items) problems[item] = "unavailable";
    }
    return null;
  };
  if (choices.programs) {
    const result = await step(["programs"], () => run("programs", {}));
    if (result?.value.ACT?.length) records.programs = result.value.ACT;
    else if (result) problems.programs = "empty";
  }
  const wanted = ["history", "results"].filter((item) => choices[item]);
  if (wanted.length) {
    const result = await step(wanted, () => attempts(choices));
    if (result) {
      records.recentOnly = result.recentOnly;
      records.skipped = result.value.skipped;
      if (choices.history) records.history = result.value.rows;
      // The course title stays here: RUFREE stores code, term, mark and letter.
      if (choices.results) records.results = result.value.grades.map(({ code, term, mark, letter }) =>
        ({ code, term, mark: mark === "" ? null : Number(mark), letter }));
    }
  }
  if (choices.assessment) {
    const result = await step(["assessment"], () => run("assessment", {}));
    if (result) {
      const { degree, programs, requirements } = result.value;
      records.assessment = { source: "degree_explorer", view: "current", generatedOn: torontoDate(result.at),
        degree, programs, requirements, courses: [] };
    }
  }
  return { records, problems };
}

export const hasRecords = (records) => ITEMS.some((item) => Array.isArray(records[item]) ? records[item].length : records[item]);

/** Opens RUFREE and leaves the records for that one tab. */
export async function handOver(records, url) {
  const tab = await chrome.tabs.create({ url: "about:blank", active: true });
  await chrome.storage.session.set({ [KEY]: { records, tabId: tab.id, expires: Date.now() + KEEP_MS } });
  await chrome.tabs.update(tab.id, { url });
}

async function waiting(tabId) {
  const held = (await chrome.storage.session.get(KEY))[KEY];
  if (held && Date.now() >= held.expires) {
    await chrome.storage.session.remove(KEY);
    return null;
  }
  return held && held.tabId === tabId ? held.records : null;
}

export const hasWaiting = async (tabId) => Boolean(await waiting(tabId));

/** Once only: the records are forgotten as soon as they are given. */
export async function takeRecords(tabId) {
  const records = await waiting(tabId);
  if (records) await chrome.storage.session.remove(KEY);
  return records;
}
