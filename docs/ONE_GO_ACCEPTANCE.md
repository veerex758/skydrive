# SpaceDrive one-go acceptance plan

Pause/resume and emulator-instrumentation implementation commit: 08e5920875bf6dd01285bcce50a4c52e6213039d
The next CI run must pass connectedDebugAndroidTest on an API 35 emulator in addition to the JVM suite, lint and APK/AAB checks.

Encrypted private-file backup implementation commit: fdfc6a33d9665f933efb2bfbb997331f419642ad
Automated validation is pending for this exact branch commit. The previous file-management snapshot at 90c228b passed Android CI run #300, including unit tests, lint, debug/release APK/AAB, environment isolation, checksums and artifact upload.

Implementation source commit: dea04581f38b6a2c89df932f3811ad68d6b3fc8e
The implementation is awaiting the automated Android CI run for this feature-branch state; physical-device acceptance remains a separate gate.
Private file-management increment commit: 7de47caae48136b14154d1d9253f9714f6d8d6e3
The latest run must compile and test the private text-file editor, content search and safe bucket-move operations before they are considered validated.

This plan is the consolidated test pass for the 20 stages in the supplied architecture blueprint. It does not authorize production deployment, live OAuth connections, notification access, AccessibilityService activation or external account changes.

## Automated CI gates

- [ ] Kotlin unit tests: policy, parsers, AI routing, model memory budgets, task lifecycle, recovery, memory search, file bounds and cryptographic envelopes.
- [ ] Android lint.
- [ ] Debug APK build.
- [ ] Release APK and AAB build.
- [ ] Release signature verification with the owner's protected signing key.
- [ ] APK/AAB SHA-256 checksums and artifact upload.
- [ ] Cloud TypeScript and OpenAPI/contract checks.
- [ ] Supabase migrations executed against the isolated local test database with RLS/cross-user tests.
- [ ] Coding sandbox request-contract tests.
- [ ] Browser inspection request-contract tests.
- [ ] Cloud access-token signature, claims, refresh-token format and request-size tests.
- [ ] Cloud and Android plan-dependency validation, including forward-reference rejection and blocked/verified handoff transitions.
- [ ] Encrypted private-file backup/restore tests for wrong password, modified ciphertext, invalid ZIP paths, duplicate entries, zip bombs and collision-safe restore.
- [ ] Android Keystore managed-file tests for multi-chunk AES-GCM, authenticated footer/tamper rejection, bounded streaming, encrypted text files, legacy migration and temporary cache import.
- [ ] Pause/resume race tests covering cancellation-before-start, pause-during-worker-start, resume/re-enqueue, global emergency-stop and process-death while paused.
- [x] Add a pinned Android emulator runner and instrumented Room/Keystore tests for local-note pause/resume and restart recovery; CI execution is required before this gate is accepted.
- [ ] Broader Android instrumentation/UI tests for onboarding, camera/voice, SAF files, background scheduler and accessibility remain open.

## Twenty-stage product acceptance

| Stage | One-go test evidence |
|---|---|
| 01 Foundation | Clean checkout, reproducible CI, branch/environment separation and contract checks. |
| 02 Authentication/device identity | Signup/sign-in, password-recovery email request, one-time pairing, token refresh rotation, session revocation and second-device isolation; native recovery-link callback still needs project redirect setup and device acceptance. |
| 03 Security/permissions | Per-step approval, stale-approval rejection, permission denial, expiry, emergency stop and audit trail. |
| 04 Local data | Offline task/note/memory access, encrypted Room storage, sync conflict, deletion tombstone, separate passphrase-encrypted file backup and task/note/memory backup. Account/device key recovery and audit-history export remain excluded. |
| 05 Unified agent runtime | Local/cloud routing, one planning entry point, strict proposal validation and no unverified success claims. |
| 06 Model orchestration | Local-first route, explicit cloud-consent route, provider errors, rate limit and no silent provider fallback. |
| 07 Memory/context | Search, edit and delete notes; relevant local context improves local planning; cloud request excludes private memory. |
| 08 Planning/execution | Ordered dependencies, approval gating, verified prerequisites, handoff attestation, WorkManager-backed local-note execution, guarded pause/resume, cancellation, retry bounds, process-death recovery and uncertain outcomes; other capability types still need generalized durable orchestration. |
| 09 Android device control | Only supported Android API/intent handoffs; deny unsupported actions and verify permission prompts. No generic tapping or silent capture. |
| 10 Files/storage | User-selected import/export, content search, bounded TXT/Markdown/CSV create/edit, private-bucket moves, chunked Android Keystore AES-GCM encryption-at-rest, atomic legacy migration and passphrase-encrypted file backup/restore. | Verify CI for the exact commit, large-file storage pressure, corrupted-file recovery, physical export/restore and key loss/reinstall behavior; sensitive-folder controls remain open. |
| 11 Camera/media | Visible camera preview, explicit capture, separate audio consent, stop-on-navigation and private media storage. |
| 12 Background work | WorkManager persistence, bounded retry, cancellation, resource constraints, visible progress and restart reconciliation; pause/resume is implemented for queued approved local-note work only, with broader worker/device tests outstanding. |
| 13 Voice | Push-to-talk, local speech recognition where available, language/voice selection and interrupt/stop behavior. |
| 14 Live Operations | Active/queued/failed/uncertain states, progress, cancellation, audit events and failure explanation. |
| 15 Control Centre | AI mode/consent, paired devices, revoke, sync, emergency stop, model and storage status. |
| 16 Coding engine | Isolated runtime, filesystem/output/CPU/time bounds, network denied, cancellation and explicit run approval. |
| 17 Browser/application automation | Public-URL validation, private-IP/metadata blocking, isolated browser, read-only inspection and no consequential submission. |
| 18 Integrations | Each provider's OAuth state, scopes, token isolation, revoke flow, failure handling and audit evidence. Requires owner-configured provider application credentials before live connection tests. |
| 19 Privacy/recovery | Offline, low-memory, process-death, network-failure, data-deletion, cross-user RLS and security regression tests. |
| 20 Release/maintenance | Signed APK/AAB, compatibility matrix, version/update policy, privacy/support materials, monitoring and rollback rehearsal. |

## Required physical-device pass

Run on the target Android phone after installing the exact CI artifact. Capture device profile, model load/inference, cold start, battery/thermal behavior, airplane-mode behavior, camera/microphone permissions, offline speech, SAF import/export, notification visibility for any foreground service, cancellation and process-death recovery. CI cannot prove these hardware behaviors.

## Current explicit external blockers

- GitHub/Google/other provider OAuth app IDs, secrets, redirect URIs and requested scopes must be supplied/configured before real integration connections can be tested.
- Live cloud coding/browser sandboxes must remain disabled until the isolated runtime is provisioned and the exact deployment is verified.
- Android package/store distribution requires completed privacy/support materials and the owner's Play release approval.
- A real external action, email send, purchase, payment, message or destructive submission is never simulated as a successful live action; it requires a separate confirmation and post-action verification.

A stage is accepted only when the relevant automated or device evidence exists. A checkbox must not be checked because a screen or endpoint merely exists.
