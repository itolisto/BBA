-- The waiting supplier invoice (slice 12c stage 3): an invoice whose price or quantity differs from its purchase order is recorded,
-- numbered and kept, but posts nothing until another person authorises its differences. Owning module: purchasing. Implements:
-- BR-PAY-021 (the waiting invoice), BR-PAY-022 (authorising and rejecting its differences), BR-PAY-023 (its discard; compare again
-- comes with stage 4, the guard already admits it), BR-PUR-009 (the comparison, proved at the posting), BR-PUR-004 as revised (the
-- billed sums count posted invoices, a line billed above its quantity only by its posted lines' authorized_excess; waiting invoices
-- hold), BR-PUR-002 as revised (no cancel while a waiting invoice names the order), BR-PAY-002 as revised (live = neither voided nor
-- discarded), BR-INV-011 as revised (user decision 2026-12-07: the stock enters the day the invoice posts), BR-PAY-007 (aging by
-- the posting day); UC-PAY-003 (a difference waits), UC-PAY-012, UC-PAY-013, UC-PAY-015, UC-PUR-009 (E: the waiting invoice).
--
-- 1. supplier_invoice:
--    - status gains PENDIENTE_AUTORIZACION, DIFERENCIA_RECHAZADA and DESCARTADA (terminal, keeps its CMP number);
--    - current_round_id (its SUPPLIER_INVOICE round, ADR-0017 amendment 5), differences_fingerprint (BR-PAY-022: the differences
--      the round was opened on), posted_at and posted_by (the posting: the recording for an invoice that never waited, the
--      authorisation or the comparison for one that did), discard_reason, discarded_at, discarded_by;
--    - entry_id and stock_date become nullable: only the posting sets them (supplier_invoice_posted_ck);
--    - the rows already there are posted at their recording: posted_at = created_at, posted_by = created_by (the backfill below).
-- 2. supplier_invoice_line.authorized_excess: the base quantity (thousandths) the authorisation let the line bill above its order
--    line's pending; 0 by default, written once, while its invoice waits, by the authorisation (supplier_invoice_line_guard).
-- 3. supplier_invoice_guard replaced: the transitions of BR-PAY-021..023. Insert: CONTABILIZADA with no round, posted by its
--    recorder, or PENDIENTE_AUTORIZACION naming its own OPEN round just submitted by its recorder. PENDIENTE_AUTORIZACION to
--    CONTABILIZADA (its round APPROVED by the poster, never the recorder), to DIFERENCIA_RECHAZADA (its round REJECTED, never by the
--    recorder) or to DESCARTADA; DIFERENCIA_RECHAZADA to CONTABILIZADA (a comparison found no difference: the round stays REJECTED,
--    and supplier_invoice_posting_agrees proves it at commit), to PENDIENTE_AUTORIZACION (a new OPEN round of its own, submitted by
--    the person comparing) or to DESCARTADA; CONTABILIZADA to ANULADA as before (BR-PAY-011, BR-APR-007). Each transition changes
--    only its own columns.
-- 4. supplier_invoice_check replaced: the entry and stock agreements for posted invoices (CONTABILIZADA, ANULADA) only; at the
--    posting (the insert of a posted invoice, or a waiting one becoming CONTABILIZADA) supplier_invoice_posting_agrees: each
--    inventory line's debit on its product's fixed account (the line's own check runs at its insert, when a waiting invoice has no
--    entry yet), and without an APPROVED round no excess, no direct invoice that waited, and for an order's invoice no difference
--    (BR-PUR-009: price per base unit by cross-multiplication; posted and held within the quantity and the authorised excess). It runs
--    only on that transition, so a later void or a revision of the order never re-fails it.
-- 5. supplier_invoice_line_inventory_agrees replaced: an invoice with no entry (waiting or discarded) has nothing to check yet.
-- 6. purchase_order_billing_agrees replaced: posted <= quantity + the posted lines' authorized_excess; FACTURADA when every line's
--    posted quantity reaches its quantity; a waiting invoice names only an approved or invoiced order (the order locked, as before).
-- 7. purchase_order_guard replaced (V20261207210000's text): an approved order is not cancelled while a waiting invoice names it.
-- 8. supplier_balance_write replaced (V20261123160200's text): an invoice adds its total when it becomes CONTABILIZADA (its insert as
--    such, or the posting of a waiting one); a waiting or discarded invoice owes nothing (BR-PAY-021). C-004's drift check already
--    reads posted invoices only.
-- 9. supplier_invoice_dte_uq and supplier_invoice_dte_authorization_uq rebuilt partial on status NOT IN ('ANULADA', 'DESCARTADA'):
--    a waiting invoice keeps its DTE, a discarded one frees it (BR-PAY-002 as revised).
-- 10. Indexes: supplier_invoice_round_idx (the round's foreign key) and supplier_invoice_waiting_idx (the waiting invoices of a month,
--    `purchasing.api.WaitingSupplierInvoices` and the period close's hold, BR-PER-005 widened by D4; the list's chip "Por autorizar").
--
-- Functions replaced with CREATE OR REPLACE, which keeps their triggers and grants (db/CLAUDE.md, "Migrations"):
-- supplier_invoice_guard, supplier_invoice_line_guard, supplier_invoice_check, supplier_invoice_line_inventory_agrees,
-- purchase_order_billing_agrees, purchase_order_guard, supplier_balance_write. Merge note: slice 12e and slice 13 may replace some of
-- them in parallel (13: supplier_invoice_entry_agrees, not replaced here); whichever merges second regenerates its text from the live
-- definition.
--
-- The backfill lifts FORCE on supplier_invoice for its one statement and disables supplier_invoice_guard_tg (posted_at and posted_by
-- are not columns a void may change) and supplier_invoice_check_tg (it would re-read the rows at commit with no tenant bound), and
-- restores them before the constraints are added (tested on a scratch database, TC-PAY-003-41). The balance trigger fires on status
-- only, so the backfill leaves the stored balances alone.

-- ---- 1. the invoice's new states and columns -------------------------------------------------------------------------------------

ALTER TABLE supplier_invoice DROP CONSTRAINT supplier_invoice_status_ck;
ALTER TABLE supplier_invoice ADD CONSTRAINT supplier_invoice_status_ck CHECK (status IN (
  'CONTABILIZADA', 'ANULADA', 'PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA', 'DESCARTADA')) NOT VALID;
ALTER TABLE supplier_invoice VALIDATE CONSTRAINT supplier_invoice_status_ck;

ALTER TABLE supplier_invoice
  ALTER COLUMN entry_id DROP NOT NULL,
  ALTER COLUMN stock_date DROP NOT NULL,
  ADD COLUMN current_round_id uuid,
  ADD COLUMN differences_fingerprint text CONSTRAINT supplier_invoice_fingerprint_ck CHECK (differences_fingerprint ~ '^[0-9a-f]{64}$'),
  ADD COLUMN posted_at timestamptz,
  ADD COLUMN posted_by uuid,
  ADD COLUMN discard_reason text CONSTRAINT supplier_invoice_discard_reason_ck
    CHECK (btrim(discard_reason) = discard_reason AND char_length(discard_reason) BETWEEN 1 AND 500),
  ADD COLUMN discarded_at timestamptz,
  ADD COLUMN discarded_by uuid,
  ADD CONSTRAINT supplier_invoice_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id);

