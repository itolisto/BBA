-- The company's users written by the application, invitations and reset links, and the password history.
-- Owning module: auth.
-- Implements: BR-AUTH-001 (one person per email: an invitation reuses the person), BR-AUTH-002 (the last 5 passwords),
-- BR-AUTH-005, BR-AUTH-006 (a password is set only by its person, through a link or while signed in), BR-AUTH-007 (a link
-- works once and expires; a newer one replaces it; a deactivation or a password set ends it); UC-AUTH-005..013.
--
--   auth_identity.password_hash  nullable: a person invited who has not set a password yet. Sign-in verifies against a
--                                dummy hash then and refuses like any other wrong password (BR-AUTH-004).
--   app_user.invited_at          when the last invitation was sent; app_user.accepted_at when the person accepted (set
--                                once, guarded). A user that has not accepted is PENDING and cannot sign in: its row of
--                                auth_membership is inactive until then.
--   auth_password_history        PLATFORM-LEVEL, outside RLS, no grant: the person's PREVIOUS hashes, at most 4, so the
--                                current one and these are the "last 5" of BR-AUTH-002.
--   auth_link_token              PLATFORM-LEVEL, outside RLS, no grant: one row per link sent; only the SHA-256 of its
--                                token. Read and written only by the definer functions below, which take one key (a
--                                person, a token hash, a user) and return its rows (db/CLAUDE.md).
--
-- The password is changed only by functions that are given their proof: the link being used (auth_link_use) or the hash
-- the current password was just verified against (auth_change_password). There is no function that just sets a hash, and
-- the application cannot mark a user accepted either: auth_link_use does it, with the link.
--
-- Lock order, the same in every function and in the backend: the user, then the person, then the link. The person is
-- locked FOR NO KEY UPDATE, which does not wait for the KEY SHARE that inserting a user takes on it through its foreign key.
--
-- Redefined here (db/CLAUDE.md, "One current definition per function"): auth_membership_sync_user() of V20261113120100,
-- through CREATE OR REPLACE, so a membership is active only once its user has accepted. Reviewed by db-reviewer on
-- 2026-11-20 (a reset link that could not be used, two lock orders, history order, acceptance without proof, the email
-- index).

-- Lock order: the tables this migration alters, in the order every application path takes them (user, then session).
LOCK TABLE app_user, auth_session IN ACCESS EXCLUSIVE MODE;

-- ---------------------------------------------------------------------------------------------------------------
-- The person may have no password yet.
ALTER TABLE auth_identity ALTER COLUMN password_hash DROP NOT NULL;

-- ---------------------------------------------------------------------------------------------------------------
-- Pending users. Every user that exists today was made by db/seeds or by tests and has signed in already: accepted.
ALTER TABLE app_user ADD COLUMN invited_at timestamptz;
ALTER TABLE app_user ADD COLUMN accepted_at timestamptz;

-- The backfill reaches every tenant's rows (db/CLAUDE.md, "A migration cannot list the tenants"). The membership trigger
-- fires only on its own columns, and accepted_at is not one of them yet, so it does not run here.
ALTER TABLE app_user NO FORCE ROW LEVEL SECURITY;
UPDATE app_user SET accepted_at = created_at WHERE accepted_at IS NULL;
-- The company's copy of the email is the person's, normalised the same way (BR-AUTH-001).
ALTER TABLE app_user ADD CONSTRAINT app_user_email_norm_ck CHECK (email = lower(btrim(email)));
ALTER TABLE app_user FORCE ROW LEVEL SECURITY;

-- accepted_at moves one way: set once, never cleared or moved (db/CLAUDE.md, one-way columns).
CREATE FUNCTION app_user_accepted_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF OLD.accepted_at IS NOT NULL AND NEW.accepted_at IS DISTINCT FROM OLD.accepted_at THEN
    RAISE EXCEPTION 'app_user %: accepted_at is set once and never changes', OLD.id;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER app_user_accepted_guard_tg
  BEFORE UPDATE OF accepted_at ON app_user
  FOR EACH ROW EXECUTE FUNCTION app_user_accepted_guard();

