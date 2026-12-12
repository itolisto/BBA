-- Employee advances and the expense report, slice 14c-2 (2026-12-12; gap G-21; R-5 B, c-78 b, N-11 a, decision 17 of the 14-rest list,
-- taken under the user's standing decision of 2026-12-11). Owning module: purchasing. Implements: UC-PAY-041..046 (an expense report:
-- list, see, submit, approve, reject, void), UC-PAY-029 and UC-PAY-006..009 as revised (an employee advance, an employee as payee),
-- UC-PAY-003 as revised (any supplier's invoice applies an employee advance, whole); BR-PAY-044, BR-PAY-045, BR-PAY-047, BR-PAY-032,
-- BR-APR-002, BR-APR-007, BR-JRN-014, BR-JRN-015. After V20261212000000__reg_v231_codes (the subject EXPENSE_REPORT with one step, the
-- document EXPENSE_REPORT under origin PURCHASING and type CO: none restated here), V20261211120000__sup_employee and
-- V20261211160200__pay_advance (the advance's EMPLEADO kind, its employee_id and its LIQUIDADO status, built there, used here).
--
-- 1. supplier_payment: payee_kind (SUPPLIER, EMPLOYEE) with supplier_id nullable and a new employee_id, exactly one. An employee payment
--    holds ANTICIPO (of an EMPLEADO advance of that employee) and AJUSTE lines only (supplier_payment_lines_agree, restated whole from
--    V20261213050000), needs the employee ACTIVO and, for ACH and ELECTRONICO, bank details that are verified
--    (supplier_payment_insert_check, restated whole from V20261212020000); its payee fingerprint is the application's. The guard freezes
--    every column it does not name, so supplier_payment_guard is not restated; supplier_payment_entry_agrees is not restated either:
--    an ANTICIPO line's debit already reads the advance's account and branch, and an employee payment has no ISR credit, note or offset
--    (the lines check refuses them), so the entry agreement is payee-neutral. supplier_balance_write and supplier_balance_drift
--    (restated whole from V20261213050000, the definer's clauses kept) ignore an employee payment.
-- 2. expense_report and expense_report_line: the settlement of an employee advance (GAS-YYYY-NNNNNN, BR-NUM-002 as widened). Submitted
--    PENDIENTE_APROBACION in a one-step EXPENSE_REPORT round, CONTABILIZADO when another person approves it (type CO, origin PURCHASING,
--    document EXPENSE_REPORT: Dr each receipt line's account with its dimensions, Cr the advance's account for the total), RECHAZADO when
--    rejected, ANULADO when a person other than its submitter voids it. A report with no receipt lines has total 0 and posts no entry: it
--    only settles an advance that invoices and refunds emptied. One live report per advance (a partial unique index).
-- 3. The advance's own checks, restated whole from their newest text: advance_guard (V20261211160200: PAGADO to LIQUIDADO for an employee
--    advance and back), advance_balance and advance_agrees and advance_refund_agrees (V20261211200000: a posted report's receipts leave the
--    balance; LIQUIDADO exactly while one posted report names the advance at balance 0; an invoice of any supplier may apply an employee
--    advance, whole; a refund may return one), supplier_invoice_advance_applies (V20261211180000: whole invoice only for an employee advance).
-- 4. expense_report_agrees, the report's agreement at commit (its lines, its entry, its advance), run by the report's deferred trigger,
--    its lines' and the journal's (document pattern of db/CLAUDE.md).
--
-- Lock order (UseCase-PAY.md, "The payments' lock order"): a payment locks its sources, then its invoices, then its party (the supplier,
-- or the employee in its place), then its advances; a report's approve, reject and void lock the report, then the advance, then the
-- posting; an invoice applying an employee advance locks its supplier, then the advance. expense_report_agrees reads the report and
-- advance_agrees takes the advance FOR NO KEY UPDATE after it, so no path takes the report after the advance.
-- RLS and FORCE on both tables. The grants name the columns the application writes. No new definer function, no backfill.

-- ---- 1. the payment's payee --------------------------------------------------------------------------------------------------------

ALTER TABLE supplier_payment ALTER COLUMN supplier_id DROP NOT NULL;
ALTER TABLE supplier_payment
  ADD COLUMN payee_kind text NOT NULL DEFAULT 'SUPPLIER' CONSTRAINT supplier_payment_payee_kind_ck CHECK (payee_kind IN ('SUPPLIER', 'EMPLOYEE')),
  ADD COLUMN employee_id uuid,
  ADD CONSTRAINT supplier_payment_payee_ck CHECK (
    (payee_kind = 'SUPPLIER' AND supplier_id IS NOT NULL AND employee_id IS NULL)
    OR (payee_kind = 'EMPLOYEE' AND employee_id IS NOT NULL AND supplier_id IS NULL)),
  ADD CONSTRAINT supplier_payment_employee_fk FOREIGN KEY (tenant_id, employee_id) REFERENCES employee (tenant_id, id);
CREATE INDEX supplier_payment_employee_idx ON supplier_payment (tenant_id, employee_id, payment_date, number) WHERE employee_id IS NOT NULL;
GRANT INSERT (payee_kind, employee_id) ON supplier_payment TO bba_app;


-- ---- 2. the expense report ---------------------------------------------------------------------------------------------------------

CREATE TABLE expense_report (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  -- BR-NUM-002 as widened: GAS-YYYY-NNNNNN, the year of its date (GAS numbers the report, there is no LIQ, R-3 a).
  number            text        COLLATE "C" NOT NULL CONSTRAINT expense_report_number_ck CHECK (number ~ '^GAS-[0-9]{4}-[0-9]{6,}$'),
  -- 14c-3 adds CAJA_CHICA with the fund it replenishes.
  kind              text        NOT NULL CONSTRAINT expense_report_kind_ck CHECK (kind IN ('ANTICIPO_EMPLEADO')),
  advance_id        uuid        NOT NULL,
  report_date       date        NOT NULL CONSTRAINT expense_report_date_ck CHECK (report_date >= DATE '2026-01-01'),
  total             bigint      NOT NULL CONSTRAINT expense_report_total_ck CHECK (total BETWEEN 0 AND 1000000000000),
  line_count        smallint    NOT NULL CONSTRAINT expense_report_line_count_ck CHECK (line_count BETWEEN 0 AND 100),
  status            text        NOT NULL DEFAULT 'PENDIENTE_APROBACION' CONSTRAINT expense_report_status_ck
                                  CHECK (status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO', 'RECHAZADO', 'ANULADO')),
  current_round_id  uuid        NOT NULL,
  entry_id          uuid,
  void_reason       text        CONSTRAINT expense_report_void_reason_ck
                                  CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                         AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at         timestamptz,
  voided_by         uuid,
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT expense_report_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT expense_report_number_key UNIQUE (tenant_id, number),
  CONSTRAINT expense_report_entry_key UNIQUE (tenant_id, entry_id),
  CONSTRAINT expense_report_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM report_date)::integer),
  -- A report with no receipts has no total and posts nothing.
  CONSTRAINT expense_report_lines_ck CHECK ((line_count = 0) = (total = 0)),
  -- The entry exists exactly when the report is posted (or voided) with receipts to post.
  CONSTRAINT expense_report_entry_ck CHECK (
    (status IN ('PENDIENTE_APROBACION', 'RECHAZADO') AND entry_id IS NULL)
    OR (status IN ('CONTABILIZADO', 'ANULADO') AND (entry_id IS NOT NULL) = (total > 0))),
  -- BR-APR-007: voided by another person than its submitter.
  CONSTRAINT expense_report_void_ck CHECK (
    (status <> 'ANULADO' AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADO' AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL AND voided_by <> created_by)),
  CONSTRAINT expense_report_advance_fk FOREIGN KEY (tenant_id, advance_id) REFERENCES advance (tenant_id, id),
  CONSTRAINT expense_report_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT expense_report_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- One live report per advance (BR-PAY-047); the advance's foreign key index and its page's read.
CREATE UNIQUE INDEX expense_report_live_uq ON expense_report (tenant_id, advance_id) WHERE status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO');
CREATE INDEX expense_report_advance_idx ON expense_report (tenant_id, advance_id, status);
-- UC-PAY-041's default sort (date, then number, newest first; the id) and the tray of reports waiting (UC-REP-004).
CREATE INDEX expense_report_date_idx ON expense_report (tenant_id, report_date, number, id);
CREATE INDEX expense_report_pending_idx ON expense_report (tenant_id, created_at, id) WHERE status = 'PENDIENTE_APROBACION';
CREATE INDEX expense_report_round_idx ON expense_report (tenant_id, current_round_id);

CREATE TABLE expense_report_line (
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  report_id         uuid        NOT NULL,
  line_no           smallint    NOT NULL CONSTRAINT expense_report_line_no_ck CHECK (line_no BETWEEN 1 AND 100),
  description       text        NOT NULL CONSTRAINT expense_report_line_description_ck
                                  CHECK (btrim(description) = description AND char_length(description) BETWEEN 1 AND 200
                                         AND description !~ '[\x01-\x1f\x7f-\x9f]'),
  document_ref      text        NOT NULL CONSTRAINT expense_report_line_document_ref_ck
                                  CHECK (btrim(document_ref) = document_ref AND char_length(document_ref) BETWEEN 1 AND 60
                                         AND document_ref !~ '[\x01-\x1f\x7f-\x9f]'),
  document_date     date        NOT NULL CONSTRAINT expense_report_line_document_date_ck CHECK (document_date >= DATE '2000-01-01'),
  issuer_name       text        CONSTRAINT expense_report_line_issuer_ck
                                  CHECK (btrim(issuer_name) = issuer_name AND char_length(issuer_name) BETWEEN 1 AND 120
                                         AND issuer_name !~ '[\x01-\x1f\x7f-\x9f]'),
  account_id        uuid        NOT NULL,
  branch_id         uuid        NOT NULL,
  cost_center_id    uuid,
  business_line_id  uuid,
  project_id        uuid,
  amount            bigint      NOT NULL CONSTRAINT expense_report_line_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  -- Written once with its report: no version and no update trace (the report carries them), like supplier_payment_line.
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  PRIMARY KEY (tenant_id, report_id, line_no),
  CONSTRAINT expense_report_line_report_fk FOREIGN KEY (tenant_id, report_id) REFERENCES expense_report (tenant_id, id),
  CONSTRAINT expense_report_line_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT expense_report_line_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT expense_report_line_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT expense_report_line_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT expense_report_line_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id)
);
CREATE INDEX expense_report_line_account_idx ON expense_report_line (tenant_id, account_id);
CREATE INDEX expense_report_line_branch_idx ON expense_report_line (tenant_id, branch_id);
CREATE INDEX expense_report_line_cost_center_idx ON expense_report_line (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX expense_report_line_business_line_idx ON expense_report_line (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;
CREATE INDEX expense_report_line_project_idx ON expense_report_line (tenant_id, project_id) WHERE project_id IS NOT NULL;

-- A line is written once, into a report still pending at version 1, and names an account BR-PAY-043 accepts (an active posting account no
-- bank account or system role holds, with the dimensions it requires, all active).
CREATE FUNCTION expense_report_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP <> 'INSERT' THEN
    RAISE EXCEPTION 'expense_report_line: a receipt line is written once with its report (BR-PAY-047)' USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.expense_report r
                  WHERE r.tenant_id = NEW.tenant_id AND r.id = NEW.report_id AND r.status = 'PENDIENTE_APROBACION' AND r.version = 1) THEN
    RAISE EXCEPTION 'expense_report_line: a line enters a report that is pending at version 1 (BR-PAY-047)' USING ERRCODE = 'check_violation';
  END IF;
  IF NOT public.supplier_payment_adjustment_proof(NEW.tenant_id, NEW.account_id, NEW.branch_id, NEW.cost_center_id,
                                                  NEW.business_line_id, NEW.project_id) THEN
    RAISE EXCEPTION 'expense_report_line %: its account is an active posting account no bank account or system role holds, with the dimensions it requires, all active (BR-PAY-043, BR-PAY-047)',
      NEW.line_no USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER expense_report_line_guard_tg BEFORE INSERT OR UPDATE ON expense_report_line
  FOR EACH ROW EXECUTE FUNCTION expense_report_line_guard();
CREATE TRIGGER expense_report_line_no_delete_tg BEFORE DELETE ON expense_report_line FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER expense_report_line_no_truncate_tg BEFORE TRUNCATE ON expense_report_line FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- The report's guard: its status tied to its round as a regularisation note's (BR-PAY-047, ADR-0017 amendment).
CREATE FUNCTION expense_report_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r      record;
  closer uuid;
BEGIN
  -- No row (an unknown round) leaves every field of r null, which the checks below refuse.
  SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'EXPENSE_REPORT' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'expense_report %: the round is not this report''s', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE_APROBACION' OR NEW.version <> 1 OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'expense_report %: a report is submitted PENDIENTE_APROBACION at version 1, with no entry (BR-PAY-047)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-047: its first round, open, just submitted by whoever submitted the report.
    IF r.status IS DISTINCT FROM 'OPEN' OR r.number IS DISTINCT FROM 1
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT' AND actor_id = NEW.created_by)
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT') THEN
      RAISE EXCEPTION 'expense_report %: a new report names its first round, open and just submitted by its submitter (BR-PAY-047)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-047: it settles a paid employee advance.
    IF NOT EXISTS (SELECT 1 FROM public.advance a
                    WHERE a.tenant_id = NEW.tenant_id AND a.id = NEW.advance_id AND a.kind = 'EMPLEADO' AND a.status = 'PAGADO') THEN
      RAISE EXCEPTION 'expense_report %: a report settles a paid employee advance (BR-PAY-047)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF (to_jsonb(NEW) - ARRAY['status', 'entry_id', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'entry_id', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by',
                                             'version']) THEN
    RAISE EXCEPTION 'expense_report %: only the status, its entry, the void and the update trace change (BR-PAY-047)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'expense_report %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'CONTABILIZADO' THEN
    IF r.status IS DISTINCT FROM 'APPROVED' THEN
      RAISE EXCEPTION 'expense_report %: CONTABILIZADO only with its round approved (BR-PAY-047)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-002, BR-APR-007: approved, and posted, by another person than its submitter.
    SELECT actor_id INTO closer FROM public.approval_step
     WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'APPROVE';
    IF closer IS NULL OR closer = OLD.created_by OR closer IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'expense_report %: approved, and posted, by another person than its submitter (BR-APR-002, BR-PAY-047)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-043 again at the approval, and only there (a later deactivation never blocks a void).
    IF EXISTS (SELECT 1 FROM public.expense_report_line x
                WHERE x.tenant_id = NEW.tenant_id AND x.report_id = NEW.id
                  AND NOT public.supplier_payment_adjustment_proof(x.tenant_id, x.account_id, x.branch_id, x.cost_center_id,
                                                                   x.business_line_id, x.project_id)) THEN
      RAISE EXCEPTION 'expense_report %: its lines are posted only while their accounts are active posting accounts no bank account or system role holds, with the dimensions they require, all active (BR-PAY-043, BR-PAY-047)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'RECHAZADO' THEN
    IF r.status IS DISTINCT FROM 'REJECTED' OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'expense_report %: RECHAZADO only with its round rejected (BR-PAY-047)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO' THEN
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id THEN
      RAISE EXCEPTION 'expense_report %: a void keeps its entry (BR-PAY-047)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_at IS DISTINCT FROM NEW.updated_at THEN
      RAISE EXCEPTION 'expense_report %: a void is recorded for its updater (BR-PAY-047)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-007: whoever submitted the report cannot void it.
    IF NEW.voided_by = OLD.created_by THEN
      RAISE EXCEPTION 'expense_report %: whoever submitted a report cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'expense_report %: % to % is not a change of BR-PAY-047', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER expense_report_guard_tg BEFORE INSERT OR UPDATE ON expense_report FOR EACH ROW EXECUTE FUNCTION expense_report_guard();
CREATE TRIGGER expense_report_no_delete_tg BEFORE DELETE ON expense_report FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER expense_report_no_truncate_tg BEFORE TRUNCATE ON expense_report FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- The report's agreement at commit: its lines are its total, its entry is its own (none while pending, rejected or with no receipts),
-- and its advance agrees with it (advance_agrees, taken after the report: the lock order of the header).
CREATE FUNCTION expense_report_agrees(p_tenant uuid, p_report uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
  a  record;
  s  record;
BEGIN
  SELECT * INTO r FROM public.expense_report WHERE tenant_id = p_tenant AND id = p_report;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'expense_report %: it does not exist (BR-PAY-047)', p_report USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, kind, branch_id, advance_date, account_id, status INTO a FROM public.advance
   WHERE tenant_id = r.tenant_id AND id = r.advance_id;
  IF a.kind IS DISTINCT FROM 'EMPLEADO' OR r.report_date < a.advance_date THEN
    RAISE EXCEPTION 'expense_report %: it settles an employee advance, dated on or after it (BR-PAY-047)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, coalesce(max(line_no), 0) AS hi, coalesce(sum(amount), 0) AS total INTO s
    FROM public.expense_report_line WHERE tenant_id = r.tenant_id AND report_id = r.id;
  IF s.n <> r.line_count OR s.hi <> r.line_count OR s.total <> r.total THEN
    RAISE EXCEPTION 'expense_report %: % lines numbered up to %, summing %, but line_count is % and total % (BR-PAY-047)', r.number, s.n, s.hi,
      s.total, r.line_count, r.total USING ERRCODE = 'check_violation';
  END IF;
  IF r.status IN ('PENDIENTE_APROBACION', 'RECHAZADO') OR r.total = 0 THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = r.tenant_id AND e.document_type = 'EXPENSE_REPORT' AND e.document_id = r.id) THEN
      RAISE EXCEPTION 'expense_report %: a % report, or one with no receipts, has no entry (BR-PAY-047)', r.number, r.status
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    IF NOT EXISTS (
         SELECT 1 FROM public.journal_entry e
          WHERE e.tenant_id = r.tenant_id AND e.id = r.entry_id AND e.origin = 'PURCHASING' AND e.type = 'CO'
            AND e.document_type = 'EXPENSE_REPORT' AND e.document_id = r.id AND e.document_purpose = 'MAIN'
            AND e.document_date = r.report_date AND e.total = r.total AND e.reference = r.number AND e.line_count = r.line_count + 1
            AND e.status = CASE r.status WHEN 'CONTABILIZADO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
      RAISE EXCEPTION 'expense_report %: its entry must be its own, CO, of its date, total and number, posted while it is posted and voided once annulled (BR-JRN-014, BR-PAY-047)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
    -- Lines 1..n debit each receipt's account with its dimensions; line n + 1 credits the advance's account for the total, with the
    -- advance's branch and no other dimension.
    IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id) <> r.line_count + 1
       OR EXISTS (
         SELECT 1 FROM public.journal_entry_line l
          WHERE l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id
            AND NOT (
              (l.line_no = r.line_count + 1 AND l.debit = 0 AND l.credit = r.total AND l.account_id = a.account_id
               AND l.branch_id = a.branch_id AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
              OR EXISTS (
                SELECT 1 FROM public.expense_report_line x
                 WHERE x.tenant_id = r.tenant_id AND x.report_id = r.id AND x.line_no = l.line_no
                   AND l.debit = x.amount AND l.credit = 0 AND l.account_id = x.account_id AND l.branch_id IS NOT DISTINCT FROM x.branch_id
                   AND l.cost_center_id IS NOT DISTINCT FROM x.cost_center_id AND l.business_line_id IS NOT DISTINCT FROM x.business_line_id
                   AND l.project_id IS NOT DISTINCT FROM x.project_id))) THEN
      RAISE EXCEPTION 'expense_report %: its entry debits each receipt''s account and credits the advance''s account for the total (BR-JRN-014, BR-PAY-047)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  PERFORM public.advance_agrees(r.tenant_id, r.advance_id);
END
$$;

CREATE FUNCTION expense_report_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'expense_report_line' THEN
    PERFORM public.expense_report_agrees(NEW.tenant_id, NEW.report_id);
  ELSE
    PERFORM public.expense_report_agrees(NEW.tenant_id, NEW.id);
  END IF;
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER expense_report_check_tg AFTER INSERT OR UPDATE ON expense_report DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION expense_report_check();
CREATE CONSTRAINT TRIGGER expense_report_line_check_tg AFTER INSERT ON expense_report_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION expense_report_check();

-- The journal's side: an entry naming a report is that report's entry, and agrees with it whenever it is inserted or changes state.
CREATE FUNCTION journal_entry_expense_report_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.expense_report r WHERE r.tenant_id = NEW.tenant_id AND r.id = NEW.document_id AND r.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of an expense report is that report''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.expense_report_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER journal_entry_expense_report_tg AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'EXPENSE_REPORT') EXECUTE FUNCTION journal_entry_expense_report_check();

-- ---- 3. the advance's and the payment's restated functions -------------------------------------------------------------------------

-- V20261211160200's definition with the two moves of an employee advance's settlement (PAGADO to LIQUIDADO and back).
CREATE OR REPLACE FUNCTION advance_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE_PAGO' OR NEW.version <> 1 OR NEW.account_id IS NOT NULL OR NEW.cancel_reason IS NOT NULL THEN
      RAISE EXCEPTION 'advance %: inserted PENDIENTE_PAGO at version 1, with no account and no cancellation (BR-PAY-045)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- c-27 a: an order's advance is of the order's supplier.
    IF NEW.purchase_order_id IS NOT NULL AND NOT EXISTS (
         SELECT 1 FROM public.purchase_order o
          WHERE o.tenant_id = NEW.tenant_id AND o.id = NEW.purchase_order_id AND o.supplier_id = NEW.supplier_id) THEN
      RAISE EXCEPTION 'advance %: its purchase order is of its supplier (BR-PAY-045)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (to_jsonb(NEW) - ARRAY['status', 'account_id', 'cancel_reason', 'cancelled_at', 'cancelled_by', 'updated_at', 'updated_by',
                            'version'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'account_id', 'cancel_reason', 'cancelled_at', 'cancelled_by', 'updated_at',
                                             'updated_by', 'version']) THEN
    RAISE EXCEPTION 'advance %: only the status, its account, the cancellation and the update trace change (BR-PAY-045)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'advance %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT ((OLD.status = 'PENDIENTE_PAGO' AND NEW.status = 'PAGADO')
          OR (OLD.status = 'PAGADO' AND NEW.status = 'PENDIENTE_PAGO')
          OR (OLD.status = 'PENDIENTE_PAGO' AND NEW.status = 'CANCELADO')
          OR (OLD.status = 'PAGADO' AND NEW.status = 'LIQUIDADO' AND NEW.kind = 'EMPLEADO')
          OR (OLD.status = 'LIQUIDADO' AND NEW.status = 'PAGADO')) THEN
    RAISE EXCEPTION 'advance %: % to % is not a transition of BR-PAY-045', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  -- The account is set once, by the first payment's approval (PENDIENTE_PAGO to PAGADO from none), and never changes afterwards.
  IF NEW.account_id IS DISTINCT FROM OLD.account_id
     AND NOT (OLD.account_id IS NULL AND OLD.status = 'PENDIENTE_PAGO' AND NEW.status = 'PAGADO') THEN
    RAISE EXCEPTION 'advance %: the account it lives on is set once, by its first payment''s approval (BR-PAY-045)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-018 as revised (UC-PAY-009 E15, E16): the ledger exempts a payment's debits, which copy their invoices' credits
  -- (BR-JRN-015); an advance's debit copies nothing, so its payment (PENDIENTE_PAGO to PAGADO) needs the account the advance lives on
  -- to be an active posting account that requires no dimension, and the first one the account the role ADVANCES names then. Checked
  -- at this transition only, so a later deactivation never blocks a void.
  IF OLD.status = 'PENDIENTE_PAGO' AND NEW.status = 'PAGADO' THEN
    IF NOT EXISTS (
         SELECT 1 FROM public.account ac
          WHERE ac.tenant_id = NEW.tenant_id AND ac.id = NEW.account_id AND ac.status = 'ACTIVE' AND ac.role = 'POSTING'
            AND NOT ac.require_cost_center AND NOT ac.require_business_line AND NOT ac.require_project) THEN
      RAISE EXCEPTION 'advance %: paid only onto an active posting account that requires no dimension (BR-PAY-018)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.account_id IS NULL AND NOT EXISTS (
         SELECT 1 FROM public.system_account r
          WHERE r.tenant_id = NEW.tenant_id AND r.role = 'ADVANCES' AND r.account_id = NEW.account_id) THEN
      RAISE EXCEPTION 'advance %: its first payment puts it on the account the role ADVANCES names (BR-PAY-045)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- V20261211200000's definition less the receipts of a posted expense report.
