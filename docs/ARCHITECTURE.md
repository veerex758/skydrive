# SpaceDrive architecture

## Product boundary

SpaceDrive is an Android-first assistant with on-device inference and assisted control. A model may interpret a request and propose a plan. Deterministic application code validates every capability, target and argument. The user approves the exact plan revision before any supported action can run.

## Current implementation

- **Presentation:** Jetpack Compose foundation with Assistant, Tasks, Models, Activity and Settings destinations.
- **Task domain:** Typed task lifecycle with deterministic transition validation and approval-revision binding.
- **Local model boundary:** LocalModelEngine interface and typed structured-plan contract. No runtime implementation is connected yet.
- **History:** Session-only draft/activity state in the current foundation build. Persistent encrypted history remains open.
- **Platform adapters:** No arbitrary app-control adapter or screen-capture service is enabled.

## Planned layers

1. **Presentation** — Compose assistant, proposal, approval, stop and history UI.
2. **Task orchestration** — finite-state task lifecycle, cancellation, timeouts and bounded retries.
3. **Model interface** — local model adapter; no remote inference endpoint.
4. **Perception** — permitted Android APIs and user-consented screen capture/OCR only where allowed.
5. **Policy** — capability allowlist, risk classification, confirmation rules and audit events.
6. **Platform adapters** — narrowly scoped Android intents, app-specific APIs and other compliant paths.
7. **Storage** — local preferences, task metadata and minimal audit history.

## Low-memory target

The first test target is an Infinix X6525D running Android 14 with a reported 4 GB RAM. Verify the exact chipset, available memory, ABI and free storage on-device before selecting a model.

- Compare compact quantized language models; sub-2B parameters is an evaluation range, not a performance promise.
- Do not keep a vision model resident on the 4 GB target.
- Prefer permitted structured UI information or OCR before visual-model inference.
- Load models on demand and release resources when idle.
- Verify commercial-use licences, provenance and checksums before offering a model.

## Platform constraint

General-purpose autonomous computer-use agents using Android Accessibility APIs may not qualify for Google Play distribution. Do not bypass Android restrictions or misclassify the app as an accessibility tool. Complete API, disclosure and store-policy review before enabling automation. Direct APK distribution is not permission to bypass platform safeguards.
