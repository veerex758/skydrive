import { createHmac } from "node:crypto";

const secret = process.env.SPACEDRIVE_CLOUD_JWT_SECRET;
const subject = process.argv[2];
const days = Number(process.argv[3] ?? "7");

if (!secret || secret.length < 32) {
  throw new Error("Set SPACEDRIVE_CLOUD_JWT_SECRET to a random secret of at least 32 characters.");
}
if (!subject || subject.length > 128 || !Number.isInteger(days) || days < 1 || days > 30) {
  throw new Error("Usage: node scripts/issue-access-token.mjs <user-or-device-id> [days: 1-30]");
}

const now = Math.floor(Date.now() / 1000);
const encode = (value) => Buffer.from(JSON.stringify(value)).toString("base64url");
const header = encode({ alg: "HS256", typ: "JWT" });
const payload = encode({
  iss: "spacedrive-cloud",
  aud: "spacedrive-android",
  sub: subject,
  scope: "plan:create",
  iat: now,
  exp: now + days * 24 * 60 * 60
});
const signingInput = header + "." + payload;
const signature = createHmac("sha256", secret).update(signingInput).digest("base64url");

process.stdout.write(signingInput + "." + signature + "\n");
