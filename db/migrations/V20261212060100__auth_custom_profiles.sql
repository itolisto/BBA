-- A company's own profiles: a copy of a seeded or custom profile that its administrator edits (slice 23b, G-52, c-137 b).
-- Owning module: auth. Implements: UC-AUTH-016..019, UC-AUTH-007 and UC-AUTH-008 as revised; BR-AUTH-012, BR-AUTH-013, BR-AUTH-009,
-- BR-APR-005 as revised by the user's decision c-137 b.
--
-- What the database keeps whatever the application does:
--   * a SEEDED profile and its permissions never change, and no profile is ever deleted (the application role has no DELETE);
--   * a profile's tenant, code, origin and base never change, its version goes up by one;
--   * the application only inserts CUSTOM profiles, each with the profile it was copied from, and a code of 3 to 30 characters;
--   * a profile is deactivated only while no active user holds it, and an active user is never put on, or reactivated onto, an inactive one.
-- The owner role (migrations, the seeds, the tests' fixtures) may still write a SEEDED profile and its permissions: that is how the
-- seeds load them, and it is the one thing `current_user = 'bba_owner'` lifts. Every other clause holds for every role.
-- No `permission_code` reference table (decision recorded in UC-AUTH-016): the catalogue of declared codes is the backend's
-- `PermissionRegistry`, checked by the service inside the transaction; a table refreshed by migration would refuse, in the database,
-- a code another lane declared the same day.

ALTER TABLE profile
  ADD COLUMN origin      text    NOT NULL DEFAULT 'SEEDED',
  ADD COLUMN based_on_id uuid,
  ADD COLUMN active      boolean NOT NULL DEFAULT true;

ALTER TABLE profile
  ADD CONSTRAINT profile_origin_ck CHECK (origin IN ('SEEDED', 'CUSTOM')),
  -- A custom profile is a copy, so it has the profile it was copied from; a seeded one has none.
  ADD CONSTRAINT profile_based_on_ck CHECK ((origin = 'CUSTOM') = (based_on_id IS NOT NULL)),
  ADD CONSTRAINT profile_custom_code_ck CHECK (origin <> 'CUSTOM' OR code ~ '^[A-Z][A-Z0-9_]{2,29}$'),
  ADD CONSTRAINT profile_based_on_fk FOREIGN KEY (tenant_id, based_on_id) REFERENCES profile (tenant_id, id);

-- The foreign key's index (db/CLAUDE.md): the profiles copied from one.
CREATE INDEX profile_based_on_idx ON profile (tenant_id, based_on_id) WHERE based_on_id IS NOT NULL;

-- The application writes custom profiles: it inserts them, and changes only their name and whether they are active.
GRANT INSERT (id, tenant_id, code, name, origin, based_on_id, active, created_at, created_by, updated_at, updated_by) ON profile TO bba_app;
GRANT UPDATE (name, active, updated_at, updated_by, version) ON profile TO bba_app;
GRANT INSERT, DELETE ON profile_permission TO bba_app;

-- ---------------------------------------------------------------------------------------------------------------------------
-- profile_guard. Every role: id, tenant, code, origin and base never change; the version goes up by one; a profile with an active
-- user is not deactivated. Application role: it inserts CUSTOM profiles only, and never writes a SEEDED one.
CREATE FUNCTION profile_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF current_user <> 'bba_owner' AND NEW.origin <> 'CUSTOM' THEN
      RAISE EXCEPTION 'profile %: the application only inserts custom profiles (BR-AUTH-012)', NEW.code USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF current_user <> 'bba_owner' AND OLD.origin = 'SEEDED' THEN
    RAISE EXCEPTION 'profile %: a seeded profile never changes (BR-AUTH-012)', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code OR NEW.origin <> OLD.origin
     OR NEW.based_on_id IS DISTINCT FROM OLD.based_on_id THEN
    RAISE EXCEPTION 'profile %: id, tenant, code, origin and base never change (BR-AUTH-012)', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'profile %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.active AND NOT NEW.active AND EXISTS (
       SELECT 1 FROM public.app_user u WHERE u.tenant_id = OLD.tenant_id AND u.profile_id = OLD.id AND u.active) THEN
    RAISE EXCEPTION 'profile %: a profile with an active user is not deactivated (BR-AUTH-012)', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER profile_guard_tg BEFORE INSERT OR UPDATE ON profile FOR EACH ROW EXECUTE FUNCTION profile_guard();
CREATE TRIGGER profile_no_delete_tg BEFORE DELETE ON profile FOR EACH ROW EXECUTE FUNCTION refuse_delete();

-- ---------------------------------------------------------------------------------------------------------------------------
-- profile_permission_guard. The application writes the codes of a CUSTOM profile only: a seeded profile's never change (BR-AUTH-012).
-- A permission row is inserted or deleted, never updated.
CREATE FUNCTION profile_permission_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  o text;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'profile_permission: a permission row is inserted or deleted, never updated' USING ERRCODE = 'check_violation';
  END IF;
  IF current_user <> 'bba_owner' THEN
    SELECT p.origin INTO o FROM public.profile p
      WHERE p.tenant_id = COALESCE(NEW.tenant_id, OLD.tenant_id) AND p.id = COALESCE(NEW.profile_id, OLD.profile_id);
    IF o IS DISTINCT FROM 'CUSTOM' THEN
      RAISE EXCEPTION 'profile_permission: the permissions of a seeded profile never change (BR-AUTH-012)' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN COALESCE(NEW, OLD);
END
$$;

CREATE TRIGGER profile_permission_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON profile_permission
  FOR EACH ROW EXECUTE FUNCTION profile_permission_guard();

-- ---------------------------------------------------------------------------------------------------------------------------
-- app_user_profile_active_guard. An active user is never put on an inactive profile, whether it is assigned (UC-AUTH-007,
-- UC-AUTH-008) or the user is reactivated. The profile is read FOR SHARE, so a deactivation (which updates the profile row) and an
-- assignment that both passed their checks cannot both commit.
CREATE FUNCTION app_user_profile_active_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a boolean;
BEGIN
  SELECT p.active INTO a FROM public.profile p WHERE p.tenant_id = NEW.tenant_id AND p.id = NEW.profile_id FOR SHARE;
  IF a IS NOT TRUE THEN
    RAISE EXCEPTION 'app_user %: an active user is never on an inactive profile (BR-AUTH-012)', NEW.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER app_user_profile_active_guard_tg BEFORE INSERT OR UPDATE OF profile_id, active ON app_user
  FOR EACH ROW WHEN (NEW.active AND NEW.profile_id IS NOT NULL) EXECUTE FUNCTION app_user_profile_active_guard();
