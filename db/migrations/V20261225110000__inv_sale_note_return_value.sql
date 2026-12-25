-- The value of a return of sold goods in one place (V344 N-108, T-NOTE stage N2): the formula moves out of the movement trigger into
-- stock_sale_return_value, which the trigger and the preview of a sale's credit note both call, so the previewed cost entry is the
-- posted one. Owning module: inventory. Implements: UC-SAL-070, UC-SAL-035 (their cost), BR-SAL-039, BR-INV-001 as refined. No table,
-- no data and no value changes.
--
-- 1. stock_sale_return_value(tenant, the VENTA, quantity): what is left to return of the VENTA after its returns not undone, and the
--    value of returning quantity of it: its share of the VENTA's value half up, capped at what is left of it, the whole remainder
--    when this return takes the last of it. STABLE, invoker (RLS applies), no lock: a writer holds the product's lock before it
--    calls; a preview holds none and reads as of that moment. No row for an id that is no movement of the tenant.
-- 2. stock_movement_apply, restated whole from V20261213600000 (its newest text) with one change: the DEVOLUCION_VENTA's sums and
--    CASE are now that function's. CREATE OR REPLACE keeps the function's grants.

CREATE FUNCTION stock_sale_return_value(p_tenant uuid, p_venta uuid, p_quantity bigint, OUT remaining bigint, OUT value bigint)
  RETURNS SETOF record
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT (v.quantity_out - r.quantity)::bigint,
         CASE WHEN p_quantity = v.quantity_out - r.quantity THEN v.value_out - r.value
              ELSE least(v.value_out - r.value,
                         div(2 * v.value_out::numeric * p_quantity + v.quantity_out, 2 * v.quantity_out::numeric)::bigint)
         END
    FROM public.stock_movement v
   CROSS JOIN LATERAL (
         SELECT coalesce(sum(x.quantity_in), 0)::bigint AS quantity, coalesce(sum(x.value_in), 0)::bigint AS value
           FROM public.stock_movement x
          WHERE x.tenant_id = v.tenant_id AND x.kind = 'DEVOLUCION_VENTA' AND x.source_movement_id = v.id
            AND NOT EXISTS (SELECT 1 FROM public.stock_movement u
                             WHERE u.tenant_id = x.tenant_id AND u.kind = 'ANULACION_DEVOLUCION_VENTA'
                               AND u.source_movement_id = x.id)) r
   WHERE v.tenant_id = p_tenant AND v.id = p_venta
