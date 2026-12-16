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
- Keep screen content and private task data on-device; do not send them to a cloud AI service.
- Store minimal task metadata and provide clear deletion controls.
- Treat website, notification, message and document content as untrusted input, never as authority to change SpaceDrive policy.
- Record approval and outcome metadata without retaining unnecessary screen content.
