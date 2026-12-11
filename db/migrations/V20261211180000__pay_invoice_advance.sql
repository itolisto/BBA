-- A supplier invoice that applies an advance, slice 14c-1 part b (2026-12-11; gap G-19; R-4 b, N-13 a, c-27 a, a-45 a, a-61 a
-- provisional). Owning module: purchasing. Implements: UC-PAY-003, UC-PAY-012, UC-PAY-014 as revised (an invoice applies an open
-- advance of its supplier, min(total, balance), or says it is independent of the supplier's open advances), UC-PAY-004 as revised
-- (the void gives the application back and annuls its withholding), UC-PAY-010 as revised (no void of a payment whose advance an
-- invoice applies), UC-PAY-001/002/005/030 as revised (the payable part), UC-PAY-016 as revised (a withholding of an invoice),
-- UC-PAY-028 as revised (the applications); BR-PAY-032, BR-PAY-046 (Draft), BR-PAY-045, BR-PAY-013, BR-PAY-007, BR-PAY-005,
-- BR-PAY-028. After stage a's V20261211160200__pay_advance.
--
-- 1. supplier_invoice gains advance_id (the advance it applies, chosen at the record), independent_of_advance (true when the
--    supplier had an open advance and the invoice applies none, N-13 a; null otherwise), advance_applied and advance_isr (cents,
--    0 until the invoice posts: an invoice that waits for its authorisation names its advance and applies it only when it posts,
--    BR-PAY-022, so a waiting invoice holds nothing of the advance). The payable part of an invoice is total - advance_applied.
-- 2. supplier_invoice_guard (live text: V20261211130200) restated whole: the posting of a waiting invoice also writes
--    advance_applied and advance_isr; every other clause kept.
-- 3. advance_balance (live text: V20261211160200): what the advance still holds, its amount once paid less what posted invoices
--    apply plus the ISR they withheld from it (the "ISR por recuperar", BR-PAY-046). A refund (stage c) restates it again.
-- 4. advance_agrees (live text: V20261211160200) restated whole: an invoice naming the advance is of its supplier and its branch,
--    dated on or after it, of its order when it has one (c-27 a), and only a PROVEEDOR advance is applied (an import's waits for
--    slice 16, an employee's for 14c-2); a posted application needs the advance PAGADO, so the payment that paid it is not voided
--    while an invoice applies it (BR-PAY-045), whatever the balance (an application of 100 with an ISR of 100 leaves it at 0).
-- 5. supplier_invoice_advance_applies (new, invoker), run at the posting: the invoice applied min(total, what the advance held just
--    before it) (R-4 b).
-- 6. supplier_invoice_check (live text: V20261207234400) restated whole: an insert or a change of status of an invoice that names
--    an advance checks the advance (advance_agrees, which locks it at commit; the application took the lock first) and, at the
--    posting, the application's amount. A support's review (a same-status change) locks no advance.
-- 7. supplier_invoice_entry_agrees (live text: V20261209000700) restated whole: the entry's total is the invoice's total plus the
--    ISR withheld at the application (its debit "ISR por recuperar"); it credits the advance's account with the applied part, debits
--    it with the ISR, with the advance's branch, and credits the withholding's account with the ISR; one withholding of source
--    SUPPLIER_INVOICE exists exactly when the ISR is above 0, annulled with the invoice (BR-PAY-046). Every figure is frozen (the
--    advance's account is set once, the withholding's account is its own), so the check holds at the void too.
--    When a payable part is left, the entry's first credit line credits exactly it, on neither the advance's nor the withholding's
--    account, since a payment copies that line (db-reviewer W1).
-- 8. supplier_balance_write (live text: V20261211160200; SECURITY DEFINER and its search path restated, owner and revoked PUBLIC
--    kept) restated whole: an invoice adds and its void removes its payable part only (C-004, BR-PAY-032).
-- 9. supplier_balance_drift (live text: V20261123160200): the invoices' payable part.
-- 10. supplier_invoice_payments_hold (live text: V20261210100200) restated whole: payments hold at most the payable part, and an
--    invoice with ISR to withhold at payment is paid in one payment of its whole payable part.
--    A payment withholds no ISR from an invoice that applied an advance (BR-PAY-046: its ISR was withheld at the application;
--    db-reviewer W3).
-- 11. supplier_payment_entry_agrees (live text: V20261211160200) restated whole: a payment's debit copies its invoice entry's first
--    credit line, the payables (the application's own credits, the advance's and the ISR's, come after it and are never copied).
-- 12. isr_withholding: source_type also SUPPLIER_INVOICE (source_id the invoice, line 1). The foreign key of source_id to
--    supplier_payment (V20261210100200) becomes the foreign key of a stored generated payment_id, the source_id of a payment's
--    withholding (null for an invoice's, whose invoice_id foreign key covers it).
-- 13. isr_withholding_guard (live text: V20261210100200) restated whole: payment_id, generated, is left out of the frozen
--    comparison (it is not computed yet in a BEFORE trigger); every other clause kept.
-- 14. isr_withholding_check (live text: V20261210100500) restated whole: an inserted or annulled withholding checks its own source,
--    the payment or the invoice.
--
-- Lock order (UseCase-PAY.md, "The payments' lock order", slice 14c-1): an invoice applying an advance takes the order, the supplier,
-- the advance FOR NO KEY UPDATE, then the counters and the posting; its authorisation the invoice, the order, the supplier, the
-- advance; its void the invoice, the order, the supplier, the advance, its withholding, the entry's void. The supplier always comes
-- before its advances, as in every payment writer. The commit-time checks lock the advance after everything the application holds.
--
-- No backfill: every invoice before has no advance (the defaults), every withholding is a payment's. No new definer function; no
-- trigger on another module's table. The grants name the columns the application writes.

-- ---- 1. the invoice -------------------------------------------------------------------------------------------------------------

ALTER TABLE supplier_invoice
  ADD COLUMN advance_id uuid,
  ADD COLUMN independent_of_advance boolean,
  ADD COLUMN advance_applied bigint NOT NULL DEFAULT 0 CONSTRAINT supplier_invoice_advance_applied_ck CHECK (advance_applied >= 0),
  ADD COLUMN advance_isr bigint NOT NULL DEFAULT 0 CONSTRAINT supplier_invoice_advance_isr_ck CHECK (advance_isr >= 0),
  ADD CONSTRAINT supplier_invoice_advance_fk FOREIGN KEY (tenant_id, advance_id) REFERENCES advance (tenant_id, id),
  -- BR-PAY-032: an application is at most the total; an invoice that applies an advance is not "independent" of it.
  ADD CONSTRAINT supplier_invoice_advance_ck CHECK (
    advance_applied <= total
    AND (advance_id IS NOT NULL OR (advance_applied = 0 AND advance_isr = 0))
    AND (advance_id IS NULL OR independent_of_advance IS NULL)
    -- BR-PAY-046: ISR at the application only on an invoice that carries ISR.
    AND (advance_isr = 0 OR isr_mode IS NOT NULL)
    -- Applied at the posting: nothing while it waits or once discarded, something once posted.
    AND (CASE WHEN status IN ('CONTABILIZADA', 'ANULADA') THEN advance_id IS NULL OR advance_applied > 0
              ELSE advance_applied = 0 AND advance_isr = 0 END));

-- An advance's invoices: advance_balance and advance_agrees, UC-PAY-028's applications, and the foreign key.
CREATE INDEX supplier_invoice_advance_idx ON supplier_invoice (tenant_id, advance_id) INCLUDE (status, advance_applied, advance_isr)
  WHERE advance_id IS NOT NULL;

GRANT INSERT (advance_id, independent_of_advance, advance_applied, advance_isr) ON supplier_invoice TO bba_app;
GRANT UPDATE (advance_applied, advance_isr) ON supplier_invoice TO bba_app;

-- ---- 2. the invoice's guard -------------------------------------------------------------------------------------------------------

-- V20261211130200's definition; one change: a waiting invoice's posting also writes advance_applied and advance_isr.
CREATE OR REPLACE FUNCTION supplier_invoice_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r        record;
  closer   uuid;
  changes  text[];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'supplier_invoice %: an invoice is inserted at version 1', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    -- Slice 14b stage 2: an invoice is never inserted already reviewed (BR-PAY-041: the review is another person's, UC-PAY-037).
    IF NEW.support_reviewed_at IS NOT NULL OR NEW.support_reviewed_by IS NOT NULL THEN
      RAISE EXCEPTION 'supplier_invoice %: an invoice is inserted with its support not reviewed', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'CONTABILIZADA' THEN
      IF NEW.current_round_id IS NOT NULL OR NEW.differences_fingerprint IS NOT NULL OR NEW.posted_by IS DISTINCT FROM NEW.created_by THEN
        RAISE EXCEPTION 'supplier_invoice %: an invoice recorded as posted has no round and is posted by its recorder', NEW.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NEW.status = 'PENDIENTE_AUTORIZACION' THEN
      SELECT subject_type, subject_id, status INTO r FROM public.approval_round
       WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
      IF r.subject_type IS DISTINCT FROM 'SUPPLIER_INVOICE' OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN'
         OR NOT EXISTS (SELECT 1 FROM public.approval_step
                         WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                           AND actor_id = NEW.created_by)
         OR EXISTS (SELECT 1 FROM public.approval_step
                     WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT') THEN
        RAISE EXCEPTION 'supplier_invoice %: a waiting invoice names its own open round, just submitted by its recorder (BR-PAY-021)',
          NEW.number USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      RAISE EXCEPTION 'supplier_invoice %: an invoice is inserted CONTABILIZADA or PENDIENTE_AUTORIZACION', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'supplier_invoice %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  -- BR-PAY-041, BR-APR-002 (slice 14b stage 2): the support's review, a change of its own, written once by its updater, never the
  -- recorder, on an invoice with a support that is neither voided nor discarded; nothing else changes with it.
  IF NEW.support_reviewed_at IS DISTINCT FROM OLD.support_reviewed_at OR NEW.support_reviewed_by IS DISTINCT FROM OLD.support_reviewed_by
  THEN
    changes := ARRAY['support_reviewed_at', 'support_reviewed_by', 'updated_at', 'updated_by', 'version', 'dte_series_key',
                     'dte_number_key'];
    IF OLD.support_file_id IS NULL OR OLD.support_reviewed_at IS NOT NULL OR OLD.status IN ('ANULADA', 'DESCARTADA')
       OR NEW.support_reviewed_at IS NULL OR NEW.support_reviewed_by IS DISTINCT FROM NEW.updated_by
       OR NEW.support_reviewed_by = OLD.created_by
       OR (to_jsonb(NEW) - changes) IS DISTINCT FROM (to_jsonb(OLD) - changes) THEN
      RAISE EXCEPTION 'supplier_invoice %: a support is reviewed once, by another person than the recorder, by a change of its own (BR-PAY-041)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- The columns each transition may change, beyond the status and the standard ones. The generated keys are not computed yet in a
  -- BEFORE trigger (NEW holds null); they follow the series and number, which no transition changes.
  IF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
    changes := ARRAY['void_reason', 'voided_at', 'voided_by'];
  ELSIF OLD.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') AND NEW.status = 'CONTABILIZADA' THEN
    -- Slice 14c-1 part b (BR-PAY-032): a waiting invoice applies its advance when it posts.
    changes := ARRAY['entry_id', 'stock_date', 'posted_at', 'posted_by', 'advance_applied', 'advance_isr'];
  ELSIF OLD.status = 'PENDIENTE_AUTORIZACION' AND NEW.status = 'DIFERENCIA_RECHAZADA' THEN
    changes := ARRAY[]::text[];
  ELSIF OLD.status IN ('DIFERENCIA_RECHAZADA', 'PENDIENTE_AUTORIZACION') AND NEW.status = 'PENDIENTE_AUTORIZACION' THEN
    changes := ARRAY['current_round_id', 'differences_fingerprint'];
  ELSIF OLD.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') AND NEW.status = 'DESCARTADA' THEN
    changes := ARRAY['discard_reason', 'discarded_at', 'discarded_by'];
  ELSE
    RAISE EXCEPTION 'supplier_invoice %: % to % is not a change of BR-PAY-011 or BR-PAY-021', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  changes := changes || ARRAY['status', 'updated_at', 'updated_by', 'version', 'dte_series_key', 'dte_number_key'];
  IF (to_jsonb(NEW) - changes) IS DISTINCT FROM (to_jsonb(OLD) - changes) THEN
    RAISE EXCEPTION 'supplier_invoice %: % to % changes only its own columns', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.status = 'ANULADA' THEN
    -- BR-APR-007: whoever recorded the invoice cannot void it (voided_by is set exactly when ANULADA, supplier_invoice_void_ck).
    IF NEW.voided_by = OLD.created_by THEN
      RAISE EXCEPTION 'supplier_invoice %: whoever recorded an invoice cannot void it (BR-APR-007)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.status = 'DESCARTADA' THEN
    IF NEW.discarded_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'supplier_invoice %: the discard is its updater''s', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-023 (W5): a waiting invoice's round ends with it, withdrawn by the discarder; a rejected one's is already closed.
    IF OLD.status = 'PENDIENTE_AUTORIZACION' AND NOT EXISTS (
         SELECT 1 FROM public.approval_round wr
           JOIN public.approval_step ws ON ws.tenant_id = wr.tenant_id AND ws.round_id = wr.id AND ws.kind = 'WITHDRAW'
          WHERE wr.tenant_id = NEW.tenant_id AND wr.id = NEW.current_round_id AND wr.status = 'WITHDRAWN'
            AND wr.subject_type = 'SUPPLIER_INVOICE' AND wr.subject_id = NEW.id AND ws.actor_id = NEW.discarded_by) THEN
      RAISE EXCEPTION 'supplier_invoice %: a waiting invoice is discarded with its round withdrawn by the discarder (BR-PAY-023)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- The round's state and who closed it (its one APPROVE, REJECT or WITHDRAW step); no row leaves every field null, refused below.
  SELECT subject_type, subject_id, status INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'SUPPLIER_INVOICE' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'supplier_invoice %: the round is not this invoice''s', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT actor_id INTO closer FROM public.approval_step
   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind IN ('APPROVE', 'REJECT', 'WITHDRAW');

  IF OLD.status = 'PENDIENTE_AUTORIZACION' AND NEW.status = 'CONTABILIZADA' THEN
    IF NEW.posted_by IS DISTINCT FROM NEW.updated_by OR closer IS DISTINCT FROM NEW.posted_by THEN
      RAISE EXCEPTION 'supplier_invoice %: a waiting invoice posts by the person who closed its round (BR-PAY-022, BR-PAY-023)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF r.status = 'APPROVED' THEN
      -- BR-PAY-022: authorised by the poster, never by the recorder.
      IF NEW.posted_by = OLD.created_by THEN
        RAISE EXCEPTION 'supplier_invoice %: a waiting invoice is never authorised by its recorder (BR-PAY-022)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF r.status IS DISTINCT FROM 'WITHDRAWN' THEN
      -- BR-PAY-023 as widened: otherwise a comparison withdrew the round and found no difference; supplier_invoice_posting_agrees
      -- proves it at commit.
      RAISE EXCEPTION 'supplier_invoice %: a waiting invoice posts with its round approved, or withdrawn by a comparison (BR-PAY-022, BR-PAY-023)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'DIFERENCIA_RECHAZADA' AND NEW.status = 'CONTABILIZADA' THEN
    -- BR-PAY-023: a comparison found no difference; supplier_invoice_posting_agrees proves it at commit.
    IF r.status IS DISTINCT FROM 'REJECTED' OR NEW.posted_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'supplier_invoice %: a rejected invoice posts by a comparison, its round still rejected (BR-PAY-023)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.status = 'DIFERENCIA_RECHAZADA' THEN
    IF r.status IS DISTINCT FROM 'REJECTED' OR closer = OLD.created_by THEN
      RAISE EXCEPTION 'supplier_invoice %: rejected with its round rejected, never by its recorder (BR-PAY-022)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE -- to PENDIENTE_AUTORIZACION again: a new round, just submitted by the person comparing (BR-PAY-023).
    IF NEW.current_round_id IS NOT DISTINCT FROM OLD.current_round_id OR r.status IS DISTINCT FROM 'OPEN'
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                         AND actor_id = NEW.updated_by)
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT') THEN
      RAISE EXCEPTION 'supplier_invoice %: waits again with a new open round of its own, just submitted by its updater (BR-PAY-023)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- A waiting invoice compared again: its old round withdrawn by the same person (a rejected one's is already REJECTED).
    IF OLD.status = 'PENDIENTE_AUTORIZACION' AND NOT EXISTS (
         SELECT 1 FROM public.approval_round wr
           JOIN public.approval_step ws ON ws.tenant_id = wr.tenant_id AND ws.round_id = wr.id AND ws.kind = 'WITHDRAW'
          WHERE wr.tenant_id = NEW.tenant_id AND wr.id = OLD.current_round_id AND wr.status = 'WITHDRAWN'
            AND wr.subject_type = 'SUPPLIER_INVOICE' AND wr.subject_id = NEW.id AND ws.actor_id = NEW.updated_by) THEN
      RAISE EXCEPTION 'supplier_invoice %: a waiting invoice waits again with its old round withdrawn by its updater (BR-PAY-023)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- A comparison found other differences than the round's (db-reviewer W4): the fingerprint changes with the round.
    IF OLD.status = 'PENDIENTE_AUTORIZACION' AND NEW.differences_fingerprint IS NOT DISTINCT FROM OLD.differences_fingerprint THEN
      RAISE EXCEPTION 'supplier_invoice %: a waiting invoice waits again only with other differences (BR-PAY-023)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- ---- 3. the advance's open balance ------------------------------------------------------------------------------------------------

-- V20261211160200's definition with the applications: its amount once paid, less what posted invoices apply of it, plus the ISR they
-- withheld (BR-PAY-045, BR-PAY-046). A voided invoice (ANULADA) gives its application back; a waiting one holds nothing yet.
CREATE OR REPLACE FUNCTION advance_balance(p_tenant uuid, p_advance uuid) RETURNS bigint
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT (CASE WHEN a.status IN ('PAGADO', 'LIQUIDADO') THEN a.amount ELSE 0 END
          - coalesce((SELECT sum(i.advance_applied - i.advance_isr) FROM public.supplier_invoice i
                       WHERE i.tenant_id = a.tenant_id AND i.advance_id = a.id AND i.status = 'CONTABILIZADA'), 0))::bigint
    FROM public.advance a
   WHERE a.tenant_id = p_tenant AND a.id = p_advance
$$;

-- ---- 4. the advance's check at commit ---------------------------------------------------------------------------------------------

-- V20261211160200's definition with the invoices that name the advance (BR-PAY-032): of its supplier and branch, dated on or after
-- it, of its order when it has one, a PROVEEDOR advance's only; a posted application only while the advance is PAGADO.
CREATE OR REPLACE FUNCTION advance_agrees(p_tenant uuid, p_advance uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a        record;
  s        record;
  v        record;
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
  balance := public.advance_balance(p_tenant, p_advance);
  IF balance < 0 THEN
    RAISE EXCEPTION 'advance %: its open balance is % (BR-PAY-045)', a.number, balance USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- ---- 5. the application's amount --------------------------------------------------------------------------------------------------

-- R-4 b (BR-PAY-032): at its posting, an invoice applies min(its total, what the advance held just before it). Run at commit, after
-- advance_agrees locked the advance; nothing else in the transaction changes what the advance holds (each application is a posting
-- of its own, locked by the application first).
CREATE FUNCTION supplier_invoice_advance_applies(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i       record;
  before  bigint;
BEGIN
  SELECT number, total, advance_id, advance_applied, advance_isr INTO i FROM public.supplier_invoice
   WHERE tenant_id = p_tenant AND id = p_invoice;
  IF i.advance_id IS NULL THEN
    RETURN;
  END IF;
  before := public.advance_balance(p_tenant, i.advance_id) + i.advance_applied - i.advance_isr;
  IF i.advance_applied <> least(i.total, before) THEN
    RAISE EXCEPTION 'supplier_invoice %: it applies % of an advance that held %, not the least of that and its total % (BR-PAY-032)',
      i.number, i.advance_applied, before, i.total USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- ---- 6. the invoice's check -------------------------------------------------------------------------------------------------------

-- V20261207234400's definition with the advance: an insert or a change of status of an invoice that names one checks the advance,
-- and its posting the application's amount.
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
  IF NEW.status IN ('CONTABILIZADA', 'ANULADA') THEN
    PERFORM public.supplier_invoice_entry_agrees(NEW.tenant_id, NEW.id);
    PERFORM public.supplier_invoice_stock_agrees(NEW.tenant_id, NEW.id);
  END IF;
  -- Slice 14c-1 part b (BR-PAY-032): only an insert or a change of status moves what the advance holds.
  IF NEW.advance_id IS NOT NULL AND (TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM NEW.status) THEN
    PERFORM public.advance_agrees(NEW.tenant_id, NEW.advance_id);
  END IF;
  IF NEW.status = 'CONTABILIZADA' AND (TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM 'CONTABILIZADA') THEN
    PERFORM public.supplier_invoice_posting_agrees(NEW.tenant_id, NEW.id);
    PERFORM public.supplier_invoice_advance_applies(NEW.tenant_id, NEW.id);
  END IF;
  RETURN NULL;
END
$$;

-- ---- 7. the invoice's entry -------------------------------------------------------------------------------------------------------

-- V20261209000700's definition with the application (BR-PAY-032, BR-PAY-046): the entry's total and its credits are the invoice's
-- total plus the ISR withheld at the application; the advance's credit and the ISR's lines are on the frozen accounts (the advance's,
-- set once; the withholding's own); one withholding exactly when the ISR is above 0, in the invoice's state.
CREATE OR REPLACE FUNCTION public.supplier_invoice_entry_agrees(p_tenant uuid, p_invoice uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  i  record;
  a  record;
BEGIN
  SELECT * INTO i FROM public.supplier_invoice WHERE tenant_id = p_tenant AND id = p_invoice;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_invoice %: an entry of a supplier invoice needs its invoice (BR-JRN-014)', p_invoice
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = i.tenant_id AND e.id = i.entry_id AND e.origin = 'PURCHASING' AND e.type = 'CO'
          AND e.document_type = 'SUPPLIER_INVOICE' AND e.document_id = i.id AND e.document_purpose = 'MAIN'
          AND e.document_date = i.invoice_date AND e.total = i.total + i.advance_isr AND e.reference = i.number
          AND e.status = CASE i.status WHEN 'CONTABILIZADA' THEN 'POSTED' ELSE 'VOIDED' END)
     OR (SELECT sum(l.credit) FROM public.journal_entry_line l WHERE l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id)
        IS DISTINCT FROM (i.total + i.advance_isr)::numeric THEN
    RAISE EXCEPTION 'supplier_invoice %: its entry must be its own, of its date and total, posted while it is recorded and voided once it is annulled (BR-JRN-014, BR-PAY-012)',
      i.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT account_id, branch_id INTO a FROM public.advance WHERE tenant_id = i.tenant_id AND id = i.advance_id;
  -- BR-PAY-012, BR-PAY-032 (db-reviewer W1): the entry's first credit line is the payables, of the payable part, on neither the
  -- advance's account nor an ISR withholding's; a payment copies it (supplier_payment_entry_agrees). None when the advance pays all.
  IF i.total - i.advance_applied > 0 AND NOT EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id
          AND l.line_no = (SELECT min(c.line_no) FROM public.journal_entry_line c
                            WHERE c.tenant_id = i.tenant_id AND c.entry_id = i.entry_id AND c.credit > 0)
          AND l.debit = 0 AND l.credit = i.total - i.advance_applied
          AND l.account_id IS DISTINCT FROM a.account_id
          AND NOT EXISTS (SELECT 1 FROM public.isr_withholding w
                           WHERE w.tenant_id = i.tenant_id AND w.source_type = 'SUPPLIER_INVOICE' AND w.source_id = i.id
                             AND w.account_id = l.account_id)) THEN
    RAISE EXCEPTION 'supplier_invoice %: its entry''s first credit is the payables, of its total less the advance applied (BR-PAY-012, BR-PAY-032)',
      i.number USING ERRCODE = 'check_violation';
  END IF;
  IF i.advance_applied > 0 THEN
    -- BR-PAY-032: the applied part credited to the advance's account, with its branch and no other dimension; BR-PAY-046: the ISR
    -- debited to it ("ISR por recuperar"). The application refuses those accounts on an invoice's own lines (BR-PAY-009).
    IF a.account_id IS NULL
       OR (SELECT coalesce(sum(l.credit), 0) FROM public.journal_entry_line l
            WHERE l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id AND l.account_id = a.account_id) <> i.advance_applied
       OR (SELECT coalesce(sum(l.debit), 0) FROM public.journal_entry_line l
            WHERE l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id AND l.account_id = a.account_id) <> i.advance_isr
       OR NOT EXISTS (
            SELECT 1 FROM public.journal_entry_line l
             WHERE l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id AND l.account_id = a.account_id AND l.debit = 0
               AND l.credit = i.advance_applied AND l.branch_id = a.branch_id AND l.cost_center_id IS NULL
               AND l.business_line_id IS NULL AND l.project_id IS NULL) THEN
      RAISE EXCEPTION 'supplier_invoice %: its entry credits the advance''s account with the applied part and debits it with the ISR withheld, with the advance''s branch (BR-PAY-032, BR-PAY-046)',
        i.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  -- BR-PAY-046, BR-PAY-005: one withholding of the invoice exactly when ISR was withheld at the application, of its figures and the
  -- invoice's date, credited to its account with no dimension; annulled once the invoice is voided.
  IF (SELECT count(*) FROM public.isr_withholding w
       WHERE w.tenant_id = i.tenant_id AND w.source_type = 'SUPPLIER_INVOICE' AND w.source_id = i.id)
     <> (CASE WHEN i.advance_isr > 0 THEN 1 ELSE 0 END)
     OR (i.advance_isr > 0 AND NOT EXISTS (
       SELECT 1 FROM public.isr_withholding w
        WHERE w.tenant_id = i.tenant_id AND w.source_type = 'SUPPLIER_INVOICE' AND w.source_id = i.id AND w.line_no = 1
          AND w.invoice_id = i.id AND w.supplier_id = i.supplier_id AND w.base = i.isr_base AND w.amount = i.advance_isr
          AND w.suggested = i.advance_isr AND w.withholding_date = i.invoice_date
          AND (CASE i.status WHEN 'CONTABILIZADA' THEN w.status IN ('PENDIENTE_SAT', 'EN_PAGO_SAT', 'PAGADA_SAT')
                             ELSE w.status = 'ANULADA' END)
          AND EXISTS (
            SELECT 1 FROM public.journal_entry_line l
             WHERE l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id AND l.account_id = w.account_id AND l.debit = 0
               AND l.credit = i.advance_isr AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL
               AND l.project_id IS NULL))) THEN
    RAISE EXCEPTION 'supplier_invoice %: a posted invoice that withheld ISR at an advance''s application has its one withholding, credited to its account and annulled once the invoice is voided (BR-PAY-046, BR-PAY-005)',
      i.number USING ERRCODE = 'check_violation';
  END IF;
END
$function$;

-- ---- 8. the supplier's balance (C-004) --------------------------------------------------------------------------------------------

-- V20261211160200's definition; one change: an invoice adds, and its void removes, its payable part (total - advance_applied).
-- SECURITY DEFINER and the search path are restated, since CREATE OR REPLACE replaces the whole definition; the owner and the
-- revoked PUBLIC grant are kept.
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
    IF NEW.total = 0 THEN
      RETURN NULL;
    END IF;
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
  -- An invoice owes its payable part from its posting: its insert as CONTABILIZADA, or a waiting invoice becoming CONTABILIZADA.
  IF (TG_OP = 'INSERT' AND NEW.status = 'CONTABILIZADA')
     OR (TG_OP = 'UPDATE' AND OLD.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') AND NEW.status = 'CONTABILIZADA') THEN
    INSERT INTO public.supplier_balance (tenant_id, supplier_id, balance)
    VALUES (NEW.tenant_id, NEW.supplier_id, NEW.total - NEW.advance_applied)
    ON CONFLICT (tenant_id, supplier_id) DO UPDATE SET balance = public.supplier_balance.balance + EXCLUDED.balance;
  ELSIF TG_OP = 'UPDATE' AND OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
    UPDATE public.supplier_balance SET balance = balance - (OLD.total - OLD.advance_applied)
     WHERE tenant_id = OLD.tenant_id AND supplier_id = OLD.supplier_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a voided invoice' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NULL;
END
$$;

-- ---- 9. C-004's drift check -------------------------------------------------------------------------------------------------------

-- V20261123160200's definition (same result columns); one change: an invoice owes its payable part.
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
      SELECT i.supplier_id, i.total - i.advance_applied AS amount FROM public.supplier_invoice i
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

-- ---- 10. what payments hold of an invoice -----------------------------------------------------------------------------------------

-- V20261210100200's definition with the payable part (total - advance_applied) in place of the total.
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
  SELECT number, status, total - advance_applied AS payable, advance_applied INTO i FROM public.supplier_invoice
   WHERE tenant_id = p_tenant AND id = p_invoice FOR NO KEY UPDATE;
  SELECT coalesce(sum(l.amount), 0), count(*), count(*) FILTER (WHERE l.isr_suggested > 0) INTO held, n, taxed
    FROM public.supplier_payment_line l
    JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
   WHERE l.tenant_id = p_tenant AND l.invoice_id = p_invoice AND p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO');
  IF held > 0 AND i.status IS DISTINCT FROM 'CONTABILIZADA' THEN
    RAISE EXCEPTION 'supplier_invoice %: a % invoice has a pending or posted payment (BR-PAY-011, BR-PAY-013)', i.number, i.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF held > i.payable THEN
    RAISE EXCEPTION 'supplier_invoice %: its pending and posted payments hold % of a payable part of % (BR-PAY-013, BR-PAY-032)',
      i.number, held, i.payable USING ERRCODE = 'check_violation';
  END IF;
  IF taxed > 0 AND (n <> 1 OR held <> i.payable) THEN
    RAISE EXCEPTION 'supplier_invoice %: an invoice with ISR to withhold is paid whole, in one payment (BR-PAY-026)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-046 (db-reviewer W3): an invoice an advance paid part of withheld its ISR at the application; no payment withholds again.
  IF taxed > 0 AND i.advance_applied > 0 THEN
    RAISE EXCEPTION 'supplier_invoice %: its ISR was withheld at the advance''s application; its payment withholds none (BR-PAY-046)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- ---- 11. the payment's entry ------------------------------------------------------------------------------------------------------

-- V20261211160200's definition; one change: an APLICACION line's debit copies the first credit line of its invoice's entry (the
-- payables, BR-PAY-012), never the application's credits of the advance or the ISR that follow it.
CREATE OR REPLACE FUNCTION public.supplier_payment_entry_agrees(p_tenant uuid, p_payment uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  p    record;
  k    integer;
  adv  bigint;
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
  SELECT count(*) FILTER (WHERE l.isr_amount > 0), coalesce(sum(l.amount) FILTER (WHERE l.kind = 'ANTICIPO'), 0) INTO k, adv
    FROM public.supplier_payment_line l WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = p.tenant_id AND e.id = p.entry_id AND e.origin = 'PURCHASING' AND e.type = 'EG'
          AND e.document_type = 'SUPPLIER_PAYMENT' AND e.document_id = p.id AND e.document_purpose = 'MAIN'
          AND e.document_date = p.payment_date AND e.total = p.total + adv AND e.reference = p.number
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
              -- The ISR credit: the r-th line with ISR credits its withholding's account at line p.line_count + r.
              SELECT 1 FROM (
                SELECT pl.line_no, pl.isr_amount, row_number() OVER (ORDER BY pl.line_no) AS r
                  FROM public.supplier_payment_line pl
                 WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.isr_amount > 0) x
                JOIN public.isr_withholding w ON w.tenant_id = p.tenant_id AND w.source_type = 'SUPPLIER_PAYMENT'
                                              AND w.source_id = p.id AND w.line_no = x.line_no
               WHERE l.line_no = p.line_count + x.r AND l.debit = 0 AND l.credit = x.isr_amount AND l.account_id = w.account_id
                 AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL))) THEN
    RAISE EXCEPTION 'supplier_payment %: each debit of its entry copies the payables credit of the entry of the invoice it pays or debits its advance''s account, each ISR withheld is credited to its withholding''s account, and its last line credits the bank''s ledger account for the bank amount (BR-JRN-015, BR-PAY-018, BR-PAY-045)',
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

-- ---- 12. the withholdings' source -------------------------------------------------------------------------------------------------

ALTER TABLE isr_withholding DROP CONSTRAINT isr_withholding_source_type_ck;
ALTER TABLE isr_withholding ADD CONSTRAINT isr_withholding_source_type_ck
  CHECK (source_type IN ('SUPPLIER_PAYMENT', 'SUPPLIER_INVOICE')) NOT VALID;
ALTER TABLE isr_withholding VALIDATE CONSTRAINT isr_withholding_source_type_ck;
-- BR-PAY-046: an invoice's withholding is its line 1, the invoice its source.
ALTER TABLE isr_withholding ADD CONSTRAINT isr_withholding_invoice_source_ck
  CHECK (source_type <> 'SUPPLIER_INVOICE' OR (source_id = invoice_id AND line_no = 1)) NOT VALID;
ALTER TABLE isr_withholding VALIDATE CONSTRAINT isr_withholding_invoice_source_ck;
-- The payment a payment's withholding comes from, for its foreign key; an invoice's has none (invoice_id's foreign key covers it).
-- Every stored value is the source_id of a SUPPLIER_PAYMENT row, so the new foreign key holds for every existing row.
ALTER TABLE isr_withholding DROP CONSTRAINT isr_withholding_payment_fk;
ALTER TABLE isr_withholding
  ADD COLUMN payment_id uuid GENERATED ALWAYS AS (CASE WHEN source_type = 'SUPPLIER_PAYMENT' THEN source_id END) STORED;
ALTER TABLE isr_withholding
  ADD CONSTRAINT isr_withholding_payment_fk FOREIGN KEY (tenant_id, payment_id) REFERENCES supplier_payment (tenant_id, id);
-- The foreign key's own index (a payment is never deleted, but every foreign key has one).
CREATE INDEX isr_withholding_payment_fk_idx ON isr_withholding (tenant_id, payment_id) WHERE payment_id IS NOT NULL;

-- ---- 13. the withholding's guard --------------------------------------------------------------------------------------------------

-- V20261210100200's definition with payment_id left out of the frozen comparison (a generated column is not computed yet in a BEFORE
-- trigger; it follows source_type and source_id, which the comparison freezes).
CREATE OR REPLACE FUNCTION isr_withholding_guard() RETURNS trigger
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
  IF (to_jsonb(NEW) - ARRAY['status', 'sat_payment_id', 'certificate_number', 'certificate_date', 'updated_at', 'updated_by', 'version',
                            'payment_id'])
     IS DISTINCT FROM
     (to_jsonb(OLD) - ARRAY['status', 'sat_payment_id', 'certificate_number', 'certificate_date', 'updated_at', 'updated_by', 'version',
                            'payment_id'])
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

-- ---- 14. the withholding's check --------------------------------------------------------------------------------------------------

-- V20261210100500's definition; one change: an inserted or annulled withholding checks its own source, a supplier payment's entry
-- or, since slice 14c-1 part b, a supplier invoice's (BR-PAY-046).
CREATE OR REPLACE FUNCTION isr_withholding_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' OR NEW.status = 'ANULADA' THEN
    IF NEW.source_type = 'SUPPLIER_INVOICE' THEN
      PERFORM public.supplier_invoice_entry_agrees(NEW.tenant_id, NEW.source_id);
    ELSE
      PERFORM public.supplier_payment_entry_agrees(NEW.tenant_id, NEW.source_id);
    END IF;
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

-- Called by the invoice's check, which runs as the application role.
GRANT EXECUTE ON FUNCTION supplier_invoice_advance_applies(uuid, uuid) TO bba_app;
