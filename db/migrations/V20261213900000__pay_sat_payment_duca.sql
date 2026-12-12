-- The DUCA paid to SAT (slice 16f, lane C6; the 16c leftover, gap G-29; c-103 a, R-9, a-53 a, provisional on the accountant's a-53).
-- Owning module: purchasing. Implements: UC-PAY-020 A2 (the kind DUCA: one payment, one line, one DUCA), UC-PAY-021..024 (the same
-- approval, rejection, void and reference as every kind), UC-PUR-025 as revised (the DUCA's void refused while its payment is pending
-- or posted, PUR_DUCA_PAID); BR-PAY-030 as widened, BR-PUR-017.
--
-- 1. sat_payment_kind_ck, restated from V20261211140100__pay_sat_payment_tax (the newest text: grep -l "CONSTRAINT sat_payment_kind_ck"
--    db/migrations), with 'DUCA'. A DUCA payment has exactly one line (sat_payment_kind_duca_ck); its tax_type stays null (the
--    existing sat_payment_kind_tax_ck says tax_type is not null exactly for IMPUESTO).
-- 2. sat_payment_line: new duca_id (foreign key to import_duca, its index) and the line kind DUCA. sat_payment_line_kind_ck and
--    sat_payment_line_shape_ck are restated from V20261211140100: a DUCA line names its DUCA and, like an IMPUESTO line, the account it
--    debits (the DUCA's own stored payable account, so sat_payment_entry_agrees, which reads coalesce(account, withholding's account)
--    per line, is NOT restated: its debit per account, the bank's credit last and the totals hold unchanged).
-- 3. sat_payment_lines_agree, restated from V20261211140100 (the newest text): every line is of its payment's kind (DUCA for DUCA); a
--    DUCA payment's line is its DUCA's payable (dai + iva, the stored payable account), the payment is dated on or after the DUCA's
--    date and in its month, the DUCA is live while the payment is pending or posted, and no other pending or posted payment holds the
--    same DUCA. It locks the DUCA row FOR NO KEY UPDATE, so two payments of one DUCA, or a payment and the DUCA's void, are serialised
--    (the void's guard, below, takes the same row lock by its own update).
-- 4. sat_payment_duca_line_agrees (new): a DUCA line is the one line of a DUCA payment, within line_count, and agrees with its DUCA at
--    the insert (amount, account, a live DUCA). sat_payment_check, restated from V20261211140100, dispatches a DUCA line to it.
-- 5. import_duca_guard, restated from V20261212065000__pur_import_file (the only definition): a void is refused while a payment to SAT
--    that is pending or posted names the DUCA (PUR_DUCA_PAID). A rejected or voided payment frees it.
--
-- Lock order (unchanged for the other kinds): a DUCA payment's prepare locks the file's DUCA FOR NO KEY UPDATE, then the bank account
-- FOR SHARE, the registry's row when it carries a reference, then the PSA counter; approve, reject and void as an IMPUESTO payment's
-- (the commit-time agreement takes the DUCA row last). A DUCA's void locks the file, then the DUCA, then the ledger.
--
-- sat_payment and sat_payment_line hold a handful of rows per company: the ALTERs take ACCESS EXCLUSIVE locks until the migration
-- commits; each check is added NOT VALID and validated (every existing row passes: no DUCA kind, no DUCA line). RLS and its FORCE are
-- untouched (validation reads the tables as the owner). No new grant on a table: the lines are granted SELECT, INSERT as a whole.

-- ---- 1. sat_payment --------------------------------------------------------------------------------------------------------------

ALTER TABLE sat_payment DROP CONSTRAINT sat_payment_kind_ck;
ALTER TABLE sat_payment ADD CONSTRAINT sat_payment_kind_ck CHECK (kind IN ('ISR_RETENCIONES', 'IMPUESTO', 'DUCA')) NOT VALID;
ALTER TABLE sat_payment VALIDATE CONSTRAINT sat_payment_kind_ck;

ALTER TABLE sat_payment ADD CONSTRAINT sat_payment_kind_duca_ck CHECK (kind <> 'DUCA' OR line_count = 1) NOT VALID;
ALTER TABLE sat_payment VALIDATE CONSTRAINT sat_payment_kind_duca_ck;

-- ---- 2. sat_payment_line ---------------------------------------------------------------------------------------------------------

ALTER TABLE sat_payment_line ADD COLUMN duca_id uuid;
ALTER TABLE sat_payment_line ADD CONSTRAINT sat_payment_line_duca_fk
  FOREIGN KEY (tenant_id, duca_id) REFERENCES import_duca (tenant_id, id);
-- A DUCA's payments (the void's guard, the duplicate check, the DUCA's page) and the foreign key's index; only DUCA lines carry one.
CREATE INDEX sat_payment_line_duca_idx ON sat_payment_line (tenant_id, duca_id) INCLUDE (payment_id) WHERE duca_id IS NOT NULL;

ALTER TABLE sat_payment_line DROP CONSTRAINT sat_payment_line_kind_ck;
ALTER TABLE sat_payment_line ADD CONSTRAINT sat_payment_line_kind_ck CHECK (line_kind IN ('RETENCION', 'IMPUESTO', 'DUCA')) NOT VALID;
ALTER TABLE sat_payment_line VALIDATE CONSTRAINT sat_payment_line_kind_ck;

ALTER TABLE sat_payment_line DROP CONSTRAINT sat_payment_line_shape_ck;
ALTER TABLE sat_payment_line ADD CONSTRAINT sat_payment_line_shape_ck CHECK (
  (line_kind = 'RETENCION') = (withholding_id IS NOT NULL)
  AND (line_kind IN ('IMPUESTO', 'DUCA')) = (account_id IS NOT NULL)
  AND (line_kind = 'DUCA') = (duca_id IS NOT NULL)) NOT VALID;
ALTER TABLE sat_payment_line VALIDATE CONSTRAINT sat_payment_line_shape_ck;

-- ---- 3. the lines agree with their payment ---------------------------------------------------------------------------------------

-- The lines, the total, the withholdings and the DUCA (BR-PAY-027, BR-PAY-030, BR-PUR-017). Set-based: it runs once per payment.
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
  -- BR-PAY-030: a payment of withholdings has RETENCION lines only, a payment of a tax its one IMPUESTO line, a DUCA's its one DUCA line.
  IF EXISTS (SELECT 1 FROM public.sat_payment_line l
              WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id
                AND l.line_kind <> CASE p.kind WHEN 'IMPUESTO' THEN 'IMPUESTO' WHEN 'DUCA' THEN 'DUCA' ELSE 'RETENCION' END) THEN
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
  IF p.kind = 'DUCA' THEN
    -- BR-PUR-017: the DUCA row is locked (a second payment of it, or its void, waits for this transaction and then sees it).
    PERFORM d.id FROM public.import_duca d
      JOIN public.sat_payment_line l ON l.tenant_id = d.tenant_id AND l.duca_id = d.id
     WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id
     FOR NO KEY UPDATE OF d;
    IF EXISTS (
         SELECT 1 FROM public.sat_payment_line l
           JOIN public.import_duca d ON d.tenant_id = l.tenant_id AND d.id = l.duca_id
          WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id
            AND NOT (l.amount = d.dai + d.iva AND l.account_id = d.payable_account_id
                     AND p.payment_date >= d.duca_date AND p.period_month = date_trunc('month', d.duca_date)::date
                     AND (p.status NOT IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') OR d.status = 'CONTABILIZADA'))) THEN
      RAISE EXCEPTION 'sat_payment %: its line is its DUCA''s payable, paid on or after the DUCA''s date, in its month, while the DUCA is live (BR-PUR-017, BR-PAY-030)',
        p.number USING ERRCODE = 'check_violation';
    END IF;
    IF p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')
       AND EXISTS (
         SELECT 1 FROM public.sat_payment_line l
           JOIN public.sat_payment_line o ON o.tenant_id = l.tenant_id AND o.duca_id = l.duca_id AND o.payment_id <> l.payment_id
           JOIN public.sat_payment q ON q.tenant_id = o.tenant_id AND q.id = o.payment_id
          WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id AND q.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')) THEN
      RAISE EXCEPTION 'sat_payment %: its DUCA is held by another payment to SAT that is pending or posted (BR-PUR-017)', p.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
END
$$;

-- ---- 4. a DUCA line, and the check's dispatch ------------------------------------------------------------------------------------

-- BR-PUR-017, BR-PAY-030: the DUCA line [p_line_no] of [p_payment] is the one line of a DUCA payment within its line_count and, as it is
-- inserted, is its live DUCA's payable (the DUCA's amount and its stored payable account). Run once, by the line's insert.
CREATE FUNCTION sat_payment_duca_line_agrees(p_tenant uuid, p_payment uuid, p_line_no integer) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (
       SELECT 1 FROM public.sat_payment_line l
         JOIN public.sat_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
        WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment AND l.line_no = p_line_no AND l.line_kind = 'DUCA'
          AND p.kind = 'DUCA' AND l.line_no <= p.line_count) THEN
    RAISE EXCEPTION 'sat_payment_line: a DUCA line is the one line of a payment of a DUCA (BR-PUR-017)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.sat_payment_line l
         JOIN public.import_duca d ON d.tenant_id = l.tenant_id AND d.id = l.duca_id
        WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment AND l.line_no = p_line_no AND l.line_kind = 'DUCA'
          AND d.status = 'CONTABILIZADA' AND l.amount = d.dai + d.iva AND l.account_id = d.payable_account_id) THEN
    RAISE EXCEPTION 'sat_payment_line: a DUCA line is the payable of a live DUCA, for its amount and on its payable account (BR-PUR-017)'
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- A payment's insert or change checks its lines and its entry; a line's insert checks its own withholding, account or DUCA.
CREATE OR REPLACE FUNCTION sat_payment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'sat_payment_line' THEN
    IF NEW.line_kind = 'RETENCION' THEN
      PERFORM public.sat_payment_withholding_agrees(NEW.tenant_id, NEW.payment_id, NEW.withholding_id);
    ELSIF NEW.line_kind = 'DUCA' THEN
      PERFORM public.sat_payment_duca_line_agrees(NEW.tenant_id, NEW.payment_id, NEW.line_no);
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

-- Called by the trigger function above, which runs as the application role.
GRANT EXECUTE ON FUNCTION sat_payment_duca_line_agrees(uuid, uuid, integer) TO bba_app;

-- ---- 5. the DUCA's void ----------------------------------------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION import_duca_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own  text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
  f    record;
BEGIN
  SELECT status, number, supplier_id INTO f FROM public.import_file WHERE tenant_id = NEW.tenant_id AND id = NEW.file_id;
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'CONTABILIZADA' OR NEW.version <> 1 OR NEW.void_reason IS NOT NULL THEN
      RAISE EXCEPTION 'import_duca %: inserted CONTABILIZADA at version 1, with no void (BR-PUR-017)', NEW.duca_number
        USING ERRCODE = 'check_violation';
    END IF;
    IF f.status IS DISTINCT FROM 'ABIERTO' THEN
      RAISE EXCEPTION 'import_duca %: its file % is open (BR-PUR-017)', NEW.duca_number, f.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA') THEN
    RAISE EXCEPTION 'import_duca %: % to % is not a change of BR-PUR-017', OLD.duca_number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'import_duca %: a void changes only its own columns (BR-PUR-017)', OLD.duca_number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 OR NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_at IS DISTINCT FROM NEW.updated_at THEN
    RAISE EXCEPTION 'import_duca %: a void is recorded for its updater, the version up by one', OLD.duca_number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: its recorder does not void it (import_duca_void_ck behind this).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'import_duca %: its recorder does not void it (BR-APR-007)', OLD.duca_number USING ERRCODE = 'check_violation';
  END IF;
  IF f.status IS DISTINCT FROM 'ABIERTO' THEN
    RAISE EXCEPTION 'import_duca %: voided only while its file % is open (BR-PUR-017)', OLD.duca_number, f.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PUR-017 (slice 16f): a payment to SAT that is pending or posted names the DUCA, so it is not voided; a rejected or voided
  -- payment frees it. The row lock of this update is the one sat_payment_lines_agree takes at the payment's commit.
  IF EXISTS (SELECT 1 FROM public.sat_payment_line l
               JOIN public.sat_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
              WHERE l.tenant_id = OLD.tenant_id AND l.duca_id = OLD.id AND p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')) THEN
    RAISE EXCEPTION 'import_duca %: its payment to SAT is pending or posted, so it is not voided (BR-PUR-017)', OLD.duca_number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PUR-017: a live invoice of the file bills merchandise only once the DUCA fixed the file's rate (the invoice itself converts at
  -- its own date's stored rate, BR-PUR-022; the file's rate is slice 16d's allocation base).
  IF EXISTS (SELECT 1 FROM public.supplier_invoice i
               JOIN public.supplier_invoice_line l ON l.tenant_id = i.tenant_id AND l.invoice_id = i.id
              WHERE i.tenant_id = OLD.tenant_id AND i.import_file_id = OLD.file_id AND i.status <> 'ANULADA'
                AND l.kind = 'IMPORTACION' AND l.rubro = 'MERCADERIA') THEN
    RAISE EXCEPTION 'import_duca %: a live invoice of the file bills merchandise at its rate (BR-PUR-017)', OLD.duca_number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
