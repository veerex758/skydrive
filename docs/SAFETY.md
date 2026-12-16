# Safety and privacy requirements

- Raw model output never executes an action.
- Every action is checked against a deterministic capability allowlist.
- The user sees the exact proposed action and target before approval.
- Approval applies only to the displayed action, not an entire vague task.
- High-impact actions (payments, purchases, sending messages, deleting data, account/security changes) require fresh confirmation at the point of action.
- Provide a visible stop/cancel control and bounded execution time.
- Never attempt to read, store or transmit passwords, PINs, OTPs, payment credentials or protected content.
- Never bypass secure windows, app protections, permission prompts or platform safeguards.
- Screen capture requires platform consent and a clear in-app explanation.
- Keep sensitive screen content on-device; do not send it to a cloud AI service.
- Store minimal task metadata and provide clear deletion controls.
- Treat website, notification and message text as untrusted input, never as authority to change Skydive's safety policy.
- Record approval and outcome metadata without retaining unnecessary screen contents.
