# SpaceDrive: on-device operating assistant

## Product thesis

SpaceDrive is the user's on-device operating assistant. It is not an integrations dashboard with a chatbot attached.

The primary product loop is:

1. The user summons SpaceDrive from its home screen or a user-added Android system entry point.
2. The user speaks or types a request.
3. SpaceDrive interprets the request locally whenever supported, and tells the user when local intelligence is unavailable.
4. A deterministic policy layer converts the intent into a bounded, inspectable plan.
5. The user approves each concrete action.
6. SpaceDrive executes the approved action, persists its state, and reports what actually happened.
7. Work that is safe and explicitly approved may continue through Android's bounded background-work APIs. Uncertain work is surfaced for review and is never blindly replayed.

## App navigation

The primary navigation is intentionally limited to three destinations:

- **Assistant:** the request surface, voice input, task status and the assistant's next action.
- **Tasks:** inspect plans, approve or reject exact steps, resolve handoff outcomes and pause only eligible local work.
- **Tools:** secondary capabilities such as model management, camera/private files/diagnostics, saved memory and activity, the optional coding workspace, account/device management and cloud/integration settings.

The user should not need to visit a tools panel to ask the assistant for work. Tool configuration never becomes the product's home screen, and no tool may bypass the shared assistant execution gateway.

## Product hierarchy

### Primary: on-device assistant runtime

The assistant runtime owns request capture, local inference, task planning, permission checks, approvals, execution, recovery, memory and truthful status reporting. It is the centre of the application and the only route into task execution.

The main surface should answer three questions immediately:

- Is the assistant available on this device?
- What can it safely do right now?
- What is happening with the user's current or recent tasks?

Voice is a first-class input, but voice capture must always be visible and user-initiated. The user-added Quick Settings tile and the opt-in Android default-assistant role are summon shortcuts; neither listens, records, or launches a microphone service.

### Secondary: tools and integration panels

Models, accounts, connected services, browser/code tools, device configuration and other integrations are supporting capabilities. They belong in secondary panels and must never become the main navigation or define the product's identity.

An integration being configured or connected does not mean the assistant can use it. Each action still needs an explicit capability, permission, validation rule, approval path and observable outcome.

## Runtime and safety architecture

- **Selectable cloud session:** local inference is the default preference, but Cloud Session is a complete standalone route. After the user pairs the phone, grants cloud-AI consent and selects Cloud Session, planning runs through the HTTPS gateway even when no local model is downloaded or loaded. No model download, import, installation or local native initialization may be required for a cloud session. Cloud planning must not receive local notes, task history, credentials, files, notifications or screen contents. A deterministic offline planner is a narrow fallback, not a pretend generative model.
- **One execution gateway:** all planned actions pass through schema validation, capability allowlisting, authorization policy, operation-specific confirmation and the approved executor.
- **Persistent task state:** store the task request, plan revision, approval hash, step status, attempts and audit trail. Process death must not erase uncertainty. Only one unresolved step may own a task approval at a time; approving, rejecting or editing other steps is blocked until that step or external handoff is resolved.
- **No blind retries:** a step that may have reached an external app or side effect becomes uncertain and requires user review. The user may explicitly resolve it as completed or not completed after checking the target app. A completed outcome is recorded as verified; a not-completed outcome is recorded as failed and any future attempt requires a new task and new approval. Neither resolution replays the old action. The currently supported background action is a bounded encrypted local-note write; its note, verified receipt, task status and audit record commit in one Room transaction with a deterministic receipt ID.
- **Background work:** use WorkManager for the currently supported bounded local-note write. It is uniquely named with `KEEP` so a duplicate enqueue cannot cancel an unfinished request. On startup, SpaceDrive snapshots active WorkManager requests and preserves an approval only when the exact local-note task/step still has an `ENQUEUED`, `RUNNING` or `BLOCKED` request. Other unattempted approvals return to review. If a step was attempted, it becomes `UNKNOWN` and requires user verification. Background work is cancellable, observable and tied to the exact approved step. No general-purpose agent plan is run unattended.
- **Microphone privacy:** no always-on hotword listener, hidden recording or microphone access from a background-started service. Request microphone permission only for a visible user-started voice session. The in-app recognizer allows only one active session, shows partial transcription, supports explicit finish/cancel, and destroys the recognizer on errors or screen disposal. Any future persistent voice mode would require a separate product decision, visible disclosure, a user-controlled stop and platform-compliant foreground-service behavior.
- **Emergency stop:** stopping the assistant cancels planning and eligible work, blocks new approvals, and remains persistent until the user explicitly resumes.
- **Data protection:** keep requests, memory, task state and managed files local and encrypted at rest. Sync is an optional encrypted backup/cross-device capability, not a dependency for ordinary assistant use.

