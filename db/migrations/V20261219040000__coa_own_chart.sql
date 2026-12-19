-- A company's own chart: per-account classification overrides and the company's chart scheme. Owning module: ledger (ledger.coa).
-- Implements: BR-COA-001 (the scheme), BR-COA-005 (the family an account names for itself), BR-COA-006 (an `OWN` company's
-- sub-accounts), BR-FIN-004 and BR-REP-020 (the income-statement section an account names for itself). Decisions: V338:Q8 (the
-- association has its own chart), V338:Q14 (per-account `chart_family` and `result_section`, ASTRA's statements proved byte for byte
-- by `AstraStatementsGoldenTest`), ADR-0030. Ledger core, one track at a time.
--
-- 1. `account.chart_family` and `account.result_section`: both nullable, both written only by the seed and the owner (the application's
--    INSERT and UPDATE grants do not name them); the trigger of 4 copies a sub-account's from its parent. No account of the V41
--    catalogue has either, so every V41 company reads exactly what it read before.
-- 2. `account.family` is `COALESCE(chart_family, <the first digit's family>)`: the generated expression is replaced in place
--    (`SET EXPRESSION`, PostgreSQL 17 and later, the image is 18; the stored column is rewritten, the table holds a few hundred rows per company).
--    This is forward-only: a rollback would need the old expression back and every account's family recomputed.
-- 3. `ledger_chart_setting`: one row per company that has a scheme other than the default; no row means `V41`. Written by the seed
--    (and, later, onboarding); the application only reads it. Like `period_setting` it is a settings row, but it carries only its key,
--    the scheme and `created_at`: no `created_by`, `updated_*` or `version`, because nothing the application does ever writes it
--    (db/SCHEMA_NOTES.md, "Tables without the full standard columns").
-- 4. The sub-account guard (V20261120130000) restated whole: a `V41` company is exactly as before, the role check
--    `account_company_role_ck` moved into it (a CHECK cannot read the company's scheme); an `OWN` company's account hangs from an
--    active grouping account of up to 7 digits, may be GROUP or POSTING, and inherits the parent's `chart_family` and
--    `result_section`. The statement-level behaviour for V41 is unchanged: posting exactly at 9 digits, grouping at the shorter levels.
--    The guard is a BEFORE INSERT trigger, as it was; the CHECK it replaces also ran on UPDATE, but the application role holds no
--    UPDATE grant on `role` or `code` (V20261113120400, V20261212075000), so only the owner could change them, as before for every
--    other guard of the table.
--
-- Flyway runs the file in one transaction; the first ALTER's exclusive lock on account is held until it commits (postings read their
-- accounts FOR SHARE, so they wait).

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE account ADD COLUMN chart_family text
  CONSTRAINT account_chart_family_ck CHECK (chart_family IN ('INCOME', 'COST', 'EXPENSE'));
ALTER TABLE account ADD COLUMN result_section text
  CONSTRAINT account_result_section_ck CHECK (result_section IN (
    'GROSS_SALES', 'SALES_DISCOUNTS', 'COST_OF_SALES', 'OPERATING_EXPENSES', 'OTHER_INCOME', 'FINANCIAL_INCOME', 'FINANCIAL_EXPENSES'));

-- A company names its own family on a result account only (the first digit 4, 5 or 6, a result family): the assets, liabilities and
-- equity are told apart by their first digit elsewhere (`account_status_guard`).
ALTER TABLE account ADD CONSTRAINT account_chart_family_result_ck
  CHECK (chart_family IS NULL OR (left(code, 1) IN ('4', '5', '6') AND chart_family IN ('INCOME', 'COST', 'EXPENSE')));

-- 2 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE account ALTER COLUMN family SET EXPRESSION AS (
  COALESCE(
    chart_family,
    CASE left(code, 1)
      WHEN '1' THEN 'ASSET' WHEN '2' THEN 'LIABILITY' WHEN '3' THEN 'EQUITY'
      WHEN '4' THEN 'INCOME' WHEN '5' THEN 'COST' WHEN '6' THEN 'EXPENSE'
    END
  )
);

