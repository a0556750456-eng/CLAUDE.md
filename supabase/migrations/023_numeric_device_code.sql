-- 023: numeric pairing code for every device.
--
-- The user-facing device code must be digits only (20 digits) and unique
-- per device. New installs already use a 20-digit numeric device_id, but
-- older installs have letters in their internal device_id, which is the
-- primary key referenced by pairing/admins/commands/chat/state, so it
-- must not be renamed. Instead each device gets a separate numeric_code:
--   * exactly 20 digits, first digit non-zero (easy to read aloud)
--   * unique index -> no two devices ever share a code
--   * assigned by the server with collision retry
-- Existing numeric device_ids become their own numeric_code, so codes
-- already shared keep working. Internal relations are untouched.

alter table public.devices
  add column if not exists numeric_code text;

do $$
begin
  if not exists (
    select 1 from pg_constraint
    where conname = 'devices_numeric_code_format'
      and conrelid = 'public.devices'::regclass
  ) then
    alter table public.devices
      add constraint devices_numeric_code_format
      check (numeric_code is null or numeric_code ~ '^[1-9][0-9]{19}$');
  end if;
end $$;

create unique index if not exists devices_numeric_code_unique
  on public.devices (numeric_code)
  where numeric_code is not null;

-- Backfill: numeric IDs keep their code; letter IDs get a fresh unique one.
update public.devices
set numeric_code = device_id
where numeric_code is null
  and device_id ~ '^[1-9][0-9]{19}$';

do $$
declare
  r record;
  v_code text;
  v_attempts int;
begin
  for r in
    select device_id from public.devices where numeric_code is null
  loop
    v_attempts := 0;
    loop
      v_attempts := v_attempts + 1;
      if v_attempts > 50 then
        raise exception 'Could not assign a unique numeric code';
      end if;
      v_code := (1 + floor(random() * 9))::int::text
        || lpad(floor(random() * 1000000000)::bigint::text, 9, '0')
        || lpad(floor(random() * 1000000000)::bigint::text, 9, '0')
        || floor(random() * 10)::int::text;
      begin
        update public.devices
        set numeric_code = v_code
        where device_id = r.device_id and numeric_code is null;
        exit;
      exception when unique_violation then
        -- Collision with another device's code: generate a new one.
      end;
    end loop;
  end loop;
end $$;

-- Returns this device's numeric code, assigning a unique one if needed.
-- Only the device owner may ask; an unregistered device returns null so
-- the app can show "register first" instead of an error.
create or replace function public.ensure_numeric_device_code(_device_id text)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_owner uuid;
  v_code text;
  v_attempts int := 0;
begin
  if v_uid is null then
    raise exception 'Authentication required';
  end if;

  select d.owner_uid, d.numeric_code into v_owner, v_code
  from public.devices d
  where d.device_id = _device_id
  for update;

  if not found then
    return null;
  end if;
  if v_owner <> v_uid then
    raise exception 'DEVICE_REGISTERED_TO_OTHER_ACCOUNT';
  end if;
  if v_code is not null then
    return v_code;
  end if;
  if _device_id ~ '^[1-9][0-9]{19}$' then
    v_code := _device_id;
  end if;

  loop
    v_attempts := v_attempts + 1;
    if v_attempts > 50 then
      raise exception 'Could not assign a unique numeric code';
    end if;
    if v_code is null then
      v_code := (1 + floor(random() * 9))::int::text
        || lpad(floor(random() * 1000000000)::bigint::text, 9, '0')
        || lpad(floor(random() * 1000000000)::bigint::text, 9, '0')
        || floor(random() * 10)::int::text;
    end if;
    begin
      update public.devices
      set numeric_code = v_code
      where device_id = _device_id and numeric_code is null;
      return v_code;
    exception when unique_violation then
      v_code := null; -- taken by another device; try a different code
    end;
  end loop;
end;
$$;

-- Resolves a shared 20-digit code to the internal device_id for pairing.
-- Knowing the code only lets a manager send a pairing request; the
-- managed device still approves it locally with its administrator
-- password, exactly as with the old alphanumeric code.
create or replace function public.resolve_numeric_device_code(_code text)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_device_id text;
begin
  if (select auth.uid()) is null then
    raise exception 'Authentication required';
  end if;
  if _code is null or _code !~ '^[0-9]{20}$' then
    raise exception 'DEVICE_CODE_NOT_FOUND';
  end if;
  select d.device_id into v_device_id
  from public.devices d
  where d.numeric_code = _code or d.device_id = _code
  limit 1;
  if v_device_id is null then
    raise exception 'DEVICE_CODE_NOT_FOUND';
  end if;
  return v_device_id;
end;
$$;

revoke all on function public.ensure_numeric_device_code(text) from public;
revoke all on function public.ensure_numeric_device_code(text) from anon;
grant execute on function public.ensure_numeric_device_code(text) to authenticated;

revoke all on function public.resolve_numeric_device_code(text) from public;
revoke all on function public.resolve_numeric_device_code(text) from anon;
grant execute on function public.resolve_numeric_device_code(text) to authenticated;
