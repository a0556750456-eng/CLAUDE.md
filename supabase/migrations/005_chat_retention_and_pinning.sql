-- Keep only the latest 48 hours of ordinary chat messages.
-- One pinned message per device is retained until explicitly unpinned/replaced.

alter table public.chat_messages
  add column if not exists is_pinned boolean not null default false,
  add column if not exists pinned_at timestamptz,
  add column if not exists pinned_by uuid references auth.users(id) on delete set null;

create unique index if not exists chat_messages_one_pinned_per_device_idx
  on public.chat_messages(device_id)
  where is_pinned = true;

create index if not exists chat_messages_device_pinned_created_idx
  on public.chat_messages(device_id, is_pinned, created_at);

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
    and created_at < now() - interval '48 hours'
    and is_pinned = false;
end;
$$;

create or replace function public.set_chat_message_pinned(
  _device_id text,
  _message_id uuid,
  _pinned boolean
)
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

  if _pinned then
    if not exists (
      select 1 from public.chat_messages
      where id = _message_id and device_id = _device_id
    ) then
      raise exception 'Chat message not found';
    end if;

    update public.chat_messages
    set is_pinned = false, pinned_at = null, pinned_by = null
    where device_id = _device_id and is_pinned = true;

    update public.chat_messages
    set is_pinned = true, pinned_at = now(), pinned_by = auth.uid()
    where id = _message_id and device_id = _device_id;
  else
    update public.chat_messages
    set is_pinned = false, pinned_at = null, pinned_by = null
    where id = _message_id and device_id = _device_id;
  end if;
end;
$$;

revoke all on function public.prune_chat_messages(text) from public, anon;
revoke all on function public.set_chat_message_pinned(text, uuid, boolean) from public, anon;
grant execute on function public.prune_chat_messages(text) to authenticated;
grant execute on function public.set_chat_message_pinned(text, uuid, boolean) to authenticated;

create or replace function public.prune_expired_chat_messages_on_insert()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  delete from public.chat_messages
  where device_id = new.device_id
    and created_at < now() - interval '48 hours'
    and is_pinned = false;
  return new;
end;
$$;

drop trigger if exists chat_messages_prune_expired_before_insert on public.chat_messages;
create trigger chat_messages_prune_expired_before_insert
before insert on public.chat_messages
for each row execute function public.prune_expired_chat_messages_on_insert();

delete from public.chat_messages
where created_at < now() - interval '48 hours'
  and is_pinned = false;

-- Trigger-only cleanup function must not be callable as a public RPC.
revoke all on function public.prune_expired_chat_messages_on_insert() from public, anon, authenticated;
