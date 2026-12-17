# SpaceDrive Supabase foundation

This directory contains the dedicated SpaceDrive durable-data migration. It must be applied to a new, SpaceDrive-only Supabase project.

## What the migration creates

- spacedrive_profiles: one profile per Supabase Auth user.
- spacedrive_devices: user-owned device identity, last-seen metadata and revocation state.
- spacedrive_device_sessions: server-managed session metadata; raw refresh tokens are not stored.
- spacedrive_sync_items: client-encrypted task, note, preference and file-reference snapshots with monotonic versions.
- spacedrive_sync_conflicts: preserves both encrypted versions when stale/concurrent writes occur.
- spacedrive_file_references: encrypted metadata only. Local Android paths are never uploaded.
- spacedrive_audit_events: per-user append-only security/activity events.

All seven tables have row-level security. Sync writes go through spacedrive_sync_write, which validates authenticated ownership of the device and compares the caller's expected version. A stale write creates a conflict instead of overwriting a newer snapshot. spacedrive_sync_resolve provides explicit keep-local, keep-remote and merged resolution.

## Validation

From cloud/:

    npm ci
    npm run db:migration:check

The check executes the migration in PGlite, then verifies profile creation, per-user RLS, ownership checks, compare-and-swap sync writes, conflict preservation/resolution and refresh-token hash privacy.

## Provisioning requirements

1. Create a dedicated project named spacedrive-core in an organization selected by the project owner.
2. Apply migrations/20261217000100_spacedrive_foundation.sql.
3. Enable the desired Supabase Auth providers and configure email confirmation/password recovery.
4. Add the project's HTTPS URL and public anon/publishable key to the SpaceDrive Vercel and Android build configuration. Never use a service-role key in the Android app.
5. Configure Preview first. Verify signup, login, per-user isolation, multi-device registration/revocation and sync conflict cases before Production.
6. Keep the Commerce, ProofPort and Aivanta databases isolated.

The Victor Supabase organization currently has two active free projects and rejected creation of a third. This migration has not been applied to any live project. Existing projects were not paused, deleted or modified.

## Android account configuration

Android uses separate Gradle properties/environment variables for Preview and Production:

- SPACEDRIVE_SUPABASE_URL_PREVIEW and SPACEDRIVE_SUPABASE_ANON_KEY_PREVIEW
- SPACEDRIVE_SUPABASE_URL_PRODUCTION and SPACEDRIVE_SUPABASE_ANON_KEY_PRODUCTION

GitHub Actions reads these from repository Variables with the same names. Both URL/key pairs may be blank while the dedicated project is unavailable; the account UI stays disabled in that build. Configure Preview first and Production only after the production project is approved. The debug APK uses Preview values; the release APK uses Production values and never inherits Preview. Gradle rejects secret/service-role keys before they can be packaged.
