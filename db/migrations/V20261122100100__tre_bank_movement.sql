-- The bank's own movements on the company's bank accounts. Owning module: treasury. Implements: UC-TRE-005..008; BR-TRE-004
-- (four kinds, an amount, the bank's reference), BR-TRE-006 (posted at once, voided only from itself, the state agrees with the
-- entry's), BR-TRE-002 as revised 2026-11-22 (a bank account with movements keeps its ledger account, active or not).
--
-- 1. bank_account.has_movements: set by the application in the transaction that records the account's first movement (with
--    the row locked), never unset; while it is true the ledger account never changes and stays the account's own: the unique
--    index on the ledger account covers the accounts that are active or have movements.
-- 2. bank_movement: one row per movement, its entry posted in the same transaction through ledger.api.Postings. Standard
--    columns; the version goes up by one. Only a void changes a movement, and only from REGISTRADO to ANULADO.
-- 3. At commit, a movement agrees with its entry: a REGISTRADO movement's entry is POSTED, an ANULADO one's VOIDED, and the entry
--    names the movement as its document (BANK_MOVEMENT, MAIN), with its date and amount; the movement's bank accounts are marked.
--    The journal's side too: a constraint trigger on journal_entry, owned by this module's migration, runs the same check when
--    an entry of a bank movement changes state, so a void of the entry alone (by hand, or a bug in a caller of the ledger) is
--    refused at commit (db-reviewer 2026-11-22, W3). It is the one trigger of a lower module's table that names a table of an
--    upper one; it fires only for entries whose document is a BANK_MOVEMENT (a WHEN clause), so other entries pay nothing.
--
-- The amount's cap is the journal line's (UC-JRN-001: 1 000 000 000 000 cents).

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE bank_account ADD COLUMN has_movements boolean NOT NULL DEFAULT false;

DROP INDEX bank_account_ledger_account_uq;
CREATE UNIQUE INDEX bank_account_ledger_account_uq ON bank_account (tenant_id, ledger_account_id) WHERE active OR has_movements;

-- The definition of V20261121120200 with the two rules of has_movements.
CREATE OR REPLACE FUNCTION bank_account_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a record;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.currency <> OLD.currency THEN
      RAISE EXCEPTION 'bank_account %: id, tenant and currency never change', OLD.name USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'bank_account %: version goes up by one', OLD.name USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.has_movements AND NOT NEW.has_movements THEN
      RAISE EXCEPTION 'bank_account %: has_movements is never unset (BR-TRE-002)', OLD.name USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.ledger_account_id = OLD.ledger_account_id THEN
      RETURN NEW;
    END IF;
    IF OLD.has_movements THEN
      RAISE EXCEPTION 'bank_account %: a bank account with movements keeps its ledger account (BR-TRE-002)', OLD.name
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.has_movements THEN
    RAISE EXCEPTION 'bank_account %: a new bank account has no movements', NEW.name USING ERRCODE = 'check_violation';
  END IF;
  SELECT role, family INTO a FROM public.account WHERE tenant_id = NEW.tenant_id AND id = NEW.ledger_account_id;
  IF a.role IS DISTINCT FROM 'POSTING' OR a.family IS DISTINCT FROM 'ASSET' THEN
    RAISE EXCEPTION 'bank_account %: the ledger account is a posting asset account (BR-TRE-002)', NEW.name
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

GRANT UPDATE (has_movements) ON bank_account TO bba_app;

