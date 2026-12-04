-- The item card, slice 12a-2 stage 1: a product's origin, its main supplier and its coverage days, and the counter of the codes
-- generated from a product's class and family. Owning module: inventory. Implements: UC-INV-002, UC-INV-004 and UC-INV-005 as revised
-- by slice 12a-2 (designed 2026-12-03, review 4k); BR-INV-018 (the generated code), BR-SUP-003 (a supplier is used only while ACTIVO).
-- The use flags (BR-INV-017) are stage 2, with their enforcement in purchasing and sales.
--
-- 1. `product.origin` (null, LOCAL or IMPORTADO): null only on the products created before 12a-2 (the service requires it on a new
--    one, the user's decision of 2026-12-03: no value is guessed for the old ones); once set it never goes back to null
--    (`product_origin_guard`). Nothing reads it until imports.
-- 2. `product.main_supplier_id`: a supplier of the company, a composite foreign key to `partners`' `supplier` (inventory depends on
--    partners from this slice, backend/CLAUDE.md "Modules"). A newly named supplier is ACTIVO, read FOR SHARE so its status does not
--    change before the commit (`product_supplier_guard`, the pattern of `product_class_guard`); a product keeps a supplier stopped
--    after it was named.
-- 3. `product.coverage_days` (null or 0 to 999): stored and shown, read by no process yet.
-- 4. `item_code_counter`: the last number generated per family (BR-INV-018), written only by an upsert that adds one in the creating
--    transaction; its row lock serialises two creations in one family until the commit, and a rollback gives the number back. The
--    node is a family (level 2): `item_code_counter_guard`. It is a sequence, like `number_sequence`, not a count, so it has no
--    row in db/COUNTERS.md, and it carries none of the standard columns (a counter row, db/CLAUDE.md); `integer` is ample for
--    one family's products.
-- The origin's NOT NULL on a new product is the service's (UC-INV-004 E2): the products from before 12a-2 have none, so an insert
-- without one is deliberately not refused by the database.
--
-- Reads: `supplier` and `item_class` by primary key. Writes: `item_code_counter` by primary key. No backfill. No seed data here.

-- 1, 2, 3 ---------------------------------------------------------------------------------------------------------------------------

ALTER TABLE product
  ADD COLUMN origin           text,
  ADD COLUMN main_supplier_id uuid,
  ADD COLUMN coverage_days    integer;

ALTER TABLE product
  ADD CONSTRAINT product_origin_ck CHECK (origin IN ('LOCAL', 'IMPORTADO')),
  ADD CONSTRAINT product_coverage_days_ck CHECK (coverage_days BETWEEN 0 AND 999),
  ADD CONSTRAINT product_main_supplier_fk FOREIGN KEY (tenant_id, main_supplier_id) REFERENCES supplier (tenant_id, id);

-- The foreign key's index (db/CLAUDE.md), partial because most products name none: it serves the foreign key's own check.
CREATE INDEX product_main_supplier_idx ON product (tenant_id, main_supplier_id) WHERE main_supplier_id IS NOT NULL;

CREATE FUNCTION product_origin_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF OLD.origin IS NOT NULL AND NEW.origin IS NULL THEN
    RAISE EXCEPTION 'product %: its origin, once set, is not cleared', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER product_origin_guard_tg BEFORE UPDATE ON product FOR EACH ROW
  WHEN (OLD.origin IS DISTINCT FROM NEW.origin) EXECUTE FUNCTION product_origin_guard();

-- BR-SUP-003: the supplier a product names (at its creation, or when it changes) is ACTIVO.
CREATE FUNCTION product_supplier_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  supplier_status text;
BEGIN
  IF NEW.main_supplier_id IS NOT NULL THEN
    SELECT s.status INTO supplier_status FROM public.supplier s
     WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.main_supplier_id FOR SHARE;
    IF supplier_status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'product %: its main supplier is not ACTIVO', NEW.code USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER product_supplier_insert_tg BEFORE INSERT ON product FOR EACH ROW EXECUTE FUNCTION product_supplier_guard();
CREATE TRIGGER product_supplier_update_tg BEFORE UPDATE ON product FOR EACH ROW
  WHEN (OLD.main_supplier_id IS DISTINCT FROM NEW.main_supplier_id) EXECUTE FUNCTION product_supplier_guard();

GRANT INSERT (origin, main_supplier_id, coverage_days) ON product TO bba_app;
GRANT UPDATE (origin, main_supplier_id, coverage_days) ON product TO bba_app;

-- 4 ---------------------------------------------------------------------------------------------------------------------------------

CREATE TABLE item_code_counter (
  tenant_id   uuid    NOT NULL REFERENCES tenant (id),
  family_id   uuid    NOT NULL,
  last_number integer NOT NULL,
  CONSTRAINT item_code_counter_pk PRIMARY KEY (tenant_id, family_id),
  CONSTRAINT item_code_counter_family_fk FOREIGN KEY (tenant_id, family_id) REFERENCES item_class (tenant_id, id),
  CONSTRAINT item_code_counter_number_ck CHECK (last_number > 0)
);

ALTER TABLE item_code_counter ENABLE ROW LEVEL SECURITY;
ALTER TABLE item_code_counter FORCE ROW LEVEL SECURITY;
CREATE POLICY item_code_counter_tenant ON item_code_counter
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- The counter belongs to a family; it only goes up, by one.
CREATE FUNCTION item_code_counter_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NOT EXISTS (SELECT 1 FROM public.item_class c WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.family_id AND c.level = 2) THEN
      RAISE EXCEPTION 'item_code_counter: % is not a family', NEW.family_id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.last_number <> 1 THEN
      RAISE EXCEPTION 'item_code_counter: a family''s counter starts at 1' USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.tenant_id <> OLD.tenant_id OR NEW.family_id <> OLD.family_id OR NEW.last_number <> OLD.last_number + 1 THEN
    RAISE EXCEPTION 'item_code_counter: only goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER item_code_counter_guard_tg BEFORE INSERT OR UPDATE ON item_code_counter
  FOR EACH ROW EXECUTE FUNCTION item_code_counter_guard();

GRANT SELECT, INSERT ON item_code_counter TO bba_app;
GRANT UPDATE (last_number) ON item_code_counter TO bba_app;
