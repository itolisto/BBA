-- Supplier payments and their lines (the "aplicaciones" of a payment to the invoices it pays); the supplier's stored balance
-- follows them. Owning module: purchasing. Implements: UC-PAY-006..011, and the 6c-2 changes of UC-PAY-001/002/004/005;
-- BR-PAY-006 (the content), BR-PAY-011 (an invoice with a pending or posted payment is not voided), BR-PAY-013 (pending
-- payments hold their amounts), BR-PAY-016 (a cheque number once per bank account), BR-PAY-017 (the status tied to the round),
-- BR-PAY-018 (the posting), BR-PAY-019 (the void), BR-TRE-008 (a posted payment counts as a movement of its bank account),
-- BR-JRN-014, BR-JRN-015 (the proof of the copied lines; the exemption it proves is V20261123160300__jrn_payment_line_exemption, applied after this migration), BR-NUM-002 (`PAG-YYYY-NNNNNN`), ADR-0017 (amendment 3).
--
-- The database keeps the invariants for every writer, the owner role included (TC-PAY-009-09 breaks each one):
-- - supplier_payment_guard: a payment is inserted PENDIENTE_APROBACION at version 1, naming its own first round, OPEN and just
--   submitted by the payment's creator, and the ledger account of its active bank account; the only changes are
--   PENDIENTE_APROBACION to CONTABILIZADO (the round APPROVED, the entry set) or to RECHAZADO (the round REJECTED), and
--   CONTABILIZADO to ANULADO (the void columns); every other column is frozen; RECHAZADO and ANULADO are terminal; no delete.
-- - supplier_payment_line_guard: a line is never updated or deleted (no grant either).
-- - supplier_payment_check (deferred, at commit, on the payment and on its lines): the lines and the total agree
--   (supplier_payment_lines_agree), what the invoices' payments hold stays within each invoice's total and the invoice is recorded
--   (supplier_invoice_payments_hold), and the payment and its entry agree, with the bank account's mark (supplier_payment_entry_agrees).
-- - supplier_invoice_check (V20261123140200) replaced: an invoice that changes (its void) also runs supplier_invoice_payments_hold,
--   so an invoice set to ANULADA with a pending or posted payment is refused at commit (BR-PAY-011).
-- - journal_entry_supplier_payment_tg (deferred, on journal_entry, WHEN document_type = 'SUPPLIER_PAYMENT'): an entry of a payment is
--   that payment's entry and agrees with it, its debit lines copying the credit lines of the paid invoices' entries (BR-JRN-015),
--   so the entry cannot be voided from the journal alone (BR-JRN-014), and the ledger guard's exemption of those lines (migration
--   V20261123160300__jrn_payment_line_exemption, after this one) is proven here. The sixth trigger on a lower module's table that names an upper module's table
--   (db/CLAUDE.md, "BBA addition").
-- - supplier_payment_cheque_uq: BR-PAY-016 behind the application's check.
-- - supplier_balance_write() (SECURITY DEFINER, V20261123140200) replaced to follow the payments too: - total when a payment becomes
--   CONTABILIZADO, + total when it becomes ANULADO (supplier_payment_balance_tg), by delta under the supplier's row lock that every
--   writer takes first; no new definer function. supplier_balance_drift() replaced: the live invoices less the posted payments.
--
-- Lock order of every writer (UseCase-PAY.md, "The payments' lock order"): prepare: the invoices FOR NO KEY UPDATE in id order,
-- the supplier, the bank account FOR SHARE, the PAG counter. Approve: the payment, its round, its invoices in id order, the
-- supplier, the bank account FOR NO KEY UPDATE, the posting. Reject: the payment, its round. Void: the payment, its invoices in id
-- order, the supplier, the void of the entry. The commit-time check of what an invoice's payments hold locks the invoice again
-- (FOR NO KEY UPDATE), so two writers that skip the application cannot both pass it unseen (the stance of
-- purchase_order_billing_agrees, db-reviewer 2026-11-23, W1); every application writer already holds it.
--
-- Standard columns: supplier_payment. Not on supplier_payment_line (written once with its payment, which carries the version and
-- who changed it).

