-- An advance's refund (RAN), slice 14c-1 part c (2026-12-11; gap G-20; N-10 b, 3.14 a, 14-v231 decision 2 RAN). Owning module:
-- purchasing. Implements: UC-PAY-031..034 (the refunds: list, see, record, void), UC-PAY-028 as revised (an advance's refunds),
-- UC-PAY-010 as revised (no void of the payment of an advance a live refund returns), UC-PAY-004 as revised (E18 names a refund);
-- BR-PAY-031 (Draft), BR-PAY-045, BR-TRE-008, BR-TRE-015, BR-TRE-016, BR-APR-007, BR-JRN-014, BR-JRN-018. After stage b's
-- V20261211180000__pay_invoice_advance; before treasury's V20261211200100 (the claim and the bank reference admit the type) and the
-- ledger's V20261211200200 (the journal admits PURCHASING + IN and the document ADVANCE_REFUND), so a type is admitted only once its
-- check exists (db-reviewer 2026-12-11, stage a W4).
--
-- 1. advance_refund: one row per refund (RAN-YYYY-NNNNNN, BR-NUM-002 as widened, the year of its date): money the supplier gives
--    back of a PAGADO advance into a GTQ bank account of the company, 1 cent up to the advance's open balance, dated from the payment
--    that paid the advance to today, with a bank reference (claimed DEPOSITO in treasury's registry, BR-TRE-018; the application's
--    claim, the registry has no agreement trigger) and optionally recorded from a bank statement line (BR-TRE-016). payment_id is the
--    supplier payment that paid the advance when the refund was recorded, frozen: the head of the refund's chain in the bank
--    reconciliation (treasury.api.BookItemChains, UC-TRE-011 A5), which never changes. The bank's ledger account and the advance's
--    account are stored as read at the record. Status CONTABILIZADO or ANULADO (its void, by another person, BR-APR-007).
-- 2. advance_refund_guard: inserted CONTABILIZADO at version 1 with no void; the only change is CONTABILIZADO -> ANULADO with the void's
--    reason, who and when (the updater, never the recorder), the version one up; every other column frozen. No delete, no truncate.
-- 3. advance_balance (live text: V20261211180000) restated whole: the live refunds lower the balance (BR-PAY-031, BR-PAY-045).
-- 4. advance_agrees (live text: V20261211180000) restated whole, one block added: a live refund keeps its advance PAGADO, and its
--    payment_id is the posted payment that pays the advance, so the payment's void waits for the refund's (BR-PAY-045 as revised).
-- 5. advance_refund_agrees(tenant, refund, recorded), the refund's agreement at commit (the document pattern of db/CLAUDE.md, "BBA
--    addition"): of a PROVEEDOR or IMPORTACION advance (an employee's waits for slice 14c-2) on whose account it credits, dated on or
--    after it; at its record, its payment posted, paying the advance and dated on or before it, its bank account GTQ, marked as having
--    movements (BR-TRE-008) and on the ledger account it debits, and, from a statement line, matched with that line alone in this
--    transaction within the line's window (BR-TRE-015); always its own entry (PURCHASING, IN, ADVANCE_REFUND, MAIN; document_date the
--    refund's date, BR-JRN-018 as every type since 13b; its amount and number; POSTED while CONTABILIZADO, VOIDED once ANULADO) of two
--    lines, line 1 the debit of the bank's ledger account with no dimension and line 2 the credit of the advance's account with the
--    advance's branch alone (the mirror of the payment's ANTICIPO debit); the line's claim held while CONTABILIZADO and released once
--    ANULADO (BR-TRE-016); then advance_agrees (the balance never below 0). Run by the refund's own deferred trigger, by the
--    journal's (journal_entry_advance_refund_tg, the thirty-first trigger on a lower module's table) and by the claim's
--    (bank_statement_line_claim_advance_refund_tg on treasury's claim, the thirty-second), each WHEN the type is ADVANCE_REFUND.
--    The entry copies no other entry's lines, so the ledger's line guard gains no exemption.
--
-- Lock order (UseCase-PAY.md, "The payments' lock order", slice 14c-1 part c): a refund takes the advance FOR NO KEY UPDATE, the bank
-- account (markUsed on its first movement, else FOR SHARE), from a line StatementPostings.lockLine, the reference's claim, the RAN
-- counter, Postings.post, claimAndMatch, the insert; its void the refund FOR NO KEY UPDATE, the advance FOR NO KEY UPDATE,
-- Postings.voidFor (EntryVoidHolds), the claim's release, the reference's release, the update. Neither takes the supplier, so the
-- supplier-before-advance order of the payments and the applications never cycles with them; a payment's void takes the supplier,
-- then the advance, under which it reads the live refunds.
--
-- RLS and FORCE on advance_refund as every table. The grants name the columns the application writes. No new definer function.

-- ---- 1. the refund -----------------------------------------------------------------------------------------------------------------

CREATE TABLE advance_refund (
  id                      uuid        PRIMARY KEY,
  tenant_id               uuid        NOT NULL REFERENCES tenant (id),
  -- BR-NUM-002 as widened (14-v231 decision 2): RAN-YYYY-NNNNNN, the year of its date.
  number                  text        COLLATE "C" NOT NULL CONSTRAINT advance_refund_number_ck CHECK (number ~ '^RAN-[0-9]{4}-[0-9]{6,}$'),
  advance_id              uuid        NOT NULL,
  -- The supplier payment that paid the advance at the record: the refund's chain head (UC-TRE-011 A5), frozen.
  payment_id              uuid        NOT NULL,
  bank_account_id         uuid        NOT NULL,
  -- The bank's ledger account it debits and the advance's account it credits, as read at the record.
  bank_ledger_account_id  uuid        NOT NULL,
  credit_account_id       uuid        NOT NULL,
  refund_date             date        NOT NULL CONSTRAINT advance_refund_date_ck CHECK (refund_date >= DATE '2026-01-01'),
  amount                  bigint      NOT NULL CONSTRAINT advance_refund_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  -- The bank's deposit reference (BR-TRE-018).
  reference               text        NOT NULL CONSTRAINT advance_refund_reference_ck
                                        CHECK (btrim(reference) = reference AND char_length(reference) BETWEEN 1 AND 40
                                               AND reference !~ '[\x01-\x1f\x7f-\x9f]'),
  statement_line_id       uuid,
  status                  text        NOT NULL DEFAULT 'CONTABILIZADO' CONSTRAINT advance_refund_status_ck
                                        CHECK (status IN ('CONTABILIZADO', 'ANULADO')),
  entry_id                uuid        NOT NULL,
  void_reason             text        CONSTRAINT advance_refund_void_reason_ck
                                        CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                               AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at               timestamptz,
  voided_by               uuid,
  created_at              timestamptz NOT NULL DEFAULT now(),
  created_by              uuid        NOT NULL,
  updated_at              timestamptz NOT NULL DEFAULT now(),
  updated_by              uuid,
  version                 bigint      NOT NULL DEFAULT 1,
  CONSTRAINT advance_refund_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT advance_refund_number_key UNIQUE (tenant_id, number),
  CONSTRAINT advance_refund_entry_key UNIQUE (tenant_id, entry_id),
  CONSTRAINT advance_refund_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM refund_date)::integer),
  CONSTRAINT advance_refund_accounts_ck CHECK (bank_ledger_account_id <> credit_account_id),
  -- BR-APR-007: voided by another person than its recorder.
  CONSTRAINT advance_refund_void_ck CHECK (
    (status = 'CONTABILIZADO' AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADO' AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL
        AND voided_by <> created_by)),
  CONSTRAINT advance_refund_advance_fk FOREIGN KEY (tenant_id, advance_id) REFERENCES advance (tenant_id, id),
  CONSTRAINT advance_refund_payment_fk FOREIGN KEY (tenant_id, payment_id) REFERENCES supplier_payment (tenant_id, id),
  CONSTRAINT advance_refund_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT advance_refund_bank_ledger_account_fk FOREIGN KEY (tenant_id, bank_ledger_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT advance_refund_credit_account_fk FOREIGN KEY (tenant_id, credit_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT advance_refund_statement_line_fk FOREIGN KEY (tenant_id, statement_line_id)
    REFERENCES bank_statement_line (tenant_id, id),
  CONSTRAINT advance_refund_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- UC-PAY-031's default sort (the date, then the number, newest first; the id) and its date filter.
CREATE INDEX advance_refund_date_idx ON advance_refund (tenant_id, refund_date, number, id);
-- UC-PAY-031's amount sort.
CREATE INDEX advance_refund_amount_idx ON advance_refund (tenant_id, amount, id);
-- An advance's refunds: advance_balance, advance_agrees, UC-PAY-028, UC-PAY-031's filter, the holds of a payment's and an invoice's
-- void, and the foreign key.
CREATE INDEX advance_refund_advance_idx ON advance_refund (tenant_id, advance_id) INCLUDE (status, amount, payment_id);
-- A payment's refunds (the reconciliation's chains, UC-TRE-011 A5, UC-TRE-021), and the foreign key.
CREATE INDEX advance_refund_payment_idx ON advance_refund (tenant_id, payment_id);
-- UC-PAY-031's bank account filter, and the foreign key.
CREATE INDEX advance_refund_bank_account_idx ON advance_refund (tenant_id, bank_account_id);
-- The foreign keys of the two accounts and the statement line.
CREATE INDEX advance_refund_bank_ledger_account_idx ON advance_refund (tenant_id, bank_ledger_account_id);
CREATE INDEX advance_refund_credit_account_idx ON advance_refund (tenant_id, credit_account_id);
CREATE INDEX advance_refund_statement_line_idx ON advance_refund (tenant_id, statement_line_id) WHERE statement_line_id IS NOT NULL;

-- ---- 2. its guard ------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION advance_refund_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own  text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'CONTABILIZADO' OR NEW.version <> 1 OR NEW.void_reason IS NOT NULL THEN
      RAISE EXCEPTION 'advance_refund %: a refund is inserted CONTABILIZADO at version 1, with no void (BR-PAY-031)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO') THEN
    RAISE EXCEPTION 'advance_refund %: % to % is not a change of BR-PAY-031', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'advance_refund %: a void changes only its own columns (BR-PAY-031)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 OR NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_at IS DISTINCT FROM NEW.updated_at THEN
    RAISE EXCEPTION 'advance_refund %: a void is recorded for its updater, the version up by one', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: its recorder does not void it (advance_refund_void_ck behind this).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'advance_refund %: its recorder does not void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER advance_refund_guard_tg BEFORE INSERT OR UPDATE ON advance_refund FOR EACH ROW EXECUTE FUNCTION advance_refund_guard();
