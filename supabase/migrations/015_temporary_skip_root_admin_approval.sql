-- Temporary test mode: skip Root Admin approval for new manager pairing.
-- Device-owner approval remains mandatory through approve_pairing_request().
-- Only authenticated users can request pairing to an existing device they do not own.

drop policy if exists "admin creates own pairing request" on public.pairing_requests;
create policy "admin creates own pairing request"
  on public.pairing_requests for insert to authenticated
  with check (
    admin_uid = auth.uid()
    and status = 'PENDING'
    and exists (
      select 1
      from public.devices d
      where d.device_id = pairing_requests.device_id
        and d.owner_uid <> auth.uid()
    )
  );

create unique index if not exists pairing_requests_one_pending_per_admin_device
  on public.pairing_requests(device_id, admin_uid)
  where status = 'PENDING';
