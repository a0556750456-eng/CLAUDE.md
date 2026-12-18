-- 014_remote_push_tokens.sql
-- FCM wake-up for remote management: devices register a push token and
-- Supabase notifies them (Edge Function notify-remote-sync, fired by
-- database webhooks) when new remote changes are waiting, instead of the
-- app polling every 15 seconds.
--
-- NOT APPLIED by the accompanying code change. Applying this migration is
-- a Supabase change and needs the owner's explicit approval first, like
-- migrations 007-013. Until it is applied (and FCM is configured, see
-- REMOTE_PUSH_FCM.md), token registration fails cleanly and sync happens
-- on service start / app open only.

create table if not exists public.push_tokens (
    token text primary key,
    user_uid uuid not null,
    device_id text references public.devices (device_id) on delete cascade,
    platform text not null default 'android',
    updated_at timestamptz not null default now()
);

create index if not exists push_tokens_user_idx on public.push_tokens (user_uid);
create index if not exists push_tokens_device_idx on public.push_tokens (device_id);

alter table public.push_tokens enable row level security;

-- A user sees/manages only their own tokens. The Edge Function reads with
-- the service role (bypasses RLS) to find recipients; tokens are never
-- exposed to other users, and a token alone grants no access.
drop policy if exists push_tokens_own on public.push_tokens;
create policy push_tokens_own on public.push_tokens
    for all to authenticated
    using (user_uid = auth.uid())
    with check (user_uid = auth.uid());

-- Upsert this install's token. If the same install later signs in as a
-- different user, the row moves to that user (token is per-install).
create or replace function public.register_push_token(_token text, _device_id text)
returns void
language plpgsql
security definer
set search_path = public
as $$
begin
    if auth.uid() is null or _token is null or length(_token) < 20 then
        raise exception 'invalid push token registration';
    end if;
    insert into public.push_tokens (token, user_uid, device_id, updated_at)
    values (_token, auth.uid(), _device_id, now())
    on conflict (token) do update
        set user_uid = excluded.user_uid,
            device_id = excluded.device_id,
            updated_at = now();
end;
$$;

revoke all on function public.register_push_token(text, text) from public, anon;
grant execute on function public.register_push_token(text, text) to authenticated;
