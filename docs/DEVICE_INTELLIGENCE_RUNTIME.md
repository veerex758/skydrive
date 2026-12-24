# SpaceDrive device intelligence and adaptive AI runtime

## Purpose

SpaceDrive must inspect the actual handset before selecting an AI execution path. Device brand or marketing RAM figures alone are not sufficient. Current physical-memory headroom, Android's low-memory signal, storage, thermal state and runtime ABI all affect whether a local model can safely load.

## Capability inventory

The device profile records:
- Manufacturer, exact model, hardware/SoC identifiers, Android version/API and system build.
- Supported ABIs, actual app-process bitness and logical processor count.
- Android low-RAM device flag, total physical RAM, currently available physical RAM, Android low-memory flag and threshold.
- App heap class and PSS as diagnostics, never as substitutes for total or available physical RAM.
- Free app storage, current thermal status and battery telemetry when exposed by the fuel gauge.

The bundled LiteRT-LM Android runtime is treated as supported only on ARM64 devices and the x86_64 CI emulator target until additional ABI packaging is confirmed from the exact resolved dependency. CPU is the only active inference backend in this build. GPU/NPU availability is not inferred from SoC branding or generic Android feature flags.

MemFusion, swap, virtual/extended RAM and app heap-class values are never added to physical inference headroom.

## Two independent model decisions

### Hardware/install potential

A model file may be downloaded or imported only if:
- The bundled runtime has a supported CPU ABI.
- Total physical RAM can theoretically cover the smallest supported model context including weights, KV cache, inference buffers, runtime overhead, safety margin and Android reserve.
- Free storage meets the download/import and verified-copy requirement (currently 800 MB).

### Can load now

Before native allocation, SpaceDrive rechecks:
- Current available physical RAM against the selected context budget.
- Android's system-low-memory flag and memory threshold.
- Thermal state.
- Free storage for the runtime cache.

The selector chooses the largest supported context from 2048, 1024 and 512 tokens. If none fits, the model remains unloaded and the lightweight planner is selected. The initialization monitor continues to watch for memory pressure during native allocation. Before each generation, the engine checks memory pressure again and releases the local model rather than starting an inference in an unsafe state.

This is a point-in-time decision. A low-headroom reading does not permanently blacklist a handset. SpaceDrive must refresh after conditions change and must not cache a past eligibility result.

## Execution strategy

1. **On-device generative:** only when the verified model is loaded and the runtime health check permits generation.
2. **Cloud generative:** only if the selected routing mode permits it, cloud service and validated network are available, and the user's explicit cloud-AI consent is valid.
3. **Deterministic lightweight local:** used for supported narrow offline requests when no local model is loaded or the current device cannot load one. It is a rule-based planner, not a smaller LLM.
4. **Unavailable:** Cloud-only mode fails closed when permission or cloud service is absent. It never silently switches to local or lightweight mode.

Automatic mode prefers a loaded local model, may use cloud only with current consent, and otherwise uses the deterministic local planner. On model inference failure, existing approved fallback behavior remains in place. User approval for proposed actions is unchanged.

## Recorded Infinix X6525D behavior

A previous assessment recorded approximately 685 MB of currently available physical RAM and Qwen3 0.6B was blocked by the existing memory checks. At that snapshot SpaceDrive must select lightweight local execution and must not load Qwen3. It must not count MemFusion/virtual RAM to overcome the memory gate.

The reading alone does not prove the phone can never run Qwen3. Installation potential depends on exact ABI, total physical RAM and storage; load-now eligibility depends on fresh free memory, Android low-memory state and temperature. Benchmarks on the exact handset are required before claiming that Qwen3 works on it.

## Required automated tests

- Supported vs unsupported runtime ABI.
- 685 MB available-memory snapshot selects lightweight, while separating install potential from current load readiness.
- Total physical RAM below the smallest model budget blocks acquisition.
- Current available RAM below every context blocks load.
- Each supported context is selected at the exact budget boundary and a lower context is selected when the higher context does not fit.
- System low-memory state, severe thermal state and insufficient storage block load or acquisition as appropriate.
- Automatic mode uses local generative when loaded; cloud requires explicit consent; otherwise deterministic local is selected.
- Cloud-only remains unavailable without valid consent, even when a local model happens to be loaded.
- Model inference memory-pressure failures leave the model unloaded and allow only the existing policy-approved fallback.
- No test counts app heap class, swap or virtual memory as physical RAM.

## Physical-device exit gate

For the exact Infinix X6525D, one TECNO and one Samsung handset:
- Record exact model/SKU, Android build/security patch, ABI, total/available RAM, low-memory threshold/state, storage and thermal status.
- Capture APK SHA-256 and source commit.
- Verify the selected execution strategy under normal, low-memory, hot and cooled conditions.
- Test repeated refreshes after closing apps and after reboot.
- On eligible devices, record model load time, first-token latency, output rate, peak app PSS, available RAM, thermal and battery change across all three benchmark prompts.
- On constrained profiles, verify deterministic offline workflows and cloud consent/fail-closed boundaries.
- Record crashes/ANRs and OEM-specific memory/background behavior in `docs/DEVICE_COMPATIBILITY_MATRIX.csv`.

## Exit criteria

Phase 2 is not complete until the Android CI suite passes on the exact phase branch and physical evidence exists for the three OEM targets. Emulator/API-level success validates code behavior but does not prove handset-specific native memory, thermal or OEM behavior.

## Emulator CI acceptance suite

`DeviceIntelligenceAdaptiveRuntimeInstrumentedTest` runs as a dedicated filtered instrumentation pass and again as part of the complete instrumentation suite on hosted x86_64 Android emulators for API 33, 34 and 35. It does not require a physical handset, Qwen3 model file, cloud credentials or outbound AI-provider call.

The suite checks:
- Live Android profile collection and report wiring on the actual emulator.
- The recorded 685 MB available-RAM scenario: lightweight mode, load blocked, and install potential kept separate from a transient memory shortage.
- Stronger device profiles selecting 2048-token context, plus exact downgrade boundaries for 1024, 512 and lightweight.
- Android low-memory flag, severe thermal state and runtime-cache storage gates.
- Model acquisition storage vs loading an already-installed model.
- Unsupported ABI, 32-bit process, and insufficient total physical RAM.
- App heap class remaining diagnostic rather than an inference-memory input.
- Automatic local/lightweight/cloud decisions, explicit cloud consent and Cloud-only fail-closed behavior.
- TaskPlanner dispatching to deterministic local planning without probing cloud when consent is absent, and using cloud only when consent plus configured/validated availability are present.

The synthetic profiles verify selector behavior deterministically; they are not claimed to reproduce OEM memory-management or thermal behavior. Passing emulator CI verifies code paths and routing decisions, not physical handset performance. The separate Infinix X6525D, TECNO and Samsung device acceptance gate remains mandatory for measured hardware evidence.
