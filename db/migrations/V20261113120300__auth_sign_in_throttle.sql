-- Failed sign-in counter and lock. Owning module: auth.
-- Implements: BR-AUTH-003 (5 consecutive failures for one email from one network address lock that email for
-- that address for 15 minutes, whether or not the email belongs to a person); UC-AUTH-001 (step 5, E1, E2, E3).
--
-- PLATFORM-LEVEL TABLE, OUTSIDE RLS, on purpose (ADR-0004, amended 2026-11-12): the attempt is counted before
-- any tenant is known, and for emails that belong to nobody. The key is a SHA-256 of the normalised email and
-- the network address, computed by the application: no email and no address is stored here.
-- The application role has no privilege on the table; it calls the three functions below.
--
-- The functions take the current time and the limits from the application: its clock decides every session
-- and lock time (one clock), and the limits are the rule's (BR-AUTH-003), kept in one place in the backend.
-- Expired rows are purged by a job (not written yet). `failures` is the rule's own running count, not a
-- stored counter in the sense of db/COUNTERS.md.

CREATE TABLE auth_sign_in_throttle (
  key_hash         bytea       PRIMARY KEY CHECK (length(key_hash) = 32),
  failures         integer     NOT NULL CHECK (failures >= 1),
  last_failure_at  timestamptz NOT NULL,
  locked_until     timestamptz
);

COMMENT ON TABLE auth_sign_in_throttle IS
  'Platform-level, outside RLS (ADR-0004 amended 2026-11-12). No grant to bba_app: reached only through the auth_throttle_* functions.';

-- When the key is locked: the end of the lock. Otherwise NULL.
CREATE FUNCTION auth_throttle_locked_until(p_key bytea, p_now timestamptz)
RETURNS timestamptz
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT t.locked_until
  FROM public.auth_sign_in_throttle t
  WHERE t.key_hash = p_key AND t.locked_until > p_now
$$;

-- Counts one failure, atomically, and says where the key stands afterwards.
--   - The count restarts at 1 when the last failure is older than p_window, or when a lock has ended.
--   - Reaching p_max_failures sets the lock to p_now + p_lock.
--   - A failure that arrives during a lock (two requests racing) is not counted and does not extend the lock;
--     the existing state is returned with counted = false, so only one caller records that the key was locked.
--   - The limits are checked: a NULL, a non-positive value or a window or lock over one day is refused.
CREATE FUNCTION auth_throttle_register_failure(
  p_key bytea,
  p_now timestamptz,
  p_max_failures integer,
  p_window interval,
  p_lock interval
)
RETURNS TABLE (failure_count integer, lock_end timestamptz, counted boolean)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF p_key IS NULL OR p_now IS NULL OR p_max_failures IS NULL OR p_window IS NULL OR p_lock IS NULL
     OR p_max_failures < 1
     OR p_window <= interval '0' OR p_window > interval '1 day'
     OR p_lock <= interval '0' OR p_lock > interval '1 day' THEN
    RAISE EXCEPTION 'auth_throttle_register_failure: a limit is missing or out of range';
  END IF;

  RETURN QUERY
  INSERT INTO public.auth_sign_in_throttle AS t (key_hash, failures, last_failure_at, locked_until)
  VALUES (p_key, 1, p_now, CASE WHEN p_max_failures = 1 THEN p_now + p_lock END)
  ON CONFLICT (key_hash) DO UPDATE
    SET failures = CASE
          WHEN t.locked_until IS NOT NULL OR t.last_failure_at < p_now - p_window THEN 1
          ELSE t.failures + 1
        END,
        last_failure_at = greatest(t.last_failure_at, p_now),
        locked_until = CASE
          WHEN (CASE
                  WHEN t.locked_until IS NOT NULL OR t.last_failure_at < p_now - p_window THEN 1
                  ELSE t.failures + 1
                END) >= p_max_failures
          THEN p_now + p_lock
        END
    WHERE t.locked_until IS NULL OR t.locked_until <= p_now
  RETURNING t.failures, t.locked_until, true;

  IF NOT FOUND THEN
    RETURN QUERY
    SELECT t.failures, t.locked_until, false
    FROM public.auth_sign_in_throttle t
    WHERE t.key_hash = p_key;
  END IF;
END
$$;

-- Forgets the failures of a key, after a successful sign-in from that address. It does not lift a lock that
-- is running: a locked key never reaches a password check (UC-AUTH-001, E3).
CREATE FUNCTION auth_throttle_clear(p_key bytea, p_now timestamptz)
RETURNS void
LANGUAGE sql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
  DELETE FROM public.auth_sign_in_throttle t
  WHERE t.key_hash = p_key AND (t.locked_until IS NULL OR t.locked_until <= p_now)
$$;

REVOKE ALL ON FUNCTION auth_throttle_locked_until(bytea, timestamptz) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_throttle_register_failure(bytea, timestamptz, integer, interval, interval) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_throttle_clear(bytea, timestamptz) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION auth_throttle_locked_until(bytea, timestamptz) TO bba_app;
GRANT EXECUTE ON FUNCTION auth_throttle_register_failure(bytea, timestamptz, integer, interval, interval) TO bba_app;
GRANT EXECUTE ON FUNCTION auth_throttle_clear(bytea, timestamptz) TO bba_app;
