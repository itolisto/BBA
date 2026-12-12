-- The refund forms of a sale's credit note, the till's co-signature and the cash session's refunds, slice 15d stage 4 (2026-12-12; gap
-- G-42; c-100 a, R-15 a). Owning module: sales (sales.sal, sales.pos). Implements: UC-SAL-036 A1, UC-SAL-038, UC-SAL-041, UC-POS-001,
-- UC-POS-002, UC-POS-005, BR-SAL-040 (the refund), BR-SAL-042 (a note at the till), BR-SAL-043 (void), BR-POS-001, BR-POS-005
-- (a cash refund's reversal), BR-AUTH-010, BR-AUTH-011 (the CREDIT_NOTE purpose). After V20261213800000__sal_sale_note_stock_kept.
-- The customer's balance functions are not restated: customer_balance_write, customer_balance_drift and sale_receipts_hold already key
-- on `refund_form = 'SALDO'` (stage 2; checked again in their newest text, V20261213650100), so a cash or bank refund moves no balance;
-- journal_entry_line_account_guard (newest text V20261213650100) exempts a SALE_NOTE credit line by entry type, so the CASH or bank line passes.
--
-- 1. sale_note: cash_session_id (EFECTIVO: the requester's open session at the branch, which counts the refund), bank_account_id and
--    reference (BANCO: the bank account and the bank's reference, 1 to 30), co_signature_id (the till's proof, one note per proof);
--    sale_note_refund_form_ck widened to the three forms, sale_note_refund_shape_ck (each form's columns, EFECTIVO only with a
--    co-signature), their foreign keys and indexes. `receivable_account_id` stays the account the note credits: the sale's receivable
--    (SALDO), the CASH role's (EFECTIVO) or the bank account's ledger account (BANCO).
-- 2. sale_note_guard, restated whole from V20261213800000 (its newest text): at the authorisation the refund's source is proved
--    (EFECTIVO: an open session of the requester at the note's branch and the CASH role's account, BR-POS-004; BANCO: the ledger account
--    of an active GTQ bank account) and a cited co-signature is a CREDIT_NOTE proof of the requester used for this note by who authorises
--    it, for its sale, form and total (`co_signature_use`). The till's note keeps its approval round, approved by the co-signer, so the
--    guard's round clauses stand (a deviation from the list's "no round": one fewer path to prove).
-- 3. sale_note_caps, restated whole from V20261213800000: the cash refunded across the authorised notes is within the cash the sale
--    brought in (CASH: its total; MIXED: its cash part).
-- 4. sale_note_entry_agrees, restated whole from V20261213800000: the credit line is the copied receivable line for SALDO only (EFECTIVO
--    and BANCO credit the account the guard proved); a non-SALDO form is of a CONTADO sale, EFECTIVO of a sale that took cash in.
-- 5. cash_session.note_refunds (frozen at the close, 0 while open), cash_session_expected_ck, cash_session_totals (dropped and created
--    again with `note_refunds` appended: its callers read it by column name), cash_session_guard (from V20261211110600, its newest text:
--    the frozen figure), cash_deposit_insert_check (from V20261211230100, its newest text: the open drawer's documents' cash lowers by the
--    refunds). cash_session_to_deposit reads the count and needs nothing.
-- The reversal of a cash refund (BR-POS-005) is the ledger's: while its session is open it is no longer counted there; after the close
-- the reversal entry debits the CASH account outside any session.

-- 1 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE sale_note
  ADD COLUMN cash_session_id uuid,
  ADD COLUMN bank_account_id uuid,
  ADD COLUMN reference       text CONSTRAINT sale_note_reference_ck CHECK (reference ~ '^[A-Za-z0-9/ -]{1,30}$' AND btrim(reference) = reference),
  ADD COLUMN co_signature_id uuid;
ALTER TABLE sale_note DROP CONSTRAINT sale_note_refund_form_ck;
ALTER TABLE sale_note
  ADD CONSTRAINT sale_note_refund_form_ck CHECK (refund_form IN ('SALDO', 'EFECTIVO', 'BANCO')),
  ADD CONSTRAINT sale_note_refund_shape_ck CHECK (
    CASE refund_form
      WHEN 'SALDO'    THEN cash_session_id IS NULL AND bank_account_id IS NULL AND reference IS NULL
      WHEN 'EFECTIVO' THEN cash_session_id IS NOT NULL AND bank_account_id IS NULL AND reference IS NULL AND co_signature_id IS NOT NULL
      ELSE                 cash_session_id IS NULL AND bank_account_id IS NOT NULL AND reference IS NOT NULL END),
  ADD CONSTRAINT sale_note_cash_session_fk FOREIGN KEY (tenant_id, cash_session_id) REFERENCES cash_session (tenant_id, id),
  ADD CONSTRAINT sale_note_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  ADD CONSTRAINT sale_note_co_signature_fk FOREIGN KEY (tenant_id, co_signature_id) REFERENCES co_signature (tenant_id, id);
CREATE INDEX sale_note_cash_session_idx ON sale_note (tenant_id, cash_session_id) WHERE cash_session_id IS NOT NULL;
CREATE INDEX sale_note_bank_account_idx ON sale_note (tenant_id, bank_account_id) WHERE bank_account_id IS NOT NULL;
CREATE UNIQUE INDEX sale_note_co_signature_uq ON sale_note (tenant_id, co_signature_id) WHERE co_signature_id IS NOT NULL;
GRANT INSERT (cash_session_id, bank_account_id, reference, co_signature_id) ON sale_note TO bba_app;

-- 5 (the table's part) --------------------------------------------------------------------------------------------------------
ALTER TABLE cash_session ADD COLUMN note_refunds bigint NOT NULL DEFAULT 0 CONSTRAINT cash_session_note_refunds_ck CHECK (note_refunds >= 0);
ALTER TABLE cash_session ADD CONSTRAINT cash_session_note_refunds_open_ck CHECK (status <> 'ABIERTA' OR note_refunds = 0);
ALTER TABLE cash_session DROP CONSTRAINT cash_session_expected_ck;
ALTER TABLE cash_session ADD CONSTRAINT cash_session_expected_ck
  CHECK (expected_cash = opening_float + cash_sales + cash_receipts + shortage_repayments - note_refunds - deposits) NOT VALID;
ALTER TABLE cash_session VALIDATE CONSTRAINT cash_session_expected_ck;
GRANT UPDATE (note_refunds) ON cash_session TO bba_app;

-- 2 ---------------------------------------------------------------------------------------------------------------------------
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
    IF NOT EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.role = 'SALES_RETURNS'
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

-- 3 ------------------------------------------------------------------------------------------------------------------------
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
                  AND t.status = 'AUTORIZADA') > l.base + l.vat) THEN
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
                  AND (t.status = 'AUTORIZADA' OR (t.status = 'ANULADA' AND t.stock_kept))) > l.quantity) THEN
    RAISE EXCEPTION 'sale %: a goods line takes back at most what it sold across its authorised credit notes (BR-SAL-039, BR-SAL-044)',
      s.number USING ERRCODE = 'check_violation';
  END IF;
  IF annul > 0 AND EXISTS (
       SELECT 1 FROM public.sale_line l
        WHERE l.tenant_id = p_tenant AND l.sale_id = p_sale AND l.product_kind = 'PRODUCTO'
          AND (SELECT coalesce(sum(x.quantity_returned), 0) FROM public.sale_note_line x
                 JOIN public.sale_note t ON t.tenant_id = x.tenant_id AND t.id = x.note_id
                WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND x.sale_line_no = l.line_no
                  AND (t.status = 'AUTORIZADA' OR (t.status = 'ANULADA' AND t.stock_kept))) <> l.quantity) THEN
    RAISE EXCEPTION 'sale %: a total annulment takes back every unit of every goods line (BR-SAL-039, BR-SAL-044)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- 4 ------------------------------------------------------------------------------------------------------------------------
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

