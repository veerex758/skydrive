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
- [x] Keep local memory out of cloud planning requests; cloud receives only the current user task request.
- [x] Add private-note editing and deletion with encrypted persistence, audit events and sync tombstones.
- [x] Reconcile every interrupted task on app restart: unattempted approvals return to review; attempted operations become UNKNOWN and require outcome verification.
- [x] Add unit tests for memory ranking/bounds, plan proposal guards and task recovery outcomes.
- [x] Add optional dependency references to the plan contract; validate earlier-step ordering and reject forward references.
- [x] Block approval until dependencies reach VERIFIED; HANDOFF_OPENED remains incomplete until the user confirms the external outcome.
- [x] Keep the parent task in NEEDS_REVIEW after an external-app handoff; only verified or explicitly rejected steps may resolve the task as completed/rejected.
- [x] Record user-confirmed handoff outcomes in encrypted task history and audit events.
- [x] Add a user-editable preferences, project context, facts and instructions collection separate from notes and task history.
- [ ] Add generalized durable pause/resume, idempotency keys and compensation/recovery for every eligible operation.

## Phase 2 interaction and operations slice

- [x] User-started Android on-device speech-to-text. Transcripts populate the request field and require review before submission. No online speech fallback is used.
- [x] CameraX camera preview and explicit photo/video capture, with microphone audio disabled by default and a separate microphone permission.
- [x] WorkManager-backed device-diagnostics job with persistent scheduling, progress, cancellation and an app-private report.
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


## Encrypted private-file backup and restore

The Private Files panel can export and restore an encrypted archive for SpaceDrive-managed media, operations reports and imported documents. The backup envelope uses independently authenticated 1 MiB AES-256-GCM chunks, each with a fresh 12-byte nonce and authenticated sequence/length data. A final authenticated footer binds the chunk count and total plaintext length. The key is derived with 600,000-iteration PBKDF2-HMAC-SHA256 and a random 16-byte salt; the versioned header is authenticated as associated data. Chunking bounds cryptographic working memory on lower-memory phones and makes reordered or truncated records fail authentication. The user's 12–128 character backup passphrase is required for both export and restore; SpaceDrive cannot recover a forgotten passphrase.

Restore authenticates/decrypts the complete archive to temporary app cache before reading its ZIP entries. Chunked encryption keeps cryptographic working memory bounded to roughly one encrypted and one plaintext chunk at a time. It validates every entry path, duplicate name, file count and declared size before staging any file. Extracted data is staged under app cache, each entry and the total expansion are bounded, and only then are files moved into the three allowlisted folders. Existing files are not overwritten; a restored name receives a unique suffix. Limits are 200 files, 50 MiB per file, 250 MiB total extracted content and 260 MiB compressed archive.

This is intentionally a file-only backup. It does not include Room task history, private notes, saved agent memories, account credentials, sync-key recovery envelopes, installed models or cloud data. A full application-data backup/restore, sensitive-folder controls, encryption-at-rest for imported media and physical interrupted-restore tests remain open. The temporary ZIP is app-private cache data and is deleted after each operation; a process kill may leave cache files until Android clears the cache.
