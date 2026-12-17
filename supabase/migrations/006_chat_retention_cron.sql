-- Run chat retention cleanup even when no one opens the app.
create extension if not exists pg_cron with schema pg_catalog;

do $$
begin
  if exists (select 1 from pg_extension where extname = 'pg_cron') then
    if exists (select 1 from cron.job where jobname = 'manul-chat-retention-cleanup') then
      update cron.job
      set schedule = '*/15 * * * *',
          command = $job$delete from public.chat_messages
                    where created_at < now() - interval '48 hours'
                      and is_pinned = false;$job$
      where jobname = 'manul-chat-retention-cleanup';
    else
      perform cron.schedule(
        'manul-chat-retention-cleanup',
        '*/15 * * * *',
        $job$delete from public.chat_messages
              where created_at < now() - interval '48 hours'
                and is_pinned = false;$job$
      );
    end if;
  end if;
end;
$$;
