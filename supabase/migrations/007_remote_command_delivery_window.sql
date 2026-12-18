-- Renumbered from 003_remote_command_delivery_window (prefix collided with
-- 003_installed_app_snapshot_sync on main). Content unchanged.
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
  check (status in ('PENDING', 'PROCESSING', 'ACK', 'FAILED', 'REJECTED', 'CANCELLED', 'EXPIRED'));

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
    set status = 'CANCELLED', completed_at = now(), processing_at = null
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
  if not (
    public.is_device_owner(_device_id)
    or public.is_approved_admin(_device_id)
  ) then
    raise exception 'Device participant required to expire commands';
  end if;

  update public.remote_commands
  set status = 'EXPIRED', completed_at = now(), processing_at = null
  where device_id = _device_id
    and expires_at <= now()
    and (
      status = 'PENDING'
      or (status = 'PROCESSING' and processing_at <= now() - interval '10 minutes')
    );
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
  set status = 'CANCELLED', completed_at = now(), processing_at = null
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


-- Keep the current mirror client's expected-state version parameter in sync
-- with PostgREST. Preserve the original three-argument RPC for older clients.
create or replace function public.create_remote_command_batch(
  _device_id text,
  _batch_id uuid,
  _expected_state_version bigint,
  _commands jsonb
)
returns table(command_id uuid, command_type text, status text)
language plpgsql
security invoker
set search_path = ''
as $$
declare
  item jsonb;
  item_key text;
  item_type text;
  item_payload jsonb;
  item_id uuid;
  existing_type text;
  existing_payload jsonb;
  existing_version bigint;
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  if not public.is_approved_admin(_device_id) then raise exception 'Approved administrator required'; end if;
  if _batch_id is null then raise exception 'Batch ID is required'; end if;
  if jsonb_typeof(_commands) is distinct from 'array'
     or jsonb_array_length(_commands) < 1
     or jsonb_array_length(_commands) > 100 then
    raise exception 'A batch must contain between 1 and 100 commands';
  end if;

  for item in select value from jsonb_array_elements(_commands)
  loop
    item_key := item ->> 'key';
    item_type := item ->> 'type';
    item_payload := item -> 'payload';
    if item_key is null or length(item_key) < 1 or length(item_key) > 128 then
      raise exception 'Invalid command key';
    end if;
    if item_type is null or item_type not in (
      'protection_toggle', 'preference_toggle', 'guard_toggle', 'app_control',
      'restriction', 'schedule', 'mode', 'maintenance'
    ) then
      raise exception 'Unsupported command type';
    end if;
    if jsonb_typeof(item_payload) is distinct from 'object' then
      raise exception 'Command payload must be an object';
    end if;
  end loop;

  if (
    select count(distinct value ->> 'key')
    from jsonb_array_elements(_commands)
  ) <> jsonb_array_length(_commands) then
    raise exception 'Command keys must be unique within a batch';
  end if;

  for item in select value from jsonb_array_elements(_commands)
  loop
    item_key := item ->> 'key';
    item_type := item ->> 'type';
    item_payload := item -> 'payload';

    insert into public.remote_commands(
      device_id, admin_uid, command_type, payload,
      expected_state_version, batch_id, idempotency_key
    )
    values (
      _device_id, auth.uid(), item_type, item_payload,
      _expected_state_version, _batch_id, _batch_id::text || ':' || item_key
    )
    on conflict (idempotency_key) where idempotency_key is not null
    do nothing;

    select rc.id, rc.command_type, rc.payload, rc.expected_state_version
      into item_id, existing_type, existing_payload, existing_version
    from public.remote_commands rc
    where rc.idempotency_key = _batch_id::text || ':' || item_key
      and rc.device_id = _device_id
      and rc.admin_uid = auth.uid();

    if item_id is null then raise exception 'Could not resolve idempotent command'; end if;
    if existing_type <> item_type
       or existing_payload <> item_payload
       or existing_version is distinct from _expected_state_version then
      raise exception 'A batch ID cannot be reused with different command content';
    end if;
  end loop;

  return query
    select rc.id, rc.command_type, rc.status
    from public.remote_commands rc
    where rc.batch_id = _batch_id
      and rc.device_id = _device_id
      and rc.admin_uid = auth.uid()
    order by rc.created_at asc, rc.id asc;
end;
$$;

create or replace function public.create_remote_command_batch(
  _device_id text,
  _batch_id uuid,
  _commands jsonb
)
returns table(command_id uuid, command_type text, status text)
language sql
security invoker
set search_path = ''
as $$
  select * from public.create_remote_command_batch(
    _device_id, _batch_id, null::bigint, _commands
  );
$$;

revoke all on function public.create_remote_command_batch(text, uuid, bigint, jsonb) from public, anon;
revoke all on function public.create_remote_command_batch(text, uuid, jsonb) from public, anon;
grant execute on function public.create_remote_command_batch(text, uuid, bigint, jsonb) to authenticated;
grant execute on function public.create_remote_command_batch(text, uuid, jsonb) to authenticated;

