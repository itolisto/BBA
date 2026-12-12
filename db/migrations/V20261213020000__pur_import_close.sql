-- The close of an import file: its request, its approval, the allocation of costs, the close entry and the stock. Owning module:
-- purchasing (the stock entries are inventory's: the movement kind IMPORTACION is written through inventory's StockEntries).
-- Implements: UC-PUR-027..029 (request the close, approve it, reject it), BR-PUR-018 (the control panel), BR-PUR-019 (the close),
-- BR-PUR-020 (the allocation), BR-APR-001 (the subject IMPORT_CLOSE, one step), BR-INV-011 (its «Related»: an import's goods enter
-- as IMPORTACION at the close) (slice 16d, gap G-30; the list `16-v231.md`, N-12 a, R-10, a-50 a, a-54 a, c-104 b, c-37 a).
-- After V20261212065000__pur_import_file. Nothing registered by V20261212000000 is restated (the subject IMPORT_CLOSE, the document
-- type IMPORT_FILE for the entry and the stock, the kind IMPORTACION).
--
-- 1. import_file: the close's columns (who requested and when, the control's fingerprint, the account the close credits and the
--    total it moves). import_file_guard is restated from V20261212065000 with the close's transitions: ABIERTO to CIERRE_SOLICITADO
--    (on a new IMPORT_CLOSE round of its own, open, submitted by the requester), CIERRE_SOLICITADO back to ABIERTO (its round
--    REJECTED) or on to CERRADO (its round APPROVED by someone other than the requester); a requested, closed or cancelled file
--    changes nothing else, and a closed one never changes (c-37 a).
-- 2. import_file_line: the allocation's columns are written once, while the file's close is requested (import_file_line_update_guard).
-- 3. import_file_close_agrees (deferred, on the file, on the close's journal entry and on its movements): a closed file's lines
--    carry the allocation of BR-PUR-020 recomputed here (the floor share of the costs by each line's GTQ base, the remaining cents
--    one at a time to the largest remainders, ties to the lower line), the base being what the file's live invoices booked for the
--    product; its entry is its own CO entry of the close's date, debiting each line's landed total to its product's fixed inventory
--    account and crediting the sum to the account the invoices' costs sit on; one IMPORTACION movement per line, of its quantity and
--    landed total, dated the close. A file not closed has none of those.
-- 4. supplier_invoice_import_void: a live invoice of a file is voided only while the file is open (c-37 a).
--
-- Functions are new except import_file_guard (restated, whole). stock_movement_apply is NOT restated: an IMPORTACION is an inflow
-- of the generic branch (its value_in is the writer's) and the file's agreement proves what the writer sent. RLS is unchanged
-- (no table is new). The grants add the columns the close writes.

-- ---- 1. the file's close columns --------------------------------------------------------------------------------------------------

ALTER TABLE import_file
  ADD COLUMN close_requested_by  uuid,
  ADD COLUMN close_requested_at  timestamptz,
  ADD COLUMN close_fingerprint   text,
  ADD COLUMN close_account_id    uuid,
  ADD COLUMN close_total         bigint CONSTRAINT import_file_close_total_ck CHECK (close_total > 0),
  ADD CONSTRAINT import_file_close_fingerprint_ck CHECK (close_fingerprint ~ '^[0-9a-f]{64}$'),
  ADD CONSTRAINT import_file_close_round_ck CHECK (
    (status IN ('CIERRE_SOLICITADO', 'CERRADO')) = (current_round_id IS NOT NULL)
    AND (current_round_id IS NULL) = (close_fingerprint IS NULL)
    AND (current_round_id IS NULL) = (close_requested_by IS NULL)
    AND (current_round_id IS NULL) = (close_requested_at IS NULL)),
  ADD CONSTRAINT import_file_close_done_ck CHECK (
    (status = 'CERRADO') = (close_account_id IS NOT NULL AND close_total IS NOT NULL)),
  ADD CONSTRAINT import_file_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id),
  ADD CONSTRAINT import_file_close_entry_fk FOREIGN KEY (tenant_id, close_entry_id) REFERENCES journal_entry (tenant_id, id),
  ADD CONSTRAINT import_file_close_account_fk FOREIGN KEY (tenant_id, close_account_id) REFERENCES account (tenant_id, id);

-- The foreign keys of the round, the close entry and the close account; a round belongs to one file.
CREATE UNIQUE INDEX import_file_round_uq ON import_file (tenant_id, current_round_id) WHERE current_round_id IS NOT NULL;
CREATE INDEX import_file_close_entry_idx ON import_file (tenant_id, close_entry_id) WHERE close_entry_id IS NOT NULL;
CREATE INDEX import_file_close_account_idx ON import_file (tenant_id, close_account_id) WHERE close_account_id IS NOT NULL;

-- Restated from V20261212065000__pur_import_file.sql (its newest text), with the close's transitions.
CREATE OR REPLACE FUNCTION import_file_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own  text[] := ARRAY['eta', 'shipment_ref', 'rubros_reviewed', 'rate', 'rate_id', 'status', 'cancel_reason', 'cancelled_at',
                       'cancelled_by', 'current_round_id', 'close_requested_by', 'close_requested_at', 'close_fingerprint',
                       'close_account_id', 'close_total', 'close_entry_id', 'closed_on', 'updated_at', 'updated_by', 'version'];
  r    record;
  ap   record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ABIERTO' OR NEW.version <> 1 OR NEW.rate IS NOT NULL OR NEW.cancel_reason IS NOT NULL
       OR NEW.current_round_id IS NOT NULL OR NEW.close_entry_id IS NOT NULL OR NEW.closed_on IS NOT NULL
       OR cardinality(NEW.rubros_reviewed) <> 0 THEN
      RAISE EXCEPTION 'import_file %: inserted ABIERTO at version 1, with no rate, no close and no cancellation (BR-PUR-015)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-SUP-002 / UC-PUR-022: the supplier is from abroad.
    IF NOT EXISTS (SELECT 1 FROM public.supplier s WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.supplier_id AND s.origin = 'EXTERIOR') THEN
      RAISE EXCEPTION 'import_file %: its supplier is one from abroad (BR-PUR-015)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'import_file %: only the dates, the shipment, the reviewed rubros, the rate, the status, the close and the update trace change (BR-PUR-015)',
      OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'import_file %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- A check cannot hold a subquery, so the reviewed rubros' distinctness is proved here.
  IF cardinality(NEW.rubros_reviewed) <> (SELECT count(DISTINCT x) FROM unnest(NEW.rubros_reviewed) AS x) THEN
    RAISE EXCEPTION 'import_file %: a rubro is ticked once (BR-PUR-015)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- A closed or cancelled file never changes again (c-37 a).
  IF OLD.status IN ('CERRADO', 'CANCELADO') THEN
    RAISE EXCEPTION 'import_file %: a % file does not change (BR-PUR-015, BR-PUR-019)', OLD.number, OLD.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'CIERRE_SOLICITADO' AND NEW.status NOT IN ('ABIERTO', 'CERRADO') THEN
    RAISE EXCEPTION 'import_file %: a close in request is rejected or approved, nothing else (BR-PUR-019)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'ABIERTO' AND NEW.status NOT IN ('ABIERTO', 'CANCELADO', 'CIERRE_SOLICITADO') THEN
    RAISE EXCEPTION 'import_file %: % to % is not a change of BR-PUR-015', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'CANCELADO' AND (public.import_file_has_documents(OLD.tenant_id, OLD.id)
       OR EXISTS (SELECT 1 FROM public.import_file_advance a WHERE a.tenant_id = OLD.tenant_id AND a.file_id = OLD.id AND a.detached_at IS NULL)) THEN
    RAISE EXCEPTION 'import_file %: cancelled only while nothing is attached (BR-PUR-015)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'CANCELADO' AND (NEW.rate IS DISTINCT FROM OLD.rate OR NEW.rubros_reviewed IS DISTINCT FROM OLD.rubros_reviewed
       OR NEW.eta IS DISTINCT FROM OLD.eta OR NEW.shipment_ref IS DISTINCT FROM OLD.shipment_ref
       OR NEW.current_round_id IS NOT NULL) THEN
    RAISE EXCEPTION 'import_file %: a cancellation changes nothing else (BR-PUR-015)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- A file in request, and the move to it or from it, changes no data of the file: only the status and the close's columns.
  IF (OLD.status <> 'ABIERTO' OR NEW.status NOT IN ('ABIERTO', 'CANCELADO'))
     AND (NEW.rate IS DISTINCT FROM OLD.rate OR NEW.rate_id IS DISTINCT FROM OLD.rate_id
          OR NEW.rubros_reviewed IS DISTINCT FROM OLD.rubros_reviewed OR NEW.eta IS DISTINCT FROM OLD.eta
          OR NEW.shipment_ref IS DISTINCT FROM OLD.shipment_ref) THEN
    RAISE EXCEPTION 'import_file %: a close changes no data of the file (BR-PUR-019)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- The close's columns change only with their own transition.
  IF OLD.status = 'ABIERTO' AND NEW.status = 'ABIERTO'
     AND (NEW.current_round_id IS NOT NULL OR NEW.close_fingerprint IS NOT NULL OR NEW.close_entry_id IS NOT NULL
          OR NEW.closed_on IS NOT NULL OR NEW.close_account_id IS NOT NULL) THEN
    RAISE EXCEPTION 'import_file %: an open file holds no close (BR-PUR-019)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'ABIERTO' AND NEW.status = 'CIERRE_SOLICITADO' THEN
    -- BR-PUR-019: requested on a new IMPORT_CLOSE round of its own, open, submitted by the requester.
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
    IF r.subject_type IS DISTINCT FROM 'IMPORT_CLOSE' OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN'
       OR NOT EXISTS (SELECT 1 FROM public.approval_step s WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.current_round_id
                       AND s.kind = 'SUBMIT' AND s.actor_id = NEW.close_requested_by) THEN
      RAISE EXCEPTION 'import_file %: the close is requested on a new IMPORT_CLOSE round of its own, open and submitted by its requester (BR-PUR-019)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.close_entry_id IS NOT NULL OR NEW.closed_on IS NOT NULL OR NEW.close_account_id IS NOT NULL OR NEW.close_total IS NOT NULL THEN
      RAISE EXCEPTION 'import_file %: a request has no entry yet (BR-PUR-019)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'CIERRE_SOLICITADO' AND NEW.status = 'ABIERTO' THEN
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = OLD.current_round_id;
    IF r.status IS DISTINCT FROM 'REJECTED' THEN
      RAISE EXCEPTION 'import_file %: back to ABIERTO only with its round rejected (BR-PUR-019)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'CIERRE_SOLICITADO' AND NEW.status = 'CERRADO' THEN
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = OLD.current_round_id;
    SELECT s.actor_id INTO ap FROM public.approval_step s
     WHERE s.tenant_id = NEW.tenant_id AND s.round_id = OLD.current_round_id AND s.kind = 'APPROVE' ORDER BY s.id LIMIT 1;
    IF NEW.current_round_id IS DISTINCT FROM OLD.current_round_id OR NEW.close_requested_by IS DISTINCT FROM OLD.close_requested_by
       OR NEW.close_fingerprint IS DISTINCT FROM OLD.close_fingerprint OR r.status IS DISTINCT FROM 'APPROVED'
       OR ap.actor_id IS NULL OR ap.actor_id = OLD.close_requested_by THEN
      RAISE EXCEPTION 'import_file %: CERRADO only on its own round approved by someone other than the requester (BR-PUR-019, BR-APR-002)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- ---- 2. the lines' allocation -----------------------------------------------------------------------------------------------------

