-- What is owed back to a customer on a credit sale, T-REF stage 4 (2026-12-24; docs/decisions/lists/v344/T-REF.md "REF-B"; V344:Q3).
-- Owning module: sales (sales.sal). Implements: BR-SAL-050; BR-SAL-021, BR-SAL-040, BR-CLI-005, BR-JRN-016, BR-JRN-019 as revised;
-- UC-SAL-038, UC-SAL-041, UC-SAL-010, UC-SAL-011, UC-SAL-012, UC-SAL-033.
--
-- Per sale: T its total, N its authorised credit notes, M the money received, W the IVA withheld, B its abonos. What is moved to the
-- payable is P = greatest(N + M + W + B - T, refunds posted, 0) and the balance T - N - M - W - B + P. Each ledger effect on the payable
-- is one row of customer_refund_movement: a note's credit to it (NOTA), its reversal (NOTA_ANULADA) and a transfer entry between the
-- payable and the receivable (TRASLADO); stage 5 writes REEMBOLSO and REEMBOLSO_ANULADO. The first three kinds add up to P. Deferred checks
-- prove that at commit after every event that moves N, M, W or B. No backfill: a note never exceeded the open balance before this file.
-- customer_refund_movement is written once, so it has no version or updated_*: created_by and created_at say who and when.
--
-- The line guard (BR-JRN-016, restated below) exempts a transfer's lines, and a note's credit to the payable, from the active-account
-- and required-dimension checks: a transfer must never stop a cheque's return.
--
-- 1 ---------------------------------------------------------------------------------------------------------------------------------
ALTER TABLE sale_note
  ADD COLUMN refund_payable_amount bigint NOT NULL DEFAULT 0,
  ADD COLUMN refund_payable_account_id uuid;
ALTER TABLE sale_note
  ADD CONSTRAINT sale_note_refund_payable_ck CHECK (
    refund_payable_amount BETWEEN 0 AND total
    AND (refund_payable_amount > 0) = (refund_payable_account_id IS NOT NULL)
    AND (refund_payable_amount = 0 OR (type = 'NCV' AND refund_form = 'SALDO' AND status IN ('AUTORIZADA', 'ANULADA')))),
  ADD CONSTRAINT sale_note_refund_payable_account_fk FOREIGN KEY (tenant_id, refund_payable_account_id) REFERENCES account (tenant_id, id);
-- The foreign key's index: the accounts' guards ask whether a note names one.
CREATE INDEX sale_note_refund_payable_account_idx ON sale_note (tenant_id, refund_payable_account_id)
  WHERE refund_payable_account_id IS NOT NULL;
GRANT UPDATE (refund_payable_amount, refund_payable_account_id) ON sale_note TO bba_app;

CREATE TABLE customer_refund_movement (
  id            uuid        PRIMARY KEY,
  tenant_id     uuid        NOT NULL REFERENCES tenant (id),
  sale_id       uuid        NOT NULL,
  customer_id   uuid        NOT NULL,
  kind          text        NOT NULL CONSTRAINT customer_refund_movement_kind_ck
                              CHECK (kind IN ('NOTA', 'NOTA_ANULADA', 'TRASLADO', 'REEMBOLSO', 'REEMBOLSO_ANULADO')),
  -- Cents, signed: what it adds to what the company owes the customer.
  amount        bigint      NOT NULL CONSTRAINT customer_refund_movement_amount_ck
                              CHECK (amount <> 0 AND amount BETWEEN -1000000000000 AND 1000000000000),
  account_id    uuid        NOT NULL,
  -- The document that caused it.
  document_type text        NOT NULL CONSTRAINT customer_refund_movement_document_ck
                              CHECK (document_type IN ('SALE_NOTE', 'RECEIPT', 'RECEIPT_RETURN', 'CUSTOMER_NOTE', 'CUSTOMER_REFUND')),
  document_id   uuid        NOT NULL,
  -- The entry whose line it is.
  entry_id      uuid        NOT NULL,
  -- The day the receivables reports show it (BR-SAL-021).
  event_date    date        NOT NULL CONSTRAINT customer_refund_movement_date_ck CHECK (event_date >= DATE '2026-01-01'),
  created_at    timestamptz NOT NULL DEFAULT now(),
  created_by    uuid        NOT NULL,
  CONSTRAINT customer_refund_movement_sign_ck CHECK (
    CASE kind WHEN 'NOTA' THEN amount > 0 AND document_type = 'SALE_NOTE'
              WHEN 'NOTA_ANULADA' THEN amount < 0 AND document_type = 'SALE_NOTE'
              WHEN 'REEMBOLSO' THEN amount < 0 AND document_type = 'CUSTOMER_REFUND'
              WHEN 'REEMBOLSO_ANULADO' THEN amount > 0 AND document_type = 'CUSTOMER_REFUND'
              ELSE true END),
  CONSTRAINT customer_refund_movement_sale_fk FOREIGN KEY (tenant_id, sale_id) REFERENCES sale (tenant_id, id),
  CONSTRAINT customer_refund_movement_customer_fk FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id),
  CONSTRAINT customer_refund_movement_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT customer_refund_movement_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id),
  CONSTRAINT customer_refund_movement_entry_uq UNIQUE (tenant_id, entry_id, sale_id)
);
-- A sale's figures (SaleCollections.moved, sale_receipts_hold, sale_refund_movements_agree, the fixed account; UC-SAL-001, UC-SAL-002).
CREATE INDEX customer_refund_movement_sale_idx ON customer_refund_movement (tenant_id, sale_id);
-- A customer's statement, aging and amount owed (UC-SAL-025, UC-SAL-006, UC-CLI-002).
CREATE INDEX customer_refund_movement_customer_idx ON customer_refund_movement (tenant_id, customer_id, event_date);
-- A note's credit to the payable and its reversal, once each (sale_note_entry_agrees).
CREATE UNIQUE INDEX customer_refund_movement_note_uq ON customer_refund_movement (tenant_id, document_id, kind)
  WHERE kind IN ('NOTA', 'NOTA_ANULADA');
-- The account's foreign key.
CREATE INDEX customer_refund_movement_account_idx ON customer_refund_movement (tenant_id, account_id);

ALTER TABLE customer_refund_movement ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer_refund_movement FORCE ROW LEVEL SECURITY;
CREATE POLICY customer_refund_movement_isolation ON customer_refund_movement
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
GRANT SELECT ON customer_refund_movement TO bba_app;
GRANT INSERT (id, tenant_id, sale_id, customer_id, kind, amount, account_id, document_type, document_id, entry_id, event_date, created_at,
  created_by) ON customer_refund_movement TO bba_app;

-- 2 ---------------------------------------------------------------------------------------------------------------------------------
-- A movement is written once, on a credit sale and its customer; the sale's first one fixes the payable account (the role's then), which is
-- never the account the sale debited.
CREATE FUNCTION customer_refund_movement_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s      record;
  fixed  uuid;
BEGIN
  IF TG_OP <> 'INSERT' THEN
    RAISE EXCEPTION 'customer_refund_movement: a movement is written once (BR-SAL-050)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, condition, customer_id, entry_id INTO s FROM public.sale
   WHERE tenant_id = NEW.tenant_id AND id = NEW.sale_id FOR NO KEY UPDATE;
  IF NOT FOUND OR s.condition IS DISTINCT FROM 'CREDITO' OR s.customer_id IS DISTINCT FROM NEW.customer_id THEN
    RAISE EXCEPTION 'customer_refund_movement: a movement is of a credit sale and its customer (BR-SAL-050)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT m.account_id INTO fixed FROM public.customer_refund_movement m
   WHERE m.tenant_id = NEW.tenant_id AND m.sale_id = NEW.sale_id ORDER BY m.created_at, m.id LIMIT 1;
  IF fixed IS NULL THEN
    SELECT a.account_id INTO fixed FROM public.system_account a WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CUSTOMER_REFUNDS_PAYABLE';
  END IF;
  IF NEW.account_id IS DISTINCT FROM fixed OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = NEW.tenant_id AND l.entry_id = s.entry_id AND l.line_no = 1 AND l.account_id = NEW.account_id) THEN
    RAISE EXCEPTION 'sale %: what is owed on it is on the payable account its first movement fixed, never the one it debited (BR-SAL-050)',
      s.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER customer_refund_movement_guard_tg BEFORE INSERT OR UPDATE ON customer_refund_movement
  FOR EACH ROW EXECUTE FUNCTION customer_refund_movement_guard();