CREATE OR REPLACE FUNCTION advance_balance(p_tenant uuid, p_advance uuid) RETURNS bigint
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT (CASE WHEN a.status IN ('PAGADO', 'LIQUIDADO') THEN a.amount ELSE 0 END
          - coalesce((SELECT sum(i.advance_applied - i.advance_isr) FROM public.supplier_invoice i
                       WHERE i.tenant_id = a.tenant_id AND i.advance_id = a.id AND i.status = 'CONTABILIZADA'), 0)
          - coalesce((SELECT sum(r.amount) FROM public.advance_refund r
                       WHERE r.tenant_id = a.tenant_id AND r.advance_id = a.id AND r.status = 'CONTABILIZADO'), 0)
          - coalesce((SELECT sum(x.total) FROM public.expense_report x
                       WHERE x.tenant_id = a.tenant_id AND x.advance_id = a.id AND x.status = 'CONTABILIZADO'), 0))::bigint
    FROM public.advance a
   WHERE a.tenant_id = p_tenant AND a.id = p_advance
$$;

-- V20261211200000's definition for an employee advance: the payee's employee, any supplier's invoice applying it whole, a refund
-- on LIQUIDADO, and the settlement's own clauses.
CREATE OR REPLACE FUNCTION advance_agrees(p_tenant uuid, p_advance uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a        record;
  s        record;
  v        record;
  f        record;
  balance  bigint;
  x        record;
BEGIN
  SELECT number, kind, supplier_id, employee_id, branch_id, advance_date, purchase_order_id, amount, status INTO a FROM public.advance
   WHERE tenant_id = p_tenant AND id = p_advance FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'advance %: it does not exist', p_advance USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) FILTER (WHERE p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')) AS live,
         count(*) FILTER (WHERE p.status = 'CONTABILIZADO') AS posted,
         coalesce(bool_and(l.amount = a.amount AND p.supplier_id IS NOT DISTINCT FROM a.supplier_id
                           AND p.employee_id IS NOT DISTINCT FROM a.employee_id)
                    FILTER (WHERE p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')), true) AS whole
    INTO s
    FROM public.supplier_payment_line l
    JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
   WHERE l.tenant_id = p_tenant AND l.advance_id = p_advance;
  IF s.live > 1 THEN
    RAISE EXCEPTION 'advance %: one payment pays it, not % (BR-PAY-045)', a.number, s.live USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.whole THEN
    RAISE EXCEPTION 'advance %: its payment is of its supplier and pays its whole amount (BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF (a.status IN ('PAGADO', 'LIQUIDADO')) <> (s.posted = 1) THEN
    RAISE EXCEPTION 'advance %: it is % but % posted payment pays it (BR-PAY-045)', a.number, a.status, s.posted
      USING ERRCODE = 'check_violation';
  END IF;
  IF a.status = 'CANCELADO' AND s.live > 0 THEN
    RAISE EXCEPTION 'advance %: a cancelled advance has no pending or posted payment (BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 14c-1 part b (BR-PAY-032): the invoices that name it, in any status (each one's figures are frozen once inserted).
  SELECT count(*) AS named, count(*) FILTER (WHERE i.status = 'CONTABILIZADA') AS applied,
         coalesce(bool_and((a.kind = 'EMPLEADO' OR i.supplier_id IS NOT DISTINCT FROM a.supplier_id) AND i.branch_id = a.branch_id
                           AND (a.kind <> 'EMPLEADO' OR i.status <> 'CONTABILIZADA' OR i.advance_applied = i.total)
                           AND i.invoice_date >= a.advance_date
                           AND (a.purchase_order_id IS NULL OR i.purchase_order_id IS NOT DISTINCT FROM a.purchase_order_id)), true) AS fits
    INTO v
    FROM public.supplier_invoice i
   WHERE i.tenant_id = p_tenant AND i.advance_id = p_advance;
  IF v.named > 0 AND a.kind NOT IN ('PROVEEDOR', 'EMPLEADO') THEN
    RAISE EXCEPTION 'advance %: an invoice applies a supplier''s advance only, not one of kind % (BR-PAY-032)', a.number, a.kind
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT v.fits THEN
    RAISE EXCEPTION 'advance %: an invoice that applies it is of its supplier and branch, dated on or after it, and of its order when it has one (BR-PAY-032)',
      a.number USING ERRCODE = 'check_violation';
  END IF;
  IF v.applied > 0 AND a.status NOT IN ('PAGADO', 'LIQUIDADO') THEN
    RAISE EXCEPTION 'advance %: a posted invoice applies it, so it stays paid (BR-PAY-032, BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 14c-1 part c (BR-PAY-031): a live refund keeps it PAGADO and names the posted payment that pays it, so that payment is not
  -- voided while the refund lives.
  SELECT count(*) AS live,
         coalesce(bool_and(EXISTS (
           SELECT 1 FROM public.supplier_payment_line l
             JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
            WHERE l.tenant_id = r.tenant_id AND l.advance_id = r.advance_id AND p.id = r.payment_id AND p.status = 'CONTABILIZADO')),
           true) AS paid
    INTO f
    FROM public.advance_refund r
   WHERE r.tenant_id = p_tenant AND r.advance_id = p_advance AND r.status = 'CONTABILIZADO';
  IF f.live > 0 AND (a.status NOT IN ('PAGADO', 'LIQUIDADO') OR NOT f.paid) THEN
    RAISE EXCEPTION 'advance %: a live refund keeps it paid by the posted payment the refund names (BR-PAY-031, BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  balance := public.advance_balance(p_tenant, p_advance);
  IF balance < 0 THEN
    RAISE EXCEPTION 'advance %: its open balance is % (BR-PAY-045)', a.number, balance USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 14c-2 (BR-PAY-047): LIQUIDADO exactly while one posted expense report names the advance and its balance is 0 (every
  -- application, refund and void after it would leave the balance above 0 or below it); a live report keeps the advance paid.
  SELECT count(*) FILTER (WHERE r.status = 'CONTABILIZADO') AS posted,
         count(*) FILTER (WHERE r.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')) AS live
    INTO x FROM public.expense_report r WHERE r.tenant_id = p_tenant AND r.advance_id = p_advance;
  IF (a.status = 'LIQUIDADO') <> (x.posted = 1) THEN
    RAISE EXCEPTION 'advance %: it is % but % posted expense reports settle it (BR-PAY-047)', a.number, a.status, x.posted
      USING ERRCODE = 'check_violation';
  END IF;
  IF x.posted > 0 AND balance <> 0 THEN
    RAISE EXCEPTION 'advance %: a posted expense report settles it at balance 0, not % (BR-PAY-047)', a.number, balance
      USING ERRCODE = 'check_violation';
  END IF;
  IF x.live > 0 AND a.status NOT IN ('PAGADO', 'LIQUIDADO') THEN
    RAISE EXCEPTION 'advance %: a pending or posted expense report keeps it paid (BR-PAY-047)', a.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- V20261211200000's definition with the employee advance among the advances a refund may return (BR-PAY-031).
CREATE OR REPLACE FUNCTION advance_refund_agrees(p_tenant uuid, p_refund uuid, p_recorded boolean) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
  a  record;
  k  record;
BEGIN
  SELECT * INTO r FROM public.advance_refund WHERE tenant_id = p_tenant AND id = p_refund;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'advance_refund %: an entry or a claim of a refund needs its refund (BR-JRN-014)', p_refund
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, kind, branch_id, advance_date, account_id INTO a FROM public.advance
   WHERE tenant_id = r.tenant_id AND id = r.advance_id;
  -- BR-PAY-031: a supplier's or an import's advance (an employee's is admitted since slice 14c-2), on the account it lives on, dated on or
  -- after it.
  IF a.kind NOT IN ('PROVEEDOR', 'IMPORTACION', 'EMPLEADO') OR a.account_id IS DISTINCT FROM r.credit_account_id OR r.refund_date < a.advance_date THEN
    RAISE EXCEPTION 'advance_refund %: it refunds a supplier''s or an import''s advance, on the account the advance lives on, dated on or after it (BR-PAY-031)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  IF p_recorded THEN
    -- BR-PAY-031: its payment posted, paying the advance, dated on or before the refund.
    IF NOT EXISTS (
         SELECT 1 FROM public.supplier_payment p
           JOIN public.supplier_payment_line l ON l.tenant_id = p.tenant_id AND l.payment_id = p.id
          WHERE p.tenant_id = r.tenant_id AND p.id = r.payment_id AND p.status = 'CONTABILIZADO' AND l.advance_id = r.advance_id
            AND p.payment_date <= r.refund_date) THEN
      RAISE EXCEPTION 'advance_refund %: it names the posted payment that paid its advance, dated on or before it (BR-PAY-031)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-TRE-008, BR-PAY-031: a GTQ bank account marked as having movements, on the ledger account the refund debits.
    IF NOT EXISTS (
         SELECT 1 FROM public.bank_account b
          WHERE b.tenant_id = r.tenant_id AND b.id = r.bank_account_id AND b.currency = 'GTQ' AND b.has_movements
            AND b.ledger_account_id = r.bank_ledger_account_id) THEN
      RAISE EXCEPTION 'advance_refund %: its bank account is in quetzales, marked as having movements and on the account it debits (BR-TRE-008, BR-PAY-031)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = r.tenant_id AND e.id = r.entry_id AND e.origin = 'PURCHASING' AND e.type = 'IN'
          AND e.document_type = 'ADVANCE_REFUND' AND e.document_id = r.id AND e.document_purpose = 'MAIN'
          AND e.document_date = r.refund_date AND e.total = r.amount AND e.reference = r.number AND e.line_count = 2
          AND e.status = CASE r.status WHEN 'CONTABILIZADO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'advance_refund %: its entry must be its own, IN, of its date, amount and number, posted while posted and voided once annulled (BR-JRN-014, BR-PAY-031)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id) <> 2
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id
          AND NOT (
            l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL
            AND ((l.line_no = 1 AND l.account_id = r.bank_ledger_account_id AND l.debit = r.amount AND l.credit = 0 AND l.branch_id IS NULL)
                 OR (l.line_no = 2 AND l.account_id = r.credit_account_id AND l.credit = r.amount AND l.debit = 0
                     AND l.branch_id IS NOT DISTINCT FROM a.branch_id)))) THEN
    RAISE EXCEPTION 'advance_refund %: its entry debits the bank''s ledger account on line 1 with no dimension and credits the advance''s account on line 2 with the advance''s branch, both of its amount (BR-PAY-031)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-015: recorded from a line, matched with it alone in this transaction: a movement line of the refund's bank account of its
  -- amount above zero (the bank credited it), in an open statement, with line 1 of its entry alone, dated within the line's window.
  IF p_recorded AND r.statement_line_id IS NOT NULL AND NOT EXISTS (
       SELECT 1 FROM public.bank_statement_line l
         JOIN public.bank_match m ON m.tenant_id = l.tenant_id AND m.id = l.match_id
         JOIN public.bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id
         JOIN public.bank_match_item i ON i.tenant_id = m.tenant_id AND i.match_id = m.id
        WHERE l.tenant_id = r.tenant_id AND l.id = r.statement_line_id AND l.status = 'CONCILIADA' AND l.kind = 'MOVIMIENTO'
          AND l.bank_account_id = r.bank_account_id AND l.amount = r.amount
          AND m.status = 'ACTIVA' AND m.xmin = pg_current_xact_id()::xid AND m.line_count = 1 AND m.item_count = 1
          AND i.entry_id = r.entry_id AND i.line_no = 1 AND s.status = 'ABIERTO'
          AND r.refund_date >= l.line_date AND r.refund_date >= make_date(s.year, s.month, 1)
          AND r.refund_date < make_date(s.year, s.month, 1) + interval '1 month') THEN
    RAISE EXCEPTION 'advance_refund %: recorded from a statement line, it is matched with it when it is recorded, dated within the line''s window (BR-TRE-015)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-016: recorded from a line, it holds the line's claim for its entry, live while it is and released once voided; recorded
  -- without one, it holds none.
  SELECT x.statement_line_id, x.entry_id, x.status INTO k FROM public.bank_statement_line_claim x
   WHERE x.tenant_id = r.tenant_id AND x.document_type = 'ADVANCE_REFUND' AND x.document_id = r.id;
  IF (r.statement_line_id IS NULL AND FOUND)
     OR (r.statement_line_id IS NOT NULL AND (NOT FOUND
         OR (k.statement_line_id, k.entry_id, k.status)
            IS DISTINCT FROM (r.statement_line_id, r.entry_id, CASE r.status WHEN 'CONTABILIZADO' THEN 'ACTIVA' ELSE 'LIBERADA' END))) THEN
    RAISE EXCEPTION 'advance_refund %: recorded from a statement line, it holds the line''s claim while posted and releases it once annulled (BR-TRE-016)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-031, BR-PAY-045: the advance stays paid and its balance never below 0.
  PERFORM public.advance_agrees(r.tenant_id, r.advance_id);
END
$$;

-- V20261211180000's definition with the whole-invoice rule of an employee's advance.
CREATE OR REPLACE FUNCTION supplier_invoice_advance_applies(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i       record;
  before  bigint;
BEGIN
  SELECT number, total, advance_id, advance_applied, advance_isr INTO i FROM public.supplier_invoice
   WHERE tenant_id = p_tenant AND id = p_invoice;
  IF i.advance_id IS NULL THEN
    RETURN;
  END IF;
  before := public.advance_balance(p_tenant, i.advance_id) + i.advance_applied - i.advance_isr;
  -- Slice 14c-2 (BR-PAY-032, R-4 b): an employee's advance goes on a whole invoice only; the excess is refused, never split.
  IF i.advance_applied <> i.total AND EXISTS (SELECT 1 FROM public.advance a
                                              WHERE a.tenant_id = p_tenant AND a.id = i.advance_id AND a.kind = 'EMPLEADO') THEN
    RAISE EXCEPTION 'supplier_invoice %: an employee''s advance is applied to a whole invoice only (BR-PAY-032)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF i.advance_applied <> least(i.total, before) THEN
    RAISE EXCEPTION 'supplier_invoice %: it applies % of an advance that held %, not the least of that and its total % (BR-PAY-032)',
      i.number, i.advance_applied, before, i.total USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- V20261213050000's definition for the payee: the employee's lines and the supplier tests made null-proof.
CREATE OR REPLACE FUNCTION supplier_payment_lines_agree(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p  record;
  s  record;
BEGIN
  SELECT * INTO p FROM public.supplier_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_payment_line: its payment % does not exist', p_payment USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, max(l.line_no) AS hi,
         count(*) FILTER (WHERE l.kind = 'AJUSTE') AS adjustments,
         count(*) FILTER (WHERE l.kind = 'APLICACION') AS invoice_lines,
         count(*) FILTER (WHERE l.kind = 'ANTICIPO') AS advance_lines,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'APLICACION'), 0) AS applied,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'REGULARIZACION'), 0) AS regularised,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'COMPENSACION'), 0) AS offsets,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'ANTICIPO'), 0) AS advances,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'AJUSTE' AND l.side = 'DEBITO'), 0) AS adj_debits,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'AJUSTE' AND l.side = 'CREDITO'), 0) AS adj_credits,
         coalesce(sum(l.isr_amount), 0) AS isr,
         coalesce(bool_and(CASE l.kind
                             WHEN 'APLICACION' THEN coalesce(i.supplier_id = p.supplier_id AND i.invoice_date <= p.payment_date, false)
                             -- BR-PAY-044: a supplier's payment pays a supplier's or an import's advance, an employee's an employee's.
                             WHEN 'ANTICIPO' THEN coalesce(
                               ((p.payee_kind = 'SUPPLIER' AND a.supplier_id = p.supplier_id AND a.kind IN ('PROVEEDOR', 'IMPORTACION'))
                                OR (p.payee_kind = 'EMPLOYEE' AND a.employee_id = p.employee_id AND a.kind = 'EMPLEADO'))
                               AND a.advance_date <= p.payment_date, false)
                             -- BR-PAY-051, BR-PAY-052: a note of the payment's supplier, of the kind the line spends, dated on or before it.
                             WHEN 'REGULARIZACION' THEN coalesce(r.supplier_id = p.supplier_id AND r.kind = 'ABONO'
                                                                 AND r.note_date <= p.payment_date, false)
                             WHEN 'COMPENSACION' THEN
                               CASE WHEN l.regularisation_id IS NOT NULL
                                    THEN coalesce(r.supplier_id = p.supplier_id AND r.kind = 'CARGO' AND r.note_date <= p.payment_date, false)
                                    ELSE coalesce(c.supplier_id = p.supplier_id AND c.note_date <= p.payment_date, false) END
                             ELSE true
                           END), false) AS theirs,
         coalesce(bool_and(l.kind <> 'APLICACION' OR i.isr_mode IS NOT NULL OR (l.isr_suggested = 0 AND l.isr_amount = 0)), false)
           AS isr_ok
    INTO s
    FROM public.supplier_payment_line l
    LEFT JOIN public.supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id
    LEFT JOIN public.advance a ON a.tenant_id = l.tenant_id AND a.id = l.advance_id
    LEFT JOIN public.supplier_regularisation r ON r.tenant_id = l.tenant_id AND r.id = l.regularisation_id
    LEFT JOIN public.supplier_credit_note c ON c.tenant_id = l.tenant_id AND c.id = l.credit_note_id
   WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment;
  IF s.n <> p.line_count OR s.hi IS DISTINCT FROM p.line_count::integer THEN
    RAISE EXCEPTION 'supplier_payment %: % lines, numbered up to %, but line_count is % (BR-PAY-006)', p.number, s.n, s.hi,
      p.line_count USING ERRCODE = 'check_violation';
  END IF;
  IF s.adjustments > 30 OR s.adjustments = s.n THEN
    RAISE EXCEPTION 'supplier_payment %: at most 30 adjustment lines, and a payment is not made of adjustments alone (BR-PAY-043)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-052: an offset or an ABONO application rides on a payment that applies at least one invoice.
  IF s.invoice_lines = 0 AND (s.offsets > 0 OR s.regularised > 0) THEN
    RAISE EXCEPTION 'supplier_payment %: an offset or an ABONO application needs a line applying an invoice (BR-PAY-052)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- The entry's order: the debits (invoices, advances, ABONO applications), then the adjustment debits, then the credits (the
  -- adjustment credits and the offsets); a line's place in the entry follows from its own number.
  IF EXISTS (
       SELECT 1 FROM (
         SELECT c.cls, lag(c.cls) OVER (ORDER BY c.line_no) AS prev
           FROM (SELECT l.line_no, CASE WHEN l.kind IN ('APLICACION', 'ANTICIPO', 'REGULARIZACION') THEN 0
                                        WHEN l.kind = 'AJUSTE' AND l.side = 'DEBITO' THEN 1 ELSE 2 END AS cls
                   FROM public.supplier_payment_line l WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment) c) d
        WHERE d.prev > d.cls) THEN
    RAISE EXCEPTION 'supplier_payment %: the lines run by kind: invoices, advances and ABONO applications, adjustment debits, then adjustment credits and offsets (BR-PAY-043, BR-PAY-052)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-044: an employee is paid advances and adjustments only, at least one advance (no invoice, note or offset).
  IF p.payee_kind = 'EMPLOYEE' AND (s.advance_lines = 0 OR s.n <> s.advance_lines + s.adjustments) THEN
    RAISE EXCEPTION 'supplier_payment %: an employee is paid by advance and adjustment lines only, at least one advance (BR-PAY-044)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF s.applied + s.regularised <> p.total::numeric THEN
    RAISE EXCEPTION 'supplier_payment %: its total is not its lines'' sum (the APLICACION and REGULARIZACION lines, BR-PAY-006)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF s.isr <> p.isr_total::numeric THEN
    RAISE EXCEPTION 'supplier_payment %: its isr_total is not its lines'' ISR (BR-PAY-026)', p.number USING ERRCODE = 'check_violation';
  END IF;
  IF p.bank_amount::numeric <> s.applied + s.regularised - s.isr + s.advances + s.adj_debits - s.adj_credits - s.offsets THEN
    RAISE EXCEPTION 'supplier_payment %: its bank amount is its total less the ISR plus its advances and adjustment debits less its adjustment credits and offsets (BR-PAY-018, BR-PAY-043, BR-PAY-045, BR-PAY-052)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.isr_ok THEN
    RAISE EXCEPTION 'supplier_payment %: a line carries ISR only on an invoice with a withholding mode (BR-PAY-025)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.theirs THEN
    RAISE EXCEPTION 'supplier_payment %: each line pays an invoice of its supplier, an advance or a note of it, dated on or before the payment (BR-PAY-006, BR-PAY-045, BR-PAY-052)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- V20261212020000's definition with the employee payee's test.
