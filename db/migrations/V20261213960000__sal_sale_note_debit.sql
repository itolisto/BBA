-- The debit note on a sale (slice 15d, stage 5, 2026-12-12; gap G-42; c-51 a, R-15 a, a-05 provisional). Owning module: sales
-- (sales.sal, sales.rec). Implements: UC-SAL-037, UC-SAL-038, UC-SAL-041, UC-SAL-009, UC-SAL-006, UC-SAL-025, BR-SAL-041 (a debit note
-- is a receivable document), BR-SAL-038, BR-CLI-005. After V20261213920100 (the credit note's refund forms) and V20261213650100 (the
-- newest text of the customer balance functions, 20f). The code (type NDV, series NDV, document SALE_NOTE, subject SALE_NOTE) is
-- registered by V20261212000000 and by stages 2 to 4; nothing of it is restated except the sale_note checks below, which are this
-- table's own.
--
-- A debit note (NDV, DTE NDEB) raises what a customer owes on a certified sale (a price or a quantity understated, an error), of any
-- condition, never on an advance, an asset sale or the consumer final's. It is requested, authorised by another person and certified as
-- a credit note is. Its entry (SALES / VE / SALE_NOTE / MAIN): line 1 debits its customer's receivables account (the customer's own, else
-- the RECEIVABLES role's), then one credit per note line copying the credit line of its sale line in the sale's entry (account and the
-- four dimensions; the ledger's line guard already exempts every credit line of a SALE_NOTE entry, sale_note_debit_agrees proves each
-- one a copy), then the IVA to the IVA debit account. It has no returns account, no stock and no cost entry. Decisions taken under the
-- user's standing decision of 2026-12-11: the refund form of a debit note is NINGUNO (not NULL: a `<>` against a NULL form would
-- silently skip a check); a debit note stays outside the credit notes' caps (BR-SAL-044 as revised: the sale's lines bound them).
--
-- 1. sale_note: due_date (an NDV's, its date plus the customer's credit days: it is a receivable document due then; the aging and the
--    statement read it), the type NDV, the reason kind AJUSTE (a debit note's own beside ERROR), the refund form NINGUNO, their shape
--    (sale_note_debit_shape_ck), sale_note_decision_ck restated from V20261213600100 with the returns account only on a credit note.
-- 2. receipt_application: a third target, document_type SALE_NOTE (a debit note), sale_note_id beside sale_id and customer_note_id,
--    exactly one set; once per receipt; the IVA withheld is a sale's alone.
-- 3. Restated, each from the newest text named in its own comment, each adding only what a comment marked "15d stage 5" says:
--    sale_note_insert_check, sale_note_lines_agree, sale_note_caps (the line sums of the credit notes leave the debit notes out),
--    sale_note_entry_agrees (a hook), sale_note_guard (the debit note's accounts), sale_note_check (the hold), receipt_applications_agree,
--    receipt_check, receipt_entry_agrees (the target's line 1, a debit note's too), customer_balance_write (SECURITY DEFINER and the
--    search path restated, the owner and the revoked PUBLIC grant kept: an authorised debit note adds, its cancellation gives back, the
--    row created when missing as a cargo's) and customer_balance_drift. sale_receipts_hold is not restated (a debit note is its own
--    document, not part of its sale's balance), nor journal_entry_line_account_guard (every credit line of a SALES / VE / SALE_NOTE
--    entry is exempt already, the receivables debit takes the ordinary checks).
-- 4. New: sale_note_holds (a debit note's collections: live receipts, at most its total, only while it is authorised and its DTE
--    certified, as a sale's) and sale_note_debit_agrees (the debit note's entry).
--
-- Lock order (UseCase-SAL.md): a receipt takes the debit notes it collects FOR NO KEY UPDATE in id order before the sales, then the
-- cargos, then the customer; a debit note's authorisation takes the note, the sale, the customer. The new checks are added NOT VALID,
-- then validated.


-- 1 ---------------------------------------------------------------------------------------------------------------------------------
ALTER TABLE sale_note ADD COLUMN due_date date;
ALTER TABLE sale_note
  DROP CONSTRAINT sale_note_type_ck,
  DROP CONSTRAINT sale_note_reason_kind_ck,
  DROP CONSTRAINT sale_note_refund_form_ck,
  DROP CONSTRAINT sale_note_refund_shape_ck,
  DROP CONSTRAINT sale_note_decision_ck;
ALTER TABLE sale_note
  ADD CONSTRAINT sale_note_type_ck CHECK (type IN ('NCV', 'NDV')) NOT VALID,
  ADD CONSTRAINT sale_note_reason_kind_ck CHECK (reason_kind IN ('DEVOLUCION', 'DESCUENTO', 'ERROR', 'ANULACION', 'AJUSTE')) NOT VALID,
  ADD CONSTRAINT sale_note_refund_form_ck CHECK (refund_form IN ('SALDO', 'EFECTIVO', 'BANCO', 'NINGUNO')) NOT VALID,
  ADD CONSTRAINT sale_note_refund_shape_ck CHECK (
    CASE refund_form
      WHEN 'SALDO' THEN cash_session_id IS NULL AND bank_account_id IS NULL AND reference IS NULL
      WHEN 'NINGUNO' THEN cash_session_id IS NULL AND bank_account_id IS NULL AND reference IS NULL
      WHEN 'EFECTIVO' THEN cash_session_id IS NOT NULL AND bank_account_id IS NULL AND reference IS NULL AND co_signature_id IS NOT NULL
      ELSE                 cash_session_id IS NULL AND bank_account_id IS NOT NULL AND reference IS NOT NULL END) NOT VALID,
  -- A debit note has the form NINGUNO, a reason of its own (an error or an adjustment), no co-signature and its due date; a credit
  -- note has none of them.
  ADD CONSTRAINT sale_note_debit_shape_ck CHECK (
    CASE type
      WHEN 'NDV' THEN refund_form = 'NINGUNO' AND reason_kind IN ('ERROR', 'AJUSTE') AND co_signature_id IS NULL
                      AND due_date IS NOT NULL AND due_date >= note_date
      ELSE            refund_form <> 'NINGUNO' AND reason_kind <> 'AJUSTE' AND due_date IS NULL END) NOT VALID,
ADD CONSTRAINT sale_note_decision_ck CHECK (
    (status = 'PENDIENTE' AND fel_status IS NULL AND entry_id IS NULL AND cost_entry_id IS NULL AND authorised_by IS NULL
     AND authorised_at IS NULL AND returns_account_id IS NULL AND vat_account_id IS NULL AND receivable_account_id IS NULL
     AND rejection_reason IS NULL AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'AUTORIZADA' AND fel_status IN ('PENDIENTE', 'CERTIFICADO', 'ANULACION_PENDIENTE') AND entry_id IS NOT NULL
        AND authorised_by IS NOT NULL AND authorised_at IS NOT NULL AND (returns_account_id IS NOT NULL) = (type = 'NCV')
        AND (vat_account_id IS NOT NULL) = (vat > 0) AND receivable_account_id IS NOT NULL
        AND rejection_reason IS NULL AND (void_reason IS NOT NULL) = (fel_status = 'ANULACION_PENDIENTE')
        AND voided_at IS NULL AND voided_by IS NULL)
    OR (status IN ('RECHAZADA') AND fel_status IS NULL AND entry_id IS NULL AND cost_entry_id IS NULL AND authorised_by IS NULL
        AND returns_account_id IS NULL AND vat_account_id IS NULL AND receivable_account_id IS NULL AND rejection_reason IS NOT NULL
        AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'RETIRADA' AND fel_status IS NULL AND entry_id IS NULL AND cost_entry_id IS NULL AND authorised_by IS NULL
        AND returns_account_id IS NULL AND vat_account_id IS NULL AND receivable_account_id IS NULL AND rejection_reason IS NULL
        AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADA' AND fel_status IN ('RECHAZADO', 'ANULADO') AND entry_id IS NOT NULL AND authorised_by IS NOT NULL
        AND (returns_account_id IS NOT NULL) = (type = 'NCV') AND receivable_account_id IS NOT NULL AND rejection_reason IS NULL
        AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)) NOT VALID;
ALTER TABLE sale_note VALIDATE CONSTRAINT sale_note_type_ck;
ALTER TABLE sale_note VALIDATE CONSTRAINT sale_note_reason_kind_ck;
ALTER TABLE sale_note VALIDATE CONSTRAINT sale_note_refund_form_ck;
ALTER TABLE sale_note VALIDATE CONSTRAINT sale_note_refund_shape_ck;
ALTER TABLE sale_note VALIDATE CONSTRAINT sale_note_debit_shape_ck;
ALTER TABLE sale_note VALIDATE CONSTRAINT sale_note_decision_ck;
GRANT INSERT (due_date) ON sale_note TO bba_app;

-- 2 ---------------------------------------------------------------------------------------------------------------------------------
ALTER TABLE receipt_application
  ADD COLUMN sale_note_id uuid;
ALTER TABLE receipt_application
  DROP CONSTRAINT receipt_application_type_ck,
  DROP CONSTRAINT receipt_application_target_ck;
ALTER TABLE receipt_application
  ADD CONSTRAINT receipt_application_type_ck CHECK (document_type IN ('SALE', 'CUSTOMER_NOTE', 'SALE_NOTE')) NOT VALID,
  ADD CONSTRAINT receipt_application_target_ck CHECK (
    (document_type = 'SALE' AND sale_id IS NOT NULL AND customer_note_id IS NULL AND sale_note_id IS NULL)
    OR (document_type = 'CUSTOMER_NOTE' AND customer_note_id IS NOT NULL AND sale_id IS NULL AND sale_note_id IS NULL)
    OR (document_type = 'SALE_NOTE' AND sale_note_id IS NOT NULL AND sale_id IS NULL AND customer_note_id IS NULL)) NOT VALID,
  ADD CONSTRAINT receipt_application_sale_note_uq UNIQUE (tenant_id, receipt_id, sale_note_id),
  ADD CONSTRAINT receipt_application_sale_note_fk FOREIGN KEY (tenant_id, sale_note_id) REFERENCES sale_note (tenant_id, id) NOT VALID;
ALTER TABLE receipt_application VALIDATE CONSTRAINT receipt_application_type_ck;
ALTER TABLE receipt_application VALIDATE CONSTRAINT receipt_application_target_ck;
ALTER TABLE receipt_application VALIDATE CONSTRAINT receipt_application_sale_note_fk;
-- A debit note's balance and receipts (the aging, the statement, sale_note_holds), and the foreign key's index.
CREATE INDEX receipt_application_sale_note_idx ON receipt_application (tenant_id, sale_note_id) INCLUDE (receipt_id, amount)
  WHERE sale_note_id IS NOT NULL;
GRANT INSERT (sale_note_id) ON receipt_application TO bba_app;

-- 3, 4 -----------------------------------------------------------------------------------------------------------------------------
-- A debit note's collections (BR-SAL-041): the live receipts apply at most its total, and only while it is authorised and its DTE
-- certified (a sale's rule, BR-SAL-011: a receipt never collects what the certifier may still reject, and the cancellation is asked only
-- when nothing is applied). The note is locked FOR NO KEY UPDATE.
CREATE FUNCTION sale_note_holds(p_tenant uuid, p_note uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  c     record;
  held  numeric;
BEGIN
  SELECT number, type, status, fel_status, total INTO c FROM public.sale_note WHERE tenant_id = p_tenant AND id = p_note FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale_note %: a collection needs its debit note', p_note USING ERRCODE = 'check_violation';
  END IF;
  SELECT coalesce(sum(x.amount), 0) INTO held FROM public.receipt_application x
    JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
   WHERE x.tenant_id = p_tenant AND x.sale_note_id = p_note AND r.status = 'CONTABILIZADO';
  IF held > 0 AND (c.type <> 'NDV' OR c.status <> 'AUTORIZADA' OR c.fel_status IS DISTINCT FROM 'CERTIFICADO') THEN
    RAISE EXCEPTION 'sale_note %: a % / % note has a receipt applied; a debit note is collected only while authorised and certified (BR-SAL-041)',
      c.number, c.status, c.fel_status USING ERRCODE = 'check_violation';
  END IF;
  IF held > c.total THEN
    RAISE EXCEPTION 'sale_note %: its receipts apply % of a total of % (BR-SAL-017, BR-SAL-041)', c.number, held, c.total
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The debit note's entry (BR-SAL-038, BR-SAL-041, BR-JRN-016): its own, of its date, total and number, posted while it is authorised and
-- voided once it is cancelled; line 1 debits the total to its receivables account; line k + 1 credits the base of its line k, a copy
-- (account and dimensions) of the credit line of the sale's entry for that sale line (the sale's debit lines come first, then one credit
-- per sale line with a base, in line order); the last line credits the IVA to its IVA debit account; the note's dimensions on line 1
-- and the IVA's. A debit note has no cost entry and no stock movement.
CREATE FUNCTION sale_note_debit_agrees(p_tenant uuid, p_note uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n     record;
  s     record;
  d     integer;
  want  integer;
BEGIN
  SELECT * INTO n FROM public.sale_note WHERE tenant_id = p_tenant AND id = p_note;
  IF NOT FOUND OR n.type <> 'NDV' THEN
    RAISE EXCEPTION 'sale_note %: a debit note''s entry needs its debit note (BR-JRN-014)', p_note USING ERRCODE = 'check_violation';
  END IF;
  IF n.cost_entry_id IS NOT NULL OR n.stock_kept
     OR EXISTS (SELECT 1 FROM public.journal_entry e
                 WHERE e.tenant_id = n.tenant_id AND e.document_type = 'SALE_NOTE' AND e.document_id = n.id AND e.document_purpose = 'COST')
     OR EXISTS (SELECT 1 FROM public.stock_movement m
                 WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id) THEN
    RAISE EXCEPTION 'sale_note %: a debit note has no cost entry and no stock movement (BR-SAL-041)', n.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT entry_id INTO s FROM public.sale WHERE tenant_id = n.tenant_id AND id = n.sale_id;
  want := 1 + n.line_count + CASE WHEN n.vat > 0 THEN 1 ELSE 0 END;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin = 'SALES' AND e.type = 'VE'
          AND e.document_type = 'SALE_NOTE' AND e.document_id = n.id AND e.document_purpose = 'MAIN'
          AND e.document_date = n.note_date AND e.total = n.total AND e.reference = n.number AND e.line_count = want
          AND e.status = CASE n.status WHEN 'AUTORIZADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'sale_note %: its entry must be its own, of its date and total, posted while it is authorised and voided once it is cancelled (BR-JRN-014, BR-SAL-038)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) INTO d FROM public.journal_entry_line l WHERE l.tenant_id = n.tenant_id AND l.entry_id = s.entry_id AND l.debit > 0;
  IF EXISTS (
       WITH exp AS (
         SELECT 1::integer AS line_no, n.receivable_account_id AS account_id, n.total AS debit, 0::bigint AS credit, n.branch_id,
                n.cost_center_id, n.business_line_id, n.project_id
         UNION ALL
         SELECT (1 + x.line_no)::integer, sl.account_id, 0::bigint, x.base, sl.branch_id, sl.cost_center_id, sl.business_line_id, sl.project_id
           FROM public.sale_note_line x
           JOIN public.journal_entry_line sl ON sl.tenant_id = n.tenant_id AND sl.entry_id = s.entry_id AND sl.credit > 0
                AND sl.line_no = d + (SELECT count(*) FROM public.sale_line y
                                       WHERE y.tenant_id = n.tenant_id AND y.sale_id = n.sale_id AND y.base + y.advance_base > 0
                                         AND y.line_no <= x.sale_line_no)
          WHERE x.tenant_id = n.tenant_id AND x.note_id = n.id
         UNION ALL
         SELECT want, n.vat_account_id, 0::bigint, n.vat, n.branch_id, n.cost_center_id, n.business_line_id, n.project_id WHERE n.vat > 0),
       act AS (
         SELECT l.line_no::integer AS line_no, l.account_id, l.debit, l.credit, l.branch_id, l.cost_center_id, l.business_line_id, l.project_id
           FROM public.journal_entry_line l WHERE l.tenant_id = n.tenant_id AND l.entry_id = n.entry_id)
       SELECT 1 FROM ((SELECT * FROM exp EXCEPT SELECT * FROM act) UNION ALL (SELECT * FROM act EXCEPT SELECT * FROM exp)) x) THEN
    RAISE EXCEPTION 'sale_note %: its entry debits the total to its receivables account, credits each line''s base to the account of the sale''s own credit line and the IVA to the IVA debit account (BR-SAL-038, BR-SAL-041, BR-JRN-016)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The restated functions.

-- sale_note_insert_check, from V20261213100000 (its only text)
CREATE OR REPLACE FUNCTION sale_note_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
BEGIN
  SELECT * INTO s FROM public.sale WHERE tenant_id = NEW.tenant_id AND id = NEW.sale_id FOR SHARE;
  IF NOT FOUND OR s.customer_id IS DISTINCT FROM NEW.customer_id OR s.receiver_nit IS DISTINCT FROM NEW.receiver_nit
     OR s.receiver_id_kind IS DISTINCT FROM NEW.receiver_id_kind OR s.receiver_name IS DISTINCT FROM NEW.receiver_name
     OR s.branch_id IS DISTINCT FROM NEW.branch_id OR s.cost_center_id IS DISTINCT FROM NEW.cost_center_id
     OR s.business_line_id IS DISTINCT FROM NEW.business_line_id OR s.project_id IS DISTINCT FROM NEW.project_id
     OR NEW.note_date < s.sale_date THEN
    RAISE EXCEPTION 'sale_note %: a note copies its sale''s customer, receiver, branch and dimensions and is not dated before it (BR-SAL-002)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 15d stage 5 (BR-SAL-041): a debit note is on a certified sale of any condition that is no advance, no sale applying advances,
  -- no asset sale and not the consumer final's.
  IF NEW.type = 'NDV' THEN
    IF s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO' OR s.kind IS DISTINCT FROM 'VENTA'
       OR s.advance_applied > 0 OR s.asset_sale
       OR EXISTS (SELECT 1 FROM public.customer c WHERE c.tenant_id = s.tenant_id AND c.id = s.customer_id AND c.final_consumer) THEN
      RAISE EXCEPTION 'sale_note %: a debit note is on a certified sale that is no advance, no asset sale and not the consumer final''s (BR-SAL-041)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO'
     OR (NEW.refund_form = 'SALDO' AND s.condition IS DISTINCT FROM 'CREDITO') THEN
    RAISE EXCEPTION 'sale_note %: a note is on a certified sale, and a note refunded to the balance on a credit sale (BR-SAL-040)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;


-- sale_note_lines_agree, from V20261213600100
CREATE OR REPLACE FUNCTION sale_note_lines_agree(p_tenant uuid, p_note uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n  record;
  s  record;
  a  record;
BEGIN
  SELECT * INTO n FROM public.sale_note WHERE tenant_id = p_tenant AND id = p_note;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale_note_line: a line needs its note' USING ERRCODE = 'check_violation';
  END IF;
  SELECT vat_exempt, vat_rate_bp INTO s FROM public.sale WHERE tenant_id = n.tenant_id AND id = n.sale_id;
  SELECT count(*) AS c, max(x.line_no) AS hi, sum(x.amount) AS amount, sum(x.base) AS base, sum(x.vat) AS vat,
         bool_and(x.sale_id = n.sale_id) AS theirs,
         -- Each line's base is its amount's split at the sale's rate, half up; a sale exempt of IVA has none.
         bool_and(CASE WHEN s.vat_exempt THEN x.vat = 0
                       ELSE x.base = (2 * x.amount * 10000 + (10000 + s.vat_rate_bp)) / (2 * (10000 + s.vat_rate_bp)) END) AS split,
         -- Slice 15d stage 3 (BR-SAL-039): under a return or an annulment a goods line takes back some of what it sold; every other
         -- line (a service, or any line under a discount or an error) takes back none.
         bool_and(CASE WHEN sl.product_kind = 'PRODUCTO' AND n.reason_kind IN ('DEVOLUCION', 'ANULACION')
                       THEN x.quantity_returned > 0 AND x.quantity_returned <= sl.quantity
                       ELSE x.quantity_returned = 0 END) AS goods
    INTO a FROM public.sale_note_line x
    JOIN public.sale_line sl ON sl.tenant_id = x.tenant_id AND sl.sale_id = x.sale_id AND sl.line_no = x.sale_line_no
   WHERE x.tenant_id = p_tenant AND x.note_id = p_note;
  IF a.c <> n.line_count OR a.hi IS DISTINCT FROM n.line_count::integer OR a.amount IS DISTINCT FROM n.total::numeric
     OR a.base IS DISTINCT FROM n.base::numeric OR a.vat IS DISTINCT FROM n.vat::numeric OR a.theirs IS NOT TRUE
     OR a.split IS NOT TRUE THEN
    RAISE EXCEPTION 'sale_note %: its lines number 1 to %, are its sale''s and add up to its base, IVA and total at the sale''s rate (BR-SAL-005, BR-SAL-044)',
      n.number, n.line_count USING ERRCODE = 'check_violation';
  END IF;
  IF a.goods IS NOT TRUE THEN
    RAISE EXCEPTION 'sale_note %: under a return or an annulment a goods line takes back some of what it sold, and no other line takes back any (BR-SAL-039)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 15d stage 5 (BR-SAL-041): a debit note charges lines of its sale that carry a credit (the sale's entry credited each one).
  IF n.type = 'NDV' AND EXISTS (
       SELECT 1 FROM public.sale_note_line x
         JOIN public.sale_line sl ON sl.tenant_id = x.tenant_id AND sl.sale_id = x.sale_id AND sl.line_no = x.sale_line_no
        WHERE x.tenant_id = p_tenant AND x.note_id = p_note AND sl.base + sl.advance_base = 0) THEN
    RAISE EXCEPTION 'sale_note %: a debit note charges lines of its sale that carry a credit (BR-SAL-041)', n.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;


-- sale_note_caps, from V20261213920100
CREATE OR REPLACE FUNCTION sale_note_caps(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s      record;
  taken  numeric;
  annul  integer;
  cash   numeric;
  brought numeric;
BEGIN
  SELECT number, status, fel_status, total INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale FOR NO KEY UPDATE;
  SELECT coalesce(sum(t.total), 0), count(*) FILTER (WHERE t.reason_kind = 'ANULACION') INTO taken, annul
    FROM public.sale_note t WHERE t.tenant_id = p_tenant AND t.sale_id = p_sale AND t.type = 'NCV' AND t.status = 'AUTORIZADA';
  -- Slice 15d stage 4 (BR-SAL-040): the cash refunded across the authorised notes is within the cash the sale brought in.
  SELECT coalesce(sum(t.total), 0) INTO cash FROM public.sale_note t
   WHERE t.tenant_id = p_tenant AND t.sale_id = p_sale AND t.type = 'NCV' AND t.refund_form = 'EFECTIVO' AND t.status = 'AUTORIZADA';
  SELECT CASE received_in WHEN 'CASH' THEN total WHEN 'MIXED' THEN cash_amount ELSE 0 END INTO brought
    FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale;
  IF cash > coalesce(brought, 0) THEN
    RAISE EXCEPTION 'sale %: its cash refunds add up to % of the % of cash it brought in (BR-SAL-040)', s.number, cash, brought
      USING ERRCODE = 'check_violation';
  END IF;
  IF s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO' THEN
    RAISE EXCEPTION 'sale %: an authorised note is on a certified sale (BR-SAL-002)', s.number USING ERRCODE = 'check_violation';
  END IF;
  IF taken > s.total THEN
    RAISE EXCEPTION 'sale %: its authorised credit notes add up to % of a total of % (BR-SAL-044)', s.number, taken, s.total
      USING ERRCODE = 'check_violation';
  END IF;
  IF annul > 0 AND (annul > 1 OR taken <> s.total) THEN
    RAISE EXCEPTION 'sale %: a total annulment is the only note that leaves nothing of the sale (BR-SAL-044)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       SELECT 1 FROM public.sale_line l
        WHERE l.tenant_id = p_tenant AND l.sale_id = p_sale
          AND (SELECT coalesce(sum(x.amount), 0) FROM public.sale_note_line x
                 JOIN public.sale_note t ON t.tenant_id = x.tenant_id AND t.id = x.note_id
                WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND x.sale_line_no = l.line_no
                  AND t.type = 'NCV' AND t.status = 'AUTORIZADA') > l.base + l.vat) THEN
    RAISE EXCEPTION 'sale %: a line carries at most its net across its authorised credit notes (BR-SAL-044)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 15d stage 3 (BR-SAL-039, BR-SAL-044): a goods line takes back at most what it sold across the authorised notes, and a total
  -- annulment takes back every unit of every goods line.
  IF EXISTS (
       SELECT 1 FROM public.sale_line l
        WHERE l.tenant_id = p_tenant AND l.sale_id = p_sale AND l.product_kind = 'PRODUCTO'
          AND (SELECT coalesce(sum(x.quantity_returned), 0) FROM public.sale_note_line x
                 JOIN public.sale_note t ON t.tenant_id = x.tenant_id AND t.id = x.note_id
                WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND x.sale_line_no = l.line_no
                  AND t.type = 'NCV' AND (t.status = 'AUTORIZADA' OR (t.status = 'ANULADA' AND t.stock_kept))) > l.quantity) THEN
    RAISE EXCEPTION 'sale %: a goods line takes back at most what it sold across its authorised credit notes (BR-SAL-039, BR-SAL-044)',
      s.number USING ERRCODE = 'check_violation';
  END IF;
  IF annul > 0 AND EXISTS (
       SELECT 1 FROM public.sale_line l
        WHERE l.tenant_id = p_tenant AND l.sale_id = p_sale AND l.product_kind = 'PRODUCTO'
          AND (SELECT coalesce(sum(x.quantity_returned), 0) FROM public.sale_note_line x
                 JOIN public.sale_note t ON t.tenant_id = x.tenant_id AND t.id = x.note_id
                WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND x.sale_line_no = l.line_no
                  AND t.type = 'NCV' AND (t.status = 'AUTORIZADA' OR (t.status = 'ANULADA' AND t.stock_kept))) <> l.quantity) THEN
    RAISE EXCEPTION 'sale %: a total annulment takes back every unit of every goods line (BR-SAL-039, BR-SAL-044)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;


-- sale_note_entry_agrees, from V20261213920100
CREATE OR REPLACE FUNCTION sale_note_entry_agrees(p_tenant uuid, p_note uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n     record;
  s     record;
  want  integer;
  rets  bigint;
  worth bigint;
BEGIN
  SELECT * INTO n FROM public.sale_note WHERE tenant_id = p_tenant AND id = p_note;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale_note %: an entry of a note needs its note (BR-JRN-014)', p_note USING ERRCODE = 'check_violation';
  END IF;
  IF n.status IN ('PENDIENTE', 'RECHAZADA', 'RETIRADA') THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = n.tenant_id AND e.document_type = 'SALE_NOTE' AND e.document_id = n.id)
       OR EXISTS (SELECT 1 FROM public.stock_movement m
                   WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id) THEN
      RAISE EXCEPTION 'sale_note %: a note not authorised has no entry and no stock movement (BR-SAL-038, BR-SAL-039)', n.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  -- Slice 15d stage 5 (BR-SAL-041): a debit note's entry is proved apart.
  IF n.type = 'NDV' THEN
    PERFORM public.sale_note_debit_agrees(n.tenant_id, n.id);
    RETURN;
  END IF;
  SELECT condition, received_in, entry_id, cost_entry_id INTO s FROM public.sale WHERE tenant_id = n.tenant_id AND id = n.sale_id;
  want := 2 + CASE WHEN n.vat > 0 THEN 1 ELSE 0 END;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin = 'SALES' AND e.type = 'VE'
          AND e.document_type = 'SALE_NOTE' AND e.document_id = n.id AND e.document_purpose = 'MAIN'
          AND e.document_date = n.note_date AND e.total = n.total AND e.reference = n.number AND e.line_count = want
          AND e.status = CASE n.status WHEN 'AUTORIZADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'sale_note %: its entry must be its own, of its date and total, posted while it is authorised and voided once it is cancelled (BR-JRN-014, BR-SAL-038)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = n.tenant_id AND l.entry_id = n.entry_id) <> want
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = n.tenant_id AND l.entry_id = n.entry_id
          AND NOT (
            -- Line 1 debits the base to the returns account, line 2 (with IVA) the IVA to the IVA debit account, the last line credits
            -- the total to the sale's receivable account: the note's branch and dimensions on each.
            ((l.line_no = 1 AND l.debit = n.base AND l.credit = 0 AND l.account_id = n.returns_account_id)
             OR (n.vat > 0 AND l.line_no = 2 AND l.debit = n.vat AND l.credit = 0 AND l.account_id = n.vat_account_id)
             OR (l.line_no = want AND l.credit = n.total AND l.debit = 0 AND l.account_id = n.receivable_account_id
                 -- A copied line (BR-JRN-016 as widened): the account the sale's entry debited on its line 1.
                 AND (n.refund_form <> 'SALDO' OR EXISTS (SELECT 1 FROM public.journal_entry_line sl
                              WHERE sl.tenant_id = n.tenant_id AND sl.entry_id = s.entry_id AND sl.line_no = 1 AND sl.debit > 0
                                AND sl.account_id = n.receivable_account_id))))
            AND l.branch_id IS NOT DISTINCT FROM n.branch_id AND l.cost_center_id IS NOT DISTINCT FROM n.cost_center_id
            AND l.business_line_id IS NOT DISTINCT FROM n.business_line_id AND l.project_id IS NOT DISTINCT FROM n.project_id)) THEN
    RAISE EXCEPTION 'sale_note %: its entry''s lines are the base to the returns account, the IVA to the IVA debit account and the total to the sale''s receivable account (BR-SAL-038, BR-JRN-016)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  IF n.refund_form = 'SALDO' AND s.condition IS DISTINCT FROM 'CREDITO' THEN
    RAISE EXCEPTION 'sale_note %: a note refunded to the balance is on a credit sale (BR-SAL-040)', n.number USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 15d stage 4 (BR-SAL-040): money refunded in cash or at a bank is of a cash sale (received in Caja for cash), whose credit
  -- is the account the guard proved at the authorisation.
  IF n.refund_form <> 'SALDO' AND s.condition IS DISTINCT FROM 'CONTADO' THEN
    RAISE EXCEPTION 'sale_note %: a note refunded in cash or at a bank is on a cash sale (BR-SAL-040)', n.number USING ERRCODE = 'check_violation';
  END IF;
  IF n.refund_form = 'EFECTIVO' AND s.received_in NOT IN ('CASH', 'MIXED') THEN
    RAISE EXCEPTION 'sale_note %: a cash refund is on a sale that brought cash in (BR-SAL-040)', n.number USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 15d stage 3 (BR-SAL-039, c-99 b): the returned goods. Per note line with a returned quantity, one DEVOLUCION_VENTA at the
  -- note's branch, dated the business day the note was authorised, naming the VENTA of that sale line (the sale's VENTAs of a product,
  -- in the order written, are its goods lines' in line order) and of the line's quantity; no other movement of the note.
  SELECT count(*) INTO rets FROM public.stock_movement m
   WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id AND m.kind = 'DEVOLUCION_VENTA';
  IF rets <> (SELECT count(*) FROM public.sale_note_line x
               WHERE x.tenant_id = n.tenant_id AND x.note_id = n.id AND x.quantity_returned > 0)
     OR EXISTS (
       WITH vm AS (
         SELECT m.id, m.product_id, row_number() OVER (PARTITION BY m.product_id ORDER BY m.sequence) AS ord
           FROM public.stock_movement m
          WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE' AND m.document_id = n.sale_id
            AND m.kind = 'VENTA' AND m.branch_id = n.branch_id),
       lo AS (
         SELECT sl.line_no, sl.product_id, row_number() OVER (PARTITION BY sl.product_id ORDER BY sl.line_no) AS ord
           FROM public.sale_line sl
          WHERE sl.tenant_id = n.tenant_id AND sl.sale_id = n.sale_id AND sl.product_kind = 'PRODUCTO'),
       want AS (
         SELECT x.sale_line_no::integer AS line_no, x.quantity_returned AS q FROM public.sale_note_line x
          WHERE x.tenant_id = n.tenant_id AND x.note_id = n.id AND x.quantity_returned > 0),
       got AS (
         SELECT lo.line_no::integer AS line_no, m.quantity_in AS q
           FROM public.stock_movement m
           JOIN vm ON vm.id = m.source_movement_id
           JOIN lo ON lo.product_id = vm.product_id AND lo.ord = vm.ord
          WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id
            AND m.kind = 'DEVOLUCION_VENTA' AND m.branch_id = n.branch_id
            AND m.movement_date = (n.authorised_at AT TIME ZONE 'America/Guatemala')::date)
       SELECT 1 FROM ((SELECT * FROM want EXCEPT SELECT * FROM got) UNION ALL (SELECT * FROM got EXCEPT SELECT * FROM want)) x) THEN
    RAISE EXCEPTION 'sale_note %: its returns of stock are its lines'' quantities, each of its sale line''s own VENTA, at its branch on the day it was authorised (BR-SAL-039, BR-INV-001)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.stock_movement m
       WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id
         AND m.kind = 'ANULACION_DEVOLUCION_VENTA')
     <> (CASE WHEN n.status = 'ANULADA' AND NOT n.stock_kept THEN rets ELSE 0 END) THEN
    RAISE EXCEPTION 'sale_note %: its returns are undone exactly when it is cancelled, but for a cancelled note whose goods stayed (BR-SAL-043)', n.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 15d (BR-SAL-043, the terminal outcome): a cancelled note whose goods stayed in stock has returns, which stand.
  IF n.stock_kept AND rets = 0 THEN
    RAISE EXCEPTION 'sale_note %: only a note that returned goods can keep them in stock (BR-SAL-043)', n.number USING ERRCODE = 'check_violation';
  END IF;
  -- Their cost entry (BR-SAL-039): when the returns have a value, a COST entry of the note debits each returned line's inventory account
  -- and credits its cost account, the accounts and dimensions of the sale's own cost entry lines for that sale line, at the value the
  -- movement took; with none, no cost entry. Posted while the note is authorised and voided once it is cancelled.
  SELECT coalesce(sum(m.value_in), 0) INTO worth FROM public.stock_movement m
   WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id AND m.kind = 'DEVOLUCION_VENTA';
  IF worth = 0 THEN
    IF n.cost_entry_id IS NOT NULL OR EXISTS (
         SELECT 1 FROM public.journal_entry e
          WHERE e.tenant_id = n.tenant_id AND e.document_type = 'SALE_NOTE' AND e.document_id = n.id AND e.document_purpose = 'COST') THEN
      RAISE EXCEPTION 'sale_note %: returns with no value have no cost entry (BR-SAL-039)', n.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = n.tenant_id AND e.id = n.cost_entry_id AND e.origin = 'SALES' AND e.type = 'VE'
          AND e.document_type = 'SALE_NOTE' AND e.document_id = n.id AND e.document_purpose = 'COST'
          AND e.document_date = n.note_date AND e.total = worth AND e.reference = n.number
          AND e.line_count = 2 * (SELECT count(*) FROM public.stock_movement m
                                   WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id
                                     AND m.kind = 'DEVOLUCION_VENTA' AND m.value_in > 0)
          AND e.status = CASE WHEN n.status = 'AUTORIZADA' OR n.stock_kept THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'sale_note %: its cost entry must be its own, VE, of its date, the returns'' value and its number, posted while it is authorised and voided once it is cancelled (BR-JRN-014, BR-SAL-039)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       WITH vm AS (
         SELECT m.id, m.product_id, row_number() OVER (PARTITION BY m.product_id ORDER BY m.sequence) AS ord
           FROM public.stock_movement m
          WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE' AND m.document_id = n.sale_id
            AND m.kind = 'VENTA' AND m.branch_id = n.branch_id),
       lo AS (
         SELECT sl.line_no, sl.product_id, row_number() OVER (PARTITION BY sl.product_id ORDER BY sl.line_no) AS ord
           FROM public.sale_line sl
          WHERE sl.tenant_id = n.tenant_id AND sl.sale_id = n.sale_id AND sl.product_kind = 'PRODUCTO'),
       ret AS (
         SELECT x.line_no AS nline, lo.line_no AS sline, m.value_in AS v
           FROM public.stock_movement m
           JOIN vm ON vm.id = m.source_movement_id
           JOIN lo ON lo.product_id = vm.product_id AND lo.ord = vm.ord
           JOIN public.sale_note_line x ON x.tenant_id = m.tenant_id AND x.note_id = n.id AND x.sale_line_no = lo.line_no
          WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id
            AND m.kind = 'DEVOLUCION_VENTA' AND m.value_in > 0),
       rk AS (
         SELECT ret.nline, ret.sline, ret.v, row_number() OVER (ORDER BY ret.nline) AS k,
                (SELECT count(*) FROM public.sale_line y
                  WHERE y.tenant_id = n.tenant_id AND y.sale_id = n.sale_id AND y.cost > 0 AND y.line_no <= ret.sline) AS r
           FROM ret),
       exp AS (
         SELECT (2 * rk.k - 1)::integer AS line_no, ci.account_id, rk.v AS debit, 0::bigint AS credit, ci.branch_id, ci.cost_center_id,
                ci.business_line_id, ci.project_id
           FROM rk JOIN public.journal_entry_line ci ON ci.tenant_id = n.tenant_id AND ci.entry_id = s.cost_entry_id
                                                      AND ci.line_no = 2 * rk.r
         UNION ALL
         SELECT (2 * rk.k)::integer, cc.account_id, 0::bigint, rk.v, cc.branch_id, cc.cost_center_id, cc.business_line_id, cc.project_id
           FROM rk JOIN public.journal_entry_line cc ON cc.tenant_id = n.tenant_id AND cc.entry_id = s.cost_entry_id
                                                      AND cc.line_no = 2 * rk.r - 1),
       act AS (
         SELECT l.line_no::integer AS line_no, l.account_id, l.debit, l.credit, l.branch_id, l.cost_center_id, l.business_line_id, l.project_id
           FROM public.journal_entry_line l WHERE l.tenant_id = n.tenant_id AND l.entry_id = n.cost_entry_id)
       SELECT 1 FROM ((SELECT * FROM exp EXCEPT SELECT * FROM act) UNION ALL (SELECT * FROM act EXCEPT SELECT * FROM exp)) x) THEN
    RAISE EXCEPTION 'sale_note %: its cost entry debits each returned line''s inventory account and credits its cost account, as the sale''s own cost entry did, at the value the stock took (BR-SAL-039, BR-JRN-016)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;


