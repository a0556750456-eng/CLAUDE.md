-- Disable the retired WebRTC screen-sharing / remote-touch route.
-- Keep its tables and historical rows for rollback/audit; do not delete data.
-- New command batches already reject remote_control_request. This migration
-- also blocks legacy direct inserts and removes authenticated access to the
-- old signaling tables/functions so older app builds cannot start sessions.

do $$
begin
  if exists (
    select 1 from public.remote_commands
    where command_type = 'remote_control_request'
  ) then
    raise exception 'Remote screen-control commands still exist; review them before disabling the route.';
  end if;

  if not exists (
    select 1 from pg_constraint
    where conrelid = 'public.remote_commands'::regclass
      and conname = 'remote_commands_no_remote_screen_control'
  ) then
    alter table public.remote_commands
      add constraint remote_commands_no_remote_screen_control
      check (command_type <> 'remote_control_request') not valid;
  end if;
end
$$;

alter table public.remote_commands
  validate constraint remote_commands_no_remote_screen_control;

drop policy if exists remote_control_sessions_insert on public.remote_control_sessions;
drop policy if exists remote_control_sessions_select on public.remote_control_sessions;
drop policy if exists remote_control_sessions_update on public.remote_control_sessions;
drop policy if exists remote_control_signals_insert on public.remote_control_signals;
drop policy if exists remote_control_signals_select on public.remote_control_signals;
drop policy if exists remote_control_signals_delete on public.remote_control_signals;

revoke all on table public.remote_control_sessions, public.remote_control_signals
  from public, anon, authenticated;
grant all on table public.remote_control_sessions, public.remote_control_signals
  to service_role;

revoke all on function public.is_remote_control_participant(uuid)
  from public, anon, authenticated;
grant execute on function public.is_remote_control_participant(uuid)
  to service_role;

revoke all on function public.cleanup_remote_control()
  from public, anon, authenticated;
grant execute on function public.cleanup_remote_control()
  to service_role;

notify pgrst, 'reload schema';
