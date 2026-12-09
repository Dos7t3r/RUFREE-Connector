import { initLanguage } from "./i18n.js";

const $ = (id) => document.getElementById(id);
const ask = (message) => chrome.runtime.sendMessage(message);
let choosing = false;

// Everything is drawn from what the extension has stored, so reopening the page lands on the same step.
async function show() {
  const { agreed, mode } = await ask({ type: "setup" });
  const step = !agreed ? "read" : !mode || choosing ? "mode" : "done";
  const order = ["read", "mode", "done"];
  for (const name of order) $(`step-${name}`).hidden = name !== step;
  for (const item of document.querySelectorAll(".steps li")) item.classList.toggle("is-reached", order.indexOf(item.dataset.step) <= order.indexOf(step));
  if (step !== "done") return;
  const account = mode === "auto" ? await ask({ type: "status" }) : null;
  $("done-link").hidden = !(mode === "auto" && !account.connected);
  $("done-linked").hidden = !account?.connected;
  $("done-manual").hidden = mode !== "manual";
  $("account-name").textContent = account?.name || "";
}

$("agree-box").addEventListener("change", (event) => { $("agree").disabled = !event.target.checked; });
$("agree").addEventListener("click", async () => { await ask({ type: "agree" }); show(); });
for (const button of document.querySelectorAll("[data-mode]")) {
  button.addEventListener("click", async () => {
    const result = await ask({ type: "mode", mode: button.dataset.mode });
    choosing = false;
    await show();
    $("problem").hidden = result.ok;
  });
}
$("change").addEventListener("click", () => { choosing = true; $("problem").hidden = true; show(); });
$("connect").addEventListener("click", () => ask({ type: "connect" }));
// Allowing on the web page stores the account; update this page when that happens.
chrome.storage.onChanged.addListener((changes) => { if (changes.account) show(); });

initLanguage($("language"));
show();
