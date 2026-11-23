-- The stock of supplier invoices: a purchase brings stock in, its void takes exactly that out. Owning module: inventory.
-- Implements: UC-PAY-003 (step 11, inventory.api.StockEntries.purchaseIn), UC-PAY-004 (step 4, StockEntries.purchaseVoid),
-- UC-INV-003 (the kardex lists the new kinds); BR-INV-011 (a purchase enters on its recording date at its base), BR-INV-012 (its
-- void takes out the quantity and value it put in, only while no other document moved the product at the branch since),
-- BR-INV-009 (unchanged: never before the last movement).
--
-- 1. Kinds COMPRA (an inflow) and ANULACION_COMPRA (an outflow), the document type SUPPLIER_INVOICE, which names exactly those two
--    kinds (and STOCK_TRANSFER exactly the two transfer kinds). stock_movement_document_uq stays scoped to transfers: an invoice
--    may have several lines of one product.
-- 2. stock_movement_apply: an ANULACION_COMPRA mirrors the latest COMPRA of its invoice at the product and branch that no
--    earlier ANULACION_COMPRA of the invoice mirrors (so two lines of one product leave in the reverse order of their entries):
--    it must have that COMPRA's quantity, and it takes that COMPRA's value as its value_out, not the average cost. It is refused
--    when no such COMPRA is left, when a movement of another document follows the invoice's first COMPRA there, or when the stock
--    after it would differ from the stock before the COMPRA it mirrors. The value stays the trigger's: the application still
--    cannot name value_out. The trigger reads only stock_movement and product: whether the invoice exists and is voided is the
--    purchasing check's (stock_movement_supplier_invoice_tg, migration pay_supplier_invoice).
-- 3. (none: no grant changes)
-- 4. An index on a supplier invoice's movements: the trigger's pairing, StockEntries.purchaseVoid and the purchasing check.
--
-- The ALTERs lock stock_movement until the migration commits; the checks are added NOT VALID and validated (every row is an
-- APERTURA or a transfer's and passes; validation reads the table without RLS).

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_kind_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_kind_ck
  CHECK (kind IN ('APERTURA', 'TRASPASO_SALIDA', 'TRASPASO_ENTRADA', 'COMPRA', 'ANULACION_COMPRA')) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_kind_ck;

ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_document_type_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_document_type_ck
  CHECK (document_type IN ('STOCK_TRANSFER', 'SUPPLIER_INVOICE')) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_document_type_ck;

ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_kind_direction_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_kind_direction_ck
  CHECK ((kind IN ('APERTURA', 'TRASPASO_ENTRADA', 'COMPRA')) = (quantity_in > 0)) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_kind_direction_ck;

-- Each document type names its own kinds (an opening has no document: stock_movement_document_ck).
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_document_kind_ck CHECK (
  document_type IS NULL
  OR (document_type = 'STOCK_TRANSFER' AND kind IN ('TRASPASO_SALIDA', 'TRASPASO_ENTRADA'))
  OR (document_type = 'SUPPLIER_INVOICE' AND kind IN ('COMPRA', 'ANULACION_COMPRA'))
) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_document_kind_ck;

-- 4 ---------------------------------------------------------------------------------------------------------------
-- A supplier invoice's movements of one product and branch in sequence order (the pairing below, the void's check under the
-- product's lock in StockEntries, the purchasing agreement check).
CREATE INDEX stock_movement_supplier_invoice_idx ON stock_movement (tenant_id, document_id, product_id, branch_id, sequence)
  WHERE document_type = 'SUPPLIER_INVOICE';

-- 2 ---------------------------------------------------------------------------------------------------------------
-- The definition of V20261121120100 with the ANULACION_COMPRA branch (BR-INV-012). Redefined in a versioned migration because a
-- trigger depends on it (db/CLAUDE.md, "Migrations").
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
      -- the invoice mirrors; only movements of the same invoice may follow the invoice's first COMPRA there.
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
      IF EXISTS (SELECT 1 FROM public.stock_movement
                  WHERE tenant_id = NEW.tenant_id AND product_id = NEW.product_id AND branch_id = NEW.branch_id
                    AND sequence > first
                    AND (document_type IS DISTINCT FROM 'SUPPLIER_INVOICE' OR document_id IS DISTINCT FROM NEW.document_id))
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
