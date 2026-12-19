-- 017: per-device Root Admin access choice + mandatory custom name.
-- Local only until the owner approves applying it. Apply before/with the app
-- release that sends these columns; registration intentionally fails closed
-- if this migration is missing, rather than silently ignoring the choice.
--
-- Choice semantics:
--   root_admin_access_allowed = true:
--     Root Admin sees/decides manager requests for this device and keeps the
--     existing Root Admin pairing bypass (pairing approval on the managed
--     device is still required).
--   false (default for existing/new rows until the owner explicitly chooses):
--     Root Admin cannot see/decide manager requests, gets no manager-request
--     email (Edge Function check), and has no root bypass. A manager pairs
--     only by explicit pairing approval on the managed device itself; no
--     Root Admin pre-approval is required or possible.
-- display_name_is_custom is set by the app only after it rejects blank names
-- and the phone's own model/device name. The server cannot know the phone
-- name, so it enforces the custom flag plus a minimum trimmed length.

alter table public.devices
  add column if not exists root_admin_access_allowed boolean not null default false,
  add column if not exists display_name_is_custom boolean not null default false;

alter table public.devices
  drop constraint if exists devices_custom_display_name_check;
alter table public.devices
  add constraint devices_custom_display_name_check
  check (
    not display_name_is_custom
    or length(btrim(coalesce(display_name, ''))) >= 2
  );

