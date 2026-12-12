-- The IVA a customer withholds, recorded at the receipt that discounts it (slice 14f stage 1, 2026-12-11; gap G-40; a-39 a, c-88 b,
-- provisional). Owning module: sales (sales.rec). Implements: UC-SAL-009 as revised (per application an optional withholding with its
-- certificate's number and date), UC-SAL-008, UC-SAL-010, UC-SAL-011, UC-SAL-012 as revised (shown; a void or a cheque's return frees
-- it), UC-REP-026 (the month's list reads it); BR-SAL-035 (new: only from an agent, once per sale while live, 1 cent to the sale's
-- IVA, Dr VAT_WITHHELD_RECEIVED), BR-SAL-017 as revised (the money received plus the IVA withheld equals the applications' sum),
-- BR-SAL-019 as revised (the withholding's debit line; the customer's balance moves by the applications' sum), BR-SAL-022 as revised
-- (a return mirrors the withholding), BR-CLI-005 (C-005), BR-JRN-014, BR-JRN-016. After the ledger's V20261212005000 (the role) and
-- partners' V20261212005100 (the agent mark).
--
-- 1. receipt: vat_withheld (cents, 0 or more: the sum its applications withhold, frozen like every column but the void's by
--    receipt_guard's to_jsonb test) and vat_withheld_account_id (the account the entry's line 2 debits, read at recording from the
--    role VAT_WITHHELD_RECEIVED, as debit_account_id is from CASH; set exactly when vat_withheld > 0). The receipt's `amount` stays the
--    money received: the bank's line, a cash session's expected cash (cash_session_totals, BR-POS-004) and a cheque return's amount all
--    keep reading it. receipt_application: vat_withheld (0 to the application's amount), vat_certificate_number (1 to 30, trimmed) and
--    vat_certificate_date, set exactly when vat_withheld > 0. The application's `amount` is what it applies to the sale's balance,
--    withholding included, so a sale's open balance (SaleCollections, the aging, UC-SAL-001) needs no change.
-- 2. Replaced, each from the live text named (found with grep -lE "FUNCTION (public\.)?<name>\(" db/migrations/*.sql | sort | tail -1),
--    each only adding what the comment in its body marks "14f":
--    - receipt_insert_check (V20261126100200__pos_cash_session): at the insert only, a withholding's account is the one the role
--      VAT_WITHHELD_RECEIVED names then, and its customer is a withholding agent then (BR-SAL-035). Insert only, so a role or a mark
--      changed later never blocks the receipt's void or return.
--    - receipt_applications_agree (V20261125120100__sal_receipt): the applications' sum is the amount plus vat_withheld, their
--      withholdings sum to vat_withheld, and each certificate is dated between its sale's date and the receipt's date (the bound
--      "not after today" is the application's, from its clock).
--    - sale_receipts_hold (V20261125120100__sal_receipt): under the sale's lock, at most one live (CONTABILIZADO) receipt withholds its
--      IVA, at most its vat_total. Run for each application inserted and for each sale of a receipt whose return is voided (receipt_check,
--      V20261127140100), so a withholding freed by a return cannot come back beside a newer one.
--    - receipt_entry_agrees (V20261209000700__jrn_posting_date): the entry's total is amount + vat_withheld; with a withholding, line 2
--      debits it on vat_withheld_account_id with no dimension and the credits start at line 3 (line_count application_count + 2).
--    - receipt_return_agrees (V20261209000700__jrn_posting_date): the return's entry total is its amount plus the receipt's withholding;
--      with one, line 2 credits it on the receipt's vat_withheld_account_id with no dimension (the withholding is freed), and the debits
--      keep copying the receipt's credit line of the same number (lines 3 and on). receipt_return.amount stays the receipt's money,
--      the statement line's amount (BR-TRE-015).
--    - customer_balance_write (SECURITY DEFINER; V20261127140100__sal_receipt_return): each of the receipt's four branches moves the
--      balance by amount + vat_withheld (the applications' sum) instead of amount. SECURITY DEFINER and the search path restated, the
--      owner and the revoked PUBLIC grant kept (and revoked again). No new definer function.
--    - customer_balance_drift (V20261125120100__sal_receipt): the posted receipts count amount + vat_withheld.
--    Read, not replaced: receipt_guard (V20261127140100; its to_jsonb test freezes the new columns), receipt_check (V20261127140100),
--    receipt_return_guard (a return's amount is its receipt's amount), cash_session_totals (counts amount), the ledger's line guard (the
--    withholding is a debit line of a RECEIPT entry and a credit line of a RECEIPT_RETURN entry, neither among BR-JRN-016's exempt
--    sides, so both keep the active and the required-dimension checks).
-- 3. receipt_vat_withheld_idx: UC-REP-026's month of receipts that withhold (partial: a handful of rows per month); and the new account
--    column's foreign key index.
--
-- Lock order unchanged (UseCase-SAL.md, "The receipts", "Lock order"): the sales in id order, the customer, the bank account, the
-- REC counter, the posting (the role's account read with the other accounts), the inserts. The agent mark is read under the customer's
-- lock the application holds.
--
-- The ALTERs with constant defaults rewrite no row; the new checks and the foreign key are added NOT VALID, then validated against
-- the existing rows (all 0 / null), so the ACCESS EXCLUSIVE window is the catalogue change only (db-reviewer 2026-12-11). Money in cents.

-- 1 -------------------------------------------------------------------------------------------------------------------------------
ALTER TABLE receipt
  ADD COLUMN vat_withheld bigint NOT NULL DEFAULT 0,
  ADD COLUMN vat_withheld_account_id uuid,
  ADD CONSTRAINT receipt_vat_withheld_ck CHECK (vat_withheld BETWEEN 0 AND 1000000000000) NOT VALID,
  ADD CONSTRAINT receipt_vat_withheld_account_ck CHECK ((vat_withheld > 0) = (vat_withheld_account_id IS NOT NULL)) NOT VALID,
  ADD CONSTRAINT receipt_vat_withheld_account_fk FOREIGN KEY (tenant_id, vat_withheld_account_id) REFERENCES account (tenant_id, id)
    NOT VALID;

ALTER TABLE receipt_application
  ADD COLUMN vat_withheld bigint NOT NULL DEFAULT 0,
  ADD COLUMN vat_certificate_number text,
  ADD COLUMN vat_certificate_date date,
  ADD CONSTRAINT receipt_application_vat_certificate_number_ck
    CHECK (btrim(vat_certificate_number) = vat_certificate_number AND char_length(vat_certificate_number) BETWEEN 1 AND 30) NOT VALID,
  ADD CONSTRAINT receipt_application_vat_withheld_ck CHECK (vat_withheld BETWEEN 0 AND amount) NOT VALID,
  ADD CONSTRAINT receipt_application_vat_certificate_ck CHECK (
    (vat_withheld > 0) = (vat_certificate_number IS NOT NULL) AND (vat_withheld > 0) = (vat_certificate_date IS NOT NULL)) NOT VALID;

ALTER TABLE receipt VALIDATE CONSTRAINT receipt_vat_withheld_ck;
ALTER TABLE receipt VALIDATE CONSTRAINT receipt_vat_withheld_account_ck;
ALTER TABLE receipt VALIDATE CONSTRAINT receipt_vat_withheld_account_fk;
ALTER TABLE receipt_application VALIDATE CONSTRAINT receipt_application_vat_certificate_number_ck;
ALTER TABLE receipt_application VALIDATE CONSTRAINT receipt_application_vat_withheld_ck;
ALTER TABLE receipt_application VALIDATE CONSTRAINT receipt_application_vat_certificate_ck;

-- 3 -------------------------------------------------------------------------------------------------------------------------------
-- UC-REP-026: a month's receipts that withhold IVA, by date and number.
CREATE INDEX receipt_vat_withheld_idx ON receipt (tenant_id, receipt_date, number, id) WHERE vat_withheld > 0;
-- The withholding account's foreign key.
CREATE INDEX receipt_vat_withheld_account_idx ON receipt (tenant_id, vat_withheld_account_id) WHERE vat_withheld_account_id IS NOT NULL;

-- 2 -------------------------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION receipt_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  cs record;
BEGIN
  IF NEW.form = 'EFECTIVO' THEN
    IF NOT EXISTS (SELECT 1 FROM public.system_account s
                    WHERE s.tenant_id = NEW.tenant_id AND s.role = 'CASH' AND s.account_id = NEW.debit_account_id) THEN
      RAISE EXCEPTION 'receipt %: a cash receipt debits the account the CASH role names (BR-SAL-018)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-POS-004 (7d): a cash receipt names an open cash session of its recorder, read FOR SHARE.
    SELECT status, cashier_id INTO cs FROM public.cash_session
     WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR SHARE;
    IF cs.status IS DISTINCT FROM 'ABIERTA' OR cs.cashier_id IS DISTINCT FROM NEW.created_by THEN
      RAISE EXCEPTION 'receipt %: a cash receipt names an open cash session of its recorder (BR-POS-004)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NOT EXISTS (SELECT 1 FROM public.bank_account b
                     WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.ledger_account_id = NEW.debit_account_id
                       AND b.active AND b.currency = 'GTQ') THEN
    RAISE EXCEPTION 'receipt %: a bank receipt debits the ledger account of its active bank account in GTQ (BR-SAL-018)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- 14f (BR-SAL-035): a withholding debits the account the VAT_WITHHELD_RECEIVED role names now, and only a withholding agent's
  -- receipt withholds.
  IF NEW.vat_withheld > 0 THEN
    IF NOT EXISTS (SELECT 1 FROM public.system_account s
                    WHERE s.tenant_id = NEW.tenant_id AND s.role = 'VAT_WITHHELD_RECEIVED'
                      AND s.account_id = NEW.vat_withheld_account_id) THEN
      RAISE EXCEPTION 'receipt %: the IVA withheld is debited to the account the VAT_WITHHELD_RECEIVED role names (BR-SAL-035)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.customer c
                    WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.customer_id AND c.vat_withholding_agent) THEN
      RAISE EXCEPTION 'receipt %: only a customer marked a withholding agent withholds IVA (BR-SAL-035)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE OR REPLACE FUNCTION receipt_applications_agree(p_tenant uuid, p_receipt uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
  a  record;
BEGIN
  SELECT * INTO r FROM public.receipt WHERE tenant_id = p_tenant AND id = p_receipt;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'receipt_application: its receipt % does not exist', p_receipt USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, max(x.line_no) AS hi, sum(x.amount) AS amount, sum(x.vat_withheld) AS withheld,
         bool_and(s.customer_id = r.customer_id AND s.condition = 'CREDITO' AND s.sale_date <= r.receipt_date) AS theirs,
         -- 14f (BR-SAL-035): a certificate dated between its sale's date and the receipt's.
         bool_and(x.vat_certificate_date IS NULL
                  OR (x.vat_certificate_date >= s.sale_date AND x.vat_certificate_date <= r.receipt_date)) AS dated
    INTO a
    FROM public.receipt_application x
    JOIN public.sale s ON s.tenant_id = x.tenant_id AND s.id = x.sale_id
   WHERE x.tenant_id = p_tenant AND x.receipt_id = p_receipt;
  IF a.n <> r.application_count OR a.hi IS DISTINCT FROM r.application_count::integer THEN
    RAISE EXCEPTION 'receipt %: % applications, numbered up to %, but application_count is % (BR-SAL-017)', r.number, a.n, a.hi,
      r.application_count USING ERRCODE = 'check_violation';
  END IF;
  -- 14f (BR-SAL-017 as revised): the money received plus the IVA withheld is the applications' sum.
  IF a.amount IS DISTINCT FROM (r.amount + r.vat_withheld)::numeric THEN
    RAISE EXCEPTION 'receipt %: its amount plus the IVA withheld is not its applications'' sum (BR-SAL-017)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF a.withheld IS DISTINCT FROM r.vat_withheld::numeric THEN
    RAISE EXCEPTION 'receipt %: its IVA withheld is not its applications'' withholdings (BR-SAL-035)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT a.theirs THEN
    RAISE EXCEPTION 'receipt %: each application collects a credit sale of its customer dated on or before it (BR-SAL-017)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT a.dated THEN
    RAISE EXCEPTION 'receipt %: a withholding certificate is dated between its sale''s date and the receipt''s (BR-SAL-035)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE OR REPLACE FUNCTION sale_receipts_hold(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s     record;
  held  numeric;
  w     record;
BEGIN
  SELECT number, status, fel_status, total, vat_total INTO s FROM public.sale
   WHERE tenant_id = p_tenant AND id = p_sale FOR NO KEY UPDATE;
  SELECT coalesce(sum(x.amount), 0) INTO held
    FROM public.receipt_application x
    JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
   WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO';
  IF held > 0 AND (s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO') THEN
    RAISE EXCEPTION 'sale %: a % / % sale has a posted receipt (BR-SAL-011, BR-SAL-017)', s.number, s.status, s.fel_status
      USING ERRCODE = 'check_violation';
  END IF;
  IF held > s.total THEN
    RAISE EXCEPTION 'sale %: its posted receipts apply % of a total of % (BR-SAL-017)', s.number, held, s.total
      USING ERRCODE = 'check_violation';
  END IF;
  -- 14f (BR-SAL-035): at most one live receipt withholds the sale's IVA, and never more than it.
  SELECT count(*) AS n, coalesce(sum(x.vat_withheld), 0) AS withheld INTO w
    FROM public.receipt_application x
    JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
   WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO' AND x.vat_withheld > 0;
  IF w.n > 1 THEN
    RAISE EXCEPTION 'sale %: % posted receipts withhold its IVA; at most one does (BR-SAL-035)', s.number, w.n
      USING ERRCODE = 'check_violation';
  END IF;
  IF w.withheld > s.vat_total THEN
    RAISE EXCEPTION 'sale %: its IVA withheld % is above its IVA % (BR-SAL-035)', s.number, w.withheld, s.vat_total
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE OR REPLACE FUNCTION public.receipt_entry_agrees(p_tenant uuid, p_receipt uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  r  record;
  -- 14f: 1 when the receipt withholds IVA, its line 2; the credits follow it.
  w  integer;
BEGIN
  SELECT * INTO r FROM public.receipt WHERE tenant_id = p_tenant AND id = p_receipt;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'receipt %: an entry of a receipt needs its receipt (BR-JRN-014)', p_receipt USING ERRCODE = 'check_violation';
  END IF;
  w := CASE WHEN r.vat_withheld > 0 THEN 1 ELSE 0 END;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = r.tenant_id AND e.id = r.entry_id AND e.origin = 'SALES' AND e.type = 'IN'
          AND e.document_type = 'RECEIPT' AND e.document_id = r.id AND e.document_purpose = 'MAIN'
          AND e.document_date = r.receipt_date AND e.total = r.amount + r.vat_withheld AND e.reference = r.number
          AND e.line_count = r.application_count + 1 + w
          AND e.status = CASE r.status WHEN 'CONTABILIZADO' THEN 'POSTED' WHEN 'DEVUELTO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'receipt %: its entry must be its own, of its date and amount, posted while it is posted and voided once it is annulled (BR-JRN-014, BR-SAL-019)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id)
       <> r.application_count + 1 + w
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id
          AND NOT (
            (l.line_no = 1 AND l.debit = r.amount AND l.credit = 0 AND l.account_id = r.debit_account_id
             AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            -- 14f (BR-SAL-035): line 2 debits the IVA withheld on its account, with no dimension.
            OR (w = 1 AND l.line_no = 2 AND l.debit = r.vat_withheld AND l.credit = 0 AND l.account_id = r.vat_withheld_account_id
                AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR EXISTS (
              SELECT 1 FROM public.receipt_application x
                JOIN public.sale s ON s.tenant_id = x.tenant_id AND s.id = x.sale_id
                JOIN public.journal_entry_line sl ON sl.tenant_id = s.tenant_id AND sl.entry_id = s.entry_id AND sl.line_no = 1
               WHERE x.tenant_id = r.tenant_id AND x.receipt_id = r.id AND x.line_no = l.line_no - 1 - w
                 AND l.credit = x.amount AND l.debit = 0 AND sl.debit >= x.amount AND sl.account_id = s.debit_account_id
                 AND sl.account_id = l.account_id
                 AND sl.branch_id IS NOT DISTINCT FROM l.branch_id AND sl.cost_center_id IS NOT DISTINCT FROM l.cost_center_id
                 AND sl.business_line_id IS NOT DISTINCT FROM l.business_line_id
                 AND sl.project_id IS NOT DISTINCT FROM l.project_id))) THEN
    RAISE EXCEPTION 'receipt %: its entry debits the amount on its account first, then the IVA withheld, and each credit copies the debit line of the entry of the sale it collects (BR-JRN-016, BR-SAL-019, BR-SAL-035)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  IF r.bank_account_id IS NOT NULL AND NOT EXISTS (
       SELECT 1 FROM public.bank_account b
        WHERE b.tenant_id = r.tenant_id AND b.id = r.bank_account_id AND b.has_movements
          AND b.ledger_account_id = r.debit_account_id) THEN
    RAISE EXCEPTION 'receipt %: its bank account is marked as having movements and still names the account it debited (BR-TRE-008)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
END
$function$;

CREATE OR REPLACE FUNCTION public.receipt_return_agrees(p_tenant uuid, p_return uuid, p_recorded boolean)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  t  record;
  r  record;
  k  record;
  -- 14f: 1 when the receipt withheld IVA, the return's line 2; the debits follow it.
  w  integer;
BEGIN
  SELECT * INTO t FROM public.receipt_return WHERE tenant_id = p_tenant AND id = p_return;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'receipt_return %: an entry or a claim of a return needs its return (BR-JRN-014)', p_return
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT * INTO r FROM public.receipt WHERE tenant_id = t.tenant_id AND id = t.receipt_id;
  w := CASE WHEN r.vat_withheld > 0 THEN 1 ELSE 0 END;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = t.tenant_id AND e.id = t.entry_id AND e.origin = 'SALES' AND e.type = 'EG'
          AND e.document_type = 'RECEIPT_RETURN' AND e.document_id = t.id AND e.document_purpose = 'MAIN'
          AND e.document_date = t.return_date AND e.total = t.amount + r.vat_withheld AND e.reference = r.number
          AND e.line_count = r.application_count + 1 + w
          AND e.status = CASE t.status WHEN 'REGISTRADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'receipt_return %: its entry must be its own, of its date and amount and the receipt''s number, posted while registered and voided once annulled (BR-JRN-014, BR-SAL-022)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-JRN-016, BR-SAL-022: line 1 credits the amount on the account the receipt debited, with no dimension; 14f: with a withholding,
  -- line 2 credits it on the receipt's withholding account, with no dimension; every later line debits, on the account and the
  -- dimension values of the receipt's credit line of the same number (the credit of an application), that line's amount.
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = t.tenant_id AND l.entry_id = t.entry_id)
       <> r.application_count + 1 + w
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = t.tenant_id AND l.entry_id = t.entry_id
          AND NOT (
            (l.line_no = 1 AND l.credit = t.amount AND l.debit = 0 AND l.account_id = t.credit_account_id
             AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR (w = 1 AND l.line_no = 2 AND l.credit = r.vat_withheld AND l.debit = 0 AND l.account_id = r.vat_withheld_account_id
                AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR EXISTS (
              SELECT 1 FROM public.journal_entry_line rl
               WHERE rl.tenant_id = r.tenant_id AND rl.entry_id = r.entry_id AND rl.line_no = l.line_no AND l.line_no > 1 + w
                 AND rl.credit > 0 AND rl.debit = 0 AND l.debit = rl.credit AND l.credit = 0 AND l.account_id = rl.account_id
                 AND l.branch_id IS NOT DISTINCT FROM rl.branch_id AND l.cost_center_id IS NOT DISTINCT FROM rl.cost_center_id
                 AND l.business_line_id IS NOT DISTINCT FROM rl.business_line_id
                 AND l.project_id IS NOT DISTINCT FROM rl.project_id))) THEN
    RAISE EXCEPTION 'receipt_return %: its entry credits the amount on the receipt''s bank account first, then the IVA withheld, and each debit copies the receipt''s credit line for the same application (BR-JRN-016, BR-SAL-022, BR-SAL-035)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.bank_account b
        WHERE b.tenant_id = r.tenant_id AND b.id = r.bank_account_id AND b.has_movements AND b.ledger_account_id = t.credit_account_id) THEN
    RAISE EXCEPTION 'receipt_return %: the receipt''s bank account is marked as having movements and still names the account it credits (BR-TRE-008)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.receipt_return_state_agrees(t.tenant_id, t.receipt_id);
  -- BR-TRE-015: recorded from a line, matched with it alone in this transaction: a movement line of the receipt's bank account of
  -- the amount below zero, in an open statement, with line 1 of its entry alone, dated within the line's window.
  IF p_recorded AND t.statement_line_id IS NOT NULL AND NOT EXISTS (
       SELECT 1 FROM public.bank_statement_line l
         JOIN public.bank_match m ON m.tenant_id = l.tenant_id AND m.id = l.match_id
         JOIN public.bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id
         JOIN public.bank_match_item i ON i.tenant_id = m.tenant_id AND i.match_id = m.id
        WHERE l.tenant_id = t.tenant_id AND l.id = t.statement_line_id AND l.status = 'CONCILIADA' AND l.kind = 'MOVIMIENTO'
          AND l.bank_account_id = r.bank_account_id AND l.amount = -t.amount
          AND m.status = 'ACTIVA' AND m.xmin = pg_current_xact_id()::xid AND m.line_count = 1 AND m.item_count = 1
          AND i.entry_id = t.entry_id AND i.line_no = 1 AND s.status = 'ABIERTO'
          AND t.return_date >= l.line_date AND t.return_date >= make_date(s.year, s.month, 1)
          AND t.return_date < make_date(s.year, s.month, 1) + interval '1 month') THEN
    RAISE EXCEPTION 'receipt_return %: recorded from a statement line, it is matched with it when it is recorded, dated within the line''s window (BR-TRE-015)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-016: recorded from a line, it holds the line's claim for its entry, live while it is and released once voided; recorded
  -- without one, it holds none.
  SELECT x.statement_line_id, x.entry_id, x.status INTO k FROM public.bank_statement_line_claim x
   WHERE x.tenant_id = t.tenant_id AND x.document_type = 'RECEIPT_RETURN' AND x.document_id = t.id;
  IF (t.statement_line_id IS NULL AND FOUND)
     OR (t.statement_line_id IS NOT NULL AND (NOT FOUND
         OR (k.statement_line_id, k.entry_id, k.status)
            IS DISTINCT FROM (t.statement_line_id, t.entry_id, CASE t.status WHEN 'REGISTRADA' THEN 'ACTIVA' ELSE 'LIBERADA' END))) THEN
    RAISE EXCEPTION 'receipt_return %: recorded from a statement line, it holds the line''s claim while registered and releases it once annulled (BR-TRE-016)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
END
$function$;

CREATE OR REPLACE FUNCTION customer_balance_write() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n      bigint;
  delta  bigint;
BEGIN
  IF TG_TABLE_NAME = 'receipt' THEN
    -- 14f (BR-SAL-019 as revised, BR-CLI-005): a receipt moves the balance by its applications' sum, the money received plus the
    -- IVA withheld.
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

REVOKE ALL ON FUNCTION customer_balance_write() FROM PUBLIC;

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
    ) x
    GROUP BY x.customer_id
  )
  SELECT coalesce(t.customer_id, v.customer_id), t.balance, v.balance
    FROM stored t FULL JOIN sold v ON v.customer_id = t.customer_id
   WHERE coalesce(t.balance, 0) <> coalesce(v.balance, 0)
   ORDER BY 1
$$;

-- ---- grants ----------------------------------------------------------------------------------------------------------------------
-- UC-SAL-009 writes the new columns with the receipt and its applications; nothing updates them (the void changes only its own).
GRANT INSERT (vat_withheld, vat_withheld_account_id) ON receipt TO bba_app;
GRANT INSERT (vat_withheld, vat_certificate_number, vat_certificate_date) ON receipt_application TO bba_app;
