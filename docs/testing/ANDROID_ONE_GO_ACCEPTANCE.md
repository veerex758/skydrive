# SpaceDrive Android One-Go acceptance

This gate is executed in the Android CI workflow. A green build is not a production release unless the release APK and Android App Bundle are signed with the protected owner upload key.

## Required CI evidence

- Cloud gateway type checks, API contract checks, migration/RLS policy checks and cloud integration suites.
- Kotlin/JVM unit tests.
- Android emulator instrumentation tests, including task pause/recovery, encrypted backup restore across distinct Android Keystore aliases, wrong-passphrase/tamper rejection, Room 1-to-4 migration, navigation/lifecycle and manifest permission boundaries.
- Android debug lint.
- Debug APK and release APK/AAB build.
- Preview/Production build-config isolation.
- Release signing verification on protected main; feature-branch release candidates remain unsigned.
- SHA-256 checksum verification for produced APK/AAB artifacts.

## Explicit non-goals of an unsigned feature build

An unsigned APK/AAB is a build candidate only. It is not an upload-ready or distributable release. A protected main run fails the acceptance gate when the owner-signed APK/AAB is missing or invalid.

## Local-first data and recovery boundaries

The app-data backup allowlist contains task history, private notes and saved memories. Login sessions, device keys, audit history, installed models and media files are excluded. Restored records receive new local identifiers and are encrypted with the destination installation's Android Keystore key. Pending task approvals are reset for user review; approved actions are not replayed by restore.
