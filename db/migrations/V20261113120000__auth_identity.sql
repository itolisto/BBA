-- The person: one row per human, for the whole platform. Owning module: auth.
-- Implements: BR-AUTH-001 (sign-in email unique across the platform), BR-AUTH-005 (one person, several
-- companies); UC-AUTH-001 (steps 4 and 6). Exception recorded in ADR-0004 (amended 2026-11-12).
--
-- PLATFORM-LEVEL TABLE, OUTSIDE RLS, on purpose: sign-in has to find the person before any tenant is known.
-- It holds the password hash, so the application role has NO privilege on it. The application reaches it only
-- through auth_find_identity(), which returns the row of one email.
--
-- No created_by / updated_by: a person belongs to no tenant, and nothing in the first slice creates one
-- (db/seeds only). Password history (BR-AUTH-002) arrives with the change-password use case.

CREATE TABLE auth_identity (
  id             uuid        PRIMARY KEY DEFAULT uuidv7(),
  email          text        NOT NULL,
  password_hash  text        NOT NULL CHECK (password_hash <> ''),
  created_at     timestamptz NOT NULL DEFAULT now(),
  updated_at     timestamptz NOT NULL DEFAULT now(),
  version        bigint      NOT NULL DEFAULT 1,
  CONSTRAINT auth_identity_email_uq UNIQUE (email),
  -- Stored normalised (BR-AUTH-001): trimmed and lower-cased. The lookup normalises the same way.
  CONSTRAINT auth_identity_email_ck CHECK (email = lower(btrim(email)) AND length(email) BETWEEN 3 AND 254)
);

COMMENT ON TABLE auth_identity IS
  'Platform-level, outside RLS (ADR-0004 amended 2026-11-12). No grant to bba_app: read only through auth_find_identity().';

-- The person behind an email, with the password hash to verify. One email in, at most one row out: the
-- function cannot list or search identities. Serves UC-AUTH-001 step 6 through the unique index on email.
CREATE FUNCTION auth_find_identity(p_email text)
RETURNS TABLE (identity_id uuid, password_hash text)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
ROWS 1
AS $$
  SELECT i.id, i.password_hash
  FROM public.auth_identity i
  WHERE i.email = lower(btrim(p_email))
$$;

-- The bootstrap already removes PUBLIC's default EXECUTE; the REVOKE keeps that true on a cluster made without it.
REVOKE ALL ON FUNCTION auth_find_identity(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION auth_find_identity(text) TO bba_app;
