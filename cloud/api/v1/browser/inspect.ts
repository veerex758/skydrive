import type { VercelRequest, VercelResponse } from "@vercel/node";
import { randomUUID, createHmac, timingSafeEqual } from "node:crypto";
import { createAgentBrowserSandbox, runAgentBrowserCommand } from "@agent-browser/sandbox/vercel";
import { BROWSER_LIMITS, validateBrowserInspectionRequest } from "../../../lib/browser-contract.js";
import { getCloudServerConfig, redisCommand, sendError } from "../../../lib/auth.js";

type AccessClaims = {
  sub?: unknown;
  iss?: unknown;
  aud?: unknown;
  exp?: unknown;
  iat?: unknown;
  scope?: unknown;
  sid?: unknown;
  device_id?: unknown;
};

function decodeBase64Url(value: string): Buffer {
  return Buffer.from(value.replace(/-/g, "+").replace(/_/g, "/"), "base64");
}

function verifyAccessToken(token: string, secret: string): AccessClaims | null {
  const parts = token.split(".");
  if (parts.length !== 3) return null;

  try {
    const header = JSON.parse(decodeBase64Url(parts[0]).toString("utf8")) as { alg?: string };
    const claims = JSON.parse(decodeBase64Url(parts[1]).toString("utf8")) as AccessClaims;
    if (header.alg !== "HS256") return null;

    const expected = createHmac("sha256", secret).update(parts[0] + "." + parts[1]).digest();
    const supplied = decodeBase64Url(parts[2]);
    if (supplied.length !== expected.length || !timingSafeEqual(expected, supplied)) return null;

    const now = Math.floor(Date.now() / 1000);
    if (claims.iss !== "spacedrive-cloud" || claims.aud !== "spacedrive-android") return null;
    if (typeof claims.sub !== "string" || claims.sub.length < 1 || claims.sub.length > 128) return null;
    if (typeof claims.exp !== "number" || claims.exp <= now) return null;
    if (typeof claims.iat !== "number" || claims.iat > now + 60 || claims.exp - claims.iat > 20 * 60) return null;
    if (typeof claims.scope !== "string" || !claims.scope.split(" ").includes("browser:inspect")) return null;
    if (typeof claims.sid !== "string" || !/^[0-9a-f-]{36}$/i.test(claims.sid)) return null;
    if (typeof claims.device_id !== "string" || claims.device_id.length < 1 || claims.device_id.length > 80) return null;
    return claims;
  } catch {
    return null;
  }
}

function readRequestBody(req: VercelRequest): unknown | null {
  try {
    const raw = typeof req.body === "string" ? req.body : JSON.stringify(req.body ?? {});
    if (Buffer.byteLength(raw, "utf8") > BROWSER_LIMITS.maxUrlLength + 256) return null;
    return typeof req.body === "string" ? JSON.parse(req.body) as unknown : req.body;
  } catch {
    return null;
  }
}

async function enforceHourlyLimit(sessionId: string, config: NonNullable<ReturnType<typeof getCloudServerConfig>>): Promise<boolean> {
  const key = "spacedrive:browser:hour:" + encodeURIComponent(sessionId);
  const lua = "local n = redis.call('INCR', KEYS[1]); if n == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]); end; return n";
  const count = await redisCommand(config, ["EVAL", lua, "1", key, "3600"]);
  if (typeof count !== "number") throw new Error("Browser rate limiter returned an invalid value.");
  return count <= BROWSER_LIMITS.maxRunsPerHour;
}

async function acquireLock(sessionId: string, runId: string, config: NonNullable<ReturnType<typeof getCloudServerConfig>>): Promise<boolean> {
  const result = await redisCommand(config, [
    "SET", "spacedrive:browser:active:" + encodeURIComponent(sessionId), runId, "NX", "EX", "90",
  ]);
  return result === "OK";
}

async function releaseLock(sessionId: string, runId: string, config: NonNullable<ReturnType<typeof getCloudServerConfig>>): Promise<void> {
  const key = "spacedrive:browser:active:" + encodeURIComponent(sessionId);
  const lua = "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]); end; return 0";
  await redisCommand(config, ["EVAL", lua, "1", key, runId]);
}

