-- Products, their price tiers, the stock of each product at each branch, its movements (the kardex) and the transfers between
-- branches. Owning module: inventory. Implements: UC-INV-001..011; BR-INV-001 (moving weighted average), BR-INV-002 (no
-- negative stock), BR-INV-003 (services do not move stock), BR-INV-005 (a transfer completes only with its round approved,
-- moving out and in together), BR-INV-006 (a tier from zero is the base price), BR-INV-009 (a movement is never dated before the
-- last one of its product and branch), BR-INV-010 (a product's code and kind never change; nothing is deleted), BR-NUM-002
-- (`TRA-YYYY-NNNNNN`).
--
-- The stock is two tables. `stock_movement` is the kardex: append-only, one row per movement, each carrying the balance after it.
-- `stock_balance` is the current balance of each product at each branch (db/CLAUDE.md, "Counters", rule 1: an exact money figure
-- is stored; register db/COUNTERS.md, C-003). Nobody writes the balances directly: the application role has SELECT only. A BEFORE
-- trigger on the movement locks its product, refuses what the rules refuse, computes the value of an outflow at the average cost
-- and numbers the movement from the last one of its product and branch; an AFTER trigger (SECURITY DEFINER, as
-- account_period_balance_add) writes the new balance, one step at a time. Every future writer (purchases, sales, adjustments)
-- values stock the same way. A transfer's movements exist only for their completed transfer (checked at commit).
--
-- Lock order: a writer locks the product rows it moves FOR NO KEY UPDATE, in id order, before inserting movements (the
-- application's rule, UseCase-INV.md), and the movement trigger takes the same lock in any case. Two transfers of one product, in
-- opposite directions, queue on the product and cannot deadlock.
--
-- Reviewed by db-reviewer on 2026-11-21 (blockers B1 to B3 and warnings W1, W3 fixed here). Plans at the end of the file.
--
-- Standard columns: product, stock_transfer. Not on product_price_tier (rows replaced with their product, which carries the
-- version), stock_balance (derived from the movements, rebuildable) and stock_movement (written once, like audit_event: it keeps
-- created_at and created_by).

-- ---- product ----------------------------------------------------------------------------------------------------------------

CREATE TABLE product (
  id          uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  code        text        COLLATE "C" NOT NULL CONSTRAINT product_code_ck CHECK (code ~ '^[A-Z0-9][A-Z0-9._-]{0,29}$'),
  name        text        NOT NULL CONSTRAINT product_name_ck
                            CHECK (btrim(name) = name AND char_length(name) BETWEEN 1 AND 200 AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  barcode     text        CONSTRAINT product_barcode_ck CHECK (barcode ~ '^[0-9A-Za-z-]{1,50}$'),
  category    text        CONSTRAINT product_category_ck
                            CHECK (btrim(category) = category AND char_length(category) BETWEEN 1 AND 60 AND category !~ '[\x01-\x1f\x7f-\x9f]'),
  kind        text        NOT NULL CONSTRAINT product_kind_ck CHECK (kind IN ('PRODUCTO', 'SERVICIO')),
  unit        text        NOT NULL DEFAULT 'unidad' CONSTRAINT product_unit_ck
                            CHECK (btrim(unit) = unit AND char_length(unit) BETWEEN 1 AND 20 AND unit !~ '[\x01-\x1f\x7f-\x9f]'),
  -- Thousandths; zero means no minimum (BR-INV-004).
  minimum     bigint      NOT NULL DEFAULT 0 CONSTRAINT product_minimum_ck CHECK (minimum BETWEEN 0 AND 999999999999),
  active      boolean     NOT NULL DEFAULT true,
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid,
  version     bigint      NOT NULL DEFAULT 1,
  -- A service holds no stock, so it has no minimum (BR-INV-003).
  CONSTRAINT product_service_minimum_ck CHECK (kind = 'PRODUCTO' OR minimum = 0),
  CONSTRAINT product_tenant_id_uq UNIQUE (tenant_id, id),
  -- The default sort of UC-INV-001 and UC-INV-006, and the uniqueness of the code.
  CONSTRAINT product_code_uq UNIQUE (tenant_id, code)
);

-- A barcode names one product of the company (the sale's scanner, increment 7).
CREATE UNIQUE INDEX product_barcode_uq ON product (tenant_id, barcode) WHERE barcode IS NOT NULL;

-- BR-INV-010: id, tenant, code and kind never change; the version goes up by one.
CREATE FUNCTION product_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code OR NEW.kind <> OLD.kind THEN
    RAISE EXCEPTION 'product %: id, tenant, code and kind never change', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'product %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER product_guard_tg BEFORE UPDATE ON product FOR EACH ROW EXECUTE FUNCTION product_guard();
CREATE TRIGGER product_no_delete_tg BEFORE DELETE ON product FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER product_no_truncate_tg BEFORE TRUNCATE ON product FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE product ENABLE ROW LEVEL SECURITY;
ALTER TABLE product FORCE ROW LEVEL SECURITY;
CREATE POLICY product_isolation ON product
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON product TO bba_app;
GRANT INSERT (id, tenant_id, code, name, barcode, category, kind, unit, minimum, active, created_at, created_by, updated_at,
  updated_by) ON product TO bba_app;
GRANT UPDATE (name, barcode, category, unit, minimum, active, updated_at, updated_by, version) ON product TO bba_app;

-- ---- product_price_tier -------------------------------------------------------------------------------------------------------

-- BR-INV-006: the unit price from a quantity on (thousandths, cents). Replaced as a whole when the product changes.
CREATE TABLE product_price_tier (
  tenant_id      uuid   NOT NULL REFERENCES tenant (id),
  product_id     uuid   NOT NULL,
  from_quantity  bigint NOT NULL CONSTRAINT product_price_tier_from_ck CHECK (from_quantity BETWEEN 0 AND 999999999999),
  unit_price     bigint NOT NULL CONSTRAINT product_price_tier_price_ck CHECK (unit_price BETWEEN 0 AND 99999999999),
  -- A product's tiers in quantity order (UC-INV-002, the base price of UC-INV-001); also the foreign key's index.
  PRIMARY KEY (tenant_id, product_id, from_quantity),
  CONSTRAINT product_price_tier_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);

-- At the end of the transaction that wrote a product or its tiers, the product has a tier from zero and at most ten.
CREATE FUNCTION product_price_tier_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  pid    uuid;
  tid    uuid;
  has_0  boolean;
  n      integer;
BEGIN
  IF TG_TABLE_NAME = 'product' THEN
    pid := NEW.id; tid := NEW.tenant_id;
  ELSIF TG_OP = 'DELETE' THEN
    pid := OLD.product_id; tid := OLD.tenant_id;
  ELSE
    pid := NEW.product_id; tid := NEW.tenant_id;
  END IF;
  SELECT bool_or(from_quantity = 0), count(*) INTO has_0, n
    FROM public.product_price_tier WHERE tenant_id = tid AND product_id = pid;
  IF NOT coalesce(has_0, false) OR n > 10 THEN
    RAISE EXCEPTION 'product %: a tier from zero and at most ten tiers (BR-INV-006)', pid USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER product_price_tier_product_tg
  AFTER INSERT ON product DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION product_price_tier_check();
CREATE CONSTRAINT TRIGGER product_price_tier_tg
  AFTER INSERT OR UPDATE OR DELETE ON product_price_tier DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION product_price_tier_check();
CREATE TRIGGER product_price_tier_no_truncate_tg BEFORE TRUNCATE ON product_price_tier
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE product_price_tier ENABLE ROW LEVEL SECURITY;
ALTER TABLE product_price_tier FORCE ROW LEVEL SECURITY;
CREATE POLICY product_price_tier_isolation ON product_price_tier
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-INV-004 inserts; UC-INV-005 deletes the old tiers and inserts the new ones.
GRANT SELECT, DELETE ON product_price_tier TO bba_app;
GRANT INSERT (tenant_id, product_id, from_quantity, unit_price) ON product_price_tier TO bba_app;

-- ---- stock_balance ------------------------------------------------------------------------------------------------------------

CREATE TABLE stock_balance (
  tenant_id      uuid   NOT NULL REFERENCES tenant (id),
  product_id     uuid   NOT NULL,
  branch_id      uuid   NOT NULL,
  -- Thousandths and cents.
  quantity       bigint NOT NULL DEFAULT 0 CONSTRAINT stock_balance_quantity_ck CHECK (quantity >= 0),
  value          bigint NOT NULL DEFAULT 0 CONSTRAINT stock_balance_value_ck CHECK (value >= 0),
  -- The sequence and the date of the last movement (BR-INV-009).
  last_sequence  bigint NOT NULL DEFAULT 0 CONSTRAINT stock_balance_last_sequence_ck CHECK (last_sequence >= 0),
  last_date      date,
  -- No value without quantity: the last outflow takes the whole value (BR-INV-001).
  CONSTRAINT stock_balance_empty_ck CHECK (quantity > 0 OR value = 0),
  -- A product's stock per branch (UC-INV-002) and the stock page (UC-INV-006); also the product foreign key's index.
  PRIMARY KEY (tenant_id, product_id, branch_id),
  CONSTRAINT stock_balance_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id),
  CONSTRAINT stock_balance_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id)
);

-- The branch foreign key, and the stock of one branch (UC-INV-006 with a branch).
CREATE INDEX stock_balance_branch_idx ON stock_balance (tenant_id, branch_id, product_id);

CREATE TRIGGER stock_balance_no_delete_tg BEFORE DELETE ON stock_balance FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER stock_balance_no_truncate_tg BEFORE TRUNCATE ON stock_balance FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE stock_balance ENABLE ROW LEVEL SECURITY;
ALTER TABLE stock_balance FORCE ROW LEVEL SECURITY;
CREATE POLICY stock_balance_isolation ON stock_balance
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON stock_balance TO bba_app;

-- ---- stock_movement -----------------------------------------------------------------------------------------------------------

CREATE TABLE stock_movement (
  id                uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  product_id        uuid        NOT NULL,
  branch_id         uuid        NOT NULL,
  -- 1, 2, 3... per product and branch, set by the trigger.
  sequence          bigint      NOT NULL CONSTRAINT stock_movement_sequence_ck CHECK (sequence >= 1),
  movement_date     date        NOT NULL,
  -- APERTURA is written by the demo seeds only, until the opening-stock use case of increment 6.
  kind              text        NOT NULL CONSTRAINT stock_movement_kind_ck
                                  CHECK (kind IN ('APERTURA', 'TRASPASO_SALIDA', 'TRASPASO_ENTRADA')),
  quantity_in       bigint      NOT NULL DEFAULT 0 CONSTRAINT stock_movement_quantity_in_ck CHECK (quantity_in BETWEEN 0 AND 999999999999),
  quantity_out      bigint      NOT NULL DEFAULT 0 CONSTRAINT stock_movement_quantity_out_ck CHECK (quantity_out BETWEEN 0 AND 999999999999),
  -- An inflow's value is given; an outflow's is computed by the trigger.
  value_in          bigint      NOT NULL DEFAULT 0 CONSTRAINT stock_movement_value_in_ck CHECK (value_in BETWEEN 0 AND 99999999999999),
  value_out         bigint      NOT NULL DEFAULT 0 CONSTRAINT stock_movement_value_out_ck CHECK (value_out >= 0),
  balance_quantity  bigint      NOT NULL CONSTRAINT stock_movement_balance_quantity_ck CHECK (balance_quantity >= 0),
  balance_value     bigint      NOT NULL CONSTRAINT stock_movement_balance_value_ck CHECK (balance_value >= 0),
  document_type     text        CONSTRAINT stock_movement_document_type_ck CHECK (document_type IN ('STOCK_TRANSFER')),
  document_id       uuid,
  document_number   text        CONSTRAINT stock_movement_document_number_ck CHECK (char_length(document_number) BETWEEN 1 AND 30),
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid,
  -- One direction per movement, and the direction its kind says.
  CONSTRAINT stock_movement_direction_ck CHECK ((quantity_in > 0) <> (quantity_out > 0)),
  CONSTRAINT stock_movement_kind_direction_ck CHECK ((kind IN ('APERTURA', 'TRASPASO_ENTRADA')) = (quantity_in > 0)),
  CONSTRAINT stock_movement_value_side_ck CHECK ((quantity_in > 0 OR value_in = 0) AND (quantity_out > 0 OR value_out = 0)),
  -- A movement names its document, all three or none; only an opening has none.
  CONSTRAINT stock_movement_document_ck CHECK (
    (document_type IS NULL) = (document_id IS NULL) AND (document_id IS NULL) = (document_number IS NULL)
    AND (kind = 'APERTURA') = (document_type IS NULL)),
  -- The numbering of each product and branch; the kardex's cursor (UC-INV-003).
  CONSTRAINT stock_movement_sequence_uq UNIQUE (tenant_id, product_id, branch_id, sequence),
  CONSTRAINT stock_movement_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id),
  CONSTRAINT stock_movement_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id)
);

