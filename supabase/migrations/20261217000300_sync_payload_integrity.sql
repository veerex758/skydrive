-- Independently verify ciphertext digests before accepting sync rows.
create or replace function public.spacedrive_validate_sync_payload_hash()
returns trigger
language plpgsql
security definer
set search_path = public, extensions, pg_temp
as $$
declare
    v_actual_hash text;
begin
    v_actual_hash := encode(extensions.digest(new.ciphertext, 'sha256'), 'hex');
    if new.payload_sha256 <> v_actual_hash then
        raise exception 'sync_payload_hash_mismatch' using errcode = '22023';
    end if;
    return new;
end;
$$;

revoke all on function public.spacedrive_validate_sync_payload_hash()
    from public, anon, authenticated;

drop trigger if exists spacedrive_sync_payload_hash_guard
    on public.spacedrive_sync_items;

create trigger spacedrive_sync_payload_hash_guard
    before insert or update of ciphertext, payload_sha256
    on public.spacedrive_sync_items
    for each row execute function public.spacedrive_validate_sync_payload_hash();

comment on function public.spacedrive_validate_sync_payload_hash() is
    'Verifies the SHA-256 digest of every encrypted sync payload before storage.';
