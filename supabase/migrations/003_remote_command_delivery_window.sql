-- Keep remote setting changes queued for the same 48-hour window as chat messages.
-- A device executes a command only after an atomic server-side claim confirms
-- that the administrator is still approved for this device.

alter table public.remote_commands
  alter column expires_at set default (now() + interval '48 hours'),
  add column if not exists processing_at timestamptz;

alter table public.remote_commands
  drop constraint if exists remote_commands_status_check;

alter table public.remote_commands
  add constraint remote_commands_status_check
  check (status in ('PENDING', 'PROCESSING', 'ACK', 'FAILED', 'REJECTED', 'EXPIRED'));

create or replace function public.claim_remote_command(_command_id uuid)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  r public.remote_commands%rowtype;
begin
  if auth.uid() is null then
    raise exception 'Authentication required';
  end if;

  select * into r
  from public.remote_commands
  where id = _command_id
  for update;

  if not found then
    raise exception 'Command not found';
  end if;
  if not public.is_device_owner(r.device_id) then
    raise exception 'Only the managed device can claim a command';
  end if;

  if r.status = 'PENDING' and r.expires_at <= now() then
    update public.remote_commands
    set status = 'EXPIRED', completed_at = now()
    where id = _command_id;
    return false;
  end if;

  if r.status = 'PROCESSING' and r.processing_at > now() - interval '10 minutes' then
    return false;
  end if;

  if r.status not in ('PENDING', 'PROCESSING') then
    return false;
  end if;

  if r.expires_at <= now() then
    update public.remote_commands
    set status = 'EXPIRED', completed_at = now(), processing_at = null
    where id = _command_id;
    return false;
  end if;

  if not exists (
    select 1
    from public.approved_admins a
    where a.device_id = r.device_id
      and a.admin_uid = r.admin_uid
  ) then
    update public.remote_commands
    set status = 'REJECTED', completed_at = now(), processing_at = null
    where id = _command_id;
    return false;
  end if;

  update public.remote_commands
  set status = 'PROCESSING', processing_at = now()
  where id = _command_id;

  return true;
end;
$$;

create or replace function public.expire_remote_commands(_device_id text)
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
    raise exception 'Only device owner can expire commands';
  end if;

  update public.remote_commands
  set status = 'EXPIRED', completed_at = now(), processing_at = null
  where device_id = _device_id
    and status = 'PENDING'
    and expires_at <= now();
end;
$$;

create or replace function public.acknowledge_remote_command(_command_id uuid, _result text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  r public.remote_commands%rowtype;
begin
  if auth.uid() is null then
    raise exception 'Authentication required';
  end if;
  if _result not in ('ACK', 'FAILED', 'REJECTED', 'EXPIRED') then
    raise exception 'Invalid result';
  end if;

  select * into r
  from public.remote_commands
  where id = _command_id
  for update;

  if not found then
    raise exception 'Command not found';
  end if;
  if not public.is_device_owner(r.device_id) then
    raise exception 'Only device owner can acknowledge';
  end if;
  if r.status not in ('PENDING', 'PROCESSING') then
    raise exception 'Command is no longer valid';
  end if;

  if r.status = 'PENDING' and r.expires_at <= now() then
    update public.remote_commands
    set status = 'EXPIRED', completed_at = now(), processing_at = null
    where id = _command_id;
    return;
  end if;

  update public.remote_commands
  set status = _result, completed_at = now(), processing_at = null
  where id = _command_id;
end;
$$;

-- Revocation also cancels every not-yet-completed command from that administrator.
-- Row locks serialize revocation against command claiming.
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

  update public.remote_commands
  set status = 'REJECTED', completed_at = now(), processing_at = null
  where device_id = _device_id
    and admin_uid = _admin_uid
    and status in ('PENDING', 'PROCESSING');

  delete from public.approved_admins
  where device_id = _device_id and admin_uid = _admin_uid;
end;
$$;

revoke all on function public.claim_remote_command(uuid) from public, anon;
revoke all on function public.expire_remote_commands(text) from public, anon;
revoke all on function public.acknowledge_remote_command(uuid, text) from public, anon;
revoke all on function public.revoke_approved_admin(text, uuid) from public, anon;

grant execute on function public.claim_remote_command(uuid) to authenticated;
grant execute on function public.expire_remote_commands(text) to authenticated;
grant execute on function public.acknowledge_remote_command(uuid, text) to authenticated;
grant execute on function public.revoke_approved_admin(text, uuid) to authenticated;
