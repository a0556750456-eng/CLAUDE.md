-- Renumbered from 010_harden_manager_access_request_insert. Content unchanged.

drop policy if exists manager_access_requests_insert_own on public.manager_access_requests;
create policy manager_access_requests_insert_own
  on public.manager_access_requests
  for insert to authenticated
  with check (
    requester_uid = auth.uid()
    and status = 'PENDING'
    and notification_status = 'PENDING'
    and notification_sent_at is null
    and notification_error is null
    and reviewed_at is null
    and reviewed_by is null
    and decision_note is null
    and exists (
      select 1 from public.devices d
      where d.device_id = manager_access_requests.device_id
        and d.owner_uid <> auth.uid()
    )
  );