create or replace function public.device_root_admin_access_allowed(_device_id text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select coalesce((
    select d.root_admin_access_allowed
    from public.devices d
    where d.device_id = _device_id
  ), false);
$$;

create or replace function public.root_admin_can_access_device(_device_id text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select public.is_root_admin()
     and public.device_root_admin_access_allowed(_device_id);
$$;

-- Pairing gate: unknown device fails closed. Opted-out devices skip Root
-- Admin pre-approval entirely (device pairing approval remains the gate).
-- Opted-in devices keep the previous root bypass / approved-request rule.
create or replace function public.has_approved_manager_access(_device_id text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select case
    when not exists (
      select 1 from public.devices d where d.device_id = _device_id
    ) then false
    when not public.device_root_admin_access_allowed(_device_id) then true
    else public.is_root_admin() or exists (
      select 1 from public.manager_access_requests m
      where m.device_id = _device_id
        and m.requester_uid = (select auth.uid())
        and m.status = 'APPROVED'
        and m.expires_at > now()
    )
  end;
$$;

-- Even if a request row predates an opt-out, it can no longer be decided.
create or replace function public.enforce_root_admin_access_choice()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if new.status is distinct from old.status
     and new.status in ('APPROVED', 'REJECTED')
     and not public.device_root_admin_access_allowed(new.device_id) then
    raise exception 'Root Admin access is disabled for this device';
  end if;
  return new;
end;
$$;

drop trigger if exists manager_access_requests_root_choice
  on public.manager_access_requests;
create trigger manager_access_requests_root_choice
  before update of status on public.manager_access_requests
  for each row execute function public.enforce_root_admin_access_choice();

-- Manager requests exist only for opted-in devices.
drop policy if exists manager_access_requests_insert_own
  on public.manager_access_requests;
create policy manager_access_requests_insert_own
  on public.manager_access_requests
  for insert to authenticated
  with check (
    requester_uid = (select auth.uid())
    and status = 'PENDING'
    and notification_status = 'PENDING'
    and notification_sent_at is null
    and notification_error is null
    and reviewed_at is null
    and reviewed_by is null
    and decision_note is null
    and expires_at is null
    and expired_at is null
    and exists (
      select 1 from public.devices d
      where d.device_id = manager_access_requests.device_id
        and d.owner_uid <> (select auth.uid())
        and d.root_admin_access_allowed
    )
  );

-- Root Admin sees pending requests only for opted-in devices.
drop policy if exists manager_access_requests_select_own_or_root_admin
  on public.manager_access_requests;
create policy manager_access_requests_select_own_or_root_admin
  on public.manager_access_requests
  for select to authenticated
  using (
    requester_uid = (select auth.uid())
    or public.root_admin_can_access_device(device_id)
  );

revoke all on function public.device_root_admin_access_allowed(text) from public, anon;
revoke all on function public.root_admin_can_access_device(text) from public, anon;
revoke all on function public.enforce_root_admin_access_choice() from public, anon, authenticated;
grant execute on function public.device_root_admin_access_allowed(text) to authenticated;
grant execute on function public.root_admin_can_access_device(text) to authenticated;

-- Clear opt-out errors in the two Root Admin RPCs (015 bodies + gate).
create or replace function public.decide_manager_access_request(_request_id uuid, _approve boolean)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  r public.manager_access_requests%rowtype;
  v_uid uuid := (select auth.uid());
  v_expires_at timestamptz := now() + interval '30 days';
begin
  if v_uid is null then raise exception 'Authentication required'; end if;
  if not public.is_root_admin() then raise exception 'Root Admin required'; end if;
  select * into r from public.manager_access_requests where id = _request_id for update;
  if not found then raise exception 'Manager access request not found'; end if;
  if not public.device_root_admin_access_allowed(r.device_id) then
    raise exception 'Root Admin access is disabled for this device';
  end if;
  if r.status <> 'PENDING' then raise exception 'Request is no longer pending'; end if;

  update public.manager_access_requests
  set status = case when _approve then 'APPROVED' else 'REJECTED' end,
      reviewed_at = now(),
      reviewed_by = v_uid,
      expires_at = case when _approve then v_expires_at else null end,
      expired_at = null
  where id = _request_id;

  if _approve then
    -- Re-approval of a manager who is already paired (e.g. after expiry)
    -- extends the existing pairing grant to the same expiry. The
    -- approved_admins trigger caps this at the same value.
    update public.approved_admins
    set expires_at = v_expires_at
    where device_id = r.device_id and admin_uid = r.requester_uid;
  end if;

  insert into public.manager_access_audit(request_id, device_id, requester_uid, actor_uid, decision)
  values (_request_id, r.device_id, r.requester_uid, v_uid,
          case when _approve then 'APPROVED' else 'REJECTED' end);
end;
$$;


create or replace function public.expire_manager_access(_device_id text)
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
  adm record;
  v_cancelled integer;
  v_total integer := 0;
begin
  if v_uid is null then raise exception 'Authentication required'; end if;
  if not (public.root_admin_can_access_device(_device_id) or public.is_device_owner(_device_id)) then
    raise exception 'Root Admin or device owner required';
  end if;

  for adm in
    select admin_uid from public.approved_admins
    where device_id = _device_id
      and (expires_at is null or expires_at <= now())
    union
    select requester_uid from public.manager_access_requests
    where device_id = _device_id
      and status = 'APPROVED'
      and (expires_at is null or expires_at <= now())
  loop
    update public.remote_commands
    set status = 'CANCELLED', completed_at = now(), processing_at = null
    where device_id = _device_id
      and admin_uid = adm.admin_uid
      and status in ('PENDING', 'PROCESSING');
    get diagnostics v_cancelled = row_count;
    v_total := v_total + v_cancelled;

    insert into public.manager_access_audit(request_id, device_id, requester_uid, actor_uid, decision)
    select m.id, m.device_id, m.requester_uid, v_uid, 'EXPIRED'
    from public.manager_access_requests m
    where m.device_id = _device_id
      and m.requester_uid = adm.admin_uid
      and m.status = 'APPROVED'
      and (m.expires_at is null or m.expires_at <= now())
      and m.expired_at is null;

    update public.manager_access_requests
    set expired_at = now()
    where device_id = _device_id
      and requester_uid = adm.admin_uid
      and status = 'APPROVED'
      and (expires_at is null or expires_at <= now())
      and expired_at is null;
  end loop;

  return v_total;
end;
$$;


-- Opting out must also disconnect an already-paired Root Admin, not only
-- block new requests: cancel their queued commands, drop their pairing
-- grant and cancel their approved manager requests for this device.
create or replace function public.revoke_root_admin_on_opt_out()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if old.root_admin_access_allowed and not new.root_admin_access_allowed then
    update public.remote_commands
    set status = 'CANCELLED', completed_at = now(), processing_at = null
    where device_id = new.device_id
      and admin_uid in (select uid from public.root_admins)
      and status in ('PENDING', 'PROCESSING');
    delete from public.approved_admins
    where device_id = new.device_id
      and admin_uid in (select uid from public.root_admins);
    update public.manager_access_requests
    set status = 'CANCELLED', reviewed_at = now()
    where device_id = new.device_id
      and requester_uid in (select uid from public.root_admins)
      and status in ('PENDING', 'APPROVED');
  end if;
  return new;
end;
$$;

drop trigger if exists devices_root_admin_opt_out on public.devices;
create trigger devices_root_admin_opt_out
  after update of root_admin_access_allowed on public.devices
  for each row execute function public.revoke_root_admin_on_opt_out();

revoke all on function public.revoke_root_admin_on_opt_out() from public, anon, authenticated;