-- The rows already there were posted at their recording, by their recorder.
ALTER TABLE supplier_invoice NO FORCE ROW LEVEL SECURITY;
ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_guard_tg;
ALTER TABLE supplier_invoice DISABLE TRIGGER supplier_invoice_check_tg;
UPDATE supplier_invoice SET posted_at = created_at, posted_by = created_by;
ALTER TABLE supplier_invoice ENABLE TRIGGER supplier_invoice_check_tg;
ALTER TABLE supplier_invoice ENABLE TRIGGER supplier_invoice_guard_tg;
ALTER TABLE supplier_invoice FORCE ROW LEVEL SECURITY;

-- Posted (CONTABILIZADA, or ANULADA after it) exactly when the posting's columns are set; a waiting invoice names its round and the
-- differences it was opened on; DESCARTADA exactly when the discard's columns are set.
ALTER TABLE supplier_invoice ADD CONSTRAINT supplier_invoice_posted_ck CHECK (
  CASE WHEN status IN ('CONTABILIZADA', 'ANULADA')
       THEN entry_id IS NOT NULL AND stock_date IS NOT NULL AND posted_at IS NOT NULL AND posted_by IS NOT NULL
       ELSE entry_id IS NULL AND stock_date IS NULL AND posted_at IS NULL AND posted_by IS NULL END) NOT VALID;
