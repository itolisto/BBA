-- Tenant binding: the function every RLS policy compares against, and the application role's access to the schema.
-- Implements: ADR-0004 (shared schema, RLS, tenant set with SET LOCAL at the start of each transaction).
--
-- The roles are created outside migrations (db/bootstrap/010-roles.sh): a migration never holds a password.
-- This file only checks that the roles are safe: forced RLS does not bind a superuser or a BYPASSRLS role, so
-- tables created by one, or an application role that is one, would silently have no tenant isolation.

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'bba_app') THEN
    RAISE EXCEPTION 'role bba_app does not exist: run db/bootstrap first';
  END IF;
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'bba_app' AND (rolsuper OR rolbypassrls)) THEN
    RAISE EXCEPTION 'role bba_app must not be superuser or BYPASSRLS (ADR-0004)';
  END IF;
  IF current_user <> 'bba_owner' THEN
    RAISE EXCEPTION 'migrations run as bba_owner, not as % (ADR-0007)', current_user;
  END IF;
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'bba_owner' AND (rolsuper OR rolbypassrls)) THEN
    RAISE EXCEPTION 'role bba_owner must not be superuser or BYPASSRLS (ADR-0004)';
  END IF;
END
$$;

GRANT USAGE ON SCHEMA public TO bba_app;

-- The tenant of the current transaction, or NULL when none is bound.
--
-- NULL makes every policy comparison false, so a query outside a bound transaction sees no rows and writes none.
-- Both "never set" (NULL) and "set in an earlier transaction of this connection" (empty string) give NULL.
-- A value that is not a UUID raises an error: the query fails closed.
--
-- This function is in a versioned migration, not a repeatable one, because the policies of later migrations
-- depend on it. Change it only with a new versioned migration (CREATE OR REPLACE), never by editing this file.
CREATE FUNCTION app_current_tenant() RETURNS uuid
LANGUAGE sql
STABLE
PARALLEL SAFE
AS $$
  SELECT nullif(current_setting('app.tenant_id', true), '')::uuid
$$;

-- The bootstrap removes PUBLIC's default EXECUTE on the owner's functions, so each function grants explicitly.
-- Every policy calls this one as the querying role.
GRANT EXECUTE ON FUNCTION app_current_tenant() TO bba_app;

COMMENT ON FUNCTION app_current_tenant() IS
  'Tenant bound to the current transaction with SET LOCAL app.tenant_id, or NULL (ADR-0004).';