CREATE TRIGGER advance_refund_no_delete_tg BEFORE DELETE ON advance_refund FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER advance_refund_no_truncate_tg BEFORE TRUNCATE ON advance_refund FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- 3. the advance's open balance ------------------------------------------------------------------------------------------------

-- V20261211180000's definition with the refunds: its amount once paid, less what posted invoices apply of it, plus the ISR they
-- withheld (BR-PAY-045, BR-PAY-046), less what live refunds return (BR-PAY-031). A voided refund (ANULADO) gives its amount back.
CREATE OR REPLACE FUNCTION advance_balance(p_tenant uuid, p_advance uuid) RETURNS bigint
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT (CASE WHEN a.status IN ('PAGADO', 'LIQUIDADO') THEN a.amount ELSE 0 END
          - coalesce((SELECT sum(i.advance_applied - i.advance_isr) FROM public.supplier_invoice i
                       WHERE i.tenant_id = a.tenant_id AND i.advance_id = a.id AND i.status = 'CONTABILIZADA'), 0)
          - coalesce((SELECT sum(r.amount) FROM public.advance_refund r
                       WHERE r.tenant_id = a.tenant_id AND r.advance_id = a.id AND r.status = 'CONTABILIZADO'), 0))::bigint
    FROM public.advance a
   WHERE a.tenant_id = p_tenant AND a.id = p_advance
