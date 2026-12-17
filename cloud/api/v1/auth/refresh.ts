import type { VercelRequest, VercelResponse } from "@vercel/node";
import { randomBytes } from "node:crypto";
import {
  createAccessToken,
  getCloudServerConfig,
  parseRefreshToken,
  readJsonBody,
  redisCommand,
  sendError,
  sha256,
} from "../../../lib/auth.js";

const ROTATE_REFRESH_TOKEN_SCRIPT = [
  "local raw = redis.call('GET', KEYS[1]);",
  "if not raw then return '' end;",
  "local ok, session = pcall(cjson.decode, raw);",
  "if not ok or session.refreshHash ~= ARGV[1] then return '' end;",
  "local now = tonumber(ARGV[3]);",
  "if type(session.expiresAt) ~= 'number' or session.expiresAt <= now then redis.call('DEL', KEYS[1]); return '' end;",
  "session.refreshHash = ARGV[2];",
  "session.lastUsedAt = now;",
  "local ttl = math.floor((session.expiresAt - now) / 1000);",
  "if ttl < 1 then redis.call('DEL', KEYS[1]); return '' end;",
  "redis.call('SET', KEYS[1], cjson.encode(session), 'EX', ttl);",
  "return cjson.encode(session);",
].join(" ");

export default async function handler(req: VercelRequest, res: VercelResponse) {
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("Pragma", "no-cache");

  if (req.method !== "POST") {
    res.setHeader("Allow", "POST");
    return sendError(res, 405, "method_not_allowed", "Use POST to refresh a device session.");
  }

  const config = getCloudServerConfig();
  if (!config) {
    return sendError(res, 503, "service_not_configured", "SpaceDrive device authentication is not configured.");
  }

  const body = readJsonBody(req, res);
  if (!body) return;
  const parsed = parseRefreshToken(body.refresh_token);
  if (!parsed) return sendError(res, 400, "invalid_refresh_token", "The refresh token is invalid.");

  const nextSecret = randomBytes(32).toString("base64url");
  const nextRefreshToken = "sd1." + parsed.sid + "." + nextSecret;

  try {
    const rawSession = await redisCommand(config, [
      "EVAL",
      ROTATE_REFRESH_TOKEN_SCRIPT,
      "1",
      "spacedrive:auth:session:" + parsed.sid,
      sha256(parsed.secret),
      sha256(nextSecret),
      String(Date.now()),
    ]);
    if (typeof rawSession !== "string" || !rawSession) {
      return sendError(res, 401, "session_expired_or_revoked", "This SpaceDrive device session has expired or been revoked. Pair the device again.");
    }

    const session = JSON.parse(rawSession) as {
      sub?: unknown;
      deviceId?: unknown;
      expiresAt?: unknown;
    };
    if (
      typeof session.sub !== "string" ||
      typeof session.deviceId !== "string" ||
      typeof session.expiresAt !== "number"
    ) {
      return sendError(res, 401, "invalid_session", "The SpaceDrive device session is invalid. Pair the device again.");
    }

    const accessToken = createAccessToken(session.sub, parsed.sid, session.deviceId, config.jwtSecret);
    return res.status(200).json({
      token_type: "Bearer",
      access_token: accessToken,
      refresh_token: nextRefreshToken,
      expires_in: 900,
      device_id: session.deviceId,
      session_id: parsed.sid,
    });
  } catch {
    return sendError(res, 503, "auth_storage_unavailable", "Token refresh is temporarily unavailable.");
  }
}
