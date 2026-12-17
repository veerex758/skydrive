# Master prompt gap register

Last reviewed: 17 December 2026  
Branch: `feature/spacedrive-low-memory-fallback`  
Specification: SpaceDrive Master Build Prompt v1.0.

## Verified in repository and CI

- Kotlin / Jetpack Compose Android application with Assistant, Tasks, Models, Activity and Settings.
- First-run onboarding and an in-app permission centre for the two normal install-time network permissions.
- LiteRT-LM runtime integration, user-triggered model download, integrity checks, private storage, cancellation and unload.
- Device diagnostics with model-specific memory budgeting, live Android low-memory checks, monitored LiteRT initialization, deterministic lightweight fallback for five bounded actions, and SAF import of an existing SHA-256-verified model.
- Local-first routing with explicit cloud opt-in and a separate cloud-only mode.
- Signed beta-token validation, server-side provider-key handling and fail-closed Upstash rate limiting in the cloud gateway.
- Deterministic plan validation, operation-specific approval, cancellation and uncertain-state recovery.
- Narrow Android intent handoffs; no general AccessibilityService, arbitrary tapping, screen scraping, silent capture, payment authorization or credential entry.
- Android target/compile SDK 36; CI verifies cloud TypeScript, unit tests, Android lint, debug APK, release APK/AAB compilation and checksums.

Latest CI evidence before this branch update: run `49971967943` on commit `84bc7a8ef247cf31c2c32eb9697c1ddb5209a01f`, conclusion `success`. Release signing restoration and signature verification were skipped because owner signing secrets are absent. This is not yet evidence for the changes in this commit.

## Open or blocked gates

- The new memory budget and SAF import are code-level changes until the Android CI run completes. They still require real Infinix X6525D acceptance testing; CI cannot prove device-specific peak memory or that an already-downloaded file is discoverable in the user's storage provider.

| Requirement | Current state | Evidence required |
| --- | --- | --- |
| Deploy cloud gateway | Not live. Vercel Production is still from `main` at `e5607e0`; the proposed route currently returns 404. | Deploy source containing `cloud/api/v1/plan.ts`, verify root directory `cloud`, then test GET 405 and authenticated POST cases. |
| Validate Groq and Redis through gateway | Six named Vercel variable entries exist; values were not decrypted. Upstash database `spacedrive` is active and Redis PING returned PONG. | Test provider success, invalid/expired token, rate limit and fail-closed Redis outage against the live route. |
| Production-only Vercel setup | Backend variable entries currently have Production, Preview and Development targets. The discovered project is team-scoped. | Confirm intended Vercel scope and deployment policy before changing project settings; do not create Preview deployments. |
| Infinix X6525D device acceptance | Not performed by CI. The PDF requires real handset profiling, model load/inference, offline, thermal, battery, cancellation and recovery tests. | Install debug artifact and retain device profile, benchmark and workflow evidence. |
| Local model runtime minimums | Conservative RAM and app-heap preflight is implemented, but true device-specific requirements are not measured. | Controlled full-model benchmark on the target handset. |
| Expanded test coverage | Unit tests and lint run in CI; Compose UI, Android instrumentation, migration/reinstall, multi-version and full threat-model tests remain incomplete. | Add/run emulator and handset test suites. |
| Release signing and distribution | Release builds compile, but signature verification was skipped. | Owner-configured protected upload keystore, signature verification, Play policy and staged rollout. |
| SBOM and full licence inventory | A starting component/licence register exists; generated SBOM and resolved transitive dependency report are still open. | Add SBOM + dependency licence artifacts to CI. |
| Commercial/privacy readiness | In-app privacy text exists, but a public privacy policy, support contact, incident-response process and account/entitlement system are unfinished. | Complete before public or paid launch. |

## Release rule

A green CI build alone is not launch approval. The master prompt requires runtime/device evidence, policy and privacy review, accessible UI checks, security review, documentation and evidence of the exact build being released.
