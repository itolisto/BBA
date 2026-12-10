-- The ISR withheld at supplier payment, slice 14a stage 2 (BR-PAY-005, BR-PAY-025, BR-PAY-026, BR-PAY-028; UC-PAY-001..003, 006..010,
-- 016, 017). Owning module: purchasing.
--
-- 1. supplier_invoice gains isr_mode (AUTO or MANUAL, the supplier's mode at recording) and isr_base (cents), both null for an
--    invoice with no withholding. supplier_invoice_guard (live text: V20261207235500) freezes every column it does not name, so the
--    two columns are frozen with no change to it.
-- 2. supplier_payment gains isr_total (the sum of its lines' ISR) and the generated bank_amount (total less isr_total, what the
--    bank is credited); supplier_payment_line gains isr_suggested, isr_amount (0 up to the suggestion) and isr_reason. total and
--    amount stay the gross applied to the invoices, so supplier_balance (C-004) and the holds of BR-PAY-013 do not change.
--    supplier_payment_guard (live text: V20261125140200) is restated with bank_amount among the columns it does not compare (a
--    generated column is not computed yet in a BEFORE trigger). supplier_payment_lines_agree (live text: V20261123160200) also
--    checks isr_total and that a line carries ISR only on an invoice with a mode.
-- 3. supplier_invoice_payments_hold (live text: V20261123160200), BR-PAY-026 and c-91 b: a line whose suggestion is above 0 pays
--    its invoice whole, and no other pending or posted payment names that invoice.
-- 4. isr_withholding: one row per posted payment line whose ISR is above 0, created in the approval's transaction, PENDIENTE_SAT;
--    frozen but for the certificate and the state (BR-PAY-005). The transitions through a payment to SAT (EN_PAGO_SAT, PAGADA_SAT,
--    back to PENDIENTE_SAT) are allowed here and used by stage 3, whose table sat_payment takes the foreign key of sat_payment_id.
-- 5. supplier_payment_entry_agrees (live text: V20261209000700): the entry has the n copied debits, then one credit per line with
--    ISR on the account of its withholding with no dimension, then the credit of bank_amount on the bank's ledger account last; the
--    entry's total is the payment's total. A posted payment has exactly its withholdings (PENDIENTE_SAT or later), a voided one has
--    them ANULADA, a pending or rejected one has none. A withholding's insert or change checks its payment again at commit.
--
-- Lock order: unchanged for the payment's writers; the void also locks the payment's withholdings FOR NO KEY UPDATE in id order,
-- after the supplier and before the void of the entry (UseCase-PAY.md, slice 14a). RLS and FORCE on isr_withholding as every table.
-- The grants name the columns the application writes.

-- ---- 1. the invoice -----------------------------------------------------------------------------------------------------------------

ALTER TABLE supplier_invoice
  ADD COLUMN isr_mode text CONSTRAINT supplier_invoice_isr_mode_ck CHECK (isr_mode IN ('AUTO', 'MANUAL')),
  -- Cents: the invoice's amount without IVA, on which BR-TAX-009 is applied at each payment.
  ADD COLUMN isr_base bigint CONSTRAINT supplier_invoice_isr_base_ck CHECK (isr_base BETWEEN 1 AND 1000000000000),
  ADD CONSTRAINT supplier_invoice_isr_ck CHECK ((isr_mode IS NULL) = (isr_base IS NULL));

GRANT INSERT (isr_mode, isr_base) ON supplier_invoice TO bba_app;

-- ---- 2. the payment and its lines ---------------------------------------------------------------------------------------------------

ALTER TABLE supplier_payment
  ADD COLUMN isr_total bigint NOT NULL DEFAULT 0 CONSTRAINT supplier_payment_isr_total_ck CHECK (isr_total >= 0),
  ADD COLUMN bank_amount bigint GENERATED ALWAYS AS (total - isr_total) STORED,
  ADD CONSTRAINT supplier_payment_bank_amount_ck CHECK (bank_amount >= 1);

ALTER TABLE supplier_payment_line
  ADD COLUMN isr_suggested bigint NOT NULL DEFAULT 0 CONSTRAINT supplier_payment_line_isr_suggested_ck CHECK (isr_suggested >= 0),
  ADD COLUMN isr_amount bigint NOT NULL DEFAULT 0 CONSTRAINT supplier_payment_line_isr_amount_ck CHECK (isr_amount >= 0),
  ADD COLUMN isr_reason text CONSTRAINT supplier_payment_line_isr_reason_ck
    CHECK (btrim(isr_reason) = isr_reason AND char_length(isr_reason) BETWEEN 1 AND 500),
  -- BR-PAY-026: 0 up to the suggestion, and never more than the line's amount.
  ADD CONSTRAINT supplier_payment_line_isr_ck CHECK (isr_amount <= isr_suggested AND isr_amount < amount);

GRANT INSERT (isr_total) ON supplier_payment TO bba_app;
GRANT INSERT (isr_suggested, isr_amount, isr_reason) ON supplier_payment_line TO bba_app;

-- V20261125140200's definition with bank_amount among the columns not compared (the generated total less isr_total follows them).
CREATE OR REPLACE FUNCTION supplier_payment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
BEGIN
  -- No row (an unknown round) leaves every field of r null, which the checks below refuse.
  SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'PAYMENT' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'supplier_payment %: the round is not this payment''s', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE_APROBACION' OR NEW.version <> 1 OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'supplier_payment %: a payment is inserted PENDIENTE_APROBACION at version 1, with no entry', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-017: its first round, open, just submitted by whoever prepared the payment.
    IF r.status IS DISTINCT FROM 'OPEN' OR r.number IS DISTINCT FROM 1
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                         AND actor_id = NEW.created_by)
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT') THEN
      RAISE EXCEPTION 'supplier_payment %: a new payment names its first round, open and just submitted by its preparer (BR-PAY-017)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-006, BR-PAY-018: an active bank account of the company, and the ledger account it names now.
    IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                    WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.active
                      AND b.ledger_account_id = NEW.bank_ledger_account_id) THEN
      RAISE EXCEPTION 'supplier_payment %: prepared from an active bank account, crediting its ledger account (BR-PAY-006, BR-PAY-018)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- The generated columns are not computed yet in a BEFORE trigger (NEW holds null); they follow the reference and isr_total,
  -- which are compared (isr_total) or kept (the reference), so they are left out.
  IF (to_jsonb(NEW) - ARRAY['status', 'entry_id', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version',
                            'reference_key', 'bank_amount'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'entry_id', 'void_reason', 'voided_at', 'voided_by', 'updated_at',
                                             'updated_by', 'version', 'reference_key', 'bank_amount']) THEN
    RAISE EXCEPTION 'supplier_payment %: only the status, its entry, the void and the update trace change (BR-PAY-017)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'supplier_payment %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'CONTABILIZADO' THEN
    IF r.status IS DISTINCT FROM 'APPROVED' THEN
      RAISE EXCEPTION 'supplier_payment %: CONTABILIZADO only with its round approved (BR-PAY-017)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'RECHAZADO' THEN
    IF r.status IS DISTINCT FROM 'REJECTED' THEN
      RAISE EXCEPTION 'supplier_payment %: RECHAZADO only with its round rejected (BR-PAY-017)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO' THEN
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id THEN
      RAISE EXCEPTION 'supplier_payment %: a void keeps its entry (BR-PAY-019)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-007: whoever prepared the payment cannot void it (voided_by is set exactly when ANULADO, supplier_payment_void_ck).
    IF NEW.voided_by = OLD.created_by THEN
      RAISE EXCEPTION 'supplier_payment %: whoever prepared a payment cannot void it (BR-APR-007)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'supplier_payment %: % to % is not a transition of BR-PAY-017 or BR-PAY-019', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- V20261123160200's definition, plus the ISR: isr_total is the lines' sum, and a line carries ISR only on an invoice with a mode
