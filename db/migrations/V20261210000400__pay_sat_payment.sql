-- The payment of ISR withholdings to SAT, slice 14a stage 3 (UC-PAY-018..024; BR-PAY-027, BR-PAY-028, BR-PAY-029, BR-PAY-005, BR-TRE-008,
-- BR-JRN-014, BR-NUM-002 (`PSA-YYYY-NNNNNN`), ADR-0017 amendment 11). Owning module: purchasing.
--
-- sat_payment is one month's PENDIENTE_SAT withholdings paid to SAT through BancaSAT from a bank account of the company: prepared
-- (PENDIENTE_APROBACION) by one person, approved by another, which posts one entry (origin PURCHASING, type EG, document SAT_PAYMENT) and
-- marks the withholdings PAGADA_SAT, or rejected (RECHAZADO, they go back to PENDIENTE_SAT); a posted one is voided (ANULADO, the entry
-- reversed, the withholdings back to PENDIENTE_SAT). Its bank reference is optional at preparation and completed once posted
-- (BR-PAY-029, R-23 c). The ledger's V20261210000200 admits the entry, the approval's V20261210000300 the subject SAT_PAYMENT.
--
-- The database keeps the invariants for every writer, the owner role included (TC-PAY-021-09 breaks each one):
-- - sat_payment_guard: a payment is inserted PENDIENTE_APROBACION at version 1, naming its first round (SAT_PAYMENT, open, just
--   submitted by its creator) and the ledger account of its active bank account; the only changes are PENDIENTE_APROBACION to
--   CONTABILIZADO (the round APPROVED) or to RECHAZADO (REJECTED), CONTABILIZADO to ANULADO, and the reference, set or changed only
--   while CONTABILIZADO; every other column is frozen; RECHAZADO and ANULADO are terminal; no delete.
-- - sat_payment_line_guard: a line is written once with its payment, never changed or removed.
-- - sat_payment_check (deferred, at commit): the lines and the total agree and each line's withholding is where the payment's state puts
--   it (EN_PAGO_SAT naming the payment while pending, PAGADA_SAT while posted, not naming it once rejected or voided), and the payment and
--   its entry agree. A line's insert checks its own withholding only and a withholding's change of state checks its own row, so a
--   payment of thousands of withholdings does not check itself once per row (db-reviewer 2026-12-10, W2 of stage 2).
-- - journal_entry_sat_payment_tg (deferred, on journal_entry, WHEN document_type = 'SAT_PAYMENT'): an entry of a payment to SAT is that
--   payment's entry and agrees with it, so it cannot be voided from the journal alone (BR-JRN-014). The twenty-ninth trigger on a lower
--   module's table that names an upper module's table (db/CLAUDE.md, "BBA addition").
-- - sat_payment_reference_uq: a BancaSAT reference once per company among the payments that have one and are not RECHAZADO.
-- - isr_withholding gets its foreign key to the payment (V20261210000100 left sat_payment_id open) and its check restated: a
--   withholding is inserted checks its supplier payment; one that changes state checks its own row against the payment it names or left.
--
-- The entry: one debit line per distinct account the withholdings credited (normally the role ISR_WITHHELD's, each with the sum of its
-- withholdings, no dimension) and, last, one credit of the total on the bank's ledger account (no dimension). Lock order of every writer
-- (UseCase-PAY.md, UC-PAY-020..023): prepare: the month's PENDIENTE_SAT withholdings FOR NO KEY UPDATE in id order, the bank account FOR
-- SHARE, the PSA counter. Approve: the payment, its round, the withholdings in id order, the bank account (markUsed), the posting. Reject:
-- the payment, its round, the withholdings. Void: the payment, the withholdings in id order, the void of the entry. The supplier payment's
-- void locks payment, invoices, supplier, then its withholdings in id order: the same withholding order, so no cycle.
--
-- Standard columns: sat_payment. Not on sat_payment_line (written once with its payment).

-- ---- sat_payment -----------------------------------------------------------------------------------------------------------------

