-- Stores only a passphrase-wrapped user sync key. The recovery passphrase and
-- unwrapped sync key remain on the user's devices.
create table if not exists public.spacedrive_user_key_envelopes (
    user_id uuid primary key references auth.users(id) on delete cascade,
    key_version integer not null default 1 check (key_version > 0),
    kdf_algorithm text not null check (kdf_algorithm = 'PBKDF2WithHmacSHA256'),
    kdf_iterations integer not null check (kdf_iterations between 300000 and 1200000),
    salt text not null check (salt ~ '^[0-9a-f]{32}$'),
    nonce text not null check (nonce ~ '^[0-9a-f]{24}$'),
    wrapped_key text not null check (char_length(wrapped_key) between 40 and 256),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

alter table public.spacedrive_user_key_envelopes enable row level security;

create policy spacedrive_user_key_envelopes_read_own
    on public.spacedrive_user_key_envelopes
    for select to authenticated
    using (
        user_id = (select auth.uid())
        and public.spacedrive_device_session_is_active()
    );

create policy spacedrive_user_key_envelopes_insert_own
    on public.spacedrive_user_key_envelopes
    for insert to authenticated
    with check (
        user_id = (select auth.uid())
        and public.spacedrive_device_session_is_active()
    );

create policy spacedrive_user_key_envelopes_update_own
    on public.spacedrive_user_key_envelopes
    for update to authenticated
    using (
        user_id = (select auth.uid())
        and public.spacedrive_device_session_is_active()
    )
    with check (
        user_id = (select auth.uid())
        and public.spacedrive_device_session_is_active()
    );

grant select, insert, update on public.spacedrive_user_key_envelopes to authenticated;

comment on table public.spacedrive_user_key_envelopes is
    'Passphrase-wrapped user sync key. The plaintext key and recovery passphrase never leave the device.';
