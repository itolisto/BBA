-- The company's purchase orders and their lines. Owning module: purchasing. Implements: UC-PUR-001..009; BR-PUR-001 (the
-- approval level from the total, IVA included, and the round's step count from it), BR-PUR-002 (the status lifecycle, tied to
-- the approval round of ADR-0017; a draft's content frozen once submitted; a draft changed only by its creator), BR-PUR-006 (the
-- line shape, the amount rounded half up, the total the sum of the lines, 1 to 50 lines), BR-NUM-002 (`OC-YYYY-NNNNNN`).
--
-- The database keeps the invariants for every writer, the owner role included (TC-PUR-005-08, TC-PUR-007-08 break each one):
-- - purchase_order_guard: an order is inserted BORRADOR with no round; the transitions of BR-PUR-002 only; PENDIENTE_REVISION
--   names an OPEN round of this order with no step but its SUBMIT by the creator, and a step count that fits the total;
--   PENDIENTE_AUTORIZACION a validated one of two steps;
--   APROBADA a round APPROVED, RECHAZADA a round REJECTED; once not BORRADOR, the content is frozen; any change of a draft
--   (content, submission, cancellation) is by its creator (updated_by = created_by).
-- - purchase_order_line_guard: lines are inserted or deleted only while their order is BORRADOR (the order read FOR SHARE, so a
--   submission waits for the line writer or the reverse), and never updated.
-- - purchase_order_totals_check (deferred, at commit): total = the sum of the lines' amounts, line_count = their number, the
--   lines numbered 1 to line_count.
-- - purchase_order_round_step_count (on approval_round, BEFORE INSERT, PURCHASE_ORDER rounds only; ADR-0017, amendment 2): the
--   round's step count from the order's approval level (1 -> 1, 2 or 3 -> 2), refusing a different count sent by the caller and a
--   round for an order that is missing or not BORRADOR. The third trigger on a lower module's table that names an upper
--   module's table (db/CLAUDE.md, "BBA addition").
--
-- Lock order of every writer (UseCase-PUR.md, "Lock order"): the order's row FOR NO KEY UPDATE (with its If-Match version), then
-- the supplier, branch, cost centre and products FOR SHARE, then the round (approval). At creation: the references FOR SHARE, then
-- the OC counter, then the insert.
--
-- Standard columns: purchase_order. Not on purchase_order_line: lines are replaced with their order as a whole and never
-- updated; the order carries the version and who changed it (as product_price_tier with product).

-- ---- purchase_order ------------------------------------------------------------------------------------------------------------

