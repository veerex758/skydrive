import { readFileSync, existsSync } from "node:fs";
import { resolve } from "node:path";
import { parseDocument } from "yaml";

const root = resolve(import.meta.dirname, "../..");
const read = (path) => readFileSync(resolve(root, path), "utf8");
const fail = (message) => {
  process.stderr.write("Contract check failed: " + message + "\n");
  process.exitCode = 1;
};

const contract = JSON.parse(read("shared/contracts/task-plan.v1.schema.json"));
const capabilities = contract.properties.steps.items.properties.capability.enum;
const kotlin = read("app/src/main/java/com/skydive/agent/core/TaskPlan.kt");
const planRoute = read("cloud/api/v1/plan.ts");
const openapiDocument = parseDocument(read("cloud/openapi.yaml"), { uniqueKeys: true });
if (openapiDocument.errors.length > 0) {
  fail("OpenAPI YAML is invalid: " + openapiDocument.errors.map((error) => error.message).join("; "));
}
const openapi = openapiDocument.toJS();

const enumBody = kotlin.match(/enum class CapabilityId\s*\{([\s\S]*?)\}/)?.[1] ?? "";
const kotlinCapabilities = enumBody
  .split(",")
  .map((value) => value.trim().replace(/[^A-Z_]/g, ""))
  .filter(Boolean);
const routeCapabilities = [...planRoute.matchAll(/"([A-Z_]+)"/g)]
  .map((match) => match[1])
  .filter((value) => capabilities.includes(value));
const uniqueRouteCapabilities = [...new Set(routeCapabilities)].sort();

if (!existsSync(resolve(root, "shared/contracts/task-plan.v1.schema.json"))) {
  fail("shared task-plan schema is missing");
}
if (JSON.stringify([...capabilities].sort()) !== JSON.stringify([...kotlinCapabilities].sort())) {
  fail("Kotlin CapabilityId enum and shared JSON Schema do not match");
}
if (JSON.stringify([...capabilities].sort()) !== JSON.stringify(uniqueRouteCapabilities)) {
  fail("Cloud planner allowlist and shared JSON Schema do not match");
}

const routePaths = [
  ["/api/v1/health:", "cloud/api/v1/health.ts"],
  ["/api/v1/auth/enroll:", "cloud/api/v1/auth/enroll.ts"],
  ["/api/v1/auth/refresh:", "cloud/api/v1/auth/refresh.ts"],
  ["/api/v1/auth/revoke:", "cloud/api/v1/auth/revoke.ts"],
  ["/api/v1/plan:", "cloud/api/v1/plan.ts"],
  ["/api/v1/coding/run:", "cloud/api/v1/coding/run.ts"],
  ["/api/v1/browser/inspect:", "cloud/api/v1/browser/inspect.ts"],
];
for (const [specPath, sourcePath] of routePaths) {
  const normalizedPath = specPath.slice(0, -1);
  if (!openapi.paths?.[normalizedPath]) fail("OpenAPI is missing " + normalizedPath);
  if (!existsSync(resolve(root, sourcePath))) fail("API implementation is missing " + sourcePath);
}
if (openapi.openapi !== "3.1.0") fail("OpenAPI version must remain 3.1.0");

if (planRoute.includes('requestSchema !== "spacedrive.task-plan.v1"') === false) {
  fail("plan route must enforce the declared request schema version");
}
const codingRoute = read("cloud/api/v1/coding/run.ts");
if (!codingRoute.includes('networkPolicy: "deny-all"') || !codingRoute.includes("persistent: false")) {
  fail("coding runner must isolate network egress and use non-persistent microVMs");
}
if (!codingRoute.includes('SPACEDRIVE_CODING_SANDBOX_ENABLED !== "true"')) {
  fail("coding runner must remain disabled unless explicitly enabled");
}
if (!codingRoute.includes("CODE_RUN_LIMITS.maxOutputBytes")) {
  fail("coding runner must enforce bounded command output");
}
const browserRoute = read("cloud/api/v1/browser/inspect.ts");
if (!browserRoute.includes("SPACEDRIVE_BROWSER_SANDBOX_ENABLED !== \"true\"") ||
    !browserRoute.includes("SPACEDRIVE_BROWSER_SANDBOX_SNAPSHOT_ID") ||
    !browserRoute.includes("networkPolicy: { allow: [validation.hostname] }") ||
    !browserRoute.includes("persistent: false")) {
  fail("browser inspector must be disabled by default, host-restricted and ephemeral");
}
if (contract.properties.steps.maxItems !== 5 || contract.properties.steps.minItems !== 1) {
  fail("shared task-plan schema must bound plan steps to 1..5");
}
const dependencySchema = contract.properties.steps.items.properties.depends_on;
if (dependencySchema?.type !== "array" || dependencySchema.uniqueItems !== true ||
    !planRoute.includes("item.depends_on") || !kotlin.includes("dependsOn")) {
  fail("optional step dependencies must be represented and validated by schema, cloud and Android");
}

if (!process.exitCode) {
  process.stdout.write(
    "Contract checks passed: " + capabilities.length +
    " capabilities and " + routePaths.length + " API routes are aligned.\n"
  );
}
