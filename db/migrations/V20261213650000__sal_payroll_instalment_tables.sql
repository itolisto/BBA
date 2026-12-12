-- An associate's store credit recovered by payroll deduction (slice 20f, 2026-12-12; gap G-49; N-6 b second step, R-19 a). Owning
-- module: sales (sales.sal). Implements: UC-SAL-047, UC-SAL-048, UC-PRL-017, UC-PRL-022, UC-PRL-025 (store deductions), BR-PRL-034,
-- BR-PRL-014, BR-CLI-005 as revised. The codes it needs are registered by V20261212000000 and not restated here.
--
-- This migration holds the two tables and their own guards. The functions it feeds (the sale's holds, the customer balance and its
-- drift check, the ledger's line guard, the payroll run's agreement) are restated in V20261213650100 from their newest text.
--
-- 1. sale_payroll_plan: one plan per credit sale of a SOCIO customer, written with the sale (5 instalments from the first pay period
--    that ends after the sale's date) and changed by UC-SAL-048. Frozen but for its instalments, first period and who set it; never
--    fewer than 5 or more than 24 instalments (R-19 a); never fewer than the live deductions already taken; its first period moves
--    only while nothing was ever deducted and stays a pay period's end after the sale's date (the 15th or the month's last day).
-- 2. sale_payroll_deduction: what an approved payroll run took from a sale. Written once at the run's approval (UC-PRL-022) and
--    released once at its void (UC-PRL-025): `released_at` is the only change, and a released row stays. One live row per sale and
--    pay period (a partial unique index) and one per run and sale. A live deduction lowers the sale's open balance as a receipt's
--    application does (V20261213650100). Money in cents.
-- Both tables: RLS forced, no delete, no truncate; the application inserts the plan and changes its three columns, inserts a
-- deduction and sets its release.

-- 1 ---------------------------------------------------------------------------------------------------------------------------------
CREATE TABLE sale_payroll_plan (
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  sale_id           uuid        NOT NULL,
  instalments       integer     NOT NULL CONSTRAINT sale_payroll_plan_instalments_ck CHECK (instalments BETWEEN 5 AND 24),
  first_period_end  date        NOT NULL CONSTRAINT sale_payroll_plan_first_ck CHECK (first_period_end >= DATE '2026-01-01'),
  set_by            uuid        NOT NULL,
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid        NOT NULL,
  version           bigint      NOT NULL DEFAULT 1,
  PRIMARY KEY (tenant_id, sale_id),
  CONSTRAINT sale_payroll_plan_sale_fk FOREIGN KEY (tenant_id, sale_id) REFERENCES sale (tenant_id, id)
);

-- 2 ---------------------------------------------------------------------------------------------------------------------------------
CREATE TABLE sale_payroll_deduction (
  id               uuid        PRIMARY KEY,
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  sale_id          uuid        NOT NULL,
  payroll_run_id   uuid        NOT NULL,
  period_end       date        NOT NULL,
  amount           bigint      NOT NULL CONSTRAINT sale_payroll_deduction_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  applied_at       timestamptz NOT NULL,
  applied_by       uuid        NOT NULL,
  released_at      timestamptz,
  released_by      uuid,
  created_at       timestamptz NOT NULL DEFAULT now(),
  created_by       uuid        NOT NULL,
  CONSTRAINT sale_payroll_deduction_release_ck CHECK ((released_at IS NULL) = (released_by IS NULL)),
  CONSTRAINT sale_payroll_deduction_sale_fk FOREIGN KEY (tenant_id, sale_id) REFERENCES sale (tenant_id, id),
  CONSTRAINT sale_payroll_deduction_run_fk FOREIGN KEY (tenant_id, payroll_run_id) REFERENCES payroll_run (tenant_id, id),
  CONSTRAINT sale_payroll_deduction_run_sale_uq UNIQUE (tenant_id, payroll_run_id, sale_id)
);
-- One live deduction per sale and pay period (UC-PRL-022: a period is never taken twice).
CREATE UNIQUE INDEX sale_payroll_deduction_live_uq ON sale_payroll_deduction (tenant_id, sale_id, period_end) WHERE released_at IS NULL;
-- A sale's deductions, every reader of its balance (UC-SAL-047, UC-SAL-006, UC-SAL-025, the receipt's bound): the foreign key's index.
CREATE INDEX sale_payroll_deduction_sale_idx ON sale_payroll_deduction (tenant_id, sale_id) INCLUDE (amount, applied_at, released_at);
-- A run's deductions (its approval, its void, its entry's agreement): the foreign key's index is the unique constraint above, led
-- by the run.

