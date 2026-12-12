-- Adjustment lines, the payment settings and the destination bank, slice 14b-5 (2026-12-12; gap G-16; B1, c-49 a, c-83 b, c-30 a,
-- decisions 4 and 5 of the 14-rest list, taken under the user's standing decision of 2026-12-11). Owning modules: purchasing (the
-- payment, its lines, payment_setting), treasury (bank_account.bank_code), partners (supplier.bank_code). Implements: UC-PAY-006..009
-- as revised (a payment's lines by kind, `adjustments[]`, the methods and the destination bank), UC-PAY-038, UC-PAY-039 (the payment
-- settings), UC-TRE-003, UC-TRE-004, UC-SUP-003, UC-SUP-004 as revised (the bank chosen from the list); BR-PAY-042, BR-PAY-043,
-- BR-PAY-006 and BR-PAY-018 as revised, BR-SUP-001 as widened (the bank code is a bank detail).
--
-- 1. bank_account.bank_code and supplier.bank_code: a code of org.api.BankInstitutions (null until set; employee.bank_code exists since
--    V20261211120000). bank_code_of(text) is the migration's one-time normaliser (upper case, unaccented, the non-alphanumerics gone,
--    V231 bankNorm115) used by the backfill below, which runs with FORCE lifted and the two guards disabled by name for that one
--    statement each (db/CLAUDE.md, "Tenancy and data types"): it changes no approval round and bumps no version, as it reads the name
--    the row already has and sets nothing a person typed (BR-SUP-001 as widened).
-- 2. supplier_payment_line gains the kind AJUSTE (BR-PAY-043): account_id, side (DEBITO, CREDITO), description (5 to 200) and the
--    four dimensions; an AJUSTE line names no invoice and no advance and withholds nothing; the other kinds carry none of the six.
--    Line numbers and the payment's line_count go up to 100 (every kind), at most 30 of them AJUSTE (supplier_payment_lines_agree).
-- 3. supplier_payment_lines_agree (live text: V20261211160200) restated whole: bank_amount = APLICACION lines - ISR + ANTICIPO lines +
--    AJUSTE debits - AJUSTE credits (BR-PAY-018, BR-PAY-043); the lines in order (APLICACION and ANTICIPO, then AJUSTE debits, then
--    AJUSTE credits), at least one line that is not an AJUSTE, at most 30 AJUSTE.
-- 4. supplier_payment_entry_agrees (live text: V20261211180000) restated whole: debits first (line n of the entry is payment line n
--    for every line that is not a credit adjustment), then the ISR credits at D + r (D = the payment's debit lines), then the credit
--    adjustments at their line number + k (k = lines with ISR), the bank last. An AJUSTE line copies nothing: its entry line is
--    pinned to the payment line's account and dimensions. The entry's total is the payment's total plus its advances plus the
--    adjustment debits.
-- 5. The ledger exempts every debit of a SUPPLIER_PAYMENT entry from the active and the required-dimension checks (BR-JRN-015, meant
--    for copied lines), so an AJUSTE debit is proved here, as advance_guard proves an advance's account (BR-PAY-018 as revised, db-
--    reviewer 2026-12-11 W1): supplier_payment_adjustment_line_tg checks each AJUSTE line at its insert, and
--    supplier_payment_adjustment_guard_tg at the payment's approval (PENDIENTE_APROBACION to CONTABILIZADO only, so a later
--    deactivation never blocks a void), both through supplier_payment_adjustment_proof: an active posting account that no bank account
--    and no system role holds, carrying the dimensions it requires, each dimension value active and read FOR SHARE. The company's
--    excluded prefixes (item 7) are proved by the application only. (db-reviewer 2026-12-12: the guard trigger sorts before
--    supplier_payment_guard_tg; both are read-only for this transition, so the order does not matter.)
-- 6. supplier_payment_insert_check (live text: V20261211130100) restated whole: TRANSFERENCIA is refused on an insert (it stays on rows
--    written before, and in the method check), BR-PAY-042.
-- 7. payment_setting (purchasing, one row per company, created by its first change, no row meaning the default and version 0, as
--    cash_setting): the account groups an adjustment may not use (code prefixes; c-49 a's default 111, 112, 113, 211, 221, 231).
--
-- No new definer function. RLS and FORCE on payment_setting as every table.

-- ---- 1. the bank code -------------------------------------------------------------------------------------------------------------

ALTER TABLE bank_account ADD COLUMN bank_code text CONSTRAINT bank_account_bank_code_ck CHECK (bank_code ~ '^[A-Z0-9_]{2,20}$');
ALTER TABLE supplier ADD COLUMN bank_code text CONSTRAINT supplier_bank_code_ck CHECK (bank_code ~ '^[A-Z0-9_]{2,20}$');
GRANT INSERT (bank_code) ON bank_account TO bba_app;
GRANT UPDATE (bank_code) ON bank_account TO bba_app;
GRANT INSERT (bank_code) ON supplier TO bba_app;
GRANT UPDATE (bank_code) ON supplier TO bba_app;

-- The name as V231's bankNorm115 reads it, then the code of the institution it names (provisional list: the codes of
-- org.api.BankInstitutions; null for a name it does not know).
CREATE FUNCTION bank_code_of(p_name text) RETURNS text
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE
    WHEN n LIKE '%INDUSTRIAL%' OR n = 'BI' THEN 'BI'
    WHEN n LIKE '%BAC%' OR n LIKE '%CREDOMATIC%' THEN 'BAC'
    WHEN n LIKE '%GTCONTINENTAL%' OR n LIKE '%GYT%' OR n = 'GT' THEN 'GYT'
    WHEN n LIKE '%INTERNACIONAL%' THEN 'INTERNACIONAL'
    WHEN n LIKE '%BANRURAL%' OR n LIKE '%DESARROLLORURAL%' THEN 'BANRURAL'
    WHEN n LIKE '%BANTRAB%' OR n LIKE '%TRABAJADOR%' THEN 'BANTRAB'
    WHEN n LIKE '%PROMERICA%' THEN 'PROMERICA'
    WHEN n LIKE '%AGROMERCANTIL%' THEN 'AGROMERCANTIL'
    WHEN n LIKE '%VIVIBANCO%' THEN 'VIVIBANCO'
    WHEN n LIKE '%CITIBANK%' THEN 'CITIBANK'
    WHEN n LIKE '%INTERBANCO%' THEN 'INTERBANCO'
    WHEN n LIKE '%AZTECA%' THEN 'AZTECA'
    ELSE NULL
  END
  FROM (SELECT regexp_replace(upper(translate(coalesce(p_name, ''), 'ÁÉÍÓÚÜáéíóúüÑñ', 'AEIOUUaeiouuNn')),
                              '\mS\.?\s*A\.?\M|[^A-Z0-9]', '', 'g') AS n) x
