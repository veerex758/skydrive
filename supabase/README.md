# SpaceDrive Supabase foundation

This directory contains the dedicated SpaceDrive durable-data migration. It must be applied to a new, SpaceDrive-only Supabase project.

## What the migration creates

- spacedrive_profiles: one profile per Supabase Auth user.
- spacedrive_devices: user-owned device identity, last-seen metadata and revocation state.
- spacedrive_device_sessions: per-installation device-proof hashes, expiry and revocation metadata; raw proof values are never stored.
- spacedrive_sync_items: client-encrypted task, note, preference and file-reference snapshots with monotonic versions.
- spacedrive_sync_conflicts: preserves both encrypted versions when stale/concurrent writes occur.
- spacedrive_file_references: encrypted metadata only. Local Android paths are never uploaded.
- spacedrive_audit_events: per-user append-only security/activity events.

The seven foundation tables and the user sync-key envelope table all have row-level security (eight tables total). Protected table requests must carry both the Supabase Auth JWT and the x-spacedrive-device-session plus x-spacedrive-device-proof headers. The database hashes the proof with the installed pgcrypto extension and checks the active session/device on every request. Revoking a device invalidates its data access immediately, even if its Auth JWT has not yet expired. Sync writes go through spacedrive_sync_write, which also binds the write to the current device and compares the caller's expected version. A stale write creates a conflict instead of overwriting a newer snapshot. spacedrive_sync_resolve provides explicit keep-local, keep-remote and merged resolution. Migrations 00200–00400 add a passphrase-wrapped sync-key envelope, a database-side SHA-256 ciphertext integrity trigger and conflict resolution that preserves local deletion tombstones. Migration 00500 lets a normal sign-out close only the current device proof session while leaving the device enrollment active; remote device revocation remains permanent.

## Validation

From cloud/:

    npm ci
    npm run db:migration:check

The check executes the migration in PGlite with the pgcrypto extension, then verifies signup profile creation, mandatory per-device proofs, immediate access denial after device revocation, per-user RLS, device ownership, compare-and-swap sync writes, conflict preservation/resolution, audit forgery prevention and device-proof hash privacy.

## Provisioning requirements

1. Create a dedicated project named spacedrive-core in an organization selected by the project owner.
2. Apply migrations in timestamp order: 00100 foundation, 00200 user key envelope, 00300 sync payload integrity, 00400 conflict deletion resolution, and 00500 close-device-session support.
3. Enable the desired Supabase Auth providers and configure email confirmation/password recovery.
4. Add the project's HTTPS URL and public anon/publishable key to the SpaceDrive Vercel and Android build configuration. Never use a service-role key in the Android app.
5. Configure Preview first. Verify signup, login, per-user isolation, multi-device registration/revocation and sync conflict cases before Production.
6. Keep the Commerce, ProofPort and Aivanta databases isolated.

The dedicated project spacedrive-core is provisioned and healthy in the separately selected connected organization (project ref sagwweyogrygxdwwzofy, region eu-west-1). The five SpaceDrive migrations are applied. The existing Aivanta and Commerce projects were not modified.

## Android account configuration

Android uses separate Gradle properties/environment variables for Preview and Production:

- SPACEDRIVE_SUPABASE_URL_PREVIEW and SPACEDRIVE_SUPABASE_ANON_KEY_PREVIEW
- SPACEDRIVE_SUPABASE_URL_PRODUCTION and SPACEDRIVE_SUPABASE_ANON_KEY_PRODUCTION

GitHub Actions reads these from repository Variables with the same names. The Preview URL and public publishable key are wired into Android CI. The client supports email auth, device-proof sessions, wrapped user sync-key setup/recovery and manual encrypted task/note synchronization. Configure Production only after the production gateway and dedicated production Supabase environment are approved. The debug APK uses Preview values; the release APK uses Production values and never inherits Preview. Gradle rejects secret/service-role keys before they can be packaged.