-- The last movement of a product and branch at a cut date (the inventory book, UC-INV-007): a backward scan that stops at the
-- first row. Dates never go backwards within a product and branch (BR-INV-009), so this is also the kardex's order.
CREATE INDEX stock_movement_book_idx ON stock_movement (tenant_id, product_id, branch_id, movement_date, sequence);
-- The branch foreign key.
CREATE INDEX stock_movement_branch_idx ON stock_movement (tenant_id, branch_id);
-- A document's movements, one of each kind: a transfer moves out once and in once (db-reviewer 2026-11-21, B2). Scoped to
-- transfers, so a later document of several lines (a purchase) is not held to one movement per kind.
CREATE UNIQUE INDEX stock_movement_document_uq ON stock_movement (tenant_id, document_type, document_id, kind)
  WHERE document_type = 'STOCK_TRANSFER';

-- BR-INV-001, 002, 003 and 009, for every writer: computes the movement from the last one of its product and branch and writes
-- nothing (db-reviewer 2026-11-21, B1: a write here would survive an INSERT that ON CONFLICT then skips). It locks the product row
-- first, so every writer of one product queues there whatever its own order (W1), and reading the last kardex row is safe.
-- An opening is the seeds' only (until increment 6): the application role may not write one (W3).
CREATE FUNCTION stock_movement_apply() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p_kind  text;
  b_q     bigint;
  b_v     bigint;
  b_seq   bigint;
  b_date  date;
