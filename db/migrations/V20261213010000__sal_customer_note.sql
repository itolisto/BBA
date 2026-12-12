-- The customer regularisation note (slice 15c, stages 1 and 2, 2026-12-12; gap G-41; c-69 c, a-36, c-95 a). Owning module: sales
-- (sales.rec). Implements: UC-SAL-027..033, BR-SAL-036 (a cargo adds an open document to a customer's balance; an abono is applied to
-- named open documents and never leaves a credit; requested by one person, approved by another who posts it, voided by a third),
-- BR-SAL-037 (the returned cheque's fee: a cargo for exactly the bank's live debit movement it links, crediting that movement's counter
-- account), BR-NUM-002 (series NRC). After 14f's V20261212035600; before V20261213010100, which reshapes receipt_application and
-- restates the agreements that read the new tables.
--
-- 1. customer_note: the note and its decision. Inserted PENDIENTE at version 1 with its first approval round (subject CUSTOMER_NOTE,
--    registered by V20261212000000), submitted by its requester; one round only (a rejected or withdrawn note is requested again).
--    The decision's columns follow the status (customer_note_decision_ck): CONTABILIZADA carries the entry and the receivables account
--    it debited (a cargo; an abono's targets carry their own), ANULADA the void; RECHAZADA the rejection's reason; RETIRADA nothing
--    (its requester withdrew it). customer_note_guard keeps the transitions: a note posts only with its round APPROVED by the updater, is
--    rejected only with its round REJECTED by the updater and the same reason, is withdrawn only with its round WITHDRAWN by its own
--    requester, and is voided only by a person who neither requested nor approved it (BR-APR-007); nothing else changes after the
--    insert. customer_note_insert_check (insert only): the counter account is an active posting account that no system role names and
--    no bank account uses; the fee's links are consistent (BR-SAL-037); the movement and the return are locked FOR SHARE. fee_document_hold
--    (a trigger on bank_movement and on receipt_return): neither is voided while a live fee note (PENDIENTE or CONTABILIZADA) names it.
-- 2. customer_note_application: an abono's lines (1 to 50), each a target document: a sale (document_type SALE) or a cargo
--    (CUSTOMER_NOTE), exactly one id set. Written once with its note. The deferred agreement (V20261213010100) proves the targets.
-- 3. One live cargo per returned cheque and per bank movement (partial unique indexes: the fee's backstop).
-- 4. RLS forced, no delete, no truncate; the application role updates only the decision's columns.
--
-- Standard columns on customer_note. Money in cents, one live document per customer's open balance. No backfill.

-- 1 ---------------------------------------------------------------------------------------------------------------------------------
CREATE TABLE customer_note (
  id                  uuid        PRIMARY KEY,
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  number              text        COLLATE "C" NOT NULL CONSTRAINT customer_note_number_ck CHECK (number ~ '^NRC-[0-9]{4}-[0-9]{6,7}$'),
  customer_id         uuid        NOT NULL,
  kind                text        NOT NULL CONSTRAINT customer_note_kind_ck CHECK (kind IN ('CARGO', 'ABONO')),
  note_date           date        NOT NULL CONSTRAINT customer_note_date_ck CHECK (note_date >= DATE '2026-01-01'),
  branch_id           uuid        NOT NULL,
  amount              bigint      NOT NULL CONSTRAINT customer_note_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  counter_account_id  uuid        NOT NULL,
  cost_center_id      uuid,
  business_line_id    uuid,
  project_id          uuid,
  reason              text        NOT NULL CONSTRAINT customer_note_reason_ck
                                    CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 500 AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  -- BR-SAL-037: the fee case names both, or neither.
  receipt_return_id   uuid,
  bank_movement_id    uuid,
  -- A cargo is due on its date (no terms, decision 3 of the 15c list); an abono has none.
  due_date            date,
  application_count   smallint    NOT NULL DEFAULT 0 CONSTRAINT customer_note_application_count_ck CHECK (application_count BETWEEN 0 AND 50),
  status              text        NOT NULL DEFAULT 'PENDIENTE' CONSTRAINT customer_note_status_ck
                                    CHECK (status IN ('PENDIENTE', 'CONTABILIZADA', 'RECHAZADA', 'RETIRADA', 'ANULADA')),
  current_round_id    uuid        NOT NULL,
  receivable_account_id uuid,
  entry_id            uuid,
  rejection_reason    text        CONSTRAINT customer_note_rejection_reason_ck CHECK (char_length(btrim(rejection_reason)) BETWEEN 1 AND 500),
  void_reason         text        CONSTRAINT customer_note_void_reason_ck
                                    CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500),
  voided_at           timestamptz,
  voided_by           uuid,
  created_at          timestamptz NOT NULL DEFAULT now(),
  created_by          uuid        NOT NULL,
  updated_at          timestamptz NOT NULL DEFAULT now(),
  updated_by          uuid,
  version             bigint      NOT NULL DEFAULT 1,
  CONSTRAINT customer_note_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT customer_note_number_uq UNIQUE (tenant_id, number),
  CONSTRAINT customer_note_round_uq UNIQUE (tenant_id, current_round_id),
  -- BR-NUM-002: the number's year is the note date's.
  CONSTRAINT customer_note_number_year_ck CHECK (
    CASE WHEN number ~ '^NRC-[0-9]{4}-' THEN substr(number, 5, 4)::integer = extract(year FROM note_date)::integer ELSE false END),
  CONSTRAINT customer_note_shape_ck CHECK (
    (kind = 'CARGO' AND due_date = note_date AND application_count = 0)
    OR (kind = 'ABONO' AND due_date IS NULL AND application_count BETWEEN 1 AND 50 AND receipt_return_id IS NULL)),
  CONSTRAINT customer_note_fee_ck CHECK ((receipt_return_id IS NULL) = (bank_movement_id IS NULL)),
  CONSTRAINT customer_note_decision_ck CHECK (
    (status = 'PENDIENTE' AND entry_id IS NULL AND receivable_account_id IS NULL AND rejection_reason IS NULL
     AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'CONTABILIZADA' AND entry_id IS NOT NULL AND (receivable_account_id IS NOT NULL) = (kind = 'CARGO')
        AND rejection_reason IS NULL AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'RECHAZADA' AND rejection_reason IS NOT NULL AND entry_id IS NULL AND receivable_account_id IS NULL
        AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'RETIRADA' AND entry_id IS NULL AND receivable_account_id IS NULL AND rejection_reason IS NULL
        AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADA' AND entry_id IS NOT NULL AND (receivable_account_id IS NOT NULL) = (kind = 'CARGO')
        AND rejection_reason IS NULL AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)),
  CONSTRAINT customer_note_customer_fk FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id),
  CONSTRAINT customer_note_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT customer_note_counter_account_fk FOREIGN KEY (tenant_id, counter_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT customer_note_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT customer_note_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT customer_note_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id),
  CONSTRAINT customer_note_receipt_return_fk FOREIGN KEY (tenant_id, receipt_return_id) REFERENCES receipt_return (tenant_id, id),
  CONSTRAINT customer_note_bank_movement_fk FOREIGN KEY (tenant_id, bank_movement_id) REFERENCES bank_movement (tenant_id, id),
  CONSTRAINT customer_note_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT customer_note_receivable_account_fk FOREIGN KEY (tenant_id, receivable_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT customer_note_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- UC-SAL-027: the list by date and number (descending), and its customer filter (also the customer's foreign key).
CREATE INDEX customer_note_date_idx ON customer_note (tenant_id, note_date, number, id);
CREATE INDEX customer_note_customer_idx ON customer_note (tenant_id, customer_id, note_date, number, id);
-- "Por atender" and the status filter: the pending notes are a handful.
CREATE INDEX customer_note_status_idx ON customer_note (tenant_id, status, number) WHERE status = 'PENDIENTE';
-- One entry per note (ADR-0016) and the entry's foreign key.
CREATE UNIQUE INDEX customer_note_entry_uq ON customer_note (tenant_id, entry_id) WHERE entry_id IS NOT NULL;
-- The foreign keys' indexes.
CREATE INDEX customer_note_branch_idx ON customer_note (tenant_id, branch_id);
CREATE INDEX customer_note_counter_account_idx ON customer_note (tenant_id, counter_account_id);
CREATE INDEX customer_note_receivable_account_idx ON customer_note (tenant_id, receivable_account_id) WHERE receivable_account_id IS NOT NULL;
CREATE INDEX customer_note_cost_center_idx ON customer_note (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX customer_note_business_line_idx ON customer_note (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;
CREATE INDEX customer_note_project_idx ON customer_note (tenant_id, project_id) WHERE project_id IS NOT NULL;
-- 3 -- BR-SAL-037: one live cargo per returned cheque and per bank movement (UC-SAL-029 A1); also those foreign keys' indexes.
CREATE UNIQUE INDEX customer_note_return_live_uq ON customer_note (tenant_id, receipt_return_id)
  WHERE receipt_return_id IS NOT NULL AND status IN ('PENDIENTE', 'CONTABILIZADA');
CREATE UNIQUE INDEX customer_note_movement_live_uq ON customer_note (tenant_id, bank_movement_id)
  WHERE bank_movement_id IS NOT NULL AND status IN ('PENDIENTE', 'CONTABILIZADA');
CREATE INDEX customer_note_return_idx ON customer_note (tenant_id, receipt_return_id) WHERE receipt_return_id IS NOT NULL;
CREATE INDEX customer_note_movement_idx ON customer_note (tenant_id, bank_movement_id) WHERE bank_movement_id IS NOT NULL;

-- The guard of the note's life (BR-SAL-036, BR-APR-007), for the owner too.
CREATE FUNCTION customer_note_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r         record;
  own       text[] := ARRAY['status', 'receivable_account_id', 'entry_id', 'rejection_reason', 'void_reason', 'voided_at', 'voided_by',
                            'updated_at', 'updated_by', 'version'];
  approver  uuid;
BEGIN
  SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'CUSTOMER_NOTE' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'customer_note %: the round is not this note''s', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    -- BR-SAL-036: a new note is pending with its first round, just submitted by its requester.
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR r.status <> 'OPEN' OR r.number <> 1
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT')
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                         AND actor_id = NEW.created_by) THEN
      RAISE EXCEPTION 'customer_note %: a new note is PENDIENTE at version 1 with its first round, just submitted by its requester (BR-SAL-036)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'customer_note %: only the status and the decision''s columns change (BR-SAL-036)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'customer_note %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'PENDIENTE' AND NEW.status = 'CONTABILIZADA' THEN
    -- The approval posts it: its round approved by the updater, who is not the requester.
    IF r.status <> 'APPROVED' OR NEW.updated_by IS NOT DISTINCT FROM NEW.created_by OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'APPROVE'
            AND actor_id IS NOT DISTINCT FROM NEW.updated_by) THEN
      RAISE EXCEPTION 'customer_note %: CONTABILIZADA only with its round approved by the updater, who did not request it (BR-SAL-036)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'RECHAZADA' THEN
    IF r.status <> 'REJECTED' OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'REJECT'
            AND actor_id IS NOT DISTINCT FROM NEW.updated_by AND reason = NEW.rejection_reason) THEN
      RAISE EXCEPTION 'customer_note %: RECHAZADA only with its round rejected by the updater, with the same reason (BR-SAL-036)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'RETIRADA' THEN
    -- Amendment 5 of ADR-0017 as extended: the requester withdraws their own pending note.
    IF r.status <> 'WITHDRAWN' OR NEW.updated_by IS DISTINCT FROM NEW.created_by OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'WITHDRAW'
            AND actor_id IS NOT DISTINCT FROM NEW.created_by) THEN
      RAISE EXCEPTION 'customer_note %: RETIRADA only with its round withdrawn by its requester (BR-SAL-036)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
    -- BR-APR-007: neither the requester nor the approver voids it.
    SELECT actor_id INTO approver FROM public.approval_step
     WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'APPROVE';
    IF NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_by = NEW.created_by OR NEW.voided_by IS NOT DISTINCT FROM approver THEN
      RAISE EXCEPTION 'customer_note %: voided by a person who neither requested nor approved it (BR-SAL-036, BR-APR-007)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'customer_note %: % to % is not a change of BR-SAL-036', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER customer_note_guard_tg BEFORE INSERT OR UPDATE ON customer_note
  FOR EACH ROW EXECUTE FUNCTION customer_note_guard();
CREATE TRIGGER customer_note_no_delete_tg BEFORE DELETE ON customer_note FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER customer_note_no_truncate_tg BEFORE TRUNCATE ON customer_note FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- At the insert only (so an account or a movement changed later never blocks a decision): BR-SAL-036's counter account, BR-SAL-037's fee.
CREATE FUNCTION customer_note_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  m  record;
  t  record;
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.account a
                  WHERE a.tenant_id = NEW.tenant_id AND a.id = NEW.counter_account_id AND a.role = 'POSTING' AND a.status = 'ACTIVE')
     OR EXISTS (SELECT 1 FROM public.system_account s WHERE s.tenant_id = NEW.tenant_id AND s.account_id = NEW.counter_account_id)
     OR EXISTS (SELECT 1 FROM public.bank_account b WHERE b.tenant_id = NEW.tenant_id AND b.ledger_account_id = NEW.counter_account_id) THEN
    RAISE EXCEPTION 'customer_note %: the counter account is an active posting account no system role names and no bank account uses (BR-SAL-036)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.bank_movement_id IS NOT NULL THEN
    SELECT k.kind, k.status, k.amount, k.counterpart_account_id, k.bank_account_id INTO m FROM public.bank_movement k
     WHERE k.tenant_id = NEW.tenant_id AND k.id = NEW.bank_movement_id FOR SHARE OF k;
    SELECT x.status, x.amount, r.customer_id, r.bank_account_id INTO t FROM public.receipt_return x
      JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
     WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.receipt_return_id FOR SHARE OF x;
    IF NEW.kind <> 'CARGO' OR m.kind IS DISTINCT FROM 'NOTA_DEBITO_BANCARIA' OR m.status IS DISTINCT FROM 'REGISTRADO'
       OR m.amount IS DISTINCT FROM NEW.amount OR m.counterpart_account_id IS DISTINCT FROM NEW.counter_account_id
       OR t.status IS DISTINCT FROM 'REGISTRADA' OR t.customer_id IS DISTINCT FROM NEW.customer_id
       OR t.bank_account_id IS DISTINCT FROM m.bank_account_id THEN
      RAISE EXCEPTION 'customer_note %: a fee cargo is for exactly the live debit movement of the returned cheque''s bank account, crediting its counter account (BR-SAL-037)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER customer_note_insert_check_tg BEFORE INSERT ON customer_note
  FOR EACH ROW EXECUTE FUNCTION customer_note_insert_check();

