-- The fiscal credit note on a sale (slice 15d, stage 2, 2026-12-12; gap G-42; c-51 a, R-15 a, c-100 a, a-12, a-05 provisional). Owning
-- module: sales (sales.sal). Implements: UC-SAL-034..041, BR-SAL-002 (the single flow, conflict #6), BR-SAL-038 (the note's entry),
-- BR-SAL-040 (the refund to the sale's balance, `SALDO`), BR-SAL-043 (the cancellation), BR-SAL-044 (what notes may add up to). After
-- V20261213010100 (15c's receivable documents) and V20261213010200 (15c's withdrawal); the subject SALE_NOTE, the document SALE_NOTE
-- (type VE, purposes MAIN and COST) and the stock kinds are registered by V20261212000000 and not restated here.
--
-- What stage 2 builds: the credit note (NCV, DTE NCRE) refunded to the sale's open balance (`SALDO`, a credit sale), partial by line
-- or amount or a total annulment (`ANULACION`), with no returned stock yet (the line's quantity_returned is 0 until stage 3). The
-- debit note (NDV), the `EFECTIVO` and `BANCO` refunds, the till's co-signature and the notes on advances belong to stages 4 and 5:
-- type and refund_form admit only NCV and SALDO until then (their checks are this table's own and are widened there), so the database
-- proves nothing it does not yet build.
--
-- 1. sale_note and sale_note_line. A note is inserted PENDIENTE at version 1 with its first approval round (subject SALE_NOTE, one
--    step), submitted by its requester; the approval authorises it (AUTORIZADA, the entry posted, the DTE queued) or rejects it, or
--    its requester withdraws it. An authorised note carries the DTE's state as a sale does (fel_status PENDIENTE, CERTIFICADO,
--    ANULACION_PENDIENTE; ANULADA with RECHAZADO or ANULADO) and is its own queue for the certifier (fel_attempts,
--    fel_next_attempt_at, fel_claimed_until, fel_last_error: columns the application moves without a new version). sale_note_guard keeps
--    every transition: a note is authorised only with its round APPROVED by the updater, who did not request it; rejected only with
--    its round REJECTED by the updater and the same reason; withdrawn only with its round WITHDRAWN by its requester; the cancellation
--    is requested only by a person who neither requested nor authorised it (BR-APR-007) and is completed or refused by the certifier's
--    answer; a certifier's rejection cancels the note (the system). Nothing else changes after the insert.
--    sale_note_insert_check (insert only): the note copies its sale's customer, receiver, branch and dimensions; a `SALDO` note is on a
--    credit sale that is EMITIDA and CERTIFICADO. sale_note_lines_agree (deferred): the lines number 1 to line_count, add up to the
--    note's base, IVA and total, split at the sale's rate (BR-SAL-005), each on a line of its sale. sale_note_caps (deferred, when a
--    note becomes AUTORIZADA): the authorised notes of a sale add up to at most its total, each sale line carries at most its net, and
--    an ANULACION is exactly the rest (BR-SAL-044). sale_note_entry_agrees (deferred, both from the note and from its entry): the
--    entry is the note's own, of its date, total and reference, posted while the note is AUTORIZADA and voided once it is ANULADA, with
--    its lines: the base debited to the returns account, the IVA to the IVA debit account, the total credited to the sale's
--    receivable account as the sale's entry debited it (a copied line, BR-JRN-016 as widened), all with the note's dimensions.
-- 2. customer_balance_write, customer_balance_drift and sale_receipts_hold, restated from V20261213010100: an authorised `SALDO` note
--    lowers the sale's open balance (held with the receipts and the abonos, at most the sale's total, and a sale with one is not
--    voided) and the customer's balance, and its cancellation gives both back.
-- 3. journal_entry_line_account_guard, restated from V20261213010100 (its newest text, which carries the year close's closing
--    exemption and 15c's CUSTOMER_NOTE exemption): the credit lines of a SALES / VE / SALE_NOTE entry join the copied-line exemption in
--    its six places; sale_note_entry_agrees proves every credit line a copy of the sale's.
-- 4. approval_round_withdrawn_ck and approval_step_guard, restated from V20261213010200: a SALE_NOTE round may be WITHDRAWN.
-- 5. RLS forced, no delete, no truncate; the application role inserts the note's own columns and updates only the decision's.
--
-- Standard columns on sale_note; sale_note_line is written once with its note (the note carries the version). Money in cents, quantities
-- in thousandths. No backfill: no note exists before this slice.

-- 1 ---------------------------------------------------------------------------------------------------------------------------------
CREATE TABLE sale_note (
  id                      uuid        PRIMARY KEY,
  tenant_id               uuid        NOT NULL REFERENCES tenant (id),
  number                  text        COLLATE "C" NOT NULL CONSTRAINT sale_note_number_ck CHECK (number ~ '^N(CV|DV)-[0-9]{4}-[0-9]{6,7}$'),
  -- NDV (the debit note) joins in stage 5.
  type                    text        NOT NULL CONSTRAINT sale_note_type_ck CHECK (type = 'NCV'),
  sale_id                 uuid        NOT NULL,
  customer_id             uuid        NOT NULL,
  receiver_nit            text        NOT NULL,
  receiver_id_kind        text        NOT NULL CONSTRAINT sale_note_receiver_id_kind_ck CHECK (receiver_id_kind IN ('NIT', 'CUI', 'CF')),
  receiver_name           text        NOT NULL,
  reason_kind             text        NOT NULL CONSTRAINT sale_note_reason_kind_ck
                                        CHECK (reason_kind IN ('DEVOLUCION', 'DESCUENTO', 'ERROR', 'ANULACION')),
  reason                  text        NOT NULL CONSTRAINT sale_note_reason_ck
                                        CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 500 AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  note_date               date        NOT NULL CONSTRAINT sale_note_date_ck CHECK (note_date >= DATE '2026-01-01'),
  branch_id               uuid        NOT NULL,
  cost_center_id          uuid,
  business_line_id        uuid,
  project_id              uuid,
  base                    bigint      NOT NULL CONSTRAINT sale_note_base_ck CHECK (base BETWEEN 0 AND 1000000000000),
  vat                     bigint      NOT NULL CONSTRAINT sale_note_vat_ck CHECK (vat BETWEEN 0 AND 1000000000000),
  total                   bigint      NOT NULL CONSTRAINT sale_note_total_ck CHECK (total BETWEEN 1 AND 1000000000000),
  -- Stage 4 adds EFECTIVO and BANCO.
  refund_form             text        NOT NULL CONSTRAINT sale_note_refund_form_ck CHECK (refund_form = 'SALDO'),
  line_count              smallint    NOT NULL CONSTRAINT sale_note_line_count_ck CHECK (line_count BETWEEN 1 AND 50),
  status                  text        NOT NULL DEFAULT 'PENDIENTE' CONSTRAINT sale_note_status_ck
                                        CHECK (status IN ('PENDIENTE', 'AUTORIZADA', 'RECHAZADA', 'RETIRADA', 'ANULADA')),
  current_round_id        uuid        NOT NULL,
  authorised_by           uuid,
  authorised_at           timestamptz,
  returns_account_id      uuid,
  vat_account_id          uuid,
  receivable_account_id   uuid,
  entry_id                uuid,
  cost_entry_id           uuid,
  fel_status              text        CONSTRAINT sale_note_fel_status_ck
                                        CHECK (fel_status IN ('PENDIENTE', 'CERTIFICADO', 'RECHAZADO', 'ANULACION_PENDIENTE', 'ANULADO')),
  fel_uuid                uuid,
  fel_series              text        CONSTRAINT sale_note_fel_series_ck CHECK (fel_series ~ '^[A-Za-z0-9-]{1,40}$'),
  fel_number              text        CONSTRAINT sale_note_fel_number_ck CHECK (fel_number ~ '^[A-Za-z0-9-]{1,40}$'),
  fel_certified_at        timestamptz,
  fel_reject_code         text        CONSTRAINT sale_note_fel_reject_code_ck CHECK (fel_reject_code ~ '^[A-Za-z0-9._-]{1,40}$'),
  fel_cancel_refusal_code text        CONSTRAINT sale_note_fel_cancel_refusal_code_ck CHECK (fel_cancel_refusal_code ~ '^[A-Za-z0-9._-]{1,40}$'),
  fel_cancelled_at        timestamptz,
  -- The day the DTE is booked (written once at its certification, as a sale's: BR-SAL-005's sales book, ADR-0023 amendment 3).
  book_date               date,
  -- The note is its own queue for the certifier: the application moves these without a new version.
  fel_attempts            integer     NOT NULL DEFAULT 0 CONSTRAINT sale_note_fel_attempts_ck CHECK (fel_attempts >= 0),
  fel_next_attempt_at     timestamptz,
  fel_claimed_until       timestamptz,
  fel_last_error          text        CONSTRAINT sale_note_fel_last_error_ck CHECK (char_length(fel_last_error) BETWEEN 1 AND 40),
  rejection_reason        text        CONSTRAINT sale_note_rejection_reason_ck CHECK (char_length(btrim(rejection_reason)) BETWEEN 1 AND 500),
  void_reason             text        CONSTRAINT sale_note_void_reason_ck
                                        CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500),
  void_requested_at       timestamptz,
  void_requested_by       uuid,
  voided_at               timestamptz,
  voided_by               uuid,
  created_at              timestamptz NOT NULL DEFAULT now(),
  created_by              uuid        NOT NULL,
  updated_at              timestamptz NOT NULL DEFAULT now(),
  updated_by              uuid,
  version                 bigint      NOT NULL DEFAULT 1,
  CONSTRAINT sale_note_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT sale_note_number_uq UNIQUE (tenant_id, number),
  CONSTRAINT sale_note_round_uq UNIQUE (tenant_id, current_round_id),
  -- BR-NUM-002: the number's year is the note date's, and its prefix is its type's.
  CONSTRAINT sale_note_number_year_ck CHECK (
    CASE WHEN number ~ '^N(CV|DV)-[0-9]{4}-' THEN substr(number, 5, 4)::integer = extract(year FROM note_date)::integer
              AND left(number, 3) = type ELSE false END),
  CONSTRAINT sale_note_split_ck CHECK (total = base + vat),
  -- The DTE's fields: present exactly once the certifier has authorised it (CERTIFICADO, ANULACION_PENDIENTE, ANULADO).
  CONSTRAINT sale_note_fel_dte_ck CHECK (
    (fel_status IN ('CERTIFICADO', 'ANULACION_PENDIENTE', 'ANULADO'))
      = (fel_uuid IS NOT NULL AND fel_series IS NOT NULL AND fel_number IS NOT NULL AND fel_certified_at IS NOT NULL
         AND book_date IS NOT NULL)
    AND (fel_status IN ('CERTIFICADO', 'ANULACION_PENDIENTE', 'ANULADO')
         OR (fel_uuid IS NULL AND fel_series IS NULL AND fel_number IS NULL AND fel_certified_at IS NULL AND book_date IS NULL))),
  CONSTRAINT sale_note_fel_reject_ck CHECK ((fel_status = 'RECHAZADO') = (fel_reject_code IS NOT NULL)),
  CONSTRAINT sale_note_fel_refusal_ck CHECK (
    fel_cancel_refusal_code IS NULL OR fel_status IN ('CERTIFICADO', 'ANULACION_PENDIENTE', 'ANULADO')),
  CONSTRAINT sale_note_fel_cancelled_ck CHECK ((fel_status = 'ANULADO') = (fel_cancelled_at IS NOT NULL)),
  CONSTRAINT sale_note_void_request_ck CHECK (
    (void_requested_at IS NULL) = (void_requested_by IS NULL)
    AND (fel_status IN ('ANULACION_PENDIENTE', 'ANULADO')) = (void_requested_at IS NOT NULL)),
  -- The decision's columns follow the status.
  CONSTRAINT sale_note_decision_ck CHECK (
    (status = 'PENDIENTE' AND fel_status IS NULL AND entry_id IS NULL AND cost_entry_id IS NULL AND authorised_by IS NULL
     AND authorised_at IS NULL AND returns_account_id IS NULL AND vat_account_id IS NULL AND receivable_account_id IS NULL
     AND rejection_reason IS NULL AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'AUTORIZADA' AND fel_status IN ('PENDIENTE', 'CERTIFICADO', 'ANULACION_PENDIENTE') AND entry_id IS NOT NULL
        AND cost_entry_id IS NULL
        AND authorised_by IS NOT NULL AND authorised_at IS NOT NULL AND returns_account_id IS NOT NULL
        AND (vat_account_id IS NOT NULL) = (vat > 0) AND receivable_account_id IS NOT NULL
        AND rejection_reason IS NULL AND (void_reason IS NOT NULL) = (fel_status = 'ANULACION_PENDIENTE')
        AND voided_at IS NULL AND voided_by IS NULL)
    OR (status IN ('RECHAZADA') AND fel_status IS NULL AND entry_id IS NULL AND cost_entry_id IS NULL AND authorised_by IS NULL
        AND returns_account_id IS NULL AND vat_account_id IS NULL AND receivable_account_id IS NULL AND rejection_reason IS NOT NULL
        AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'RETIRADA' AND fel_status IS NULL AND entry_id IS NULL AND cost_entry_id IS NULL AND authorised_by IS NULL
        AND returns_account_id IS NULL AND vat_account_id IS NULL AND receivable_account_id IS NULL AND rejection_reason IS NULL
        AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADA' AND fel_status IN ('RECHAZADO', 'ANULADO') AND entry_id IS NOT NULL AND authorised_by IS NOT NULL
        AND returns_account_id IS NOT NULL AND receivable_account_id IS NOT NULL AND rejection_reason IS NULL
        AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)),
  CONSTRAINT sale_note_sale_fk FOREIGN KEY (tenant_id, sale_id) REFERENCES sale (tenant_id, id),
  CONSTRAINT sale_note_customer_fk FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id),
  CONSTRAINT sale_note_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT sale_note_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT sale_note_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT sale_note_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id),
  CONSTRAINT sale_note_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT sale_note_returns_account_fk FOREIGN KEY (tenant_id, returns_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT sale_note_vat_account_fk FOREIGN KEY (tenant_id, vat_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT sale_note_receivable_account_fk FOREIGN KEY (tenant_id, receivable_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT sale_note_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id),
  CONSTRAINT sale_note_cost_entry_fk FOREIGN KEY (tenant_id, cost_entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- UC-SAL-034: the list by date and number (descending), its sale and customer filters (also those foreign keys' indexes).
CREATE INDEX sale_note_date_idx ON sale_note (tenant_id, note_date, number, id);
CREATE INDEX sale_note_sale_idx ON sale_note (tenant_id, sale_id, status);
CREATE INDEX sale_note_customer_idx ON sale_note (tenant_id, customer_id, note_date, number, id);
-- "Por atender": the notes waiting for authorisation are a handful.
CREATE INDEX sale_note_pending_idx ON sale_note (tenant_id, number) WHERE status = 'PENDIENTE';
-- The certifier's queue: the authorised notes with something to send (ADR-0018), and the period close's hold (BR-PER-005).
CREATE INDEX sale_note_fel_open_idx ON sale_note (tenant_id, fel_next_attempt_at, id)
  WHERE status = 'AUTORIZADA' AND fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE');
CREATE INDEX sale_note_fel_period_idx ON sale_note (tenant_id, note_date) WHERE fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE');
-- The sales book's NCV rows (UC-SAL-005): by the day the DTE is booked.
CREATE INDEX sale_note_book_idx ON sale_note (tenant_id, book_date, fel_series, fel_number, id)
  WHERE fel_status IN ('CERTIFICADO', 'ANULACION_PENDIENTE', 'ANULADO');
CREATE UNIQUE INDEX sale_note_fel_uuid_key ON sale_note (tenant_id, fel_uuid) WHERE fel_uuid IS NOT NULL;
-- One entry per note and purpose (ADR-0016) and the entries' foreign keys.
CREATE UNIQUE INDEX sale_note_entry_uq ON sale_note (tenant_id, entry_id) WHERE entry_id IS NOT NULL;
CREATE UNIQUE INDEX sale_note_cost_entry_uq ON sale_note (tenant_id, cost_entry_id) WHERE cost_entry_id IS NOT NULL;
-- The other foreign keys' indexes.
CREATE INDEX sale_note_branch_idx ON sale_note (tenant_id, branch_id);
CREATE INDEX sale_note_returns_account_idx ON sale_note (tenant_id, returns_account_id) WHERE returns_account_id IS NOT NULL;
CREATE INDEX sale_note_vat_account_idx ON sale_note (tenant_id, vat_account_id) WHERE vat_account_id IS NOT NULL;
CREATE INDEX sale_note_receivable_account_idx ON sale_note (tenant_id, receivable_account_id) WHERE receivable_account_id IS NOT NULL;
CREATE INDEX sale_note_cost_center_idx ON sale_note (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX sale_note_business_line_idx ON sale_note (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;
CREATE INDEX sale_note_project_idx ON sale_note (tenant_id, project_id) WHERE project_id IS NOT NULL;

CREATE TABLE sale_note_line (
  tenant_id          uuid     NOT NULL REFERENCES tenant (id),
  note_id            uuid     NOT NULL,
  line_no            smallint NOT NULL CONSTRAINT sale_note_line_no_ck CHECK (line_no BETWEEN 1 AND 50),
  sale_id            uuid     NOT NULL,
  sale_line_no       smallint NOT NULL,
  -- Thousandths of the returned goods (stage 3); 0 until then.
  quantity_returned  bigint   NOT NULL DEFAULT 0 CONSTRAINT sale_note_line_quantity_ck CHECK (quantity_returned = 0),
  -- The line's credit, IVA included, and its split at the sale's rate (BR-SAL-005).
  amount             bigint   NOT NULL CONSTRAINT sale_note_line_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  base               bigint   NOT NULL CONSTRAINT sale_note_line_base_ck CHECK (base >= 0),
  vat                bigint   NOT NULL CONSTRAINT sale_note_line_vat_ck CHECK (vat >= 0),
  PRIMARY KEY (tenant_id, note_id, line_no),
  CONSTRAINT sale_note_line_split_ck CHECK (amount = base + vat),
  CONSTRAINT sale_note_line_sale_line_uq UNIQUE (tenant_id, note_id, sale_line_no),
  CONSTRAINT sale_note_line_note_fk FOREIGN KEY (tenant_id, note_id) REFERENCES sale_note (tenant_id, id),
  CONSTRAINT sale_note_line_sale_line_fk FOREIGN KEY (tenant_id, sale_id, sale_line_no) REFERENCES sale_line (tenant_id, sale_id, line_no)
);
-- A sale line's notes (the caps, UC-SAL-036 E4) and the foreign key's index.
CREATE INDEX sale_note_line_sale_line_idx ON sale_note_line (tenant_id, sale_id, sale_line_no) INCLUDE (note_id, amount);

CREATE FUNCTION sale_note_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'sale_note_line: a line is written once with its note, never changed or removed' USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER sale_note_line_guard_tg BEFORE UPDATE OR DELETE ON sale_note_line
  FOR EACH ROW EXECUTE FUNCTION sale_note_line_guard();
CREATE TRIGGER sale_note_line_no_truncate_tg BEFORE TRUNCATE ON sale_note_line FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- The guard of the note's life (BR-SAL-002, BR-SAL-043, BR-APR-007), for the owner too.
CREATE FUNCTION sale_note_guard() RETURNS trigger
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
  decided  text[] := ARRAY['status', 'fel_status', 'returns_account_id', 'vat_account_id', 'receivable_account_id', 'entry_id',
                           'cost_entry_id', 'authorised_by', 'authorised_at', 'book_date'];
BEGIN
  SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'SALE_NOTE' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'sale_note %: the round is not this note''s', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    -- BR-SAL-002: a new note is PENDIENTE with its first round, just submitted by its requester.
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR NEW.fel_attempts <> 0 OR r.status <> 'OPEN' OR r.number <> 1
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
    IF NOT EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.role = 'SALES_RETURNS'
                    AND s.account_id = NEW.returns_account_id)
       OR (NEW.vat > 0 AND NOT EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.role = 'VAT_DEBIT'
                                        AND s.account_id = NEW.vat_account_id)) THEN
      RAISE EXCEPTION 'sale_note %: its returns and IVA accounts are those the system roles name (BR-SAL-038)', OLD.number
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
    own := queue || trace || ARRAY['status', 'fel_status', 'fel_reject_code', 'void_reason', 'voided_at', 'voided_by'];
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
    own := queue || trace || ARRAY['status', 'fel_status', 'fel_cancelled_at', 'voided_at', 'voided_by'];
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

CREATE TRIGGER sale_note_guard_tg BEFORE INSERT OR UPDATE ON sale_note
  FOR EACH ROW EXECUTE FUNCTION sale_note_guard();
CREATE TRIGGER sale_note_no_delete_tg BEFORE DELETE ON sale_note FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER sale_note_no_truncate_tg BEFORE TRUNCATE ON sale_note FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- At the insert only (so a sale's later state never blocks a decision): the note is its sale's, with its customer, receiver, branch and
-- dimensions, and a `SALDO` note is on a credit sale that is EMITIDA and CERTIFICADO (BR-SAL-040). The sale is locked FOR SHARE.
CREATE FUNCTION sale_note_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
BEGIN
  SELECT * INTO s FROM public.sale WHERE tenant_id = NEW.tenant_id AND id = NEW.sale_id FOR SHARE;
  IF NOT FOUND OR s.customer_id IS DISTINCT FROM NEW.customer_id OR s.receiver_nit IS DISTINCT FROM NEW.receiver_nit
     OR s.receiver_id_kind IS DISTINCT FROM NEW.receiver_id_kind OR s.receiver_name IS DISTINCT FROM NEW.receiver_name
     OR s.branch_id IS DISTINCT FROM NEW.branch_id OR s.cost_center_id IS DISTINCT FROM NEW.cost_center_id
     OR s.business_line_id IS DISTINCT FROM NEW.business_line_id OR s.project_id IS DISTINCT FROM NEW.project_id
     OR NEW.note_date < s.sale_date THEN
    RAISE EXCEPTION 'sale_note %: a note copies its sale''s customer, receiver, branch and dimensions and is not dated before it (BR-SAL-002)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO'
     OR (NEW.refund_form = 'SALDO' AND s.condition IS DISTINCT FROM 'CREDITO') THEN
    RAISE EXCEPTION 'sale_note %: a note is on a certified sale, and a note refunded to the balance on a credit sale (BR-SAL-040)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER sale_note_insert_check_tg BEFORE INSERT ON sale_note
  FOR EACH ROW EXECUTE FUNCTION sale_note_insert_check();

-- The lines agree with their note (BR-SAL-005's split at the sale's rate, BR-SAL-044): 1 to line_count, adding up to the note's base,
-- IVA and total, each on a line of its sale and at most that line's net; an ANULACION covers the whole of the sale.
CREATE FUNCTION sale_note_lines_agree(p_tenant uuid, p_note uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n  record;
  s  record;
  a  record;
BEGIN
  SELECT * INTO n FROM public.sale_note WHERE tenant_id = p_tenant AND id = p_note;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale_note_line: a line needs its note' USING ERRCODE = 'check_violation';
  END IF;
  SELECT vat_exempt, vat_rate_bp INTO s FROM public.sale WHERE tenant_id = n.tenant_id AND id = n.sale_id;
  SELECT count(*) AS c, max(x.line_no) AS hi, sum(x.amount) AS amount, sum(x.base) AS base, sum(x.vat) AS vat,
         bool_and(x.sale_id = n.sale_id) AS theirs,
         -- Each line's base is its amount's split at the sale's rate, half up; a sale exempt of IVA has none.
         bool_and(CASE WHEN s.vat_exempt THEN x.vat = 0
                       ELSE x.base = (2 * x.amount * 10000 + (10000 + s.vat_rate_bp)) / (2 * (10000 + s.vat_rate_bp)) END) AS split
    INTO a FROM public.sale_note_line x WHERE x.tenant_id = p_tenant AND x.note_id = p_note;
  IF a.c <> n.line_count OR a.hi IS DISTINCT FROM n.line_count::integer OR a.amount IS DISTINCT FROM n.total::numeric
     OR a.base IS DISTINCT FROM n.base::numeric OR a.vat IS DISTINCT FROM n.vat::numeric OR a.theirs IS NOT TRUE
     OR a.split IS NOT TRUE THEN
    RAISE EXCEPTION 'sale_note %: its lines number 1 to %, are its sale''s and add up to its base, IVA and total at the sale''s rate (BR-SAL-005, BR-SAL-044)',
      n.number, n.line_count USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- What the authorised notes of a sale may add up to (BR-SAL-044), read when one becomes AUTORIZADA: the sale is EMITIDA and CERTIFICADO,
-- the notes' totals at most its total, each of its lines carries at most its net (base plus IVA), and an ANULACION leaves nothing.
CREATE FUNCTION sale_note_caps(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s      record;
  taken  numeric;
  annul  integer;
BEGIN
  SELECT number, status, fel_status, total INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale FOR NO KEY UPDATE;
  SELECT coalesce(sum(t.total), 0), count(*) FILTER (WHERE t.reason_kind = 'ANULACION') INTO taken, annul
    FROM public.sale_note t WHERE t.tenant_id = p_tenant AND t.sale_id = p_sale AND t.type = 'NCV' AND t.status = 'AUTORIZADA';
  IF s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO' THEN
    RAISE EXCEPTION 'sale %: an authorised note is on a certified sale (BR-SAL-002)', s.number USING ERRCODE = 'check_violation';
  END IF;
  IF taken > s.total THEN
    RAISE EXCEPTION 'sale %: its authorised credit notes add up to % of a total of % (BR-SAL-044)', s.number, taken, s.total
      USING ERRCODE = 'check_violation';
  END IF;
  IF annul > 0 AND (annul > 1 OR taken <> s.total) THEN
    RAISE EXCEPTION 'sale %: a total annulment is the only note that leaves nothing of the sale (BR-SAL-044)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       SELECT 1 FROM public.sale_line l
        WHERE l.tenant_id = p_tenant AND l.sale_id = p_sale
          AND (SELECT coalesce(sum(x.amount), 0) FROM public.sale_note_line x
                 JOIN public.sale_note t ON t.tenant_id = x.tenant_id AND t.id = x.note_id
                WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND x.sale_line_no = l.line_no
                  AND t.status = 'AUTORIZADA') > l.base + l.vat) THEN
    RAISE EXCEPTION 'sale %: a line carries at most its net across its authorised credit notes (BR-SAL-044)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The entry agrees with the note (ADR-0016, BR-JRN-014, BR-SAL-038): its own, of its date, total and reference, POSTED while the note
-- is AUTORIZADA and VOIDED once it is ANULADA, with its lines. Both ways: the note's change and the entry's insert or change of state.
CREATE FUNCTION sale_note_entry_agrees(p_tenant uuid, p_note uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n     record;
  s     record;
  want  integer;
BEGIN
  SELECT * INTO n FROM public.sale_note WHERE tenant_id = p_tenant AND id = p_note;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale_note %: an entry of a note needs its note (BR-JRN-014)', p_note USING ERRCODE = 'check_violation';
  END IF;
  IF n.status IN ('PENDIENTE', 'RECHAZADA', 'RETIRADA') THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = n.tenant_id AND e.document_type = 'SALE_NOTE' AND e.document_id = n.id) THEN
      RAISE EXCEPTION 'sale_note %: a note not authorised has no entry (BR-SAL-038)', n.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  SELECT condition, entry_id INTO s FROM public.sale WHERE tenant_id = n.tenant_id AND id = n.sale_id;
  want := 2 + CASE WHEN n.vat > 0 THEN 1 ELSE 0 END;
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
            -- Line 1 debits the base to the returns account, line 2 (with IVA) the IVA to the IVA debit account, the last line credits
            -- the total to the sale's receivable account: the note's branch and dimensions on each.
            ((l.line_no = 1 AND l.debit = n.base AND l.credit = 0 AND l.account_id = n.returns_account_id)
             OR (n.vat > 0 AND l.line_no = 2 AND l.debit = n.vat AND l.credit = 0 AND l.account_id = n.vat_account_id)
             OR (l.line_no = want AND l.credit = n.total AND l.debit = 0 AND l.account_id = n.receivable_account_id
                 -- A copied line (BR-JRN-016 as widened): the account the sale's entry debited on its line 1.
                 AND EXISTS (SELECT 1 FROM public.journal_entry_line sl
                              WHERE sl.tenant_id = n.tenant_id AND sl.entry_id = s.entry_id AND sl.line_no = 1 AND sl.debit > 0
                                AND sl.account_id = n.receivable_account_id)))
            AND l.branch_id IS NOT DISTINCT FROM n.branch_id AND l.cost_center_id IS NOT DISTINCT FROM n.cost_center_id
            AND l.business_line_id IS NOT DISTINCT FROM n.business_line_id AND l.project_id IS NOT DISTINCT FROM n.project_id)) THEN
    RAISE EXCEPTION 'sale_note %: its entry''s lines are the base to the returns account, the IVA to the IVA debit account and the total to the sale''s receivable account (BR-SAL-038, BR-JRN-016)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  IF n.refund_form = 'SALDO' AND s.condition IS DISTINCT FROM 'CREDITO' THEN
    RAISE EXCEPTION 'sale_note %: a note refunded to the balance is on a credit sale (BR-SAL-040)', n.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION sale_note_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'sale_note_line' THEN
    PERFORM public.sale_note_lines_agree(NEW.tenant_id, NEW.note_id);
    RETURN NULL;
  END IF;
  PERFORM public.sale_note_lines_agree(NEW.tenant_id, NEW.id);
  PERFORM public.sale_note_entry_agrees(NEW.tenant_id, NEW.id);
  IF NEW.status = 'AUTORIZADA' AND (TG_OP = 'INSERT' OR OLD.status <> 'AUTORIZADA') THEN
    -- The sale's sums, then what holds its balance (receipts, abonos and now the notes). The application locks the sale before the customer;
    -- the order is the application's, a direct writer must keep it.
    PERFORM public.sale_note_caps(NEW.tenant_id, NEW.sale_id);
    PERFORM public.sale_receipts_hold(NEW.tenant_id, NEW.sale_id);
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER sale_note_check_tg
  AFTER INSERT OR UPDATE ON sale_note DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sale_note_check();
CREATE CONSTRAINT TRIGGER sale_note_line_check_tg
  AFTER INSERT ON sale_note_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sale_note_check();

-- The journal's side: an entry naming a note is that note's entry (MAIN, or from stage 3 its COST), and agrees with it whenever it is
-- inserted or changes state (a void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_sale_note_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.sale_note n
                  WHERE n.tenant_id = NEW.tenant_id AND n.id = NEW.document_id
                    AND ((NEW.document_purpose = 'MAIN' AND n.entry_id = NEW.id)
                      OR (NEW.document_purpose = 'COST' AND n.cost_entry_id = NEW.id))) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a sale note is that note''s entry (BR-JRN-014, BR-SAL-038)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.sale_note_entry_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_sale_note_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'SALE_NOTE') EXECUTE FUNCTION journal_entry_sale_note_check();

-- A sale is not voided, asked or done, while an authorised note refunded to its balance stands: sale_receipts_hold (below) counts the
-- note among what holds the sale and refuses a held sale that is not EMITIDA and CERTIFICADO; 15c's trigger on sale calls it.

-- 2 ---------------------------------------------------------------------------------------------------------------------------------
-- Restated from V20261213010100 (its newest text): sale_receipts_hold, customer_balance_write, customer_balance_drift.

CREATE OR REPLACE FUNCTION sale_receipts_hold(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s     record;
  held  numeric;
  w     record;
  cap   bigint;
BEGIN
  SELECT number, status, fel_status, total, vat_total INTO s FROM public.sale
   WHERE tenant_id = p_tenant AND id = p_sale FOR NO KEY UPDATE;
  -- 15c: what the posted receipts and the posted abonos apply.
  SELECT coalesce(sum(y.amount), 0) INTO held FROM (
    SELECT x.amount FROM public.receipt_application x
      JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
     WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO'
    UNION ALL
    SELECT a.amount FROM public.customer_note_application a
      JOIN public.customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id
     WHERE a.tenant_id = p_tenant AND a.sale_id = p_sale AND n.status = 'CONTABILIZADA'
    UNION ALL
    -- 15d (BR-SAL-040): a credit note refunded to the sale's balance (SALDO) lowers it while it is authorised.
    SELECT t.total FROM public.sale_note t
     WHERE t.tenant_id = p_tenant AND t.sale_id = p_sale AND t.type = 'NCV' AND t.refund_form = 'SALDO' AND t.status = 'AUTORIZADA') y;
  IF held > 0 AND (s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO') THEN
    RAISE EXCEPTION 'sale %: a % / % sale has a posted receipt or abono (BR-SAL-011, BR-SAL-017, BR-SAL-040)', s.number, s.status, s.fel_status
      USING ERRCODE = 'check_violation';
  END IF;
  IF held > s.total THEN
    RAISE EXCEPTION 'sale %: its posted receipts and abonos apply % of a total of % (BR-SAL-017, BR-SAL-036, BR-SAL-040)', s.number, held, s.total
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
  cap := (s.vat_total * 1500 + 5000) / 10000;
  IF w.withheld > cap THEN
    RAISE EXCEPTION 'sale %: its IVA withheld % is above 15 %% of its IVA %, % (BR-SAL-035)', s.number, w.withheld, s.vat_total, cap
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;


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


CREATE TRIGGER sale_note_balance_tg AFTER UPDATE OF status ON sale_note
  FOR EACH ROW EXECUTE FUNCTION customer_balance_write();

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
    ) x
    GROUP BY x.customer_id
  )
  SELECT coalesce(t.customer_id, v.customer_id), t.balance, v.balance
    FROM stored t FULL JOIN sold v ON v.customer_id = t.customer_id
   WHERE coalesce(t.balance, 0) <> coalesce(v.balance, 0)
   ORDER BY 1
$$;


-- 3 ---------------------------------------------------------------------------------------------------------------------------------
-- journal_entry_line_account_guard, from V20261213010100 (its newest text, the tenth definition): only the exemption of the credit
-- lines of a SALES / VE / SALE_NOTE entry is added, in each of its six places, beside the receipt return's and the customer note's.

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
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)))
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
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0))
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
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)))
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
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)))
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
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)))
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
                    OR (e.origin = 'SALES' AND e.type = 'VE' AND e.document_type = 'SALE_NOTE' AND n.credit > 0)))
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


