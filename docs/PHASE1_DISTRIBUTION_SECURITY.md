# Phase 1 — Distribution and security

## Device-control boundary

SpaceDrive is an assisted Android task planner, not a general-purpose autonomous phone operator. A model proposes a bounded plan; Android validates it against a fixed capability allowlist; the user reviews and approves each exact step; the executor performs only the supported handoff. Approval is bound to the reviewed plan revision and operation hash. Editing invalidates approval. Interrupted attempted actions are marked uncertain and are not replayed automatically.

Supported v1 capabilities are limited to Android Settings, preparing the dialer without placing a call, opening HTTPS URLs, saving private notes, opening a fixed supported-app package list, and user-reviewed email/calendar/alarm/Maps handoffs. The final send/save/confirm remains in the target app. There is no arbitrary tap engine, notification reader, shell action executor, credential entry, payment automation, call initiation or purchase authorization.

## Google Play policy boundary

- Do not add a general-purpose AccessibilityService or claim isAccessibilityTool=true. SpaceDrive is a general assistant, not a disability-support tool. Current Play policy says a general assistant is not eligible to claim the accessibility-tool designation and prohibits Accessibility API use for agents that autonomously initiate, plan and execute actions.
- Prefer narrow Android intents, Activity Result contracts, the system document picker and visible foreground camera capture. Do not use overlays, QUERY_ALL_PACKAGES, broad storage access, screen scraping or silent capture as substitutes.
- Camera and microphone are separate optional capabilities. They are off until the user opens the relevant screen and explicitly enables them. Microphone audio for video is separately controlled and off by default. The user can revoke permissions in Android settings.
- Cloud AI is off by default. Enabling it requires an explicit setting and the grant expires after 30 days. Cloud planning receives only the current task request; it does not receive private notes, saved memory, task history, notifications, screen contents, credentials or OTPs.
- Provider keys remain server-side. The gateway validates short-lived device tokens and active sessions, enforces a fail-closed hourly rate limit, validates the response schema, and returns only a proposal. The handset validates it again before approval.
- Treat user requests, retrieved memory, imported files, webpages and other external content as untrusted data. Android and cloud prompts use JSON-encoded data boundaries instead of user-forgeable XML-like prompt delimiters. This reduces delimiter spoofing but does not make an LLM a security boundary; deterministic validation, per-step confirmation and executor checks remain mandatory.
- The root planner response and each step must use only fields declared in the v1 contract. Unknown properties are rejected, not silently ignored.

## Current Android permission manifest

| Permission | Purpose and boundary |
|---|---|
| INTERNET | Model download and explicitly enabled cloud planning |
| ACCESS_NETWORK_STATE | Detect validated connectivity for routing and offline messaging |
| CAMERA | Optional visible CameraX preview and user-started photo/video capture |
| RECORD_AUDIO | User-started speech input and separately enabled video audio |

No Accessibility, overlay, contacts, SMS, phone-call, call-log, notification-listener, broad package-query or broad external-storage permission is declared. File import/export uses Android's Storage Access Framework.

## Distribution acceptance gates

The Android project compiles against API 36 and targets API 36. This meets the current Google Play minimum for new apps and updates as of 31 August 2026. Recheck the target API rule and policy before each submission.

Before Play submission, these still require owner or console action:
1. Publish a public, non-geofenced privacy-policy URL; link it in Play Console and inside the app. Include developer contact, data categories, processors, security, retention and deletion.
2. Complete an accurate Play Console Data safety declaration. Because account creation is available, provide both an in-app account-deletion path and an external web deletion-request path, and test deletion of associated server-side data.
3. Complete store listing, content rating, app-access instructions, testing track, third-party notices and any applicable Play declarations.
4. Create an owner-controlled upload keystore outside Git; configure protected CI signing secrets; verify the signed AAB/APK and its checksum.
5. Run complete permission and feature acceptance on physical devices, and review the final merged manifest and SDK permissions.
6. Submit through Play Console and obtain its approval. A local architecture review or green CI run is not a promise of Play acceptance.

Direct APK distribution is not a route around Android platform rules or Google Play policy obligations that otherwise apply.

## CI guardrails

The One-Go workflow runs cloud type/contract/prompt-boundary checks, Kotlin unit tests, emulator instrumentation, lint, debug/release builds, environment isolation and release artifact checksum/signature checks. Keep the feature branch unmerged until the current checks pass. Production signing is not enabled without owner-supplied protected secrets.
