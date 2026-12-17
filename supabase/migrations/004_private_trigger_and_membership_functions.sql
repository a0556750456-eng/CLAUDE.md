-- Tighten access to SECURITY DEFINER helpers.
-- handle_new_user is invoked only by the auth.users trigger; clients must not call it as RPC.
-- is_conversation_member is used by authenticated conversation RLS policies.

revoke all on function public.handle_new_user() from public, anon, authenticated;
revoke all on function public.is_conversation_member(uuid) from public, anon;
grant execute on function public.is_conversation_member(uuid) to authenticated;