-- BR-SAL-037 (the fee is held, the void is refused): neither the bank movement nor the receipt return a live fee note (PENDIENTE or
-- CONTABILIZADA) names is voided. The insert check above locks both rows FOR SHARE, so a void (which updates them) and a new note
-- serialise; the void's trigger then reads the note committed first. Not the note's withdrawal first: the void is refused and the person
-- withdraws or voids the note, then the movement or the return.
CREATE FUNCTION fee_document_hold() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n  record;
BEGIN
  IF TG_TABLE_NAME = 'bank_movement' THEN
    SELECT c.number, c.status INTO n FROM public.customer_note c
     WHERE c.tenant_id = NEW.tenant_id AND c.bank_movement_id = NEW.id AND c.status IN ('PENDIENTE', 'CONTABILIZADA');
  ELSE
    SELECT c.number, c.status INTO n FROM public.customer_note c
     WHERE c.tenant_id = NEW.tenant_id AND c.receipt_return_id = NEW.id AND c.status IN ('PENDIENTE', 'CONTABILIZADA');
  END IF;
  IF FOUND THEN
    RAISE EXCEPTION '%: a live customer note (the returned cheque''s fee) names it, so it is not voided (BR-SAL-037); note % is %',
      TG_TABLE_NAME, n.number, n.status USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER bank_movement_fee_hold_tg BEFORE UPDATE OF status ON bank_movement
  FOR EACH ROW WHEN (OLD.status = 'REGISTRADO' AND NEW.status <> 'REGISTRADO') EXECUTE FUNCTION fee_document_hold();
