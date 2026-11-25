-- The stock of sale invoices: a sale takes stock out on the day it is issued, its void or rejection returns exactly that.
-- Owning module: inventory. Implements: UC-SAL-003 (step 10, inventory.api.StockEntries.saleOut), UC-SAL-003 A2 and UC-SAL-004
-- (step 6, StockEntries.saleReturn), UC-INV-003 (the kardex lists the new kinds), UC-INV-007 (the book counts them at their
-- date); BR-INV-013 (a VENTA dated the business date of the issue at the average cost; an ANULACION_VENTA dated the business date
-- of the void or rejection, of exactly the VENTA's quantity and value), BR-INV-001, BR-INV-002, BR-INV-003, BR-INV-009 (unchanged).
--
-- 1. Kinds VENTA (an outflow) and ANULACION_VENTA (an inflow), the document type SALE, which names exactly those two kinds.
--    stock_movement_document_uq stays scoped to transfers: a sale may have several lines of one product.
-- 2. stock_movement_apply: the definition of V20261125100100 (inv_void_undone_any_document, whose SALE undo pair becomes live
--    here) with the ANULACION_VENTA branch: it mirrors the latest VENTA of its sale at the product and branch that no earlier
--    ANULACION_VENTA of the sale mirrors, must have that VENTA's quantity, and takes that VENTA's value_out as its value_in, not
--    what the writer sent. The trigger reads only stock_movement and product: whether the sale exists and is annulled is the
--    sales check's (stock_movement_sale_tg, migration sal_sale).
-- 3. (none: no grant changes; value_in stays insertable, and the trigger overwrites it on a return.)
-- 4. An index on a sale's movements: the trigger's pairing, the fully-undone count of a purchase void, StockEntries.saleReturn and
--    the sales check.
--
-- The ALTERs lock stock_movement until the migration commits; the checks are added NOT VALID and validated (every row is an
-- APERTURA, a transfer's or a purchase's and passes; validation reads the table without RLS).

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_kind_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_kind_ck
  CHECK (kind IN ('APERTURA', 'TRASPASO_SALIDA', 'TRASPASO_ENTRADA', 'COMPRA', 'ANULACION_COMPRA', 'VENTA', 'ANULACION_VENTA'))
  NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_kind_ck;

ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_document_type_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_document_type_ck
  CHECK (document_type IN ('STOCK_TRANSFER', 'SUPPLIER_INVOICE', 'SALE')) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_document_type_ck;

ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_kind_direction_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_kind_direction_ck
  CHECK ((kind IN ('APERTURA', 'TRASPASO_ENTRADA', 'COMPRA', 'ANULACION_VENTA')) = (quantity_in > 0)) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_kind_direction_ck;

-- Each document type names its own kinds (an opening has no document: stock_movement_document_ck).
ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_document_kind_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_document_kind_ck CHECK (
  document_type IS NULL
  OR (document_type = 'STOCK_TRANSFER' AND kind IN ('TRASPASO_SALIDA', 'TRASPASO_ENTRADA'))
  OR (document_type = 'SUPPLIER_INVOICE' AND kind IN ('COMPRA', 'ANULACION_COMPRA'))
  OR (document_type = 'SALE' AND kind IN ('VENTA', 'ANULACION_VENTA'))
) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_document_kind_ck;

-- 4 ---------------------------------------------------------------------------------------------------------------
-- A sale's movements of one product and branch in sequence order (the pairing below, the fully-undone count of a purchase void,
-- the return in StockEntries, the sales agreement check).
CREATE INDEX stock_movement_sale_idx ON stock_movement (tenant_id, document_id, product_id, branch_id, sequence)
  WHERE document_type = 'SALE';

-- 2 ---------------------------------------------------------------------------------------------------------------
-- The definition of V20261125100100 with the ANULACION_VENTA branch (BR-INV-013). Redefined in a versioned migration because a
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
    IF NEW.kind = 'ANULACION_VENTA' THEN
      -- BR-INV-013: the VENTA this return mirrors is the latest of its sale at the product and branch that no earlier return of
      -- the sale mirrors (so two lines of one product come back in the reverse order of their exits); the return has that
      -- VENTA's quantity and takes its value as value_in, whatever the writer sent: the application cannot choose it.
      SELECT count(*) INTO undone FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND document_type = 'SALE' AND document_id = NEW.document_id
         AND product_id = NEW.product_id AND branch_id = NEW.branch_id AND kind = 'ANULACION_VENTA';
      SELECT sequence, quantity_out, value_out INTO c FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND document_type = 'SALE' AND document_id = NEW.document_id
         AND product_id = NEW.product_id AND branch_id = NEW.branch_id AND kind = 'VENTA'
       ORDER BY sequence DESC OFFSET undone LIMIT 1;
      IF NOT FOUND OR c.quantity_out <> NEW.quantity_in THEN
        RAISE EXCEPTION 'stock_movement: an ANULACION_VENTA mirrors its sale''s latest VENTA not yet returned (BR-INV-013)'
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.value_in := c.value_out;
    END IF;
    NEW.value_out := 0;
    NEW.balance_quantity := b_q + NEW.quantity_in;
    NEW.balance_value := b_v + NEW.value_in;
  END IF;
  NEW.sequence := b_seq + 1;
  RETURN NEW;
END
$$;

-- No grant changes: value_out, the sequence and the balances stay the trigger's, and so does a return's value_in.