-- 2 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE bank_movement (
  id                           uuid        PRIMARY KEY,
  tenant_id                    uuid        NOT NULL REFERENCES tenant (id),
  kind                         text        NOT NULL CONSTRAINT bank_movement_kind_ck
                                             CHECK (kind IN ('DEPOSITO', 'NOTA_CREDITO_BANCARIA', 'NOTA_DEBITO_BANCARIA', 'TRANSFERENCIA')),
  bank_account_id              uuid        NOT NULL,
  destination_bank_account_id  uuid,
  counterpart_account_id       uuid,
  movement_date                date        NOT NULL,
  amount                       bigint      NOT NULL CONSTRAINT bank_movement_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  bank_reference               text        NOT NULL CONSTRAINT bank_movement_reference_ck
                                             CHECK (btrim(bank_reference) = bank_reference AND char_length(bank_reference) BETWEEN 1 AND 30
                                                    AND bank_reference !~ '[\x01-\x1f\x7f-\x9f]'),
  concept                      text        NOT NULL CONSTRAINT bank_movement_concept_ck
                                             CHECK (btrim(concept) = concept AND char_length(concept) BETWEEN 1 AND 200
                                                    AND concept !~ '[\x01-\x1f\x7f-\x9f]'),
  branch_id                    uuid,
  cost_center_id               uuid,
  business_line_id             uuid,
  project_id                   uuid,
  status                       text        NOT NULL DEFAULT 'REGISTRADO' CONSTRAINT bank_movement_status_ck
                                             CHECK (status IN ('REGISTRADO', 'ANULADO')),
  entry_id                     uuid        NOT NULL,
  void_reason                  text        CONSTRAINT bank_movement_void_reason_ck
                                             CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 200),
  voided_at                    timestamptz,
  voided_by                    uuid,
  created_at                   timestamptz NOT NULL DEFAULT now(),
  created_by                   uuid,
  updated_at                   timestamptz NOT NULL DEFAULT now(),
  updated_by                   uuid,
  version                      bigint      NOT NULL DEFAULT 1,
  CONSTRAINT bank_movement_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT bank_movement_entry_uq UNIQUE (tenant_id, entry_id),
  -- A transfer names the receiving bank account, another than the sending one; the other kinds name the account on the other side.
  CONSTRAINT bank_movement_kind_refs_ck CHECK (
    (kind = 'TRANSFERENCIA' AND destination_bank_account_id IS NOT NULL AND destination_bank_account_id <> bank_account_id
      AND counterpart_account_id IS NULL)
    OR (kind <> 'TRANSFERENCIA' AND destination_bank_account_id IS NULL AND counterpart_account_id IS NOT NULL)),
  CONSTRAINT bank_movement_void_ck CHECK (
    (status = 'REGISTRADO' AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADO' AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)),
  CONSTRAINT bank_movement_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT bank_movement_destination_fk FOREIGN KEY (tenant_id, destination_bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT bank_movement_counterpart_fk FOREIGN KEY (tenant_id, counterpart_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT bank_movement_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id),
  CONSTRAINT bank_movement_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT bank_movement_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT bank_movement_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT bank_movement_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id)
);

-- UC-TRE-005: the default sort and the date range; the account filter, a transfer found under either of its accounts (an OR of
-- the two, one bitmap each); both also serve the foreign keys to bank_account.
CREATE INDEX bank_movement_date_idx ON bank_movement (tenant_id, movement_date, id);
CREATE INDEX bank_movement_account_idx ON bank_movement (tenant_id, bank_account_id, movement_date, id);
CREATE INDEX bank_movement_destination_idx ON bank_movement (tenant_id, destination_bank_account_id, movement_date, id)
  WHERE destination_bank_account_id IS NOT NULL;
-- The amount sort of UC-TRE-005 (db-reviewer 2026-11-22, W2); a backward scan serves the descending order.
CREATE INDEX bank_movement_amount_idx ON bank_movement (tenant_id, amount, id);
-- The other foreign keys (a change of an account's or a value's state, a delete of a dimension value: UC-DIM-004).
CREATE INDEX bank_movement_counterpart_idx ON bank_movement (tenant_id, counterpart_account_id) WHERE counterpart_account_id IS NOT NULL;
CREATE INDEX bank_movement_branch_idx ON bank_movement (tenant_id, branch_id) WHERE branch_id IS NOT NULL;
CREATE INDEX bank_movement_cost_center_idx ON bank_movement (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX bank_movement_business_line_idx ON bank_movement (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;
CREATE INDEX bank_movement_project_idx ON bank_movement (tenant_id, project_id) WHERE project_id IS NOT NULL;

-- A movement is inserted REGISTRADO at version 1; afterwards only a void changes it: REGISTRADO to ANULADO with its reason, who
-- and when, the update trace and the version one higher. For the owner too.
CREATE FUNCTION bank_movement_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'REGISTRADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'bank_movement: a movement is inserted REGISTRADO at version 1' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status <> 'REGISTRADO' OR NEW.status <> 'ANULADO' THEN
    RAISE EXCEPTION 'bank_movement: the only change is REGISTRADO to ANULADO (BR-TRE-006)' USING ERRCODE = 'check_violation';
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.kind, NEW.bank_account_id, NEW.destination_bank_account_id, NEW.counterpart_account_id,
      NEW.movement_date, NEW.amount, NEW.bank_reference, NEW.concept, NEW.branch_id, NEW.cost_center_id, NEW.business_line_id,
      NEW.project_id, NEW.entry_id, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.kind, OLD.bank_account_id, OLD.destination_bank_account_id, OLD.counterpart_account_id,
      OLD.movement_date, OLD.amount, OLD.bank_reference, OLD.concept, OLD.branch_id, OLD.cost_center_id, OLD.business_line_id,
      OLD.project_id, OLD.entry_id, OLD.created_at, OLD.created_by) THEN
    RAISE EXCEPTION 'bank_movement: a void changes only the state, its reason, who and when' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'bank_movement: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER bank_movement_guard_tg BEFORE INSERT OR UPDATE ON bank_movement FOR EACH ROW EXECUTE FUNCTION bank_movement_guard();
CREATE TRIGGER bank_movement_no_delete_tg BEFORE DELETE ON bank_movement FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER bank_movement_no_truncate_tg BEFORE TRUNCATE ON bank_movement FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 3 ---------------------------------------------------------------------------------------------------------------
-- The agreement of one movement with its entry, as both stand at commit: the entry is the movement's own (document, date, total,
-- type), posted while the movement is REGISTRADO and voided once it is ANULADO; its line 1 is the bank account's ledger account on
-- the movement's side (debit for money in, credit for money out); the movement's bank accounts are marked as having movements.
CREATE FUNCTION bank_movement_agrees(p_tenant uuid, p_movement uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  m record;
BEGIN
  SELECT * INTO m FROM public.bank_movement WHERE tenant_id = p_tenant AND id = p_movement;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'bank_movement %: an entry of a bank movement needs its movement (BR-TRE-006)', p_movement
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = m.tenant_id AND e.id = m.entry_id AND e.origin = 'TREASURY'
          AND e.document_type = 'BANK_MOVEMENT' AND e.document_id = m.id AND e.document_purpose = 'MAIN'
          AND e.entry_date = m.movement_date AND e.total = m.amount
          AND e.type = CASE m.kind WHEN 'NOTA_DEBITO_BANCARIA' THEN 'EG' WHEN 'TRANSFERENCIA' THEN 'TB' ELSE 'IN' END
          AND e.status = CASE m.status WHEN 'REGISTRADO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'bank_movement %: its entry must be its own, posted while it is registered and voided once it is annulled (BR-TRE-006)',
      m.id USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry_line l JOIN public.bank_account b ON b.tenant_id = m.tenant_id AND b.id = m.bank_account_id
        WHERE l.tenant_id = m.tenant_id AND l.entry_id = m.entry_id AND l.line_no = 1 AND l.account_id = b.ledger_account_id
          AND CASE WHEN m.kind IN ('DEPOSITO', 'NOTA_CREDITO_BANCARIA') THEN l.debit ELSE l.credit END = m.amount) THEN
    RAISE EXCEPTION 'bank_movement %: line 1 of its entry is its bank account on the movement''s side (BR-TRE-006)', m.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       SELECT 1 FROM public.bank_account b
        WHERE b.tenant_id = m.tenant_id AND b.id IN (m.bank_account_id, m.destination_bank_account_id) AND NOT b.has_movements) THEN
    RAISE EXCEPTION 'bank_movement %: its bank accounts are marked as having movements (BR-TRE-002)', m.id
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- Each event is checked at commit against the rows as they stand then (a movement recorded and voided in one transaction is
-- checked once per event, each time against the final rows).
CREATE FUNCTION bank_movement_entry_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.bank_movement_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER bank_movement_entry_tg
  AFTER INSERT OR UPDATE ON bank_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION bank_movement_entry_check();

