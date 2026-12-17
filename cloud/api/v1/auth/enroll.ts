import type { VercelRequest, VercelResponse } from "@vercel/node";
import { randomBytes, randomUUID } from "node:crypto";
import {
  clientAddress,
  createAccessToken,
  getCloudServerConfig,
  readJsonBody,
  redisCommand,
  sendError,
  sha256,
  SESSION_TTL_SECONDS,
} from "../../../lib/auth.js";

const ATTEMPT_LIMIT_SCRIPT =
  "local n = redis.call('INCR', KEYS[1]); " +
  "if n == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]); end; return n";

const CONSUME_PAIRING_CODE_SCRIPT = [
  "local raw = redis.call('GET', KEYS[1]);",
  "if not raw then return '' end;",
  "local ok, pairing = pcall(cjson.decode, raw);",
  "if not ok or type(pairing.sub) ~= 'string' or string.len(pairing.sub) < 1 or string.len(pairing.sub) > 128 then return '' end;",
  "local session = cjson.decode(ARGV[1]);",
  "session.sub = pairing.sub;",
  "redis.call('SET', KEYS[2], cjson.encode(session), 'EX', ARGV[2]);",
  "redis.call('DEL', KEYS[1]);",
  "return pairing.sub;",
].join(" ");

function validDeviceId(value: unknown): value is string {
  return typeof value === "string" &&
    /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
}

export default async function handler(req: VercelRequest, res: VercelResponse) {
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("Pragma", "no-cache");

  if (req.method !== "POST") {
    res.setHeader("Allow", "POST");
    return sendError(res, 405, "method_not_allowed", "Use POST to pair a device.");
  }

  const config = getCloudServerConfig();
  if (!config) {
    return sendError(res, 503, "service_not_configured", "SpaceDrive device authentication is not configured.");
  }

  const body = readJsonBody(req, res);
  if (!body) return;

  const pairingCode = body.pairing_code;
  const deviceId = body.device_id;
  const deviceName = body.device_name;

  if (typeof pairingCode !== "string" || !/^[A-Za-z0-9_-]{32,64}$/.test(pairingCode)) {
    return sendError(res, 400, "invalid_pairing_code", "Enter a valid one-time SpaceDrive pairing code.");
  }
  if (!validDeviceId(deviceId)) {
    return sendError(res, 400, "invalid_device_id", "The device identifier is invalid.");
  }
  if (typeof deviceName !== "string" || deviceName.trim().length < 1 || deviceName.length > 80) {
    return sendError(res, 400, "invalid_device_name", "The device name must be between 1 and 80 characters.");
  }

  try {
    const ip = clientAddress(req);
    const attemptKey = "spacedrive:auth:pair-attempt:" + sha256(ip || "unknown");
    const attempts = await redisCommand(config, [
      "EVAL", ATTEMPT_LIMIT_SCRIPT, "1", attemptKey, "3600",
    ]);
    if (typeof attempts === "number" && attempts > 10) {
      res.setHeader("Retry-After", "3600");
      return sendError(res, 429, "pairing_rate_limited", "Too many pairing attempts. Try again later.");
    }

    const sessionId = randomUUID();
    const refreshSecret = randomBytes(32).toString("base64url");
    const refreshToken = "sd1." + sessionId + "." + refreshSecret;
    const now = Date.now();
    const session = {
      sub: "",
      deviceId,
      deviceName: deviceName.trim(),
      refreshHash: sha256(refreshSecret),
      createdAt: now,
      lastUsedAt: now,
      expiresAt: now + SESSION_TTL_SECONDS * 1000,
    };
    const consumedSubject = await redisCommand(config, [
      "EVAL",
      CONSUME_PAIRING_CODE_SCRIPT,
      "2",
      "spacedrive:auth:pairing:" + sha256(pairingCode),
      "spacedrive:auth:session:" + sessionId,
      JSON.stringify(session),
      String(SESSION_TTL_SECONDS),
    ]);

    if (typeof consumedSubject !== "string" || consumedSubject.length < 1 || consumedSubject.length > 128) {
      return sendError(res, 401, "pairing_code_invalid_or_used", "This pairing code is invalid, expired or already used.");
    }

    const accessToken = createAccessToken(consumedSubject, sessionId, deviceId, config.jwtSecret);
    return res.status(200).json({
      token_type: "Bearer",
      access_token: accessToken,
      refresh_token: refreshToken,
      expires_in: 900,
      device_id: deviceId,
      session_id: sessionId,
    });
  } catch {
    return sendError(res, 503, "auth_storage_unavailable", "Device pairing is temporarily unavailable.");
  }
}
