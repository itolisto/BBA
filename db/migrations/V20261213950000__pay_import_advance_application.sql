-- An import advance applied on an import file's foreign invoice. Owning module: purchasing.
-- Implements: BR-PAY-032 and BR-PUR-021 as revised (slice 16f-a, the first leftover of gaps G-29 and G-30; list `16-v231.md`, N-11 a:
-- the liquidation is the supplier invoice applying the advance; R-4 b), UC-PAY-003 as revised (an import document of a file names an
-- import advance attached to it), UC-PUR-021 as revised (the control counts the application). After V20261213900000__pay_sat_payment_duca.
-- Nothing registered by V20261212000000 is restated.
--
-- An advance of kind IMPORTACION, attached to an import file (BR-PUR-021), may be applied by a foreign USD invoice of that file as a
-- PROVEEDOR advance is applied by a supplier invoice (14c-1 stage b): min(total, balance) credited to the advance's account, the
-- payable part left to pay. The import lines of the invoice debit the very account the advance lives on (the role ADVANCES, a-52 a),
-- so the account nets its own application. An advance of any other kind goes only on an invoice that belongs to no file. A cost after
-- the close (BR-PUR-024) and a local supplier's invoice on a file apply none.
--
-- 1. supplier_invoice_foreign_ck (restated from V20261212030100, its only text): a USD invoice names an advance only when it is a file's
--    invoice and not a late cost; a GTQ invoice of a file (slice 16f-b) names none.
-- 2. advance_agrees (restated from V20261213400000, its newest text): an IMPORTACION advance is named only by invoices of a file it was
--    attached to, any attachment, live or since detached (the leftover's detach follows the application and this check runs again at
--    every void and refund); any other kind only by invoices with no file.
-- 3. supplier_invoice_entry_agrees (restated from V20261211180000, its newest text): the debits on the advance's account are the ISR
--    to recover and the import lines' base (frozen figures, so the check holds at the void too).
-- 4. supplier_invoice_posting_agrees (restated from V20261213300100, its newest text): an import invoice's one credit to the role's
--    account is its application; the advance it applies is attached, live, to its file at the posting (the application takes the file `FOR SHARE`
--    and the detach `FOR NO KEY UPDATE`, so they serialize at the file and the commit-time read agrees with what the application saw).
--
-- Lock order: a file's invoice takes supplier, file `FOR SHARE`, advance `FOR NO KEY UPDATE`, counters, posting (the file before the
-- advance, as the close and the attach take them; the detach locks the file alone). No backfill: no invoice of a file names an advance now.

-- ---- 1. the invoice -------------------------------------------------------------------------------------------------------------

ALTER TABLE supplier_invoice DROP CONSTRAINT supplier_invoice_foreign_ck;
ALTER TABLE supplier_invoice ADD CONSTRAINT supplier_invoice_foreign_ck CHECK (
  (currency = 'USD') = (rate IS NOT NULL AND rate_id IS NOT NULL AND rate_date IS NOT NULL)
  AND (currency = 'GTQ' OR (NOT vat_credit AND purchase_order_id IS NULL
                            AND (advance_id IS NULL OR (import_file_id IS NOT NULL AND NOT late_cost))
                            AND idp = 0 AND isr_mode IS NULL AND status IN ('CONTABILIZADA', 'ANULADA')))
  AND (import_file_id IS NULL OR currency = 'USD' OR advance_id IS NULL)) NOT VALID;
ALTER TABLE supplier_invoice VALIDATE CONSTRAINT supplier_invoice_foreign_ck;

-- ---- 2. the advance's agreement -------------------------------------------------------------------------------------------------