CREATE FUNCTION sale_payroll_plan_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s       record;
  taken   bigint;
  ever    bigint;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'sale_payroll_plan: a plan is inserted at version 1' USING ERRCODE = 'check_violation';
    END IF;
    SELECT x.number, x.condition, x.status, x.sale_date, c.segment INTO s
      FROM public.sale x JOIN public.customer c ON c.tenant_id = x.tenant_id AND c.id = x.customer_id
     WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.sale_id;
    IF NOT FOUND OR s.condition <> 'CREDITO' OR s.segment <> 'SOCIO' OR s.status <> 'EMITIDA' THEN
      RAISE EXCEPTION 'sale_payroll_plan: a plan belongs to a live credit sale of a SOCIO customer (BR-PRL-034)' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.first_period_end <= s.sale_date
       OR NOT (extract(day FROM NEW.first_period_end) = 15
               OR NEW.first_period_end = (date_trunc('month', NEW.first_period_end) + interval '1 month - 1 day')::date) THEN
      RAISE EXCEPTION 'sale %: a plan starts at a pay period''s end (the 15th or the month''s last day) after the sale''s date (BR-PRL-034)', s.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.tenant_id <> OLD.tenant_id OR NEW.sale_id <> OLD.sale_id OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'sale_payroll_plan: only the instalments, the first period and who set them change' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'sale_payroll_plan: every change raises the version by one' USING ERRCODE = 'check_violation';
  END IF;
  SELECT x.number, x.sale_date, x.status INTO s FROM public.sale x WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.sale_id;
  SELECT count(*) FILTER (WHERE released_at IS NULL), count(*) INTO taken, ever
    FROM public.sale_payroll_deduction d WHERE d.tenant_id = NEW.tenant_id AND d.sale_id = NEW.sale_id;
  IF NEW.instalments < taken THEN
    RAISE EXCEPTION 'sale %: a plan of % instalments is below the % deducted (BR-PRL-034)', s.number, NEW.instalments, taken
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.first_period_end IS DISTINCT FROM OLD.first_period_end THEN
    IF ever > 0 THEN
      RAISE EXCEPTION 'sale %: the first period of a plan with a deduction stays (BR-PRL-034)', s.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.first_period_end <= s.sale_date
       OR NOT (extract(day FROM NEW.first_period_end) = 15
               OR NEW.first_period_end = (date_trunc('month', NEW.first_period_end) + interval '1 month - 1 day')::date) THEN
      RAISE EXCEPTION 'sale %: a plan starts at a pay period''s end after the sale''s date (BR-PRL-034)', s.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER sale_payroll_plan_guard_tg BEFORE INSERT OR UPDATE ON sale_payroll_plan
  FOR EACH ROW EXECUTE FUNCTION sale_payroll_plan_guard();