-- (BR-PAY-025, BR-PAY-026).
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
  SELECT count(*) AS n, max(l.line_no) AS hi, sum(l.amount) AS amount, sum(l.isr_amount) AS isr,
         bool_and(i.supplier_id = p.supplier_id AND i.invoice_date <= p.payment_date) AS theirs,
         bool_and(i.isr_mode IS NOT NULL OR (l.isr_suggested = 0 AND l.isr_amount = 0)) AS isr_ok
    INTO s
    FROM public.supplier_payment_line l
    JOIN public.supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id
   WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment;
  IF s.n <> p.line_count OR s.hi IS DISTINCT FROM p.line_count::integer THEN
    RAISE EXCEPTION 'supplier_payment %: % lines, numbered up to %, but line_count is % (BR-PAY-006)', p.number, s.n, s.hi,
      p.line_count USING ERRCODE = 'check_violation';
  END IF;
  IF s.amount IS DISTINCT FROM p.total::numeric THEN
    RAISE EXCEPTION 'supplier_payment %: its total is not its lines'' sum (BR-PAY-006)', p.number USING ERRCODE = 'check_violation';
  END IF;
  IF s.isr IS DISTINCT FROM p.isr_total::numeric THEN
    RAISE EXCEPTION 'supplier_payment %: its isr_total is not its lines'' ISR (BR-PAY-026)', p.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.isr_ok THEN
    RAISE EXCEPTION 'supplier_payment %: a line carries ISR only on an invoice with a withholding mode (BR-PAY-025)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.theirs THEN
    RAISE EXCEPTION 'supplier_payment %: each line pays an invoice of its supplier dated on or before it (BR-PAY-006)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- ---- 3. the hold of a line with ISR -------------------------------------------------------------------------------------------------

