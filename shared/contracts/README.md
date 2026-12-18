# Shared contracts

task-plan.v1.schema.json is the versioned wire contract for planner output.

- Kotlin CapabilityId and PlanParser remain the final on-device validation boundary.
- The cloud planner has a matching allowlist and validates provider output before responding.
- Android sends schema: "spacedrive.task-plan.v1"; the gateway rejects unknown versions.
- Optional step dependencies use a zero-based depends_on array. Values must reference earlier steps only; the gateway and Android parser enforce the dynamic bound and reject cycles/forward references.
- A breaking contract change must use a new versioned schema and a deliberate compatibility window. Do not silently mutate v1.

Run npm run contract:check from cloud/ to verify capability parity and API route inventory.
