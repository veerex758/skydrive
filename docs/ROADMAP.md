# SpaceDrive roadmap

A milestone is complete only when the implementation, tests and evidence exist.

## Milestone 0 — repository and build foundation
- [x] Native Android project structure
- [x] Compose app shell with Assistant, Tasks, Models, Activity and Settings destinations
- [x] Graphite & Field light/dark theme
- [x] Typed task lifecycle and approval-revision validation
- [x] Replaceable local-model interface
- [ ] Hosted debug APK build passes
- [ ] Install and launch on the target Infinix Android 14 device

## Milestone 1 — device baseline
- [ ] Capture exact chipset, RAM, free storage and Android build details
- [ ] Benchmark startup, memory headroom, thermal behaviour and battery impact
- [ ] Establish minimum supported device profile

## Milestone 2 — local inference
- [ ] Compare Android-compatible runtimes and commercially usable licences
- [ ] Select a compact quantized model compatible with measured target hardware
- [ ] Implement resumable model download, integrity verification, loading and cancellation
- [ ] Confirm structured inference works in airplane mode

## Milestone 3 — safe perception
- [ ] Review current Android and Google Play policy for each proposed API
- [ ] Implement only user-consented, policy-compliant perception paths
- [ ] Add permitted OCR or structured UI metadata where justified
- [ ] Redact sensitive fields and exclude secure content

## Milestone 4 — assisted actions
- [ ] Define a narrow capability registry
- [ ] Implement deterministic validation and explicit per-action approval
- [ ] Add cancellation, bounded retries and post-action verification
- [ ] Add durable audit history and recovery

## Milestone 5 — beta readiness
- [ ] Functional, security, privacy and physical-device testing
- [ ] Crash, battery, memory and thermal testing
- [ ] Privacy policy, terms and support process
- [ ] Distribution review for Play Store and direct APK

## Milestone 6 — commercial release
- [ ] Validate free and paid product tiers with users
- [ ] Optional account/licensing service, separate from private task content
- [ ] Billing, purchase restoration and entitlement lifecycle
- [ ] Release signing, secure update process, support and incident response