CREATE TRIGGER customer_refund_movement_no_delete_tg BEFORE DELETE ON customer_refund_movement FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER customer_refund_movement_no_truncate_tg BEFORE TRUNCATE ON customer_refund_movement
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
CREATE TRIGGER customer_refund_movement_balance_tg AFTER INSERT ON customer_refund_movement
  FOR EACH ROW EXECUTE FUNCTION customer_balance_write();

-- The sale's movements add up to what its money and credit call for: P = greatest(N + M + W + B - T, refunds posted, 0), with T 0 once it
-- is voided.
CREATE FUNCTION sale_refund_movements_agree(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s         record;
  paid      numeric;
  moved     numeric;
  refunded  numeric;
BEGIN
  SELECT number, status, total INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale FOR NO KEY UPDATE;
  SELECT coalesce(sum(y.amount), 0) INTO paid FROM (
    SELECT x.amount FROM public.receipt_application x
      JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
     WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO'
    UNION ALL
    SELECT a.amount FROM public.customer_note_application a
      JOIN public.customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id
     WHERE a.tenant_id = p_tenant AND a.sale_id = p_sale AND n.status = 'CONTABILIZADA'
    UNION ALL
    SELECT t.total FROM public.sale_note t
     WHERE t.tenant_id = p_tenant AND t.sale_id = p_sale AND t.type = 'NCV' AND t.refund_form = 'SALDO' AND t.status = 'AUTORIZADA') y;
  SELECT coalesce(sum(m.amount) FILTER (WHERE m.kind IN ('NOTA', 'NOTA_ANULADA', 'TRASLADO')), 0),
         -coalesce(sum(m.amount) FILTER (WHERE m.kind IN ('REEMBOLSO', 'REEMBOLSO_ANULADO')), 0)
    INTO moved, refunded FROM public.customer_refund_movement m WHERE m.tenant_id = p_tenant AND m.sale_id = p_sale;
  IF moved <> greatest(paid - CASE WHEN s.status = 'ANULADA' THEN 0 ELSE s.total END, refunded, 0) THEN
    RAISE EXCEPTION 'sale %: % is moved to what is owed to the customer, where its receipts, abonos and credit notes (%) over its total call for % (BR-SAL-050)',
      s.number, moved, paid, greatest(paid - CASE WHEN s.status = 'ANULADA' THEN 0 ELSE s.total END, refunded, 0)
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;
GRANT EXECUTE ON FUNCTION sale_refund_movements_agree(uuid, uuid) TO bba_app;

-- A transfer's entry: the AJ of its movement, two lines, the receivable line copying the account and dimensions of the sale's line 1 and the
-- payable the movement's account with the same dimensions; to the payable debits the receivable, back credits it. Its dates are proved
-- at the commit of the row: a later movement may be dated after it, so the function is not a check to run again over old rows.
CREATE FUNCTION customer_refund_transfer_agrees(p_tenant uuid, p_movement uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  m    record;
  sl   record;
  dr   uuid;
  cr   uuid;
BEGIN
  SELECT * INTO m FROM public.customer_refund_movement WHERE tenant_id = p_tenant AND id = p_movement AND kind = 'TRASLADO';
  IF NOT FOUND THEN
    RAISE EXCEPTION 'customer_refund_movement: a transfer entry is its movement''s (BR-JRN-014)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT l.account_id, l.branch_id, l.cost_center_id, l.business_line_id, l.project_id INTO sl
    FROM public.sale s JOIN public.journal_entry_line l ON l.tenant_id = s.tenant_id AND l.entry_id = s.entry_id AND l.line_no = 1
   WHERE s.tenant_id = p_tenant AND s.id = m.sale_id;
  dr := CASE WHEN m.amount > 0 THEN sl.account_id ELSE m.account_id END;
  cr := CASE WHEN m.amount > 0 THEN m.account_id ELSE sl.account_id END;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = p_tenant AND e.id = m.entry_id AND e.origin = 'SALES' AND e.type = 'AJ'
          AND e.document_type = 'CUSTOMER_REFUND_TRANSFER' AND e.document_id = m.id AND e.document_purpose = 'MAIN'
          AND e.total = abs(m.amount) AND e.line_count = 2 AND e.status = 'POSTED')
     OR (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = p_tenant AND l.entry_id = m.entry_id) <> 2
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = p_tenant AND l.entry_id = m.entry_id
          AND NOT (((l.line_no = 1 AND l.debit = abs(m.amount) AND l.credit = 0 AND l.account_id = dr)
                    OR (l.line_no = 2 AND l.credit = abs(m.amount) AND l.debit = 0 AND l.account_id = cr))
               AND l.branch_id IS NOT DISTINCT FROM sl.branch_id AND l.cost_center_id IS NOT DISTINCT FROM sl.cost_center_id
               AND l.business_line_id IS NOT DISTINCT FROM sl.business_line_id AND l.project_id IS NOT DISTINCT FROM sl.project_id)) THEN
    RAISE EXCEPTION 'customer_refund_movement: a transfer''s entry debits and credits the payable and the sale''s receivable line for its amount (BR-SAL-050, BR-JRN-016)'
      USING ERRCODE = 'check_violation';
  END IF;
  -- The entry's document date is what the posting was asked for (its entry_date follows it, or is later only when that month is closed,
  -- which the ledger's insert guard proves; BR-JRN-018): never after the day the reports show the movement, and for a transfer that lowers
  -- the payable never before the sale's other movements, so the payable is never below 0 at any date.
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = p_tenant AND e.id = m.entry_id AND e.document_date <= m.event_date
          AND (m.amount > 0 OR e.document_date >= ALL (
                 SELECT o.event_date FROM public.customer_refund_movement o
                  WHERE o.tenant_id = p_tenant AND o.sale_id = m.sale_id AND o.id <> m.id))) THEN
    RAISE EXCEPTION 'customer_refund_movement: a transfer is dated no later than its event, and one that lowers the payable no earlier than the sale''s other movements (BR-SAL-050)'
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;
GRANT EXECUTE ON FUNCTION customer_refund_transfer_agrees(uuid, uuid) TO bba_app;

