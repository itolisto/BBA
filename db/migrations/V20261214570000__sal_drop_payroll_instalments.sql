-- Slice A3 of T-AR (V270 build, 2026-12-15): slice 20f, the payroll instalments, is removed. A store credit is recovered by the monthly
-- batch of A2 (BR-SAL-048), never by a deduction in the payroll run. Owning module: sales (sales.sal), with the restatements of payroll's
-- own agreements and of the ledger's line guard that 20f had changed. After V20261214540000__sal_store_credit_batch. Retires
-- UC-SAL-047, UC-SAL-048 (its id never reused), UC-PRL-022 and UC-PRL-025's store deductions; BR-PRL-034 is superseded by BR-CLI-019 and
-- BR-SAL-046..049. Decisions: docs/decisions/lists/v270/T-AR.md, "Slice A3" (D1: a row fails the drop; the orchestrator's choice on
-- 2026-12-15 also drops the carry-over: this migration converts nothing and deletes nothing).
--
-- 1. The precondition: it FAILS CLOSED. It raises, naming the counts, if sale_payroll_plan holds any row, if sale_payroll_deduction holds
--    any row (live or released) or if any payroll_run_line has the concept DESCUENTO_TIENDA. A deployed database holding one is converted
--    by hand first, tenant by tenant, by a person who decides what each row becomes; this migration never does.
-- 2. The restatements, each from its newest text minus 20f's branch (the source of each, with its lines, is named above it):
--    sale_receipts_hold, customer_balance_write, customer_balance_drift, journal_entry_line_account_guard, payroll_run_entry_agrees,
--    payroll_payment_cheques_agree, payroll_payment_agrees, payroll_run_totals_agree, store_credit_batch_line_guard (A2), and the concept
--    check of payroll_run_line. No other function, trigger, view or policy names a dropped object (checked by grep of db/migrations and
--    db/bootstrap on 2026-12-15; the test also scans the catalogue for the names).
-- 3. The drops: the triggers, the functions, then the two tables (their indexes, policies and grants go with them). No CASCADE: no
--    foreign key and no view names either table.
--
-- Not touched: refuse_delete and refuse_truncate (shared), the audit label payroll_plan (past events keep it), sale_store_credit.

