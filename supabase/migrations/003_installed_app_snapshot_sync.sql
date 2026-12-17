-- Keep hidden and suspended applications discoverable by the administrator.
-- A device inventory refresh is one transaction: upsert the current scan, then
-- prune only stale rows that are not intentionally hidden or suspended.

create or replace function public.sync_installed_apps_snapshot(
  _device_id text,
  _apps jsonb
)
returns void
language plpgsql
security invoker
set search_path = ''
as $$
begin
  if auth.uid() is null then
    raise exception 'Authentication required';
  end if;

  if not public.is_device_owner(_device_id) then
    raise exception 'Only the device owner can synchronize its application inventory';
  end if;

  if jsonb_typeof(_apps) is distinct from 'array'
     or jsonb_array_length(_apps) > 5000 then
    raise exception 'Application inventory must be an array with at most 5000 entries';
  end if;

  if exists (
    select 1
    from jsonb_array_elements(_apps) as item(value)
    where jsonb_typeof(value) is distinct from 'object'
       or jsonb_typeof(value -> 'package_name') is distinct from 'string'
       or jsonb_typeof(value -> 'app_name') is distinct from 'string'
       or jsonb_typeof(value -> 'is_hidden') is distinct from 'boolean'
       or jsonb_typeof(value -> 'is_disabled') is distinct from 'boolean'
       or length(value ->> 'package_name') not between 3 and 255
       or (value ->> 'package_name') !~ '^[A-Za-z0-9_]+([.][A-Za-z0-9_]+)+$'
       or length(value ->> 'app_name') > 512
  ) then
    raise exception 'Application inventory contains an invalid row';
  end if;

  if exists (
    select 1
    from jsonb_array_elements(_apps) as item(value)
    group by value ->> 'package_name'
    having count(*) > 1
  ) then
    raise exception 'Application inventory contains duplicate package names';
  end if;

  insert into public.installed_apps (
    device_id, package_name, app_name, is_hidden, is_disabled, updated_at
  )
  select
    _device_id,
    value ->> 'package_name',
    value ->> 'app_name',
    (value ->> 'is_hidden')::boolean,
    (value ->> 'is_disabled')::boolean,
    now()
  from jsonb_array_elements(_apps) as item(value)
  on conflict (device_id, package_name) do update
    set app_name = excluded.app_name,
        is_hidden = excluded.is_hidden,
        is_disabled = excluded.is_disabled,
        updated_at = excluded.updated_at;

  -- Do not discard an app that vanished from PackageManager because Manul hid
  -- or suspended it. Once restored, its next scan updates both flags to false,
  -- allowing a later scan to prune it if it was actually uninstalled.
  delete from public.installed_apps existing
  where existing.device_id = _device_id
    and not existing.is_hidden
    and not existing.is_disabled
    and not exists (
      select 1
      from jsonb_array_elements(_apps) as item(value)
      where value ->> 'package_name' = existing.package_name
    );
end;
$$;

revoke all on function public.sync_installed_apps_snapshot(text, jsonb) from public, anon;
grant execute on function public.sync_installed_apps_snapshot(text, jsonb) to authenticated;
