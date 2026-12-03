-- A supplier invoice's INVENTARIO line debits its product's fixed inventory account. Owning module: purchasing. Implements: BR-PAY-012
-- and BR-INV-015 as revised with slice 12b (2026-12-02, review 4j); UC-PAY-003 as revised by slice 12b.
--
-- A new deferred constraint trigger on purchasing's own `supplier_invoice_line`, `AFTER INSERT` only: a line is written once with
-- its invoice, so the check runs for the invoices recorded from slice 12b on and never again; an invoice recorded before debited
-- the INVENTORY role's account of its day, which a role changed since would no longer match, and its void or its payments must not
-- be refused for that (the existing checks, which do run on those, are unchanged). At commit, the entry line of the line's number
-- (each invoice line is its entry's line of the same number, BR-PAY-012) debits the line's base on the account fixed on its product,
-- read through inventory's `product_inventory_account` (V20261203100000; this migration never reads `product` itself). Reads:
-- `supplier_invoice` by primary key, `journal_entry_line` by `journal_entry_line_entry_uq` `(tenant_id, entry_id, line_no)`,
-- `product` by primary key. No new table, column or index; EXECUTE on
-- the check of one line to the application role (the trigger runs it as the writer).

-- The check of one line, callable alone so a test can break it (TC-PAY-003-37).
CREATE FUNCTION supplier_invoice_line_inventory_agrees(p_tenant uuid, p_invoice uuid, p_line smallint) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  x  record;
BEGIN
  SELECT * INTO x FROM public.supplier_invoice_line WHERE tenant_id = p_tenant AND invoice_id = p_invoice AND line_no = p_line;
  IF NOT FOUND OR x.kind <> 'INVENTARIO' THEN
    RETURN;
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.supplier_invoice i
         JOIN public.journal_entry_line l ON l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id AND l.line_no = x.line_no
        WHERE i.tenant_id = p_tenant AND i.id = p_invoice
          AND l.debit = x.base AND l.credit = 0
          AND l.account_id = public.product_inventory_account(p_tenant, x.product_id)) THEN
    RAISE EXCEPTION 'supplier_invoice_line % of %: an inventory line debits its base on its product''s fixed inventory account (BR-PAY-012, BR-INV-015)',
      x.line_no, p_invoice USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION supplier_invoice_line_inventory_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.supplier_invoice_line_inventory_agrees(NEW.tenant_id, NEW.invoice_id, NEW.line_no);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER supplier_invoice_line_inventory_tg
  AFTER INSERT ON supplier_invoice_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION supplier_invoice_line_inventory_check();

GRANT EXECUTE ON FUNCTION supplier_invoice_line_inventory_agrees(uuid, uuid, smallint) TO bba_app;
