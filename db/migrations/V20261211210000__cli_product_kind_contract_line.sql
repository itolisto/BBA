-- An item a service contract's line names keeps its kind. Owning module: partners (its own lines, package partners.cli). Implements:
-- backlog B-008, closed with slice 21a; UC-INV-005 E7 (`CONTRACT_LINE` among the history's sources); BR-BIL-005 (a contract line's
-- item is a SERVICIO, checked at the line's insert by `customer_contract_line_guard`, V20261211170300) with BR-INV-010's history.
--
-- Until now the line's guard checked the item's kind only at the line's insert, so the item could later be made a PRODUCTO under a
-- line that bills it as a service. The application refuses it first (`inventory`'s `ContractLineProductHistory`, asking
-- `partners.api.CustomerContracts.namesProduct`); this guard refuses it for every writer that takes the item `FOR SHARE` before a
-- line's insert, as the application does (`ContractServices.share`). A direct-SQL line insert that skips that lock could race a
-- kind change (the line's own guard reads `product.kind` unlocked); only the owner role writes so, and it is not covered here
-- (db-reviewer 2026-12-11, finding 1).
--
-- Direction: `product` is inventory's table; this function reads only `customer_contract_line`, partners' own table. `partners`
-- sits below `inventory` in the module table, so this is a lower module's guard on an upper module's table, the reverse of the
-- purchasing and sales kind guards (`product_purchase_history_tg`, `product_sale_history_tg`, V20261202100000, V20261202100100),
-- whose shape it takes. It runs as the writer (security invoker); the application role reads the lines (granted by V20261211170300).
--
-- The guard first takes the product `FOR UPDATE`, which waits for an in-flight line's insert holding the item `FOR SHARE`, so it then
-- sees the line. A line of any contract and dates counts, an ended one too: an item once on a line keeps its kind while the line
-- exists (a line is deleted only while nothing names it, BR-CLI-016 as revised). A backfill that lifts FORCE on `product` alone and
-- changes `kind` with no tenant bound passes this guard blind (as the sibling guards, db/CLAUDE.md); such a fix binds the tenant.
--
-- The read uses `customer_contract_line_product_idx (tenant_id, product_id)`, one probe. No new table, column, index or grant.

CREATE FUNCTION product_contract_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM 1 FROM public.product p WHERE p.tenant_id = OLD.tenant_id AND p.id = OLD.id FOR UPDATE;
  IF EXISTS (SELECT 1 FROM public.customer_contract_line l WHERE l.tenant_id = OLD.tenant_id AND l.product_id = OLD.id) THEN
    RAISE EXCEPTION 'product %: an item a contract line names keeps its kind (BR-BIL-005, BR-INV-010)', OLD.code
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER product_contract_line_tg BEFORE UPDATE ON product FOR EACH ROW
  WHEN (OLD.kind IS DISTINCT FROM NEW.kind) EXECUTE FUNCTION product_contract_line_guard();
