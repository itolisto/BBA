-- A product's kind changes while it has no history. Owning module: inventory. Implements: UC-INV-005 E7 as revised by slice 12a
-- (stage 2b); BR-INV-010 as revised 2026-12-01 (the code never changes; the kind changes only while the product has no stock
-- movement, transfer, purchase order line, supplier invoice line or sale line).
--
-- `product_guard` (V20261121120100) is replaced by `CREATE OR REPLACE` (its trigger kept): id, tenant and code never change; the
-- kind changes only while no `stock_movement` and no `stock_transfer` names the product, inventory's own history. The lines of the
-- upper modules are guarded by their own triggers on `product`, applied before this migration (V20261202100000 purchasing,
-- V20261202100100 sales), so the kind was never changeable while one of them was missing. The table's own checks keep a SERVICIO
-- without a minimum (`product_service_minimum_ck`) and without an inventory or cost account (`product_service_accounts_ck`), so a
-- change to SERVICIO must clear them in the same statement.
--
-- On a kind change the guard first takes the product `FOR UPDATE` (the update holds only `FOR NO KEY UPDATE`, which a transfer
-- insert's foreign-key `KEY SHARE` does not block), so it waits for an in-flight transfer or movement and then sees it; the upper
-- modules' guards take the same lock (db-reviewer 2026-12-02, W1). Besides, in the lock order: UC-INV-005 locks the product `FOR
-- UPDATE` (`ProductService.find`); every stock writer locks it `FOR NO KEY UPDATE` before its movements and checks the kind under
-- that lock (`inventory.api.StockEntries`, the transfers), and a transfer's request reads it `FOR SHARE`.
--
-- The reads use `stock_movement_book_idx` `(tenant_id, product_id, branch_id, movement_date, sequence)` and
-- `stock_transfer_product_idx` `(tenant_id, product_id)`, one probe each. `kind` becomes updatable by the application role.

CREATE OR REPLACE FUNCTION product_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code THEN
    RAISE EXCEPTION 'product %: id, tenant and code never change', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.kind <> OLD.kind THEN
    PERFORM 1 FROM public.product p WHERE p.tenant_id = OLD.tenant_id AND p.id = OLD.id FOR UPDATE;
  END IF;
  IF NEW.kind <> OLD.kind AND (
       EXISTS (SELECT 1 FROM public.stock_movement m WHERE m.tenant_id = OLD.tenant_id AND m.product_id = OLD.id)
       OR EXISTS (SELECT 1 FROM public.stock_transfer t WHERE t.tenant_id = OLD.tenant_id AND t.product_id = OLD.id)) THEN
    RAISE EXCEPTION 'product %: a product with stock history keeps its kind (BR-INV-010)', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'product %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

GRANT UPDATE (kind) ON product TO bba_app;