CREATE FUNCTION customer_refund_movement_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n  record;
BEGIN
  IF NEW.kind IN ('REEMBOLSO', 'REEMBOLSO_ANULADO') THEN
    RAISE EXCEPTION 'customer_refund_movement: there is no refund document yet (T-REF stage 5)' USING ERRCODE = 'check_violation';
  ELSIF NEW.kind IN ('NOTA', 'NOTA_ANULADA') THEN
    SELECT sale_id, entry_id, refund_payable_amount INTO n FROM public.sale_note WHERE tenant_id = NEW.tenant_id AND id = NEW.document_id;
    IF NOT FOUND OR n.sale_id <> NEW.sale_id OR abs(NEW.amount) <> n.refund_payable_amount
       OR (NEW.kind = 'NOTA' AND NEW.entry_id IS DISTINCT FROM n.entry_id)
       OR (NEW.kind = 'NOTA_ANULADA' AND NOT EXISTS (SELECT 1 FROM public.journal_entry e
                                                      WHERE e.tenant_id = NEW.tenant_id AND e.id = NEW.entry_id AND e.reversal_of = n.entry_id)) THEN
      RAISE EXCEPTION 'customer_refund_movement: a note''s movement is what its entry, or its reversal, moved to the payable (BR-SAL-050)'
        USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.sale_note_entry_agrees(NEW.tenant_id, NEW.document_id);
  ELSE
    -- The document that caused a transfer is of the sale.
    IF NOT (CASE NEW.document_type
              WHEN 'RECEIPT' THEN EXISTS (SELECT 1 FROM public.receipt_application x
                                           WHERE x.tenant_id = NEW.tenant_id AND x.receipt_id = NEW.document_id AND x.sale_id = NEW.sale_id)
              WHEN 'RECEIPT_RETURN' THEN EXISTS (SELECT 1 FROM public.receipt_return t
                                                   JOIN public.receipt_application x
                                                     ON x.tenant_id = t.tenant_id AND x.receipt_id = t.receipt_id
                                                  WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.document_id AND x.sale_id = NEW.sale_id)
              WHEN 'CUSTOMER_NOTE' THEN EXISTS (SELECT 1 FROM public.customer_note_application a
                                                 WHERE a.tenant_id = NEW.tenant_id AND a.note_id = NEW.document_id AND a.sale_id = NEW.sale_id)
              WHEN 'SALE_NOTE' THEN EXISTS (SELECT 1 FROM public.sale_note t
                                             WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.document_id AND t.sale_id = NEW.sale_id)
              ELSE false END) THEN
      RAISE EXCEPTION 'customer_refund_movement: a transfer is caused by a document of its sale (BR-SAL-050)' USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.customer_refund_transfer_agrees(NEW.tenant_id, NEW.id);
  END IF;
  PERFORM public.sale_refund_movements_agree(NEW.tenant_id, NEW.sale_id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER customer_refund_movement_check_tg AFTER INSERT ON customer_refund_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION customer_refund_movement_check();

CREATE FUNCTION journal_entry_refund_transfer_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.customer_refund_movement m
                  WHERE m.tenant_id = NEW.tenant_id AND m.id = NEW.document_id AND m.entry_id = NEW.id AND m.kind = 'TRASLADO') THEN
    RAISE EXCEPTION 'journal_entry %: a transfer entry is its movement''s (BR-JRN-014)', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  -- Never voided: what moves back is another transfer.
  PERFORM public.customer_refund_transfer_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER journal_entry_refund_transfer_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'CUSTOMER_REFUND_TRANSFER') EXECUTE FUNCTION journal_entry_refund_transfer_check();

-- The events that move N, M, W or B prove the movements at commit (a receipt's insert is held by sale_receipts_hold already: it can only
-- raise what is applied).
CREATE FUNCTION sale_refund_events_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'receipt' THEN
    PERFORM public.sale_refund_movements_agree(NEW.tenant_id, x.sale_id)
       FROM (SELECT DISTINCT a.sale_id FROM public.receipt_application a
              WHERE a.tenant_id = NEW.tenant_id AND a.receipt_id = NEW.id AND a.sale_id IS NOT NULL ORDER BY a.sale_id) x;
  ELSIF TG_TABLE_NAME = 'customer_note' THEN
    PERFORM public.sale_refund_movements_agree(NEW.tenant_id, x.sale_id)
       FROM (SELECT DISTINCT a.sale_id FROM public.customer_note_application a
              WHERE a.tenant_id = NEW.tenant_id AND a.note_id = NEW.id AND a.sale_id IS NOT NULL ORDER BY a.sale_id) x;
  ELSIF NEW.type = 'NCV' AND NEW.refund_form = 'SALDO' THEN
    PERFORM public.sale_refund_movements_agree(NEW.tenant_id, NEW.sale_id);
  END IF;
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER receipt_refund_movements_tg AFTER UPDATE OF status ON receipt DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sale_refund_events_check();
CREATE CONSTRAINT TRIGGER customer_note_refund_movements_tg AFTER UPDATE OF status ON customer_note DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sale_refund_events_check();
CREATE CONSTRAINT TRIGGER sale_note_refund_movements_tg AFTER UPDATE OF status ON sale_note DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sale_refund_events_check();

-- 3 ---------------------------------------------------------------------------------------------------------------------------------
-- Restatements, each from its newest text (CREATE OR REPLACE keeps owner, grants and security attributes).

