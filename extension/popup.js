import { initLanguage } from "./i18n.js";

const $ = (id) => document.getElementById(id);
const ask = (message) => chrome.runtime.sendMessage(message);

async function show() {
  const { agreed, mode } = await ask({ type: "setup" });
  const account = mode === "auto" ? await ask({ type: "status" }) : null;
  const state = !agreed || !mode ? "new" : mode === "manual" ? "manual" : account.connected ? "linked" : "unlinked";
  for (const name of ["new", "unlinked", "linked", "manual"]) $(`state-${name}`).hidden = name !== state;
  $("account-name").textContent = account?.name || "";
  $("setup").hidden = state !== "new";
  $("connect").hidden = state !== "unlinked";
  const sync = await ask({ type: "sync-status" });
  const note = state === "linked" ? sync.attention : null;
  for (const name of ["confirm", "timetable", "stale"]) $(`note-${name}`).hidden = note !== name;
  $("review").hidden = note !== "confirm" && note !== "timetable";
  $("sync").hidden = state !== "linked" || note === "confirm";
  $("sync").disabled = sync.syncing;
  $("import").hidden = state !== "manual";
  $("school").hidden = state === "new";
  $("disconnect").hidden = state !== "linked";
  $("last").hidden = !sync.lastSuccess;
  $("last-when").textContent = sync.lastSuccess ? new Date(sync.lastSuccess).toLocaleDateString(document.documentElement.lang, { month: "short", day: "numeric" }) : "";
  $("reminder").value = String(sync.reminderDays);
}

const openWelcome = () => chrome.tabs.create({ url: chrome.runtime.getURL("welcome.html") });
$("school").addEventListener("click", () => chrome.tabs.create({ url: chrome.runtime.getURL("school.html") }));
$("setup").addEventListener("click", openWelcome);
$("about").addEventListener("click", openWelcome);
$("activity").addEventListener("click", () => chrome.tabs.create({ url: chrome.runtime.getURL("activity.html") }));
$("connect").addEventListener("click", () => ask({ type: "connect" }));
$("disconnect").addEventListener("click", async () => {
  const result = await ask({ type: "disconnect" });
  $("problem").hidden = result.ok;
  show();
});
$("reminder").addEventListener("change", async (event) => {
  await ask({ type: "reminder", days: Number(event.target.value) });
  show();
});
$("sync").addEventListener("click", async () => {
  $("sync").disabled = true;
  await ask({ type: "sync-now" });
  show();
});
$("remove").addEventListener("click", async () => {
  await ask({ type: "disconnect" }).catch(() => {});
  chrome.management.uninstallSelf({ showConfirmDialog: true });
});

// Dates follow the chosen language, so draw again after switching.
initLanguage($("language")).then(show);
$("language").addEventListener("click", () => setTimeout(show));
