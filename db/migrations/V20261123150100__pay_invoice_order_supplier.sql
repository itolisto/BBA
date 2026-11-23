-- An invoice that bills a purchase order bills an order of its own supplier, for every writer. Owning module: purchasing.
-- Implements: UC-PAY-003 (E3 behind the application's check, `REFERENCE_NOT_ALLOWED` on `purchaseOrderId`), BR-PUR-005 (an
-- invoice bills an order of its supplier); security review of 6c-1, L1 (user, 2026-11-23).
--
-- 1. supplier_invoice_lines_agree, the commit-time check of an invoice and its lines (V20261123140200), gains its first test: when
--    the invoice names an order, the order's supplier is the invoice's. The order's supplier never changes once it is submitted
--    (purchase_order_guard), and an order that is not submitted is billed nothing (purchase_order_billing_agrees), so checking at
--    the invoice's insert is enough. The rest of the function is unchanged.
-- 2. (no table, index or grant changes: the order is read by its primary key.)
--
-- Redefined in a versioned migration because a trigger depends on it (db/CLAUDE.md, "Migrations"); CREATE OR REPLACE keeps its
-- grant to bba_app.

CREATE OR REPLACE FUNCTION supplier_invoice_lines_agree(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i  record;
  s  record;
BEGIN
  SELECT * INTO i FROM public.supplier_invoice WHERE tenant_id = p_tenant AND id = p_invoice;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_invoice_line: its invoice % does not exist', p_invoice USING ERRCODE = 'check_violation';
  END IF;
  IF i.purchase_order_id IS NOT NULL AND NOT EXISTS (
       SELECT 1 FROM public.purchase_order o
        WHERE o.tenant_id = i.tenant_id AND o.id = i.purchase_order_id AND o.supplier_id = i.supplier_id) THEN
    RAISE EXCEPTION 'supplier_invoice %: its order is not its supplier''s (BR-PUR-005)', i.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, max(line_no) AS hi, sum(amount) AS amount, sum(base) AS base, sum(vat) AS vat,
         count(DISTINCT order_line_no) AS order_lines, count(order_line_no) AS named,
         bool_and(purchase_order_id IS NOT DISTINCT FROM i.purchase_order_id) AS same_order,
         bool_and(CASE WHEN i.vat_credit THEN base = round(amount::numeric * 10000 / (10000 + i.vat_rate_bp))::bigint
                       ELSE vat = 0 END) AS split
    INTO s
    FROM public.supplier_invoice_line WHERE tenant_id = p_tenant AND invoice_id = p_invoice;
  IF s.n <> i.line_count OR s.hi IS DISTINCT FROM i.line_count::integer THEN
    RAISE EXCEPTION 'supplier_invoice %: % lines, numbered up to %, but line_count is % (BR-PAY-009)', i.number, s.n, s.hi,
      i.line_count USING ERRCODE = 'check_violation';
  END IF;
  IF s.amount IS DISTINCT FROM i.total::numeric OR s.base IS DISTINCT FROM i.base_total::numeric
     OR s.vat IS DISTINCT FROM i.vat_total::numeric THEN
    RAISE EXCEPTION 'supplier_invoice %: its totals are not its lines'' sums (BR-PAY-008)', i.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.split THEN
    RAISE EXCEPTION 'supplier_invoice %: a line''s base and IVA do not follow the stored rate (BR-PAY-008)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.same_order OR s.order_lines <> s.named THEN
    RAISE EXCEPTION 'supplier_invoice %: each line names the invoice''s order, each order line once (BR-PUR-005)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.supplier_invoice_line l
               JOIN public.purchase_order_line o
                 ON o.tenant_id = l.tenant_id AND o.order_id = l.purchase_order_id AND o.line_no = l.order_line_no
              WHERE l.tenant_id = p_tenant AND l.invoice_id = p_invoice
                AND (o.kind <> l.kind OR o.product_id IS DISTINCT FROM l.product_id)) THEN
    RAISE EXCEPTION 'supplier_invoice %: a line bills an order line of another kind or product (BR-PUR-005)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;
