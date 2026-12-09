// Both languages are in the HTML (lang="zh" / lang="en"); one attribute shows the right one.
export async function initLanguage(toggle) {
  const { language } = await chrome.storage.local.get("language");
  const apply = (value) => {
    document.documentElement.dataset.lang = value;
    document.documentElement.lang = value === "zh" ? "zh-CN" : "en";
    toggle.textContent = value === "zh" ? "English" : "中文";
  };
  apply(language || (navigator.language.startsWith("zh") ? "zh" : "en"));
  toggle.addEventListener("click", async () => {
    const next = document.documentElement.dataset.lang === "zh" ? "en" : "zh";
    apply(next);
    await chrome.storage.local.set({ language: next });
  });
}