$$;

-- ---- 4. the advance's check at commit ---------------------------------------------------------------------------------------------

-- V20261211180000's definition with the refunds that name the advance (BR-PAY-031, BR-PAY-045): a live refund keeps it PAGADO, and
-- names the posted payment that pays it.
CREATE OR REPLACE FUNCTION advance_agrees(p_tenant uuid, p_advance uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a        record;
  s        record;
  v        record;
  f        record;
  balance  bigint;
BEGIN
  SELECT number, kind, supplier_id, branch_id, advance_date, purchase_order_id, amount, status INTO a FROM public.advance
   WHERE tenant_id = p_tenant AND id = p_advance FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'advance %: it does not exist', p_advance USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) FILTER (WHERE p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')) AS live,
         count(*) FILTER (WHERE p.status = 'CONTABILIZADO') AS posted,
         coalesce(bool_and(l.amount = a.amount AND p.supplier_id IS NOT DISTINCT FROM a.supplier_id)
                    FILTER (WHERE p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')), true) AS whole
    INTO s
    FROM public.supplier_payment_line l
    JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
   WHERE l.tenant_id = p_tenant AND l.advance_id = p_advance;
  IF s.live > 1 THEN
    RAISE EXCEPTION 'advance %: one payment pays it, not % (BR-PAY-045)', a.number, s.live USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.whole THEN
    RAISE EXCEPTION 'advance %: its payment is of its supplier and pays its whole amount (BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF (a.status IN ('PAGADO', 'LIQUIDADO')) <> (s.posted = 1) THEN
    RAISE EXCEPTION 'advance %: it is % but % posted payment pays it (BR-PAY-045)', a.number, a.status, s.posted
      USING ERRCODE = 'check_violation';
  END IF;
  IF a.status = 'CANCELADO' AND s.live > 0 THEN
    RAISE EXCEPTION 'advance %: a cancelled advance has no pending or posted payment (BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 14c-1 part b (BR-PAY-032): the invoices that name it, in any status (each one's figures are frozen once inserted).
  SELECT count(*) AS named, count(*) FILTER (WHERE i.status = 'CONTABILIZADA') AS applied,
         coalesce(bool_and(i.supplier_id IS NOT DISTINCT FROM a.supplier_id AND i.branch_id = a.branch_id
                           AND i.invoice_date >= a.advance_date
                           AND (a.purchase_order_id IS NULL OR i.purchase_order_id IS NOT DISTINCT FROM a.purchase_order_id)), true) AS fits
    INTO v
    FROM public.supplier_invoice i
   WHERE i.tenant_id = p_tenant AND i.advance_id = p_advance;
  IF v.named > 0 AND a.kind <> 'PROVEEDOR' THEN
    RAISE EXCEPTION 'advance %: an invoice applies a supplier''s advance only, not one of kind % (BR-PAY-032)', a.number, a.kind
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT v.fits THEN
    RAISE EXCEPTION 'advance %: an invoice that applies it is of its supplier and branch, dated on or after it, and of its order when it has one (BR-PAY-032)',
      a.number USING ERRCODE = 'check_violation';
  END IF;
  IF v.applied > 0 AND a.status <> 'PAGADO' THEN
    RAISE EXCEPTION 'advance %: a posted invoice applies it, so it stays paid (BR-PAY-032, BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 14c-1 part c (BR-PAY-031): a live refund keeps it PAGADO and names the posted payment that pays it, so that payment is not
  -- voided while the refund lives.
  SELECT count(*) AS live,
         coalesce(bool_and(EXISTS (
           SELECT 1 FROM public.supplier_payment_line l
             JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
            WHERE l.tenant_id = r.tenant_id AND l.advance_id = r.advance_id AND p.id = r.payment_id AND p.status = 'CONTABILIZADO')),
           true) AS paid
    INTO f
    FROM public.advance_refund r
   WHERE r.tenant_id = p_tenant AND r.advance_id = p_advance AND r.status = 'CONTABILIZADO';
  IF f.live > 0 AND (a.status <> 'PAGADO' OR NOT f.paid) THEN
    RAISE EXCEPTION 'advance %: a live refund keeps it paid by the posted payment the refund names (BR-PAY-031, BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  balance := public.advance_balance(p_tenant, p_advance);
  IF balance < 0 THEN
    RAISE EXCEPTION 'advance %: its open balance is % (BR-PAY-045)', a.number, balance USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- ---- 5. the refund's agreement at commit -------------------------------------------------------------------------------------------

-- The agreement of one refund with its advance, its payment, its bank account, its entry, its statement line and its claim, as all
-- stand at commit. [p_recorded]: the event is the refund's insert, so what holds only at the record (the payment posted then, the
-- bank account as marked then, the match of the line it was recorded from in this very transaction, BR-TRE-015) is checked too.
-- Writers: no savepoint between a refund's insert and its match (a row written in a subtransaction carries the subtransaction's xid,
-- so the xmin test below would refuse it).
CREATE FUNCTION advance_refund_agrees(p_tenant uuid, p_refund uuid, p_recorded boolean) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
  a  record;
  k  record;
