-- A credit note whose returned goods cannot go out of stock again, slice 15d (2026-12-12; BR-SAL-043; the risk fix before stage 4). Owning
-- module: sales (sales.sal). Implements: UC-SAL-038, UC-SAL-041, BR-SAL-043 (terminal outcome), BR-SAL-039, BR-SAL-044, BR-JRN-014. After V20261213600100.
--
-- The case: the certifier rejects a note's DTE, or cancels it at a person's request, after the goods the note put back were sold
-- again. The stock refuses to take them out (INV_INSUFFICIENT_STOCK), the note stays pending and the worker retried for ever, holding
-- the note's month. The terminal outcome (decided under the standing decision of 2026-12-11, provisional): the note ends `ANULADA`
-- as for any rejection or cancellation (its MAIN entry reversed, the customer's balance given back by `customer_balance_write`'s
-- existing branch), but its returns stand in stock and its COST entry stays posted, flagged `stock_kept` for the accountant's review.
-- The kept returns still count against the sale's lines (they are physical) so the goods are never returned twice: a correction is
-- an amount-only note (DESCUENTO or ERROR).
--
-- 1. sale_note.stock_kept (boolean, default false) and sale_note_stock_kept_ck (only on an ANULADA note).
-- 2. sale_note_guard, restated whole from V20261213100000 (its only text): `stock_kept` joins the columns the two cancelling
--    transitions (RECHAZADO and ANULADO) may set; no other transition touches it.
-- 3. sale_note_caps, restated whole from V20261213600100 (its newest text): a cancelled note with `stock_kept` still counts its
--    returned quantities in the two quantity caps (the two `stock_kept` clauses); money caps count authorised notes as before.
-- 4. sale_note_entry_agrees, restated whole from V20261213600100: a cancelled note with `stock_kept` has its returns standing (not
--    undone), its COST entry still POSTED, and returns to keep (hunks marked). Its MAIN entry is VOIDED as before.
-- D5's customer_balance_write, customer_balance_drift and sale_receipts_hold are not restated: they key on the note's status and
-- refund form only, so the cancelled note's balance is given back as for any cancellation.

ALTER TABLE sale_note ADD COLUMN stock_kept boolean NOT NULL DEFAULT false;
ALTER TABLE sale_note ADD CONSTRAINT sale_note_stock_kept_ck CHECK (NOT stock_kept OR status = 'ANULADA');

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

CREATE OR REPLACE FUNCTION sale_note_caps(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s      record;
  taken  numeric;
  annul  integer;
BEGIN
  SELECT number, status, fel_status, total INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale FOR NO KEY UPDATE;
  SELECT coalesce(sum(t.total), 0), count(*) FILTER (WHERE t.reason_kind = 'ANULACION') INTO taken, annul
    FROM public.sale_note t WHERE t.tenant_id = p_tenant AND t.sale_id = p_sale AND t.type = 'NCV' AND t.status = 'AUTORIZADA';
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
  SELECT condition, entry_id, cost_entry_id INTO s FROM public.sale WHERE tenant_id = n.tenant_id AND id = n.sale_id;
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
                 AND EXISTS (SELECT 1 FROM public.journal_entry_line sl
                              WHERE sl.tenant_id = n.tenant_id AND sl.entry_id = s.entry_id AND sl.line_no = 1 AND sl.debit > 0
                                AND sl.account_id = n.receivable_account_id)))
            AND l.branch_id IS NOT DISTINCT FROM n.branch_id AND l.cost_center_id IS NOT DISTINCT FROM n.cost_center_id
            AND l.business_line_id IS NOT DISTINCT FROM n.business_line_id AND l.project_id IS NOT DISTINCT FROM n.project_id)) THEN
    RAISE EXCEPTION 'sale_note %: its entry''s lines are the base to the returns account, the IVA to the IVA debit account and the total to the sale''s receivable account (BR-SAL-038, BR-JRN-016)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  IF n.refund_form = 'SALDO' AND s.condition IS DISTINCT FROM 'CREDITO' THEN
    RAISE EXCEPTION 'sale_note %: a note refunded to the balance is on a credit sale (BR-SAL-040)', n.number USING ERRCODE = 'check_violation';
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

GRANT UPDATE (stock_kept) ON sale_note TO bba_app;