CREATE TABLE sat_payment (
  id                      uuid        PRIMARY KEY,
  tenant_id               uuid        NOT NULL REFERENCES tenant (id),
  number                  text        COLLATE "C" NOT NULL CONSTRAINT sat_payment_number_ck
                                        CHECK (number ~ '^PSA-[0-9]{4}-[0-9]{6,7}$'),
  -- What it pays; slice 16 (the DUCA) and 14h (other taxes) widen the list.
  kind                    text        NOT NULL DEFAULT 'ISR_RETENCIONES' CONSTRAINT sat_payment_kind_ck CHECK (kind IN ('ISR_RETENCIONES')),
  -- The first day of the month of the withholdings it pays (BR-PAY-027).
  period_month            date        NOT NULL CONSTRAINT sat_payment_month_ck
                                        CHECK (period_month = date_trunc('month', period_month)::date AND period_month >= DATE '2026-01-01'),
  bank_account_id         uuid        NOT NULL,
  -- BR-PAY-018: the bank account's ledger account read at the preparation, the account the entry credits.
  bank_ledger_account_id  uuid        NOT NULL,
  method                  text        NOT NULL DEFAULT 'BANCASAT' CONSTRAINT sat_payment_method_ck CHECK (method IN ('BANCASAT')),
  -- BR-PAY-029: BancaSAT's reference, optional at preparation and completed after posting; who set it and when.
  reference               text        COLLATE "C" CONSTRAINT sat_payment_reference_ck
                                        CHECK (reference ~ '^[A-Za-z0-9/ -]{1,40}$' AND btrim(reference) = reference),
  reference_key           text        COLLATE "C" GENERATED ALWAYS AS (upper(replace(reference, ' ', ''))) STORED,
  reference_set_at        timestamptz,
  reference_set_by        uuid,
  payment_date            date        NOT NULL CONSTRAINT sat_payment_date_ck CHECK (payment_date >= DATE '2026-01-01'),
  currency                text        NOT NULL DEFAULT 'GTQ' CONSTRAINT sat_payment_currency_ck CHECK (currency = 'GTQ'),
  -- Cents: the sum of the lines; the entry's credit to the bank (a journal line is at most Q10,000,000,000.00, BR-JRN-012).
  total                   bigint      NOT NULL CONSTRAINT sat_payment_total_ck CHECK (total BETWEEN 1 AND 1000000000000),
  line_count              integer     NOT NULL CONSTRAINT sat_payment_line_count_ck CHECK (line_count BETWEEN 1 AND 10000),
  notes                   text        CONSTRAINT sat_payment_notes_ck CHECK (char_length(notes) BETWEEN 1 AND 500),
  status                  text        NOT NULL DEFAULT 'PENDIENTE_APROBACION' CONSTRAINT sat_payment_status_ck
                                        CHECK (status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO', 'RECHAZADO', 'ANULADO')),
  current_round_id        uuid        NOT NULL,
  entry_id                uuid,
  void_reason             text        CONSTRAINT sat_payment_void_reason_ck
                                        CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500),
  voided_at               timestamptz,
  voided_by               uuid,
  created_at              timestamptz NOT NULL DEFAULT now(),
  created_by              uuid        NOT NULL,
  updated_at              timestamptz NOT NULL DEFAULT now(),
  updated_by              uuid,
  version                 bigint      NOT NULL DEFAULT 1,
  -- BR-NUM-002: the number's year is the payment date's.
  CONSTRAINT sat_payment_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM payment_date)::integer),
  CONSTRAINT sat_payment_reference_set_ck CHECK (
    (reference IS NULL) = (reference_set_at IS NULL) AND (reference IS NULL) = (reference_set_by IS NULL)),
  CONSTRAINT sat_payment_void_ck CHECK (
    (status = 'ANULADO') = (void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)
    AND (status = 'ANULADO' OR (void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL))),
  CONSTRAINT sat_payment_entry_ck CHECK ((status IN ('CONTABILIZADO', 'ANULADO')) = (entry_id IS NOT NULL)),
  CONSTRAINT sat_payment_tenant_id_uq UNIQUE (tenant_id, id),
  -- The number sort of UC-PAY-018, and BR-NUM-002's uniqueness.
  CONSTRAINT sat_payment_number_key UNIQUE (tenant_id, number),
  CONSTRAINT sat_payment_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT sat_payment_bank_ledger_fk FOREIGN KEY (tenant_id, bank_ledger_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT sat_payment_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT sat_payment_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- UC-PAY-018's default sort (payment date, number, id, descending) and its date range.
CREATE INDEX sat_payment_date_idx ON sat_payment (tenant_id, payment_date, number, id);
-- The total sort of UC-PAY-018, the id as its tie break.
CREATE INDEX sat_payment_total_idx ON sat_payment (tenant_id, total, id);
-- The month filter of UC-PAY-018.
CREATE INDEX sat_payment_month_idx ON sat_payment (tenant_id, period_month, id);
-- The bank account filter of UC-PAY-018, and the bank account's foreign key.
CREATE INDEX sat_payment_bank_account_idx ON sat_payment (tenant_id, bank_account_id, payment_date, number);
-- The approver's tray (UC-PAY-018, status=PENDIENTE_APROBACION).
CREATE INDEX sat_payment_pending_idx ON sat_payment (tenant_id, payment_date, number, id) WHERE status = 'PENDIENTE_APROBACION';
-- One payment per entry (ADR-0016); also the entry's foreign key.
CREATE UNIQUE INDEX sat_payment_entry_key ON sat_payment (tenant_id, entry_id) WHERE entry_id IS NOT NULL;
-- BR-PAY-027: a BancaSAT reference once per company among the payments that have one and are not rejected (behind UC-PAY-024 E6).
CREATE UNIQUE INDEX sat_payment_reference_uq ON sat_payment (tenant_id, reference_key) WHERE reference IS NOT NULL AND status <> 'RECHAZADO';
-- Foreign keys.
CREATE INDEX sat_payment_bank_ledger_idx ON sat_payment (tenant_id, bank_ledger_account_id);
CREATE INDEX sat_payment_round_idx ON sat_payment (tenant_id, current_round_id);

-- ---- sat_payment_line ------------------------------------------------------------------------------------------------------------

CREATE TABLE sat_payment_line (
  tenant_id       uuid     NOT NULL REFERENCES tenant (id),
  payment_id      uuid     NOT NULL,
  line_no         integer  NOT NULL CONSTRAINT sat_payment_line_no_ck CHECK (line_no BETWEEN 1 AND 10000),
  withholding_id  uuid     NOT NULL,
  -- Cents: the withholding's amount, copied (a withholding's amount is frozen).
  amount          bigint   NOT NULL CONSTRAINT sat_payment_line_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  -- A payment's lines in order (UC-PAY-019), and the payment foreign key's index.
  PRIMARY KEY (tenant_id, payment_id, line_no),
  -- A withholding once per payment.
  CONSTRAINT sat_payment_line_withholding_uq UNIQUE (tenant_id, payment_id, withholding_id),
  CONSTRAINT sat_payment_line_payment_fk FOREIGN KEY (tenant_id, payment_id) REFERENCES sat_payment (tenant_id, id),
  CONSTRAINT sat_payment_line_withholding_fk FOREIGN KEY (tenant_id, withholding_id) REFERENCES isr_withholding (tenant_id, id)
);

