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


## Phase 2 interaction and operations slice

- CameraX camera preview and explicit photo/video capture are implemented in the branch. Media stays in app-private storage; microphone audio is disabled by default and requires a separate permission.
- Voice requests use Android's on-device SpeechRecognizer only. Transcripts are inserted into the request field and still require the user to review and submit them. There is no online speech fallback.
- A WorkManager-backed device-diagnostics job persists across process restarts, reports progress, supports cancellation and writes a privacy-limited report to app-private storage.
- Live Operations shows the diagnostics worker state and agent task history.
- Physical acceptance remains required for the Infinix X6525D: camera hardware, microphone permission, an offline speech language pack, media capture/playback, worker recovery after force-stop/reboot and private-file retention.
- The broader durable agent execution engine, coding sandbox, browser automation, OAuth integrations, background capture, automatic phone control and production release are not claimed as complete by this slice.

- [x] User-selected document import into SpaceDrive app-private storage with a strict 50 MB limit and safe file-name handling.
- [x] Private file listing, rename, delete and user-selected export for SpaceDrive-owned media, diagnostics and imported documents.
- [ ] Physical-device validation of document picker, interrupted imports, large file rejection, media playback and export destinations on the Infinix.
