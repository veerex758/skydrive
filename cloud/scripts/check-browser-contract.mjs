import assert from "node:assert/strict";
import { validateBrowserInspectionRequest } from "../lib/browser-contract.ts";

const valid = (url) => ({
  schema: "spacedrive.browser-inspect.v1",
  approved: true,
  url,
});

assert.equal(validateBrowserInspectionRequest(valid("https://example.com/docs")).valid, true);
assert.equal(validateBrowserInspectionRequest(valid("https://news.example.co.uk?q=space")).valid, true);

for (const url of [
  "http://example.com",
  "https://user:password@example.com",
  "https://127.0.0.1",
  "https://localhost",
  "https://host.local",
  "https://internal.internal",
  "https://example.com:8443",
  "https://example.com/path#fragment",
  "https://example.com/?access_token=abc",
  "https://example.com/?code=oauth-code",
  "https://example.com/?session=abc",
]) {
  assert.equal(validateBrowserInspectionRequest(valid(url)).valid, false, "reject " + url);
}

assert.equal(
  validateBrowserInspectionRequest({ ...valid("https://example.com"), approved: false }).valid,
  false
);
assert.equal(
  validateBrowserInspectionRequest(valid("https://exa_mple.com")).valid,
  false
);
assert.equal(
  validateBrowserInspectionRequest(valid("https://" + "a".repeat(2048) + ".com")).valid,
  false
);
process.stdout.write("Browser inspection contract tests passed.\n");
