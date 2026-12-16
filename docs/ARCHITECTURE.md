# SpaceDrive architecture

## Product boundary

SpaceDrive is an Android-first assistant with local-first inference and optional cloud planning. The model proposes a plan; deterministic code validates every capability and argument; the user approves the exact operation before the app makes a supported handoff.

## Implemented architecture

1. Presentation: Jetpack Compose Assistant, Tasks, Models, Activity and Settings destinations.
2. Local model runtime: LiteRT-LM Engine on a dedicated single-thread executor; request-scoped Conversations; CPU backend for the first Infinix profile.
3. Model assets: user-triggered Android DownloadManager flow, app-specific download staging, exact size and SHA-256 checks, private app storage and removable model file.
4. Device profile: Android build, ABI, total/available RAM, app heap class, app PSS and free app storage.
5. AI routing: Automatic, Local only and Cloud only modes. Automatic always prefers the local model and only falls back to cloud when the user has opted in and a gateway token is configured.
6. Cloud planner: HTTPS-only Android client; task text only; server-side provider credentials; short-lived signed access tokens encrypted in Android Keystore on the device.
7. Task planner: strict JSON parser, maximum five steps, four-capability allowlist, fixed risk assignment and HTTPS/phone-number validation.
8. Approval: each step is explicitly approved; approval is associated with the plan revision and a hash of operation content.
9. Platform adapters: Android intents for Settings, HTTPS browser handoff and dialer handoff; direct encrypted Room insert for private notes.
10. Storage: Room task and notes database; AES-256-GCM encryption with an Android Keystore-backed key; preferences and cloud access tokens encrypted the same way.

## Hybrid AI routing

- Local inference is preferred whenever the model is loaded.
- Local only never calls the network for inference.
- Automatic can use cloud when local inference is unavailable or fails, but only after the user explicitly enables cloud AI.
- Cloud only also requires the user's explicit cloud opt-in.
- The Android client sends only the current task request. It does not send saved notes, task history, screen contents, notifications or credentials.
- The gateway keeps the AI provider key server-side and returns a proposed plan. The Android PlanParser validates the returned plan again before showing the approval UI.
- The current beta gateway uses short-lived HS256 access tokens. Token issuance is operator-managed; account sessions, refresh, durable rate limits, quotas and subscription entitlements are release blockers.

## Low-memory profile

The first target is the Infinix X6525D, Android 14, with 4 GB RAM reported by the user. The app measures actual memory on-device before model loading. The current guard requires at least 2,200 MB available RAM; model loading can still fail on real hardware and must be benchmarked. Model files are not bundled in the APK.

## Recovery and trust

- Approval is tied to the exact reviewed operation and plan revision.
- Plan edits invalidate prior approval.
- Approved/running tasks become UNCERTAIN after process restart and are not replayed automatically.
- Saving a private note can be confirmed by the Room write.
- External app intents produce HANDOFF_OPENED, not a false claim that the action inside another app succeeded.
- Critical financial, credential and security actions are not exposed as capabilities.

## Android policy constraint

No general-purpose AccessibilityService or silent screen capture is enabled. SpaceDrive does not claim to be an accessibility tool. Direct APK distribution is not a way to bypass Android or app-store restrictions. Review current Android and Play policy before extending capability scope.
