# SpaceDrive

SpaceDrive is a native Android on-device operating assistant. It is built around a local-first runtime that understands a request, prepares a bounded task plan, and carries out only the actions the user has explicitly approved. Voice and task execution are the primary experience; models, tools, accounts and external services are secondary control panels.

## Product

- Android app (minSdk 26; compile/target SDK 36)
- Local model runtime: LiteRT-LM with the Qwen3 0.6B dynamic INT4 model
- Model download remains outside the APK, is user-triggered, and is SHA-256 verified before loading
- Assistant-first home with a user-added Android Quick Settings tile, plus an optional Android default-assistant role on Android 10+ where the device exposes it
- Secondary panels for Tasks, Models, Live Operations, Activity, Settings and the optional Coding Workspace
- Warm Bone / Carbon Ink / Field Green / restrained Copper design system
- Assisted control: no general AccessibilityService, arbitrary app tapping or silent automation

## Implemented in this branch

- Jetpack Compose app shell and Graphite & Field light/dark theme
- LiteRT-LM runtime owner with background initialization, generation cancellation and model release
- Adaptive device profile (physical RAM, low-memory state, thermal status, storage, ABI and CPU capability), context-aware model memory budgets, model download/progress/cancel, SAF import of an existing verified Qwen3 artifact, and private model storage
- Local prompt planner with a strict capability allowlist and bounded JSON plan parser
- Automatic routing policy: local model first; cloud fallback only after explicit user opt-in and only when configured
- Local only, Automatic and Cloud only routing preferences persisted in encrypted settings
- Optional Vercel cloud planning gateway with one-time device pairing, short-lived access JWTs, rotating refresh sessions, remote revocation, server-side provider credentials and per-session rate limiting
- Supabase password-recovery email requests from the signed-out Account screen; reset-link completion follows the project-configured redirect and is not yet claimed as a native app callback
- Device access and rotating refresh credentials encrypted at rest with Android Keystore; provider API credentials and JWT signing secrets are never packaged in the Android APK
- Strict on-device PlanParser validation remains mandatory for both local and cloud model output
- Per-step approval UI showing operation-specific details and plan revision hash binding
- Multi-step dependencies are validated and approval-gated; an external-app handoff stays in Needs review until the user checks the target app and confirms the outcome
- Supported Android handoffs: open Settings, dialer preparation, HTTPS links, allowlisted app launching, email drafts, calendar event drafts, Clock alarm handoffs and Maps searches
- Email, calendar, alarm and Maps operations open native apps for user review; SpaceDrive never sends an email, saves an event, confirms an alarm or places a call automatically
- Private notes saved locally with Android Keystore encryption
- Room task history and settings encrypted using Android Keystore AES-256-GCM
- A unified agent runtime is the only task-planning entry point; all generated plans pass a second proposal guard and still require per-step approval
- Multi-step plans may declare dependencies on earlier steps; SpaceDrive validates the dependency graph, blocks approval until prerequisites are verified, and requires explicit user confirmation after an external-app handoff
- On-device memory search ranks the latest 100 local tasks and 100 private notes; relevant excerpts are passed only to local inference, never to cloud planning
- User-managed private memory supports Preference, Project, Fact and Instruction categories, create/edit/delete, encrypted Room storage, and end-to-end encrypted sync as the Supabase preference entity type
- Passphrase-encrypted application-data backup includes tasks, private notes and saved memories; restore creates new encrypted records and clears pending approvals. Account/device credentials, audit history and media are intentionally excluded (media has its own file backup).
- Private notes can be edited and deleted, with encrypted sync tombstones and audit events
- Startup recovery reconciles encrypted Room task state with WorkManager: an exact active local-note worker may retain its approval, stale unqueued approvals return to review, and attempted external actions become uncertain. Users explicitly resolve uncertain outcomes as completed or not completed; neither choice replays the action. Task execution permits only one unresolved approved step at a time
- Queued approved local-note background work can be paused and resumed with the same approval hash; work that has started or handed off is never represented as safely paused
- Recovery marks approved/in-flight tasks uncertain after process death; it never blindly repeats them
- Basic model benchmark screen measures first-chunk latency, aggregate output characters/sec and before/after app PSS
- User-started on-device speech recognition with one-session-at-a-time capture, live partial transcripts, explicit finish/cancel and lifecycle cleanup; offline TTS uses an installed local voice when available; the system-assistant compatibility recognizer does not capture audio
- Quick Settings summon tile and opt-in Android system-assistant session; both open a visible SpaceDrive surface and leave microphone activation to the user inside the app
- CameraX photo/video capture with visible preview, microphone audio off by default and app-private media storage
- WorkManager-backed diagnostics with progress, cancellation and private report output
- Scoped private file manager for SpaceDrive media, reports and user-selected imports/exports; managed files are encrypted at rest with chunked AES-256-GCM and an Android Keystore key, with atomic legacy migration; searches, edits bounded TXT/Markdown/CSV documents, and moves files between app-private folders
- Passphrase-protected chunked AES-256-GCM backup/restore for SpaceDrive-managed media, reports and imported files, with an authenticated footer, PBKDF2-HMAC-SHA256 key derivation and strict archive/file/path limits; application task history and saved memories are not part of this file-only backup

