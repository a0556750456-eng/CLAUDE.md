-- Reconciliation-only SQL. Do not run through Supabase CLI until the
-- repository migration history has been rebuilt from the live schema.
-- See docs/SUPABASE_MIGRATION_RECONCILIATION_HE.md.
--
-- Stores only salted hashes of IP addresses and opaque fingerprints.

create table if not exists public.error_report_rate_limits (
  rate_key text not null,
  day date not null default current_date,
  request_count integer not null default 0 check (request_count >= 0),
  primary key (rate_key, day)
);

create index if not exists error_report_rate_limits_day_idx
  on public.error_report_rate_limits(day);

alter table public.error_report_rate_limits enable row level security;
revoke all on public.error_report_rate_limits from public, anon, authenticated;

create or replace function public.consume_error_report_rate_limit(
  _ip_hash text,
  _fingerprint text,
  _max_ip_per_day integer default 30,
  _max_fingerprint_per_day integer default 20
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_key text;
  v_ip_count integer;
  v_fingerprint_count integer;
begin
  if _ip_hash is null or _ip_hash !~ '^[0-9a-f]{64}$'
     or _fingerprint is null or _fingerprint !~ '^[0-9a-f]{16,64}$'
     or _max_ip_per_day < 1 or _max_ip_per_day > 1000
     or _max_fingerprint_per_day < 1 or _max_fingerprint_per_day > 1000 then
    return false;
  end if;

  -- Keep the private limiter table bounded; older daily counters are no longer needed.
  delete from public.error_report_rate_limits
   where day < current_date - 30;

  for v_key in
    select key_value
    from unnest(array['ip:' || _ip_hash, 'fp:' || _fingerprint]) as keys(key_value)
    order by key_value
  loop
    perform pg_advisory_xact_lock(hashtextextended(v_key, 0));
  end loop;

  select coalesce(request_count, 0)
    into v_ip_count
    from public.error_report_rate_limits
   where rate_key = 'ip:' || _ip_hash and day = current_date;

  select coalesce(request_count, 0)
    into v_fingerprint_count
    from public.error_report_rate_limits
   where rate_key = 'fp:' || _fingerprint and day = current_date;

  if coalesce(v_ip_count, 0) >= _max_ip_per_day
     or coalesce(v_fingerprint_count, 0) >= _max_fingerprint_per_day then
    return false;
  end if;

  insert into public.error_report_rate_limits(rate_key, day, request_count)
  values ('ip:' || _ip_hash, current_date, 1)
  on conflict (rate_key, day) do update
    set request_count = public.error_report_rate_limits.request_count + 1;

  insert into public.error_report_rate_limits(rate_key, day, request_count)
  values ('fp:' || _fingerprint, current_date, 1)
  on conflict (rate_key, day) do update
    set request_count = public.error_report_rate_limits.request_count + 1;

  return true;
end;
$$;

revoke all on function public.consume_error_report_rate_limit(text, text, integer, integer)
  from public, anon, authenticated;
grant execute on function public.consume_error_report_rate_limit(text, text, integer, integer)
  to service_role;
