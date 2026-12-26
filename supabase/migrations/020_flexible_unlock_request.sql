-- Flexible unlock requests: the managed user writes any duration
-- (1 minute to 24 hours) instead of a fixed 15 minutes, and the
-- approving manager may approve it as written or change it.
-- The old two-argument decide_unlock_request stays for older app
-- versions; the app now calls the three-argument form.

alter table public.unlock_requests
  drop constraint if exists unlock_requests_duration_minutes_check;

alter table public.unlock_requests
  add constraint unlock_requests_duration_minutes_check
  check (duration_minutes between 1 and 1440);

create or replace function public.decide_unlock_request(
  _request_id uuid,
  _approve boolean,
  _duration_minutes integer default null
)
returns void language plpgsql security definer set search_path = ''
as $$
declare r public.unlock_requests%rowtype;
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  select * into r from public.unlock_requests where id = _request_id for update;
  if not found then raise exception 'Unlock request not found'; end if;
  if not public.is_approved_admin(r.device_id) then raise exception 'Approved administrator required'; end if;
  if r.status <> 'PENDING' or r.expires_at <= now() then raise exception 'Request is no longer valid'; end if;
  if _approve and (_duration_minutes is null or _duration_minutes not between 1 and 1440) then
    raise exception 'Invalid unlock duration';
  end if;
  update public.unlock_requests
  set status = case when _approve then 'APPROVED' else 'REJECTED' end,
      duration_minutes = case when _approve then _duration_minutes else duration_minutes end,
      decided_at = now(), decided_by = auth.uid()
  where id = _request_id;
end;
$$;

revoke all on function public.decide_unlock_request(uuid, boolean, integer) from public, anon;
grant execute on function public.decide_unlock_request(uuid, boolean, integer) to authenticated;
