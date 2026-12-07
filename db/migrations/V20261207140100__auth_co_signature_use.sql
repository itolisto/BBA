-- What a document's guard reads of a co-signature it used (slice 12d stage 3). Owning module: auth. Implements: BR-AUTH-011 (the
-- proof records the one document that used it), for the guard of the module that owns the purpose: sales'
-- `sale_cosignatures_agree` (BR-SAL-023, migration `sal_price_cosignature`). Another module's SQL calls this function and never
-- reads `co_signature` itself, as `product_inventory_account` serves sales for inventory's table.
--
-- Reads one row by primary key; runs as the caller (no SECURITY DEFINER), so the table's policy binds it to the bound company.
-- No table, column or index.

CREATE FUNCTION co_signature_use(p_tenant uuid, p_id uuid)
RETURNS TABLE (purpose text, requester_id uuid, cosigner_id uuid, bound jsonb, used_document_type text, used_document_id uuid,
               used_line integer)
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT c.purpose, c.requester_id, c.cosigner_id, c.bound, c.used_document_type, c.used_document_id, c.used_line
    FROM public.co_signature c
   WHERE c.tenant_id = p_tenant AND c.id = p_id
$$;

GRANT EXECUTE ON FUNCTION co_signature_use(uuid, uuid) TO bba_app;