BEGIN
  IF NEW.kind = 'APERTURA' AND current_user = 'bba_app' THEN
    RAISE EXCEPTION 'stock_movement: an opening is not written by the application yet' USING ERRCODE = 'check_violation';
  END IF;
  SELECT kind INTO p_kind FROM public.product WHERE tenant_id = NEW.tenant_id AND id = NEW.product_id FOR NO KEY UPDATE;
  IF p_kind IS DISTINCT FROM 'PRODUCTO' THEN
    RAISE EXCEPTION 'stock_movement: only a PRODUCTO moves stock (BR-INV-003)' USING ERRCODE = 'check_violation';
  END IF;

  SELECT balance_quantity, balance_value, sequence, movement_date INTO b_q, b_v, b_seq, b_date
    FROM public.stock_movement
   WHERE tenant_id = NEW.tenant_id AND product_id = NEW.product_id AND branch_id = NEW.branch_id
   ORDER BY sequence DESC LIMIT 1;
  IF NOT FOUND THEN
    b_q := 0; b_v := 0; b_seq := 0; b_date := NULL;
  END IF;

  IF b_date IS NOT NULL AND NEW.movement_date < b_date THEN
    RAISE EXCEPTION 'stock_movement: dated % before the last movement, % (BR-INV-009)', NEW.movement_date, b_date
      USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.quantity_out > 0 THEN
    IF NEW.quantity_out > b_q THEN
      RAISE EXCEPTION 'stock_movement: % out of % in stock (BR-INV-002)', NEW.quantity_out, b_q USING ERRCODE = 'check_violation';
    END IF;
    -- The whole value when the outflow empties the stock, otherwise its share at the average cost, half up, in exact numeric.
    NEW.value_out := CASE WHEN NEW.quantity_out = b_q THEN b_v
                          ELSE div(2 * b_v::numeric * NEW.quantity_out + b_q, 2 * b_q::numeric)::bigint END;
    NEW.balance_quantity := b_q - NEW.quantity_out;
    NEW.balance_value := b_v - NEW.value_out;
  ELSE
    NEW.value_out := 0;
    NEW.balance_quantity := b_q + NEW.quantity_in;
    NEW.balance_value := b_v + NEW.value_in;
  END IF;
  NEW.sequence := b_seq + 1;
  RETURN NEW;
