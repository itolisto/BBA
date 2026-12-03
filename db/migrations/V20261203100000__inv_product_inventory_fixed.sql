-- A product's inventory account is fixed at its first stock movement. Owning module: inventory. Implements: BR-INV-015 as revised
-- with slice 12b (2026-12-02, review 4j); UC-INV-005 E9 (`INV_INVENTORY_ACCOUNT_FIXED`), UC-INV-002 (`inventoryAccountFixed`),
-- UC-PAY-003 and UC-SAL-003 as revised by slice 12b (the postings use the account fixed here).
--
-- 1. `product_effective_inventory_account(tenant, product)`: the account a product's stock would be posted to now (its own, else
--    its nearest node's, else the INVENTORY role's; null for a SERVICIO or when none names one), the order of the application's
--    `ItemAccountResolver`. Invoker, bound to the caller's tenant through RLS and the explicit tenant.
-- 2. `product_inventory_account(tenant, product)`: the account fixed on a product, the one function the agreement checks of
--    purchasing and sales call (they never read `product` themselves, ADR-0016 amendment 3). Invoker.
-- 3. The backfill: every PRODUCTO that already has a movement is fixed on the account the INVENTORY role names now, where its stock
--    was posted until slice 12b (BR-INV-015), whatever own account slice 12a let it name. A tenant whose role names none (no row,
--    or a row cleared to no account, UC-COA-007) keeps its products as they are (db-reviewer 2026-12-03, B1). `product`,
--    `stock_movement` and `system_account` are under forced RLS and a migration binds no tenant (db/CLAUDE.md, "Tenancy"): FORCE
--    is lifted on the three for the one statement and restored below. The statement runs before `product_guard` is replaced, so it
--    may overwrite an own account; `product_account_guard_tg` is disabled by name for the statement and enabled again (db/CLAUDE.md,
--    the backfill of a guarded table): the account written is the one the product's stock was posted to, not a new naming, as in 6.
-- 4. `product_guard` replaced by `CREATE OR REPLACE` (its trigger kept): a product's inventory account, once it names one, does not
--    change while a movement names the product. It may go from none to one (the fix itself, by a purchase or by the trigger below).
--    The update holds the product `FOR NO KEY UPDATE`, which a movement's insert also takes (`stock_movement_apply`), so a change
--    and a first movement are serialised and the guard sees the movement.
-- 5. `stock_movement_fix_account_tg` (AFTER INSERT: it fires only for a row actually inserted, never for one an ON CONFLICT skips,
--    db-reviewer 2026-11-21 B1): a movement of a product with no fixed account fixes its effective one, so every path (seeds, a
--    transfer, an opening load) fixes it, not only a purchase. A purchase fixes the account itself before it posts, under the
--    product's lock (`inventory.api.ItemAccounts.fixInventory`), so the trigger finds it fixed. The write bumps `version` (an open
--    dialog then answers 412) and leaves `updated_at` and `updated_by`: it is the system's, inside the document that caused it.
--
-- 6. `item_account_guard` replaced by `CREATE OR REPLACE` (its triggers kept): on `product`, writing into an empty inventory account
--    the account the product already posts to (`product_effective_inventory_account`) is the fix of 1 and 5, not a new naming, so
--    the controlled-account clauses do not refuse it (db-reviewer 2026-12-03, W2): its stock is posted there whatever the guard says,
--    and a refusal would fail every first movement of the product. Naming any other account is checked as before.
--
-- Reads: `product` by primary key, `item_class` by primary key three times (the class, its parent and its grandparent, BR-INV-014), `system_account` by
-- `(tenant_id, role)`, `stock_movement` by `stock_movement_book_idx` `(tenant_id, product_id, ...)`. No new table, column or index;
-- EXECUTE on the two functions to the application role.

-- 1 ---------------------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION product_effective_inventory_account(p_tenant uuid, p_product uuid) RETURNS uuid
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT COALESCE(p.inventory_account_id, c.inventory_account_id, c1.inventory_account_id, c2.inventory_account_id,
                  (SELECT s.account_id FROM public.system_account s WHERE s.tenant_id = p_tenant AND s.role = 'INVENTORY'))
    FROM public.product p
    LEFT JOIN public.item_class c ON c.tenant_id = p.tenant_id AND c.id = p.class_id
    LEFT JOIN public.item_class c1 ON c1.tenant_id = c.tenant_id AND c1.id = c.parent_id
    LEFT JOIN public.item_class c2 ON c2.tenant_id = c1.tenant_id AND c2.id = c1.parent_id
   WHERE p.tenant_id = p_tenant AND p.id = p_product AND p.kind = 'PRODUCTO'
