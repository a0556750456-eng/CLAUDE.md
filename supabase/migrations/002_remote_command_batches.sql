-- Atomic enqueueing of a remote settings draft.
-- This makes insertion of a draft all-or-nothing in Postgres. Android actions
-- are still acknowledged individually because Android does not offer a
-- cross-setting system transaction.

alter table public.remote_commands
  add column if not exists batch_id uuid,
  add column if not exists idempotency_key text;

create unique index if not exists remote_commands_idempotency_key_uidx
  on public.remote_commands(idempotency_key)
  where idempotency_key is not null;

create index if not exists remote_commands_device_batch_idx
  on public.remote_commands(device_id, batch_id, created_at);

create or replace function public.create_remote_command_batch(
  _device_id text,
  _batch_id uuid,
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

  if jsonb_typeof(_commands) is distinct from 'array'
     or jsonb_array_length(_commands) < 1
     or jsonb_array_length(_commands) > 100 then
    raise exception 'A batch must contain between 1 and 100 commands';
  end if;

  -- Validate the complete batch before inserting any row.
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
      'mode',
      'maintenance'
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

  -- Insert only after every item passed validation. Repeating the same
  -- batch_id/key is safe and returns the original command rather than
  -- enqueuing a duplicate. Reusing a key with different content is rejected.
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
      batch_id,
      idempotency_key
    )
    values (
      _device_id,
      auth.uid(),
      item_type,
      item_payload,
      _batch_id,
      _batch_id::text || ':' || item_key
    )
    on conflict (idempotency_key) where idempotency_key is not null
    do nothing;

    select rc.id, rc.command_type, rc.payload
      into item_id, existing_type, existing_payload
    from public.remote_commands rc
    where rc.idempotency_key = _batch_id::text || ':' || item_key
      and rc.device_id = _device_id
      and rc.admin_uid = auth.uid();

    if item_id is null then
      raise exception 'Could not resolve idempotent command';
    end if;
    if existing_type <> item_type or existing_payload <> item_payload then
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

revoke all on function public.create_remote_command_batch(text, uuid, jsonb) from public, anon;
grant execute on function public.create_remote_command_batch(text, uuid, jsonb) to authenticated;
