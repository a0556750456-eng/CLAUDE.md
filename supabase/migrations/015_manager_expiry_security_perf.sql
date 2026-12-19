-- 015_manager_expiry_security_perf.sql
--
-- NOT APPLIED. Applying this migration is a Supabase change and needs the
-- owner's explicit approval first, like migrations 007-014.
-- See docs/SUPABASE_SECURITY_PERF_HE.md for assumptions, pre-apply advisor
-- checks, apply order, functional tests and rollback outline.
--
-- Prerequisite: migrations 007-014 applied, in order, on the target project.
-- This file references objects from all of them (including 013/014, whose
-- headers say they were not applied by their code change). If 013/014 are
-- skipped, this migration will fail on their objects -- do not apply it
-- partially; decide the 013/014 question first.
--
-- What it does:
--   1. Manager permission expiry: expires_at on manager_access_requests and
--      approved_admins; decide_manager_access_request() grants 30 days;
--      has_approved_manager_access() and is_approved_admin() fail closed on
--      expiry (NULL expires_at = expired). Existing approved rows get a
--      one-time 30-day grace from apply time (see doc -- owner decision).
--   2. Revocation and expiry cancel pending remote commands; claim-time
--      check cancels commands whose admin grant has expired; audit rows
--      for APPROVED / REJECTED / REVOKED / EXPIRED.
--   3. SECURITY DEFINER hardening for every function defined in 007-014:
--      search_path = '', revoke from public/anon, grant to authenticated
--      only (trigger-only functions get no grant at all).
--   4. root_admins and manager_access_audit stay fully closed: RLS on,
--      no policies, no grants to anon/authenticated.
--   5. RLS performance: auth.uid() wrapped as (select auth.uid()) in the
--      policies defined in 010-014; indexes for known FK / filter columns.
--
-- Known-schema basis: only tables/columns/functions referenced by migrations
-- 007-014 (pr56-fix: 007-011, root-admin-fix: 012, release-132: 013-014).
-- is_approved_admin(text) and is_device_owner(text) are referenced there but
-- defined before 007; their current bodies are NOT in those files.
-- is_approved_admin() is redefined below on the assumption that it means
-- "an approved_admins row exists for (device_id, auth.uid())" and does not
-- include the device owner (007/009 use it alongside is_device_owner()).
-- VERIFY with pg_get_functiondef before applying (queries in the doc).
-- is_device_owner() is only revoke/grant-hardened here: its body is unknown,
-- so its search_path is deliberately not changed blind (an unqualified body
-- would break under search_path = '').

-- ---------------------------------------------------------------------------
-- 1. Expiry columns + grace backfill + fail-closed defaults
-- ---------------------------------------------------------------------------

alter table public.manager_access_requests
  add column if not exists expires_at timestamptz,
  add column if not exists expired_at timestamptz;

alter table public.approved_admins
  add column if not exists expires_at timestamptz;

-- Grace period: grants that already exist stay valid for 30 days from the
-- moment this migration is applied, instead of expiring retroactively from
-- their original approval date. Owner may shorten this before applying.
update public.manager_access_requests
set expires_at = now() + interval '30 days'
where status = 'APPROVED' and expires_at is null;

update public.approved_admins
set expires_at = now() + interval '30 days'
where expires_at is null;

-- New approved_admins rows (pairing flow, defined outside 007-014) default
-- to 30 days even if the inserting code does not set expires_at.
alter table public.approved_admins
  alter column expires_at set default (now() + interval '30 days');

-- Audit gains an EXPIRED decision. The 012 check constraint was inline, so
-- its name is assumed to be the Postgres default; drop any check constraint
-- on manager_access_audit that mentions `decision` and re-add the widened
-- one, so a differently-named constraint cannot silently keep rejecting
-- EXPIRED rows at runtime.
do $$
declare c record;
begin
  for c in
    select conname
    from pg_constraint
    where conrelid = 'public.manager_access_audit'::regclass
      and contype = 'c'
      and pg_get_constraintdef(oid) ilike '%decision%'
  loop
    execute format('alter table public.manager_access_audit drop constraint %I', c.conname);
  end loop;