$$;

ALTER TABLE bank_account NO FORCE ROW LEVEL SECURITY;
ALTER TABLE bank_account DISABLE TRIGGER bank_account_guard_tg;
UPDATE bank_account SET bank_code = bank_code_of(bank_name) WHERE bank_code IS NULL;
ALTER TABLE bank_account ENABLE TRIGGER bank_account_guard_tg;
ALTER TABLE bank_account FORCE ROW LEVEL SECURITY;

ALTER TABLE supplier NO FORCE ROW LEVEL SECURITY;
ALTER TABLE supplier DISABLE TRIGGER supplier_guard_tg;
UPDATE supplier SET bank_code = bank_code_of(bank_name) WHERE bank_code IS NULL AND bank_name IS NOT NULL;
ALTER TABLE supplier ENABLE TRIGGER supplier_guard_tg;
ALTER TABLE supplier FORCE ROW LEVEL SECURITY;

DROP FUNCTION bank_code_of(text);

-- ---- 2. the payment's line kinds --------------------------------------------------------------------------------------------------

ALTER TABLE supplier_payment DROP CONSTRAINT supplier_payment_line_count_ck;
ALTER TABLE supplier_payment ADD CONSTRAINT supplier_payment_line_count_ck CHECK (line_count BETWEEN 1 AND 100) NOT VALID;
ALTER TABLE supplier_payment VALIDATE CONSTRAINT supplier_payment_line_count_ck;
ALTER TABLE supplier_payment_line DROP CONSTRAINT supplier_payment_line_no_ck;
ALTER TABLE supplier_payment_line ADD CONSTRAINT supplier_payment_line_no_ck CHECK (line_no BETWEEN 1 AND 100) NOT VALID;
ALTER TABLE supplier_payment_line VALIDATE CONSTRAINT supplier_payment_line_no_ck;