export default async function handler(req: VercelRequest, res: VercelResponse) {
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("Pragma", "no-cache");
  res.setHeader("Vary", "Authorization");

  if (req.method !== "POST") {
    res.setHeader("Allow", "POST");
    return sendError(res, 405, "method_not_allowed", "Use POST to inspect a public website.");
  }

  if (process.env.SPACEDRIVE_BROWSER_SANDBOX_ENABLED !== "true") {
    return sendError(res, 503, "browser_sandbox_disabled", "The isolated browser service is not enabled.");
  }
  const snapshotId = process.env.SPACEDRIVE_BROWSER_SANDBOX_SNAPSHOT_ID;
  if (!snapshotId || snapshotId.length > 256) {
    return sendError(res, 503, "browser_snapshot_missing", "The isolated browser runtime has not been provisioned.");
  }

  const config = getCloudServerConfig();
  if (!config) return sendError(res, 503, "service_not_configured", "SpaceDrive device authentication is not configured.");

  const authHeader = req.headers.authorization ?? "";
  const match = /^Bearer ([A-Za-z0-9._-]+)$/.exec(authHeader);
  if (!match) return sendError(res, 401, "unauthorized", "A valid SpaceDrive device token is required.");
  const claims = verifyAccessToken(match[1], config.jwtSecret);
  if (!claims) return sendError(res, 401, "invalid_token", "The token is invalid, expired or lacks browser inspection permission.");

  const body = readRequestBody(req);
  if (body === null) return sendError(res, 413, "request_too_large_or_invalid", "The browser inspection request is invalid or too large.");
  const validation = validateBrowserInspectionRequest(body);
  if (!validation.valid) return sendError(res, 400, validation.code, validation.message);

  try {
    const sessionValue = await redisCommand(config, ["GET", "spacedrive:auth:session:" + (claims.sid as string)]);
    if (typeof sessionValue !== "string" || !sessionValue) {
      return sendError(res, 401, "session_revoked", "This device session is no longer active.");
    }
    const session = JSON.parse(sessionValue) as { sub?: unknown; deviceId?: unknown; expiresAt?: unknown };
    if (
      session.sub !== claims.sub ||
      session.deviceId !== claims.device_id ||
      typeof session.expiresAt !== "number" ||
      session.expiresAt <= Date.now()
    ) {
      return sendError(res, 401, "session_revoked", "This device session is no longer active.");
    }
  } catch {
    return sendError(res, 503, "auth_storage_unavailable", "SpaceDrive could not verify this device session.");
  }

  try {
    if (!(await enforceHourlyLimit(claims.sid as string, config))) {
      res.setHeader("Retry-After", "3600");
      return sendError(res, 429, "rate_limited", "This device has reached its public-page inspection limit.");
    }
  } catch {
    return sendError(res, 503, "rate_limit_unavailable", "Browser inspection is temporarily unavailable.");
  }

  const runId = randomUUID();
  let lockAcquired = false;
  let sandbox: Awaited<ReturnType<typeof createAgentBrowserSandbox>> | undefined;
  const abortController = new AbortController();
  res.on("close", () => {
    if (!res.writableEnded) abortController.abort();
  });

  try {
    lockAcquired = await acquireLock(claims.sid as string, runId, config);
    if (!lockAcquired) return sendError(res, 409, "run_already_active", "This device already has an active browser inspection.");

    sandbox = await createAgentBrowserSandbox({
      snapshotId,
      bootstrap: false,
      timeout: BROWSER_LIMITS.sandboxTimeoutMs,
      createOptions: {
        timeout: BROWSER_LIMITS.sandboxTimeoutMs,
        persistent: false,
        networkPolicy: { allow: [validation.hostname] },
        tags: { app: "spacedrive", purpose: "read-only-browser-inspection" },
        signal: abortController.signal,
      },
    });

    if (abortController.signal.aborted) return;

    const open = await runAgentBrowserCommand(sandbox, ["open", validation.request.url], { json: false });
    if (open.exitCode !== 0) throw new Error("The approved page could not be opened.");
    if (abortController.signal.aborted) return;

    const snapshot = await runAgentBrowserCommand(sandbox, ["snapshot", "-i", "-c"], { json: false });
    if (snapshot.exitCode !== 0) throw new Error("The browser could not read the approved page.");
    if (abortController.signal.aborted) return;

    const content = snapshot.stdout.slice(0, BROWSER_LIMITS.maxSnapshotChars);
    return res.status(200).json({
      run_id: runId,
      status: "completed",
      requested_host: validation.hostname,
      snapshot: content,
      truncated: snapshot.stdout.length > BROWSER_LIMITS.maxSnapshotChars,
      network_policy: "only the exact requested HTTPS host is allowed",
      authentication: "none",
      persistence: "ephemeral",
    });
  } catch {
    if (!abortController.signal.aborted && !res.headersSent) {
      return sendError(res, 502, "browser_inspection_failed", "The isolated browser could not complete this page inspection.");
    }
  } finally {
    if (sandbox) await sandbox.stop().catch(() => undefined);
    if (lockAcquired) await releaseLock(claims.sid as string, runId, config).catch(() => undefined);
  }
}
