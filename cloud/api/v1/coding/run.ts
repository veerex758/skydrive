import type { VercelRequest, VercelResponse } from "@vercel/node";
import { randomUUID, createHmac, timingSafeEqual } from "node:crypto";
import { Writable } from "node:stream";
import { Sandbox } from "@vercel/sandbox";
import { getCloudServerConfig, redisCommand, sendError } from "../../../lib/auth.js";
import { CODE_RUN_LIMITS, validateCodeRunRequest } from "../../../lib/coding-contract.js";

const SANDBOX_TIMEOUT_MS = 40_000;
const COMMAND_TIMEOUT_MS = 20_000;
const MAX_RUNS_PER_HOUR = 10;
const ACTIVE_RUN_TTL_SECONDS = 120;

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

    const expected = createHmac("sha256", secret)
      .update(parts[0] + "." + parts[1])
      .digest();
    const supplied = decodeBase64Url(parts[2]);
    if (supplied.length !== expected.length || !timingSafeEqual(supplied, expected)) return null;

    const now = Math.floor(Date.now() / 1000);
    if (claims.iss !== "spacedrive-cloud" || claims.aud !== "spacedrive-android") return null;
    if (typeof claims.sub !== "string" || claims.sub.length < 1 || claims.sub.length > 128) return null;
    if (typeof claims.exp !== "number" || claims.exp <= now) return null;
    if (typeof claims.iat !== "number" || claims.iat > now + 60) return null;
    if (claims.exp - claims.iat > 20 * 60) return null;
    if (typeof claims.scope !== "string" || !claims.scope.split(" ").includes("coding:run")) return null;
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
    if (Buffer.byteLength(raw, "utf8") > CODE_RUN_LIMITS.maxBodyBytes) return null;
    return typeof req.body === "string" ? JSON.parse(req.body) as unknown : req.body;
  } catch {
    return null;
  }
}

async function enforceHourlyLimit(
  sessionId: string,
  config: NonNullable<ReturnType<typeof getCloudServerConfig>>
): Promise<"allowed" | "limited"> {
  const key = "spacedrive:coding:hour:" + encodeURIComponent(sessionId);
  const lua = "local n = redis.call('INCR', KEYS[1]); " +
    "if n == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]); end; return n";
  const count = await redisCommand(config, [
    "EVAL", lua, "1", key, "3600",
  ]);
  if (typeof count !== "number") throw new Error("Coding rate limiter returned an invalid value.");
  return count > MAX_RUNS_PER_HOUR ? "limited" : "allowed";
}

async function acquireRunLock(
  sessionId: string,
  runId: string,
  config: NonNullable<ReturnType<typeof getCloudServerConfig>>
): Promise<boolean> {
  const result = await redisCommand(config, [
    "SET",
    "spacedrive:coding:active:" + encodeURIComponent(sessionId),
    runId,
    "NX",
    "EX",
    ACTIVE_RUN_TTL_SECONDS,
  ]);
  return result === "OK";
}

async function releaseRunLock(
  sessionId: string,
  runId: string,
  config: NonNullable<ReturnType<typeof getCloudServerConfig>>
): Promise<void> {
  const key = "spacedrive:coding:active:" + encodeURIComponent(sessionId);
  const lua = "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]); end; return 0";
  await redisCommand(config, ["EVAL", lua, "1", key, runId]);
}

class BoundedOutput extends Writable {
  private readonly chunks: Buffer[] = [];
  private bytes = 0;
  truncated = false;

  constructor(private readonly limit: number) {
    super({ decodeStrings: true });
  }

  override _write(
    chunk: Buffer | string,
    encoding: BufferEncoding,
    callback: (error?: Error | null) => void
  ): void {
    try {
      const buffer = Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk, encoding);
      const remaining = this.limit - this.bytes;
      const accepted = Math.max(0, Math.min(remaining, buffer.length));
      if (accepted > 0) {
        this.chunks.push(buffer.subarray(0, accepted));
        this.bytes += accepted;
      }
      if (accepted < buffer.length) this.truncated = true;
      callback();
    } catch (error) {
      callback(error instanceof Error ? error : new Error("Output collection failed."));
    }
  }

  toText(): string {
    return Buffer.concat(this.chunks, this.bytes).toString("utf8");
  }
}

function ensureDirectories(files: Array<{ path: string }>): string[] {
  const directories = new Set<string>(["/vercel/sandbox/workspace"]);
  for (const file of files) {
    const parts = file.path.split("/");
    parts.pop();
    let current = "/vercel/sandbox/workspace";
    for (const part of parts) {
      current += "/" + part;
      directories.add(current);
    }
  }
  return [...directories].sort((a, b) => a.length - b.length);
}