-- A withholding's payments to SAT (the withholdings list's reference, the row checks), and the withholding foreign key's index.
CREATE INDEX sat_payment_line_withholding_idx ON sat_payment_line (tenant_id, withholding_id) INCLUDE (payment_id, amount);

-- The withholding's payment to SAT (V20261210000100 left the column open); a full index, since the foreign key's own lookups and the
-- payment's agreement check read it by payment.
ALTER TABLE isr_withholding ADD CONSTRAINT isr_withholding_sat_payment_fk
  FOREIGN KEY (tenant_id, sat_payment_id) REFERENCES sat_payment (tenant_id, id);
CREATE INDEX isr_withholding_sat_payment_idx ON isr_withholding (tenant_id, sat_payment_id);

-- ---- the payment's own guards ----------------------------------------------------------------------------------------------------

CREATE FUNCTION sat_payment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
BEGIN
  -- No row (an unknown round) leaves every field of r null, which the checks below refuse.
  SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'SAT_PAYMENT' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'sat_payment %: the round is not this payment''s', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE_APROBACION' OR NEW.version <> 1 OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'sat_payment %: a payment is inserted PENDIENTE_APROBACION at version 1, with no entry', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-027: its first round, open and just submitted by whoever prepared the payment.
    IF r.status IS DISTINCT FROM 'OPEN' OR r.number IS DISTINCT FROM 1
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                         AND actor_id = NEW.created_by)
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT') THEN
      RAISE EXCEPTION 'sat_payment %: a new payment names its first round, open and just submitted by its preparer (BR-PAY-027)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-027, BR-PAY-018: an active bank account of the company, and the ledger account it names now.
    IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                    WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.active
                      AND b.ledger_account_id = NEW.bank_ledger_account_id) THEN
      RAISE EXCEPTION 'sat_payment %: prepared from an active bank account, crediting its ledger account (BR-PAY-027, BR-PAY-018)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.reference IS NOT NULL AND NEW.reference_set_by IS DISTINCT FROM NEW.created_by THEN
      RAISE EXCEPTION 'sat_payment %: a reference given at preparation is its preparer''s (BR-PAY-029)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- The generated key is not computed yet in a BEFORE trigger (NEW holds null); it follows the reference, which is compared below.
  IF (to_jsonb(NEW) - ARRAY['status', 'entry_id', 'void_reason', 'voided_at', 'voided_by', 'reference', 'reference_key',
                            'reference_set_at', 'reference_set_by', 'updated_at', 'updated_by', 'version'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'entry_id', 'void_reason', 'voided_at', 'voided_by', 'reference', 'reference_key',
                                             'reference_set_at', 'reference_set_by', 'updated_at', 'updated_by', 'version']) THEN
    RAISE EXCEPTION 'sat_payment %: only the status, its entry, the void, the reference and the update trace change (BR-PAY-027)',
      OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'sat_payment %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-029: the reference is given or changed only on a posted payment, in a change of its own.
  IF NEW.reference IS DISTINCT FROM OLD.reference OR NEW.reference_set_at IS DISTINCT FROM OLD.reference_set_at
     OR NEW.reference_set_by IS DISTINCT FROM OLD.reference_set_by THEN
    IF NOT (OLD.status = 'CONTABILIZADO' AND NEW.status = 'CONTABILIZADO' AND NEW.reference IS NOT NULL
            AND NEW.reference_set_at IS NOT NULL AND NEW.reference_set_by IS NOT NULL) THEN
      RAISE EXCEPTION 'sat_payment %: the reference is set or changed only on a posted payment, by a change of its own (BR-PAY-029)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.status = OLD.status THEN
    -- Only a posted payment's reference changes with its status kept: the entry and the void stay, and a pending, rejected or voided
    -- payment is final until its transition.
    IF OLD.status <> 'CONTABILIZADO'
       OR NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.void_reason IS DISTINCT FROM OLD.void_reason
       OR NEW.voided_at IS DISTINCT FROM OLD.voided_at OR NEW.voided_by IS DISTINCT FROM OLD.voided_by THEN
      RAISE EXCEPTION 'sat_payment %: the status changes with its entry and its void, and only a posted payment''s reference changes alone (BR-PAY-027)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'CONTABILIZADO' THEN
    IF r.status IS DISTINCT FROM 'APPROVED' THEN
      RAISE EXCEPTION 'sat_payment %: CONTABILIZADO only with its round approved (BR-PAY-027)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'RECHAZADO' THEN
    IF r.status IS DISTINCT FROM 'REJECTED' THEN
      RAISE EXCEPTION 'sat_payment %: RECHAZADO only with its round rejected (BR-PAY-027)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO' THEN
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id THEN
      RAISE EXCEPTION 'sat_payment %: a void keeps its entry (BR-PAY-027)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-007: whoever prepared a payment cannot void it, the owner role included.
    IF NEW.voided_by IS NOT DISTINCT FROM OLD.created_by THEN
      RAISE EXCEPTION 'sat_payment %: whoever prepared a payment cannot void it (BR-APR-007)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'sat_payment %: % to % is not a transition of BR-PAY-027', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER sat_payment_guard_tg BEFORE INSERT OR UPDATE ON sat_payment
  FOR EACH ROW EXECUTE FUNCTION sat_payment_guard();