ALTER TABLE supplier_invoice VALIDATE CONSTRAINT supplier_invoice_posted_ck;
ALTER TABLE supplier_invoice ADD CONSTRAINT supplier_invoice_waiting_ck CHECK (
  status NOT IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA')
  OR (current_round_id IS NOT NULL AND differences_fingerprint IS NOT NULL)) NOT VALID;
ALTER TABLE supplier_invoice VALIDATE CONSTRAINT supplier_invoice_waiting_ck;
ALTER TABLE supplier_invoice ADD CONSTRAINT supplier_invoice_discard_ck CHECK (
  CASE WHEN status = 'DESCARTADA'
       THEN discard_reason IS NOT NULL AND discarded_at IS NOT NULL AND discarded_by IS NOT NULL
       ELSE discard_reason IS NULL AND discarded_at IS NULL AND discarded_by IS NULL END) NOT VALID;
ALTER TABLE supplier_invoice VALIDATE CONSTRAINT supplier_invoice_discard_ck;

-- The round's foreign key; UC-PAY-002 reads an invoice's rounds by subject, not by this column.
CREATE INDEX supplier_invoice_round_idx ON supplier_invoice (tenant_id, current_round_id) WHERE current_round_id IS NOT NULL;
-- The waiting invoices of a month (WaitingSupplierInvoices.inMonth, SupplierInvoicePeriodHolds) and UC-PAY-001's chip "Por autorizar".
CREATE INDEX supplier_invoice_waiting_idx ON supplier_invoice (tenant_id, invoice_date, id)
  WHERE status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA');

-- BR-PAY-002 as revised: a waiting invoice keeps its DTE, a discarded one frees it.
DROP INDEX supplier_invoice_dte_uq;
CREATE UNIQUE INDEX supplier_invoice_dte_uq ON supplier_invoice (tenant_id, supplier_id, dte_series_key, dte_number_key)
  WHERE status NOT IN ('ANULADA', 'DESCARTADA');
DROP INDEX supplier_invoice_dte_authorization_uq;
CREATE UNIQUE INDEX supplier_invoice_dte_authorization_uq ON supplier_invoice (tenant_id, dte_authorization)
  WHERE status NOT IN ('ANULADA', 'DESCARTADA') AND dte_authorization IS NOT NULL;

-- ---- 2. the authorised excess of a line ------------------------------------------------------------------------------------------

ALTER TABLE supplier_invoice_line ADD COLUMN authorized_excess bigint NOT NULL DEFAULT 0
  CONSTRAINT supplier_invoice_line_excess_ck CHECK (authorized_excess BETWEEN 0 AND quantity);

-- Lines are written once with their invoice, for the owner too; the one exception is the authorisation's write of a line's excess,
-- once, from 0, while its invoice waits for it (the application holds the invoice locked).
CREATE OR REPLACE FUNCTION supplier_invoice_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'UPDATE' AND OLD.authorized_excess = 0 AND NEW.authorized_excess > 0
     AND (to_jsonb(NEW) - ARRAY['authorized_excess', 'amount', 'presentation_quantity'])
         IS NOT DISTINCT FROM (to_jsonb(OLD) - ARRAY['authorized_excess', 'amount', 'presentation_quantity'])
     AND EXISTS (SELECT 1 FROM public.supplier_invoice i
                  WHERE i.tenant_id = OLD.tenant_id AND i.id = OLD.invoice_id AND i.status = 'PENDIENTE_AUTORIZACION') THEN
    RETURN NEW;
  END IF;
  RAISE EXCEPTION 'supplier_invoice_line: a line is written once with its invoice, never changed or removed, but for its authorised excess (BR-PAY-022)'
    USING ERRCODE = 'check_violation';
