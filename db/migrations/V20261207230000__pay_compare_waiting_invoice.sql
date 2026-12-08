-- Comparing a waiting invoice again, slice 12c (user decision 2026-12-07 (b)). Owning module: purchasing. Implements: BR-PAY-023 as
-- widened (a PENDIENTE_AUTORIZACION invoice whose differences changed since its round opened, an approved revision of its order
-- among the causes, is compared again with the order as it stands, as a DIFERENCIA_RECHAZADA one is: it posts with no difference,
-- or waits in a new round); UC-PAY-014.
--
-- The comparison ends the invoice's open round with the engine's WITHDRAW step (ADR-0017, amendment 5 as extended 2026-12-07:
-- the step of V20261207220000), by the person comparing, before it posts the invoice or submits its new round (one open round per
-- subject, approval_round_one_open_uq).
--
-- 1. supplier_invoice_guard replaced (live text: V20261207220010), two transitions widened:
--    - PENDIENTE_AUTORIZACION -> CONTABILIZADA: besides an authorisation (the round APPROVED by the poster, never the recorder),
--      a comparison: the round WITHDRAWN by the poster's WITHDRAW step. supplier_invoice_check then runs
--      supplier_invoice_posting_agrees at commit, which for any round not APPROVED proves the invoice has no difference with its
--      order as it stands (equal prices per base unit, no line above its pending) and no excess, and refuses a direct invoice that
--      waited; so a withdrawal never posts a difference nobody authorised.
--    - PENDIENTE_AUTORIZACION -> PENDIENTE_AUTORIZACION (new): a new round of its own, OPEN and just submitted by the updater, with
--      the old round WITHDRAWN by the updater's WITHDRAW step, and another differences_fingerprint (the comparison found other
--      differences; db-reviewer W4); only current_round_id and differences_fingerprint change.
--    DIFERENCIA_RECHAZADA -> PENDIENTE_AUTORIZACION keeps its check (its old round is already REJECTED).
-- 2. approval_round_withdrawn_check replaced (live text: V20261207220100): a withdrawn SUPPLIER_INVOICE round, at commit, belongs
--    to its invoice DESCARTADA by the withdrawer (as before), or CONTABILIZADA on that round by the withdrawer (posted_by), or
--    PENDIENTE_AUTORIZACION on a newer round, OPEN, submitted by the withdrawer, who updated it. The PURCHASE_ORDER_REVISION
--    branches are unchanged; the trigger and its WHEN are unchanged.
--
-- Both functions replaced with CREATE OR REPLACE: their triggers and grants are kept (db/CLAUDE.md, "Migrations"). No row changes;
-- no grant changes; no new trigger, index or definer function.

-- ---- 1. the invoice's guard ----------------------------------------------------------------------------------------------------

-- V20261207220010's definition; a waiting invoice compared again (BR-PAY-023 as widened, user decision 2026-12-07).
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

-- ---- 2. a withdrawn round's subject --------------------------------------------------------------------------------------------

-- V20261207220100's definition; the SUPPLIER_INVOICE branch admits the two ends of a comparison besides the discard.
CREATE OR REPLACE FUNCTION approval_round_withdrawn_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  withdrawer uuid;
BEGIN
  SELECT actor_id INTO withdrawer FROM public.approval_step
   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.id AND kind = 'WITHDRAW';
  IF NEW.subject_type = 'PURCHASE_ORDER_REVISION' AND NEW.status IN ('APPROVED', 'REJECTED') AND NOT EXISTS (
       SELECT 1 FROM public.purchase_order_revision
        WHERE tenant_id = NEW.tenant_id AND id = NEW.subject_id AND current_round_id = NEW.id
          AND status = CASE NEW.status WHEN 'APPROVED' THEN 'APROBADA' ELSE 'RECHAZADA' END) THEN
    RAISE EXCEPTION 'approval_round %: a purchase order revision''s round is % only with it (BR-PUR-010)', NEW.id, lower(NEW.status)
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status <> 'WITHDRAWN' THEN
    RETURN NULL;
  END IF;
  -- BR-PAY-023: discarded by the withdrawer; posted by the withdrawer's comparison on that round; or waiting again on a newer open
  -- round the withdrawer submitted.
  IF NEW.subject_type = 'SUPPLIER_INVOICE' AND NOT EXISTS (
       SELECT 1 FROM public.supplier_invoice si
        WHERE si.tenant_id = NEW.tenant_id AND si.id = NEW.subject_id
          AND ((si.current_round_id = NEW.id AND si.status = 'DESCARTADA' AND si.discarded_by = withdrawer)
            OR (si.current_round_id = NEW.id AND si.status = 'CONTABILIZADA' AND si.posted_by = withdrawer)
            OR (si.current_round_id <> NEW.id AND si.status = 'PENDIENTE_AUTORIZACION' AND si.updated_by = withdrawer
                AND EXISTS (SELECT 1 FROM public.approval_round nr
                              JOIN public.approval_step ns ON ns.tenant_id = nr.tenant_id AND ns.round_id = nr.id AND ns.kind = 'SUBMIT'
                             WHERE nr.tenant_id = si.tenant_id AND nr.id = si.current_round_id AND nr.status = 'OPEN'
                               AND nr.subject_type = 'SUPPLIER_INVOICE' AND nr.subject_id = si.id AND ns.actor_id = withdrawer)))) THEN
    RAISE EXCEPTION 'approval_round %: a supplier invoice''s round is withdrawn only by its discard or its comparison (BR-PAY-023)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.subject_type = 'PURCHASE_ORDER_REVISION' AND NOT EXISTS (
       SELECT 1 FROM public.purchase_order_revision
        WHERE tenant_id = NEW.tenant_id AND id = NEW.subject_id AND current_round_id = NEW.id AND status = 'RETIRADA'
          AND created_by = withdrawer) THEN
    RAISE EXCEPTION 'approval_round %: a purchase order revision''s round is withdrawn only by its proposer, with it (BR-PUR-010)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;
