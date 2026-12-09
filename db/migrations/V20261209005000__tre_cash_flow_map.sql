-- The cash-flow rubros and the map from the chart's accounts to them. Owning module: treasury. Implements: UC-TRE-026..031 (slice
-- 18e); BR-TRE-017 (one chain, account, rubro, activity; a rubro on an ancestor is inherited; the cash, group 111 and everything
-- under it, is never mapped; a rubro once made inactive takes no new account).
--
-- Two tables, no stored amount: the cash-flow statement (UC-FIN-011) reads the journal and classifies by this map when it is
-- asked, so a change of the map restates every statement at once. The rubro's code never changes after it is created, its name is
-- once per company whatever the case. The map holds one row per account that has a rubro of its own (UC-TRE-030 sets it, UC-TRE-031
-- clears it); an account with no row inherits its nearest mapped ancestor's, which the application walks, never the database.
-- Standard columns; the version goes up by one on every change.

CREATE TABLE cash_flow_rubro (
  id          uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  code        text        NOT NULL CONSTRAINT cash_flow_rubro_code_ck CHECK (code ~ '^[A-Z][A-Z0-9_]{1,29}$'),
  name        text        NOT NULL CONSTRAINT cash_flow_rubro_name_ck
                            CHECK (btrim(name) = name AND char_length(name) BETWEEN 1 AND 80 AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  activity    text        NOT NULL CONSTRAINT cash_flow_rubro_activity_ck CHECK (activity IN ('OPERACION', 'INVERSION', 'FINANCIAMIENTO')),
  active      boolean     NOT NULL DEFAULT true,
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid,
  version     bigint      NOT NULL DEFAULT 1,
  -- The target of the map's composite foreign key, and the lookup of a code; there is no row of another tenant in either.
  CONSTRAINT cash_flow_rubro_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT cash_flow_rubro_code_uq UNIQUE (tenant_id, code)
);

-- BR-TRE-017: a name once per company, whatever the case.
CREATE UNIQUE INDEX cash_flow_rubro_name_uq ON cash_flow_rubro (tenant_id, lower(name));

-- The id, the tenant and the code never change; the version goes up by one.
CREATE FUNCTION cash_flow_rubro_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code THEN
    RAISE EXCEPTION 'cash_flow_rubro %: id, tenant and code never change', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'cash_flow_rubro %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER cash_flow_rubro_guard_tg
  BEFORE UPDATE ON cash_flow_rubro
  FOR EACH ROW EXECUTE FUNCTION cash_flow_rubro_guard();

ALTER TABLE cash_flow_rubro ENABLE ROW LEVEL SECURITY;
ALTER TABLE cash_flow_rubro FORCE ROW LEVEL SECURITY;
CREATE POLICY cash_flow_rubro_isolation ON cash_flow_rubro
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-TRE-028 inserts, UC-TRE-029 changes the name, the activity and the flag; nothing deletes a rubro (an inactive one stays,
-- the accounts mapped to it keep classifying under it).
GRANT SELECT ON cash_flow_rubro TO bba_app;
GRANT INSERT (id, tenant_id, code, name, activity, active, created_at, created_by, updated_at, updated_by) ON cash_flow_rubro TO bba_app;
GRANT UPDATE (name, activity, active, updated_at, updated_by, version) ON cash_flow_rubro TO bba_app;

CREATE TABLE account_cash_flow_rubro (
  id          uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  account_id  uuid        NOT NULL,
  rubro_id    uuid        NOT NULL,
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid,
  version     bigint      NOT NULL DEFAULT 1,
  -- One rubro of its own per account; also the lookup of an account's row for UC-TRE-030 and UC-TRE-031.
  CONSTRAINT account_cash_flow_rubro_account_uq UNIQUE (tenant_id, account_id),
  CONSTRAINT account_cash_flow_rubro_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT account_cash_flow_rubro_rubro_fk FOREIGN KEY (tenant_id, rubro_id) REFERENCES cash_flow_rubro (tenant_id, id)
);

-- The foreign key to the rubro, and the rubro's count of accounts (UC-TRE-026).
CREATE INDEX account_cash_flow_rubro_rubro_idx ON account_cash_flow_rubro (tenant_id, rubro_id);

-- BR-TRE-017: the cash, the account coded 111 and every account under it, takes no rubro, and a rubro made inactive takes no new
-- account: a row is checked when it is inserted and when its rubro changes, never otherwise, so an account keeps the inactive
-- rubro it already has. The cash test is the same prefix as `treasury.api.CashAccounts` (F-1 b). An account's code and parent never
-- change (the application role has no UPDATE on them), so no mapped account can move under 111 later; the account is still read
-- FOR SHARE, belt and braces, so that a concurrent change of it waits. The rubro is read FOR SHARE so that its deactivation waits
-- for the mapping (the application locks it the same way first). The id, the tenant and the account never change; the version
-- goes up by one.
CREATE FUNCTION account_cash_flow_rubro_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  account_code text;
  rubro_active boolean;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.account_id <> OLD.account_id THEN
      RAISE EXCEPTION 'account_cash_flow_rubro: id, tenant and account never change' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'account_cash_flow_rubro: version goes up by one' USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    SELECT code INTO account_code FROM public.account WHERE tenant_id = NEW.tenant_id AND id = NEW.account_id FOR SHARE;
    IF account_code LIKE '111%' THEN
      RAISE EXCEPTION 'account %: the cash takes no cash-flow rubro (BR-TRE-017)', account_code USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF TG_OP = 'INSERT' OR NEW.rubro_id <> OLD.rubro_id THEN
    SELECT active INTO rubro_active FROM public.cash_flow_rubro WHERE tenant_id = NEW.tenant_id AND id = NEW.rubro_id FOR SHARE;
    IF rubro_active IS DISTINCT FROM true THEN
      RAISE EXCEPTION 'account_cash_flow_rubro: an inactive rubro takes no new account (BR-TRE-017)' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER account_cash_flow_rubro_guard_tg
  BEFORE INSERT OR UPDATE ON account_cash_flow_rubro
  FOR EACH ROW EXECUTE FUNCTION account_cash_flow_rubro_guard();

ALTER TABLE account_cash_flow_rubro ENABLE ROW LEVEL SECURITY;
ALTER TABLE account_cash_flow_rubro FORCE ROW LEVEL SECURITY;
CREATE POLICY account_cash_flow_rubro_isolation ON account_cash_flow_rubro
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-TRE-030 inserts an account's row the first time and changes its rubro after; UC-TRE-031 deletes it.
GRANT SELECT, DELETE ON account_cash_flow_rubro TO bba_app;
GRANT INSERT (id, tenant_id, account_id, rubro_id, created_at, created_by, updated_at, updated_by) ON account_cash_flow_rubro TO bba_app;
GRANT UPDATE (rubro_id, updated_at, updated_by, version) ON account_cash_flow_rubro TO bba_app;

-- Plans: the list of rubros and the whole map are the tenant's own rows, tens of rows and under a few hundred, read by
-- cash_flow_rubro_code_uq and account_cash_flow_rubro_account_uq; a rubro's count of accounts and the foreign-key lookup read
-- account_cash_flow_rubro_rubro_idx. The cash-flow statement reads no row of these tables per entry: it takes the map once per
-- request (slice 18e stage 3 measures it). The guards' FOR SHARE on account and on cash_flow_rubro need bba_app to keep UPDATE on
-- some column of each (it has it: migration coa_account, and the grant above).