END
$$;

-- ---- 3. the invoice's guard ------------------------------------------------------------------------------------------------------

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

  -- The columns each transition may change, beyond the status and the standard ones. The generated keys are not computed yet in a
  -- BEFORE trigger (NEW holds null); they follow the series and number, which no transition changes.
  IF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
    changes := ARRAY['void_reason', 'voided_at', 'voided_by'];
  ELSIF OLD.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') AND NEW.status = 'CONTABILIZADA' THEN
    changes := ARRAY['entry_id', 'stock_date', 'posted_at', 'posted_by'];
  ELSIF OLD.status = 'PENDIENTE_AUTORIZACION' AND NEW.status = 'DIFERENCIA_RECHAZADA' THEN
    changes := ARRAY[]::text[];
  ELSIF OLD.status = 'DIFERENCIA_RECHAZADA' AND NEW.status = 'PENDIENTE_AUTORIZACION' THEN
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
    RETURN NEW;
  END IF;

  -- The round's state and who closed it (its one APPROVE or REJECT step); no row leaves every field null, refused below.
  SELECT subject_type, subject_id, status INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'SUPPLIER_INVOICE' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'supplier_invoice %: the round is not this invoice''s', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT actor_id INTO closer FROM public.approval_step
   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind IN ('APPROVE', 'REJECT');

  IF OLD.status = 'PENDIENTE_AUTORIZACION' AND NEW.status = 'CONTABILIZADA' THEN
    -- BR-PAY-022: authorised by the poster, never by the recorder.
    IF r.status IS DISTINCT FROM 'APPROVED' OR closer IS DISTINCT FROM NEW.posted_by OR NEW.posted_by = OLD.created_by
       OR NEW.posted_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'supplier_invoice %: a waiting invoice posts with its round approved by the poster, never its recorder (BR-PAY-022)',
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
  ELSE -- DIFERENCIA_RECHAZADA to PENDIENTE_AUTORIZACION: a new round, just submitted by the person comparing (BR-PAY-023).
    IF NEW.current_round_id IS NOT DISTINCT FROM OLD.current_round_id OR r.status IS DISTINCT FROM 'OPEN'
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                         AND actor_id = NEW.updated_by)
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT') THEN
      RAISE EXCEPTION 'supplier_invoice %: waits again with a new open round of its own, just submitted by its updater (BR-PAY-023)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- ---- 4. and 5. the checks at commit ----------------------------------------------------------------------------------------------

-- V20261203100100's check of one inventory line's debit, unchanged but for an invoice with no entry yet (waiting or discarded),
-- which has nothing to check: supplier_invoice_posting_agrees runs it for each line when such an invoice posts.
CREATE OR REPLACE FUNCTION supplier_invoice_line_inventory_agrees(p_tenant uuid, p_invoice uuid, p_line smallint) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  x  record;
BEGIN
  SELECT * INTO x FROM public.supplier_invoice_line WHERE tenant_id = p_tenant AND invoice_id = p_invoice AND line_no = p_line;
  IF NOT FOUND OR x.kind <> 'INVENTARIO' THEN
    RETURN;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.supplier_invoice i WHERE i.tenant_id = p_tenant AND i.id = p_invoice AND i.entry_id IS NOT NULL) THEN
    RETURN;
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.supplier_invoice i
         JOIN public.journal_entry_line l ON l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id AND l.line_no = x.line_no
        WHERE i.tenant_id = p_tenant AND i.id = p_invoice
          AND l.debit = x.base AND l.credit = 0
          AND l.account_id = public.product_inventory_account(p_tenant, x.product_id)) THEN
    RAISE EXCEPTION 'supplier_invoice_line % of %: an inventory line debits its base on its product''s fixed inventory account (BR-PAY-012, BR-INV-015)',
      x.line_no, p_invoice USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- At the posting (BR-PAY-022, BR-PUR-009): each inventory line's debit; and without an APPROVED round no excess, no direct invoice
