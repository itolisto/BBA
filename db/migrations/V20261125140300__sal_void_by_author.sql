-- Whoever recorded a receipt, or issued a sale, cannot void it (BR-APR-007, Draft, the user's decision 2026-11-25, "Refuse for
-- every void"). Owning module: sales. Implements: UC-SAL-010 (E9), UC-SAL-004 (E15). The application refuses it first (the voids of
-- ReceiptService and SaleService, the sale's before any certifier call; `ledger.api.refuseVoidByAuthor`, JRN_VOID_BY_AUTHOR); this
-- is the database's half, for every writer, the owner role included (TC-SAL-010-10, TC-SAL-004-11).
--
-- receipt_guard, replaced (its second definition, after V20261125120100__sal_receipt, the text live before this migration). The only
-- change, one test added after the version's:
--
--   +  -- BR-APR-007: whoever recorded the receipt cannot void it (voided_by is set exactly when ANULADO, receipt_void_ck).
--   +  IF NEW.voided_by = OLD.created_by THEN
--   +    RAISE EXCEPTION 'receipt %: whoever recorded a receipt cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
--   +  END IF;
--
-- sale_guard, replaced (its third definition, after V20261125120100__sal_receipt, which replaced V20261125100300's; the text live
-- before this migration). The only change, one test added in the CERTIFICADO to ANULACION_PENDIENTE branch, the person's void
-- request:
--
--   +    -- BR-APR-007: whoever issued the sale cannot ask its void. Only a person asks one; the system's void of a rejected sale
--   +    -- (RECHAZADO, ADR-0018) and the completion of an asked void (ANULADO) are not checked here.
--   +    IF NEW.void_requested_by = OLD.created_by THEN
--   +      RAISE EXCEPTION 'sale %: whoever issued a sale cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
--   +    END IF;
--
-- The issuer is the sale's created_by. A person's void of a sale is its request (void_requested_by); its completion sets voided_by
-- to the requester, or to whoever's request settled the certifier's answer (UC-SAL-004 step 6), and a rejection's void (PENDIENTE
-- to RECHAZADO) sets voided_by to the person whose request triggered the certification, or null for the worker: so voided_by is
-- not compared, and a void asked before this migration still completes. The documents already voided are not judged again.
-- Replaced with CREATE OR REPLACE, which keeps the triggers (db/CLAUDE.md, "Migrations").

CREATE OR REPLACE FUNCTION receipt_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'CONTABILIZADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'receipt %: a receipt is inserted CONTABILIZADO at version 1 (BR-SAL-020)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO') THEN
    RAISE EXCEPTION 'receipt %: % to % is not a change of BR-SAL-020', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'receipt %: a void changes only its own columns (BR-SAL-020)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'receipt %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded the receipt cannot void it (voided_by is set exactly when ANULADO, receipt_void_ck).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'receipt %: whoever recorded a receipt cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE OR REPLACE FUNCTION sale_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'EMITIDA' OR NEW.fel_status <> 'PENDIENTE' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'sale %: a sale is inserted EMITIDA and PENDIENTE at version 1 (BR-SAL-010)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.fel_status = 'PENDIENTE' AND NEW.fel_status = 'CERTIFICADO' AND OLD.status = 'EMITIDA' AND NEW.status = 'EMITIDA' THEN
    own := ARRAY['fel_uuid', 'fel_series', 'fel_number', 'fel_certified_at'];
  ELSIF OLD.fel_status = 'PENDIENTE' AND NEW.fel_status = 'RECHAZADO' AND OLD.status = 'EMITIDA' AND NEW.status = 'ANULADA' THEN
    own := ARRAY['fel_reject_code', 'voided_at', 'voided_by'];
  ELSIF OLD.fel_status = 'CERTIFICADO' AND NEW.fel_status = 'ANULACION_PENDIENTE' AND OLD.status = 'EMITIDA'
        AND NEW.status = 'EMITIDA' THEN
    own := ARRAY['void_reason', 'void_requested_at', 'void_requested_by'];
    -- BR-APR-007: whoever issued the sale cannot ask its void. Only a person asks one; the system's void of a rejected sale
    -- (RECHAZADO, ADR-0018) and the completion of an asked void (ANULADO) are not checked here.
    IF NEW.void_requested_by = OLD.created_by THEN
      RAISE EXCEPTION 'sale %: whoever issued a sale cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.fel_status = 'ANULACION_PENDIENTE' AND NEW.fel_status = 'CERTIFICADO' AND OLD.status = 'EMITIDA'
        AND NEW.status = 'EMITIDA' THEN
    own := ARRAY['fel_cancel_refusal_code', 'void_reason', 'void_requested_at', 'void_requested_by'];
    IF NEW.fel_cancel_refusal_code IS NULL THEN
      RAISE EXCEPTION 'sale %: a refused cancellation keeps the certifier''s code (BR-SAL-012)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.fel_status = 'ANULACION_PENDIENTE' AND NEW.fel_status = 'ANULADO' AND OLD.status = 'EMITIDA'
        AND NEW.status = 'ANULADA' THEN
    own := ARRAY['fel_cancelled_at', 'voided_at', 'voided_by'];
  ELSE
    RAISE EXCEPTION 'sale %: % / % to % / % is not a change of BR-SAL-010', OLD.number, OLD.status, OLD.fel_status, NEW.status,
      NEW.fel_status USING ERRCODE = 'check_violation';
  END IF;
  -- BR-SAL-009 (7b-2): no void, asked or done, while a posted receipt applies to the sale.
  IF (NEW.fel_status = 'ANULACION_PENDIENTE' OR NEW.status = 'ANULADA')
     AND EXISTS (SELECT 1 FROM public.receipt_application x
                   JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
                  WHERE x.tenant_id = OLD.tenant_id AND x.sale_id = OLD.id AND r.status = 'CONTABILIZADO') THEN
    RAISE EXCEPTION 'sale %: a sale with a posted receipt is not voided; its receipts are voided first (BR-SAL-009)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  own := own || ARRAY['status', 'fel_status', 'updated_at', 'updated_by', 'version'];
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'sale %: % to % changes only its own columns (BR-SAL-010)', OLD.number, OLD.fel_status, NEW.fel_status
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'sale %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