BEGIN
  SELECT * INTO r FROM public.advance_refund WHERE tenant_id = p_tenant AND id = p_refund;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'advance_refund %: an entry or a claim of a refund needs its refund (BR-JRN-014)', p_refund
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, kind, branch_id, advance_date, account_id INTO a FROM public.advance
   WHERE tenant_id = r.tenant_id AND id = r.advance_id;
  -- BR-PAY-031: a supplier's or an import's advance (an employee's waits for slice 14c-2), on the account it lives on, dated on or
  -- after it.
  IF a.kind NOT IN ('PROVEEDOR', 'IMPORTACION') OR a.account_id IS DISTINCT FROM r.credit_account_id OR r.refund_date < a.advance_date THEN
    RAISE EXCEPTION 'advance_refund %: it refunds a supplier''s or an import''s advance, on the account the advance lives on, dated on or after it (BR-PAY-031)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  IF p_recorded THEN
    -- BR-PAY-031: its payment posted, paying the advance, dated on or before the refund.
    IF NOT EXISTS (
         SELECT 1 FROM public.supplier_payment p
           JOIN public.supplier_payment_line l ON l.tenant_id = p.tenant_id AND l.payment_id = p.id
          WHERE p.tenant_id = r.tenant_id AND p.id = r.payment_id AND p.status = 'CONTABILIZADO' AND l.advance_id = r.advance_id
            AND p.payment_date <= r.refund_date) THEN
      RAISE EXCEPTION 'advance_refund %: it names the posted payment that paid its advance, dated on or before it (BR-PAY-031)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-TRE-008, BR-PAY-031: a GTQ bank account marked as having movements, on the ledger account the refund debits.
    IF NOT EXISTS (
         SELECT 1 FROM public.bank_account b
          WHERE b.tenant_id = r.tenant_id AND b.id = r.bank_account_id AND b.currency = 'GTQ' AND b.has_movements
            AND b.ledger_account_id = r.bank_ledger_account_id) THEN
      RAISE EXCEPTION 'advance_refund %: its bank account is in quetzales, marked as having movements and on the account it debits (BR-TRE-008, BR-PAY-031)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = r.tenant_id AND e.id = r.entry_id AND e.origin = 'PURCHASING' AND e.type = 'IN'
          AND e.document_type = 'ADVANCE_REFUND' AND e.document_id = r.id AND e.document_purpose = 'MAIN'
          AND e.document_date = r.refund_date AND e.total = r.amount AND e.reference = r.number AND e.line_count = 2
          AND e.status = CASE r.status WHEN 'CONTABILIZADO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'advance_refund %: its entry must be its own, IN, of its date, amount and number, posted while posted and voided once annulled (BR-JRN-014, BR-PAY-031)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id) <> 2
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id
          AND NOT (
            l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL
            AND ((l.line_no = 1 AND l.account_id = r.bank_ledger_account_id AND l.debit = r.amount AND l.credit = 0 AND l.branch_id IS NULL)
                 OR (l.line_no = 2 AND l.account_id = r.credit_account_id AND l.credit = r.amount AND l.debit = 0
                     AND l.branch_id IS NOT DISTINCT FROM a.branch_id)))) THEN
    RAISE EXCEPTION 'advance_refund %: its entry debits the bank''s ledger account on line 1 with no dimension and credits the advance''s account on line 2 with the advance''s branch, both of its amount (BR-PAY-031)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-015: recorded from a line, matched with it alone in this transaction: a movement line of the refund's bank account of its
  -- amount above zero (the bank credited it), in an open statement, with line 1 of its entry alone, dated within the line's window.
  IF p_recorded AND r.statement_line_id IS NOT NULL AND NOT EXISTS (
       SELECT 1 FROM public.bank_statement_line l
         JOIN public.bank_match m ON m.tenant_id = l.tenant_id AND m.id = l.match_id
         JOIN public.bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id
         JOIN public.bank_match_item i ON i.tenant_id = m.tenant_id AND i.match_id = m.id
        WHERE l.tenant_id = r.tenant_id AND l.id = r.statement_line_id AND l.status = 'CONCILIADA' AND l.kind = 'MOVIMIENTO'
          AND l.bank_account_id = r.bank_account_id AND l.amount = r.amount
          AND m.status = 'ACTIVA' AND m.xmin = pg_current_xact_id()::xid AND m.line_count = 1 AND m.item_count = 1
          AND i.entry_id = r.entry_id AND i.line_no = 1 AND s.status = 'ABIERTO'
          AND r.refund_date >= l.line_date AND r.refund_date >= make_date(s.year, s.month, 1)
          AND r.refund_date < make_date(s.year, s.month, 1) + interval '1 month') THEN
    RAISE EXCEPTION 'advance_refund %: recorded from a statement line, it is matched with it when it is recorded, dated within the line''s window (BR-TRE-015)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-016: recorded from a line, it holds the line's claim for its entry, live while it is and released once voided; recorded
  -- without one, it holds none.
  SELECT x.statement_line_id, x.entry_id, x.status INTO k FROM public.bank_statement_line_claim x
   WHERE x.tenant_id = r.tenant_id AND x.document_type = 'ADVANCE_REFUND' AND x.document_id = r.id;
  IF (r.statement_line_id IS NULL AND FOUND)
     OR (r.statement_line_id IS NOT NULL AND (NOT FOUND
         OR (k.statement_line_id, k.entry_id, k.status)
            IS DISTINCT FROM (r.statement_line_id, r.entry_id, CASE r.status WHEN 'CONTABILIZADO' THEN 'ACTIVA' ELSE 'LIBERADA' END))) THEN
    RAISE EXCEPTION 'advance_refund %: recorded from a statement line, it holds the line''s claim while posted and releases it once annulled (BR-TRE-016)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-031, BR-PAY-045: the advance stays paid and its balance never below 0.
  PERFORM public.advance_agrees(r.tenant_id, r.advance_id);