end;
$$;

alter table public.manager_access_audit
  add constraint manager_access_audit_decision_check
  check (decision in ('APPROVED', 'REJECTED', 'REVOKED', 'EXPIRED'));

-- A requester must not pre-set their own expiry (or fake an expiry sweep).
-- decide_manager_access_request() is the only path that sets expires_at.
create or replace function public.enforce_manager_request_insert()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  new.expires_at := null;
  new.expired_at := null;
  return new;
end;
$$;

drop trigger if exists manager_access_requests_enforce_insert
  on public.manager_access_requests;
create trigger manager_access_requests_enforce_insert
  before insert on public.manager_access_requests
  for each row execute function public.enforce_manager_request_insert();

-- Cap every approved_admins grant at 30 days, and align it with the manager
-- approval that enabled pairing when that approval expires sooner, so the
-- pairing grant never outlives the Root Admin approval behind it.
-- SECURITY DEFINER because the inserting actor (device owner approving a
-- pairing) cannot necessarily read the manager's request row under RLS.
create or replace function public.enforce_approved_admin_expiry()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_cap timestamptz := now() + interval '30 days';
  v_manager_expiry timestamptz;
begin
  select max(m.expires_at) into v_manager_expiry
  from public.manager_access_requests m
  where m.device_id = new.device_id
    and m.requester_uid = new.admin_uid
    and m.status = 'APPROVED'
    and m.expires_at > now();
  if v_manager_expiry is not null and v_manager_expiry < v_cap then
    v_cap := v_manager_expiry;
  end if;
  if new.expires_at is null or new.expires_at > v_cap then
    new.expires_at := v_cap;
  end if;
  return new;
end;
$$;

drop trigger if exists approved_admins_enforce_expiry
  on public.approved_admins;
create trigger approved_admins_enforce_expiry
  before insert or update of expires_at on public.approved_admins
  for each row execute function public.enforce_approved_admin_expiry();

-- ---------------------------------------------------------------------------
-- 2. Expiry-aware access checks (fail closed: NULL expires_at = expired)
-- ---------------------------------------------------------------------------

create or replace function public.is_root_admin()
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select (select auth.uid()) is not null and exists (
    select 1 from public.root_admins r where r.uid = (select auth.uid())
  );
$$;

