// The only place academic records are read from: the member ticks and presses here.
import { DEGREE_ORIGINS, ITEMS, handOver, hasRecords, readRecords } from "./academic.js";
import { initLanguage } from "./i18n.js";
import { getSetup } from "./setup.js";

const $ = (id) => document.getElementById(id);
const boxes = [...document.querySelectorAll("fieldset input")];
const NAMES = {
  programs: ["专业与证书", "Programs and certificates"], history: ["修读记录", "Course history"],
  results: ["课程总评", "Final grades"], assessment: ["学位进度", "Degree progress"],
};
const PROBLEMS = {
  login: ["请在打开的学校页面登录，再回来点读取。读的时候别切走。", "Sign in on the school page that opened, then come back and press Read. Stay on that page while it reads."],
  refresh: ["请先在 Degree Explorer 里重新生成评估，再回来读一次。", "Refresh your assessment in Degree Explorer, then read again."],
  empty: ["学校页面上没有可读的记录。", "The school has no records to read here."],
  permission: ["没有授权 Degree Explorer，这一项没读。", "Degree Explorer was not allowed, so this was not read."],
};
const FAILED = ["没有读到。确认学校网站能打开后再试。", "Nothing could be read. Check the school site and retry."];
let records = null;

function line(item, [zh, en], ok) {
  const row = document.createElement("li");
  if (ok) row.className = "ok";
  for (const [lang, text] of [["zh", `${NAMES[item][0]}：${zh}`], ["en", `${NAMES[item][1]}: ${en}`]]) {
    const span = document.createElement("span");
    span.lang = lang;
    span.textContent = text;
    row.append(span);
  }
  return row;
}

for (const box of boxes) box.addEventListener("change", () => { $("read").disabled = !boxes.some((item) => item.checked); });

$("read").addEventListener("click", async () => {
  const choices = Object.fromEntries(ITEMS.map((item) => [item, boxes.some((box) => box.value === item && box.checked)]));
  // Asked first: the browser only shows the prompt straight from the click.
  const allowed = choices.assessment ? await chrome.permissions.request({ origins: DEGREE_ORIGINS }) : true;
  if (!allowed) choices.assessment = false;
  records = null;
  $("read").disabled = true;
  $("outcome").hidden = true;
  $("busy").hidden = false;
  const tab = await chrome.tabs.getCurrent();
  const read = await readRecords(choices);
  records = read.records;
  if (!allowed) read.problems.assessment = "permission";
  // A sign-in page stays in front; anything else brings the member back here.
  if (!Object.values(read.problems).includes("login")) {
    await chrome.tabs.update(tab.id, { active: true });
    await chrome.windows.update(tab.windowId, { focused: true });
  }
  $("busy").hidden = true;
  $("read").disabled = false;
  $("problems").replaceChildren(...ITEMS.filter((item) => choices[item] || read.problems[item]).map((item) =>
    read.problems[item] ? line(item, PROBLEMS[read.problems[item]] || FAILED) : line(item, ["已读到", "read"], true)));
  $("send").hidden = !hasRecords(records);
  $("sent").hidden = true;
  $("outcome").hidden = false;
});

$("send").addEventListener("click", async () => {
  if (!records) return;
  $("send").hidden = true;
  const held = records;
  records = null;
  await handOver(held, "https://web.rufree.app/connect");
  $("sent").hidden = false;
});

getSetup().then(({ agreed, mode }) => {
  $("need-setup").hidden = Boolean(agreed && mode);
  $("choose").hidden = !(agreed && mode);
});
initLanguage($("language"));
