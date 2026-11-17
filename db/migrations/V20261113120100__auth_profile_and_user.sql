-- Profiles, their permissions, the users of a company, and the platform-level list of who is a user where.
-- Owning module: auth.
-- Implements: BR-APR-005 (fine-grained permissions per profile), BR-APR-006 (no profile, no permissions),
-- BR-AUTH-005 (a person is a user of one or more companies); UC-AUTH-001 (step 8), UC-AUTH-004.
--
-- The application only reads these tables in the first slice: users and profiles come from db/seeds until
-- their use cases are written, so the application role gets SELECT and nothing else.
--
-- created_by / updated_by carry no foreign key on any table: they are a trace, not a relation, and the
-- audit log is the record of who did what (db/CLAUDE.md).

CREATE TABLE profile (
  id          uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  code        text        NOT NULL CHECK (code ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  name        text        NOT NULL CHECK (length(btrim(name)) BETWEEN 1 AND 120),
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid,
  version     bigint      NOT NULL DEFAULT 1,
  CONSTRAINT profile_tenant_code_uq UNIQUE (tenant_id, code),
  CONSTRAINT profile_tenant_id_uq UNIQUE (tenant_id, id)
);

ALTER TABLE profile ENABLE ROW LEVEL SECURITY;
ALTER TABLE profile FORCE ROW LEVEL SECURITY;

CREATE POLICY profile_isolation ON profile
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON profile TO bba_app;

-- One row per permission code a profile grants. The format check also keeps the wildcard out
-- (PERMISSIONS.md, "Not ported"). A code the backend does not declare is stored but never effective
-- (UC-AUTH-004, A2).
-- The primary key serves the permission read of every request (by profile, ordered by code) and covers the
-- foreign key.
CREATE TABLE profile_permission (
  tenant_id   uuid        NOT NULL,
  profile_id  uuid        NOT NULL,
  permission  text        NOT NULL CHECK (permission ~ '^[a-z_]+\.[a-z_]+$'),
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid,
  PRIMARY KEY (tenant_id, profile_id, permission),
  CONSTRAINT profile_permission_profile_fk
    FOREIGN KEY (tenant_id, profile_id) REFERENCES profile (tenant_id, id) ON DELETE CASCADE
);

ALTER TABLE profile_permission ENABLE ROW LEVEL SECURITY;
ALTER TABLE profile_permission FORCE ROW LEVEL SECURITY;

CREATE POLICY profile_permission_isolation ON profile_permission
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON profile_permission TO bba_app;

-- A person's user in one company. `email` is a copy for the company's own lists; the email that signs in is
-- auth_identity.email. permission_version is raised by a permission change so a cached session probe can be
-- dropped (ADR-0006); nothing caches the probe yet.
CREATE TABLE app_user (
  id                  uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  identity_id         uuid        NOT NULL REFERENCES auth_identity (id),
  name                text        NOT NULL CHECK (length(btrim(name)) BETWEEN 1 AND 200),
  email               text        NOT NULL CHECK (length(email) BETWEEN 3 AND 254),
  profile_id          uuid,
  active              boolean     NOT NULL DEFAULT true,
  permission_version  bigint      NOT NULL DEFAULT 1,
  created_at          timestamptz NOT NULL DEFAULT now(),
  created_by          uuid,
  updated_at          timestamptz NOT NULL DEFAULT now(),
  updated_by          uuid,
  version             bigint      NOT NULL DEFAULT 1,
  -- One user per person and company (BR-AUTH-005).
  CONSTRAINT app_user_tenant_identity_uq UNIQUE (tenant_id, identity_id),
  CONSTRAINT app_user_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT app_user_profile_fk FOREIGN KEY (tenant_id, profile_id) REFERENCES profile (tenant_id, id)
);

-- Foreign-key indexes (db/CLAUDE.md, "Indexes").
CREATE INDEX app_user_identity_idx ON app_user (identity_id);
CREATE INDEX app_user_profile_idx ON app_user (tenant_id, profile_id);

ALTER TABLE app_user ENABLE ROW LEVEL SECURITY;
ALTER TABLE app_user FORCE ROW LEVEL SECURITY;

CREATE POLICY app_user_isolation ON app_user
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON app_user TO bba_app;

-- PLATFORM-LEVEL TABLE, OUTSIDE RLS, on purpose (ADR-0004, amended 2026-11-12): which person is a user of
-- which company. Sign-in lists a person's companies before any tenant is bound, and under forced RLS not
-- even a definer function can read app_user across tenants, so this copy exists.
--
-- Nobody writes it directly: the triggers below keep it in step with app_user and tenant, and the application
-- role has no privilege on it. It is read only through auth_list_memberships().
CREATE TABLE auth_membership (
  identity_id  uuid    NOT NULL REFERENCES auth_identity (id),
  tenant_id    uuid    NOT NULL REFERENCES tenant (id),
  user_id      uuid    NOT NULL,
  tenant_name  text    NOT NULL,
  active       boolean NOT NULL,
  PRIMARY KEY (identity_id, tenant_id),
  -- Deleting a user removes the membership. A cascade runs as the table owner, so it needs no grant.
  CONSTRAINT auth_membership_user_fk
    FOREIGN KEY (tenant_id, user_id) REFERENCES app_user (tenant_id, id) ON DELETE CASCADE
);

-- Covers the foreign key and the tenant-name update below.
CREATE INDEX auth_membership_user_idx ON auth_membership (tenant_id, user_id);

COMMENT ON TABLE auth_membership IS
  'Platform-level copy, outside RLS (ADR-0004 amended 2026-11-12). Written only by triggers; read only through auth_list_memberships().';

-- Keeps auth_membership in step with app_user. SECURITY DEFINER because whoever writes a user (the owner
-- today, the application later) has no privilege on auth_membership.
-- The tenant row is read under RLS as the function owner: the writer has that tenant bound, or the write to
-- app_user itself would have been refused by its policy. A superuser is not held by that policy, so a manual
-- data fix must bind the tenant too, or this trigger refuses the write (db/CLAUDE.md).
-- FOR SHARE: a rename of the company that runs at the same moment waits for this transaction, so its own
-- trigger sees the new membership row. Without the lock the copied name could stay stale for good.
CREATE FUNCTION auth_membership_sync_user() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'UPDATE' AND (NEW.identity_id <> OLD.identity_id OR NEW.tenant_id <> OLD.tenant_id OR NEW.id <> OLD.id) THEN
    RAISE EXCEPTION 'app_user: id, tenant_id and identity_id never change';
  END IF;

  INSERT INTO public.auth_membership (identity_id, tenant_id, user_id, tenant_name, active)
  SELECT NEW.identity_id, NEW.tenant_id, NEW.id, t.name, NEW.active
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

CREATE TRIGGER app_user_membership_sync
  AFTER INSERT OR UPDATE OF id, tenant_id, identity_id, active ON app_user
  FOR EACH ROW EXECUTE FUNCTION auth_membership_sync_user();

-- Keeps the copied company name in step with tenant.name.
CREATE FUNCTION auth_membership_sync_tenant() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  UPDATE public.auth_membership SET tenant_name = NEW.name WHERE tenant_id = NEW.id;
  RETURN NULL;
END
$$;

CREATE TRIGGER tenant_membership_sync
  AFTER UPDATE OF name ON tenant
  FOR EACH ROW WHEN (NEW.name IS DISTINCT FROM OLD.name)
  EXECUTE FUNCTION auth_membership_sync_tenant();

-- The companies where one person is an active user, for the company chooser (UC-AUTH-001, step 8 and A1).
-- One person in, that person's rows out: the function cannot list people or companies. The order is the
-- chooser's: name, then id.
CREATE FUNCTION auth_list_memberships(p_identity_id uuid)
RETURNS TABLE (tenant_id uuid, tenant_name text, user_id uuid)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT m.tenant_id, m.tenant_name, m.user_id
  FROM public.auth_membership m
  WHERE m.identity_id = p_identity_id AND m.active
  ORDER BY m.tenant_name, m.tenant_id
$$;

REVOKE ALL ON FUNCTION auth_membership_sync_user() FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_membership_sync_tenant() FROM PUBLIC;
REVOKE ALL ON FUNCTION auth_list_memberships(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION auth_list_memberships(uuid) TO bba_app;
