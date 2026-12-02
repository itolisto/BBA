-- The class, the accounts and the default business line of a product. Owning module: inventory. Implements: UC-INV-001, UC-INV-002,
-- UC-INV-004 and UC-INV-005 as revised by slice 12a (stage 2a); BR-INV-014 (a product sits on no node or on one active node of any
-- level when it chooses it; the class changes at any time), BR-INV-015 (a product may name an inventory, a sales and a cost account and
-- a default business line; a SERVICIO names no inventory and no cost account). The nature and the holds of an account are checked by
-- the service (`ItemAccountRules`); the database guards of the controlled accounts are stage 3. The kind change (BR-INV-010 as
-- revised) is stage 2b: `product_guard` still refuses any change of the kind here.
--
-- `product.class_id` exists since V20261201140000; this migration grants it and guards it. Only a newly chosen class is checked:
-- a product keeps a class that was deactivated after it chose it (BR-INV-014). The node is locked FOR SHARE, so it is not deactivated
-- while a product is choosing it.
--
-- Standard columns: unchanged (product carries them). No seed data here.

ALTER TABLE product
  ADD COLUMN inventory_account_id uuid,
  ADD COLUMN sales_account_id     uuid,
  ADD COLUMN cost_account_id      uuid,
  ADD COLUMN business_line_id     uuid;

ALTER TABLE product
  ADD CONSTRAINT product_inventory_account_fk FOREIGN KEY (tenant_id, inventory_account_id) REFERENCES account (tenant_id, id),
  ADD CONSTRAINT product_sales_account_fk FOREIGN KEY (tenant_id, sales_account_id) REFERENCES account (tenant_id, id),
  ADD CONSTRAINT product_cost_account_fk FOREIGN KEY (tenant_id, cost_account_id) REFERENCES account (tenant_id, id),
  ADD CONSTRAINT product_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  -- BR-INV-015: a service holds no stock, so it names no inventory account and no cost of sales.
  ADD CONSTRAINT product_service_accounts_ck CHECK (kind = 'PRODUCTO' OR (inventory_account_id IS NULL AND cost_account_id IS NULL));

-- The foreign keys' indexes (db/CLAUDE.md), partial because most products name none: "which products name this account or this
-- business line?", the stage 3 guard on `account` and UC-COA-007 E6 as widened; they also serve the foreign keys' own checks.
CREATE INDEX product_inventory_account_idx ON product (tenant_id, inventory_account_id) WHERE inventory_account_id IS NOT NULL;
CREATE INDEX product_sales_account_idx ON product (tenant_id, sales_account_id) WHERE sales_account_id IS NOT NULL;
CREATE INDEX product_cost_account_idx ON product (tenant_id, cost_account_id) WHERE cost_account_id IS NOT NULL;
CREATE INDEX product_business_line_idx ON product (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;

-- BR-INV-014: the class a product chooses (at its creation, or when it changes) is an active node.
CREATE FUNCTION product_class_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  node_active boolean;
BEGIN
  IF NEW.class_id IS NOT NULL THEN
    SELECT c.active INTO node_active FROM public.item_class c WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.class_id FOR SHARE;
    IF node_active IS DISTINCT FROM true THEN
      RAISE EXCEPTION 'product %: its class is not an active node', NEW.code USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER product_class_insert_tg BEFORE INSERT ON product FOR EACH ROW EXECUTE FUNCTION product_class_guard();
CREATE TRIGGER product_class_update_tg BEFORE UPDATE ON product FOR EACH ROW
  WHEN (OLD.class_id IS DISTINCT FROM NEW.class_id) EXECUTE FUNCTION product_class_guard();

GRANT INSERT (class_id, inventory_account_id, sales_account_id, cost_account_id, business_line_id) ON product TO bba_app;
GRANT UPDATE (class_id, inventory_account_id, sales_account_id, cost_account_id, business_line_id) ON product TO bba_app;