END
$$;

CREATE TRIGGER stock_movement_apply_tg BEFORE INSERT ON stock_movement FOR EACH ROW EXECUTE FUNCTION stock_movement_apply();

-- The balance follows a movement actually inserted (an AFTER trigger does not fire for a row ON CONFLICT skipped), one step at a
-- time: a balance that is not at the movement's previous sequence is out of step and refused. Runs as the owner to write
-- stock_balance, which the application only reads; under forced RLS it still writes only the bound tenant.
CREATE FUNCTION stock_movement_balance_write() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n bigint;
BEGIN
  INSERT INTO public.stock_balance (tenant_id, product_id, branch_id, quantity, value, last_sequence, last_date)
  VALUES (NEW.tenant_id, NEW.product_id, NEW.branch_id, NEW.balance_quantity, NEW.balance_value, NEW.sequence, NEW.movement_date)
  ON CONFLICT (tenant_id, product_id, branch_id) DO UPDATE
    SET quantity = EXCLUDED.quantity, value = EXCLUDED.value, last_sequence = EXCLUDED.last_sequence, last_date = EXCLUDED.last_date
    WHERE public.stock_balance.last_sequence = EXCLUDED.last_sequence - 1;
  GET DIAGNOSTICS n = ROW_COUNT;
  IF n <> 1 THEN
    RAISE EXCEPTION 'stock_balance: out of step with the kardex' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

