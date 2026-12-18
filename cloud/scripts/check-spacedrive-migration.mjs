import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { readFile } from "node:fs/promises";
import { PGlite } from "@electric-sql/pglite";
import { pgcrypto } from "@electric-sql/pglite/contrib/pgcrypto";

const db = new PGlite({ extensions: { pgcrypto } });
const userA = "00000000-0000-4000-8000-000000000001";
const userB = "00000000-0000-4000-8000-000000000002";
const entityId = "20000000-0000-4000-8000-000000000001";
const sha256 = (value) => createHash("sha256").update(value, "utf8").digest("hex");
const hashA = sha256("ciphertext-v1");
const hashB = sha256("ciphertext-v2");

async function asUser(userId, query, deviceSession = null) {
  await db.exec("RESET ROLE; SET ROLE authenticated;");
  await db.query("SELECT set_config('request.jwt.claim.sub', $1, false)", [userId]);
  const headers = deviceSession
    ? {
        "x-spacedrive-device-session": deviceSession.id,
        "x-spacedrive-device-proof": deviceSession.proof
      }
    : {};
  await db.query("SELECT set_config('request.headers', $1, false)", [JSON.stringify(headers)]);
  return query();
}

async function asDevice(userId, deviceSession, query) {
  return asUser(userId, query, deviceSession);
}

