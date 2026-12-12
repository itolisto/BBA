-- A supplier's credit note (NCC) with returns per line, and the debit note (NDEB), slice 14d-1 (2026-12-11; gap G-22; c-107 b).
-- Owning module: purchasing. Implements: UC-PAY-050..053 (the credit note: record, list, see, void), UC-PAY-003 as revised (`NDEB`
-- with its cited invoice), UC-PAY-001/002/004/005/030 as revised (the payable part after the notes; an invoice with a live note is
-- not voided); BR-PAY-049 and BR-PAY-050 (Draft), BR-PAY-013, BR-PAY-007, BR-PAY-011, BR-APR-007, BR-JRN-014. After
-- V20261212000000__reg_v231_codes (the role SUPPLIER_DEBIT_BALANCES, the document SUPPLIER_CREDIT_NOTE in the journal's and the
-- stock's constraints: none restated here) and V20261212021000__inv_purchase_return (the stock side).
--
-- 1. supplier_invoice gains the debit note: dte_type NDEB (supplier_invoice_dte_type_ck, live text V20261211130200, restated whole)
--    with cited_invoice_id, a posted invoice of the same supplier (supplier_invoice_debit_note_agrees: GASTO lines only, no order),
--    and credit_applied, what live credit notes took off the invoice's payable part (total - advance_applied - credit_applied),
--    written only by a note's posting and void and held equal to the live notes' sum (supplier_invoice_credit_agrees).
-- 2. supplier_credit_note and its lines: a note cites a posted invoice of its supplier; DEVOLUCION lines return goods of a cited
--    INVENTARIO line (quantity, valued by the stock trigger at the COMPRA's cost, the line's base is that value), IMPORTE lines
--    lower a GASTO line or an account's amount; applied_to_invoice lowers the invoice's payable (at most what is open and not held
--    by pending payments, the application's check), debit_amount is the rest, the supplier's debit balance on the role
--    SUPPLIER_DEBIT_BALANCES (BR-PAY-049). Its entry is CO, document SUPPLIER_CREDIT_NOTE (journal: debit payables, debit the
--    debit balances; credit each line on the cited invoice's own entry line or the line's account, then the IVA).
-- 3. supplier_credit_note_guard: inserted CONTABILIZADA at version 1; the only change is CONTABILIZADA -> ANULADA with the void's
--    own columns, by another person than the recorder (BR-APR-007); no delete, no truncate.
-- 4. supplier_credit_note_agrees(tenant, note, recorded), the note's agreement at commit (db/CLAUDE.md, "BBA addition"): its cited
--    invoice (same supplier, branch, IVA facts; posted while the note is live), the lines against the invoice's (kinds, products,
--    accounts; the live notes' quantity, base and vat per invoice line within the line's), the stock movements against the lines
--    (per product, quantity and value; each return names a COMPRA of the cited invoice; undone exactly when the note is void), its
--    entry (CO, its date, total, number; POSTED while live, VOIDED once void; every line as the template says), and the invoice's
--    credit agreement. Run by the note's own deferred trigger, by its lines', by the journal's (journal_entry_supplier_credit_note_tg)
--    and by the stock's (stock_movement_supplier_credit_note_tg), each WHEN the document is the note.
-- 5. Restated whole from their live text (V20261211180000__pay_invoice_advance), each with the changes noted where it stands:
--    supplier_invoice_guard (a posted invoice's credit_applied moves by itself), supplier_balance_write (+ the notes' branch),
--    supplier_balance_drift (+ the notes), supplier_invoice_payments_hold (the payable part after the notes), supplier_invoice_check
--    (+ the credit, debit-note and void checks).
-- 6. supplier_invoice_notes_hold: an invoice that a live credit note or a live debit note cites is not voided.
--
-- Lock order (UseCase-PAY.md, "The payments' lock order"): a note takes the cited invoice FOR NO KEY UPDATE, then the supplier
-- (invoice before supplier, as a payment does), the bank of nothing, the NCC counter, the stock (products in id order), Postings.post,
-- the inserts; its void the note, the cited invoice, the supplier, Postings.voidFor (EntryVoidHolds), the stock's returns, the update.
--
-- RLS and FORCE on both tables. The grants name the columns the application writes. No new definer function, no backfill: every
-- invoice before has credit_applied 0 and no cited invoice.

-- ---- 1. the invoice ---------------------------------------------------------------------------------------------------------------

ALTER TABLE supplier_invoice DROP CONSTRAINT supplier_invoice_dte_type_ck;
ALTER TABLE supplier_invoice ADD CONSTRAINT supplier_invoice_dte_type_ck CHECK (dte_type IN ('FACT', 'FCAM', 'FPEQ', 'NOFEL', 'NDEB')) NOT VALID;
ALTER TABLE supplier_invoice VALIDATE CONSTRAINT supplier_invoice_dte_type_ck;

ALTER TABLE supplier_invoice
  ADD COLUMN cited_invoice_id uuid,
  ADD COLUMN credit_applied bigint NOT NULL DEFAULT 0,
  ADD CONSTRAINT supplier_invoice_credit_applied_ck CHECK (credit_applied >= 0) NOT VALID,
  ADD CONSTRAINT supplier_invoice_cited_fk FOREIGN KEY (tenant_id, cited_invoice_id) REFERENCES supplier_invoice (tenant_id, id) NOT VALID,
  -- BR-PAY-050: a debit note cites an invoice, nothing else does; BR-PAY-049: the notes never take more than is payable.
  ADD CONSTRAINT supplier_invoice_cited_ck CHECK ((dte_type = 'NDEB') = (cited_invoice_id IS NOT NULL) AND cited_invoice_id IS DISTINCT FROM id) NOT VALID,
  ADD CONSTRAINT supplier_invoice_credit_ck CHECK (advance_applied + credit_applied <= total) NOT VALID;
ALTER TABLE supplier_invoice VALIDATE CONSTRAINT supplier_invoice_credit_applied_ck;
ALTER TABLE supplier_invoice VALIDATE CONSTRAINT supplier_invoice_cited_fk;
ALTER TABLE supplier_invoice VALIDATE CONSTRAINT supplier_invoice_cited_ck;
ALTER TABLE supplier_invoice VALIDATE CONSTRAINT supplier_invoice_credit_ck;

-- The notes that cite an invoice: the void's hold and the debit note's lookups, and the foreign key.
CREATE INDEX supplier_invoice_cited_idx ON supplier_invoice (tenant_id, cited_invoice_id) WHERE cited_invoice_id IS NOT NULL;

GRANT INSERT (cited_invoice_id) ON supplier_invoice TO bba_app;
GRANT UPDATE (credit_applied) ON supplier_invoice TO bba_app;

-- ---- 2. the credit note -----------------------------------------------------------------------------------------------------------

CREATE TABLE supplier_credit_note (
  id                   uuid        PRIMARY KEY,
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  -- BR-NUM-002 as widened (14-rest conflict 1): NCC-YYYY-NNNNNN, the year of its date (V231's "NCC Nota de Crédito Compra").
  number               text        COLLATE "C" NOT NULL CONSTRAINT supplier_credit_note_number_ck CHECK (number ~ '^NCC-[0-9]{4}-[0-9]{6,}$'),
  supplier_id          uuid        NOT NULL,
  cited_invoice_id     uuid        NOT NULL,
  -- The cited invoice's branch: the stock's and the entry's.
  branch_id            uuid        NOT NULL,
  -- The note's own DTE (type NCRE): series, number and, when given, its authorisation.
  dte_series           text        NOT NULL CONSTRAINT supplier_credit_note_dte_series_ck CHECK (dte_series ~ '^[A-Za-z0-9-]{1,20}$'),
  dte_number           text        NOT NULL CONSTRAINT supplier_credit_note_dte_number_ck CHECK (dte_number ~ '^[A-Za-z0-9-]{1,20}$'),
  dte_authorization    uuid,
  dte_series_key       text        NOT NULL GENERATED ALWAYS AS (upper(dte_series)) STORED,
  dte_number_key       text        NOT NULL GENERATED ALWAYS AS (upper(dte_number)) STORED,
  note_date            date        NOT NULL CONSTRAINT supplier_credit_note_date_ck CHECK (note_date >= DATE '2026-01-01'),
  -- The business date of the record: the date of its returns' stock (BR-INV-011).
  stock_date           date        NOT NULL,
  -- The cited invoice's IVA facts, copied.
  vat_credit           boolean     NOT NULL,
  vat_rate_bp          integer     NOT NULL CONSTRAINT supplier_credit_note_vat_rate_ck CHECK (vat_rate_bp BETWEEN 0 AND 10000),
  total                bigint      NOT NULL CONSTRAINT supplier_credit_note_total_ck CHECK (total BETWEEN 1 AND 50000000000000),
  base_total           bigint      NOT NULL CONSTRAINT supplier_credit_note_base_total_ck CHECK (base_total >= 1),
  vat_total            bigint      NOT NULL CONSTRAINT supplier_credit_note_vat_total_ck CHECK (vat_total >= 0),
  line_count           smallint    NOT NULL CONSTRAINT supplier_credit_note_line_count_ck CHECK (line_count BETWEEN 1 AND 50),
  -- BR-PAY-049: what lowers the cited invoice's payable, and the rest, the supplier's debit balance.
  applied_to_invoice   bigint      NOT NULL CONSTRAINT supplier_credit_note_applied_ck CHECK (applied_to_invoice >= 0),
  debit_amount         bigint      NOT NULL CONSTRAINT supplier_credit_note_debit_ck CHECK (debit_amount >= 0),
  -- The accounts the entry uses, read at the record: the cited invoice's payables (when something is applied), the role
  -- SUPPLIER_DEBIT_BALANCES's (when a debit balance is left) and the IVA credit (when there is IVA).
  payables_account_id  uuid,
  debit_account_id     uuid,
  vat_account_id       uuid,
  reason               text        CONSTRAINT supplier_credit_note_reason_ck
                                     CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 500 AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  status               text        NOT NULL DEFAULT 'CONTABILIZADA' CONSTRAINT supplier_credit_note_status_ck
                                     CHECK (status IN ('CONTABILIZADA', 'ANULADA')),
  entry_id             uuid        NOT NULL,
  void_reason          text        CONSTRAINT supplier_credit_note_void_reason_ck
                                     CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                            AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at            timestamptz,
  voided_by            uuid,
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid        NOT NULL,
  updated_at           timestamptz NOT NULL DEFAULT now(),
  updated_by           uuid,
  version              bigint      NOT NULL DEFAULT 1,
  CONSTRAINT supplier_credit_note_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT supplier_credit_note_number_key UNIQUE (tenant_id, number),
  CONSTRAINT supplier_credit_note_entry_key UNIQUE (tenant_id, entry_id),
  CONSTRAINT supplier_credit_note_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM note_date)::integer),
  CONSTRAINT supplier_credit_note_totals_ck CHECK (total = base_total + vat_total AND total = applied_to_invoice + debit_amount),
  CONSTRAINT supplier_credit_note_vat_ck CHECK (vat_credit OR vat_total = 0),
  CONSTRAINT supplier_credit_note_dates_ck CHECK (stock_date >= note_date),
  CONSTRAINT supplier_credit_note_accounts_ck CHECK (
    (applied_to_invoice > 0) = (payables_account_id IS NOT NULL) AND (debit_amount > 0) = (debit_account_id IS NOT NULL)
    AND (vat_total > 0) = (vat_account_id IS NOT NULL)),
  -- BR-APR-007: voided by another person than its recorder.
  CONSTRAINT supplier_credit_note_void_ck CHECK (
    (status = 'CONTABILIZADA' AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADA' AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL AND voided_by <> created_by)),
  CONSTRAINT supplier_credit_note_supplier_fk FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier (tenant_id, id),
  CONSTRAINT supplier_credit_note_invoice_fk FOREIGN KEY (tenant_id, cited_invoice_id) REFERENCES supplier_invoice (tenant_id, id),
  CONSTRAINT supplier_credit_note_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT supplier_credit_note_payables_account_fk FOREIGN KEY (tenant_id, payables_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT supplier_credit_note_debit_account_fk FOREIGN KEY (tenant_id, debit_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT supplier_credit_note_vat_account_fk FOREIGN KEY (tenant_id, vat_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT supplier_credit_note_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- UC-PAY-051's default sort (the date, then the number, newest first; the id) and its filters.
CREATE INDEX supplier_credit_note_date_idx ON supplier_credit_note (tenant_id, note_date, number, id);
CREATE INDEX supplier_credit_note_total_idx ON supplier_credit_note (tenant_id, total, id);
-- A supplier's notes (UC-PAY-051's supplier filter, the statement, the debit balance) and the foreign key.
CREATE INDEX supplier_credit_note_supplier_idx ON supplier_credit_note (tenant_id, supplier_id, note_date, number)
  INCLUDE (status, debit_amount);
-- An invoice's notes: supplier_invoice_credit_agrees, the void's hold, the line caps, and the foreign key.
CREATE INDEX supplier_credit_note_invoice_idx ON supplier_credit_note (tenant_id, cited_invoice_id) INCLUDE (status, applied_to_invoice);
-- The foreign keys of the branch and the accounts.
CREATE INDEX supplier_credit_note_branch_idx ON supplier_credit_note (tenant_id, branch_id);
CREATE INDEX supplier_credit_note_payables_account_idx ON supplier_credit_note (tenant_id, payables_account_id) WHERE payables_account_id IS NOT NULL;
CREATE INDEX supplier_credit_note_debit_account_idx ON supplier_credit_note (tenant_id, debit_account_id) WHERE debit_account_id IS NOT NULL;
CREATE INDEX supplier_credit_note_vat_account_idx ON supplier_credit_note (tenant_id, vat_account_id) WHERE vat_account_id IS NOT NULL;
-- BR-PAY-002 for a note's own DTE: one live note per supplier, series and number.
CREATE UNIQUE INDEX supplier_credit_note_dte_uq ON supplier_credit_note (tenant_id, supplier_id, dte_series_key, dte_number_key)
  WHERE status <> 'ANULADA';

CREATE TABLE supplier_credit_note_line (
  tenant_id         uuid     NOT NULL REFERENCES tenant (id),
  note_id           uuid     NOT NULL,
  line_no           smallint NOT NULL CONSTRAINT supplier_credit_note_line_no_ck CHECK (line_no BETWEEN 1 AND 50),
  kind              text     NOT NULL CONSTRAINT supplier_credit_note_line_kind_ck CHECK (kind IN ('DEVOLUCION', 'IMPORTE')),
  -- The cited invoice's line it returns (DEVOLUCION, required) or lowers (IMPORTE, optional).
  invoice_line_no   smallint,
  product_id        uuid,
  account_id        uuid,
  description       text     CONSTRAINT supplier_credit_note_line_description_ck CHECK (
                               btrim(description) = description AND char_length(description) BETWEEN 1 AND 200),
  -- Thousandths: a DEVOLUCION's quantity returned.
  quantity          bigint   CONSTRAINT supplier_credit_note_line_quantity_ck CHECK (quantity BETWEEN 1 AND 1000000000),
  -- Cents. A DEVOLUCION's base is the value the stock trigger gave its return, its vat a share of the invoice line's.
  amount            bigint   NOT NULL GENERATED ALWAYS AS (base + vat) STORED,
  base              bigint   NOT NULL CONSTRAINT supplier_credit_note_line_base_ck CHECK (base >= 1),
  vat               bigint   NOT NULL CONSTRAINT supplier_credit_note_line_vat_ck CHECK (vat >= 0),
  PRIMARY KEY (tenant_id, note_id, line_no),
  CONSTRAINT supplier_credit_note_line_shape_ck CHECK (
    (kind = 'DEVOLUCION' AND invoice_line_no IS NOT NULL AND product_id IS NOT NULL AND quantity IS NOT NULL AND account_id IS NULL)
    OR (kind = 'IMPORTE' AND product_id IS NULL AND quantity IS NULL AND account_id IS NOT NULL AND description IS NOT NULL)),
  CONSTRAINT supplier_credit_note_line_invoice_line_ck CHECK (invoice_line_no IS NULL OR invoice_line_no BETWEEN 1 AND 50),
  CONSTRAINT supplier_credit_note_line_note_fk FOREIGN KEY (tenant_id, note_id) REFERENCES supplier_credit_note (tenant_id, id),
  CONSTRAINT supplier_credit_note_line_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id),
  CONSTRAINT supplier_credit_note_line_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id)
);
CREATE INDEX supplier_credit_note_line_product_idx ON supplier_credit_note_line (tenant_id, product_id) WHERE product_id IS NOT NULL;
CREATE INDEX supplier_credit_note_line_account_idx ON supplier_credit_note_line (tenant_id, account_id) WHERE account_id IS NOT NULL;

-- ---- 3. its guard -----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION supplier_credit_note_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  -- the two generated key columns hold NULL in NEW of a BEFORE UPDATE trigger, so they are named as supplier_invoice_guard names them
  own  text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version', 'dte_series_key', 'dte_number_key'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'CONTABILIZADA' OR NEW.version <> 1 OR NEW.void_reason IS NOT NULL THEN
      RAISE EXCEPTION 'supplier_credit_note %: a credit note is inserted CONTABILIZADA at version 1, with no void (BR-PAY-049)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA') THEN
    RAISE EXCEPTION 'supplier_credit_note %: % to % is not a change of BR-PAY-049', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'supplier_credit_note %: a void changes only its own columns (BR-PAY-049)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 OR NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_at IS DISTINCT FROM NEW.updated_at THEN
    RAISE EXCEPTION 'supplier_credit_note %: a void is recorded for its updater, the version up by one', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: its recorder does not void it (supplier_credit_note_void_ck behind this).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'supplier_credit_note %: its recorder does not void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER supplier_credit_note_guard_tg BEFORE INSERT OR UPDATE ON supplier_credit_note
  FOR EACH ROW EXECUTE FUNCTION supplier_credit_note_guard();
CREATE TRIGGER supplier_credit_note_no_delete_tg BEFORE DELETE ON supplier_credit_note FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER supplier_credit_note_no_truncate_tg BEFORE TRUNCATE ON supplier_credit_note FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
CREATE TRIGGER supplier_credit_note_line_no_delete_tg BEFORE DELETE ON supplier_credit_note_line FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER supplier_credit_note_line_no_truncate_tg BEFORE TRUNCATE ON supplier_credit_note_line FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- 4. what the other objects see of it ------------------------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION supplier_invoice_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r        record;
  closer   uuid;
  changes  text[];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'supplier_invoice %: an invoice is inserted at version 1', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.credit_applied <> 0 THEN
      RAISE EXCEPTION 'supplier_invoice %: an invoice is inserted with no credit note applied', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    -- Slice 14b stage 2: an invoice is never inserted already reviewed (BR-PAY-041: the review is another person's, UC-PAY-037).
    IF NEW.support_reviewed_at IS NOT NULL OR NEW.support_reviewed_by IS NOT NULL THEN
      RAISE EXCEPTION 'supplier_invoice %: an invoice is inserted with its support not reviewed', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'CONTABILIZADA' THEN
      IF NEW.current_round_id IS NOT NULL OR NEW.differences_fingerprint IS NOT NULL OR NEW.posted_by IS DISTINCT FROM NEW.created_by THEN
        RAISE EXCEPTION 'supplier_invoice %: an invoice recorded as posted has no round and is posted by its recorder', NEW.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NEW.status = 'PENDIENTE_AUTORIZACION' THEN
      SELECT subject_type, subject_id, status INTO r FROM public.approval_round
       WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
      IF r.subject_type IS DISTINCT FROM 'SUPPLIER_INVOICE' OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN'
         OR NOT EXISTS (SELECT 1 FROM public.approval_step
                         WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                           AND actor_id = NEW.created_by)
         OR EXISTS (SELECT 1 FROM public.approval_step
                     WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT') THEN
        RAISE EXCEPTION 'supplier_invoice %: a waiting invoice names its own open round, just submitted by its recorder (BR-PAY-021)',
          NEW.number USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      RAISE EXCEPTION 'supplier_invoice %: an invoice is inserted CONTABILIZADA or PENDIENTE_AUTORIZACION', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'supplier_invoice %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  -- BR-PAY-041, BR-APR-002 (slice 14b stage 2): the support's review, a change of its own, written once by its updater, never the
  -- recorder, on an invoice with a support that is neither voided nor discarded; nothing else changes with it.
  IF NEW.support_reviewed_at IS DISTINCT FROM OLD.support_reviewed_at OR NEW.support_reviewed_by IS DISTINCT FROM OLD.support_reviewed_by
  THEN
    changes := ARRAY['support_reviewed_at', 'support_reviewed_by', 'updated_at', 'updated_by', 'version', 'dte_series_key',
                     'dte_number_key'];
    IF OLD.support_file_id IS NULL OR OLD.support_reviewed_at IS NOT NULL OR OLD.status IN ('ANULADA', 'DESCARTADA')
       OR NEW.support_reviewed_at IS NULL OR NEW.support_reviewed_by IS DISTINCT FROM NEW.updated_by
       OR NEW.support_reviewed_by = OLD.created_by
       OR (to_jsonb(NEW) - changes) IS DISTINCT FROM (to_jsonb(OLD) - changes) THEN
      RAISE EXCEPTION 'supplier_invoice %: a support is reviewed once, by another person than the recorder, by a change of its own (BR-PAY-041)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- The columns each transition may change, beyond the status and the standard ones. The generated keys are not computed yet in a
  -- BEFORE trigger (NEW holds null); they follow the series and number, which no transition changes.
  IF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
    changes := ARRAY['void_reason', 'voided_at', 'voided_by'];
  ELSIF OLD.status = 'CONTABILIZADA' AND NEW.status = 'CONTABILIZADA' THEN
    -- Slice 14d-1 (BR-PAY-049): what live credit notes took off the payable part, written by a note's posting or void.
    IF NEW.credit_applied IS NOT DISTINCT FROM OLD.credit_applied THEN
      RAISE EXCEPTION 'supplier_invoice %: % to % is not a change of BR-PAY-011 or BR-PAY-021', OLD.number, OLD.status, NEW.status
        USING ERRCODE = 'check_violation';
    END IF;
    changes := ARRAY['credit_applied'];
  ELSIF OLD.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') AND NEW.status = 'CONTABILIZADA' THEN
    -- Slice 14c-1 part b (BR-PAY-032): a waiting invoice applies its advance when it posts.
    changes := ARRAY['entry_id', 'stock_date', 'posted_at', 'posted_by', 'advance_applied', 'advance_isr'];
  ELSIF OLD.status = 'PENDIENTE_AUTORIZACION' AND NEW.status = 'DIFERENCIA_RECHAZADA' THEN
    changes := ARRAY[]::text[];
  ELSIF OLD.status IN ('DIFERENCIA_RECHAZADA', 'PENDIENTE_AUTORIZACION') AND NEW.status = 'PENDIENTE_AUTORIZACION' THEN
    changes := ARRAY['current_round_id', 'differences_fingerprint'];
  ELSIF OLD.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') AND NEW.status = 'DESCARTADA' THEN
    changes := ARRAY['discard_reason', 'discarded_at', 'discarded_by'];
  ELSE
    RAISE EXCEPTION 'supplier_invoice %: % to % is not a change of BR-PAY-011 or BR-PAY-021', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  changes := changes || ARRAY['status', 'updated_at', 'updated_by', 'version', 'dte_series_key', 'dte_number_key'];
  IF (to_jsonb(NEW) - changes) IS DISTINCT FROM (to_jsonb(OLD) - changes) THEN
    RAISE EXCEPTION 'supplier_invoice %: % to % changes only its own columns', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'CONTABILIZADA' AND NEW.status = 'CONTABILIZADA' THEN
    IF NEW.credit_applied = OLD.credit_applied THEN
      RAISE EXCEPTION 'supplier_invoice %: a posted invoice changes only when a credit note moves its payable part (BR-PAY-049)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.status = 'ANULADA' THEN
    -- BR-APR-007: whoever recorded the invoice cannot void it (voided_by is set exactly when ANULADA, supplier_invoice_void_ck).
    IF NEW.voided_by = OLD.created_by THEN
      RAISE EXCEPTION 'supplier_invoice %: whoever recorded an invoice cannot void it (BR-APR-007)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.status = 'DESCARTADA' THEN
    IF NEW.discarded_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'supplier_invoice %: the discard is its updater''s', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-023 (W5): a waiting invoice's round ends with it, withdrawn by the discarder; a rejected one's is already closed.
    IF OLD.status = 'PENDIENTE_AUTORIZACION' AND NOT EXISTS (
         SELECT 1 FROM public.approval_round wr
           JOIN public.approval_step ws ON ws.tenant_id = wr.tenant_id AND ws.round_id = wr.id AND ws.kind = 'WITHDRAW'
          WHERE wr.tenant_id = NEW.tenant_id AND wr.id = NEW.current_round_id AND wr.status = 'WITHDRAWN'
            AND wr.subject_type = 'SUPPLIER_INVOICE' AND wr.subject_id = NEW.id AND ws.actor_id = NEW.discarded_by) THEN
      RAISE EXCEPTION 'supplier_invoice %: a waiting invoice is discarded with its round withdrawn by the discarder (BR-PAY-023)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- The round's state and who closed it (its one APPROVE, REJECT or WITHDRAW step); no row leaves every field null, refused below.
  SELECT subject_type, subject_id, status INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'SUPPLIER_INVOICE' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'supplier_invoice %: the round is not this invoice''s', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT actor_id INTO closer FROM public.approval_step
   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind IN ('APPROVE', 'REJECT', 'WITHDRAW');

  IF OLD.status = 'PENDIENTE_AUTORIZACION' AND NEW.status = 'CONTABILIZADA' THEN
    IF NEW.posted_by IS DISTINCT FROM NEW.updated_by OR closer IS DISTINCT FROM NEW.posted_by THEN
      RAISE EXCEPTION 'supplier_invoice %: a waiting invoice posts by the person who closed its round (BR-PAY-022, BR-PAY-023)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF r.status = 'APPROVED' THEN
      -- BR-PAY-022: authorised by the poster, never by the recorder.
      IF NEW.posted_by = OLD.created_by THEN
        RAISE EXCEPTION 'supplier_invoice %: a waiting invoice is never authorised by its recorder (BR-PAY-022)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF r.status IS DISTINCT FROM 'WITHDRAWN' THEN
      -- BR-PAY-023 as widened: otherwise a comparison withdrew the round and found no difference; supplier_invoice_posting_agrees
      -- proves it at commit.
      RAISE EXCEPTION 'supplier_invoice %: a waiting invoice posts with its round approved, or withdrawn by a comparison (BR-PAY-022, BR-PAY-023)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'DIFERENCIA_RECHAZADA' AND NEW.status = 'CONTABILIZADA' THEN
    -- BR-PAY-023: a comparison found no difference; supplier_invoice_posting_agrees proves it at commit.
    IF r.status IS DISTINCT FROM 'REJECTED' OR NEW.posted_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'supplier_invoice %: a rejected invoice posts by a comparison, its round still rejected (BR-PAY-023)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.status = 'DIFERENCIA_RECHAZADA' THEN
    IF r.status IS DISTINCT FROM 'REJECTED' OR closer = OLD.created_by THEN
      RAISE EXCEPTION 'supplier_invoice %: rejected with its round rejected, never by its recorder (BR-PAY-022)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE -- to PENDIENTE_AUTORIZACION again: a new round, just submitted by the person comparing (BR-PAY-023).
    IF NEW.current_round_id IS NOT DISTINCT FROM OLD.current_round_id OR r.status IS DISTINCT FROM 'OPEN'
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                         AND actor_id = NEW.updated_by)
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT') THEN
      RAISE EXCEPTION 'supplier_invoice %: waits again with a new open round of its own, just submitted by its updater (BR-PAY-023)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- A waiting invoice compared again: its old round withdrawn by the same person (a rejected one's is already REJECTED).
    IF OLD.status = 'PENDIENTE_AUTORIZACION' AND NOT EXISTS (
         SELECT 1 FROM public.approval_round wr
           JOIN public.approval_step ws ON ws.tenant_id = wr.tenant_id AND ws.round_id = wr.id AND ws.kind = 'WITHDRAW'
          WHERE wr.tenant_id = NEW.tenant_id AND wr.id = OLD.current_round_id AND wr.status = 'WITHDRAWN'
            AND wr.subject_type = 'SUPPLIER_INVOICE' AND wr.subject_id = NEW.id AND ws.actor_id = NEW.updated_by) THEN
      RAISE EXCEPTION 'supplier_invoice %: a waiting invoice waits again with its old round withdrawn by its updater (BR-PAY-023)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- A comparison found other differences than the round's (db-reviewer W4): the fingerprint changes with the round.
    IF OLD.status = 'PENDIENTE_AUTORIZACION' AND NEW.differences_fingerprint IS NOT DISTINCT FROM OLD.differences_fingerprint THEN
      RAISE EXCEPTION 'supplier_invoice %: a waiting invoice waits again only with other differences (BR-PAY-023)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE OR REPLACE FUNCTION supplier_balance_write() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n      bigint;
  delta  bigint;
BEGIN
  IF TG_TABLE_NAME = 'supplier_payment' THEN
    IF NEW.total = 0 THEN
      RETURN NULL;
    END IF;
    IF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'CONTABILIZADO' THEN
      delta := -NEW.total;
    ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO' THEN
      delta := NEW.total;
    ELSE
      RETURN NULL;
    END IF;
    UPDATE public.supplier_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id AND supplier_id = NEW.supplier_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a payment' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  -- Slice 14d-1 (BR-PAY-049): a credit note takes its applied part off the balance when it posts and gives it back when it is voided.
  IF TG_TABLE_NAME = 'supplier_credit_note' THEN
    IF TG_OP = 'INSERT' THEN
      delta := -NEW.applied_to_invoice;
    ELSIF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
      delta := NEW.applied_to_invoice;
    ELSE
      RETURN NULL;
    END IF;
    IF delta = 0 THEN
      RETURN NULL;
    END IF;
    UPDATE public.supplier_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id AND supplier_id = NEW.supplier_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a credit note' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  -- An invoice owes its payable part from its posting: its insert as CONTABILIZADA, or a waiting invoice becoming CONTABILIZADA.
  IF (TG_OP = 'INSERT' AND NEW.status = 'CONTABILIZADA')
     OR (TG_OP = 'UPDATE' AND OLD.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') AND NEW.status = 'CONTABILIZADA') THEN
    INSERT INTO public.supplier_balance (tenant_id, supplier_id, balance)
    VALUES (NEW.tenant_id, NEW.supplier_id, NEW.total - NEW.advance_applied)
    ON CONFLICT (tenant_id, supplier_id) DO UPDATE SET balance = public.supplier_balance.balance + EXCLUDED.balance;
  ELSIF TG_OP = 'UPDATE' AND OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
    UPDATE public.supplier_balance SET balance = balance - (OLD.total - OLD.advance_applied)
     WHERE tenant_id = OLD.tenant_id AND supplier_id = OLD.supplier_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a voided invoice' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NULL;
END
$$;

CREATE TRIGGER supplier_credit_note_balance_tg AFTER INSERT OR UPDATE OF status ON supplier_credit_note
  FOR EACH ROW EXECUTE FUNCTION supplier_balance_write();

CREATE OR REPLACE FUNCTION supplier_balance_drift()
RETURNS TABLE (supplier_id uuid, stored_balance bigint, invoiced_balance numeric)
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH stored AS (
    SELECT b.supplier_id, b.balance FROM public.supplier_balance b WHERE b.tenant_id = public.app_current_tenant()
  ), owed AS (
    SELECT x.supplier_id, sum(x.amount) AS balance FROM (
      SELECT i.supplier_id, i.total - i.advance_applied AS amount FROM public.supplier_invoice i
       WHERE i.tenant_id = public.app_current_tenant() AND i.status = 'CONTABILIZADA'
      UNION ALL
      SELECT p.supplier_id, -p.total FROM public.supplier_payment p
       WHERE p.tenant_id = public.app_current_tenant() AND p.status = 'CONTABILIZADO'
      UNION ALL
      SELECT n.supplier_id, -n.applied_to_invoice FROM public.supplier_credit_note n
       WHERE n.tenant_id = public.app_current_tenant() AND n.status = 'CONTABILIZADA'
    ) x
    GROUP BY x.supplier_id
  )
  SELECT coalesce(s.supplier_id, v.supplier_id), s.balance, v.balance
    FROM stored s FULL JOIN owed v ON v.supplier_id = s.supplier_id
   WHERE coalesce(s.balance, 0) <> coalesce(v.balance, 0)
   ORDER BY 1
$$;

CREATE OR REPLACE FUNCTION supplier_invoice_payments_hold(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i      record;
  held   numeric;
  n      bigint;
  taxed  bigint;
BEGIN
  SELECT number, status, total - advance_applied - credit_applied AS payable, advance_applied INTO i FROM public.supplier_invoice
   WHERE tenant_id = p_tenant AND id = p_invoice FOR NO KEY UPDATE;
  SELECT coalesce(sum(l.amount), 0), count(*), count(*) FILTER (WHERE l.isr_suggested > 0) INTO held, n, taxed
    FROM public.supplier_payment_line l
    JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
   WHERE l.tenant_id = p_tenant AND l.invoice_id = p_invoice AND p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO');
  IF held > 0 AND i.status IS DISTINCT FROM 'CONTABILIZADA' THEN
    RAISE EXCEPTION 'supplier_invoice %: a % invoice has a pending or posted payment (BR-PAY-011, BR-PAY-013)', i.number, i.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF held > i.payable THEN
    RAISE EXCEPTION 'supplier_invoice %: its pending and posted payments hold % of a payable part of % (BR-PAY-013, BR-PAY-032)',
      i.number, held, i.payable USING ERRCODE = 'check_violation';
  END IF;
  IF taxed > 0 AND (n <> 1 OR held <> i.payable) THEN
    RAISE EXCEPTION 'supplier_invoice %: an invoice with ISR to withhold is paid whole, in one payment (BR-PAY-026)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-046 (db-reviewer W3): an invoice an advance paid part of withheld its ISR at the application; no payment withholds again.
  IF taxed > 0 AND i.advance_applied > 0 THEN
    RAISE EXCEPTION 'supplier_invoice %: its ISR was withheld at the advance''s application; its payment withholds none (BR-PAY-046)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- ---- 5. the notes' agreements -----------------------------------------------------------------------------------------------------

-- BR-PAY-049: what notes took off an invoice's payable part is what its live notes applied, and never more than is payable.
CREATE FUNCTION supplier_invoice_credit_agrees(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i  record;
  s  bigint;
BEGIN
  SELECT number, total, advance_applied, credit_applied INTO i FROM public.supplier_invoice WHERE tenant_id = p_tenant AND id = p_invoice;
  SELECT coalesce(sum(n.applied_to_invoice), 0) INTO s FROM public.supplier_credit_note n
   WHERE n.tenant_id = p_tenant AND n.cited_invoice_id = p_invoice AND n.status = 'CONTABILIZADA';
  IF i.credit_applied <> s THEN
    RAISE EXCEPTION 'supplier_invoice %: the credit notes took % off its payable part but its live notes applied % (BR-PAY-049)',
      i.number, i.credit_applied, s USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- BR-PAY-050: a debit note cites a posted invoice of its supplier, dated on or before it; it has GASTO lines only and no order.
CREATE FUNCTION supplier_invoice_debit_note_agrees(p_tenant uuid, p_invoice uuid, p_inserted boolean) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i  record;
  c  record;
BEGIN
  SELECT number, supplier_id, cited_invoice_id, invoice_date, purchase_order_id, vat_credit INTO i FROM public.supplier_invoice
   WHERE tenant_id = p_tenant AND id = p_invoice;
  IF i.purchase_order_id IS NOT NULL OR EXISTS (
       SELECT 1 FROM public.supplier_invoice_line l WHERE l.tenant_id = p_tenant AND l.invoice_id = p_invoice AND l.kind <> 'GASTO') THEN
    RAISE EXCEPTION 'supplier_invoice %: a debit note has expense lines only and no purchase order (BR-PAY-050)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF p_inserted THEN
    SELECT supplier_id, status, invoice_date INTO c FROM public.supplier_invoice WHERE tenant_id = p_tenant AND id = i.cited_invoice_id;
    IF NOT FOUND OR c.supplier_id <> i.supplier_id OR c.status <> 'CONTABILIZADA' OR c.invoice_date > i.invoice_date THEN
      RAISE EXCEPTION 'supplier_invoice %: a debit note cites a posted invoice of its supplier, dated on or before it (BR-PAY-050)', i.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
END
$$;

-- BR-PAY-049, BR-PAY-050: an invoice that a live credit note or a live debit note cites is not voided; its notes are voided first.
CREATE FUNCTION supplier_invoice_notes_hold(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n  text;
BEGIN
  SELECT number INTO n FROM public.supplier_invoice WHERE tenant_id = p_tenant AND id = p_invoice;
  IF EXISTS (SELECT 1 FROM public.supplier_credit_note c WHERE c.tenant_id = p_tenant AND c.cited_invoice_id = p_invoice
                AND c.status = 'CONTABILIZADA')
     OR EXISTS (SELECT 1 FROM public.supplier_invoice d WHERE d.tenant_id = p_tenant AND d.cited_invoice_id = p_invoice
                   AND d.status IN ('CONTABILIZADA', 'PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA')) THEN
    RAISE EXCEPTION 'supplier_invoice %: a live credit note or debit note cites it, so it is not voided (BR-PAY-049, BR-PAY-050)', n
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE OR REPLACE FUNCTION supplier_invoice_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'supplier_invoice_line' THEN
    PERFORM public.supplier_invoice_lines_agree(NEW.tenant_id, NEW.invoice_id);
    RETURN NULL;
  END IF;
  PERFORM public.supplier_invoice_lines_agree(NEW.tenant_id, NEW.id);
  -- First of the void's checks, so a void with a payment names its own cause.
  IF TG_OP = 'UPDATE' THEN
    PERFORM public.supplier_invoice_payments_hold(NEW.tenant_id, NEW.id);
  END IF;
  -- Slice 14d-1 (BR-PAY-049, BR-PAY-050): what notes took off the payable part is what live notes applied; a debit note's lines
  -- and cited invoice; an invoice that live notes cite is not voided.
  IF NEW.status IN ('CONTABILIZADA', 'ANULADA') THEN
    PERFORM public.supplier_invoice_credit_agrees(NEW.tenant_id, NEW.id);
  END IF;
  IF NEW.dte_type = 'NDEB' THEN
    PERFORM public.supplier_invoice_debit_note_agrees(NEW.tenant_id, NEW.id, TG_OP = 'INSERT');
  END IF;
  IF TG_OP = 'UPDATE' AND NEW.status = 'ANULADA' THEN
    PERFORM public.supplier_invoice_notes_hold(NEW.tenant_id, NEW.id);
  END IF;
  IF NEW.purchase_order_id IS NOT NULL THEN
    PERFORM public.purchase_order_billing_agrees(NEW.tenant_id, NEW.purchase_order_id);
  END IF;
  IF NEW.status IN ('CONTABILIZADA', 'ANULADA') THEN
    PERFORM public.supplier_invoice_entry_agrees(NEW.tenant_id, NEW.id);
    PERFORM public.supplier_invoice_stock_agrees(NEW.tenant_id, NEW.id);
  END IF;
  -- Slice 14c-1 part b (BR-PAY-032): only an insert or a change of status moves what the advance holds.
  IF NEW.advance_id IS NOT NULL AND (TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM NEW.status) THEN
    PERFORM public.advance_agrees(NEW.tenant_id, NEW.advance_id);
  END IF;
  IF NEW.status = 'CONTABILIZADA' AND (TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM 'CONTABILIZADA') THEN
    PERFORM public.supplier_invoice_posting_agrees(NEW.tenant_id, NEW.id);
    PERFORM public.supplier_invoice_advance_applies(NEW.tenant_id, NEW.id);
  END IF;
  RETURN NULL;
END
$$;

CREATE FUNCTION supplier_credit_note_agrees(p_tenant uuid, p_note uuid, p_recorded boolean) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n    record;
  inv  record;
  d    integer;
  k    text := 'bba.ncc_agreed_' || replace(p_note::text, '-', '_');
BEGIN
  -- Each deferred row trigger of the note, its lines, its movements and its entry asks for this agreement: one proof per
  -- transaction and note (they all run at commit, after every change).
  IF current_setting(k, true) = '1' THEN
    RETURN;
  END IF;
  PERFORM set_config(k, '1', true);
  SELECT * INTO n FROM public.supplier_credit_note WHERE tenant_id = p_tenant AND id = p_note;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_credit_note %: it does not exist (BR-PAY-049)', p_note USING ERRCODE = 'check_violation';
  END IF;
  -- The cited invoice: of its supplier and branch, its IVA facts, dated on or before the note, posted while the note is live.
  SELECT supplier_id, branch_id, cost_center_id, business_line_id, project_id, vat_credit, vat_rate_bp, invoice_date, status, entry_id,
         total, advance_applied, credit_applied INTO inv
    FROM public.supplier_invoice WHERE tenant_id = n.tenant_id AND id = n.cited_invoice_id;
  IF NOT FOUND OR inv.supplier_id <> n.supplier_id OR inv.branch_id <> n.branch_id OR inv.vat_credit <> n.vat_credit
     OR inv.vat_rate_bp <> n.vat_rate_bp OR n.note_date < inv.invoice_date
     OR (n.status = 'CONTABILIZADA' AND inv.status <> 'CONTABILIZADA') THEN
    RAISE EXCEPTION 'supplier_credit_note %: it cites a posted invoice of its supplier and branch, of its IVA facts, dated on or before it (BR-PAY-049)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  -- The payables the application lowers are the account of the invoice entry's first credit line (the line a payment copies).
  IF n.applied_to_invoice > 0 AND NOT EXISTS (
       SELECT 1 FROM public.journal_entry_line il
        WHERE il.tenant_id = n.tenant_id AND il.entry_id = inv.entry_id AND il.account_id = n.payables_account_id
          AND il.line_no = (SELECT min(c.line_no) FROM public.journal_entry_line c
                             WHERE c.tenant_id = il.tenant_id AND c.entry_id = il.entry_id AND c.credit > 0)
          AND il.branch_id IS NOT DISTINCT FROM inv.branch_id AND il.cost_center_id IS NOT DISTINCT FROM inv.cost_center_id
          AND il.business_line_id IS NOT DISTINCT FROM inv.business_line_id AND il.project_id IS NOT DISTINCT FROM inv.project_id) THEN
    RAISE EXCEPTION 'supplier_credit_note %: what it applies lowers the payables account of its invoice''s first credit line (BR-PAY-049)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  -- Its lines: as many as it says, summing to its figures, each on a line of the cited invoice of the right kind.
  IF (SELECT count(*) FROM public.supplier_credit_note_line l WHERE l.tenant_id = n.tenant_id AND l.note_id = n.id) <> n.line_count
     OR (SELECT coalesce(sum(l.base), 0) FROM public.supplier_credit_note_line l WHERE l.tenant_id = n.tenant_id AND l.note_id = n.id) <> n.base_total
     OR (SELECT coalesce(sum(l.vat), 0) FROM public.supplier_credit_note_line l WHERE l.tenant_id = n.tenant_id AND l.note_id = n.id) <> n.vat_total
     OR EXISTS (
       SELECT 1 FROM public.supplier_credit_note_line l
         LEFT JOIN public.supplier_invoice_line il ON il.tenant_id = l.tenant_id AND il.invoice_id = n.cited_invoice_id
                                                  AND il.line_no = l.invoice_line_no
        WHERE l.tenant_id = n.tenant_id AND l.note_id = n.id AND l.invoice_line_no IS NOT NULL
          AND (il.line_no IS NULL
               OR (l.kind = 'DEVOLUCION' AND (il.kind <> 'INVENTARIO' OR il.product_id IS DISTINCT FROM l.product_id))
               OR (l.kind = 'IMPORTE' AND (il.kind <> 'GASTO' OR il.account_id IS DISTINCT FROM l.account_id)))) THEN
    RAISE EXCEPTION 'supplier_credit_note %: its lines are as many as it says, sum to its figures and name the cited invoice''s lines of their kind (BR-PAY-049)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  -- The accounts: the debit balances' is the role's when recorded; the IVA's is one the cited invoice's entry debits (BR-PAY-049).
  IF ((n.version = 1 AND n.status = 'CONTABILIZADA') AND n.debit_amount > 0 AND n.debit_account_id IS DISTINCT FROM
        (SELECT s.account_id FROM public.system_account s WHERE s.tenant_id = n.tenant_id AND s.role = 'SUPPLIER_DEBIT_BALANCES'))
     OR (n.vat_total > 0 AND NOT EXISTS (
           SELECT 1 FROM public.journal_entry_line v WHERE v.tenant_id = n.tenant_id AND v.entry_id = inv.entry_id
              AND v.account_id = n.vat_account_id AND v.debit > 0)) THEN
    RAISE EXCEPTION 'supplier_credit_note %: its debit balances are on the role''s account and its IVA on an account its invoice debits (BR-PAY-049)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  -- Its live notes together never take more of an invoice line than it holds (quantity, base and IVA, the IVA in proportion to the
  -- base within a cent), nor more of the invoice than its total (BR-PAY-049).
  IF n.status = 'CONTABILIZADA' AND (
     (SELECT coalesce(sum(x.total), 0) FROM public.supplier_credit_note x
       WHERE x.tenant_id = n.tenant_id AND x.cited_invoice_id = n.cited_invoice_id AND x.status = 'CONTABILIZADA') > inv.total
     OR EXISTS (
       SELECT 1 FROM public.supplier_credit_note_line l
         JOIN public.supplier_invoice_line il ON il.tenant_id = l.tenant_id AND il.invoice_id = n.cited_invoice_id AND il.line_no = l.invoice_line_no
        WHERE l.tenant_id = n.tenant_id AND l.note_id = n.id AND l.vat * il.base > il.vat * l.base + il.base)) THEN
    RAISE EXCEPTION 'supplier_credit_note %: its notes take no more of the invoice than it holds, line IVA in proportion to its base (BR-PAY-049)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  IF n.status = 'CONTABILIZADA' AND EXISTS (
       SELECT 1 FROM public.supplier_invoice_line il
         JOIN LATERAL (
           SELECT coalesce(sum(l.quantity), 0) AS q, sum(l.base) AS b, sum(l.vat) AS v
             FROM public.supplier_credit_note_line l
             JOIN public.supplier_credit_note x ON x.tenant_id = l.tenant_id AND x.id = l.note_id
            WHERE x.tenant_id = il.tenant_id AND x.cited_invoice_id = il.invoice_id AND x.status = 'CONTABILIZADA'
              AND l.invoice_line_no = il.line_no) r ON true
        WHERE il.tenant_id = n.tenant_id AND il.invoice_id = n.cited_invoice_id
          AND (r.q > il.quantity OR r.b > il.base OR r.v > il.vat)) THEN
    RAISE EXCEPTION 'supplier_credit_note %: the live notes of an invoice take no more of a line than it holds (BR-PAY-049)', n.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Its stock: per cited invoice line, the returns' quantity and value are its lines'; each return names the COMPRA of that line
  -- (the invoice's COMPRAs of a product, in the order written, are its inventory lines' in line order); at its branch on its stock date.
  IF EXISTS (
       WITH cm AS (
         SELECT m.id, m.product_id, row_number() OVER (PARTITION BY m.product_id ORDER BY m.sequence) AS ord
           FROM public.stock_movement m
          WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = n.cited_invoice_id
            AND m.kind = 'COMPRA' AND m.branch_id = n.branch_id),
       lo AS (
         SELECT il.line_no, il.product_id, row_number() OVER (PARTITION BY il.product_id ORDER BY il.line_no) AS ord
           FROM public.supplier_invoice_line il
          WHERE il.tenant_id = n.tenant_id AND il.invoice_id = n.cited_invoice_id AND il.kind = 'INVENTARIO'),
       want AS (
         SELECT l.invoice_line_no::integer AS line_no, sum(l.quantity)::bigint AS q, sum(l.base)::bigint AS v
           FROM public.supplier_credit_note_line l
          WHERE l.tenant_id = n.tenant_id AND l.note_id = n.id AND l.kind = 'DEVOLUCION' GROUP BY l.invoice_line_no),
       got AS (
         SELECT lo.line_no::integer AS line_no, sum(m.quantity_out)::bigint AS q, sum(m.value_out)::bigint AS v
           FROM public.stock_movement m
           LEFT JOIN cm ON cm.id = m.source_movement_id
           LEFT JOIN lo ON lo.product_id = cm.product_id AND lo.ord = cm.ord
          WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SUPPLIER_CREDIT_NOTE' AND m.document_id = n.id
            AND m.kind = 'DEVOLUCION_COMPRA' AND m.branch_id = n.branch_id AND m.movement_date = n.stock_date
          GROUP BY lo.line_no)
       SELECT 1 FROM ((SELECT * FROM want EXCEPT SELECT * FROM got) UNION ALL (SELECT * FROM got EXCEPT SELECT * FROM want)) x) THEN
    RAISE EXCEPTION 'supplier_credit_note %: its returns of stock are its lines'' quantities and values, each of its invoice line''s own purchase, at its branch on its stock date (BR-PAY-049, BR-INV-001)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       SELECT 1 FROM public.stock_movement m
         LEFT JOIN public.stock_movement s ON s.tenant_id = m.tenant_id AND s.id = m.source_movement_id
        WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SUPPLIER_CREDIT_NOTE' AND m.document_id = n.id
          AND m.kind = 'DEVOLUCION_COMPRA'
          AND (s.kind IS DISTINCT FROM 'COMPRA' OR s.document_type IS DISTINCT FROM 'SUPPLIER_INVOICE'
               OR s.document_id IS DISTINCT FROM n.cited_invoice_id)) THEN
    RAISE EXCEPTION 'supplier_credit_note %: each return names a COMPRA of its cited invoice (BR-PAY-049)', n.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.stock_movement m
       WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SUPPLIER_CREDIT_NOTE' AND m.document_id = n.id
         AND m.kind = 'ANULACION_DEVOLUCION_COMPRA')
     <> (CASE n.status WHEN 'ANULADA' THEN (SELECT count(*) FROM public.stock_movement m
                                             WHERE m.tenant_id = n.tenant_id AND m.document_type = 'SUPPLIER_CREDIT_NOTE'
                                               AND m.document_id = n.id AND m.kind = 'DEVOLUCION_COMPRA') ELSE 0 END) THEN
    RAISE EXCEPTION 'supplier_credit_note %: its returns are undone exactly when it is void (BR-PAY-049)', n.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Its entry: CO of its date, total and number, posted while live and voided once void, every line as the note says.
  d := (n.applied_to_invoice > 0)::integer + (n.debit_amount > 0)::integer;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin = 'PURCHASING' AND e.type = 'CO'
          AND e.document_type = 'SUPPLIER_CREDIT_NOTE' AND e.document_id = n.id AND e.document_purpose = 'MAIN'
          AND e.document_date = n.note_date AND e.total = n.total AND e.reference = n.number
          AND e.line_count = d + n.line_count + (n.vat_total > 0)::integer
          AND e.status = CASE n.status WHEN 'CONTABILIZADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'supplier_credit_note %: its entry must be its own, CO, of its date, total and number, posted while live and voided once void (BR-JRN-014, BR-PAY-049)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       WITH exp AS (
         SELECT 1 AS line_no, n.payables_account_id AS account_id, n.applied_to_invoice AS debit, 0::bigint AS credit,
                inv.branch_id AS branch_id, inv.cost_center_id AS cost_center_id, inv.business_line_id AS business_line_id,
                inv.project_id AS project_id
          WHERE n.applied_to_invoice > 0
         UNION ALL
         SELECT (n.applied_to_invoice > 0)::integer + 1, n.debit_account_id, n.debit_amount, 0::bigint, inv.branch_id, NULL::uuid,
                NULL::uuid, NULL::uuid
          WHERE n.debit_amount > 0
         UNION ALL
         SELECT d + l.line_no, CASE WHEN el.line_no IS NULL THEN l.account_id ELSE el.account_id END, 0::bigint, l.base,
                CASE WHEN el.line_no IS NULL THEN inv.branch_id ELSE el.branch_id END,
                CASE WHEN el.line_no IS NULL THEN inv.cost_center_id ELSE el.cost_center_id END,
                CASE WHEN el.line_no IS NULL THEN inv.business_line_id ELSE el.business_line_id END,
                CASE WHEN el.line_no IS NULL THEN inv.project_id ELSE el.project_id END
           FROM public.supplier_credit_note_line l
           LEFT JOIN public.journal_entry_line el ON el.tenant_id = l.tenant_id AND el.entry_id = inv.entry_id AND el.line_no = l.invoice_line_no
          WHERE l.tenant_id = n.tenant_id AND l.note_id = n.id
         UNION ALL
         SELECT d + n.line_count + 1, n.vat_account_id, 0::bigint, n.vat_total, inv.branch_id, inv.cost_center_id, inv.business_line_id,
                inv.project_id
          WHERE n.vat_total > 0
       ), act AS (
         SELECT l.line_no::integer AS line_no, l.account_id, l.debit, l.credit, l.branch_id, l.cost_center_id, l.business_line_id, l.project_id
           FROM public.journal_entry_line l WHERE l.tenant_id = n.tenant_id AND l.entry_id = n.entry_id
       )
       SELECT 1 FROM ((SELECT * FROM exp EXCEPT SELECT * FROM act) UNION ALL (SELECT * FROM act EXCEPT SELECT * FROM exp)) x) THEN
    RAISE EXCEPTION 'supplier_credit_note %: its entry debits the payables account for what it applies and the debit balances for the rest, and credits each line on its invoice''s own entry line (or the line''s account) and the IVA (BR-JRN-014, BR-PAY-049)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.supplier_invoice_credit_agrees(n.tenant_id, n.cited_invoice_id);
END
$$;

CREATE FUNCTION supplier_credit_note_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'supplier_credit_note_line' THEN
    PERFORM public.supplier_credit_note_agrees(NEW.tenant_id, NEW.note_id, false);
  ELSE
    PERFORM public.supplier_credit_note_agrees(NEW.tenant_id, NEW.id, TG_OP = 'INSERT');
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER supplier_credit_note_check_tg
  AFTER INSERT OR UPDATE ON supplier_credit_note DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION supplier_credit_note_check();
CREATE CONSTRAINT TRIGGER supplier_credit_note_line_check_tg
  AFTER INSERT ON supplier_credit_note_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION supplier_credit_note_check();

-- The journal's side: an entry naming a note is that note's entry, and agrees with it whenever it is inserted or changes state (a
-- void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_supplier_credit_note_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.supplier_credit_note n WHERE n.tenant_id = NEW.tenant_id AND n.id = NEW.document_id AND n.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a supplier''s credit note is that note''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.supplier_credit_note_agrees(NEW.tenant_id, NEW.document_id, false);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_supplier_credit_note_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'SUPPLIER_CREDIT_NOTE') EXECUTE FUNCTION journal_entry_supplier_credit_note_check();

-- The stock's side: a movement naming a note is that note's, and the note agrees with its movements at commit.
CREATE FUNCTION stock_movement_supplier_credit_note_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.supplier_credit_note n WHERE n.tenant_id = NEW.tenant_id AND n.id = NEW.document_id) THEN
    RAISE EXCEPTION 'stock_movement: a return of purchased stock needs its credit note (BR-PAY-049)' USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.supplier_credit_note_agrees(NEW.tenant_id, NEW.document_id, false);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER stock_movement_supplier_credit_note_tg
  AFTER INSERT ON stock_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'SUPPLIER_CREDIT_NOTE') EXECUTE FUNCTION stock_movement_supplier_credit_note_check();

