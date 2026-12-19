-- 013_remote_control_sessions.sql
-- On-demand remote control signaling (WebRTC SDP/ICE) with explicit consent.
--
-- NOT APPLIED by the accompanying code change. Applying this migration is a
-- Supabase change and needs the owner's explicit approval first, like
-- migrations 007-012. Until it is applied, remote-control requests fail
-- cleanly at session creation and settings mirroring is unaffected.
--
-- Model: the admin creates a REQUESTED session row, then sends a
-- `remote_control_request` command on the existing remote_commands channel.
-- The managed device user must approve on-device (status -> CONSENTED)
-- before any offer/answer/ICE rows are exchanged. Rows are ephemeral:
-- clients delete signals on disconnect and cleanup_remote_control() prunes
-- finished sessions. No screen content ever touches these tables; video and
-- touch travel peer-to-peer over WebRTC.

create table if not exists public.remote_control_sessions (
    id uuid primary key default gen_random_uuid(),
    device_id text not null references public.devices (device_id) on delete cascade,
    admin_uid uuid not null,
    status text not null default 'REQUESTED'
        check (status in ('REQUESTED', 'CONSENTED', 'ACTIVE', 'REJECTED', 'ENDED', 'EXPIRED')),
    duration_seconds integer not null default 600
        check (duration_seconds between 60 and 600),
    consent_expires_at timestamptz not null,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create table if not exists public.remote_control_signals (
    id bigint generated always as identity primary key,
    session_id uuid not null references public.remote_control_sessions (id) on delete cascade,
    sender_role text not null check (sender_role in ('ADMIN', 'MANAGED')),
    kind text not null check (kind in ('OFFER', 'ANSWER', 'ICE', 'END')),
    payload jsonb not null default '{}'::jsonb,
    created_at timestamptz not null default now()
);

create index if not exists remote_control_signals_session_idx
    on public.remote_control_signals (session_id, sender_role, id);

alter table public.remote_control_sessions enable row level security;
alter table public.remote_control_signals enable row level security;

-- Participant = the requesting admin, or the owner account of the managed
-- device. approved_admins is additionally required to create a session, so
-- root-admin approval alone never enables remote control (pairing approval
-- on the device is still required, and per-session consent after that).
create or replace function public.is_remote_control_participant(_session_id uuid)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
    select exists (
        select 1
        from public.remote_control_sessions s
        left join public.devices d on d.device_id = s.device_id
        where s.id = _session_id
          and (s.admin_uid = auth.uid() or d.owner_uid = auth.uid())
    );
$$;

drop policy if exists remote_control_sessions_insert on public.remote_control_sessions;
create policy remote_control_sessions_insert
    on public.remote_control_sessions for insert
    to authenticated
    with check (
        admin_uid = auth.uid()
        and consent_expires_at <= now() + interval '2 minutes'
        and exists (
            select 1 from public.approved_admins a
            where a.device_id = remote_control_sessions.device_id
              and a.admin_uid = auth.uid()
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

-- Ephemeral cleanup, callable by either participant; safe to run anytime.
create or replace function public.cleanup_remote_control()
returns void
language sql
security definer
set search_path = public
as $$
    delete from public.remote_control_sessions
    where (status in ('REJECTED', 'ENDED', 'EXPIRED')
           and updated_at < now() - interval '1 hour')
       or (status = 'REQUESTED' and consent_expires_at < now() - interval '1 hour');
$$;

revoke all on function public.is_remote_control_participant(uuid) from public;
grant execute on function public.is_remote_control_participant(uuid) to authenticated;
revoke all on function public.cleanup_remote_control() from public;
grant execute on function public.cleanup_remote_control() to authenticated;