-- The journal's side: an entry of a bank movement that changes state (a void) agrees with its movement at commit.
CREATE FUNCTION journal_entry_bank_movement_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.bank_movement_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_bank_movement_tg
  AFTER UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'BANK_MOVEMENT') EXECUTE FUNCTION journal_entry_bank_movement_check();

-- Called by the two trigger functions, which run as the application role.
GRANT EXECUTE ON FUNCTION bank_movement_agrees(uuid, uuid) TO bba_app;

ALTER TABLE bank_movement ENABLE ROW LEVEL SECURITY;
ALTER TABLE bank_movement FORCE ROW LEVEL SECURITY;
CREATE POLICY bank_movement_isolation ON bank_movement
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON bank_movement TO bba_app;
GRANT INSERT (id, tenant_id, kind, bank_account_id, destination_bank_account_id, counterpart_account_id, movement_date, amount,
  bank_reference, concept, branch_id, cost_center_id, business_line_id, project_id, entry_id, created_at, created_by, updated_at,
  updated_by) ON bank_movement TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON bank_movement TO bba_app;

-- Plans (db-reviewer 2026-11-22, EXPLAIN (ANALYZE, BUFFERS) in a rolled-back transaction): 5 tenants with 3 000 movements each
-- (10 % voided; the busiest bank account about 820 a year) and 21 000 manual entries each, analysed, warm cache.
--   UC-TRE-005 default (-date, id DESC, LIMIT 51): Index Scan Backward on bank_movement_date_idx, no sort; 0.03 ms, 56 buffers.
--   Deep page (offset 2 900): bitmap on the tenant and a sort of 3 000 rows; 0.95 ms, 439 buffers.
--   bankAccountId (an OR over both columns): BitmapOr of bank_movement_account_idx and bank_movement_destination_idx, 822 rows
--     fetched and a top-N sort; 0.65 ms, 427 buffers. With a month range, kind and status: both indexes use the date bounds;
--     0.09 ms, 52 buffers. The cost follows the movements of the account, not the page: if one account ever holds tens of
--     thousands, merge two ordered index scans with LIMIT instead.
--   status=ANULADO alone: ordered backward scan of bank_movement_date_idx with a filter; 0.13 ms.
--   amount sort: measured at 0.6 ms with a top-N sort before bank_movement_amount_idx was added for it.
--   A movement by id (the void's lock): primary key, 0.02 ms.

