-- A cost that arrives after an import file's close: the invoice, its split and its proofs. Owning module: purchasing.
-- Implements: BR-PUR-024 (slice 16e-a, gap G-31; the list `16-v231.md`, a-65 recommendation b, c-37 a; provisional until the
-- accountant answers a-65), UC-PAY-003 as revised (the file may be CERRADO for a cost document), UC-PAY-004 as revised (that
-- document's void), BR-PUR-019 (the close's agreement leaves it out), BR-PUR-022. After V20261213300000__inv_late_cost_stock (the
-- stock side: the two late-cost movements). Nothing registered by V20261212000000 is restated.
--
-- 1. supplier_invoice.late_cost: a document of the file's supplier, in dollars, whose lines are all import cost rubros (never
--    MERCADERIA), recorded on a CERRADO file at the file's branch. Written at the insert only (the guard freezes every column no
--    transition names). The close is never changed (c-37 a): the document is not among the close's figures.
-- 2. import_late_cost: the document's split, one row per line of the file (written with the document, never changed). share is the
--    document's costs spread over the file's lines by each line's base as BR-PUR-020 does; on_hand the quantity in stock at the file's
--    branch as the document posts, proved at the insert under the product's lock; stock_part the part of the share that the stock
--    still holds, the lesser of on_hand and the line's imported quantity over that quantity, half up; sold_part the rest.
-- 3. import_late_cost_agrees (deferred): the rows are the file's lines, their shares the allocation recomputed here, their stock
--    parts the formula; the document's COSTO_POSTERIOR movements are the rows with a stock part, one each, at the document's branch
--    and stock date, over exactly the quantity on hand the row says; a voided document has the mirror ANULACION_COSTO_POSTERIOR of
--    each, dated its void's business date, and a live one none. By the document's own trigger (once, on its insert and each update),
--    by the movements' (per row, and the whole unless the document was written in the same transaction) and by the rows'.
-- 4. supplier_invoice_import_agrees (restated from V20261212065000): the file is CERRADO exactly when the document is a late cost,
--    which has its branch and cost lines only. supplier_invoice_import_void (restated from V20261213020000): a late cost's void is
--    allowed on the closed file (the invoice of an open file keeps its rule: never voided once the file leaves ABIERTO).
-- 5. supplier_invoice_posting_agrees (restated from V20261212030100): a late cost's debit lines are its split's. import_file_close_agrees
--    (restated from V20261213020000): the live invoices it sums are those of the close, not the late costs.
--
-- Restated functions are CREATE OR REPLACE with their triggers and grants kept. RLS and FORCE on the new table; the application role
-- reads it and inserts its columns, nothing else.

-- ---- 1. the marker ---------------------------------------------------------------------------------------------------------------

ALTER TABLE supplier_invoice
  ADD COLUMN late_cost boolean NOT NULL DEFAULT false,
  ADD CONSTRAINT supplier_invoice_late_cost_ck CHECK (
    NOT late_cost OR (import_file_id IS NOT NULL AND currency = 'USD' AND status IN ('CONTABILIZADA', 'ANULADA')));
GRANT INSERT (late_cost) ON supplier_invoice TO bba_app;

-- ---- 2. the split ----------------------------------------------------------------------------------------------------------------

CREATE TABLE import_late_cost (
  tenant_id    uuid        NOT NULL REFERENCES tenant (id),
  invoice_id   uuid        NOT NULL,
  file_id      uuid        NOT NULL,
  line_no      integer     NOT NULL,
  product_id   uuid        NOT NULL,
  share        bigint      NOT NULL CONSTRAINT import_late_cost_share_ck CHECK (share BETWEEN 0 AND 1000000000000),
  on_hand      bigint      NOT NULL CONSTRAINT import_late_cost_on_hand_ck CHECK (on_hand BETWEEN 0 AND 1000000000000),
  stock_part   bigint      NOT NULL CONSTRAINT import_late_cost_stock_part_ck CHECK (stock_part >= 0),
  sold_part    bigint      NOT NULL CONSTRAINT import_late_cost_sold_part_ck CHECK (sold_part >= 0),
  created_at   timestamptz NOT NULL DEFAULT now(),
  created_by   uuid        NOT NULL,
  CONSTRAINT import_late_cost_pk PRIMARY KEY (tenant_id, invoice_id, line_no),
  CONSTRAINT import_late_cost_parts_ck CHECK (share = stock_part + sold_part),
  -- Nothing on hand takes no part of the cost (stock_balance_empty_ck: a value needs a quantity).
  CONSTRAINT import_late_cost_empty_ck CHECK (on_hand > 0 OR stock_part = 0),
  CONSTRAINT import_late_cost_invoice_fk FOREIGN KEY (tenant_id, invoice_id) REFERENCES supplier_invoice (tenant_id, id),
  CONSTRAINT import_late_cost_line_fk FOREIGN KEY (tenant_id, file_id, line_no) REFERENCES import_file_line (tenant_id, file_id, line_no),
  CONSTRAINT import_late_cost_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);

