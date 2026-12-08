-- A discarded invoice's round, and the authorised excess, slice 12c stage 4 (db-reviewer W5 and W4 of stage 3). Owning module:
-- purchasing. Implements: BR-PAY-023 (a discard ends the invoice's round), BR-PAY-022 (an excess is written only by the
-- authorisation that posts the invoice); UC-PAY-012, UC-PAY-015.
--
-- 1. supplier_invoice_guard replaced (live text: V20261207234400), one change: a PENDIENTE_AUTORIZACION invoice is DESCARTADA only
--    with its current round WITHDRAWN by the discarder (ADR-0017, amendment 5 as extended: the WITHDRAW step of
--    V20261207235000), so no discarded invoice leaves an OPEN round behind (W5). A DIFERENCIA_RECHAZADA invoice's round is already
--    closed (REJECTED) and stays so.
-- 2. supplier_invoice_line_excess_check (new, a deferred constraint trigger on supplier_invoice_line, AFTER UPDATE OF
--    authorized_excess): at commit, a line whose excess was written belongs to an invoice CONTABILIZADA with its current round
--    APPROVED, so the excess is the authorisation's that posted it in that transaction (W4). Without it an excess written while
--    the invoice waits would survive a rejection or a discard, and make a comparison that posts it fail at commit
--    (supplier_invoice_posting_agrees). supplier_invoice_line_guard already lets the column move once, from 0, while the invoice
--    waits; an invoice never leaves CONTABILIZADA but for ANULADA, so the check holds whenever it ran.
-- 3. approval_round_withdrawn_check (new, a deferred constraint trigger on approval_round, AFTER UPDATE OF status,
--    WHEN (NEW.status = 'WITHDRAWN'); db-reviewer W1 of this stage): the converse of 1. At commit a withdrawn SUPPLIER_INVOICE round
--    is the current round of its invoice, DESCARTADA by the actor of the round's WITHDRAW step, so no direct step leaves a waiting
--    invoice with no open round. The other withdrawable subject, PURCHASE_ORDER_REVISION, has no table before
--    V20261207235100, which replaces this function to check it the same way; until then its round cannot even open
--    (approval_subject_steps gives it no count).
--
-- No row changes; no grant changes. One trigger on a lower module's table: approval_round_withdrawn_tg (3), purchasing's second on
-- approval_round after approval_round_purchase_order_tg (db/CLAUDE.md, "BBA addition"). No new definer function.

-- ---- 1. the invoice's guard ----------------------------------------------------------------------------------------------------

-- V20261207234400's definition; the discard of a waiting invoice needs its round withdrawn by the discarder.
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

-- ---- 2. the authorised excess --------------------------------------------------------------------------------------------------

CREATE FUNCTION supplier_invoice_line_excess_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.authorized_excess IS NOT DISTINCT FROM OLD.authorized_excess THEN
    RETURN NULL;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.supplier_invoice i
                   JOIN public.approval_round r ON r.tenant_id = i.tenant_id AND r.id = i.current_round_id
                  WHERE i.tenant_id = NEW.tenant_id AND i.id = NEW.invoice_id
                    AND i.status = 'CONTABILIZADA' AND r.status = 'APPROVED') THEN
    RAISE EXCEPTION 'supplier_invoice_line % of %: an excess is written only by the authorisation that posts its invoice (BR-PAY-022)',
      NEW.line_no, NEW.invoice_id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER supplier_invoice_line_excess_tg
  AFTER UPDATE OF authorized_excess ON supplier_invoice_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION supplier_invoice_line_excess_check();

-- ---- 3. a withdrawn round's subject --------------------------------------------------------------------------------------------

CREATE FUNCTION approval_round_withdrawn_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  withdrawer uuid;
BEGIN
  SELECT actor_id INTO withdrawer FROM public.approval_step
   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.id AND kind = 'WITHDRAW';
  IF NEW.subject_type = 'SUPPLIER_INVOICE' AND NOT EXISTS (
       SELECT 1 FROM public.supplier_invoice
        WHERE tenant_id = NEW.tenant_id AND id = NEW.subject_id AND current_round_id = NEW.id AND status = 'DESCARTADA'
          AND discarded_by = withdrawer) THEN
    RAISE EXCEPTION 'approval_round %: a supplier invoice''s round is withdrawn only by its discard (BR-PAY-023)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER approval_round_withdrawn_tg
  AFTER UPDATE OF status ON approval_round DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.status = 'WITHDRAWN') EXECUTE FUNCTION approval_round_withdrawn_check();
