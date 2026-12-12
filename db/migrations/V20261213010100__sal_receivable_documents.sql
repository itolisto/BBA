-- Receivable documents (slice 15c, stages 1 and 2, 2026-12-12; gap G-41; BR-SAL-036, BR-SAL-017 as revised, BR-SAL-019, BR-JRN-016 as
-- widened, BR-CLI-005, BR-JRN-014). Owning module: sales (sales.rec). After V20261213010000 (customer_note and its applications).
--
-- A customer's open documents are its credit sales and, since this slice, its posted cargo notes. A receipt applies to either; an abono
-- note is applied to either and never leaves a credit.
--
-- 1. receipt_application: a target document_type SALE | CUSTOMER_NOTE (a cargo), sale_id now nullable beside the new customer_note_id,
--    exactly one set (receipt_application_target_ck); a cargo is once per receipt (receipt_application_note_uq); the IVA withheld is a
--    sale's alone (receipt_application_note_vat_ck). Every existing row is a SALE (the default; the constant defaults rewrite no row).
-- 2. Restated, each from the live text named (found with grep -lE "FUNCTION (public\.)?<name>\(" db/migrations/*.sql | sort | tail -1),
--    each adding only what a comment marked "15c" says:
--    - receipt_applications_agree (V20261212035200): a target is a sale of the customer on credit dated on or before the receipt, or a
--      cargo of the customer dated on or before it.
--    - sale_receipts_hold (V20261212035400): the live applications of a sale count the posted abonos beside the posted receipts.
--    - receipt_check (V20261127140100): a cargo target runs customer_note_holds; a receipt back to CONTABILIZADO holds each target.
--    - receipt_entry_agrees (V20261212035200): each credit copies line 1 of the entry of its target, a sale's or a cargo's.
--    - customer_balance_write (V20261212035200; SECURITY DEFINER and the search path restated, the owner and the revoked PUBLIC grant
--      kept): a customer_note branch moves the balance on its posting and its void, upserting the row (a cargo to a customer with no
--      credit sale has none). No new definer function.
--    - customer_balance_drift (V20261212035200): the posted cargos and abonos count.
--    receipt_guard (V20261127140100) is read, not replaced: its to_jsonb test freezes the receipt whole. receipt_return_agrees (V20261212035200)
--    copies the receipt's credit lines by number whatever their target, so it is unchanged.
-- 3. New: customer_note_holds (a cargo's collections: live receipts and live abonos, at most its amount, only while it is posted),
--    customer_note_agrees (the note, its applications, its entry and the lines of it; the counter line of a cargo, which the ledger's
--    guard exempts as a copied credit, is proved active, named by no system role or bank account, with the dimensions its account requires, when its entry is inserted; it assumes the posting runs in the request's own transaction, never in a savepoint), the
--    deferred constraint triggers on customer_note, customer_note_application and journal_entry (the document pattern, db/CLAUDE.md, one
--    more trigger on a lower module's table), customer_note_balance_tg, and sale_note_applications_tg: a sale is not voided, asked
--    or done, while a posted abono applies to it (sale_guard, which guards the receipts alone, is not restated: this deferred check
--    reuses sale_receipts_hold, which now counts the abonos).
--    A cargo's receivable_account_id (the customer's own account, else the role RECEIVABLES's) is chosen by the application, which reads it
--    under the customer's lock; the database proves only that the entry's debit line is that account (the receipts and abonos copy it).
-- 4. journal_entry_line_account_guard (V20261212075100, slice 22): the credit lines of a SALES / AJ / CUSTOMER_NOTE entry are exempt from the
--    active and the required-dimension checks as a receipt's are (BR-JRN-016 widened). That exempts a cargo's counter credit too:
--    customer_note_agrees proves it. The six places of the exemption are the function's own.
--
-- Lock order (UseCase-SAL.md): the targets, sales then cargos, each FOR NO KEY UPDATE in id order, then the customer, then the counters
-- and the posting, as a receipt takes them; a note's own row first on approval and void. The new checks and the foreign key are added
-- NOT VALID, then validated.

-- 1 ---------------------------------------------------------------------------------------------------------------------------------
ALTER TABLE receipt_application
  ALTER COLUMN sale_id DROP NOT NULL,
  ADD COLUMN document_type text NOT NULL DEFAULT 'SALE',
  ADD COLUMN customer_note_id uuid,
  ADD CONSTRAINT receipt_application_type_ck CHECK (document_type IN ('SALE', 'CUSTOMER_NOTE')) NOT VALID,
  ADD CONSTRAINT receipt_application_target_ck CHECK (
    (document_type = 'SALE' AND sale_id IS NOT NULL AND customer_note_id IS NULL)
    OR (document_type = 'CUSTOMER_NOTE' AND customer_note_id IS NOT NULL AND sale_id IS NULL)) NOT VALID,
  ADD CONSTRAINT receipt_application_note_vat_ck CHECK (document_type = 'SALE' OR vat_withheld = 0) NOT VALID,
  ADD CONSTRAINT receipt_application_note_uq UNIQUE (tenant_id, receipt_id, customer_note_id),
  ADD CONSTRAINT receipt_application_note_fk FOREIGN KEY (tenant_id, customer_note_id) REFERENCES customer_note (tenant_id, id) NOT VALID;
ALTER TABLE receipt_application VALIDATE CONSTRAINT receipt_application_type_ck;
ALTER TABLE receipt_application VALIDATE CONSTRAINT receipt_application_target_ck;
ALTER TABLE receipt_application VALIDATE CONSTRAINT receipt_application_note_vat_ck;
ALTER TABLE receipt_application VALIDATE CONSTRAINT receipt_application_note_fk;
-- A cargo's balance and receipts (UC-SAL-009's open documents, the aging, the statement, customer_note_holds), and the foreign key's index.
CREATE INDEX receipt_application_note_idx ON receipt_application (tenant_id, customer_note_id) INCLUDE (receipt_id, amount)
  WHERE customer_note_id IS NOT NULL;
GRANT INSERT (document_type, customer_note_id) ON receipt_application TO bba_app;

-- 2 ---------------------------------------------------------------------------------------------------------------------------------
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
         -- 15c (BR-SAL-017 as revised): a sale of the customer on credit, or a cargo of the customer, dated on or before the receipt.
         bool_and(CASE x.document_type
                    WHEN 'SALE' THEN s.customer_id = r.customer_id AND s.condition = 'CREDITO' AND s.sale_date <= r.receipt_date
                    ELSE c.customer_id = r.customer_id AND c.kind = 'CARGO' AND c.note_date <= r.receipt_date END) AS theirs,
         bool_and(x.vat_certificate_date IS NULL
                  OR (x.vat_certificate_date >= s.sale_date AND x.vat_certificate_date <= r.receipt_date)) AS dated
    INTO a
    FROM public.receipt_application x
    LEFT JOIN public.sale s ON s.tenant_id = x.tenant_id AND s.id = x.sale_id
    LEFT JOIN public.customer_note c ON c.tenant_id = x.tenant_id AND c.id = x.customer_note_id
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
  IF a.theirs IS NOT TRUE THEN
    RAISE EXCEPTION 'receipt %: each application collects a credit sale or a cargo of its customer dated on or before it (BR-SAL-017)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- 14f (BR-SAL-035): a certificate dated between its sale's date and the receipt's.
  IF a.dated IS NOT TRUE THEN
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
     WHERE a.tenant_id = p_tenant AND a.sale_id = p_sale AND n.status = 'CONTABILIZADA') y;
  IF held > 0 AND (s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO') THEN
    RAISE EXCEPTION 'sale %: a % / % sale has a posted receipt or abono (BR-SAL-011, BR-SAL-017)', s.number, s.status, s.fel_status
      USING ERRCODE = 'check_violation';
  END IF;
  IF held > s.total THEN
    RAISE EXCEPTION 'sale %: its posted receipts and abonos apply % of a total of % (BR-SAL-017, BR-SAL-036)', s.number, held, s.total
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

-- A cargo's collections (BR-SAL-036): the live receipts and the live abonos that apply to it, at most its amount, and none unless it is
-- posted (a cargo is voided only while nothing collects it). Locks the cargo.
CREATE FUNCTION customer_note_holds(p_tenant uuid, p_note uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  c     record;
  held  numeric;
BEGIN
  SELECT number, kind, status, amount INTO c FROM public.customer_note WHERE tenant_id = p_tenant AND id = p_note FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'customer_note %: a collection needs its cargo', p_note USING ERRCODE = 'check_violation';
  END IF;
  SELECT coalesce(sum(y.amount), 0) INTO held FROM (
    SELECT x.amount FROM public.receipt_application x
      JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
     WHERE x.tenant_id = p_tenant AND x.customer_note_id = p_note AND r.status = 'CONTABILIZADO'
    UNION ALL
    SELECT a.amount FROM public.customer_note_application a
      JOIN public.customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id
     WHERE a.tenant_id = p_tenant AND a.customer_note_id = p_note AND n.status = 'CONTABILIZADA') y;
  IF held > 0 AND (c.kind <> 'CARGO' OR c.status <> 'CONTABILIZADA') THEN
    RAISE EXCEPTION 'customer_note %: a % note has a receipt or an abono applied; a cargo is collected only while posted (BR-SAL-036)',
      c.number, c.status USING ERRCODE = 'check_violation';
  END IF;
  IF held > c.amount THEN
    RAISE EXCEPTION 'customer_note %: its receipts and abonos apply % of an amount of % (BR-SAL-017, BR-SAL-036)', c.number, held, c.amount
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE OR REPLACE FUNCTION receipt_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a record;
BEGIN
  IF TG_TABLE_NAME = 'receipt_application' THEN
    PERFORM public.receipt_applications_agree(NEW.tenant_id, NEW.receipt_id);
    -- 15c: a sale's hold or a cargo's.
    IF NEW.sale_id IS NOT NULL THEN
      PERFORM public.sale_receipts_hold(NEW.tenant_id, NEW.sale_id);
    ELSE
      PERFORM public.customer_note_holds(NEW.tenant_id, NEW.customer_note_id);
    END IF;
    RETURN NULL;
  END IF;
  PERFORM public.receipt_applications_agree(NEW.tenant_id, NEW.id);
  PERFORM public.receipt_entry_agrees(NEW.tenant_id, NEW.id);
  -- BR-SAL-022 (10a-2): DEVUELTO exactly while a REGISTRADA return names it.
  PERFORM public.receipt_return_state_agrees(NEW.tenant_id, NEW.id);
  -- BR-SAL-017, BR-SAL-022 (UC-SAL-012 E7, E8): back to CONTABILIZADO, its applications count again, so each target holds them (sales
  -- first, then cargos, each in id order, as the application locks them).
  IF TG_OP = 'UPDATE' AND OLD.status = 'DEVUELTO' AND NEW.status = 'CONTABILIZADO' THEN
    FOR a IN SELECT x.sale_id FROM public.receipt_application x
              WHERE x.tenant_id = NEW.tenant_id AND x.receipt_id = NEW.id AND x.sale_id IS NOT NULL ORDER BY x.sale_id LOOP
      PERFORM public.sale_receipts_hold(NEW.tenant_id, a.sale_id);
    END LOOP;
    FOR a IN SELECT x.customer_note_id FROM public.receipt_application x
              WHERE x.tenant_id = NEW.tenant_id AND x.receipt_id = NEW.id AND x.customer_note_id IS NOT NULL
              ORDER BY x.customer_note_id LOOP
      PERFORM public.customer_note_holds(NEW.tenant_id, a.customer_note_id);
    END LOOP;
  END IF;
  RETURN NULL;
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
            -- 15c (BR-JRN-016 widened): the target's line 1, a sale's or a cargo's.
            OR EXISTS (
              SELECT 1 FROM public.receipt_application x
                LEFT JOIN public.sale s ON s.tenant_id = x.tenant_id AND s.id = x.sale_id
                LEFT JOIN public.customer_note c ON c.tenant_id = x.tenant_id AND c.id = x.customer_note_id
                JOIN public.journal_entry_line sl ON sl.tenant_id = x.tenant_id AND sl.entry_id = coalesce(s.entry_id, c.entry_id)
                                                 AND sl.line_no = 1
               WHERE x.tenant_id = r.tenant_id AND x.receipt_id = r.id AND x.line_no = l.line_no - 1 - w
                 AND l.credit = x.amount AND l.debit = 0 AND sl.debit >= x.amount
                 AND sl.account_id = coalesce(s.debit_account_id, c.receivable_account_id)
                 AND sl.account_id = l.account_id
                 AND sl.branch_id IS NOT DISTINCT FROM l.branch_id AND sl.cost_center_id IS NOT DISTINCT FROM l.cost_center_id
                 AND sl.business_line_id IS NOT DISTINCT FROM l.business_line_id
                 AND sl.project_id IS NOT DISTINCT FROM l.project_id))) THEN
    RAISE EXCEPTION 'receipt %: its entry debits the amount on its account first, then the IVA withheld, and each credit copies the debit line of the entry of the sale or cargo it collects (BR-JRN-016, BR-SAL-019, BR-SAL-035)',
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

REVOKE ALL ON FUNCTION customer_balance_write() FROM PUBLIC;

CREATE TRIGGER customer_note_balance_tg AFTER UPDATE OF status ON customer_note
  FOR EACH ROW EXECUTE FUNCTION customer_balance_write();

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
    ) x
    GROUP BY x.customer_id
  )
  SELECT coalesce(t.customer_id, v.customer_id), t.balance, v.balance
    FROM stored t FULL JOIN sold v ON v.customer_id = t.customer_id
   WHERE coalesce(t.balance, 0) <> coalesce(v.balance, 0)
   ORDER BY 1
$$;

-- 3 ---------------------------------------------------------------------------------------------------------------------------------
-- The note and its entry (BR-SAL-036, BR-JRN-014, BR-JRN-016): its applications, its entry's header and lines. A cargo debits the
-- customer's receivables account (its own, else the role's, chosen at the approval) and credits the counter account, both with the
-- note's branch and dimensions; an abono debits the counter account with them and credits, per application, the account and dimensions
-- of line 1 of its target's entry for that application's amount.
CREATE FUNCTION customer_note_agrees(p_tenant uuid, p_note uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n      record;
  a      record;
  want   integer;
BEGIN
  SELECT * INTO n FROM public.customer_note WHERE tenant_id = p_tenant AND id = p_note;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'customer_note %: an application, a decision or an entry of a note needs its note (BR-JRN-014)', p_note
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS c, max(x.line_no) AS hi, sum(x.amount) AS total,
         bool_and(CASE x.document_type
                    WHEN 'SALE' THEN s.customer_id = n.customer_id AND s.condition = 'CREDITO' AND s.sale_date <= n.note_date
                    ELSE t.customer_id = n.customer_id AND t.kind = 'CARGO' AND t.note_date <= n.note_date END) AS theirs
    INTO a
    FROM public.customer_note_application x
    LEFT JOIN public.sale s ON s.tenant_id = x.tenant_id AND s.id = x.sale_id
    LEFT JOIN public.customer_note t ON t.tenant_id = x.tenant_id AND t.id = x.customer_note_id
   WHERE x.tenant_id = p_tenant AND x.note_id = p_note;
  IF a.c <> n.application_count OR (a.c > 0 AND a.hi IS DISTINCT FROM n.application_count::integer) THEN
    RAISE EXCEPTION 'customer_note %: % applications, numbered up to %, but application_count is % (BR-SAL-036)', n.number, a.c, a.hi,
      n.application_count USING ERRCODE = 'check_violation';
  END IF;
  IF n.kind = 'ABONO' AND (a.total IS DISTINCT FROM n.amount::numeric OR a.theirs IS NOT TRUE) THEN
    RAISE EXCEPTION 'customer_note %: an abono applies its whole amount to credit sales or cargos of its customer dated on or before it (BR-SAL-036)',
      n.number USING ERRCODE = 'check_violation';
  END IF;

  IF n.status IN ('PENDIENTE', 'RECHAZADA', 'RETIRADA') THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = n.tenant_id AND e.document_type = 'CUSTOMER_NOTE' AND e.document_id = n.id) THEN
      RAISE EXCEPTION 'customer_note %: a note not posted has no entry (BR-SAL-036)', n.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;

  want := CASE n.kind WHEN 'CARGO' THEN 2 ELSE 1 + n.application_count END;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin = 'SALES' AND e.type = 'AJ'
          AND e.document_type = 'CUSTOMER_NOTE' AND e.document_id = n.id AND e.document_purpose = 'MAIN'
          AND e.document_date = n.note_date AND e.total = n.amount AND e.reference = n.number AND e.line_count = want
          AND e.status = CASE n.status WHEN 'CONTABILIZADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'customer_note %: its entry must be its own, of its date and amount, posted while it is posted and voided once it is annulled (BR-JRN-014, BR-SAL-036)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = n.tenant_id AND l.entry_id = n.entry_id) <> want
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = n.tenant_id AND l.entry_id = n.entry_id
          AND NOT (
            -- A cargo: line 1 debits the receivables account, line 2 credits the counter account; an abono: line 1 debits the counter
            -- account. The note's branch and dimensions on each.
            (l.line_no = 1 AND l.debit = n.amount AND l.credit = 0
             AND l.account_id = CASE n.kind WHEN 'CARGO' THEN n.receivable_account_id ELSE n.counter_account_id END
             AND l.branch_id IS NOT DISTINCT FROM n.branch_id AND l.cost_center_id IS NOT DISTINCT FROM n.cost_center_id
             AND l.business_line_id IS NOT DISTINCT FROM n.business_line_id AND l.project_id IS NOT DISTINCT FROM n.project_id)
            OR (n.kind = 'CARGO' AND l.line_no = 2 AND l.credit = n.amount AND l.debit = 0 AND l.account_id = n.counter_account_id
                AND l.branch_id IS NOT DISTINCT FROM n.branch_id AND l.cost_center_id IS NOT DISTINCT FROM n.cost_center_id
                AND l.business_line_id IS NOT DISTINCT FROM n.business_line_id AND l.project_id IS NOT DISTINCT FROM n.project_id)
            -- An abono's credit per application copies its target's line 1 (BR-JRN-016 widened).
            OR (n.kind = 'ABONO' AND EXISTS (
              SELECT 1 FROM public.customer_note_application x
                LEFT JOIN public.sale s ON s.tenant_id = x.tenant_id AND s.id = x.sale_id
                LEFT JOIN public.customer_note c ON c.tenant_id = x.tenant_id AND c.id = x.customer_note_id
                JOIN public.journal_entry_line sl ON sl.tenant_id = x.tenant_id AND sl.entry_id = coalesce(s.entry_id, c.entry_id)
                                                 AND sl.line_no = 1
               WHERE x.tenant_id = n.tenant_id AND x.note_id = n.id AND x.line_no = l.line_no - 1
                 AND l.credit = x.amount AND l.debit = 0 AND sl.debit >= x.amount
                 AND sl.account_id = coalesce(s.debit_account_id, c.receivable_account_id) AND sl.account_id = l.account_id
                 AND sl.branch_id IS NOT DISTINCT FROM l.branch_id AND sl.cost_center_id IS NOT DISTINCT FROM l.cost_center_id
                 AND sl.business_line_id IS NOT DISTINCT FROM l.business_line_id
                 AND sl.project_id IS NOT DISTINCT FROM l.project_id)))) THEN
    RAISE EXCEPTION 'customer_note %: its entry debits and credits as a cargo or an abono does, an abono''s credits copying the debit line of each target''s entry (BR-JRN-016, BR-SAL-036)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  -- The ledger's line guard exempts the credit lines of this document's entry as copies; a cargo's credit is the counter account, so its
  -- being active, its required dimensions and the dimension values' being active are proved here, when the entry is inserted.
  IF n.kind = 'CARGO' AND n.status = 'CONTABILIZADA' AND EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.xmin = pg_current_xact_id()::xid) THEN
    IF NOT EXISTS (
         SELECT 1 FROM public.account k
          WHERE k.tenant_id = n.tenant_id AND k.id = n.counter_account_id AND k.role = 'POSTING' AND k.status = 'ACTIVE'
            AND (NOT k.require_cost_center OR n.cost_center_id IS NOT NULL)
            AND (NOT k.require_business_line OR n.business_line_id IS NOT NULL)
            AND (NOT k.require_project OR n.project_id IS NOT NULL))
       OR EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = n.tenant_id AND s.account_id = n.counter_account_id)
       OR EXISTS (SELECT 1 FROM public.bank_account b WHERE b.tenant_id = n.tenant_id AND b.ledger_account_id = n.counter_account_id)
       OR EXISTS (SELECT 1 FROM public.branch v WHERE v.tenant_id = n.tenant_id AND v.id = n.branch_id AND NOT v.active)
       OR EXISTS (SELECT 1 FROM public.cost_center v WHERE v.tenant_id = n.tenant_id AND v.id = n.cost_center_id AND NOT v.active)
       OR EXISTS (SELECT 1 FROM public.business_line v WHERE v.tenant_id = n.tenant_id AND v.id = n.business_line_id AND NOT v.active)
       OR EXISTS (SELECT 1 FROM public.project v WHERE v.tenant_id = n.tenant_id AND v.id = n.project_id AND NOT v.active) THEN
      RAISE EXCEPTION 'customer_note %: a cargo credits an active posting account no system role names and no bank account uses, with the dimensions it requires, active (BR-SAL-036, BR-JRN-013)',
        n.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
END
$$;

CREATE FUNCTION customer_note_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a record;
BEGIN
  IF TG_TABLE_NAME = 'customer_note_application' THEN
    PERFORM public.customer_note_agrees(NEW.tenant_id, NEW.note_id);
    RETURN NULL;
  END IF;
  PERFORM public.customer_note_agrees(NEW.tenant_id, NEW.id);
  IF NEW.kind = 'CARGO' THEN
    PERFORM public.customer_note_holds(NEW.tenant_id, NEW.id);
  ELSIF TG_OP = 'UPDATE' AND OLD.status = 'PENDIENTE' AND NEW.status = 'CONTABILIZADA' THEN
    -- A posted abono now counts against its targets: each holds it (sales first, then cargos, each in id order).
    FOR a IN SELECT x.sale_id FROM public.customer_note_application x
              WHERE x.tenant_id = NEW.tenant_id AND x.note_id = NEW.id AND x.sale_id IS NOT NULL ORDER BY x.sale_id LOOP
      PERFORM public.sale_receipts_hold(NEW.tenant_id, a.sale_id);
    END LOOP;
    FOR a IN SELECT x.customer_note_id FROM public.customer_note_application x
              WHERE x.tenant_id = NEW.tenant_id AND x.note_id = NEW.id AND x.customer_note_id IS NOT NULL
              ORDER BY x.customer_note_id LOOP
      PERFORM public.customer_note_holds(NEW.tenant_id, a.customer_note_id);
    END LOOP;
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER customer_note_check_tg
  AFTER INSERT OR UPDATE ON customer_note DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION customer_note_check();
CREATE CONSTRAINT TRIGGER customer_note_application_check_tg
  AFTER INSERT ON customer_note_application DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION customer_note_check();

-- The journal's side: an entry naming a note is that note's entry, and agrees with it whenever it is inserted or changes state (a void of
-- the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_customer_note_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.customer_note n
                  WHERE n.tenant_id = NEW.tenant_id AND n.id = NEW.document_id AND n.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a customer note is that note''s entry (BR-JRN-014, BR-JRN-016)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.customer_note_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_customer_note_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'CUSTOMER_NOTE') EXECUTE FUNCTION journal_entry_customer_note_check();

-- BR-SAL-009 widened: a sale is not voided, asked or done, while a posted abono applies to it. sale_receipts_hold refuses a held sale
-- that is not EMITIDA and CERTIFICADO; sale_guard, which refuses it for the receipts alone, is left as it is.
CREATE FUNCTION sale_note_applications_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.sale_receipts_hold(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER sale_note_applications_tg
  AFTER UPDATE OF status, fel_status ON sale DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.status = 'ANULADA' OR NEW.fel_status = 'ANULACION_PENDIENTE')
  EXECUTE FUNCTION sale_note_applications_check();

GRANT EXECUTE ON FUNCTION customer_note_holds(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION customer_note_agrees(uuid, uuid) TO bba_app;

-- 4 ---------------------------------------------------------------------------------------------------------------------------------
-- journal_entry_line_account_guard, from V20261212075100__jrn_year_close (its newest text, the ninth definition): only the
-- exemption of the credit lines of a SALES / AJ / CUSTOMER_NOTE entry is added, in each of its six places, beside the receipt return's.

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
                    OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)))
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
               OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0))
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
                   OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)))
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
                   OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)))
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
                   OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)))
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
                   OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)))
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
