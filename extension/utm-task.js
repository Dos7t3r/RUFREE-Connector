// Popup-only API. Nothing imports this from the old popup, service worker or
// ordinary collectors. A future consent UI must show the exact account and task.
import { getSetup } from "./setup.js";
import { recordRead } from "./activity-log.js";
import { readHistory } from "./utm-history.js";

const channel = "rufree-utm-task-v1";
const popup = () => location.href === chrome.runtime.getURL("popup.html") && document.visibilityState === "visible";
const ask = (tab, action, fields = {}) =>
  chrome.tabs.sendMessage(tab, { channel, action, ...fields }, { frameId: 0 }).catch(() => null);

// Project the isolated world's result again before crossing to a different tab.
function historyFields(data, courseOnly) {
  if (!Array.isArray(data?.rows) || !Number.isSafeInteger(data.skipped) || data.skipped < 0 ||
      data.rows.length + data.skipped > 500) return null;
  const rows = [];
  for (const { code, term, status, mark, letter } of data.rows) {
    if (typeof code !== "string" || !/^[A-Z]{3}(?:\d{3}[HY][15]|[A-D]\d{2}[HY]3)$/.test(code) ||
        typeof term !== "string" || !/^(?:19|20)\d{2}-[FWS]$/.test(term)) return null;
    if (courseOnly) {
      if (!["passed", "in_progress", "failed"].includes(status)) return null;
      rows.push({ code, term, status });
    } else {
      if (typeof letter !== "string" || !/^(?:[A-D][+-]?|F|N?CR)$/.test(letter) ||
          (mark !== null && !(Number.isInteger(mark) && mark >= 0 && mark <= 100))) return null;
      rows.push({ code, term, mark, letter });
    }
  }
  return { rows, skipped: data.skipped };
}

async function selectedTab() {
  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  return tab?.url?.startsWith("https://acorn.utoronto.ca/") && tab.status === "complete" ? tab : null;
}

// Injected only for a timetable task. The original calendar, personal identifiers,
// descriptions, attendees and links never leave this isolated school context.
async function timetable() {
  if (self !== top || location.origin !== "https://acorn.utoronto.ca" || document.visibilityState !== "visible") return null;
  const response = await fetch("/sws/rest/timetable/export-iCalEvents", {
    method: "GET", mode: "same-origin", credentials: "same-origin", redirect: "error", cache: "no-store",
  });
  if (!response.ok || response.redirected) return null;
  const text = await response.text();
  if (text.length > 2_000_000 || !text.startsWith("BEGIN:VCALENDAR")) return null;
  const keep = [];
  let locationSeen = false, description = "";
  for (const line of text.replace(/\r?\n[ \t]/g, "").split(/\r?\n/)) {
    if (line === "BEGIN:VEVENT") {
      locationSeen = false;
      description = "";
    }
    if (line.startsWith("DESCRIPTION:")) description = line.slice(12).split(/\\n/).at(-1).trim();
    if (/^LOCATION:.+/.test(line)) locationSeen = true;
    // ACORN sometimes puts a room on the last description line. Only keep
    // a room-like value. Do not replace existing rooms with a partial export.
    if (line === "END:VEVENT" && description && !locationSeen) {
      if (!/^(?:[A-Z]{1,4} ?\d{1,5}[A-Z]?|ZZ TBA)$/.test(description)) return null;
      keep.push("LOCATION:" + description);
    }
    if (line === "LOCATION:") continue;
    if (/^(?:BEGIN|END):(?:VCALENDAR|VEVENT|VTIMEZONE|DAYLIGHT|STANDARD)$/.test(line) ||
        /^VERSION:2\.0$/.test(line) || /^TZID:[A-Za-z_/+-]{1,64}$/.test(line) ||
        /^TZOFFSET(?:FROM|TO):[+-]\d{4}$/.test(line)) {
      keep.push(line);
    } else if (/^(?:DTSTART|DTEND|DURATION|RRULE|EXDATE|RDATE|RECURRENCE-ID|SUMMARY|LOCATION|TZID)\b/i.test(line)) {
      // Reject unfamiliar meeting formats rather than silently dropping meetings on replacement.
      if (!/^(?:DTSTART|DTEND|EXDATE|RDATE|RECURRENCE-ID)(?:;TZID=[A-Za-z_/+-]{1,64})?:[\dTZ,]+$/.test(line) &&
          !/^DURATION:PT[\dHMS]+$/.test(line) &&
          !/^RRULE:[A-Z0-9=;,+-]{1,200}$/.test(line) &&
          !/^SUMMARY:[A-Z]{3}[A-Z0-9]\d{2}[HY][135] ?[FSY]?(?: [A-Z]{2,4} ?\d{1,5})?$/.test(line) &&
          !/^LOCATION:[A-Za-z0-9 .()/_,-]{0,80}$/.test(line)) return null;
      keep.push(line);
    }
  }
  if (keep.at(-1) !== "END:VCALENDAR" || !keep.includes("BEGIN:VEVENT")) return null;
  return { ics: keep.join("\r\n") };
}

