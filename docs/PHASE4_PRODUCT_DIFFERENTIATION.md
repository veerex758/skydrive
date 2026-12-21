# Phase 4 — Product differentiation

## Initial customer segment

Nigerian students and early-career workers using affordable Android phones who want a few dependable daily utilities without learning a complex automation builder.

This is an initial hypothesis to validate, not a claim that every Nigerian Android user has the same needs.

## The five everyday workflows

The home screen presents five focused shortcuts. A shortcut inserts an editable request prefix; it does not execute or approve anything.

| Workflow | User job | Current action boundary | Offline support |
|---|---|---|---|
| Save a note | Keep a private reminder or short piece of information | Encrypted local note; only the explicit local-note action may run in its dedicated transaction | Yes |
| Find a place | Find a business, landmark or address | Opens a Maps search; SpaceDrive does not share device location | Plan is offline; Maps requires a capable installed app and may need network |
| Prepare a call | Start a call without losing control of the decision | Opens Android's dialler with the user-provided number; it never places the call | Yes |
| Set an alarm | Prepare a simple reminder time | Opens Clock with a 24-hour time and optional label; the user confirms/saves it in Clock | Yes |
| Open a link | Visit a trusted web address | HTTPS-only browser handoff; no credentials are entered and no form is submitted | Plan is offline; website access needs connectivity |

The lightweight planner accepts a strict 24-hour HH:mm alarm format and rejects ambiguous natural-language alarm times. More expressive requests can use a loaded local model or consented cloud planning.

## Product principles

- One obvious primary entry point: the home screen's five everyday shortcuts and request field.
- Plain language, short explanations and no claims of general phone control.
- Every proposed action shows its capability, destination and risk before approval.
- Shortcuts prefill an editable request. Users can correct details before requesting a plan.
- Local-first remains the default. The five deterministic workflows work without a downloaded model in Local only and Automatic modes.
- Cloud only remains strict; it never silently switches to local inference.
- External app launches are labelled as handoffs, not completed outcomes.
- The UI explains when the lightweight planner is being used and when a model is needed.
- Emergency stop, visible cancellation and uncertain-outcome recovery remain accessible.

## Acceptance checks

- All five shortcuts appear on the Assistant home screen with readable labels.
- Each shortcut fills the matching editable prefix and does nothing else.
- All five example requests produce the intended capability in the deterministic planner.
- Invalid phone numbers, non-HTTPS links and malformed/ambiguous alarm times are rejected before approval.
- With no model and no internet, all five plan proposals remain available in Local only and Automatic.
- Cloud only without consent/configuration remains blocked and explains how to change the route.
- Every external handoff still requires explicit approval, and maps/dialler/Clock/browser results are never represented as verified completion.
- A fresh user can discover the five workflows without visiting Models, Settings or Code first.

## Product metrics for the pilot

Measure by workflow and device, not only aggregate totals:
- First-attempt valid-plan rate.
- Plan-to-approval conversion.
- Successful handoff or encrypted-note receipt rate.
- Median time from opening Assistant to a verified/attested outcome.
- User correction rate (wrong destination, wrong number, wrong place, wrong time).
- Abandonment and unsupported-request rate.
- Crash/ANR rate and emergency-stop/recovery success.
- Perceived clarity and trust after each task.

Do not log note text, phone numbers, exact map queries, URLs containing private tokens or other task payloads for analytics. Use synthetic test values and opt-in, content-free event counts.
