-- The system accounts of a company: for each role a module posts by, the account it uses (ADR-0016, BR-COA-007). Owning
-- module: ledger. Implements: UC-COA-006 (list), UC-COA-007 (change); BR-COA-007 (at most one account per role, an active posting
-- account of the company).
--
-- One row per role a company has set; a role never set has no row (UC-COA-006 answers it with no account and version 0). The
-- unique (tenant_id, role) serves the list (eleven rows at most per tenant) and refuses a second row for a role. The account is a
-- composite foreign key, nullable (a role a company does not use), with its index for the foreign key. A trigger refuses a
-- grouping or an inactive account, for the owner too, and a trigger on account keeps an account a role names an active posting
-- account. Standard columns; the version goes up by one on every change.

CREATE TABLE system_account (
  id          uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  role        text        NOT NULL CONSTRAINT system_account_role_ck CHECK (role IN (
                            'CASH', 'BANK', 'RECEIVABLES', 'VAT_CREDIT', 'INVENTORY', 'SUPPLIERS', 'VAT_DEBIT', 'SALES',
                            'SALES_RETURNS', 'COST_OF_SALES', 'ISR_WITHHELD')),
  account_id  uuid,
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid,
  version     bigint      NOT NULL DEFAULT 1,
  CONSTRAINT system_account_tenant_role_uq UNIQUE (tenant_id, role),
  CONSTRAINT system_account_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id)
);

-- Foreign-key index (an account's change of status or a future delete looks up the roles that name it).
CREATE INDEX system_account_account_idx ON system_account (tenant_id, account_id) WHERE account_id IS NOT NULL;

-- BR-COA-007: the account named is an active posting account, read FOR SHARE so that a change of its status waits; the role and
-- the tenant never change; the version goes up by one.
CREATE FUNCTION system_account_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a record;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.role <> OLD.role THEN
      RAISE EXCEPTION 'system_account: id, tenant and role never change' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'system_account: version goes up by one' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.account_id IS NOT NULL THEN
    SELECT role, status INTO a FROM public.account WHERE tenant_id = NEW.tenant_id AND id = NEW.account_id FOR SHARE;
    IF a.role IS DISTINCT FROM 'POSTING' OR a.status IS DISTINCT FROM 'ACTIVE' THEN
      RAISE EXCEPTION 'system_account: a role names an active posting account (BR-COA-007)' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER system_account_guard_tg
  BEFORE INSERT OR UPDATE ON system_account
  FOR EACH ROW EXECUTE FUNCTION system_account_guard();

-- The other side of BR-COA-007: an account a role names keeps its posting role and stays active. No use case changes an account's
-- role or status yet; this keeps a future one, or a data fix, from leaving a role on an account it cannot post to.
CREATE FUNCTION account_system_role_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF (NEW.role <> 'POSTING' OR NEW.status <> 'ACTIVE')
     AND EXISTS (SELECT 1 FROM public.system_account WHERE tenant_id = NEW.tenant_id AND account_id = NEW.id) THEN
    RAISE EXCEPTION 'account %: a system role names it, so it stays an active posting account (BR-COA-007)', NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER account_system_role_guard_tg
  BEFORE UPDATE OF role, status ON account
  FOR EACH ROW EXECUTE FUNCTION account_system_role_guard();

ALTER TABLE system_account ENABLE ROW LEVEL SECURITY;
ALTER TABLE system_account FORCE ROW LEVEL SECURITY;
CREATE POLICY system_account_isolation ON system_account
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-COA-007 inserts a role's first row and then updates its account; nothing deletes a row.
GRANT SELECT ON system_account TO bba_app;
GRANT INSERT (id, tenant_id, role, account_id, created_at, created_by, updated_at, updated_by) ON system_account TO bba_app;
GRANT UPDATE (account_id, updated_at, updated_by, version) ON system_account TO bba_app;

-- Plans (db-reviewer, local demo data, as bba_app with the tenant bound, 2026-11-20): the list, at most eleven rows of one tenant,
-- reads system_account_tenant_role_uq, 0.15 ms; the role's row for a change is the same index; the foreign-key lookup
-- (tenant_id, account_id) uses system_account_account_idx. The guard's FOR SHARE on account needs bba_app to keep UPDATE on some
-- column of account (it has it, migration coa_account), or every write here fails with "permission denied".
