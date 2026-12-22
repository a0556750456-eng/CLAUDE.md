-- Restrict client-facing policies to authenticated sessions and cache auth.uid per statement.
DROP POLICY IF EXISTS profiles_insert_own ON public.profiles;
CREATE POLICY profiles_insert_own ON public.profiles FOR INSERT TO authenticated
WITH CHECK ((SELECT auth.uid()) = id);

DROP POLICY IF EXISTS conversations_insert_auth ON public.conversations;
CREATE POLICY conversations_insert_auth ON public.conversations FOR INSERT TO authenticated
WITH CHECK ((SELECT auth.uid()) = created_by);

DROP POLICY IF EXISTS messages_insert_member ON public.messages;
CREATE POLICY messages_insert_member ON public.messages FOR INSERT TO authenticated
WITH CHECK ((SELECT auth.uid()) = sender_id AND public.is_conversation_member(conversation_id));

DROP POLICY IF EXISTS calls_insert_caller ON public.calls;
CREATE POLICY calls_insert_caller ON public.calls FOR INSERT TO authenticated
WITH CHECK ((SELECT auth.uid()) = caller_id);

DROP POLICY IF EXISTS calls_select_party ON public.calls;
CREATE POLICY calls_select_party ON public.calls FOR SELECT TO authenticated
USING ((SELECT auth.uid()) = caller_id OR (SELECT auth.uid()) = callee_id);

DROP POLICY IF EXISTS calls_update_party ON public.calls;
CREATE POLICY calls_update_party ON public.calls FOR UPDATE TO authenticated
USING ((SELECT auth.uid()) = caller_id OR (SELECT auth.uid()) = callee_id)
WITH CHECK ((SELECT auth.uid()) = caller_id OR (SELECT auth.uid()) = callee_id);

DROP POLICY IF EXISTS "participants read approved admins" ON public.approved_admins;
CREATE POLICY "participants read approved admins" ON public.approved_admins FOR SELECT TO authenticated
USING (public.is_device_owner(device_id) OR admin_uid = (SELECT auth.uid()));

DROP POLICY IF EXISTS "participants send chat" ON public.chat_messages;
CREATE POLICY "participants send chat" ON public.chat_messages FOR INSERT TO authenticated
WITH CHECK (
  sender_uid = (SELECT auth.uid())
  AND (
    (sender_role = 'MANAGED' AND public.is_device_owner(device_id))
    OR (sender_role = 'ADMIN' AND public.is_approved_admin(device_id))
  )
);

DROP POLICY IF EXISTS "approved admin creates commands" ON public.remote_commands;
CREATE POLICY "approved admin creates commands" ON public.remote_commands FOR INSERT TO authenticated
WITH CHECK (
  admin_uid = (SELECT auth.uid())
  AND public.is_approved_admin(device_id)
  AND status = 'PENDING'
);

REVOKE ALL ON TABLE public.error_reports FROM anon, authenticated;
REVOKE ALL ON FUNCTION public.guard_call_identity() FROM PUBLIC, anon, authenticated;