-- 5 ------------------------------------------------------------------------------------------------------------------------
DROP FUNCTION cash_session_totals(uuid, uuid);
CREATE FUNCTION cash_session_totals(p_tenant uuid, p_session uuid,
  OUT cash_sales bigint, OUT cash_receipts bigint, OUT card_sales bigint, OUT deposits bigint, OUT pending bigint,
  OUT shortage_repayments bigint, OUT note_refunds bigint)
LANGUAGE sql
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT
    (coalesce((SELECT sum(s.total) FROM public.sale s
                WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'CASH' AND s.status = 'EMITIDA'), 0)
     + coalesce((SELECT sum(s.cash_amount) FROM public.sale s
                WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'MIXED' AND s.status = 'EMITIDA'), 0)
    )::bigint,
    coalesce((SELECT sum(r.amount) FROM public.receipt r
               WHERE r.tenant_id = p_tenant AND r.cash_session_id = p_session AND r.status = 'CONTABILIZADO'), 0)::bigint,
    (coalesce((SELECT sum(s.total) FROM public.sale s
                WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'CARD' AND s.status = 'EMITIDA'), 0)
     + coalesce((SELECT sum(s.card_amount) FROM public.sale s
                WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'MIXED' AND s.status = 'EMITIDA'), 0)
    )::bigint,
    coalesce((SELECT sum(d.amount) FROM public.cash_deposit d
               WHERE d.tenant_id = p_tenant AND d.cash_session_id = p_session AND d.status <> 'ANULADO'), 0)::bigint,
    (SELECT count(*) FROM public.sale s
      WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in IN ('CASH', 'CARD', 'MIXED')
        AND s.status = 'EMITIDA' AND s.fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE'))::bigint,
    coalesce((SELECT sum(r.amount) FROM public.cash_shortage_repayment r
               WHERE r.tenant_id = p_tenant AND r.cash_session_id = p_session AND r.status = 'REGISTRADO'), 0)::bigint,
    -- Slice 15d stage 4 (BR-SAL-040): the cash a credit note refunded from this session while it stands.
    coalesce((SELECT sum(n.total) FROM public.sale_note n
               WHERE n.tenant_id = p_tenant AND n.cash_session_id = p_session AND n.refund_form = 'EFECTIVO'
                 AND n.status = 'AUTORIZADA'), 0)::bigint
$$;
GRANT EXECUTE ON FUNCTION cash_session_totals(uuid, uuid) TO bba_app;

CREATE OR REPLACE FUNCTION cash_session_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[] := ARRAY['status', 'cash_sales', 'cash_receipts', 'card_sales', 'deposits', 'expected_cash', 'counted_cash',
                      'difference', 'close_notes', 'closed_at', 'closed_by', 'close_date', 'close_cost_center_id',
                      'close_business_line_id', 'close_project_id', 'close_entry_id', 'updated_at', 'updated_by', 'version',
                      'reviewed_by', 'reviewed_at', 'review_reason', 'shortage_bearer', 'shortage_repayments', 'note_refunds'];
  -- BR-POS-007: what a review's confirmation sets; everything else the count froze stays.
  confirm text[] := ARRAY['status', 'close_entry_id', 'reviewed_by', 'reviewed_at', 'review_reason', 'updated_at', 'updated_by',
                          'version', 'shortage_bearer'];
  t   record;
  lim bigint;
  term record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ABIERTA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_session %: a session is inserted ABIERTA at version 1 (BR-POS-001)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-POS-010 (slice 15b): a new session names an active terminal of its own branch, shared until the commit so that a
    -- deactivation waits for the opening and then sees the session.
    IF NEW.terminal_id IS NULL THEN
      RAISE EXCEPTION 'cash_session %: a session is opened on a terminal (BR-POS-010)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT branch_id, status INTO term FROM public.cash_terminal
     WHERE tenant_id = NEW.tenant_id AND id = NEW.terminal_id FOR SHARE;
    IF NOT FOUND OR term.status <> 'ACTIVA' OR term.branch_id <> NEW.branch_id THEN
      RAISE EXCEPTION 'cash_session %: its terminal is an active terminal of its branch (BR-POS-010)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- BR-POS-001, BR-POS-007: a close (to CERRADA within the limit, to EN_REVISION above it), a review's confirmation
  -- (EN_REVISION to CERRADA) or its rejection (EN_REVISION to ABIERTA, the count discarded by the table's checks).
  IF NOT ((OLD.status = 'ABIERTA' AND NEW.status IN ('CERRADA', 'EN_REVISION'))
          OR (OLD.status = 'EN_REVISION' AND NEW.status IN ('CERRADA', 'ABIERTA'))) THEN
    RAISE EXCEPTION 'cash_session %: % to % is not a change of BR-POS-001', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'EN_REVISION' AND NEW.status = 'CERRADA'
     AND ((to_jsonb(NEW) - confirm) IS DISTINCT FROM (to_jsonb(OLD) - confirm) OR NEW.reviewed_by IS NULL) THEN
    RAISE EXCEPTION 'cash_session %: a review''s confirmation sets only its entry and its review, keeping the count (BR-POS-007)',
      OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'cash_session %: a close changes only its own columns (BR-POS-006)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'cash_session %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- A review (BR-POS-007) changes no figure: the count froze them when the session left ABIERTA. Who reviews, confirming or
  -- rejecting, is neither its cashier nor who counted it, and a confirmation names that person as its reviewer.
  IF OLD.status = 'EN_REVISION' THEN
    IF NEW.updated_by IS NULL OR NEW.updated_by = OLD.cashier_id OR NEW.updated_by = OLD.closed_by
       OR (NEW.status = 'CERRADA' AND NEW.updated_by IS DISTINCT FROM NEW.reviewed_by) THEN
      RAISE EXCEPTION 'cash_session %: its cashier or who counted it does not review it (BR-POS-007)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- BR-POS-007: a close is not a review.
  IF NEW.reviewed_by IS NOT NULL THEN
    RAISE EXCEPTION 'cash_session %: a close carries no review (BR-POS-007)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-008: who counts is the cashier, unless the cashier is no longer an active user holding cash.operate; and who counts
  -- is who writes the close.
  IF NEW.closed_by IS DISTINCT FROM NEW.updated_by THEN
    RAISE EXCEPTION 'cash_session %: the close is written by who counted it (BR-POS-008)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.closed_by IS DISTINCT FROM OLD.cashier_id AND public.cash_session_cashier_operates(OLD.tenant_id, OLD.cashier_id) THEN
    RAISE EXCEPTION 'cash_session %: only its cashier closes it while the cashier can (BR-POS-008)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-007: within the company's limit (10000 cents without a row) the close ends it; above it the close waits for review.
  -- The setting's row is shared, so a change of the limit waits for the close, which read the same value; a company's first
  -- setting committed between the application's read (no row: the default) and this one is refused here, failing closed (db-reviewer
  -- 2026-11-26, I2: rare, the close is sent again).
  SELECT difference_limit INTO lim FROM public.cash_setting WHERE tenant_id = OLD.tenant_id FOR SHARE;
  lim := coalesce(lim, 10000);
  IF (NEW.status = 'CERRADA') IS DISTINCT FROM (abs(NEW.difference) <= lim) THEN
    RAISE EXCEPTION 'cash_session %: a difference of % against a limit of % closes as % (BR-POS-007)', OLD.number,
      NEW.difference, lim, CASE WHEN abs(NEW.difference) <= lim THEN 'CERRADA' ELSE 'EN_REVISION' END
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-013 (D4, slice 15b): a shortage that posts at the close, within the limit, is the company's; only a reviewer puts one on
  -- the cashier.
  IF NEW.status = 'CERRADA' AND NEW.difference < 0 AND NEW.shortage_bearer IS DISTINCT FROM 'COMPANY' THEN
    RAISE EXCEPTION 'cash_session %: a shortage closed within the limit is borne by the company (BR-POS-013)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- The UPDATE holds the session's row, which every writer of a counted document holds FOR SHARE: the sums are read after it.
  SELECT * INTO t FROM public.cash_session_totals(OLD.tenant_id, OLD.id);
  IF NEW.cash_sales IS DISTINCT FROM t.cash_sales OR NEW.cash_receipts IS DISTINCT FROM t.cash_receipts
     OR NEW.card_sales IS DISTINCT FROM t.card_sales OR NEW.deposits IS DISTINCT FROM t.deposits
     OR NEW.shortage_repayments IS DISTINCT FROM t.shortage_repayments OR NEW.note_refunds IS DISTINCT FROM t.note_refunds THEN
    RAISE EXCEPTION 'cash_session %: the close freezes the totals of its live documents (cash %, receipts %, card %, deposits %, repayments %, note refunds %) (BR-POS-006, BR-POS-014, BR-SAL-040)',
      OLD.number, t.cash_sales, t.cash_receipts, t.card_sales, t.deposits, t.shortage_repayments, t.note_refunds USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-006, BR-SAL-011: no close while a counted sale is still pending certification or cancellation (UC-POS-005 E5).
  IF t.pending > 0 THEN
    RAISE EXCEPTION 'cash_session %: % counted sale(s) still pending certification or cancellation (BR-POS-006)', OLD.number, t.pending
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE OR REPLACE FUNCTION cash_deposit_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
  t  record;
BEGIN
  SELECT status, cashier_id, opening_float, number INTO s FROM public.cash_session
   WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR NO KEY UPDATE;
  -- BR-POS-002 (2026-11-26, a closed session's deposit): a closed session takes, from anyone the application lets deposit (its
  -- cashier, or who holds cash.read and cash.operate), at most what remains to deposit, and the deposit is marked as made after the
  -- close; an open one only from its cashier, as before; a session in review none.
  IF s.status = 'CERRADA' THEN
    IF NEW.amount > coalesce(public.cash_session_to_deposit(NEW.tenant_id, NEW.cash_session_id), -1) THEN
      RAISE EXCEPTION 'cash_deposit: % is above what remains to deposit % of closed session % (BR-POS-002)', NEW.amount,
        public.cash_session_to_deposit(NEW.tenant_id, NEW.cash_session_id), s.number USING ERRCODE = 'check_violation';
    END IF;
    NEW.after_close := true;
  ELSIF s.status IS DISTINCT FROM 'ABIERTA' OR s.cashier_id IS DISTINCT FROM NEW.created_by THEN
    RAISE EXCEPTION 'cash_deposit: a deposit is made by the cashier of an open session (BR-POS-001, BR-POS-002)'
      USING ERRCODE = 'check_violation';
  ELSE
    NEW.after_close := false;
  END IF;
  SELECT * INTO t FROM public.cash_session_totals(NEW.tenant_id, NEW.cash_session_id);
  -- BR-POS-002 (fix round 2026-11-26, M1 (a)): only the documents' cash is deposited, never the opening float; since slice 15b
  -- stage 5 the repayments counted in the session are documents' cash (BR-POS-014).
  IF s.status = 'ABIERTA' AND NEW.amount > t.cash_sales + t.cash_receipts + t.shortage_repayments - t.note_refunds - t.deposits THEN
    RAISE EXCEPTION 'cash_deposit: % is above the document cash % of session % (BR-POS-002)', NEW.amount,
      t.cash_sales + t.cash_receipts + t.shortage_repayments - t.note_refunds - t.deposits, s.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.system_account a
                  WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CASH' AND a.account_id = NEW.credit_account_id) THEN
    RAISE EXCEPTION 'cash_deposit: a deposit credits the account the CASH role names (BR-POS-002)' USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-015 (slice 14e): a deposit debits the account the CASH_IN_TRANSIT role names until its confirmation.
  IF NOT EXISTS (SELECT 1 FROM public.system_account a
                  WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CASH_IN_TRANSIT' AND a.account_id = NEW.debit_account_id) THEN
    RAISE EXCEPTION 'cash_deposit: a deposit debits the account the CASH_IN_TRANSIT role names (BR-POS-015)'
      USING ERRCODE = 'check_violation';
  END IF;
  -- The bank account it names (its confirmation's default) is the company's, active and in GTQ; it is no longer marked here.
  IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                  WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.active AND b.currency = 'GTQ') THEN
    RAISE EXCEPTION 'cash_deposit: a deposit names an active bank account in GTQ (BR-POS-002, BR-POS-015)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