-- sale_receipts_hold, from V20261214570000: net of what was moved to the payable, with BR-SAL-050's two caps. The caps live here and not
-- in sale_note_caps because a return's void reaches this function only.
CREATE OR REPLACE FUNCTION sale_receipts_hold(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s     record;
  held  numeric;
  notes numeric;
  bonos numeric;
  moved numeric;
  w     record;
  cap   bigint;
BEGIN
  SELECT number, status, fel_status, total, vat_total INTO s FROM public.sale
   WHERE tenant_id = p_tenant AND id = p_sale FOR NO KEY UPDATE;
  -- 15c: what the posted receipts and the posted abonos apply.
  SELECT coalesce(sum(y.amount), 0), coalesce(sum(y.amount) FILTER (WHERE y.source = 'N'), 0),
         coalesce(sum(y.amount) FILTER (WHERE y.source = 'A'), 0) INTO held, notes, bonos FROM (
    SELECT x.amount, 'R' AS source FROM public.receipt_application x
      JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
     WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO'
    UNION ALL
    SELECT a.amount, 'A' FROM public.customer_note_application a
      JOIN public.customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id
     WHERE a.tenant_id = p_tenant AND a.sale_id = p_sale AND n.status = 'CONTABILIZADA'
    UNION ALL
    -- 15d (BR-SAL-040): a credit note refunded to the sale's balance (SALDO) lowers it while it is authorised.
    SELECT t.total, 'N' FROM public.sale_note t
     WHERE t.tenant_id = p_tenant AND t.sale_id = p_sale AND t.type = 'NCV' AND t.refund_form = 'SALDO' AND t.status = 'AUTORIZADA') y;
  IF held > 0 AND (s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO') THEN
    RAISE EXCEPTION 'sale %: a % / % sale has a posted receipt or abono (BR-SAL-011, BR-SAL-017, BR-SAL-040)', s.number, s.status, s.fel_status
      USING ERRCODE = 'check_violation';
  END IF;
  -- T-REF stage 4 (BR-SAL-050): what was moved to the payable no longer counts against the total.
  SELECT coalesce(sum(m.amount), 0) INTO moved FROM public.customer_refund_movement m
   WHERE m.tenant_id = p_tenant AND m.sale_id = p_sale AND m.kind IN ('NOTA', 'NOTA_ANULADA', 'TRASLADO');
  IF held - moved > s.total THEN
    RAISE EXCEPTION 'sale %: its posted receipts and abonos apply % of a total of % (BR-SAL-017, BR-SAL-036, BR-SAL-040)', s.number, held - moved, s.total
      USING ERRCODE = 'check_violation';
  END IF;
  -- The money received, the IVA withheld and the abonos never pass the total: a receipt or an abono applies to an open balance only.
  IF held - notes > s.total THEN
    RAISE EXCEPTION 'sale %: what was received, withheld and credited by abonos is % of a total of % (BR-SAL-050)', s.number, held - notes, s.total
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, coalesce(sum(x.vat_withheld), 0) AS withheld INTO w
    FROM public.receipt_application x
    JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
   WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO' AND x.vat_withheld > 0;
  IF w.n > 1 THEN
    RAISE EXCEPTION 'sale %: % posted receipts withhold its IVA; at most one does (BR-SAL-035)', s.number, w.n
      USING ERRCODE = 'check_violation';
  END IF;
  -- 14f (BR-SAL-035): at most one live receipt withholds the sale's IVA, and never more than 15 % of it, half up (the security review
  -- of 2026-12-11; before it, the whole IVA).
  -- T-REF stage 4 (BR-SAL-050): the credit notes, the IVA withheld and the abonos never pass the total, so what is owed back to the
  -- customer is never above the money received and the IVA withheld is never owed.
  IF notes + bonos + w.withheld > s.total THEN
    RAISE EXCEPTION 'sale %: its credit notes, its IVA withheld and its abonos add up to % of a total of % (BR-SAL-050)',
      s.number, notes + bonos + w.withheld, s.total USING ERRCODE = 'check_violation';
  END IF;
  cap := (s.vat_total * 1500 + 5000) / 10000;
  IF w.withheld > cap THEN
    RAISE EXCEPTION 'sale %: its IVA withheld % is above 15 %% of its IVA %, % (BR-SAL-035)', s.number, w.withheld, s.vat_total, cap
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- customer_balance_write, from V20261214570000: the movements' branch (SECURITY DEFINER and search path kept).
CREATE OR REPLACE FUNCTION customer_balance_write() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n      bigint;
  delta  bigint;
BEGIN
  IF TG_TABLE_NAME = 'customer_note' THEN
    -- 15c (BR-SAL-036, BR-CLI-005): a posted cargo adds to the balance, a posted abono lowers it, and a void gives it back. The row is
    -- created when missing (a cargo to a customer with no credit sale has none yet). An abono over the balance is refused by the table's check.
    IF OLD.status = 'PENDIENTE' AND NEW.status = 'CONTABILIZADA' THEN
      delta := CASE NEW.kind WHEN 'CARGO' THEN NEW.amount ELSE -NEW.amount END;
    ELSIF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
      delta := CASE NEW.kind WHEN 'CARGO' THEN -NEW.amount ELSE NEW.amount END;
    ELSE
      RETURN NULL;
    END IF;
    -- The update comes first: a negative delta in an insert's proposed row would break the balance's check before the conflict is seen.
    UPDATE public.customer_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id AND customer_id = NEW.customer_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n = 0 THEN
      IF delta < 0 THEN
        RAISE EXCEPTION 'customer_balance: no balance for the customer of a customer note' USING ERRCODE = 'check_violation';
      END IF;
      INSERT INTO public.customer_balance (tenant_id, customer_id, balance) VALUES (NEW.tenant_id, NEW.customer_id, delta)
      ON CONFLICT (tenant_id, customer_id) DO UPDATE SET balance = public.customer_balance.balance + EXCLUDED.balance;
    END IF;
    RETURN NULL;
  END IF;
  IF TG_TABLE_NAME = 'sale_note' THEN
    -- 15d (BR-SAL-040, BR-CLI-005): an authorised credit note refunded to the sale's balance lowers the customer's balance, and its
    -- cancellation gives it back. Any other form (stage 4) leaves the balance as it is.
    IF NEW.type = 'NDV' THEN
      -- 15d stage 5 (BR-SAL-041, BR-CLI-005): an authorised debit note adds to the balance and its cancellation gives it back. The row is
      -- created when missing (a debit note on a cash sale of a customer with no credit sale has none yet), as a cargo's.
      IF OLD.status = 'PENDIENTE' AND NEW.status = 'AUTORIZADA' THEN
        delta := NEW.total;
      ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'ANULADA' THEN
        delta := -NEW.total;
      ELSE
        RETURN NULL;
      END IF;
      UPDATE public.customer_balance SET balance = balance + delta
       WHERE tenant_id = NEW.tenant_id AND customer_id = NEW.customer_id;
      GET DIAGNOSTICS n = ROW_COUNT;
      IF n = 0 THEN
        IF delta < 0 THEN
          RAISE EXCEPTION 'customer_balance: no balance for the customer of a debit note' USING ERRCODE = 'check_violation';
        END IF;
        INSERT INTO public.customer_balance (tenant_id, customer_id, balance) VALUES (NEW.tenant_id, NEW.customer_id, delta)
        ON CONFLICT (tenant_id, customer_id) DO UPDATE SET balance = public.customer_balance.balance + EXCLUDED.balance;
      END IF;
      RETURN NULL;
    END IF;
    IF NEW.refund_form IS DISTINCT FROM 'SALDO' THEN
      RETURN NULL;
    ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'AUTORIZADA' THEN
      delta := -NEW.total;
    ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'ANULADA' THEN
      delta := NEW.total;
    ELSE
      RETURN NULL;
    END IF;
    UPDATE public.customer_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id AND customer_id = NEW.customer_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'customer_balance: no balance for the customer of a credit note' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  IF TG_TABLE_NAME = 'receipt' THEN
    -- 14f (BR-SAL-019 as revised, BR-CLI-005): a receipt moves the balance by its applications' sum, the money received plus the IVA
    -- withheld.
    IF TG_OP = 'INSERT' THEN
      delta := -(NEW.amount + NEW.vat_withheld);
    ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO' THEN
      delta := NEW.amount + NEW.vat_withheld;
    -- BR-CLI-005, BR-SAL-022 (10a-2): a returned cheque's receipt stops counting, and counts again at its return's void.
    ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'DEVUELTO' THEN
      delta := NEW.amount + NEW.vat_withheld;
    ELSIF OLD.status = 'DEVUELTO' AND NEW.status = 'CONTABILIZADO' THEN
      delta := -(NEW.amount + NEW.vat_withheld);
    ELSE
      RETURN NULL;
    END IF;
    UPDATE public.customer_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id AND customer_id = NEW.customer_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'customer_balance: no balance for the customer of a receipt' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  IF TG_TABLE_NAME = 'customer_refund_movement' THEN
    -- T-REF stage 4 (BR-SAL-050, BR-CLI-005): what moves to the payable is added back to what the customer owes, since the documents that
    -- moved it lowered the balance by their whole amount; a refund (stage 5) pays the payable and leaves the balance as it is.
    IF NEW.kind IN ('REEMBOLSO', 'REEMBOLSO_ANULADO') THEN
      RETURN NULL;
    END IF;
    UPDATE public.customer_balance SET balance = balance + NEW.amount
     WHERE tenant_id = NEW.tenant_id AND customer_id = NEW.customer_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'customer_balance: no balance for the customer of a refund movement' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  IF NEW.condition <> 'CREDITO' THEN
    RETURN NULL;
  END IF;
  IF TG_OP = 'INSERT' THEN
    INSERT INTO public.customer_balance (tenant_id, customer_id, balance) VALUES (NEW.tenant_id, NEW.customer_id, NEW.total)
    ON CONFLICT (tenant_id, customer_id) DO UPDATE SET balance = public.customer_balance.balance + EXCLUDED.balance;
  ELSIF OLD.status = 'EMITIDA' AND NEW.status = 'ANULADA' THEN
    UPDATE public.customer_balance SET balance = balance - OLD.total
     WHERE tenant_id = OLD.tenant_id AND customer_id = OLD.customer_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'customer_balance: no balance for the customer of an annulled sale' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NULL;
END
$$;

-- customer_balance_drift, from V20261214570000: the movements' union member.
CREATE OR REPLACE FUNCTION customer_balance_drift()
RETURNS TABLE (customer_id uuid, stored_balance bigint, sold_balance numeric)
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH stored AS (
    SELECT b.customer_id, b.balance FROM public.customer_balance b WHERE b.tenant_id = public.app_current_tenant()
  ), sold AS (
    SELECT x.customer_id, sum(x.amount) AS balance FROM (
      SELECT s.customer_id, s.total AS amount FROM public.sale s
       WHERE s.tenant_id = public.app_current_tenant() AND s.status = 'EMITIDA' AND s.condition = 'CREDITO'
      UNION ALL
      -- 14f: a posted receipt counts its applications' sum, the money received plus the IVA withheld.
      SELECT r.customer_id, -(r.amount + r.vat_withheld) FROM public.receipt r
       WHERE r.tenant_id = public.app_current_tenant() AND r.status = 'CONTABILIZADO'
      UNION ALL
      -- 15c: a posted cargo adds, a posted abono lowers.
      SELECT n.customer_id, CASE n.kind WHEN 'CARGO' THEN n.amount ELSE -n.amount END FROM public.customer_note n
       WHERE n.tenant_id = public.app_current_tenant() AND n.status = 'CONTABILIZADA'
      UNION ALL
      -- 15d: an authorised credit note refunded to the sale's balance lowers it.
      SELECT t.customer_id, -t.total FROM public.sale_note t
       WHERE t.tenant_id = public.app_current_tenant() AND t.refund_form = 'SALDO' AND t.status = 'AUTORIZADA'
      UNION ALL
      -- 15d stage 5: an authorised debit note adds.
      SELECT t.customer_id, t.total FROM public.sale_note t
       WHERE t.tenant_id = public.app_current_tenant() AND t.type = 'NDV' AND t.status = 'AUTORIZADA'
      UNION ALL
      -- T-REF stage 4: what was moved to the payable is owed again on the balance.
      SELECT m.customer_id, m.amount FROM public.customer_refund_movement m
       WHERE m.tenant_id = public.app_current_tenant() AND m.kind IN ('NOTA', 'NOTA_ANULADA', 'TRASLADO')
    ) x
    GROUP BY x.customer_id
  )
  SELECT coalesce(t.customer_id, v.customer_id), t.balance, v.balance
    FROM stored t FULL JOIN sold v ON v.customer_id = t.customer_id
   WHERE coalesce(t.balance, 0) <> coalesce(v.balance, 0)
   ORDER BY 1
$$;

-- journal_entry_line_account_guard, from V20261214570000: the transfer's and the refund's copied lines, in its six places.
CREATE OR REPLACE FUNCTION journal_entry_line_account_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE a.role <> 'POSTING'
       OR (a.status <> 'ACTIVE' AND NOT n.closing
           AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)
                    -- T-REF stage 4 (BR-SAL-050): a transfer between the payable and the receivable copies the sale's line on both sides;
                    -- stage 5's refund debits the payable account its sale's first movement fixed. The payable line is no copy: it, and
                    -- a note's credit to the payable (the clause above), are exempt on purpose, so that a cheque's return is never
                    -- stopped by the state of that account (BR-JRN-016, BR-SAL-050).
                    OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_REFUND_TRANSFER')
                    OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'CUSTOMER_REFUND' AND n.debit > 0)))
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual entry uses active posting accounts (BR-JRN-003, BR-JRN-011, BR-JRN-015)';
  END IF;
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE ((a.require_cost_center AND n.cost_center_id IS NULL)
           OR (a.require_business_line AND n.business_line_id IS NULL)
           OR (a.require_project AND n.project_id IS NULL))
      AND NOT n.closing
      AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
               OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
               OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)
               OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)
                    -- T-REF stage 4 (BR-SAL-050): a transfer between the payable and the receivable copies the sale's line on both sides;
                    -- stage 5's refund debits the payable account its sale's first movement fixed.
                    OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_REFUND_TRANSFER')
                    OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'CUSTOMER_REFUND' AND n.debit > 0))
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line carries the dimensions its account requires (BR-JRN-013, BR-JRN-015)';
  END IF;
  -- Each kind: the distinct values of the checked lines that are not copied, locked shared in id order, then read. The locking
  -- select is aggregated over, never filtered from outside (db-reviewer, 2026-11-20). A statement inserts the lines of one tenant.
  IF coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.branch v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.branch_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.branch_id IS NOT NULL
          AND NOT n.closing
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)
                    -- T-REF stage 4 (BR-SAL-050): a transfer between the payable and the receivable copies the sale's line on both sides;
                    -- stage 5's refund debits the payable account its sale's first movement fixed.
                    OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_REFUND_TRANSFER')
                    OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'CUSTOMER_REFUND' AND n.debit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.cost_center v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.cost_center_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.cost_center_id IS NOT NULL
          AND NOT n.closing
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)
                    -- T-REF stage 4 (BR-SAL-050): a transfer between the payable and the receivable copies the sale's line on both sides;
                    -- stage 5's refund debits the payable account its sale's first movement fixed.
                    OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_REFUND_TRANSFER')
                    OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'CUSTOMER_REFUND' AND n.debit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.business_line v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.business_line_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.business_line_id IS NOT NULL
          AND NOT n.closing
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)
                    -- T-REF stage 4 (BR-SAL-050): a transfer between the payable and the receivable copies the sale's line on both sides;
                    -- stage 5's refund debits the payable account its sale's first movement fixed.
                    OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_REFUND_TRANSFER')
                    OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'CUSTOMER_REFUND' AND n.debit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.project v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.project_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.project_id IS NOT NULL
          AND NOT n.closing
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_NOTE' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)
                    -- T-REF stage 4 (BR-SAL-050): a transfer between the payable and the receivable copies the sale's line on both sides;
                    -- stage 5's refund debits the payable account its sale's first movement fixed.
                    OR (e.origin = 'SALES' AND e.type = 'AJ' AND e.document_type = 'CUSTOMER_REFUND_TRANSFER')
                    OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'CUSTOMER_REFUND' AND n.debit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line carries active dimension values only (BR-JRN-013, BR-JRN-015)';
  END IF;
  -- BR-JRN-017 (slice 12e): a line of a MANUAL entry on an account with a partner kind (BR-COA-008) carries a partner of that kind,
  -- copied from its entry by journal_entry_line_copy_entry. Its own block, for MANUAL entries only: a module's posting carries no
  -- partner (D2), and a reversal copies its original's whatever the account says now.
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin = 'MANUAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE a.partner_kind IS NOT NULL AND n.partner_kind IS DISTINCT FROM a.partner_kind
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line on an account with a partner kind names a partner of that kind (BR-JRN-017)';
  END IF;
  -- BR-JRN-021 (slice 22): a line on a result account (families 4 to 6) dated in a year with a live closing is refused, except the
  -- closing's own lines and their reversal's (`closing`). Lines on families 1 to 3 are not refused. A reading of `year_close` that
  -- the application's posting and void make again under the December period's lock (the approval holds every open period of the
  -- year `FOR NO KEY UPDATE`), so this is the backstop.
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id AND left(a.code, 1) IN ('4', '5', '6')
    JOIN public.year_close y ON y.tenant_id = n.tenant_id AND y.status = 'CONTABILIZADO'
                            AND y.fiscal_year = extract(year FROM n.entry_date)::integer
    WHERE NOT n.closing
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a result account takes no line in a year whose closing entry stands (BR-JRN-021)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

