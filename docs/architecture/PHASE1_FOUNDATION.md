# Phase 1 foundation audit and architecture contract

Status is evidence-based. A checked source file is not automatically a verified runtime capability.

## Repository and architecture audit

Repository: veerex758/skydrive
Verified working branch at audit: feature/spacedrive-adaptive-runtime-cloud
Android stack: Kotlin, Jetpack Compose, Room, Android Keystore, LiteRT-LM.
Cloud stack: Vercel TypeScript functions and Upstash Redis REST.

The Android implementation is organized by responsibility within :app:

| Area | Responsibility | Current boundary |
| --- | --- | --- |
| ui | Compose screens and user-facing controls | Calls ViewModel; does not call model or cloud providers directly |
| core | Task models, parser, routing, planning, auth client, task repository and lifecycle | Owns task decisions and API client contracts |
| actions | Approved Android handoffs | Receives validated, user-approved steps |
| data | Room persistence and Keystore encryption | Stores encrypted task, note and settings data |
| model | Model download/import, model lifecycle and device profiling | Manages local model assets and device resource checks |
| cloud/api/v1 | HTTP route handlers | Validates request, session and provider boundary |
| cloud/lib | Shared server auth, Redis transport and response helpers | No Android dependencies |
| shared/contracts | Versioned cross-runtime wire contracts | Defines planner payload and route contract |

The app remains one Gradle module today. Package boundaries are explicit; splitting Gradle modules is deferred until there is a dependency or build-time reason. Avoid moving existing packages as a cosmetic refactor.

## API and data contracts

- cloud/openapi.yaml documents health, device enrollment, refresh, revocation and planning routes.
- shared/contracts/task-plan.v1.schema.json defines the cloud planner output.
- Android PlanParser remains authoritative for allowed arguments and local safety checks.
- The cloud route rejects unsupported request schema versions and validates provider output shape.
- cloud/scripts/check-contracts.mjs verifies capability parity across Kotlin, cloud code and the shared schema.

The gateway is a proposal service. It cannot execute Android actions. Android approval remains per-step and bound to the reviewed operation.

## Security and identity boundaries

- Device enrollment consumes one-time pairing codes.
- Access tokens are short-lived; refresh tokens rotate; remote sessions can be revoked.
- Refresh credentials and local task data use Android Keystore-backed AES-GCM encryption.
- Task creation, step approvals/outcomes, note saves, task deletion, AI routing/consent changes and interrupted-task recovery write encrypted audit events in the same Room transaction as the corresponding data change. The user Clear History operation also deletes these events.
- Provider API credentials, JWT signing secret and Upstash token remain Vercel server-side.
- Cloud planning is opt-in; Automatic mode prefers local inference. The cloud-AI consent grant expires after 30 days and can be revoked sooner in Settings.
- Model output is untrusted and revalidated on the handset before approval.
- Unsupported actions are rejected; there is no general-purpose AccessibilityService or silent screen-capture path.

## Local-first data boundary

Room holds task records, notes and secure settings on the handset. Redis is limited to short-lived pairing/session state and rate limiting; it is not the permanent task database.

Current scope does not include cloud synchronization of user files, a durable cross-device task store, or a conflict-resolution service. Those are explicit Phase 1 gaps until a durable sync store, ownership model, local-file reference format and deterministic conflict policy are implemented. Do not repurpose the Redis database for that purpose.

## Environment separation and deployment evidence

The Vercel spacedrive project has separate Development, Preview and Production targets for the six backend variable names:

- SPACEDRIVE_RATE_LIMIT_REDIS_URL
- SPACEDRIVE_RATE_LIMIT_REDIS_TOKEN
- SPACEDRIVE_AI_COMPLETIONS_URL
- SPACEDRIVE_CLOUD_JWT_SECRET
- SPACEDRIVE_AI_API_KEY
- SPACEDRIVE_AI_MODEL

Values are secrets and are intentionally not copied into repository files or this report.

Observed verification on 17 December 2026:
- Preview deployment spacedrive-n8op5fxaq-victor-35bc.vercel.app: GET /api/v1/health returned HTTP 200, status=ready, Redis=ready, provider configuration=present, providerRequestMade=false.
- Production alias spacedrive-nine.vercel.app: health route returned HTTP 404.
- The current Production deployment was built from feature/spacedrive-device-auth, not the verified adaptive-runtime branch. It predates the health route.
- No Production deploy, alias, domain or environment secret was changed during this audit.

Therefore Preview dependency health is verified. Production API readiness is not. Production remains isolated until its deployment source and endpoint are explicitly approved.

## CI and release

The verified adaptive-runtime branch has a successful Android CI run covering cloud TypeScript, Android unit tests, lint, debug APK, release APK/AAB compilation, artifact checksums and signed-artifact verification. The main branch's older workflow run failed at Android SDK setup (sdkmanager not found); the newer branch uses the Android SDK setup action and passed.

Release signing remains conditional on owner-managed protected GitHub secrets. No keystore or signing secret is stored in the repository. A successful compile without signature verification is not a distributable release.

## Phase 1 exit gates

| Gate | Status | Evidence / remaining work |
| --- | --- | --- |
| Inspect Android app and cloud gateway | Verified | Source and deployed Preview route inspected |
| Define package/module boundaries | Documented | Existing single Android module retained with documented package boundaries |
| API contracts and shared data models | In progress | Versioned OpenAPI/JSON Schema added; contract CI check must pass |
| Separate Dev / Preview / Production | Partial | Vercel targets exist separately; Production endpoint is stale and returns 404 |
| Authentication and device identity | Implemented in source | Live one-time enrollment, refresh rotation, reuse rejection and revocation tests still required |
| Permission framework and audit history | Partial | Per-step approval, 30-day cloud consent expiry and transaction-backed encrypted audit events exist; user-visible audit-event presentation and retention controls remain open |
| Authentication and device identity | Partial | One-time pairing, short-lived tokens and rotation/revocation exist; consumer account registration/login and user-facing multi-device management remain open |
| Local-first data | Partial | Encrypted Room task/note/settings and audit storage exist; file references, durable cross-device sync and conflict resolution remain unimplemented |
| CI and release process | Verified on feature branch | Must re-run after this hardening commit; owner-controlled signing remains a release gate |

Phase 2 must not be declared started until the open Phase 1 exit gates are closed or explicitly descoped by the product owner.