-- that waited, and for an order's invoice no difference with the order as it stands: the price per base unit equal (invoice price x
-- order factor = order price x invoice factor) and, on each order line it bills, what posted invoices bill plus what waiting ones hold
-- within the quantity and the authorised excess.
CREATE FUNCTION supplier_invoice_posting_agrees(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i      record;
  n      smallint;
BEGIN
  SELECT si.number, si.purchase_order_id, si.current_round_id, r.status AS round_status INTO i
    FROM public.supplier_invoice si
    LEFT JOIN public.approval_round r ON r.tenant_id = si.tenant_id AND r.id = si.current_round_id
   WHERE si.tenant_id = p_tenant AND si.id = p_invoice;
  FOR n IN SELECT line_no FROM public.supplier_invoice_line WHERE tenant_id = p_tenant AND invoice_id = p_invoice ORDER BY line_no LOOP
    PERFORM public.supplier_invoice_line_inventory_agrees(p_tenant, p_invoice, n);
  END LOOP;
  IF i.round_status IS NOT DISTINCT FROM 'APPROVED' THEN
    RETURN;
  END IF;
  IF EXISTS (SELECT 1 FROM public.supplier_invoice_line
              WHERE tenant_id = p_tenant AND invoice_id = p_invoice AND authorized_excess > 0) THEN
    RAISE EXCEPTION 'supplier_invoice %: an excess is written only by an authorisation (BR-PAY-022)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF i.purchase_order_id IS NULL THEN
    IF i.current_round_id IS NOT NULL THEN
      RAISE EXCEPTION 'supplier_invoice %: a direct invoice that waited posts only by its authorisation (BR-PAY-021)', i.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF EXISTS (SELECT 1 FROM public.supplier_invoice_line l
               JOIN public.purchase_order_line o
                 ON o.tenant_id = l.tenant_id AND o.order_id = l.purchase_order_id AND o.line_no = l.order_line_no
              WHERE l.tenant_id = p_tenant AND l.invoice_id = p_invoice
                AND l.unit_price::numeric * o.factor <> o.unit_price::numeric * l.factor) THEN
    RAISE EXCEPTION 'supplier_invoice %: its price per unit differs from its order''s and nobody authorised it (BR-PUR-009)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.purchase_order_line o
               JOIN (SELECT l.order_line_no,
                            sum(l.quantity) FILTER (WHERE s.status = 'CONTABILIZADA') AS posted,
                            sum(l.authorized_excess) FILTER (WHERE s.status = 'CONTABILIZADA') AS excess,
                            sum(l.quantity) FILTER (WHERE s.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA')) AS held
                       FROM public.supplier_invoice_line l
                       JOIN public.supplier_invoice s ON s.tenant_id = l.tenant_id AND s.id = l.invoice_id
                      WHERE l.tenant_id = p_tenant AND l.purchase_order_id = i.purchase_order_id
                      GROUP BY l.order_line_no) b ON b.order_line_no = o.line_no
              WHERE o.tenant_id = p_tenant AND o.order_id = i.purchase_order_id
                AND o.line_no IN (SELECT order_line_no FROM public.supplier_invoice_line WHERE tenant_id = p_tenant AND invoice_id = p_invoice)
                AND coalesce(b.posted, 0) + coalesce(b.held, 0) > o.quantity + coalesce(b.excess, 0)) THEN
    RAISE EXCEPTION 'supplier_invoice %: it bills above its order line''s pending and nobody authorised it (BR-PUR-009)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- V20261123160200's definition: the entry and stock agreements for a posted invoice only, and the posting's proof on the transition
-- to CONTABILIZADA (the insert of a posted invoice, or a waiting one posting). Each event is checked at commit against the rows as
-- they stand then.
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
  IF NEW.status = 'CONTABILIZADA' AND (TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM 'CONTABILIZADA') THEN
    PERFORM public.supplier_invoice_posting_agrees(NEW.tenant_id, NEW.id);
  END IF;
  RETURN NULL;
END
$$;

-- ---- 6. what an order's invoices bill --------------------------------------------------------------------------------------------

-- BR-PUR-004 as revised: an order's status agrees with what its posted invoices bill (nothing: APROBADA; every line's quantity
-- reached: FACTURADA; else FACTURADA_PARCIAL); no order line is billed above its quantity plus its posted lines' authorised excess;
-- an order in any other status is billed nothing and holds no waiting invoice.
CREATE OR REPLACE FUNCTION purchase_order_billing_agrees(p_tenant uuid, p_order uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  o_status  text;
  o_number  text;
  over      boolean;
  billed    numeric;
  full_     boolean;
  wanted    text;
BEGIN
  -- The order's row, locked as every writer of its invoices locks it first (the application already holds it), so two writers
  -- that skip the application cannot both pass this check without seeing each other's lines (db-reviewer 2026-11-23, W1).
  SELECT status, number INTO o_status, o_number FROM public.purchase_order WHERE tenant_id = p_tenant AND id = p_order
     FOR NO KEY UPDATE;
  SELECT bool_or(coalesce(b.q, 0) > ol.quantity + coalesce(b.x, 0)), coalesce(sum(b.q), 0), bool_and(coalesce(b.q, 0) >= ol.quantity)
    INTO over, billed, full_
    FROM public.purchase_order_line ol
    LEFT JOIN (SELECT l.order_line_no, sum(l.quantity) AS q, sum(l.authorized_excess) AS x
                 FROM public.supplier_invoice_line l
                 JOIN public.supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id AND i.status = 'CONTABILIZADA'
                WHERE l.tenant_id = p_tenant AND l.purchase_order_id = p_order
                GROUP BY l.order_line_no) b ON b.order_line_no = ol.line_no
   WHERE ol.tenant_id = p_tenant AND ol.order_id = p_order;
  IF over THEN
    RAISE EXCEPTION 'purchase_order %: a line is billed above its quantity and its authorised excess (BR-PUR-004)', o_number
      USING ERRCODE = 'check_violation';
  END IF;
  wanted := CASE WHEN billed = 0 THEN 'APROBADA' WHEN full_ THEN 'FACTURADA' ELSE 'FACTURADA_PARCIAL' END;
  IF o_status IN ('APROBADA', 'FACTURADA_PARCIAL', 'FACTURADA') THEN
    IF o_status <> wanted THEN
      RAISE EXCEPTION 'purchase_order %: % while its posted invoices make it % (BR-PUR-004)', o_number, o_status, wanted
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF billed > 0 OR EXISTS (SELECT 1 FROM public.supplier_invoice i
                               WHERE i.tenant_id = p_tenant AND i.purchase_order_id = p_order
                                 AND i.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA')) THEN
    RAISE EXCEPTION 'purchase_order %: a % order is not invoiced (BR-PUR-005)', o_number, o_status USING ERRCODE = 'check_violation';
  END IF;
END
$$;


-- ---- 7. the order's cancel -------------------------------------------------------------------------------------------------------

-- V20261207210000's definition, the cancel of an approved order refused also while a waiting invoice names it (BR-PUR-002 as revised).
CREATE OR REPLACE FUNCTION purchase_order_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r          record;
  submitted  boolean;
  validated  boolean;
  other      boolean;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'BORRADOR' OR NEW.current_round_id IS NOT NULL THEN
      RAISE EXCEPTION 'purchase_order %: a new order is a draft with no round', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.number <> OLD.number OR NEW.created_at <> OLD.created_at
     OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'purchase_order %: id, tenant, number and creation never change', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'purchase_order %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- A draft is changed, submitted and cancelled by its creator only.
  IF OLD.status = 'BORRADOR' AND NEW.updated_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'purchase_order %: a draft is changed by its creator only (BR-PUR-002)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Once submitted, the content never changes: only the status, the round (at the submission), the cancellation and the
  -- standard columns. approval_level follows total, which is frozen.
  IF OLD.status <> 'BORRADOR'
     AND (to_jsonb(NEW) - ARRAY['status', 'current_round_id', 'cancel_reason', 'cancelled_at', 'cancelled_by', 'approval_level',
                                'updated_at', 'updated_by', 'version'])
         IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'current_round_id', 'cancel_reason', 'cancelled_at', 'cancelled_by',
                                                 'approval_level', 'updated_at', 'updated_by', 'version']) THEN
    RAISE EXCEPTION 'purchase_order %: a submitted order''s content never changes (BR-PUR-002)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.current_round_id IS DISTINCT FROM OLD.current_round_id
     AND NOT (OLD.status = 'BORRADOR' AND NEW.status = 'PENDIENTE_REVISION') THEN
    RAISE EXCEPTION 'purchase_order %: the round is named once, at the submission', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF (OLD.cancel_reason, OLD.cancelled_at, OLD.cancelled_by) IS DISTINCT FROM (NEW.cancel_reason, NEW.cancelled_at, NEW.cancelled_by)
     AND NOT (OLD.status IN ('BORRADOR', 'APROBADA') AND NEW.status = 'CANCELADA') THEN
    RAISE EXCEPTION 'purchase_order %: the cancellation is set only by cancelling', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.status IS NOT DISTINCT FROM OLD.status THEN
    RETURN NEW;
  END IF;

  -- No row (no round) leaves every field of r null, which the checks below refuse where a round is needed.
  SELECT subject_type, subject_id, status, step_count INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF NEW.current_round_id IS NOT NULL
     AND (r.subject_type IS DISTINCT FROM 'PURCHASE_ORDER' OR r.subject_id IS DISTINCT FROM NEW.id) THEN
    RAISE EXCEPTION 'purchase_order %: the round is not this order''s', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'PENDIENTE_REVISION' THEN
    -- The submission is the creator's (BR-PUR-002), so segregation bars the creator from every later step.
    SELECT EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                      AND actor_id = OLD.created_by),
           EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT')
      INTO submitted, other;
    IF r.status IS DISTINCT FROM 'OPEN' OR NOT submitted OR other THEN
      RAISE EXCEPTION 'purchase_order %: submitted with an open round of its own, just submitted', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- The submitting statement may still change the total (the freeze starts after it), so the round's count is compared with
    -- the total the order is frozen at (BR-PUR-001; db-reviewer 2026-11-23, B1). R3: one step up to 2 500 000 cents.
    IF r.step_count IS DISTINCT FROM (CASE WHEN NEW.total <= 2500000 THEN 1 ELSE 2 END) THEN
      RAISE EXCEPTION 'purchase_order %: the round has % steps, not those of a total of % (BR-PUR-001)', OLD.number, r.step_count,
        NEW.total USING ERRCODE = 'check_violation';
    END IF;
    -- L2 (BR-PUR-003): above Q5,000.00 an order is submitted with its quote reference.
    IF NEW.total > 500000 AND NEW.quote_reference IS NULL THEN
      RAISE EXCEPTION 'purchase_order %: a total of % is submitted with a quote reference (BR-PUR-003)', OLD.number, NEW.total
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE_REVISION' AND NEW.status = 'PENDIENTE_AUTORIZACION' THEN
    SELECT EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'VALIDATE') INTO validated;
    IF r.status IS DISTINCT FROM 'OPEN' OR r.step_count IS DISTINCT FROM 2 OR NOT validated THEN
      RAISE EXCEPTION 'purchase_order %: awaiting authorisation only after the review of a two-step round', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION') AND NEW.status = 'APROBADA' THEN
    IF r.status IS DISTINCT FROM 'APPROVED' OR (OLD.status = 'PENDIENTE_REVISION' AND r.step_count IS DISTINCT FROM 1) THEN
      RAISE EXCEPTION 'purchase_order %: APROBADA only with its round approved', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION') AND NEW.status = 'RECHAZADA' THEN
    IF r.status IS DISTINCT FROM 'REJECTED' THEN
      RAISE EXCEPTION 'purchase_order %: RECHAZADA only with its round rejected', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- L1 (BR-PUR-002): at authorisation, the round's validator does not reject.
    IF OLD.status = 'PENDIENTE_AUTORIZACION' AND EXISTS (
         SELECT 1 FROM public.approval_step j
           JOIN public.approval_step v ON v.tenant_id = j.tenant_id AND v.round_id = j.round_id AND v.kind = 'VALIDATE'
          WHERE j.tenant_id = NEW.tenant_id AND j.round_id = NEW.current_round_id AND j.kind = 'REJECT'
            AND j.actor_id = v.actor_id) THEN
      RAISE EXCEPTION 'purchase_order %: the round''s validator does not reject it at authorisation (BR-PUR-002)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('APROBADA', 'FACTURADA_PARCIAL', 'FACTURADA') AND NEW.status IN ('APROBADA', 'FACTURADA_PARCIAL', 'FACTURADA') THEN
    NULL; -- the invoices bill it (BR-PUR-004): purchase_order_billing_tg checks the status against them at commit.
  ELSIF OLD.status IN ('BORRADOR', 'APROBADA') AND NEW.status = 'CANCELADA' THEN
    -- The cancellation's columns: purchase_order_cancelled_ck. An approved order only with nothing invoiced and no invoice waiting
    -- (BR-PUR-002 as revised 2026-12-07).
    IF OLD.status = 'APROBADA' AND EXISTS (
         SELECT 1 FROM public.supplier_invoice i
          WHERE i.tenant_id = NEW.tenant_id AND i.purchase_order_id = NEW.id
            AND i.status IN ('CONTABILIZADA', 'PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA')) THEN
      RAISE EXCEPTION 'purchase_order %: an order with a live or waiting invoice is not cancelled (BR-PUR-002)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'purchase_order %: % to % is not a transition of BR-PUR-002', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- 8. the supplier's balance (C-004) -------------------------------------------------------------------------------------------