CREATE OR REPLACE FUNCTION supplier_payment_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.method = 'TRANSFERENCIA' THEN
    RAISE EXCEPTION 'supplier_payment %: a new payment is by CHEQUE, ACH or ELECTRONICO; TRANSFERENCIA stays on payments written before (BR-PAY-042)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.method = 'CHEQUE' AND (NEW.reference IS NULL OR NEW.reference !~ '^[0-9]{1,20}$') THEN
    RAISE EXCEPTION 'supplier_payment %: a cheque number is 1 to 20 digits (BR-PAY-016)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.payee_fingerprint IS NULL THEN
    RAISE EXCEPTION 'supplier_payment %: a payment keeps the fingerprint of the payee it was prepared for (BR-PAY-020)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.bank_lot IS NOT NULL OR NEW.reference_set_at IS NOT NULL OR NEW.reference_set_by IS NOT NULL THEN
    RAISE EXCEPTION 'supplier_payment %: the lot and a late reference are given after posting (BR-PAY-029)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-044: an employee payee is active and, for ACH and ELECTRONICO, has bank details verified by another person.
  IF NEW.payee_kind = 'EMPLOYEE' AND NOT EXISTS (
       SELECT 1 FROM public.employee e
        WHERE e.tenant_id = NEW.tenant_id AND e.id = NEW.employee_id AND e.status = 'ACTIVO'
          AND (NEW.method = 'CHEQUE' OR (e.bank_verified AND e.bank_code IS NOT NULL))) THEN
    RAISE EXCEPTION 'supplier_payment %: an employee payee is active and, by ACH or electronic payment, has verified bank details (BR-PAY-044)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- V20261213050000's definition (SECURITY DEFINER and the search path kept): a payment to an employee moves no supplier's balance.
