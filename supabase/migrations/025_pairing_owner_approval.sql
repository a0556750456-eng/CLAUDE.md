-- 025: pairing requests go to the device owner for approval.
--
-- The app model (and its UI) is: a manager who knows the device's
-- 20-digit code sends a pairing request, and only the managed
-- device's owner can approve it locally (approve_pairing_request is
-- owner-only). No access is granted by sending a request.
--
-- The insert policy from 012/015 still required
-- has_approved_manager_access(device_id): Root Admin, or an
-- APPROVED manager_access_requests row. For a device that opted in
-- to Root Admin access, a regular manager therefore got:
--   new row violates row-level security policy for table
--   "pairing_requests" (42501)
-- even though the UI says the Root Admin pre-approval step is
-- paused and the request goes straight to the device owner.
--
-- Align the policy with the model: any signed-in user may create
-- their own PENDING request for an existing device. Approval stays
-- owner-only in approve_pairing_request, and Root Admin access
-- remains the separate explicit per-device choice from 017.
--
-- NOT APPLIED automatically: apply only with the owner's explicit
-- approval, then re-test pairing from a non-root manager account.

drop policy if exists "admin creates own pairing request" on public.pairing_requests;
create policy "admin creates own pairing request"
  on public.pairing_requests
  for insert to authenticated
  with check (
    admin_uid = (select auth.uid())
    and status = 'PENDING'
    and length(btrim(admin_name)) >= 2
    and exists (
      select 1 from public.devices d
      where d.device_id = pairing_requests.device_id
    )
  );
