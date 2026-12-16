# Roadmap

## Milestone 0 — repository and build foundation
- [x] Native Android project structure
- [x] Compose assistant shell
- [x] Proposal data model
- [x] Basic unit test
- [ ] Hosted debug APK build passes
- [ ] Install and launch on the target Infinix Android 14 device

## Milestone 1 — device baseline
- [ ] Capture exact chipset, RAM, free storage and Android build details
- [ ] Benchmark startup, memory headroom, thermal behavior and battery impact
- [ ] Establish minimum supported device profile

## Milestone 2 — local inference
- [ ] Compare commercially usable Android model runtimes
- [ ] Select a small quantized model compatible with target hardware
- [ ] Implement local model download, integrity check, loading and cancellation
- [ ] Confirm airplane-mode inference works

## Milestone 3 — safe perception
- [ ] Review Android and Google Play policy for intended use
- [ ] Implement user-consented, policy-compliant screen understanding
- [ ] Add OCR/accessibility semantics where permitted
- [ ] Redact sensitive fields and exclude secure content

## Milestone 4 — assisted actions
- [ ] Define narrow supported action capabilities
- [ ] Implement explicit per-action approval and cancellation
- [ ] Verify post-action state rather than assuming success
- [ ] Add audit history and recovery

## Milestone 5 — beta readiness
- [ ] Functional, security, privacy and device-compatibility testing
- [ ] Crash and performance testing
- [ ] Privacy policy, terms and support process
- [ ] Distribution review for Play Store and direct APK

## Milestone 6 — commercial release
- [ ] Optional account/licensing service
- [ ] Payments and subscription lifecycle
- [ ] Release signing and secure update process
- [ ] Customer support and incident response

A milestone is complete only when its tests and evidence are recorded.