-- 4 ---------------------------------------------------------------------------------------------------------------------------------
-- From V20261213010200 (the only definition of each): SALE_NOTE joins the withdrawable subjects.
ALTER TABLE approval_round DROP CONSTRAINT approval_round_withdrawn_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_withdrawn_ck
  CHECK (status <> 'WITHDRAWN' OR subject_type IN ('SUPPLIER_INVOICE', 'PURCHASE_ORDER_REVISION', 'CUSTOMER_NOTE', 'SALE_NOTE')) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_withdrawn_ck;

CREATE OR REPLACE FUNCTION approval_step_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r_status   text;
  r_type     text;
  steps      integer;
  submitter  uuid;
  validator  uuid;
  is_editor  boolean;
  has_steps  boolean;
BEGIN
  SELECT status, subject_type, step_count INTO r_status, r_type, steps
    FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id FOR UPDATE;
  IF r_status IS DISTINCT FROM 'OPEN' THEN
    RAISE EXCEPTION 'approval_step: the round is not open' USING ERRCODE = 'check_violation';
  END IF;
  SELECT EXISTS (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id),
         (SELECT actor_id FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'SUBMIT'),
         (SELECT actor_id FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'VALIDATE'),
         EXISTS (SELECT 1 FROM public.approval_step
                  WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'EDIT' AND actor_id = NEW.actor_id)
    INTO has_steps, submitter, validator, is_editor;

  IF NEW.kind = 'SUBMIT' THEN
    IF has_steps THEN
      RAISE EXCEPTION 'approval_step: a round is submitted once, first' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF submitter IS NULL THEN
    RAISE EXCEPTION 'approval_step: the round has no submission' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.kind = 'EDIT' THEN
    RETURN NEW;
  END IF;
  IF NEW.kind = 'WITHDRAW' THEN
    IF r_type NOT IN ('SUPPLIER_INVOICE', 'PURCHASE_ORDER_REVISION', 'CUSTOMER_NOTE', 'SALE_NOTE') THEN
      RAISE EXCEPTION 'approval_step: a % round is not withdrawn', r_type USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.actor_id = submitter OR is_editor THEN
    RAISE EXCEPTION 'approval_step: who submitted or changed the round cannot % it (BR-APR-002)', lower(NEW.kind)
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.kind = 'VALIDATE' THEN
    IF steps = 1 THEN
      RAISE EXCEPTION 'approval_step: a one-step % round has no validation', r_type USING ERRCODE = 'check_violation';
    END IF;
    IF validator IS NOT NULL THEN
      RAISE EXCEPTION 'approval_step: the round is already validated' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.kind = 'APPROVE' AND steps = 2 THEN
    IF validator IS NULL THEN
      RAISE EXCEPTION 'approval_step: approval comes after validation' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.actor_id = validator THEN
      RAISE EXCEPTION 'approval_step: the validator cannot approve (BR-APR-002)' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;


