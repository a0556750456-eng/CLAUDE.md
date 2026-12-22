-- Harden SECURITY DEFINER functions against search_path injection.
ALTER FUNCTION public.handle_new_user() SET search_path = '';
ALTER FUNCTION public.is_conversation_member(uuid) SET search_path = '';