CREATE TABLE purchase_order (
  id                uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  number            text        COLLATE "C" NOT NULL CONSTRAINT purchase_order_number_ck CHECK (number ~ '^OC-[0-9]{4}-[0-9]{6,7}$'),
  order_date        date        NOT NULL,
  required_date     date        NOT NULL,
  supplier_id       uuid        NOT NULL,
  branch_id         uuid        NOT NULL,
  cost_center_id    uuid,
  quote_reference   text        CONSTRAINT purchase_order_quote_reference_ck CHECK (
                                  btrim(quote_reference) = quote_reference AND char_length(quote_reference) BETWEEN 1 AND 60),
  notes             text        CONSTRAINT purchase_order_notes_ck CHECK (char_length(notes) BETWEEN 1 AND 500),
  currency          text        NOT NULL DEFAULT 'GTQ' CONSTRAINT purchase_order_currency_ck CHECK (currency = 'GTQ'),
  status            text        NOT NULL DEFAULT 'BORRADOR' CONSTRAINT purchase_order_status_ck CHECK (status IN (
                                  'BORRADOR', 'PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION', 'APROBADA', 'RECHAZADA', 'CANCELADA')),
  -- Cents, IVA included (BR-PUR-001): the sum of the lines' amounts, at most 50 lines of Q10,000,000,000.00.
  total             bigint      NOT NULL CONSTRAINT purchase_order_total_ck CHECK (total BETWEEN 1 AND 50000000000000),
  line_count        smallint    NOT NULL CONSTRAINT purchase_order_line_count_ck CHECK (line_count BETWEEN 1 AND 50),
  -- BR-PUR-001: Q5,000.00 and Q25,000.00.
  approval_level    smallint    NOT NULL GENERATED ALWAYS AS (
                                  CASE WHEN total <= 500000 THEN 1 WHEN total <= 2500000 THEN 2 ELSE 3 END) STORED,
  current_round_id  uuid,
  cancel_reason     text        CONSTRAINT purchase_order_cancel_reason_ck CHECK (char_length(btrim(cancel_reason)) BETWEEN 1 AND 500),
  cancelled_at      timestamptz,
  cancelled_by      uuid,
  created_at        timestamptz NOT NULL DEFAULT now(),
  -- Not null here: a draft is changed only by its creator (BR-PUR-002), which the guard compares.
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT purchase_order_dates_ck CHECK (required_date >= order_date),
  -- BR-NUM-002: the number's year is the order date's.
  CONSTRAINT purchase_order_number_year_ck CHECK (substr(number, 4, 4)::integer = extract(year FROM order_date)::integer),
  CONSTRAINT purchase_order_cancelled_ck CHECK (
    (status = 'CANCELADA') = (cancel_reason IS NOT NULL AND cancelled_at IS NOT NULL AND cancelled_by IS NOT NULL)),
  -- A draft has no round; a submitted order has one; a cancelled order has one when it was approved.
  CONSTRAINT purchase_order_round_ck CHECK (
    (status = 'BORRADOR' AND current_round_id IS NULL)
    OR (status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION', 'APROBADA', 'RECHAZADA') AND current_round_id IS NOT NULL)
    OR status = 'CANCELADA'),
  CONSTRAINT purchase_order_tenant_id_uq UNIQUE (tenant_id, id),
  -- The number sort and the number search (UC-PUR-001), and BR-NUM-002's uniqueness.
  CONSTRAINT purchase_order_number_key UNIQUE (tenant_id, number),
  CONSTRAINT purchase_order_supplier_fk FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier (tenant_id, id),
  CONSTRAINT purchase_order_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT purchase_order_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT purchase_order_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id)
);

