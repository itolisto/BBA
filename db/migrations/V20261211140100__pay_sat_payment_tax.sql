-- Other taxes paid to SAT (slice 14h, 2026-12-11; gap G-13; N-9 b, provisional). Owning module: purchasing. Implements: UC-PAY-020
-- as revised (the kind IMPUESTO: one tax type, one month, a typed amount, the debit on the type's role account or another tax role's
-- account the preparer chose), UC-PAY-018, UC-PAY-019, UC-PAY-021..024 as revised (every kind); BR-PAY-030 (new), BR-PAY-027 as
-- revised, BR-TAX-026 (the tax payment types, a dated list in code), BR-JRN-014.
--
-- 1. sat_payment: sat_payment_kind_ck (V20261210100500, its only definition) restated with IMPUESTO; slice 16 adds DUCA. New
--    tax_type, required exactly with IMPUESTO (sat_payment_tax_type_ck: the types of tax.api.TaxPaymentTypes, all from 2026-01-01;
--    ISR on salaries waits for payroll, slice 20g, and DAI is 16's DUCA); an IMPUESTO payment has exactly one line
--    (sat_payment_kind_tax_ck). period_month stays required for every kind. The guard (sat_payment_guard, V20261210100500, unchanged:
--    V20261211130100 names it in a comment only) already freezes the new column with every other one.
-- 2. sat_payment_line: new line_kind (RETENCION, IMPUESTO; slice 16 adds DUCA with its source), withholding_id nullable and required
--    for RETENCION only, new account_id required for IMPUESTO only (sat_payment_line_shape_ck), with its foreign key to the chart and
--    an index for it. line_kind keeps its default RETENCION, so the existing lines take it without an update (sat_payment_line_guard
--    refuses every update) and no FORCE is lifted.
-- 3. sat_payment_lines_agree (V20261210100500's text) rewritten: every line is of its payment's kind (RETENCION for ISR_RETENCIONES,
--    IMPUESTO for IMPUESTO); the withholding checks read the RETENCION lines only, as the inner join already did.
-- 4. sat_payment_tax_line_agrees (new): an IMPUESTO line is the one line of an IMPUESTO payment (no payment-side check re-reads a
--    line inserted after its payment), and its account is named, when the line is inserted, by one of the six tax roles
--    of BR-TAX-026 (VAT_DEBIT, ISR_PAYABLE, ISR_ANNUAL_PAYABLE, ISR_PREPAYMENT, ISO_PAYABLE, VAT_SPECIAL_WITHHELD; never ISR_WITHHELD,
--    whose account only withholdings clear). Lines are written once, so it never runs again: a later change of a role does not block
--    the payment's approval or void (17-rest's IDP precedent). The application refuses the same first (PAY_SAT_ACCOUNT_NOT_ALLOWED).
-- 5. sat_payment_check (V20261210100500's text) restated: a line's insert checks its withholding (RETENCION) or its account
--    (IMPUESTO); before, it called sat_payment_withholding_agrees with the line's withholding, which an IMPUESTO line does not have.
-- 6. sat_payment_entry_agrees (V20261210100500's text) rewritten: one debit line per distinct account of the lines (the withholding's
--    account for a RETENCION line, the line's own stored account for an IMPUESTO line, never the role's live account), each with the
--    sum of its lines, then the bank's credit of the total; the document's date, origin, type and the bank account's mark as before.
--
-- A new tax type or tax role (payroll's ISR on salaries, slice 20g) restates sat_payment_tax_type_ck and sat_payment_tax_line_agrees
-- from this file's text, with tax.api.TaxPaymentTypes; TC-PAY-026-04 compares the three.
--
-- Lock order unchanged for ISR_RETENCIONES. An IMPUESTO payment names no withholding: prepare locks the bank account FOR SHARE, the
-- registry's row when it carries a reference, then the PSA counter; approve, reject and void lock the payment, then (approve) the bank
-- account (markUsed) and the posting, (void) the void of the entry.
--
-- sat_payment and sat_payment_line hold a handful of rows per company: each ALTER takes an ACCESS EXCLUSIVE lock until the migration
-- commits. The checks are added NOT VALID and validated (every existing row passes: ISR_RETENCIONES with no tax type, RETENCION lines
-- with their withholding); validation reads the tables without RLS, so no FORCE is lifted.

-- ---- 1. sat_payment ----------------------------------------------------------------------------------------------------------------

ALTER TABLE sat_payment DROP CONSTRAINT sat_payment_kind_ck;
ALTER TABLE sat_payment ADD CONSTRAINT sat_payment_kind_ck CHECK (kind IN ('ISR_RETENCIONES', 'IMPUESTO')) NOT VALID;
ALTER TABLE sat_payment VALIDATE CONSTRAINT sat_payment_kind_ck;

ALTER TABLE sat_payment ADD COLUMN tax_type text COLLATE "C" CONSTRAINT sat_payment_tax_type_ck
  CHECK (tax_type IN ('IVA', 'ISR_PAGAR', 'ISR_ANUAL', 'ISR_TRIMESTRAL', 'ISO', 'IVA_FACTURAS_ESPECIALES'));
ALTER TABLE sat_payment ADD CONSTRAINT sat_payment_kind_tax_ck CHECK (
  (kind = 'IMPUESTO') = (tax_type IS NOT NULL) AND (kind <> 'IMPUESTO' OR line_count = 1)) NOT VALID;
ALTER TABLE sat_payment VALIDATE CONSTRAINT sat_payment_kind_tax_ck;

-- UC-PAY-020 writes the tax type at the insert; nothing updates it.
GRANT INSERT (tax_type) ON sat_payment TO bba_app;

-- ---- 2. sat_payment_line -----------------------------------------------------------------------------------------------------------

ALTER TABLE sat_payment_line ADD COLUMN line_kind text NOT NULL DEFAULT 'RETENCION'
  CONSTRAINT sat_payment_line_kind_ck CHECK (line_kind IN ('RETENCION', 'IMPUESTO'));
ALTER TABLE sat_payment_line ALTER COLUMN withholding_id DROP NOT NULL;
-- BR-PAY-030: the account an IMPUESTO line's payment debits, chosen at the preparation.
ALTER TABLE sat_payment_line ADD COLUMN account_id uuid;
ALTER TABLE sat_payment_line ADD CONSTRAINT sat_payment_line_shape_ck CHECK (
  (line_kind = 'RETENCION') = (withholding_id IS NOT NULL) AND (line_kind = 'IMPUESTO') = (account_id IS NOT NULL)) NOT VALID;
ALTER TABLE sat_payment_line VALIDATE CONSTRAINT sat_payment_line_shape_ck;
ALTER TABLE sat_payment_line ADD CONSTRAINT sat_payment_line_account_fk
  FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id);
-- The account foreign key's index (an account's deletion or key change looks its lines up); only IMPUESTO lines carry one.
CREATE INDEX sat_payment_line_account_idx ON sat_payment_line (tenant_id, account_id) WHERE account_id IS NOT NULL;

-- ---- 3. the lines agree with their payment -----------------------------------------------------------------------------------------

-- The lines, the total and the withholdings (BR-PAY-027, BR-PAY-030): 1 to line_count lines numbered 1..line_count, the total their
-- sum, every line of its payment's kind, each RETENCION line's withholding of the payment's month, dated on or before the payment
-- date, of the amount copied, and where the payment's state puts it. Set-based: it runs once per payment.
CREATE OR REPLACE FUNCTION sat_payment_lines_agree(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p  record;
  s  record;
BEGIN
  SELECT * INTO p FROM public.sat_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sat_payment_line: its payment % does not exist', p_payment USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, coalesce(max(line_no), 0) AS hi, coalesce(sum(amount), 0) AS total INTO s
    FROM public.sat_payment_line WHERE tenant_id = p.tenant_id AND payment_id = p.id;
  IF s.n <> p.line_count OR s.hi <> s.n THEN
    RAISE EXCEPTION 'sat_payment %: % lines, numbered up to %, but line_count is % (BR-PAY-027)', p.number, s.n, s.hi, p.line_count
      USING ERRCODE = 'check_violation';
  END IF;
  IF s.total <> p.total THEN
    RAISE EXCEPTION 'sat_payment %: its total is not its lines'' sum (BR-PAY-027)', p.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-030: a payment of withholdings has RETENCION lines only, a payment of a tax its one IMPUESTO line.
  IF EXISTS (SELECT 1 FROM public.sat_payment_line l
              WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id
                AND l.line_kind <> CASE p.kind WHEN 'IMPUESTO' THEN 'IMPUESTO' ELSE 'RETENCION' END) THEN
    RAISE EXCEPTION 'sat_payment %: every line is of its payment''s kind % (BR-PAY-030)', p.number, p.kind
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       SELECT 1 FROM public.sat_payment_line l
         JOIN public.isr_withholding w ON w.tenant_id = l.tenant_id AND w.id = l.withholding_id
        WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id
          AND NOT (w.amount = l.amount AND w.period_month = p.period_month AND w.withholding_date <= p.payment_date
                   AND CASE p.status
                         WHEN 'PENDIENTE_APROBACION' THEN w.status = 'EN_PAGO_SAT' AND w.sat_payment_id = p.id
                         WHEN 'CONTABILIZADO' THEN w.status = 'PAGADA_SAT' AND w.sat_payment_id = p.id
                         ELSE w.sat_payment_id IS DISTINCT FROM p.id
                       END)) THEN
    RAISE EXCEPTION 'sat_payment %: each line is a withholding of its month and amount, dated on or before the payment, in the state its payment puts it in (BR-PAY-027, BR-PAY-005)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')
     AND EXISTS (SELECT 1 FROM public.isr_withholding w
                  WHERE w.tenant_id = p.tenant_id AND w.sat_payment_id = p.id
                    AND NOT EXISTS (SELECT 1 FROM public.sat_payment_line l
                                     WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id AND l.withholding_id = w.id)) THEN
    RAISE EXCEPTION 'sat_payment %: a withholding names it without being one of its lines (BR-PAY-005)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- ---- 4. an IMPUESTO line's account -------------------------------------------------------------------------------------------------

