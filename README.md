# SpaceDrive

SpaceDrive is a native Android personal assistant built around local inference and deliberate user control. The app proposes a small, validated task plan and waits for approval on each concrete step.

## Product

- Android app (minSdk 26; compile/target SDK 36)
- Local model runtime: LiteRT-LM with the Qwen3 0.6B dynamic INT4 model
- Model download remains outside the APK, is user-triggered, and is SHA-256 verified before loading
- Five app sections: Assistant, Tasks, Models, Activity and Settings
- Warm Bone / Carbon Ink / Field Green / restrained Copper design system
- Assisted control: no arbitrary accessibility-driven tapping or silent automation

## Implemented in this branch

- Jetpack Compose app shell and Graphite & Field light/dark theme
- LiteRT-LM runtime owner with background initialization, generation cancellation and model release
- Device RAM/storage profile, model download/progress/cancel, published SHA-256 verification and private model storage
- Local prompt planner with a strict four-capability allowlist and bounded JSON plan parser
- Per-step approval UI showing the exact operation value; plan revision hash binding
- Narrow Android handoffs: open Settings, open browser to HTTPS, open dialer with number prepared (no call), save encrypted private note
- Room task history and settings encrypted using Android Keystore AES-256-GCM
- Recovery marks approved/in-flight tasks uncertain after process death; it never blindly repeats them
- Basic model benchmark screen measures this handset's first-chunk latency, aggregate output characters/sec and before/after app PSS

## Important limitations

This is not unrestricted computer-use automation. It does not read notifications, record screens, enter credentials, send messages, make calls or authorize purchases/payments. External-app actions report HANDOFF_OPENED, not that the external action completed. No AccessibilityService or MediaProjection integration is enabled.

The Qwen3 0.6B INT4 artifact is about 328 MiB (file transfer is roughly 343 MB) and licensed Apache 2.0. The published memory figures are measurements on other devices and are not an Infinix X6525D benchmark. The app blocks model loading when available RAM is below its current 2,200 MB safety threshold; that threshold must be reviewed using real device measurements.

## Build and verify

Use JDK 21, Gradle 8.14.1, Android SDK Platform 36, AGP 8.13.2 and Kotlin 2.5.0. LiteRT-LM publishes Java 21 class files, so the build must run on JDK 21; the app's own Java/Kotlin bytecode target remains JVM 17 for Android compatibility.

GitHub Actions runs unit tests, Android lint, a debug APK build, release APK and App Bundle builds, and SHA-256 checksums. Without owner-supplied release signing secrets, release outputs are unsigned candidates only.

## Release signing

The release build reads signing material only from these environment variables:

- SPACEDRIVE_KEYSTORE_FILE
- SPACEDRIVE_KEYSTORE_PASSWORD
- SPACEDRIVE_KEY_ALIAS
- SPACEDRIVE_KEY_PASSWORD

For GitHub Actions, store the keystore as SPACEDRIVE_KEYSTORE_BASE64 and the remaining three values as protected repository secrets. Never commit the JKS file or passwords. An unsigned release build is not distributable.

## Safety and privacy

Task text, plans, notes and saved preferences are encrypted at rest with Android Keystore. Model inference is local. Internet permission is used for user-initiated model download. No special phone-control permission is requested. All external handoffs remain visible and user-triggered.