-- V20261123160200's definition, plus BR-PAY-026 (c-91 b): while an invoice's pending and posted payments include a line whose
-- suggestion is above 0, that line is the invoice's only one and pays its whole total.
CREATE OR REPLACE FUNCTION supplier_invoice_payments_hold(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i      record;
  held   numeric;
  n      bigint;
  taxed  bigint;
BEGIN
  SELECT number, status, total INTO i FROM public.supplier_invoice WHERE tenant_id = p_tenant AND id = p_invoice FOR NO KEY UPDATE;
  SELECT coalesce(sum(l.amount), 0), count(*), count(*) FILTER (WHERE l.isr_suggested > 0) INTO held, n, taxed
    FROM public.supplier_payment_line l
    JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
   WHERE l.tenant_id = p_tenant AND l.invoice_id = p_invoice AND p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO');
  IF held > 0 AND i.status IS DISTINCT FROM 'CONTABILIZADA' THEN
    RAISE EXCEPTION 'supplier_invoice %: a % invoice has a pending or posted payment (BR-PAY-011, BR-PAY-013)', i.number, i.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF held > i.total THEN
    RAISE EXCEPTION 'supplier_invoice %: its pending and posted payments hold % of a total of % (BR-PAY-013)', i.number, held,
      i.total USING ERRCODE = 'check_violation';
  END IF;
  IF taxed > 0 AND (n <> 1 OR held <> i.total) THEN
    RAISE EXCEPTION 'supplier_invoice %: an invoice with ISR to withhold is paid whole, in one payment (BR-PAY-026)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- ---- 4. the withholdings ------------------------------------------------------------------------------------------------------------

CREATE TABLE isr_withholding (
  id                 uuid        PRIMARY KEY,
  tenant_id          uuid        NOT NULL REFERENCES tenant (id),
  source_type        text        NOT NULL CONSTRAINT isr_withholding_source_type_ck CHECK (source_type = 'SUPPLIER_PAYMENT'),
  source_id          uuid        NOT NULL,
  line_no            smallint    NOT NULL CONSTRAINT isr_withholding_line_no_ck CHECK (line_no BETWEEN 1 AND 50),
  supplier_id        uuid        NOT NULL,
  invoice_id         uuid        NOT NULL,
  -- Cents: the invoice's base, the suggestion of BR-TAX-009 at the payment date, and what was withheld (BR-PAY-026).
  base               bigint      NOT NULL CONSTRAINT isr_withholding_base_ck CHECK (base BETWEEN 1 AND 1000000000000),
  suggested          bigint      NOT NULL CONSTRAINT isr_withholding_suggested_ck CHECK (suggested >= 1),
  amount             bigint      NOT NULL CONSTRAINT isr_withholding_amount_ck CHECK (amount >= 1),
  -- BR-PAY-018: the account the entry credited (the role ISR_WITHHELD's at the approval), kept for the entry's check and the SAT entry.
  account_id         uuid        NOT NULL,
  withholding_date   date        NOT NULL CONSTRAINT isr_withholding_date_ck CHECK (withholding_date >= DATE '2026-01-01'),
  -- The first day of the withholding date's month (decision 2 of the 14a list, a-74), and the due date of BR-TAX-025.
  period_month       date        NOT NULL CONSTRAINT isr_withholding_month_ck CHECK (period_month = date_trunc('month', withholding_date)::date),
  due_date           date        NOT NULL CONSTRAINT isr_withholding_due_ck CHECK (due_date > withholding_date),
  certificate_number text        COLLATE "C" CONSTRAINT isr_withholding_certificate_number_ck
                                   CHECK (certificate_number ~ '^[A-Za-z0-9/ -]{1,40}$' AND btrim(certificate_number) = certificate_number),
  certificate_date   date        CONSTRAINT isr_withholding_certificate_date_ck CHECK (certificate_date >= DATE '2026-01-01'),
  status             text        NOT NULL DEFAULT 'PENDIENTE_SAT' CONSTRAINT isr_withholding_status_ck
                                   CHECK (status IN ('PENDIENTE_SAT', 'EN_PAGO_SAT', 'PAGADA_SAT', 'ANULADA')),
  -- The payment to SAT that names it (slice 14a stage 3 adds the foreign key with the table).
  sat_payment_id     uuid,
  created_at         timestamptz NOT NULL DEFAULT now(),
  created_by         uuid        NOT NULL,
  updated_at         timestamptz NOT NULL DEFAULT now(),
  updated_by         uuid,
  version            bigint      NOT NULL DEFAULT 1,
  CONSTRAINT isr_withholding_certificate_ck CHECK ((certificate_number IS NULL) = (certificate_date IS NULL)),
  CONSTRAINT isr_withholding_amount_suggested_ck CHECK (amount <= suggested),
  CONSTRAINT isr_withholding_sat_ck CHECK ((status IN ('EN_PAGO_SAT', 'PAGADA_SAT')) = (sat_payment_id IS NOT NULL)),
  CONSTRAINT isr_withholding_tenant_id_uq UNIQUE (tenant_id, id),
  -- One withholding per payment line (BR-PAY-005).
  CONSTRAINT isr_withholding_source_uq UNIQUE (tenant_id, source_type, source_id, line_no),
  CONSTRAINT isr_withholding_payment_fk FOREIGN KEY (tenant_id, source_id) REFERENCES supplier_payment (tenant_id, id),
  CONSTRAINT isr_withholding_supplier_fk FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier (tenant_id, id),
  CONSTRAINT isr_withholding_invoice_fk FOREIGN KEY (tenant_id, invoice_id) REFERENCES supplier_invoice (tenant_id, id),
  CONSTRAINT isr_withholding_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id)
);

-- UC-PAY-016's default sort (the date, the id), its month and date filters.
CREATE INDEX isr_withholding_date_idx ON isr_withholding (tenant_id, withholding_date, id);
-- The summary of what is pending and the SAT payment's preparation: a month's PENDIENTE_SAT withholdings in id order.
CREATE INDEX isr_withholding_pending_idx ON isr_withholding (tenant_id, period_month, id) WHERE status = 'PENDIENTE_SAT';
-- The supplier filter, and the supplier's foreign key.
CREATE INDEX isr_withholding_supplier_idx ON isr_withholding (tenant_id, supplier_id, id);
-- The invoice's foreign key and its posted ISR (UC-PAY-001's `withheld`).
CREATE INDEX isr_withholding_invoice_idx ON isr_withholding (tenant_id, invoice_id) INCLUDE (amount, status);
-- The due-date sort of UC-PAY-016.
CREATE INDEX isr_withholding_due_idx ON isr_withholding (tenant_id, due_date, id);
-- The amount sort of UC-PAY-016, and the account's foreign key.
CREATE INDEX isr_withholding_amount_idx ON isr_withholding (tenant_id, amount, id);
CREATE INDEX isr_withholding_account_idx ON isr_withholding (tenant_id, account_id);
-- The payment's withholdings (the void, the entry's check) and the payment's foreign key (tenant, source_id): the unique key leads
-- with source_type, so the foreign key's own lookup has an index of its own (db-reviewer 2026-12-10).
CREATE INDEX isr_withholding_payment_idx ON isr_withholding (tenant_id, source_id);
-- The payment to SAT's foreign key index is added with it (stage 3).

