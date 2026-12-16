# SpaceDrive

SpaceDrive is an Android-first, local-first personal assistant built around assisted control. It is designed to interpret requests on-device, prepare a bounded plan and wait for the user's approval before any supported action is attempted.

## Product direction

- **Platform:** Native Android with Kotlin and Jetpack Compose.
- **Intelligence:** Local on-device model runtime; no mandatory cloud inference.
- **Control:** Assisted. The user reviews the exact operation before it can run.
- **First device target:** Infinix X6525D, Android 14, reported 4 GB RAM.
- **Design:** Graphite & Field — Warm Bone, Carbon Ink, Field Green and restrained Copper.
- **Minimum Android version:** Android 8.0 (API 26).
- **Build target:** Android 16 (API 36).

## Current implementation status

This repository contains a branded Compose foundation, a five-destination app shell, a custom light/dark theme, a typed task lifecycle and a replaceable local-model interface.

It is **not yet a finished computer-use agent**. The local model runtime is not connected, requests are currently saved as session-only drafts, and no phone actions or screen capture are enabled. The app must not imply that these features are operational until their implementation and tests exist.

## Build

Use JDK 17, Android SDK Platform 36 and Gradle 8.11.1. GitHub Actions runs unit tests, assembles a debug APK and retains it as the SpaceDrive debug APK artifact.

## Safety and privacy

1. Model output never executes actions directly.
2. A deterministic capability policy validates every proposed operation.
3. Approval applies only to the exact reviewed plan revision.
4. High-impact actions require fresh confirmation; critical financial or credential steps remain with the user.
5. The user can stop an active task.
6. Screen content, passwords, PINs, OTPs and payment credentials are not sent to a cloud AI service.
7. Android platform restrictions and Google Play policies are product requirements, not obstacles to bypass.

See docs/ARCHITECTURE.md, docs/SAFETY.md and docs/ROADMAP.md.