-- sale_note_guard, from V20261213960100: the two columns the authorisation decides.
CREATE OR REPLACE FUNCTION sale_note_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r        record;
  own      text[];
  queue    text[] := ARRAY['fel_attempts', 'fel_next_attempt_at', 'fel_claimed_until', 'fel_last_error'];
  trace    text[] := ARRAY['updated_at', 'updated_by', 'version'];
  entry_on     date;
  entry_period text;
  q        record;
  decided  text[] := ARRAY['status', 'fel_status', 'returns_account_id', 'vat_account_id', 'receivable_account_id', 'entry_id',
                           'cost_entry_id', 'authorised_by', 'authorised_at', 'book_date',
                           'refund_payable_amount', 'refund_payable_account_id'];
BEGIN
  SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'SALE_NOTE' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'sale_note %: the round is not this note''s', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    -- BR-SAL-002: a new note is PENDIENTE with its first round, just submitted by its requester.
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR NEW.fel_attempts <> 0 OR NEW.refund_payable_amount <> 0
       OR r.status <> 'OPEN' OR r.number <> 1
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT')
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                         AND actor_id = NEW.created_by) THEN
      RAISE EXCEPTION 'sale_note %: a new note is PENDIENTE at version 1 with its first round, just submitted by its requester (BR-SAL-002)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- The certifier's queue moves with no new version (the sale's outbox rows do not either).
  IF OLD.status = 'AUTORIZADA' AND NEW.status = 'AUTORIZADA' AND OLD.fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE')
     AND NEW.fel_status IS NOT DISTINCT FROM OLD.fel_status
     AND (to_jsonb(NEW) - queue) IS NOT DISTINCT FROM (to_jsonb(OLD) - queue) THEN
    RETURN NEW;
  END IF;

  IF OLD.status = 'PENDIENTE' AND NEW.status = 'AUTORIZADA' THEN
    own := queue || trace || decided;
    -- The approval authorises it: its round approved by the updater, who is not the requester; the accounts are the roles' now.
    IF r.status <> 'APPROVED' OR NEW.updated_by IS NOT DISTINCT FROM NEW.created_by OR NEW.authorised_by IS DISTINCT FROM NEW.updated_by
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'APPROVE'
                         AND actor_id IS NOT DISTINCT FROM NEW.updated_by)
       OR NEW.fel_status IS DISTINCT FROM 'PENDIENTE' THEN
      RAISE EXCEPTION 'sale_note %: AUTORIZADA only with its round approved by the updater, who did not request it, and its DTE pending (BR-SAL-002)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- Slice 15d stage 4 (BR-SAL-040): where the refund leaves from. EFECTIVO: the CASH role's account and an open session of the
    -- requester at the note's branch (the till's, shared so that a close waits); BANCO: an active GTQ bank account's ledger account;
    -- SALDO: the sale's receivable account (the entry's agreement proves it is the copied line).
    IF NEW.refund_form = 'EFECTIVO' THEN
      SELECT status, cashier_id, branch_id INTO q FROM public.cash_session
       WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR SHARE;
      IF q.status IS DISTINCT FROM 'ABIERTA' OR q.cashier_id IS DISTINCT FROM NEW.created_by OR q.branch_id IS DISTINCT FROM NEW.branch_id
         OR NOT EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.role = 'CASH'
                         AND s.account_id = NEW.receivable_account_id) THEN
        RAISE EXCEPTION 'sale_note %: a cash refund leaves an open session of its requester at its branch, from the CASH role''s account (BR-SAL-040, BR-POS-004)',
          OLD.number USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NEW.refund_form = 'BANCO' THEN
      IF NOT EXISTS (SELECT 1 FROM public.bank_account b WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id
                      AND b.ledger_account_id = NEW.receivable_account_id AND b.active AND b.currency = 'GTQ') THEN
        RAISE EXCEPTION 'sale_note %: a bank refund credits the ledger account of its active bank account in GTQ (BR-SAL-040)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    -- A note authorised on a co-signature (the till, BR-SAL-042) cites a proof used for this very note: its purpose, its requester, its
    -- co-signer (who authorises it) and the values it was given (the sale, the form, the total).
    IF NEW.co_signature_id IS NOT NULL THEN
      SELECT * INTO q FROM public.co_signature_use(NEW.tenant_id, NEW.co_signature_id);
      IF NOT FOUND OR q.purpose IS DISTINCT FROM 'CREDIT_NOTE' OR q.requester_id IS DISTINCT FROM NEW.created_by
         OR q.cosigner_id IS DISTINCT FROM NEW.authorised_by OR q.used_document_type IS DISTINCT FROM 'SALE_NOTE'
         OR q.used_document_id IS DISTINCT FROM NEW.id OR q.bound->>'saleId' IS DISTINCT FROM NEW.sale_id::text
         OR q.bound->>'refundForm' IS DISTINCT FROM NEW.refund_form OR (q.bound->>'total')::bigint IS DISTINCT FROM NEW.total THEN
        RAISE EXCEPTION 'sale_note %: its co-signature is a CREDIT_NOTE proof of its requester, used for it by who authorises it, for its sale, form and total (BR-SAL-042, BR-AUTH-011)',
          OLD.number USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    -- Slice 15d stage 5 (BR-SAL-041): a debit note has no returns account; it debits its customer's own receivables account, else the
    -- RECEIVABLES role's, and credits the IVA to the IVA debit account (its sales credits are proved copies, sale_note_debit_agrees).
    IF NEW.type = 'NDV' THEN
      IF NEW.returns_account_id IS NOT NULL
         OR NEW.receivable_account_id IS DISTINCT FROM coalesce(
              (SELECT c.receivables_account_id FROM public.customer c WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.customer_id),
              (SELECT s.account_id FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.role = 'RECEIVABLES'))
         OR (NEW.vat > 0 AND NOT EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.role = 'VAT_DEBIT'
                                          AND s.account_id = NEW.vat_account_id)) THEN
        RAISE EXCEPTION 'sale_note %: a debit note debits its customer''s receivables account and credits the IVA debit account (BR-SAL-041)',
          OLD.number USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NOT EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id
                    -- Slice 15d stage 5 (UC-SAL-036 A3): a credit on a customer's advance debits the account its invoice credited.
                    AND s.role = CASE WHEN EXISTS (SELECT 1 FROM public.sale y WHERE y.tenant_id = NEW.tenant_id AND y.id = NEW.sale_id
                                                    AND y.kind = 'ANTICIPO')
                                      THEN 'CUSTOMER_ADVANCES' ELSE 'SALES_RETURNS' END
                    AND s.account_id = NEW.returns_account_id)
       OR (NEW.vat > 0 AND NOT EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.role = 'VAT_DEBIT'
                                        AND s.account_id = NEW.vat_account_id)) THEN
      RAISE EXCEPTION 'sale_note %: its returns (or, on an advance, customer advances) and IVA accounts are those the system roles name (BR-SAL-038, BR-SAL-033)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'RECHAZADA' THEN
    own := queue || trace || ARRAY['status', 'rejection_reason'];
    IF r.status <> 'REJECTED' OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'REJECT'
            AND actor_id IS NOT DISTINCT FROM NEW.updated_by AND reason = NEW.rejection_reason) THEN
      RAISE EXCEPTION 'sale_note %: RECHAZADA only with its round rejected by the updater, with the same reason (BR-SAL-002)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'RETIRADA' THEN
    own := queue || trace || ARRAY['status'];
    -- Amendment 5 of ADR-0017 as extended: the requester withdraws their own pending note.
    IF r.status <> 'WITHDRAWN' OR NEW.updated_by IS DISTINCT FROM NEW.created_by OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'WITHDRAW'
            AND actor_id IS NOT DISTINCT FROM NEW.created_by) THEN
      RAISE EXCEPTION 'sale_note %: RETIRADA only with its round withdrawn by its requester (BR-SAL-002)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'AUTORIZADA' AND OLD.fel_status = 'PENDIENTE' AND NEW.fel_status = 'CERTIFICADO' THEN
    -- The certifier's authorisation (ADR-0018): the DTE's fields and the day it is booked.
    own := queue || trace || ARRAY['fel_status', 'fel_uuid', 'fel_series', 'fel_number', 'fel_certified_at', 'book_date'];
    -- ADR-0023 amendment 3, as the sale's: booked on its entry's date while that month is open, else in a later month.
    SELECT e.entry_date, p.status INTO entry_on, entry_period
      FROM public.journal_entry e
      JOIN public.accounting_period p ON p.tenant_id = e.tenant_id AND p.id = e.period_id
     WHERE e.tenant_id = NEW.tenant_id AND e.id = NEW.entry_id
       FOR SHARE OF p;
    IF NEW.book_date IS NULL OR entry_on IS NULL OR entry_period IS NULL
       OR (entry_period = 'OPEN' AND NEW.book_date <> entry_on)
       OR (entry_period <> 'OPEN' AND NEW.book_date < (date_trunc('month', entry_on::timestamp) + interval '1 month')::date) THEN
      RAISE EXCEPTION 'sale_note %: a DTE is booked on its entry''s date while that month is open, else in a later month (ADR-0023)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'ANULADA' AND OLD.fel_status = 'PENDIENTE' AND NEW.fel_status = 'RECHAZADO' THEN
    -- The certifier's rejection cancels the note, by the system (BR-SAL-043).
    own := queue || trace || ARRAY['status', 'fel_status', 'fel_reject_code', 'void_reason', 'voided_at', 'voided_by', 'stock_kept'];
  ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'AUTORIZADA' AND OLD.fel_status = 'CERTIFICADO'
        AND NEW.fel_status = 'ANULACION_PENDIENTE' THEN
    own := queue || trace || ARRAY['fel_status', 'void_reason', 'void_requested_at', 'void_requested_by'];
    -- BR-APR-007: neither the requester nor the authoriser cancels it.
    IF NEW.void_requested_by IS DISTINCT FROM NEW.updated_by OR NEW.void_requested_by = NEW.created_by
       OR NEW.void_requested_by IS NOT DISTINCT FROM NEW.authorised_by THEN
      RAISE EXCEPTION 'sale_note %: cancelled by a person who neither requested nor authorised it (BR-SAL-043, BR-APR-007)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'AUTORIZADA' AND OLD.fel_status = 'ANULACION_PENDIENTE'
        AND NEW.fel_status = 'CERTIFICADO' THEN
    -- The certifier refused the cancellation: the note stands.
    own := queue || trace || ARRAY['fel_status', 'fel_cancel_refusal_code', 'void_reason', 'void_requested_at', 'void_requested_by'];
    IF NEW.fel_cancel_refusal_code IS NULL THEN
      RAISE EXCEPTION 'sale_note %: a refused cancellation keeps the certifier''s code (BR-SAL-043)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'ANULADA' AND OLD.fel_status = 'ANULACION_PENDIENTE' AND NEW.fel_status = 'ANULADO' THEN
    own := queue || trace || ARRAY['status', 'fel_status', 'fel_cancelled_at', 'voided_at', 'voided_by', 'stock_kept'];
    IF NEW.voided_by IS DISTINCT FROM OLD.void_requested_by THEN
      RAISE EXCEPTION 'sale_note %: the cancellation is done for the person who asked it (BR-SAL-043)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'sale_note %: % / % to % / % is not a change of BR-SAL-002', OLD.number, OLD.status, OLD.fel_status, NEW.status,
      NEW.fel_status USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'sale_note %: only the decision''s columns change (BR-SAL-002)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'sale_note %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- sale_note_entry_agrees, from V20261213960000: one or two credit lines, and the note's movements.
