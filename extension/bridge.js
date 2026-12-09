// Runs on the RUFREE web app only: passes its requests to the extension and the answers back.
window.addEventListener("message", async (event) => {
  if (event.source !== window || event.origin !== location.origin) return;
  const request = event.data;
  if (request?.channel !== "rufree-school-connect" || request.direction !== "request") return;
  const { id, type, courseId, fileId, token, share, handled, timetableOnly, assignments } = request;
  let result;
  try {
    result = await chrome.runtime.sendMessage({ type, courseId, fileId, token, share, handled, timetableOnly, assignments });
  } catch {
    result = { ok: false };
  }
  window.postMessage({ channel: "rufree-school-connect", direction: "response", id, result }, location.origin);
});
