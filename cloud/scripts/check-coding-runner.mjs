import assert from "node:assert/strict";
import { validateCodeRunRequest } from "../lib/coding-contract.ts";

const validJavaScript = {
  schema: "spacedrive.code-run.v1",
  approved: true,
  language: "javascript",
  entrypoint: "src/main.mjs",
  files: [
    { path: "src/main.mjs", content: "console.log('hello')\n" },
    { path: "data/input.json", content: "{\"value\":4}" },
  ],
};

assert.equal(validateCodeRunRequest(validJavaScript).valid, true);

const validPython = {
  schema: "spacedrive.code-run.v1",
  approved: true,
  language: "python",
  entrypoint: "main.py",
  files: [{ path: "main.py", content: "print(2 + 2)\n" }],
};
assert.equal(validateCodeRunRequest(validPython).valid, true);

for (const path of ["../main.js", "/main.js", "src\\main.js", ".env", "src/.secret.js", "node_modules/x.js"]) {
  const candidate = { ...validJavaScript, entrypoint: path, files: [{ path, content: "x" }] };
  assert.equal(validateCodeRunRequest(candidate).valid, false, "reject path: " + path);
}

assert.equal(
  validateCodeRunRequest({ ...validJavaScript, approved: false }).valid,
  false,
  "requires explicit approval"
);
assert.equal(
  validateCodeRunRequest({ ...validJavaScript, entrypoint: "src/missing.mjs" }).valid,
  false,
  "entrypoint must exist"
);
assert.equal(
  validateCodeRunRequest({ ...validJavaScript, files: [
    { path: "main.js", content: "x" },
    { path: "MAIN.JS", content: "y" },
  ] }).valid,
  false,
  "reject case-insensitive duplicate paths"
);
assert.equal(
  validateCodeRunRequest({ ...validJavaScript, files: [
    { path: "main.js", content: "x".repeat(16 * 1024 + 1) },
  ], entrypoint: "main.js" }).valid,
  false,
  "per-file byte limit"
);
assert.equal(
  validateCodeRunRequest({ ...validJavaScript, language: "python" }).valid,
  false,
  "runtime extension must match"
);
assert.equal(
  validateCodeRunRequest({ ...validJavaScript, files: [
    ...Array.from({ length: 21 }, (_, i) => ({ path: `src/${i}.mjs`, content: "x" })),
  ] }).valid,
  false,
  "file count is bounded"
);

process.stdout.write("Coding-run contract tests passed.\n");