CREATE OR REPLACE FUNCTION sale_note_entry_agrees(p_tenant uuid, p_note uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n     record;
  s     record;
  want  integer;
  owed  bigint;
  open_ bigint;
  rets  bigint;
  worth bigint;
BEGIN
  SELECT * INTO n FROM public.sale_note WHERE tenant_id = p_tenant AND id = p_note;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale_note %: an entry of a note needs its note (BR-JRN-014)', p_note USING ERRCODE = 'check_violation';
  END IF;
  IF n.status IN ('PENDIENTE', 'RECHAZADA', 'RETIRADA') THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = n.tenant_id AND e.document_type = 'SALE_NOTE' AND e.document_id = n.id)
       OR EXISTS (SELECT 1 FROM public.stock_movement m
                   WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id) THEN
      RAISE EXCEPTION 'sale_note %: a note not authorised has no entry and no stock movement (BR-SAL-038, BR-SAL-039)', n.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  -- Slice 15d stage 5 (BR-SAL-041): a debit note's entry is proved apart.
  IF n.type = 'NDV' THEN
    PERFORM public.sale_note_debit_agrees(n.tenant_id, n.id);
    RETURN;
  END IF;
  SELECT condition, received_in, entry_id, cost_entry_id INTO s FROM public.sale WHERE tenant_id = n.tenant_id AND id = n.sale_id;
  -- T-REF stage 4 (BR-SAL-050): the total is credited to the sale's receivable account up to the open balance and to the payable with the
  -- rest, either line absent at 0.
  owed := n.refund_payable_amount;
  open_ := n.total - owed;
  want := 1 + CASE WHEN n.vat > 0 THEN 1 ELSE 0 END + CASE WHEN open_ > 0 THEN 1 ELSE 0 END + CASE WHEN owed > 0 THEN 1 ELSE 0 END;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin = 'SALES' AND e.type = 'VE'
          AND e.document_type = 'SALE_NOTE' AND e.document_id = n.id AND e.document_purpose = 'MAIN'
          AND e.document_date = n.note_date AND e.total = n.total AND e.reference = n.number AND e.line_count = want
          AND e.status = CASE n.status WHEN 'AUTORIZADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'sale_note %: its entry must be its own, of its date and total, posted while it is authorised and voided once it is cancelled (BR-JRN-014, BR-SAL-038)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = n.tenant_id AND l.entry_id = n.entry_id) <> want
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = n.tenant_id AND l.entry_id = n.entry_id
          AND NOT (
            -- Line 1 debits the base to the returns account, line 2 (with IVA) the IVA to the IVA debit account; then the credit to the
            -- sale's receivable account and, last, the credit to the payable: the note's branch and dimensions on each.
            ((l.line_no = 1 AND l.debit = n.base AND l.credit = 0 AND l.account_id = n.returns_account_id)
             OR (n.vat > 0 AND l.line_no = 2 AND l.debit = n.vat AND l.credit = 0 AND l.account_id = n.vat_account_id)
             OR (open_ > 0 AND l.line_no = want - CASE WHEN owed > 0 THEN 1 ELSE 0 END AND l.credit = open_ AND l.debit = 0
                 AND l.account_id = n.receivable_account_id
                 -- A copied line (BR-JRN-016 as widened): the account the sale's entry debited on its line 1.
                 AND (n.refund_form <> 'SALDO' OR EXISTS (SELECT 1 FROM public.journal_entry_line sl
                              WHERE sl.tenant_id = n.tenant_id AND sl.entry_id = s.entry_id AND sl.line_no = 1 AND sl.debit > 0
                                AND sl.account_id = n.receivable_account_id)))
             OR (owed > 0 AND l.line_no = want AND l.credit = owed AND l.debit = 0 AND l.account_id = n.refund_payable_account_id))
            AND l.branch_id IS NOT DISTINCT FROM n.branch_id AND l.cost_center_id IS NOT DISTINCT FROM n.cost_center_id
            AND l.business_line_id IS NOT DISTINCT FROM n.business_line_id AND l.project_id IS NOT DISTINCT FROM n.project_id)) THEN
    RAISE EXCEPTION 'sale_note %: its entry''s lines are the base to the returns account, the IVA to the IVA debit account and the total to the sale''s receivable account (BR-SAL-038, BR-JRN-016)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  -- T-REF stage 4 (BR-SAL-050): what the note moved to the payable is its movement, given back by another once the note is cancelled.
  IF (SELECT count(*) FROM public.customer_refund_movement m
       WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id AND m.kind = 'NOTA'
         AND m.sale_id = n.sale_id AND m.amount = owed AND m.account_id = n.refund_payable_account_id AND m.entry_id = n.entry_id)
     <> (CASE WHEN owed > 0 THEN 1 ELSE 0 END)
     OR (SELECT count(*) FROM public.customer_refund_movement m
          WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id AND m.kind = 'NOTA_ANULADA'
            AND m.sale_id = n.sale_id AND m.amount = -owed)
        <> (CASE WHEN owed > 0 AND n.status = 'ANULADA' THEN 1 ELSE 0 END) THEN
    RAISE EXCEPTION 'sale_note %: what it moved to the payable is its movement, and its cancellation gives it back (BR-SAL-050)', n.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF n.refund_form = 'SALDO' AND s.condition IS DISTINCT FROM 'CREDITO' THEN
    RAISE EXCEPTION 'sale_note %: a note refunded to the balance is on a credit sale (BR-SAL-040)', n.number USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 15d stage 4 (BR-SAL-040): money refunded in cash or at a bank is of a cash sale (received in Caja for cash), whose credit
  -- is the account the guard proved at the authorisation.
  IF n.refund_form <> 'SALDO' AND s.condition IS DISTINCT FROM 'CONTADO' THEN
    RAISE EXCEPTION 'sale_note %: a note refunded in cash or at a bank is on a cash sale (BR-SAL-040)', n.number USING ERRCODE = 'check_violation';
  END IF;
  IF n.refund_form = 'EFECTIVO' AND s.received_in NOT IN ('CASH', 'MIXED') THEN
    RAISE EXCEPTION 'sale_note %: a cash refund is on a sale that brought cash in (BR-SAL-040)', n.number USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 15d stage 3 (BR-SAL-039, c-99 b): the returned goods. Per note line with a returned quantity, one DEVOLUCION_VENTA at the
  -- note's branch, dated the business day the note was authorised, naming the VENTA of that sale line (the sale's VENTAs of a product,
  -- in the order written, are its goods lines' in line order) and of the line's quantity; no other movement of the note.
  SELECT count(*) INTO rets FROM public.stock_movement m
   WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id AND m.kind = 'DEVOLUCION_VENTA';
  IF rets <> (SELECT count(*) FROM public.sale_note_line x
               WHERE x.tenant_id = n.tenant_id AND x.note_id = n.id AND x.quantity_returned > 0)
     OR EXISTS (
       WITH vm AS (
         SELECT m.id, m.product_id, row_number() OVER (PARTITION BY m.product_id ORDER BY m.sequence) AS ord
           FROM public.stock_movement m
          WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE' AND m.document_id = n.sale_id
            AND m.kind = 'VENTA' AND m.branch_id = n.branch_id),
       lo AS (
         SELECT sl.line_no, sl.product_id, row_number() OVER (PARTITION BY sl.product_id ORDER BY sl.line_no) AS ord
           FROM public.sale_line sl
          WHERE sl.tenant_id = n.tenant_id AND sl.sale_id = n.sale_id AND sl.product_kind = 'PRODUCTO'),
       want AS (
         SELECT x.sale_line_no::integer AS line_no, x.quantity_returned AS q FROM public.sale_note_line x
          WHERE x.tenant_id = n.tenant_id AND x.note_id = n.id AND x.quantity_returned > 0),
       got AS (
         SELECT lo.line_no::integer AS line_no, m.quantity_in AS q
           FROM public.stock_movement m
           JOIN vm ON vm.id = m.source_movement_id
           JOIN lo ON lo.product_id = vm.product_id AND lo.ord = vm.ord
          WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id
            AND m.kind = 'DEVOLUCION_VENTA' AND m.branch_id = n.branch_id
            AND m.movement_date = (n.authorised_at AT TIME ZONE 'America/Guatemala')::date)
       SELECT 1 FROM ((SELECT * FROM want EXCEPT SELECT * FROM got) UNION ALL (SELECT * FROM got EXCEPT SELECT * FROM want)) x) THEN
    RAISE EXCEPTION 'sale_note %: its returns of stock are its lines'' quantities, each of its sale line''s own VENTA, at its branch on the day it was authorised (BR-SAL-039, BR-INV-001)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.stock_movement m
       WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id
         AND m.kind = 'ANULACION_DEVOLUCION_VENTA')
     <> (CASE WHEN n.status = 'ANULADA' AND NOT n.stock_kept THEN rets ELSE 0 END) THEN
    RAISE EXCEPTION 'sale_note %: its returns are undone exactly when it is cancelled, but for a cancelled note whose goods stayed (BR-SAL-043)', n.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 15d (BR-SAL-043, the terminal outcome): a cancelled note whose goods stayed in stock has returns, which stand.
  IF n.stock_kept AND rets = 0 THEN
    RAISE EXCEPTION 'sale_note %: only a note that returned goods can keep them in stock (BR-SAL-043)', n.number USING ERRCODE = 'check_violation';
  END IF;
  -- Their cost entry (BR-SAL-039): when the returns have a value, a COST entry of the note debits each returned line's inventory account
  -- and credits its cost account, the accounts and dimensions of the sale's own cost entry lines for that sale line, at the value the
  -- movement took; with none, no cost entry. Posted while the note is authorised and voided once it is cancelled.
  SELECT coalesce(sum(m.value_in), 0) INTO worth FROM public.stock_movement m
   WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id AND m.kind = 'DEVOLUCION_VENTA';
  IF worth = 0 THEN
    IF n.cost_entry_id IS NOT NULL OR EXISTS (
         SELECT 1 FROM public.journal_entry e
          WHERE e.tenant_id = n.tenant_id AND e.document_type = 'SALE_NOTE' AND e.document_id = n.id AND e.document_purpose = 'COST') THEN
      RAISE EXCEPTION 'sale_note %: returns with no value have no cost entry (BR-SAL-039)', n.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = n.tenant_id AND e.id = n.cost_entry_id AND e.origin = 'SALES' AND e.type = 'VE'
          AND e.document_type = 'SALE_NOTE' AND e.document_id = n.id AND e.document_purpose = 'COST'
          AND e.document_date = n.note_date AND e.total = worth AND e.reference = n.number
          AND e.line_count = 2 * (SELECT count(*) FROM public.stock_movement m
                                   WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id
                                     AND m.kind = 'DEVOLUCION_VENTA' AND m.value_in > 0)
          AND e.status = CASE WHEN n.status = 'AUTORIZADA' OR n.stock_kept THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'sale_note %: its cost entry must be its own, VE, of its date, the returns'' value and its number, posted while it is authorised and voided once it is cancelled (BR-JRN-014, BR-SAL-039)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       WITH vm AS (
         SELECT m.id, m.product_id, row_number() OVER (PARTITION BY m.product_id ORDER BY m.sequence) AS ord
           FROM public.stock_movement m
          WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE' AND m.document_id = n.sale_id
            AND m.kind = 'VENTA' AND m.branch_id = n.branch_id),
       lo AS (
         SELECT sl.line_no, sl.product_id, row_number() OVER (PARTITION BY sl.product_id ORDER BY sl.line_no) AS ord
           FROM public.sale_line sl
          WHERE sl.tenant_id = n.tenant_id AND sl.sale_id = n.sale_id AND sl.product_kind = 'PRODUCTO'),
       ret AS (
         SELECT x.line_no AS nline, lo.line_no AS sline, m.value_in AS v
           FROM public.stock_movement m
           JOIN vm ON vm.id = m.source_movement_id
           JOIN lo ON lo.product_id = vm.product_id AND lo.ord = vm.ord
           JOIN public.sale_note_line x ON x.tenant_id = m.tenant_id AND x.note_id = n.id AND x.sale_line_no = lo.line_no
          WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SALE_NOTE' AND m.document_id = n.id
            AND m.kind = 'DEVOLUCION_VENTA' AND m.value_in > 0),
       rk AS (
         SELECT ret.nline, ret.sline, ret.v, row_number() OVER (ORDER BY ret.nline) AS k,
                (SELECT count(*) FROM public.sale_line y
                  WHERE y.tenant_id = n.tenant_id AND y.sale_id = n.sale_id AND y.cost > 0 AND y.line_no <= ret.sline) AS r
           FROM ret),
       exp AS (
         SELECT (2 * rk.k - 1)::integer AS line_no, ci.account_id, rk.v AS debit, 0::bigint AS credit, ci.branch_id, ci.cost_center_id,
                ci.business_line_id, ci.project_id
           FROM rk JOIN public.journal_entry_line ci ON ci.tenant_id = n.tenant_id AND ci.entry_id = s.cost_entry_id
                                                      AND ci.line_no = 2 * rk.r
         UNION ALL
         SELECT (2 * rk.k)::integer, cc.account_id, 0::bigint, rk.v, cc.branch_id, cc.cost_center_id, cc.business_line_id, cc.project_id
           FROM rk JOIN public.journal_entry_line cc ON cc.tenant_id = n.tenant_id AND cc.entry_id = s.cost_entry_id
                                                      AND cc.line_no = 2 * rk.r - 1),
       act AS (
         SELECT l.line_no::integer AS line_no, l.account_id, l.debit, l.credit, l.branch_id, l.cost_center_id, l.business_line_id, l.project_id
           FROM public.journal_entry_line l WHERE l.tenant_id = n.tenant_id AND l.entry_id = n.cost_entry_id)
       SELECT 1 FROM ((SELECT * FROM exp EXCEPT SELECT * FROM act) UNION ALL (SELECT * FROM act EXCEPT SELECT * FROM exp)) x) THEN
    RAISE EXCEPTION 'sale_note %: its cost entry debits each returned line''s inventory account and credits its cost account, as the sale''s own cost entry did, at the value the stock took (BR-SAL-039, BR-JRN-016)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- Plans (SaleRefundPayablePlanTest, -PvolumeTests, 2026-12-25; PostgreSQL 18, application role): 20 000 certified credit sales of 40
-- customers, all collected, all but 20 credited in full (20 980 movements). Lookups through customer_refund_movement_sale_idx (a page's
-- figures 0.13 ms, one sale's history 0.04 ms), _note_uq (0.02 ms) and _customer_idx (owed 0.4 ms, a month's statement 0.12 ms); the
-- aging reads every movement of the tenant (6 ms). _account_idx and sale_note_refund_payable_account_idx serve their foreign keys.
-- UC-SAL-001 worst cases, a scan of the company's sales: creditable=true with nearly every sale fully credited 108 ms, open=true with
-- every sale paid 135 ms (about a fifth of its buffers from the movements' subquery); for one customer, as the forms ask, 3 ms.
