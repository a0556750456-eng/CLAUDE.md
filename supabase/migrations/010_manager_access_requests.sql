-- Renumbered from 009_manager_access_requests. Content unchanged.
-- Root Admin manager-request notifications.
create table if not exists public.manager_access_requests (
  id uuid primary key default gen_random_uuid(),
  device_id text not null references public.devices(device_id) on delete cascade,
  requester_uid uuid not null references auth.users(id) on delete cascade,
  requester_name text,
  status text not null default 'PENDING'
    check (status in ('PENDING','APPROVED','REJECTED','CANCELLED')),
  notification_status text not null default 'PENDING'
    check (notification_status in ('PENDING','SENDING','SENT','FAILED')),
  notification_sent_at timestamptz,
  notification_error text,
  created_at timestamptz not null default now(),
  reviewed_at timestamptz,
  reviewed_by uuid references auth.users(id),
  decision_note text
);
create unique index if not exists manager_access_requests_one_pending_per_requester_device
  on public.manager_access_requests(device_id, requester_uid)
  where status = 'PENDING';
create index if not exists manager_access_requests_created_at_idx
  on public.manager_access_requests(created_at desc);
alter table public.manager_access_requests enable row level security;
drop policy if exists manager_access_requests_insert_own on public.manager_access_requests;
create policy manager_access_requests_insert_own
  on public.manager_access_requests for insert to authenticated
  with check (
    requester_uid = auth.uid()
    and status = 'PENDING'
    and notification_status = 'PENDING'
    and notification_sent_at is null
    and exists (
      select 1 from public.devices d
      where d.device_id = manager_access_requests.device_id
        and d.owner_uid <> auth.uid()
    )
  );
drop policy if exists manager_access_requests_select_own on public.manager_access_requests;
create policy manager_access_requests_select_own
  on public.manager_access_requests for select to authenticated
  using (requester_uid = auth.uid());
revoke all on public.manager_access_requests from anon;
revoke update, delete on public.manager_access_requests from authenticated;
grant select, insert on public.manager_access_requests to authenticated;
