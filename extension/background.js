import { hasWaiting, takeRecords } from "./academic.js";
import { activityLog, clearActivity, recordRead } from "./activity-log.js";
import { accountStatus, disconnect, expectPairing, isPairing, pair } from "./account.js";
import { collectAcorn, collectQuercus, readQuercusFile } from "./collect.js";
import { agree, getSetup, setMode } from "./setup.js";
import { confirmImport, MAX_FILE_BYTES, refreshBadge, setReminder, SITES, syncSite, syncStatus } from "./sync.js";

// Only the RUFREE web app may ask (manifest content_scripts uses the same origin).
const WEB_APP = "https://web.rufree.app";

const openSchool = () => chrome.tabs.create({ url: chrome.runtime.getURL("school.html") }).then(() => ({ ok: true }));
const openWelcome = () => chrome.tabs.create({ url: chrome.runtime.getURL("welcome.html") }).then(() => ({ ok: true }));

// The explanation comes first: nothing works until the member has agreed there.
chrome.runtime.onInstalled.addListener(({ reason }) => {
  if (reason === "install") openWelcome();
});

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

/**
 * A tab on the site, signed in. When the school asks for sign-in the tab ends up on another host: it is
 * brought to the front for the member to sign in there (the extension never sees that page).
 */
async function siteTab(origin) {
  const [existing] = await chrome.tabs.query({ url: `${origin}/*` });
  const tab = existing || (await chrome.tabs.create({ url: origin, active: false }));
  const ready = await loaded(tab.id);
  if (ready.url?.startsWith(`${origin}/`)) return tab.id;
  await chrome.tabs.update(tab.id, { active: true });
  return null;
}

async function onSite(site, func, args = []) {
  const tabId = await siteTab(SITES[site]);
  if (!tabId) return { ok: false, login: true };
  const [result] = await chrome.scripting.executeScript({ target: { tabId }, func, args });
  const data = result?.result;
  if (!data) return { ok: false };
  await recordRead(site, data.trail);
  // 401 on a school page means the session ran out: show that page so the member can sign in.
  if (!data.ok && data.status === 401) {
    await chrome.tabs.update(tabId, { active: true });
    return { ok: false, login: true };
  }
  return data;
}

async function syncNow() {
  let signIn = false;
  for (const [site, origin] of Object.entries(SITES)) {
    const tabId = await siteTab(origin);
    if (tabId) await syncSite(site, tabId, { force: true });
    else signIn = true;
  }
  return { ok: true, signIn };
}

// Visiting a school site is what triggers an update.
chrome.tabs.onUpdated.addListener((tabId, change, tab) => {
  if (change.status !== "complete") return;
  const site = Object.keys(SITES).find((name) => tab.url?.startsWith(`${SITES[name]}/`));
  if (site) syncSite(site, tabId);
});

// So the "not updated for a while" mark can appear without a visit.
chrome.alarms.onAlarm.addListener(() => refreshBadge());
chrome.alarms.get("reminder").then((alarm) => alarm || chrome.alarms.create("reminder", { periodInMinutes: 12 * 60 }));

// What the RUFREE web app may ask.
async function handle(message, tabId) {
  const { agreed, mode } = await getSetup();
  if (message.type === "ping") {
    const records = agreed && tabId !== undefined && (await hasWaiting(tabId));
    return { ok: true, version: chrome.runtime.getManifest().version, ready: agreed, mode, records };
  }
  if (message.type === "welcome") return openWelcome();
  // The browser asks the member to confirm before anything is removed.
  if (message.type === "uninstall") return chrome.management.uninstallSelf({ showConfirmDialog: true }).then(() => ({ ok: true }));
  if (!agreed) return { ok: false, error: "not_agreed" };
  // The web app can only open the page. What is read is chosen there, and the result goes to one tab.
  if (message.type === "school") return openSchool();
  if (message.type === "records") {
    const records = await takeRecords(tabId);
    return records ? { ok: true, records } : { ok: false };
  }
  if (message.type === "confirmed") return mode === "auto" ? confirmImport(message) : { ok: false };
  if (message.type === "pairing") return { ok: true, waiting: mode === "auto" && (await isPairing()) };
  if (message.type === "pair") {
    if (mode !== "auto") return { ok: false, error: "manual_mode" };
    const result = await pair(message.token);
    await refreshBadge();
    return result;
  }
  if (message.type === "acorn") return onSite("acorn", collectAcorn);
  if (message.type === "quercus") return onSite("quercus", collectQuercus);
  if (message.type === "file") return onSite("quercus", readQuercusFile, [message.courseId, String(message.fileId), MAX_FILE_BYTES]);
  return { ok: false };
}

// What only the extension's own pages may ask. A web page can never agree, pick a mode or start a pairing.
async function handleOwn(message) {
  if (message.type === "setup") return getSetup();
  if (message.type === "agree") return agree();
  if (message.type === "mode") return setMode(message.mode).finally(refreshBadge);
  if (message.type === "sync-status") return syncStatus();
  if (message.type === "reminder") return setReminder(message.days);
  if (message.type === "sync-now") return syncNow();
  if (message.type === "activity") return activityLog();
  if (message.type === "clear-activity") return clearActivity().then(() => ({ ok: true }));
  if (message.type === "status") return accountStatus();
  if (message.type === "disconnect") return disconnect().finally(refreshBadge);
  if (message.type === "connect") {
    if ((await getSetup()).mode !== "auto") return { ok: false };
    await expectPairing();
    await chrome.tabs.create({ url: `${WEB_APP}/connect/authorize` });
    return { ok: true };
  }
  return { ok: false };
}

chrome.runtime.onMessage.addListener((message, sender, reply) => {
  if (sender.id !== chrome.runtime.id) return false;
  const own = sender.url?.startsWith(chrome.runtime.getURL(""));
  if (!own && !sender.url?.startsWith(`${WEB_APP}/`)) return false;
  (own ? handleOwn(message || {}) : handle(message || {}, sender.tab?.id)).then(reply, () => reply({ ok: false }));
  return true;
});