-- V20261213400000's definition with the import advance among the advances an invoice applies, through its file.
CREATE OR REPLACE FUNCTION advance_agrees(p_tenant uuid, p_advance uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a        record;
  s        record;
  v        record;
  f        record;
  balance  bigint;
  x        record;
BEGIN
  SELECT number, kind, supplier_id, employee_id, branch_id, advance_date, purchase_order_id, amount, status INTO a FROM public.advance
   WHERE tenant_id = p_tenant AND id = p_advance FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'advance %: it does not exist', p_advance USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) FILTER (WHERE p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')) AS live,
         count(*) FILTER (WHERE p.status = 'CONTABILIZADO') AS posted,
         coalesce(bool_and(l.amount = a.amount AND p.supplier_id IS NOT DISTINCT FROM a.supplier_id
                           AND p.employee_id IS NOT DISTINCT FROM a.employee_id)
                    FILTER (WHERE p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')), true) AS whole
    INTO s
    FROM public.supplier_payment_line l
    JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
   WHERE l.tenant_id = p_tenant AND l.advance_id = p_advance;
  IF s.live > 1 THEN
    RAISE EXCEPTION 'advance %: one payment pays it, not % (BR-PAY-045)', a.number, s.live USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.whole THEN
    RAISE EXCEPTION 'advance %: its payment is of its supplier and pays its whole amount (BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF (a.status IN ('PAGADO', 'LIQUIDADO')) <> (s.posted = 1) THEN
    RAISE EXCEPTION 'advance %: it is % but % posted payment pays it (BR-PAY-045)', a.number, a.status, s.posted
      USING ERRCODE = 'check_violation';
  END IF;
  IF a.status = 'CANCELADO' AND s.live > 0 THEN
    RAISE EXCEPTION 'advance %: a cancelled advance has no pending or posted payment (BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 14c-1 part b (BR-PAY-032): the invoices that name it, in any status (each one's figures are frozen once inserted).
  SELECT count(*) AS named, count(*) FILTER (WHERE i.status = 'CONTABILIZADA') AS applied,
         coalesce(bool_and((a.kind = 'EMPLEADO' OR i.supplier_id IS NOT DISTINCT FROM a.supplier_id) AND i.branch_id = a.branch_id
                           AND (a.kind <> 'EMPLEADO' OR i.status <> 'CONTABILIZADA' OR i.advance_applied = i.total)
                           AND i.invoice_date >= a.advance_date
                           AND (a.purchase_order_id IS NULL OR i.purchase_order_id IS NOT DISTINCT FROM a.purchase_order_id)), true) AS fits,
         -- Slice 16f-a (BR-PAY-032, BR-PUR-021): an import advance goes only on an invoice of a file it was attached to (any attachment,
         -- live or since detached: the leftover's detach follows the application and this check runs again at every void and refund),
         -- never on a cost after the close; any other advance only on an invoice that belongs to no file.
         coalesce(bool_and(CASE WHEN a.kind = 'IMPORTACION'
                                THEN i.import_file_id IS NOT NULL AND NOT i.late_cost
                                     AND EXISTS (SELECT 1 FROM public.import_file_advance ia
                                                  WHERE ia.tenant_id = i.tenant_id AND ia.file_id = i.import_file_id
                                                    AND ia.advance_id = p_advance)
                                ELSE i.import_file_id IS NULL END), true) AS fits_file
    INTO v
    FROM public.supplier_invoice i
   WHERE i.tenant_id = p_tenant AND i.advance_id = p_advance;
  IF v.named > 0 AND a.kind NOT IN ('PROVEEDOR', 'EMPLEADO', 'IMPORTACION') THEN
    RAISE EXCEPTION 'advance %: an invoice applies a supplier''s, an employee''s or an import''s advance only, not one of kind % (BR-PAY-032)',
      a.number, a.kind USING ERRCODE = 'check_violation';
  END IF;
  IF NOT v.fits_file THEN
    RAISE EXCEPTION 'advance %: an import advance goes on an invoice of the file it was attached to, and no other advance on a file''s invoice (BR-PAY-032, BR-PUR-021)',
      a.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT v.fits THEN
    RAISE EXCEPTION 'advance %: an invoice that applies it is of its supplier and branch, dated on or after it, and of its order when it has one (BR-PAY-032)',
      a.number USING ERRCODE = 'check_violation';
  END IF;
  IF v.applied > 0 AND a.status NOT IN ('PAGADO', 'LIQUIDADO') THEN
    RAISE EXCEPTION 'advance %: a posted invoice applies it, so it stays paid (BR-PAY-032, BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 14c-1 part c (BR-PAY-031): a live refund keeps it PAGADO and names the posted payment that pays it, so that payment is not
  -- voided while the refund lives.
  SELECT count(*) AS live,
         coalesce(bool_and(EXISTS (
           SELECT 1 FROM public.supplier_payment_line l
             JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
            WHERE l.tenant_id = r.tenant_id AND l.advance_id = r.advance_id AND p.id = r.payment_id AND p.status = 'CONTABILIZADO')),
           true) AS paid
    INTO f
    FROM public.advance_refund r
   WHERE r.tenant_id = p_tenant AND r.advance_id = p_advance AND r.status = 'CONTABILIZADO';
  IF f.live > 0 AND (a.status NOT IN ('PAGADO', 'LIQUIDADO') OR NOT f.paid) THEN
    RAISE EXCEPTION 'advance %: a live refund keeps it paid by the posted payment the refund names (BR-PAY-031, BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  balance := public.advance_balance(p_tenant, p_advance);
  IF balance < 0 THEN
    RAISE EXCEPTION 'advance %: its open balance is % (BR-PAY-045)', a.number, balance USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 14c-2 (BR-PAY-047): LIQUIDADO exactly while one posted expense report names the advance and its balance is 0 (every
  -- application, refund and void after it would leave the balance above 0 or below it); a live report keeps the advance paid.
  SELECT count(*) FILTER (WHERE r.status = 'CONTABILIZADO') AS posted,
         count(*) FILTER (WHERE r.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')) AS live
    INTO x FROM public.expense_report r WHERE r.tenant_id = p_tenant AND r.advance_id = p_advance;
  IF (a.status = 'LIQUIDADO') <> (x.posted = 1) THEN
    RAISE EXCEPTION 'advance %: it is % but % posted expense reports settle it (BR-PAY-047)', a.number, a.status, x.posted
      USING ERRCODE = 'check_violation';
  END IF;
  IF x.posted > 0 AND balance <> 0 THEN
    RAISE EXCEPTION 'advance %: a posted expense report settles it at balance 0, not % (BR-PAY-047)', a.number, balance
      USING ERRCODE = 'check_violation';
  END IF;
  IF x.live > 0 AND a.status NOT IN ('PAGADO', 'LIQUIDADO') THEN
    RAISE EXCEPTION 'advance %: a pending or posted expense report keeps it paid (BR-PAY-047)', a.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- ---- 3. the invoice's entry ----------------------------------------------------------------------------------------------------

-- V20261211180000's definition with the import lines among the debits of the advance's account.
CREATE OR REPLACE FUNCTION public.supplier_invoice_entry_agrees(p_tenant uuid, p_invoice uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  i  record;
  a  record;
BEGIN
  SELECT * INTO i FROM public.supplier_invoice WHERE tenant_id = p_tenant AND id = p_invoice;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_invoice %: an entry of a supplier invoice needs its invoice (BR-JRN-014)', p_invoice
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = i.tenant_id AND e.id = i.entry_id AND e.origin = 'PURCHASING' AND e.type = 'CO'
          AND e.document_type = 'SUPPLIER_INVOICE' AND e.document_id = i.id AND e.document_purpose = 'MAIN'
          AND e.document_date = i.invoice_date AND e.total = i.total + i.advance_isr AND e.reference = i.number
          AND e.status = CASE i.status WHEN 'CONTABILIZADA' THEN 'POSTED' ELSE 'VOIDED' END)
     OR (SELECT sum(l.credit) FROM public.journal_entry_line l WHERE l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id)
        IS DISTINCT FROM (i.total + i.advance_isr)::numeric THEN
    RAISE EXCEPTION 'supplier_invoice %: its entry must be its own, of its date and total, posted while it is recorded and voided once it is annulled (BR-JRN-014, BR-PAY-012)',
      i.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT account_id, branch_id INTO a FROM public.advance WHERE tenant_id = i.tenant_id AND id = i.advance_id;
  -- BR-PAY-012, BR-PAY-032 (db-reviewer W1): the entry's first credit line is the payables, of the payable part, on neither the
  -- advance's account nor an ISR withholding's; a payment copies it (supplier_payment_entry_agrees). None when the advance pays all.
  IF i.total - i.advance_applied > 0 AND NOT EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id
          AND l.line_no = (SELECT min(c.line_no) FROM public.journal_entry_line c
                            WHERE c.tenant_id = i.tenant_id AND c.entry_id = i.entry_id AND c.credit > 0)
          AND l.debit = 0 AND l.credit = i.total - i.advance_applied
          AND l.account_id IS DISTINCT FROM a.account_id
          AND NOT EXISTS (SELECT 1 FROM public.isr_withholding w
                           WHERE w.tenant_id = i.tenant_id AND w.source_type = 'SUPPLIER_INVOICE' AND w.source_id = i.id
                             AND w.account_id = l.account_id)) THEN
    RAISE EXCEPTION 'supplier_invoice %: its entry''s first credit is the payables, of its total less the advance applied (BR-PAY-012, BR-PAY-032)',
      i.number USING ERRCODE = 'check_violation';
  END IF;
  IF i.advance_applied > 0 THEN
    -- BR-PAY-032: the applied part credited to the advance's account, with its branch and no other dimension; BR-PAY-046: the ISR
    -- debited to it ("ISR por recuperar"). The application refuses those accounts on an invoice's own lines (BR-PAY-009).
    IF a.account_id IS NULL
       OR (SELECT coalesce(sum(l.credit), 0) FROM public.journal_entry_line l
            WHERE l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id AND l.account_id = a.account_id) <> i.advance_applied
       -- Slice 16f-a (BR-PUR-016, a-52 a): an import invoice's cost lines are debited to this very account, the role ADVANCES'
       -- (proved at the posting, supplier_invoice_posting_agrees), so its debits are the ISR to recover and the import lines' base.
       OR (SELECT coalesce(sum(l.debit), 0) FROM public.journal_entry_line l
            WHERE l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id AND l.account_id = a.account_id)
          <> i.advance_isr + (SELECT coalesce(sum(il.base), 0) FROM public.supplier_invoice_line il
                               WHERE il.tenant_id = i.tenant_id AND il.invoice_id = i.id AND il.kind = 'IMPORTACION' AND NOT i.late_cost)
       OR NOT EXISTS (
            SELECT 1 FROM public.journal_entry_line l
             WHERE l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id AND l.account_id = a.account_id AND l.debit = 0
               AND l.credit = i.advance_applied AND l.branch_id = a.branch_id AND l.cost_center_id IS NULL
               AND l.business_line_id IS NULL AND l.project_id IS NULL) THEN
      RAISE EXCEPTION 'supplier_invoice %: its entry credits the advance''s account with the applied part and debits it with the ISR withheld and its import lines, with the advance''s branch (BR-PAY-032, BR-PAY-046, BR-PUR-016)',
        i.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  -- BR-PAY-046, BR-PAY-005: one withholding of the invoice exactly when ISR was withheld at the application, of its figures and the
  -- invoice's date, credited to its account with no dimension; annulled once the invoice is voided.
  IF (SELECT count(*) FROM public.isr_withholding w
       WHERE w.tenant_id = i.tenant_id AND w.source_type = 'SUPPLIER_INVOICE' AND w.source_id = i.id)
     <> (CASE WHEN i.advance_isr > 0 THEN 1 ELSE 0 END)
     OR (i.advance_isr > 0 AND NOT EXISTS (
       SELECT 1 FROM public.isr_withholding w
        WHERE w.tenant_id = i.tenant_id AND w.source_type = 'SUPPLIER_INVOICE' AND w.source_id = i.id AND w.line_no = 1
          AND w.invoice_id = i.id AND w.supplier_id = i.supplier_id AND w.base = i.isr_base AND w.amount = i.advance_isr
          AND w.suggested = i.advance_isr AND w.withholding_date = i.invoice_date
          AND (CASE i.status WHEN 'CONTABILIZADA' THEN w.status IN ('PENDIENTE_SAT', 'EN_PAGO_SAT', 'PAGADA_SAT')
                             ELSE w.status = 'ANULADA' END)
          AND EXISTS (
            SELECT 1 FROM public.journal_entry_line l
             WHERE l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id AND l.account_id = w.account_id AND l.debit = 0
               AND l.credit = i.advance_isr AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL
               AND l.project_id IS NULL))) THEN
    RAISE EXCEPTION 'supplier_invoice %: a posted invoice that withheld ISR at an advance''s application has its one withholding, credited to its account and annulled once the invoice is voided (BR-PAY-046, BR-PAY-005)',
      i.number USING ERRCODE = 'check_violation';
  END IF;
END
$function$;


-- ---- 4. the posting's proof ----------------------------------------------------------------------------------------------------

-- V20261213300100's definition with the application of an import advance among the credits of the role's account.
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
         si.branch_id, si.import_file_id, si.advance_id, si.advance_applied, si.advance_isr INTO i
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
    -- Slice 16f-a (BR-PAY-032, BR-PUR-021): the one credit to that account is the application of an import advance attached, live, to
    -- the invoice's file (and the ISR to recover, a debit, the advance's own); an invoice applying none credits nothing to it.
    IF a IS NULL OR d.credit <> i.advance_applied
       OR d.debit <> i.advance_isr + (SELECT sum(l.base) FROM public.supplier_invoice_line l
                                       WHERE l.tenant_id = p_tenant AND l.invoice_id = p_invoice AND l.kind = 'IMPORTACION') THEN
      RAISE EXCEPTION 'supplier_invoice %: its import lines are debited to the account of the role ADVANCES, and only the advance it applies is credited to it (BR-PUR-016, BR-PAY-032)',
        i.number USING ERRCODE = 'check_violation';
    END IF;
    IF i.advance_id IS NOT NULL AND NOT EXISTS (
         SELECT 1 FROM public.import_file_advance ia
          WHERE ia.tenant_id = p_tenant AND ia.file_id = i.import_file_id AND ia.advance_id = i.advance_id AND ia.detached_at IS NULL
            FOR SHARE) THEN
      RAISE EXCEPTION 'supplier_invoice %: the advance it applies is attached, live, to its import file (BR-PUR-021, BR-PAY-032)', i.number
        USING ERRCODE = 'check_violation';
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


GRANT EXECUTE ON FUNCTION supplier_invoice_posting_agrees(uuid, uuid), advance_agrees(uuid, uuid) TO bba_app;
