# SpaceDrive roadmap and acceptance status

A task is complete only when code, tests and appropriate evidence exist.

## Foundation and runtime
- [x] Native Compose shell: Assistant, Tasks, Models, Activity, Settings
- [x] Graphite & Field light/dark theme
- [x] LiteRT-LM dependency and runtime owner
- [x] User-triggered model download with progress, cancel, SHA-256 verification and private storage
- [x] Model remove/unload lifecycle, context-aware adaptive memory budgeting, low-memory fallback and monitored initialization
- [x] Android document-picker import for an existing SHA-256-verified Qwen3 model
- [x] Actual device diagnostics and in-app benchmark routine
- [x] Local-first routing policy: Automatic, Local only and Cloud only
- [x] Deterministic lightweight fallback for five unambiguous requests when the full local model is unavailable
- [x] Cloud opt-in setting and encrypted access-token storage
- [x] Password-recovery email request through Supabase Auth with validated address and non-enumerating success message
- [ ] Confirm Supabase recovery Site URL/redirect allowlist and implement/test the native-app recovery callback before claiming full reset completion
- [x] Optional HTTPS cloud gateway with server-side provider key, signed beta token validation and fail-closed per-device rate limiting
- [x] Confirm the six expected encrypted Vercel environment-variable entries exist (secret values were not decrypted)
- [x] Existing Production plan/auth endpoint routing responds with expected method/auth/input-validation status codes (route reachability only, not successful provider inference)
- [ ] Deploy the latest consolidated cloud source to the intended Vercel project and confirm its root directory, production branch and deployment commit
- [x] Implement a no-cost `/api/v1/health` check for server configuration and Upstash Redis PING without calling the AI provider
- [ ] Deploy the health route to the intended Vercel Production project and verify a successful Redis PING response
- [ ] Add durable account-based token issuance/refresh and subscription entitlements before public access
- [ ] Run model import, adaptive selection, load and benchmark on Infinix X6525D after installing the new build
- [ ] Physically verify onboarding, permission centre, Android handoffs, offline behavior and process-death recovery on the Infinix

## Planner and control
- [x] Typed task plan, strict bounded JSON parser and capability allowlist
- [x] Per-step review, medium-risk operation-specific confirmation and plan revision binding
- [x] Open Android Settings, prepare dialer without calling, and open HTTPS links
- [x] Launch an explicitly supported app package only
- [x] Compose email drafts without sending
- [x] Create calendar event drafts requiring user save
- [x] Prepare Clock alarm handoffs requiring user confirmation
- [x] Open Maps search handoffs after user approval
- [x] Encrypted local private notes
- [x] Cancellation and no-replay uncertain recovery
- [ ] Device tests for each handoff, app availability and process death
- [ ] Capability availability diagnostics from real target apps on the Infinix

## Privacy and persistence
- [x] Room task and note history
- [x] Android Keystore AES-GCM encryption for task content, plans, notes, settings and cloud access tokens
- [x] Clear history control
- [x] Explicit cloud permission; gateway sends only current task request text
- [x] No accessibility or screen capture permission
- [ ] Room migration tests and physical-device encryption/reinstall tests
- [ ] Full privacy policy, support contact and Play Data safety review

## Verification and performance
- [x] Unit tests for allowlist, malformed/unsafe plan rejection and approval hash invariance
- [x] Unit tests for local-first routing and explicit cloud-consent behavior
- [x] Parser tests for supported-app, email, calendar, alarm and Maps request validation
- [x] CI passed cloud type-check, unit tests, Android lint, debug APK, release APK/AAB compilation, checksums and artifact upload on `84bc7a8ef247cf31c2c32eb9697c1ddb5209a01f` (run `49971967943`); signing verification was skipped because release secrets are absent
- [ ] Infinix cold launch, model load, latency, app PSS, available RAM, thermal and battery measurements
- [ ] Airplane-mode inference after the model is installed
- [ ] End-to-end tests for every approved Android intent on the target phone
- [ ] Security review of downloaded model integrity and Keystore lifecycle
- [ ] Multi-device Android compatibility review across entry, budget, mid-range and high-RAM devices
- [ ] Verify the no-cost cloud health route after deployment; separately test a real paired-device plan request with an explicitly authorized provider call