-- 1 ---------------------------------------------------------------------------------------------------------------------------------
-- The three tables are under forced row-level security and this migration runs as their owner with no tenant bound: a plain count sees
-- no row and the precondition would pass on a full table (db/CLAUDE.md, "A migration cannot list the tenants"). FORCE is lifted for the
-- count; the two tables are dropped below, payroll_run_line gets FORCE back at once. A failure rolls the whole migration back, FORCE
-- lifted included (Flyway's transaction).
ALTER TABLE sale_payroll_plan NO FORCE ROW LEVEL SECURITY;
ALTER TABLE sale_payroll_deduction NO FORCE ROW LEVEL SECURITY;
ALTER TABLE payroll_run_line NO FORCE ROW LEVEL SECURITY;

DO $$
DECLARE
  plans      bigint;
  deductions bigint;
  lines      bigint;
BEGIN
  SELECT count(*) INTO plans FROM public.sale_payroll_plan;
  SELECT count(*) INTO deductions FROM public.sale_payroll_deduction;
  SELECT count(*) INTO lines FROM public.payroll_run_line WHERE concept = 'DESCUENTO_TIENDA';
  IF plans > 0 OR deductions > 0 OR lines > 0 THEN
    RAISE EXCEPTION 'slice A3 refuses to drop the payroll instalments: sale_payroll_plan holds % row(s), sale_payroll_deduction % (live or released) and payroll_run_line % DESCUENTO_TIENDA line(s); convert them by hand first (T-AR A3)',
      plans, deductions, lines
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

ALTER TABLE payroll_run_line FORCE ROW LEVEL SECURITY;

-- 2 ---------------------------------------------------------------------------------------------------------------------------------
-- The restatements: each from its newest text, minus its slice 20f branch and nothing else. CREATE OR REPLACE keeps each function's owner,
-- grants and security attributes; none is granted again.

-- sale_receipts_hold: live text V20261213650100__sal_payroll_instalment_balances:105-171; without 20f's fourth source of `held` and its `ded`,
-- it is V20261213100000__sal_sale_note:576-625 (15c, 15d, 14f), restated whole.
CREATE OR REPLACE FUNCTION sale_receipts_hold(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s     record;
  held  numeric;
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
     WHERE t.tenant_id = p_tenant AND t.sale_id = p_sale AND t.type = 'NCV' AND t.refund_form = 'SALDO' AND t.status = 'AUTORIZADA') y;
  IF held > 0 AND (s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO') THEN
    RAISE EXCEPTION 'sale %: a % / % sale has a posted receipt or abono (BR-SAL-011, BR-SAL-017, BR-SAL-040)', s.number, s.status, s.fel_status
      USING ERRCODE = 'check_violation';
  END IF;
  IF held > s.total THEN
    RAISE EXCEPTION 'sale %: its posted receipts and abonos apply % of a total of % (BR-SAL-017, BR-SAL-036, BR-SAL-040)', s.number, held, s.total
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

-- customer_balance_write: live text V20261213960000__sal_sale_note_debit:921-1053 (SECURITY DEFINER, search path kept) without its
-- TG_TABLE_NAME = 'sale_payroll_deduction' block; the customer note, the credit and debit notes, the receipt and the sale are unchanged.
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
    IF NEW.type = 'NDV' THEN
      -- 15d stage 5 (BR-SAL-041, BR-CLI-005): an authorised debit note adds to the balance and its cancellation gives it back. The row is
      -- created when missing (a debit note on a cash sale of a customer with no credit sale has none yet), as a cargo's.
      IF OLD.status = 'PENDIENTE' AND NEW.status = 'AUTORIZADA' THEN
        delta := NEW.total;
      ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'ANULADA' THEN
        delta := -NEW.total;
      ELSE
        RETURN NULL;
      END IF;
      UPDATE public.customer_balance SET balance = balance + delta
       WHERE tenant_id = NEW.tenant_id AND customer_id = NEW.customer_id;
      GET DIAGNOSTICS n = ROW_COUNT;
      IF n = 0 THEN
        IF delta < 0 THEN
          RAISE EXCEPTION 'customer_balance: no balance for the customer of a debit note' USING ERRCODE = 'check_violation';
        END IF;
        INSERT INTO public.customer_balance (tenant_id, customer_id, balance) VALUES (NEW.tenant_id, NEW.customer_id, delta)
        ON CONFLICT (tenant_id, customer_id) DO UPDATE SET balance = public.customer_balance.balance + EXCLUDED.balance;
      END IF;
      RETURN NULL;
    END IF;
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

-- customer_balance_drift: live text V20261213960000__sal_sale_note_debit:1056-1096 without its 20f union member.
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
      -- 15d stage 5: an authorised debit note adds.
      SELECT t.customer_id, t.total FROM public.sale_note t
       WHERE t.tenant_id = public.app_current_tenant() AND t.type = 'NDV' AND t.status = 'AUTORIZADA'
    ) x
    GROUP BY x.customer_id
  )
  SELECT coalesce(t.customer_id, v.customer_id), t.balance, v.balance
    FROM stored t FULL JOIN sold v ON v.customer_id = t.customer_id
   WHERE coalesce(t.balance, 0) <> coalesce(v.balance, 0)
   ORDER BY 1
$$;

-- journal_entry_line_account_guard: live text V20261213650100__sal_payroll_instalment_balances:332-476; without the PAYROLL / PL
-- payroll_receivable_copy alternative in its six places it is V20261213100000__sal_sale_note:763-889, restated whole.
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
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)))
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
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0))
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
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)))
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
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)))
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
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)))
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
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)))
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