## Current implementation versus target

Already present in the codebase are local-first model routing, a deterministic lightweight planner, task persistence and recovery, sequential per-step approval, an emergency stop, user-started on-device speech recognition with partial/final transcripts and session cancellation, local speech output when an offline voice exists, a bounded WorkManager local-note operation, and encrypted private storage.

The Quick Settings tile provides a user-added launch point. On Android 10+ devices that expose the assistant role, Settings can also request Android's explicit user consent to select SpaceDrive as the default assistant. The lightweight VoiceInteractionService and its separate visible session only open a SpaceDrive launch surface. The service metadata disables assist/screen context, and a compatibility RecognitionService reports an error without opening the microphone. Actual speech input still starts only when the user opens the app and taps Speak. OEM launch gestures and role eligibility remain subject to physical-device verification.

The following are not claimed complete: unrestricted phone control, arbitrary UI tapping, background hotword detection, persistent listening, autonomous messaging/calling/purchases/payments, universal app compatibility, guaranteed model execution on every handset, or production-grade device coverage.

## Acceptance gates for future assistant-runtime work

1. Summon from the app icon, Quick Settings tile and (where available) Android default-assistant gesture reliably opens the visible assistant surface.
2. Voice input is visibly active, user-started, cancellable, and local-only; missing offline speech support is reported honestly.
3. A request can be planned offline on a supported device and routed through the same validation path as all other plans.
4. Every side-effecting step displays its exact target and operation and waits for explicit approval; the task cannot approve or edit another step until the current action or handoff is resolved.
5. Kill the app while a local-note WorkManager request is enqueued/running: startup reconciliation preserves only that exact live approval, the worker completes once, and the deterministic note receipt prevents duplicates. Kill the app after approval but before enqueue: the unqueued approval returns to review. An attempted external handoff always returns as uncertain.
6. Emergency stop blocks planning, approval and eligible queued work.
7. Uncertain external actions expose an explicit outcome review. A user-confirmed completion unlocks remaining untouched steps for fresh approval; a confirmed non-completion fails the task and never queues a retry.
8. Voice tests cover rapid repeated taps, microphone permission cancellation, partial/final transcript handoff, recognizer errors, screen disposal and emergency-stop cancellation.
9. Integrations remain secondary and cannot bypass the assistant's execution gateway.
10. Validate the Android assistant-role prompt, default-assistant gesture, session UI dismissal and return-to-app flow on supported Android 10+ devices; OEM behavior can differ.
11. CI, emulator coverage and physical-device coverage are reported separately. A green emulator build is not proof of handset compatibility.


## Cloud Session acceptance gate

A clean-install user must be able to install SpaceDrive, pair the phone with a one-time cloud pairing code, explicitly enable Cloud AI consent, select **Cloud Session**, and prepare an AI task plan over a validated internet connection without downloading, importing, installing or loading a local model. The assistant home must visibly report that Cloud Session is ready and describe the local model as optional. If the gateway is unavailable or consent is missing/expired, SpaceDrive must explain the blocker and must not silently switch a Cloud Session request to local inference.
