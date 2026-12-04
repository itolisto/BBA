-- The use flags of an item, slice 12a-2 stage 2. Owning module: inventory. Implements: BR-INV-017 (designed 2026-12-03, review 4k);
-- UC-INV-001 (the filters), UC-INV-004 and UC-INV-005 as revised by slice 12a-2; the enforcement is the application's, in the same
-- change: purchasing's order and invoice lines (UC-PUR-003/004, UC-PAY-003) and sales' lines (UC-SAL-003), at validation and again
-- under the product's lock (`inventory.api`: `ItemAccounts.fixInventory`, `Products.shareServices`, `StockEntries.saleOut`).
--
-- 1. `product.purchasable`, `sellable`, `consumable`: a new product's defaults are the service's (a PRODUCTO for purchase and for
--    sale, a SERVICIO for sale); the column defaults give every product that exists today the same: for sale, for purchase,
--    not for consumption.
-- 2. The backfill: a SERVICIO is never for purchase (it never sits on a purchase line, BR-INV-003), so the services that exist
--    today are set `purchasable = false`, version up by one (an open dialog then answers 412). `product` is under forced RLS and
--    a migration binds no tenant (db/CLAUDE.md, "Tenancy"): FORCE is lifted for the one statement and restored. No guard is
--    disabled: the statement changes no account, class, kind, origin or supplier, so the guards on those columns do nothing,
--    and `product_guard` sees the version go up by one.
-- 3. `product_service_flags_ck`: a SERVICIO is neither for purchase nor for consumption. A column default cannot follow the kind,
--    so `product_service_flags_tg` gives a new SERVICIO, and a product whose kind becomes SERVICIO, both flags false (BEFORE
--    INSERT, and BEFORE UPDATE OF kind when the kind changes): a writer that names neither (the demo seeds, the fixtures, any
--    writer from before 12a-2) stays valid, as the application's own change does (UC-INV-005 A5). Any other update is not
--    normalised: the check refuses a service made purchasable. A change back from SERVICIO to PRODUCTO by a writer that names no
--    flag leaves the good not for purchase (it fails closed); the application's own change sets it for purchase (A5).
--
-- Reads and writes: `product` by kind, once (the backfill). No new index: the filters of UC-INV-001 read one company's catalogue
-- (hundreds to a few thousand rows) through the tenant's index. No seed data here.

-- 1 ---------------------------------------------------------------------------------------------------------------------------------

ALTER TABLE product
  ADD COLUMN purchasable boolean NOT NULL DEFAULT true,
  ADD COLUMN sellable    boolean NOT NULL DEFAULT true,
  ADD COLUMN consumable  boolean NOT NULL DEFAULT false;

-- 2 ---------------------------------------------------------------------------------------------------------------------------------

ALTER TABLE product NO FORCE ROW LEVEL SECURITY;

UPDATE product SET purchasable = false, version = version + 1 WHERE kind = 'SERVICIO' AND (purchasable OR consumable);

ALTER TABLE product FORCE ROW LEVEL SECURITY;

-- 3 ---------------------------------------------------------------------------------------------------------------------------------

ALTER TABLE product
  ADD CONSTRAINT product_service_flags_ck CHECK (kind = 'PRODUCTO' OR (NOT purchasable AND NOT consumable));

CREATE FUNCTION product_service_flags() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.kind = 'SERVICIO' THEN
    NEW.purchasable := false;
    NEW.consumable := false;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER product_service_flags_tg BEFORE INSERT ON product FOR EACH ROW EXECUTE FUNCTION product_service_flags();
CREATE TRIGGER product_service_flags_kind_tg BEFORE UPDATE OF kind ON product FOR EACH ROW
  WHEN (OLD.kind IS DISTINCT FROM NEW.kind) EXECUTE FUNCTION product_service_flags();

GRANT INSERT (purchasable, sellable, consumable) ON product TO bba_app;
GRANT UPDATE (purchasable, sellable, consumable) ON product TO bba_app;