## Commercial release
- [x] Conditional release signing configuration that reads owner-supplied secrets only
- [x] Release APK and Android App Bundle build jobs
- [x] Artifact SHA-256 checksums
- [ ] Owner configures a private upload keystore and protected CI secrets
- [ ] Signed AAB/APK verification and Google Play developer/policy review
- [ ] Store listing, privacy policy, support and staged rollout


## Unified runtime and local memory increment

- [x] Route task creation through one SpaceDriveAgentRuntime entry point.
- [x] Run a final proposal guard after provider parsing; reject duplicate identifiers, oversized steps and any proposal that arrives approved or already executed.
- [x] Search the latest 100 local tasks and 100 encrypted private notes using a bounded, local-only ranking index.
- [x] Add relevant memory excerpts to local-model prompts as explicitly untrusted data.
- [x] Add a separate user-managed encrypted memory collection for preferences, projects, facts and instructions.
- [x] Add create/edit/delete controls and synchronize memory as client-encrypted Supabase preference records with conflict/deletion tombstones.
- [x] Add a passphrase-encrypted application-data backup for tasks, private notes and saved memories; restore uses new IDs, encrypted local storage and sync-dirty metadata, and resets in-flight approvals.
- [x] Keep local memory out of cloud planning requests; cloud receives only the current user task request.
- [x] Add private-note editing and deletion with encrypted persistence, audit events and sync tombstones.
- [x] Reconcile every interrupted task on app restart: unattempted approvals return to review; attempted operations become UNKNOWN and require outcome verification.
- [x] Add a persisted pause/resume path for queued approved local-note work; keep approval hashes intact while paused and require re-review after restart.
- [x] Add unit tests for memory ranking/bounds, plan proposal guards and task recovery outcomes.
- [x] Add optional dependency references to the plan contract; validate earlier-step ordering and reject forward references.
- [x] Block approval until dependencies reach VERIFIED; HANDOFF_OPENED remains incomplete until the user confirms the external outcome.
- [x] Keep the parent task in NEEDS_REVIEW after an external-app handoff; only verified or explicitly rejected steps may resolve the task as completed/rejected.
- [x] Add explicit pause/resume for queued, approved local-note background work; preserve the approval hash while paused, cancel the unique worker, and re-queue only the same approved step after resume.
- [ ] Generalize pause/resume, durable checkpoints, idempotency and compensation across all eligible operation types.
- [x] Record user-confirmed handoff outcomes in encrypted task history and audit events.
- [x] Add a user-editable preferences, project context, facts and instructions collection separate from notes and task history.
- [ ] Add generalized durable pause/resume, idempotency keys and compensation/recovery for every eligible operation.

## Phase 2 interaction and operations slice

- [x] User-started Android on-device speech-to-text. Transcripts populate the request field and require review before submission. No online speech fallback is used.
- [x] CameraX camera preview and explicit photo/video capture, with microphone audio disabled by default and a separate microphone permission.
- [x] WorkManager-backed device-diagnostics job with persistent scheduling, progress, cancellation and an app-private report.
- [x] Persisted pause/resume for approved local-note background work with approval-hash retention, worker cancellation, state-gated resume and restart-to-review safety.
- [x] Live Operations screen showing worker state and recent task history.
- [x] User-selected document import into SpaceDrive private storage with a strict 50 MB limit and safe file-name handling.
- [x] Private file listing, rename, delete and user-selected export for SpaceDrive-owned media, reports and imported documents.
- [x] Search file names and bounded TXT/Markdown/CSV content without broad storage permission.
- [x] Create/edit TXT, Markdown and CSV documents with a strict 1 MB UTF-8 limit and atomic replacement where supported.
- [x] Move private files between the app-managed media, operations and imported buckets without overwriting a destination file.
- [x] Passphrase-encrypted backup/restore for managed media, diagnostics and imported files, with AES-256-GCM authentication, 600,000-iteration PBKDF2-HMAC-SHA256, path traversal protection, 200-file/50-MB-per-file/250-MB-total limits and collision-safe restore.
- [ ] Full application-data backup/restore for Room tasks, notes, saved memories and recovery envelopes; sensitive-folder controls and encryption-at-rest for imported media also remain open.
- [ ] Physical acceptance on the Infinix X6525D: camera/microphone prompts, offline speech pack, media capture/playback, large-file rejection, SAF export, text edit/search/move, WorkManager recovery and process-death handling.
- [ ] The complete durable agent task runner, coding sandbox, browser automation, OAuth integration ecosystem and release readiness remain open.