-- sale_note_guard, from V20261213920100
CREATE OR REPLACE FUNCTION sale_note_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r        record;
  own      text[];
  queue    text[] := ARRAY['fel_attempts', 'fel_next_attempt_at', 'fel_claimed_until', 'fel_last_error'];
  trace    text[] := ARRAY['updated_at', 'updated_by', 'version'];
  entry_on     date;
  entry_period text;
  q        record;
  decided  text[] := ARRAY['status', 'fel_status', 'returns_account_id', 'vat_account_id', 'receivable_account_id', 'entry_id',
                           'cost_entry_id', 'authorised_by', 'authorised_at', 'book_date'];
BEGIN
  SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'SALE_NOTE' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'sale_note %: the round is not this note''s', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    -- BR-SAL-002: a new note is PENDIENTE with its first round, just submitted by its requester.
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR NEW.fel_attempts <> 0 OR r.status <> 'OPEN' OR r.number <> 1
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT')
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                         AND actor_id = NEW.created_by) THEN
      RAISE EXCEPTION 'sale_note %: a new note is PENDIENTE at version 1 with its first round, just submitted by its requester (BR-SAL-002)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- The certifier's queue moves with no new version (the sale's outbox rows do not either).
  IF OLD.status = 'AUTORIZADA' AND NEW.status = 'AUTORIZADA' AND OLD.fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE')
     AND NEW.fel_status IS NOT DISTINCT FROM OLD.fel_status
     AND (to_jsonb(NEW) - queue) IS NOT DISTINCT FROM (to_jsonb(OLD) - queue) THEN
    RETURN NEW;
  END IF;

  IF OLD.status = 'PENDIENTE' AND NEW.status = 'AUTORIZADA' THEN
    own := queue || trace || decided;
    -- The approval authorises it: its round approved by the updater, who is not the requester; the accounts are the roles' now.
    IF r.status <> 'APPROVED' OR NEW.updated_by IS NOT DISTINCT FROM NEW.created_by OR NEW.authorised_by IS DISTINCT FROM NEW.updated_by
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'APPROVE'
                         AND actor_id IS NOT DISTINCT FROM NEW.updated_by)
       OR NEW.fel_status IS DISTINCT FROM 'PENDIENTE' THEN
      RAISE EXCEPTION 'sale_note %: AUTORIZADA only with its round approved by the updater, who did not request it, and its DTE pending (BR-SAL-002)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- Slice 15d stage 4 (BR-SAL-040): where the refund leaves from. EFECTIVO: the CASH role's account and an open session of the
    -- requester at the note's branch (the till's, shared so that a close waits); BANCO: an active GTQ bank account's ledger account;
    -- SALDO: the sale's receivable account (the entry's agreement proves it is the copied line).
    IF NEW.refund_form = 'EFECTIVO' THEN
      SELECT status, cashier_id, branch_id INTO q FROM public.cash_session
       WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR SHARE;
      IF q.status IS DISTINCT FROM 'ABIERTA' OR q.cashier_id IS DISTINCT FROM NEW.created_by OR q.branch_id IS DISTINCT FROM NEW.branch_id
         OR NOT EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.role = 'CASH'
                         AND s.account_id = NEW.receivable_account_id) THEN
        RAISE EXCEPTION 'sale_note %: a cash refund leaves an open session of its requester at its branch, from the CASH role''s account (BR-SAL-040, BR-POS-004)',
          OLD.number USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NEW.refund_form = 'BANCO' THEN
      IF NOT EXISTS (SELECT 1 FROM public.bank_account b WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id
                      AND b.ledger_account_id = NEW.receivable_account_id AND b.active AND b.currency = 'GTQ') THEN
        RAISE EXCEPTION 'sale_note %: a bank refund credits the ledger account of its active bank account in GTQ (BR-SAL-040)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    -- A note authorised on a co-signature (the till, BR-SAL-042) cites a proof used for this very note: its purpose, its requester, its
    -- co-signer (who authorises it) and the values it was given (the sale, the form, the total).
    IF NEW.co_signature_id IS NOT NULL THEN
      SELECT * INTO q FROM public.co_signature_use(NEW.tenant_id, NEW.co_signature_id);
      IF NOT FOUND OR q.purpose IS DISTINCT FROM 'CREDIT_NOTE' OR q.requester_id IS DISTINCT FROM NEW.created_by
         OR q.cosigner_id IS DISTINCT FROM NEW.authorised_by OR q.used_document_type IS DISTINCT FROM 'SALE_NOTE'
         OR q.used_document_id IS DISTINCT FROM NEW.id OR q.bound->>'saleId' IS DISTINCT FROM NEW.sale_id::text
         OR q.bound->>'refundForm' IS DISTINCT FROM NEW.refund_form OR (q.bound->>'total')::bigint IS DISTINCT FROM NEW.total THEN
        RAISE EXCEPTION 'sale_note %: its co-signature is a CREDIT_NOTE proof of its requester, used for it by who authorises it, for its sale, form and total (BR-SAL-042, BR-AUTH-011)',
          OLD.number USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    -- Slice 15d stage 5 (BR-SAL-041): a debit note has no returns account; it debits its customer's own receivables account, else the
    -- RECEIVABLES role's, and credits the IVA to the IVA debit account (its sales credits are proved copies, sale_note_debit_agrees).
    IF NEW.type = 'NDV' THEN
      IF NEW.returns_account_id IS NOT NULL
         OR NEW.receivable_account_id IS DISTINCT FROM coalesce(
              (SELECT c.receivables_account_id FROM public.customer c WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.customer_id),
              (SELECT s.account_id FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.role = 'RECEIVABLES'))
         OR (NEW.vat > 0 AND NOT EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.role = 'VAT_DEBIT'
                                          AND s.account_id = NEW.vat_account_id)) THEN
        RAISE EXCEPTION 'sale_note %: a debit note debits its customer''s receivables account and credits the IVA debit account (BR-SAL-041)',
          OLD.number USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NOT EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.role = 'SALES_RETURNS'
                    AND s.account_id = NEW.returns_account_id)
       OR (NEW.vat > 0 AND NOT EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.role = 'VAT_DEBIT'
                                        AND s.account_id = NEW.vat_account_id)) THEN
      RAISE EXCEPTION 'sale_note %: its returns and IVA accounts are those the system roles name (BR-SAL-038)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'RECHAZADA' THEN
    own := queue || trace || ARRAY['status', 'rejection_reason'];
    IF r.status <> 'REJECTED' OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'REJECT'
            AND actor_id IS NOT DISTINCT FROM NEW.updated_by AND reason = NEW.rejection_reason) THEN
      RAISE EXCEPTION 'sale_note %: RECHAZADA only with its round rejected by the updater, with the same reason (BR-SAL-002)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'RETIRADA' THEN
    own := queue || trace || ARRAY['status'];
    -- Amendment 5 of ADR-0017 as extended: the requester withdraws their own pending note.
    IF r.status <> 'WITHDRAWN' OR NEW.updated_by IS DISTINCT FROM NEW.created_by OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'WITHDRAW'
            AND actor_id IS NOT DISTINCT FROM NEW.created_by) THEN
      RAISE EXCEPTION 'sale_note %: RETIRADA only with its round withdrawn by its requester (BR-SAL-002)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'AUTORIZADA' AND OLD.fel_status = 'PENDIENTE' AND NEW.fel_status = 'CERTIFICADO' THEN
    -- The certifier's authorisation (ADR-0018): the DTE's fields and the day it is booked.
    own := queue || trace || ARRAY['fel_status', 'fel_uuid', 'fel_series', 'fel_number', 'fel_certified_at', 'book_date'];
    -- ADR-0023 amendment 3, as the sale's: booked on its entry's date while that month is open, else in a later month.
    SELECT e.entry_date, p.status INTO entry_on, entry_period
      FROM public.journal_entry e
      JOIN public.accounting_period p ON p.tenant_id = e.tenant_id AND p.id = e.period_id
     WHERE e.tenant_id = NEW.tenant_id AND e.id = NEW.entry_id
       FOR SHARE OF p;
    IF NEW.book_date IS NULL OR entry_on IS NULL OR entry_period IS NULL
       OR (entry_period = 'OPEN' AND NEW.book_date <> entry_on)
       OR (entry_period <> 'OPEN' AND NEW.book_date < (date_trunc('month', entry_on::timestamp) + interval '1 month')::date) THEN
      RAISE EXCEPTION 'sale_note %: a DTE is booked on its entry''s date while that month is open, else in a later month (ADR-0023)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'ANULADA' AND OLD.fel_status = 'PENDIENTE' AND NEW.fel_status = 'RECHAZADO' THEN
    -- The certifier's rejection cancels the note, by the system (BR-SAL-043).
    own := queue || trace || ARRAY['status', 'fel_status', 'fel_reject_code', 'void_reason', 'voided_at', 'voided_by', 'stock_kept'];
  ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'AUTORIZADA' AND OLD.fel_status = 'CERTIFICADO'
        AND NEW.fel_status = 'ANULACION_PENDIENTE' THEN
    own := queue || trace || ARRAY['fel_status', 'void_reason', 'void_requested_at', 'void_requested_by'];
    -- BR-APR-007: neither the requester nor the authoriser cancels it.
    IF NEW.void_requested_by IS DISTINCT FROM NEW.updated_by OR NEW.void_requested_by = NEW.created_by
       OR NEW.void_requested_by IS NOT DISTINCT FROM NEW.authorised_by THEN
      RAISE EXCEPTION 'sale_note %: cancelled by a person who neither requested nor authorised it (BR-SAL-043, BR-APR-007)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'AUTORIZADA' AND OLD.fel_status = 'ANULACION_PENDIENTE'
        AND NEW.fel_status = 'CERTIFICADO' THEN
    -- The certifier refused the cancellation: the note stands.
    own := queue || trace || ARRAY['fel_status', 'fel_cancel_refusal_code', 'void_reason', 'void_requested_at', 'void_requested_by'];
    IF NEW.fel_cancel_refusal_code IS NULL THEN
      RAISE EXCEPTION 'sale_note %: a refused cancellation keeps the certifier''s code (BR-SAL-043)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'ANULADA' AND OLD.fel_status = 'ANULACION_PENDIENTE' AND NEW.fel_status = 'ANULADO' THEN
    own := queue || trace || ARRAY['status', 'fel_status', 'fel_cancelled_at', 'voided_at', 'voided_by', 'stock_kept'];
    IF NEW.voided_by IS DISTINCT FROM OLD.void_requested_by THEN
      RAISE EXCEPTION 'sale_note %: the cancellation is done for the person who asked it (BR-SAL-043)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'sale_note %: % / % to % / % is not a change of BR-SAL-002', OLD.number, OLD.status, OLD.fel_status, NEW.status,
      NEW.fel_status USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'sale_note %: only the decision''s columns change (BR-SAL-002)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'sale_note %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;