export default async function handler(req: VercelRequest, res: VercelResponse) {
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("Pragma", "no-cache");
  res.setHeader("Vary", "Authorization");

  if (req.method !== "POST") {
    res.setHeader("Allow", "POST");
    return sendError(res, 405, "method_not_allowed", "Use POST to execute an approved coding task.");
  }

  if (process.env.SPACEDRIVE_CODING_SANDBOX_ENABLED !== "true") {
    return sendError(res, 503, "coding_sandbox_disabled", "The isolated coding service is not enabled.");
  }

  const config = getCloudServerConfig();
  if (!config) {
    return sendError(res, 503, "service_not_configured", "SpaceDrive device authentication is not configured.");
  }

  const authHeader = req.headers.authorization ?? "";
  const match = /^Bearer ([A-Za-z0-9._-]+)$/.exec(authHeader);
  if (!match) return sendError(res, 401, "unauthorized", "A valid SpaceDrive device token is required.");

  const claims = verifyAccessToken(match[1], config.jwtSecret);
  if (!claims) return sendError(res, 401, "invalid_token", "The token is invalid, expired or lacks coding permission.");

  const body = readRequestBody(req);
  if (body === null) {
    return sendError(res, 413, "request_too_large_or_invalid", "The coding request is invalid or exceeds 112 KiB.");
  }
  const validated = validateCodeRunRequest(body);
  if (!validated.valid) {
    return sendError(res, 400, validated.code, validated.message);
  }

  try {
    const sessionValue = await redisCommand(
      config,
      ["GET", "spacedrive:auth:session:" + (claims.sid as string)]
    );
    if (typeof sessionValue !== "string" || !sessionValue) {
      return sendError(res, 401, "session_revoked", "This device session is no longer active.");
    }
    const session = JSON.parse(sessionValue) as {
      sub?: unknown;
      deviceId?: unknown;
      expiresAt?: unknown;
    };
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
    const rate = await enforceHourlyLimit(claims.sid as string, config);
    if (rate === "limited") {
      res.setHeader("Retry-After", "3600");
      return sendError(res, 429, "rate_limited", "This device has reached its coding-run limit.");
    }
  } catch {
    return sendError(res, 503, "rate_limit_unavailable", "Coding is temporarily unavailable. Try again later.");
  }

  const runId = randomUUID();
  const abortController = new AbortController();
  res.on("close", () => {
    if (!res.writableEnded) abortController.abort();
  });
  let lockAcquired = false;
  let sandbox: Sandbox | undefined;
  const startedAt = Date.now();

  try {
    lockAcquired = await acquireRunLock(claims.sid as string, runId, config);
    if (!lockAcquired) {
      return sendError(res, 409, "run_already_active", "This device already has an active coding run.");
    }

    const request = validated.request;
    sandbox = await Sandbox.create({
      image: request.language === "javascript"
        ? "vercel/sandbox/node:24"
        : "vercel/sandbox/python:3.14",
      resources: { vcpus: 1 },
      timeout: SANDBOX_TIMEOUT_MS,
      networkPolicy: "deny-all",
      persistent: false,
      tags: { app: "spacedrive", purpose: "approved-code-run" },
      signal: abortController.signal,
    });

    for (const directory of ensureDirectories(request.files)) {
      await sandbox.mkDir(directory);
    }
    await sandbox.writeFiles(
      request.files.map((file) => ({
        path: "/vercel/sandbox/workspace/" + file.path,
        content: file.content,
        mode: 0o600,
      }))
    );

    const stdout = new BoundedOutput(CODE_RUN_LIMITS.maxOutputBytes);
    const stderr = new BoundedOutput(CODE_RUN_LIMITS.maxOutputBytes);
    const command = request.language === "javascript" ? "node" : "python3";
    const entrypoint = "/vercel/sandbox/workspace/" + request.entrypoint;
    const result = await sandbox.runCommand({
      cmd: command,
      args: [entrypoint],
      cwd: "/vercel/sandbox/workspace",
      timeoutMs: COMMAND_TIMEOUT_MS,
      signal: abortController.signal,
      stdout,
      stderr,
    });

    return res.status(200).json({
      run_id: runId,
      status: result.exitCode === 0 ? "completed" : "failed",
      language: request.language,
      exit_code: result.exitCode,
      stdout: stdout.toText(),
      stderr: stderr.toText(),
      output_truncated: stdout.truncated || stderr.truncated,
      duration_ms: Date.now() - startedAt,
      network_access: "disabled",
      workspace: "ephemeral",
    });
  } catch {
    if (!abortController.signal.aborted && !res.headersSent) {
      return sendError(res, 502, "sandbox_execution_failed", "The isolated coding run could not be completed.");
    }
  } finally {
    if (sandbox) {
      await sandbox.stop().catch(() => undefined);
    }
    if (lockAcquired) {
      await releaseRunLock(claims.sid as string, runId, config).catch(() => undefined);
    }
  }
}
