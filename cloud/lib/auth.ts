import type { VercelRequest, VercelResponse } from "@vercel/node";
import { createHash, createHmac, randomUUID } from "node:crypto";

export const ACCESS_TOKEN_TTL_SECONDS = 15 * 60;
export const SESSION_TTL_SECONDS = 90 * 24 * 60 * 60;
export const ISSUER = "spacedrive-cloud";
export const AUDIENCE = "spacedrive-android";

export type CloudServerConfig = {
  jwtSecret: string;
  redisUrl: string;
  redisToken: string;
};

export function getCloudServerConfig(): CloudServerConfig | null {
  const jwtSecret = process.env.SPACEDRIVE_CLOUD_JWT_SECRET;
  const redisUrl = process.env.SPACEDRIVE_RATE_LIMIT_REDIS_URL;
  const redisToken = process.env.SPACEDRIVE_RATE_LIMIT_REDIS_TOKEN;
  if (!jwtSecret || jwtSecret.length < 32 || !redisUrl || !redisToken) return null;
  try {
    if (new URL(redisUrl).protocol !== "https:") return null;
  } catch {
    return null;
  }
  return { jwtSecret, redisUrl, redisToken };
}

export async function redisCommand(
  config: CloudServerConfig,
  command: Array<string | number>
): Promise<unknown> {
  const response = await fetch(config.redisUrl, {
    method: "POST",
    headers: {
      Authorization: "Bearer " + config.redisToken,
      "Content-Type": "application/json",
      Accept: "application/json",
    },
    body: JSON.stringify(command),
    signal: AbortSignal.timeout(5_000),
  });
  const payload = await response.json() as { result?: unknown; error?: string };
  if (!response.ok || payload.error) {
    throw new Error("Cloud session storage is unavailable.");
  }
  return payload.result;
}

export function sha256(value: string): string {
  return createHash("sha256").update(value).digest("hex");
}

export function parseRefreshToken(value: unknown): { sid: string; secret: string } | null {
  if (typeof value !== "string" || value.length > 180) return null;
  const match = /^sd1\.([0-9a-f-]{36})\.([A-Za-z0-9_-]{40,64})$/.exec(value);
  return match ? { sid: match[1], secret: match[2] } : null;
}

export function createAccessToken(
  subject: string,
  sessionId: string,
  deviceId: string,
  secret: string
): string {
  const now = Math.floor(Date.now() / 1000);
  const encode = (value: unknown) => Buffer.from(JSON.stringify(value)).toString("base64url");
  const header = encode({ alg: "HS256", typ: "JWT" });
  const payload = encode({
    iss: ISSUER,
    aud: AUDIENCE,
    sub: subject,
    sid: sessionId,
    device_id: deviceId,
    scope: "plan:create coding:run browser:inspect",
    iat: now,
    exp: now + ACCESS_TOKEN_TTL_SECONDS,
    jti: randomUUID(),
  });
  const signingInput = header + "." + payload;
  const signature = createHmac("sha256", secret).update(signingInput).digest("base64url");
  return signingInput + "." + signature;
}

export function sendError(
  res: VercelResponse,
  status: number,
  code: string,
  message: string
): VercelResponse {
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("Pragma", "no-cache");
  return res.status(status).json({ error: { code, message } });
}

export function readJsonBody(
  req: VercelRequest,
  res: VercelResponse,
  maxBytes = 8 * 1024
): Record<string, unknown> | null {
  const raw = typeof req.body === "string" ? req.body : JSON.stringify(req.body ?? {});
  if (Buffer.byteLength(raw, "utf8") > maxBytes) {
    sendError(res, 413, "request_too_large", "The request body is too large.");
    return null;
  }
  try {
    const parsed: unknown = typeof req.body === "string" ? JSON.parse(req.body) : req.body;
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
      sendError(res, 400, "invalid_json", "The request body must be a JSON object.");
      return null;
    }
    return parsed as Record<string, unknown>;
  } catch {
    sendError(res, 400, "invalid_json", "The request body must be valid JSON.");
    return null;
  }
}

export function clientAddress(req: VercelRequest): string {
  const forwarded = req.headers["x-forwarded-for"];
  const value = Array.isArray(forwarded) ? forwarded[0] : forwarded;
  return (value ?? "unknown").split(",")[0].trim().slice(0, 128) || "unknown";
}