-- V20261123160200's definition, the invoices' branch on the posting instead of the insert (BR-PAY-021). SECURITY DEFINER and the
-- search path are restated, since CREATE OR REPLACE replaces the whole definition; the owner and the revoked PUBLIC grant are kept.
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
  -- An invoice owes its total from its posting: its insert as CONTABILIZADA, or a waiting invoice becoming CONTABILIZADA.
  IF (TG_OP = 'INSERT' AND NEW.status = 'CONTABILIZADA')
     OR (TG_OP = 'UPDATE' AND OLD.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') AND NEW.status = 'CONTABILIZADA') THEN
    INSERT INTO public.supplier_balance (tenant_id, supplier_id, balance) VALUES (NEW.tenant_id, NEW.supplier_id, NEW.total)
    ON CONFLICT (tenant_id, supplier_id) DO UPDATE SET balance = public.supplier_balance.balance + EXCLUDED.balance;
  ELSIF TG_OP = 'UPDATE' AND OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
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

-- ---- grants ----------------------------------------------------------------------------------------------------------------------

-- UC-PAY-003 inserts a posted or a waiting invoice; UC-PAY-012 posts a waiting one and writes its lines' excess; UC-PAY-013 rejects
-- it; UC-PAY-015 discards it (and stage 4's comparison opens a new round).
GRANT INSERT (status, current_round_id, differences_fingerprint, posted_at, posted_by) ON supplier_invoice TO bba_app;
GRANT UPDATE (entry_id, stock_date, posted_at, posted_by, current_round_id, differences_fingerprint, discard_reason, discarded_at,
  discarded_by) ON supplier_invoice TO bba_app;
GRANT UPDATE (authorized_excess) ON supplier_invoice_line TO bba_app;
GRANT EXECUTE ON FUNCTION supplier_invoice_posting_agrees(uuid, uuid) TO bba_app;