-- Called by the trigger functions, which run as the application role.
GRANT EXECUTE ON FUNCTION supplier_credit_note_agrees(uuid, uuid, boolean) TO bba_app;
GRANT EXECUTE ON FUNCTION supplier_invoice_credit_agrees(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION supplier_invoice_debit_note_agrees(uuid, uuid, boolean) TO bba_app;
GRANT EXECUTE ON FUNCTION supplier_invoice_notes_hold(uuid, uuid) TO bba_app;

ALTER TABLE supplier_credit_note ENABLE ROW LEVEL SECURITY;
ALTER TABLE supplier_credit_note FORCE ROW LEVEL SECURITY;
CREATE POLICY supplier_credit_note_isolation ON supplier_credit_note
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE supplier_credit_note_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE supplier_credit_note_line FORCE ROW LEVEL SECURITY;
CREATE POLICY supplier_credit_note_line_isolation ON supplier_credit_note_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PAY-050 inserts a note and its lines (status and version take their defaults); UC-PAY-053 voids it. Nothing deletes one.
GRANT SELECT ON supplier_credit_note TO bba_app;
GRANT INSERT (id, tenant_id, number, supplier_id, cited_invoice_id, branch_id, dte_series, dte_number, dte_authorization, note_date,
  stock_date, vat_credit, vat_rate_bp, total, base_total, vat_total, line_count, applied_to_invoice, debit_amount, payables_account_id,
  debit_account_id, vat_account_id, reason, entry_id, created_at, created_by, updated_at, updated_by) ON supplier_credit_note TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON supplier_credit_note TO bba_app;
GRANT SELECT ON supplier_credit_note_line TO bba_app;
GRANT INSERT (tenant_id, note_id, line_no, kind, invoice_line_no, product_id, account_id, description, quantity, base, vat)
  ON supplier_credit_note_line TO bba_app;