-- 5 ---------------------------------------------------------------------------------------------------------------------------------
ALTER TABLE sale_note ENABLE ROW LEVEL SECURITY;
ALTER TABLE sale_note FORCE ROW LEVEL SECURITY;
CREATE POLICY sale_note_isolation ON sale_note
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE sale_note_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE sale_note_line FORCE ROW LEVEL SECURITY;
CREATE POLICY sale_note_line_isolation ON sale_note_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON sale_note TO bba_app;
GRANT INSERT (id, tenant_id, number, type, sale_id, customer_id, receiver_nit, receiver_id_kind, receiver_name, reason_kind, reason,
  note_date, branch_id, cost_center_id, business_line_id, project_id, base, vat, total, refund_form, line_count, current_round_id,
  created_at, created_by, updated_at, updated_by) ON sale_note TO bba_app;
GRANT UPDATE (status, fel_status, returns_account_id, vat_account_id, receivable_account_id, entry_id, cost_entry_id, authorised_by,
  authorised_at, fel_uuid, fel_series, fel_number, fel_certified_at, fel_reject_code, fel_cancel_refusal_code, fel_cancelled_at,
  book_date, fel_attempts, fel_next_attempt_at, fel_claimed_until, fel_last_error, rejection_reason, void_reason, void_requested_at,
  void_requested_by, voided_at, voided_by, updated_at, updated_by, version) ON sale_note TO bba_app;
GRANT SELECT ON sale_note_line TO bba_app;
GRANT INSERT (tenant_id, note_id, line_no, sale_id, sale_line_no, quantity_returned, amount, base, vat) ON sale_note_line TO bba_app;

-- The deferred agreement functions are called by the triggers as the application role (as sale_lines_agree is).
GRANT EXECUTE ON FUNCTION sale_note_lines_agree(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION sale_note_caps(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION sale_note_entry_agrees(uuid, uuid) TO bba_app;