-- Root Admin bypass is unchanged from 012 and has no expiry.
create or replace function public.has_approved_manager_access(_device_id text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select public.is_root_admin() or exists (
    select 1 from public.manager_access_requests m
    where m.device_id = _device_id
      and m.requester_uid = (select auth.uid())
      and m.status = 'APPROVED'
      and m.expires_at > now()
  );
$$;

-- ASSUMPTION (verify before applying): current body is the approved_admins
-- existence check without a device-owner clause. See header + doc.
create or replace function public.is_approved_admin(_device_id text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (
    select 1 from public.approved_admins a
    where a.device_id = _device_id
      and a.admin_uid = (select auth.uid())
      and a.expires_at > now()
  );
$$;

-- ---------------------------------------------------------------------------
-- 3. Decide / revoke / expire: 30-day grant, command cancellation, audit
-- ---------------------------------------------------------------------------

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

-- Merges the two historical versions: 007 cancelled pending commands but
-- only the owner could revoke; 012 allowed owner-or-self and added audit
-- but silently dropped the command cancellation. This version keeps all
-- three behaviours.
create or replace function public.revoke_approved_admin(_device_id text, _admin_uid uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := (select auth.uid());
begin
  if v_uid is null then raise exception 'Authentication required'; end if;
  if not (public.is_device_owner(_device_id) or _admin_uid = v_uid) then
    raise exception 'Only the device owner or the administrator themself can revoke';
  end if;

  update public.remote_commands
  set status = 'CANCELLED', completed_at = now(), processing_at = null
  where device_id = _device_id
    and admin_uid = _admin_uid
    and status in ('PENDING', 'PROCESSING');

  delete from public.approved_admins
  where device_id = _device_id and admin_uid = _admin_uid;

  -- Cancelling the approved request means re-pairing needs a fresh
  -- Root Admin approval. expires_at is kept for history; the status
  -- alone already makes has_approved_manager_access() return false.
  update public.manager_access_requests
  set status = 'CANCELLED', reviewed_at = now(), reviewed_by = v_uid
  where device_id = _device_id and requester_uid = _admin_uid and status = 'APPROVED';

  insert into public.manager_access_audit(device_id, requester_uid, actor_uid, decision)
  values (_device_id, _admin_uid, v_uid, 'REVOKED');
end;
$$;

-- Expiry sweep for one device, callable by the Root Admin or the device
-- owner. Passive expiry is already enforced at check time
-- (has_approved_manager_access / is_approved_admin / claim_remote_command),
-- so this sweep is cleanup + audit, not the security boundary: it cancels
-- not-yet-completed commands from admins whose grant has expired and writes
-- one EXPIRED audit row per expired request (expired_at marks it done, so
-- repeat sweeps do not duplicate audit rows). Expired approved_admins rows
-- are kept, so a later re-approval can extend them via decide.
-- Returns the number of commands cancelled.
-- Limitation: a legacy approved_admins row with no manager request gets its
-- commands cancelled but no audit row (there is no request to attach, and
-- inventing an actor would corrupt the audit trail).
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
  if not (public.is_root_admin() or public.is_device_owner(_device_id)) then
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

-- 007 claim logic, with one change: the approved_admins existence check now
-- also requires an unexpired grant, so a command queued before expiry is
-- cancelled at claim time instead of executing.
create or replace function public.claim_remote_command(_command_id uuid)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  r public.remote_commands%rowtype;
begin
  if (select auth.uid()) is null then
    raise exception 'Authentication required';
  end if;

  select * into r
  from public.remote_commands
  where id = _command_id
  for update;

  if not found then
    raise exception 'Command not found';
  end if;
  if not public.is_device_owner(r.device_id) then
    raise exception 'Only the managed device can claim a command';
  end if;

  if r.status = 'PENDING' and r.expires_at <= now() then
    update public.remote_commands
    set status = 'EXPIRED', completed_at = now()
    where id = _command_id;
    return false;
  end if;

  if r.status = 'PROCESSING' and r.processing_at > now() - interval '10 minutes' then
    return false;
  end if;

  if r.status not in ('PENDING', 'PROCESSING') then
    return false;
  end if;

  if r.expires_at <= now() then
    update public.remote_commands
    set status = 'EXPIRED', completed_at = now(), processing_at = null
    where id = _command_id;
    return false;
  end if;

  if not exists (
    select 1
    from public.approved_admins a
    where a.device_id = r.device_id
      and a.admin_uid = r.admin_uid
      and a.expires_at > now()
  ) then
    update public.remote_commands
    set status = 'CANCELLED', completed_at = now(), processing_at = null
    where id = _command_id;
    return false;
  end if;

  update public.remote_commands
  set status = 'PROCESSING', processing_at = now()
  where id = _command_id;

  return true;
end;
$$;

-- 013 participant check, with search_path hardened from 'public' to ''
-- (body was already fully qualified) and auth.uid() wrapped.
create or replace function public.is_remote_control_participant(_session_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (
    select 1
    from public.remote_control_sessions s
    left join public.devices d on d.device_id = s.device_id
    where s.id = _session_id
      and (s.admin_uid = (select auth.uid()) or d.owner_uid = (select auth.uid()))
  );
$$;

-- ---------------------------------------------------------------------------
-- 4. search_path hardening for the remaining 007-014 functions.
--    Every body below was read in 007-014 and is fully qualified
--    (public.* / auth.* / pg_catalog), so search_path = '' is safe.
--    create_remote_command_batch is SECURITY INVOKER (007/008); it is
--    hardened the same way, but deliberately not converted to DEFINER.
-- ---------------------------------------------------------------------------

alter function public.expire_remote_commands(text) set search_path = '';
alter function public.acknowledge_remote_command(uuid, text) set search_path = '';
alter function public.create_remote_command_batch(text, uuid, bigint, jsonb) set search_path = '';
alter function public.create_remote_command_batch(text, uuid, jsonb) set search_path = '';
alter function public.prune_chat_messages(text) set search_path = '';
alter function public.prune_expired_chat_messages_on_insert() set search_path = '';
alter function public.cleanup_remote_control() set search_path = '';
alter function public.register_push_token(text, text) set search_path = '';
-- is_device_owner(text): body unknown (pre-007) -- search_path NOT changed
-- here. Verify qualification first, then alter separately. See doc.

-- ---------------------------------------------------------------------------
-- 5. Execute grants: authenticated only; trigger functions get none.
-- ---------------------------------------------------------------------------

revoke all on function public.claim_remote_command(uuid) from public, anon;
revoke all on function public.expire_remote_commands(text) from public, anon;
revoke all on function public.acknowledge_remote_command(uuid, text) from public, anon;
revoke all on function public.revoke_approved_admin(text, uuid) from public, anon;
revoke all on function public.create_remote_command_batch(text, uuid, bigint, jsonb) from public, anon;
revoke all on function public.create_remote_command_batch(text, uuid, jsonb) from public, anon;
revoke all on function public.prune_chat_messages(text) from public, anon;
revoke all on function public.is_root_admin() from public, anon;
revoke all on function public.has_approved_manager_access(text) from public, anon;
revoke all on function public.is_approved_admin(text) from public, anon;
revoke all on function public.is_device_owner(text) from public, anon;
revoke all on function public.decide_manager_access_request(uuid, boolean) from public, anon;
revoke all on function public.expire_manager_access(text) from public, anon;
revoke all on function public.is_remote_control_participant(uuid) from public, anon;
revoke all on function public.cleanup_remote_control() from public, anon;
revoke all on function public.register_push_token(text, text) from public, anon;

grant execute on function public.claim_remote_command(uuid) to authenticated;
grant execute on function public.expire_remote_commands(text) to authenticated;
grant execute on function public.acknowledge_remote_command(uuid, text) to authenticated;
grant execute on function public.revoke_approved_admin(text, uuid) to authenticated;
grant execute on function public.create_remote_command_batch(text, uuid, bigint, jsonb) to authenticated;
grant execute on function public.create_remote_command_batch(text, uuid, jsonb) to authenticated;
grant execute on function public.prune_chat_messages(text) to authenticated;
grant execute on function public.is_root_admin() to authenticated;
grant execute on function public.has_approved_manager_access(text) to authenticated;
grant execute on function public.is_approved_admin(text) to authenticated;
grant execute on function public.is_device_owner(text) to authenticated;
grant execute on function public.decide_manager_access_request(uuid, boolean) to authenticated;
grant execute on function public.expire_manager_access(text) to authenticated;
grant execute on function public.is_remote_control_participant(uuid) to authenticated;
grant execute on function public.register_push_token(text, text) to authenticated;
-- cleanup_remote_control() deletes expired sessions for ALL devices (013),
-- not just the caller's. It stays authenticated-only, but consider whether
-- any signed-in user should be able to trigger global cleanup; moving it
-- behind service_role / pg_cron is an owner decision (see doc).
grant execute on function public.cleanup_remote_control() to authenticated;

-- Trigger-only functions must not be callable as RPCs.
revoke all on function public.prune_expired_chat_messages_on_insert() from public, anon, authenticated;
revoke all on function public.enforce_manager_request_insert() from public, anon, authenticated;
revoke all on function public.enforce_approved_admin_expiry() from public, anon, authenticated;

-- ---------------------------------------------------------------------------
-- 6. root_admins / manager_access_audit stay closed.
--    RLS on + no policies + no grants = deny for anon/authenticated.
--    Only SECURITY DEFINER functions above and service_role can touch them.
--    Any policy that may have been added outside 007-014 is dropped, per
--    the "stays closed" requirement -- check pg_policies before applying
--    if that is unexpected (query in the doc).
-- ---------------------------------------------------------------------------

alter table public.root_admins enable row level security;
alter table public.manager_access_audit enable row level security;

do $$
declare p record;
begin
  for p in
    select tablename, policyname
    from pg_policies
    where schemaname = 'public'
      and tablename in ('root_admins', 'manager_access_audit')
  loop
    execute format('drop policy %I on public.%I', p.policyname, p.tablename);
  end loop;
end;
$$;

revoke all on public.root_admins from public, anon, authenticated;
revoke all on public.manager_access_audit from public, anon, authenticated;

-- Reaffirm the 010 table grants for manager requests.
revoke all on public.manager_access_requests from public, anon;
revoke update, delete on public.manager_access_requests from authenticated;
grant select, insert on public.manager_access_requests to authenticated;

-- ---------------------------------------------------------------------------
-- 7. Policies from 010-014, recreated with (select auth.uid()) so Postgres
--    evaluates it once per query (initplan) instead of once per row.
--    Semantics are unchanged except where noted.
-- ---------------------------------------------------------------------------

-- 011 insert policy + the new expiry columns must start empty
-- (the insert trigger enforces the same, defence in depth).
drop policy if exists manager_access_requests_insert_own on public.manager_access_requests;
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
    )
  );

-- 010 own-select + 012 root-admin-select merged into one permissive policy
-- (two permissive SELECT policies are a known advisor performance warning).
drop policy if exists manager_access_requests_select_own on public.manager_access_requests;
drop policy if exists manager_access_requests_select_root_admin on public.manager_access_requests;
create policy manager_access_requests_select_own_or_root_admin
  on public.manager_access_requests
  for select to authenticated
  using (
    requester_uid = (select auth.uid())
    or (select public.is_root_admin())
  );

-- 012 pairing gate; has_approved_manager_access() now also checks expiry.
drop policy if exists "admin creates own pairing request" on public.pairing_requests;
create policy "admin creates own pairing request"
  on public.pairing_requests
  for insert to authenticated
  with check (
    admin_uid = (select auth.uid())
    and status = 'PENDING'
    and public.has_approved_manager_access(device_id)
  );

-- 013 remote-control policies; insert now also requires an unexpired
-- approved_admins grant (previously any row, however old, was enough).
drop policy if exists remote_control_sessions_insert on public.remote_control_sessions;
create policy remote_control_sessions_insert
  on public.remote_control_sessions for insert
  to authenticated
  with check (
    admin_uid = (select auth.uid())
    and consent_expires_at <= now() + interval '2 minutes'
    and exists (
      select 1 from public.approved_admins a
      where a.device_id = remote_control_sessions.device_id
        and a.admin_uid = (select auth.uid())
        and a.expires_at > now()
    )
  );

drop policy if exists remote_control_sessions_select on public.remote_control_sessions;
create policy remote_control_sessions_select
  on public.remote_control_sessions for select
  to authenticated
  using (public.is_remote_control_participant(id));

drop policy if exists remote_control_sessions_update on public.remote_control_sessions;
create policy remote_control_sessions_update
  on public.remote_control_sessions for update
  to authenticated
  using (public.is_remote_control_participant(id))
  with check (public.is_remote_control_participant(id));

drop policy if exists remote_control_signals_insert on public.remote_control_signals;
create policy remote_control_signals_insert
  on public.remote_control_signals for insert
  to authenticated
  with check (public.is_remote_control_participant(session_id));

drop policy if exists remote_control_signals_select on public.remote_control_signals;
create policy remote_control_signals_select
  on public.remote_control_signals for select
  to authenticated
  using (public.is_remote_control_participant(session_id));

drop policy if exists remote_control_signals_delete on public.remote_control_signals;
create policy remote_control_signals_delete
  on public.remote_control_signals for delete
  to authenticated
  using (public.is_remote_control_participant(session_id));

-- 014 push tokens.
drop policy if exists push_tokens_own on public.push_tokens;
create policy push_tokens_own on public.push_tokens
  for all to authenticated
  using (user_uid = (select auth.uid()))
  with check (user_uid = (select auth.uid()));

-- ---------------------------------------------------------------------------
-- 8. Indexes for known FK / filter columns (007-014 references only).
--    Plain CREATE INDEX (not CONCURRENTLY, which cannot run inside the
--    migration transaction): fine at current scale; if any table has grown
--    large, create these CONCURRENTLY outside the migration instead.
--    Check the performance advisor for duplicate/unused indexes afterwards;
--    e.g. approved_admins' primary key is unknown (pre-007), so the
--    (admin_uid, device_id) index below uses the reverse column order.
-- ---------------------------------------------------------------------------

-- manager_access_requests: FKs requester_uid / reviewed_by / device_id,
-- has_approved_manager_access lookup, expiry sweep.
create index if not exists manager_access_requests_requester_device_status_idx
  on public.manager_access_requests (requester_uid, device_id, status);
create index if not exists manager_access_requests_device_status_idx
  on public.manager_access_requests (device_id, status);
create index if not exists manager_access_requests_reviewed_by_idx
  on public.manager_access_requests (reviewed_by)
  where reviewed_by is not null;
create index if not exists manager_access_requests_expiry_sweep_idx
  on public.manager_access_requests (device_id, expires_at)
  where status = 'APPROVED' and expired_at is null;

-- manager_access_audit: FK request_id, per-device / per-actor history.
create index if not exists manager_access_audit_request_id_idx
  on public.manager_access_audit (request_id)
  where request_id is not null;
create index if not exists manager_access_audit_device_created_idx
  on public.manager_access_audit (device_id, created_at desc);
create index if not exists manager_access_audit_requester_created_idx
  on public.manager_access_audit (requester_uid, created_at desc);
create index if not exists manager_access_audit_actor_idx
  on public.manager_access_audit (actor_uid);

-- approved_admins: "my devices" lookups + expiry sweep per device.
create index if not exists approved_admins_admin_device_idx
  on public.approved_admins (admin_uid, device_id);
create index if not exists approved_admins_device_expires_idx
  on public.approved_admins (device_id, expires_at);

-- remote_commands: claim/expire scans, revoke/sweep by admin, batch lookup.
create index if not exists remote_commands_device_status_expires_idx
  on public.remote_commands (device_id, status, expires_at);
create index if not exists remote_commands_admin_device_status_idx
  on public.remote_commands (admin_uid, device_id, status);
create index if not exists remote_commands_batch_id_idx
  on public.remote_commands (batch_id)
  where batch_id is not null;

-- chat_messages: 48-hour prune by device.
create index if not exists chat_messages_device_created_idx
  on public.chat_messages (device_id, created_at desc);

-- devices / pairing_requests: owner and pairing lookups.
create index if not exists devices_owner_uid_idx
  on public.devices (owner_uid);
create index if not exists pairing_requests_device_status_idx
  on public.pairing_requests (device_id, status);
create index if not exists pairing_requests_admin_status_idx
  on public.pairing_requests (admin_uid, status);

-- remote_control_sessions (013): participant lists + cleanup scan.
-- remote_control_signals(session_id, ...) and push_tokens indexes already
-- exist in 013/014 and are not duplicated here.
create index if not exists remote_control_sessions_device_admin_status_idx
  on public.remote_control_sessions (device_id, admin_uid, status);
create index if not exists remote_control_sessions_admin_status_idx
  on public.remote_control_sessions (admin_uid, status);
create index if not exists remote_control_sessions_status_consent_idx
  on public.remote_control_sessions (status, consent_expires_at);