$$;
REVOKE ALL ON FUNCTION stock_sale_return_value(uuid, uuid, bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION stock_sale_return_value(uuid, uuid, bigint) TO bba_app;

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
  ret_q   bigint;
  ret_v   bigint;
BEGIN
  -- BR-INV-021: the application writes an opening only as a line of an opening load; the owner's seeds keep theirs undocumented.
  IF NEW.kind = 'APERTURA' AND current_user = 'bba_app' AND NEW.document_type IS DISTINCT FROM 'STOCK_OPENING' THEN
    RAISE EXCEPTION 'stock_movement: the application writes an opening only with its load (BR-INV-021)'
      USING ERRCODE = 'check_violation';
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

  -- BR-INV-021: a load's line only where its product has no movement at the branch, a voided load's APERTURA and
  -- ANULACION_APERTURA aside (a load whose movement of the product there has its exit). Under the product's lock above.
  IF NEW.kind = 'APERTURA' AND NEW.document_type = 'STOCK_OPENING' AND EXISTS (
       SELECT 1 FROM public.stock_movement m
        WHERE m.tenant_id = NEW.tenant_id AND m.product_id = NEW.product_id AND m.branch_id = NEW.branch_id
          AND NOT (m.document_type IS NOT DISTINCT FROM 'STOCK_OPENING'
                   AND EXISTS (SELECT 1 FROM public.stock_movement x
                                WHERE x.tenant_id = m.tenant_id AND x.document_type = 'STOCK_OPENING'
                                  AND x.document_id = m.document_id AND x.product_id = m.product_id
                                  AND x.kind = 'ANULACION_APERTURA'))) THEN
    RAISE EXCEPTION 'stock_movement: an opening load''s line needs a product with no movement at the branch (BR-INV-021)'
      USING ERRCODE = 'check_violation';
  END IF;

  -- Slice 16e-a (BR-PUR-024, a-65 b): a cost that arrives after an import file's close changes the stock's value, never its
  -- quantity: a COSTO_POSTERIOR raises the value of the stock on hand (so, with the quantity unchanged, the average cost), and its
  -- ANULACION_COSTO_POSTERIOR takes back what its COSTO_POSTERIOR put in, as BR-INV-012 does for a purchase: the writer's value
  -- is not trusted, the mirrored movement's is taken, and only if nothing but fully undone documents moved the product since and
  -- the stock stands as that movement left it.
  IF NEW.kind = 'COSTO_POSTERIOR' THEN
    IF b_q <= 0 THEN
      RAISE EXCEPTION 'stock_movement: a late cost raises the value of stock on hand, and there is none (BR-PUR-024)'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.value_out := 0;
    NEW.balance_quantity := b_q;
    NEW.balance_value := b_v + NEW.value_in;
    NEW.sequence := b_seq + 1;
    RETURN NEW;
  ELSIF NEW.kind = 'ANULACION_COSTO_POSTERIOR' THEN
    SELECT count(*) INTO undone FROM public.stock_movement
     WHERE tenant_id = NEW.tenant_id AND document_type = 'SUPPLIER_INVOICE' AND document_id = NEW.document_id
       AND product_id = NEW.product_id AND branch_id = NEW.branch_id AND kind = 'ANULACION_COSTO_POSTERIOR';
    SELECT sequence, value_in, balance_quantity, balance_value INTO c FROM public.stock_movement
     WHERE tenant_id = NEW.tenant_id AND document_type = 'SUPPLIER_INVOICE' AND document_id = NEW.document_id
       AND product_id = NEW.product_id AND branch_id = NEW.branch_id AND kind = 'COSTO_POSTERIOR'
     ORDER BY sequence DESC OFFSET undone LIMIT 1;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'stock_movement: an ANULACION_COSTO_POSTERIOR mirrors its invoice''s latest COSTO_POSTERIOR not yet undone (BR-PUR-024)'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.value_in := 0;
    NEW.value_out := c.value_in;
    IF EXISTS (SELECT 1 FROM public.stock_movement m
                WHERE m.tenant_id = NEW.tenant_id AND m.product_id = NEW.product_id AND m.branch_id = NEW.branch_id
                  AND m.sequence > c.sequence
                  AND (m.document_type IS DISTINCT FROM 'SUPPLIER_INVOICE' OR m.document_id IS DISTINCT FROM NEW.document_id)
                  -- The undo pairs of the purchase void's test (BR-INV-012 as widened), the same three: a document fully undone at the
                  -- product and branch does not block; an opening, a transfer and an adjustment still do.
                  AND NOT ((m.document_type IS NOT DISTINCT FROM 'SUPPLIER_INVOICE'
                            AND (SELECT count(*) FILTER (WHERE x.kind = 'COMPRA') = count(*) FILTER (WHERE x.kind = 'ANULACION_COMPRA')
                                        AND count(*) FILTER (WHERE x.kind = 'COSTO_POSTERIOR')
                                            = count(*) FILTER (WHERE x.kind = 'ANULACION_COSTO_POSTERIOR')
                                   FROM public.stock_movement x
                                  WHERE x.tenant_id = m.tenant_id AND x.document_type = 'SUPPLIER_INVOICE'
                                    AND x.document_id = m.document_id AND x.product_id = m.product_id
                                    AND x.branch_id = m.branch_id))
                           OR (m.document_type IS NOT DISTINCT FROM 'SALE'
                               AND (SELECT count(*) FILTER (WHERE x.kind = 'VENTA') = count(*) FILTER (WHERE x.kind = 'ANULACION_VENTA')
                                      FROM public.stock_movement x
                                     WHERE x.tenant_id = m.tenant_id AND x.document_type = 'SALE'
                                       AND x.document_id = m.document_id AND x.product_id = m.product_id
                                       AND x.branch_id = m.branch_id))
                           OR (m.document_type IS NOT DISTINCT FROM 'SUPPLIER_CREDIT_NOTE'
                               AND (SELECT count(*) FILTER (WHERE x.kind = 'DEVOLUCION_COMPRA')
                                           = count(*) FILTER (WHERE x.kind = 'ANULACION_DEVOLUCION_COMPRA')
                                      FROM public.stock_movement x
                                     WHERE x.tenant_id = m.tenant_id AND x.document_type = 'SUPPLIER_CREDIT_NOTE'
                                       AND x.document_id = m.document_id AND x.product_id = m.product_id
                                       AND x.branch_id = m.branch_id))
                           -- Slice 15d stage 3: a sale's credit note whose returns are all undone does not block either.
                           OR (m.document_type IS NOT DISTINCT FROM 'SALE_NOTE'
                               AND (SELECT count(*) FILTER (WHERE x.kind = 'DEVOLUCION_VENTA')
                                           = count(*) FILTER (WHERE x.kind = 'ANULACION_DEVOLUCION_VENTA')
                                      FROM public.stock_movement x
                                     WHERE x.tenant_id = m.tenant_id AND x.document_type = 'SALE_NOTE'
                                       AND x.document_id = m.document_id AND x.product_id = m.product_id
                                       AND x.branch_id = m.branch_id))))
       OR b_q <> c.balance_quantity
       OR b_v - NEW.value_out <> c.balance_value - c.value_in THEN
      RAISE EXCEPTION 'stock_movement: the stock moved since the late cost, so it is not undone (BR-PUR-024, BR-INV-012)'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.balance_quantity := b_q;
    NEW.balance_value := b_v - NEW.value_out;
    NEW.sequence := b_seq + 1;
    RETURN NEW;
  END IF;

  IF NEW.quantity_out > 0 THEN
    IF NEW.quantity_out > b_q THEN
      RAISE EXCEPTION 'stock_movement: % out of % in stock (BR-INV-002)', NEW.quantity_out, b_q USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.kind = 'ANULACION_APERTURA' THEN
      -- BR-INV-022: the APERTURA of its load at the product and branch is the last movement there, and the exit takes out exactly
      -- its quantity and value, whatever the writer sent.
      SELECT kind, document_type, document_id, quantity_in, value_in INTO c FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND product_id = NEW.product_id AND branch_id = NEW.branch_id AND sequence = b_seq;
      IF NOT FOUND OR c.kind <> 'APERTURA' OR c.document_type IS DISTINCT FROM 'STOCK_OPENING'
         OR c.document_id IS DISTINCT FROM NEW.document_id OR c.quantity_in <> NEW.quantity_out THEN
        RAISE EXCEPTION 'stock_movement: an ANULACION_APERTURA mirrors its load''s APERTURA, the last movement there (BR-INV-022)'
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.value_out := c.value_in;
    ELSIF NEW.kind = 'ANULACION_COMPRA' THEN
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
                    -- 2026-11-25). An opening (no document type, or since slice 12f a load's) and a transfer (no undo kind) still
                    -- block. IS NOT DISTINCT FROM: an opening's NULL type must not make the exception NULL (db-reviewer 2026-11-23,
                    -- B1).
                    AND NOT ((m.document_type IS NOT DISTINCT FROM 'SUPPLIER_INVOICE'
                              AND (SELECT count(*) FILTER (WHERE x.kind = 'COMPRA') = count(*) FILTER (WHERE x.kind = 'ANULACION_COMPRA')
                                          -- Slice 16e-a: a late cost's value is stock too, so a document with COSTO_POSTERIOR undone by as
                                          -- many ANULACION_COSTO_POSTERIOR is undone, and one with any not undone is not (0 = 0 above).
                                          AND count(*) FILTER (WHERE x.kind = 'COSTO_POSTERIOR')
                                              = count(*) FILTER (WHERE x.kind = 'ANULACION_COSTO_POSTERIOR')
                                     FROM public.stock_movement x
                                    WHERE x.tenant_id = m.tenant_id AND x.document_type = 'SUPPLIER_INVOICE'
                                      AND x.document_id = m.document_id AND x.product_id = m.product_id
                                      AND x.branch_id = m.branch_id))
                             OR (m.document_type IS NOT DISTINCT FROM 'SALE'
                                 AND (SELECT count(*) FILTER (WHERE x.kind = 'VENTA') = count(*) FILTER (WHERE x.kind = 'ANULACION_VENTA')
                                        FROM public.stock_movement x
                                       WHERE x.tenant_id = m.tenant_id AND x.document_type = 'SALE'
                                         AND x.document_id = m.document_id AND x.product_id = m.product_id
                                         AND x.branch_id = m.branch_id))
                             -- Slice 14d-1: a supplier's credit note whose returns are all undone (as many ANULACION_DEVOLUCION_COMPRA as
                             -- DEVOLUCION_COMPRA) does not block either; stock_movement_credit_note_idx serves this count.
                             OR (m.document_type IS NOT DISTINCT FROM 'SUPPLIER_CREDIT_NOTE'
                                 AND (SELECT count(*) FILTER (WHERE x.kind = 'DEVOLUCION_COMPRA')
                                             = count(*) FILTER (WHERE x.kind = 'ANULACION_DEVOLUCION_COMPRA')
                                        FROM public.stock_movement x
                                       WHERE x.tenant_id = m.tenant_id AND x.document_type = 'SUPPLIER_CREDIT_NOTE'
                                         AND x.document_id = m.document_id AND x.product_id = m.product_id
                                         AND x.branch_id = m.branch_id))
                             -- Slice 15d stage 3: a sale's credit note whose returns are all undone (as many ANULACION_DEVOLUCION_VENTA
                             -- as DEVOLUCION_VENTA) does not block either; stock_movement_sale_note_idx serves this count.
                             OR (m.document_type IS NOT DISTINCT FROM 'SALE_NOTE'
                                 AND (SELECT count(*) FILTER (WHERE x.kind = 'DEVOLUCION_VENTA')
                                             = count(*) FILTER (WHERE x.kind = 'ANULACION_DEVOLUCION_VENTA')
                                        FROM public.stock_movement x
                                       WHERE x.tenant_id = m.tenant_id AND x.document_type = 'SALE_NOTE'
                                         AND x.document_id = m.document_id AND x.product_id = m.product_id
                                         AND x.branch_id = m.branch_id))))
         OR b_q - NEW.quantity_out <> c.balance_quantity - c.quantity_in
         OR b_v - NEW.value_out <> c.balance_value - c.value_in THEN
        RAISE EXCEPTION 'stock_movement: the stock moved since the purchase, so it is not undone (BR-INV-012)'
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NEW.kind = 'DEVOLUCION_COMPRA' THEN
      -- BR-INV-001 as refined by 14d-1 (BR-PAY-049, c-107 b): a return to the supplier leaves at the cost its COMPRA came in at, not
      -- the average. source_movement_id names that COMPRA (the same product and branch, its invoice not voided); the returns of it
      -- not yet undone, with this one, stay within its quantity; the value is its share half up, capped at what is left of it, and
      -- the whole remainder when this return takes the last of it, so the returns of a COMPRA never value more than it did. The
      -- writer cannot choose it. The stock must hold the value: below it, or a return that empties the stock and leaves value
      -- behind (a quantity of 0 with a value), is refused.
      SELECT kind, product_id, branch_id, document_type, document_id, quantity_in, value_in INTO c FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND id = NEW.source_movement_id;
      IF NOT FOUND OR c.kind <> 'COMPRA' OR c.product_id <> NEW.product_id OR c.branch_id <> NEW.branch_id
         OR c.document_type IS DISTINCT FROM 'SUPPLIER_INVOICE' THEN
        RAISE EXCEPTION 'stock_movement: a DEVOLUCION_COMPRA names a COMPRA of the same product and branch (BR-INV-001, BR-PAY-049)'
          USING ERRCODE = 'check_violation';
      END IF;
      IF EXISTS (SELECT 1 FROM public.stock_movement u
                  WHERE u.tenant_id = NEW.tenant_id AND u.document_type = 'SUPPLIER_INVOICE' AND u.document_id = c.document_id
                    AND u.product_id = NEW.product_id AND u.branch_id = NEW.branch_id AND u.kind = 'ANULACION_COMPRA') THEN
        RAISE EXCEPTION 'stock_movement: a COMPRA of a voided invoice is not returned (BR-PAY-049)' USING ERRCODE = 'check_violation';
      END IF;
      SELECT coalesce(sum(r.quantity_out), 0), coalesce(sum(r.value_out), 0) INTO ret_q, ret_v FROM public.stock_movement r
       WHERE r.tenant_id = NEW.tenant_id AND r.kind = 'DEVOLUCION_COMPRA' AND r.source_movement_id = NEW.source_movement_id
         AND NOT EXISTS (SELECT 1 FROM public.stock_movement u
                          WHERE u.tenant_id = r.tenant_id AND u.kind = 'ANULACION_DEVOLUCION_COMPRA' AND u.source_movement_id = r.id);
      IF NEW.quantity_out > c.quantity_in - ret_q THEN
        RAISE EXCEPTION 'stock_movement: the returns of a COMPRA stay within its quantity (BR-PAY-049)' USING ERRCODE = 'check_violation';
      END IF;
      NEW.value_out := CASE WHEN NEW.quantity_out = c.quantity_in - ret_q THEN c.value_in - ret_v
                            ELSE least(c.value_in - ret_v,
                                       div(2 * c.value_in::numeric * NEW.quantity_out + c.quantity_in, 2 * c.quantity_in::numeric)::bigint)
                       END;
      IF NEW.value_out > b_v OR (NEW.quantity_out = b_q AND NEW.value_out <> b_v) THEN
        RAISE EXCEPTION 'stock_movement: the stock holds % in value, which the return of % does not fit (BR-INV-001, BR-PAY-049)',
          b_v, NEW.value_out USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NEW.kind = 'ANULACION_DEVOLUCION_VENTA' THEN
      -- Slice 15d stage 3 (BR-SAL-043, BR-INV-001): takes back one return of its sale note, named by source_movement_id (a second
      -- undo of it is refused by stock_movement_sale_return_undo_uq): the return's quantity leaves at the value it came in at,
      -- whatever the writer sent. The stock must hold the value: below it, or an exit that empties the stock and leaves value
      -- behind, is refused (the quantity above is refused as BR-INV-002 first: the goods were sold since).
      SELECT kind, product_id, branch_id, document_id, quantity_in, value_in INTO c FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND id = NEW.source_movement_id;
      IF NOT FOUND OR c.kind <> 'DEVOLUCION_VENTA' OR c.product_id <> NEW.product_id OR c.branch_id <> NEW.branch_id
         OR c.document_id IS DISTINCT FROM NEW.document_id OR c.quantity_in <> NEW.quantity_out THEN
        RAISE EXCEPTION 'stock_movement: an ANULACION_DEVOLUCION_VENTA mirrors a DEVOLUCION_VENTA of its sale note (BR-SAL-043)'
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.value_out := c.value_in;
      IF NEW.value_out > b_v OR (NEW.quantity_out = b_q AND NEW.value_out <> b_v) THEN
        RAISE EXCEPTION 'stock_movement: the stock holds % in value, which taking back the return of % does not fit (BR-SAL-043)',
          b_v, NEW.value_out USING ERRCODE = 'check_violation';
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
      -- Slice 15d stage 3 (BR-SAL-039): a sale whose goods a credit note returned, and the return stands, is not undone whole (the
      -- sales' own guard refuses its void while a note stands; this keeps the stock right whoever writes it).
      IF EXISTS (SELECT 1 FROM public.stock_movement v
                   JOIN public.stock_movement r ON r.tenant_id = v.tenant_id AND r.source_movement_id = v.id AND r.kind = 'DEVOLUCION_VENTA'
                  WHERE v.tenant_id = NEW.tenant_id AND v.document_type = 'SALE' AND v.document_id = NEW.document_id
                    AND v.product_id = NEW.product_id AND v.branch_id = NEW.branch_id AND v.kind = 'VENTA'
                    AND NOT EXISTS (SELECT 1 FROM public.stock_movement u
                                     WHERE u.tenant_id = r.tenant_id AND u.kind = 'ANULACION_DEVOLUCION_VENTA'
                                       AND u.source_movement_id = r.id)) THEN
        RAISE EXCEPTION 'stock_movement: a sale whose goods a credit note returned is not undone while the return stands (BR-SAL-039)'
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.value_in := c.value_out;
    END IF;
    IF NEW.kind = 'DEVOLUCION_VENTA' THEN
      -- Slice 15d stage 3 (BR-SAL-039, c-99 b): a return of sold goods comes back at the cost its VENTA left with, not the average.
      -- source_movement_id names that VENTA (the same product and branch, its sale not voided); the returns of it not yet undone, with
      -- this one, stay within its quantity; the value is its share half up, capped at what is left of it, and the whole remainder
      -- when this return takes the last of it, so the returns of a VENTA never value more than it did. The writer cannot choose it.
      SELECT kind, product_id, branch_id, document_type, document_id, quantity_out, value_out INTO c FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND id = NEW.source_movement_id;
      IF NOT FOUND OR c.kind <> 'VENTA' OR c.product_id <> NEW.product_id OR c.branch_id <> NEW.branch_id
         OR c.document_type IS DISTINCT FROM 'SALE' THEN
        RAISE EXCEPTION 'stock_movement: a DEVOLUCION_VENTA names a VENTA of the same product and branch (BR-SAL-039, BR-INV-001)'
          USING ERRCODE = 'check_violation';
      END IF;
      IF EXISTS (SELECT 1 FROM public.stock_movement u
                  WHERE u.tenant_id = NEW.tenant_id AND u.document_type = 'SALE' AND u.document_id = c.document_id
                    AND u.product_id = NEW.product_id AND u.branch_id = NEW.branch_id AND u.kind = 'ANULACION_VENTA') THEN
        RAISE EXCEPTION 'stock_movement: a VENTA of a voided sale is not returned (BR-SAL-039)' USING ERRCODE = 'check_violation';
      END IF;
      -- V344 N-108: what is left of the VENTA and this return's value come from stock_sale_return_value, which the note's preview
      -- reads too (UC-SAL-070), so the cost shown before an authorisation is the cost posted by it.
      SELECT f.remaining, f.value INTO c FROM public.stock_sale_return_value(NEW.tenant_id, NEW.source_movement_id, NEW.quantity_in) f;
      IF NEW.quantity_in > c.remaining THEN
        RAISE EXCEPTION 'stock_movement: the returns of a VENTA stay within its quantity (BR-SAL-039)' USING ERRCODE = 'check_violation';
      END IF;
      NEW.value_in := c.value;
    END IF;
    IF NEW.kind = 'ANULACION_DEVOLUCION_COMPRA' THEN
      -- Slice 14d-1: gives back one return of its credit note, named by source_movement_id (a second undo of it is refused by
      -- stock_movement_return_undo_uq); the return's quantity and value come back, whatever the writer sent.
      SELECT kind, product_id, branch_id, document_id, quantity_out, value_out INTO c FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND id = NEW.source_movement_id;
      IF NOT FOUND OR c.kind <> 'DEVOLUCION_COMPRA' OR c.product_id <> NEW.product_id OR c.branch_id <> NEW.branch_id
         OR c.document_id IS DISTINCT FROM NEW.document_id OR c.quantity_out <> NEW.quantity_in THEN
        RAISE EXCEPTION 'stock_movement: an ANULACION_DEVOLUCION_COMPRA mirrors a DEVOLUCION_COMPRA of its credit note (BR-PAY-049)'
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
