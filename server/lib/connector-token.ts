import { createHash, randomBytes } from "node:crypto";

// The token the RUFREE Connector extension holds. Sent in its own header: an Authorization header
// would be treated by proxy.ts as a signed-in native client.
export const CONNECTOR_HEADER = "x-rufree-connector";
const TOKEN = /^rfc_[A-Za-z0-9_-]{43}$/;

export function newConnectorToken() {
  return `rfc_${randomBytes(32).toString("base64url")}`;
}

export function connectorTokenHash(token: string) {
  return createHash("sha256").update(token).digest("hex");
}

export function readConnectorToken(request: Request) {
  const token = request.headers.get(CONNECTOR_HEADER)?.trim() || "";
  return TOKEN.test(token) ? token : null;
}