CREATE FUNCTION isr_withholding_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE_SAT' OR NEW.version <> 1 OR NEW.sat_payment_id IS NOT NULL
       OR NEW.certificate_number IS NOT NULL THEN
      RAISE EXCEPTION 'isr_withholding: inserted PENDIENTE_SAT at version 1, with no certificate and no payment to SAT (BR-PAY-005)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (to_jsonb(NEW) - ARRAY['status', 'sat_payment_id', 'certificate_number', 'certificate_date', 'updated_at', 'updated_by', 'version'])
     IS DISTINCT FROM
     (to_jsonb(OLD) - ARRAY['status', 'sat_payment_id', 'certificate_number', 'certificate_date', 'updated_at', 'updated_by', 'version'])
  THEN
    RAISE EXCEPTION 'isr_withholding: only the certificate, the state and the update trace change (BR-PAY-005)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'isr_withholding: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'ANULADA' THEN
    RAISE EXCEPTION 'isr_withholding: an annulled withholding changes no more (BR-PAY-005)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = OLD.status THEN
    -- The certificate alone changes; the payment to SAT stays.
    IF NEW.sat_payment_id IS DISTINCT FROM OLD.sat_payment_id THEN
      RAISE EXCEPTION 'isr_withholding: the payment to SAT changes only with the state (BR-PAY-005)' USING ERRCODE = 'check_violation';
    END IF;
  ELSIF (OLD.status = 'PENDIENTE_SAT' AND NEW.status = 'EN_PAGO_SAT')
     OR (OLD.status = 'EN_PAGO_SAT' AND NEW.status = 'PAGADA_SAT' AND NEW.sat_payment_id = OLD.sat_payment_id)
     OR (OLD.status IN ('EN_PAGO_SAT', 'PAGADA_SAT') AND NEW.status = 'PENDIENTE_SAT')
     OR (OLD.status = 'PENDIENTE_SAT' AND NEW.status = 'ANULADA') THEN
    -- The state's own columns are tied by isr_withholding_sat_ck; the certificate does not change in a transition.
    IF NEW.certificate_number IS DISTINCT FROM OLD.certificate_number OR NEW.certificate_date IS DISTINCT FROM OLD.certificate_date THEN
      RAISE EXCEPTION 'isr_withholding: a change of state does not change the certificate (BR-PAY-005)'
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'isr_withholding: % to % is not a transition of BR-PAY-005 or BR-PAY-028', OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER isr_withholding_guard_tg BEFORE INSERT OR UPDATE ON isr_withholding
  FOR EACH ROW EXECUTE FUNCTION isr_withholding_guard();