-- sale_note_check, from V20261213100000 (its only text)
CREATE OR REPLACE FUNCTION sale_note_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'sale_note_line' THEN
    PERFORM public.sale_note_lines_agree(NEW.tenant_id, NEW.note_id);
    RETURN NULL;
  END IF;
  PERFORM public.sale_note_lines_agree(NEW.tenant_id, NEW.id);
  PERFORM public.sale_note_entry_agrees(NEW.tenant_id, NEW.id);
  -- Slice 15d stage 5 (BR-SAL-041): a debit note is a receivable document of its own, held by what is applied to it.
  IF NEW.type = 'NDV' THEN
    PERFORM public.sale_note_holds(NEW.tenant_id, NEW.id);
    RETURN NULL;
  END IF;
  IF NEW.status = 'AUTORIZADA' AND (TG_OP = 'INSERT' OR OLD.status <> 'AUTORIZADA') THEN
    -- The sale's sums, then what holds its balance (receipts, abonos and now the notes). The application locks the sale before the customer;
    -- the order is the application's, a direct writer must keep it.
    PERFORM public.sale_note_caps(NEW.tenant_id, NEW.sale_id);
    PERFORM public.sale_receipts_hold(NEW.tenant_id, NEW.sale_id);
  END IF;
  RETURN NULL;