try {
  await db.exec(`
    CREATE ROLE anon;
    CREATE ROLE authenticated;
    CREATE ROLE service_role;
    CREATE SCHEMA auth;
    CREATE SCHEMA extensions;
    CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA extensions;
    CREATE TABLE auth.users (
      id uuid PRIMARY KEY,
      raw_user_meta_data jsonb NOT NULL DEFAULT '{}'::jsonb
    );
    CREATE FUNCTION auth.uid() RETURNS uuid LANGUAGE sql STABLE AS $$
      SELECT nullif(current_setting('request.jwt.claim.sub', true), '')::uuid
    $$;
  `);

  const migration = await readFile(
    new URL("../../supabase/migrations/20261217000100_spacedrive_foundation.sql", import.meta.url),
    "utf8"
  );
  await db.exec(migration);
  const envelopeMigration = await readFile(
    new URL("../../supabase/migrations/20261217000200_user_sync_key_envelopes.sql", import.meta.url),
    "utf8"
  );
  await db.exec(envelopeMigration);
  const integrityMigration = await readFile(
    new URL("../../supabase/migrations/20261217000300_sync_payload_integrity.sql", import.meta.url),
    "utf8"
  );
  await db.exec(integrityMigration);
  const conflictDeletionMigration = await readFile(
    new URL("../../supabase/migrations/20261217000400_conflict_deletion_resolution.sql", import.meta.url),
    "utf8"
  );
  await db.exec(conflictDeletionMigration);
  const closeSessionMigration = await readFile(
    new URL("../../supabase/migrations/20261217000500_close_device_session.sql", import.meta.url),
    "utf8"
  );
  await db.exec(closeSessionMigration);

  await db.exec(`
    GRANT USAGE ON SCHEMA auth TO authenticated;
    GRANT EXECUTE ON FUNCTION auth.uid() TO authenticated;
    INSERT INTO auth.users(id) VALUES ('${userA}'), ('${userB}');
  `);

  const noSessionProfileCount = await asUser(userA, async () => {
    const result = await db.query("SELECT count(*)::int AS count FROM public.spacedrive_profiles");
    return result.rows[0].count;
  });
  assert.equal(noSessionProfileCount, 0, "a valid Auth JWT without device proof must not read account data");
  await db.exec("RESET ROLE;");
  const profileCount = await db.query(
    "SELECT count(*)::int AS count FROM public.spacedrive_profiles WHERE user_id = $1",
    [userA]
  );
  assert.equal(profileCount.rows[0].count, 1, "auth signup trigger should create a private profile");

  const registeredDevices = await asUser(userA, async () => {
    const primary = await db.query(
      "SELECT public.spacedrive_register_device($1, 'Pixel primary', 'test-build') AS result",
      ["a".repeat(64)]
    );
    const secondary = await db.query(
      "SELECT public.spacedrive_register_device($1, 'Pixel secondary', 'test-build') AS result",
      ["b".repeat(64)]
    );
    return [primary.rows[0].result, secondary.rows[0].result];
  });
  const primaryDeviceId = registeredDevices[0].id;
  const secondaryDeviceId = registeredDevices[1].id;
  assert.ok(primaryDeviceId && secondaryDeviceId);
  const primarySession = await asUser(userA, async () => {
    const result = await db.query(
      "SELECT public.spacedrive_open_device_session($1, $2) AS result",
      [primaryDeviceId, "c".repeat(64)]
    );
    return { ...result.rows[0].result, proof: "c".repeat(64) };
  });
  const secondarySession = await asUser(userA, async () => {
    const result = await db.query(
      "SELECT public.spacedrive_open_device_session($1, $2) AS result",
      [secondaryDeviceId, "d".repeat(64)]
    );
    return { ...result.rows[0].result, proof: "d".repeat(64) };
  });
  assert.ok(primarySession.id && secondarySession.id);

  const closedSession = await asDevice(userA, primarySession, async () => {
    const result = await db.query(
      "SELECT public.spacedrive_close_device_session($1) AS result",
      [primarySession.id]
    );
    return result.rows[0].result;
  });
  assert.equal(closedSession.closed, true);
  await db.exec("RESET ROLE;");
  const primaryStillEnrolledResult = await db.query(
    "SELECT revoked_at FROM public.spacedrive_devices WHERE id = $1",
    [primaryDeviceId]
  );
  const primaryStillEnrolled = primaryStillEnrolledResult.rows[0].revoked_at;
  assert.equal(primaryStillEnrolled, null, "normal sign-out must close only the session, not revoke the device");
  const renewedPrimarySession = await asUser(userA, async () => {
    const result = await db.query(
      "SELECT public.spacedrive_open_device_session($1, $2) AS result",
      [primaryDeviceId, "e".repeat(64)]
    );
    return { ...result.rows[0].result, proof: "e".repeat(64) };
  });
  assert.ok(renewedPrimarySession.id, "the same enrolled device must be able to sign back in");

  const noDeviceKeyEnvelope = await asUser(userA, async () => {
    const result = await db.query(
      "SELECT count(*)::int AS count FROM public.spacedrive_user_key_envelopes"
    );
    return result.rows[0].count;
  });
  assert.equal(noDeviceKeyEnvelope, 0, "sync key envelopes must require an active device proof");

  const envelopeCount = await asDevice(userA, secondarySession, async () => {
    await db.query(`
      INSERT INTO public.spacedrive_user_key_envelopes(
        user_id, key_version, kdf_algorithm, kdf_iterations, salt, nonce, wrapped_key
      ) VALUES ($1, 1, 'PBKDF2WithHmacSHA256', 600000, $2, $3, $4)
    `, [userA, "a".repeat(32), "b".repeat(24), Buffer.alloc(48, 7).toString("base64")]);
    const result = await db.query(
      "SELECT count(*)::int AS count FROM public.spacedrive_user_key_envelopes"
    );
    return result.rows[0].count;
  });
  assert.equal(envelopeCount, 1, "an active device should be able to store its wrapped sync key envelope");
  const repeatedRegistration = await asUser(userA, async () => {
    const result = await db.query(
      "SELECT public.spacedrive_register_device($1, 'Pixel primary renamed', 'test-build-2') AS result",
      ["a".repeat(64)]
    );
    return result.rows[0].result;
  });
  assert.equal(repeatedRegistration.id, primaryDeviceId, "same device fingerprint must be idempotent");
  assert.equal(repeatedRegistration.display_name, "Pixel primary renamed");

  const firstWrite = await asDevice(userA, renewedPrimarySession, async () => {
    const result = await db.query(`
      SELECT public.spacedrive_sync_write($1, 'task', $2, 0, 'ciphertext-v1', $3, false) AS result
    `, [primaryDeviceId, entityId, hashA]);
    return result.rows[0].result;
  });
  assert.equal(firstWrite.status, "applied");
  assert.equal(firstWrite.version, 1);

  const preferenceEntityId = "20000000-0000-4000-8000-000000000004";
  const preferenceWrite = await asDevice(userA, renewedPrimarySession, async () => {
    const ciphertext = "encrypted-private-preference";
    const result = await db.query(
      "SELECT public.spacedrive_sync_write($1, 'preference', $2, 0, $3, $4, false) AS result",
      [primaryDeviceId, preferenceEntityId, ciphertext, sha256(ciphertext)]
    );
    return result.rows[0].result;
  });
  assert.equal(preferenceWrite.status, "applied");
  const storedPreference = await asDevice(userA, renewedPrimarySession, async () => {
    const result = await db.query(
      "SELECT entity_type, ciphertext FROM public.spacedrive_sync_items WHERE user_id = $1 AND entity_id = $2",
      [userA, preferenceEntityId]
    );
    return result.rows[0];
  });
  assert.equal(storedPreference.entity_type, "preference");
  assert.equal(storedPreference.ciphertext, "encrypted-private-preference");

  await asDevice(userA, renewedPrimarySession, async () => {
    await assert.rejects(
      db.query(
        "SELECT public.spacedrive_sync_write($1, 'task', $2, 0, 'ciphertext-tampered', $3, false)",
        [primaryDeviceId, "20000000-0000-4000-8000-000000000002", "f".repeat(64)]
      ),
      /sync_payload_hash_mismatch/
    );
  });

  const conflict = await asDevice(userA, secondarySession, async () => {
    const result = await db.query(`
      SELECT public.spacedrive_sync_write($1, 'task', $2, 0, 'ciphertext-v2', $3, false) AS result
    `, [secondaryDeviceId, entityId, hashB]);
    return result.rows[0].result;
  });
  assert.equal(conflict.status, "conflict", "stale writes must not overwrite newer data");
  assert.equal(conflict.server_version, 1);

  const conflictId = await asDevice(userA, renewedPrimarySession, async () => {
    const result = await db.query(`
      SELECT id FROM public.spacedrive_sync_conflicts
      WHERE user_id = $1 AND status = 'pending'
    `, [userA]);
    return result.rows[0].id;
  });
  const resolution = await asDevice(userA, renewedPrimarySession, async () => {
    const result = await db.query(`
      SELECT public.spacedrive_sync_resolve($1, 'keep_local', null, $2) AS result
    `, [conflictId, hashB]);
    return result.rows[0].result;
  });
  assert.equal(resolution.status, "resolved");
  assert.equal(resolution.version, 2);

  const stored = await asDevice(userA, renewedPrimarySession, async () => {
    const result = await db.query(`
      SELECT version, ciphertext FROM public.spacedrive_sync_items
      WHERE user_id = $1 AND entity_id = $2
    `, [userA, entityId]);
    return result.rows[0];
  });
  assert.equal(stored.version, 2);
  assert.equal(stored.ciphertext, "ciphertext-v2");

  const deletionEntityId = "20000000-0000-4000-8000-000000000003";
  const deletionRemote = await asDevice(userA, renewedPrimarySession, async () => {
    const result = await db.query(
      "SELECT public.spacedrive_sync_write($1, 'task', $2, 0, 'ciphertext-remote', $3, false) AS result",
      [primaryDeviceId, deletionEntityId, sha256("ciphertext-remote")]
    );
    return result.rows[0].result;
  });
  assert.equal(deletionRemote.status, "applied");
  const deletionConflict = await asDevice(userA, secondarySession, async () => {
    const result = await db.query(
      "SELECT public.spacedrive_sync_write($1, 'task', $2, 0, 'ciphertext-tombstone', $3, true) AS result",
      [secondaryDeviceId, deletionEntityId, sha256("ciphertext-tombstone")]
    );
    return result.rows[0].result;
  });
  assert.equal(deletionConflict.status, "conflict");
  const deletionConflictId = await asDevice(userA, secondarySession, async () => {
    const result = await db.query(
      "SELECT id FROM public.spacedrive_sync_conflicts WHERE user_id = $1 AND entity_id = $2 AND status = 'pending'",
      [userA, deletionEntityId]
    );
    return result.rows[0].id;
  });
  await asDevice(userA, secondarySession, async () => {
    await db.query(
      "SELECT public.spacedrive_sync_resolve($1, 'keep_local', null, $2, true)",
      [deletionConflictId, sha256("ciphertext-tombstone")]
    );
  });
  const deletionTimestamp = await db.query(
    "SELECT deleted_at FROM public.spacedrive_sync_items WHERE user_id = $1 AND entity_id = $2",
    [userA, deletionEntityId]
  );
  assert.ok(deletionTimestamp.rows[0].deleted_at, "resolving to a local deletion must preserve its tombstone");

  const wrongProofCount = await asUser(userA, async () => {
    const result = await db.query("SELECT count(*)::int AS count FROM public.spacedrive_sync_items");
    return result.rows[0].count;
  });
  assert.equal(wrongProofCount, 0, "a valid Auth JWT without device proof must not read ciphertext");

  const crossUserCount = await asUser(userB, async () => {
    const result = await db.query("SELECT count(*)::int AS count FROM public.spacedrive_sync_items");
    return result.rows[0].count;
  });
  assert.equal(crossUserCount, 0, "RLS must prevent cross-user data visibility");

  const revoked = await asDevice(userA, secondarySession, async () => {
    const result = await db.query(
      "SELECT public.spacedrive_revoke_device($1) AS result",
      [primaryDeviceId]
    );
    return result.rows[0].result;
  });
  assert.equal(revoked.revoked, true, "the owner should be able to revoke their own device");

  const revokedDeviceReadCount = await asDevice(userA, renewedPrimarySession, async () => {
    const result = await db.query("SELECT count(*)::int AS count FROM public.spacedrive_sync_items");
    return result.rows[0].count;
  });
  assert.equal(revokedDeviceReadCount, 0, "revocation must block reads while the Auth JWT remains valid");

  await asDevice(userA, renewedPrimarySession, async () => {
    await assert.rejects(
      db.query(
        "SELECT public.spacedrive_sync_write($1, 'task', $2, 2, 'ciphertext-v3', $3, false)",
        [primaryDeviceId, entityId, hashA]
      ),
      /device_session_required/
    );
  });

  const crossUserDeviceWriteDenied = await asUser(userB, async () => {
    await assert.rejects(
      db.query(`
        SELECT public.spacedrive_sync_write($1, 'task', $2, 1, 'bad', $3, false)
      `, [primaryDeviceId, entityId, hashA]),
      /device_session_required/
    );
    return true;
  });
  assert.equal(crossUserDeviceWriteDenied, true);

  await asUser(userA, async () => {
    await assert.rejects(
      db.query(
        "SELECT public.spacedrive_open_device_session($1, $2)",
        [primaryDeviceId, "f".repeat(64)]
      ),
      /device_not_authorized/
    );
  });

  const revokedDeviceCannotRegisterAgain = await asUser(userA, async () => {
    await assert.rejects(
      db.query(
        "SELECT public.spacedrive_register_device($1, 'Pixel primary', 'test-build')",
        ["a".repeat(64)]
      ),
      /device_revoked/
    );
    return true;
  });
  assert.equal(revokedDeviceCannotRegisterAgain, true);

  const forgedAuditDenied = await asDevice(userA, secondarySession, async () => {
    await assert.rejects(
      db.query(
        "INSERT INTO public.spacedrive_audit_events(user_id, event_type) VALUES ($1, 'forged_event')",
        [userA]
      ),
      /permission denied/
    );
    return true;
  });
  assert.equal(forgedAuditDenied, true, "authenticated clients must not forge server audit events");

  const hashColumnDenied = await asDevice(userA, secondarySession, async () => {
    await assert.rejects(
      db.query("SELECT device_proof_hash FROM public.spacedrive_device_sessions LIMIT 1"),
      /permission denied|column/i
    );
    return true;
  });
  assert.equal(hashColumnDenied, true, "authenticated clients must not read refresh-token hashes");

  const rlsTables = await db.query(`
    SELECT count(*)::int AS count FROM pg_tables
    WHERE schemaname = 'public' AND tablename LIKE 'spacedrive_%' AND rowsecurity
  `);
  assert.equal(rlsTables.rows[0].count, 8, "all SpaceDrive tables must enable RLS");

  process.stdout.write(
    "SpaceDrive migrations passed: 8 RLS tables, close-versus-revoke semantics, per-device proof headers, immediate revocation, wrapped-key envelope access, payload hash enforcement, safe registration, encrypted sync CAS, conflict resolution, cross-user isolation, audit forgery prevention and proof-hash privacy.\\n"
  );
} catch (error) {
  process.stderr.write((error?.stack ?? String(error)) + "\\n");
  process.exitCode = 1;
} finally {
  await db.close();
}
