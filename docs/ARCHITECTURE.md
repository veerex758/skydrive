# SpaceDrive architecture

## Product boundary

SpaceDrive is an Android-first assistant with local-first inference and optional cloud planning. The model proposes a plan; deterministic code validates every capability and argument; the user approves the exact operation before the app makes a supported handoff.

## Implemented architecture

1. Presentation: Jetpack Compose Assistant, Tasks, Models, Activity and Settings destinations.
2. Local model runtime: LiteRT-LM Engine on a dedicated single-thread executor; request-scoped Conversations; CPU backend for the first Infinix profile.
3. Model assets: user-triggered Android DownloadManager flow, app-specific download staging, exact size and SHA-256 checks, private app storage and removable model file.
4. Device profile: Android build, ABI, total/available RAM, app heap class, app PSS and free app storage.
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

## Low-memory profile

The first target is the Infinix X6525D, Android 14, with 4 GB RAM reported by the user. The app measures available RAM, Android app memory class, app PSS, storage and thermal state before model loading. The full-model preflight currently requires at least 2,200 MB available RAM and a 512 MB Android app memory class; these are conservative compatibility heuristics informed by published reference measurements, not verified minimum runtime requirements for the Infinix. A native allocation can still fail after preflight, and that failure is surfaced to the UI. Model files are not bundled in the APK.

When the full model is incompatible, TaskPlanner can use a deterministic lightweight local fallback for five narrowly defined requests: open Settings, save a private note, search Maps, open a validated HTTPS URL, and prepare the phone dialer. This path uses fixed rules, not generative AI; it rejects unsupported or ambiguous requests and still requires the existing per-step user approval. It is available in Automatic and Local only modes, but never overrides Cloud only mode.

## Recovery and trust

- Approval is tied to the exact reviewed operation and plan revision.
- Plan edits invalidate prior approval.
- Approved/running tasks become UNCERTAIN after process restart and are not replayed automatically.
- Saving a private note can be confirmed by the Room write.
- External app intents produce HANDOFF_OPENED, not a false claim that the action inside another app succeeded.
- Critical financial, credential and security actions are not exposed as capabilities.

## Android policy constraint

No general-purpose AccessibilityService or silent screen capture is enabled. SpaceDrive does not claim to be an accessibility tool. Direct APK distribution is not a way to bypass Android or app-store restrictions. Review current Android and Play policy before extending capability scope.
