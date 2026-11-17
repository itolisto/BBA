-- The tenant: one company per tenant (ADR-0004). Owning module: auth (proposed in UseCase-AUTH.md, "Open points").
-- Implements: ADR-0004; UC-AUTH-004 (the current user's tenant).
--
-- The application only reads its own tenant. Nothing inserts a tenant yet except db/seeds: tenant provisioning
-- is not designed, so the application role gets no INSERT, UPDATE or DELETE.
-- The id has no default: the policy needs the tenant bound before its row exists, so whoever creates a tenant
-- generates the id first (UUIDv7), binds it, then inserts.
-- created_by and updated_by have no foreign key: the user table does not exist yet, and a tenant is created
-- before its first user.

CREATE TABLE tenant (
  id          uuid        PRIMARY KEY,
  name        text        NOT NULL CHECK (length(btrim(name)) BETWEEN 1 AND 200),
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid,
  version     bigint      NOT NULL DEFAULT 1
);

ALTER TABLE tenant ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON tenant
  USING (id = app_current_tenant())
  WITH CHECK (id = app_current_tenant());

GRANT SELECT ON tenant TO bba_app;