CREATE FUNCTION import_file_line_update_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f  record;
BEGIN
  SELECT status, number INTO f FROM public.import_file WHERE tenant_id = NEW.tenant_id AND id = NEW.file_id;
  IF (to_jsonb(NEW) - ARRAY['base_gtq', 'allocated', 'landed_total']) IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['base_gtq', 'allocated', 'landed_total'])
     OR OLD.base_gtq IS NOT NULL OR OLD.allocated IS NOT NULL OR OLD.landed_total IS NOT NULL
     OR NEW.base_gtq IS NULL OR NEW.allocated IS NULL OR NEW.landed_total IS NULL
     OR NEW.landed_total <> NEW.base_gtq + NEW.allocated THEN
    RAISE EXCEPTION 'import_file %: a line''s allocation is written once, landed total = base + allocated (BR-PUR-020)', f.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF f.status IS DISTINCT FROM 'CIERRE_SOLICITADO' THEN
    RAISE EXCEPTION 'import_file %: the allocation is written while its close is in request (BR-PUR-019)', f.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER import_file_line_update_guard_tg BEFORE UPDATE ON import_file_line
  FOR EACH ROW EXECUTE FUNCTION import_file_line_update_guard();

-- ---- 3. the close's agreement -----------------------------------------------------------------------------------------------------

