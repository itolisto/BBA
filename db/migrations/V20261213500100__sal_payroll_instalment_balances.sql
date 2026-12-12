-- The functions and triggers that make a payroll deduction lower a sale's balance (slice 20f, 2026-12-12; BR-PRL-034, BR-CLI-005 as
-- revised, BR-JRN-016 as widened). Owning module: sales (sales.sal), with two restatements of payroll's own agreement and of the
-- ledger's line guard that this slice's tables make necessary (the one-time exception 13b recorded: the upper module proves its own
-- pair). After V20261213500000 (the tables). Implements UC-SAL-047, UC-SAL-048, UC-PRL-022, UC-PRL-025.
--
-- 1. New: payroll_receivable_copy (whether an entry line of a payroll run copies the debit line of a deducted sale's entry),
--    sale_payroll_deduction_agrees (a run's deductions against its status and its DESCUENTO_TIENDA lines) and the per-row deferred
--    check of a deduction, with their triggers (the balance's, the row's).
-- 2. sale_receipts_hold, customer_balance_write and customer_balance_drift, restated from V20261213100000__sal_sale_note (their newest
--    text): a live deduction is held with the receipts, the abonos and the credit notes (at most the sale's total, and a sale with one
--    is not voided, asked or done), lowers the customer's balance in the transaction that approves the run, and gives it back when the
--    run's void releases it.
-- 3. journal_entry_line_account_guard, restated from V20261213100000__sal_sale_note: the credit lines of a PAYROLL / PL entry that copy
--    a deducted sale's receivable line join the copied-line exemption in its six places, and only those (payroll_receivable_copy).
-- 4. payroll_run_entry_agrees, restated from V20261212040000__prl_payroll_run: the receivable credit lines are proved against the
--    run's deductions and the deductions against the run's state and lines.
-- The codes (the document PAYROLL_RUN, type PL, the roles) are registered; nothing of them is restated.

-- 1 ---------------------------------------------------------------------------------------------------------------------------------
-- Whether a line of a payroll run's entry (account and dimensions) is the copy of the debit line (line 1) of the entry of a sale the
-- run deducted from. An invoker function over the run's deductions, which the run's approval writes before it posts the entry.
CREATE FUNCTION payroll_receivable_copy(p_tenant uuid, p_run uuid, p_account uuid, p_branch uuid, p_cost_centre uuid, p_business_line uuid, p_project uuid)
RETURNS boolean
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT EXISTS (
    SELECT 1 FROM public.sale_payroll_deduction d
      JOIN public.sale s ON s.tenant_id = d.tenant_id AND s.id = d.sale_id
      JOIN public.journal_entry_line sl ON sl.tenant_id = s.tenant_id AND sl.entry_id = s.entry_id AND sl.line_no = 1
     WHERE d.tenant_id = p_tenant AND d.payroll_run_id = p_run
       AND sl.account_id = p_account
       AND sl.branch_id IS NOT DISTINCT FROM p_branch AND sl.cost_center_id IS NOT DISTINCT FROM p_cost_centre
       AND sl.business_line_id IS NOT DISTINCT FROM p_business_line AND sl.project_id IS NOT DISTINCT FROM p_project)
$$;

-- A run's deductions against its state and its lines (BR-PRL-034): none unless the run is APROBADA, PAGADA or ANULADA; while it
-- stands every one live, once annulled every one released; and their sum is the sum of the run's DESCUENTO_TIENDA lines. Run by
-- payroll_run_entry_agrees, which the run's own deferred triggers fire once per run.
CREATE FUNCTION sale_payroll_deduction_agrees(p_tenant uuid, p_run uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r      record;
  d      record;
  lines  bigint;
BEGIN
  SELECT number, status INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = p_run;
  IF NOT FOUND THEN
    RETURN;
  END IF;
  SELECT count(*) AS n, count(*) FILTER (WHERE released_at IS NULL) AS live, coalesce(sum(amount), 0) AS total INTO d
    FROM public.sale_payroll_deduction WHERE tenant_id = p_tenant AND payroll_run_id = p_run;
  IF r.status NOT IN ('APROBADA', 'PAGADA', 'ANULADA') THEN
    IF d.n > 0 THEN
      RAISE EXCEPTION 'payroll_run %: a % run has no store deductions (BR-PRL-034)', r.number, r.status USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF r.status = 'ANULADA' AND d.live <> 0 THEN
    RAISE EXCEPTION 'payroll_run %: an annulled run releases its store deductions (BR-PRL-032, BR-PRL-034)', r.number USING ERRCODE = 'check_violation';
  END IF;
  IF r.status <> 'ANULADA' AND d.live <> d.n THEN
    RAISE EXCEPTION 'payroll_run %: a standing run''s store deductions are all live (BR-PRL-034)', r.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT coalesce(sum(amount), 0) INTO lines FROM public.payroll_run_line
   WHERE tenant_id = p_tenant AND run_id = p_run AND concept = 'DESCUENTO_TIENDA';
  IF d.total <> lines THEN
    RAISE EXCEPTION 'payroll_run %: its store deductions add up to % and its DESCUENTO_TIENDA lines to % (BR-PRL-034)', r.number, d.total, lines
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The deferred check of one deduction, at commit: its sale still holds within its total (sale_receipts_hold) and its run stands
-- while it is live and is annulled once it is released. The aggregate proof is the run's, once per run.
CREATE FUNCTION sale_payroll_deduction_row_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  st  text;
BEGIN
  PERFORM public.sale_receipts_hold(NEW.tenant_id, NEW.sale_id);
  SELECT status INTO st FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.payroll_run_id;
  IF NEW.released_at IS NULL AND (st IS NULL OR st NOT IN ('APROBADA', 'PAGADA')) THEN
    RAISE EXCEPTION 'sale_payroll_deduction: a live deduction belongs to an approved run, not a % one (BR-PRL-034)', st USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.released_at IS NOT NULL AND st IS DISTINCT FROM 'ANULADA' THEN
    RAISE EXCEPTION 'sale_payroll_deduction: a deduction is released only with its run annulled (BR-PRL-032, BR-PRL-034)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

GRANT EXECUTE ON FUNCTION payroll_receivable_copy(uuid, uuid, uuid, uuid, uuid, uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION sale_payroll_deduction_agrees(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION sale_payroll_deduction_row_check() TO bba_app;

-- 2 -----------------------------------------------------------------------------------------------------------------------------
-- Restated from V20261213100000__sal_sale_note (their newest text).

CREATE OR REPLACE FUNCTION sale_receipts_hold(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s     record;
  held  numeric;
  ded   numeric;
  w     record;
  cap   bigint;
BEGIN
  SELECT number, status, fel_status, total, vat_total INTO s FROM public.sale
   WHERE tenant_id = p_tenant AND id = p_sale FOR NO KEY UPDATE;
  -- 15c: what the posted receipts and the posted abonos apply.
  SELECT coalesce(sum(y.amount), 0) INTO held FROM (
    SELECT x.amount FROM public.receipt_application x
      JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
     WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO'
    UNION ALL
    SELECT a.amount FROM public.customer_note_application a
      JOIN public.customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id
     WHERE a.tenant_id = p_tenant AND a.sale_id = p_sale AND n.status = 'CONTABILIZADA'
    UNION ALL
    -- 15d (BR-SAL-040): a credit note refunded to the sale's balance (SALDO) lowers it while it is authorised.
    SELECT t.total FROM public.sale_note t
     WHERE t.tenant_id = p_tenant AND t.sale_id = p_sale AND t.type = 'NCV' AND t.refund_form = 'SALDO' AND t.status = 'AUTORIZADA'
    UNION ALL
    -- 20f (BR-PRL-034): what an approved payroll run deducted from the sale and no void released.
    SELECT d.amount FROM public.sale_payroll_deduction d
     WHERE d.tenant_id = p_tenant AND d.sale_id = p_sale AND d.released_at IS NULL) y;
  SELECT coalesce(sum(d.amount), 0) INTO ded FROM public.sale_payroll_deduction d
   WHERE d.tenant_id = p_tenant AND d.sale_id = p_sale AND d.released_at IS NULL;
  -- The texts of 15c and 15d are kept as they were while no deduction is in play; a deduction has its own (the tests of the earlier
  -- slices assert theirs).
  IF held > 0 AND (s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO') THEN
    IF held > ded THEN
      RAISE EXCEPTION 'sale %: a % / % sale has a posted receipt or abono (BR-SAL-011, BR-SAL-017, BR-SAL-040)', s.number, s.status, s.fel_status
        USING ERRCODE = 'check_violation';
    END IF;
    RAISE EXCEPTION 'sale %: a % / % sale has a payroll deduction (BR-PRL-034)', s.number, s.status, s.fel_status
      USING ERRCODE = 'check_violation';
  END IF;
  IF held > s.total THEN
    IF ded = 0 THEN
      RAISE EXCEPTION 'sale %: its posted receipts and abonos apply % of a total of % (BR-SAL-017, BR-SAL-036, BR-SAL-040)', s.number, held, s.total
        USING ERRCODE = 'check_violation';
    END IF;
    RAISE EXCEPTION 'sale %: its posted receipts, abonos and payroll deductions apply % of a total of % (BR-SAL-017, BR-SAL-036, BR-SAL-040, BR-PRL-034)', s.number, held, s.total
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, coalesce(sum(x.vat_withheld), 0) AS withheld INTO w
    FROM public.receipt_application x
    JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
   WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO' AND x.vat_withheld > 0;
  IF w.n > 1 THEN
    RAISE EXCEPTION 'sale %: % posted receipts withhold its IVA; at most one does (BR-SAL-035)', s.number, w.n
      USING ERRCODE = 'check_violation';
  END IF;
  -- 14f (BR-SAL-035): at most one live receipt withholds the sale's IVA, and never more than 15 % of it, half up (the security review
  -- of 2026-12-11; before it, the whole IVA).
  cap := (s.vat_total * 1500 + 5000) / 10000;
  IF w.withheld > cap THEN
    RAISE EXCEPTION 'sale %: its IVA withheld % is above 15 %% of its IVA %, % (BR-SAL-035)', s.number, w.withheld, s.vat_total, cap
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;


CREATE OR REPLACE FUNCTION customer_balance_write() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n      bigint;
  delta  bigint;
BEGIN
  IF TG_TABLE_NAME = 'customer_note' THEN
    -- 15c (BR-SAL-036, BR-CLI-005): a posted cargo adds to the balance, a posted abono lowers it, and a void gives it back. The row is
    -- created when missing (a cargo to a customer with no credit sale has none yet). An abono over the balance is refused by the table's check.
    IF OLD.status = 'PENDIENTE' AND NEW.status = 'CONTABILIZADA' THEN
      delta := CASE NEW.kind WHEN 'CARGO' THEN NEW.amount ELSE -NEW.amount END;
    ELSIF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
      delta := CASE NEW.kind WHEN 'CARGO' THEN -NEW.amount ELSE NEW.amount END;
    ELSE
      RETURN NULL;
    END IF;
    -- The update comes first: a negative delta in an insert's proposed row would break the balance's check before the conflict is seen.
    UPDATE public.customer_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id AND customer_id = NEW.customer_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n = 0 THEN
      IF delta < 0 THEN
        RAISE EXCEPTION 'customer_balance: no balance for the customer of a customer note' USING ERRCODE = 'check_violation';
      END IF;
      INSERT INTO public.customer_balance (tenant_id, customer_id, balance) VALUES (NEW.tenant_id, NEW.customer_id, delta)
      ON CONFLICT (tenant_id, customer_id) DO UPDATE SET balance = public.customer_balance.balance + EXCLUDED.balance;
    END IF;
    RETURN NULL;
  END IF;
  IF TG_TABLE_NAME = 'sale_note' THEN
    -- 15d (BR-SAL-040, BR-CLI-005): an authorised credit note refunded to the sale's balance lowers the customer's balance, and its
    -- cancellation gives it back. Any other form (stage 4) leaves the balance as it is.
    IF NEW.refund_form IS DISTINCT FROM 'SALDO' THEN
      RETURN NULL;
    ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'AUTORIZADA' THEN
      delta := -NEW.total;
    ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'ANULADA' THEN
      delta := NEW.total;
    ELSE
      RETURN NULL;
    END IF;
    UPDATE public.customer_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id AND customer_id = NEW.customer_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'customer_balance: no balance for the customer of a credit note' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  IF TG_TABLE_NAME = 'sale_payroll_deduction' THEN
    -- 20f (BR-PRL-034, BR-CLI-005): a payroll deduction lowers the balance of its sale's customer when its run's approval writes it,
    -- and its release at the run's void gives it back.
    IF TG_OP = 'INSERT' THEN
      delta := -NEW.amount;
    ELSIF OLD.released_at IS NULL AND NEW.released_at IS NOT NULL THEN
      delta := NEW.amount;
    ELSE
      RETURN NULL;
    END IF;
    UPDATE public.customer_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id
       AND customer_id = (SELECT s.customer_id FROM public.sale s WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.sale_id);
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'customer_balance: no balance for the customer of a payroll deduction' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  IF TG_TABLE_NAME = 'receipt' THEN
    -- 14f (BR-SAL-019 as revised, BR-CLI-005): a receipt moves the balance by its applications' sum, the money received plus the IVA
    -- withheld.
    IF TG_OP = 'INSERT' THEN
      delta := -(NEW.amount + NEW.vat_withheld);
    ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO' THEN
      delta := NEW.amount + NEW.vat_withheld;
    -- BR-CLI-005, BR-SAL-022 (10a-2): a returned cheque's receipt stops counting, and counts again at its return's void.
    ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'DEVUELTO' THEN
      delta := NEW.amount + NEW.vat_withheld;
    ELSIF OLD.status = 'DEVUELTO' AND NEW.status = 'CONTABILIZADO' THEN
      delta := -(NEW.amount + NEW.vat_withheld);
    ELSE
      RETURN NULL;
    END IF;
    UPDATE public.customer_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id AND customer_id = NEW.customer_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'customer_balance: no balance for the customer of a receipt' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  IF NEW.condition <> 'CREDITO' THEN
    RETURN NULL;
  END IF;
  IF TG_OP = 'INSERT' THEN
    INSERT INTO public.customer_balance (tenant_id, customer_id, balance) VALUES (NEW.tenant_id, NEW.customer_id, NEW.total)
    ON CONFLICT (tenant_id, customer_id) DO UPDATE SET balance = public.customer_balance.balance + EXCLUDED.balance;
  ELSIF OLD.status = 'EMITIDA' AND NEW.status = 'ANULADA' THEN
    UPDATE public.customer_balance SET balance = balance - OLD.total
     WHERE tenant_id = OLD.tenant_id AND customer_id = OLD.customer_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'customer_balance: no balance for the customer of an annulled sale' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NULL;
END
$$;


CREATE OR REPLACE FUNCTION customer_balance_drift()
RETURNS TABLE (customer_id uuid, stored_balance bigint, sold_balance numeric)
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH stored AS (
    SELECT b.customer_id, b.balance FROM public.customer_balance b WHERE b.tenant_id = public.app_current_tenant()
  ), sold AS (
    SELECT x.customer_id, sum(x.amount) AS balance FROM (
      SELECT s.customer_id, s.total AS amount FROM public.sale s
       WHERE s.tenant_id = public.app_current_tenant() AND s.status = 'EMITIDA' AND s.condition = 'CREDITO'
      UNION ALL
      -- 14f: a posted receipt counts its applications' sum, the money received plus the IVA withheld.
      SELECT r.customer_id, -(r.amount + r.vat_withheld) FROM public.receipt r
       WHERE r.tenant_id = public.app_current_tenant() AND r.status = 'CONTABILIZADO'
      UNION ALL
      -- 15c: a posted cargo adds, a posted abono lowers.
      SELECT n.customer_id, CASE n.kind WHEN 'CARGO' THEN n.amount ELSE -n.amount END FROM public.customer_note n
       WHERE n.tenant_id = public.app_current_tenant() AND n.status = 'CONTABILIZADA'
      UNION ALL
      -- 15d: an authorised credit note refunded to the sale's balance lowers it.
      SELECT t.customer_id, -t.total FROM public.sale_note t
       WHERE t.tenant_id = public.app_current_tenant() AND t.refund_form = 'SALDO' AND t.status = 'AUTORIZADA'
      UNION ALL
      -- 20f: a live payroll deduction lowers it.
      SELECT s.customer_id, -d.amount FROM public.sale_payroll_deduction d
        JOIN public.sale s ON s.tenant_id = d.tenant_id AND s.id = d.sale_id
       WHERE d.tenant_id = public.app_current_tenant() AND d.released_at IS NULL
    ) x
    GROUP BY x.customer_id
  )
  SELECT coalesce(t.customer_id, v.customer_id), t.balance, v.balance
    FROM stored t FULL JOIN sold v ON v.customer_id = t.customer_id
   WHERE coalesce(t.balance, 0) <> coalesce(v.balance, 0)
   ORDER BY 1
$$;


-- 3 -----------------------------------------------------------------------------------------------------------------------------
-- journal_entry_line_account_guard, from V20261213100000__sal_sale_note (its newest text, the eleventh definition): only the
-- exemption of a PAYROLL / PL / PAYROLL_RUN entry's credit lines that copy a deducted sale's receivable line is added, in each of its
-- six places, through payroll_receivable_copy (section 1), so the run's other credit lines (the net, the contributions, the ISR, the
-- provisions) keep every test.

CREATE OR REPLACE FUNCTION journal_entry_line_account_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE a.role <> 'POSTING'
       OR (a.status <> 'ACTIVE' AND NOT n.closing
           AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)
                    OR (e.origin = 'PAYROLL' AND e.type = 'PL' AND e.document_type = 'PAYROLL_RUN' AND n.credit > 0
                        AND public.payroll_receivable_copy(n.tenant_id, e.document_id, n.account_id, n.branch_id, n.cost_center_id,
                                                           n.business_line_id, n.project_id))))
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual entry uses active posting accounts (BR-JRN-003, BR-JRN-011, BR-JRN-015)';
  END IF;
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE ((a.require_cost_center AND n.cost_center_id IS NULL)
           OR (a.require_business_line AND n.business_line_id IS NULL)
           OR (a.require_project AND n.project_id IS NULL))
      AND NOT n.closing
      AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
               OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
               OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)
               OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)
                    OR (e.origin = 'PAYROLL' AND e.type = 'PL' AND e.document_type = 'PAYROLL_RUN' AND n.credit > 0
                        AND public.payroll_receivable_copy(n.tenant_id, e.document_id, n.account_id, n.branch_id, n.cost_center_id,
                                                           n.business_line_id, n.project_id)))
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line carries the dimensions its account requires (BR-JRN-013, BR-JRN-015)';
  END IF;
  -- Each kind: the distinct values of the checked lines that are not copied, locked shared in id order, then read. The locking
  -- select is aggregated over, never filtered from outside (db-reviewer, 2026-11-20). A statement inserts the lines of one tenant.
  IF coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.branch v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.branch_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.branch_id IS NOT NULL
          AND NOT n.closing
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)
                    OR (e.origin = 'PAYROLL' AND e.type = 'PL' AND e.document_type = 'PAYROLL_RUN' AND n.credit > 0
                        AND public.payroll_receivable_copy(n.tenant_id, e.document_id, n.account_id, n.branch_id, n.cost_center_id,
                                                           n.business_line_id, n.project_id))))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.cost_center v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.cost_center_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.cost_center_id IS NOT NULL
          AND NOT n.closing
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)
                    OR (e.origin = 'PAYROLL' AND e.type = 'PL' AND e.document_type = 'PAYROLL_RUN' AND n.credit > 0
                        AND public.payroll_receivable_copy(n.tenant_id, e.document_id, n.account_id, n.branch_id, n.cost_center_id,
                                                           n.business_line_id, n.project_id))))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.business_line v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.business_line_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.business_line_id IS NOT NULL
          AND NOT n.closing
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)
                    OR (e.origin = 'PAYROLL' AND e.type = 'PL' AND e.document_type = 'PAYROLL_RUN' AND n.credit > 0
                        AND public.payroll_receivable_copy(n.tenant_id, e.document_id, n.account_id, n.branch_id, n.cost_center_id,
                                                           n.business_line_id, n.project_id))))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.project v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.project_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.project_id IS NOT NULL
          AND NOT n.closing
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)
                    OR (e.origin = 'PAYROLL' AND e.type = 'PL' AND e.document_type = 'PAYROLL_RUN' AND n.credit > 0
                        AND public.payroll_receivable_copy(n.tenant_id, e.document_id, n.account_id, n.branch_id, n.cost_center_id,
                                                           n.business_line_id, n.project_id))))
      ORDER BY v.id FOR SHARE
    ) locked), false) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line carries active dimension values only (BR-JRN-013, BR-JRN-015)';
  END IF;
  -- BR-JRN-017 (slice 12e): a line of a MANUAL entry on an account with a partner kind (BR-COA-008) carries a partner of that kind,
  -- copied from its entry by journal_entry_line_copy_entry. Its own block, for MANUAL entries only: a module's posting carries no
  -- partner (D2), and a reversal copies its original's whatever the account says now.
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin = 'MANUAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE a.partner_kind IS NOT NULL AND n.partner_kind IS DISTINCT FROM a.partner_kind
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line on an account with a partner kind names a partner of that kind (BR-JRN-017)';
  END IF;
  -- BR-JRN-021 (slice 22): a line on a result account (families 4 to 6) dated in a year with a live closing is refused, except the
  -- closing's own lines and their reversal's (`closing`). Lines on families 1 to 3 are not refused. A reading of `year_close` that
  -- the application's posting and void make again under the December period's lock (the approval holds every open period of the
  -- year `FOR NO KEY UPDATE`), so this is the backstop.
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id AND left(a.code, 1) IN ('4', '5', '6')
    JOIN public.year_close y ON y.tenant_id = n.tenant_id AND y.status = 'CONTABILIZADO'
                            AND y.fiscal_year = extract(year FROM n.entry_date)::integer
    WHERE NOT n.closing
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a result account takes no line in a year whose closing entry stands (BR-JRN-021)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;


