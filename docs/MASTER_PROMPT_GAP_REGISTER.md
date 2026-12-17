# Master prompt gap register

Last reviewed: 17 December 2026  
Branch: `feature/spacedrive-device-auth`  
Specification: SpaceDrive Master Build Prompt v1.0.

## Verified in repository and CI

- Kotlin / Jetpack Compose Android application with Assistant, Tasks, Models, Activity and Settings.
- First-run onboarding and an in-app permission centre for the two normal install-time network permissions.
- LiteRT-LM runtime integration, user-triggered model download, integrity checks, private storage, cancellation and unload.
- Adaptive device profiling and Qwen3 context selection across physical-memory tiers, monitored native initialization, deterministic lightweight fallback for five bounded actions, and SAF import of an existing SHA-256-verified model.
- Local-first routing with explicit cloud opt-in and a separate cloud-only mode.
- One-time device pairing, 15-minute signed access tokens, rotating refresh sessions, Redis-backed revocation and fail-closed per-session rate limiting are implemented in source; runtime verification is still pending.
- Deterministic plan validation, operation-specific approval, cancellation and uncertain-state recovery.
- Narrow Android intent handoffs; no general AccessibilityService, arbitrary tapping, screen scraping, silent capture, payment authorization or credential entry.
- Android target/compile SDK 36; CI verifies cloud TypeScript, unit tests, Android lint, debug APK, release APK/AAB compilation and checksums.

Latest CI evidence before this branch update: run `49971967943` on commit `84bc7a8ef247cf31c2c32eb9697c1ddb5209a01f`, conclusion `success`. Release signing restoration and signature verification were skipped because owner signing secrets are absent. This is not evidence for the device-authentication branch until its own CI run completes.

## Open or blocked gates

- The adaptive-runtime branch adds the `/api/v1/health` route and Android no-cost health-check UI. Until that branch is deployed to Vercel Production and returns `200 {status: ready}` after a live Redis PING, treat the cloud/web connection as route-reachable but not dependency-health verified. A separate authorized paired-device task request is still required to verify upstream model generation.

| Requirement | Current state | Evidence required |
| --- | --- | --- |
| Deploy cloud gateway and device-auth routes | Not yet verified for this branch. Existing Vercel environment-variable entries were found, but their secret values were not exposed or validated. | Verify Vercel root directory `cloud`; deploy the auth and plan routes; test unauthenticated, one-time code consumption, refresh rotation, revoked sessions, rate limiting and provider failures. |
| Validate provider and Redis integration | Vercel variable names exist; secret values have not been revealed or validated by this inspection. | Test provider success, pairing, expired/revoked refresh, refresh-token reuse, per-session rate limit and fail-closed Redis outage against the deployed endpoints. |
| Production-only Vercel setup | Backend variable entries currently have Production, Preview and Development targets. The discovered project is team-scoped. | Confirm intended Vercel scope and deployment policy before changing project settings; do not create Preview deployments. |
| Infinix X6525D device acceptance | Not performed by CI. The PDF requires real handset profiling, model load/inference, offline, thermal, battery, cancellation and recovery tests. | Install debug artifact and retain device profile, benchmark and workflow evidence. |
| Local model runtime minimums | Conservative RAM and app-heap preflight is implemented, but true device-specific requirements are not measured. | Controlled full-model benchmark on the target handset. |
| Expanded test coverage | Added unit coverage for auth URL construction, but no test run has yet confirmed this branch. Compose UI, Android instrumentation, refresh rotation concurrency, migration/reinstall, multi-version and full threat-model tests remain incomplete. | Run CI and add/run emulator and handset test suites. |
| Release signing and distribution | Release builds compile, but signature verification was skipped. | Owner-configured protected upload keystore, signature verification, Play policy and staged rollout. |
| SBOM and full licence inventory | A starting component/licence register exists; generated SBOM and resolved transitive dependency report are still open. | Add SBOM + dependency licence artifacts to CI. |
| Commercial/privacy readiness | In-app privacy text exists, but a public privacy policy, support contact, incident-response process and account/entitlement system are unfinished. | Complete before public or paid launch. |

## Release rule

A green CI build alone is not launch approval. The master prompt requires runtime/device evidence, policy and privacy review, accessible UI checks, security review, documentation and evidence of the exact build being released.
