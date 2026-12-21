# Phase 2 — Reliable intelligence

## Routing contract

| Mode | Preferred path | Fallback |
|---|---|---|
| Automatic | On-device model first | Cloud only with valid, unexpired user opt-in; deterministic local planner if providers fail |
| Local only | On-device model | Deterministic local planner; never cloud |
| Cloud only | Cloud gateway with explicit opt-in | Clear failure; never silently use local inference |

Cloud consent expires after 30 days. Connectivity must be Android-validated; a Wi-Fi connection without validated internet is treated as offline. Cloud planning receives only the current task request. Private local memory is not read or transmitted in Cloud only mode. Local only and Automatic without current consent do not probe cloud configuration or network readiness. When a loaded local model is selected, cloud readiness is checked only after local inference fails and the user has opted into cloud fallback.

## Local inference lifecycle

- LiteRT-LM owns one CPU engine on a dedicated serial executor and creates a fresh task-scoped conversation for each request.
- The first supported local model is Qwen3 0.6B dynamic INT4. Model assets are explicitly downloaded or selected through the Android document picker, copied to app-private storage and checked against an exact expected SHA-256 hash.
- The adaptive selector uses available physical RAM, Android low-memory state/threshold, thermal state and free storage. Its preflight includes estimated weights, KV cache, inference buffers, runtime overhead, safety margin and Android reserve. Virtual/MemFusion RAM is not counted.
- It selects the largest supported 2,048/1,024/512-token profile that fits. Native initialization is monitored; on memory pressure or allocation failure, the model is released or left unloaded and lightweight mode remains available.
- A deterministic fallback supports five unambiguous requests: open Settings, save a private note, search Maps, open a validated HTTPS link and prepare the dialer. It rejects ambiguous or unsupported requests.

## Local memory retrieval

Private memory retrieval runs on-device and off the main thread. It searches bounded recent tasks, private notes and user-managed memories. Ranking uses normalized Unicode tokens, title weighting, capped term frequency, document-frequency weighting and phrase bonuses. Duplicate record IDs do not multiply influence. Context is bounded before JSON encoding. Cloud-only requests do not read local memory.

Retrieved memory remains untrusted context; it cannot add capabilities, override user intent or authorize an action.

## Benchmark signals already implemented

The in-app three-prompt local benchmark measures:
- First-chunk latency and total generation latency.
- Aggregate output characters/second (not token throughput).
- App PSS before, during and after the run, sampled every 300 ms.
- Minimum available physical RAM and before/after values.
- Thermal state before, highest observed and after.
- Battery percentage before/after and sampled range.
- Fuel-gauge remaining-energy counter (nWh), charge counter (µAh), instantaneous and average battery current (µA), plus charge/discharge status when the device exposes them.
- Remaining-energy gauge decrease when both boundary samples report discharging; unsupported fuel-gauge properties are reported as unavailable.

The energy/current/charge values are device fuel-gauge readings. They are not isolated app power measurements and may be coarse, unsupported or affected by the phone's charging state. Do not infer precise app-only energy, peak native RSS or token throughput from these readings. Device-specific evidence must be captured on the target phone.

## Physical-device protocol

1. Install the exact candidate APK; record device model, Android build, physical RAM, storage, app version and APK SHA-256.
2. Run a cold model load and three benchmark prompts at a known starting battery percentage. Record network and screen conditions.
3. Capture model load time, first-chunk and total latency, output rate, sampled PSS, minimum available RAM, thermal state and battery before/after.
4. Repeat after cooling to compare warm-run stability. Stop if Android reports memory pressure or severe thermal throttling.
5. Enable Airplane Mode after the model is installed. Confirm local inference and all five deterministic fallback requests still work; confirm cloud planning reports unavailable without attempting a network call.
6. Deny or revoke camera/microphone and verify typed/local tasks still work. Test process death and restart; uncertain attempted actions must not replay.
7. Save the report in app-private diagnostics and retain screenshots plus APK hash.

## Acceptance status

Code-side routing, consent expiry, parser validation, model memory budgeting, local fallback, memory retrieval and benchmark instrumentation exist. This branch adds prompt-data serialization, stricter planner schema validation and regression coverage.

Still required before calling Phase 2 fully accepted:
- Successful CI on this exact branch.
- Physical Infinix X6525D model import/load and benchmark evidence. If the runtime guard selects lightweight mode, record that honestly; do not bypass the RAM guard to force a load.
- Airplane-mode inference/fallback and network-failure routing on the handset.
- Battery, thermal and sustained-run checks on the handset.
- Cross-device validation across more than one physical RAM/ABI tier.
- A real paired-device cloud request and cloud revocation/rate-limit checks against the intended deployed environment.


## Phase 2 routing and battery telemetry hardening

The planner now avoids cloud configuration and connectivity probes when Local only is selected or Automatic has no current cloud consent. A loaded local route does not make a cloud readiness request before local inference; consented cloud fallback is checked only after local inference fails. Offline and fallback paths have dedicated regression tests.

Where supported by Android's BatteryManager, diagnostics also read remaining energy (nWh), charge counter (µAh), instantaneous/average current (µA) and battery status. Unsupported properties remain explicitly unavailable. The benchmark reports a remaining-energy gauge decrease only when both boundary samples indicate discharging; it does not claim app-only energy attribution.