-- 4 -----------------------------------------------------------------------------------------------------------------------------
-- payroll_run_entry_agrees, from V20261212040000__prl_payroll_run (its only definition: V20261212076000, V20261213030000 and
-- V20261213040000 call it and do not restate it). Added: the receivable credit lines are exempt from the dimensions test and proved
-- apart, and the deductions' own agreement is run.
-- A run in a status other than APROBADA, PAGADA or ANULADA returns before the deductions' agreement; sale_payroll_deduction_row_check
-- refuses a live deduction on such a run at commit, so the agreement's "none unless approved" branch is for direct callers.
-- The proof is per deducted group: exactly one credit line has its account, dimensions and sum. It does not forbid a further
-- credit line on a receivable account with the same dimensions and another amount: the entry's balance and total bound it, and the
-- line guard exempts only the lines this function proves (a recorded limit of the check).

CREATE OR REPLACE FUNCTION payroll_run_entry_agrees(p_tenant uuid, p_run uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
BEGIN
  SELECT * INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = p_run;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_run %: an entry of a payroll run needs its run (BR-JRN-014)', p_run USING ERRCODE = 'check_violation';
  END IF;
  IF r.status NOT IN ('APROBADA', 'PAGADA', 'ANULADA') THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = r.tenant_id AND e.document_type = 'PAYROLL_RUN' AND e.document_id = r.id) THEN
      RAISE EXCEPTION 'payroll_run %: a % run has no entry (BR-PRL-031)', r.number, r.status USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = r.tenant_id AND e.id = r.entry_id AND e.origin = 'PAYROLL' AND e.type = 'PL'
          AND e.document_type = 'PAYROLL_RUN' AND e.document_id = r.id AND e.document_purpose = 'MAIN'
          AND e.document_date = r.period_end AND e.reference = r.number
          AND e.total = r.gross + r.employer_cost + r.provisions AND e.partner_id IS NULL
          AND e.status = CASE r.status WHEN 'ANULADA' THEN 'VOIDED' ELSE 'POSTED' END) THEN
    RAISE EXCEPTION 'payroll_run %: its entry must be its own PL, dated its period''s last day, of the total its lines give, posted while the run stands and voided once annulled (BR-PRL-031, BR-JRN-014)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- No line of the entry carries a dimension the run's own lines lack (a project only on a debit line, so a line with none matches
  -- any project of its branch, cost centre and business line). The accounts are the roles', which may be remapped later.
  IF EXISTS (
       WITH dims AS MATERIALIZED (SELECT DISTINCT branch_id, cost_centre_id, business_line_id, project_id
                       FROM public.payroll_run_line WHERE tenant_id = r.tenant_id AND run_id = r.id)
       SELECT 1 FROM public.journal_entry_line j
        WHERE j.tenant_id = r.tenant_id AND j.entry_id = r.entry_id
          AND NOT (j.credit > 0 AND public.payroll_receivable_copy(j.tenant_id, r.id, j.account_id, j.branch_id, j.cost_center_id,
                                                                    j.business_line_id, j.project_id))
          AND NOT EXISTS (SELECT 1 FROM dims d WHERE d.branch_id IS NOT DISTINCT FROM j.branch_id
                             AND d.cost_centre_id IS NOT DISTINCT FROM j.cost_center_id
                             AND d.business_line_id IS NOT DISTINCT FROM j.business_line_id
                             AND (j.project_id IS NULL OR d.project_id = j.project_id))) THEN
    RAISE EXCEPTION 'payroll_run %: its entry''s lines carry the dimensions of the run''s lines and no other (BR-PRL-031)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- 20f (BR-PRL-034, BR-JRN-016): the deductions' own agreement, then the entry's receivable credit lines: one for each account and
  -- dimensions of the debit line of the entry of each deducted sale, of the sum of that group's deductions, and no other line that
  -- is a copy.
  PERFORM public.sale_payroll_deduction_agrees(r.tenant_id, r.id);
  IF EXISTS (
       WITH g AS MATERIALIZED (
              SELECT sl.account_id, sl.branch_id, sl.cost_center_id, sl.business_line_id, sl.project_id, sum(d.amount) AS amt
                FROM public.sale_payroll_deduction d
                JOIN public.sale s ON s.tenant_id = d.tenant_id AND s.id = d.sale_id
                JOIN public.journal_entry_line sl ON sl.tenant_id = s.tenant_id AND sl.entry_id = s.entry_id AND sl.line_no = 1
               WHERE d.tenant_id = r.tenant_id AND d.payroll_run_id = r.id
               GROUP BY 1, 2, 3, 4, 5)
       SELECT 1 FROM g
        WHERE (SELECT count(*) FROM public.journal_entry_line j
                WHERE j.tenant_id = r.tenant_id AND j.entry_id = r.entry_id AND j.account_id = g.account_id
                  AND j.debit = 0 AND j.credit = g.amt
                  AND j.branch_id IS NOT DISTINCT FROM g.branch_id AND j.cost_center_id IS NOT DISTINCT FROM g.cost_center_id
                  AND j.business_line_id IS NOT DISTINCT FROM g.business_line_id
                  AND j.project_id IS NOT DISTINCT FROM g.project_id) <> 1) THEN
    RAISE EXCEPTION 'payroll_run %: its entry credits each deducted sale''s receivable account, on the dimensions of the sale''s own debit line, with the sum of the run''s deductions there (BR-PRL-034, BR-JRN-016)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;


-- 5 ---------------------------------------------------------------------------------------------------------------------------------
-- The triggers: the balance follows a deduction's insert and its release (C-005); the row check is deferred to commit.
CREATE TRIGGER sale_payroll_deduction_balance_tg AFTER INSERT OR UPDATE OF released_at ON sale_payroll_deduction
  FOR EACH ROW EXECUTE FUNCTION customer_balance_write();
CREATE CONSTRAINT TRIGGER sale_payroll_deduction_check_tg AFTER INSERT OR UPDATE ON sale_payroll_deduction
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION sale_payroll_deduction_row_check();