CREATE TRIGGER sat_payment_no_delete_tg BEFORE DELETE ON sat_payment FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER sat_payment_no_truncate_tg BEFORE TRUNCATE ON sat_payment FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- Lines are written once with their payment, for the owner too.
CREATE FUNCTION sat_payment_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'sat_payment_line: a line is written once with its payment, never changed or removed'
    USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER sat_payment_line_guard_tg BEFORE UPDATE OR DELETE ON sat_payment_line
  FOR EACH ROW EXECUTE FUNCTION sat_payment_line_guard();
CREATE TRIGGER sat_payment_line_no_truncate_tg BEFORE TRUNCATE ON sat_payment_line FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the checks at commit --------------------------------------------------------------------------------------------------------

-- The lines, the total and the withholdings (BR-PAY-027): 1 to line_count lines numbered 1..line_count, the total their sum, each line's
-- withholding of the payment's month, dated on or before the payment date, of the amount copied, and where the payment's state puts it.
-- Set-based: it runs once per payment.
CREATE FUNCTION sat_payment_lines_agree(p_tenant uuid, p_payment uuid) RETURNS void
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

-- One line's withholding, as sat_payment_lines_agree reads each: run by a line's insert and by a withholding's change of state.
CREATE FUNCTION sat_payment_withholding_agrees(p_tenant uuid, p_payment uuid, p_withholding uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p  record;
BEGIN
  SELECT * INTO p FROM public.sat_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sat_payment_line: its payment % does not exist', p_payment USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.sat_payment_line l
         JOIN public.isr_withholding w ON w.tenant_id = l.tenant_id AND w.id = l.withholding_id
        WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id AND l.withholding_id = p_withholding AND l.line_no <= p.line_count
          AND w.amount = l.amount AND w.period_month = p.period_month AND w.withholding_date <= p.payment_date
          AND CASE p.status
                WHEN 'PENDIENTE_APROBACION' THEN w.status = 'EN_PAGO_SAT' AND w.sat_payment_id = p.id
                WHEN 'CONTABILIZADO' THEN w.status = 'PAGADA_SAT' AND w.sat_payment_id = p.id
                ELSE w.sat_payment_id IS DISTINCT FROM p.id
              END) THEN
    RAISE EXCEPTION 'sat_payment %: a line''s withholding is of its month and amount, dated on or before the payment, in the state its payment puts it in (BR-PAY-027, BR-PAY-005)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The payment and its entry (BR-PAY-027, BR-PAY-018, BR-JRN-014): a pending or rejected payment has no entry; a posted or voided one has