END
$$;


-- receipt_applications_agree, receipt_check, receipt_entry_agrees, from V20261213010100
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
                    -- 15d (BR-SAL-041): a debit note of the customer, dated on or before the receipt.
                    WHEN 'SALE_NOTE' THEN t.customer_id = r.customer_id AND t.type = 'NDV' AND t.note_date <= r.receipt_date
                    ELSE c.customer_id = r.customer_id AND c.kind = 'CARGO' AND c.note_date <= r.receipt_date END) AS theirs,
         bool_and(x.vat_certificate_date IS NULL
                  OR (x.vat_certificate_date >= s.sale_date AND x.vat_certificate_date <= r.receipt_date)) AS dated
    INTO a
    FROM public.receipt_application x
    LEFT JOIN public.sale s ON s.tenant_id = x.tenant_id AND s.id = x.sale_id
    LEFT JOIN public.customer_note c ON c.tenant_id = x.tenant_id AND c.id = x.customer_note_id
    LEFT JOIN public.sale_note t ON t.tenant_id = x.tenant_id AND t.id = x.sale_note_id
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
    ELSIF NEW.sale_note_id IS NOT NULL THEN
      PERFORM public.sale_note_holds(NEW.tenant_id, NEW.sale_note_id);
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
  -- first, then cargos, each in id order, as the application locks them). 15d: the debit notes come before the sales, as the
  -- application locks them (a receipt takes its debit notes first, UC-SAL-037, lock order).
  IF TG_OP = 'UPDATE' AND OLD.status = 'DEVUELTO' AND NEW.status = 'CONTABILIZADO' THEN
    FOR a IN SELECT x.sale_note_id FROM public.receipt_application x
              WHERE x.tenant_id = NEW.tenant_id AND x.receipt_id = NEW.id AND x.sale_note_id IS NOT NULL
              ORDER BY x.sale_note_id LOOP
      PERFORM public.sale_note_holds(NEW.tenant_id, a.sale_note_id);
    END LOOP;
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
            -- 15c (BR-JRN-016 widened): the target's line 1, a sale's, a cargo's or (15d) a debit note's.
            OR EXISTS (
              SELECT 1 FROM public.receipt_application x
                LEFT JOIN public.sale s ON s.tenant_id = x.tenant_id AND s.id = x.sale_id
                LEFT JOIN public.customer_note c ON c.tenant_id = x.tenant_id AND c.id = x.customer_note_id
                LEFT JOIN public.sale_note t ON t.tenant_id = x.tenant_id AND t.id = x.sale_note_id
                JOIN public.journal_entry_line sl ON sl.tenant_id = x.tenant_id AND sl.entry_id = coalesce(s.entry_id, c.entry_id, t.entry_id)
                                                 AND sl.line_no = 1
               WHERE x.tenant_id = r.tenant_id AND x.receipt_id = r.id AND x.line_no = l.line_no - 1 - w
                 AND l.credit = x.amount AND l.debit = 0 AND sl.debit >= x.amount
                 AND sl.account_id = coalesce(s.debit_account_id, c.receivable_account_id, t.receivable_account_id)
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


-- customer_balance_write and customer_balance_drift, from V20261213650100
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
      -- 15d stage 5: an authorised debit note adds.
      SELECT t.customer_id, t.total FROM public.sale_note t
       WHERE t.tenant_id = public.app_current_tenant() AND t.type = 'NDV' AND t.status = 'AUTORIZADA'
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


GRANT EXECUTE ON FUNCTION sale_note_holds(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION sale_note_debit_agrees(uuid, uuid) TO bba_app;
