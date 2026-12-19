-- 016 NFC NTAG 424 DNA tags. NOT APPLIED: owner approval required.
-- Tag AES keys are stored only as AES-GCM ciphertext (master key is an
-- Edge Function secret). No client policies/grants: service-role only.
create table if not exists public.nfc_tags (
  uid_hex text primary key check (uid_hex ~ '^[0-9A-F]{14}$'),
  owner_uid uuid not null,
  device_id text not null references public.devices(device_id) on delete cascade,
  label text not null default '',
  scopes text[] not null default array['admin_settings','kiosk_exit','app_lock'],
  key_ciphertext text not null,
  key_iv text not null,
  last_counter bigint not null default -1 check (last_counter >= -1),
  revoked_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists nfc_tags_device_idx on public.nfc_tags(device_id);
create table if not exists public.nfc_audit (
  id bigint generated always as identity primary key,
  uid_hex text, device_id text, scope text, granted boolean not null,
  created_at timestamptz not null default now()
);
create index if not exists nfc_audit_created_idx on public.nfc_audit(created_at desc);
alter table public.nfc_tags enable row level security;
alter table public.nfc_audit enable row level security;
revoke all on public.nfc_tags, public.nfc_audit from anon, authenticated;
-- Atomic anti-replay burn, callable only by service role via Edge Function.
create or replace function public.nfc_burn_counter(_uid text,_device text,_counter bigint)
returns boolean language plpgsql security definer set search_path='' as $$
declare n int;
begin
 update public.nfc_tags set last_counter=_counter,updated_at=now()
 where uid_hex=_uid and device_id=_device and revoked_at is null and last_counter<_counter;
 get diagnostics n=row_count; return n=1;
end $$;
revoke all on function public.nfc_burn_counter(text,text,bigint) from public,anon,authenticated;
