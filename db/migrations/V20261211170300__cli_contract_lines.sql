-- A service contract's billing data, its lines (posts and rentals) and their dated rates (slice 20b). Owning module: partners
-- (package partners.cli). Implements: UC-CLI-015 as revised, UC-CLI-023 (replace a contract's lines), UC-CLI-024 (a line's rate
-- from a date), UC-CLI-025 (the list); BR-CLI-016 as revised, BR-BIL-005, BR-BIL-006.
--
-- `customer_contract` (T-AR stage 4, `V20261209001800__cli_customer_contract`) gains:
--   - `frequency` (`QUINCENAL`, `MENSUAL`, or null when the contract is not batch-billed) and `branch_id` (its sales' branch),
--     required together (`customer_contract_billing_ck`: a batch-billed contract's sales need their branch, UC-CLI-015 E2);
--   - `project_id`, required once the contract has a `PUESTO` line (BR-BIL-005, UC-CLI-015 E6, UC-CLI-023 E5), proved at commit by
--     `customer_contract_project_check` from both tables, so a line and its contract's project may be written in either order;
--   - `last_line_number`, the highest line number the contract ever gave: a line's number is the next one and is never reused
--     after a delete (UC-CLI-023: payroll's attendance file names a post by the customer's code, the contract's reference and this
--     number). The line's own guard raises it; it never goes down.
-- `customer_contract_guard()` is restated from its live text (`V20261209001800`) with two changes: an update that changes only
-- `last_line_number` (a line's insert) does not raise the version, and that column never goes down. Every other clause is kept:
-- the customer and tenant frozen, the version one up on every other update, and a write only while the customer is INSTITUCIONAL.
-- A contract or line that something names (payroll's post assignments and attendance rows, sales' pre-invoices and sales) is ended
-- by the application, never deleted (BR-CLI-016 as revised, UC-CLI-015 A2, UC-CLI-023 A1): asked through
-- `partners.api.ContractReferences`, and kept by the database through those tables' own foreign keys to `customer_contract_line`
-- (NO ACTION), which refuse the delete of a named line, a contract's delete cascading to its lines included.
--
-- `customer_contract_line` (new): one post (`PUESTO`: an item, a schedule, the shift's and the month's contracted hours) or rental
-- (`RENTA`: an item and a quantity per billing period) of a contract (`customer_contract_line_kind_ck`). Full standard columns.
-- Its guard, for every role: an insert at version 1 with the contract's next number, of a `SERVICIO` item (the item's active flag
-- is the application's check, as a supplier invoice's line), only while the customer is INSTITUCIONAL (the contract's guard, run
-- by the counter's update); id, tenant, contract, number, kind, item and creation never change; every update raises the version
-- by one; an update or delete only while the customer is INSTITUCIONAL. A contract's delete cascades to its lines and their rates.
--
-- `customer_contract_rate` (new, append-only, BR-BIL-006): a line's rate from a date, IVA included (a-03 a), per hour of a post or
-- per unit of a rental; one per line and date. Inserted only while the customer is INSTITUCIONAL; never updated (no grant, and the
-- guard refuses it for every role); deleted only with its line (the foreign key's cascade, run as the table's owner: the
-- application role has no delete grant). Who set it and when are its `created_*`.
--
-- Lock order: the application locks the customer `FOR UPDATE` (UC-CLI-004's lock) before it writes a contract, a line or a rate,
-- so the segment the guards read cannot change under them; the line's insert then updates its contract row (the counter).
--
-- Indexes, each for a named query of UseCase-CLI.md:
--   - `customer_contract_tenant_id_uq (tenant_id, id)`: the target of the lines' composite foreign key;
--   - `customer_contract_branch_idx`, `customer_contract_project_idx` (partial): the new foreign keys (db/CLAUDE.md, "Indexes");
--   - `customer_contract_line_number_uq (tenant_id, contract_id, number)`: the number unique per contract, a contract's lines in
--     number order (UC-CLI-002, UC-CLI-023, UC-CLI-025's lines of a page of contracts) and the contract's foreign key; 20c's
--     attendance rows read a post by its contract and number;
--   - `customer_contract_line_tenant_id_uq (tenant_id, id)`: the target of the rates' and of payroll's and sales' foreign keys;
--   - `customer_contract_line_product_idx (tenant_id, product_id)`: the item's foreign key;
--   - `customer_contract_rate_line_from_uq (tenant_id, contract_line_id, valid_from)`: one rate per line and date (UC-CLI-024 E2),
--     the rate in force on a date (the latest start on or before it), the rates newest first and the line's foreign key.
-- A company has tens to hundreds of contracts (200 in the volume plan), a few lines each and a few rates a year per line.

ALTER TABLE customer_contract
  ADD COLUMN frequency        text   CONSTRAINT customer_contract_frequency_ck CHECK (frequency IN ('QUINCENAL', 'MENSUAL')),
  ADD COLUMN branch_id        uuid,
  ADD COLUMN project_id       uuid,
  ADD COLUMN last_line_number integer NOT NULL DEFAULT 0 CONSTRAINT customer_contract_last_line_ck CHECK (last_line_number >= 0),
  ADD CONSTRAINT customer_contract_billing_ck CHECK (frequency IS NULL OR branch_id IS NOT NULL),
  ADD CONSTRAINT customer_contract_tenant_id_uq UNIQUE (tenant_id, id),
  ADD CONSTRAINT customer_contract_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  ADD CONSTRAINT customer_contract_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id);

CREATE INDEX customer_contract_branch_idx ON customer_contract (tenant_id, branch_id) WHERE branch_id IS NOT NULL;
CREATE INDEX customer_contract_project_idx ON customer_contract (tenant_id, project_id) WHERE project_id IS NOT NULL;

-- Restated from V20261209001800 (its live text): the counter's own update does not raise the version, and never goes down.
CREATE OR REPLACE FUNCTION customer_contract_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  row_tenant   uuid := CASE WHEN TG_OP = 'DELETE' THEN OLD.tenant_id ELSE NEW.tenant_id END;
  row_customer uuid := CASE WHEN TG_OP = 'DELETE' THEN OLD.customer_id ELSE NEW.customer_id END;
  seg          text;
BEGIN
  IF TG_OP = 'UPDATE' AND (NEW.customer_id IS DISTINCT FROM OLD.customer_id OR NEW.tenant_id IS DISTINCT FROM OLD.tenant_id) THEN
    RAISE EXCEPTION 'customer_contract %: a contract stays with its customer (BR-CLI-016)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'UPDATE' AND NEW.last_line_number < OLD.last_line_number THEN
    RAISE EXCEPTION 'customer_contract %: a line number is never given again (BR-BIL-005)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  -- A line's insert moves the counter up alone (customer_contract_line_guard, so from inside a trigger: a direct update of the
  -- counter alone is refused); every other change raises the version by one.
  IF TG_OP = 'UPDATE' AND NEW.version IS DISTINCT FROM OLD.version + 1
     AND NOT (NEW.version = OLD.version AND NEW.last_line_number > OLD.last_line_number AND pg_trigger_depth() > 1
              AND (to_jsonb(NEW) - 'last_line_number') = (to_jsonb(OLD) - 'last_line_number')) THEN
    RAISE EXCEPTION 'customer_contract %: every change raises the version by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  SELECT c.segment INTO seg FROM public.customer c WHERE c.tenant_id = row_tenant AND c.id = row_customer;
  IF seg IS DISTINCT FROM 'INSTITUCIONAL' THEN
    RAISE EXCEPTION 'customer_contract: only an INSTITUCIONAL customer''s contracts are written (BR-CLI-016)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END
$$;

CREATE TABLE customer_contract_line (
  id             uuid        PRIMARY KEY,
  tenant_id      uuid        NOT NULL REFERENCES tenant (id),
  contract_id    uuid        NOT NULL,
  number         integer     NOT NULL CONSTRAINT customer_contract_line_number_ck CHECK (number >= 1),
  kind           text        NOT NULL CONSTRAINT customer_contract_line_kind_value_ck CHECK (kind IN ('PUESTO', 'RENTA')),
  product_id     uuid        NOT NULL,
  description    text        CONSTRAINT customer_contract_line_description_ck
                               CHECK (btrim(description) = description AND char_length(description) BETWEEN 1 AND 200
                                      AND description !~ '[\x01-\x1f\x7f-\x9f]'),
  schedule       text        CONSTRAINT customer_contract_line_schedule_ck
                               CHECK (btrim(schedule) = schedule AND char_length(schedule) BETWEEN 1 AND 60
                                      AND schedule !~ '[\x01-\x1f\x7f-\x9f]'),
  -- Thousandths of an hour: a shift of up to 24 hours, a month of up to 744.
  shift_hours    bigint      CONSTRAINT customer_contract_line_shift_ck CHECK (shift_hours BETWEEN 1 AND 24000),
  monthly_hours  bigint      CONSTRAINT customer_contract_line_monthly_ck CHECK (monthly_hours BETWEEN 1 AND 744000),
  -- Thousandths of a unit per billing period.
  quantity       bigint      CONSTRAINT customer_contract_line_quantity_ck CHECK (quantity BETWEEN 1 AND 1000000000),
  valid_from     date,
  valid_to       date,
  created_at     timestamptz NOT NULL DEFAULT now(),
  created_by     uuid,
  updated_at     timestamptz NOT NULL DEFAULT now(),
  updated_by     uuid,
  version        bigint      NOT NULL DEFAULT 1,
  -- BR-BIL-005: a post has its schedule and hours and no quantity; a rental its quantity and no hours.
  CONSTRAINT customer_contract_line_kind_ck CHECK (
    (kind = 'PUESTO' AND schedule IS NOT NULL AND shift_hours IS NOT NULL AND monthly_hours IS NOT NULL AND quantity IS NULL)
    OR (kind = 'RENTA' AND quantity IS NOT NULL AND schedule IS NULL AND shift_hours IS NULL AND monthly_hours IS NULL)),
  CONSTRAINT customer_contract_line_dates_ck CHECK (valid_to IS NULL OR valid_from IS NULL OR valid_to >= valid_from),
  CONSTRAINT customer_contract_line_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT customer_contract_line_number_uq UNIQUE (tenant_id, contract_id, number),
  CONSTRAINT customer_contract_line_contract_fk FOREIGN KEY (tenant_id, contract_id)
    REFERENCES customer_contract (tenant_id, id) ON DELETE CASCADE,
  CONSTRAINT customer_contract_line_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);

CREATE INDEX customer_contract_line_product_idx ON customer_contract_line (tenant_id, product_id);

CREATE TABLE customer_contract_rate (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  contract_line_id  uuid        NOT NULL,
  valid_from        date        NOT NULL,
  -- Cents, IVA included (a-03 a): per hour of a post, per unit of a rental; up to Q1,000,000.00.
  rate              bigint      NOT NULL CONSTRAINT customer_contract_rate_rate_ck CHECK (rate BETWEEN 1 AND 100000000),
  -- Written once: who set it and when.
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid,
  CONSTRAINT customer_contract_rate_line_from_uq UNIQUE (tenant_id, contract_line_id, valid_from),
  CONSTRAINT customer_contract_rate_line_fk FOREIGN KEY (tenant_id, contract_line_id)
    REFERENCES customer_contract_line (tenant_id, id) ON DELETE CASCADE
);

CREATE FUNCTION customer_contract_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  row_tenant   uuid := CASE WHEN TG_OP = 'DELETE' THEN OLD.tenant_id ELSE NEW.tenant_id END;
  row_contract uuid := CASE WHEN TG_OP = 'DELETE' THEN OLD.contract_id ELSE NEW.contract_id END;
  seg          text;
  item_kind    text;
  moved        integer;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'customer_contract_line: a new line is at version 1' USING ERRCODE = 'check_violation';
    END IF;
    SELECT p.kind INTO item_kind FROM public.product p WHERE p.tenant_id = NEW.tenant_id AND p.id = NEW.product_id;
    IF item_kind IS DISTINCT FROM 'SERVICIO' THEN
      RAISE EXCEPTION 'customer_contract_line: a line''s item is a service (BR-BIL-005)' USING ERRCODE = 'check_violation';
    END IF;
    -- The contract's next number, and the counter moved with it: the contract's guard checks the customer's segment on this update.
    UPDATE public.customer_contract c SET last_line_number = NEW.number
     WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.contract_id AND c.last_line_number = NEW.number - 1;
    GET DIAGNOSTICS moved = ROW_COUNT;
    IF moved <> 1 THEN
      RAISE EXCEPTION 'customer_contract_line: a line takes its contract''s next number, never one given before (BR-BIL-005)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF TG_OP = 'UPDATE' THEN
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.contract_id <> OLD.contract_id OR NEW.number <> OLD.number
       OR NEW.kind <> OLD.kind OR NEW.product_id <> OLD.product_id
       OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
      RAISE EXCEPTION 'customer_contract_line %: its contract, number, kind and item never change (BR-BIL-005)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'customer_contract_line %: every change raises the version by one', OLD.id USING ERRCODE = 'check_violation';
    END IF;
  END IF;

  SELECT cu.segment INTO seg
    FROM public.customer_contract c JOIN public.customer cu ON cu.tenant_id = c.tenant_id AND cu.id = c.customer_id
   WHERE c.tenant_id = row_tenant AND c.id = row_contract;
  -- A contract's delete cascades here after its own guard has passed; its row is then gone and the segment was checked there.
  IF seg IS DISTINCT FROM 'INSTITUCIONAL' AND NOT (TG_OP = 'DELETE' AND seg IS NULL) THEN
    RAISE EXCEPTION 'customer_contract_line: only an INSTITUCIONAL customer''s contracts are written (BR-CLI-016)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END
$$;

CREATE TRIGGER customer_contract_line_guard_tg
  BEFORE INSERT OR UPDATE OR DELETE ON customer_contract_line
  FOR EACH ROW EXECUTE FUNCTION customer_contract_line_guard();
CREATE TRIGGER customer_contract_line_no_truncate_tg BEFORE TRUNCATE ON customer_contract_line
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- BR-BIL-005: a contract with a post names a project, proved at commit whichever of the two was written last. One function per
-- table: a trigger function's `NEW` has its own table's fields only.
CREATE FUNCTION customer_contract_project_required(p_tenant uuid, p_contract uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF EXISTS (
    SELECT 1
      FROM public.customer_contract c
      JOIN public.customer_contract_line l ON l.tenant_id = c.tenant_id AND l.contract_id = c.id AND l.kind = 'PUESTO'
     WHERE c.tenant_id = p_tenant AND c.id = p_contract AND c.project_id IS NULL) THEN
    RAISE EXCEPTION 'customer_contract %: a contract with a post names a project (BR-BIL-005)', p_contract
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;
-- Called from the two constraint triggers below, which run as the writer: the bootstrap revokes EXECUTE from PUBLIC by default.
GRANT EXECUTE ON FUNCTION customer_contract_project_required(uuid, uuid) TO bba_app;

CREATE FUNCTION customer_contract_project_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.customer_contract_project_required(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE FUNCTION customer_contract_line_project_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.customer_contract_project_required(NEW.tenant_id, NEW.contract_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER customer_contract_project_tg
  AFTER UPDATE OF project_id ON customer_contract
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.project_id IS NULL) EXECUTE FUNCTION customer_contract_project_check();
CREATE CONSTRAINT TRIGGER customer_contract_line_project_tg
  AFTER INSERT ON customer_contract_line
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.kind = 'PUESTO') EXECUTE FUNCTION customer_contract_line_project_check();

CREATE FUNCTION customer_contract_rate_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  seg text;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'customer_contract_rate %: a rate is never changed; a new one starts on its date (BR-BIL-006)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT cu.segment INTO seg
    FROM public.customer_contract_line l
    JOIN public.customer_contract c ON c.tenant_id = l.tenant_id AND c.id = l.contract_id
    JOIN public.customer cu ON cu.tenant_id = c.tenant_id AND cu.id = c.customer_id
   WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.contract_line_id;
  IF seg IS DISTINCT FROM 'INSTITUCIONAL' THEN
    RAISE EXCEPTION 'customer_contract_rate: only an INSTITUCIONAL customer''s contracts are written (BR-CLI-016)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER customer_contract_rate_guard_tg
  BEFORE INSERT OR UPDATE ON customer_contract_rate
  FOR EACH ROW EXECUTE FUNCTION customer_contract_rate_guard();
CREATE TRIGGER customer_contract_rate_no_truncate_tg BEFORE TRUNCATE ON customer_contract_rate
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- isolation and grants -------------------------------------------------------------------------------------------
ALTER TABLE customer_contract_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer_contract_line FORCE ROW LEVEL SECURITY;
CREATE POLICY customer_contract_line_isolation ON customer_contract_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE customer_contract_rate ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer_contract_rate FORCE ROW LEVEL SECURITY;
CREATE POLICY customer_contract_rate_isolation ON customer_contract_rate
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT INSERT (frequency, branch_id, project_id) ON customer_contract TO bba_app;
GRANT UPDATE (frequency, branch_id, project_id, last_line_number) ON customer_contract TO bba_app;
GRANT SELECT, DELETE ON customer_contract_line TO bba_app;
GRANT INSERT (id, tenant_id, contract_id, number, kind, product_id, description, schedule, shift_hours, monthly_hours, quantity,
  valid_from, valid_to, created_at, created_by, updated_at, updated_by, version) ON customer_contract_line TO bba_app;
GRANT UPDATE (description, schedule, shift_hours, monthly_hours, quantity, valid_from, valid_to, updated_at, updated_by, version)
  ON customer_contract_line TO bba_app;
GRANT SELECT ON customer_contract_rate TO bba_app;
GRANT INSERT (id, tenant_id, contract_line_id, valid_from, rate, created_at, created_by) ON customer_contract_rate TO bba_app;