-- The default sort (order date, then number, both descending) and the date range of UC-PUR-001.
CREATE INDEX purchase_order_date_idx ON purchase_order (tenant_id, order_date, number);
-- The status filter: the review and authorisation trays (UC-PUR-001), in the default order.
CREATE INDEX purchase_order_status_idx ON purchase_order (tenant_id, status, order_date, number);
-- The supplier and branch filters, and their foreign keys.
CREATE INDEX purchase_order_supplier_idx ON purchase_order (tenant_id, supplier_id, order_date);
CREATE INDEX purchase_order_branch_idx ON purchase_order (tenant_id, branch_id, order_date);
-- The total sort, the id as its tie break.
CREATE INDEX purchase_order_total_idx ON purchase_order (tenant_id, total, id);
-- Foreign keys.
CREATE INDEX purchase_order_cost_center_idx ON purchase_order (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX purchase_order_round_idx ON purchase_order (tenant_id, current_round_id) WHERE current_round_id IS NOT NULL;

-- ---- purchase_order_line -------------------------------------------------------------------------------------------------------

CREATE TABLE purchase_order_line (
  tenant_id    uuid     NOT NULL REFERENCES tenant (id),
  order_id     uuid     NOT NULL,
  line_no      smallint NOT NULL CONSTRAINT purchase_order_line_no_ck CHECK (line_no BETWEEN 1 AND 50),
  kind         text     NOT NULL CONSTRAINT purchase_order_line_kind_ck CHECK (kind IN ('INVENTARIO', 'ACTIVO_FIJO', 'GASTO')),
  product_id   uuid,
  description  text     CONSTRAINT purchase_order_line_description_ck CHECK (
                          btrim(description) = description AND char_length(description) BETWEEN 1 AND 200),
  -- Thousandths and cents.
  quantity     bigint   NOT NULL CONSTRAINT purchase_order_line_quantity_ck CHECK (quantity BETWEEN 1 AND 1000000000),
  unit_price   bigint   NOT NULL CONSTRAINT purchase_order_line_unit_price_ck CHECK (unit_price BETWEEN 1 AND 1000000000000),
  -- BR-PUR-006: quantity x unit price / 1000, rounded half up once per line, in exact numeric (ADR-0005).
  amount       bigint   NOT NULL GENERATED ALWAYS AS (round(quantity::numeric * unit_price / 1000)::bigint) STORED,
  CONSTRAINT purchase_order_line_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  -- An INVENTARIO line names its product; the others describe what they buy (an INVENTARIO line may describe too).
  CONSTRAINT purchase_order_line_product_ck CHECK ((kind = 'INVENTARIO') = (product_id IS NOT NULL)),
  CONSTRAINT purchase_order_line_description_required_ck CHECK (kind = 'INVENTARIO' OR description IS NOT NULL),
  -- An order's lines in order (UC-PUR-002), the totals check, and the order foreign key's index.
  PRIMARY KEY (tenant_id, order_id, line_no),
  CONSTRAINT purchase_order_line_order_fk FOREIGN KEY (tenant_id, order_id) REFERENCES purchase_order (tenant_id, id),
  CONSTRAINT purchase_order_line_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);

-- The product foreign key (and the invoice match of increment 6c).
CREATE INDEX purchase_order_line_product_idx ON purchase_order_line (tenant_id, product_id) WHERE product_id IS NOT NULL;

-- ---- guards --------------------------------------------------------------------------------------------------------------------

-- BR-PUR-002, for the owner too. The generated approval_level is not computed yet in a BEFORE trigger, so the round's step count
-- stands for it (set from the stored level when the round opened).
CREATE FUNCTION purchase_order_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r          record;
  submitted  boolean;
  validated  boolean;
  other      boolean;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'BORRADOR' OR NEW.current_round_id IS NOT NULL THEN
      RAISE EXCEPTION 'purchase_order %: a new order is a draft with no round', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.number <> OLD.number OR NEW.created_at <> OLD.created_at
     OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'purchase_order %: id, tenant, number and creation never change', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'purchase_order %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- A draft is changed, submitted and cancelled by its creator only.
  IF OLD.status = 'BORRADOR' AND NEW.updated_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'purchase_order %: a draft is changed by its creator only (BR-PUR-002)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Once submitted, the content never changes: only the status, the round (at the submission), the cancellation and the
  -- standard columns. approval_level follows total, which is frozen.
  IF OLD.status <> 'BORRADOR'
     AND (to_jsonb(NEW) - ARRAY['status', 'current_round_id', 'cancel_reason', 'cancelled_at', 'cancelled_by', 'approval_level',
                                'updated_at', 'updated_by', 'version'])
         IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'current_round_id', 'cancel_reason', 'cancelled_at', 'cancelled_by',
                                                 'approval_level', 'updated_at', 'updated_by', 'version']) THEN
    RAISE EXCEPTION 'purchase_order %: a submitted order''s content never changes (BR-PUR-002)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.current_round_id IS DISTINCT FROM OLD.current_round_id
     AND NOT (OLD.status = 'BORRADOR' AND NEW.status = 'PENDIENTE_REVISION') THEN
    RAISE EXCEPTION 'purchase_order %: the round is named once, at the submission', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF (OLD.cancel_reason, OLD.cancelled_at, OLD.cancelled_by) IS DISTINCT FROM (NEW.cancel_reason, NEW.cancelled_at, NEW.cancelled_by)
     AND NOT (OLD.status IN ('BORRADOR', 'APROBADA') AND NEW.status = 'CANCELADA') THEN
    RAISE EXCEPTION 'purchase_order %: the cancellation is set only by cancelling', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.status IS NOT DISTINCT FROM OLD.status THEN
    RETURN NEW;
  END IF;

  -- No row (no round) leaves every field of r null, which the checks below refuse where a round is needed.
  SELECT subject_type, subject_id, status, step_count INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF NEW.current_round_id IS NOT NULL
     AND (r.subject_type IS DISTINCT FROM 'PURCHASE_ORDER' OR r.subject_id IS DISTINCT FROM NEW.id) THEN
    RAISE EXCEPTION 'purchase_order %: the round is not this order''s', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'PENDIENTE_REVISION' THEN
    -- The submission is the creator's (BR-PUR-002), so segregation bars the creator from every later step.
    SELECT EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                      AND actor_id = OLD.created_by),
           EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT')
      INTO submitted, other;
    IF r.status IS DISTINCT FROM 'OPEN' OR NOT submitted OR other THEN
      RAISE EXCEPTION 'purchase_order %: submitted with an open round of its own, just submitted', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- The submitting statement may still change the total (the freeze starts after it), so the round's count is compared with
    -- the total the order is frozen at (BR-PUR-001; db-reviewer 2026-11-23, B1).
    IF r.step_count IS DISTINCT FROM (CASE WHEN NEW.total <= 500000 THEN 1 ELSE 2 END) THEN
      RAISE EXCEPTION 'purchase_order %: the round has % steps, not those of a total of % (BR-PUR-001)', OLD.number, r.step_count,
        NEW.total USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE_REVISION' AND NEW.status = 'PENDIENTE_AUTORIZACION' THEN
    SELECT EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'VALIDATE') INTO validated;
    IF r.status IS DISTINCT FROM 'OPEN' OR r.step_count IS DISTINCT FROM 2 OR NOT validated THEN
      RAISE EXCEPTION 'purchase_order %: awaiting authorisation only after the review of a two-step round', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION') AND NEW.status = 'APROBADA' THEN
    IF r.status IS DISTINCT FROM 'APPROVED' OR (OLD.status = 'PENDIENTE_REVISION' AND r.step_count IS DISTINCT FROM 1) THEN
      RAISE EXCEPTION 'purchase_order %: APROBADA only with its round approved', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION') AND NEW.status = 'RECHAZADA' THEN
    IF r.status IS DISTINCT FROM 'REJECTED' THEN
      RAISE EXCEPTION 'purchase_order %: RECHAZADA only with its round rejected', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('BORRADOR', 'APROBADA') AND NEW.status = 'CANCELADA' THEN
    NULL; -- the cancellation's columns: purchase_order_cancelled_ck.
  ELSE
    RAISE EXCEPTION 'purchase_order %: % to % is not a transition of BR-PUR-002', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER purchase_order_guard_tg BEFORE INSERT OR UPDATE ON purchase_order
  FOR EACH ROW EXECUTE FUNCTION purchase_order_guard();
