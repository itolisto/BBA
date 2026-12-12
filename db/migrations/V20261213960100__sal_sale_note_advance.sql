-- The credit note on a customer's advance (slice 15d stage 5, UC-SAL-036 A3, 2026-12-12; the second migration of gap G-42's last part).
-- Owning module: sales (sales.sal). Implements BR-SAL-033 as revised: an advance's balance is its total less its live applications and its
-- authorised credit notes; a credit note on an advance (a refund in cash or to a bank account, for an error or a discount) debits the
-- CUSTOMER_ADVANCES role's account its invoice credited, in place of the returns account.
--
-- Restated (CREATE OR REPLACE; the newest text of each, from V20261213960000 for the first two, V20261212035600 for the third):
--   sale_note_caps (an advance's authorised notes plus its live applications are at most its total),
--   sale_note_guard (the debit account of a credit note on an advance is the CUSTOMER_ADVANCES role's),
--   sale_advance_holds (the live applications plus the authorised credit notes are at most the advance's total, base and IVA).
-- No new table, column or grant. sale_note_insert_check and sale_note_entry_agrees are read, not restated: a credit refunded in cash or at a
-- bank is already of a CONTADO sale (an advance is), and the entry's lines are proved against the note's own accounts.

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
  applied numeric;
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
  -- Slice 15d stage 5 (UC-SAL-036 A3, BR-SAL-033): a customer's advance holds, besides its credit notes, what its live applications took
  -- (those of a sale still EMITIDA); no other sale is applied.
  SELECT coalesce(sum(x.amount), 0) INTO applied
    FROM public.sale_advance_application x
    JOIN public.sale f ON f.tenant_id = x.tenant_id AND f.id = x.sale_id
   WHERE x.tenant_id = p_tenant AND x.advance_sale_id = p_sale AND f.status = 'EMITIDA';
  IF taken + applied > s.total THEN
    RAISE EXCEPTION 'sale %: its authorised credit notes add up to % and its live applications to % of a total of % (BR-SAL-044, BR-SAL-033)',
      s.number, taken, applied, s.total USING ERRCODE = 'check_violation';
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
    ELSIF NOT EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id
                    -- Slice 15d stage 5 (UC-SAL-036 A3): a credit on a customer's advance debits the account its invoice credited.
                    AND s.role = CASE WHEN EXISTS (SELECT 1 FROM public.sale y WHERE y.tenant_id = NEW.tenant_id AND y.id = NEW.sale_id
                                                    AND y.kind = 'ANTICIPO')
                                      THEN 'CUSTOMER_ADVANCES' ELSE 'SALES_RETURNS' END
                    AND s.account_id = NEW.returns_account_id)
       OR (NEW.vat > 0 AND NOT EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.role = 'VAT_DEBIT'
                                        AND s.account_id = NEW.vat_account_id)) THEN
      RAISE EXCEPTION 'sale_note %: its returns (or, on an advance, customer advances) and IVA accounts are those the system roles name (BR-SAL-038, BR-SAL-033)', OLD.number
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


CREATE OR REPLACE FUNCTION sale_advance_holds(p_tenant uuid, p_advance uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a  record;
  u  record;
  c  record;
BEGIN
  SELECT number, kind, status, fel_status, total, base_total, vat_total INTO a FROM public.sale
   WHERE tenant_id = p_tenant AND id = p_advance FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale_advance_application: its advance % does not exist (BR-SAL-034)', p_advance USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, coalesce(sum(x.amount), 0) AS amount, coalesce(sum(x.base), 0) AS base, coalesce(sum(x.vat), 0) AS vat INTO u
    FROM public.sale_advance_application x
    JOIN public.sale s ON s.tenant_id = x.tenant_id AND s.id = x.sale_id
   WHERE x.tenant_id = p_tenant AND x.advance_sale_id = p_advance AND s.status = 'EMITIDA';
  IF u.n > 0 AND (a.kind IS DISTINCT FROM 'ANTICIPO' OR a.status IS DISTINCT FROM 'EMITIDA' OR a.fel_status IS DISTINCT FROM 'CERTIFICADO') THEN
    RAISE EXCEPTION 'sale %: a % / % sale of kind % is applied by % live sales; only a certified advance is, and it is not voided while applied (BR-SAL-034)',
      a.number, a.status, a.fel_status, a.kind, u.n USING ERRCODE = 'check_violation';
  END IF;
  IF u.amount > a.total OR u.base > a.base_total OR u.vat > a.vat_total THEN
    RAISE EXCEPTION 'sale %: its live applications take % of %, a base of % of % and IVA of % of % (BR-SAL-034)',
      a.number, u.amount, a.total, u.base, a.base_total, u.vat, a.vat_total USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 15d stage 5 (UC-SAL-036 A3): the authorised credit notes on the advance take from the same balance, by amount (each note splits
  -- its amount at the sale's rate and an application in the advance's proportion, so a cent of base may differ between them).
  SELECT coalesce(sum(t.total), 0) AS amount INTO c
    FROM public.sale_note t
   WHERE t.tenant_id = p_tenant AND t.sale_id = p_advance AND t.type = 'NCV' AND t.status = 'AUTORIZADA';
  IF u.amount + c.amount > a.total THEN
    RAISE EXCEPTION 'sale %: its live applications and credit notes take % + % of % (BR-SAL-034, BR-SAL-033)',
      a.number, u.amount, c.amount, a.total USING ERRCODE = 'check_violation';
  END IF;
END
$$;