CREATE FUNCTION import_file_close_agrees(p_tenant uuid, p_file uuid) RETURNS void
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
               WHERE i.tenant_id = l.tenant_id AND i.import_file_id = l.file_id AND i.status = 'CONTABILIZADA'
                 AND il.rubro = 'MERCADERIA' AND il.product_id = l.product_id) m
        WHERE l.tenant_id = f.tenant_id AND l.file_id = f.id
          AND (l.base_gtq IS NULL OR l.allocated IS NULL OR l.landed_total IS NULL OR l.landed_total <> l.base_gtq + l.allocated
               OR l.base_gtq <> m.gtq OR l.quantity <> m.qty OR l.amount_usd <> m.usd)) THEN
    RAISE EXCEPTION 'import_file %: each line''s base is its product''s merchandise as the live invoices booked it, of the line''s quantity and dollars (BR-PUR-018, BR-PUR-020)',
      f.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT coalesce(sum(il.amount), 0) INTO merch
    FROM public.supplier_invoice i JOIN public.supplier_invoice_line il ON il.tenant_id = i.tenant_id AND il.invoice_id = i.id
   WHERE i.tenant_id = f.tenant_id AND i.import_file_id = f.id AND i.status = 'CONTABILIZADA' AND il.rubro = 'MERCADERIA';
  SELECT coalesce(sum(il.amount), 0) INTO costs
    FROM public.supplier_invoice i JOIN public.supplier_invoice_line il ON il.tenant_id = i.tenant_id AND il.invoice_id = i.id
   WHERE i.tenant_id = f.tenant_id AND i.import_file_id = f.id AND i.status = 'CONTABILIZADA' AND il.rubro <> 'MERCADERIA';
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

