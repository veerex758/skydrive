import { isIP } from "node:net";

export const BROWSER_LIMITS = {
  maxUrlLength: 2_048,
  maxSnapshotChars: 12_000,
  maxRunsPerHour: 6,
  sandboxTimeoutMs: 50_000,
} as const;

export type BrowserInspectionRequest = {
  schema: "spacedrive.browser-inspect.v1";
  approved: true;
  url: string;
};

export type BrowserInspectionValidation =
  | { valid: true; request: BrowserInspectionRequest; hostname: string }
  | { valid: false; code: string; message: string };

function invalid(code: string, message: string): BrowserInspectionValidation {
  return { valid: false, code, message };
}

export function validateBrowserInspectionRequest(input: unknown): BrowserInspectionValidation {
  if (!input || typeof input !== "object" || Array.isArray(input)) {
    return invalid("invalid_request", "Provide a browser inspection request object.");
  }
  const body = input as Record<string, unknown>;
  if (body.schema !== "spacedrive.browser-inspect.v1") {
    return invalid("unsupported_schema", "Use the spacedrive.browser-inspect.v1 request schema.");
  }
  if (body.approved !== true) {
    return invalid("approval_required", "Explicit approval is required before loading a page in the remote browser.");
  }
  if (typeof body.url !== "string" || body.url.length < 8 || body.url.length > BROWSER_LIMITS.maxUrlLength) {
    return invalid("invalid_url", "The URL must be between 8 and 2,048 characters.");
  }

  let parsed: URL;
  try {
    parsed = new URL(body.url);
  } catch {
    return invalid("invalid_url", "The browser address is not a valid absolute URL.");
  }

  const hostname = parsed.hostname.toLowerCase();
  if (
    parsed.protocol !== "https:" ||
    !hostname ||
    parsed.username ||
    parsed.password ||
    parsed.port && parsed.port !== "443" ||
    parsed.hash ||
    hostname.length > 253 ||
    !hostname.includes(".") ||
    isIP(hostname) !== 0 ||
    hostname === "localhost" ||
    hostname.endsWith(".localhost") ||
    hostname.endsWith(".local") ||
    hostname.endsWith(".internal")
  ) {
    return invalid("unsafe_destination", "Only public HTTPS websites on the standard port are allowed.");
  }

  if (!/^(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$/.test(hostname)) {
    return invalid("unsafe_destination", "The website hostname is not a valid public DNS name.");
  }

  const sensitiveQueryKeys = new Set([
    "access_token", "auth", "authorization", "code", "cookie", "id_token",
    "key", "password", "secret", "session", "state", "token",
  ]);
  for (const key of parsed.searchParams.keys()) {
    if (sensitiveQueryKeys.has(key.toLowerCase())) {
      return invalid("sensitive_url", "URLs containing authentication or session parameters are not accepted.");
    }
  }

  return {
    valid: true,
    request: {
      schema: "spacedrive.browser-inspect.v1",
      approved: true,
      url: parsed.toString(),
    },
    hostname,
  };
}