- [x] Spoken task summaries through Android TextToSpeech when a matching installed offline voice is available; explicit speak/stop control, no online voice fallback.
- [ ] Physical-device voice language, voice availability, audio focus and interrupt behavior validation.


## Phase 1 — distribution and security hardening (One-Go branch)

- [x] Keep device control constrained to the typed capability allowlist, reviewed per-step handoffs and operation-hash approval.
- [x] Keep AccessibilityService, overlays, screen capture, notification reading and broad package/storage permissions out of the Android manifest.
- [x] JSON-encode local request and memory input; JSON-encode current task text sent to cloud.
- [x] Reject undeclared planner root/step fields and validate request/response types against the bounded v1 contract on Android and cloud.
- [x] Add prompt-injection and unknown-field regression tests to the Android/cloud verification suites.
- [x] Document the Play distribution boundary, permission purpose and pre-submission gates in PHASE1_DISTRIBUTION_SECURITY.md.
- [ ] Confirm the new branch passes hosted Android unit and emulator CI.
- [ ] Complete physical permission-denial/revocation, handoff and process-death acceptance on target devices.
- [ ] Publish and link the real privacy policy; complete Data safety declarations and the in-app plus external account-deletion paths.
- [ ] Configure owner-held upload signing secrets and verify signed AAB/APK; complete Play Console review.

## Phase 2 — reliable intelligence hardening (One-Go branch)

- [x] Preserve local-first routing, explicit expiring cloud consent, validated-internet checks and deterministic offline fallback.
- [x] Keep cloud-only planning from reading or transmitting local memory.
- [x] Improve local memory ranking with Unicode normalization, capped term frequency, document-frequency weighting, title/phrase weighting and duplicate-ID protection.
- [x] Serialize retrieved private memory as data-only prompt context.
- [x] Expand Android benchmark reporting with sampled battery range and percentage-point change; label battery telemetry as coarse.
- [x] Document routing, low-memory behavior, offline procedure and benchmark acceptance protocol in PHASE2_RELIABLE_INTELLIGENCE.md.
- [ ] Pass hosted Android unit, lint, emulator and release-build verification for this exact branch.
- [ ] Capture physical Infinix model load, RAM/PSS, latency, battery, thermal and sustained-run evidence.
- [ ] Pass Airplane Mode local inference/fallback and network failure tests on the handset.
- [ ] Verify a live paired-device request plus cloud revocation and rate-limit behavior against the intended deployed environment.
- [ ] Validate at least one additional physical RAM/ABI tier before claiming broad device compatibility.


## Phase 2 and Phase 3 engineering increment — current branch

- [x] Avoid cloud readiness probes in Local only and Automatic-without-consent modes.
- [x] Defer cloud readiness checks until local inference has failed on an Automatic local-first route.
- [x] Add offline/no-consent/local-first/cloud-only fallback routing regression tests.
- [x] Add Android fuel-gauge diagnostics for remaining energy, charge counter, current and charge status, with unsupported values marked unavailable.
- [x] Keep fuel-gauge data caveats explicit; measurements are not app-only power attribution.
- [x] Add a central descriptor registry for every declared capability, including risk, execution mode, approval, confirmation, background eligibility and verification mode.
- [x] Bind executor dispatch to a short-lived permit derived from the persisted approved plan revision/hash and attempted step.
- [x] Consume each execution permit once and bind it to its task ID.
- [x] Split database-note and Android-intent execution into separate adapters; revalidate adapter input and preserve handoff semantics.
- [x] Make approval, attempt, interruption and plan-step removal read/check/write/audit transitions atomic Room transactions.\n- [x] Prevent generic status updates from bypassing the dedicated approval-receipt transaction; recheck emergency stop immediately before Android handoff dispatch.
- [x] Add pure policy tests for registry coverage and action authorization; add Room instrumentation tests for concurrent state transitions and interruption recovery.
- [ ] Successful CI for the exact new commit: cloud type-check, unit tests, Android instrumentation, lint, debug/release builds and One-Go acceptance.
- [ ] Physical Infinix X6525D battery/energy, latency, RAM/PSS, thermal and sustained-run evidence.
- [ ] Physical offline/Airplane Mode and every supported Android handoff acceptance.
- [ ] Independent security review of persisted approval, one-use permit, adapter and process-death boundaries.

This increment remains in the open draft PR. A green CI run will not by itself constitute physical-device acceptance, merge approval, production release or Play Store approval.
