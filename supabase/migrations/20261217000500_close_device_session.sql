-- Normal sign-out closes only the current proof session. It does not revoke
-- the device enrollment, so the same device can authenticate again later.
create or replace function public.spacedrive_close_device_session(
    p_session_id uuid
) returns jsonb
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_current_device_id uuid;
    v_closed_id uuid;
begin
    if v_user_id is null then
        raise exception 'authentication_required' using errcode = '28000';
    end if;

    v_current_device_id := public.spacedrive_current_device_id();
    if v_current_device_id is null then
        raise exception 'device_session_required' using errcode = '42501';
    end if;

    update public.spacedrive_device_sessions
    set revoked_at = coalesce(revoked_at, now()),
        revoke_reason = 'signed_out'
    where id = p_session_id
      and user_id = v_user_id
      and device_id = v_current_device_id
      and revoked_at is null
    returning id into v_closed_id;

    if not found then
        raise exception 'device_session_not_found' using errcode = 'P0002';
    end if;

    insert into public.spacedrive_audit_events(user_id, device_id, event_type, encrypted_details)
    values (v_user_id, v_current_device_id, 'device_session_closed', '');

    return jsonb_build_object('closed', true, 'session_id', v_closed_id);
end;
$$;

revoke all on function public.spacedrive_close_device_session(uuid) from public, anon;
grant execute on function public.spacedrive_close_device_session(uuid) to authenticated;
