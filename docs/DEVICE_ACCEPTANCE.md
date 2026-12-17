# SpaceDrive physical-device acceptance

Target: Infinix X6525D, Android 14, reported 4 GB RAM.

The GitHub hosted runner cannot measure this handset. Record values from the actual phone; do not substitute model-card results from Pixel or Galaxy devices.

## Install the debug APK

1. Download the spacedrive-android-builds GitHub Actions artifact after CI succeeds.
2. Extract app-debug.apk from the artifact.
3. With Android Platform Tools installed and USB debugging enabled, connect the Infinix and run these commands on your computer:

    adb devices
    adb install -r app-debug.apk
    adb shell monkey -p com.skydive.agent.debug 1

The package name for a release build is com.skydive.agent; the debug package adds .debug.

## Capture device baseline

Run these commands from the connected computer:

    adb shell getprop ro.product.manufacturer
    adb shell getprop ro.product.model
    adb shell getprop ro.hardware
    adb shell getprop ro.build.version.release
    adb shell getprop ro.build.version.sdk
    adb shell getprop ro.product.cpu.abilist
    adb shell cat /proc/meminfo
    adb shell df -h /data
    adb shell dumpsys meminfo com.skydive.agent.debug

Also save the in-app Device Profile from Models.

## Model acceptance

1. Check free storage; the app requires at least 800 MB before downloading.
2. Start the Qwen3 0.6B INT4 model download and verify progress, cancel and retry.
3. Verify the app reports checksum success before the Model Load control becomes available.
4. Turn Airplane Mode on after installation.
5. Load the CPU model, run all three benchmark prompts, save the report and note load failures, heat or slowdowns.
6. Unload the model and check that app PSS falls.
7. Repeat after reboot.

Do not weaken adaptive memory estimates or safety margins purely to make the test pass. First record available physical RAM, Android low-memory state and threshold, total RAM, thermal state, free storage and observed process PSS. Android app memory class is diagnostic only and is not a hard eligibility gate. MemFusion/virtual RAM must not be counted as physical RAM. A model that causes system instability is not an acceptable success.

When the full-model guard blocks loading, verify the lightweight fallback can prepare each supported request: open Settings, save a private note, search Maps, open a valid HTTPS link and prepare the dialer. Confirm unsupported/ambiguous requests are rejected and every resulting step still waits for explicit approval. This fallback is deterministic and is not a smaller generative model.

The exact Qwen3 runtime requirement on the Infinix remains unmeasured until a successful controlled load and benchmark are captured on that handset. The adaptive memory budget is a conservative preflight estimate, not a measured device-specific requirement. It accounts for weights, KV cache, inference buffers, runtime overhead, safety margin and Android reserve.

## Onboarding and permission centre acceptance

- Complete first-run onboarding and confirm that local-first processing, cloud opt-in, supported boundaries and action approval are explained.
- Open Settings > Review permissions. Confirm Internet and network-state permissions show their purpose and Android grant state.
- Confirm no runtime permission prompts are requested for these normal install-time permissions.
- Open Android app settings to inspect available OS-level network controls.

## Task and recovery acceptance

- Create plans for OPEN_SETTINGS, OPEN_DIALER, OPEN_WEB_LINK and SAVE_LOCAL_NOTE.
- Verify an unsupported capability is rejected.
- Confirm no step runs before an explicit approval.
- Confirm the dialer only opens the dialer; it never places a call.
- Confirm web links require HTTPS.
- Confirm note content is displayed for review and saved encrypted.
- Force-stop the app after approval but before/during a handoff; relaunch and confirm the task is marked uncertain and is not automatically repeated.
- Revoke network connectivity during model download and verify Android can resume or report a clear failure.
- Clear task and note history; confirm model and appearance settings remain.

## Evidence to retain

- App version and commit SHA.
- Device model, Android build, ABI and baseline RAM/storage.
- Model file name, byte count and expected/actual SHA-256.
- Model load time, first-chunk latency, output characters/sec, app PSS, available RAM, thermal state and battery before/after.
- Screenshots or short recordings of approval, cancellation, offline mode and uncertain recovery.
- CI run URL and APK/AAB checksums.

A benchmark is considered completed only when measured on the Infinix and retained with the above device facts.