REVOKE ALL ON FUNCTION stock_movement_balance_write() FROM PUBLIC;

CREATE TRIGGER stock_movement_balance_tg AFTER INSERT ON stock_movement FOR EACH ROW EXECUTE FUNCTION stock_movement_balance_write();

-- BR-INV-005 the other way round: a transfer's movement exists only for its completed transfer, with its number, product, branch,
-- date, quantity and value (db-reviewer 2026-11-21, B2). Checked at commit, after the transfer is marked COMPLETADO.
CREATE FUNCTION stock_movement_document_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (
       SELECT 1 FROM public.stock_transfer t
        WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.document_id AND t.status = 'COMPLETADO'
          AND t.number = NEW.document_number AND t.product_id = NEW.product_id AND t.completed_on = NEW.movement_date
          AND ((NEW.kind = 'TRASPASO_SALIDA' AND t.origin_branch_id = NEW.branch_id AND t.quantity = NEW.quantity_out
                AND t.value = NEW.value_out)
            OR (NEW.kind = 'TRASPASO_ENTRADA' AND t.destination_branch_id = NEW.branch_id AND t.quantity = NEW.quantity_in
                AND t.value = NEW.value_in))) THEN
    RAISE EXCEPTION 'stock_movement: a transfer movement needs its completed transfer (BR-INV-005)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER stock_movement_document_tg
  AFTER INSERT ON stock_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'STOCK_TRANSFER') EXECUTE FUNCTION stock_movement_document_check();

-- Drift check of C-003 (db/CLAUDE.md, "Counters": reconciled, never repaired silently): the pairs of the bound tenant whose stored
-- balance differs from the last movement of the kardex, either way. Empty when all is well. Read only.
CREATE FUNCTION stock_balance_drift()
RETURNS TABLE (product_id uuid, branch_id uuid, stored_quantity bigint, stored_value bigint, kardex_quantity bigint, kardex_value bigint)
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH last AS (
    SELECT DISTINCT ON (m.product_id, m.branch_id) m.product_id, m.branch_id, m.balance_quantity, m.balance_value
      FROM public.stock_movement m
     WHERE m.tenant_id = public.app_current_tenant()
     ORDER BY m.product_id, m.branch_id, m.sequence DESC
  ), stored AS (
    SELECT b.product_id, b.branch_id, b.quantity, b.value FROM public.stock_balance b WHERE b.tenant_id = public.app_current_tenant()
  )
  SELECT coalesce(s.product_id, l.product_id), coalesce(s.branch_id, l.branch_id), s.quantity, s.value, l.balance_quantity, l.balance_value
    FROM stored s FULL JOIN last l ON l.product_id = s.product_id AND l.branch_id = s.branch_id
   WHERE s.quantity IS DISTINCT FROM l.balance_quantity OR s.value IS DISTINCT FROM l.balance_value
$$;

GRANT EXECUTE ON FUNCTION stock_balance_drift() TO bba_app;

