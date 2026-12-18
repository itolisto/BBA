-- The order's budget columns, V270 T-BUD B3 (the user's approved T-BUD list, 2026-12-14; ADR-0029 open point 1 (a)). Owning module:
-- purchasing. Implements BR-PUR-026 (an order's optional business line and each GASTO or ACTIVO_FIJO line's account), BR-PUR-027 (the
-- cell of a line), BR-AST-007 as revised (an order's asset line names the class's asset account); UC-PUR-002, UC-PUR-003, UC-PUR-004,
-- UC-PUR-010, UC-PUR-011, UC-PAY-003 as revised.
--
-- 1. purchase_order.business_line_id: nullable, the order's own business line (composite foreign key, partial index); an order saved
--    before keeps it null. The order's frozen-content guards already compare every column but their own list (to_jsonb), so it is
--    frozen once the order leaves BORRADOR and for an approved order's revision, as cost_center_id is: no guard changes for it.
-- 2. purchase_order_line.account_id and purchase_order_revision_line.account_id: nullable, composite foreign key to account, partial
--    index; `kind <> 'INVENTARIO' OR account_id IS NULL` (an inventory line posts to its item's account, BR-INV-015). Existing rows
--    stay null; that a GASTO or ACTIVO_FIJO line saved from now on names one, and that it is an account BR-PAY-009 / the class's asset
--    account accepts, is the application's check (PUR_LINE_ACCOUNT_REQUIRED, PUR_LINE_ACCOUNT_NOT_ALLOWED): an order approved before
--    cannot be given one.
-- 3. The three functions that prove an approved order's lines are its approved revision's compare the account as well, restated whole
--    from their live text (V20261207235100, never restated since): purchase_order_line_guard (the INSERT of a new line of an
--    approved order must equal the revision's line; the UPDATE branch already compares every column but quantity and price by to_jsonb),
--    purchase_order_revision_applied (the order's lines and the revision's lines are the same set) and purchase_order_revision_check
--    (a revision keeps every line of the order, with its account).
-- 4. Grants: the column lists of V20261123120100, V20261207234200 and V20261207235100 are extended by the new columns only.
--
-- Reads and writes: purchasing's own tables; the foreign keys name business_line (org, ADR-0015) and account (ledger). No seed or demo
-- data here. Indexes: each foreign key's (db/CLAUDE.md, "Indexes"), partial because most rows are null for years (every order saved
-- before); they serve the delete checks of a business line or an account and UC-PUR-033's and the reports' joins, not a list.

-- ---- 1, 2 ----------------------------------------------------------------------------------------------------------------------

ALTER TABLE purchase_order
  ADD COLUMN business_line_id uuid,
  ADD CONSTRAINT purchase_order_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id);
CREATE INDEX purchase_order_business_line_idx ON purchase_order (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;

ALTER TABLE purchase_order_line
  ADD COLUMN account_id uuid,
  ADD CONSTRAINT purchase_order_line_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id),
  ADD CONSTRAINT purchase_order_line_account_kind_ck CHECK (kind <> 'INVENTARIO' OR account_id IS NULL);
CREATE INDEX purchase_order_line_account_idx ON purchase_order_line (tenant_id, account_id) WHERE account_id IS NOT NULL;

ALTER TABLE purchase_order_revision_line
  ADD COLUMN account_id uuid,
  ADD CONSTRAINT purchase_order_revision_line_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id),
  ADD CONSTRAINT purchase_order_revision_line_account_kind_ck CHECK (kind <> 'INVENTARIO' OR account_id IS NULL);
CREATE INDEX purchase_order_revision_line_account_idx ON purchase_order_revision_line (tenant_id, account_id) WHERE account_id IS NOT NULL;

-- ---- 3 -------------------------------------------------------------------------------------------------------------------------

-- V20261207235100's text (section 7) with account_id in the line's compared content.
CREATE OR REPLACE FUNCTION purchase_order_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  o       record;
  x       record;
  posted  numeric;