-- BR-PAY-030, BR-TAX-026: the IMPUESTO line [p_line_no] of [p_payment] is a line of an IMPUESTO payment within its line_count (so a
-- line added later to a payment, which no payment-side check re-reads, is refused too), and its account is named, now, by one of the
-- six tax roles. Run once, by the line's insert (lines are never updated).
CREATE FUNCTION sat_payment_tax_line_agrees(p_tenant uuid, p_payment uuid, p_line_no integer) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (
       SELECT 1 FROM public.sat_payment_line l
         JOIN public.sat_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
        WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment AND l.line_no = p_line_no AND l.line_kind = 'IMPUESTO'
          AND p.kind = 'IMPUESTO' AND l.line_no <= p.line_count) THEN
    RAISE EXCEPTION 'sat_payment_line: a tax line is the one line of a payment of another tax (BR-PAY-030)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.sat_payment_line l
         JOIN public.system_account s ON s.tenant_id = l.tenant_id AND s.account_id = l.account_id
        WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment AND l.line_no = p_line_no AND l.line_kind = 'IMPUESTO'
          AND s.role IN ('VAT_DEBIT', 'ISR_PAYABLE', 'ISR_ANNUAL_PAYABLE', 'ISR_PREPAYMENT', 'ISO_PAYABLE', 'VAT_SPECIAL_WITHHELD')) THEN
    RAISE EXCEPTION 'sat_payment_line: a tax line debits an account one of the tax roles names (BR-PAY-030, BR-TAX-026)'
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- ---- 5. the check's dispatch -------------------------------------------------------------------------------------------------------