CREATE TRIGGER receipt_return_fee_hold_tg BEFORE UPDATE OF status ON receipt_return
  FOR EACH ROW WHEN (OLD.status = 'REGISTRADA' AND NEW.status <> 'REGISTRADA') EXECUTE FUNCTION fee_document_hold();

-- 2 ---------------------------------------------------------------------------------------------------------------------------------
CREATE TABLE customer_note_application (
  tenant_id         uuid     NOT NULL REFERENCES tenant (id),
  note_id           uuid     NOT NULL,
  line_no           smallint NOT NULL CONSTRAINT customer_note_application_line_no_ck CHECK (line_no BETWEEN 1 AND 50),
  document_type     text     NOT NULL CONSTRAINT customer_note_application_type_ck CHECK (document_type IN ('SALE', 'CUSTOMER_NOTE')),
  sale_id           uuid,
  customer_note_id  uuid,
  amount            bigint   NOT NULL CONSTRAINT customer_note_application_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  PRIMARY KEY (tenant_id, note_id, line_no),
  -- Exactly one target, the one the type names.
  CONSTRAINT customer_note_application_target_ck CHECK (
    (document_type = 'SALE' AND sale_id IS NOT NULL AND customer_note_id IS NULL)
    OR (document_type = 'CUSTOMER_NOTE' AND customer_note_id IS NOT NULL AND sale_id IS NULL)),
  -- A target once per note.
  CONSTRAINT customer_note_application_sale_uq UNIQUE (tenant_id, note_id, sale_id),
  CONSTRAINT customer_note_application_target_uq UNIQUE (tenant_id, note_id, customer_note_id),
  CONSTRAINT customer_note_application_note_fk FOREIGN KEY (tenant_id, note_id) REFERENCES customer_note (tenant_id, id),
  CONSTRAINT customer_note_application_sale_fk FOREIGN KEY (tenant_id, sale_id) REFERENCES sale (tenant_id, id),
  CONSTRAINT customer_note_application_target_fk FOREIGN KEY (tenant_id, customer_note_id) REFERENCES customer_note (tenant_id, id)
);
-- A sale's and a cargo's balance (UC-SAL-001, UC-SAL-006, UC-SAL-025, the holds), and the foreign keys' indexes.
CREATE INDEX customer_note_application_sale_idx ON customer_note_application (tenant_id, sale_id) INCLUDE (note_id, amount)
  WHERE sale_id IS NOT NULL;
