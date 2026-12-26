-- Restrict global remote-control cleanup to trusted backend execution.
-- The function has no per-user authorization check and deletes sessions across devices.
REVOKE ALL ON FUNCTION public.cleanup_remote_control() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION public.cleanup_remote_control() FROM anon, authenticated;
GRANT EXECUTE ON FUNCTION public.cleanup_remote_control() TO service_role;
