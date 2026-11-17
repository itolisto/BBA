-- Sign-in lock counted per network address. Owning module: auth.
-- Implements: BR-AUTH-003 as revised on 2026-11-16 (failures are counted per network address alone, whatever the
-- email; the fifth lock that address for 15 minutes); UC-AUTH-001 (step 5, E1, E2, E3, A1).
--
-- What changes: the key of auth_sign_in_throttle is now a SHA-256 of the network address alone (computed by the
-- application), where V20261113120300 describes a hash of the email and the address together. The table and
-- auth_throttle_locked_until / auth_throttle_register_failure stay as they are: they take any 32-byte key.
--
-- A successful sign-in no longer forgets the failures of its address. With one key for every email, a person
-- holding any valid account could otherwise reset the count between guesses at another person's password and
-- guess without limit. auth_throttle_clear therefore has no caller and is dropped; the count ages out by itself
-- (a failure older than the window starts again at 1, a lock that has ended starts again at 1).
--
-- Rows written under the old key can never match the new one, so they are removed.

DELETE FROM auth_sign_in_throttle;

DROP FUNCTION auth_throttle_clear(bytea, timestamptz);

COMMENT ON TABLE auth_sign_in_throttle IS
  'Platform-level, outside RLS (ADR-0004 amended 2026-11-12). One row per network address (a hash of it, BR-AUTH-003). No grant to bba_app: reached only through the auth_throttle_* functions.';