-- payroll_run_entry_agrees: live text V20261214510200__prl_advance_mode:499-575 (P1 and P2's) without 20f's copied-line exemption in the
-- dimensions check and its closing block (the deductions' agreement and the receivable credit lines).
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
  IF r.kind = 'ANTICIPO' THEN
    IF r.entry_id IS NOT NULL OR EXISTS (SELECT 1 FROM public.journal_entry e
                                          WHERE e.tenant_id = r.tenant_id AND e.document_type = 'PAYROLL_RUN' AND e.document_id = r.id) THEN
      RAISE EXCEPTION 'payroll_run %: an advance has no run entry, its entry is its payment''s (BR-PRL-031)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  -- The entry exists from CERRADA on; an annulled run has one only if it was closed.
  IF NOT (r.status IN ('CERRADA', 'PAGADA') OR (r.status = 'ANULADA' AND r.closed_by IS NOT NULL)) THEN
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
          AND NOT EXISTS (SELECT 1 FROM dims d WHERE d.branch_id IS NOT DISTINCT FROM j.branch_id
                             AND d.cost_centre_id IS NOT DISTINCT FROM j.cost_center_id
                             AND d.business_line_id IS NOT DISTINCT FROM j.business_line_id
                             AND (j.project_id IS NULL OR d.project_id = j.project_id))) THEN
    RAISE EXCEPTION 'payroll_run %: its entry''s lines carry the dimensions of the run''s lines and no other (BR-PRL-031)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- payroll_payment_cheques_agree: live text V20261214510200__prl_advance_mode:701-740; DESCUENTO_TIENDA leaves the net's deductions.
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
  IF y.amount <> y.transfer_amount + cheques OR (r.kind = 'ANTICIPO' AND cheques <> 0) THEN
    RAISE EXCEPTION 'payroll_payment of %: its amount is the transfer plus its cheques, an advance having none (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       WITH emp_net AS MATERIALIZED (
          SELECT payroll_employee_id,
                 sum(CASE WHEN concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO') THEN -amount ELSE 0 END) AS net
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

-- payroll_payment_agrees: live text V20261214510200__prl_advance_mode:745-834; DESCUENTO_TIENDA leaves the net's deductions (and the
-- comment above it, which named the store deductions).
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
  got    bigint[];
BEGIN
  SELECT * INTO y FROM public.payroll_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment %: an entry of a payroll payment needs its payment (BR-JRN-014)', p_payment
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, kind, status, net INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = y.run_id;
  IF y.amount <> r.net OR (y.status = 'PAGADO' AND r.status <> 'PAGADA') OR (r.kind = 'ANTICIPO' AND y.transfer_amount <> y.amount) THEN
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
  -- the ISR (the run's entry credited SALARIES_PAYABLE so).
  IF EXISTS (
       WITH run_net AS MATERIALIZED (
          SELECT branch_id, cost_centre_id AS cost_center_id, business_line_id,
                 sum(CASE WHEN concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO') THEN -amount ELSE 0 END) AS net
            FROM public.payroll_run_line WHERE tenant_id = y.tenant_id AND run_id = y.run_id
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

-- payroll_run_totals_agree: live text V20261214510200__prl_advance_mode:841-908; DESCUENTO_TIENDA leaves the deductions' concepts.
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
                                                         'VACACION', 'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO')), 0) AS gross,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO')), 0) AS deductions,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_PATRONAL', 'INTECAP', 'IRTRA')), 0) AS employer,
         coalesce(sum(amount) FILTER (WHERE concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE',
                                                         'PROVISION_VACATION')), 0) AS provisions,
         count(*) FILTER (WHERE NOT (CASE r.kind
                WHEN 'ORDINARIA' THEN concept NOT IN ('AJUSTE', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'ANTICIPO')
                WHEN 'ANTICIPO' THEN concept = 'ANTICIPO'
                WHEN 'COMPLEMENTARIA' THEN concept = 'AJUSTE'
                WHEN 'AGUINALDO' THEN concept IN ('AGUINALDO_PAGO', 'PROVISION_AGUINALDO')
                ELSE concept IN ('BONO14_PAGO', 'PROVISION_BONO14') END)) AS foreign_concepts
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
  IF r.status NOT IN ('BORRADOR', 'DESCARTADA') AND s.n = 0 THEN
    RAISE EXCEPTION 'payroll_run %: a run past its draft has lines (BR-PRL-030)', r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The advance netted (BR-PRL-021, BR-PRL-026): each ANTICIPO_APLICADO of the settlement is its employee's ANTICIPO of the advance it names,
  -- and each ANTICIPO of that advance is netted in full. A run that names no advance holds none.
  IF EXISTS (
       SELECT 1 FROM public.payroll_run_line l
        WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.concept = 'ANTICIPO_APLICADO'
          AND NOT (r.advance_run_id IS NOT NULL AND EXISTS (
                SELECT 1 FROM public.payroll_run_line a
                 WHERE a.tenant_id = r.tenant_id AND a.run_id = r.advance_run_id AND a.payroll_employee_id = l.payroll_employee_id
                   AND a.concept = 'ANTICIPO' AND a.amount = l.amount)))
     OR (r.advance_run_id IS NOT NULL AND EXISTS (
           SELECT 1 FROM public.payroll_run_line a
            WHERE a.tenant_id = r.tenant_id AND a.run_id = r.advance_run_id AND a.concept = 'ANTICIPO'
              AND NOT EXISTS (SELECT 1 FROM public.payroll_run_line l
                               WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.payroll_employee_id = a.payroll_employee_id
                                 AND l.concept = 'ANTICIPO_APLICADO' AND l.amount = a.amount))) THEN
    RAISE EXCEPTION 'payroll_run %: its ANTICIPO_APLICADO lines are the advance it names, employee by employee and in full (BR-PRL-021, BR-PRL-026)',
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
END
$$;

