-- Petty cash, slice 14c-3 stage 2 (2026-12-12; gap G-09; c-108 c, decisions 9 and 18 of the 14-rest list, taken under the user's standing
-- decision of 2026-12-11). Owning module: purchasing. Implements: UC-PAY-065, UC-PAY-066 and UC-PAY-049 (record, discard and list a
-- petty-cash voucher), UC-PAY-043..046 as revised (the report of kind CAJA_CHICA), UC-PAY-008, UC-PAY-009 as revised (the payment line
-- FONDO); BR-PAY-048, BR-PAY-047, BR-PAY-044, BR-TRE-019, BR-APR-002, BR-APR-007, BR-JRN-014. After V20261213700000__tre_petty_cash_fund
-- (the fund), V20261213400000__pay_employee_advance_expense_report (the report and the employee payee, restated here) and
-- V20261212000000__reg_v231_codes (nothing restated of it: the subject EXPENSE_REPORT and the document EXPENSE_REPORT already exist).
--
-- 1. petty_cash_voucher: what the fund's custodian spent, a receipt or an invoice, posting nothing (BR-PAY-048). Written ABIERTO by the
--    fund's own custodian (the guard compares created_by with the fund's custodian); it goes EN_REPOSICION with a petty-cash report
--    that names it, REPUESTO when that report posts, back to ABIERTO when the report is rejected or voided, or DESCARTADO by the
--    custodian while open (a reason). Open vouchers (ABIERTO and EN_REPOSICION) total at most the fund's amount, proved at commit by
--    petty_cash_voucher_agrees under the fund's lock; so is each voucher's tie with its report and its line.
-- 2. expense_report gains kind CAJA_CHICA with its fund (advance_id and fund_id exactly one by kind, a petty-cash report always with
--    receipts), expense_report_line its voucher. Restated, each whole from V20261213400000: expense_report_guard (the insert names an
--    active fund for CAJA_CHICA), expense_report_agrees (the fund's account and branch as the credit side; the vouchers copied whole and
--    in the state the report's gives them), and supplier_payment_adjustment_proof (from V20261212020000: a fund's account is no
--    adjustment, voucher or report line's account).
-- 3. supplier_payment_line gains fund_id and the kind FONDO (Dr the fund's account, Cr the bank), restated from their newest text:
--    supplier_payment_line_kind_ck and supplier_payment_line_target_ck (V20261213050000), supplier_payment_lines_agree (V20261213400000:
--    an employee custodian's payee test, the fund restorations in the bank amount, the line's place among the debits),
--    supplier_payment_entry_agrees and supplier_payment_check (V20261213050000: the fund's debit, the fund's agreement after the
--    advances). petty_cash_fund_payment_agrees proves the posting: the payee is the fund's custodian, the fund active, and its ledger
--    balance, with the payment's entry, at most its amount (BR-PAY-048).
-- 4. Two guards on the fund (treasury's table, purchasing's rule): petty_cash_fund_voucher_guard (a fund closes with no open voucher,
--    pending restoration or pending report; its amount never below its open vouchers) and, in expense_report_agrees above, the
--    vouchers' tie.
--
-- Lock order (UseCase-PAY.md, "The payments' lock order"): a payment locks its sources, its invoices, its party (the employee), its
-- advances, then its funds in id order, then posts; a petty-cash report's submit locks the fund, then the vouchers in id order; its
-- approve, reject and void lock the report, its round, the fund, the vouchers in id order, then the posting; a voucher's record and
-- discard lock the fund. The fund is always taken after the document's own row and before the posting. RLS and FORCE on the voucher.
-- No new definer function, no backfill.

-- ---- 1. the voucher ----------------------------------------------------------------------------------------------------------------

CREATE TABLE petty_cash_voucher (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  fund_id           uuid        NOT NULL,
  -- Per fund, 1, 2, 3..., taken under the fund's lock.
  voucher_no        integer     NOT NULL CONSTRAINT petty_cash_voucher_no_ck CHECK (voucher_no >= 1),
  voucher_date      date        NOT NULL CONSTRAINT petty_cash_voucher_date_ck CHECK (voucher_date >= DATE '2026-01-01'),
  description       text        NOT NULL CONSTRAINT petty_cash_voucher_description_ck
                                  CHECK (btrim(description) = description AND char_length(description) BETWEEN 1 AND 200
                                         AND description !~ '[\x01-\x1f\x7f-\x9f]'),
  document_kind     text        NOT NULL CONSTRAINT petty_cash_voucher_kind_ck CHECK (document_kind IN ('RECIBO', 'FACTURA')),
  document_ref      text        NOT NULL CONSTRAINT petty_cash_voucher_document_ref_ck
                                  CHECK (btrim(document_ref) = document_ref AND char_length(document_ref) BETWEEN 1 AND 60
                                         AND document_ref !~ '[\x01-\x1f\x7f-\x9f]'),
  issuer_nit        text        CONSTRAINT petty_cash_voucher_issuer_nit_ck
                                  CHECK (btrim(issuer_nit) = issuer_nit AND char_length(issuer_nit) BETWEEN 1 AND 20
                                         AND issuer_nit !~ '[\x01-\x1f\x7f-\x9f]'),
  issuer_name       text        CONSTRAINT petty_cash_voucher_issuer_name_ck
                                  CHECK (btrim(issuer_name) = issuer_name AND char_length(issuer_name) BETWEEN 1 AND 120
                                         AND issuer_name !~ '[\x01-\x1f\x7f-\x9f]'),
  account_id        uuid        NOT NULL,
  branch_id         uuid        NOT NULL,
  cost_center_id    uuid,
  business_line_id  uuid,
  project_id        uuid,
  amount            bigint      NOT NULL CONSTRAINT petty_cash_voucher_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  status            text        NOT NULL DEFAULT 'ABIERTO' CONSTRAINT petty_cash_voucher_status_ck
                                  CHECK (status IN ('ABIERTO', 'EN_REPOSICION', 'REPUESTO', 'DESCARTADO')),
  -- The petty-cash report that holds it, exactly while it is EN_REPOSICION or REPUESTO.
  report_id         uuid,
  discard_reason    text        CONSTRAINT petty_cash_voucher_discard_reason_ck
                                  CHECK (btrim(discard_reason) = discard_reason AND char_length(discard_reason) BETWEEN 1 AND 500
                                         AND discard_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  discarded_at      timestamptz,
  discarded_by      uuid,
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT petty_cash_voucher_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT petty_cash_voucher_no_uq UNIQUE (tenant_id, fund_id, voucher_no),
  CONSTRAINT petty_cash_voucher_report_ck CHECK ((status IN ('EN_REPOSICION', 'REPUESTO')) = (report_id IS NOT NULL)),
  CONSTRAINT petty_cash_voucher_discard_ck CHECK (
    (status = 'DESCARTADO' AND discard_reason IS NOT NULL AND discarded_at IS NOT NULL AND discarded_by IS NOT NULL)
    OR (status <> 'DESCARTADO' AND discard_reason IS NULL AND discarded_at IS NULL AND discarded_by IS NULL)),
  CONSTRAINT petty_cash_voucher_fund_fk FOREIGN KEY (tenant_id, fund_id) REFERENCES petty_cash_fund (tenant_id, id),
  CONSTRAINT petty_cash_voucher_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT petty_cash_voucher_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT petty_cash_voucher_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT petty_cash_voucher_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT petty_cash_voucher_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id),
  CONSTRAINT petty_cash_voucher_report_fk FOREIGN KEY (tenant_id, report_id) REFERENCES expense_report (tenant_id, id)
);
-- UC-PAY-049's default sort (the date, then the number, newest first; the id), filtered by fund and status.
CREATE INDEX petty_cash_voucher_fund_idx ON petty_cash_voucher (tenant_id, fund_id, voucher_date, voucher_no, id);
-- A fund's open vouchers: the report's picker, the cap and the close guard.
CREATE INDEX petty_cash_voucher_open_idx ON petty_cash_voucher (tenant_id, fund_id) INCLUDE (amount)
  WHERE status IN ('ABIERTO', 'EN_REPOSICION');
CREATE INDEX petty_cash_voucher_report_idx ON petty_cash_voucher (tenant_id, report_id) WHERE report_id IS NOT NULL;
CREATE INDEX petty_cash_voucher_account_idx ON petty_cash_voucher (tenant_id, account_id);
CREATE INDEX petty_cash_voucher_branch_idx ON petty_cash_voucher (tenant_id, branch_id);
CREATE INDEX petty_cash_voucher_cost_center_idx ON petty_cash_voucher (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX petty_cash_voucher_business_line_idx ON petty_cash_voucher (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;
CREATE INDEX petty_cash_voucher_project_idx ON petty_cash_voucher (tenant_id, project_id) WHERE project_id IS NOT NULL;

-- ---- 2. the report's kind and the payment's line ------------------------------------------------------------------------------------

ALTER TABLE expense_report ALTER COLUMN advance_id DROP NOT NULL;
ALTER TABLE expense_report DROP CONSTRAINT expense_report_kind_ck;
ALTER TABLE expense_report
  ADD COLUMN fund_id uuid,
  ADD CONSTRAINT expense_report_kind_ck CHECK (kind IN ('ANTICIPO_EMPLEADO', 'CAJA_CHICA')) NOT VALID,
  ADD CONSTRAINT expense_report_subject_ck CHECK (
    (kind = 'ANTICIPO_EMPLEADO' AND advance_id IS NOT NULL AND fund_id IS NULL)
    OR (kind = 'CAJA_CHICA' AND fund_id IS NOT NULL AND advance_id IS NULL AND total > 0)) NOT VALID,
  ADD CONSTRAINT expense_report_fund_fk FOREIGN KEY (tenant_id, fund_id) REFERENCES petty_cash_fund (tenant_id, id);
ALTER TABLE expense_report VALIDATE CONSTRAINT expense_report_kind_ck;
ALTER TABLE expense_report VALIDATE CONSTRAINT expense_report_subject_ck;
-- A fund's reports: the foreign key, the close guard and UC-PAY-041's filter.
CREATE INDEX expense_report_fund_idx ON expense_report (tenant_id, fund_id, status) WHERE fund_id IS NOT NULL;
ALTER TABLE expense_report_line
  ADD COLUMN voucher_id uuid,
  ADD CONSTRAINT expense_report_line_voucher_fk FOREIGN KEY (tenant_id, voucher_id) REFERENCES petty_cash_voucher (tenant_id, id);
CREATE INDEX expense_report_line_voucher_idx ON expense_report_line (tenant_id, voucher_id) WHERE voucher_id IS NOT NULL;
GRANT INSERT (fund_id) ON expense_report TO bba_app;
GRANT INSERT (voucher_id) ON expense_report_line TO bba_app;

ALTER TABLE supplier_payment_line DROP CONSTRAINT supplier_payment_line_kind_ck;
ALTER TABLE supplier_payment_line DROP CONSTRAINT supplier_payment_line_target_ck;
ALTER TABLE supplier_payment_line
  ADD COLUMN fund_id uuid,
  ADD CONSTRAINT supplier_payment_line_kind_ck
    CHECK (kind IN ('APLICACION', 'ANTICIPO', 'AJUSTE', 'COMPENSACION', 'REGULARIZACION', 'FONDO')) NOT VALID,
  -- V20261213050000's target check with fund_id: FONDO names a fund and nothing else; no other kind names one.
  ADD CONSTRAINT supplier_payment_line_target_ck CHECK (
    (kind = 'APLICACION' AND invoice_id IS NOT NULL AND advance_id IS NULL
       AND account_id IS NULL AND side IS NULL AND description IS NULL
       AND branch_id IS NULL AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL
       AND regularisation_id IS NULL AND credit_note_id IS NULL AND fund_id IS NULL)
    OR (kind = 'ANTICIPO' AND advance_id IS NOT NULL AND invoice_id IS NULL AND isr_suggested = 0 AND isr_amount = 0
       AND account_id IS NULL AND side IS NULL AND description IS NULL
       AND branch_id IS NULL AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL
       AND regularisation_id IS NULL AND credit_note_id IS NULL AND fund_id IS NULL)
    OR (kind = 'AJUSTE' AND invoice_id IS NULL AND advance_id IS NULL AND isr_suggested = 0 AND isr_amount = 0
       AND account_id IS NOT NULL AND side IS NOT NULL AND description IS NOT NULL
       AND regularisation_id IS NULL AND credit_note_id IS NULL AND fund_id IS NULL)
    OR (kind = 'COMPENSACION' AND invoice_id IS NULL AND advance_id IS NULL AND isr_suggested = 0 AND isr_amount = 0
       AND account_id IS NULL AND side IS NULL AND description IS NULL
       AND branch_id IS NULL AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL
       AND (regularisation_id IS NULL) <> (credit_note_id IS NULL) AND fund_id IS NULL)
    OR (kind = 'REGULARIZACION' AND invoice_id IS NULL AND advance_id IS NULL AND isr_suggested = 0 AND isr_amount = 0
       AND account_id IS NULL AND side IS NULL AND description IS NULL
       AND branch_id IS NULL AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL
       AND regularisation_id IS NOT NULL AND credit_note_id IS NULL AND fund_id IS NULL)
    OR (kind = 'FONDO' AND fund_id IS NOT NULL AND invoice_id IS NULL AND advance_id IS NULL AND isr_suggested = 0 AND isr_amount = 0
       AND account_id IS NULL AND side IS NULL AND description IS NULL
       AND branch_id IS NULL AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL
       AND regularisation_id IS NULL AND credit_note_id IS NULL)) NOT VALID,
  ADD CONSTRAINT supplier_payment_line_fund_uq UNIQUE (tenant_id, payment_id, fund_id),
  ADD CONSTRAINT supplier_payment_line_fund_fk FOREIGN KEY (tenant_id, fund_id) REFERENCES petty_cash_fund (tenant_id, id);
ALTER TABLE supplier_payment_line VALIDATE CONSTRAINT supplier_payment_line_kind_ck;
ALTER TABLE supplier_payment_line VALIDATE CONSTRAINT supplier_payment_line_target_ck;
-- The holds read a fund's live lines by fund (the foreign key's index, partial: only FONDO carries it).
CREATE INDEX supplier_payment_line_fund_idx ON supplier_payment_line (tenant_id, fund_id) WHERE fund_id IS NOT NULL;
GRANT INSERT (fund_id) ON supplier_payment_line TO bba_app;

-- ---- 3. the voucher's guard and agreements -----------------------------------------------------------------------------------------

CREATE FUNCTION petty_cash_voucher_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f  record;
BEGIN
  SELECT status, custodian_user_id INTO f FROM public.petty_cash_fund WHERE tenant_id = NEW.tenant_id AND id = NEW.fund_id
    FOR NO KEY UPDATE;
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ABIERTO' OR NEW.version <> 1 OR NEW.report_id IS NOT NULL THEN
      RAISE EXCEPTION 'petty_cash_voucher %: recorded ABIERTO at version 1, held by no report (BR-PAY-048)', NEW.voucher_no
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-048: recorded by the custodian of an active fund.
    IF f.status IS DISTINCT FROM 'ACTIVO' OR NEW.created_by IS DISTINCT FROM f.custodian_user_id THEN
      RAISE EXCEPTION 'petty_cash_voucher %: a voucher is recorded by the custodian of an active fund (BR-PAY-048)', NEW.voucher_no
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-043's account test (active posting account, no bank account, role or fund, the dimensions it requires).
    IF NOT public.supplier_payment_adjustment_proof(NEW.tenant_id, NEW.account_id, NEW.branch_id, NEW.cost_center_id,
                                                    NEW.business_line_id, NEW.project_id) THEN
      RAISE EXCEPTION 'petty_cash_voucher %: its account is an active posting account no bank account, system role or fund holds, with the dimensions it requires, all active (BR-PAY-043, BR-PAY-048)',
        NEW.voucher_no USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF (to_jsonb(NEW) - ARRAY['status', 'report_id', 'discard_reason', 'discarded_at', 'discarded_by', 'updated_at', 'updated_by', 'version'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'report_id', 'discard_reason', 'discarded_at', 'discarded_by', 'updated_at',
                                             'updated_by', 'version']) THEN
    RAISE EXCEPTION 'petty_cash_voucher %: only its state, its report, the discard and the update trace change (BR-PAY-048)', OLD.voucher_no
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'petty_cash_voucher %: version goes up by one', OLD.voucher_no USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'ABIERTO' AND NEW.status = 'EN_REPOSICION' THEN
    IF NOT EXISTS (SELECT 1 FROM public.expense_report r
                    WHERE r.tenant_id = NEW.tenant_id AND r.id = NEW.report_id AND r.kind = 'CAJA_CHICA' AND r.fund_id = NEW.fund_id
                      AND r.status = 'PENDIENTE_APROBACION') THEN
      RAISE EXCEPTION 'petty_cash_voucher %: it enters a pending petty-cash report of its fund (BR-PAY-048)', OLD.voucher_no
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'EN_REPOSICION' AND NEW.status = 'REPUESTO' THEN
    IF NEW.report_id IS DISTINCT FROM OLD.report_id THEN
      RAISE EXCEPTION 'petty_cash_voucher %: replenished by the report that held it (BR-PAY-048)', OLD.voucher_no
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('EN_REPOSICION', 'REPUESTO') AND NEW.status = 'ABIERTO' THEN
    NULL; -- a rejection or a void gives it back: the table check clears its report, the report's agreement proves the cause
  ELSIF OLD.status = 'ABIERTO' AND NEW.status = 'DESCARTADO' THEN
    -- BR-PAY-048: discarded, with a reason, by the fund's custodian.
    IF NEW.discarded_by IS DISTINCT FROM f.custodian_user_id OR NEW.discarded_by IS DISTINCT FROM NEW.updated_by
       OR NEW.discarded_at IS DISTINCT FROM NEW.updated_at THEN
      RAISE EXCEPTION 'petty_cash_voucher %: an open voucher is discarded by the fund''s custodian (BR-PAY-048)', OLD.voucher_no
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'petty_cash_voucher %: % to % is not a change of BR-PAY-048', OLD.voucher_no, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER petty_cash_voucher_guard_tg BEFORE INSERT OR UPDATE ON petty_cash_voucher
  FOR EACH ROW EXECUTE FUNCTION petty_cash_voucher_guard();
CREATE TRIGGER petty_cash_voucher_no_delete_tg BEFORE DELETE ON petty_cash_voucher FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER petty_cash_voucher_no_truncate_tg BEFORE TRUNCATE ON petty_cash_voucher FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- The voucher's agreement at commit: held by a live report exactly while EN_REPOSICION (pending) or REPUESTO (posted), named by that
-- report's line, and the fund's open vouchers within its amount (the fund taken FOR NO KEY UPDATE: every writer holds it already).
CREATE FUNCTION petty_cash_voucher_agrees(p_tenant uuid, p_voucher uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v    record;
  amt  bigint;
BEGIN
  SELECT * INTO v FROM public.petty_cash_voucher WHERE tenant_id = p_tenant AND id = p_voucher;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'petty_cash_voucher %: it does not exist (BR-PAY-048)', p_voucher USING ERRCODE = 'check_violation';
  END IF;
  IF v.status IN ('EN_REPOSICION', 'REPUESTO') THEN
    IF NOT EXISTS (
         SELECT 1 FROM public.expense_report r
           JOIN public.expense_report_line x ON x.tenant_id = r.tenant_id AND x.report_id = r.id
          WHERE r.tenant_id = v.tenant_id AND r.id = v.report_id AND r.kind = 'CAJA_CHICA' AND r.fund_id = v.fund_id
            AND r.status = CASE v.status WHEN 'EN_REPOSICION' THEN 'PENDIENTE_APROBACION' ELSE 'CONTABILIZADO' END
            AND x.voucher_id = v.id) THEN
      RAISE EXCEPTION 'petty_cash_voucher %: it is % only in the live petty-cash report of its fund whose line names it (BR-PAY-048)',
        v.voucher_no, v.status USING ERRCODE = 'check_violation';
    END IF;
  ELSIF EXISTS (SELECT 1 FROM public.expense_report_line x
                  JOIN public.expense_report r ON r.tenant_id = x.tenant_id AND r.id = x.report_id
                 WHERE x.tenant_id = v.tenant_id AND x.voucher_id = v.id AND r.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')) THEN
    RAISE EXCEPTION 'petty_cash_voucher %: a % voucher is named by no live report (BR-PAY-048)', v.voucher_no, v.status
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT amount INTO amt FROM public.petty_cash_fund WHERE tenant_id = v.tenant_id AND id = v.fund_id FOR NO KEY UPDATE;
  IF coalesce((SELECT sum(o.amount) FROM public.petty_cash_voucher o
                WHERE o.tenant_id = v.tenant_id AND o.fund_id = v.fund_id AND o.status IN ('ABIERTO', 'EN_REPOSICION')), 0) > amt THEN
    RAISE EXCEPTION 'petty_cash_voucher %: the fund''s open vouchers total at most its amount (BR-PAY-048, BR-TRE-019)', v.voucher_no
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION petty_cash_voucher_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.petty_cash_voucher_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER petty_cash_voucher_check_tg AFTER INSERT OR UPDATE ON petty_cash_voucher DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION petty_cash_voucher_check();

-- A fund's restoring payment at its posting (BR-PAY-048): the payee is the employee who is the custodian, the fund active, and its
-- ledger balance, now including the payment's entry, at most the authorised amount. Taken last of a payment's locks.
CREATE FUNCTION petty_cash_fund_payment_agrees(p_tenant uuid, p_payment uuid, p_fund uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f  record;
  p  record;
BEGIN
  SELECT name, status, amount, custodian_user_id INTO f FROM public.petty_cash_fund WHERE tenant_id = p_tenant AND id = p_fund FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_payment_line: its fund % does not exist (BR-PAY-048)', p_fund USING ERRCODE = 'check_violation';
  END IF;
  SELECT status, payee_kind, employee_id, current_round_id INTO p FROM public.supplier_payment WHERE tenant_id = p_tenant AND id = p_payment;
  -- A voided payment takes its restoration back: the box never goes below 0 (BR-PAY-048).
  IF p.status = 'ANULADO' AND public.petty_cash_fund_balance(p_tenant, p_fund) < 0 THEN
    RAISE EXCEPTION 'petty_cash_fund %: voiding a restoring payment leaves the fund''s ledger balance at 0 or more (BR-PAY-048)', f.name
      USING ERRCODE = 'check_violation';
  END IF;
  IF p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') THEN
    IF f.status <> 'ACTIVO' OR NOT EXISTS (
         SELECT 1 FROM public.employee e
          WHERE e.tenant_id = p_tenant AND e.id = p.employee_id AND p.payee_kind = 'EMPLOYEE' AND e.user_id = f.custodian_user_id) THEN
      RAISE EXCEPTION 'petty_cash_fund %: a restoring payment posts to an active fund, to the employee who is its custodian (BR-PAY-048)', f.name
        USING ERRCODE = 'check_violation';
    END IF;
    -- Segregation of duties: the custodian, the payee of the restoration, never approves it (BR-APR-007, BR-PAY-048).
    IF p.status = 'CONTABILIZADO' AND EXISTS (
         SELECT 1 FROM public.approval_step s
          WHERE s.tenant_id = p_tenant AND s.round_id = p.current_round_id AND s.kind = 'APPROVE' AND s.actor_id = f.custodian_user_id) THEN
      RAISE EXCEPTION 'petty_cash_fund %: a restoring payment is not approved by the fund''s custodian (BR-APR-007, BR-PAY-048)', f.name
        USING ERRCODE = 'check_violation';
    END IF;
    IF p.status = 'CONTABILIZADO' AND public.petty_cash_fund_balance(p_tenant, p_fund) > f.amount THEN
      RAISE EXCEPTION 'petty_cash_fund %: a restoring payment brings the fund''s ledger balance to at most its amount (BR-PAY-048, BR-TRE-019)', f.name
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
END
$$;

-- ---- 4. the fund's close and amount (treasury's table, purchasing's rule) -----------------------------------------------------------

CREATE FUNCTION petty_cash_fund_voucher_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.status = 'CERRADO' AND OLD.status = 'ACTIVO' THEN
    IF EXISTS (SELECT 1 FROM public.petty_cash_voucher v
                WHERE v.tenant_id = OLD.tenant_id AND v.fund_id = OLD.id AND v.status IN ('ABIERTO', 'EN_REPOSICION'))
       OR EXISTS (SELECT 1 FROM public.supplier_payment_line l
                    JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
                   WHERE l.tenant_id = OLD.tenant_id AND l.fund_id = OLD.id AND p.status = 'PENDIENTE_APROBACION')
       OR EXISTS (SELECT 1 FROM public.expense_report r
                   WHERE r.tenant_id = OLD.tenant_id AND r.fund_id = OLD.id AND r.status = 'PENDIENTE_APROBACION') THEN
      RAISE EXCEPTION 'petty_cash_fund %: a fund with open vouchers, a pending restoration or a pending report is not closed (BR-TRE-019, BR-PAY-048)',
        OLD.name USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.amount < OLD.amount AND coalesce((SELECT sum(v.amount) FROM public.petty_cash_voucher v
       WHERE v.tenant_id = OLD.tenant_id AND v.fund_id = OLD.id AND v.status IN ('ABIERTO', 'EN_REPOSICION')), 0) > NEW.amount THEN
    RAISE EXCEPTION 'petty_cash_fund %: its amount is not lowered below its open vouchers (BR-TRE-019, BR-PAY-048)', OLD.name
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER petty_cash_fund_voucher_guard_tg BEFORE UPDATE OF status, amount ON petty_cash_fund
  FOR EACH ROW EXECUTE FUNCTION petty_cash_fund_voucher_guard();

-- ---- 4. the functions restated -------------------------------------------------------------------------------------------------

-- V20261212020000's definition with the fund's account among those no adjustment, voucher or report line may name.
CREATE OR REPLACE FUNCTION supplier_payment_adjustment_proof(
  p_tenant uuid, p_account uuid, p_branch uuid, p_cost_center uuid, p_business_line uuid, p_project uuid) RETURNS boolean
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (
       SELECT 1 FROM public.account ac
        WHERE ac.tenant_id = p_tenant AND ac.id = p_account AND ac.status = 'ACTIVE' AND ac.role = 'POSTING'
          AND (NOT ac.require_cost_center OR p_cost_center IS NOT NULL)
          AND (NOT ac.require_business_line OR p_business_line IS NOT NULL)
          AND (NOT ac.require_project OR p_project IS NOT NULL)
          AND NOT EXISTS (SELECT 1 FROM public.bank_account b WHERE b.tenant_id = ac.tenant_id AND b.ledger_account_id = ac.id)
          AND NOT EXISTS (SELECT 1 FROM public.system_account sa WHERE sa.tenant_id = ac.tenant_id AND sa.account_id = ac.id)
          AND NOT EXISTS (SELECT 1 FROM public.petty_cash_fund fd WHERE fd.tenant_id = ac.tenant_id AND fd.account_id = ac.id)) THEN
    RETURN false;
  END IF;
  IF p_branch IS NOT NULL AND NOT coalesce((SELECT v.active FROM public.branch v
       WHERE v.tenant_id = p_tenant AND v.id = p_branch FOR SHARE), false) THEN RETURN false; END IF;
  IF p_cost_center IS NOT NULL AND NOT coalesce((SELECT v.active FROM public.cost_center v
       WHERE v.tenant_id = p_tenant AND v.id = p_cost_center FOR SHARE), false) THEN RETURN false; END IF;
  IF p_business_line IS NOT NULL AND NOT coalesce((SELECT v.active FROM public.business_line v
       WHERE v.tenant_id = p_tenant AND v.id = p_business_line FOR SHARE), false) THEN RETURN false; END IF;
  IF p_project IS NOT NULL AND NOT coalesce((SELECT v.active FROM public.project v
       WHERE v.tenant_id = p_tenant AND v.id = p_project FOR SHARE), false) THEN RETURN false; END IF;
  RETURN true;
END
$$;


-- V20261213400000's definition with the voucher-backed lines of a petty-cash report and the fund as the credit side.
CREATE OR REPLACE FUNCTION expense_report_guard() RETURNS trigger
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
    -- BR-PAY-047: it settles a paid employee advance, or (CAJA_CHICA, slice 14c-3) replenishes an active fund.
    IF NEW.kind = 'ANTICIPO_EMPLEADO' AND NOT EXISTS (SELECT 1 FROM public.advance a
                    WHERE a.tenant_id = NEW.tenant_id AND a.id = NEW.advance_id AND a.kind = 'EMPLEADO' AND a.status = 'PAGADO') THEN
      RAISE EXCEPTION 'expense_report %: a report settles a paid employee advance (BR-PAY-047)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.kind = 'CAJA_CHICA' AND NOT EXISTS (SELECT 1 FROM public.petty_cash_fund f
                    WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.fund_id AND f.status = 'ACTIVO') THEN
      RAISE EXCEPTION 'expense_report %: a petty-cash report replenishes an active fund (BR-PAY-047, BR-PAY-048)', NEW.number
        USING ERRCODE = 'check_violation';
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
    -- Segregation of duties: the custodian of a petty-cash fund never approves the report that replenishes it (BR-APR-007, BR-PAY-048).
    IF NEW.kind = 'CAJA_CHICA' AND EXISTS (
         SELECT 1 FROM public.petty_cash_fund f
          WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.fund_id AND f.custodian_user_id = closer) THEN
      RAISE EXCEPTION 'expense_report %: a petty-cash report is not approved by its fund''s custodian (BR-APR-007, BR-PAY-048)', OLD.number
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

-- V20261213400000's definition with the fund as the credit side of a petty-cash report and its vouchers' states.
CREATE OR REPLACE FUNCTION expense_report_agrees(p_tenant uuid, p_report uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r              record;
  a              record;
  f              record;
  s              record;
  credit_account uuid;
  credit_branch  uuid;
BEGIN
  SELECT * INTO r FROM public.expense_report WHERE tenant_id = p_tenant AND id = p_report;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'expense_report %: it does not exist (BR-PAY-047)', p_report USING ERRCODE = 'check_violation';
  END IF;
  IF r.kind = 'ANTICIPO_EMPLEADO' THEN
    SELECT number, kind, branch_id, advance_date, account_id, status INTO a FROM public.advance
     WHERE tenant_id = r.tenant_id AND id = r.advance_id;
    IF a.kind IS DISTINCT FROM 'EMPLEADO' OR r.report_date < a.advance_date THEN
      RAISE EXCEPTION 'expense_report %: it settles an employee advance, dated on or after it (BR-PAY-047)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    credit_account := a.account_id;
    credit_branch := a.branch_id;
    IF EXISTS (SELECT 1 FROM public.expense_report_line x WHERE x.tenant_id = r.tenant_id AND x.report_id = r.id AND x.voucher_id IS NOT NULL) THEN
      RAISE EXCEPTION 'expense_report %: a receipt line of an advance''s report names no voucher (BR-PAY-047)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    SELECT account_id, branch_id, amount, status INTO f FROM public.petty_cash_fund WHERE tenant_id = r.tenant_id AND id = r.fund_id
      FOR NO KEY UPDATE;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'expense_report %: it replenishes a fund of the company (BR-PAY-047, BR-PAY-048)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    credit_account := f.account_id;
    credit_branch := f.branch_id;
  END IF;
  SELECT count(*) AS n, coalesce(max(line_no), 0) AS hi, coalesce(sum(amount), 0) AS total INTO s
    FROM public.expense_report_line WHERE tenant_id = r.tenant_id AND report_id = r.id;
  IF s.n <> r.line_count OR s.hi <> r.line_count OR s.total <> r.total THEN
    RAISE EXCEPTION 'expense_report %: % lines numbered up to %, summing %, but line_count is % and total % (BR-PAY-047)', r.number, s.n, s.hi,
      s.total, r.line_count, r.total USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-048: a petty-cash report's lines are its fund's vouchers, copied as they were recorded, each in the state the report's
  -- own state gives it (EN_REPOSICION while pending, REPUESTO once posted, back out of the report once rejected or voided), and the
  -- vouchers the report holds are exactly its lines.
  IF r.kind = 'CAJA_CHICA' THEN
    -- The box never goes below 0 once a report posts, and never above its amount once one is voided; the fund's lock above
    -- serialises the reports and the payments that move it.
    IF r.status = 'CONTABILIZADO' AND public.petty_cash_fund_balance(r.tenant_id, r.fund_id) < 0 THEN
      RAISE EXCEPTION 'expense_report %: a posted petty-cash report leaves the fund''s ledger balance at 0 or more (BR-PAY-048)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF r.status = 'ANULADO' AND f.status <> 'ACTIVO' THEN
      RAISE EXCEPTION 'expense_report %: a petty-cash report of a closed fund is not voided (BR-PAY-048)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF r.status = 'ANULADO' AND public.petty_cash_fund_balance(r.tenant_id, r.fund_id) > f.amount THEN
      RAISE EXCEPTION 'expense_report %: voiding a petty-cash report leaves the fund''s ledger balance at most its amount (BR-PAY-048)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (
         SELECT 1 FROM public.expense_report_line x
           LEFT JOIN public.petty_cash_voucher v ON v.tenant_id = x.tenant_id AND v.id = x.voucher_id
          WHERE x.tenant_id = r.tenant_id AND x.report_id = r.id
            AND (v.id IS NULL OR v.fund_id <> r.fund_id OR v.voucher_date > r.report_date
                 OR v.amount <> x.amount OR v.account_id <> x.account_id OR v.branch_id <> x.branch_id
                 OR v.cost_center_id IS DISTINCT FROM x.cost_center_id OR v.business_line_id IS DISTINCT FROM x.business_line_id
                 OR v.project_id IS DISTINCT FROM x.project_id OR v.document_ref <> x.document_ref
                 OR v.voucher_date <> x.document_date OR v.description <> x.description OR v.issuer_name IS DISTINCT FROM x.issuer_name
                 OR NOT (CASE r.status
                           WHEN 'PENDIENTE_APROBACION' THEN v.status = 'EN_REPOSICION' AND v.report_id = r.id
                           WHEN 'CONTABILIZADO' THEN v.status = 'REPUESTO' AND v.report_id = r.id
                           ELSE v.report_id IS DISTINCT FROM r.id END))) THEN
      RAISE EXCEPTION 'expense_report %: each line is a voucher of its fund, copied whole and held by the report while it is live (BR-PAY-047, BR-PAY-048)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
    IF (SELECT count(*) FROM public.petty_cash_voucher v WHERE v.tenant_id = r.tenant_id AND v.report_id = r.id)
         <> (CASE WHEN r.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') THEN r.line_count ELSE 0 END) THEN
      RAISE EXCEPTION 'expense_report %: the vouchers it holds are its lines while it is live and none otherwise (BR-PAY-048)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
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
    -- Lines 1..n debit each receipt's account with its dimensions; line n + 1 credits the advance's (or the fund's) account for the
    -- total, with the advance's (or the fund's) branch and no other dimension.
    IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id) <> r.line_count + 1
       OR EXISTS (
         SELECT 1 FROM public.journal_entry_line l
          WHERE l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id
            AND NOT (
              (l.line_no = r.line_count + 1 AND l.debit = 0 AND l.credit = r.total AND l.account_id = credit_account
               AND l.branch_id = credit_branch AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
              OR EXISTS (
                SELECT 1 FROM public.expense_report_line x
                 WHERE x.tenant_id = r.tenant_id AND x.report_id = r.id AND x.line_no = l.line_no
                   AND l.debit = x.amount AND l.credit = 0 AND l.account_id = x.account_id AND l.branch_id IS NOT DISTINCT FROM x.branch_id
                   AND l.cost_center_id IS NOT DISTINCT FROM x.cost_center_id AND l.business_line_id IS NOT DISTINCT FROM x.business_line_id
                   AND l.project_id IS NOT DISTINCT FROM x.project_id))) THEN
      RAISE EXCEPTION 'expense_report %: its entry debits each receipt''s account and credits the advance''s or the fund''s account for the total (BR-JRN-014, BR-PAY-047)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF r.kind = 'ANTICIPO_EMPLEADO' THEN
    PERFORM public.advance_agrees(r.tenant_id, r.advance_id);
  END IF;
END
$$;

-- V20261213400000's definition with the FONDO line: an employee custodian's payee test, the bank amount's fund restorations and the
-- line's place among the debits.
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
         count(*) FILTER (WHERE l.kind = 'FONDO') AS fund_lines,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'APLICACION'), 0) AS applied,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'REGULARIZACION'), 0) AS regularised,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'COMPENSACION'), 0) AS offsets,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'ANTICIPO'), 0) AS advances,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'FONDO'), 0) AS funds,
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
                             -- BR-PAY-048: a fund's restoring line goes to an employee payee, who is the fund's custodian while the
                             -- payment is pending (the posting's own checks are petty_cash_fund_payment_agrees').
                             WHEN 'FONDO' THEN coalesce(p.payee_kind = 'EMPLOYEE' AND (p.status <> 'PENDIENTE_APROBACION'
                               OR (fd.status = 'ACTIVO' AND emp.user_id IS NOT NULL AND emp.user_id = fd.custodian_user_id)), false)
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
    LEFT JOIN public.petty_cash_fund fd ON fd.tenant_id = l.tenant_id AND fd.id = l.fund_id
    LEFT JOIN public.employee emp ON emp.tenant_id = p.tenant_id AND emp.id = p.employee_id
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
           FROM (SELECT l.line_no, CASE WHEN l.kind IN ('APLICACION', 'ANTICIPO', 'REGULARIZACION', 'FONDO') THEN 0
                                        WHEN l.kind = 'AJUSTE' AND l.side = 'DEBITO' THEN 1 ELSE 2 END AS cls
                   FROM public.supplier_payment_line l WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment) c) d
        WHERE d.prev > d.cls) THEN
    RAISE EXCEPTION 'supplier_payment %: the lines run by kind: invoices, advances, fund restorations and ABONO applications, adjustment debits, then adjustment credits and offsets (BR-PAY-043, BR-PAY-052)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-044: an employee is paid advances and adjustments only, at least one advance (no invoice, note or offset).
  IF p.payee_kind = 'EMPLOYEE' AND (s.advance_lines + s.fund_lines = 0 OR s.n <> s.advance_lines + s.fund_lines + s.adjustments) THEN
    RAISE EXCEPTION 'supplier_payment %: an employee is paid by advance, fund and adjustment lines only, at least one advance or fund (BR-PAY-044, BR-PAY-048)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF s.applied + s.regularised <> p.total::numeric THEN
    RAISE EXCEPTION 'supplier_payment %: its total is not its lines'' sum (the APLICACION and REGULARIZACION lines, BR-PAY-006)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF s.isr <> p.isr_total::numeric THEN
    RAISE EXCEPTION 'supplier_payment %: its isr_total is not its lines'' ISR (BR-PAY-026)', p.number USING ERRCODE = 'check_violation';
  END IF;
  IF p.bank_amount::numeric <> s.applied + s.regularised - s.isr + s.advances + s.funds + s.adj_debits - s.adj_credits - s.offsets THEN
    RAISE EXCEPTION 'supplier_payment %: its bank amount is its total less the ISR plus its advances, fund restorations and adjustment debits less its adjustment credits and offsets (BR-PAY-018, BR-PAY-043, BR-PAY-045, BR-PAY-048, BR-PAY-052)',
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


