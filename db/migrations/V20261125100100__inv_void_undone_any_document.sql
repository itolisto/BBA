-- A purchase void is no longer blocked by a later document whose stock there is fully undone, a voided sale as well as a voided
-- purchase. Owning module: inventory. Implements: UC-PAY-004 (step 4, E5; inventory.api.StockEntries.purchaseVoid answers the
-- same), BR-INV-012 as widened by the user on 2026-11-25 (Draft): of the movements of other documents that follow the invoice's
-- first COMPRA at a product and branch, those of a document whose movements there are all undone (as many of its undo kind as of
-- the kind it undoes) no longer block the void; a live sale, a transfer, an opening or a live purchase still does.
--
-- 1. stock_movement_apply: the definition of V20261123150000 with only the "fully undone" condition generalised from
--    SUPPLIER_INVOICE to every document type with an undo kind, one pair per type: SUPPLIER_INVOICE (COMPRA, ANULACION_COMPRA)
--    and SALE (VENTA, ANULACION_VENTA). The SALE branch is dormant until the next migration (inv_sale_kinds) allows the type and
--    its kinds. The comparison of the stock after the exit with the stock before the COMPRA it mirrors is unchanged: a sale and
--    its void in between leave quantity and value as they were (the ANULACION_VENTA returns exactly the VENTA's value), so the
--    comparison still holds.
-- 2. (no table, index or grant changes here: the SALE count is served by stock_movement_sale_idx, created with the kinds in
--    inv_sale_kinds.)
--
-- Redefined in a versioned migration because a trigger depends on it (db/CLAUDE.md, "Migrations"); CREATE OR REPLACE keeps its
-- grants and its trigger. The next migration (inv_sale_kinds) redefines it again on this text, adding the sale's kinds.

CREATE OR REPLACE FUNCTION stock_movement_apply() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p_kind  text;
  b_q     bigint;
  b_v     bigint;
  b_seq   bigint;
  b_date  date;
  undone  bigint;
  first   bigint;
  c       record;
BEGIN
  IF NEW.kind = 'APERTURA' AND current_user = 'bba_app' THEN
    RAISE EXCEPTION 'stock_movement: an opening is not written by the application yet' USING ERRCODE = 'check_violation';
  END IF;
  SELECT kind INTO p_kind FROM public.product WHERE tenant_id = NEW.tenant_id AND id = NEW.product_id FOR NO KEY UPDATE;
  IF p_kind IS DISTINCT FROM 'PRODUCTO' THEN
    RAISE EXCEPTION 'stock_movement: only a PRODUCTO moves stock (BR-INV-003)' USING ERRCODE = 'check_violation';
  END IF;

  SELECT balance_quantity, balance_value, sequence, movement_date INTO b_q, b_v, b_seq, b_date
    FROM public.stock_movement
   WHERE tenant_id = NEW.tenant_id AND product_id = NEW.product_id AND branch_id = NEW.branch_id
   ORDER BY sequence DESC LIMIT 1;
  IF NOT FOUND THEN
    b_q := 0; b_v := 0; b_seq := 0; b_date := NULL;
  END IF;

  IF b_date IS NOT NULL AND NEW.movement_date < b_date THEN
    RAISE EXCEPTION 'stock_movement: dated % before the last movement, % (BR-INV-009)', NEW.movement_date, b_date
      USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.quantity_out > 0 THEN
    IF NEW.quantity_out > b_q THEN
      RAISE EXCEPTION 'stock_movement: % out of % in stock (BR-INV-002)', NEW.quantity_out, b_q USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.kind = 'ANULACION_COMPRA' THEN
      -- BR-INV-012: the COMPRA this exit mirrors is the latest of its invoice at the product and branch that no earlier exit of
      -- the invoice mirrors; after the invoice's first COMPRA there, only movements of the same invoice, or of a document whose
      -- movements there are all undone (a voided supplier invoice or a voided sale), may follow.
      SELECT count(*) INTO undone FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND document_type = 'SUPPLIER_INVOICE' AND document_id = NEW.document_id
         AND product_id = NEW.product_id AND branch_id = NEW.branch_id AND kind = 'ANULACION_COMPRA';
      SELECT sequence, quantity_in, value_in, balance_quantity, balance_value INTO c FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND document_type = 'SUPPLIER_INVOICE' AND document_id = NEW.document_id
         AND product_id = NEW.product_id AND branch_id = NEW.branch_id AND kind = 'COMPRA'
       ORDER BY sequence DESC OFFSET undone LIMIT 1;
      IF NOT FOUND OR c.quantity_in <> NEW.quantity_out THEN
        RAISE EXCEPTION 'stock_movement: an ANULACION_COMPRA mirrors its invoice''s latest COMPRA not yet undone (BR-INV-012)'
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.value_out := c.value_in;
      SELECT min(sequence) INTO first FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND document_type = 'SUPPLIER_INVOICE' AND document_id = NEW.document_id
         AND product_id = NEW.product_id AND branch_id = NEW.branch_id AND kind = 'COMPRA';
      IF EXISTS (SELECT 1 FROM public.stock_movement m
                  WHERE m.tenant_id = NEW.tenant_id AND m.product_id = NEW.product_id AND m.branch_id = NEW.branch_id
                    AND m.sequence > first
                    AND (m.document_type IS DISTINCT FROM 'SUPPLIER_INVOICE' OR m.document_id IS DISTINCT FROM NEW.document_id)
                    -- A document fully undone at the product and branch (as many movements of its undo kind as of the kind it
                    -- undoes) does not block. The undo pairs, one literal branch per document type so each partial index serves
                    -- its count: SUPPLIER_INVOICE COMPRA / ANULACION_COMPRA, SALE VENTA / ANULACION_VENTA (BR-INV-012 as widened
                    -- 2026-11-25). An opening (no document type) and a transfer (no undo kind) still block. IS NOT DISTINCT FROM:
                    -- an opening's NULL type must not make the exception NULL (db-reviewer 2026-11-23, B1).
                    AND NOT ((m.document_type IS NOT DISTINCT FROM 'SUPPLIER_INVOICE'
                              AND (SELECT count(*) FILTER (WHERE x.kind = 'COMPRA') = count(*) FILTER (WHERE x.kind = 'ANULACION_COMPRA')
                                     FROM public.stock_movement x
                                    WHERE x.tenant_id = m.tenant_id AND x.document_type = 'SUPPLIER_INVOICE'
                                      AND x.document_id = m.document_id AND x.product_id = m.product_id
                                      AND x.branch_id = m.branch_id))
                             OR (m.document_type IS NOT DISTINCT FROM 'SALE'
                                 AND (SELECT count(*) FILTER (WHERE x.kind = 'VENTA') = count(*) FILTER (WHERE x.kind = 'ANULACION_VENTA')
                                        FROM public.stock_movement x
                                       WHERE x.tenant_id = m.tenant_id AND x.document_type = 'SALE'
                                         AND x.document_id = m.document_id AND x.product_id = m.product_id
                                         AND x.branch_id = m.branch_id))))
         OR b_q - NEW.quantity_out <> c.balance_quantity - c.quantity_in
         OR b_v - NEW.value_out <> c.balance_value - c.value_in THEN
        RAISE EXCEPTION 'stock_movement: the stock moved since the purchase, so it is not undone (BR-INV-012)'
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      -- The whole value when the outflow empties the stock, otherwise its share at the average cost, half up, in exact numeric.
      NEW.value_out := CASE WHEN NEW.quantity_out = b_q THEN b_v
                            ELSE div(2 * b_v::numeric * NEW.quantity_out + b_q, 2 * b_q::numeric)::bigint END;
    END IF;
    NEW.balance_quantity := b_q - NEW.quantity_out;
    NEW.balance_value := b_v - NEW.value_out;
  ELSE
    NEW.value_out := 0;
    NEW.balance_quantity := b_q + NEW.quantity_in;
    NEW.balance_value := b_v + NEW.value_in;
  END IF;
  NEW.sequence := b_seq + 1;
  RETURN NEW;
END
$$;

-- No grant changes: value_out, the sequence and the balances stay the trigger's.