-- The foreign keys of the file's line and of the product (the invoice's is the primary key's).
CREATE INDEX import_late_cost_line_idx ON import_late_cost (tenant_id, file_id, line_no);
CREATE INDEX import_late_cost_product_idx ON import_late_cost (tenant_id, product_id);

CREATE FUNCTION import_late_cost_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i   record;
  l   record;
  q   bigint;
BEGIN
  IF TG_OP <> 'INSERT' THEN
    RAISE EXCEPTION 'import_late_cost: a split is written once with its document and never changed (BR-PUR-024)'
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, late_cost, status, import_file_id, branch_id INTO i
    FROM public.supplier_invoice WHERE tenant_id = NEW.tenant_id AND id = NEW.invoice_id;
  IF NOT FOUND OR NOT i.late_cost OR i.status <> 'CONTABILIZADA' OR i.import_file_id IS DISTINCT FROM NEW.file_id THEN
    RAISE EXCEPTION 'import_late_cost: a split belongs to a posted cost document of its file, after the close (BR-PUR-024)'
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT product_id INTO l FROM public.import_file_line WHERE tenant_id = NEW.tenant_id AND file_id = NEW.file_id AND line_no = NEW.line_no;
  IF NOT FOUND OR l.product_id <> NEW.product_id THEN
    RAISE EXCEPTION 'supplier_invoice %: a split row is one line of the file, of its product (BR-PUR-024)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- The quantity on hand as the document posts: the product locked as every stock writer locks it, then read at the document's
  -- branch (a product with no movement there has none). Rows with no movement could never be proved later.
  PERFORM 1 FROM public.product p WHERE p.tenant_id = NEW.tenant_id AND p.id = NEW.product_id FOR NO KEY UPDATE;
  SELECT coalesce((SELECT b.quantity FROM public.stock_balance b
                    WHERE b.tenant_id = NEW.tenant_id AND b.product_id = NEW.product_id AND b.branch_id = i.branch_id), 0) INTO q;
  IF q <> NEW.on_hand THEN
    RAISE EXCEPTION 'supplier_invoice %: a split row''s on-hand quantity is the stock at the file''s branch as the document posts (BR-PUR-024)',
      i.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER import_late_cost_guard_tg BEFORE INSERT OR UPDATE ON import_late_cost
  FOR EACH ROW EXECUTE FUNCTION import_late_cost_guard();
CREATE TRIGGER import_late_cost_no_delete_tg BEFORE DELETE ON import_late_cost FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER import_late_cost_no_truncate_tg BEFORE TRUNCATE ON import_late_cost FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE import_late_cost ENABLE ROW LEVEL SECURITY;
ALTER TABLE import_late_cost FORCE ROW LEVEL SECURITY;
CREATE POLICY import_late_cost_isolation ON import_late_cost
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
GRANT SELECT ON import_late_cost TO bba_app;
GRANT INSERT (tenant_id, invoice_id, file_id, line_no, product_id, share, on_hand, stock_part, sold_part, created_at, created_by)
  ON import_late_cost TO bba_app;

-- ---- 3. the agreement --------------------------------------------------------------------------------------------------------------

