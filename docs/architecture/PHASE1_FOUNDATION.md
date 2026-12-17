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
- supabase/migrations/20261217000100_spacedrive_foundation.sql defines isolated user/device/session, encrypted sync, conflict, file-reference and append-only audit storage with per-user RLS.
- cloud/scripts/check-spacedrive-migration.mjs runs the migration against PGlite and verifies account profile creation, RLS isolation, device ownership, compare-and-swap writes, conflict resolution and session-token hash privacy.

The gateway is a proposal service. It cannot execute Android actions. Android approval remains per-step and bound to the reviewed operation.

## Security and identity boundaries

- Device enrollment consumes one-time pairing codes.
- Access tokens are short-lived; refresh tokens rotate; remote sessions can be revoked.
- Refresh credentials and local task data use Android Keystore-backed AES-GCM encryption.
- Supabase account tokens are stored only inside the existing Android Keystore-encrypted settings store; passwords are never persisted. The APK accepts only a public anon/publishable key and rejects a Supabase service-role key. The key is supplied at Android build time through GitHub Actions repository variables.
- Task creation, step approvals/outcomes, note saves, task deletion, AI routing/consent changes and interrupted-task recovery write encrypted audit events in the same Room transaction as the corresponding data change. The user Clear History operation also deletes these events.
- Provider API credentials, JWT signing secret and Upstash token remain Vercel server-side.
- Cloud planning is opt-in; Automatic mode prefers local inference. The cloud-AI consent grant expires after 30 days and can be revoked sooner in Settings.
- Model output is untrusted and revalidated on the handset before approval.
- Unsupported actions are rejected; there is no general-purpose AccessibilityService or silent screen-capture path.

## Local-first data boundary

Room holds task records, notes and secure settings on the handset. Redis is limited to short-lived pairing/session state and rate limiting; it is not the permanent task database.

The dedicated Supabase project is provisioned and healthy (project ref sagwweyogrygxdwwzofy, eu-west-1), and its foundation migration is applied. The schema defines per-user encrypted sync, device ownership, opaque file references, append-only audit history and compare-and-swap conflict resolution. Every protected data request now requires an unexpired per-device proof header in addition to the Supabase Auth JWT; only the SHA-256 proof hash is stored, and revocation immediately blocks row reads and writes. The Android account client creates and persists the per-device proof inside the Keystore-encrypted settings store and sends it on protected requests. The Android sync adapter and cross-device user key envelope still need implementation. Do not repurpose Redis for permanent user data.

## Environment separation and deployment evidence

The Vercel spacedrive project has separate Development, Preview and Production targets for the six backend variable names. The Android debug build reads only Preview gateway/Supabase values, while the Android release build reads only Production values. When no Production endpoint is configured, cloud AI is disabled in the release APK rather than pointed at Preview. CI inspects the generated BuildConfig files to prove Preview values do not leak into release builds.

The Vercel project has separate Development, Preview and Production targets for these six backend variable names:

- SPACEDRIVE_RATE_LIMIT_REDIS_URL
- SPACEDRIVE_RATE_LIMIT_REDIS_TOKEN
- SPACEDRIVE_AI_COMPLETIONS_URL
- SPACEDRIVE_CLOUD_JWT_SECRET
- SPACEDRIVE_AI_API_KEY
- SPACEDRIVE_AI_MODEL

Values are secrets and are intentionally not copied into repository files or this report.

Observed verification on 17 December 2026:
- Latest Preview deployment spacedrive-4zp8tt65g-victor-35bc.vercel.app for the Phase 1 branch: GET /api/v1/health returned HTTP 200, status=ready, Redis=ready, provider configuration=present, providerRequestMade=false; GET /api/v1/plan returned 405 with Allow: POST.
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
| Inspect Android app and cloud gateway | Verified | Existing source, workflows, Vercel deployments and Preview health route inspected |
| Define package/module boundaries | Documented | Single Gradle app retained; UI/core/actions/data/model boundaries and cloud/shared boundaries documented |
| API contracts and shared data models | Verified locally | OpenAPI + versioned task-plan JSON Schema; 9 Android/cloud capabilities and 5 routes pass contract checks |
| Separate Dev / Preview / Production | Partial | Vercel environment scopes exist; the existing Preview health endpoint passes, but the current Production alias returns 404 and the new PR has no verified Preview deployment yet |
| Authentication and device identity | Implemented; handset E2E pending | Email signup/login, encrypted Auth session, device proof rotation/headers, listing and immediate server-side revocation are wired; user signup and two-device verification remain |
| Permission framework and audit history | Implemented locally | Per-step approvals, 30-day cloud-consent expiry, encrypted transactional audit records and Activity history are implemented; user-facing retention controls and all capability-specific scopes remain future hardening |
| Local-first data | Live schema applied; sync partial | Seven RLS tables, pgcrypto-backed per-device proof, immediate revocation, version-checked sync and conflict resolution pass PGlite tests; Android sync adapter and cross-device key envelope remain open |
| CI and release process | Verified on last published commit | Full Android tests, lint, APK/AAB assembly, signed-artifact verification and checksums passed; the new migration test has been added to CI and must pass on the next run |

### Live provisioning blocker

The selected Victor Supabase organization is at its free-project limit (two active projects). Creation of a new `spacedrive-core` project was rejected. Existing Commerce and ProofPort projects were not paused, deleted or modified, and the Aivanta project was not reused. The migration is checked into the repository and passes a local PostgreSQL-compatible test, but it has **not** been applied to a live Supabase project. No Supabase credentials were added to Vercel or the Android build.

The dedicated project is now available. Remaining live checks are user-driven signup/login, device registration on the handset, multi-device revocation and eventual encrypted two-device sync. SpaceDrive data must remain separate from Commerce, ProofPort and Aivanta.

Production has not been redeployed or modified. Its current health route still needs an approved rollout of the current cloud gateway after Preview verification. Release APKs remain cloud-disabled until Production endpoint and Supabase values are explicitly configured.

Phase 2 must not be declared started until these live database, account-authentication and Preview/Production verification gates are closed or explicitly descoped by the product owner.