CREATE FUNCTION import_file_close_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.import_file_close_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER import_file_close_tg
  AFTER INSERT OR UPDATE ON import_file DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION import_file_close_check();

-- A line written on its own (its allocation, its base) is proved against its file at commit too.
CREATE FUNCTION import_file_line_close_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  -- The close writes every line's allocation and the file in one transaction: the file's own trigger proves the whole once, so a
  -- 500-line close is not 500 whole checks (slice 12f's finding). A line written alone, in another transaction than its file's
  -- last update, is proved here. (A file updated under a savepoint has the sub-transaction's xmin and is proved again: safe.)
  IF EXISTS (SELECT 1 FROM public.import_file f WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.file_id
                AND f.xmin = pg_current_xact_id()::xid) THEN
    RETURN NULL;
  END IF;
  PERFORM public.import_file_close_agrees(NEW.tenant_id, NEW.file_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER import_file_line_close_tg
  AFTER UPDATE OF base_gtq, allocated, landed_total ON import_file_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION import_file_line_close_check();

-- The journal's and the stock's side: an entry or a movement naming a file is that file's, and agrees with it at commit.
CREATE FUNCTION journal_entry_import_file_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.import_file f WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.document_id
                    AND f.close_entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of an import file''s close is that file''s own (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.import_file_close_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_import_file_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'IMPORT_FILE') EXECUTE FUNCTION journal_entry_import_file_check();

-- One row, one lookup (a 500-line close made 500 whole checks otherwise, slice 12f's finding): the movement is its closed file's,
-- of one of its lines. The whole file, its count of movements included, is proved by the file's and the entry's triggers.
CREATE FUNCTION stock_movement_import_file_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (
       SELECT 1 FROM public.import_file f
         JOIN public.import_file_line l ON l.tenant_id = f.tenant_id AND l.file_id = f.id
        WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.document_id AND f.status = 'CERRADO'
          AND NEW.kind = 'IMPORTACION' AND l.product_id = NEW.product_id AND f.branch_id = NEW.branch_id
          AND NEW.movement_date = f.closed_on AND NEW.quantity_in = l.quantity AND NEW.value_in = l.landed_total
          AND NEW.document_number = f.number) THEN
    RAISE EXCEPTION 'stock_movement %: an IMPORTACION of an import file is one line of its closed file, at its branch, date, quantity and landed total (BR-PUR-019)',
      NEW.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER stock_movement_import_file_tg
  AFTER INSERT ON stock_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'IMPORT_FILE') EXECUTE FUNCTION stock_movement_import_file_check();

-- ---- 4. an invoice of a file is voided only while the file is open --------------------------------------------------------------

CREATE FUNCTION supplier_invoice_import_void() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f  record;
BEGIN
  -- No lock here: the close takes the file, then the invoices FOR SHARE, which already blocks this update (one lock order).
  SELECT status, number INTO f FROM public.import_file WHERE tenant_id = NEW.tenant_id AND id = NEW.import_file_id;
  IF f.status IS DISTINCT FROM 'ABIERTO' THEN
    RAISE EXCEPTION 'supplier_invoice %: its import file % is not open, so the invoice stays (BR-PUR-019, c-37 a)', NEW.number, f.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER supplier_invoice_import_void_tg BEFORE UPDATE OF status ON supplier_invoice
  FOR EACH ROW WHEN (NEW.status = 'ANULADA' AND OLD.status <> 'ANULADA' AND NEW.import_file_id IS NOT NULL)
  EXECUTE FUNCTION supplier_invoice_import_void();

-- ---- the lookups of the agreement (BR-PUR-019): by the file the entry and the movements name; one IMPORTACION per product and file ----

CREATE INDEX journal_entry_import_file_idx ON journal_entry (tenant_id, document_id) WHERE document_type = 'IMPORT_FILE';
CREATE UNIQUE INDEX stock_movement_import_file_uq ON stock_movement (tenant_id, document_id, product_id) WHERE document_type = 'IMPORT_FILE';

-- ---- grants -----------------------------------------------------------------------------------------------------------------------

GRANT UPDATE (current_round_id, close_requested_by, close_requested_at, close_fingerprint, close_account_id, close_total,
  close_entry_id, closed_on) ON import_file TO bba_app;
GRANT UPDATE (base_gtq, allocated, landed_total) ON import_file_line TO bba_app;
GRANT EXECUTE ON FUNCTION import_file_close_agrees(uuid, uuid) TO bba_app;