-- An order is never deleted (BR-PUR-002: cancelled instead, keeping its number), for the owner too.
CREATE TRIGGER purchase_order_no_delete_tg BEFORE DELETE ON purchase_order FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER purchase_order_no_truncate_tg BEFORE TRUNCATE ON purchase_order FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- Lines change only while their order is a draft, by deleting and inserting; a line is never updated. The order is read FOR SHARE:
-- a submission (which updates it) waits for this transaction, or this one waits for it and then reads the new status.
CREATE FUNCTION purchase_order_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  o_status text;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'purchase_order_line: a line is never changed; the lines are replaced' USING ERRCODE = 'check_violation';
  END IF;
  SELECT status INTO o_status FROM public.purchase_order
   WHERE tenant_id = CASE TG_OP WHEN 'DELETE' THEN OLD.tenant_id ELSE NEW.tenant_id END
     AND id = CASE TG_OP WHEN 'DELETE' THEN OLD.order_id ELSE NEW.order_id END
   FOR SHARE;
  IF o_status IS DISTINCT FROM 'BORRADOR' THEN
    RAISE EXCEPTION 'purchase_order_line: the lines of a % order never change (BR-PUR-002)', coalesce(o_status, 'missing')
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN CASE TG_OP WHEN 'DELETE' THEN OLD ELSE NEW END;
END
$$;

