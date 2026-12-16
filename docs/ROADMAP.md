# SpaceDrive roadmap and acceptance status

A task is complete only when code, tests and appropriate evidence exist.

## Foundation and runtime
- [x] Native Compose shell: Assistant, Tasks, Models, Activity, Settings
- [x] Graphite & Field light/dark theme
- [x] LiteRT-LM dependency and runtime owner
- [x] User-triggered model download with progress, cancel, SHA-256 verification and private storage
- [x] Model remove/unload lifecycle and memory/storage guards
- [x] Actual device diagnostics and in-app benchmark routine
- [x] Local-first routing policy: Automatic, Local only and Cloud only
- [x] Cloud opt-in setting and encrypted access-token storage
- [x] Optional HTTPS cloud gateway with server-side provider key, signed beta token validation and fail-closed per-device rate limiting
- [ ] Configure and deploy the Vercel gateway, provider and Redis environment variables
- [ ] Add durable account-based token issuance/refresh and subscription entitlements before public access
- [ ] Run model download, load and benchmark on Infinix X6525D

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
- [ ] CI test/lint/debug/release compile passes for the latest agent-capabilities commit
- [ ] Infinix cold launch, model load, latency, app PSS, available RAM, thermal and battery measurements
- [ ] Airplane-mode inference after the model is installed
- [ ] End-to-end tests for every approved Android intent on the target phone
- [ ] Security review of downloaded model integrity and Keystore lifecycle
- [ ] Multi-device Android compatibility review

## Commercial release
- [x] Conditional release signing configuration that reads owner-supplied secrets only
- [x] Release APK and Android App Bundle build jobs
- [x] Artifact SHA-256 checksums
- [ ] Owner configures a private upload keystore and protected CI secrets
- [ ] Signed AAB/APK verification and Google Play developer/policy review
- [ ] Store listing, privacy policy, support and staged rollout
