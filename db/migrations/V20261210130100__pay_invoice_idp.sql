-- The IDP of a fuel purchase on the supplier invoice (slice 17-rest stage 5, part D; provisional on the accountant's answer to a-66,
-- the account). Owning module: purchasing. Implements: UC-PAY-003 as revised (the body's idp, the entry's IDP debit), UC-PAY-001/002
-- (the invoice's idp read), UC-INT-004 and UC-INT-005 as revised (a received DTE's IDP recorded with it), UC-REP-001 as revised (the
-- book's IDP column reads it); BR-TAX-030 (provisional), BR-TAX-024 (IDP outside the IVA base), BR-PAY-008, BR-PAY-012.
--
-- 1. supplier_invoice gains idp (cents, 0 by default: every invoice before this one has none). The total stays what the supplier is
--    owed, the DTE's GranTotal: the lines' amounts plus the IDP, so the payables credit, supplier_balance (C-004), the payments and
--    dte_import_row_invoice_check keep comparing the total. supplier_invoice_totals_ck (V20261123140200) is restated as
--    total = base_total + vat_total + idp (NOT VALID then validated: every existing row has idp 0). supplier_invoice_guard (live
--    text: V20261207235500) freezes every column it does not name, so idp is frozen with no change to it. The ADD COLUMN with a
--    constant default rewrites no row.
-- 2. supplier_invoice_lines_agree: the lines' amounts sum to total - idp (no line carries the IDP; IVA is computed on the lines
--    alone, BR-TAX-024).
-- 3. supplier_invoice_posting_agrees (run at commit on the transition to CONTABILIZADA, by supplier_invoice_check): an invoice with
--    IDP has one debit of it on the account the role FUEL_IDP names at that moment, and no credit on that account. Proved at the
--    posting only, so a later change of the role never refuses the void (supplier_invoice_entry_agrees, which also runs at the void,
--    is unchanged). The ledger's balance check makes the entry's debits equal the total (the lines' bases, the IVA, the IDP); the
--    application refuses the role's account on an expense line (BR-PAY-009), so the sum on that account is the IDP line alone.
--
-- No trigger added, no new definer function, no lock taken: both functions are invokers run by the existing deferred triggers and
-- read system_account (ledger, a lower module) under RLS as the writer. The grant adds the one column the application inserts.

ALTER TABLE supplier_invoice
  ADD COLUMN idp bigint NOT NULL DEFAULT 0 CONSTRAINT supplier_invoice_idp_ck CHECK (idp BETWEEN 0 AND 50000000000000);

ALTER TABLE supplier_invoice DROP CONSTRAINT supplier_invoice_totals_ck;
ALTER TABLE supplier_invoice ADD CONSTRAINT supplier_invoice_totals_ck CHECK (total = base_total + vat_total + idp) NOT VALID;
ALTER TABLE supplier_invoice VALIDATE CONSTRAINT supplier_invoice_totals_ck;

GRANT INSERT (idp) ON supplier_invoice TO bba_app;

-- ---- 2. the lines' agreement (live text: V20261123150100__pay_invoice_order_supplier; one comparison changed) ----------------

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
  -- Slice 17-rest stage 5 (BR-TAX-030): the lines sum to the total less the invoice's IDP, which no line carries.
  IF s.amount IS DISTINCT FROM (i.total - i.idp)::numeric OR s.base IS DISTINCT FROM i.base_total::numeric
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

-- ---- 3. the posting's proof (live text: V20261207234400__pay_waiting_invoice; the IDP block and its two variables added) -----

CREATE OR REPLACE FUNCTION supplier_invoice_posting_agrees(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i      record;
  n      smallint;
  a      uuid;
  d      record;
BEGIN
  SELECT si.number, si.purchase_order_id, si.current_round_id, r.status AS round_status, si.idp, si.entry_id INTO i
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