CREATE OR REPLACE FUNCTION supplier_balance_write() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n      bigint;
  delta  bigint;
BEGIN
  IF TG_TABLE_NAME = 'supplier_payment' THEN
    IF NEW.total = 0 OR NEW.payee_kind = 'EMPLOYEE' THEN
      RETURN NULL;
    END IF;
    IF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'CONTABILIZADO' THEN
      delta := -NEW.total;
    ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO' THEN
      delta := NEW.total;
    ELSE
      RETURN NULL;
    END IF;
    UPDATE public.supplier_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id AND supplier_id = NEW.supplier_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a payment' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  -- Slice 14d-1 (BR-PAY-049): a credit note takes its applied part off the balance when it posts and gives it back when it is voided.
  IF TG_TABLE_NAME = 'supplier_credit_note' THEN
    IF TG_OP = 'INSERT' THEN
      delta := -NEW.applied_to_invoice;
    ELSIF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
      delta := NEW.applied_to_invoice;
    ELSE
      RETURN NULL;
    END IF;
    IF delta = 0 THEN
      RETURN NULL;
    END IF;
    UPDATE public.supplier_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id AND supplier_id = NEW.supplier_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a credit note' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  -- Slice 14d-2 (BR-PAY-051): an ABONO note adds its amount to the balance when it is approved, and takes it off when it is voided; the
  -- supplier may have no balance row yet, so the first is an upsert.
  IF TG_TABLE_NAME = 'supplier_regularisation' THEN
    IF NEW.kind <> 'ABONO' THEN
      RETURN NULL;
    END IF;
    IF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'CONTABILIZADA' THEN
      INSERT INTO public.supplier_balance (tenant_id, supplier_id, balance) VALUES (NEW.tenant_id, NEW.supplier_id, NEW.amount)
      ON CONFLICT (tenant_id, supplier_id) DO UPDATE SET balance = public.supplier_balance.balance + EXCLUDED.balance;
    ELSIF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
      UPDATE public.supplier_balance SET balance = balance - NEW.amount
       WHERE tenant_id = NEW.tenant_id AND supplier_id = NEW.supplier_id;
      GET DIAGNOSTICS n = ROW_COUNT;
      IF n <> 1 THEN
        RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a voided regularisation note' USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    RETURN NULL;
  END IF;
  -- An invoice owes its payable part from its posting: its insert as CONTABILIZADA, or a waiting invoice becoming CONTABILIZADA.
  IF (TG_OP = 'INSERT' AND NEW.status = 'CONTABILIZADA')
     OR (TG_OP = 'UPDATE' AND OLD.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') AND NEW.status = 'CONTABILIZADA') THEN
    INSERT INTO public.supplier_balance (tenant_id, supplier_id, balance)
    VALUES (NEW.tenant_id, NEW.supplier_id, NEW.total - NEW.advance_applied)
    ON CONFLICT (tenant_id, supplier_id) DO UPDATE SET balance = public.supplier_balance.balance + EXCLUDED.balance;
  ELSIF TG_OP = 'UPDATE' AND OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
    UPDATE public.supplier_balance SET balance = balance - (OLD.total - OLD.advance_applied)
     WHERE tenant_id = OLD.tenant_id AND supplier_id = OLD.supplier_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a voided invoice' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NULL;
END
$$;

-- V20261213050000's definition counting the payments to suppliers only.
CREATE OR REPLACE FUNCTION supplier_balance_drift()
RETURNS TABLE (supplier_id uuid, stored_balance bigint, invoiced_balance numeric)
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH stored AS (
    SELECT b.supplier_id, b.balance FROM public.supplier_balance b WHERE b.tenant_id = public.app_current_tenant()
  ), owed AS (
    SELECT x.supplier_id, sum(x.amount) AS balance FROM (
      SELECT i.supplier_id, i.total - i.advance_applied AS amount FROM public.supplier_invoice i
       WHERE i.tenant_id = public.app_current_tenant() AND i.status = 'CONTABILIZADA'
      UNION ALL
      SELECT p.supplier_id, -p.total FROM public.supplier_payment p
       WHERE p.tenant_id = public.app_current_tenant() AND p.status = 'CONTABILIZADO' AND p.payee_kind = 'SUPPLIER'
      UNION ALL
      SELECT n.supplier_id, -n.applied_to_invoice FROM public.supplier_credit_note n
       WHERE n.tenant_id = public.app_current_tenant() AND n.status = 'CONTABILIZADA'
      UNION ALL
      SELECT r.supplier_id, r.amount FROM public.supplier_regularisation r
       WHERE r.tenant_id = public.app_current_tenant() AND r.status = 'CONTABILIZADA' AND r.kind = 'ABONO'
    ) x
    GROUP BY x.supplier_id
  )
  SELECT coalesce(s.supplier_id, v.supplier_id), s.balance, v.balance
    FROM stored s FULL JOIN owed v ON v.supplier_id = s.supplier_id
   WHERE coalesce(s.balance, 0) <> coalesce(v.balance, 0)
   ORDER BY 1
$$;


-- ---- 4. grants and tenancy ---------------------------------------------------------------------------------------------------------

GRANT EXECUTE ON FUNCTION expense_report_agrees(uuid, uuid) TO bba_app;

ALTER TABLE expense_report ENABLE ROW LEVEL SECURITY;
ALTER TABLE expense_report FORCE ROW LEVEL SECURITY;
CREATE POLICY expense_report_isolation ON expense_report
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE expense_report_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE expense_report_line FORCE ROW LEVEL SECURITY;
CREATE POLICY expense_report_line_isolation ON expense_report_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PAY-043 inserts a report and its lines (status and version take their defaults); UC-PAY-044..046 move its status. Nothing deletes one.
GRANT SELECT ON expense_report TO bba_app;
GRANT INSERT (id, tenant_id, number, kind, advance_id, report_date, total, line_count, current_round_id, created_at, created_by,
  updated_at, updated_by) ON expense_report TO bba_app;
GRANT UPDATE (status, entry_id, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON expense_report TO bba_app;
GRANT SELECT ON expense_report_line TO bba_app;
GRANT INSERT (tenant_id, report_id, line_no, description, document_ref, document_date, issuer_name, account_id, branch_id,
  cost_center_id, business_line_id, project_id, amount, created_at, created_by) ON expense_report_line TO bba_app;
