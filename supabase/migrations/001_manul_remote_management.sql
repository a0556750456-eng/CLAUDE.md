-- Manul Supabase remote-management schema
-- Apply once in Supabase SQL Editor. This migration is safe to re-run
-- only after reviewing existing data; it does not drop existing tables.

create table if not exists public.devices (
  device_id text primary key,
  owner_uid uuid not null references auth.users(id) on delete cascade,
  display_name text not null,
  app_version text,
  last_seen timestamptz,
  created_at timestamptz not null default now()
);

create table if not exists public.approved_admins (
  device_id text not null references public.devices(device_id) on delete cascade,
  admin_uid uuid not null references auth.users(id) on delete cascade,
  admin_name text not null,
  created_at timestamptz not null default now(),
  primary key (device_id, admin_uid)
);

create table if not exists public.pairing_requests (
  id uuid primary key default gen_random_uuid(),
  device_id text not null references public.devices(device_id) on delete cascade,
  admin_uid uuid not null references auth.users(id) on delete cascade,
  admin_name text not null,
  status text not null default 'PENDING'
    check (status in ('PENDING', 'APPROVED', 'REJECTED')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.device_state (
  device_id text primary key references public.devices(device_id) on delete cascade,
  state jsonb not null default '{}'::jsonb,
  state_version bigint not null default 1,
  updated_at timestamptz not null default now()
);

create table if not exists public.installed_apps (
  id uuid primary key default gen_random_uuid(),
  device_id text not null references public.devices(device_id) on delete cascade,
  package_name text not null,
  app_name text not null,
  is_hidden boolean not null default false,
  is_disabled boolean not null default false,
  updated_at timestamptz not null default now(),
  unique (device_id, package_name)
);

create table if not exists public.remote_commands (
  id uuid primary key default gen_random_uuid(),
  device_id text not null references public.devices(device_id) on delete cascade,
  admin_uid uuid not null references auth.users(id),
  command_type text not null,
  payload jsonb not null default '{}'::jsonb,
  expected_state_version bigint,
  status text not null default 'PENDING'
    check (status in ('PENDING', 'ACK', 'FAILED', 'REJECTED', 'EXPIRED')),
  expires_at timestamptz not null default (now() + interval '5 minutes'),
  created_at timestamptz not null default now(),
  completed_at timestamptz
);

create table if not exists public.unlock_requests (
  id uuid primary key default gen_random_uuid(),
  device_id text not null references public.devices(device_id) on delete cascade,
  status text not null default 'PENDING'
    check (status in ('PENDING', 'APPROVED', 'REJECTED', 'EXPIRED')),
  duration_minutes integer not null default 15 check (duration_minutes = 15),
  created_at timestamptz not null default now(),
  expires_at timestamptz not null default (now() + interval '10 minutes'),
  decided_at timestamptz,
  decided_by uuid references auth.users(id)
);

create table if not exists public.chat_messages (
  id uuid primary key default gen_random_uuid(),
  device_id text not null references public.devices(device_id) on delete cascade,
  sender_uid uuid not null references auth.users(id),
  sender_role text not null check (sender_role in ('ADMIN', 'MANAGED')),
  message text not null check (char_length(message) between 1 and 2000),
  is_read boolean not null default false,
  created_at timestamptz not null default now()
);

create or replace function public.is_device_owner(_device_id text)
returns boolean language sql stable security definer set search_path = ''
as $$
  select exists (
    select 1 from public.devices d
    where d.device_id = _device_id and d.owner_uid = auth.uid()
  );
$$;

create or replace function public.is_approved_admin(_device_id text)
returns boolean language sql stable security definer set search_path = ''
as $$
  select exists (
    select 1 from public.approved_admins a
    where a.device_id = _device_id and a.admin_uid = auth.uid()
  );
$$;

revoke all on function public.is_device_owner(text) from public, anon;
revoke all on function public.is_approved_admin(text) from public, anon;
grant execute on function public.is_device_owner(text) to authenticated;
grant execute on function public.is_approved_admin(text) to authenticated;

create or replace function public.approve_pairing_request(_request_id uuid, _approve boolean)
returns void language plpgsql security definer set search_path = ''
as $$
declare r public.pairing_requests%rowtype;
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  select * into r from public.pairing_requests where id = _request_id for update;
  if not found then raise exception 'Pairing request not found'; end if;
  if not public.is_device_owner(r.device_id) then raise exception 'Only device owner can decide'; end if;
  if r.status <> 'PENDING' then raise exception 'Request is no longer pending'; end if;
  if _approve then
    insert into public.approved_admins(device_id, admin_uid, admin_name)
    values (r.device_id, r.admin_uid, r.admin_name)
    on conflict (device_id, admin_uid) do update set admin_name = excluded.admin_name;
    update public.pairing_requests set status = 'APPROVED', updated_at = now() where id = _request_id;
  else
    update public.pairing_requests set status = 'REJECTED', updated_at = now() where id = _request_id;
  end if;
end;
$$;

create or replace function public.decide_unlock_request(_request_id uuid, _approve boolean)
returns void language plpgsql security definer set search_path = ''
as $$
declare r public.unlock_requests%rowtype;
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  select * into r from public.unlock_requests where id = _request_id for update;
  if not found then raise exception 'Unlock request not found'; end if;
  if not public.is_approved_admin(r.device_id) then raise exception 'Approved administrator required'; end if;
  if r.status <> 'PENDING' or r.expires_at <= now() then raise exception 'Request is no longer valid'; end if;
  update public.unlock_requests
  set status = case when _approve then 'APPROVED' else 'REJECTED' end,
      decided_at = now(), decided_by = auth.uid()
  where id = _request_id;
end;
$$;

create or replace function public.acknowledge_remote_command(_command_id uuid, _result text)
returns void language plpgsql security definer set search_path = ''
as $$
declare r public.remote_commands%rowtype;
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  if _result not in ('ACK', 'FAILED', 'REJECTED', 'EXPIRED') then raise exception 'Invalid result'; end if;
  select * into r from public.remote_commands where id = _command_id for update;
  if not found then raise exception 'Command not found'; end if;
  if not public.is_device_owner(r.device_id) then raise exception 'Only device owner can acknowledge'; end if;
  if r.status <> 'PENDING' or r.expires_at <= now() then raise exception 'Command is no longer valid'; end if;
  update public.remote_commands set status = _result, completed_at = now() where id = _command_id;
end;
$$;

revoke all on function public.approve_pairing_request(uuid, boolean) from public, anon;
revoke all on function public.decide_unlock_request(uuid, boolean) from public, anon;
revoke all on function public.acknowledge_remote_command(uuid, text) from public, anon;
grant execute on function public.approve_pairing_request(uuid, boolean) to authenticated;
grant execute on function public.decide_unlock_request(uuid, boolean) to authenticated;
grant execute on function public.acknowledge_remote_command(uuid, text) to authenticated;

alter table public.devices enable row level security;
alter table public.approved_admins enable row level security;
alter table public.pairing_requests enable row level security;
alter table public.device_state enable row level security;
alter table public.installed_apps enable row level security;
alter table public.remote_commands enable row level security;
alter table public.unlock_requests enable row level security;
alter table public.chat_messages enable row level security;

drop policy if exists "device participants read" on public.devices;
create policy "device participants read" on public.devices for select to authenticated
using (owner_uid = auth.uid() or public.is_approved_admin(device_id));
drop policy if exists "user registers own device" on public.devices;
create policy "user registers own device" on public.devices for insert to authenticated
with check (owner_uid = auth.uid());
drop policy if exists "owner updates device" on public.devices;
create policy "owner updates device" on public.devices for update to authenticated
using (owner_uid = auth.uid()) with check (owner_uid = auth.uid());

drop policy if exists "participants read approved admins" on public.approved_admins;
create policy "participants read approved admins" on public.approved_admins for select to authenticated
using (public.is_device_owner(device_id) or admin_uid = auth.uid());

drop policy if exists "pairing participants read" on public.pairing_requests;
create policy "pairing participants read" on public.pairing_requests for select to authenticated
using (admin_uid = auth.uid() or public.is_device_owner(device_id));
drop policy if exists "admin creates own pairing request" on public.pairing_requests;
create policy "admin creates own pairing request" on public.pairing_requests for insert to authenticated
with check (admin_uid = auth.uid() and status = 'PENDING');

drop policy if exists "participants read state" on public.device_state;
create policy "participants read state" on public.device_state for select to authenticated
using (public.is_device_owner(device_id) or public.is_approved_admin(device_id));
drop policy if exists "owner creates state" on public.device_state;
create policy "owner creates state" on public.device_state for insert to authenticated
with check (public.is_device_owner(device_id));
drop policy if exists "owner updates state" on public.device_state;
create policy "owner updates state" on public.device_state for update to authenticated
using (public.is_device_owner(device_id)) with check (public.is_device_owner(device_id));

drop policy if exists "participants read installed apps" on public.installed_apps;
create policy "participants read installed apps" on public.installed_apps for select to authenticated
using (public.is_device_owner(device_id) or public.is_approved_admin(device_id));
drop policy if exists "owner manages installed apps" on public.installed_apps;
create policy "owner manages installed apps" on public.installed_apps for all to authenticated
using (public.is_device_owner(device_id)) with check (public.is_device_owner(device_id));

drop policy if exists "participants read commands" on public.remote_commands;
create policy "participants read commands" on public.remote_commands for select to authenticated
using (public.is_device_owner(device_id) or public.is_approved_admin(device_id));
drop policy if exists "approved admin creates commands" on public.remote_commands;
create policy "approved admin creates commands" on public.remote_commands for insert to authenticated
with check (admin_uid = auth.uid() and public.is_approved_admin(device_id) and status = 'PENDING');

drop policy if exists "participants read unlock requests" on public.unlock_requests;
create policy "participants read unlock requests" on public.unlock_requests for select to authenticated
using (public.is_device_owner(device_id) or public.is_approved_admin(device_id));
drop policy if exists "owner creates unlock request" on public.unlock_requests;
create policy "owner creates unlock request" on public.unlock_requests for insert to authenticated
with check (public.is_device_owner(device_id) and status = 'PENDING');

drop policy if exists "participants read chat" on public.chat_messages;
create policy "participants read chat" on public.chat_messages for select to authenticated
using (public.is_device_owner(device_id) or public.is_approved_admin(device_id));
drop policy if exists "participants send chat" on public.chat_messages;
create policy "participants send chat" on public.chat_messages for insert to authenticated
with check (
  sender_uid = auth.uid()
  and (
    (sender_role = 'MANAGED' and public.is_device_owner(device_id))
    or (sender_role = 'ADMIN' and public.is_approved_admin(device_id))
  )
);

create index if not exists pairing_requests_device_status_idx on public.pairing_requests(device_id, status);
create index if not exists remote_commands_device_status_idx on public.remote_commands(device_id, status);
create index if not exists chat_messages_device_created_idx on public.chat_messages(device_id, created_at);
create index if not exists unlock_requests_device_status_idx on public.unlock_requests(device_id, status);
create index if not exists installed_apps_device_idx on public.installed_apps(device_id);


-- Explicit table privileges; RLS remains the row-level security boundary.
grant select, insert, update on public.devices to authenticated;
grant select on public.approved_admins to authenticated;
grant select, insert on public.pairing_requests to authenticated;
grant select, insert, update on public.device_state to authenticated;
grant select, insert, update, delete on public.installed_apps to authenticated;
grant select, insert on public.remote_commands to authenticated;
grant select, insert on public.unlock_requests to authenticated;
grant select, insert on public.chat_messages to authenticated;

-- Mark only messages received by the current participant as read.
create or replace function public.mark_chat_messages_read(_device_id text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  if auth.uid() is null then
    raise exception 'Authentication required';
  end if;

  if not (
    public.is_device_owner(_device_id)
    or public.is_approved_admin(_device_id)
  ) then
    raise exception 'Device participant required';
  end if;

  update public.chat_messages
  set is_read = true
  where device_id = _device_id
    and sender_uid <> auth.uid()
    and is_read = false;
end;
$$;

revoke all on function public.mark_chat_messages_read(text) from public, anon;
grant execute on function public.mark_chat_messages_read(text) to authenticated;

-- Enable Supabase Realtime for the tables used by the remote-management UI.
do $$
declare
  table_name text;
begin
  if exists (select 1 from pg_publication where pubname = 'supabase_realtime') then
    foreach table_name in array array[
      'devices',
      'pairing_requests',
      'device_state',
      'installed_apps',
      'remote_commands',
      'unlock_requests',
      'chat_messages'
    ]
    loop
      if not exists (
        select 1
        from pg_publication_tables
        where pubname = 'supabase_realtime'
          and schemaname = 'public'
          and tablename = table_name
      ) then
        execute format('alter publication supabase_realtime add table public.%I', table_name);
      end if;
    end loop;
  end if;
end;
$$;

-- Allow the device owner to revoke an administrator without exposing table writes.
create or replace function public.revoke_approved_admin(_device_id text, _admin_uid uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  if auth.uid() is null then
    raise exception 'Authentication required';
  end if;
  if not public.is_device_owner(_device_id) then
    raise exception 'Only device owner can revoke an administrator';
  end if;
  delete from public.approved_admins
  where device_id = _device_id and admin_uid = _admin_uid;
end;
$$;

revoke all on function public.revoke_approved_admin(text, uuid) from public, anon;
grant execute on function public.revoke_approved_admin(text, uuid) to authenticated;
