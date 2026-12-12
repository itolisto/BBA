-- Slice 16f-b (follow-up of G-29 and G-30; BR-PUR-016, BR-PUR-018, BR-PUR-022, BR-PUR-025; UC-PAY-003 as revised, UC-PUR-021, UC-PUR-027..029):
-- a local supplier's cost documents in quetzales on an import file (a freight forwarder or a customs agent billing in GTQ with or
-- without IVA credit): lines `IMPORTACION` with a cost rubro, debited to the import cost account (the role ADVANCES) at the line's
-- base, the IVA credited apart, counted in the file's control and spread over its lines at the close with the dollar documents' costs.
--
-- Restated, each from its newest text:
-- 1. supplier_invoice_import_file_ck (V20261212065000, its only text): a quetzal document may name a file, a US dollar one still
--    has the file's own supplier and currency (the agreement below); a cost after the close (late cost) stays in US dollars.
-- 2. supplier_invoice_import_agrees (V20261213300100): a quetzal document is a local supplier's, of an open file of another supplier,
--    never a late cost, with import cost lines only (no merchandise: the allocation's base is dollars exact, BR-PUR-020).
-- 3. import_file_close_agrees (V20261213300100): the costs the close spreads are the lines' base, not their amount (the two differ for
--    a document with IVA credit; for a US dollar line they are the same).
-- A quetzal document applies no advance (supplier_invoice_foreign_ck, V20261213950000's third conjunct, stays the only guard).
-- No table, trigger or grant is new; no backfill (no quetzal document names a file today).

ALTER TABLE supplier_invoice DROP CONSTRAINT supplier_invoice_import_file_ck;
ALTER TABLE supplier_invoice ADD CONSTRAINT supplier_invoice_import_file_ck
  CHECK (import_file_id IS NULL OR currency = 'USD' OR NOT late_cost) NOT VALID;
ALTER TABLE supplier_invoice VALIDATE CONSTRAINT supplier_invoice_import_file_ck;

CREATE OR REPLACE FUNCTION supplier_invoice_import_agrees() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f  record;
BEGIN
  -- FOR SHARE: a cancel or a DUCA's void that has not committed is waited for, and their own checks then see this invoice.
  SELECT * INTO f FROM public.import_file WHERE tenant_id = NEW.tenant_id AND id = NEW.import_file_id FOR SHARE;
  IF NOT FOUND OR NOT (CASE WHEN NEW.currency = 'USD'
                            THEN f.supplier_id = NEW.supplier_id AND f.currency = 'USD'
                                 AND f.status = (CASE WHEN NEW.late_cost THEN 'CERRADO' ELSE 'ABIERTO' END)
                            ELSE f.supplier_id <> NEW.supplier_id AND f.status = 'ABIERTO' AND NOT NEW.late_cost END) THEN
    RAISE EXCEPTION 'supplier_invoice %: its import file is open, or closed for a cost after the close, of its supplier and in its currency, or open for a local supplier''s cost in quetzales (BR-PUR-022, BR-PUR-024, BR-PUR-025)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.currency <> 'USD' AND (
       NOT EXISTS (SELECT 1 FROM public.supplier s WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.supplier_id AND s.origin = 'LOCAL')
       OR NOT EXISTS (SELECT 1 FROM public.supplier_invoice_line l WHERE l.tenant_id = NEW.tenant_id AND l.invoice_id = NEW.id)
       OR EXISTS (SELECT 1 FROM public.supplier_invoice_line l
                   WHERE l.tenant_id = NEW.tenant_id AND l.invoice_id = NEW.id
                     AND (l.kind <> 'IMPORTACION' OR l.rubro IS NULL OR l.rubro = 'MERCADERIA'))) THEN
    RAISE EXCEPTION 'supplier_invoice %: a local supplier''s document in quetzales on an import file bills import costs only (BR-PUR-025)', NEW.number
      USING ERRCODE = 'check_violation';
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

-- Restated from V20261213300100 (its newest text) with the costs read from the lines' base.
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
  -- Slice 16f-b: a cost is what its entry debits to the import cost account, the line's base (a local supplier's quetzal cost
  -- document with IVA credit debits its base and credits the IVA apart); for a US dollar line the base is its amount.
  SELECT coalesce(sum(il.base), 0) INTO costs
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

GRANT EXECUTE ON FUNCTION import_file_close_agrees(uuid, uuid) TO bba_app;