CREATE TRIGGER sale_payroll_plan_no_delete_tg BEFORE DELETE ON sale_payroll_plan FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER sale_payroll_plan_no_truncate_tg BEFORE TRUNCATE ON sale_payroll_plan FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- A deduction is written once, for a live certified credit sale of a SOCIO with a plan, by a run of the sale's pay period (the run is
-- EN_APROBACION when the row is inserted, and APROBADA at commit: sale_payroll_deduction_row_check and the run's agreement,
-- V20261213650100); it changes only by its release, once, never to be undone.
-- Recorded limits (db-reviewer 2026-12-12): the database does not bound a sale's live deductions by its plan's instalments nor each amount
-- by the instalment arithmetic (the application's, UC-SAL-047); its cap is the sale's total, through sale_receipts_hold. A run's
-- DESCUENTO_TIENDA lines are tied to its deductions by their sum, not per employee or per sale.
CREATE FUNCTION sale_payroll_deduction_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
  p  record;
  r  record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.released_at IS NOT NULL THEN
      RAISE EXCEPTION 'sale_payroll_deduction: a deduction is inserted live' USING ERRCODE = 'check_violation';
    END IF;
    SELECT x.number, x.condition, x.status, x.fel_status, x.sale_date INTO s
      FROM public.sale x WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.sale_id;
    IF NOT FOUND OR s.condition <> 'CREDITO' OR s.status <> 'EMITIDA' OR s.fel_status <> 'CERTIFICADO' THEN
      RAISE EXCEPTION 'sale_payroll_deduction: a deduction applies to a live certified credit sale (BR-PRL-034, BR-SAL-011)' USING ERRCODE = 'check_violation';
    END IF;
    SELECT first_period_end INTO p FROM public.sale_payroll_plan WHERE tenant_id = NEW.tenant_id AND sale_id = NEW.sale_id;
    IF NOT FOUND OR NEW.period_end < p.first_period_end OR NEW.period_end <= s.sale_date THEN
      RAISE EXCEPTION 'sale %: a deduction needs the sale''s plan and a pay period that ends on or after its first one (BR-PRL-034)', s.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT kind, period_end, status INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.payroll_run_id;
    IF NOT FOUND OR r.kind <> 'ORDINARIA' OR r.period_end <> NEW.period_end THEN
      RAISE EXCEPTION 'sale %: only an ordinary run of the deduction''s pay period takes one (BR-PRL-034)', s.number USING ERRCODE = 'check_violation';
    END IF;
    -- Written by the run's approval, before the run's entry posts: so only while the run awaits it. A late insert would move a balance
    -- the run's lines and entry never proved (the run's agreement fires only when the run or its entry changes).
    IF r.status <> 'EN_APROBACION' THEN
      RAISE EXCEPTION 'sale %: a deduction is written while its run awaits approval, not a % one (BR-PRL-034)', s.number, r.status
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.released_at IS NOT NULL
     OR NEW.released_at IS NULL
     OR NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.sale_id <> OLD.sale_id OR NEW.payroll_run_id <> OLD.payroll_run_id
     OR NEW.period_end <> OLD.period_end OR NEW.amount <> OLD.amount OR NEW.applied_at <> OLD.applied_at
     OR NEW.applied_by <> OLD.applied_by OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'sale_payroll_deduction: a deduction changes only by its release, once (BR-PRL-034)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER sale_payroll_deduction_guard_tg BEFORE INSERT OR UPDATE ON sale_payroll_deduction
  FOR EACH ROW EXECUTE FUNCTION sale_payroll_deduction_guard();
CREATE TRIGGER sale_payroll_deduction_no_delete_tg BEFORE DELETE ON sale_payroll_deduction FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER sale_payroll_deduction_no_truncate_tg BEFORE TRUNCATE ON sale_payroll_deduction FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- RLS, forced; the grants ------------------------------------------------------------------------------------------------------------
ALTER TABLE sale_payroll_plan ENABLE ROW LEVEL SECURITY;
ALTER TABLE sale_payroll_plan FORCE ROW LEVEL SECURITY;
CREATE POLICY sale_payroll_plan_isolation ON sale_payroll_plan
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE sale_payroll_deduction ENABLE ROW LEVEL SECURITY;
ALTER TABLE sale_payroll_deduction FORCE ROW LEVEL SECURITY;
CREATE POLICY sale_payroll_deduction_isolation ON sale_payroll_deduction
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON sale_payroll_plan TO bba_app;
GRANT INSERT (tenant_id, sale_id, instalments, first_period_end, set_by, created_at, created_by, updated_at, updated_by)
  ON sale_payroll_plan TO bba_app;
GRANT UPDATE (instalments, first_period_end, set_by, updated_at, updated_by, version) ON sale_payroll_plan TO bba_app;
GRANT SELECT ON sale_payroll_deduction TO bba_app;
GRANT INSERT (id, tenant_id, sale_id, payroll_run_id, period_end, amount, applied_at, applied_by, created_at, created_by)
  ON sale_payroll_deduction TO bba_app;
GRANT UPDATE (released_at, released_by) ON sale_payroll_deduction TO bba_app;
