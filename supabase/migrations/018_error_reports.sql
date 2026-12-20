-- 018_error_reports.sql — NOT APPLIED YET.
-- Dedupe/rate-limit ledger for automatic error reports.
-- Written only by the report-error Edge Function (service role);
-- RLS is enabled with no policies, so app clients cannot read/write it.

create table if not exists public.error_reports (
    fingerprint text primary key,
    issue_number integer,
    total_count integer not null default 0,
    day_count integer not null default 0,
    day date,
    last_seen timestamptz not null default now()
);

alter table public.error_reports enable row level security;
