-- SpaceDrive foundation storage. Apply only to a dedicated SpaceDrive Supabase project.
-- User content is client-encrypted; the database stores ciphertext and metadata only.
-- pgcrypto hashes per-device proof tokens so their plaintext never reaches Postgres.
create extension if not exists pgcrypto with schema extensions;

create table if not exists public.spacedrive_profiles (
    user_id uuid primary key references auth.users(id) on delete cascade,
    display_name text not null default '' check (char_length(display_name) <= 120),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create table if not exists public.spacedrive_devices (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    device_fingerprint_hash text not null check (device_fingerprint_hash ~ '^[0-9a-f]{64}$'),
    display_name text not null check (char_length(btrim(display_name)) between 1 and 80),
    platform text not null default 'android' check (platform in ('android')),
    app_version text not null default '' check (char_length(app_version) <= 40),
    public_key text,
    last_seen_at timestamptz,
    revoked_at timestamptz,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    unique (user_id, device_fingerprint_hash),
    unique (id, user_id)
);

create index if not exists spacedrive_devices_user_last_seen_idx
    on public.spacedrive_devices(user_id, last_seen_at desc nulls last);

-- Session hashes only; raw access/refresh tokens remain outside Postgres.
create table if not exists public.spacedrive_device_sessions (
    id uuid primary key,
    user_id uuid not null references auth.users(id) on delete cascade,
    device_id uuid not null,
    device_proof_hash text not null check (device_proof_hash ~ '^[0-9a-f]{64}$'),
    created_at timestamptz not null default now(),
    last_used_at timestamptz not null default now(),
    expires_at timestamptz not null,
    revoked_at timestamptz,
    revoke_reason text not null default '' check (char_length(revoke_reason) <= 240),
    foreign key (device_id, user_id)
      references public.spacedrive_devices(id, user_id) on delete cascade
);

create index if not exists spacedrive_device_sessions_user_idx
    on public.spacedrive_device_sessions(user_id, created_at desc);
create index if not exists spacedrive_device_sessions_device_idx
    on public.spacedrive_device_sessions(device_id, expires_at desc);

-- Payloads are encrypted on the client before upload; version/hash comparison is server-side.
create table if not exists public.spacedrive_sync_items (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    device_id uuid not null,
    entity_type text not null check (entity_type in ('task', 'note', 'preference', 'file_reference')),
    entity_id uuid not null,
    version bigint not null check (version > 0),
    ciphertext text not null check (char_length(ciphertext) between 1 and 1048576),
    payload_sha256 text not null check (payload_sha256 ~ '^[0-9a-f]{64}$'),
    deleted_at timestamptz,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    foreign key (device_id, user_id)
      references public.spacedrive_devices(id, user_id) on delete cascade,
    unique (user_id, entity_type, entity_id)
);

create index if not exists spacedrive_sync_items_pull_idx
    on public.spacedrive_sync_items(user_id, updated_at, id);

create table if not exists public.spacedrive_sync_conflicts (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    device_id uuid not null,
    entity_type text not null check (entity_type in ('task', 'note', 'preference', 'file_reference')),
    entity_id uuid not null,
    expected_version bigint not null check (expected_version >= 0),
    actual_version bigint not null check (actual_version >= 0),
    local_ciphertext text not null check (char_length(local_ciphertext) between 1 and 1048576),
    remote_ciphertext text,
    status text not null default 'pending' check (status in ('pending', 'resolved', 'abandoned')),
    resolution text check (resolution in ('keep_local', 'keep_remote', 'merged')),
    created_at timestamptz not null default now(),
    resolved_at timestamptz,
    foreign key (device_id, user_id)
      references public.spacedrive_devices(id, user_id) on delete cascade
);

create index if not exists spacedrive_sync_conflicts_user_pending_idx
    on public.spacedrive_sync_conflicts(user_id, created_at desc)
    where status = 'pending';

-- Absolute Android file paths are never synchronized. Local-only files stay local.
create table if not exists public.spacedrive_file_references (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    device_id uuid not null,
    encrypted_metadata text not null check (char_length(encrypted_metadata) between 1 and 65536),
    content_sha256 text check (content_sha256 is null or content_sha256 ~ '^[0-9a-f]{64}$'),
    byte_size bigint check (byte_size is null or byte_size >= 0),
    storage_mode text not null default 'local_only' check (storage_mode in ('local_only', 'user_uploaded')),
    storage_object_path text,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    foreign key (device_id, user_id)
      references public.spacedrive_devices(id, user_id) on delete cascade,
    check (
      (storage_mode = 'local_only' and storage_object_path is null) or
      (storage_mode = 'user_uploaded' and storage_object_path is not null)
    )
);

create table if not exists public.spacedrive_audit_events (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references auth.users(id) on delete cascade,
    device_id uuid,
    event_type text not null check (event_type ~ '^[a-z][a-z0-9_]{1,79}$'),
    encrypted_details text not null default '' check (char_length(encrypted_details) <= 65536),
    created_at timestamptz not null default now(),
    foreign key (device_id, user_id)
      references public.spacedrive_devices(id, user_id) on delete set null (device_id)
);

create index if not exists spacedrive_audit_events_user_created_idx
    on public.spacedrive_audit_events(user_id, created_at desc);

-- Every app-facing data request must present an unexpired device session proof.
-- The raw proof is sent over TLS in a dedicated header; only its SHA-256 hash is
-- stored in this database. Revoking a phone invalidates its proof immediately,
-- even while its Supabase Auth JWT is otherwise still within its expiry window.
create or replace function public.spacedrive_current_device_id()
returns uuid
language plpgsql
stable
security definer
set search_path = public, auth, extensions, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_headers jsonb;
    v_session_id uuid;
    v_proof text;
    v_device_id uuid;
begin
    if v_user_id is null then
        return null;
    end if;

    v_headers := coalesce(nullif(current_setting('request.headers', true), ''), '{}')::jsonb;
    v_session_id := nullif(v_headers ->> 'x-spacedrive-device-session', '')::uuid;
    v_proof := v_headers ->> 'x-spacedrive-device-proof';
    if v_session_id is null or v_proof is null or v_proof !~ '^[0-9a-f]{64}$' then
        return null;
    end if;

    select s.device_id into v_device_id
    from public.spacedrive_device_sessions s
    join public.spacedrive_devices d
      on d.id = s.device_id and d.user_id = s.user_id
    where s.id = v_session_id
      and s.user_id = v_user_id
      and s.device_proof_hash = encode(extensions.digest(v_proof, 'sha256'), 'hex')
      and s.revoked_at is null
      and s.expires_at > now()
      and d.revoked_at is null;

    return v_device_id;
exception
    when others then
        return null;
end;
$$;

revoke all on function public.spacedrive_current_device_id() from public, anon;
grant execute on function public.spacedrive_current_device_id() to authenticated;

create or replace function public.spacedrive_device_session_is_active()
returns boolean
language sql
stable
security definer
set search_path = public, auth, extensions, pg_temp
as $$
    select public.spacedrive_current_device_id() is not null
$$;

revoke all on function public.spacedrive_device_session_is_active() from public, anon;
grant execute on function public.spacedrive_device_session_is_active() to authenticated;

alter table public.spacedrive_profiles enable row level security;
alter table public.spacedrive_devices enable row level security;
alter table public.spacedrive_device_sessions enable row level security;
alter table public.spacedrive_sync_items enable row level security;
alter table public.spacedrive_sync_conflicts enable row level security;
alter table public.spacedrive_file_references enable row level security;
alter table public.spacedrive_audit_events enable row level security;

create policy spacedrive_profiles_read_own on public.spacedrive_profiles
    for select to authenticated using (user_id = (select auth.uid()) and public.spacedrive_device_session_is_active());
create policy spacedrive_profiles_insert_own on public.spacedrive_profiles
    for insert to authenticated with check (user_id = (select auth.uid()) and public.spacedrive_device_session_is_active());
create policy spacedrive_profiles_update_own on public.spacedrive_profiles
    for update to authenticated using (
      user_id = (select auth.uid()) and public.spacedrive_device_session_is_active()
    )
    with check (user_id = (select auth.uid()) and public.spacedrive_device_session_is_active());

create policy spacedrive_devices_read_own on public.spacedrive_devices
    for select to authenticated using (user_id = (select auth.uid()) and public.spacedrive_device_session_is_active());

-- Authenticated users may list their own session metadata, but never token hashes.
create policy spacedrive_device_sessions_read_own on public.spacedrive_device_sessions
    for select to authenticated using (user_id = (select auth.uid()) and public.spacedrive_device_session_is_active());
revoke select on public.spacedrive_device_sessions from anon, authenticated;
grant select (id, user_id, device_id, created_at, last_used_at, expires_at, revoked_at, revoke_reason)
    on public.spacedrive_device_sessions to authenticated;

create policy spacedrive_sync_items_read_own on public.spacedrive_sync_items
    for select to authenticated using (user_id = (select auth.uid()) and public.spacedrive_device_session_is_active());
-- Sync writes are allowed only through the compare-and-swap RPC below.
create policy spacedrive_sync_conflicts_read_own on public.spacedrive_sync_conflicts
    for select to authenticated using (user_id = (select auth.uid()) and public.spacedrive_device_session_is_active());

create policy spacedrive_file_references_read_own on public.spacedrive_file_references
    for select to authenticated using (user_id = (select auth.uid()) and public.spacedrive_device_session_is_active());
create policy spacedrive_file_references_insert_own on public.spacedrive_file_references
    for insert to authenticated with check (
      user_id = (select auth.uid()) and public.spacedrive_device_session_is_active() and exists (
        select 1 from public.spacedrive_devices d
        where d.id = device_id and d.user_id = (select auth.uid()) and d.revoked_at is null
      )
    );
create policy spacedrive_file_references_update_own on public.spacedrive_file_references
    for update to authenticated using (
      user_id = (select auth.uid()) and public.spacedrive_device_session_is_active()
    )
    with check (user_id = (select auth.uid()) and public.spacedrive_device_session_is_active());
create policy spacedrive_file_references_delete_own on public.spacedrive_file_references
    for delete to authenticated using (user_id = (select auth.uid()) and public.spacedrive_device_session_is_active());

create policy spacedrive_audit_events_read_own on public.spacedrive_audit_events
    for select to authenticated using (user_id = (select auth.uid()) and public.spacedrive_device_session_is_active());
-- Audit inserts are server-owned. Client devices can read their own history but
-- cannot forge or rewrite trusted device/security events.
-- Explicit grants complement RLS. Sync writes remain RPC-only; sessions expose no token hashes.
grant usage on schema public to authenticated;
grant select, insert, update on public.spacedrive_profiles to authenticated;
grant select on public.spacedrive_devices to authenticated;
grant select on public.spacedrive_sync_items to authenticated;
grant select on public.spacedrive_sync_conflicts to authenticated;
grant select, insert, update, delete on public.spacedrive_file_references to authenticated;
grant select on public.spacedrive_audit_events to authenticated;
revoke insert, update, delete on public.spacedrive_audit_events from anon, authenticated;

create or replace function public.spacedrive_register_device(
    p_device_fingerprint_hash text,
    p_display_name text,
    p_app_version text default ''
) returns jsonb
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_device public.spacedrive_devices%rowtype;
begin
    if v_user_id is null then
        raise exception 'authentication_required' using errcode = '28000';
    end if;
    if p_device_fingerprint_hash is null or p_device_fingerprint_hash !~ '^[0-9a-f]{64}$' then
        raise exception 'invalid_device_fingerprint' using errcode = '22023';
    end if;
    if p_display_name is null or char_length(btrim(p_display_name)) not between 1 and 80 then
        raise exception 'invalid_device_name' using errcode = '22023';
    end if;
    if p_app_version is null or char_length(p_app_version) > 40 then
        raise exception 'invalid_app_version' using errcode = '22023';
    end if;

    perform pg_advisory_xact_lock(
        hashtextextended(v_user_id::text || ':device:' || p_device_fingerprint_hash, 0)
    );
    select * into v_device
    from public.spacedrive_devices
    where user_id = v_user_id and device_fingerprint_hash = p_device_fingerprint_hash
    for update;

    if found then
        if v_device.revoked_at is not null then
            raise exception 'device_revoked' using errcode = '42501';
        end if;
        update public.spacedrive_devices
        set display_name = p_display_name,
            app_version = p_app_version,
            last_seen_at = now(),
            updated_at = now()
        where id = v_device.id
        returning * into v_device;
    else
        insert into public.spacedrive_devices (
            user_id, device_fingerprint_hash, display_name, platform, app_version, last_seen_at
        ) values (
            v_user_id, p_device_fingerprint_hash, p_display_name, 'android', p_app_version, now()
        ) returning * into v_device;
    end if;

    return jsonb_build_object(
        'id', v_device.id,
        'display_name', v_device.display_name,
        'platform', v_device.platform,
        'last_seen_at', v_device.last_seen_at,
        'revoked_at', v_device.revoked_at,
        'created_at', v_device.created_at
    );
end;
$$;

revoke all on function public.spacedrive_register_device(text, text, text)
    from public, anon;
grant execute on function public.spacedrive_register_device(text, text, text)
    to authenticated;

create or replace function public.spacedrive_open_device_session(
    p_device_id uuid,
    p_device_proof text
) returns jsonb
language plpgsql
security definer
set search_path = public, auth, extensions, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_session_id uuid := gen_random_uuid();
    v_expires_at timestamptz := now() + interval '30 days';
begin
    if v_user_id is null then
        raise exception 'authentication_required' using errcode = '28000';
    end if;
    if p_device_proof is null or p_device_proof !~ '^[0-9a-f]{64}$' then
        raise exception 'invalid_device_proof' using errcode = '22023';
    end if;
    if not exists (
        select 1 from public.spacedrive_devices d
        where d.id = p_device_id
          and d.user_id = v_user_id
          and d.revoked_at is null
    ) then
        raise exception 'device_not_authorized' using errcode = '42501';
    end if;

    -- A new login rotates this installation's device proof.
    update public.spacedrive_device_sessions
    set revoked_at = coalesce(revoked_at, now()),
        revoke_reason = 'session_rotated'
    where device_id = p_device_id
      and user_id = v_user_id
      and revoked_at is null;

    insert into public.spacedrive_device_sessions (
        id, user_id, device_id, device_proof_hash, expires_at
    ) values (
        v_session_id,
        v_user_id,
        p_device_id,
        encode(extensions.digest(p_device_proof, 'sha256'), 'hex'),
        v_expires_at
    );

    return jsonb_build_object(
        'id', v_session_id,
        'expires_at', v_expires_at
    );
end;
$$;

revoke all on function public.spacedrive_open_device_session(uuid, text) from public, anon;
grant execute on function public.spacedrive_open_device_session(uuid, text) to authenticated;

create or replace function public.spacedrive_revoke_device(p_device_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_revoked_id uuid;
begin
    if v_user_id is null then
        raise exception 'authentication_required' using errcode = '28000';
    end if;
    if not public.spacedrive_device_session_is_active() then
        raise exception 'device_session_required' using errcode = '42501';
    end if;

    update public.spacedrive_devices
    set revoked_at = coalesce(revoked_at, now()),
        updated_at = now()
    where id = p_device_id and user_id = v_user_id
    returning id into v_revoked_id;

    if not found then
        raise exception 'device_not_found' using errcode = 'P0002';
    end if;

    update public.spacedrive_device_sessions
    set revoked_at = coalesce(revoked_at, now()),
        revoke_reason = 'device_revoked'
    where device_id = v_revoked_id and user_id = v_user_id;

    insert into public.spacedrive_audit_events(user_id, device_id, event_type, encrypted_details)
    values (v_user_id, v_revoked_id, 'device_revoked', '');

    return jsonb_build_object('revoked', true, 'device_id', v_revoked_id);
end;
$$;

revoke all on function public.spacedrive_revoke_device(uuid) from public, anon;
grant execute on function public.spacedrive_revoke_device(uuid) to authenticated;

create or replace function public.spacedrive_sync_write(
    p_device_id uuid,
    p_entity_type text,
    p_entity_id uuid,
    p_expected_version bigint,
    p_ciphertext text,
    p_payload_sha256 text,
    p_deleted boolean default false
) returns jsonb
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_current_device_id uuid;
    v_version bigint;
    v_ciphertext text;
    v_sync_id uuid;
begin
    if v_user_id is null then
        raise exception 'authentication_required' using errcode = '28000';
    end if;
    if p_entity_type not in ('task', 'note', 'preference', 'file_reference') then
        raise exception 'unsupported_entity_type' using errcode = '22023';
    end if;
    if p_expected_version < 0 or length(p_ciphertext) not between 1 and 1048576 then
        raise exception 'invalid_sync_payload' using errcode = '22023';
    end if;
    if p_payload_sha256 is null or p_payload_sha256 !~ '^[0-9a-f]{64}$' then
        raise exception 'invalid_payload_hash' using errcode = '22023';
    end if;
    v_current_device_id := public.spacedrive_current_device_id();
    if v_current_device_id is null then
        raise exception 'device_session_required' using errcode = '42501';
    end if;
    if p_device_id <> v_current_device_id then
        raise exception 'device_session_mismatch' using errcode = '42501';
    end if;

    -- Serialize writes for one logical object, including first-write races.
    perform pg_advisory_xact_lock(
        hashtextextended(v_user_id::text || ':' || p_entity_type || ':' || p_entity_id::text, 0)
    );

    select version, ciphertext into v_version, v_ciphertext
    from public.spacedrive_sync_items
    where user_id = v_user_id and entity_type = p_entity_type and entity_id = p_entity_id
    for update;

    if not found then
        if p_expected_version <> 0 then
            insert into public.spacedrive_sync_conflicts (
                user_id, device_id, entity_type, entity_id, expected_version,
                actual_version, local_ciphertext, remote_ciphertext
            ) values (
                v_user_id, p_device_id, p_entity_type, p_entity_id, p_expected_version,
                0, p_ciphertext, null
            );
            return jsonb_build_object('status', 'conflict', 'server_version', 0);
        end if;

        insert into public.spacedrive_sync_items (
            user_id, device_id, entity_type, entity_id, version, ciphertext,
            payload_sha256, deleted_at
        ) values (
            v_user_id, p_device_id, p_entity_type, p_entity_id, 1, p_ciphertext,
            p_payload_sha256, case when p_deleted then now() else null end
        ) returning id into v_sync_id;
        return jsonb_build_object('status', 'applied', 'version', 1, 'id', v_sync_id);
    end if;

    if v_version <> p_expected_version then
        insert into public.spacedrive_sync_conflicts (
            user_id, device_id, entity_type, entity_id, expected_version,
            actual_version, local_ciphertext, remote_ciphertext
        ) values (
            v_user_id, p_device_id, p_entity_type, p_entity_id, p_expected_version,
            v_version, p_ciphertext, v_ciphertext
        );
        return jsonb_build_object('status', 'conflict', 'server_version', v_version);
    end if;

    update public.spacedrive_sync_items
    set version = version + 1,
        device_id = p_device_id,
        ciphertext = p_ciphertext,
        payload_sha256 = p_payload_sha256,
        deleted_at = case when p_deleted then now() else null end,
        updated_at = now()
    where user_id = v_user_id and entity_type = p_entity_type and entity_id = p_entity_id
    returning version into v_version;

    return jsonb_build_object('status', 'applied', 'version', v_version);
end;
$$;

revoke all on function public.spacedrive_sync_write(uuid, text, uuid, bigint, text, text, boolean)
    from public, anon;
grant execute on function public.spacedrive_sync_write(uuid, text, uuid, bigint, text, text, boolean)
    to authenticated;

create or replace function public.spacedrive_sync_resolve(
    p_conflict_id uuid,
    p_resolution text,
    p_merged_ciphertext text default null,
    p_payload_sha256 text default null
) returns jsonb
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_conflict public.spacedrive_sync_conflicts%rowtype;
    v_current_version bigint;
    v_ciphertext text;
    v_hash text;
    v_new_version bigint;
begin
    if v_user_id is null then
        raise exception 'authentication_required' using errcode = '28000';
    end if;
    if not public.spacedrive_device_session_is_active() then
        raise exception 'device_session_required' using errcode = '42501';
    end if;
    if p_resolution not in ('keep_local', 'keep_remote', 'merged') then
        raise exception 'invalid_conflict_resolution' using errcode = '22023';
    end if;

    select * into v_conflict
    from public.spacedrive_sync_conflicts
    where id = p_conflict_id and user_id = v_user_id and status = 'pending'
    for update;
    if not found then
        raise exception 'conflict_not_found_or_already_resolved' using errcode = 'P0002';
    end if;

    if p_resolution = 'keep_remote' then
        update public.spacedrive_sync_conflicts
        set status = 'resolved', resolution = p_resolution, resolved_at = now()
        where id = v_conflict.id;
        return jsonb_build_object('status', 'resolved', 'resolution', p_resolution,
                                  'version', v_conflict.actual_version);
    end if;

    if p_resolution = 'keep_local' then
        v_ciphertext := v_conflict.local_ciphertext;
    else
        v_ciphertext := p_merged_ciphertext;
    end if;
    if v_ciphertext is null or length(v_ciphertext) not between 1 and 1048576 then
        raise exception 'invalid_resolution_payload' using errcode = '22023';
    end if;
    if p_payload_sha256 is null or p_payload_sha256 !~ '^[0-9a-f]{64}$' then
        raise exception 'invalid_payload_hash' using errcode = '22023';
    end if;

    perform pg_advisory_xact_lock(
        hashtextextended(v_user_id::text || ':' || v_conflict.entity_type || ':' || v_conflict.entity_id::text, 0)
    );
    select version into v_current_version
    from public.spacedrive_sync_items
    where user_id = v_user_id
      and entity_type = v_conflict.entity_type
      and entity_id = v_conflict.entity_id
    for update;

    if v_conflict.actual_version = 0 then
        if found then
            raise exception 'conflict_state_changed_refresh_before_resolving' using errcode = '40001';
        end if;
        insert into public.spacedrive_sync_items (
            user_id, device_id, entity_type, entity_id, version, ciphertext, payload_sha256
        ) values (
            v_user_id, v_conflict.device_id, v_conflict.entity_type, v_conflict.entity_id,
            1, v_ciphertext, p_payload_sha256
        );
        v_new_version := 1;
    else
        if not found or v_current_version <> v_conflict.actual_version then
            raise exception 'conflict_state_changed_refresh_before_resolving' using errcode = '40001';
        end if;
        update public.spacedrive_sync_items
        set version = version + 1,
            device_id = v_conflict.device_id,
            ciphertext = v_ciphertext,
            payload_sha256 = p_payload_sha256,
            deleted_at = null,
            updated_at = now()
        where user_id = v_user_id
          and entity_type = v_conflict.entity_type
          and entity_id = v_conflict.entity_id
        returning version into v_new_version;
    end if;

    update public.spacedrive_sync_conflicts
    set status = 'resolved', resolution = p_resolution, resolved_at = now()
    where id = v_conflict.id;
    return jsonb_build_object('status', 'resolved', 'resolution', p_resolution,
                              'version', v_new_version);
end;
$$;

revoke all on function public.spacedrive_sync_resolve(uuid, text, text, text)
    from public, anon;
grant execute on function public.spacedrive_sync_resolve(uuid, text, text, text)
    to authenticated;

create or replace function public.spacedrive_handle_new_user()
returns trigger
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
begin
    insert into public.spacedrive_profiles(user_id, display_name)
    values (new.id, left(coalesce(new.raw_user_meta_data ->> 'display_name', ''), 120))
    on conflict (user_id) do nothing;
    return new;
end;
$$;

revoke all on function public.spacedrive_handle_new_user() from public, anon, authenticated;
drop trigger if exists spacedrive_auth_user_created on auth.users;
create trigger spacedrive_auth_user_created
    after insert on auth.users
    for each row execute function public.spacedrive_handle_new_user();

comment on table public.spacedrive_sync_items is
    'Client-encrypted local-first sync objects. Use spacedrive_sync_write for version-checked writes.';
comment on table public.spacedrive_sync_conflicts is
    'Preserves both encrypted versions when concurrent edits race; clients resolve explicitly.';
comment on table public.spacedrive_file_references is
    'Encrypted metadata only; Android local file paths are never stored or synchronized.';
comment on table public.spacedrive_audit_events is
    'Append-only per-user security/activity events. Details are client/server encrypted.';

