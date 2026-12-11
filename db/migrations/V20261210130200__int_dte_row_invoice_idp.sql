-- A received DTE's IDP recorded with it (slice 17-rest stage 5, part D; provisional on a-66). Owning module: integrations.
-- Implements: UC-INT-004 and UC-INT-005 as revised (IDP_PRESENT lifted: a row with IDP is recorded as an invoice carrying it);
-- BR-INT-005 as revised, BR-TAX-030 (provisional).
--
-- dte_import_row_invoice_check (live text: V20261207234500__int_dte_row_waiting_invoice) restated by CREATE OR REPLACE, its trigger
-- and grants kept: a recorded row's invoice also carries the row's IDP (0 when the row has none). Before this slice a row with IDP was
-- never recorded (IDP_PRESENT), so no recorded row has an IDP and every recorded invoice has idp 0: no existing link breaks, and the
-- check runs only when a row changes. Applied after purchasing's V20261210130100__pay_invoice_idp, which adds supplier_invoice.idp.
-- No trigger added, no new definer function.

CREATE OR REPLACE FUNCTION dte_import_row_invoice_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
  i record;
BEGIN
  SELECT rr.invoice_id, rr.issuer_nit, rr.series_key, rr.number_key, rr.dte_authorization, rr.issue_date, rr.total, rr.dte_type,
         rr.idp INTO r
    FROM public.dte_import_row rr WHERE rr.tenant_id = NEW.tenant_id AND rr.id = NEW.id;
  IF r.invoice_id IS NULL THEN
    RETURN NULL; -- the table's check refuses a REGISTRADA row without one
  END IF;
  SELECT si.status, s.nit, si.dte_series_key, si.dte_number_key, si.dte_authorization, si.invoice_date, si.total, si.supplier_nit,
         si.dte_type, si.idp INTO i
    FROM public.supplier_invoice si JOIN public.supplier s ON s.tenant_id = si.tenant_id AND s.id = si.supplier_id
   WHERE si.tenant_id = NEW.tenant_id AND si.id = r.invoice_id;
  IF i.status IS NULL OR i.status NOT IN ('CONTABILIZADA', 'PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') OR i.nit IS DISTINCT FROM r.issuer_nit OR i.dte_series_key IS DISTINCT FROM r.series_key
     OR i.dte_number_key IS DISTINCT FROM r.number_key
     OR (r.dte_authorization IS NOT NULL AND i.dte_authorization IS DISTINCT FROM r.dte_authorization)
     OR i.invoice_date IS DISTINCT FROM r.issue_date OR i.total IS DISTINCT FROM r.total
     OR i.supplier_nit IS DISTINCT FROM r.issuer_nit OR i.dte_type IS DISTINCT FROM r.dte_type
     -- Slice 17-rest stage 5 (BR-TAX-030): the invoice carries the DTE's IDP (none when the file gave none).
     OR i.idp IS DISTINCT FROM coalesce(r.idp, 0) THEN
    RAISE EXCEPTION 'dte_import_row %: a row names a live invoice of its own DTE: the supplier of its NIT, the NIT the invoice copied, its type, series, number, authorisation, date, total and IDP (BR-INT-005)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;