-- A section belongs to a result account only (the check reads the generated family, written after the row's own values).
ALTER TABLE account ADD CONSTRAINT account_result_section_family_ck
  CHECK (result_section IS NULL OR family IN ('INCOME', 'COST', 'EXPENSE'));

-- 3 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE ledger_chart_setting (
  tenant_id     uuid        PRIMARY KEY REFERENCES tenant (id),
  chart_scheme  text        NOT NULL CHECK (chart_scheme IN ('V41', 'OWN')),
  created_at    timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE ledger_chart_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE ledger_chart_setting FORCE ROW LEVEL SECURITY;

CREATE POLICY ledger_chart_setting_isolation ON ledger_chart_setting
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON ledger_chart_setting TO bba_app;

-- 4 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE account DROP CONSTRAINT account_company_role_ck;

CREATE OR REPLACE FUNCTION account_company_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  parent public.account%ROWTYPE;
  own boolean;
  next_length integer;
BEGIN
  IF NEW.origin = 'OFFICIAL' THEN
    RETURN NEW;
  END IF;
  SELECT EXISTS (
    SELECT 1 FROM public.ledger_chart_setting s WHERE s.tenant_id = NEW.tenant_id AND s.chart_scheme = 'OWN'
  ) INTO own;
  -- BR-COA-006, a V41 company: posting exactly at level 6 (9 digits), grouping at levels 2 to 5 (the check this guard replaces).
  IF NOT own AND (NEW.role = 'POSTING') <> (length(NEW.code) = 9) THEN
    RAISE EXCEPTION 'account %: a company account posts at level 6 only', NEW.code USING ERRCODE = 'check_violation';
  END IF;
  -- Locked shared, so the parent cannot change its status between this check and the insert's commit.
  SELECT * INTO parent FROM public.account WHERE tenant_id = NEW.tenant_id AND id = NEW.parent_id FOR SHARE;
  IF NOT FOUND OR parent.role <> 'GROUP' OR parent.status <> 'ACTIVE' THEN
    RAISE EXCEPTION 'account %: a company account hangs from an active grouping account', NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  -- The code lengths of the six levels are 1, 2, 3, 5, 7 and 9 (BR-COA-001); a level-6 parent has no next one. An `OWN` company's
  -- parent has up to 7 digits (its chart's own levels stop there: a 9-digit account is the last level); the same lengths apply.
  next_length := CASE length(parent.code) WHEN 1 THEN 2 WHEN 2 THEN 3 WHEN 3 THEN 5 WHEN 5 THEN 7 WHEN 7 THEN 9 END;
  IF left(NEW.code, length(parent.code)) <> parent.code OR length(NEW.code) IS DISTINCT FROM next_length THEN
    RAISE EXCEPTION 'account %: the code is its parent''s followed by the digits of the next level', NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  -- A level-6 grouping account would hold neither postings nor sub-accounts (BR-COA-006): an `OWN` company's too.
  IF NEW.role = 'GROUP' AND length(NEW.code) = 9 THEN
    RAISE EXCEPTION 'account %: a grouping account has a next level', NEW.code USING ERRCODE = 'check_violation';
  END IF;
  -- An account below the new code would get a parent other than the account its code begins with (UC-COA-002, TC-COA-002-05).
  IF EXISTS (
    SELECT 1 FROM public.account a
    WHERE a.tenant_id = NEW.tenant_id AND a.code <> NEW.code AND left(a.code, length(NEW.code)) = NEW.code
  ) THEN
    RAISE EXCEPTION 'account %: an account''s code already begins with it', NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  -- The classification of the parent, inherited (BR-COA-005, BR-FIN-004). A V41 parent has none, so nothing changes there.
  NEW.chart_family := parent.chart_family;
  NEW.result_section := parent.result_section;
  RETURN NEW;
END
$$;

-- Plans (db/CLAUDE.md, "Indexes"): the guard's reads are the two it had (the parent by its key, the prefix scan of the company's
-- accounts, a few hundred rows) and one more by the primary key of `ledger_chart_setting`; they run a few times a month.