CREATE TRIGGER isr_withholding_no_delete_tg BEFORE DELETE ON isr_withholding FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER isr_withholding_no_truncate_tg BEFORE TRUNCATE ON isr_withholding
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- 5. the payment's entry and its withholdings ------------------------------------------------------------------------------------

-- V20261209000700's definition, with the ISR: the n debits copy the invoices' credit lines as before; the next k lines credit the
-- account of each withholding, no dimension, for its amount, in the order of the payment's lines; the last line credits the bank for
-- bank_amount. The entry's total stays the payment's total. A posted payment has exactly its withholdings, a voided one has them
-- ANULADA, a pending or rejected one has none.
CREATE OR REPLACE FUNCTION public.supplier_payment_entry_agrees(p_tenant uuid, p_payment uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  p  record;
  k  integer;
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
  SELECT count(*) INTO k FROM public.supplier_payment_line l WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id AND l.isr_amount > 0;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = p.tenant_id AND e.id = p.entry_id AND e.origin = 'PURCHASING' AND e.type = 'EG'
          AND e.document_type = 'SUPPLIER_PAYMENT' AND e.document_id = p.id AND e.document_purpose = 'MAIN'
          AND e.document_date = p.payment_date AND e.total = p.total AND e.reference = p.number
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
              SELECT 1 FROM public.supplier_payment_line pl
                JOIN public.supplier_invoice i ON i.tenant_id = pl.tenant_id AND i.id = pl.invoice_id
                JOIN public.journal_entry_line il ON il.tenant_id = i.tenant_id AND il.entry_id = i.entry_id
               WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.line_no = l.line_no
                 AND l.debit = pl.amount AND l.credit = 0 AND il.credit >= pl.amount AND il.account_id = l.account_id
                 AND il.branch_id IS NOT DISTINCT FROM l.branch_id AND il.cost_center_id IS NOT DISTINCT FROM l.cost_center_id
                 AND il.business_line_id IS NOT DISTINCT FROM l.business_line_id
                 AND il.project_id IS NOT DISTINCT FROM l.project_id)
            OR EXISTS (
              -- The ISR credit: the r-th line with ISR credits its withholding's account at line p.line_count + r.
              SELECT 1 FROM (
                SELECT pl.line_no, pl.isr_amount, row_number() OVER (ORDER BY pl.line_no) AS r
                  FROM public.supplier_payment_line pl
                 WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.isr_amount > 0) x
                JOIN public.isr_withholding w ON w.tenant_id = p.tenant_id AND w.source_type = 'SUPPLIER_PAYMENT'
                                              AND w.source_id = p.id AND w.line_no = x.line_no
               WHERE l.line_no = p.line_count + x.r AND l.debit = 0 AND l.credit = x.isr_amount AND l.account_id = w.account_id
                 AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL))) THEN
    RAISE EXCEPTION 'supplier_payment %: each debit of its entry copies a credit line of the entry of the invoice it pays, each ISR withheld is credited to its withholding''s account, and its last line credits the bank''s ledger account for the total less the ISR (BR-JRN-015, BR-PAY-018)',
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

