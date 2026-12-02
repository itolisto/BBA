-- A product named by a purchase order line or a supplier invoice line keeps its kind. Owning module: purchasing (its own lines).
-- Implements: UC-INV-005 E7 as revised by slice 12a (stage 2b); BR-INV-010 (a product's kind changes only while it has no history:
-- no stock movement, transfer, purchase order line, supplier invoice line or sale line).
--
-- A trigger on a lower module's table that names an upper module's tables (db/CLAUDE.md, "Tenancy and data types", the
-- eighteenth): each module guards the product against its own lines, so the inventory migration never reads purchasing's or sales'
-- tables (the sales half is V20261202100100, inventory's own movements and transfers V20261202100200). Applied before inventory
-- loosens `product_guard`, so the kind is never changeable while a guard is missing.
--
-- The guard first takes the product `FOR UPDATE` (the update itself holds only `FOR NO KEY UPDATE`, which an in-flight line
-- insert's foreign-key `KEY SHARE` does not block): it waits for such an insert to commit and then sees its line, so the guard
-- holds for a direct SQL change too (db-reviewer 2026-12-02, W1, raced on Postgres 18). A direct SQL change that meets a writer
-- holding `KEY SHARE` and then asking `FOR NO KEY UPDATE` (a supplier invoice inserts its lines before `purchaseIn` locks the
-- goods) can deadlock: one side is aborted (`40P01`, which the API answers `SERVICE_UNAVAILABLE`) and the data stays consistent,
-- either the kind unchanged with the line, or the line rolled back (observed both ways). The application takes the same lock first,
-- so its own kind change never meets this.
-- Besides, in the application's lock order: UC-INV-005 locks the product `FOR UPDATE` (`ProductService.find`), which waits for the
-- `KEY SHARE` lock every in-flight line insert holds through its foreign key, and the purchase order's writers hold the product
-- `FOR SHARE` while they read its kind (`PurchaseOrderService`); a supplier invoice's goods are locked `FOR NO KEY UPDATE` by
-- `inventory.api.StockEntries.purchaseIn`, which checks the kind again under that lock.
--
-- The reads use `purchase_order_line_product_idx` and `supplier_invoice_line_product_idx` (both `(tenant_id, product_id)`, partial
-- on a product), one probe each. No new table, column, index or grant; the function is security invoker (the application role
-- reads both tables).

CREATE FUNCTION product_purchase_history_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM 1 FROM public.product p WHERE p.tenant_id = OLD.tenant_id AND p.id = OLD.id FOR UPDATE;
  IF EXISTS (SELECT 1 FROM public.purchase_order_line l WHERE l.tenant_id = OLD.tenant_id AND l.product_id = OLD.id)
     OR EXISTS (SELECT 1 FROM public.supplier_invoice_line l WHERE l.tenant_id = OLD.tenant_id AND l.product_id = OLD.id) THEN
    RAISE EXCEPTION 'product %: a product with purchase lines keeps its kind (BR-INV-010)', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER product_purchase_history_tg BEFORE UPDATE ON product FOR EACH ROW
  WHEN (OLD.kind IS DISTINCT FROM NEW.kind) EXECUTE FUNCTION product_purchase_history_guard();