CREATE TRIGGER purchase_order_line_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON purchase_order_line
  FOR EACH ROW EXECUTE FUNCTION purchase_order_line_guard();
CREATE TRIGGER purchase_order_line_no_truncate_tg BEFORE TRUNCATE ON purchase_order_line
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- At the end of the transaction that wrote an order or its lines (BR-PUR-006): the total is the sum of the amounts, the line count
-- their number, the lines numbered 1 to line_count. The application writes total and line_count; a wrong one fails the commit.
CREATE FUNCTION purchase_order_totals_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  oid_    uuid;
  tid     uuid;
  o_total bigint;
  o_count smallint;
  n       integer;
  s       numeric;
  hi      integer;
BEGIN
  IF TG_TABLE_NAME = 'purchase_order' THEN
    oid_ := NEW.id; tid := NEW.tenant_id;
  ELSIF TG_OP = 'DELETE' THEN
    oid_ := OLD.order_id; tid := OLD.tenant_id;
  ELSE
    oid_ := NEW.order_id; tid := NEW.tenant_id;
  END IF;
  SELECT total, line_count INTO o_total, o_count FROM public.purchase_order WHERE tenant_id = tid AND id = oid_;
  SELECT count(*), sum(amount), max(line_no) INTO n, s, hi
    FROM public.purchase_order_line WHERE tenant_id = tid AND order_id = oid_;
  IF n <> o_count OR hi IS DISTINCT FROM o_count::integer OR s IS DISTINCT FROM o_total::numeric THEN
    RAISE EXCEPTION 'purchase_order %: total % and % lines, but the lines are % of % (BR-PUR-006)', oid_, o_total, o_count, n, s
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER purchase_order_totals_tg
  AFTER INSERT OR UPDATE OF total, line_count ON purchase_order DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION purchase_order_totals_check();
CREATE CONSTRAINT TRIGGER purchase_order_line_totals_tg
  AFTER INSERT OR DELETE ON purchase_order_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION purchase_order_totals_check();

-- ADR-0017, amendment 2: a purchase order's round takes its step count from the order's stored approval level, whoever inserts
-- it (BR-PUR-001). approval_round_guard_tg leaves the count of a PURCHASE_ORDER round alone, so the order of the two BEFORE
-- triggers does not matter. The order is read FOR SHARE, so its total cannot change while the round opens; the status guard
-- compares the count with the total again at the submission.
CREATE FUNCTION purchase_order_round_step_count() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  o_status text;
  o_level  smallint;
  wanted   smallint;
BEGIN
  SELECT status, approval_level INTO o_status, o_level FROM public.purchase_order
   WHERE tenant_id = NEW.tenant_id AND id = NEW.subject_id
   FOR SHARE;
  IF o_status IS DISTINCT FROM 'BORRADOR' THEN
    RAISE EXCEPTION 'approval_round: a purchase order''s round opens for a draft order (BR-PUR-002), not %', coalesce(o_status, 'missing')
      USING ERRCODE = 'check_violation';
  END IF;
  wanted := CASE WHEN o_level = 1 THEN 1 ELSE 2 END;
  IF NEW.step_count IS NOT NULL AND NEW.step_count <> wanted THEN
    RAISE EXCEPTION 'approval_round: a level-% purchase order''s round has % steps, not % (BR-PUR-001)', o_level, wanted, NEW.step_count
      USING ERRCODE = 'check_violation';
  END IF;
  NEW.step_count := wanted;
  RETURN NEW;
END
$$;

CREATE TRIGGER approval_round_purchase_order_tg BEFORE INSERT ON approval_round
  FOR EACH ROW WHEN (NEW.subject_type = 'PURCHASE_ORDER') EXECUTE FUNCTION purchase_order_round_step_count();