-- its own, of its date and total, posted while it is posted and voided once annulled, with one debit line per account its withholdings
-- credited (the sum of their amounts, no dimension) and, last, the credit of the total on the bank's ledger account (no dimension). Its
-- bank account has movements and still names that ledger account (BR-TRE-008).
CREATE FUNCTION sat_payment_entry_agrees(p_tenant uuid, p_payment uuid) RETURNS void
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
  SELECT count(DISTINCT w.account_id) INTO g
    FROM public.sat_payment_line l
    JOIN public.isr_withholding w ON w.tenant_id = l.tenant_id AND w.id = l.withholding_id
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
    RAISE EXCEPTION 'sat_payment %: its entry has one debit line per account its withholdings credited and the bank''s credit last (BR-PAY-027)',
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
                                          JOIN public.isr_withholding w ON w.tenant_id = sl.tenant_id AND w.id = sl.withholding_id
                                         WHERE sl.tenant_id = p.tenant_id AND sl.payment_id = p.id AND w.account_id = l.account_id),
                                       -1)))) THEN
    RAISE EXCEPTION 'sat_payment %: each debit of its entry is the sum of the withholdings of one account and its last line credits the bank''s ledger account for the total, with no dimension (BR-PAY-027)',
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

-- A payment's insert or change checks its lines and its entry; a line's insert checks its own withholding.
CREATE FUNCTION sat_payment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'sat_payment_line' THEN
    PERFORM public.sat_payment_withholding_agrees(NEW.tenant_id, NEW.payment_id, NEW.withholding_id);
    RETURN NULL;
  END IF;
  PERFORM public.sat_payment_lines_agree(NEW.tenant_id, NEW.id);
  PERFORM public.sat_payment_entry_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER sat_payment_check_tg
  AFTER INSERT OR UPDATE ON sat_payment DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sat_payment_check();