-- V20261213050000's definition with a FONDO line's debit on the fund's account and the fund's branch.
CREATE OR REPLACE FUNCTION public.supplier_payment_entry_agrees(p_tenant uuid, p_payment uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  p     record;
  k     integer;
  adv   bigint;
  adjd  bigint;
  dn    integer;
  fnd   bigint;
BEGIN
  SELECT * INTO p FROM public.supplier_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_payment %: an entry of a supplier payment needs its payment (BR-JRN-014)', p_payment
      USING ERRCODE = 'check_violation';
  END IF;
  IF p.status IN ('PENDIENTE_APROBACION', 'RECHAZADO') THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = p.tenant_id AND e.document_type = 'SUPPLIER_PAYMENT' AND e.document_id = p.id) THEN
      RAISE EXCEPTION 'supplier_payment %: a % payment has no entry (BR-PAY-018)', p.number, p.status
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.isr_withholding w
                WHERE w.tenant_id = p.tenant_id AND w.source_type = 'SUPPLIER_PAYMENT' AND w.source_id = p.id) THEN
      RAISE EXCEPTION 'supplier_payment %: a % payment has no withholding (BR-PAY-005)', p.number, p.status
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  SELECT count(*) FILTER (WHERE l.isr_amount > 0),
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'ANTICIPO'), 0),
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'AJUSTE' AND l.side = 'DEBITO'), 0),
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'FONDO'), 0),
         count(*) FILTER (WHERE NOT (l.kind = 'COMPENSACION' OR (l.kind = 'AJUSTE' AND l.side = 'CREDITO')))
    INTO k, adv, adjd, fnd, dn
    FROM public.supplier_payment_line l WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = p.tenant_id AND e.id = p.entry_id AND e.origin = 'PURCHASING' AND e.type = 'EG'
          AND e.document_type = 'SUPPLIER_PAYMENT' AND e.document_id = p.id AND e.document_purpose = 'MAIN'
          AND e.document_date = p.payment_date AND e.total = p.total + adv + adjd + fnd AND e.reference = p.number
          AND e.line_count = p.line_count + k + 1
          AND e.status = CASE p.status WHEN 'CONTABILIZADO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'supplier_payment %: its entry must be its own, of its date and total, posted while it is posted and voided once it is annulled (BR-JRN-014, BR-PAY-018)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = p.tenant_id AND l.entry_id = p.entry_id)
       <> p.line_count + k + 1
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = p.tenant_id AND l.entry_id = p.entry_id
          AND NOT (
            (l.line_no = p.line_count + k + 1 AND l.debit = 0 AND l.credit = p.bank_amount AND l.account_id = p.bank_ledger_account_id
             AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR EXISTS (
              -- Slice 14c-1 part b: the invoice entry's first credit line, its payables (BR-PAY-012, BR-JRN-015).
              SELECT 1 FROM public.supplier_payment_line pl
                JOIN public.supplier_invoice i ON i.tenant_id = pl.tenant_id AND i.id = pl.invoice_id
                JOIN public.journal_entry_line il ON il.tenant_id = i.tenant_id AND il.entry_id = i.entry_id
                 AND il.line_no = (SELECT min(c.line_no) FROM public.journal_entry_line c
                                    WHERE c.tenant_id = i.tenant_id AND c.entry_id = i.entry_id AND c.credit > 0)
               WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.line_no = l.line_no AND pl.kind = 'APLICACION'
                 AND l.debit = pl.amount AND l.credit = 0 AND il.credit >= pl.amount AND il.account_id = l.account_id
                 AND il.branch_id IS NOT DISTINCT FROM l.branch_id AND il.cost_center_id IS NOT DISTINCT FROM l.cost_center_id
                 AND il.business_line_id IS NOT DISTINCT FROM l.business_line_id
                 AND il.project_id IS NOT DISTINCT FROM l.project_id)
            OR EXISTS (
              -- BR-PAY-045: an ANTICIPO line debits the account the advance lives on, with its branch.
              SELECT 1 FROM public.supplier_payment_line pl
                JOIN public.advance a ON a.tenant_id = pl.tenant_id AND a.id = pl.advance_id
               WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.line_no = l.line_no AND pl.kind = 'ANTICIPO'
                 AND l.debit = pl.amount AND l.credit = 0 AND l.account_id = a.account_id AND l.branch_id = a.branch_id
                 AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR EXISTS (
              -- Slice 14c-3 (BR-PAY-048): a FONDO line debits the fund's account with the fund's branch, no other dimension.
              SELECT 1 FROM public.supplier_payment_line pl
                JOIN public.petty_cash_fund fd ON fd.tenant_id = pl.tenant_id AND fd.id = pl.fund_id
               WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.line_no = l.line_no AND pl.kind = 'FONDO'
                 AND l.debit = pl.amount AND l.credit = 0 AND l.account_id = fd.account_id AND l.branch_id = fd.branch_id
                 AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR EXISTS (
              -- Slice 14d-2 (BR-PAY-051, BR-JRN-015): a REGULARIZACION line copies the credit line of its ABONO note's entry, the
              -- supplier-side line, with its account and dimensions.
              SELECT 1 FROM public.supplier_payment_line pl
                JOIN public.supplier_regularisation r ON r.tenant_id = pl.tenant_id AND r.id = pl.regularisation_id
                JOIN public.journal_entry_line rl ON rl.tenant_id = r.tenant_id AND rl.entry_id = r.entry_id AND rl.credit > 0
               WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.line_no = l.line_no AND pl.kind = 'REGULARIZACION'
                 AND r.kind = 'ABONO' AND l.debit = pl.amount AND l.credit = 0 AND rl.credit >= pl.amount
                 AND rl.account_id = l.account_id AND rl.branch_id IS NOT DISTINCT FROM l.branch_id
                 AND rl.cost_center_id IS NOT DISTINCT FROM l.cost_center_id
                 AND rl.business_line_id IS NOT DISTINCT FROM l.business_line_id AND rl.project_id IS NOT DISTINCT FROM l.project_id)
            OR EXISTS (
              -- BR-PAY-043: an adjustment copies nothing; its entry line is pinned to the line's account, side and dimensions. A
              -- debit sits at its own number, a credit after the ISR credits, k lines on.
              SELECT 1 FROM public.supplier_payment_line pl
               WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.kind = 'AJUSTE'
                 AND l.account_id = pl.account_id
                 AND l.branch_id IS NOT DISTINCT FROM pl.branch_id AND l.cost_center_id IS NOT DISTINCT FROM pl.cost_center_id
                 AND l.business_line_id IS NOT DISTINCT FROM pl.business_line_id AND l.project_id IS NOT DISTINCT FROM pl.project_id
                 AND ((pl.side = 'DEBITO' AND l.line_no = pl.line_no AND l.debit = pl.amount AND l.credit = 0)
                      OR (pl.side = 'CREDITO' AND l.line_no = pl.line_no + k AND l.credit = pl.amount AND l.debit = 0)))
            OR EXISTS (
              -- Slice 14d-2 (BR-PAY-052): a COMPENSACION line credits the account its source debited (a CARGO note's supplier-side
              -- account, a credit note's debit-balance account) with the source's branch and no other dimension, k lines on.
              SELECT 1 FROM public.supplier_payment_line pl
                LEFT JOIN public.supplier_regularisation r ON r.tenant_id = pl.tenant_id AND r.id = pl.regularisation_id
                LEFT JOIN public.supplier_credit_note c ON c.tenant_id = pl.tenant_id AND c.id = pl.credit_note_id
               WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.kind = 'COMPENSACION'
                 AND l.line_no = pl.line_no + k AND l.credit = pl.amount AND l.debit = 0
                 AND l.account_id = coalesce(r.side_account_id, c.debit_account_id) AND l.branch_id = coalesce(r.branch_id, c.branch_id)
                 AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR EXISTS (
              -- The ISR credit: the r-th line with ISR credits its withholding's account at line D + r.
              SELECT 1 FROM (
                SELECT pl.line_no, pl.isr_amount, row_number() OVER (ORDER BY pl.line_no) AS r
                  FROM public.supplier_payment_line pl
                 WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.isr_amount > 0) x
                JOIN public.isr_withholding w ON w.tenant_id = p.tenant_id AND w.source_type = 'SUPPLIER_PAYMENT'
                                              AND w.source_id = p.id AND w.line_no = x.line_no
               WHERE l.line_no = dn + x.r AND l.debit = 0 AND l.credit = x.isr_amount AND l.account_id = w.account_id
                 AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL))) THEN
    RAISE EXCEPTION 'supplier_payment %: each debit of its entry copies the payables credit of the entry of the invoice it pays or of the ABONO note it applies, debits its advance''s or its fund''s account or is its adjustment, each offset credits the account its source debited, each ISR withheld is credited to its withholding''s account, and its last line credits the bank''s ledger account for the bank amount (BR-JRN-015, BR-PAY-018, BR-PAY-043, BR-PAY-045, BR-PAY-048, BR-PAY-052)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-005: exactly one withholding per line with ISR, of that line's figures, in the state of the payment.
  IF (SELECT count(*) FROM public.isr_withholding w
       WHERE w.tenant_id = p.tenant_id AND w.source_type = 'SUPPLIER_PAYMENT' AND w.source_id = p.id) <> k
     OR EXISTS (
       SELECT 1 FROM public.supplier_payment_line pl
         JOIN public.supplier_invoice i ON i.tenant_id = pl.tenant_id AND i.id = pl.invoice_id
        WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.isr_amount > 0
          AND NOT EXISTS (
            SELECT 1 FROM public.isr_withholding w
             WHERE w.tenant_id = p.tenant_id AND w.source_type = 'SUPPLIER_PAYMENT' AND w.source_id = p.id AND w.line_no = pl.line_no
               AND w.amount = pl.isr_amount AND w.suggested = pl.isr_suggested AND w.base = i.isr_base
               AND w.supplier_id = p.supplier_id AND w.invoice_id = pl.invoice_id AND w.withholding_date = p.payment_date
               AND (CASE p.status WHEN 'CONTABILIZADO' THEN w.status IN ('PENDIENTE_SAT', 'EN_PAGO_SAT', 'PAGADA_SAT')
                                  ELSE w.status = 'ANULADA' END))) THEN
    RAISE EXCEPTION 'supplier_payment %: a posted payment has one withholding for each line with ISR, annulled once the payment is voided (BR-PAY-005)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                  WHERE b.tenant_id = p.tenant_id AND b.id = p.bank_account_id AND b.has_movements
                    AND b.ledger_account_id = p.bank_ledger_account_id) THEN
    RAISE EXCEPTION 'supplier_payment %: its bank account is marked as having movements and still names the account it credited (BR-TRE-008)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
END
$function$;


-- V20261213050000's definition with the fund after the advances.
CREATE OR REPLACE FUNCTION supplier_payment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_id uuid;
BEGIN
  IF TG_TABLE_NAME = 'supplier_payment_line' THEN
    PERFORM public.supplier_payment_lines_agree(NEW.tenant_id, NEW.payment_id);
    -- The notes first, then the invoice, then the advance: the order every writer of a payment takes (a note's void locks the note,
    -- then the supplier).
    IF NEW.regularisation_id IS NOT NULL THEN
      PERFORM public.supplier_regularisation_agrees(NEW.tenant_id, NEW.regularisation_id);
    END IF;
    IF NEW.credit_note_id IS NOT NULL THEN
      PERFORM public.supplier_credit_note_offset_agrees(NEW.tenant_id, NEW.credit_note_id);
    END IF;
    IF NEW.invoice_id IS NOT NULL THEN
      PERFORM public.supplier_invoice_payments_hold(NEW.tenant_id, NEW.invoice_id);
    END IF;
    IF NEW.advance_id IS NOT NULL THEN
      PERFORM public.advance_agrees(NEW.tenant_id, NEW.advance_id);
    END IF;
    -- Slice 14c-3: the fund after the advances (every writer of a payment locks it last, UseCase-PAY.md).
    IF NEW.fund_id IS NOT NULL THEN
      PERFORM public.petty_cash_fund_payment_agrees(NEW.tenant_id, NEW.payment_id, NEW.fund_id);
    END IF;
    RETURN NULL;
  END IF;
  PERFORM public.supplier_payment_lines_agree(NEW.tenant_id, NEW.id);
  PERFORM public.supplier_payment_entry_agrees(NEW.tenant_id, NEW.id);
  -- Only an insert or a change of status can move what an advance or a note holds: a late reference (BR-PAY-029) locks none.
  -- The notes first, in id order, then the invoices, then the advances (a note's void locks the note, then the supplier).
  IF TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM NEW.status THEN
    FOR v_id IN SELECT regularisation_id FROM public.supplier_payment_line
                 WHERE tenant_id = NEW.tenant_id AND payment_id = NEW.id AND regularisation_id IS NOT NULL ORDER BY regularisation_id LOOP
      PERFORM public.supplier_regularisation_agrees(NEW.tenant_id, v_id);
    END LOOP;
    FOR v_id IN SELECT credit_note_id FROM public.supplier_payment_line
                 WHERE tenant_id = NEW.tenant_id AND payment_id = NEW.id AND credit_note_id IS NOT NULL ORDER BY credit_note_id LOOP
      PERFORM public.supplier_credit_note_offset_agrees(NEW.tenant_id, v_id);
    END LOOP;
  END IF;
  IF NEW.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') THEN
    FOR v_id IN SELECT invoice_id FROM public.supplier_payment_line
                 WHERE tenant_id = NEW.tenant_id AND payment_id = NEW.id AND invoice_id IS NOT NULL ORDER BY invoice_id LOOP
      PERFORM public.supplier_invoice_payments_hold(NEW.tenant_id, v_id);
    END LOOP;
  END IF;
  IF TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM NEW.status THEN
    FOR v_id IN SELECT advance_id FROM public.supplier_payment_line
                 WHERE tenant_id = NEW.tenant_id AND payment_id = NEW.id AND advance_id IS NOT NULL ORDER BY advance_id LOOP
      PERFORM public.advance_agrees(NEW.tenant_id, v_id);
    END LOOP;
    FOR v_id IN SELECT fund_id FROM public.supplier_payment_line
                 WHERE tenant_id = NEW.tenant_id AND payment_id = NEW.id AND fund_id IS NOT NULL ORDER BY fund_id LOOP
      PERFORM public.petty_cash_fund_payment_agrees(NEW.tenant_id, NEW.id, v_id);
    END LOOP;
  END IF;
  RETURN NULL;
END
$$;


-- ---- 5. grants and tenancy ---------------------------------------------------------------------------------------------------------

GRANT EXECUTE ON FUNCTION petty_cash_voucher_agrees(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION petty_cash_fund_payment_agrees(uuid, uuid, uuid) TO bba_app;

ALTER TABLE petty_cash_voucher ENABLE ROW LEVEL SECURITY;
ALTER TABLE petty_cash_voucher FORCE ROW LEVEL SECURITY;
CREATE POLICY petty_cash_voucher_isolation ON petty_cash_voucher
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PAY-065 inserts a voucher (status and version take their defaults); UC-PAY-066 discards one; a petty-cash report moves its state.
GRANT SELECT ON petty_cash_voucher TO bba_app;
GRANT INSERT (id, tenant_id, fund_id, voucher_no, voucher_date, description, document_kind, document_ref, issuer_nit, issuer_name,
  account_id, branch_id, cost_center_id, business_line_id, project_id, amount, created_at, created_by, updated_at, updated_by)
  ON petty_cash_voucher TO bba_app;
GRANT UPDATE (status, report_id, discard_reason, discarded_at, discarded_by, updated_at, updated_by, version) ON petty_cash_voucher TO bba_app;