-- ---- isolation and grants ------------------------------------------------------------------------------------------------------

ALTER TABLE purchase_order ENABLE ROW LEVEL SECURITY;
ALTER TABLE purchase_order FORCE ROW LEVEL SECURITY;
CREATE POLICY purchase_order_isolation ON purchase_order
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE purchase_order_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE purchase_order_line FORCE ROW LEVEL SECURITY;
CREATE POLICY purchase_order_line_isolation ON purchase_order_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PUR-003 inserts (status and currency take their defaults, no round); UC-PUR-004 changes the draft's content; UC-PUR-005..009
-- its status, round and cancellation. Nothing deletes an order.
GRANT SELECT ON purchase_order TO bba_app;
GRANT INSERT (id, tenant_id, number, order_date, required_date, supplier_id, branch_id, cost_center_id, quote_reference, notes,
  total, line_count, created_at, created_by, updated_at, updated_by) ON purchase_order TO bba_app;
GRANT UPDATE (order_date, required_date, supplier_id, branch_id, cost_center_id, quote_reference, notes, total, line_count, status,
  current_round_id, cancel_reason, cancelled_at, cancelled_by, updated_at, updated_by, version) ON purchase_order TO bba_app;
-- UC-PUR-003 inserts the lines; UC-PUR-004 deletes them and inserts the new ones (the guard: a draft's only).
GRANT SELECT, DELETE ON purchase_order_line TO bba_app;
GRANT INSERT (tenant_id, order_id, line_no, kind, product_id, description, quantity, unit_price) ON purchase_order_line TO bba_app;

-- Plans (db-reviewer, 2026-11-23, as the owner under forced RLS, in a rolled-back load through the real guards: two tenants, 5 000
-- orders each (15 000 lines, about 4 700 rounds per tenant) from 2024-01-01 to 2026-11-23, about 4.5 orders a day, lines and rounds
-- written in set-wise statements; ANALYZEd, not vacuumed (each order was updated up to four times, so buffer counts and times are upper
-- bounds); warm; tenant 2 bound; 78% APROBADA, 12% CANCELADA, 9% RECHAZADA, 28 pending, 22 drafts; level 1 and 2 only): the default page
-- 0.07 ms (purchase_order_date_idx backward, an incremental sort on id above it), page 40 (offset 2 000) 1.2 ms; the review tray
-- (27 rows) 0.22 ms (purchase_order_status_idx), two statuses 0.25 ms (index scan and a 28-row sort), APROBADA, 78% of the rows,
-- 0.08 ms (date index, status as a filter); a supplier filter (58 rows) 0.10 ms (purchase_order_supplier_idx), a branch filter
-- (538 rows) 0.07 ms (purchase_order_branch_idx); a month (146 rows) 0.08 ms and the year 0.08 ms (purchase_order_date_idx);
-- number ILIKE '%000123%' 1.0 ms, a sequential scan of the 10 000 rows of both tenants (not indexable; the planner never uses
-- purchase_order_number_key, with seqscan off a bitmap scan of the branch index, 1.4 ms); sorts: total desc 0.07 ms and asc 0.06 ms
-- (purchase_order_total_idx), number desc 0.07 ms (purchase_order_number_key), order date asc 0.08 ms, the tray by total 0.22 ms;
-- a get by id 0.018 ms (purchase_order_tenant_id_uq), its lock FOR NO KEY UPDATE 0.054 ms, its lines 0.017 ms
-- (purchase_order_line_pkey), the round summaries of a 51-order page 0.21 ms and one order's round history 0.018 ms. The deferred
-- totals check over the whole load (10 000 orders, 30 000 lines, about 50 000 events) 463 ms at commit, about 0.01 ms per event; the
-- load itself 14 to 20 s, about 2 ms per order through every guard. The foreign-key probes of the cost centre, the round and the
-- product use their partial indexes under a generic plan. Measured before the reviewer's three guard fixes (B1, W2, W3), which add
-- only checks on rows already read.
