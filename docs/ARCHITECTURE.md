# SpaceDrive architecture

## Product boundary

SpaceDrive is an Android-first assistant with local-first inference and optional cloud planning. The model proposes a plan; deterministic code validates every capability and argument; the user approves the exact operation before the app makes a supported handoff.

## Implemented architecture

1. Presentation: Jetpack Compose Assistant, Tasks, Models, Activity and Settings destinations.
2. Local model runtime: LiteRT-LM Engine on a dedicated single-thread executor; request-scoped Conversations; CPU backend for the first Infinix profile.
3. Model assets: user-triggered Android DownloadManager flow or Android Storage Access Framework import, exact SHA-256 verification, private app storage and removable model file.
4. Device profile and adaptive runtime: Android build, ABI and 64-bit capability, CPU core count, physical total/available RAM, Android low-memory state and threshold, low-RAM device flag, app PSS, storage and thermal status. App heap class is diagnostic only.
5. AI routing: Automatic, Local only and Cloud only modes. Automatic always prefers the local model and only falls back to cloud when the user has opted in and a gateway token is configured.
6. Cloud auth and planner: HTTPS-only Android client; one-time pairing code, 15-minute HS256 access JWT, rotating 90-day refresh session, server-side session checks and revocation in Upstash Redis; refresh credentials encrypted in Android Keystore; server-side provider credentials; per-session hourly request limit that fails closed when unavailable.
7. Task planner: strict JSON parser, maximum five steps, explicit capability allowlist, fixed risk assignment and argument validation.
8. Approval: each step is explicitly approved; medium-risk drafts/handoffs receive a capability-specific confirmation; approval is associated with the plan revision and a hash of operation content.
9. Platform adapters: Android intents for Settings, dialer, HTTPS browser, allowlisted supported apps, email drafts, calendar event drafts, Clock alarm intents and Maps searches; direct encrypted Room insert for private notes.
10. Storage: Room task and notes database; AES-256-GCM encryption with an Android Keystore-backed key; preferences, access tokens, rotating refresh tokens and device identifiers encrypted the same way.

## Hybrid AI routing

- Local inference is preferred whenever the model is loaded.
- Local only never calls the network for inference.
- Automatic can use cloud when local inference is unavailable or fails, but only after the user explicitly enables cloud AI.
- Cloud only also requires the user's explicit cloud opt-in.
- The Android client sends only the current task request. It does not send saved notes, task history, screen contents, notifications or credentials.
- The gateway keeps the AI provider key server-side and returns a proposed plan. The Android PlanParser validates the returned plan again before showing the approval UI.
- The beta gateway uses single-use pairing codes (15-minute lifetime), 15-minute HS256 access tokens, rotating opaque refresh tokens, Redis-backed session revocation and per-session hourly rate limiting. Pairing-code creation remains operator-managed; full user account login, self-service device management, subscription entitlements and billing enforcement remain release blockers.

## Supported Android capability boundary

- Open Android Settings.
- Open the phone dialer with a number prepared; no call is placed.
- Open an HTTPS URL in the user's browser.
- Launch only packages explicitly listed in SupportedAppCatalog. SpaceDrive does not enumerate arbitrary installed apps.
- Open an email draft, calendar event draft, Clock alarm handoff or Maps search. The user completes the final save/send/confirm step in the target app.
- Save private notes inside SpaceDrive.

The Android manifest declares package visibility only for the same fixed supported-app list. No general AccessibilityService, screen scraping or MediaProjection capture path is enabled. Unsupported capabilities are rejected by the parser before reaching the action executor.

## Adaptive runtime and low-memory safety

SpaceDrive does not use a per-device allowlist or a hard Android app heap-class gate. At load time it measures current physical RAM headroom, Android's low-memory state and threshold, thermal status, storage, CPU/ABI information and current app PSS. MemFusion/virtual RAM is deliberately excluded because it is not equivalent to physical memory for native model weights and inference buffers.

For the currently supported Qwen3 0.6B INT4 artifact, the selector evaluates 2,048-, 1,024- and 512-token context profiles. Each estimate includes model weights, KV cache, inference buffers, LiteRT-LM overhead, an additional safety margin and an Android system reserve. The largest profile that fits is selected. If none fit, the deterministic lightweight planner remains available.

Before initialization, the LiteRT-LM owner rechecks the selected profile and uses the chosen context limit. During native initialization it samples system memory pressure; a successfully initialized engine is immediately released when pressure is detected. Android trim-memory callbacks also ask SpaceDrive to cancel model generation and unload the engine. Native allocation failures remain recoverable UI errors; actual fatal-process behavior and peak RSS still require testing on a representative set of physical devices.

The model library also lets a user select an existing supported Qwen3 .litertlm artifact through Android's document picker. The file is copied to app-private storage and accepted only after exact SHA-256 verification. It does not require broad storage permission or another model download. Files hidden in another app's private sandbox must first be shared or exported by that app.

This adaptive runtime is shared across supported Android devices. Device-specific acceptance testing remains necessary; MemFusion does not move a device into a higher physical-memory tier.

## Recovery and trust

- Approval is tied to the exact reviewed operation and plan revision.
- Plan edits invalidate prior approval.
- Approved/running tasks become UNCERTAIN after process restart and are not replayed automatically.
- Saving a private note can be confirmed by the Room write.
- External app intents produce HANDOFF_OPENED, not a false claim that the action inside another app succeeded.
- Critical financial, credential and security actions are not exposed as capabilities.

## Android policy constraint

No general-purpose AccessibilityService or silent screen capture is enabled. SpaceDrive does not claim to be an accessibility tool. Direct APK distribution is not a way to bypass Android or app-store restrictions. Review current Android and Play policy before extending capability scope.


## Phase 2: user-facing device interaction and files

The interaction layer adds an explicit CameraX panel, on-device speech-to-text and a WorkManager diagnostics worker. The CameraX preview is tied to the visible Live Operations screen lifecycle and is unbound when that screen closes. Photos and videos are written to the application's private files directory. Microphone audio is opt-in and disabled by default. Voice uses Android's on-device SpeechRecognizer only; recognized text is inserted for review and does not execute a plan.

WorkManager currently demonstrates persistent background scheduling with a privacy-limited device-diagnostics job, progress reporting, unique-work de-duplication and cancellation. It is not yet the full durable agent task runner: plan-step checkpoints, idempotency-aware retries, resume semantics and external-action verification remain open.

The private file panel manages only the app-private `files/media`, `files/operations` and `files/imported` directories. Managed files are stored as chunked AES-256-GCM ciphertext with a non-exportable Android Keystore key; 256 KiB frames have independent nonces/tags and an authenticated footer. Reads and exports decrypt into a temporary cache file and expose it only after every chunk and the authenticated footer validate. Existing plaintext files migrate atomically on first listing/access, while camera and diagnostics outputs are encrypted before they enter a managed bucket. Imports use the Android document picker and enforce a 50 MB ceiling; text editing is limited to 1 MB and managed files to 1 GB. Export requires the user to pick the destination. Rename and delete validate the category and canonical parent directory to prevent path traversal. No broad external-storage permission is requested. The separate portable backup uses a passphrase key and can be restored on another installation; the Android Keystore key is never exported.

Spoken summaries are user-started. SpaceDrive selects only an installed Android TTS voice that matches the device language and reports that it does not require a network connection. If no such voice is installed, spoken output is unavailable rather than silently falling back to online synthesis. Speech can be stopped from the same control.
