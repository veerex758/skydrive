-- Preserve delete intent when a device chooses its own side of a conflict.
drop function if exists public.spacedrive_sync_resolve(uuid, text, text, text);

create or replace function public.spacedrive_sync_resolve(
    p_conflict_id uuid,
    p_resolution text,
    p_merged_ciphertext text default null,
    p_payload_sha256 text default null,
    p_deleted boolean default false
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
        return jsonb_build_object(
            'status', 'resolved', 'resolution', p_resolution,
            'version', v_conflict.actual_version
        );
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
            user_id, device_id, entity_type, entity_id, version, ciphertext,
            payload_sha256, deleted_at
        ) values (
            v_user_id, v_conflict.device_id, v_conflict.entity_type, v_conflict.entity_id,
            1, v_ciphertext, p_payload_sha256,
            case when p_deleted then now() else null end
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
            deleted_at = case when p_deleted then now() else null end,
            updated_at = now()
        where user_id = v_user_id
          and entity_type = v_conflict.entity_type
          and entity_id = v_conflict.entity_id
        returning version into v_new_version;
    end if;

    update public.spacedrive_sync_conflicts
    set status = 'resolved', resolution = p_resolution, resolved_at = now()
    where id = v_conflict.id;
    return jsonb_build_object(
        'status', 'resolved', 'resolution', p_resolution, 'version', v_new_version
    );
end;
$$;

revoke all on function public.spacedrive_sync_resolve(uuid, text, text, text, boolean)
    from public, anon;
grant execute on function public.spacedrive_sync_resolve(uuid, text, text, text, boolean)
    to authenticated;
