-- 024: full sign-out deletes the device from the server.
--
-- Signing out used to only drop the local session; the device row (and
-- its numeric code, approved admins, chat and history) stayed in the
-- database forever, so the phone still appeared registered. There is
-- also no DELETE policy/grant on public.devices for authenticated
-- users, so the app cannot delete its own row directly.
--
-- delete_own_device is owner-only and returns:
--   DELETED       - row deleted; FK cascades remove approved_admins,
--                   pairing_requests, manager_access_requests,
--                   remote_commands, chat_messages, device_state,
--                   installed_apps, push_tokens, nfc_tags and
--                   remote-control sessions/signals for this device.
--   NOT_REGISTERED- no row for this device_id (e.g. manager-only phone).
--   OTHER_ACCOUNT - row exists under a different account; nothing is
--                   deleted, because knowing a device code must not let
--                   anyone erase someone else's device.
-- Audit rows that reference the device without a foreign key
-- (manager_access_audit, nfc_audit) are deleted explicitly when those
-- tables exist, so no trace of the device remains.

create or replace function public.delete_own_device(_device_id text)
returns text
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

  select d.owner_uid into v_owner
  from public.devices d
  where d.device_id = _device_id
  for update;

  if not found then
    return 'NOT_REGISTERED';
  end if;
  if v_owner <> v_uid then
    return 'OTHER_ACCOUNT';
  end if;

  if to_regclass('public.manager_access_audit') is not null then
    execute 'delete from public.manager_access_audit where device_id = $1'
      using _device_id;
  end if;
  if to_regclass('public.nfc_audit') is not null then
    execute 'delete from public.nfc_audit where device_id = $1'
      using _device_id;
  end if;

  delete from public.devices where device_id = _device_id;
  return 'DELETED';
end;
$$;

revoke all on function public.delete_own_device(text) from public;
revoke all on function public.delete_own_device(text) from anon;
grant execute on function public.delete_own_device(text) to authenticated;