// There must be exactly one waiting web task in the selected ACORN window.
// Inspection does not inject a script, open a tab or read any school data.
export async function selectedAcornTask() {
  if (!popup() || !(await getSetup()).agreed) return null;
  const selected = await selectedTab();
  if (!selected) return null;
  const web = await chrome.tabs.query({ url: "https://web.rufree.app/*", currentWindow: true });
  const waiting = (await Promise.all(web.map(async tab => ({
    tab: tab.id, info: await ask(tab.id, "inspect"),
  })))).filter(item => item.info?.id);
  if (waiting.length !== 1) return null;
  const [{ tab, info }] = waiting;
  const { id, account, purpose } = info;
  if (typeof purpose !== "string" || !/^(?:course-history|(?:results|timetable)-(?:missing|existing))$/.test(purpose)) return null;
  let moved = false;
  const invalidate = (id, change) => {
    if (id === selected.id && (change.url || change.status === "loading")) moved = true;
  };
  chrome.tabs.onUpdated.addListener(invalidate);
  const release = () => chrome.tabs.onUpdated.removeListener(invalidate);
  const timeout = setTimeout(release, 120_000);
  const samePage = async () => {
    const current = await selectedTab();
    return !moved && current?.id === selected.id && current.url === selected.url && current.windowId === selected.windowId;
  };
  let used = false;
  return {
    id, account, purpose,
    async readOnce(event, consent) {
      if (used || !popup() || !(event instanceof Event) || event.type !== "click" || !event.isTrusted || !navigator.userActivation?.isActive ||
          consent !== "read-" + purpose + "-once-v1") return false;
      used = true;
      let data = null;
      try {
        if (!await samePage() || !(await ask(tab, "claim", info))?.ok) return false;
        if (popup() && (await getSetup()).agreed && await samePage()) {
          const history = purpose === "course-history" || purpose.startsWith("results-");
          const injection = history ? { func: readHistory, args: [purpose] } : { func: timetable };
          const [frame] = await chrome.scripting.executeScript({
            target: { tabId: selected.id, frameIds: [0] }, world: "ISOLATED", ...injection,
          });
          if (!history) await recordRead("acorn", ["/sws/rest/timetable/export-iCalEvents"]);
          if (frame?.frameId === 0 && popup() && await samePage()) {
            if (history) data = historyFields(frame.result, purpose === "course-history");
            else if (typeof frame.result?.ics === "string") data = { ics: frame.result.ics };
          }
        }
      } catch {
        // Never forward exception messages or school URLs.
      } finally {
        clearTimeout(timeout);
        release();
      }
      const delivered = await ask(tab, "deliver", { id, account, purpose, data });
      return Boolean(data && delivered?.ok);
    },
  };
}
