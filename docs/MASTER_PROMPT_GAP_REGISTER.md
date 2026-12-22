# Master prompt gap register

Last reviewed: 22 December 2026
Branch: feature/spacedrive-next-stage
Specification: SpaceDrive_Complete_Architecture_and_Build_Roadmap.pdf (20 stages).

## Verified in source before this tranche

- Kotlin / Jetpack Compose Android app with Assistant, Tasks, Models, Live Operations, Activity, Coding Workspace and Settings.
- LiteRT-LM local model integration, user-triggered model download/import, SHA-256 verification, adaptive physical-memory budgeting and deterministic low-resource fallback.
- Local-first routing with explicit cloud consent, separate preview/production build configuration, one-time device pairing, short-lived access tokens, refresh rotation and device-session revocation.
- Strict PlanParser allowlist, per-step approval, operation-specific confirmation, cancellation and emergency-stop policy.
- Encrypted Room task/note/settings/audit storage using Android Keystore, plus dedicated Supabase encrypted sync, per-device proof headers, RLS, optimistic versions and conflict resolution.
- Supported Android intents, scoped private file manager, visible CameraX media capture, on-device speech input and offline-voice TTS where installed.
- WorkManager diagnostics and one explicitly approved database-only background action.
- Isolated cloud coding and read-only browser inspection endpoints; both are disabled by default and bounded by request/resource contracts.
- CI workflow builds Android and cloud components and creates checksummed artifacts.
- Hosted Android CI for safety-hardening base d89a74667c8a4e0202766f95b41733792d8bb72b passed run #408. This is base-branch evidence, not validation for the current encryption tranche.

## Added in current uncommitted tranche — CI evidence pending

- Chunked AES-256-GCM encryption at rest for SpaceDrive-managed files using a non-exportable Android Keystore key; each frame is authenticated and the footer detects truncation/reordering.
- Atomic migration of existing plaintext managed files, with the original preserved if encryption or verification fails. Legacy plaintext remains usable with a warning when migration cannot complete; files that fail verification remain visible as unreadable and delete remains available without the Keystore key. If the key is missing, delete unreadable ciphertext before portable-backup restore.
- Imports, text edits, camera captures and diagnostics reports pass through the encrypted-storage boundary before becoming managed files. Reads/exports/portable backups use a temporary plaintext copy that is exposed only after every chunk and the authenticated footer validate.
- Android instrumentation coverage added for multi-chunk encryption, tamper rejection, empty files, managed text storage, migration and cache-file import.

- A single SpaceDriveAgentRuntime task-planning entry point plus a final plan proposal guard.
- Local lexical memory search over bounded recent task, note and user-managed memory records. Private memory is passed only to local inference; the context callback is lazy so Cloud-only mode does not read private memory.
- Dedicated encrypted Room user-memory table with category, create/edit/delete UI and preference sync payloads protected by the existing end-to-end sync key.
- Private-note edit/delete operations with encryption, audit records and encrypted-sync deletion tombstones.
- Step-aware restart recovery: unattempted approvals return to review; attempted steps become UNKNOWN; previous approval hashes are invalidated.
- Optional dependency graph over earlier plan steps; cloud and Android reject forward/duplicate dependency references, approval waits for VERIFIED prerequisites, and external handoffs require explicit user outcome confirmation.
- Unit tests for agent proposal validation, local memory ranking/bounds, restart recovery and the Cloud-only/no-local-memory-read guarantee.
- Cloud tests for JWT integrity/claims/TTL, unique token IDs, refresh-token parsing, body-size handling, coding/browser request validation and Supabase migration security.
- CI change scopes release signing secrets to protected main steps; feature-branch CI must not receive the upload key.

## CI evidence

