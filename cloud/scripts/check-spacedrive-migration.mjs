import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { PGlite } from "@electric-sql/pglite";

const db = new PGlite();
const userA = "00000000-0000-4000-8000-000000000001";
const userB = "00000000-0000-4000-8000-000000000002";
const entityId = "20000000-0000-4000-8000-000000000001";
const hashA = "1".repeat(64);
const hashB = "2".repeat(64);

async function asUser(userId, query) {
  await db.exec("RESET ROLE; SET ROLE authenticated;");
  await db.query("SELECT set_config('request.jwt.claim.sub', $1, false)", [userId]);
  return query();
}

try {
  await db.exec(`
    CREATE ROLE anon;
    CREATE ROLE authenticated;
    CREATE ROLE service_role;
    CREATE SCHEMA auth;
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

  await db.exec(`
    GRANT USAGE ON SCHEMA auth TO authenticated;
    GRANT EXECUTE ON FUNCTION auth.uid() TO authenticated;
    INSERT INTO auth.users(id) VALUES ('${userA}'), ('${userB}');
  `);

  const profileCount = await asUser(userA, async () => {
    const result = await db.query("SELECT count(*)::int AS count FROM public.spacedrive_profiles");
    return result.rows[0].count;
  });
  assert.equal(profileCount, 1, "auth signup trigger should create a private profile");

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
  const repeatedRegistration = await asUser(userA, async () => {
    const result = await db.query(
      "SELECT public.spacedrive_register_device($1, 'Pixel primary renamed', 'test-build-2') AS result",
      ["a".repeat(64)]
    );
    return result.rows[0].result;
  });
  assert.equal(repeatedRegistration.id, primaryDeviceId, "same device fingerprint must be idempotent");
  assert.equal(repeatedRegistration.display_name, "Pixel primary renamed");

  const firstWrite = await asUser(userA, async () => {
    const result = await db.query(`
      SELECT public.spacedrive_sync_write($1, 'task', $2, 0, 'ciphertext-v1', $3, false) AS result
    `, [primaryDeviceId, entityId, hashA]);
    return result.rows[0].result;
  });
  assert.equal(firstWrite.status, "applied");
  assert.equal(firstWrite.version, 1);

  const conflict = await asUser(userA, async () => {
    const result = await db.query(`
      SELECT public.spacedrive_sync_write($1, 'task', $2, 0, 'ciphertext-v2', $3, false) AS result
    `, [secondaryDeviceId, entityId, hashB]);
    return result.rows[0].result;
  });
  assert.equal(conflict.status, "conflict", "stale writes must not overwrite newer data");
  assert.equal(conflict.server_version, 1);

  const conflictId = await asUser(userA, async () => {
    const result = await db.query(`
      SELECT id FROM public.spacedrive_sync_conflicts
      WHERE user_id = $1 AND status = 'pending'
    `, [userA]);
    return result.rows[0].id;
  });
  const resolution = await asUser(userA, async () => {
    const result = await db.query(`
      SELECT public.spacedrive_sync_resolve($1, 'keep_local', null, $2) AS result
    `, [conflictId, hashB]);
    return result.rows[0].result;
  });
  assert.equal(resolution.status, "resolved");
  assert.equal(resolution.version, 2);

  const stored = await asUser(userA, async () => {
    const result = await db.query(`
      SELECT version, ciphertext FROM public.spacedrive_sync_items
      WHERE user_id = $1 AND entity_id = $2
    `, [userA, entityId]);
    return result.rows[0];
  });
  assert.equal(stored.version, 2);
  assert.equal(stored.ciphertext, "ciphertext-v2");

  const crossUserCount = await asUser(userB, async () => {
    const result = await db.query("SELECT count(*)::int AS count FROM public.spacedrive_sync_items");
    return result.rows[0].count;
  });
  assert.equal(crossUserCount, 0, "RLS must prevent cross-user data visibility");

  const revoked = await asUser(userA, async () => {
    const result = await db.query(
      "SELECT public.spacedrive_revoke_device($1) AS result",
      [primaryDeviceId]
    );
    return result.rows[0].result;
  });
  assert.equal(revoked.revoked, true, "the owner should be able to revoke their own device");

  await asUser(userA, async () => {
    await assert.rejects(
      db.query(
        "SELECT public.spacedrive_sync_write($1, 'task', $2, 2, 'ciphertext-v3', $3, false)",
        [primaryDeviceId, entityId, hashA]
      ),
      /device_not_authorized/
    );
  });

  const crossUserDeviceWriteDenied = await asUser(userB, async () => {
    await assert.rejects(
      db.query(`
        SELECT public.spacedrive_sync_write($1, 'task', $2, 1, 'bad', $3, false)
      `, [primaryDeviceId, entityId, hashA]),
      /device_not_authorized/
    );
    return true;
  });
  assert.equal(crossUserDeviceWriteDenied, true);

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

  const forgedAuditDenied = await asUser(userA, async () => {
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

  const hashColumnDenied = await asUser(userA, async () => {
    await assert.rejects(
      db.query("SELECT refresh_token_hash FROM public.spacedrive_device_sessions LIMIT 1"),
      /permission denied|column/i
    );
    return true;
  });
  assert.equal(hashColumnDenied, true, "authenticated clients must not read refresh-token hashes");

  const rlsTables = await db.query(`
    SELECT count(*)::int AS count FROM pg_tables
    WHERE schemaname = 'public' AND tablename LIKE 'spacedrive_%' AND rowsecurity
  `);
  assert.equal(rlsTables.rows[0].count, 7, "all SpaceDrive tables must enable RLS");

  process.stdout.write(
    "SpaceDrive migration checks passed: 7 RLS tables, signup profiles, safe device registration/revocation, encrypted sync CAS, conflict preservation/resolution, cross-user isolation, audit forgery prevention and session-token privacy.\\n"
  );
} catch (error) {
  process.stderr.write((error?.stack ?? String(error)) + "\\n");
  process.exitCode = 1;
} finally {
  await db.close();
}
