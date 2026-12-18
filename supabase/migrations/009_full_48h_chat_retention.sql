-- Renumbered from 008_full_48h_chat_retention. Also carries the revoke that
-- was previously edited into the already-applied 005 migration.
-- Enforce complete 48-hour retention for every chat message.
-- Pinning is a display preference only and never extends message lifetime.

create or replace function public.prune_chat_messages(_device_id text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  if auth.uid() is null then
    raise exception 'Authentication required';
  end if;
  if not (
    public.is_device_owner(_device_id)
    or public.is_approved_admin(_device_id)
  ) then
    raise exception 'Device participant required';
  end if;

  delete from public.chat_messages
  where device_id = _device_id
    and created_at < now() - interval '48 hours';
end;
$$;

create or replace function public.prune_expired_chat_messages_on_insert()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  delete from public.chat_messages
  where device_id = new.device_id
    and created_at < now() - interval '48 hours';
  return new;
end;
$$;

do $$
begin
  if exists (select 1 from cron.job where jobname = 'manul-chat-retention-cleanup') then
    perform cron.alter_job(
      (select jobid from cron.job where jobname = 'manul-chat-retention-cleanup'),
      schedule := '*/15 * * * *',
      command := $job$
        delete from public.chat_messages
        where created_at < now() - interval '48 hours';
      $job$
    );
  else
    perform cron.schedule(
      'manul-chat-retention-cleanup',
      '*/15 * * * *',
      $job$
        delete from public.chat_messages
        where created_at < now() - interval '48 hours';
      $job$
    );
  end if;
end;
$$;

-- Remove any message whose 48-hour lifetime has already elapsed, including pinned rows.
delete from public.chat_messages
where created_at < now() - interval '48 hours';

-- Trigger-only cleanup function must not be callable as a public RPC.
revoke all on function public.prune_expired_chat_messages_on_insert() from public, anon, authenticated;
