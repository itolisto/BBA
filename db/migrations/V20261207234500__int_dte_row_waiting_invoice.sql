-- A received DTE's row and its invoice once an invoice may wait (slice 12c stage 3; c-63 a). Owning module: integrations.
-- Implements: BR-INT-005 as revised (a row's invoice may wait for its authorisation; a discarded invoice frees the row, as a void
-- does), BR-PAY-002 as revised; UC-INT-004 (a row billing an order with a difference is REGISTRADA, linked to its waiting invoice),
-- UC-INT-005 (decision 1: a bulk row of a supplier with open orders is recorded as a waiting invoice), UC-INT-006 A1.
--
-- 1. dte_import_row_invoice_check (V20261130100000's text): a recorded row names a live invoice, which is now a posted or a waiting
--    one (PENDIENTE_AUTORIZACION, DIFERENCIA_RECHAZADA); the rest unchanged.
-- 2. dte_import_row_guard (V20261127180100's text): a recorded row is recorded again in place of, or discarded after, an invoice
--    voided or now also discarded (UC-PAY-015); the rest unchanged.
--
-- Both replaced with CREATE OR REPLACE, which keeps their triggers and grants (db/CLAUDE.md, "Migrations"). Applied after
-- V20261207234400, which admits the invoice's new statuses. No table, index or grant changes; the plans are unchanged (the same
-- primary-key reads). Merge note: track T7 (integrations) owns these functions; whichever merges second regenerates them from the
-- live text.

CREATE OR REPLACE FUNCTION dte_import_row_invoice_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
  i record;
BEGIN
  SELECT rr.invoice_id, rr.issuer_nit, rr.series_key, rr.number_key, rr.dte_authorization, rr.issue_date, rr.total, rr.dte_type INTO r
    FROM public.dte_import_row rr WHERE rr.tenant_id = NEW.tenant_id AND rr.id = NEW.id;
  IF r.invoice_id IS NULL THEN
    RETURN NULL; -- the table's check refuses a REGISTRADA row without one
  END IF;
  SELECT si.status, s.nit, si.dte_series_key, si.dte_number_key, si.dte_authorization, si.invoice_date, si.total, si.supplier_nit,
         si.dte_type INTO i
    FROM public.supplier_invoice si JOIN public.supplier s ON s.tenant_id = si.tenant_id AND s.id = si.supplier_id
   WHERE si.tenant_id = NEW.tenant_id AND si.id = r.invoice_id;
  IF i.status IS NULL OR i.status NOT IN ('CONTABILIZADA', 'PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') OR i.nit IS DISTINCT FROM r.issuer_nit OR i.dte_series_key IS DISTINCT FROM r.series_key
     OR i.dte_number_key IS DISTINCT FROM r.number_key
     OR (r.dte_authorization IS NOT NULL AND i.dte_authorization IS DISTINCT FROM r.dte_authorization)
     OR i.invoice_date IS DISTINCT FROM r.issue_date OR i.total IS DISTINCT FROM r.total
     OR i.supplier_nit IS DISTINCT FROM r.issuer_nit OR i.dte_type IS DISTINCT FROM r.dte_type THEN
    RAISE EXCEPTION 'dte_import_row %: a row names a live invoice of its own DTE: the supplier of its NIT, the NIT the invoice copied, its type, series, number, authorisation, date and total (BR-INT-005)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE OR REPLACE FUNCTION dte_import_row_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  b record;
  old_invoice text;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE' OR NEW.invoice_id IS NOT NULL OR NEW.recorded_at IS NOT NULL OR NEW.recorded_by IS NOT NULL
       OR NEW.discard_reason IS NOT NULL OR NEW.discarded_at IS NOT NULL OR NEW.discarded_by IS NOT NULL
       OR NEW.sat_status_changed_at IS NOT NULL OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'dte_import_row: a row is inserted PENDIENTE at version 1, with no invoice, discard or annulment (BR-INT-007)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- Only into a batch inserted by this very transaction, the batch itself not in a savepoint (its xmin is then the top-level
    -- xid; a later update of the batch raises its version, so 1 means never updated): a batch's rows are its import's.
    SELECT bb.version, bb.xmin = pg_current_xact_id()::xid AS made_now INTO b
      FROM public.dte_import_batch bb WHERE bb.tenant_id = NEW.tenant_id AND bb.id = NEW.batch_id;
    IF b.version IS DISTINCT FROM 1 OR NOT b.made_now THEN
      RAISE EXCEPTION 'dte_import_row: a row enters only the batch its own import inserts (BR-INT-007)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- The generated keys are not computed yet in a BEFORE trigger (NEW holds null); they follow the series and number, compared here.
  IF (to_jsonb(NEW) - ARRAY['status', 'invoice_id', 'recorded_at', 'recorded_by', 'discard_reason', 'discarded_at', 'discarded_by',
                            'sat_status', 'sat_status_changed_at', 'updated_at', 'updated_by', 'version', 'series_key', 'number_key'])
     IS DISTINCT FROM
     (to_jsonb(OLD) - ARRAY['status', 'invoice_id', 'recorded_at', 'recorded_by', 'discard_reason', 'discarded_at', 'discarded_by',
                            'sat_status', 'sat_status_changed_at', 'updated_at', 'updated_by', 'version', 'series_key', 'number_key']) THEN
    RAISE EXCEPTION 'dte_import_row %: the DTE as the file gave it is never edited (BR-INT-007)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'dte_import_row %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;

  -- SAT's state moves one way, VIGENTE to ANULADO, with the time a later import found it, in any status (BR-INT-007).
  IF NEW.sat_status IS DISTINCT FROM OLD.sat_status THEN
    IF OLD.sat_status <> 'VIGENTE' OR NEW.sat_status <> 'ANULADO' OR NEW.sat_status_changed_at IS NULL THEN
      RAISE EXCEPTION 'dte_import_row %: SAT''s state goes only from VIGENTE to ANULADO, with its time (BR-INT-007)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.sat_status_changed_at IS DISTINCT FROM OLD.sat_status_changed_at THEN
    RAISE EXCEPTION 'dte_import_row %: the time of SAT''s annulment changes only with it (BR-INT-007)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.invoice_id IS NOT NULL THEN
    SELECT i.status INTO old_invoice FROM public.supplier_invoice i WHERE i.tenant_id = OLD.tenant_id AND i.id = OLD.invoice_id;
  END IF;

  IF NEW.status = OLD.status THEN
    IF OLD.status = 'REGISTRADA' AND NEW.invoice_id IS DISTINCT FROM OLD.invoice_id THEN
      -- A2 of UC-INT-004: recorded again in place of an invoice voided since (a voided invoice frees its DTE, BR-PAY-002).
      IF old_invoice IS NULL OR old_invoice NOT IN ('ANULADA', 'DESCARTADA') OR NEW.recorded_at IS NOT DISTINCT FROM OLD.recorded_at THEN
        RAISE EXCEPTION 'dte_import_row %: a recorded row names another invoice, with its new record time, only once its invoice is voided or discarded (BR-INT-005)', OLD.id
          USING ERRCODE = 'check_violation';
      END IF;
      IF NEW.sat_status = 'ANULADO' THEN
        RAISE EXCEPTION 'dte_import_row %: a DTE annulled in SAT is never recorded (BR-INT-004)', OLD.id USING ERRCODE = 'check_violation';
      END IF;
    ELSIF (NEW.invoice_id, NEW.recorded_at, NEW.recorded_by, NEW.discard_reason, NEW.discarded_at, NEW.discarded_by)
          IS DISTINCT FROM (OLD.invoice_id, OLD.recorded_at, OLD.recorded_by, OLD.discard_reason, OLD.discarded_at, OLD.discarded_by) THEN
      RAISE EXCEPTION 'dte_import_row %: the record and the discard change only with the row''s status (BR-INT-005)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF OLD.status = 'PENDIENTE' AND NEW.status = 'REGISTRADA' THEN
    -- The table's check requires the invoice with who and when; the deferred check proves the invoice is the row's DTE.
    IF (NEW.discard_reason, NEW.discarded_at, NEW.discarded_by) IS DISTINCT FROM (OLD.discard_reason, OLD.discarded_at, OLD.discarded_by) THEN
      RAISE EXCEPTION 'dte_import_row %: a record does not discard (BR-INT-005)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.sat_status = 'ANULADO' THEN
      RAISE EXCEPTION 'dte_import_row %: a DTE annulled in SAT is never recorded (BR-INT-004)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.status = 'DESCARTADA' AND (OLD.status = 'PENDIENTE' OR (OLD.status = 'REGISTRADA' AND old_invoice IN ('ANULADA', 'DESCARTADA'))) THEN
    -- UC-INT-006 and its A1: the voided invoice stays linked, with who recorded it.
    IF (NEW.invoice_id, NEW.recorded_at, NEW.recorded_by) IS DISTINCT FROM (OLD.invoice_id, OLD.recorded_at, OLD.recorded_by) THEN
      RAISE EXCEPTION 'dte_import_row %: a discard keeps the row''s record as it was (BR-INT-005)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  RAISE EXCEPTION 'dte_import_row %: % to % is not a change a row makes (BR-INT-005; a recorded row is discarded only once its invoice is voided or discarded)',
    OLD.id, OLD.status, NEW.status USING ERRCODE = 'check_violation';
END
$$;
