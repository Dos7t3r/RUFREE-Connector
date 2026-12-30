// A separate, one-use link. An ordinary web message can ask for a task, but
// only the extension's own popup can claim it. No data on window.postMessage.
(() => {
  const channel = "rufree-utm-task-v1";
  const purpose = /^(?:course-history|(?:results|timetable)-(?:missing|existing))$/;
  const guid = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i;
  if (window !== top || location.origin !== "https://web.rufree.app") return;
  let job;

  function finish(error, data) {
    const current = job;
    if (!current) return;
    job = null;
    clearTimeout(current.timer);
    current.claim?.({ ok: false });
    current.port.postMessage({ id: current.id, stage: "done", error, data });
    current.port.close();
  }

  function active() {
    if (job && (Date.now() >= job.expires || location.href !== job.page)) finish("expired");
    return job;
  }

  function deliver() {
    if (active()?.phase === "held" && document.visibilityState === "visible") {
      job.phase = "returning";
      job.port.postMessage({ id: job.id, stage: "return" });
    }
  }
  document.addEventListener("visibilitychange", deliver);
  window.addEventListener("pagehide", () => finish("cancelled"));
  window.addEventListener("message", event => {
    if (event.source !== window || event.origin !== location.origin || event.data?.channel !== channel ||
        event.ports.length !== 1 || !["/connect", "/utm/explore"].includes(location.pathname) ||
        document.visibilityState !== "visible" || !navigator.userActivation?.isActive) return;
    const [port] = event.ports;
    const timer = setTimeout(() => port.close(), 3000);
    port.onmessage = ({ data }) => {
      clearTimeout(timer);
      begin(port, data);
    };
  });
  function begin(port, msg) {
    if (![msg?.account, msg?.id].every(v => typeof v === "string" && guid.test(v)) ||
        typeof msg.purpose !== "string" || !purpose.test(msg.purpose) ||
        msg.consent !== "read-" + msg.purpose + "-once-v1") return port.close();
    if (active()) {
      port.postMessage({ id: msg.id, stage: "done", error: "busy" });
      port.close();
      return;
    }
    const current = job = {
      id: msg.id, account: msg.account, purpose: msg.purpose, port, page: location.href,
      phase: "waiting", expires: Date.now() + 120_000, timer: setTimeout(() => finish("expired"), 120_000),
    };
    port.onmessage = ({ data }) => {
      if (active() !== current || data?.id !== current.id) return;
      if (data.action === "cancel") return finish("cancelled");
      if (data.action === "accept" && current.phase === "returning") {
        if (document.visibilityState !== "visible") return finish("cancelled");
        return finish(null, current.data);
      }
      if (data.action !== "allow" || current.phase !== "checking") return;
      current.phase = "reading";
      current.claim({ ok: true });
      current.claim = null;
    };
    port.postMessage({ id: current.id, stage: "ready" });
  }

  chrome.runtime.onMessage.addListener((msg, sender, reply) => {
    if (sender.id !== chrome.runtime.id || sender.url !== chrome.runtime.getURL("popup.html") ||
        sender.tab || msg?.channel !== channel || !active()) return false;
    const { id, purpose, account, phase } = job;
    if (msg.action === "inspect" && phase === "waiting") {
      reply({ id, purpose, account });
    } else if (msg.id === id && msg.purpose === purpose && msg.account === account) {
      if (msg.action === "claim" && phase === "waiting") {
        job.phase = "checking";
        job.claim = reply;
        job.port.postMessage({ id, stage: "check" });
        return true;
      }
      if (msg.action === "deliver" && phase === "reading") {
        job.phase = "held";
        job.data = msg.data;
        if (!job.data) finish("unreadable");
        else deliver();
        reply({ ok: true });
      }
    }
    return false;
  });
})();
