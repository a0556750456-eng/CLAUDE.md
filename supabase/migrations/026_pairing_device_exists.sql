-- Migration 025 checked device existence with EXISTS (select from devices),
-- but that subquery is itself subject to devices RLS: a manager who is not
-- yet approved cannot see the other person's device row, so EXISTS was
-- always false and every pairing request died with 42501.
-- Check existence through a security-definer function instead. It reveals
-- only whether a device_id the caller already holds (from the 20-digit
-- code) exists, nothing about the device or its owner.
create or replace function public.pairing_device_exists(_device_id text)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select exists (select 1 from public.devices d where d.device_id = _device_id);
$$;

revoke all on function public.pairing_device_exists(text) from public;
grant execute on function public.pairing_device_exists(text) to authenticated;

drop policy if exists "admin creates own pairing request" on public.pairing_requests;
create policy "admin creates own pairing request"
  on public.pairing_requests for insert to authenticated
  with check (
    admin_uid = (select auth.uid())
    and status = 'PENDING'
    and length(btrim(admin_name)) >= 2
    and public.pairing_device_exists(device_id)
  );
