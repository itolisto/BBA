-- The void of a mistaken opening asset refuses its loader (the user's decision 2026-12-08, answering the question left open by slice
-- 19a: "the person who loaded an opening asset may not void it, ADMIN included, like every other void"). Owning module: assets.
-- Implements: UC-AST-005 E13 (A2 as revised); BR-APR-007 (widened to a mistaken opening asset's void), BR-AST-008 (as revised).
-- After V20261208150100__ast_depreciation.
--
-- fixed_asset_void_author_tg (BEFORE UPDATE OF status on fixed_asset, WHEN an opening asset turns ANULADO): refuses the void when
-- its voider is the person who loaded it (voided_by = created_by), whoever writes it. An invoice asset is not concerned: it is
-- voided only with its invoice, whose own guard refuses the invoice's recorder (supplier_invoice_guard, BR-APR-007). An opening
-- asset written with no created_by (none in the seeds or the application: the load always names its loader) is not barred, as a
-- null never equals a voider. A trigger of its own rather than a fourth replacement of fixed_asset_guard: it adds one refusal and
-- changes nothing the guard checks. No function replaced, no grant, no trigger on another module's table, no definer function.

CREATE FUNCTION fixed_asset_void_author_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'fixed_asset %: whoever loaded an opening asset does not void it (BR-APR-007)', OLD.code
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER fixed_asset_void_author_tg
  BEFORE UPDATE OF status ON fixed_asset FOR EACH ROW
  WHEN (OLD.origin = 'CARGA_INICIAL' AND NEW.status = 'ANULADO' AND OLD.status IS DISTINCT FROM 'ANULADO')
  EXECUTE FUNCTION fixed_asset_void_author_guard();