ALTER TABLE supplier_payment_line DROP CONSTRAINT supplier_payment_line_kind_ck;
ALTER TABLE supplier_payment_line DROP CONSTRAINT supplier_payment_line_target_ck;
ALTER TABLE supplier_payment_line
  ADD COLUMN account_id       uuid,
  ADD COLUMN side             text CONSTRAINT supplier_payment_line_side_ck CHECK (side IN ('DEBITO', 'CREDITO')),
  ADD COLUMN description      text CONSTRAINT supplier_payment_line_description_ck
                                CHECK (btrim(description) = description AND char_length(description) BETWEEN 5 AND 200
                                       AND description !~ '[\x01-\x1f\x7f-\x9f]'),
  ADD COLUMN branch_id        uuid,
  ADD COLUMN cost_center_id   uuid,
  ADD COLUMN business_line_id uuid,
  ADD COLUMN project_id       uuid,
  ADD CONSTRAINT supplier_payment_line_kind_ck CHECK (kind IN ('APLICACION', 'ANTICIPO', 'AJUSTE')) NOT VALID,
  ADD CONSTRAINT supplier_payment_line_target_ck CHECK (
    (kind = 'APLICACION' AND invoice_id IS NOT NULL AND advance_id IS NULL
       AND account_id IS NULL AND side IS NULL AND description IS NULL
       AND branch_id IS NULL AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL)
    OR (kind = 'ANTICIPO' AND advance_id IS NOT NULL AND invoice_id IS NULL AND isr_suggested = 0 AND isr_amount = 0
       AND account_id IS NULL AND side IS NULL AND description IS NULL
       AND branch_id IS NULL AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL)
    OR (kind = 'AJUSTE' AND invoice_id IS NULL AND advance_id IS NULL AND isr_suggested = 0 AND isr_amount = 0
       AND account_id IS NOT NULL AND side IS NOT NULL AND description IS NOT NULL)) NOT VALID,
  ADD CONSTRAINT supplier_payment_line_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id),
  ADD CONSTRAINT supplier_payment_line_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  ADD CONSTRAINT supplier_payment_line_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  ADD CONSTRAINT supplier_payment_line_business_line_fk FOREIGN KEY (tenant_id, business_line_id)
    REFERENCES business_line (tenant_id, id),
  ADD CONSTRAINT supplier_payment_line_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id);
ALTER TABLE supplier_payment_line VALIDATE CONSTRAINT supplier_payment_line_kind_ck;
ALTER TABLE supplier_payment_line VALIDATE CONSTRAINT supplier_payment_line_target_ck;

