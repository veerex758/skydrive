import assert from "node:assert/strict";
import { createHmac } from "node:crypto";
import {
  ACCESS_TOKEN_TTL_SECONDS,
  AUDIENCE,
  ISSUER,
  createAccessToken,
  parseRefreshToken,
  readJsonBody,
  sha256,
} from "../lib/auth.ts";

const subject = "spacedrive-test-user";
const sessionId = "4a3af1c8-2d93-4f98-a0c3-7e9e6b6c2f11";
const deviceId = "b8e9b16b-63f6-4a86-b0a5-20f6b0403a2f";
const signingSecret = "test-only-secret-with-more-than-thirty-two-characters";

const token = createAccessToken(subject, sessionId, deviceId, signingSecret);
const parts = token.split(".");
assert.equal(parts.length, 3, "access token must use the compact JWT shape");

const decode = (value) => JSON.parse(Buffer.from(value, "base64url").toString("utf8"));
const header = decode(parts[0]);
const claims = decode(parts[1]);
assert.deepEqual(header, { alg: "HS256", typ: "JWT" });
assert.equal(claims.iss, ISSUER);
assert.equal(claims.aud, AUDIENCE);
assert.equal(claims.sub, subject);
assert.equal(claims.sid, sessionId);
assert.equal(claims.device_id, deviceId);
assert.equal(claims.scope, "plan:create coding:run browser:inspect");
assert.equal(claims.exp - claims.iat, ACCESS_TOKEN_TTL_SECONDS);
assert.match(claims.jti, /^[0-9a-f-]{36}$/i);

const expectedSignature = createHmac("sha256", signingSecret)
  .update(parts[0] + "." + parts[1])
  .digest();
const suppliedSignature = Buffer.from(parts[2], "base64url");
assert.equal(suppliedSignature.length, expectedSignature.length);
assert.deepEqual(suppliedSignature, expectedSignature, "JWT signature must verify with the configured key");
const wrongSignature = createHmac("sha256", "different-test-secret")
  .update(parts[0] + "." + parts[1])
  .digest();
assert.notDeepEqual(suppliedSignature, wrongSignature, "a different signing key must not validate");

const secondToken = createAccessToken(subject, sessionId, deviceId, signingSecret);
assert.notEqual(decode(secondToken.split(".")[1]).jti, claims.jti, "each access token needs a unique jti");

const refreshSecret = "A".repeat(43);
const validRefresh = "sd1." + sessionId + "." + refreshSecret;
assert.deepEqual(parseRefreshToken(validRefresh), { sid: sessionId, secret: refreshSecret });
for (const invalid of [
  "",
  "sd1.invalid." + refreshSecret,
  "sd1." + sessionId + ".short",
  "sd1." + sessionId + "." + "A".repeat(65),
  "sd1." + sessionId + "." + refreshSecret + ".extra",
  "sd1." + "x".repeat(36) + "." + refreshSecret,
]) {
  assert.equal(parseRefreshToken(invalid), null, "invalid refresh token must be rejected");
}
assert.equal(sha256("same-input"), sha256("same-input"));
assert.notEqual(sha256("same-input"), sha256("different-input"));

let responseStatus = 0;
let responsePayload = null;
const response = {
  setHeader() { return this; },
  status(code) { responseStatus = code; return this; },
  json(value) { responsePayload = value; return this; },
};
const parsedBody = readJsonBody({ body: '{"schema":"spacedrive.test.v1"}' }, response);
assert.deepEqual(parsedBody, { schema: "spacedrive.test.v1" });

responseStatus = 0;
responsePayload = null;
const rejectedBody = readJsonBody({ body: "x".repeat(10) }, response, 4);
assert.equal(rejectedBody, null);
assert.equal(responseStatus, 413);
assert.equal(responsePayload.error.code, "request_too_large");

process.stdout.write("Authentication token and request-contract tests passed.\n");