-- ---- supplier_payment ------------------------------------------------------------------------------------------------------------

CREATE TABLE supplier_payment (
  id                      uuid        PRIMARY KEY,
  tenant_id               uuid        NOT NULL REFERENCES tenant (id),
  number                  text        COLLATE "C" NOT NULL CONSTRAINT supplier_payment_number_ck
                                        CHECK (number ~ '^PAG-[0-9]{4}-[0-9]{6,7}$'),
  supplier_id             uuid        NOT NULL,
  bank_account_id         uuid        NOT NULL,
  -- BR-PAY-018: the bank account's ledger account read at the preparation, the account the entry credits.
  bank_ledger_account_id  uuid        NOT NULL,
  method                  text        NOT NULL CONSTRAINT supplier_payment_method_ck
                                        CHECK (method IN ('CHEQUE', 'TRANSFERENCIA', 'ACH', 'ELECTRONICO')),
  -- BR-PAY-006: the cheque number or the bank's reference, trimmed.
  reference               text        NOT NULL CONSTRAINT supplier_payment_reference_ck
                                        CHECK (reference ~ '^[A-Za-z0-9/ -]{1,40}$' AND btrim(reference) = reference),
  -- BR-PAY-016 compares it upper-cased without spaces: a plain column, so the check's lookup is an index condition under RLS
  -- (the stance of supplier_invoice's DTE keys).
  reference_key           text        NOT NULL GENERATED ALWAYS AS (upper(replace(reference, ' ', ''))) STORED,
  payment_date            date        NOT NULL CONSTRAINT supplier_payment_date_ck CHECK (payment_date >= DATE '2026-01-01'),
  currency                text        NOT NULL DEFAULT 'GTQ' CONSTRAINT supplier_payment_currency_ck CHECK (currency = 'GTQ'),
  -- Cents: the entry's credit to the bank is the total, and a journal line is at most Q10,000,000,000.00 (BR-JRN-012).
  total                   bigint      NOT NULL CONSTRAINT supplier_payment_total_ck CHECK (total BETWEEN 1 AND 1000000000000),
  line_count              smallint    NOT NULL CONSTRAINT supplier_payment_line_count_ck CHECK (line_count BETWEEN 1 AND 50),
  notes                   text        CONSTRAINT supplier_payment_notes_ck CHECK (char_length(notes) BETWEEN 1 AND 500),
  status                  text        NOT NULL DEFAULT 'PENDIENTE_APROBACION' CONSTRAINT supplier_payment_status_ck
                                        CHECK (status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO', 'RECHAZADO', 'ANULADO')),
  current_round_id        uuid        NOT NULL,
  entry_id                uuid,
  void_reason             text        CONSTRAINT supplier_payment_void_reason_ck
                                        CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500),
  voided_at               timestamptz,
  voided_by               uuid,
  created_at              timestamptz NOT NULL DEFAULT now(),
  created_by              uuid        NOT NULL,
  updated_at              timestamptz NOT NULL DEFAULT now(),
  updated_by              uuid,
  version                 bigint      NOT NULL DEFAULT 1,
  -- BR-NUM-002: the number's year is the payment date's.
  CONSTRAINT supplier_payment_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM payment_date)::integer),
  CONSTRAINT supplier_payment_void_ck CHECK (
    (status = 'ANULADO') = (void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)
    AND (status = 'ANULADO' OR (void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL))),
  CONSTRAINT supplier_payment_entry_ck CHECK ((status IN ('CONTABILIZADO', 'ANULADO')) = (entry_id IS NOT NULL)),
  CONSTRAINT supplier_payment_tenant_id_uq UNIQUE (tenant_id, id),
  -- The number sort of UC-PAY-006, and BR-NUM-002's uniqueness.
  CONSTRAINT supplier_payment_number_key UNIQUE (tenant_id, number),
  CONSTRAINT supplier_payment_supplier_fk FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier (tenant_id, id),
  CONSTRAINT supplier_payment_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT supplier_payment_bank_ledger_fk FOREIGN KEY (tenant_id, bank_ledger_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT supplier_payment_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT supplier_payment_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- UC-PAY-006's default sort (payment date, number, id, descending) and its date range.
CREATE INDEX supplier_payment_date_idx ON supplier_payment (tenant_id, payment_date, number, id);
-- The total sort of UC-PAY-006, the id as its tie break.
CREATE INDEX supplier_payment_total_idx ON supplier_payment (tenant_id, total, id);
-- The supplier filter of UC-PAY-006 (the supplier's page, UC-SUP-002 A4), and the supplier's foreign key.
CREATE INDEX supplier_payment_supplier_idx ON supplier_payment (tenant_id, supplier_id, payment_date, number);
-- The bank account filter of UC-PAY-006 (UC-TRE-002's "Ver pagos"), and the bank account's foreign key.
CREATE INDEX supplier_payment_bank_account_idx ON supplier_payment (tenant_id, bank_account_id, payment_date, number);
-- The approver's tray (UC-PAY-006, status=PENDIENTE_APROBACION).
CREATE INDEX supplier_payment_pending_idx ON supplier_payment (tenant_id, payment_date, number, id)
  WHERE status = 'PENDIENTE_APROBACION';
-- One payment per entry (ADR-0016); also the entry's foreign key.
CREATE UNIQUE INDEX supplier_payment_entry_key ON supplier_payment (tenant_id, entry_id) WHERE entry_id IS NOT NULL;
-- BR-PAY-016: a cheque number once per bank account among the payments not rejected (behind UC-PAY-008 E8).
CREATE UNIQUE INDEX supplier_payment_cheque_uq ON supplier_payment (tenant_id, bank_account_id, reference_key)
  WHERE method = 'CHEQUE' AND status <> 'RECHAZADO';
-- Foreign keys.
CREATE INDEX supplier_payment_bank_ledger_idx ON supplier_payment (tenant_id, bank_ledger_account_id);
CREATE INDEX supplier_payment_round_idx ON supplier_payment (tenant_id, current_round_id);

-- ---- supplier_payment_line -------------------------------------------------------------------------------------------------------

CREATE TABLE supplier_payment_line (
  tenant_id   uuid     NOT NULL REFERENCES tenant (id),
  payment_id  uuid     NOT NULL,
  line_no     smallint NOT NULL CONSTRAINT supplier_payment_line_no_ck CHECK (line_no BETWEEN 1 AND 50),
  invoice_id  uuid     NOT NULL,
  -- Cents: the part of the payment applied to the invoice (BR-PAY-006).
  amount      bigint   NOT NULL CONSTRAINT supplier_payment_line_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  -- A payment's lines in order (UC-PAY-007), the deferred checks, and the payment foreign key's index.
  PRIMARY KEY (tenant_id, payment_id, line_no),
  -- An invoice once per payment (BR-PAY-006).
  CONSTRAINT supplier_payment_line_invoice_uq UNIQUE (tenant_id, payment_id, invoice_id),
  CONSTRAINT supplier_payment_line_payment_fk FOREIGN KEY (tenant_id, payment_id) REFERENCES supplier_payment (tenant_id, id),
  CONSTRAINT supplier_payment_line_invoice_fk FOREIGN KEY (tenant_id, invoice_id) REFERENCES supplier_invoice (tenant_id, id)
);

-- An invoice's balance and pending amounts (UC-PAY-001, UC-PAY-002, UC-PAY-005, the checks of preparation, approval and the
-- invoice's void, the commit-time hold check), and the invoice foreign key's index.
CREATE INDEX supplier_payment_line_invoice_idx ON supplier_payment_line (tenant_id, invoice_id) INCLUDE (payment_id, amount);

-- ---- the payment's own guards ----------------------------------------------------------------------------------------------------

CREATE FUNCTION supplier_payment_guard() RETURNS trigger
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

  -- The generated key is not computed yet in a BEFORE trigger (NEW holds null); it follows the reference, compared here.
  IF (to_jsonb(NEW) - ARRAY['status', 'entry_id', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version',
                            'reference_key'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'entry_id', 'void_reason', 'voided_at', 'voided_by', 'updated_at',
                                             'updated_by', 'version', 'reference_key']) THEN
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
  ELSE
    RAISE EXCEPTION 'supplier_payment %: % to % is not a transition of BR-PAY-017 or BR-PAY-019', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER supplier_payment_guard_tg BEFORE INSERT OR UPDATE ON supplier_payment
  FOR EACH ROW EXECUTE FUNCTION supplier_payment_guard();
CREATE TRIGGER supplier_payment_no_delete_tg BEFORE DELETE ON supplier_payment FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER supplier_payment_no_truncate_tg BEFORE TRUNCATE ON supplier_payment
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- Lines are written once with their payment, for the owner too.
CREATE FUNCTION supplier_payment_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'supplier_payment_line: a line is written once with its payment, never changed or removed'
    USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER supplier_payment_line_guard_tg BEFORE UPDATE OR DELETE ON supplier_payment_line
  FOR EACH ROW EXECUTE FUNCTION supplier_payment_line_guard();
CREATE TRIGGER supplier_payment_line_no_truncate_tg BEFORE TRUNCATE ON supplier_payment_line
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the checks at commit --------------------------------------------------------------------------------------------------------

-- The lines and the total (BR-PAY-006): 1 to 50 lines numbered 1 to line_count, the total their sum, each line's invoice of the
-- payment's supplier and dated on or before the payment date.
CREATE FUNCTION supplier_payment_lines_agree(p_tenant uuid, p_payment uuid) RETURNS void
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
  SELECT count(*) AS n, max(l.line_no) AS hi, sum(l.amount) AS amount,
         bool_and(i.supplier_id = p.supplier_id AND i.invoice_date <= p.payment_date) AS theirs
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
  IF NOT s.theirs THEN
    RAISE EXCEPTION 'supplier_payment %: each line pays an invoice of its supplier dated on or before it (BR-PAY-006)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- BR-PAY-013, BR-PAY-011: what an invoice's pending and posted payments hold is at most its total, and only a recorded invoice
-- is held. The invoice's row is locked first, as every application writer of its payments and its void locks it.
CREATE FUNCTION supplier_invoice_payments_hold(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i     record;
  held  numeric;
BEGIN
  SELECT number, status, total INTO i FROM public.supplier_invoice WHERE tenant_id = p_tenant AND id = p_invoice FOR NO KEY UPDATE;
  SELECT coalesce(sum(l.amount), 0) INTO held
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
END
$$;

-- The payment and its entry (ADR-0016, BR-JRN-014, BR-JRN-015, BR-PAY-018, BR-TRE-008): a pending or rejected payment has no
-- entry; a posted one names a POSTED entry and a voided one a VOIDED entry, its own (PURCHASING, EG, SUPPLIER_PAYMENT, MAIN),
-- dated the payment date, of its total, its reference the payment's number, of line_count + 1 lines: line n the debit of the
-- payment's line n on the account and the four dimension values of a credit line of the entry of the invoice it pays, for its
-- amount (at most that credit), and the last line the credit of the total on bank_ledger_account_id with no dimension. Its bank
-- account has movements and still names that ledger account.
CREATE FUNCTION supplier_payment_entry_agrees(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p  record;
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
    RETURN;
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = p.tenant_id AND e.id = p.entry_id AND e.origin = 'PURCHASING' AND e.type = 'EG'
          AND e.document_type = 'SUPPLIER_PAYMENT' AND e.document_id = p.id AND e.document_purpose = 'MAIN'
          AND e.entry_date = p.payment_date AND e.total = p.total AND e.reference = p.number
          AND e.line_count = p.line_count + 1
          AND e.status = CASE p.status WHEN 'CONTABILIZADO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'supplier_payment %: its entry must be its own, of its date and total, posted while it is posted and voided once it is annulled (BR-JRN-014, BR-PAY-018)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = p.tenant_id AND l.entry_id = p.entry_id)
       <> p.line_count + 1
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = p.tenant_id AND l.entry_id = p.entry_id
          AND NOT (
            (l.line_no = p.line_count + 1 AND l.debit = 0 AND l.credit = p.total AND l.account_id = p.bank_ledger_account_id
             AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR EXISTS (
              SELECT 1 FROM public.supplier_payment_line pl
                JOIN public.supplier_invoice i ON i.tenant_id = pl.tenant_id AND i.id = pl.invoice_id
                JOIN public.journal_entry_line il ON il.tenant_id = i.tenant_id AND il.entry_id = i.entry_id
               WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.line_no = l.line_no
                 AND l.debit = pl.amount AND l.credit = 0 AND il.credit >= pl.amount AND il.account_id = l.account_id
                 AND il.branch_id IS NOT DISTINCT FROM l.branch_id AND il.cost_center_id IS NOT DISTINCT FROM l.cost_center_id
                 AND il.business_line_id IS NOT DISTINCT FROM l.business_line_id
                 AND il.project_id IS NOT DISTINCT FROM l.project_id))) THEN
    RAISE EXCEPTION 'supplier_payment %: each debit of its entry copies a credit line of the entry of the invoice it pays, and its last line credits the bank''s ledger account for the total (BR-JRN-015, BR-PAY-018)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                  WHERE b.tenant_id = p.tenant_id AND b.id = p.bank_account_id AND b.has_movements
                    AND b.ledger_account_id = p.bank_ledger_account_id) THEN
    RAISE EXCEPTION 'supplier_payment %: its bank account is marked as having movements and still names the account it credited (BR-TRE-008)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- Each event is checked at commit against the rows as they stand then. A line's insert checks its payment's lines and its
-- invoice's holds; a payment's insert or change checks its lines and its entry, and, while it holds amounts (pending or posted),
-- each of its invoices' holds. A rejection or a void only frees what was held, so it locks no invoice.
CREATE FUNCTION supplier_payment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_invoice uuid;
BEGIN
  IF TG_TABLE_NAME = 'supplier_payment_line' THEN
    PERFORM public.supplier_payment_lines_agree(NEW.tenant_id, NEW.payment_id);
    PERFORM public.supplier_invoice_payments_hold(NEW.tenant_id, NEW.invoice_id);
    RETURN NULL;
  END IF;
  PERFORM public.supplier_payment_lines_agree(NEW.tenant_id, NEW.id);
  PERFORM public.supplier_payment_entry_agrees(NEW.tenant_id, NEW.id);
  IF NEW.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') THEN
    FOR v_invoice IN SELECT invoice_id FROM public.supplier_payment_line WHERE tenant_id = NEW.tenant_id AND payment_id = NEW.id
                      ORDER BY invoice_id LOOP
      PERFORM public.supplier_invoice_payments_hold(NEW.tenant_id, v_invoice);
    END LOOP;
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER supplier_payment_check_tg
  AFTER INSERT OR UPDATE ON supplier_payment DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION supplier_payment_check();
CREATE CONSTRAINT TRIGGER supplier_payment_line_check_tg
  AFTER INSERT ON supplier_payment_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION supplier_payment_check();

-- The journal's side: an entry naming a supplier payment is that payment's entry, and agrees with it whenever it is inserted or
-- changes state (a void of the entry alone is refused at commit, BR-JRN-014; a payment entry whose debit lines are not its
-- invoices' credit lines is refused, BR-JRN-015).
CREATE FUNCTION journal_entry_supplier_payment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.supplier_payment p
                  WHERE p.tenant_id = NEW.tenant_id AND p.id = NEW.document_id AND p.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a supplier payment is that payment''s entry (BR-JRN-014, BR-JRN-015)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.supplier_payment_entry_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_supplier_payment_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'SUPPLIER_PAYMENT') EXECUTE FUNCTION journal_entry_supplier_payment_check();

-- The invoice's side (V20261123140200's definition, plus the holds of its payments): an invoice set to ANULADA has no pending or
-- posted payment (BR-PAY-011). Replaced with CREATE OR REPLACE, which keeps its triggers (db/CLAUDE.md, "Migrations").
CREATE OR REPLACE FUNCTION supplier_invoice_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'supplier_invoice_line' THEN
    PERFORM public.supplier_invoice_lines_agree(NEW.tenant_id, NEW.invoice_id);
    RETURN NULL;
  END IF;
  PERFORM public.supplier_invoice_lines_agree(NEW.tenant_id, NEW.id);
  -- First of the void's checks, so a void with a payment names its own cause.
  IF TG_OP = 'UPDATE' THEN
    PERFORM public.supplier_invoice_payments_hold(NEW.tenant_id, NEW.id);
  END IF;
  IF NEW.purchase_order_id IS NOT NULL THEN
    PERFORM public.purchase_order_billing_agrees(NEW.tenant_id, NEW.purchase_order_id);
  END IF;
  PERFORM public.supplier_invoice_entry_agrees(NEW.tenant_id, NEW.id);
  PERFORM public.supplier_invoice_stock_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

-- Called by the trigger functions above, which run as the application role.
GRANT EXECUTE ON FUNCTION supplier_payment_lines_agree(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION supplier_invoice_payments_hold(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION supplier_payment_entry_agrees(uuid, uuid) TO bba_app;

-- ---- the supplier's balance (C-004) ----------------------------------------------------------------------------------------------

-- V20261123140200's definition with the payments' branch: on supplier_payment, - total when it becomes CONTABILIZADO and + total
-- when it becomes ANULADO; a preparation and a rejection change nothing. SECURITY DEFINER and the search path are restated, since
-- CREATE OR REPLACE replaces the whole definition; the owner and the revoked PUBLIC grant are kept.
CREATE OR REPLACE FUNCTION supplier_balance_write() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n      bigint;
  delta  bigint;
BEGIN
  IF TG_TABLE_NAME = 'supplier_payment' THEN
    IF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'CONTABILIZADO' THEN
      delta := -NEW.total;
    ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO' THEN
      delta := NEW.total;
    ELSE
      RETURN NULL;
    END IF;
    UPDATE public.supplier_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id AND supplier_id = NEW.supplier_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a payment' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  IF TG_OP = 'INSERT' THEN
    INSERT INTO public.supplier_balance (tenant_id, supplier_id, balance) VALUES (NEW.tenant_id, NEW.supplier_id, NEW.total)
    ON CONFLICT (tenant_id, supplier_id) DO UPDATE SET balance = public.supplier_balance.balance + EXCLUDED.balance;
  ELSIF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
    UPDATE public.supplier_balance SET balance = balance - OLD.total
     WHERE tenant_id = OLD.tenant_id AND supplier_id = OLD.supplier_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a voided invoice' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NULL;
END
$$;

REVOKE ALL ON FUNCTION supplier_balance_write() FROM PUBLIC;

CREATE TRIGGER supplier_payment_balance_tg AFTER UPDATE OF status ON supplier_payment
  FOR EACH ROW EXECUTE FUNCTION supplier_balance_write();

-- Drift check of C-004, replaced (same result columns): the suppliers of the bound tenant whose stored balance differs from their
-- live invoices' totals less their posted payments' totals, either way. Empty when all is well. Read only.
CREATE OR REPLACE FUNCTION supplier_balance_drift()
RETURNS TABLE (supplier_id uuid, stored_balance bigint, invoiced_balance numeric)
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH stored AS (
    SELECT b.supplier_id, b.balance FROM public.supplier_balance b WHERE b.tenant_id = public.app_current_tenant()
  ), owed AS (
    SELECT x.supplier_id, sum(x.amount) AS balance FROM (
      SELECT i.supplier_id, i.total AS amount FROM public.supplier_invoice i
       WHERE i.tenant_id = public.app_current_tenant() AND i.status = 'CONTABILIZADA'
      UNION ALL
      SELECT p.supplier_id, -p.total FROM public.supplier_payment p
       WHERE p.tenant_id = public.app_current_tenant() AND p.status = 'CONTABILIZADO'
    ) x
    GROUP BY x.supplier_id
  )
  SELECT coalesce(s.supplier_id, v.supplier_id), s.balance, v.balance
    FROM stored s FULL JOIN owed v ON v.supplier_id = s.supplier_id
   WHERE coalesce(s.balance, 0) <> coalesce(v.balance, 0)
   ORDER BY 1
$$;

-- ---- isolation and grants --------------------------------------------------------------------------------------------------------

ALTER TABLE supplier_payment ENABLE ROW LEVEL SECURITY;
ALTER TABLE supplier_payment FORCE ROW LEVEL SECURITY;
CREATE POLICY supplier_payment_isolation ON supplier_payment
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE supplier_payment_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE supplier_payment_line FORCE ROW LEVEL SECURITY;
CREATE POLICY supplier_payment_line_isolation ON supplier_payment_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PAY-008 inserts a payment (status and currency take their defaults) and its lines; UC-PAY-009 posts it, UC-PAY-011 rejects
-- it, UC-PAY-010 voids it. Nothing deletes a payment or updates or deletes a line; the balance is the definer trigger's.
GRANT SELECT ON supplier_payment TO bba_app;
GRANT INSERT (id, tenant_id, number, supplier_id, bank_account_id, bank_ledger_account_id, method, reference, payment_date, total,
  line_count, notes, current_round_id, created_at, created_by, updated_at, updated_by) ON supplier_payment TO bba_app;
GRANT UPDATE (status, entry_id, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON supplier_payment TO bba_app;
GRANT SELECT ON supplier_payment_line TO bba_app;
GRANT INSERT (tenant_id, payment_id, line_no, invoice_id, amount) ON supplier_payment_line TO bba_app;

-- Plans (db-reviewer 2026-11-23, EXPLAIN (ANALYZE, BUFFERS) as bba_app with the tenant bound, on a scratch PostgreSQL 18 with every
-- migration applied: 6 tenants of 5 000 invoices and 3 000 payments each, 1 to 3 lines per payment (about 6 000 lines a tenant;
-- 85% posted, 5% voided, 7% rejected, 3% pending), and one busy tenant at ten times that; ANALYZEd, warm):
--   UC-PAY-006 default page: backward scan of supplier_payment_date_idx, 0.055 ms, 54 buffers; offset 2 000 1.47 ms; a date range
--   0.04 ms; sort total (total_idx) 0.041 ms; -number (number_key, incremental sort) 0.052 ms; the supplier filter (supplier_idx)
--   0.049 ms; the bank account filter (bank_account_idx) 0.049 ms; status=PENDIENTE_APROBACION written as a literal
--   (pending_idx) 0.038 ms, 54 buffers (with a bound parameter the generic plan loses the partial index: 0.35 to 0.47 ms, about
--   9 ms for an empty tray at 30 000 payments); two statuses 0.041 ms; RECHAZADO 0.152 ms (date index and a filter); q 1.0 to
--   1.2 ms (a scan of the tenant's rows: not indexable). Busy tenant: default page 0.2 ms, offset 5 000 3.5 ms, q with no match
--   17.5 ms, pending 0.045 ms.
--   The cheque lookup (BR-PAY-016): supplier_payment_cheque_uq, 0.03 ms, 4 buffers. An invoice page's paid and pending sums (50
--   invoices): an index-only scan of supplier_payment_line_invoice_idx and the payment's key, 0.19 to 0.52 ms; one invoice's
--   payments 0.10 ms; the hold check's read 0.07 ms.
--   UC-PAY-005 with the payments: 7.9 to 8.2 ms (1.45 ms without them, the 6c-1 shape); one supplier 0.2 ms with the supplier in
--   the payments' read; the busy tenant 56.7 ms, near the 60 ms budget (both tables read whole): revisit at about 30 000 payments
--   or 40 000 invoices a year. supplier_balance_drift() 1.9 ms (3 000 payments), 9.9 ms (30 000).
--   Commit-time checks: supplier_payment_lines_agree of 50 lines 0.066 ms, supplier_payment_entry_agrees of a 51-line entry 0.51 ms,
--   supplier_invoice_payments_hold 0.034 ms; the COMMIT of a preparation of 3 lines 4.5 ms (50 lines 7.3 ms), of an approval of 3
--   lines 3.0 ms (50: 4.2 ms), of a void 0.76 ms (50: 2.6 ms).