-- Every foreign key has its index (db/CLAUDE.md); partial, since only an AJUSTE line carries them.
CREATE INDEX supplier_payment_line_account_idx ON supplier_payment_line (tenant_id, account_id) WHERE account_id IS NOT NULL;
CREATE INDEX supplier_payment_line_branch_idx ON supplier_payment_line (tenant_id, branch_id) WHERE branch_id IS NOT NULL;
CREATE INDEX supplier_payment_line_cost_center_idx ON supplier_payment_line (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX supplier_payment_line_business_line_idx ON supplier_payment_line (tenant_id, business_line_id)
  WHERE business_line_id IS NOT NULL;
CREATE INDEX supplier_payment_line_project_idx ON supplier_payment_line (tenant_id, project_id) WHERE project_id IS NOT NULL;

GRANT INSERT (account_id, side, description, branch_id, cost_center_id, business_line_id, project_id) ON supplier_payment_line TO bba_app;

-- ---- 3. the lines and the amounts -------------------------------------------------------------------------------------------------

-- V20261211160200's definition with the AJUSTE lines: bank_amount adds the adjustment debits and takes the credits; the lines in the
-- order the entry needs; at most 30 adjustments and one line that is not one.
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
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'APLICACION'), 0) AS applied,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'ANTICIPO'), 0) AS advances,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'AJUSTE' AND l.side = 'DEBITO'), 0) AS adj_debits,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'AJUSTE' AND l.side = 'CREDITO'), 0) AS adj_credits,
         coalesce(sum(l.isr_amount), 0) AS isr,
         coalesce(bool_and(CASE l.kind
                             WHEN 'APLICACION' THEN i.supplier_id = p.supplier_id AND i.invoice_date <= p.payment_date
                             WHEN 'ANTICIPO' THEN a.supplier_id = p.supplier_id AND a.kind IN ('PROVEEDOR', 'IMPORTACION')
                                                  AND a.advance_date <= p.payment_date
                             ELSE true
                           END), false) AS theirs,
         coalesce(bool_and(l.kind <> 'APLICACION' OR i.isr_mode IS NOT NULL OR (l.isr_suggested = 0 AND l.isr_amount = 0)), false)
           AS isr_ok
    INTO s
    FROM public.supplier_payment_line l
    LEFT JOIN public.supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id
    LEFT JOIN public.advance a ON a.tenant_id = l.tenant_id AND a.id = l.advance_id
   WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment;
  IF s.n <> p.line_count OR s.hi IS DISTINCT FROM p.line_count::integer THEN
    RAISE EXCEPTION 'supplier_payment %: % lines, numbered up to %, but line_count is % (BR-PAY-006)', p.number, s.n, s.hi,
      p.line_count USING ERRCODE = 'check_violation';
  END IF;
  IF s.adjustments > 30 OR s.adjustments = s.n THEN
    RAISE EXCEPTION 'supplier_payment %: at most 30 adjustment lines, and a payment is not made of adjustments alone (BR-PAY-043)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- The entry's order: the lines that are not adjustments, then the adjustment debits, then the adjustment credits.
  IF EXISTS (
       SELECT 1 FROM (
         SELECT c.cls, lag(c.cls) OVER (ORDER BY c.line_no) AS prev
           FROM (SELECT l.line_no, CASE WHEN l.kind <> 'AJUSTE' THEN 0 WHEN l.side = 'DEBITO' THEN 1 ELSE 2 END AS cls
                   FROM public.supplier_payment_line l WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment) c) d
        WHERE d.prev > d.cls) THEN
    RAISE EXCEPTION 'supplier_payment %: the lines run by kind: invoices and advances, adjustment debits, adjustment credits (BR-PAY-043)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF s.applied <> p.total::numeric THEN
    RAISE EXCEPTION 'supplier_payment %: its total is not its lines'' sum (the APLICACION lines, BR-PAY-006)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF s.isr <> p.isr_total::numeric THEN
    RAISE EXCEPTION 'supplier_payment %: its isr_total is not its lines'' ISR (BR-PAY-026)', p.number USING ERRCODE = 'check_violation';
  END IF;
  IF p.bank_amount::numeric <> s.applied - s.isr + s.advances + s.adj_debits - s.adj_credits THEN
    RAISE EXCEPTION 'supplier_payment %: its bank amount is its total less the ISR plus its advances and adjustment debits less its adjustment credits (BR-PAY-018, BR-PAY-043, BR-PAY-045)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.isr_ok THEN
    RAISE EXCEPTION 'supplier_payment %: a line carries ISR only on an invoice with a withholding mode (BR-PAY-025)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.theirs THEN
    RAISE EXCEPTION 'supplier_payment %: each line pays an invoice of its supplier or an advance of it, dated on or before it (BR-PAY-006, BR-PAY-045)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- ---- 4. the payment's entry -------------------------------------------------------------------------------------------------------

-- V20261211180000's definition with the AJUSTE lines (the order above). D is the payment's debit lines (every line but the credit
-- adjustments); k the lines with ISR.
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
         count(*) FILTER (WHERE NOT (l.kind = 'AJUSTE' AND l.side = 'CREDITO'))
    INTO k, adv, adjd, dn
    FROM public.supplier_payment_line l WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = p.tenant_id AND e.id = p.entry_id AND e.origin = 'PURCHASING' AND e.type = 'EG'
          AND e.document_type = 'SUPPLIER_PAYMENT' AND e.document_id = p.id AND e.document_purpose = 'MAIN'
          AND e.document_date = p.payment_date AND e.total = p.total + adv + adjd AND e.reference = p.number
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
              -- The ISR credit: the r-th line with ISR credits its withholding's account at line D + r.
              SELECT 1 FROM (
                SELECT pl.line_no, pl.isr_amount, row_number() OVER (ORDER BY pl.line_no) AS r
                  FROM public.supplier_payment_line pl
                 WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.isr_amount > 0) x
                JOIN public.isr_withholding w ON w.tenant_id = p.tenant_id AND w.source_type = 'SUPPLIER_PAYMENT'
                                              AND w.source_id = p.id AND w.line_no = x.line_no
               WHERE l.line_no = dn + x.r AND l.debit = 0 AND l.credit = x.isr_amount AND l.account_id = w.account_id
                 AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL))) THEN
    RAISE EXCEPTION 'supplier_payment %: each debit of its entry copies the payables credit of the entry of the invoice it pays, debits its advance''s account or is its adjustment, each ISR withheld is credited to its withholding''s account, and its last line credits the bank''s ledger account for the bank amount (BR-JRN-015, BR-PAY-018, BR-PAY-043, BR-PAY-045)',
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

-- ---- 5. the adjustment's account --------------------------------------------------------------------------------------------------