CREATE FUNCTION import_late_cost_agrees(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i      record;
  f      record;
  n      integer;
  costs  bigint;
BEGIN
  SELECT * INTO i FROM public.supplier_invoice WHERE tenant_id = p_tenant AND id = p_invoice;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_invoice %: a late cost''s split or movement needs its document (BR-PUR-024)', p_invoice
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT i.late_cost THEN
    IF EXISTS (SELECT 1 FROM public.import_late_cost r WHERE r.tenant_id = p_tenant AND r.invoice_id = p_invoice)
       OR EXISTS (SELECT 1 FROM public.stock_movement m WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE'
                   AND m.document_id = p_invoice AND m.kind IN ('COSTO_POSTERIOR', 'ANULACION_COSTO_POSTERIOR')) THEN
      RAISE EXCEPTION 'supplier_invoice %: only a cost after the close has a split and late-cost movements (BR-PUR-024)', i.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  SELECT * INTO f FROM public.import_file WHERE tenant_id = p_tenant AND id = i.import_file_id;
  IF NOT FOUND OR f.status <> 'CERRADO' OR f.branch_id <> i.branch_id OR f.supplier_id <> i.supplier_id THEN
    RAISE EXCEPTION 'supplier_invoice %: a cost after the close is of a closed file''s supplier, at its branch (BR-PUR-024)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT coalesce(sum(l.base), 0) INTO costs FROM public.supplier_invoice_line l
   WHERE l.tenant_id = p_tenant AND l.invoice_id = p_invoice;
  IF costs <= 0 OR EXISTS (SELECT 1 FROM public.supplier_invoice_line l
                            WHERE l.tenant_id = p_tenant AND l.invoice_id = p_invoice
                              AND (l.kind <> 'IMPORTACION' OR l.rubro IS NULL OR l.rubro = 'MERCADERIA')) THEN
    RAISE EXCEPTION 'supplier_invoice %: a cost after the close has import cost lines only, never merchandise (BR-PUR-024)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) INTO n FROM public.import_file_line l WHERE l.tenant_id = p_tenant AND l.file_id = f.id;
  IF (SELECT count(*) FROM public.import_late_cost r WHERE r.tenant_id = p_tenant AND r.invoice_id = p_invoice) <> n THEN
    RAISE EXCEPTION 'supplier_invoice %: its split has one row for each line of the file (BR-PUR-024)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PUR-020's allocation of the costs by each line's base (floor first, the remaining cents to the largest remainders, ties to the
  -- lower line), then each share's on-hand part by the quantity in stock against the quantity the close brought, half up.
  IF EXISTS (
       WITH t AS (SELECT l.line_no, l.product_id, l.base_gtq AS b, l.quantity AS q FROM public.import_file_line l
                   WHERE l.tenant_id = p_tenant AND l.file_id = f.id),
            s AS (SELECT sum(b)::numeric AS total FROM t),
            k AS (SELECT t.*, floor(costs::numeric * t.b / s.total) AS fl, mod(costs::numeric * t.b, s.total) AS rem FROM t, s),
            ranked AS (SELECT k.*, row_number() OVER (ORDER BY k.rem DESC, k.line_no) AS rn,
                              costs::numeric - sum(k.fl) OVER () AS leftover FROM k),
            want AS (SELECT ranked.line_no, ranked.product_id, ranked.q,
                            (ranked.fl + CASE WHEN ranked.rn <= ranked.leftover THEN 1 ELSE 0 END)::bigint AS share FROM ranked)
       SELECT 1 FROM want
         LEFT JOIN public.import_late_cost r ON r.tenant_id = p_tenant AND r.invoice_id = p_invoice AND r.line_no = want.line_no
        WHERE r.line_no IS NULL OR r.file_id <> f.id OR r.product_id <> want.product_id OR r.share <> want.share
           OR r.stock_part <> div(2 * r.share::numeric * least(r.on_hand, want.q) + want.q, 2 * want.q::numeric)::bigint) THEN
    RAISE EXCEPTION 'supplier_invoice %: its split is the costs allocated by each line''s base, and each share''s on-hand part by the quantity in stock (BR-PUR-020, BR-PUR-024)',
      i.number USING ERRCODE = 'check_violation';
  END IF;
  -- The stock: each row with an on-hand part has one COSTO_POSTERIOR of that value at the document's branch and stock date, dated and
  -- numbered as the document, over exactly the quantity the row says; nothing else of the two kinds is the document's.
  IF EXISTS (
       (SELECT r.product_id, r.stock_part FROM public.import_late_cost r
         WHERE r.tenant_id = p_tenant AND r.invoice_id = p_invoice AND r.stock_part > 0
        EXCEPT ALL
        SELECT m.product_id, m.value_in FROM public.stock_movement m
         WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = p_invoice AND m.kind = 'COSTO_POSTERIOR')
       UNION ALL
       (SELECT m.product_id, m.value_in FROM public.stock_movement m
         WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = p_invoice AND m.kind = 'COSTO_POSTERIOR'
        EXCEPT ALL
        SELECT r.product_id, r.stock_part FROM public.import_late_cost r
         WHERE r.tenant_id = p_tenant AND r.invoice_id = p_invoice AND r.stock_part > 0))
     OR EXISTS (
       SELECT 1 FROM public.stock_movement m
        WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = p_invoice
          AND m.kind IN ('COSTO_POSTERIOR', 'ANULACION_COSTO_POSTERIOR')
          AND (m.branch_id <> i.branch_id OR m.document_number <> i.number
               OR (m.kind = 'COSTO_POSTERIOR'
                   AND (m.movement_date <> i.stock_date
                        OR NOT EXISTS (SELECT 1 FROM public.import_late_cost r
                                        WHERE r.tenant_id = p_tenant AND r.invoice_id = p_invoice AND r.product_id = m.product_id
                                          AND r.on_hand = m.balance_quantity AND r.stock_part = m.value_in)))
               OR (m.kind = 'ANULACION_COSTO_POSTERIOR'
                   AND (i.status <> 'ANULADA' OR m.movement_date <> (i.voided_at AT TIME ZONE 'America/Guatemala')::date)))) THEN
    RAISE EXCEPTION 'supplier_invoice %: each on-hand part of its split has its COSTO_POSTERIOR at the file''s branch and the stock date, over the quantity the split says (BR-PUR-024)',
      i.number USING ERRCODE = 'check_violation';
  END IF;
  -- A voided document took each late cost back, value for value; a live one took none.
  IF EXISTS (
       (SELECT m.product_id, m.value_in FROM public.stock_movement m
         WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = p_invoice
           AND m.kind = 'COSTO_POSTERIOR' AND i.status = 'ANULADA'
        EXCEPT ALL
        SELECT m.product_id, m.value_out FROM public.stock_movement m
         WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = p_invoice
           AND m.kind = 'ANULACION_COSTO_POSTERIOR')
       UNION ALL
       (SELECT m.product_id, m.value_out FROM public.stock_movement m
         WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = p_invoice
           AND m.kind = 'ANULACION_COSTO_POSTERIOR'
        EXCEPT ALL
        SELECT m.product_id, m.value_in FROM public.stock_movement m
         WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = p_invoice
           AND m.kind = 'COSTO_POSTERIOR' AND i.status = 'ANULADA')) THEN
    RAISE EXCEPTION 'supplier_invoice %: a voided cost after the close takes each late cost back, a live one takes none (BR-PUR-024)',
      i.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION import_late_cost_invoice_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.import_late_cost_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER import_late_cost_invoice_tg
  AFTER INSERT OR UPDATE ON supplier_invoice DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.late_cost) EXECUTE FUNCTION import_late_cost_invoice_check();