-- store_credit_batch_line_guard: live text V20261214540000__sal_store_credit_batch:153-205 (A2), without its read of sale_payroll_plan and
-- sale_payroll_deduction (a sale recovered by the payroll run is not in the batch); every other clause is A2's. The trigger is unchanged.
CREATE OR REPLACE FUNCTION store_credit_batch_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  b record;
  s record;
BEGIN
  IF TG_OP <> 'INSERT' THEN
    RAISE EXCEPTION 'store_credit_batch_line: a line is never changed or deleted (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  -- The batch row was created by this very transaction (its xmin is ours): a later transaction cannot add a line to a sent batch, so the
  -- totals proved at the commit of the emission stay true.
  SELECT x.status, x.version, x.month, (x.xmin = pg_current_xact_id()::xid) AS own INTO b
    FROM public.store_credit_batch x WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.batch_id;
  IF b.status IS DISTINCT FROM 'EMITIDA' OR b.version <> 1 OR NOT b.own THEN
    RAISE EXCEPTION 'store_credit_batch_line: lines are written with their batch, at its emission (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.due_month > b.month THEN
    RAISE EXCEPTION 'store_credit_batch_line: a line falls due on or before the batch''s month (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  -- The sale: a live credit sale, with the plan of the same customer.
  SELECT x.status, x.condition, x.fel_status, x.customer_id, q.customer_id AS plan_customer, q.groceries, q.souvenirs, q.first_month,
         q.instalments INTO s
    FROM public.sale x LEFT JOIN public.sale_store_credit q ON q.tenant_id = x.tenant_id AND q.sale_id = x.id
    WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.sale_id;
  IF s.status IS DISTINCT FROM 'EMITIDA' OR s.condition IS DISTINCT FROM 'CREDITO' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO'
     OR s.customer_id IS DISTINCT FROM NEW.customer_id OR s.plan_customer IS DISTINCT FROM NEW.customer_id THEN
    RAISE EXCEPTION 'store_credit_batch_line: a line names a live certified credit sale with a plan of the same customer (BR-SAL-048)'
      USING ERRCODE = 'check_violation';
  END IF;
  -- The instalment belongs to the plan: not before its first month, within its group, and (Souvenirs) within its instalments.
  IF NEW.due_month < s.first_month
     OR (NEW.grp = 'AB' AND NEW.scheduled > s.groceries) OR (NEW.grp = 'SO' AND NEW.scheduled > s.souvenirs)
     OR (NEW.grp = 'SO' AND (s.instalments IS NULL OR NEW.of_instalments <> s.instalments)) THEN
    RAISE EXCEPTION 'store_credit_batch_line: a line is an instalment of the sale''s plan (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  -- The same instalment sent again by a later batch (an unpaid shortfall, or after the void of a receipt) is the same instalment: one scheduled amount and one due month.
  IF EXISTS (SELECT 1 FROM public.store_credit_batch_line k
              WHERE k.tenant_id = NEW.tenant_id AND k.sale_id = NEW.sale_id AND k.grp = NEW.grp AND k.instalment = NEW.instalment
                AND (k.scheduled <> NEW.scheduled OR k.due_month <> NEW.due_month OR k.of_instalments <> NEW.of_instalments)) THEN
    RAISE EXCEPTION 'store_credit_batch_line: an instalment is sent as it was scheduled (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END;
