-- Sign-in attempts are claimed before the password is checked. Owning module: auth.
-- Implements: BR-AUTH-003 (no more than 5 password checks per network address and 15 minutes, even when the
-- attempts are all in flight at the same moment); UC-AUTH-001 (step 5, E1, E2, E3, A1, step 9).
--
-- Why: the lock used to be read first, then the password checked, and the failure counted only afterwards. Any number of
-- attempts sent at once all read "not locked", and each got its password checked: a burst of N guesses for the price of
-- one, and a correct guess in it signed in after the address had been locked. Now one atomic function claims an
-- attempt (and says whether the address was already locked) before anything is checked, and a correct password
-- hands its attempt back, so a success still cannot reset the failures of anyone else (V20261116100000).
--
--   auth_throttle_reserve  replaces auth_throttle_register_failure and auth_throttle_locked_until. The count includes
--                          attempts still being checked. The fifth claim in a window sets the lock at once, so the sixth,
--                          even when it arrives a millisecond later, is refused before its password is looked at.
--   auth_throttle_release  gives back ONE attempt claimed earlier, when its password turned out right, or when the
--                          request failed for a reason that is not the caller's. It lifts a lock only if the count falls
--                          below the limit, so the net number of wrong attempts is what locks. Nothing can forget
--                          failures that stay counted.
--
-- A row may now rest at 0 failures after a release; it counts as no row at all (the next claim starts at 1).

ALTER TABLE auth_sign_in_throttle DROP CONSTRAINT auth_sign_in_throttle_failures_check;
ALTER TABLE auth_sign_in_throttle ADD CONSTRAINT auth_sign_in_throttle_failures_check CHECK (failures >= 0);

DROP FUNCTION auth_throttle_locked_until(bytea, timestamptz);
DROP FUNCTION auth_throttle_register_failure(bytea, timestamptz, integer, interval, interval);

-- Claims one attempt for the key, atomically, and says where the key stands afterwards.
--   - granted = false when a lock is running: nothing changes, and the lock's end is returned.
--   - Otherwise the count goes up by one (it restarts at 1 when the last claim is older than p_window, or when a lock
--     has ended), and reaching p_max_attempts sets the lock to p_now + p_lock. The attempt that reaches the limit is
--     still granted: it is checked, and answers "locked" when it fails.
--   - The limits are checked: a NULL, a non-positive value or a window or lock over one day is refused.
CREATE FUNCTION auth_throttle_reserve(
  p_key bytea,
  p_now timestamptz,
  p_max_attempts integer,
  p_window interval,
  p_lock interval
)
RETURNS TABLE (attempt_count integer, lock_end timestamptz, granted boolean)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF p_key IS NULL OR p_now IS NULL OR p_max_attempts IS NULL OR p_window IS NULL OR p_lock IS NULL
     OR p_max_attempts < 1
     OR p_window <= interval '0' OR p_window > interval '1 day'
     OR p_lock <= interval '0' OR p_lock > interval '1 day' THEN
    RAISE EXCEPTION 'auth_throttle_reserve: a limit is missing or out of range';
  END IF;

  RETURN QUERY
  INSERT INTO public.auth_sign_in_throttle AS t (key_hash, failures, last_failure_at, locked_until)
  VALUES (p_key, 1, p_now, CASE WHEN p_max_attempts = 1 THEN p_now + p_lock END)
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
                END) >= p_max_attempts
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

-- Gives back one claimed attempt. If that leaves fewer than p_max_attempts, a running lock is lifted too: the lock
-- was set by a count that included this attempt.
CREATE FUNCTION auth_throttle_release(p_key bytea, p_max_attempts integer)
RETURNS void
LANGUAGE sql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
  UPDATE public.auth_sign_in_throttle t
  SET failures = t.failures - 1,
      locked_until = CASE WHEN t.failures - 1 < p_max_attempts THEN NULL ELSE t.locked_until END
  WHERE t.key_hash = p_key AND t.failures >= 1 AND p_max_attempts >= 1
$$;

REVOKE ALL ON FUNCTION auth_throttle_reserve(bytea, timestamptz, integer, interval, interval) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_throttle_release(bytea, integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION auth_throttle_reserve(bytea, timestamptz, integer, interval, interval) TO bba_app;
GRANT EXECUTE ON FUNCTION auth_throttle_release(bytea, integer) TO bba_app;

COMMENT ON TABLE auth_sign_in_throttle IS
  'Platform-level, outside RLS (ADR-0004 amended 2026-11-12). One row per network address (a hash of it, BR-AUTH-003): attempts claimed and not given back, including those still being checked. No grant to bba_app: reached only through the auth_throttle_* functions.';
