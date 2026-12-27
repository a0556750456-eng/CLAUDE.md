-- 022: register_device RPC.
--
-- Registering a managed device used a plain PostgREST upsert on
-- public.devices. When the device_id already existed under a different
-- account, the conflict update was checked by the UPDATE policy
-- (owner_uid = auth.uid()) against the OLD owner and the app showed the
-- raw error:
--   new row violates row-level security policy (USING expression)
--   for table "devices"
-- Manager / Root Admin approval is not involved in that rejection:
-- the devices policies only check ownership.
--
-- This RPC makes the three cases explicit and safe:
--   * no row yet          -> insert with owner = caller
--   * row owned by caller -> update name/version/root-admin choice
--   * row owned by other  -> raise DEVICE_REGISTERED_TO_OTHER_ACCOUNT
-- Ownership is never transferred here: the device code is shared for
-- pairing, so knowing it must not be enough to steal a device.

create or replace function public.register_device(
  _device_id text,
  _display_name text,
  _app_version text,
  _root_admin_access_allowed boolean
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  v_owner uuid;
begin
  if v_uid is null then
    raise exception 'Authentication required';
  end if;
  if _device_id is null or length(btrim(_device_id)) < 8 then
    raise exception 'Invalid device id';
  end if;
  if _display_name is null or length(btrim(_display_name)) < 2 then
    raise exception 'A custom registration name is required';
  end if;

  select d.owner_uid into v_owner
  from public.devices d
  where d.device_id = _device_id
  for update;

  if not found then
    insert into public.devices (
      device_id, owner_uid, display_name, app_version,
      display_name_is_custom, root_admin_access_allowed, last_seen
    ) values (
      btrim(_device_id), v_uid, btrim(_display_name), _app_version,
      true, coalesce(_root_admin_access_allowed, false), now()
    );
    return;
  end if;

  if v_owner <> v_uid then
    raise exception 'DEVICE_REGISTERED_TO_OTHER_ACCOUNT';
  end if;

  update public.devices
  set display_name = btrim(_display_name),
      app_version = _app_version,
      display_name_is_custom = true,
      root_admin_access_allowed = coalesce(_root_admin_access_allowed, false),
      last_seen = now()
  where device_id = _device_id;
end;
$$;

revoke all on function public.register_device(text, text, text, boolean) from public;
revoke all on function public.register_device(text, text, text, boolean) from anon;
grant execute on function public.register_device(text, text, text, boolean) to authenticated;
