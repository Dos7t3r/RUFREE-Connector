// The link between this browser and one RUFREE account. The token can only do what /api/connector
// allows, never leaves the extension again, and is dropped as soon as the server stops accepting it.
const ME = "https://web.rufree.app/api/connector/me";
const PAIRING_MS = 10 * 60 * 1000;

const call = (token, method = "GET") =>
  fetch(ME, { method, headers: { "x-rufree-connector": token }, credentials: "omit", cache: "no-store" });

export const savedAccount = async () => (await chrome.storage.local.get("account")).account || null;
const saved = savedAccount;
// What was confirmed and sent belongs to one binding.
const forgetSync = async () => {
  await chrome.storage.local.remove("sync");
  await chrome.storage.local.remove("relink");
};

/** Set only when the member presses Connect in the popup. */
export async function expectPairing() {
  await chrome.storage.local.set({ pairingUntil: Date.now() + PAIRING_MS });
}

export async function isPairing() {
  const { pairingUntil } = await chrome.storage.local.get("pairingUntil");
  return typeof pairingUntil === "number" && Date.now() < pairingUntil;
}

/** Accepts a token from the web app, once, and only while the member is waiting for it. */
export async function pair(token) {
  if (typeof token !== "string" || !(await isPairing())) return { ok: false, error: "not_waiting" };
  await chrome.storage.local.remove("pairingUntil");
  const response = await call(token);
  if (!response.ok) return { ok: false, error: `http_${response.status}` };
  const { name } = await response.json();
  const previous = await saved();
  if (previous) await call(previous.token, "DELETE").catch(() => {});
  await forgetSync();
  await chrome.storage.local.set({ account: { token, name } });
  return { ok: true, name };
}

export async function accountStatus() {
  const account = await saved();
  if (!account) return { ok: true, connected: false };
  const response = await call(account.token).catch(() => null);
  if (response?.status === 401) {
    await chrome.storage.local.remove("account");
    await forgetSync();
    await chrome.storage.local.set({ relink: true });
    return { ok: true, connected: false };
  }
  return { ok: true, connected: true, name: account.name };
}

/** Removes the binding on the server first, so a failure leaves it visible here to retry. */
export async function disconnect() {
  const account = await saved();
  if (!account) return { ok: true };
  const response = await call(account.token, "DELETE");
  if (!response.ok && response.status !== 401) return { ok: false };
  await chrome.storage.local.remove("account");
  await forgetSync();
  return { ok: true };
}