-- The document written in this very transaction is proved whole by its own trigger once, so a 500-row split is not 500 whole checks
-- (slice 12f's finding); a row or a movement written alone, in another transaction than its document's last write, proves it again.
CREATE FUNCTION import_late_cost_row_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  d  uuid;
BEGIN
  IF TG_TABLE_NAME = 'stock_movement' THEN
    d := NEW.document_id;
    -- One row, one lookup: the movement is of one row of its document's split, with the row's figures.
    IF NOT EXISTS (
         SELECT 1 FROM public.supplier_invoice i
           JOIN public.import_late_cost r ON r.tenant_id = i.tenant_id AND r.invoice_id = i.id
          WHERE i.tenant_id = NEW.tenant_id AND i.id = d AND i.late_cost AND r.product_id = NEW.product_id
            AND i.branch_id = NEW.branch_id AND i.number = NEW.document_number
            AND ((NEW.kind = 'COSTO_POSTERIOR' AND i.status = 'CONTABILIZADA' AND i.stock_date = NEW.movement_date
                  AND r.stock_part = NEW.value_in AND r.on_hand = NEW.balance_quantity)
              OR (NEW.kind = 'ANULACION_COSTO_POSTERIOR' AND i.status = 'ANULADA' AND r.stock_part = NEW.value_out
                  AND NEW.movement_date = (i.voided_at AT TIME ZONE 'America/Guatemala')::date))) THEN
      RAISE EXCEPTION 'stock_movement %: a late-cost movement is one row of its cost document''s split, at its branch, date and figures (BR-PUR-024)',
        NEW.id USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    d := NEW.invoice_id;
  END IF;
  IF EXISTS (SELECT 1 FROM public.supplier_invoice i WHERE i.tenant_id = NEW.tenant_id AND i.id = d
                AND i.xmin = pg_current_xact_id()::xid) THEN
    RETURN NULL;
  END IF;
  PERFORM public.import_late_cost_agrees(NEW.tenant_id, d);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER import_late_cost_row_tg
  AFTER INSERT ON import_late_cost DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION import_late_cost_row_check();
CREATE CONSTRAINT TRIGGER stock_movement_late_cost_tg
  AFTER INSERT ON stock_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'SUPPLIER_INVOICE' AND NEW.kind IN ('COSTO_POSTERIOR', 'ANULACION_COSTO_POSTERIOR'))
  EXECUTE FUNCTION import_late_cost_row_check();

-- ---- 4. the invoice's file, and the void ---------------------------------------------------------------------------------------------

-- Restated from V20261212065000__pur_import_file.sql (its newest text) with the late cost: the file is CERRADO exactly when the document
-- is one, which is at the file's branch and bills no merchandise.
CREATE OR REPLACE FUNCTION supplier_invoice_import_agrees() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f  record;
BEGIN
  -- FOR SHARE: a cancel or a DUCA's void that has not committed is waited for, and their own checks then see this invoice.
  SELECT * INTO f FROM public.import_file WHERE tenant_id = NEW.tenant_id AND id = NEW.import_file_id FOR SHARE;
  IF NOT FOUND OR f.supplier_id <> NEW.supplier_id OR f.currency <> NEW.currency
     OR f.status <> (CASE WHEN NEW.late_cost THEN 'CERRADO' ELSE 'ABIERTO' END) THEN
    RAISE EXCEPTION 'supplier_invoice %: its import file is open, or closed for a cost after the close, of its supplier and in its currency (BR-PUR-022, BR-PUR-024)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.late_cost AND (NEW.branch_id <> f.branch_id OR EXISTS (
       SELECT 1 FROM public.supplier_invoice_line l
        WHERE l.tenant_id = NEW.tenant_id AND l.invoice_id = NEW.id AND (l.kind <> 'IMPORTACION' OR l.rubro IS NULL OR l.rubro = 'MERCADERIA'))) THEN
    RAISE EXCEPTION 'supplier_invoice %: a cost after the close is at the file''s branch and bills import costs only (BR-PUR-024)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- a-64 a: merchandise is billed at the file's rate, fixed by its DUCA first; and only the file's own products.
  IF EXISTS (SELECT 1 FROM public.supplier_invoice_line l
              WHERE l.tenant_id = NEW.tenant_id AND l.invoice_id = NEW.id AND l.rubro = 'MERCADERIA')
     AND f.rate IS NULL THEN
    RAISE EXCEPTION 'supplier_invoice %: merchandise is recorded after the file''s DUCA fixes its rate (BR-PUR-022)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.supplier_invoice_line l
              WHERE l.tenant_id = NEW.tenant_id AND l.invoice_id = NEW.id AND l.rubro = 'MERCADERIA'
                AND NOT EXISTS (SELECT 1 FROM public.import_file_line x
                                 WHERE x.tenant_id = l.tenant_id AND x.file_id = NEW.import_file_id AND x.product_id = l.product_id)) THEN
    RAISE EXCEPTION 'supplier_invoice %: its merchandise lines name products of the file (BR-PUR-022)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