- Previous commit 7ec20582ca6d65642bf4ee9d703dc37adbde6670, run #292, completed successfully. It passed cloud checks, Android unit tests, lint, debug APK, release APK/AAB, environment isolation, signed artifact verification, checksum generation and artifact upload. This is evidence for that commit only, not for the current uncommitted tranche.
- The safety-hardening base passed GitHub Actions run #408. The current managed-file encryption tranche has not yet passed GitHub Actions; local Java/Android SDK/Gradle are not available in this workspace.
- Cloud checks for the new tranche have been run locally and passed: TypeScript typecheck, capability/API contract, Supabase migration/RLS security, coding sandbox, browser request validation and auth token/request tests.
- Workflow YAML parsing and the protected-signing boundary have been checked locally.

## Open or externally blocked gates

| Requirement | Current state | Evidence still required |
| --- | --- | --- |
| Durable multi-step task engine | Ordered dependencies, per-step approval, a WorkManager local-note action, restart reconciliation and pause/resume for not-yet-started approved local-note work now exist. The current pause path intentionally excludes attempted operations and external-app handoffs. | Generalize durable checkpoints, pause/resume and idempotency to more operation types; add Room/WorkManager instrumentation for partial runs, process death, user cancellation, retry, duplicate enqueue and uncertain outcomes. |
| User account lifecycle | Supabase email signup/sign-in, password-recovery email request, paired device registration/revocation and encrypted sync exist. | Configure/verify the project recovery redirect and native callback flow, then run end-to-end signup, password recovery, multi-device and session-expiry tests against a non-production project. |
| AI provider runtime | Configurable OpenAI-compatible cloud planning and local LiteRT-LM exist. | Deployed non-production gateway health check and authorized provider-generation test. |
| Android device control | Supported API/intent handoffs only. No generic AccessibilityService, notification reader, screen scraping or silent capture. | Decide any additional platform capabilities only after explicit permission/product-policy design; do not bypass OS restrictions. |
| Files and backup | Managed files now use chunked AES-256-GCM encryption at rest under a non-exportable Android Keystore key; imports, edits, captures and diagnostics use the encrypted store, and existing plaintext files migrate atomically on listing/access. Portable file/app-data backups remain passphrase-encrypted. | Current tranche still needs exact-commit CI, physical large-file/storage/export acceptance, key invalidation/reinstall review, sensitive-folder controls and a recovery strategy for account/device state. Account credentials and audit history remain excluded from app-data backup. |
| Camera/media and voice | Visible CameraX capture, user-started speech recognition, offline TTS when available. | Physical prompt, recording stop, audio focus, on-device speech package and file playback tests. |
| Background execution | WorkManager diagnostics and a database-only note write now support explicit pause/resume while the approved step is queued and not attempted. The worker re-checks the persisted parent/step state before execution. | Doze/reboot/process-death, foreground notification, scheduler recovery, concurrent-worker race, low-storage and resource-limit tests. |
| Coding engine | Isolated Vercel Sandbox code execution exists behind a disabled-by-default feature flag. | Provision isolated sandbox in preview, verify quotas/cancellation/network denial, then perform authorized sandbox tests. |
| Browser automation | Read-only public URL inspection exists behind a disabled-by-default feature flag. | Provision browser snapshot in preview and test redirects, DNS rebinding/SSRF edge cases, session revocation and cancellation. |
| Integration ecosystem | No third-party OAuth integration catalogue or live providers claimed as connected. | Owner-configured OAuth app registrations, exact scopes/redirect URIs, provider-specific permission and revocation tests. |
| Security/privacy | Core local/cloud data boundary and RLS migration tests exist. | Full independent threat model, device encryption/reinstall, key rotation/deletion, log redaction and privacy review. |
| Release | Prior artifact run was signed and verified; new workflow scopes signing to protected main. | Run updated CI, verify feature branch unsigned output, then verify signed artifacts only on protected main. Play policy, store listing, support and staged rollout remain open. |
| Physical acceptance | CI cannot prove hardware behavior. | Install exact artifact on Infinix X6525D and record device profile, model performance, offline behavior, camera/voice, battery/thermal, storage, process-death and recovery evidence. |

## Current release rule

A green CI build alone is not launch approval. The supplied blueprint requires appropriate runtime/device evidence, policy/privacy review, accessible UI checks, security review, documentation and evidence for the exact build being released. Production deployment remains isolated until separately approved.