-- Append-only, for the owner too.
CREATE FUNCTION stock_movement_append_only() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'stock_movement: movements are never changed or removed' USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER stock_movement_append_only_tg BEFORE UPDATE OR DELETE ON stock_movement
  FOR EACH ROW EXECUTE FUNCTION stock_movement_append_only();
CREATE TRIGGER stock_movement_no_truncate_tg BEFORE TRUNCATE ON stock_movement FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE stock_movement ENABLE ROW LEVEL SECURITY;
ALTER TABLE stock_movement FORCE ROW LEVEL SECURITY;
CREATE POLICY stock_movement_isolation ON stock_movement
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- The sequence, the outflow's value and the balances are the trigger's: the application cannot name them.
GRANT SELECT ON stock_movement TO bba_app;
GRANT INSERT (id, tenant_id, product_id, branch_id, movement_date, kind, quantity_in, quantity_out, value_in, document_type,
  document_id, document_number, created_at, created_by) ON stock_movement TO bba_app;

-- ---- stock_transfer -----------------------------------------------------------------------------------------------------------

CREATE TABLE stock_transfer (
  id                      uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id               uuid        NOT NULL REFERENCES tenant (id),
  number                  text        NOT NULL CONSTRAINT stock_transfer_number_ck CHECK (number ~ '^TRA-[0-9]{4}-[0-9]{6,7}$'),
  requested_on            date        NOT NULL,
  origin_branch_id        uuid        NOT NULL,
  destination_branch_id   uuid        NOT NULL,
  product_id              uuid        NOT NULL,
  quantity                bigint      NOT NULL CONSTRAINT stock_transfer_quantity_ck CHECK (quantity BETWEEN 1 AND 999999999999),
  status                  text        NOT NULL DEFAULT 'PENDIENTE'
                                        CONSTRAINT stock_transfer_status_ck CHECK (status IN ('PENDIENTE', 'COMPLETADO', 'RECHAZADO')),
  current_round_id        uuid        NOT NULL,
  -- The value that moved, at the origin's average cost, and the date of the movements; set when it completes.
  value                   bigint      CONSTRAINT stock_transfer_value_ck CHECK (value >= 0),
  completed_on            date,
  created_at              timestamptz NOT NULL DEFAULT now(),
  created_by              uuid,
  updated_at              timestamptz NOT NULL DEFAULT now(),
  updated_by              uuid,
  version                 bigint      NOT NULL DEFAULT 1,
  CONSTRAINT stock_transfer_branches_ck CHECK (origin_branch_id <> destination_branch_id),
  CONSTRAINT stock_transfer_completed_ck CHECK ((status = 'COMPLETADO') = (value IS NOT NULL AND completed_on IS NOT NULL)),
  CONSTRAINT stock_transfer_tenant_id_uq UNIQUE (tenant_id, id),
  -- The default sort of UC-INV-008 and the lookup by number.
  CONSTRAINT stock_transfer_number_uq UNIQUE (tenant_id, number),
  CONSTRAINT stock_transfer_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT stock_transfer_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id),
  CONSTRAINT stock_transfer_origin_fk FOREIGN KEY (tenant_id, origin_branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT stock_transfer_destination_fk FOREIGN KEY (tenant_id, destination_branch_id) REFERENCES branch (tenant_id, id)
);

-- The status filter of UC-INV-008 (the pending queue), in number order.
CREATE INDEX stock_transfer_status_idx ON stock_transfer (tenant_id, status, number);
-- Foreign-key indexes.
CREATE INDEX stock_transfer_round_idx ON stock_transfer (tenant_id, current_round_id);
CREATE INDEX stock_transfer_product_idx ON stock_transfer (tenant_id, product_id);
CREATE INDEX stock_transfer_origin_idx ON stock_transfer (tenant_id, origin_branch_id);
CREATE INDEX stock_transfer_destination_idx ON stock_transfer (tenant_id, destination_branch_id);

