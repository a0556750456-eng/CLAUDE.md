-- Keep the remote settings RPC compatible with all command types emitted by
-- the current Android client, and avoid overloaded PostgREST function names.
--
-- The Android manager sends:
--   * protection_toggle, preference_toggle, guard_toggle, app_control
--   * restriction, schedule, schedule_toggle, mode, maintenance
--   * setting_value, app_lock_password_delete
--
-- Older clients omit expected_state_version. A single function with a
-- trailing DEFAULT parameter supports both old and new clients without
-- PostgREST overload ambiguity.

drop function if exists public.create_remote_command_batch(text, uuid, bigint, jsonb);
drop function if exists public.create_remote_command_batch(text, uuid, jsonb);

create function public.create_remote_command_batch(
  _device_id text,
  _batch_id uuid,
  _commands jsonb,
  _expected_state_version bigint default null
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
  existing_expected_version bigint;
  resolved_version bigint;
  current_state_version bigint;
begin
  if auth.uid() is null then
    raise exception 'Authentication required';
  end if;

  if not public.is_approved_admin(_device_id) then
    raise exception 'Approved administrator required';
  end if;

  if _batch_id is null then
    raise exception 'Batch ID is required';
  end if;

  -- Compatibility with older clients that omit the expected version.
  -- A retry reuses the version already stored for its batch; a new batch
  -- snapshots the current device version.
  if _expected_state_version is null then
    select rc.expected_state_version
      into resolved_version
    from public.remote_commands rc
    where rc.batch_id = _batch_id
      and rc.device_id = _device_id
      and rc.admin_uid = auth.uid()
    limit 1;

    if resolved_version is null then
      select coalesce((
        select ds.state_version
        from public.device_state ds
        where ds.device_id = _device_id
      ), 0) into resolved_version;
    end if;

    _expected_state_version := resolved_version;
  end if;

  select coalesce((
    select ds.state_version
    from public.device_state ds
    where ds.device_id = _device_id
  ), 0) into current_state_version;

  if current_state_version <> _expected_state_version then
    raise exception 'Device settings changed. Refresh the mirrored device state before saving.';
  end if;

  if jsonb_typeof(_commands) is distinct from 'array'
     or jsonb_array_length(_commands) < 1
     or jsonb_array_length(_commands) > 100 then
    raise exception 'A batch must contain between 1 and 100 commands';
  end if;

  -- Keep this allowlist aligned with every batch command emitted by Android.
  for item in select value from jsonb_array_elements(_commands)
  loop
    item_key := item ->> 'key';
    item_type := item ->> 'type';
    item_payload := item -> 'payload';

    if item_key is null or length(item_key) < 1 or length(item_key) > 128 then
      raise exception 'Invalid command key';
    end if;

    if item_type is null or item_type not in (
      'protection_toggle',
      'preference_toggle',
      'guard_toggle',
      'app_control',
      'restriction',
      'schedule',
      'schedule_toggle',
      'mode',
      'maintenance',
      'setting_value',
      'app_lock_password_delete'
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
      device_id,
      admin_uid,
      command_type,
      payload,
      expected_state_version,
      batch_id,
      idempotency_key
    )
    values (
      _device_id,
      auth.uid(),
      item_type,
      item_payload,
      _expected_state_version,
      _batch_id,
      _batch_id::text || ':' || item_key
    )
    on conflict (idempotency_key) where idempotency_key is not null
    do nothing;

    select rc.id, rc.command_type, rc.payload, rc.expected_state_version
      into item_id, existing_type, existing_payload, existing_expected_version
    from public.remote_commands rc
    where rc.idempotency_key = _batch_id::text || ':' || item_key
      and rc.device_id = _device_id
      and rc.admin_uid = auth.uid();

    if item_id is null then
      raise exception 'Could not resolve idempotent command';
    end if;

    if existing_type <> item_type
       or existing_payload <> item_payload
       or existing_expected_version <> _expected_state_version then
      raise exception 'A batch ID cannot be reused with different command content or state version';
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

revoke all on function public.create_remote_command_batch(text, uuid, jsonb, bigint) from public, anon;
grant execute on function public.create_remote_command_batch(text, uuid, jsonb, bigint) to authenticated;

notify pgrst, 'reload schema';
