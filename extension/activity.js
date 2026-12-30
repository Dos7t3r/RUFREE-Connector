import { initLanguage } from "./i18n.js";

const $ = (id) => document.getElementById(id);
const ask = (message) => chrome.runtime.sendMessage(message);

// Both languages are drawn as in the HTML files; text is always set with textContent.
const both = (zh, en) => {
  const fragment = document.createDocumentFragment();
  for (const [lang, text] of [["zh", zh], ["en", en]]) {
    const span = document.createElement("span");
    span.lang = lang;
    span.textContent = text;
    fragment.append(span);
  }
  return fragment;
};
const SITES = { acorn: "ACORN", quercus: "Quercus", degree: "Degree Explorer" };

function entryNode(entry) {
  const item = document.createElement("li");
  const head = document.createElement("strong");
  const title = document.createElement("span");
  const when = document.createElement("time");
  when.textContent = new Date(entry.at).toLocaleString(document.documentElement.lang);
  if (entry.kind === "read") {
    const site = SITES[entry.site] || entry.site;
    title.append(both(`读取 ${site}（只读）`, `Read from ${site} (GET only)`));
    head.append(title, when);
    const list = document.createElement("ul");
    for (const { path, count } of entry.requests) {
      const row = document.createElement("li");
      const code = document.createElement("code");
      code.textContent = path;
      const times = document.createElement("span");
      times.textContent = count > 1 ? `× ${count}` : "";
      row.append(code, times);
      list.append(row);
    }
    item.append(head, list);
  } else {
    title.append(both("上传到 RUFREE", "Sent to RUFREE"));
    head.append(title, when);
    const line = document.createElement("code");
    line.textContent = `/api/connector/sync/${entry.endpoint} · ${entry.detail}`;
    item.append(head, line);
  }
  return item;
}

async function show() {
  const entries = await ask({ type: "activity" });
  $("entries").replaceChildren(...entries.map(entryNode));
  $("empty").hidden = entries.length > 0;
  $("clear").hidden = entries.length === 0;
}

$("clear").addEventListener("click", async () => { await ask({ type: "clear-activity" }); show(); });
chrome.storage.onChanged.addListener((changes) => { if (changes.activity) show(); });
// Dates follow the chosen language.
initLanguage($("language")).then(show);
$("language").addEventListener("click", () => setTimeout(show));
