-- Petty-cash fund: a custodian is not changed around an approval, slice 14c-3 fix (2026-12-12; db-reviewer finding on
-- V20261213700100). Owning module: purchasing (the rule is purchasing's, the table treasury's, as petty_cash_fund_voucher_guard already
-- is). Implements: BR-TRE-019 and BR-PAY-048 as revised, BR-APR-007; UC-TRE-035 (E9).
--
-- The custodian clauses of expense_report_guard and petty_cash_fund_payment_agrees compare the approver with the fund's CURRENT
-- custodian, and the column could change at any time (petty_cash_fund_guard checks only that the new one is active): one holder of the
-- fund-update and approve permissions could set the custodian to Z, approve as the old custodian C, and set it back to C.
--
-- 1. petty_cash_fund_voucher_guard, restated whole from V20261213700100 (its only text) with one clause: a custodian is not changed
--    while the fund has an open voucher, a pending restoring payment or a pending petty-cash report, the three the close already waits
--    for. Its trigger is dropped and created again with custodian_user_id in the column list (an UPDATE OF fires on the SET list). It
--    lives here, not in treasury's petty_cash_fund_guard, because it reads purchasing's tables (the module that owns the rule owns the
--    function: no function of treasury reads a table above it). The fund's row is locked by the UPDATE itself, and every writer of a
--    fund's documents locks the fund FOR NO KEY UPDATE, so the three EXISTS are read with the writers serialised.
-- 2. expense_report_agrees, restated whole from V20261213700100 (its newest text), reads the fund's custodian under the fund's lock it
--    already takes and refuses a posted petty-cash report whose APPROVE step is the custodian's. A deferred check cannot know the
--    transition, so it holds for the report while it is CONTABILIZADO: the guard of 1 keeps the custodian from becoming the approver
--    of a pending report, and a custodian made one after the posting does not matter because a posted report is then only voided
--    (status ANULADO, which this clause skips).
--
-- petty_cash_fund_payment_agrees is not restated: its custodian clause (CONTABILIZADO, APPROVE step of the round is the custodian) is
-- right once the custodian cannot move while a restoring payment is pending.
-- No table, no grant (trigger functions take none; expense_report_agrees keeps its grant), no backfill, no new definer function.

-- ---- 1. the fund's guard -------------------------------------------------------------------------------------------------------------

-- V20261213700100's definition with the custodian's change added.
CREATE OR REPLACE FUNCTION petty_cash_fund_voucher_guard() RETURNS trigger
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
  -- BR-APR-007, BR-PAY-048: the custodian is the one person who never approves the fund's replenishment, so who it is does not
  -- change while an approval or a voucher is open.
  IF NEW.custodian_user_id IS DISTINCT FROM OLD.custodian_user_id THEN
    IF EXISTS (SELECT 1 FROM public.petty_cash_voucher v
                WHERE v.tenant_id = OLD.tenant_id AND v.fund_id = OLD.id AND v.status IN ('ABIERTO', 'EN_REPOSICION'))
       OR EXISTS (SELECT 1 FROM public.supplier_payment_line l
                    JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
                   WHERE l.tenant_id = OLD.tenant_id AND l.fund_id = OLD.id AND p.status = 'PENDIENTE_APROBACION')
       OR EXISTS (SELECT 1 FROM public.expense_report r
                   WHERE r.tenant_id = OLD.tenant_id AND r.fund_id = OLD.id AND r.status = 'PENDIENTE_APROBACION') THEN
      RAISE EXCEPTION 'petty_cash_fund %: its custodian does not change while it has an open voucher, a pending restoration or a pending report (BR-APR-007, BR-PAY-048)',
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
DROP TRIGGER petty_cash_fund_voucher_guard_tg ON petty_cash_fund;
CREATE TRIGGER petty_cash_fund_voucher_guard_tg BEFORE UPDATE OF status, amount, custodian_user_id ON petty_cash_fund
  FOR EACH ROW EXECUTE FUNCTION petty_cash_fund_voucher_guard();

-- ---- 2. the report's agreement ---------------------------------------------------------------------------------------------------------

-- V20261213700100's definition with the custodian read again under the fund's lock.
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
    SELECT account_id, branch_id, amount, status, custodian_user_id INTO f FROM public.petty_cash_fund WHERE tenant_id = r.tenant_id AND id = r.fund_id
      FOR NO KEY UPDATE;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'expense_report %: it replenishes a fund of the company (BR-PAY-047, BR-PAY-048)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    credit_account := f.account_id;
    credit_branch := f.branch_id;
    -- Segregation of duties, again under the fund's lock (BR-APR-007, BR-PAY-048): a posted petty-cash report was not approved by the
    -- fund's custodian as the fund stands now; the fund's guard keeps the custodian from changing while a report waits.
    IF r.status = 'CONTABILIZADO' AND EXISTS (
         SELECT 1 FROM public.approval_step st
          WHERE st.tenant_id = r.tenant_id AND st.round_id = r.current_round_id AND st.kind = 'APPROVE' AND st.actor_id = f.custodian_user_id) THEN
      RAISE EXCEPTION 'expense_report %: a posted petty-cash report was not approved by its fund''s custodian, read again under the fund''s lock (BR-APR-007, BR-PAY-048)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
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