-- BR-INV-005, for the owner too. A transfer is inserted PENDIENTE with its own first round, just submitted; only its status, value,
-- completion date and standard columns change; COMPLETADO needs the round approved and both movements written, RECHAZADO the
-- round rejected; a closed transfer stays closed.
CREATE FUNCTION stock_transfer_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
BEGIN
  SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'STOCK_TRANSFER' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'stock_transfer %: the round is not this transfer''s', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE' OR r.status <> 'OPEN' OR r.number <> 1
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT')
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT') THEN
      RAISE EXCEPTION 'stock_transfer %: a new transfer is PENDIENTE with its first round, just submitted', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.number <> OLD.number OR NEW.requested_on <> OLD.requested_on
     OR NEW.origin_branch_id <> OLD.origin_branch_id OR NEW.destination_branch_id <> OLD.destination_branch_id
     OR NEW.product_id <> OLD.product_id OR NEW.quantity <> OLD.quantity OR NEW.current_round_id <> OLD.current_round_id
     OR NEW.created_at <> OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'stock_transfer %: only the status, the value and the completion change', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'stock_transfer %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'PENDIENTE' THEN
    RAISE EXCEPTION 'stock_transfer %: a closed transfer stays closed', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'COMPLETADO' AND NOT (
       r.status = 'APPROVED'
       AND EXISTS (SELECT 1 FROM public.stock_movement
                    WHERE tenant_id = NEW.tenant_id AND document_type = 'STOCK_TRANSFER' AND document_id = NEW.id
                      AND kind = 'TRASPASO_SALIDA' AND branch_id = NEW.origin_branch_id AND quantity_out = NEW.quantity
                      AND value_out = NEW.value AND document_number = NEW.number AND product_id = NEW.product_id
                      AND movement_date = NEW.completed_on)
       AND EXISTS (SELECT 1 FROM public.stock_movement
                    WHERE tenant_id = NEW.tenant_id AND document_type = 'STOCK_TRANSFER' AND document_id = NEW.id
                      AND kind = 'TRASPASO_ENTRADA' AND branch_id = NEW.destination_branch_id AND quantity_in = NEW.quantity
                      AND value_in = NEW.value AND document_number = NEW.number AND product_id = NEW.product_id
                      AND movement_date = NEW.completed_on)) THEN
    RAISE EXCEPTION 'stock_transfer %: COMPLETADO only approved and with both movements', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'RECHAZADO' AND (r.status <> 'REJECTED' OR NEW.value IS NOT NULL) THEN
    RAISE EXCEPTION 'stock_transfer %: RECHAZADO only by a rejection', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'PENDIENTE' THEN
    RAISE EXCEPTION 'stock_transfer %: a change of a transfer closes it', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER stock_transfer_guard_tg BEFORE INSERT OR UPDATE ON stock_transfer
  FOR EACH ROW EXECUTE FUNCTION stock_transfer_guard();
CREATE TRIGGER stock_transfer_no_delete_tg BEFORE DELETE ON stock_transfer FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER stock_transfer_no_truncate_tg BEFORE TRUNCATE ON stock_transfer FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE stock_transfer ENABLE ROW LEVEL SECURITY;
ALTER TABLE stock_transfer FORCE ROW LEVEL SECURITY;
CREATE POLICY stock_transfer_isolation ON stock_transfer
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON stock_transfer TO bba_app;
GRANT INSERT (id, tenant_id, number, requested_on, origin_branch_id, destination_branch_id, product_id, quantity, status,
  current_round_id, created_at, created_by, updated_at, updated_by) ON stock_transfer TO bba_app;
GRANT UPDATE (status, value, completed_on, updated_at, updated_by, version) ON stock_transfer TO bba_app;

-- Plans (db-reviewer, 2026-11-21, as the owner under forced RLS in a rolled-back load: 2 000 products, 17 928 product and branch
-- pairs, 982 204 movements, one pair with 50 000; 20 000 transfers; ANALYZEd; warm): the product list's first page 0.80 ms
-- (product_code_uq, then one stock_balance_pkey probe per row), its low filter 2.6 ms; the stock page 0.23 ms and its total value
-- 5.2 ms; the kardex of the 50 000-row pair 0.03 ms and at the middle cursor 0.06 ms (a backward index scan); the inventory book's
-- first page 0.43 ms, a deep page 26 ms and its count and total 41 to 88 ms (one probe of stock_movement_book_idx per pair, date
-- first: a report, over the 60 ms budget at that size, recorded in UseCase-INV.md); the transfers list 0.29 ms, its pending queue
-- 0.06 ms; a document's movements 0.025 ms. 5 000 movements in one transaction: about 1.5 s with the two triggers.