BEGIN
  SELECT status, revision_no INTO o FROM public.purchase_order
   WHERE tenant_id = CASE TG_OP WHEN 'DELETE' THEN OLD.tenant_id ELSE NEW.tenant_id END
     AND id = CASE TG_OP WHEN 'DELETE' THEN OLD.order_id ELSE NEW.order_id END
   FOR SHARE;
  IF o.status = 'BORRADOR' THEN
    IF TG_OP = 'UPDATE' THEN
      RAISE EXCEPTION 'purchase_order_line: a line is never changed; the lines are replaced' USING ERRCODE = 'check_violation';
    END IF;
    RETURN CASE TG_OP WHEN 'DELETE' THEN OLD ELSE NEW END;
  END IF;
  IF TG_OP = 'DELETE' OR o.status IS DISTINCT FROM 'APROBADA' AND o.status IS DISTINCT FROM 'FACTURADA_PARCIAL'
     AND o.status IS DISTINCT FROM 'FACTURADA' THEN
    RAISE EXCEPTION 'purchase_order_line: the lines of a % order never change (BR-PUR-002)', coalesce(o.status, 'missing')
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PUR-010: the line of the approved revision the order now is, as it stands there.
  SELECT rl.kind, rl.product_id, rl.description, rl.presentation, rl.factor, rl.quantity, rl.unit_price, rl.account_id INTO x
    FROM public.purchase_order_revision rv
    JOIN public.purchase_order_revision_line rl ON rl.tenant_id = rv.tenant_id AND rl.revision_id = rv.id AND rl.line_no = NEW.line_no
   WHERE rv.tenant_id = NEW.tenant_id AND rv.order_id = NEW.order_id AND rv.revision_no = o.revision_no AND rv.status = 'APROBADA';
  IF NOT FOUND OR (NEW.kind, NEW.product_id, NEW.description, NEW.presentation, NEW.factor, NEW.quantity, NEW.unit_price, NEW.account_id)
                  IS DISTINCT FROM (x.kind, x.product_id, x.description, x.presentation, x.factor, x.quantity, x.unit_price, x.account_id) THEN
    RAISE EXCEPTION 'purchase_order_line %: an approved order''s line changes only to its approved revision''s (BR-PUR-010)', NEW.line_no
      USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'UPDATE' THEN
    IF (to_jsonb(NEW) - ARRAY['quantity', 'unit_price', 'amount', 'presentation_quantity'])
       IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['quantity', 'unit_price', 'amount', 'presentation_quantity']) THEN
      RAISE EXCEPTION 'purchase_order_line %: a revision changes a line''s quantity and price only (BR-PUR-010)', NEW.line_no
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.quantity <> OLD.quantity THEN
      SELECT coalesce(sum(l.quantity), 0) INTO posted
        FROM public.supplier_invoice_line l
        JOIN public.supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id AND i.status = 'CONTABILIZADA'
       WHERE l.tenant_id = NEW.tenant_id AND l.purchase_order_id = NEW.order_id AND l.order_line_no = NEW.line_no;
      IF NEW.quantity < posted THEN
        RAISE EXCEPTION 'purchase_order_line %: % is below the % its posted invoices bill (BR-PUR-010)', NEW.line_no, NEW.quantity, posted
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- V20261207235100's text (section 5) with account_id in the compared content of the order's lines and the revision's.
CREATE OR REPLACE FUNCTION purchase_order_revision_applied(p_tenant uuid, p_order uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  o  record;
  v  record;
BEGIN
  SELECT number, revision_no, total, line_count, quote_reference INTO o FROM public.purchase_order
   WHERE tenant_id = p_tenant AND id = p_order;
  IF o.revision_no = 0 THEN
    RETURN;
  END IF;
  SELECT id, status, total, line_count, quote_reference INTO v FROM public.purchase_order_revision
   WHERE tenant_id = p_tenant AND order_id = p_order AND revision_no = o.revision_no;
  IF v.status IS DISTINCT FROM 'APROBADA' OR v.total <> o.total OR v.line_count <> o.line_count
     OR v.quote_reference IS DISTINCT FROM o.quote_reference
     OR EXISTS (
          (SELECT line_no, kind, product_id, description, presentation, factor, quantity, unit_price, account_id
             FROM public.purchase_order_line WHERE tenant_id = p_tenant AND order_id = p_order
           EXCEPT
           SELECT line_no, kind, product_id, description, presentation, factor, quantity, unit_price, account_id
             FROM public.purchase_order_revision_line WHERE tenant_id = p_tenant AND revision_id = v.id)
          UNION ALL
          (SELECT line_no, kind, product_id, description, presentation, factor, quantity, unit_price, account_id
             FROM public.purchase_order_revision_line WHERE tenant_id = p_tenant AND revision_id = v.id
           EXCEPT
           SELECT line_no, kind, product_id, description, presentation, factor, quantity, unit_price, account_id
             FROM public.purchase_order_line WHERE tenant_id = p_tenant AND order_id = p_order)) THEN
    RAISE EXCEPTION 'purchase_order %: its content is not its approved revision %''s (BR-PUR-010)', o.number, o.revision_no
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.purchase_order_billing_agrees(p_tenant, p_order);
END
$$;

-- V20261207235100's text (section 5) with the account in what a revision keeps of each order line.
CREATE OR REPLACE FUNCTION purchase_order_revision_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_id   uuid;
  v      record;
  n      integer;
  s      numeric;
  hi     integer;
BEGIN
  -- Each table's row has only its own key: the revision's id, or the line's revision.
  IF TG_TABLE_NAME = 'purchase_order_revision' THEN
    v_id := NEW.id;
  ELSE
    v_id := NEW.revision_id;
  END IF;
  SELECT id, order_id, revision_no, status, current_round_id, total, line_count INTO v FROM public.purchase_order_revision
   WHERE tenant_id = NEW.tenant_id AND id = v_id;
  IF v.status = 'PENDIENTE_REVISION' AND v.current_round_id IS NULL THEN
    RAISE EXCEPTION 'purchase_order_revision %: a pending revision names its round', v.revision_no USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    -- Its lines, numbered 1 to line_count, sum to its total (BR-PUR-006), and at its proposal they keep each of the order's lines
    -- with its kind, product, description, presentation and factor (BR-PUR-010: a revision never removes a line nor changes what
    -- it buys), with that line's quantity and price as they stood; a new line has none.
    SELECT count(*), sum(amount), max(line_no) INTO n, s, hi
      FROM public.purchase_order_revision_line WHERE tenant_id = NEW.tenant_id AND revision_id = v.id;
    IF n <> v.line_count OR hi IS DISTINCT FROM v.line_count::integer OR s IS DISTINCT FROM v.total::numeric THEN
      RAISE EXCEPTION 'purchase_order_revision %: total % and % lines, but the lines are % of % (BR-PUR-006)', v.revision_no, v.total,
        v.line_count, n, s USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.purchase_order_line ol
                 LEFT JOIN public.purchase_order_revision_line rl
                   ON rl.tenant_id = ol.tenant_id AND rl.revision_id = v.id AND rl.line_no = ol.line_no
                WHERE ol.tenant_id = NEW.tenant_id AND ol.order_id = v.order_id
                  AND (rl.line_no IS NULL
                       OR (rl.kind, rl.product_id, rl.description, rl.presentation, rl.factor, rl.quantity_before, rl.unit_price_before, rl.account_id)
                          IS DISTINCT FROM (ol.kind, ol.product_id, ol.description, ol.presentation, ol.factor, ol.quantity, ol.unit_price, ol.account_id)))
       OR EXISTS (SELECT 1 FROM public.purchase_order_revision_line rl
                   WHERE rl.tenant_id = NEW.tenant_id AND rl.revision_id = v.id AND rl.quantity_before IS NOT NULL
                     AND NOT EXISTS (SELECT 1 FROM public.purchase_order_line ol
                                      WHERE ol.tenant_id = rl.tenant_id AND ol.order_id = v.order_id AND ol.line_no = rl.line_no)) THEN
      RAISE EXCEPTION 'purchase_order_revision %: it keeps every line of the order and what each buys (BR-PUR-010)', v.revision_no
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF TG_TABLE_NAME = 'purchase_order_revision' AND NEW.status = 'APROBADA' AND OLD.status IS DISTINCT FROM 'APROBADA' THEN
    -- Approved and applied in one transaction: the order steps up to it.
    IF NOT EXISTS (SELECT 1 FROM public.purchase_order
                    WHERE tenant_id = NEW.tenant_id AND id = v.order_id AND revision_no = v.revision_no) THEN
      RAISE EXCEPTION 'purchase_order_revision %: approved and applied to its order together (BR-PUR-010)', v.revision_no
        USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.purchase_order_revision_applied(NEW.tenant_id, v.order_id);
  END IF;
  RETURN NULL;
END
$$;

-- ---- 4 -------------------------------------------------------------------------------------------------------------------------

GRANT INSERT (business_line_id) ON purchase_order TO bba_app;
GRANT UPDATE (business_line_id) ON purchase_order TO bba_app;
GRANT INSERT (account_id) ON purchase_order_line TO bba_app;
GRANT INSERT (account_id) ON purchase_order_revision_line TO bba_app;
