import { createHash, randomBytes } from "node:crypto";

const redisUrl = process.env.SPACEDRIVE_RATE_LIMIT_REDIS_URL;
const redisToken = process.env.SPACEDRIVE_RATE_LIMIT_REDIS_TOKEN;
const subject = process.argv[2];
const lifetimeMinutes = Number(process.argv[3] ?? "15");

if (!redisUrl || !redisToken) {
  throw new Error("Set SPACEDRIVE_RATE_LIMIT_REDIS_URL and SPACEDRIVE_RATE_LIMIT_REDIS_TOKEN on this trusted machine.");
}
const endpoint = new URL(redisUrl);
if (endpoint.protocol !== "https:") {
  throw new Error("The Redis REST endpoint must use HTTPS.");
}
if (!subject || subject.trim().length < 1 || subject.length > 128 ||
    !Number.isInteger(lifetimeMinutes) || lifetimeMinutes < 5 || lifetimeMinutes > 60) {
  throw new Error("Usage: node scripts/create-pairing-code.mjs <owner-or-user-id> [minutes: 5-60]");
}

const code = randomBytes(24).toString("base64url");
const key = "spacedrive:auth:pairing:" +
  createHash("sha256").update(code).digest("hex");
const value = JSON.stringify({
  sub: subject.trim(),
  createdAt: Date.now(),
  scope: "plan:create"
});

const response = await fetch(endpoint.toString(), {
  method: "POST",
  headers: {
    Authorization: "Bearer " + redisToken,
    "Content-Type": "application/json",
    Accept: "application/json"
  },
  body: JSON.stringify(["SET", key, value, "EX", String(lifetimeMinutes * 60), "NX"]),
  signal: AbortSignal.timeout(5000)
});
const payload = await response.json();
if (!response.ok || payload.error || payload.result !== "OK") {
  throw new Error("Could not create a pairing code in Redis. Check the Upstash credentials and try again.");
}

process.stdout.write(
  "SpaceDrive one-time device pairing code (use once; expires in " +
  lifetimeMinutes + " minutes):\n" + code + "\n"
);
