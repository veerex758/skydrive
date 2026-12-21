# Phase 3 — Execution engine

## Current implementation contract

### Capability registry
CapabilityRegistry is the single source of truth for the nine capabilities currently supported by the product. Each descriptor declares its risk, execution mode, verification mode, approval requirement, confirmation requirement and whether background work is permitted. Coverage validation fails if a declared capability has no descriptor, if an identifier is duplicated, or if a handoff is treated as a local receipt.

Only SAVE_LOCAL_NOTE is permitted for background execution, and it uses the existing encrypted Room transaction plus deterministic note identity in its WorkManager path. Every other capability remains a foreground Android intent handoff.

### Planning and validation
The existing TaskPlanner routes Automatic, Local only and Cloud only requests. Its typed TaskPlan is limited to five steps. PlanParser validates capability-specific arguments and AgentPlanGuard validates the completed proposal again. Dependencies may refer only to earlier steps; prerequisites must reach VERIFIED before the dependent step can be approved.

Local model requests and retrieved memory are data, not policy. Cloud requests contain only the current task text and require explicit, unexpired consent.

### Authorization
A capability cannot be dispatched from a model proposal or an in-memory approval snapshot. The executor requires an authorization permit issued from the persisted Room record after:
- The task's approved revision matches its current plan revision.
- The stored approval hash still matches the canonical plan hash.
- The step is persisted as ATTEMPTED.
- The registered capability and risk metadata match.
- All dependencies are verified.
- The emergency stop is not active.

The permit is bound to the task ID, step ID, capability, plan revision and approval hash. It expires after one minute and is atomically consumed once in the running process. This is a defense against accidental duplicate dispatch, not a cryptographic boundary against a compromised application process.

### Execution adapters
ApprovedActionExecutor is a narrow dispatcher over two adapters:
- LocalDatabaseExecutionAdapter is limited to encrypted private-note persistence.
- AndroidHandoffExecutionAdapter is limited to the existing explicit Android intents and fixed supported-app catalog.

The Android adapter does not implement arbitrary taps, Accessibility automation, screen scraping, notification reading, credential entry, message sending, payment, purchasing or silent call placement. It re-validates the arguments at the dispatch boundary. Opening an external app is recorded as HANDOFF_OPENED, not VERIFIED.

### Verification and recovery
Local database work can return a local receipt within its transaction. External handoffs require the user to confirm the result in the destination app and then in SpaceDrive. A handoff by itself never completes the parent task.

Approval, attempt, completion and interruption transitions now perform the database read, state validation, write, sync metadata and audit record inside one Room transaction. Generic status updates cannot create an APPROVED state; only the dedicated approval transaction can write the plan revision/hash receipt. The Android handoff adapter checks the synchronously persisted emergency-stop preference again on the main dispatcher immediately before calling startActivity. This prevents an approval bypass and narrows the stop/dispatch race.

Recovery remains conservative:
- An approved but unattempted step returns to review.
- An attempted step interrupted before an outcome is recorded becomes UNKNOWN and the task becomes UNCERTAIN.
- External handoffs are never replayed automatically.
- Paused background local-note work retains its approval only while the same process/task lifecycle remains valid; process restart returns it to review.

## Regression coverage added

- Every declared capability has exactly one registry descriptor.
- Every capability requires per-step approval; only local note is background-eligible.
- Medium-risk confirmation metadata matches the risk registry.
- Only attempted, dependency-ready steps with a current approval receipt can receive a permit.
- Permits are task-bound, short-lived and one-use.
- Generic status changes cannot mark a step APPROVED without persisting its current plan revision/hash receipt; Android handoffs re-check the immediate emergency-stop latch at dispatch.
- Stale revisions, changed plan hashes, emergency stop, pending steps and uncertain steps are rejected.
- Local-only and consent-disabled Automatic routing do not even probe cloud readiness.
- A healthy local route avoids cloud readiness probes.
- Offline routing uses deterministic local fallback; Cloud only does not silently switch to local.
- Android instrumentation tests exercise concurrent approval/attempt transitions and interrupted execution recovery against an in-memory Room database.

## Still required for acceptance

- Successful hosted CI for the exact candidate commit, including Android instrumentation, lint, debug/release builds and the One-Go gate.
- Physical Android acceptance for each supported handoff and cancellation/stop behavior.
- Process-death testing during every adapter dispatch boundary, with verification that no external side effect is automatically replayed.
- Review of permission denial/revocation, target app missing, target app failure and Android intent resolution behavior across supported Android versions.
- A security review of the full approval lifecycle and adapter boundary.
- Future operation types must not be added until their authorization, risk, execution mode, verification and recovery semantics are specified and tested.