$$;

-- The concept check of the lines, restated whole from V20261214510200__prl_advance_mode:135-141 without DESCUENTO_TIENDA (it holds no line:
-- the precondition proved it). Added NOT VALID, then validated (db/CLAUDE.md). payroll_run_line_advance_uq, which names two other
-- concepts, is not touched.
ALTER TABLE payroll_run_line DROP CONSTRAINT payroll_run_line_concept_ck;
ALTER TABLE payroll_run_line ADD CONSTRAINT payroll_run_line_concept_ck CHECK (concept IN (
  'SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION', 'BONIFICACION',
  'IGSS_LABORAL', 'ISR', 'IGSS_PATRONAL', 'INTECAP', 'IRTRA',
  'PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE', 'PROVISION_VACATION',
  'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO', 'ANTICIPO_APLICADO')) NOT VALID;
ALTER TABLE payroll_run_line VALIDATE CONSTRAINT payroll_run_line_concept_ck;

-- 3 ---------------------------------------------------------------------------------------------------------------------------------
-- Triggers first (V20261213650000, V20261213650100), then the functions they ran, then the tables. refuse_delete(), refuse_truncate() and
-- customer_balance_write() serve other tables and stay.
DROP TRIGGER sale_payroll_deduction_balance_tg ON sale_payroll_deduction;
DROP TRIGGER sale_payroll_deduction_check_tg ON sale_payroll_deduction;
DROP TRIGGER sale_payroll_deduction_guard_tg ON sale_payroll_deduction;
DROP TRIGGER sale_payroll_deduction_no_delete_tg ON sale_payroll_deduction;
DROP TRIGGER sale_payroll_deduction_no_truncate_tg ON sale_payroll_deduction;
DROP TRIGGER sale_payroll_plan_guard_tg ON sale_payroll_plan;
DROP TRIGGER sale_payroll_plan_no_delete_tg ON sale_payroll_plan;
DROP TRIGGER sale_payroll_plan_no_truncate_tg ON sale_payroll_plan;

DROP FUNCTION sale_payroll_deduction_row_check();
DROP FUNCTION sale_payroll_deduction_agrees(uuid, uuid);
DROP FUNCTION sale_payroll_deduction_guard();
DROP FUNCTION sale_payroll_plan_guard();
DROP FUNCTION payroll_receivable_copy(uuid, uuid, uuid, uuid, uuid, uuid, uuid);

DROP TABLE sale_payroll_deduction;
DROP TABLE sale_payroll_plan;