CREATE CONSTRAINT TRIGGER sat_payment_line_check_tg
  AFTER INSERT ON sat_payment_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sat_payment_check();

-- The journal's side: an entry naming a payment to SAT is that payment's entry, and agrees with it whenever it is inserted or changes
-- state (a void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_sat_payment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.sat_payment p
                  WHERE p.tenant_id = NEW.tenant_id AND p.id = NEW.document_id AND p.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a payment to SAT is that payment''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.sat_payment_entry_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_sat_payment_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'SAT_PAYMENT') EXECUTE FUNCTION journal_entry_sat_payment_check();

-- The withholding's side (V20261210000100's definition restated): a withholding inserted checks its supplier payment (the payment's
-- entry and its withholdings); one whose state changes checks its own row against the payment it names or has left (a change to a
-- state of the same payment needs no recheck of the supplier payment, whose agreement accepts every state but ANULADA); an annulment
-- checks the supplier payment again. A change of the certificate alone fires nothing (the trigger is on the status).
CREATE OR REPLACE FUNCTION isr_withholding_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' OR NEW.status = 'ANULADA' THEN
    PERFORM public.supplier_payment_entry_agrees(NEW.tenant_id, NEW.source_id);
  END IF;
  IF TG_OP = 'UPDATE' THEN
    IF NEW.sat_payment_id IS NOT NULL THEN
      PERFORM public.sat_payment_withholding_agrees(NEW.tenant_id, NEW.sat_payment_id, NEW.id);
    END IF;
    IF OLD.sat_payment_id IS NOT NULL AND NEW.sat_payment_id IS DISTINCT FROM OLD.sat_payment_id THEN
      PERFORM public.sat_payment_withholding_agrees(NEW.tenant_id, OLD.sat_payment_id, NEW.id);
    END IF;
  END IF;
  RETURN NULL;
END
$$;

-- Called by the trigger functions above, which run as the application role.
GRANT EXECUTE ON FUNCTION sat_payment_lines_agree(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION sat_payment_withholding_agrees(uuid, uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION sat_payment_entry_agrees(uuid, uuid) TO bba_app;

-- ---- isolation and grants --------------------------------------------------------------------------------------------------------

ALTER TABLE sat_payment ENABLE ROW LEVEL SECURITY;
ALTER TABLE sat_payment FORCE ROW LEVEL SECURITY;
CREATE POLICY sat_payment_isolation ON sat_payment
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE sat_payment_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE sat_payment_line FORCE ROW LEVEL SECURITY;
CREATE POLICY sat_payment_line_isolation ON sat_payment_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PAY-020 inserts the payment (status, version and the generated key take their defaults) and its lines; UC-PAY-021..023 move its
-- state; UC-PAY-024 sets the reference. Nothing deletes one.
GRANT SELECT ON sat_payment TO bba_app;
GRANT INSERT (id, tenant_id, number, kind, period_month, bank_account_id, bank_ledger_account_id, method, reference, reference_set_at,
  reference_set_by, payment_date, total, line_count, notes, current_round_id, created_at, created_by, updated_at, updated_by)
  ON sat_payment TO bba_app;
GRANT UPDATE (status, entry_id, void_reason, voided_at, voided_by, reference, reference_set_at, reference_set_by, updated_at, updated_by,
  version) ON sat_payment TO bba_app;
GRANT SELECT, INSERT ON sat_payment_line TO bba_app;