-- A membership is active only for an active user who accepted (BR-AUTH-005; UC-AUTH-001 step 8 lists active ones only).
CREATE OR REPLACE FUNCTION auth_membership_sync_user() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'UPDATE' AND (NEW.identity_id <> OLD.identity_id OR NEW.tenant_id <> OLD.tenant_id OR NEW.id <> OLD.id) THEN
    RAISE EXCEPTION 'app_user: id, tenant_id and identity_id never change';
  END IF;

  INSERT INTO public.auth_membership (identity_id, tenant_id, user_id, tenant_name, active)
  SELECT NEW.identity_id, NEW.tenant_id, NEW.id, t.name, NEW.active AND NEW.accepted_at IS NOT NULL
  FROM public.tenant t
  WHERE t.id = NEW.tenant_id
  FOR SHARE
  ON CONFLICT (identity_id, tenant_id) DO UPDATE
    SET active = EXCLUDED.active;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'app_user %: tenant % is not bound, membership not written', NEW.id, NEW.tenant_id;
  END IF;
  RETURN NULL;
END
$$;

DROP TRIGGER app_user_membership_sync ON app_user;
CREATE TRIGGER app_user_membership_sync
  AFTER INSERT OR UPDATE OF id, tenant_id, identity_id, active, accepted_at ON app_user
  FOR EACH ROW EXECUTE FUNCTION auth_membership_sync_user();

