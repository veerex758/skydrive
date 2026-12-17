import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getCloudServerConfig, redisCommand, sendError } from "../../lib/auth.js";

function isHttpsEndpoint(value: string | undefined): boolean {
  if (!value) return false;
  try {
    return new URL(value).protocol === "https:";
  } catch {
    return false;
  }
}

export default async function handler(req: VercelRequest, res: VercelResponse) {
  res.setHeader("Cache-Control", "no-store");
  res.setHeader("Pragma", "no-cache");

  if (req.method !== "GET") {
    res.setHeader("Allow", "GET");
    return sendError(res, 405, "method_not_allowed", "Use GET for the cloud health check.");
  }

  const config = getCloudServerConfig();
  const providerKey = process.env.SPACEDRIVE_AI_API_KEY;
  const providerModel = process.env.SPACEDRIVE_AI_MODEL;
  const providerUrl = process.env.SPACEDRIVE_AI_COMPLETIONS_URL;

  if (!config || !providerKey || !providerModel || !isHttpsEndpoint(providerUrl)) {
    return sendError(res, 503, "service_not_configured", "SpaceDrive cloud service configuration is incomplete.");
  }

  try {
    const ping = await redisCommand(config, ["PING"]);
    if (ping !== "PONG") {
      return sendError(res, 503, "rate_limit_storage_unavailable", "SpaceDrive cloud storage did not pass its health check.");
    }

    // This deliberately does not call the model provider or consume provider credits.
    return res.status(200).json({
      status: "ready",
      checks: {
        gateway: "ready",
        rateLimitStorage: "ready",
        providerConfiguration: "present",
      },
      providerRequestMade: false,
    });
  } catch {
    return sendError(res, 503, "cloud_dependency_unavailable", "SpaceDrive cloud dependencies are temporarily unavailable.");
  }
}
