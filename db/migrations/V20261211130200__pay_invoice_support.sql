-- A non-FEL purchase document and its support (slice 14b stage 2, "14b-3"; the 14-rest list's decisions 2 and 15, taken under the
-- user's standing decision of 2026-12-11). Owning module: purchasing. Implements: UC-PAY-003 as revised (dteType NOFEL with its
-- supportFileId), UC-PAY-035 and UC-PAY-036 (the support uploaded and confirmed before the record), UC-PAY-037 (the support
-- reviewed by another person than the recorder), UC-PAY-001/002 as revised (the support read); BR-PAY-041, BR-PAY-009 as revised,
-- BR-APR-002; ADR-0019 amendment (the purpose `invoice-support`).
--
-- 1. supplier_invoice_dte_type_ck (V20261128140000) restated whole with NOFEL: a document a supplier gives that is not a FEL DTE
--    (a receipt, a non-FEL invoice). supplier_invoice_nofel_ck: a NOFEL invoice claims no IVA credit and carries no authorisation;
--    the vat check (V20261123140200, vat_credit OR vat_total = 0) then keeps its IVA at 0, so its whole amount is the lines' base.
-- 2. supplier_invoice gains support_file_id (the platform's stored_file of purpose `invoice-support`, named by the composite foreign
--    key as a product's photo and a supplier's document are), support_reviewed_at and support_reviewed_by.
--    supplier_invoice_support_ck: a NOFEL invoice has its support and no other type has one (BR-PAY-041);
--    supplier_invoice_support_review_ck: the review's two columns together, and only on an invoice with a support.
--    supplier_invoice_support_file_uq: a support is cited by one invoice, whatever that invoice's status, so a voided or discarded
--    invoice keeps it as evidence and no other invoice reuses it. It serves the clean-up's "not cited" read and the foreign key.
-- 3. supplier_invoice_support_check (deferred, AFTER INSERT only, so no invoice recorded before is re-checked): the file the invoice
--    names is ATTACHED, of the purpose `invoice-support` and the part `file`, owned by the invoice's supplier and asked by the
--    invoice's recorder (UC-PAY-003: "a confirmed support of that supplier, uploaded by the recorder"), whoever writes the invoice.
--    The shape of supplier_document_file_check (V20261209000500). A support is never released while an invoice cites it: the
--    clean-up (InvoiceSupportCleanup) releases only an uncited one, under its supplier's lock FOR NO KEY UPDATE, the lock UC-PAY-003
--    takes before it reads the support; as for a supplier's document, no trigger sits on stored_file.
-- 4. supplier_invoice_guard replaced (live text: V20261207235500, every clause kept). A new same-status change, the support's review
--    (UC-PAY-037), checked first: only support_reviewed_at and support_reviewed_by (and the standard columns) change, once (both
--    null before), the reviewer the updater and never the recorder (BR-APR-002, BR-PAY-041), on an invoice with a support that is
--    not ANULADA or DESCARTADA. Every other change keeps the old branches, and support_file_id is frozen by the every-other-column
--    clause as before; support_reviewed_* are frozen there too, so no transition writes them.
--    The insert branch gains one clause first (db-reviewer 2026-12-11): an invoice is inserted with its support not reviewed, whoever
--    inserts it; otherwise the INSERT branch is V20261207235500's.
--
-- The grants add the column the application inserts and the two it updates. No row changes (every invoice before has no support and
-- a type among FACT, FCAM and FPEQ); no trigger on another module's table; no new definer function.

-- ---- 1. the type ---------------------------------------------------------------------------------------------------------------

ALTER TABLE supplier_invoice DROP CONSTRAINT supplier_invoice_dte_type_ck;
ALTER TABLE supplier_invoice ADD CONSTRAINT supplier_invoice_dte_type_ck CHECK (dte_type IN ('FACT', 'FCAM', 'FPEQ', 'NOFEL')) NOT VALID;
ALTER TABLE supplier_invoice VALIDATE CONSTRAINT supplier_invoice_dte_type_ck;

ALTER TABLE supplier_invoice ADD CONSTRAINT supplier_invoice_nofel_ck
  CHECK (dte_type <> 'NOFEL' OR (NOT vat_credit AND dte_authorization IS NULL)) NOT VALID;
ALTER TABLE supplier_invoice VALIDATE CONSTRAINT supplier_invoice_nofel_ck;

-- ---- 2. the support ------------------------------------------------------------------------------------------------------------

ALTER TABLE supplier_invoice
  ADD COLUMN support_file_id uuid,
  ADD COLUMN support_reviewed_at timestamptz,
  ADD COLUMN support_reviewed_by uuid,
  ADD CONSTRAINT supplier_invoice_support_file_fk FOREIGN KEY (tenant_id, support_file_id) REFERENCES stored_file (tenant_id, id),
  ADD CONSTRAINT supplier_invoice_support_ck CHECK ((dte_type = 'NOFEL') = (support_file_id IS NOT NULL)),
  ADD CONSTRAINT supplier_invoice_support_review_ck CHECK (
    (support_reviewed_at IS NULL) = (support_reviewed_by IS NULL) AND (support_reviewed_at IS NULL OR support_file_id IS NOT NULL));

-- The foreign key's index, the one-invoice-per-support rule and the clean-up's "is it cited" probe.
CREATE UNIQUE INDEX supplier_invoice_support_file_uq ON supplier_invoice (tenant_id, support_file_id)
  WHERE support_file_id IS NOT NULL;
-- UC-PAY-001's filter "Soporte por revisar" (supportPending): the live invoices whose support waits for its review.
CREATE INDEX supplier_invoice_support_pending_idx ON supplier_invoice (tenant_id, invoice_date DESC, number DESC)
  WHERE support_file_id IS NOT NULL AND support_reviewed_at IS NULL AND status NOT IN ('ANULADA', 'DESCARTADA');

GRANT INSERT (support_file_id) ON supplier_invoice TO bba_app;
GRANT UPDATE (support_reviewed_at, support_reviewed_by) ON supplier_invoice TO bba_app;

-- ---- 3. the support's file -----------------------------------------------------------------------------------------------------

CREATE FUNCTION supplier_invoice_support_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f public.stored_file%ROWTYPE;
BEGIN
  IF NEW.support_file_id IS NULL THEN
    RETURN NULL;
  END IF;
  SELECT * INTO f FROM public.stored_file s WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.support_file_id;
  IF f.status IS DISTINCT FROM 'ATTACHED' OR f.purpose <> 'invoice-support' OR f.part <> 'file'
     OR f.owner_id <> NEW.supplier_id OR f.created_by <> NEW.created_by THEN
    RAISE EXCEPTION 'supplier_invoice %: names a support that is not its supplier''s attached support, uploaded by its recorder (BR-PAY-041)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER supplier_invoice_support_check_tg AFTER INSERT ON supplier_invoice
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION supplier_invoice_support_check();

-- ---- 4. the invoice's guard ----------------------------------------------------------------------------------------------------

-- V20261207235500's definition, every clause kept; the support's review added before the transitions (BR-PAY-041).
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
