# SpaceDrive roadmap and acceptance status

A task is complete only when code, tests and appropriate evidence exist.

## Foundation and runtime
- [x] Native Compose shell: Assistant, Tasks, Models, Activity, Settings
- [x] Graphite & Field light/dark theme
- [x] LiteRT-LM dependency and runtime owner
- [x] User-triggered model download with progress, cancel, SHA-256 verification and private storage
- [x] Model remove/unload lifecycle and memory/storage guards
- [x] Actual device diagnostics and in-app benchmark routine
- [ ] Run model download, load and benchmark on Infinix X6525D

## Planner and control
- [x] Typed task plan, strict bounded JSON parser and capability allowlist
- [x] Exact per-step review and approval UI
- [x] Plan revision and operation hash binding
- [x] Narrow compliant Android actions
- [x] Cancellation and no-replay uncertain recovery
- [ ] Device tests for each handoff and process death

## Privacy and persistence
- [x] Room task and note history
- [x] Android Keystore AES-GCM encryption for task content, plans, notes and settings
- [x] Clear local history control
- [x] Internet permission only for model download; no accessibility or screen capture
- [ ] Room migration tests and physical-device encryption/reinstall tests
- [ ] Full privacy policy, support contact and Play Data safety review

## Verification and performance
- [x] Unit tests for allowlist, malformed/unsafe plan rejection and approval hash invariance
- [ ] CI test/lint/debug/release compile passes for this branch
- [ ] Infinix cold launch, model load, latency, app PSS, available RAM, thermal and battery measurements
- [ ] Airplane-mode inference after the model is installed
- [ ] Security review of downloaded model integrity and Keystore lifecycle
- [ ] Multi-device Android compatibility review

## Commercial release
- [x] Conditional release signing configuration that reads owner-supplied secrets only
- [x] Release APK and Android App Bundle build jobs
- [x] Artifact SHA-256 checksums
- [ ] Owner configures a private upload keystore and protected CI secrets
- [ ] Signed AAB/APK verification and Google Play developer/policy review
- [ ] Store listing, privacy policy, support and staged rollout