$$;

-- 2 ---------------------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION product_inventory_account(p_tenant uuid, p_product uuid) RETURNS uuid
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT p.inventory_account_id FROM public.product p WHERE p.tenant_id = p_tenant AND p.id = p_product
$$;

GRANT EXECUTE ON FUNCTION product_effective_inventory_account(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION product_inventory_account(uuid, uuid) TO bba_app;

-- 3 ---------------------------------------------------------------------------------------------------------------------------------

ALTER TABLE product NO FORCE ROW LEVEL SECURITY;
ALTER TABLE stock_movement NO FORCE ROW LEVEL SECURITY;
ALTER TABLE system_account NO FORCE ROW LEVEL SECURITY;

ALTER TABLE product DISABLE TRIGGER product_account_guard_tg;

UPDATE product p
   SET inventory_account_id = s.account_id, version = p.version + 1
  FROM system_account s
 WHERE s.tenant_id = p.tenant_id AND s.role = 'INVENTORY' AND s.account_id IS NOT NULL
   AND p.kind = 'PRODUCTO'
   AND p.inventory_account_id IS DISTINCT FROM s.account_id
   AND EXISTS (SELECT 1 FROM stock_movement m WHERE m.tenant_id = p.tenant_id AND m.product_id = p.id);

ALTER TABLE product ENABLE TRIGGER product_account_guard_tg;

ALTER TABLE product FORCE ROW LEVEL SECURITY;
ALTER TABLE stock_movement FORCE ROW LEVEL SECURITY;
ALTER TABLE system_account FORCE ROW LEVEL SECURITY;

-- 4 ---------------------------------------------------------------------------------------------------------------------------------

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
  IF OLD.inventory_account_id IS NOT NULL AND NEW.inventory_account_id IS DISTINCT FROM OLD.inventory_account_id
     AND EXISTS (SELECT 1 FROM public.stock_movement m WHERE m.tenant_id = OLD.tenant_id AND m.product_id = OLD.id) THEN
    RAISE EXCEPTION 'product %: its inventory account is fixed by its stock movements (BR-INV-015)', OLD.code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'product %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 5 ---------------------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION stock_movement_fix_account() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  UPDATE public.product p
     SET inventory_account_id = public.product_effective_inventory_account(p.tenant_id, p.id), version = p.version + 1
   WHERE p.tenant_id = NEW.tenant_id AND p.id = NEW.product_id AND p.inventory_account_id IS NULL
     AND public.product_effective_inventory_account(p.tenant_id, p.id) IS NOT NULL;
  RETURN NULL;
END
$$;

CREATE TRIGGER stock_movement_fix_account_tg AFTER INSERT ON stock_movement
  FOR EACH ROW EXECUTE FUNCTION stock_movement_fix_account();

-- 6 ---------------------------------------------------------------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION item_account_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.inventory_account_id IS NOT NULL
     AND (TG_OP = 'INSERT' OR NEW.inventory_account_id IS DISTINCT FROM OLD.inventory_account_id)
     AND NOT (TG_TABLE_NAME = 'product' AND TG_OP = 'UPDATE' AND OLD.inventory_account_id IS NULL
              -- IS NOT DISTINCT FROM: with no effective account an `=` is NULL, and a NULL here would let every account pass.
              AND NEW.inventory_account_id IS NOT DISTINCT FROM public.product_effective_inventory_account(NEW.tenant_id, NEW.id))
     AND public.item_account_controlled(NEW.tenant_id, NEW.inventory_account_id, 'INVENTORY') THEN
    RAISE EXCEPTION '% %: its inventory account is a controlled account (BR-INV-015)', TG_TABLE_NAME, NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.sales_account_id IS NOT NULL
     AND (TG_OP = 'INSERT' OR NEW.sales_account_id IS DISTINCT FROM OLD.sales_account_id)
     AND public.item_account_controlled(NEW.tenant_id, NEW.sales_account_id, 'SALES') THEN
    RAISE EXCEPTION '% %: its sales account is a controlled account (BR-INV-015)', TG_TABLE_NAME, NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.cost_account_id IS NOT NULL
     AND (TG_OP = 'INSERT' OR NEW.cost_account_id IS DISTINCT FROM OLD.cost_account_id)
     AND public.item_account_controlled(NEW.tenant_id, NEW.cost_account_id, 'COST_OF_SALES') THEN
    RAISE EXCEPTION '% %: its cost account is a controlled account (BR-INV-015)', TG_TABLE_NAME, NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
