-- Housekeeping of the sign-in tables (user decision 2026-11-18): sessions and their refresh tokens are deleted 90 days after
-- the session ended, sign-in lock rows 1 day after their last failure or lock. The retention itself is the application's
-- (one clock, one place): these functions take the cut-off time and a batch size. Owning module: auth.
--
-- The application role has no DELETE on these tables (sessions are revoked, tokens are used, nothing is removed by a
-- request), so the job reaches them only through the definer functions below, each of which deletes one batch.
-- Sessions are under forced RLS: the function deletes only in the tenant the caller has bound, and refuses to run with
-- none, and refuses a cut-off so recent that it would reach live rows. The job lists the tenants through
-- auth_housekeeping_tenants(), which reads the platform-level membership list (ids only; an exception to the one-key rule
-- for definer functions in db/CLAUDE.md, recorded there):
-- a tenant table cannot be listed under forced RLS, even by the owner (db/CLAUDE.md), and a tenant with no user has no
-- session and no idempotency key to purge.

-- Which tenants may hold sessions and idempotency keys: every tenant with at least one user. Ids only.
CREATE FUNCTION auth_housekeeping_tenants() RETURNS SETOF uuid
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT DISTINCT tenant_id FROM public.auth_membership ORDER BY tenant_id
$$;

-- Deletes up to p_limit sessions of the bound tenant that ended before p_before, with their refresh tokens.
-- A session ends when it is revoked or when its absolute limit passes, whichever comes first. Returns the number of
-- sessions deleted; the job calls it again while it returns p_limit.
CREATE FUNCTION auth_purge_sessions(p_before timestamptz, p_limit integer) RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_tenant uuid := public.app_current_tenant();
  v_ids uuid[];
BEGIN
  IF v_tenant IS NULL THEN
    RAISE EXCEPTION 'auth_purge_sessions: no tenant is bound';
  END IF;
  -- The cut-off is the application's, but never later than a day ago: a wrong or forged value cannot end live sessions.
  IF p_before IS NULL OR p_limit IS NULL OR p_limit < 1 OR p_limit > 10000 OR p_before > now() - interval '1 day' THEN
    RAISE EXCEPTION 'auth_purge_sessions: invalid arguments';
  END IF;
  SELECT array_agg(id) INTO v_ids FROM (
    SELECT id FROM public.auth_session
    WHERE tenant_id = v_tenant
      AND least(coalesce(revoked_at, absolute_expires_at), absolute_expires_at) < p_before
    ORDER BY absolute_expires_at, id
    LIMIT p_limit
  ) ended;
  IF v_ids IS NULL THEN
    RETURN 0;
  END IF;
  DELETE FROM public.auth_refresh_token WHERE tenant_id = v_tenant AND session_id = ANY (v_ids);
  DELETE FROM public.auth_session WHERE tenant_id = v_tenant AND id = ANY (v_ids);
  RETURN cardinality(v_ids);
END
$$;

-- Deletes up to p_limit sign-in lock rows whose last failure and lock are both before p_before. Platform-level table,
-- no tenant. Returns the number deleted.
CREATE FUNCTION auth_purge_throttle(p_before timestamptz, p_limit integer) RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_count integer;
BEGIN
  -- Never later than the lock window ago, so a lock still in force cannot be lifted by a wrong cut-off.
  IF p_before IS NULL OR p_limit IS NULL OR p_limit < 1 OR p_limit > 10000 OR p_before > now() - interval '1 hour' THEN
    RAISE EXCEPTION 'auth_purge_throttle: invalid arguments';
  END IF;
  DELETE FROM public.auth_sign_in_throttle
  WHERE key_hash IN (
    SELECT key_hash FROM public.auth_sign_in_throttle
    WHERE greatest(last_failure_at, coalesce(locked_until, last_failure_at)) < p_before
    ORDER BY last_failure_at
    LIMIT p_limit
  );
  GET DIAGNOSTICS v_count = ROW_COUNT;
  RETURN v_count;
END
$$;

REVOKE ALL ON FUNCTION auth_housekeeping_tenants() FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_purge_sessions(timestamptz, integer) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_purge_throttle(timestamptz, integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION auth_housekeeping_tenants() TO bba_app;
GRANT EXECUTE ON FUNCTION auth_purge_sessions(timestamptz, integer) TO bba_app;
GRANT EXECUTE ON FUNCTION auth_purge_throttle(timestamptz, integer) TO bba_app;

-- Serves the purge's search for ended sessions of one tenant (the query in auth_purge_sessions).
CREATE INDEX auth_session_purge_idx ON auth_session (tenant_id, absolute_expires_at);
-- Serves the purge of lock rows by age.
CREATE INDEX auth_sign_in_throttle_purge_idx ON auth_sign_in_throttle (last_failure_at);
