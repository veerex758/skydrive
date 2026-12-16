# Skydive

Skydive is an Android-first, local-first assistant designed around assisted control: it proposes a plan and waits for the user's approval before any supported action is attempted.

## Current status

This repository is the foundation of the Android application. The first milestone is a buildable native Android shell and a safe architecture. It is **not yet an operational phone-control agent**.

- Native Android app: Kotlin + Jetpack Compose
- Minimum Android version: Android 8.0 (API 26)
- Initial validation target: Android 14 phone with 4 GB RAM
- AI architecture: on-device inference
- Control model: explicit user approval
- Distribution targets: Google Play and direct APK, subject to platform and store policy compliance

## Build

Open in Android Studio with JDK 17 and Android SDK 35, or use the GitHub Actions workflow to build a debug APK on a hosted runner. The Android CI workflow runs on pushes to `main`, pull requests, and manual dispatch.

## Principles

1. No cloud AI dependency for core inference.
2. Model output never executes actions directly.
3. Sensitive actions require specific confirmation.
4. The user can stop an active task.
5. Screen contents and credentials are not uploaded to a cloud AI service.
6. Android platform restrictions and Google Play policies are requirements, not obstacles to bypass.

See `docs/ARCHITECTURE.md`, `docs/SAFETY.md`, and `docs/ROADMAP.md`.

## Current limitations

The starter app demonstrates the proposal/approval interface only. It does not yet include a bundled model, screen capture, accessibility interaction, or task execution. These will be added after device benchmarking, safety design and Android policy review.
