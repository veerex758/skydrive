# Skydive architecture

## Product boundary

Skydive is an Android-first assistant with on-device inference and assisted control. A model may interpret and propose. A separate deterministic policy layer must validate every proposed capability. The user approves the exact action before it can execute.

## Planned layers

1. **Presentation** — Compose assistant, proposal, approval, stop and history UI.
2. **Task orchestration** — finite-state task lifecycle, cancellation, timeouts and bounded retries.
3. **Model interface** — local model adapter; no remote inference endpoint.
4. **Perception** — Android accessibility semantics and user-consented screen capture/OCR where permitted.
5. **Policy** — capability allowlist, risk classification, confirmation rules and audit events.
6. **Platform adapters** — only Android APIs and interaction methods permitted for the use case and distribution channel.
7. **Storage** — local preferences, task metadata and minimal audit history.

## Low-memory target

The first test target has 4 GB RAM. Benchmark the real handset before selecting model formats or sizes. Initial evaluation targets:
- Small quantized language model, provisionally in the sub-2B parameter class.
- No always-on vision model.
- OCR and accessibility semantics before visual-model inference.
- Load models on demand and release them when idle.
- Explicit model download and storage management.

These are evaluation targets, not performance guarantees.

## Platform constraint

General-purpose autonomous computer-use agents using AccessibilityService may not qualify for Google Play distribution. Do not bypass Android restrictions. Complete Android API and store-policy review before enabling broad control. Play Store and direct APK builds may have different capability sets.