END
$$;

CREATE FUNCTION advance_refund_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.advance_refund_agrees(NEW.tenant_id, NEW.id, TG_OP = 'INSERT');
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER advance_refund_check_tg
  AFTER INSERT OR UPDATE ON advance_refund DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION advance_refund_check();

-- The journal's side: an entry naming a refund is that refund's entry, and agrees with it whenever it is inserted or changes state
-- (a void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_advance_refund_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.advance_refund r
                  WHERE r.tenant_id = NEW.tenant_id AND r.id = NEW.document_id AND r.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of an advance''s refund is that refund''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.advance_refund_agrees(NEW.tenant_id, NEW.document_id, false);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_advance_refund_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'ADVANCE_REFUND') EXECUTE FUNCTION journal_entry_advance_refund_check();

-- The claim's side for this type: a claim naming a refund is that refund's (its line, its entry), and their states agree.
CREATE FUNCTION bank_statement_line_claim_advance_refund_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.advance_refund r
                  WHERE r.tenant_id = NEW.tenant_id AND r.id = NEW.document_id AND r.statement_line_id = NEW.statement_line_id
                    AND r.entry_id = NEW.entry_id) THEN
    RAISE EXCEPTION 'bank_statement_line_claim %: it names an advance''s refund recorded from its line, with its entry (BR-TRE-016)',
      NEW.id USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.advance_refund_agrees(NEW.tenant_id, NEW.document_id, false);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER bank_statement_line_claim_advance_refund_tg
  AFTER INSERT OR UPDATE ON bank_statement_line_claim DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'ADVANCE_REFUND') EXECUTE FUNCTION bank_statement_line_claim_advance_refund_check();

-- Called by the trigger functions, which run as the application role.
GRANT EXECUTE ON FUNCTION advance_refund_agrees(uuid, uuid, boolean) TO bba_app;

ALTER TABLE advance_refund ENABLE ROW LEVEL SECURITY;
ALTER TABLE advance_refund FORCE ROW LEVEL SECURITY;
CREATE POLICY advance_refund_isolation ON advance_refund
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PAY-033 inserts a refund (status and version take their defaults); UC-PAY-034 voids it. Nothing deletes one.
GRANT SELECT ON advance_refund TO bba_app;
GRANT INSERT (id, tenant_id, number, advance_id, payment_id, bank_account_id, bank_ledger_account_id, credit_account_id, refund_date,
  amount, reference, statement_line_id, entry_id, created_at, created_by, updated_at, updated_by) ON advance_refund TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON advance_refund TO bba_app;