-- A payment's insert or change checks its lines and its entry; a line's insert checks its own withholding or its own account.
CREATE OR REPLACE FUNCTION sat_payment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'sat_payment_line' THEN
    IF NEW.line_kind = 'RETENCION' THEN
      PERFORM public.sat_payment_withholding_agrees(NEW.tenant_id, NEW.payment_id, NEW.withholding_id);
    ELSE
      PERFORM public.sat_payment_tax_line_agrees(NEW.tenant_id, NEW.payment_id, NEW.line_no);
    END IF;
    RETURN NULL;
  END IF;
  PERFORM public.sat_payment_lines_agree(NEW.tenant_id, NEW.id);
  PERFORM public.sat_payment_entry_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

-- ---- 6. the payment and its entry --------------------------------------------------------------------------------------------------

-- The payment and its entry (BR-PAY-027, BR-PAY-030, BR-PAY-018, BR-JRN-014): a pending or rejected payment has no entry; a posted or
-- voided one has its own, of its date and total, posted while it is posted and voided once annulled, with one debit line per account
-- of its lines (a RETENCION line's withholding's account, an IMPUESTO line's own account; the sum of their amounts, no dimension) and,
-- last, the credit of the total on the bank's ledger account (no dimension). Its bank account has movements and still names that
-- ledger account (BR-TRE-008).
CREATE OR REPLACE FUNCTION sat_payment_entry_agrees(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p  record;
  g  integer;
BEGIN
  SELECT * INTO p FROM public.sat_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sat_payment %: an entry of a payment to SAT needs its payment (BR-JRN-014)', p_payment
      USING ERRCODE = 'check_violation';
  END IF;
  IF p.status IN ('PENDIENTE_APROBACION', 'RECHAZADO') THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = p.tenant_id AND e.document_type = 'SAT_PAYMENT' AND e.document_id = p.id) THEN
      RAISE EXCEPTION 'sat_payment %: a % payment has no entry (BR-PAY-027)', p.number, p.status USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  SELECT count(DISTINCT coalesce(l.account_id, w.account_id)) INTO g
    FROM public.sat_payment_line l
    LEFT JOIN public.isr_withholding w ON w.tenant_id = l.tenant_id AND w.id = l.withholding_id
   WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = p.tenant_id AND e.id = p.entry_id AND e.origin = 'PURCHASING' AND e.type = 'EG'
          AND e.document_type = 'SAT_PAYMENT' AND e.document_id = p.id AND e.document_purpose = 'MAIN'
          AND e.document_date = p.payment_date AND e.total = p.total AND e.reference = p.number
          AND e.line_count = g + 1
          AND e.status = CASE p.status WHEN 'CONTABILIZADO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'sat_payment %: its entry must be its own, of its date and total, posted while it is posted and voided once it is annulled (BR-JRN-014, BR-PAY-027)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = p.tenant_id AND l.entry_id = p.entry_id) <> g + 1
     OR (SELECT count(DISTINCT l.account_id) FROM public.journal_entry_line l
          WHERE l.tenant_id = p.tenant_id AND l.entry_id = p.entry_id AND l.line_no <= g) <> g THEN
    RAISE EXCEPTION 'sat_payment %: its entry has one debit line per account of its lines and the bank''s credit last (BR-PAY-027, BR-PAY-030)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = p.tenant_id AND l.entry_id = p.entry_id
          AND NOT (
            (l.line_no = g + 1 AND l.debit = 0 AND l.credit = p.total AND l.account_id = p.bank_ledger_account_id
             AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR (l.line_no <= g AND l.credit = 0 AND l.debit > 0
                AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL
                AND l.debit = coalesce((SELECT sum(sl.amount) FROM public.sat_payment_line sl
                                          LEFT JOIN public.isr_withholding w ON w.tenant_id = sl.tenant_id AND w.id = sl.withholding_id
                                         WHERE sl.tenant_id = p.tenant_id AND sl.payment_id = p.id
                                           AND coalesce(sl.account_id, w.account_id) = l.account_id),
                                       -1)))) THEN
    RAISE EXCEPTION 'sat_payment %: each debit of its entry is the sum of the lines of one account and its last line credits the bank''s ledger account for the total, with no dimension (BR-PAY-027, BR-PAY-030)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                  WHERE b.tenant_id = p.tenant_id AND b.id = p.bank_account_id AND b.has_movements
                    AND b.ledger_account_id = p.bank_ledger_account_id) THEN
    RAISE EXCEPTION 'sat_payment %: its bank account is marked as having movements and still names the account it credited (BR-TRE-008)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- Called by the trigger function above, which runs as the application role (the others keep their grants through CREATE OR REPLACE).
GRANT EXECUTE ON FUNCTION sat_payment_tax_line_agrees(uuid, uuid, integer) TO bba_app;
