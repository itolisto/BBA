-- The budget of V270, T-BUD slice B1 (the user's approved T-BUD list, 2026-12-14; ADR-0029; register "V270": R-25 + N-23 cells, R-26
-- families 1 to 6, R-27 negative months, R-31 years, N-27 the warning threshold, ADR-0029 op. 3 "Sin asignar"). Owning module:
-- reporting (`reporting.rep`). Implements: BR-REP-014 (a line is a cell: account × cost centre × business line, each dimension optional,
-- months of any sign), BR-REP-029 (the year's warning threshold, append-only); UC-REP-010..013, UC-REP-029, UC-REP-030.
--
-- budget_line (V20261209002300) becomes one row per cell:
--   - `id uuid PRIMARY KEY DEFAULT uuidv7()` replaces the primary key (tenant, version, account); existing rows get a fresh id;
--   - `cost_center_id` and `business_line_id`, nullable (an empty one is "Sin asignar", BR-REP-014), each a composite foreign key with
--     the tenant (a null column skips it, MATCH SIMPLE) and a partial index for the foreign key; existing rows keep both null;
--   - `budget_line_cell_uq UNIQUE NULLS NOT DISTINCT (tenant_id, version_id, account_id, cost_center_id, business_line_id)`: two lines
--     with an empty dimension in the same place are the same cell. The repository's first NULLS NOT DISTINCT (PostgreSQL 15+; 18
--     everywhere, docker-compose.yml, PostgresTestContainer.kt, infra/aws-demo/variables.tf). It also serves a version's lines and
--     one account's cells in a version (UC-REP-010's accountId, UC-REP-011, the copy of UC-REP-012);
--   - the months `m01..m12` take any sign within ±30 000 000 000 cents (Q300,000,000.00; V270 L30211) and `annual` becomes a generated
--     column, the sum of the months (the old annual and months checks go; a bigint sum of twelve such months cannot overflow);
--   - the application role loses the INSERT and UPDATE privilege on `annual` with the column; a line's account and dimensions never
--     change, so UPDATE covers the twelve months only.
--   DDL only, no backfill: an UPDATE would meet the forced RLS and the guard below. budget_line_guard is restated whole from
--   V20261209002300 (its latest text): any POSTING account of families 1 to 6 (the family check goes), keys unchanged, compared with
--   IS DISTINCT FROM since two of them are now nullable. budget_version_guard needs no change: the year range (current -3 to +5, R-31)
--   is the application's, as the current-or-next check was, and its transitions do not name a line.
--
-- budget_warning_threshold: one row per change of a fiscal year's warning percentage (BR-REP-029), kept with who and when; the newest is
--   the one in force and none means 80 (the application's default). Append-only: no UPDATE or DELETE grant, and triggers refuse both
--   (and a truncate) for every role. No standard columns: a row is written once and never changed, and it carries its own who and when
--   (db/CLAUDE.md, "Tenancy": the list is db/SCHEMA_NOTES.md, "Tables without the full standard columns"). The index serves UC-REP-029's
--   history and the read of the threshold in force (UC-REP-016): the year's rows newest first.
--
-- Lock order: unchanged (the year's advisory lock, the version, its lines). The threshold's insert takes the year's own advisory lock
-- (BudgetService.lockThreshold) so two changes at once leave two rows in a defined order.

-- ---- budget_line: cells ------------------------------------------------------------------------------------------------------------

ALTER TABLE budget_line
  DROP CONSTRAINT budget_line_annual_ck,
  DROP CONSTRAINT budget_line_months_ck,
  DROP CONSTRAINT budget_line_m01_ck,
  DROP CONSTRAINT budget_line_m02_ck,
  DROP CONSTRAINT budget_line_m03_ck,
  DROP CONSTRAINT budget_line_m04_ck,
  DROP CONSTRAINT budget_line_m05_ck,
  DROP CONSTRAINT budget_line_m06_ck,
  DROP CONSTRAINT budget_line_m07_ck,
  DROP CONSTRAINT budget_line_m08_ck,
  DROP CONSTRAINT budget_line_m09_ck,
  DROP CONSTRAINT budget_line_m10_ck,
  DROP CONSTRAINT budget_line_m11_ck,
  DROP CONSTRAINT budget_line_m12_ck,
  DROP CONSTRAINT budget_line_pk;

-- The old annual column goes with its privileges; the new one is the sum of the months.
ALTER TABLE budget_line DROP COLUMN annual;
ALTER TABLE budget_line
  ADD COLUMN id uuid NOT NULL DEFAULT uuidv7(),
  ADD COLUMN cost_center_id uuid,
  ADD COLUMN business_line_id uuid,
  ADD COLUMN annual bigint GENERATED ALWAYS AS (m01 + m02 + m03 + m04 + m05 + m06 + m07 + m08 + m09 + m10 + m11 + m12) STORED NOT NULL;

ALTER TABLE budget_line
  ADD CONSTRAINT budget_line_pk PRIMARY KEY (id),
  ADD CONSTRAINT budget_line_m01_ck CHECK (m01 BETWEEN -30000000000 AND 30000000000),
  ADD CONSTRAINT budget_line_m02_ck CHECK (m02 BETWEEN -30000000000 AND 30000000000),
  ADD CONSTRAINT budget_line_m03_ck CHECK (m03 BETWEEN -30000000000 AND 30000000000),
  ADD CONSTRAINT budget_line_m04_ck CHECK (m04 BETWEEN -30000000000 AND 30000000000),
  ADD CONSTRAINT budget_line_m05_ck CHECK (m05 BETWEEN -30000000000 AND 30000000000),
  ADD CONSTRAINT budget_line_m06_ck CHECK (m06 BETWEEN -30000000000 AND 30000000000),
  ADD CONSTRAINT budget_line_m07_ck CHECK (m07 BETWEEN -30000000000 AND 30000000000),
  ADD CONSTRAINT budget_line_m08_ck CHECK (m08 BETWEEN -30000000000 AND 30000000000),
  ADD CONSTRAINT budget_line_m09_ck CHECK (m09 BETWEEN -30000000000 AND 30000000000),
  ADD CONSTRAINT budget_line_m10_ck CHECK (m10 BETWEEN -30000000000 AND 30000000000),
  ADD CONSTRAINT budget_line_m11_ck CHECK (m11 BETWEEN -30000000000 AND 30000000000),
  ADD CONSTRAINT budget_line_m12_ck CHECK (m12 BETWEEN -30000000000 AND 30000000000),
  ADD CONSTRAINT budget_line_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  ADD CONSTRAINT budget_line_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id);

-- BR-REP-014: one line per cell; an empty dimension equals another empty one.
ALTER TABLE budget_line
  ADD CONSTRAINT budget_line_cell_uq UNIQUE NULLS NOT DISTINCT (tenant_id, version_id, account_id, cost_center_id, business_line_id);

-- The foreign keys' indexes (a change or a deactivation of a dimension value reads the lines that name it).
CREATE INDEX budget_line_cost_center_idx ON budget_line (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX budget_line_business_line_idx ON budget_line (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;

-- BR-REP-014, BR-REP-015: a line is written, changed or deleted only while its version is a draft, under the version's row lock; its
-- account a posting account of any family (1 to 6). Its keys never change.
CREATE OR REPLACE FUNCTION budget_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  line public.budget_line;
  v record;
  a record;
BEGIN
  line := CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
  IF TG_OP = 'UPDATE' AND (NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.version_id <> OLD.version_id
                           OR NEW.account_id <> OLD.account_id
                           OR NEW.cost_center_id IS DISTINCT FROM OLD.cost_center_id
                           OR NEW.business_line_id IS DISTINCT FROM OLD.business_line_id) THEN
    RAISE EXCEPTION 'budget_line: a line keeps its version, account and dimensions' USING ERRCODE = 'check_violation';
  END IF;
  -- The version's row lock: waits for a submission or a discard in flight, then sees its status.
  SELECT status, number, fiscal_year INTO v FROM public.budget_version
   WHERE tenant_id = line.tenant_id AND id = line.version_id FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'budget_line: its version % does not exist', line.version_id USING ERRCODE = 'check_violation';
  END IF;
  IF v.status <> 'BORRADOR' THEN
    RAISE EXCEPTION 'budget_version % of %: its lines change only while it is BORRADOR (BR-REP-015)', v.number, v.fiscal_year
      USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    SELECT role, code INTO a FROM public.account WHERE tenant_id = NEW.tenant_id AND id = NEW.account_id;
    IF a.role IS DISTINCT FROM 'POSTING' THEN
      RAISE EXCEPTION 'budget_line: account % is not a posting account (BR-REP-014)', coalesce(a.code, '?')
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN line;
END
$$;

-- The application writes the twelve months of an existing line and inserts a cell; the generated annual, the id (a default) and the
-- keys are not its to name. The old column-level grants went with the dropped column; the rest are restated.
REVOKE UPDATE ON budget_line FROM bba_app;
GRANT INSERT (tenant_id, version_id, account_id, cost_center_id, business_line_id, m01, m02, m03, m04, m05, m06, m07, m08, m09, m10, m11, m12)
  ON budget_line TO bba_app;
GRANT UPDATE (m01, m02, m03, m04, m05, m06, m07, m08, m09, m10, m11, m12) ON budget_line TO bba_app;

-- ---- budget_warning_threshold ------------------------------------------------------------------------------------------------------

CREATE TABLE budget_warning_threshold (
  id           uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id    uuid        NOT NULL REFERENCES tenant (id),
  fiscal_year  integer     NOT NULL CONSTRAINT budget_warning_threshold_year_ck CHECK (fiscal_year BETWEEN 2000 AND 2999),
  -- The percentage of use from which a cell shows "Alerta" (BR-REP-029).
  percent      integer     NOT NULL CONSTRAINT budget_warning_threshold_percent_ck CHECK (percent BETWEEN 1 AND 100),
  set_by       uuid        NOT NULL,
  set_at       timestamptz NOT NULL
);

-- UC-REP-029's history and the threshold in force: a year's rows, the newest first (the id breaks a tie of the same instant).
CREATE INDEX budget_warning_threshold_year_idx ON budget_warning_threshold (tenant_id, fiscal_year, set_at DESC, id DESC);

CREATE FUNCTION budget_warning_threshold_refuse_update() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'budget_warning_threshold: a change of the threshold is a new row, never an update (BR-REP-029)'
    USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER budget_warning_threshold_no_update_tg BEFORE UPDATE ON budget_warning_threshold
  FOR EACH ROW EXECUTE FUNCTION budget_warning_threshold_refuse_update();
CREATE TRIGGER budget_warning_threshold_no_delete_tg BEFORE DELETE ON budget_warning_threshold
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER budget_warning_threshold_no_truncate_tg BEFORE TRUNCATE ON budget_warning_threshold
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE budget_warning_threshold ENABLE ROW LEVEL SECURITY;
ALTER TABLE budget_warning_threshold FORCE ROW LEVEL SECURITY;
CREATE POLICY budget_warning_threshold_isolation ON budget_warning_threshold
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON budget_warning_threshold TO bba_app;
GRANT INSERT (id, tenant_id, fiscal_year, percent, set_by, set_at) ON budget_warning_threshold TO bba_app;
