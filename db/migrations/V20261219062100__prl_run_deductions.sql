-- T-PRL-RUN RUN-4 stage 1 (V338:Q7, V3-C5, C6, C8; BR-PRL-058, BR-PRL-060, BR-PRL-061; UC-PRL-088, UC-PRL-089, UC-PRL-017, UC-PRL-021,
-- UC-PRL-022): the settlement's deductions of one employee (the judicial amount, the loan's and the fee's overrides) and the operator's ISR.
--
-- Two tables, owner payroll, one live row per settlement run (the ORDINARIA run of a Q2 or MES period) and labour file; both resource tables
-- (version, updated_*) and neither is ever deleted: a row that says "nothing set" stays as a tombstone (all defaults) so that a change made
-- after the computation still leaves the run stale (the staleness mark is saved_at, as for payroll_monthly_entry, BR-PRL-057).
--   payroll_run_deduction: judicial_amount with its court_order (BR-PRL-058), loan_amount (NULL = the standing instalment, 0 is an override
--     of "none this month") with its reference, fee_mode (TASA, MONTO, NINGUNA; NULL = the standing fee) with its amount and reference
--     (BR-PRL-060);
--   payroll_run_isr_entry: mode AUTOMATICO (a tombstone: the rule's figure) or OPERADOR (the operator's amount, 0 allowed, with its reference,
--     BR-PRL-061) and estimated, the rule's figure kept as evidence, which a recomputation writes without moving saved_at.
-- Each table's guard proves: the run is a BORRADOR settlement and has a line of the file, a save moves saved_at forward, nothing else moves it,
-- the run and the file never change. The application (UC-PRL-088, UC-PRL-089) holds the period and the run FOR NO KEY UPDATE first (`lockRun`),
-- as a run's preparation, recomputation, submission and approval do; the guard reads the run FOR SHARE as the last reader of rows it holds.
--
-- Restated whole from their newest text (grep -l "FUNCTION <name>" db/migrations/* | sort | tail -1), each with the one new concept
-- RETENCION_JUDICIAL, a deduction taken after the advance and credited to the role JUDICIAL_WITHHOLDINGS_PAYABLE (BR-PRL-058; the role is
-- admitted by V20261219000000, its account 211020113 is the seed's):
--   payroll_run_line_concept_ck (V20261214580200), payroll_run_totals_agree and payroll_lot_entry_lines (V20261219060700),
--   payroll_payment_cheques_agree, payroll_payment_agrees and payroll_lot_agrees (V20261219050000).
-- Stage 2 (the salary advances, BR-PRL-059; the seam payroll.api.SalaryAdvances, T-TRE V20261219061700): the concept ANTICIPO_EXTRAORDINARIO, a
-- salary advance recovered whole in the settlement, with its own three columns on payroll_run_line and payroll_held_case_line (the advance's
-- id, number and stored account; no foreign key: the advance is purchasing's) and the same functions restated with it (payroll_lot_lines,
-- payroll_lot_entry_lines, the view payroll_posted_line), so the NOM credits the advance's STORED account and not the role read again;
-- payroll_run_totals_agree also proves each such line against the advance and a live DESCONTAR decision of the run; and
-- salary_advance_decision_guard (V20261219061700) is restated so that a DESCONTAR decision is released only while its run is a draft,
-- discarded or voided (T-TRE proved the draft on the insert and on a change of a live decision, not on every move).

-- ---- the deductions of a settlement ---------------------------------------------------------------------------------------------------

CREATE TABLE payroll_run_deduction (
  id                  uuid        PRIMARY KEY,
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  run_id              uuid        NOT NULL,
  payroll_employee_id uuid        NOT NULL,
  -- Cents: 0 to Q1,000,000.00 (V338 L35149); the court order is required with an amount above 0.
  judicial_amount     bigint      NOT NULL DEFAULT 0 CONSTRAINT payroll_run_deduction_judicial_ck CHECK (judicial_amount BETWEEN 0 AND 100000000),
  court_order         text        CONSTRAINT payroll_run_deduction_order_ck
                                    CHECK (btrim(court_order) = court_order AND char_length(court_order) BETWEEN 3 AND 120 AND court_order !~ '[\x01-\x1f\x7f-\x9f]'),
  -- NULL: the standing instalment. The upper bound (the loan's balance now) is the application's: the database does not know the loan.
  loan_amount         bigint      CONSTRAINT payroll_run_deduction_loan_ck CHECK (loan_amount BETWEEN 0 AND 1000000000000),
  loan_reference      text        CONSTRAINT payroll_run_deduction_loan_ref_ck
                                    CHECK (btrim(loan_reference) = loan_reference AND char_length(loan_reference) BETWEEN 3 AND 120 AND loan_reference !~ '[\x01-\x1f\x7f-\x9f]'),
  -- NULL: the standing fee. MONTO needs its amount; TASA and NINGUNA have none.
  fee_mode            text        CONSTRAINT payroll_run_deduction_fee_mode_ck CHECK (fee_mode IN ('TASA', 'MONTO', 'NINGUNA')),
  fee_amount          bigint      CONSTRAINT payroll_run_deduction_fee_ck CHECK (fee_amount BETWEEN 0 AND 100000000),
  fee_reference       text        CONSTRAINT payroll_run_deduction_fee_ref_ck
                                    CHECK (btrim(fee_reference) = fee_reference AND char_length(fee_reference) BETWEEN 3 AND 120 AND fee_reference !~ '[\x01-\x1f\x7f-\x9f]'),
  saved_by            uuid        NOT NULL,
  saved_at            timestamptz NOT NULL,
  created_at          timestamptz NOT NULL DEFAULT now(),
  created_by          uuid        NOT NULL,
  updated_at          timestamptz NOT NULL DEFAULT now(),
  updated_by          uuid,
  version             bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_run_deduction_tenant_id_uq UNIQUE (tenant_id, id),
  -- One row per run and file: also the index of the run's reads (its leading columns) and of the foreign key to the run.
  CONSTRAINT payroll_run_deduction_run_file_uq UNIQUE (tenant_id, run_id, payroll_employee_id),
  CONSTRAINT payroll_run_deduction_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id),
  CONSTRAINT payroll_run_deduction_employee_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id),
  CONSTRAINT payroll_run_deduction_order_agree_ck CHECK ((judicial_amount > 0) = (court_order IS NOT NULL)),
  CONSTRAINT payroll_run_deduction_loan_agree_ck CHECK ((loan_amount IS NULL) = (loan_reference IS NULL)),
  CONSTRAINT payroll_run_deduction_fee_agree_ck CHECK ((fee_mode IS NULL) = (fee_reference IS NULL) AND (fee_mode IS NOT DISTINCT FROM 'MONTO') = (fee_amount IS NOT NULL))
);
-- Serves the foreign key to the labour file (its row's update or delete looks the rows up).
CREATE INDEX payroll_run_deduction_employee_idx ON payroll_run_deduction (tenant_id, payroll_employee_id);

CREATE FUNCTION payroll_run_deduction_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'payroll_run_deduction: a new row is at version 1 (BR-PRL-058)' USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'payroll_run_deduction: version goes up by one' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.tenant_id <> OLD.tenant_id OR NEW.run_id <> OLD.run_id OR NEW.payroll_employee_id <> OLD.payroll_employee_id
       OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
      RAISE EXCEPTION 'payroll_run_deduction: the run and the file of a row never change' USING ERRCODE = 'check_violation';
    END IF;
    -- Every update is a save: saved_at, the run's staleness mark (UC-PRL-021 E12), moves forward.
    IF NEW.saved_at <= OLD.saved_at THEN
      RAISE EXCEPTION 'payroll_run_deduction: a save moves saved_at forward, the staleness mark of a run (BR-PRL-058)'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  SELECT x.status, x.kind, p.kind AS period_kind INTO r
    FROM public.payroll_run x JOIN public.payroll_period p ON p.tenant_id = x.tenant_id AND p.id = x.period_id
   WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.run_id FOR SHARE OF x;
  IF NOT FOUND OR r.status <> 'BORRADOR' OR r.kind <> 'ORDINARIA' OR r.period_kind NOT IN ('Q2', 'MES') THEN
    RAISE EXCEPTION 'payroll_run_deduction: deductions are written only on a draft settlement, the ordinary run of a Q2 or MES period (BR-PRL-058)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.payroll_run_line
                  WHERE tenant_id = NEW.tenant_id AND run_id = NEW.run_id AND payroll_employee_id = NEW.payroll_employee_id) THEN
    RAISE EXCEPTION 'payroll_run_deduction: the file has no line in the run (BR-PRL-058)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_run_deduction_guard_tg BEFORE INSERT OR UPDATE ON payroll_run_deduction
  FOR EACH ROW EXECUTE FUNCTION payroll_run_deduction_guard();
CREATE TRIGGER payroll_run_deduction_no_delete_tg BEFORE DELETE ON payroll_run_deduction
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_run_deduction_no_truncate_tg BEFORE TRUNCATE ON payroll_run_deduction
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE payroll_run_deduction ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_run_deduction FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_run_deduction_isolation ON payroll_run_deduction
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON payroll_run_deduction TO bba_app;
GRANT INSERT (id, tenant_id, run_id, payroll_employee_id, judicial_amount, court_order, loan_amount, loan_reference, fee_mode, fee_amount,
  fee_reference, saved_by, saved_at, created_at, created_by, updated_at, updated_by) ON payroll_run_deduction TO bba_app;
GRANT UPDATE (judicial_amount, court_order, loan_amount, loan_reference, fee_mode, fee_amount, fee_reference, saved_by, saved_at, updated_at,
  updated_by, version) ON payroll_run_deduction TO bba_app;

-- ---- the operator's ISR ----------------------------------------------------------------------------------------------------------------

CREATE TABLE payroll_run_isr_entry (
  id                  uuid        PRIMARY KEY,
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  run_id              uuid        NOT NULL,
  payroll_employee_id uuid        NOT NULL,
  mode                text        NOT NULL CONSTRAINT payroll_run_isr_entry_mode_ck CHECK (mode IN ('AUTOMATICO', 'OPERADOR')),
  -- Cents: 0 to Q1,000,000.00 (V338 L35132); only OPERADOR has one, with its reference (3 to 160 characters).
  amount              bigint      CONSTRAINT payroll_run_isr_entry_amount_ck CHECK (amount BETWEEN 0 AND 100000000),
  reference           text        CONSTRAINT payroll_run_isr_entry_reference_ck
                                    CHECK (btrim(reference) = reference AND char_length(reference) BETWEEN 3 AND 160 AND reference !~ '[\x01-\x1f\x7f-\x9f]'),
  -- The rule's figure of the last computation (evidence); NULL until the run is recomputed with the row.
  estimated           bigint      CONSTRAINT payroll_run_isr_entry_estimated_ck CHECK (estimated BETWEEN 0 AND 1000000000000),
  saved_by            uuid        NOT NULL,
  saved_at            timestamptz NOT NULL,
  created_at          timestamptz NOT NULL DEFAULT now(),
  created_by          uuid        NOT NULL,
  updated_at          timestamptz NOT NULL DEFAULT now(),
  updated_by          uuid,
  version             bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_run_isr_entry_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_run_isr_entry_run_file_uq UNIQUE (tenant_id, run_id, payroll_employee_id),
  CONSTRAINT payroll_run_isr_entry_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id),
  CONSTRAINT payroll_run_isr_entry_employee_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id),
  CONSTRAINT payroll_run_isr_entry_agree_ck CHECK ((mode = 'OPERADOR') = (amount IS NOT NULL) AND (mode = 'OPERADOR') = (reference IS NOT NULL))
);
CREATE INDEX payroll_run_isr_entry_employee_idx ON payroll_run_isr_entry (tenant_id, payroll_employee_id);

CREATE FUNCTION payroll_run_isr_entry_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
  saved boolean;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'payroll_run_isr_entry: a new row is at version 1 (BR-PRL-061)' USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'payroll_run_isr_entry: version goes up by one' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.tenant_id <> OLD.tenant_id OR NEW.run_id <> OLD.run_id OR NEW.payroll_employee_id <> OLD.payroll_employee_id
       OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
      RAISE EXCEPTION 'payroll_run_isr_entry: the run and the file of a row never change' USING ERRCODE = 'check_violation';
    END IF;
    -- A save (the mode, the amount or the reference changes) moves saved_at forward; the recomputation's write of `estimated` alone moves nothing.
    saved := NEW.mode <> OLD.mode OR NEW.amount IS DISTINCT FROM OLD.amount OR NEW.reference IS DISTINCT FROM OLD.reference;
    IF saved AND NEW.saved_at <= OLD.saved_at THEN
      RAISE EXCEPTION 'payroll_run_isr_entry: a save moves saved_at forward, the staleness mark of a run (BR-PRL-061)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT saved AND (NEW.saved_at <> OLD.saved_at OR NEW.saved_by <> OLD.saved_by) THEN
      RAISE EXCEPTION 'payroll_run_isr_entry: only a save moves saved_at, the staleness mark of a run (BR-PRL-061)'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  SELECT x.status, x.kind, p.kind AS period_kind INTO r
    FROM public.payroll_run x JOIN public.payroll_period p ON p.tenant_id = x.tenant_id AND p.id = x.period_id
   WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.run_id FOR SHARE OF x;
  IF NOT FOUND OR r.status <> 'BORRADOR' OR r.kind <> 'ORDINARIA' OR r.period_kind NOT IN ('Q2', 'MES') THEN
    RAISE EXCEPTION 'payroll_run_isr_entry: an ISR entry is written only on a draft settlement, the ordinary run of a Q2 or MES period (BR-PRL-061)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.payroll_run_line
                  WHERE tenant_id = NEW.tenant_id AND run_id = NEW.run_id AND payroll_employee_id = NEW.payroll_employee_id) THEN
    RAISE EXCEPTION 'payroll_run_isr_entry: the file has no line in the run (BR-PRL-061)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_run_isr_entry_guard_tg BEFORE INSERT OR UPDATE ON payroll_run_isr_entry
  FOR EACH ROW EXECUTE FUNCTION payroll_run_isr_entry_guard();
CREATE TRIGGER payroll_run_isr_entry_no_delete_tg BEFORE DELETE ON payroll_run_isr_entry
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_run_isr_entry_no_truncate_tg BEFORE TRUNCATE ON payroll_run_isr_entry
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE payroll_run_isr_entry ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_run_isr_entry FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_run_isr_entry_isolation ON payroll_run_isr_entry
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON payroll_run_isr_entry TO bba_app;
GRANT INSERT (id, tenant_id, run_id, payroll_employee_id, mode, amount, reference, estimated, saved_by, saved_at, created_at, created_by,
  updated_at, updated_by) ON payroll_run_isr_entry TO bba_app;
GRANT UPDATE (mode, amount, reference, estimated, saved_by, saved_at, updated_at, updated_by, version) ON payroll_run_isr_entry TO bba_app;

-- ---- the new concept -------------------------------------------------------------------------------------------------------------------

-- Restated whole from V20261214580200 (its newest text), with RETENCION_JUDICIAL and ANTICIPO_EXTRAORDINARIO.
ALTER TABLE payroll_run_line DROP CONSTRAINT payroll_run_line_concept_ck;
ALTER TABLE payroll_run_line ADD CONSTRAINT payroll_run_line_concept_ck CHECK (concept IN (
  'SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION', 'BONIFICACION',
  'IGSS_LABORAL', 'ISR', 'IGSS_PATRONAL', 'INTECAP', 'IRTRA',
  'PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE', 'PROVISION_VACATION',
  'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO', 'ANTICIPO_APLICADO',
  'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'PRESTAMO_ABONO', 'CUOTA_ASOCIACION', 'APLICACION_NETEADA',
  'RETENCION_JUDICIAL', 'ANTICIPO_EXTRAORDINARIO')) NOT VALID;
ALTER TABLE payroll_run_line VALIDATE CONSTRAINT payroll_run_line_concept_ck;

-- The line of a salary advance names it (BR-PRL-059): its id, number and the account its payment debited, copied at the computation; a line
-- of no other concept names one. The NOM credits that stored account. One line per advance in a run.
ALTER TABLE payroll_run_line
  ADD COLUMN salary_advance_id         uuid,
  ADD COLUMN salary_advance_number     text COLLATE "C",
  ADD COLUMN salary_advance_account_id uuid,
  ADD CONSTRAINT payroll_run_line_salary_advance_ck CHECK (
    (concept = 'ANTICIPO_EXTRAORDINARIO') = (salary_advance_id IS NOT NULL)
    AND (salary_advance_id IS NULL) = (salary_advance_number IS NULL)
    AND (salary_advance_id IS NULL) = (salary_advance_account_id IS NULL)
    AND (salary_advance_number IS NULL OR char_length(salary_advance_number) BETWEEN 1 AND 40));
CREATE UNIQUE INDEX payroll_run_line_salary_advance_uq ON payroll_run_line (tenant_id, run_id, salary_advance_id)
  WHERE salary_advance_id IS NOT NULL;
ALTER TABLE payroll_held_case_line
  ADD COLUMN salary_advance_id         uuid,
  ADD COLUMN salary_advance_number     text COLLATE "C",
  ADD COLUMN salary_advance_account_id uuid,
  ADD CONSTRAINT payroll_held_case_line_salary_advance_ck CHECK (
    (concept = 'ANTICIPO_EXTRAORDINARIO') = (salary_advance_id IS NOT NULL)
    AND (salary_advance_id IS NULL) = (salary_advance_number IS NULL)
    AND (salary_advance_id IS NULL) = (salary_advance_account_id IS NULL)
    AND (salary_advance_number IS NULL OR char_length(salary_advance_number) BETWEEN 1 AND 40));
GRANT INSERT (salary_advance_id, salary_advance_number, salary_advance_account_id) ON payroll_held_case_line TO bba_app;
-- An advance is recovered once in a case, as in a run (the lot's proof counts one line for each decision, db-reviewer 2026-12-20).
CREATE UNIQUE INDEX payroll_held_case_line_salary_advance_uq ON payroll_held_case_line (tenant_id, held_case_id, salary_advance_id)
  WHERE salary_advance_id IS NOT NULL;

-- ---- the functions that list the deductions ------------------------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION payroll_run_totals_agree(p_tenant uuid, p_run uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
  s  record;
BEGIN
  SELECT * INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = p_run;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_run_line: its run % does not exist', p_run USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, count(DISTINCT payroll_employee_id) AS emp,
         coalesce(sum(amount) FILTER (WHERE concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES',
                                                         'VACACION', 'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO',
                                                         'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'APLICACION_NETEADA')), 0) AS gross,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO',
                                                         'PRESTAMO_ABONO', 'CUOTA_ASOCIACION', 'RETENCION_JUDICIAL',
                                                         'ANTICIPO_EXTRAORDINARIO')), 0) AS deductions,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_PATRONAL', 'INTECAP', 'IRTRA')), 0) AS employer,
         coalesce(sum(amount) FILTER (WHERE concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE',
                                                         'PROVISION_VACATION')), 0) AS provisions,
         count(*) FILTER (WHERE NOT (CASE r.kind
                WHEN 'ORDINARIA' THEN concept NOT IN ('AJUSTE', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'ANTICIPO', 'APLICACION_NETEADA')
                WHEN 'ANTICIPO' THEN concept = 'ANTICIPO'
                WHEN 'COMPLEMENTARIA' THEN concept = 'AJUSTE'
                WHEN 'AGUINALDO' THEN concept IN ('AGUINALDO_PAGO', 'PROVISION_AGUINALDO', 'APLICACION_NETEADA')
                ELSE concept IN ('BONO14_PAGO', 'PROVISION_BONO14', 'APLICACION_NETEADA') END)) AS foreign_concepts
    INTO s
    FROM public.payroll_run_line WHERE tenant_id = r.tenant_id AND run_id = r.id;
  IF s.n <> r.line_count OR s.emp <> r.employee_count OR s.gross <> r.gross OR s.deductions <> r.deductions OR s.employer <> r.employer_cost
     OR s.provisions <> r.provisions THEN
    RAISE EXCEPTION 'payroll_run %: its figures are not its lines'' (BR-PRL-026, BR-PRL-030)', r.number USING ERRCODE = 'check_violation';
  END IF;
  IF s.foreign_concepts > 0 THEN
    RAISE EXCEPTION 'payroll_run %: a % run holds only the concepts of its kind (BR-PRL-030, BR-PRL-036)', r.number, r.kind
      USING ERRCODE = 'check_violation';
  END IF;
  IF r.status NOT IN ('BORRADOR', 'DESCARTADA') AND s.n = 0 AND r.kind <> 'ANTICIPO' THEN
    RAISE EXCEPTION 'payroll_run %: a run past its draft has lines (BR-PRL-030)', r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The advance netted (BR-PRL-021, BR-PRL-026, BR-PRL-056; RUN-2): a settlement nets, for each employee, at most the ANTICIPO of the advance it names
  -- plus the balance carried from the earlier months (the advances paid before, less what the live settlements before netted), and never, over all
  -- the live settlements of the employee, more than the paid advances. What is not netted stays carried (the service nets the most the month's
  -- pay allows). A settlement that names no advance may still net a carried balance.
  IF EXISTS (
       SELECT 1 FROM public.payroll_run_line l
        WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.concept = 'ANTICIPO_APLICADO'
          AND (l.amount > coalesce((SELECT sum(a.amount) FROM public.payroll_run_line a
                                        WHERE a.tenant_id = r.tenant_id AND a.run_id = r.advance_run_id
                                          AND a.payroll_employee_id = l.payroll_employee_id AND a.concept = 'ANTICIPO'), 0)
                             + public.payroll_advance_carried(r.tenant_id, l.payroll_employee_id,
                                 (SELECT pp.period_month FROM public.payroll_period pp WHERE pp.tenant_id = r.tenant_id AND pp.id = r.period_id), r.id)
               OR (SELECT coalesce(sum(x.amount), 0) FROM public.payroll_run_line x JOIN public.payroll_run xr ON xr.tenant_id = x.tenant_id AND xr.id = x.run_id
                    WHERE x.tenant_id = r.tenant_id AND x.payroll_employee_id = l.payroll_employee_id AND x.concept = 'ANTICIPO_APLICADO'
                      AND xr.kind = 'ORDINARIA' AND xr.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA'))
                  > (SELECT coalesce(sum(y.amount), 0) FROM public.payroll_run_line y JOIN public.payroll_run yr ON yr.tenant_id = y.tenant_id AND yr.id = y.run_id
                      WHERE y.tenant_id = r.tenant_id AND y.payroll_employee_id = l.payroll_employee_id AND y.concept = 'ANTICIPO'
                        AND yr.kind = 'ANTICIPO' AND yr.status = 'PAGADA'))) THEN
    RAISE EXCEPTION 'payroll_run %: its ANTICIPO_APLICADO lines are at most the advance it names and the balance carried, employee by employee (BR-PRL-021, BR-PRL-026, BR-PRL-056)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- ... and a discarded or voided run holds no live decision: a missed release would claim the advance against every later month's run.
  IF r.status IN ('DESCARTADA', 'ANULADA') AND EXISTS (
       SELECT 1 FROM public.salary_advance_decision d
        WHERE d.tenant_id = r.tenant_id AND d.payroll_run_id = r.id AND d.status <> 'LIBERADA') THEN
    RAISE EXCEPTION 'payroll_run %: a discarded or voided run holds no live decision on a salary advance (BR-PRL-059)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- RUN-4 (BR-PRL-059): a salary advance's line of a live run is the whole advance, with its number and stored account, and the run holds a live
  -- DESCONTAR decision of it (T-TRE's table): the amount is the advance's, never typed. A discarded or voided run keeps its lines as they were.
  IF r.status NOT IN ('DESCARTADA', 'ANULADA') AND EXISTS (
       SELECT 1 FROM public.payroll_run_line l
        WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.concept = 'ANTICIPO_EXTRAORDINARIO'
          -- (the line of an employee whose Alta a held case withdrew stays in the run with no decision: the case paid nothing)
          AND NOT (EXISTS (SELECT 1 FROM public.payroll_held_case hc
                            WHERE hc.tenant_id = r.tenant_id AND hc.run_id = r.id AND hc.payroll_employee_id = l.payroll_employee_id
                              AND hc.removed_at IS NULL AND hc.stage = 'RESUELTA' AND hc.outcome = 'RETIRAR_ALTA')
                   AND NOT EXISTS (SELECT 1 FROM public.salary_advance_decision dd
                                    WHERE dd.tenant_id = r.tenant_id AND dd.payroll_run_id = r.id AND dd.advance_id = l.salary_advance_id
                                      AND dd.decision = 'DESCONTAR' AND dd.status <> 'LIBERADA'))
          AND NOT EXISTS (SELECT 1 FROM public.advance a JOIN public.salary_advance_decision d ON d.tenant_id = a.tenant_id AND d.advance_id = a.id
                                                         JOIN public.payroll_employee pe ON pe.tenant_id = a.tenant_id AND pe.employee_id = a.employee_id
                           WHERE a.tenant_id = l.tenant_id AND a.id = l.salary_advance_id AND a.kind = 'SUELDO'
                             AND pe.id = l.payroll_employee_id
                             AND a.amount = l.amount AND a.number = l.salary_advance_number AND a.account_id = l.salary_advance_account_id
                             AND d.payroll_run_id = r.id AND d.decision = 'DESCONTAR' AND d.status <> 'LIBERADA')) THEN
    RAISE EXCEPTION 'payroll_run %: a salary advance''s line is the whole advance, with its number and account, under a live DESCONTAR decision of the run (BR-PRL-059)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- ... and the other way: a run past its draft has the line of every DESCONTAR decision it holds (a roster that dropped the employee after a return
  -- must have released the decision, or the payment would settle an advance nothing recovered).
  IF r.status IN ('EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA') AND EXISTS (
       SELECT 1 FROM public.salary_advance_decision d
        WHERE d.tenant_id = r.tenant_id AND d.payroll_run_id = r.id AND d.decision = 'DESCONTAR' AND d.status <> 'LIBERADA'
          AND NOT EXISTS (SELECT 1 FROM public.payroll_run_line l
                           WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.concept = 'ANTICIPO_EXTRAORDINARIO'
                             AND l.salary_advance_id = d.advance_id)) THEN
    RAISE EXCEPTION 'payroll_run %: every DESCONTAR decision of the run has its salary advance line (BR-PRL-059)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- A benefit run's provision line is only the shortfall of its employee's payment (BR-PRL-036): never more than it.
  IF r.kind IN ('AGUINALDO', 'BONO14') AND EXISTS (
       SELECT 1 FROM public.payroll_run_line
        WHERE tenant_id = r.tenant_id AND run_id = r.id
        GROUP BY payroll_employee_id
       HAVING coalesce(sum(amount) FILTER (WHERE concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14')), 0)
              > coalesce(sum(amount) FILTER (WHERE concept IN ('AGUINALDO_PAGO', 'BONO14_PAGO')), 0)) THEN
    RAISE EXCEPTION 'payroll_run %: a provision line of a % run is the shortfall of its employee''s payment, at most that payment (BR-PRL-036)',
      r.number, r.kind USING ERRCODE = 'check_violation';
  END IF;
  -- T-PRL P4 (BR-PRL-036 rev., UC-PRL-017): a benefit run's netted applications are one negative line of the employee, APLICACION_NETEADA, which
  -- counts as an earning, so the payment line S and the line -A make the employee's net S - A. At most one for an employee, below 0, and never
  -- more than the employee's payment line (a net of 0 is allowed: the applications cover the payment). Only an AGUINALDO or BONO14 run holds one
  -- (the kind filter above). That the amounts are the employee's PAGADA applications of the cycle is the application's and the close's.
  IF EXISTS (
       SELECT 1 FROM public.payroll_run_line
        WHERE tenant_id = r.tenant_id AND run_id = r.id
        GROUP BY payroll_employee_id
       HAVING count(*) FILTER (WHERE concept = 'APLICACION_NETEADA') > 1
           OR count(*) FILTER (WHERE concept = 'APLICACION_NETEADA' AND amount > 0) > 0
           OR coalesce(sum(amount) FILTER (WHERE concept IN ('AGUINALDO_PAGO', 'BONO14_PAGO', 'APLICACION_NETEADA')), 0) < 0) THEN
    RAISE EXCEPTION 'payroll_run %: an employee has at most one APLICACION_NETEADA line, below 0 and at most his payment (BR-PRL-036)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;


-- payroll_lot_lines (V20261219050000): the same lines with the three columns of a salary advance's line. The return type changes, so the function is
-- dropped and made again (nothing depends on it by catalogue: its readers are plpgsql and SQL functions); its grant is given again.
DROP FUNCTION payroll_lot_lines(uuid, uuid);
CREATE FUNCTION payroll_lot_lines(p_tenant uuid, p_lot uuid)
RETURNS TABLE (payroll_employee_id uuid, concept text, quantity bigint, amount bigint, branch_id uuid, cost_centre_id uuid,
               business_line_id uuid, project_id uuid, salary_advance_id uuid, salary_advance_number text, salary_advance_account_id uuid)
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT l.payroll_employee_id, l.concept, l.quantity, l.amount, l.branch_id, l.cost_centre_id, l.business_line_id, l.project_id,
         l.salary_advance_id, l.salary_advance_number, l.salary_advance_account_id
    FROM public.payroll_lot t
    JOIN public.payroll_lot_line x ON x.tenant_id = t.tenant_id AND x.lot_id = t.id AND x.source = 'RUN'
    JOIN public.payroll_run_line l ON l.tenant_id = t.tenant_id AND l.run_id = t.run_id AND l.payroll_employee_id = x.payroll_employee_id
   WHERE t.tenant_id = p_tenant AND t.id = p_lot
  UNION ALL
  SELECT c.payroll_employee_id, c.concept, c.quantity, c.amount, c.branch_id, c.cost_centre_id, c.business_line_id, c.project_id,
         c.salary_advance_id, c.salary_advance_number, c.salary_advance_account_id
    FROM public.payroll_lot_line x
    JOIN public.payroll_held_case_line c ON c.tenant_id = x.tenant_id AND c.held_case_id = x.held_case_id
   WHERE x.tenant_id = p_tenant AND x.lot_id = p_lot AND x.source = 'CASE'
$$;
GRANT EXECUTE ON FUNCTION payroll_lot_lines(uuid, uuid) TO bba_app;

-- payroll_posted_line (V20261219050000) with the same three columns at its end (the advances' books check subtracts the recovered advances' credits per
-- account, PayrollAdvanceLedger).
CREATE OR REPLACE VIEW payroll_posted_line WITH (security_invoker = true) AS
SELECT l.tenant_id, l.run_id, NULL::uuid AS lot_id, l.line_no, l.payroll_employee_id, l.concept, l.quantity, l.amount, l.branch_id,
       l.cost_centre_id, l.business_line_id, l.project_id, l.adjust_reason, l.salary_changed,
       l.salary_advance_id, l.salary_advance_number, l.salary_advance_account_id
  FROM payroll_run_line l
  JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id
 WHERE r.status IN ('CERRADA', 'PAGADA') AND (r.entry_id IS NOT NULL OR r.kind = 'ANTICIPO')
UNION ALL
SELECT l.tenant_id, l.run_id, x.lot_id, l.line_no, l.payroll_employee_id, l.concept, l.quantity, l.amount, l.branch_id,
       l.cost_centre_id, l.business_line_id, l.project_id, l.adjust_reason, l.salary_changed,
       l.salary_advance_id, l.salary_advance_number, l.salary_advance_account_id
  FROM payroll_lot_line x
  JOIN payroll_lot t ON t.tenant_id = x.tenant_id AND t.id = x.lot_id
  JOIN payroll_run r ON r.tenant_id = t.tenant_id AND r.id = t.run_id
  JOIN payroll_run_line l ON l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.payroll_employee_id = x.payroll_employee_id
 WHERE t.status = 'PAGADO' AND x.source = 'RUN' AND r.kind <> 'ANTICIPO' AND r.entry_id IS NULL
UNION ALL
SELECT c.tenant_id, t.run_id, x.lot_id, c.line_no, c.payroll_employee_id, c.concept, c.quantity, c.amount, c.branch_id,
       c.cost_centre_id, c.business_line_id, c.project_id, c.adjust_reason, c.salary_changed,
       c.salary_advance_id, c.salary_advance_number, c.salary_advance_account_id
  FROM payroll_lot_line x
  JOIN payroll_lot t ON t.tenant_id = x.tenant_id AND t.id = x.lot_id
  JOIN payroll_held_case_line c ON c.tenant_id = x.tenant_id AND c.held_case_id = x.held_case_id
 WHERE t.status = 'PAGADO' AND x.source = 'CASE';

CREATE OR REPLACE FUNCTION payroll_lot_entry_lines(p_tenant uuid, p_lot uuid, p_provisions boolean)
RETURNS TABLE (role text, account_id uuid, debit bigint, credit bigint, branch_id uuid, cost_centre_id uuid, business_line_id uuid,
               project_id uuid)
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH sums AS (
    SELECT q.concept, q.branch_id, q.cost_centre_id, q.business_line_id, q.project_id, q.salary_advance_account_id, sum(q.amount) AS amount
      FROM public.payroll_lot_lines(p_tenant, p_lot) q
     WHERE p_provisions IS NULL
        OR (q.concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE', 'PROVISION_VACATION')) = p_provisions
     GROUP BY q.concept, q.branch_id, q.cost_centre_id, q.business_line_id, q.project_id, q.salary_advance_account_id),
  debit_role(concept, role) AS (VALUES
    ('SALARIO', 'PAYROLL_SALARIES'), ('AUSENCIA', 'PAYROLL_SALARIES'), ('RELEVO_ORDINARIO', 'PAYROLL_SALARIES'),
    ('HORAS_EXTRA', 'PAYROLL_SALARIES'), ('HORAS_DOBLES', 'PAYROLL_SALARIES'), ('AJUSTE', 'PAYROLL_SALARIES'),
    ('VACACION', 'PROVISION_VACATION'), ('BONIFICACION', 'PAYROLL_INCENTIVE_BONUS'), ('COMISION', 'PAYROLL_COMMISSIONS'),
    ('BONO_EXTRA', 'PAYROLL_INCENTIVE_BONUS'), ('INCENTIVO_PRODUCTIVIDAD', 'PAYROLL_INCENTIVE_BONUS'),
    ('AGUINALDO_PAGO', 'PROVISION_AGUINALDO'), ('BONO14_PAGO', 'PROVISION_BONO14'),
    ('IGSS_PATRONAL', 'PAYROLL_EMPLOYER_CONTRIBUTIONS'), ('INTECAP', 'PAYROLL_EMPLOYER_CONTRIBUTIONS'),
    ('IRTRA', 'PAYROLL_EMPLOYER_CONTRIBUTIONS'), ('PROVISION_AGUINALDO', 'PAYROLL_AGUINALDO'),
    ('PROVISION_BONO14', 'PAYROLL_BONO14'), ('PROVISION_SEVERANCE', 'PAYROLL_SEVERANCE'), ('PROVISION_VACATION', 'PAYROLL_VACATION')),
  credit_role(concept, role) AS (VALUES
    ('IGSS_LABORAL', 'IGSS_EMPLOYEE_PAYABLE'), ('ISR', 'ISR_SALARIES_WITHHELD'), ('IGSS_PATRONAL', 'IGSS_EMPLOYER_PAYABLE'),
    ('INTECAP', 'IGSS_EMPLOYER_PAYABLE'), ('IRTRA', 'IRTRA_PAYABLE'), ('PROVISION_AGUINALDO', 'PROVISION_AGUINALDO'),
    ('PROVISION_BONO14', 'PROVISION_BONO14'), ('PROVISION_SEVERANCE', 'PROVISION_SEVERANCE'),
    ('PROVISION_VACATION', 'PROVISION_VACATION'), ('ANTICIPO_APLICADO', 'PAYROLL_ADVANCES'), ('PRESTAMO_ABONO', 'EMPLOYEE_LOANS'),
    ('CUOTA_ASOCIACION', 'ASSOCIATION_FEES_PAYABLE'), ('RETENCION_JUDICIAL', 'JUDICIAL_WITHHOLDINGS_PAYABLE')),
  parts AS (
    -- BR-PRL-036: the application netted (-A) takes from the debit of the payment line on the same role and dimensions.
    SELECT CASE WHEN (SELECT r.kind FROM public.payroll_lot t JOIN public.payroll_run r ON r.tenant_id = t.tenant_id AND r.id = t.run_id
                       WHERE t.tenant_id = p_tenant AND t.id = p_lot) = 'BONO14' THEN 'PROVISION_BONO14' ELSE 'PROVISION_AGUINALDO' END AS role,
           false AS is_credit, s.branch_id, s.cost_centre_id, s.business_line_id, s.project_id, s.amount, NULL::uuid AS account_id
      FROM sums s WHERE s.concept = 'APLICACION_NETEADA'
    UNION ALL
    SELECT d.role, false, s.branch_id, s.cost_centre_id, s.business_line_id, s.project_id, s.amount, NULL::uuid
      FROM sums s JOIN debit_role d ON d.concept = s.concept
    UNION ALL
    SELECT c.role, true, s.branch_id, s.cost_centre_id, s.business_line_id, NULL::uuid, s.amount, NULL::uuid
      FROM sums s JOIN credit_role c ON c.concept = s.concept
    UNION ALL
    -- RUN-4 (BR-PRL-059): the salary advance recovered clears the account its payment debited, the one stored with the advance (not a role).
    SELECT 'SALARY_ADVANCES', true, s.branch_id, s.cost_centre_id, s.business_line_id, NULL::uuid, s.amount, s.salary_advance_account_id
      FROM sums s WHERE s.concept = 'ANTICIPO_EXTRAORDINARIO'
    UNION ALL
    SELECT 'SALARIES_PAYABLE', true, s.branch_id, s.cost_centre_id, s.business_line_id, NULL::uuid,
           CASE WHEN s.concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION', 'BONIFICACION',
                                   'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'AGUINALDO_PAGO', 'BONO14_PAGO',
                                   'APLICACION_NETEADA', 'AJUSTE', 'ANTICIPO') THEN s.amount
                WHEN s.concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO', 'PRESTAMO_ABONO', 'CUOTA_ASOCIACION',
                                   'RETENCION_JUDICIAL', 'ANTICIPO_EXTRAORDINARIO') THEN -s.amount
                ELSE 0 END, NULL::uuid
      FROM sums s),
  total AS (
    SELECT p.role, p.is_credit, p.branch_id, p.cost_centre_id, p.business_line_id, p.project_id, p.account_id, sum(p.amount) AS amount
      FROM parts p GROUP BY p.role, p.is_credit, p.branch_id, p.cost_centre_id, p.business_line_id, p.project_id, p.account_id
    HAVING sum(p.amount) <> 0)
  SELECT t.role, coalesce(t.account_id, cut.advance_account_id, a.account_id),
         CASE WHEN t.is_credit THEN 0 ELSE t.amount END, CASE WHEN t.is_credit THEN t.amount ELSE 0 END,
         t.branch_id, t.cost_centre_id, t.business_line_id, t.project_id
    FROM total t
    LEFT JOIN public.system_account a ON a.tenant_id = p_tenant AND a.role = t.role
    -- RUN-2 (BR-PRL-055): the settlement credits the account its advance's cut chose (the role's, for an advance with none).
    LEFT JOIN LATERAL (SELECT d.advance_account_id
                         FROM public.payroll_lot l
                         JOIN public.payroll_run s ON s.tenant_id = l.tenant_id AND s.id = l.run_id
                         JOIN public.payroll_run d ON d.tenant_id = s.tenant_id AND d.id = s.advance_run_id
                        WHERE l.tenant_id = p_tenant AND l.id = p_lot) cut ON t.role = 'PAYROLL_ADVANCES' AND t.is_credit
   ORDER BY t.is_credit,
            array_position(ARRAY['PAYROLL_SALARIES', 'PAYROLL_COMMISSIONS', 'PAYROLL_INCENTIVE_BONUS', 'PAYROLL_EMPLOYER_CONTRIBUTIONS',
                                 'PAYROLL_AGUINALDO', 'PAYROLL_BONO14', 'PAYROLL_SEVERANCE', 'PAYROLL_VACATION', 'PROVISION_AGUINALDO',
                                 'PROVISION_BONO14', 'PROVISION_VACATION', 'SALARIES_PAYABLE', 'IGSS_EMPLOYEE_PAYABLE',
                                 'ISR_SALARIES_WITHHELD', 'IGSS_EMPLOYER_PAYABLE', 'IRTRA_PAYABLE', 'PROVISION_SEVERANCE',
                                 'PAYROLL_ADVANCES', 'EMPLOYEE_LOANS', 'ASSOCIATION_FEES_PAYABLE', 'JUDICIAL_WITHHOLDINGS_PAYABLE', 'SALARY_ADVANCES'], t.role),
            t.branch_id NULLS FIRST, t.cost_centre_id NULLS FIRST, t.business_line_id NULLS FIRST, t.project_id NULLS FIRST,
            t.account_id NULLS FIRST
$$;


CREATE OR REPLACE FUNCTION payroll_payment_agrees(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y      record;
  r      record;
  bank   uuid;
  s      record;
  expect bigint[];
  l      record;
  lotnet bigint;
  got    bigint[];
BEGIN
  SELECT * INTO y FROM public.payroll_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment %: an entry of a payroll payment needs its payment (BR-JRN-014)', p_payment
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, kind, status, net, period_end INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = y.run_id;
  IF y.lot_id IS NOT NULL THEN
    SELECT t.number, t.amount, t.status INTO l FROM public.payroll_lot t WHERE t.tenant_id = y.tenant_id AND t.id = y.lot_id;
    IF NOT FOUND OR y.amount <> l.amount OR y.amount <= 0 OR (r.kind = 'ANTICIPO' AND y.transfer_amount <> y.amount)
       OR (y.status = 'PAGADO' AND (l.status <> 'PAGADO' OR r.status NOT IN ('APROBADA', 'PAGADA'))) THEN
      RAISE EXCEPTION 'payroll_payment of %: the lot''s whole amount, its lot PAGADO while it stands (BR-PRL-033, BR-PRL-051)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF y.lot_id IS NOT NULL AND r.kind <> 'ANTICIPO' THEN
    -- T-PRL-RUN RUN-1: the payment's entry is the lot's NOM, a PL of document PAYROLL_PAYMENT (BR-PRL-031); the lot's PROV is on the lot.
    IF NOT EXISTS (
         SELECT 1 FROM public.journal_entry e
          WHERE e.tenant_id = y.tenant_id AND e.id = y.entry_id AND e.origin = 'PAYROLL' AND e.type = 'PL'
            AND e.document_type = 'PAYROLL_PAYMENT' AND e.document_id = y.id AND e.document_purpose = 'MAIN'
            AND e.reference = l.number AND e.partner_id IS NULL AND e.document_date = r.period_end
            AND e.status = CASE y.status WHEN 'ANULADO' THEN 'VOIDED' ELSE 'POSTED' END) THEN
      RAISE EXCEPTION 'payroll_payment of %: its entry must be the lot''s NOM, a PL referencing the lot, dated the run''s period end, posted while the payment stands and voided once annulled (BR-PRL-031, BR-JRN-014)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
    SELECT ledger_account_id INTO bank FROM public.bank_account WHERE tenant_id = y.tenant_id AND id = y.bank_account_id;
    SELECT coalesce(array_agg(v ORDER BY v), '{}') INTO expect
      FROM (SELECT y.transfer_amount AS v WHERE y.transfer_amount > 0
            UNION ALL
            SELECT c.amount FROM public.payroll_payment_cheque c WHERE c.tenant_id = y.tenant_id AND c.payment_id = y.id) x;
    SELECT coalesce(array_agg(credit ORDER BY credit), '{}') INTO got
      FROM public.journal_entry_line
     WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id AND credit > 0 AND debit = 0 AND account_id = bank AND branch_id IS NULL
       AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL;
    IF expect IS DISTINCT FROM got OR (SELECT coalesce(sum(v), 0) FROM unnest(got) v) <> y.amount THEN
      RAISE EXCEPTION 'payroll_payment of %: one credit line on the bank account for the transfer total and one for each cheque, the lot''s whole amount (BR-PRL-033, BR-TRE-011)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
    -- Every line of the NOM is what the lot's own lines yield (payroll_lot_entry_lines, the one home): its debits and credits, account and
    -- every dimension, and nothing else but the bank's credits above.
    IF NOT public.payroll_lot_entry_matches(y.tenant_id, y.entry_id, y.lot_id, false, bank, expect) THEN
      RAISE EXCEPTION 'payroll_payment of %: the lines of its entry are the lot''s NOM: the earnings, the employer''s cost and the withholdings of the lot''s lines, with the net credited to the bank (BR-PRL-031, BR-PRL-041)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
    -- The lot's amount is its lines' net: the gross concepts less the worker's IGSS, the ISR, the advance netted, the loan's instalment and the fee.
    SELECT coalesce(sum(CASE WHEN q.concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                                 'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO',
                                                 'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'APLICACION_NETEADA') THEN q.amount
                                WHEN q.concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO', 'PRESTAMO_ABONO', 'CUOTA_ASOCIACION',
                                       'RETENCION_JUDICIAL', 'ANTICIPO_EXTRAORDINARIO') THEN -q.amount
                                ELSE 0 END), 0)
      INTO lotnet FROM public.payroll_lot_lines(y.tenant_id, y.lot_id) q;
    IF lotnet <> y.amount THEN
      RAISE EXCEPTION 'payroll_payment of %: the lot''s amount is the net of its lines (BR-PRL-033, BR-PRL-051)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.payroll_run_payment_agrees(y.tenant_id, y.run_id);
    RETURN;
  END IF;
  IF y.lot_id IS NOT NULL THEN
    NULL; -- an advance's lot: the amount and the lot were proved above; its EG is proved as an advance's below, on the lot's lines
  ELSIF y.amount <> r.net OR (y.status = 'PAGADO' AND r.status <> 'PAGADA') OR (r.kind = 'ANTICIPO' AND y.transfer_amount <> y.amount) THEN
    RAISE EXCEPTION 'payroll_payment of %: the run''s whole net, and its run PAGADA while it stands (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = y.tenant_id AND e.id = y.entry_id AND e.origin = 'PAYROLL' AND e.type = 'EG'
          AND e.document_type = 'PAYROLL_PAYMENT' AND e.document_id = y.id AND e.document_purpose = 'MAIN'
          AND e.document_date = y.payment_date AND e.reference = r.number AND e.total = y.amount AND e.partner_id IS NULL
          AND e.status = CASE y.status WHEN 'ANULADO' THEN 'VOIDED' ELSE 'POSTED' END) THEN
    RAISE EXCEPTION 'payroll_payment of %: its entry must be its own EG, dated the payment''s date, of the net, posted while the payment stands and voided once annulled (BR-PRL-033, BR-JRN-014)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT ledger_account_id INTO bank FROM public.bank_account WHERE tenant_id = y.tenant_id AND id = y.bank_account_id;
  SELECT count(*) AS n,
         count(*) FILTER (WHERE credit > 0 AND debit = 0 AND account_id = bank AND branch_id IS NULL
                           AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL) AS bank_lines,
         count(*) FILTER (WHERE debit > 0 AND credit = 0 AND project_id IS NULL) AS debit_lines,
         coalesce(sum(debit), 0) AS debits, coalesce(sum(credit), 0) AS credits,
         count(DISTINCT account_id) FILTER (WHERE debit > 0) AS debit_accounts
    INTO s
    FROM public.journal_entry_line WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id;
  IF s.n <> s.bank_lines + s.debit_lines OR s.debit_accounts <> 1 OR s.debits <> y.amount OR s.credits <> y.amount THEN
    RAISE EXCEPTION 'payroll_payment of %: credits on the bank account''s ledger account with no dimension, and debits on one account with no project (BR-PRL-033)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The bank's credit lines are one for the transfer total (when above 0) and one per cheque, each its own amount, so each bank
  -- movement is one book item (BR-TRE-011): the sorted amounts of the two sides are the same.
  SELECT coalesce(array_agg(v ORDER BY v), '{}') INTO expect
    FROM (SELECT y.transfer_amount AS v WHERE y.transfer_amount > 0
          UNION ALL
          SELECT c.amount FROM public.payroll_payment_cheque c WHERE c.tenant_id = y.tenant_id AND c.payment_id = y.id) x;
  SELECT coalesce(array_agg(credit ORDER BY credit), '{}') INTO got
    FROM public.journal_entry_line
   WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id AND credit > 0 AND debit = 0 AND account_id = bank AND branch_id IS NULL
     AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL;
  IF expect IS DISTINCT FROM got THEN
    RAISE EXCEPTION 'payroll_payment of %: one credit line on the bank account for the transfer total and one for each cheque (BR-PRL-033, BR-TRE-011)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The debits carry the dimensions the run's own lines do, each for the net of the lines there: gross concepts less the worker's IGSS,
  -- the ISR, the advance netted, the loan's instalment and the fee (the run's entry credited SALARIES_PAYABLE so).
  IF EXISTS (
       WITH run_net AS MATERIALIZED (
          SELECT branch_id, cost_centre_id AS cost_center_id, business_line_id,
                 sum(CASE WHEN concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO',
                                           'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'APLICACION_NETEADA') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO',
                                           'PRESTAMO_ABONO', 'CUOTA_ASOCIACION', 'RETENCION_JUDICIAL', 'ANTICIPO_EXTRAORDINARIO') THEN -amount ELSE 0 END) AS net
            FROM (SELECT concept, amount, branch_id, cost_centre_id, business_line_id FROM public.payroll_lot_lines(y.tenant_id, y.lot_id)
                   WHERE y.lot_id IS NOT NULL
                  UNION ALL
                  SELECT concept, amount, branch_id, cost_centre_id, business_line_id FROM public.payroll_run_line
                   WHERE tenant_id = y.tenant_id AND run_id = y.run_id AND y.lot_id IS NULL) q
           GROUP BY branch_id, cost_centre_id, business_line_id),
       paid AS MATERIALIZED (
          SELECT branch_id, cost_center_id, business_line_id, sum(debit) AS net FROM public.journal_entry_line
           WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id AND debit > 0
           GROUP BY branch_id, cost_center_id, business_line_id)
       SELECT 1 FROM run_net a
        WHERE a.net <> 0 AND NOT EXISTS (SELECT 1 FROM paid p WHERE p.branch_id IS NOT DISTINCT FROM a.branch_id
                                           AND p.cost_center_id IS NOT DISTINCT FROM a.cost_center_id
                                           AND p.business_line_id IS NOT DISTINCT FROM a.business_line_id AND p.net = a.net)
       UNION ALL
       SELECT 1 FROM paid p
        WHERE NOT EXISTS (SELECT 1 FROM run_net a WHERE a.net <> 0 AND p.branch_id IS NOT DISTINCT FROM a.branch_id
                                           AND p.cost_center_id IS NOT DISTINCT FROM a.cost_center_id
                                           AND p.business_line_id IS NOT DISTINCT FROM a.business_line_id AND p.net = a.net)) THEN
    RAISE EXCEPTION 'payroll_payment of %: its debit lines are the run''s net per branch, cost centre and business line (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;

  -- The run's side, whichever row moved: a payment voided with its entry while its run stays PAGADA leaves the run unpaid in fact
  -- (db-reviewer 2026-12-12). The run's own check (PAGADA exactly while one live payment stands) is the same function.
  PERFORM public.payroll_run_payment_agrees(y.tenant_id, y.run_id);
END
$$;


CREATE OR REPLACE FUNCTION payroll_payment_cheques_agree(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y       record;
  r       record;
  cheques bigint;
BEGIN
  SELECT * INTO y FROM public.payroll_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment_cheque: its payment % does not exist', p_payment USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, kind INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = y.run_id;
  SELECT coalesce(sum(amount), 0) INTO cheques FROM public.payroll_payment_cheque WHERE tenant_id = p_tenant AND payment_id = p_payment;
  IF y.lot_id IS NOT NULL THEN
    -- A lot's payment (BR-PRL-033, BR-PRL-051): the amount is the transfer plus the cheques; the transfer is what the lines paid by transfer
    -- hold; one cheque for each line paid by cheque, of that line's net.
    IF y.amount <> y.transfer_amount + cheques OR (r.kind = 'ANTICIPO' AND cheques <> 0)
       OR y.transfer_amount <> (SELECT coalesce(sum(x.net), 0) FROM public.payroll_lot_line x
                                 WHERE x.tenant_id = p_tenant AND x.lot_id = y.lot_id AND x.method = 'TRANSFERENCIA') THEN
      RAISE EXCEPTION 'payroll_payment of %: its amount is the transfer plus its cheques, the transfer being the lot''s lines paid by transfer (BR-PRL-033)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (
         SELECT 1 FROM public.payroll_payment_cheque c
          WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment
            AND NOT EXISTS (SELECT 1 FROM public.payroll_lot_line x WHERE x.tenant_id = p_tenant AND x.lot_id = y.lot_id
                             AND x.payroll_employee_id = c.payroll_employee_id AND x.method = 'CHEQUE' AND x.net = c.amount)
         UNION ALL
         SELECT 1 FROM public.payroll_lot_line x
          WHERE x.tenant_id = p_tenant AND x.lot_id = y.lot_id AND x.method = 'CHEQUE' AND x.net > 0
            AND NOT EXISTS (SELECT 1 FROM public.payroll_payment_cheque c
                             WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment AND c.payroll_employee_id = x.payroll_employee_id)) THEN
      RAISE EXCEPTION 'payroll_payment of %: one cheque for each line of the lot paid by cheque, of its net (BR-PRL-033)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF y.amount <> y.transfer_amount + cheques OR (r.kind = 'ANTICIPO' AND cheques <> 0) THEN
    RAISE EXCEPTION 'payroll_payment of %: its amount is the transfer plus its cheques, an advance having none (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       WITH emp_net AS MATERIALIZED (
          SELECT payroll_employee_id,
                 sum(CASE WHEN concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO',
                                           'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'APLICACION_NETEADA') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO',
                                           'PRESTAMO_ABONO', 'CUOTA_ASOCIACION', 'RETENCION_JUDICIAL', 'ANTICIPO_EXTRAORDINARIO') THEN -amount ELSE 0 END) AS net
            FROM public.payroll_run_line WHERE tenant_id = p_tenant AND run_id = y.run_id GROUP BY payroll_employee_id)
       SELECT 1 FROM public.payroll_payment_cheque c
        WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment
          AND NOT EXISTS (SELECT 1 FROM emp_net n WHERE n.payroll_employee_id = c.payroll_employee_id AND n.net = c.amount)
       UNION ALL
       SELECT 1 FROM emp_net n
         JOIN public.payroll_employee pe ON pe.tenant_id = p_tenant AND pe.id = n.payroll_employee_id
        WHERE pe.payment_method = 'CHEQUE' AND n.net <> 0 AND r.kind <> 'ANTICIPO'
          AND NOT EXISTS (SELECT 1 FROM public.payroll_payment_cheque c
                           WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment AND c.payroll_employee_id = n.payroll_employee_id)) THEN
    RAISE EXCEPTION 'payroll_payment of %: one cheque for each employee paid by cheque, of his net on the run (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;


CREATE OR REPLACE FUNCTION payroll_lot_agrees(p_tenant uuid, p_lot uuid, p_entries boolean DEFAULT true) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  t record;
  s bigint;
BEGIN
  SELECT * INTO t FROM public.payroll_lot WHERE tenant_id = p_tenant AND id = p_lot;
  IF NOT FOUND THEN
    RETURN;
  END IF;
  SELECT coalesce(sum(net), 0) INTO s FROM public.payroll_lot_line WHERE tenant_id = p_tenant AND lot_id = p_lot;
  IF t.amount <> s THEN
    RAISE EXCEPTION 'payroll_lot %: its amount is the sum of its lines (BR-PRL-051)', t.number USING ERRCODE = 'check_violation';
  END IF;
  -- Each line's net is what its employee's lines come to: the gross concepts less the worker's IGSS, the ISR, the advance netted, the loan's
  -- instalment and the fee (the run's, or the released case's own lines).
  -- One pass over the lot's lines (the proof runs once per line at commit, so each pass is linear, not a call for every line).
  IF EXISTS (
       WITH nets AS MATERIALIZED (
          SELECT q.payroll_employee_id,
                 sum(CASE WHEN q.concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                             'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO', 'COMISION',
                                             'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'APLICACION_NETEADA') THEN q.amount
                          WHEN q.concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO', 'PRESTAMO_ABONO', 'CUOTA_ASOCIACION', 'RETENCION_JUDICIAL',
                                           'ANTICIPO_EXTRAORDINARIO')
                          THEN -q.amount ELSE 0 END) AS net
            FROM public.payroll_lot_lines(p_tenant, p_lot) q GROUP BY q.payroll_employee_id)
       SELECT 1 FROM public.payroll_lot_line x LEFT JOIN nets n ON n.payroll_employee_id = x.payroll_employee_id
        WHERE x.tenant_id = p_tenant AND x.lot_id = p_lot AND x.net <> coalesce(n.net, 0)) THEN
    RAISE EXCEPTION 'payroll_lot %: each line''s net is its employee''s lines'' net (BR-PRL-051)', t.number USING ERRCODE = 'check_violation';
  END IF;
  -- RUN-4 (BR-PRL-059): a recovered salary advance, in the run's own line or in a released case's, is the advance of purchasing's row (kind SUELDO,
  -- its amount, number and account) and the run holds a decision to discount it that stands. The case lines are written by the accountant and
  -- nothing else proves their account, which the lot's entry credits.
  -- A dropped lot (a voided run's) keeps its lines but no decision: the void releases them in the same transaction.
  IF t.status <> 'ANULADO' AND EXISTS (
       SELECT 1 FROM public.payroll_lot_lines(p_tenant, p_lot) q
        WHERE q.concept = 'ANTICIPO_EXTRAORDINARIO'
          AND (NOT EXISTS (SELECT 1 FROM public.advance v JOIN public.payroll_employee pe ON pe.tenant_id = v.tenant_id
                                                            AND pe.id = q.payroll_employee_id AND pe.employee_id = v.employee_id
                            WHERE v.tenant_id = p_tenant AND v.id = q.salary_advance_id AND v.kind = 'SUELDO' AND v.amount = q.amount
                              AND v.number = q.salary_advance_number AND v.account_id = q.salary_advance_account_id)
               OR NOT EXISTS (SELECT 1 FROM public.salary_advance_decision d
                               WHERE d.tenant_id = p_tenant AND d.payroll_run_id = t.run_id AND d.advance_id = q.salary_advance_id
                                 AND d.decision = 'DESCONTAR' AND d.status <> 'LIBERADA'))) THEN
    RAISE EXCEPTION 'payroll_lot %: a recovered salary advance is the advance itself and a decision of the run discounts it (BR-PRL-059)', t.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- ... and the other way: every live DESCONTAR decision of the run on the advances of a lot's employee has exactly one line in the lot, so no
  -- payment settles an advance (the seam's settle works by employee) that the lot did not recover (a held case's lines omit one, or repeat one).
  IF t.status <> 'ANULADO' AND EXISTS (
       SELECT 1 FROM public.payroll_lot_line x
         JOIN public.payroll_employee pe ON pe.tenant_id = x.tenant_id AND pe.id = x.payroll_employee_id
         JOIN public.advance av ON av.tenant_id = pe.tenant_id AND av.employee_id = pe.employee_id
         JOIN public.salary_advance_decision d ON d.tenant_id = av.tenant_id AND d.advance_id = av.id
        WHERE x.tenant_id = p_tenant AND x.lot_id = p_lot AND d.payroll_run_id = t.run_id AND d.decision = 'DESCONTAR' AND d.status <> 'LIBERADA'
          AND (SELECT count(*) FROM public.payroll_lot_lines(p_tenant, p_lot) q
                WHERE q.concept = 'ANTICIPO_EXTRAORDINARIO' AND q.salary_advance_id = av.id) <> 1) THEN
    RAISE EXCEPTION 'payroll_lot %: each live discount of a salary advance of its employees has exactly one line in the lot (BR-PRL-059)', t.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF (t.status = 'PAGADO' AND t.amount > 0) <> EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = p_tenant AND y.lot_id = p_lot
                                                       AND y.status = 'PAGADO') THEN
    RAISE EXCEPTION 'payroll_lot %: PAGADO exactly while its live payment stands (a zero lot has none) (BR-PRL-033)', t.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- The line trigger fires once per line: the lot-row and journal triggers prove the entries, so it skips them (a zero lot has many lines).
  IF p_entries THEN
    PERFORM public.payroll_lot_entry_agrees(t.tenant_id, t.id);
  END IF;
  PERFORM public.payroll_run_payment_agrees(t.tenant_id, t.run_id);
END
$$;

-- ---- the decision guard, restated (T-TRE's V20261219061700, whole) --------------------------------------------------------------------
-- The one addition is the release clause marked RUN-4; every other clause is T-TRE's text. CREATE OR REPLACE keeps its trigger and grants.
CREATE OR REPLACE FUNCTION salary_advance_decision_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a  record;
  r  record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'VIGENTE' OR NEW.version <> 1 OR NEW.entry_id IS NOT NULL OR NEW.released_at IS NOT NULL THEN
      RAISE EXCEPTION 'salary_advance_decision: inserted VIGENTE at version 1, with no entry and no release (BR-PAY-054)'
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT kind, status INTO a FROM public.advance WHERE tenant_id = NEW.tenant_id AND id = NEW.advance_id;
    IF a.kind IS DISTINCT FROM 'SUELDO' OR a.status IS DISTINCT FROM 'PAGADO' THEN
      RAISE EXCEPTION 'salary_advance_decision: a decision is taken on a paid salary advance (BR-PAY-054)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- The run held FOR SHARE (payroll has it already when it decides): it cannot leave BORRADOR under this insert.
    SELECT number, status INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.payroll_run_id FOR SHARE;
    IF r.status IS DISTINCT FROM 'BORRADOR' OR r.number IS DISTINCT FROM NEW.run_number THEN
      RAISE EXCEPTION 'salary_advance_decision: a decision is taken in a draft run, under its own number (BR-PAY-054)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (to_jsonb(NEW) - ARRAY['decision', 'reason', 'status', 'entry_id', 'decided_by', 'decided_at', 'released_by', 'released_at',
                            'settled_by', 'settled_at', 'updated_at', 'updated_by', 'version'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['decision', 'reason', 'status', 'entry_id', 'decided_by', 'decided_at', 'released_by',
                                             'released_at', 'settled_by', 'settled_at', 'updated_at', 'updated_by', 'version']) THEN
    RAISE EXCEPTION 'salary_advance_decision: only the decision, its state and the update trace change (BR-PAY-054)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'salary_advance_decision: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'VIGENTE' AND NEW.status = 'VIGENTE' THEN
    -- Payroll changes its mind inside the draft run: DESCONTAR <-> DIFERIR, the reason following (salary_advance_decision_reason_for_ck).
    IF NEW.decision = OLD.decision AND NEW.reason IS NOT DISTINCT FROM OLD.reason THEN
      RAISE EXCEPTION 'salary_advance_decision: a change of a live decision changes it (BR-PAY-054)' USING ERRCODE = 'check_violation';
    END IF;
    -- ... and only while the run is still a draft under the number the decision names (held FOR SHARE, as the insert does).
    SELECT number, status INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.payroll_run_id FOR SHARE;
    IF r.status IS DISTINCT FROM 'BORRADOR' OR r.number IS DISTINCT FROM NEW.run_number THEN
      RAISE EXCEPTION 'salary_advance_decision: a live decision is changed in a draft run only (BR-PAY-054)' USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'VIGENTE' AND NEW.status IN ('LIBERADA', 'LIQUIDADA')
        OR OLD.status = 'LIQUIDADA' AND NEW.status = 'VIGENTE' THEN
    IF NEW.decision <> OLD.decision OR NEW.reason IS DISTINCT FROM OLD.reason THEN
      RAISE EXCEPTION 'salary_advance_decision: a release or a settlement keeps the decision (BR-PAY-054)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- RUN-4 (BR-PRL-059): a DESCONTAR decision is a claim on the advance; it is released only while its run is a draft (payroll replaces the run's
    -- set), discarded or voided. A DIFERIR row is a record, not a claim: settle releases a run's deferrals of the paid employees at any status.
    IF OLD.status = 'VIGENTE' AND NEW.status = 'LIBERADA' AND OLD.decision = 'DESCONTAR' THEN
      SELECT number, status INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.payroll_run_id FOR SHARE;
      -- ... or when a held case of the run, answered and released as RETIRAR_ALTA, took the advance's employee off the payroll.
      IF (r.status IS NULL OR r.status NOT IN ('BORRADOR', 'DESCARTADA', 'ANULADA'))
         AND NOT EXISTS (SELECT 1 FROM public.payroll_held_case hc
                           JOIN public.payroll_employee pe ON pe.tenant_id = hc.tenant_id AND pe.id = hc.payroll_employee_id
                           JOIN public.advance av ON av.tenant_id = hc.tenant_id AND av.employee_id = pe.employee_id
                          WHERE hc.tenant_id = NEW.tenant_id AND hc.run_id = NEW.payroll_run_id AND av.id = NEW.advance_id
                            AND hc.removed_at IS NULL AND hc.stage = 'RESUELTA' AND hc.outcome = 'RETIRAR_ALTA') THEN
        RAISE EXCEPTION 'salary_advance_decision: a discount is released while its run is a draft, discarded or voided, or its employee''s Alta was withdrawn by a held case (BR-PRL-059)'
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  ELSE
    RAISE EXCEPTION 'salary_advance_decision: % to % is not a transition of BR-PAY-054', OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- a withdrawn Alta leaves no claim (BR-PRL-059; db-reviewer 2026-12-20) ---------------------------------------------------------------
-- The release of a held case answered RETIRAR_ALTA frees the employee's decisions in the same transaction (the application, through
-- SalaryAdvances.releaseEmployees). This proves it at commit: a case RESUELTA as RETIRAR_ALTA leaves no live DESCONTAR decision of its run on an
-- advance of its employee, so no claim stays on an advance that nothing will recover.
CREATE FUNCTION payroll_held_case_withdrawn_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM public.payroll_employee pe
               JOIN public.advance av ON av.tenant_id = pe.tenant_id AND av.employee_id = pe.employee_id
               JOIN public.salary_advance_decision d ON d.tenant_id = av.tenant_id AND d.advance_id = av.id
              WHERE pe.tenant_id = NEW.tenant_id AND pe.id = NEW.payroll_employee_id AND d.payroll_run_id = NEW.run_id
                AND d.decision = 'DESCONTAR' AND d.status <> 'LIBERADA') THEN
    RAISE EXCEPTION 'payroll_held_case %: a withdrawn Alta leaves no live discount of a salary advance in the run (BR-PRL-059)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;
REVOKE EXECUTE ON FUNCTION payroll_held_case_withdrawn_check() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION payroll_held_case_withdrawn_check() TO bba_app;

CREATE CONSTRAINT TRIGGER payroll_held_case_withdrawn_tg AFTER INSERT OR UPDATE ON payroll_held_case
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.stage = 'RESUELTA' AND NEW.outcome = 'RETIRAR_ALTA')
  EXECUTE FUNCTION payroll_held_case_withdrawn_check();
