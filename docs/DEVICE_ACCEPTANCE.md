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

## Adaptive model acceptance

1. Capture the actual device profile first: CPU ABIs, app process bitness, processor count, total/available physical RAM, Android low-memory threshold/state, thermal status and free storage.
2. SpaceDrive requires at least 800 MB free storage for model download/import and verified private copy. A recognized runtime ABI and enough total physical RAM for the smallest supported context are also required for installation.
3. Download/import eligibility and load-now eligibility are separate. A phone may be a valid installation candidate while current available RAM is too low to load Qwen3.
4. For the recorded Infinix X6525D assessment with approximately 685 MB available RAM, expected behavior is LIGHTWEIGHT mode and a blocked Qwen3 load at that snapshot. If its ABI, total physical RAM and free storage are adequate, the user may install the model for later; SpaceDrive must not imply that installation makes it loadable now.
5. Refresh the profile after closing other apps, rebooting or allowing the phone to cool. Re-evaluate context fit from current physical memory; never cache an old "eligible" result after memory conditions change.
6. On a device whose current profile is eligible, load the CPU model, run all three benchmark prompts, save the report and note load failures, heat or slowdowns.
7. Unload the model and check that app PSS falls. Repeat after reboot and after a simulated/observed Android memory-pressure event.

Do not weaken adaptive memory estimates or safety margins purely to make the test pass. First record available physical RAM, Android low-memory state and threshold, total RAM, thermal state, free storage and observed process PSS. Android app memory class is diagnostic only and is not a hard eligibility gate. MemFusion/virtual RAM must not be counted as physical RAM. A model that causes system instability is not an acceptable success.

When the full-model guard blocks loading, verify the lightweight fallback can prepare each supported request: open Settings, save a private note, search Maps, open a valid HTTPS link and prepare the dialer. Confirm unsupported/ambiguous requests are rejected and every resulting step still waits for explicit approval. This fallback is deterministic and is not a smaller generative model.

The exact Qwen3 runtime requirement on the Infinix remains unmeasured until a successful controlled load and benchmark are captured on that handset. Its recorded approximately 685 MB available-RAM assessment is a reason to remain in lightweight mode at that snapshot, not a permanent model-wide verdict. The adaptive memory budget is a conservative preflight estimate, not a measured device-specific requirement. It accounts for weights, KV cache, inference buffers, runtime overhead, safety margin and Android reserve. The current build selects CPU inference only; it does not claim GPU or NPU acceleration.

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
