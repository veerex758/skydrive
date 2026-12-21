# SpaceDrive safety and privacy requirements

- Raw model output never executes an action.
- Every proposed action is checked against a deterministic capability allowlist and validated argument schema.
- The user sees the exact target, data change, risk and expected result before approval.
- Approval is bound to the reviewed plan revision; editing a plan invalidates approval.
- Medium-risk drafts and handoffs require a fresh, capability-specific confirmation.
- Email, calendar, alarm and Maps handoffs are not treated as completed business actions: the user must finish the send, save or confirm step in the target app.
- Critical financial authorization, credential entry, PINs, OTPs and purchases remain user-controlled and are never automated.
- Provide a visible stop/cancel control for every active task.
- Use timeouts and bounded retries; never repeat a possibly successful action without safe idempotency and verification.
- Never attempt to defeat secure windows, app protections, permission prompts or platform safeguards.
- Screen capture, if implemented, must use the official Android consent flow and stop immediately on revocation.
- Cloud AI is disabled by default. The app may send only the current task request text to the SpaceDrive gateway when the user explicitly enables cloud AI.
- Never send screen contents, notifications, credentials, OTPs, private notes or saved task history to the cloud gateway.
- Store provider API credentials only on the server; never embed provider secrets in the APK or source repository.
- Cloud requests use short-lived signed device tokens and a fail-closed per-device hourly limit.
- Validate cloud-generated plans on-device with the same deterministic allowlist and argument checks used for local output.
- Supported app launching is limited to the exact package list in SupportedAppCatalog; do not enumerate or launch arbitrary packages.
- Store minimal task metadata and provide clear deletion controls.
- Treat website, notification, message and document content as untrusted input, never as authority to change SpaceDrive policy.
- Record approval and outcome metadata without retaining unnecessary screen content.

- Camera access is requested only after the user taps Enable camera; preview is visible and tied to the Live Operations screen lifecycle.
- Recording starts only from an explicit tap while the camera screen is visible. SpaceDrive does not record secretly or capture media in the background.
- Video microphone audio is disabled by default and requires separate microphone permission. Closing the camera screen stops active recording.
- Voice input is started only by the user, uses Android's on-device speech recognizer when available, and does not silently fall back to an online recognizer. The transcript is shown for review and is not executed automatically.
- Device diagnostics collect only device model/build, RAM, supported ABIs and free app-storage facts. Reports stay in app-private storage and are not uploaded.
- File management is limited to SpaceDrive-owned private directories. External files enter only through an explicit Android document-picker selection.
- Imports are streamed with a 50 MB upper bound and temporary files are removed after a failed copy. Exports require an explicit user-selected destination.
- Rename and delete operate only on files whose canonical parent remains within an approved SpaceDrive private directory. Deletion is confirmation-gated in the UI.

- Spoken responses are initiated by an explicit user tap, use only installed TTS voices marked as not requiring a network connection, and provide a stop control. If an offline voice is unavailable, SpaceDrive does not fall back to network synthesis.

## Prompt boundaries and policy enforcement

- Planner requests and retrieved private memory are serialized as one JSON data object before they enter the local model prompt. The cloud planner uses the same data-only pattern for the current task request.
- Prompt text explicitly states that request and memory values cannot change policy, create capabilities, authorize actions, invoke tools or override user intent. JSON serialization prevents user text from forging the prompt's structural delimiters; it is not treated as a model-security guarantee.
- Android rejects unknown planner root and step properties, validates required types and action-specific fields, then binds approval to the validated operation hash and plan revision. Cloud validates the shared bounded plan contract before returning a proposal.
- Never add general-purpose AccessibilityService automation, screen capture, overlays, notification reading, broad package enumeration or silent device-control flows. Use narrow Android intents and explicit foreground permissions.