CREATE INDEX customer_note_application_target_idx ON customer_note_application (tenant_id, customer_note_id) INCLUDE (note_id, amount)
  WHERE customer_note_id IS NOT NULL;

CREATE FUNCTION customer_note_application_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'customer_note_application: an application is written once with its note, never changed or removed'
    USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER customer_note_application_guard_tg BEFORE UPDATE OR DELETE ON customer_note_application
  FOR EACH ROW EXECUTE FUNCTION customer_note_application_guard();
CREATE TRIGGER customer_note_application_no_truncate_tg BEFORE TRUNCATE ON customer_note_application
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 4 ---------------------------------------------------------------------------------------------------------------------------------
ALTER TABLE customer_note ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer_note FORCE ROW LEVEL SECURITY;
CREATE POLICY customer_note_isolation ON customer_note
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE customer_note_application ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer_note_application FORCE ROW LEVEL SECURITY;
CREATE POLICY customer_note_application_isolation ON customer_note_application
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON customer_note TO bba_app;
GRANT INSERT (id, tenant_id, number, customer_id, kind, note_date, branch_id, amount, counter_account_id, cost_center_id,
  business_line_id, project_id, reason, receipt_return_id, bank_movement_id, due_date, application_count, current_round_id,
  created_at, created_by, updated_at, updated_by) ON customer_note TO bba_app;
GRANT UPDATE (status, receivable_account_id, entry_id, rejection_reason, void_reason, voided_at, voided_by, updated_at, updated_by,
  version) ON customer_note TO bba_app;
GRANT SELECT ON customer_note_application TO bba_app;
GRANT INSERT (tenant_id, note_id, line_no, document_type, sale_id, customer_note_id, amount) ON customer_note_application TO bba_app;