-- One user per email in a company (the email is the person's, BR-AUTH-001). Serves UC-AUTH-005's sort by email and
-- UC-AUTH-007's check that the email is not a user of the company already.
CREATE UNIQUE INDEX app_user_tenant_email_uq ON app_user (tenant_id, email);
-- Serves UC-AUTH-005's default sort (name, case-insensitive, then id).
CREATE INDEX app_user_tenant_name_idx ON app_user (tenant_id, lower(name), id);

-- The application now writes users (UC-AUTH-007, UC-AUTH-008, UC-AUTH-009). The columns it never writes (identity_id
-- after insert, email, permission_version on insert, created_*) are left out, and so is accepted_at: only auth_link_use
-- sets it, together with the link that proves the acceptance (UC-AUTH-010).
GRANT INSERT (id, tenant_id, identity_id, name, email, profile_id, active, invited_at, created_at, created_by, updated_at, updated_by)
  ON app_user TO bba_app;
GRANT UPDATE (name, profile_id, active, invited_at, permission_version, updated_at, updated_by, version)
  ON app_user TO bba_app;

-- ---------------------------------------------------------------------------------------------------------------
-- Why a session ended: a deactivation (UC-AUTH-008), a reset (UC-AUTH-012), a change while signed in (UC-AUTH-013).
ALTER TABLE auth_session DROP CONSTRAINT auth_session_reason_ck;
ALTER TABLE auth_session ADD CONSTRAINT auth_session_reason_ck
  CHECK (revoked_reason IN ('SIGNED_OUT', 'REPLACED', 'REUSE_DETECTED', 'DEACTIVATED', 'PASSWORD_RESET', 'PASSWORD_CHANGED'));

-- ---------------------------------------------------------------------------------------------------------------
-- The person's previous passwords (BR-AUTH-002).
-- seq orders the pushes even when two share an instant (a frozen test clock, or two changes in one millisecond).
CREATE TABLE auth_password_history (
  seq            bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  identity_id    uuid        NOT NULL REFERENCES auth_identity (id),
  password_hash  text        NOT NULL CHECK (password_hash <> ''),
  replaced_at    timestamptz NOT NULL
);

-- Serves auth_password_hashes and the trim in auth_password_history_push; covers the foreign key.
CREATE INDEX auth_password_history_identity_idx ON auth_password_history (identity_id, seq DESC);

COMMENT ON TABLE auth_password_history IS
  'Platform-level, outside RLS. No grant to bba_app: written by auth_link_use() and auth_change_password(), read by auth_password_hashes().';

-- ---------------------------------------------------------------------------------------------------------------
-- The links sent by email (ADR-0014, BR-AUTH-007).
CREATE TABLE auth_link_token (
  token_hash   bytea       PRIMARY KEY CHECK (length(token_hash) = 32),
  kind         text        NOT NULL CHECK (kind IN ('INVITE', 'RESET')),
  identity_id  uuid        NOT NULL REFERENCES auth_identity (id),
  tenant_id    uuid        REFERENCES tenant (id),
  user_id      uuid,
  created_at   timestamptz NOT NULL,
  expires_at   timestamptz NOT NULL,
  used_at      timestamptz,
  -- Replaced by a newer link, withdrawn by a deactivation, or ended by a password set: never usable again.
  ended_at     timestamptz,
  -- An invitation is to one company's user; a reset belongs to the person alone.
  CONSTRAINT auth_link_token_scope_ck CHECK (
    (kind = 'INVITE' AND tenant_id IS NOT NULL AND user_id IS NOT NULL) OR
    (kind = 'RESET' AND tenant_id IS NULL AND user_id IS NULL)),
  CONSTRAINT auth_link_token_expiry_ck CHECK (expires_at > created_at AND expires_at <= created_at + interval '7 days'),
  CONSTRAINT auth_link_token_finished_ck CHECK (used_at IS NULL OR ended_at IS NULL),
  -- Deleting a user (tests and data fixes only) removes its invitations. A cascade runs as the table owner.
  CONSTRAINT auth_link_token_user_fk FOREIGN KEY (tenant_id, user_id) REFERENCES app_user (tenant_id, id) ON DELETE CASCADE
);

COMMENT ON TABLE auth_link_token IS
  'Platform-level, outside RLS (ADR-0014). No grant to bba_app: only the auth_link_* functions read and write it.';

-- Serves the per-person count of reset links (BR-AUTH-008) and replacing a person's live links.
CREATE INDEX auth_link_token_identity_idx ON auth_link_token (identity_id, kind, created_at);
-- Serves ending a user's invitation on deactivation, and covers the foreign key.
CREATE INDEX auth_link_token_user_idx ON auth_link_token (tenant_id, user_id) WHERE tenant_id IS NOT NULL;
-- Serves the nightly purge of old links.
CREATE INDEX auth_link_token_expiry_idx ON auth_link_token (expires_at, token_hash);

-- A finished link (used or ended) never changes, and no link changes anything but those two times.
CREATE FUNCTION auth_link_token_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF OLD.used_at IS NOT NULL OR OLD.ended_at IS NOT NULL THEN
    RAISE EXCEPTION 'auth_link_token: a finished link never changes';
  END IF;
  IF NEW.token_hash <> OLD.token_hash OR NEW.kind <> OLD.kind OR NEW.identity_id <> OLD.identity_id
     OR NEW.tenant_id IS DISTINCT FROM OLD.tenant_id OR NEW.user_id IS DISTINCT FROM OLD.user_id
     OR NEW.created_at <> OLD.created_at OR NEW.expires_at <> OLD.expires_at THEN
    RAISE EXCEPTION 'auth_link_token: only used_at and ended_at change';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER auth_link_token_guard_tg
  BEFORE UPDATE ON auth_link_token
  FOR EACH ROW EXECUTE FUNCTION auth_link_token_guard();

-- ---------------------------------------------------------------------------------------------------------------
-- The person with this email, created with no password when there is none (UC-AUTH-007 step 6, BR-AUTH-001). One email
-- in, that person out. It never touches a password.
CREATE FUNCTION auth_ensure_identity(p_email text)
RETURNS TABLE (identity_id uuid, has_password boolean)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  -- Only an invitation makes a person, and an invitation runs in its company's transaction.
  IF public.app_current_tenant() IS NULL THEN
    RAISE EXCEPTION 'auth_ensure_identity: a tenant must be bound';
  END IF;
  INSERT INTO public.auth_identity (email) VALUES (lower(btrim(p_email)))
  ON CONFLICT (email) DO NOTHING;
  RETURN QUERY
  SELECT i.id, i.password_hash IS NOT NULL
  FROM public.auth_identity i
  WHERE i.email = lower(btrim(p_email));
END
$$;

-- Whether one person has a password (UC-AUTH-009 picks the template with it).
CREATE FUNCTION auth_identity_has_password(p_identity_id uuid)
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT i.password_hash IS NOT NULL FROM public.auth_identity i WHERE i.id = p_identity_id
$$;

-- The person's current hash (is_current) and the previous ones, newest first, at most 5 in all (BR-AUTH-002). The new
-- password is checked against each; UC-AUTH-013 also verifies the typed current password against the current one.
CREATE FUNCTION auth_password_hashes(p_identity_id uuid)
RETURNS TABLE (password_hash text, is_current boolean)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT x.password_hash, x.is_current
  FROM (
    (SELECT i.password_hash, true AS is_current, NULL::bigint AS seq
     FROM public.auth_identity i WHERE i.id = p_identity_id AND i.password_hash IS NOT NULL)
    UNION ALL
    (SELECT h.password_hash, false, h.seq FROM public.auth_password_history h
     WHERE h.identity_id = p_identity_id
     ORDER BY h.seq DESC
     LIMIT 4)
  ) x
  ORDER BY x.is_current DESC, x.seq DESC
$$;

-- Moves the person's current hash, if any, into the history and keeps the 4 newest. Internal: called only by the two
-- functions below, which hold the person's row locked. No grant.
CREATE FUNCTION auth_password_history_push(p_identity_id uuid, p_old_hash text, p_now timestamptz)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF p_old_hash IS NULL THEN
    RETURN;
  END IF;
  INSERT INTO public.auth_password_history (identity_id, password_hash, replaced_at)
  VALUES (p_identity_id, p_old_hash, p_now);
  DELETE FROM public.auth_password_history h
  WHERE h.identity_id = p_identity_id
    AND h.seq NOT IN (
      SELECT k.seq FROM public.auth_password_history k
      WHERE k.identity_id = p_identity_id
      ORDER BY k.seq DESC
      LIMIT 4);
END
$$;

-- Ends the person's live reset links (BR-AUTH-007: a password set by any way ends them).
CREATE FUNCTION auth_link_end_resets(p_identity_id uuid, p_now timestamptz)
RETURNS void
LANGUAGE sql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
  UPDATE public.auth_link_token l
  SET ended_at = p_now
  WHERE l.identity_id = p_identity_id AND l.kind = 'RESET'
    AND l.used_at IS NULL AND l.ended_at IS NULL AND l.expires_at > p_now
$$;

-- Records a new link (BR-AUTH-007). An invitation is for a user of the bound company; it replaces the person's live
-- invitation of that company. A reset replaces the person's live reset links, and is refused (false, nothing written)
-- when p_max_per_hour links were already made for the person in the last hour (BR-AUTH-008). The person's row is locked,
-- so two requests at once cannot both pass the count.
CREATE FUNCTION auth_link_issue(
  p_token_hash bytea,
  p_kind text,
  p_identity_id uuid,
  p_tenant_id uuid,
  p_user_id uuid,
  p_now timestamptz,
  p_expires_at timestamptz,
  p_max_per_hour integer
)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_recent integer;
BEGIN
  IF p_kind = 'INVITE' AND (p_tenant_id IS NULL OR p_tenant_id IS DISTINCT FROM public.app_current_tenant()) THEN
    RAISE EXCEPTION 'auth_link_issue: an invitation is for a user of the bound tenant';
  END IF;
  IF p_now IS NULL OR p_expires_at IS NULL THEN
    RAISE EXCEPTION 'auth_link_issue: times are required';
  END IF;

  IF p_kind = 'INVITE' THEN
    -- Locked like auth_link_use does (the user, then the person), so a deactivation cannot slip in between.
    PERFORM 1 FROM public.app_user u
    WHERE u.tenant_id = public.app_current_tenant() AND u.id = p_user_id
      AND u.identity_id = p_identity_id AND u.active AND u.accepted_at IS NULL
    FOR NO KEY UPDATE;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'auth_link_issue: no pending user of the bound tenant for that person';
    END IF;
  END IF;

  PERFORM 1 FROM public.auth_identity i WHERE i.id = p_identity_id FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'auth_link_issue: no person %', p_identity_id;
  END IF;

  IF p_max_per_hour IS NOT NULL THEN
    SELECT count(*) INTO v_recent
    FROM public.auth_link_token l
    WHERE l.identity_id = p_identity_id AND l.kind = p_kind AND l.created_at > p_now - interval '1 hour';
    IF v_recent >= p_max_per_hour THEN
      RETURN false;
    END IF;
  END IF;

  UPDATE public.auth_link_token l
  SET ended_at = p_now
  WHERE l.identity_id = p_identity_id AND l.kind = p_kind
    AND l.tenant_id IS NOT DISTINCT FROM p_tenant_id
    AND l.used_at IS NULL AND l.ended_at IS NULL AND l.expires_at > p_now;

  INSERT INTO public.auth_link_token (token_hash, kind, identity_id, tenant_id, user_id, created_at, expires_at)
  VALUES (p_token_hash, p_kind, p_identity_id, p_tenant_id, p_user_id, p_now, p_expires_at);
  RETURN true;
END
$$;

-- The live link of one token, or nothing (BR-AUTH-007): not used, not ended, not expired. With the person's email,
-- whether the person has a password, and for an invitation the company (its name from auth_membership: no tenant is
-- bound yet when the acceptance page opens).
CREATE FUNCTION auth_link_find(p_token_hash bytea, p_kind text, p_now timestamptz)
RETURNS TABLE (identity_id uuid, email text, has_password boolean, tenant_id uuid, tenant_name text, user_id uuid)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
ROWS 1
AS $$
  SELECT l.identity_id, i.email, i.password_hash IS NOT NULL, l.tenant_id, m.tenant_name, l.user_id
  FROM public.auth_link_token l
  JOIN public.auth_identity i ON i.id = l.identity_id
  LEFT JOIN public.auth_membership m ON m.identity_id = l.identity_id AND m.tenant_id = l.tenant_id
  WHERE l.token_hash = p_token_hash AND l.kind = p_kind
    AND l.used_at IS NULL AND l.ended_at IS NULL AND l.expires_at > p_now
$$;

-- Uses one live link, once (BR-AUTH-007), and does what it was sent for (BR-AUTH-006). Answers:
--   INVALID            no live link of that kind for that token, or (an invitation) its user is no longer an active user
--                      who has not accepted: nothing changed.
--   PASSWORD_EXISTS    an invitation with a new password for a person who has one by now: nothing changed, the link stays.
--   PASSWORD_REQUIRED  an invitation without a password for a person who still has none: nothing changed.
--   USED               the link is used; a new hash, when given, is set (the old one goes to the history) and the person's
--                      other live reset links end; an invitation's user is accepted.
-- An invitation is used only with its company bound; a reset always carries a new hash. Locks: the user, then the person,
-- then the link (the order of every function here); the link is peeked first without a lock and checked again once locked.
CREATE FUNCTION auth_link_use(p_token_hash bytea, p_kind text, p_now timestamptz, p_new_hash text)
RETURNS text
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_peek public.auth_link_token%ROWTYPE;
  v_old_hash text;
  v_user_active boolean;
  v_user_accepted timestamptz;
  v_user_identity uuid;
BEGIN
  IF p_now IS NULL OR p_kind NOT IN ('INVITE', 'RESET') OR (p_kind = 'RESET' AND p_new_hash IS NULL) OR p_new_hash = '' THEN
    RAISE EXCEPTION 'auth_link_use: invalid arguments';
  END IF;

  SELECT * INTO v_peek
  FROM public.auth_link_token l
  WHERE l.token_hash = p_token_hash AND l.kind = p_kind
    AND l.used_at IS NULL AND l.ended_at IS NULL AND l.expires_at > p_now;
  IF NOT FOUND THEN
    RETURN 'INVALID';
  END IF;

  IF p_kind = 'INVITE' THEN
    IF v_peek.tenant_id IS DISTINCT FROM public.app_current_tenant() THEN
      RAISE EXCEPTION 'auth_link_use: an invitation is used with its tenant bound';
    END IF;
    SELECT u.active, u.accepted_at, u.identity_id INTO v_user_active, v_user_accepted, v_user_identity
    FROM public.app_user u
    WHERE u.tenant_id = v_peek.tenant_id AND u.id = v_peek.user_id
    FOR NO KEY UPDATE;
  END IF;

  SELECT i.password_hash INTO v_old_hash FROM public.auth_identity i WHERE i.id = v_peek.identity_id FOR NO KEY UPDATE;

  PERFORM 1 FROM public.auth_link_token l
  WHERE l.token_hash = p_token_hash AND l.used_at IS NULL AND l.ended_at IS NULL AND l.expires_at > p_now
  FOR UPDATE;
  IF NOT FOUND THEN
    RETURN 'INVALID';
  END IF;

  IF p_kind = 'INVITE' THEN
    IF v_user_active IS NOT TRUE OR v_user_accepted IS NOT NULL OR v_user_identity IS DISTINCT FROM v_peek.identity_id THEN
      RETURN 'INVALID';
    END IF;
    IF p_new_hash IS NOT NULL AND v_old_hash IS NOT NULL THEN
      RETURN 'PASSWORD_EXISTS';
    END IF;
    IF p_new_hash IS NULL AND v_old_hash IS NULL THEN
      RETURN 'PASSWORD_REQUIRED';
    END IF;
  END IF;

  -- Used first: ending the person's reset links below must not touch this one.
  UPDATE public.auth_link_token SET used_at = p_now WHERE token_hash = p_token_hash;

  IF p_new_hash IS NOT NULL THEN
    UPDATE public.auth_identity
    SET password_hash = p_new_hash, updated_at = p_now, version = version + 1
    WHERE id = v_peek.identity_id;
    PERFORM public.auth_password_history_push(v_peek.identity_id, v_old_hash, p_now);
    PERFORM public.auth_link_end_resets(v_peek.identity_id, p_now);
  END IF;

  IF p_kind = 'INVITE' THEN
    UPDATE public.app_user
    SET accepted_at = p_now, updated_at = p_now, updated_by = id, version = version + 1
    WHERE tenant_id = v_peek.tenant_id AND id = v_peek.user_id;
  END IF;
  RETURN 'USED';
END
$$;

-- Changes the password of a person whose current password was just verified (UC-AUTH-013): only if the current hash is
-- still the one verified (a reset in between wins, and this answers false). The old hash goes to the history and the
-- person's live reset links end.
CREATE FUNCTION auth_change_password(p_identity_id uuid, p_verified_hash text, p_new_hash text, p_now timestamptz)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF p_verified_hash IS NULL OR p_new_hash IS NULL OR p_new_hash = '' OR p_now IS NULL THEN
    RAISE EXCEPTION 'auth_change_password: invalid arguments';
  END IF;
  PERFORM 1 FROM public.auth_identity i WHERE i.id = p_identity_id AND i.password_hash = p_verified_hash FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RETURN false;
  END IF;
  UPDATE public.auth_identity
  SET password_hash = p_new_hash, updated_at = p_now, version = version + 1
  WHERE id = p_identity_id;
  PERFORM public.auth_password_history_push(p_identity_id, p_verified_hash, p_now);
  PERFORM public.auth_link_end_resets(p_identity_id, p_now);
  RETURN true;
END
$$;

-- Ends a user's live invitation of the bound company (UC-AUTH-008: a deactivation withdraws it). Returns how many ended.
CREATE FUNCTION auth_link_end_invitations(p_tenant_id uuid, p_user_id uuid, p_now timestamptz)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_count integer;
BEGIN
  IF p_tenant_id IS DISTINCT FROM public.app_current_tenant() THEN
    RAISE EXCEPTION 'auth_link_end_invitations: the tenant is not the bound tenant';
  END IF;
  UPDATE public.auth_link_token l
  SET ended_at = p_now
  WHERE l.tenant_id = p_tenant_id AND l.user_id = p_user_id AND l.kind = 'INVITE'
    AND l.used_at IS NULL AND l.ended_at IS NULL AND l.expires_at > p_now;
  GET DIAGNOSTICS v_count = ROW_COUNT;
  RETURN v_count;
END
$$;

-- Every company where one person has a user, active or not, with that user (UC-AUTH-012 and UC-AUTH-013 end the person's
-- sessions in each and write the event in each). One person in, that person's rows out.
CREATE FUNCTION auth_person_users(p_identity_id uuid)
RETURNS TABLE (tenant_id uuid, user_id uuid, active boolean)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT m.tenant_id, m.user_id, m.active
  FROM public.auth_membership m
  WHERE m.identity_id = p_identity_id
  ORDER BY m.tenant_id
$$;

-- Nightly housekeeping: deletes up to p_limit links that expired before p_before. A cut-off less than a day ago is refused.
CREATE FUNCTION auth_purge_links(p_before timestamptz, p_limit integer)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_count integer;
BEGIN
  IF p_before IS NULL OR p_limit IS NULL OR p_limit < 1 OR p_limit > 10000 OR p_before > now() - interval '1 day' THEN
    RAISE EXCEPTION 'auth_purge_links: invalid arguments';
  END IF;
  DELETE FROM public.auth_link_token
  WHERE token_hash IN (
    SELECT l.token_hash FROM public.auth_link_token l
    WHERE l.expires_at < p_before
    ORDER BY l.expires_at, l.token_hash
    LIMIT p_limit
  );
  GET DIAGNOSTICS v_count = ROW_COUNT;
  RETURN v_count;
END
$$;

REVOKE ALL ON FUNCTION app_user_accepted_guard() FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_link_token_guard() FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_ensure_identity(text) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_identity_has_password(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_password_hashes(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_password_history_push(uuid, text, timestamptz) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_link_end_resets(uuid, timestamptz) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_link_issue(bytea, text, uuid, uuid, uuid, timestamptz, timestamptz, integer) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_link_find(bytea, text, timestamptz) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_link_use(bytea, text, timestamptz, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_change_password(uuid, text, text, timestamptz) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_link_end_invitations(uuid, uuid, timestamptz) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_person_users(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_purge_links(timestamptz, integer) FROM PUBLIC;

GRANT EXECUTE ON FUNCTION auth_ensure_identity(text) TO bba_app;
GRANT EXECUTE ON FUNCTION auth_identity_has_password(uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION auth_password_hashes(uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION auth_link_issue(bytea, text, uuid, uuid, uuid, timestamptz, timestamptz, integer) TO bba_app;
GRANT EXECUTE ON FUNCTION auth_link_find(bytea, text, timestamptz) TO bba_app;
GRANT EXECUTE ON FUNCTION auth_link_use(bytea, text, timestamptz, text) TO bba_app;
GRANT EXECUTE ON FUNCTION auth_change_password(uuid, text, text, timestamptz) TO bba_app;
GRANT EXECUTE ON FUNCTION auth_link_end_invitations(uuid, uuid, timestamptz) TO bba_app;
GRANT EXECUTE ON FUNCTION auth_person_users(uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION auth_purge_links(timestamptz, integer) TO bba_app;