## Important limitations

This is not unrestricted computer-use automation. It does not read notifications, enter credentials, send messages, make calls or authorize purchases/payments. External-app actions report HANDOFF_OPENED, not that the external action completed. No AccessibilityService or MediaProjection integration is enabled. Voice recognition is user-started and on-device only; speech output uses only an installed voice marked as not requiring a network connection. The Quick Settings tile is a launch shortcut, not an always-listening microphone. SpaceDrive does not silently record or attempt to start microphone foreground work from the background. Camera preview and recording are user-started and visible; audio recording is off by default. Media and imports stay in app-private storage unless the user exports them. App launching is limited to an explicit package allowlist; unsupported applications are not searched or opened.

The Qwen3 0.6B INT4 artifact is about 328 MiB (file transfer is roughly 343 MB) and licensed Apache 2.0. Published peak-memory figures around 1.9–2.1 GiB are reference measurements from other phones, not an Infinix X6525D benchmark or a guaranteed LiteRT-LM minimum. The adaptive full-model preflight estimates model weights, context-bounded KV cache, inference buffers, LiteRT-LM/runtime overhead, Android reserve and a safety margin using the current device profile. It also checks Android low-memory state, available storage and thermal conditions, and monitors memory during initialization. Android app memory class is diagnostic only, not a hard eligibility gate. These estimates are conservative preflight bounds, not measured requirements; actual compatibility and peak memory still require testing on each target device.

On devices that fail the full-model preflight, SpaceDrive still provides a deterministic lightweight local fallback for a small set of explicit requests: open Settings, save a private note, search Maps, open an HTTPS link, and prepare the dialer. It does not run a generative model, guess ambiguous intent, or bypass per-step approval. Cloud AI remains separate and requires explicit opt-in. Native model allocation failures are surfaced as recoverable UI errors rather than being silently treated as successful loads.

## Build and verify

Use JDK 21, Gradle 8.14.1, Android SDK Platform 36, AGP 8.13.2 and Kotlin 2.5.0. LiteRT-LM publishes Java 21 class files, so the build must run on JDK 21; the app's own Java/Kotlin bytecode target remains JVM 17 for Android compatibility.

The Android build embeds the public endpoint `https://spacedrive-nine.vercel.app/api/v1/plan` by default. Override it with the Gradle property `-PSPACEDRIVE_CLOUD_AI_URL=...`, the `SPACEDRIVE_CLOUD_AI_URL` build environment variable, or the GitHub Actions repository variable of the same name. This URL is public configuration, not a secret. Cloud AI remains disabled until the user opts in and pairs the device with a one-time code. Access credentials rotate automatically and can be remotely revoked. GitHub Actions runs cloud type-checking, unit tests, Android lint, a debug APK build, release APK and App Bundle builds, and SHA-256 checksums. Without owner-supplied release signing secrets, release outputs are unsigned candidates only; the debug APK is signed with the CI debug key and is installable for device testing.

## Cloud gateway

The optional Vercel gateway lives in `cloud/`. Set the Vercel project's root directory to `cloud` and configure its server-side environment variables as documented in [cloud/README.md](cloud/README.md). The gateway requires an HTTPS provider endpoint, server-side provider key, signed access-token secret and Upstash Redis REST credentials for fail-closed per-device rate limiting. A no-cost GET /api/v1/health route is implemented to check server configuration and Redis PING without calling the AI provider; it does not prove model-provider generation succeeds. The route is not yet deployed to the current Production deployment, so cloud health verification remains outstanding.

Cloud AI is disabled by default. Automatic mode prefers on-device inference and may fall back to cloud only after the user explicitly enables it. Cloud only mode also requires the same opt-in. The gateway accepts only the current task request text; local memory context is deliberately omitted from cloud requests. It does not accept files, screen captures, notifications, credentials, private notes or saved task history. Operator-generated one-time pairing codes and beta rate limits are not a complete commercial account, subscription or billing system.

## Release signing

The release build reads signing material only from these environment variables:

- SPACEDRIVE_KEYSTORE_FILE
- SPACEDRIVE_KEYSTORE_PASSWORD
- SPACEDRIVE_KEY_ALIAS
- SPACEDRIVE_KEY_PASSWORD

For GitHub Actions, store the keystore as SPACEDRIVE_KEYSTORE_BASE64 and the remaining three values as protected repository secrets. Never commit the JKS file or passwords. An unsigned release build is not distributable.

## Safety and privacy

Task text, plans, notes, saved preferences and device access/refresh credentials are encrypted at rest with Android Keystore. By default, task requests stay on-device. Only the current task text may be sent over HTTPS to the SpaceDrive gateway after the user explicitly enables cloud AI. Screen contents, notifications, credentials, saved notes and task history are never sent by this gateway. The app requests internet and network-state permissions at install time. Camera and microphone are requested at runtime only when the corresponding user-started features are used. It does not request contacts, calendar, SMS, phone-call, notification-reading, accessibility or screen-capture permissions. File import/export uses the Android document picker rather than broad shared-storage access. The Room database protects tasks, plans, notes, settings and device credentials with Android Keystore AES-GCM; media, diagnostics and imported documents use the separate chunk-authenticated AES-GCM file store under a non-exportable Android Keystore key.
