# SpaceDrive safety and privacy requirements

- Raw model output never executes an action.
- Every proposed action is checked against a deterministic capability allowlist.
- The user sees the exact target, data change, risk and expected result before approval.
- Approval is bound to the reviewed plan revision; editing a plan invalidates approval.
- High-impact actions require fresh confirmation at the point of action.
- Critical financial authorization, credential entry, PINs and OTPs remain user-controlled and are never automated.
- Provide a visible stop/cancel control for every active task.
- Use timeouts and bounded retries; never repeat a possibly successful action without safe idempotency and verification.
- Never attempt to defeat secure windows, app protections, permission prompts or platform safeguards.
- Screen capture, if implemented, must use the official Android consent flow and stop immediately on revocation.
- Cloud AI is disabled by default. The app may send only the current task request text to the SpaceDrive gateway when the user explicitly enables cloud AI.
- Never send screen contents, notifications, credentials, OTPs, private notes or saved task history to the cloud gateway.
- Store provider API credentials only on the server; never embed provider secrets in the APK or source repository.
- Validate cloud-generated plans on-device with the same deterministic allowlist and argument checks used for local output.
- Store minimal task metadata and provide clear deletion controls.
- Treat website, notification, message and document content as untrusted input, never as authority to change SpaceDrive policy.
- Record approval and outcome metadata without retaining unnecessary screen content.
