-- A sale's cost entry credits each line's cost to its product's fixed inventory account. Owning module: sales. Implements:
-- BR-SAL-015 and BR-INV-015 as revised with slice 12b (2026-12-02, review 4j); UC-SAL-003 as revised by slice 12b.
--
-- A new deferred constraint trigger on sales' own `sale_line`, `AFTER INSERT` only: a line is written once with its sale, so the
-- check runs for the sales issued from slice 12b on and never again (a sale issued before credited one summed line to the INVENTORY
-- role's account, and its void or rejection must not be refused for that; the existing `sale_entry_agrees` still proves the cost
-- entry's total). At commit, for a PRODUCTO line with a cost above 0 that is the r-th such line in line order, line 2r of the cost
-- entry credits that cost on the account fixed on its product (read through inventory's `product_inventory_account`,
-- V20261203100000; this migration never reads `product`), and line 2r - 1 debits the same amount (BR-SAL-015: one pair per line, in line order; the cost account of that debit is the
-- application's, not proven here).
-- Reads: `sale` by primary key, its `sale_line` rows by primary key prefix (at most 50), two `journal_entry_line` rows by
-- `journal_entry_line_entry_uq`. No new table, column or index; EXECUTE on the check of one line to the application role (the trigger runs it as the
-- writer).

-- The check of one line, callable alone so a test can break it (TC-SAL-003-32).
CREATE FUNCTION sale_line_inventory_agrees(p_tenant uuid, p_sale uuid, p_line smallint) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  x  record;
  r  integer;
BEGIN
  SELECT * INTO x FROM public.sale_line WHERE tenant_id = p_tenant AND sale_id = p_sale AND line_no = p_line;
  IF NOT FOUND OR x.product_kind <> 'PRODUCTO' OR x.cost = 0 THEN
    RETURN;
  END IF;
  SELECT count(*) INTO r FROM public.sale_line y
   WHERE y.tenant_id = p_tenant AND y.sale_id = p_sale AND y.cost > 0 AND y.line_no <= x.line_no;
  IF NOT EXISTS (
       SELECT 1 FROM public.sale s
         JOIN public.journal_entry_line d ON d.tenant_id = s.tenant_id AND d.entry_id = s.cost_entry_id AND d.line_no = 2 * r - 1
         JOIN public.journal_entry_line c ON c.tenant_id = s.tenant_id AND c.entry_id = s.cost_entry_id AND c.line_no = 2 * r
        WHERE s.tenant_id = p_tenant AND s.id = p_sale
          AND d.debit = x.cost AND d.credit = 0 AND c.credit = x.cost AND c.debit = 0
          AND c.account_id = public.product_inventory_account(p_tenant, x.product_id)) THEN
    RAISE EXCEPTION 'sale_line % of %: its cost is debited and credited to its product''s fixed inventory account in the cost entry (BR-SAL-015, BR-INV-015)',
      x.line_no, p_sale USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION sale_line_inventory_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.sale_line_inventory_agrees(NEW.tenant_id, NEW.sale_id, NEW.line_no);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER sale_line_inventory_tg
  AFTER INSERT ON sale_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sale_line_inventory_check();

GRANT EXECUTE ON FUNCTION sale_line_inventory_agrees(uuid, uuid, smallint) TO bba_app;
