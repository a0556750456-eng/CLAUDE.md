-- 021: renew manager expiry on re-pairing; stale pairing requests expire.
-- Prepared on the test branch; apply to the live project only with explicit
-- approval. Re-approving a manager whose access expired previously kept the
-- old expires_at (001 on-conflict updated only admin_name), so the manager
-- stayed blocked immediately after re-pairing.
create or replace function public.approve_pairing_request(_request_id uuid, _approve boolean)
returns void language plpgsql security definer set search_path = ''
as $$
declare r public.pairing_requests%rowtype;
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  select * into r from public.pairing_requests where id = _request_id for update;
  if not found then raise exception 'Pairing request not found'; end if;
  if not public.is_device_owner(r.device_id) then raise exception 'Only device owner can decide'; end if;
  if r.status <> 'PENDING' then raise exception 'Request is no longer pending'; end if;
  if r.created_at < now() - interval '7 days' then
    update public.pairing_requests set status = 'REJECTED', updated_at = now() where id = _request_id;
    raise exception 'Pairing request expired; send a new request';
  end if;
  if _approve then
    insert into public.approved_admins(device_id, admin_uid, admin_name, expires_at)
    values (r.device_id, r.admin_uid, r.admin_name, now() + interval '30 days')
    on conflict (device_id, admin_uid) do update
      set admin_name = excluded.admin_name,
          expires_at = excluded.expires_at;
    update public.pairing_requests set status = 'APPROVED', updated_at = now() where id = _request_id;
  else
    update public.pairing_requests set status = 'REJECTED', updated_at = now() where id = _request_id;
  end if;
end;
$$;

revoke all on function public.approve_pairing_request(uuid, boolean) from public, anon;
grant execute on function public.approve_pairing_request(uuid, boolean) to authenticated;