-- The ledger exempts every debit of a supplier payment from the active and the required-dimension checks and from the locks on the
-- dimension values (BR-JRN-015) because each copies a credit line; an adjustment debit copies nothing, so it is proved here, as
-- advance_guard proves an advance's: an active posting account that no bank account and no system role names, the dimensions it
-- requires given, and every dimension value given active, read FOR SHARE in id order until the commit (as the ledger does). The
-- company's excluded groups (payment_setting) stay in the application, which reads them shared; the default is checked there.
CREATE FUNCTION supplier_payment_adjustment_proof(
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
          AND NOT EXISTS (SELECT 1 FROM public.system_account sa WHERE sa.tenant_id = ac.tenant_id AND sa.account_id = ac.id)) THEN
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

GRANT EXECUTE ON FUNCTION supplier_payment_adjustment_proof(uuid, uuid, uuid, uuid, uuid, uuid) TO bba_app;

CREATE FUNCTION supplier_payment_adjustment_line_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT public.supplier_payment_adjustment_proof(NEW.tenant_id, NEW.account_id, NEW.branch_id, NEW.cost_center_id,
                                                  NEW.business_line_id, NEW.project_id) THEN
    RAISE EXCEPTION 'supplier_payment_line %: an adjustment names an active posting account no bank account or system role holds, with the dimensions it requires, all active (BR-PAY-043)',
      NEW.line_no USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER supplier_payment_adjustment_line_tg BEFORE INSERT ON supplier_payment_line
  FOR EACH ROW WHEN (NEW.kind = 'AJUSTE') EXECUTE FUNCTION supplier_payment_adjustment_line_check();

-- Proved again at the approval, and only there (a later deactivation never blocks a void).
CREATE FUNCTION supplier_payment_adjustment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF EXISTS (
       SELECT 1 FROM public.supplier_payment_line l
        WHERE l.tenant_id = NEW.tenant_id AND l.payment_id = NEW.id AND l.kind = 'AJUSTE'
          AND NOT public.supplier_payment_adjustment_proof(l.tenant_id, l.account_id, l.branch_id, l.cost_center_id,
                                                           l.business_line_id, l.project_id)) THEN
    RAISE EXCEPTION 'supplier_payment %: an adjustment is posted only on an active posting account no bank account or system role holds, with the dimensions it requires, all active (BR-PAY-043)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER supplier_payment_adjustment_guard_tg BEFORE UPDATE OF status ON supplier_payment
  FOR EACH ROW WHEN (OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'CONTABILIZADO')
  EXECUTE FUNCTION supplier_payment_adjustment_guard();

-- ---- 6. the method ----------------------------------------------------------------------------------------------------------------

-- V20261211130100's definition; one change: TRANSFERENCIA is refused on an insert (BR-PAY-042).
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
  RETURN NEW;
END
$$;

-- ---- 7. the payment settings ------------------------------------------------------------------------------------------------------

CREATE TABLE payment_setting (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  -- c-49 a: the account groups (code prefixes) an adjustment line may not use; the application holds the same default for a
  -- company with no row (111, 112, 113, 211, 221, 231).
  excluded_prefixes text[]      NOT NULL CONSTRAINT payment_setting_prefixes_ck
                                  CHECK (cardinality(excluded_prefixes) <= 20 AND array_position(excluded_prefixes, NULL) IS NULL
                                         AND array_to_string(excluded_prefixes, ',') ~ '^([0-9]{1,9}(,[0-9]{1,9})*)?$'),
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payment_setting_tenant_key UNIQUE (tenant_id)
);

CREATE FUNCTION payment_setting_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'payment_setting: a setting is inserted at version 1 (BR-PAY-043)' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.id IS DISTINCT FROM OLD.id OR NEW.tenant_id IS DISTINCT FROM OLD.tenant_id OR NEW.created_at IS DISTINCT FROM OLD.created_at
     OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payment_setting: id, tenant and creation never change' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payment_setting: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER payment_setting_guard_tg BEFORE INSERT OR UPDATE ON payment_setting FOR EACH ROW EXECUTE FUNCTION payment_setting_guard();
CREATE TRIGGER payment_setting_no_delete_tg BEFORE DELETE ON payment_setting FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payment_setting_no_truncate_tg BEFORE TRUNCATE ON payment_setting FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE payment_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE payment_setting FORCE ROW LEVEL SECURITY;
CREATE POLICY payment_setting_isolation ON payment_setting
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON payment_setting TO bba_app;
GRANT INSERT (id, tenant_id, excluded_prefixes, created_at, created_by, updated_at, updated_by) ON payment_setting TO bba_app;
GRANT UPDATE (excluded_prefixes, updated_at, updated_by, version) ON payment_setting TO bba_app;
