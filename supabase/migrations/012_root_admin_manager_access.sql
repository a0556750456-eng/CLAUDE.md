-- Root Admin layer for manager access (stage 3).
-- Apply after 007-011. Before use, seed exactly one root admin, e.g.:
--   insert into public.root_admins(uid)
--   select id from auth.users where email = '<root admin email>'
--   on conflict do nothing;
-- Flow: manager request -> Root Admin approval (this migration) ->
-- pairing request -> device-owner local approval -> approved_admins.
-- Root approval alone never grants control of a device.

create table if not exists public.root_admins (
  uid uuid primary key references auth.users(id) on delete cascade,
  created_at timestamptz not null default now()
);
alter table public.root_admins enable row level security;
revoke all on public.root_admins from anon, authenticated;

create table if not exists public.manager_access_audit (
  id uuid primary key default gen_random_uuid(),
  request_id uuid references public.manager_access_requests(id) on delete set null,
  device_id text not null,
  requester_uid uuid not null,
  actor_uid uuid not null,
  decision text not null check (decision in ('APPROVED','REJECTED','REVOKED')),
  created_at timestamptz not null default now()
);
alter table public.manager_access_audit enable row level security;
revoke all on public.manager_access_audit from anon, authenticated;

create or replace function public.is_root_admin()
returns boolean language sql stable security definer set search_path = ''
as $$
  select auth.uid() is not null and exists (
    select 1 from public.root_admins r where r.uid = auth.uid()
  );
$$;

create or replace function public.has_approved_manager_access(_device_id text)
returns boolean language sql stable security definer set search_path = ''
as $$
  select public.is_root_admin() or exists (
    select 1 from public.manager_access_requests m
    where m.device_id = _device_id
      and m.requester_uid = auth.uid()
      and m.status = 'APPROVED'
  );
$$;

revoke all on function public.is_root_admin() from public, anon;
revoke all on function public.has_approved_manager_access(text) from public, anon;
grant execute on function public.is_root_admin() to authenticated;
grant execute on function public.has_approved_manager_access(text) to authenticated;

-- Root Admin can read every manager request; requesters keep reading their own (010).
drop policy if exists manager_access_requests_select_root_admin on public.manager_access_requests;
create policy manager_access_requests_select_root_admin
  on public.manager_access_requests for select to authenticated
  using (public.is_root_admin());

create or replace function public.decide_manager_access_request(_request_id uuid, _approve boolean)
returns void language plpgsql security definer set search_path = ''
as $$
declare r public.manager_access_requests%rowtype;
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  if not public.is_root_admin() then raise exception 'Root Admin required'; end if;
  select * into r from public.manager_access_requests where id = _request_id for update;
  if not found then raise exception 'Manager access request not found'; end if;
  if r.status <> 'PENDING' then raise exception 'Request is no longer pending'; end if;
  update public.manager_access_requests
  set status = case when _approve then 'APPROVED' else 'REJECTED' end,
      reviewed_at = now(), reviewed_by = auth.uid()
  where id = _request_id;
  insert into public.manager_access_audit(request_id, device_id, requester_uid, actor_uid, decision)
  values (_request_id, r.device_id, r.requester_uid, auth.uid(),
          case when _approve then 'APPROVED' else 'REJECTED' end);
end;
$$;
revoke all on function public.decide_manager_access_request(uuid, boolean) from public, anon;
grant execute on function public.decide_manager_access_request(uuid, boolean) to authenticated;

-- Block pairing requests without Root-Admin-approved manager access.
-- Existing approved_admins keep working; this gates only new pairing requests.
drop policy if exists "admin creates own pairing request" on public.pairing_requests;
create policy "admin creates own pairing request"
  on public.pairing_requests for insert to authenticated
  with check (
    admin_uid = auth.uid()
    and status = 'PENDING'
    and public.has_approved_manager_access(device_id)
  );

-- Revocation rule: the manager themself or the device owner may revoke.
-- The Root Admin cannot revoke an approved manager directly (unless they are
-- also the owner or the manager). Revoking also cancels the approved manager
-- request so the manager cannot simply re-pair without a fresh Root approval.
create or replace function public.revoke_approved_admin(_device_id text, _admin_uid uuid)
returns void language plpgsql security definer set search_path = ''
as $$
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  if not (public.is_device_owner(_device_id) or _admin_uid = auth.uid()) then
    raise exception 'Only the device owner or the administrator themself can revoke';
  end if;
  delete from public.approved_admins
  where device_id = _device_id and admin_uid = _admin_uid;
  update public.manager_access_requests
  set status = 'CANCELLED', reviewed_at = now(), reviewed_by = auth.uid()
  where device_id = _device_id and requester_uid = _admin_uid and status = 'APPROVED';
  insert into public.manager_access_audit(device_id, requester_uid, actor_uid, decision)
  values (_device_id, _admin_uid, auth.uid(), 'REVOKED');
end;
$$;
revoke all on function public.revoke_approved_admin(text, uuid) from public, anon;
grant execute on function public.revoke_approved_admin(text, uuid) to authenticated;