-- Restated from V20261213020000__pur_import_close.sql (its only text): a cost after the close is voided on the closed file; the
-- invoices of the close itself stay while their file is not open (c-37 a).
CREATE OR REPLACE FUNCTION supplier_invoice_import_void() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f  record;
BEGIN
  -- No lock here: the close takes the file, then the invoices FOR SHARE, which already blocks this update (one lock order).
  SELECT status, number INTO f FROM public.import_file WHERE tenant_id = NEW.tenant_id AND id = NEW.import_file_id;
  IF f.status IS DISTINCT FROM (CASE WHEN NEW.late_cost THEN 'CERRADO' ELSE 'ABIERTO' END) THEN
    RAISE EXCEPTION 'supplier_invoice %: its import file % is not open, so the invoice stays (BR-PUR-019, c-37 a); only a cost after the close is voided on a closed file (BR-PUR-024)',
      NEW.number, f.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- 5. the posting's and the close's proofs -------------------------------------------------------------------------------------------

-- Restated from V20261212030100__pay_foreign_invoice.sql (its newest text), with the late cost's debit lines.
CREATE OR REPLACE FUNCTION supplier_invoice_posting_agrees(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i      record;
  n      smallint;
  a      uuid;
  d      record;
  bad    boolean;
BEGIN
  SELECT si.number, si.purchase_order_id, si.current_round_id, r.status AS round_status, si.idp, si.entry_id, si.late_cost,
         si.branch_id INTO i
    FROM public.supplier_invoice si
    LEFT JOIN public.approval_round r ON r.tenant_id = si.tenant_id AND r.id = si.current_round_id
   WHERE si.tenant_id = p_tenant AND si.id = p_invoice;
  -- BR-TAX-030 (slice 17-rest stage 5, provisional): an invoice with IDP posts it as one debit to the account the role FUEL_IDP
  -- names as it posts, and its entry credits nothing to that account. Proved at the posting only: a later change of the role
  -- (UC-COA-007) never makes a posted invoice unvoidable.
  IF i.idp > 0 THEN
    SELECT sa.account_id INTO a FROM public.system_account sa WHERE sa.tenant_id = p_tenant AND sa.role = 'FUEL_IDP';
    SELECT coalesce(sum(l.debit), 0) AS debit, coalesce(sum(l.credit), 0) AS credit INTO d
      FROM public.journal_entry_line l WHERE l.tenant_id = p_tenant AND l.entry_id = i.entry_id AND l.account_id = a;
    IF a IS NULL OR d.debit <> i.idp OR d.credit <> 0 THEN
      RAISE EXCEPTION 'supplier_invoice %: its IDP of % is debited to the account of the role FUEL_IDP, and nothing is credited to it (BR-TAX-030)',
        i.number, i.idp USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  -- Slice 16b (BR-PUR-016): the import lines' base is debited, whole, to the account the role ADVANCES names as the invoice
  -- posts (a-52 a: 112040105), and nothing is credited to it (an invoice with import lines applies no advance, BR-PAY-032). Proved
  -- at the posting only, so a later change of the role never blocks a void.
  -- Slice 16e-a (BR-PUR-024, a-65 b): a cost after an import file's close debits no import cost account: its entry's debit lines are
  -- its split's, each product's on-hand part on the product's fixed inventory account and the part already sold, in one line, on the
  -- account the role COST_OF_SALES names as the invoice posts, all with the invoice's branch (the file's). Proved at the posting only,
  -- so a later change of the role never blocks a void.
  IF i.late_cost THEN
    SELECT sa.account_id INTO a FROM public.system_account sa WHERE sa.tenant_id = p_tenant AND sa.role = 'COST_OF_SALES';
    WITH expected AS (
           SELECT public.product_inventory_account(p_tenant, r.product_id) AS account_id, r.stock_part AS debit
             FROM public.import_late_cost r WHERE r.tenant_id = p_tenant AND r.invoice_id = p_invoice AND r.stock_part > 0
           UNION ALL
           SELECT a, sum(r.sold_part)::bigint FROM public.import_late_cost r WHERE r.tenant_id = p_tenant AND r.invoice_id = p_invoice
            HAVING sum(r.sold_part) > 0),
         actual AS (
           SELECT l.account_id, l.debit FROM public.journal_entry_line l
            WHERE l.tenant_id = p_tenant AND l.entry_id = i.entry_id AND l.debit > 0 AND l.branch_id IS NOT DISTINCT FROM i.branch_id)
    SELECT EXISTS (SELECT 1 FROM (SELECT account_id, debit FROM expected EXCEPT ALL SELECT account_id, debit FROM actual) missing)
        OR EXISTS (SELECT 1 FROM (SELECT account_id, debit FROM actual EXCEPT ALL SELECT account_id, debit FROM expected) extra)
      INTO bad;
    IF (a IS NULL AND EXISTS (SELECT 1 FROM public.import_late_cost r WHERE r.tenant_id = p_tenant AND r.invoice_id = p_invoice AND r.sold_part > 0))
       OR bad OR EXISTS (SELECT 1 FROM public.journal_entry_line l
                                    WHERE l.tenant_id = p_tenant AND l.entry_id = i.entry_id AND l.debit > 0 AND l.branch_id IS DISTINCT FROM i.branch_id) THEN
      RAISE EXCEPTION 'supplier_invoice %: a cost after the file''s close debits each product''s on-hand part to its inventory account and the sold part to the account of the role COST_OF_SALES, as its split says (BR-PUR-024)',
        i.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF EXISTS (SELECT 1 FROM public.supplier_invoice_line WHERE tenant_id = p_tenant AND invoice_id = p_invoice AND kind = 'IMPORTACION') THEN
    SELECT sa.account_id INTO a FROM public.system_account sa WHERE sa.tenant_id = p_tenant AND sa.role = 'ADVANCES';
    SELECT coalesce(sum(l.debit), 0) AS debit, coalesce(sum(l.credit), 0) AS credit INTO d
      FROM public.journal_entry_line l WHERE l.tenant_id = p_tenant AND l.entry_id = i.entry_id AND l.account_id = a;
    IF a IS NULL OR d.credit <> 0 OR d.debit <> (SELECT sum(l.base) FROM public.supplier_invoice_line l
                                                  WHERE l.tenant_id = p_tenant AND l.invoice_id = p_invoice AND l.kind = 'IMPORTACION') THEN
      RAISE EXCEPTION 'supplier_invoice %: its import lines are debited to the account of the role ADVANCES, and nothing is credited to it (BR-PUR-016)',
        i.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  FOR n IN SELECT line_no FROM public.supplier_invoice_line WHERE tenant_id = p_tenant AND invoice_id = p_invoice ORDER BY line_no LOOP
    PERFORM public.supplier_invoice_line_inventory_agrees(p_tenant, p_invoice, n);
  END LOOP;
  IF i.round_status IS NOT DISTINCT FROM 'APPROVED' THEN
    RETURN;
  END IF;
  IF EXISTS (SELECT 1 FROM public.supplier_invoice_line
              WHERE tenant_id = p_tenant AND invoice_id = p_invoice AND authorized_excess > 0) THEN
    RAISE EXCEPTION 'supplier_invoice %: an excess is written only by an authorisation (BR-PAY-022)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF i.purchase_order_id IS NULL THEN
    IF i.current_round_id IS NOT NULL THEN
      RAISE EXCEPTION 'supplier_invoice %: a direct invoice that waited posts only by its authorisation (BR-PAY-021)', i.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF EXISTS (SELECT 1 FROM public.supplier_invoice_line l
               JOIN public.purchase_order_line o
                 ON o.tenant_id = l.tenant_id AND o.order_id = l.purchase_order_id AND o.line_no = l.order_line_no
              WHERE l.tenant_id = p_tenant AND l.invoice_id = p_invoice
                AND l.unit_price::numeric * o.factor <> o.unit_price::numeric * l.factor) THEN
    RAISE EXCEPTION 'supplier_invoice %: its price per unit differs from its order''s and nobody authorised it (BR-PUR-009)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.purchase_order_line o
               JOIN (SELECT l.order_line_no,
                            sum(l.quantity) FILTER (WHERE s.status = 'CONTABILIZADA') AS posted,
                            sum(l.authorized_excess) FILTER (WHERE s.status = 'CONTABILIZADA') AS excess,
                            sum(l.quantity) FILTER (WHERE s.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA')) AS held
                       FROM public.supplier_invoice_line l
                       JOIN public.supplier_invoice s ON s.tenant_id = l.tenant_id AND s.id = l.invoice_id
                      WHERE l.tenant_id = p_tenant AND l.purchase_order_id = i.purchase_order_id
                      GROUP BY l.order_line_no) b ON b.order_line_no = o.line_no
              WHERE o.tenant_id = p_tenant AND o.order_id = i.purchase_order_id
                AND o.line_no IN (SELECT order_line_no FROM public.supplier_invoice_line WHERE tenant_id = p_tenant AND invoice_id = p_invoice)
                AND coalesce(b.posted, 0) + coalesce(b.held, 0) > o.quantity + coalesce(b.excess, 0)) THEN
    RAISE EXCEPTION 'supplier_invoice %: it bills above its order line''s pending and nobody authorised it (BR-PUR-009)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

