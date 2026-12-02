-- A product named by a sale line keeps its kind. Owning module: sales (its own lines). Implements: UC-INV-005 E7 as revised by
-- slice 12a (stage 2b); BR-INV-010 (a product's kind changes only while it has no history).
--
-- A trigger on a lower module's table that names an upper module's table (db/CLAUDE.md, "Tenancy and data types", the nineteenth);
-- the purchasing half is V20261202100000 and inventory's own V20261202100200, applied last.
--
-- The guard first takes the product `FOR UPDATE`, which waits for an in-flight sale line's foreign-key `KEY SHARE`, so it then
-- sees the line and holds for a direct SQL change too (db-reviewer 2026-12-02, W1). Besides, in the application's lock order:
-- UC-INV-005 locks the product `FOR UPDATE`, which waits for the `KEY SHARE` lock of an in-flight sale line's foreign key; a sale
-- holds each SERVICIO it names `FOR SHARE` from the moment it reads its kind (`inventory.api.Products.shareServices`), and each
-- PRODUCTO `FOR NO KEY UPDATE` through `inventory.api.StockEntries.saleOut`, which checks the kind again under that lock. The
-- sale's own deferred check (`sale_lines_agree`, BR-INV-003) still refuses a line whose kind is not its product's at commit.
--
-- The read uses `sale_line_product_idx` `(tenant_id, product_id)`, one probe. No new table, column, index or grant; the function
-- is security invoker (the application role reads `sale_line`).

CREATE FUNCTION product_sale_history_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM 1 FROM public.product p WHERE p.tenant_id = OLD.tenant_id AND p.id = OLD.id FOR UPDATE;
  IF EXISTS (SELECT 1 FROM public.sale_line l WHERE l.tenant_id = OLD.tenant_id AND l.product_id = OLD.id) THEN
    RAISE EXCEPTION 'product %: a product with sale lines keeps its kind (BR-INV-010)', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER product_sale_history_tg BEFORE UPDATE ON product FOR EACH ROW
  WHEN (OLD.kind IS DISTINCT FROM NEW.kind) EXECUTE FUNCTION product_sale_history_guard();
