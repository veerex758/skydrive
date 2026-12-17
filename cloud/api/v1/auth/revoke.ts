import type { VercelRequest, VercelResponse } from "@vercel/node";
import {
  getCloudServerConfig,
  parseRefreshToken,
  readJsonBody,
  redisCommand,
  sendError,
  sha256,
} from "../../../lib/auth.js";

const REVOKE_SESSION_SCRIPT = [
  "local raw = redis.call('GET', KEYS[1]);",
  "if not raw then return 1 end;",
  "local ok, session = pcall(cjson.decode, raw);",
  "if not ok then return 0 end;",
  "if session.refreshHash ~= ARGV[1] then return -1 end;",
  "redis.call('DEL', KEYS[1]);",
  "return 1;",
].join(" ");

export default async function handler(req: VercelRequest, res: VercelResponse) {
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("Pragma", "no-cache");

  if (req.method !== "POST") {
    res.setHeader("Allow", "POST");
    return sendError(res, 405, "method_not_allowed", "Use POST to revoke a device session.");
  }

  const config = getCloudServerConfig();
  if (!config) {
    return sendError(res, 503, "service_not_configured", "SpaceDrive device authentication is not configured.");
  }

  const body = readJsonBody(req, res);
  if (!body) return;
  const parsed = parseRefreshToken(body.refresh_token);
  if (!parsed) return sendError(res, 400, "invalid_refresh_token", "The refresh token is invalid.");

  try {
    const result = await redisCommand(config, [
      "EVAL",
      REVOKE_SESSION_SCRIPT,
      "1",
      "spacedrive:auth:session:" + parsed.sid,
      sha256(parsed.secret),
    ]);
    if (result === -1) {
      return sendError(res, 401, "refresh_token_mismatch", "The refresh token no longer matches this device session.");
    }
    if (result === 0) {
      return sendError(res, 503, "session_record_invalid", "The device session record is invalid and could not be safely revoked.");
    }
    return res.status(200).json({ revoked: true });
  } catch {
    return sendError(res, 503, "auth_storage_unavailable", "The device session could not be revoked. Try again when online.");
  }
}
