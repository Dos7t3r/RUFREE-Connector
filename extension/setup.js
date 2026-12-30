// What the member agreed to and how they want to use the extension. Nothing is read and no account
// is linked until they have agreed on welcome.html.
import { disconnect } from "./account.js";

// Raise this when what is read, where it goes or who sees it changes: everyone is asked again.
export const CONSENT_VERSION = 2;
const MODES = ["auto", "manual"];

export async function getSetup() {
  const { consent } = await chrome.storage.local.get("consent");
  const { mode } = await chrome.storage.local.get("mode");
  const agreed = consent?.version === CONSENT_VERSION;
  return { ok: true, agreed, mode: agreed && MODES.includes(mode) ? mode : null };
}

export async function agree() {
  await chrome.storage.local.set({ consent: { version: CONSENT_VERSION, at: Date.now() } });
  return getSetup();
}

/** Manual mode keeps no link to the account, so switching to it removes the binding first. */
export async function setMode(mode) {
  if (!MODES.includes(mode) || !(await getSetup()).agreed) return { ok: false };
  if (mode === "manual") {
    if (!(await disconnect()).ok) return { ok: false };
    await chrome.storage.local.remove("pairingUntil");
  }
  await chrome.storage.local.set({ mode });
  return getSetup();
}
