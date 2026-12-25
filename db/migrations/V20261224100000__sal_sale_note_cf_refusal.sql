-- No credit note on a sale to the consumer final (V344 build, T-REF stage 1, 2026-12-24; V344:R-74, the user). Owning module: sales
-- (sales.sal). Implements: UC-SAL-036 E3, BR-SAL-002. No table, column, grant or backfill.
--
-- sale_note_insert_check restated whole from V20261213960000 (its latest text), adding only the check a "V344 stage 1" comment marks.
-- It runs on insert only, so a note recorded before stays as it is: a pending one is rejected or withdrawn (the application refuses
-- its authorisation, UC-SAL-038 E5), an authorised one stands and is cancelled as any other. The debit note already refuses the
-- consumer final.

CREATE OR REPLACE FUNCTION sale_note_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
BEGIN
  SELECT * INTO s FROM public.sale WHERE tenant_id = NEW.tenant_id AND id = NEW.sale_id FOR SHARE;
  IF NOT FOUND OR s.customer_id IS DISTINCT FROM NEW.customer_id OR s.receiver_nit IS DISTINCT FROM NEW.receiver_nit
     OR s.receiver_id_kind IS DISTINCT FROM NEW.receiver_id_kind OR s.receiver_name IS DISTINCT FROM NEW.receiver_name
     OR s.branch_id IS DISTINCT FROM NEW.branch_id OR s.cost_center_id IS DISTINCT FROM NEW.cost_center_id
     OR s.business_line_id IS DISTINCT FROM NEW.business_line_id OR s.project_id IS DISTINCT FROM NEW.project_id
     OR NEW.note_date < s.sale_date THEN
    RAISE EXCEPTION 'sale_note %: a note copies its sale''s customer, receiver, branch and dimensions and is not dated before it (BR-SAL-002)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 15d stage 5 (BR-SAL-041): a debit note is on a certified sale of any condition that is no advance, no sale applying advances,
  -- no asset sale and not the consumer final's.
  IF NEW.type = 'NDV' THEN
    IF s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO' OR s.kind IS DISTINCT FROM 'VENTA'
       OR s.advance_applied > 0 OR s.asset_sale
       OR EXISTS (SELECT 1 FROM public.customer c WHERE c.tenant_id = s.tenant_id AND c.id = s.customer_id AND c.final_consumer) THEN
      RAISE EXCEPTION 'sale_note %: a debit note is on a certified sale that is no advance, no asset sale and not the consumer final''s (BR-SAL-041)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- V344 stage 1 (V344:R-74, BR-SAL-002): no credit note on a sale to the consumer final, as the debit note above.
  IF EXISTS (SELECT 1 FROM public.customer c WHERE c.tenant_id = s.tenant_id AND c.id = s.customer_id AND c.final_consumer) THEN
    RAISE EXCEPTION 'sale_note %: a credit note is not on a sale to the consumer final (BR-SAL-002)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO'
     OR (NEW.refund_form = 'SALDO' AND s.condition IS DISTINCT FROM 'CREDITO') THEN
    RAISE EXCEPTION 'sale_note %: a note is on a certified sale, and a note refunded to the balance on a credit sale (BR-SAL-040)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