-- A withholding's insert or change of state checks its payment at commit (the payment's own triggers fire on the payment's rows
-- only). A change of the certificate alone cannot touch the payment's entry, so it does not fire the check (db-reviewer 2026-12-10).
CREATE FUNCTION isr_withholding_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.supplier_payment_entry_agrees(NEW.tenant_id, NEW.source_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER isr_withholding_check_tg
  AFTER INSERT OR UPDATE OF status ON isr_withholding DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION isr_withholding_check();

-- ---- isolation and grants -----------------------------------------------------------------------------------------------------------

ALTER TABLE isr_withholding ENABLE ROW LEVEL SECURITY;
ALTER TABLE isr_withholding FORCE ROW LEVEL SECURITY;
CREATE POLICY isr_withholding_isolation ON isr_withholding
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PAY-009 inserts the withholdings (the state and the version take their defaults); UC-PAY-017 sets the certificate; UC-PAY-010
-- annuls them and the payments to SAT of stage 3 move their state. Nothing deletes one.
GRANT SELECT ON isr_withholding TO bba_app;
GRANT INSERT (id, tenant_id, source_type, source_id, line_no, supplier_id, invoice_id, base, suggested, amount, account_id,
  withholding_date, period_month, due_date, created_at, created_by, updated_at, updated_by) ON isr_withholding TO bba_app;
GRANT UPDATE (status, sat_payment_id, certificate_number, certificate_date, updated_at, updated_by, version) ON isr_withholding TO bba_app;
