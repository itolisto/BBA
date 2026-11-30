-- A recorded received DTE names an invoice of its own DTE type and of the NIT the invoice copied (slice 11a-1 stage 2; the
-- coordinator's call (2026-11-30) on db-reviewer W2 of V20261128140000__pay_invoice_dte_type_supplier; the user decided only that
-- UC-REP-002 takes no new index). Owning module: integrations (package integrations.dte). Implements: BR-INT-005 (a row's invoice
-- is the row's own DTE: now also its type, D1 of UseCase-REP.md, and the NIT the invoice copied at recording, D3), UC-INT-004 (E4,
-- the type the application already refuses first with INT_ROW_MISMATCH field dteType) and UC-INT-005 (the bulk record sets the
-- type from the row); TC-REP-001-12 and TC-INT-004-17 break the two new clauses as the owner role.
--
-- dte_import_row_invoice_check (V20261127180100__int_dte_import, unchanged since) is replaced by CREATE OR REPLACE with its body as
-- the database held it (\sf, 2026-11-30) plus, add-only:
--   1. the row's dte_type and the invoice's dte_type (V20261128140000, NOT NULL: FACT, FCAM or FPEQ) read, and a clause that they
--      are equal;
--   2. the invoice's supplier_nit (the NIT copied at recording, V20261128140000) read, and a clause that it equals the row's issuer
--      NIT. The comparison of the row's issuer NIT with the live supplier's NIT, through the join to supplier, stays as it was, so
--      the database still ties the invoice's supplier to the DTE's issuer at the link; the copy must agree with the DTE as well.
-- The RAISE text keeps its opening words, which the tests match ("a row names a live invoice of its own DTE"), and names the type
-- and the NIT the invoice copied among the compared fields.
-- The function is a versioned one because the deferred trigger dte_import_row_invoice_tg depends on it (db/CLAUDE.md,
-- "Migrations"); CREATE OR REPLACE keeps the trigger, the owner and the grants (none: a trigger function). Still security invoker,
-- search_path fixed, every name schema-qualified.
--
-- When it runs: as before, at commit of a transaction that changed a row's invoice_id (a record, UC-INT-004/005, or a record again
-- in place of a voided invoice, A2). Rows recorded before this migration are not re-read: the backfill of V20261128140000 typed each
-- invoice a REGISTRADA row records with that row's type and copied its supplier's NIT, so they agree already. A row of a type no
-- invoice can hold (NCRE, RDON, any code but FACT, FCAM and FPEQ) can no longer be recorded at all, which the analysis already
-- refuses (TYPE_NOT_SUPPORTED, BR-INT-004). The supplier invoice's guard freezes dte_type and supplier_nit (V20261128140000), so
-- the invoice side cannot drift after the link either.
--
-- Plan: unchanged; the same two primary-key reads (dte_import_row by (tenant_id, id), supplier_invoice by its id with its supplier).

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
  IF i.status IS DISTINCT FROM 'CONTABILIZADA' OR i.nit IS DISTINCT FROM r.issuer_nit OR i.dte_series_key IS DISTINCT FROM r.series_key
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