GRANT EXECUTE ON FUNCTION supplier_invoice_posting_agrees(uuid, uuid) TO bba_app;

-- Restated from V20261213020000__pur_import_close.sql (its only text): the invoices of the close are not the late costs.
CREATE OR REPLACE FUNCTION import_file_close_agrees(p_tenant uuid, p_file uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f      record;
  n      integer;
  merch  bigint;
  costs  bigint;
  dai    bigint;
BEGIN
  SELECT * INTO f FROM public.import_file WHERE tenant_id = p_tenant AND id = p_file;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'import_file %: a close''s entry or movement needs its file (BR-JRN-014, BR-PUR-019)', p_file USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) INTO n FROM public.import_file_line l WHERE l.tenant_id = f.tenant_id AND l.file_id = f.id;
  IF f.status <> 'CERRADO' THEN
    IF EXISTS (SELECT 1 FROM public.import_file_line l
                WHERE l.tenant_id = f.tenant_id AND l.file_id = f.id
                  AND (l.base_gtq IS NOT NULL OR l.allocated IS NOT NULL OR l.landed_total IS NOT NULL))
       OR EXISTS (SELECT 1 FROM public.journal_entry e WHERE e.tenant_id = f.tenant_id AND e.document_type = 'IMPORT_FILE'
                   AND e.document_id = f.id)
       OR EXISTS (SELECT 1 FROM public.stock_movement m WHERE m.tenant_id = f.tenant_id AND m.document_type = 'IMPORT_FILE'
                   AND m.document_id = f.id) THEN
      RAISE EXCEPTION 'import_file %: only a closed file has an allocation, an entry and a stock entry (BR-PUR-019)', f.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;

  -- BR-PUR-020: the base of each line is what the file's live invoices booked for its product, in quantity and in dollars exact.
  IF n = 0 OR EXISTS (
       SELECT 1 FROM public.import_file_line l
        CROSS JOIN LATERAL (
              SELECT coalesce(sum(il.amount), 0) AS gtq, coalesce(sum(il.quantity), 0) AS qty, coalesce(sum(il.amount_foreign), 0) AS usd
                FROM public.supplier_invoice i
                JOIN public.supplier_invoice_line il ON il.tenant_id = i.tenant_id AND il.invoice_id = i.id
               WHERE i.tenant_id = l.tenant_id AND i.import_file_id = l.file_id AND i.status = 'CONTABILIZADA' AND NOT i.late_cost
                 AND il.rubro = 'MERCADERIA' AND il.product_id = l.product_id) m
        WHERE l.tenant_id = f.tenant_id AND l.file_id = f.id
          AND (l.base_gtq IS NULL OR l.allocated IS NULL OR l.landed_total IS NULL OR l.landed_total <> l.base_gtq + l.allocated
               OR l.base_gtq <> m.gtq OR l.quantity <> m.qty OR l.amount_usd <> m.usd)) THEN
    RAISE EXCEPTION 'import_file %: each line''s base is its product''s merchandise as the live invoices booked it, of the line''s quantity and dollars (BR-PUR-018, BR-PUR-020)',
      f.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT coalesce(sum(il.amount), 0) INTO merch
    FROM public.supplier_invoice i JOIN public.supplier_invoice_line il ON il.tenant_id = i.tenant_id AND il.invoice_id = i.id
   WHERE i.tenant_id = f.tenant_id AND i.import_file_id = f.id AND i.status = 'CONTABILIZADA' AND NOT i.late_cost
     AND il.rubro = 'MERCADERIA';
  SELECT coalesce(sum(il.amount), 0) INTO costs
    FROM public.supplier_invoice i JOIN public.supplier_invoice_line il ON il.tenant_id = i.tenant_id AND il.invoice_id = i.id
   WHERE i.tenant_id = f.tenant_id AND i.import_file_id = f.id AND i.status = 'CONTABILIZADA' AND NOT i.late_cost
     AND il.rubro <> 'MERCADERIA';
  SELECT coalesce(sum(d.dai), 0) INTO dai FROM public.import_duca d
   WHERE d.tenant_id = f.tenant_id AND d.file_id = f.id AND d.status = 'CONTABILIZADA';
  costs := costs + dai;
  IF costs <= 0 OR merch <= 0 OR (SELECT sum(l.base_gtq) FROM public.import_file_line l WHERE l.tenant_id = f.tenant_id AND l.file_id = f.id) <> merch
     OR (SELECT sum(l.allocated) FROM public.import_file_line l WHERE l.tenant_id = f.tenant_id AND l.file_id = f.id) <> costs
     OR f.close_total <> merch + costs THEN
    RAISE EXCEPTION 'import_file %: the costs, the DAI included, are all spread over the lines and the close moves merchandise plus costs (BR-PUR-019, BR-PUR-020)',
      f.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PUR-020: the floor share by base, the remaining cents to the largest remainders, ties to the lower line.
  IF EXISTS (
       WITH t AS (SELECT l.line_no, l.base_gtq AS b, l.allocated AS a FROM public.import_file_line l
                   WHERE l.tenant_id = f.tenant_id AND l.file_id = f.id),
            s AS (SELECT sum(b)::numeric AS total FROM t),
            q AS (SELECT t.line_no, t.a, floor(costs::numeric * t.b / s.total) AS fl, mod(costs::numeric * t.b, s.total) AS rem FROM t, s),
            ranked AS (SELECT q.*, row_number() OVER (ORDER BY q.rem DESC, q.line_no) AS rn,
                              costs::numeric - sum(q.fl) OVER () AS leftover FROM q)
       SELECT 1 FROM ranked WHERE a::numeric <> fl + (CASE WHEN rn <= leftover THEN 1 ELSE 0 END)) THEN
    RAISE EXCEPTION 'import_file %: the costs are allocated by each line''s base, floor first, the remaining cents to the largest remainders (BR-PUR-020)',
      f.number USING ERRCODE = 'check_violation';
  END IF;

  -- BR-PUR-019, BR-JRN-014: the entry is the close's own.
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = f.tenant_id AND e.id = f.close_entry_id AND e.origin = 'PURCHASING' AND e.type = 'CO'
          AND e.document_type = 'IMPORT_FILE' AND e.document_id = f.id AND e.document_purpose = 'MAIN'
          AND e.document_date = f.closed_on AND e.total = f.close_total AND e.reference = f.number AND e.line_count = n + 1
          AND e.status = 'POSTED') THEN
    RAISE EXCEPTION 'import_file %: its entry must be its own CO entry of the close''s date, total and number, and stays posted (BR-JRN-014, BR-PUR-019)',
      f.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line j WHERE j.tenant_id = f.tenant_id AND j.entry_id = f.close_entry_id) <> n + 1
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line j
         LEFT JOIN public.import_file_line l ON l.tenant_id = f.tenant_id AND l.file_id = f.id AND l.line_no = j.line_no
        WHERE j.tenant_id = f.tenant_id AND j.entry_id = f.close_entry_id
          AND NOT (j.branch_id IS NOT DISTINCT FROM f.branch_id AND j.cost_center_id IS NULL AND j.project_id IS NULL
                   AND ((j.line_no <= n AND l.line_no IS NOT NULL
                         AND j.account_id IS NOT DISTINCT FROM public.product_inventory_account(f.tenant_id, l.product_id)
                         AND j.debit = l.landed_total AND j.credit = 0)
                        OR (j.line_no = n + 1 AND j.account_id = f.close_account_id AND j.credit = f.close_total AND j.debit = 0
                            AND EXISTS (SELECT 1 FROM public.system_account sa WHERE sa.tenant_id = f.tenant_id
                                         AND sa.role = 'ADVANCES' AND sa.account_id = f.close_account_id))))) THEN
    RAISE EXCEPTION 'import_file %: its entry debits each line''s landed total on its product''s fixed inventory account and credits the total on the import cost account last, with the file''s branch (BR-PUR-019)',
      f.number USING ERRCODE = 'check_violation';
  END IF;

  -- BR-PUR-019, a-54 a: one IMPORTACION per line, of its quantity and landed total, dated the close.
  IF (SELECT count(*) FROM public.stock_movement m
       WHERE m.tenant_id = f.tenant_id AND m.document_type = 'IMPORT_FILE' AND m.document_id = f.id) <> n
     OR EXISTS (
       SELECT 1 FROM public.import_file_line l
        WHERE l.tenant_id = f.tenant_id AND l.file_id = f.id
          AND NOT EXISTS (
            SELECT 1 FROM public.stock_movement m
             WHERE m.tenant_id = f.tenant_id AND m.document_type = 'IMPORT_FILE' AND m.document_id = f.id
               AND m.kind = 'IMPORTACION' AND m.product_id = l.product_id AND m.branch_id = f.branch_id
               AND m.movement_date = f.closed_on AND m.quantity_in = l.quantity AND m.value_in = l.landed_total
               AND m.document_number = f.number)) THEN
    RAISE EXCEPTION 'import_file %: each line enters as one IMPORTACION of its product, branch, close date, quantity and landed total (BR-PUR-019)',
      f.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

GRANT EXECUTE ON FUNCTION import_file_close_agrees(uuid, uuid), import_late_cost_agrees(uuid, uuid) TO bba_app;
