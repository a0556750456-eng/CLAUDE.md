-- Only the conversation creator may add participants.
DROP POLICY IF EXISTS participants_insert_auth ON public.conversation_participants;
CREATE POLICY participants_insert_auth
ON public.conversation_participants
FOR INSERT
TO authenticated
WITH CHECK (public.is_conversation_creator(conversation_id));

-- Prevent profile ownership from being changed by an UPDATE.
DROP POLICY IF EXISTS profiles_update_own ON public.profiles;
CREATE POLICY profiles_update_own
ON public.profiles
FOR UPDATE
TO authenticated
USING (auth.uid() = id)
WITH CHECK (auth.uid() = id);

-- Call participants may update call status, but cannot rewrite call identity or metadata.
CREATE OR REPLACE FUNCTION public.guard_call_identity()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
  IF NEW.id IS DISTINCT FROM OLD.id
     OR NEW.conversation_id IS DISTINCT FROM OLD.conversation_id
     OR NEW.caller_id IS DISTINCT FROM OLD.caller_id
     OR NEW.callee_id IS DISTINCT FROM OLD.callee_id
     OR NEW.call_type IS DISTINCT FROM OLD.call_type
     OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
    RAISE EXCEPTION 'Call identity fields are immutable';
  END IF;
  RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS guard_call_identity_before_update ON public.calls;
CREATE TRIGGER guard_call_identity_before_update
BEFORE UPDATE ON public.calls
FOR EACH ROW
EXECUTE FUNCTION public.guard_call_identity();