-- The opening loads of stock (slice 12f; ADR-0016, amendment 4). Owning module: inventory. Implements: UC-INV-019..022 (the loads:
-- list, page, record, void), UC-INV-003 (the kardex names a load); BR-INV-021 (a load), BR-INV-022 (its void), BR-INV-001,
-- BR-INV-009, BR-INV-012 (an opening still blocks a purchase void), BR-INV-015 (the entry debits each product's fixed account),
-- BR-APR-007 (another person voids), BR-JRN-014, BR-NUM-002 (INI).
--
-- 1. `stock_opening` (a load) and `stock_opening_line` (its lines, written once). `stock_opening_line` has no standard columns: the
--    load carries them, and a line is never updated (db/CLAUDE.md, "Tenancy and data types").
-- 2. `stock_opening_guard`: an insert is CONTABILIZADA at version 1 with its entry and no void; the only change is to ANULADA, by
--    another person than its recorder, with the void's columns, the version up by one; nothing else changes. A line is never
--    updated or deleted. Neither table is deleted or truncated.
-- 3. `stock_movement`: the kind ANULACION_APERTURA (an outflow) and the document type STOCK_OPENING, which names exactly APERTURA and
--    ANULACION_APERTURA. `stock_movement_document_ck` (its text of V20261121120100__inv_stock) loses "only an opening has no
--    document": an APERTURA names a load or nothing, every other kind its document. `stock_movement_kind_ck`,
--    `stock_movement_document_type_ck` and `stock_movement_document_kind_ck` are regenerated from their text of
--    V20261125100200__inv_sale_kinds, live until now, with the new values. `stock_movement_kind_direction_ck` is unchanged (an
--    ANULACION_APERTURA is an outflow, so it is not in the inflow list). A unique index holds one movement of each kind per load,
--    product (a product appears once in a load) and serves the lookups below.
-- 4. `stock_movement_apply`: the definition of V20261125100200 with three changes, nothing else:
--    - the application role writes an APERTURA only with its load (the demo seeds, written by the owner, keep theirs with no
--      document);
--    - an APERTURA of STOCK_OPENING is refused while its product has, at its branch, any movement other than the APERTURA and
--      ANULACION_APERTURA of a voided load (BR-INV-021's guard behind the service's check; it runs under the product's lock the
--      trigger already takes);
--    - an ANULACION_APERTURA mirrors its load's APERTURA of its product and branch, which must be the last movement there (BR-INV-022),
--      with its quantity, and takes its value_in as value_out (the application has no grant on value_out).
--    The ANULACION_COMPRA branch is unchanged: a STOCK_OPENING movement, live or voided, is not in its "undone" list, so an opening
--    still blocks a purchase void (BR-INV-012). None can follow a COMPRA at a product and branch anyway: a load is refused there.
-- 5. `stock_opening_agrees` (one load as it stands at commit), run by the deferred constraint triggers on the load and on its
--    entry (`journal_entry_stock_opening_tg`, the twenty-third trigger on a lower module's table, db/CLAUDE.md); a line and a
--    movement are checked on their own by `stock_opening_row_agrees` (why that suffices: its comment). The whole check: the lines
--    are exactly line_count and sum to total; the entry is the load's own, AP, origin INVENTORY, dated cut_date, its
--    reference the load's number, line n debiting line n's product's fixed inventory account for its value, its last line crediting
--    counter_account_id for the total, every line with the load's branch and cost centre and no project, POSTED while CONTABILIZADA and VOIDED once
--    ANULADA; each line has exactly one APERTURA of its load (product, branch, cut date, quantity, value, number) and, only once
--    ANULADA, one ANULACION_APERTURA of the same quantity and value dated the cut date. The business line of a debit is the
--    application's (the item's effective one, or none when inactive, BR-DIM-002) and is not checked here. Neither the counter
--    account's nature (equity, no role, no bank account's) nor the cut date against today is held by the database: the service
--    checks them, and the ledger checks the account is an active posting one at the posting (gap, as the 19a assets').
-- 6. Isolation and grants.
--
-- Indexes, each for a named query: `stock_opening (tenant_id, cut_date DESC, number DESC)` the list's default sort (UC-INV-019);
-- `(tenant_id, number)` unique; `(tenant_id, entry_id)` unique, the journal side's lookup; `(tenant_id, branch_id)`, the branch
-- filter and its foreign key; the other foreign keys (cost centre, counter account, product) each have theirs. A company records a
-- few dozen loads once, so no plan is attached. The size that matters is a load's: a load of 499 lines (the most) records in about
-- 2.4 s in the test container, its commit's checks included (measured 2026-12-08 with a throwaway test; 18.9 s when every line and
-- movement ran the whole check, db-reviewer's finding), under bba_app's statement_timeout of 30 s. The new ALTERs of stock_movement take an ACCESS EXCLUSIVE lock until the migration
-- commits; each check is added NOT VALID and validated (every row passes the wider check; validation reads without RLS).

-- 1 ---------------------------------------------------------------------------------------------------------------------------------
CREATE TABLE stock_opening (
  id                  uuid        PRIMARY KEY,
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  number              text        NOT NULL CONSTRAINT stock_opening_number_ck CHECK (number ~ '^INI-[0-9]{4}-[0-9]{6,}$'),
  branch_id           uuid        NOT NULL,
  cost_center_id      uuid,
  cut_date            date        NOT NULL,
  counter_account_id  uuid        NOT NULL,
  total               bigint      NOT NULL CONSTRAINT stock_opening_total_ck CHECK (total BETWEEN 1 AND 99999999999999),
  line_count          integer     NOT NULL CONSTRAINT stock_opening_line_count_ck CHECK (line_count BETWEEN 1 AND 499),
  source              text        NOT NULL CONSTRAINT stock_opening_source_ck CHECK (source IN ('MANUAL', 'CSV')),
  status              text        NOT NULL DEFAULT 'CONTABILIZADA' CONSTRAINT stock_opening_status_ck
                                    CHECK (status IN ('CONTABILIZADA', 'ANULADA')),
  entry_id            uuid        NOT NULL,
  void_reason         text        CONSTRAINT stock_opening_void_reason_ck
                                    CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                           AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at           timestamptz,
  voided_by           uuid,
  created_at          timestamptz NOT NULL DEFAULT now(),
  created_by          uuid,
  updated_at          timestamptz NOT NULL DEFAULT now(),
  updated_by          uuid,
  version             bigint      NOT NULL DEFAULT 1,
  CONSTRAINT stock_opening_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT stock_opening_number_uq UNIQUE (tenant_id, number),
  CONSTRAINT stock_opening_entry_uq UNIQUE (tenant_id, entry_id),
  -- BR-NUM-002: the number's year is the cut date's.
  CONSTRAINT stock_opening_number_year_ck CHECK (
    CASE WHEN number ~ '^INI-[0-9]{4}-' THEN substr(number, 5, 4)::integer = extract(year FROM cut_date)::integer ELSE false END),
  CONSTRAINT stock_opening_void_ck CHECK (
    (status = 'CONTABILIZADA' AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADA' AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)),
  CONSTRAINT stock_opening_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT stock_opening_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT stock_opening_counter_account_fk FOREIGN KEY (tenant_id, counter_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT stock_opening_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

CREATE INDEX stock_opening_list_idx ON stock_opening (tenant_id, cut_date DESC, number DESC);
CREATE INDEX stock_opening_branch_idx ON stock_opening (tenant_id, branch_id);
CREATE INDEX stock_opening_cost_center_idx ON stock_opening (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX stock_opening_counter_account_idx ON stock_opening (tenant_id, counter_account_id);

CREATE TABLE stock_opening_line (
  tenant_id   uuid    NOT NULL REFERENCES tenant (id),
  opening_id  uuid    NOT NULL,
  line_no     integer NOT NULL CONSTRAINT stock_opening_line_no_ck CHECK (line_no BETWEEN 1 AND 499),
  product_id  uuid    NOT NULL,
  quantity    bigint  NOT NULL CONSTRAINT stock_opening_line_quantity_ck CHECK (quantity BETWEEN 1 AND 999999999999),
  value       bigint  NOT NULL CONSTRAINT stock_opening_line_value_ck CHECK (value BETWEEN 1 AND 99999999999999),
  CONSTRAINT stock_opening_line_pk PRIMARY KEY (tenant_id, opening_id, line_no),
  -- BR-INV-021: a product appears once in a load.
  CONSTRAINT stock_opening_line_product_uq UNIQUE (tenant_id, opening_id, product_id),
  CONSTRAINT stock_opening_line_opening_fk FOREIGN KEY (tenant_id, opening_id) REFERENCES stock_opening (tenant_id, id),
  CONSTRAINT stock_opening_line_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);

CREATE INDEX stock_opening_line_product_idx ON stock_opening_line (tenant_id, product_id);

-- 2 ---------------------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION stock_opening_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'CONTABILIZADA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'stock_opening: a load is inserted CONTABILIZADA at version 1 (BR-INV-021)' USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-007 below compares the voider with the recorder, so the recorder is always known.
    IF NEW.created_by IS NULL THEN
      RAISE EXCEPTION 'stock_opening: a load names who recorded it (BR-APR-007)' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status <> 'CONTABILIZADA' OR NEW.status <> 'ANULADA' THEN
    RAISE EXCEPTION 'stock_opening: the only change is CONTABILIZADA to ANULADA (BR-INV-022)' USING ERRCODE = 'check_violation';
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.number, NEW.branch_id, NEW.cost_center_id, NEW.cut_date, NEW.counter_account_id, NEW.total,
      NEW.line_count, NEW.source, NEW.entry_id, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.number, OLD.branch_id, OLD.cost_center_id, OLD.cut_date, OLD.counter_account_id, OLD.total,
      OLD.line_count, OLD.source, OLD.entry_id, OLD.created_at, OLD.created_by) THEN
    RAISE EXCEPTION 'stock_opening: a void changes only the state, its reason, who and when' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 OR NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_at IS DISTINCT FROM NEW.updated_at THEN
    RAISE EXCEPTION 'stock_opening: a void is recorded for its updater, the version up by one' USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded the load cannot void it (voided_by is set exactly when ANULADA, stock_opening_void_ck).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'stock_opening: whoever recorded it cannot void it (BR-APR-007)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER stock_opening_guard_tg BEFORE INSERT OR UPDATE ON stock_opening FOR EACH ROW EXECUTE FUNCTION stock_opening_guard();
CREATE TRIGGER stock_opening_no_delete_tg BEFORE DELETE ON stock_opening FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER stock_opening_no_truncate_tg BEFORE TRUNCATE ON stock_opening FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

CREATE FUNCTION stock_opening_line_frozen() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'stock_opening_line: a load''s line is written once with its load (BR-INV-021)' USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER stock_opening_line_frozen_tg BEFORE UPDATE OR DELETE ON stock_opening_line
  FOR EACH ROW EXECUTE FUNCTION stock_opening_line_frozen();
CREATE TRIGGER stock_opening_line_no_truncate_tg BEFORE TRUNCATE ON stock_opening_line
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 3 ---------------------------------------------------------------------------------------------------------------------------------
ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_kind_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_kind_ck
  CHECK (kind IN ('APERTURA', 'TRASPASO_SALIDA', 'TRASPASO_ENTRADA', 'COMPRA', 'ANULACION_COMPRA', 'VENTA', 'ANULACION_VENTA',
                  'ANULACION_APERTURA')) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_kind_ck;

ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_document_type_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_document_type_ck
  CHECK (document_type IN ('STOCK_TRANSFER', 'SUPPLIER_INVOICE', 'SALE', 'STOCK_OPENING')) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_document_type_ck;

-- A movement names its document, all three or none; only an APERTURA may have none (the owner's seeds: stock_movement_apply).
ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_document_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_document_ck CHECK (
  (document_type IS NULL) = (document_id IS NULL) AND (document_id IS NULL) = (document_number IS NULL)
  AND (document_type IS NOT NULL OR kind = 'APERTURA')) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_document_ck;

-- Each document type names its own kinds.
ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_document_kind_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_document_kind_ck CHECK (
  document_type IS NULL
  OR (document_type = 'STOCK_TRANSFER' AND kind IN ('TRASPASO_SALIDA', 'TRASPASO_ENTRADA'))
  OR (document_type = 'SUPPLIER_INVOICE' AND kind IN ('COMPRA', 'ANULACION_COMPRA'))
  OR (document_type = 'SALE' AND kind IN ('VENTA', 'ANULACION_VENTA'))
  OR (document_type = 'STOCK_OPENING' AND kind IN ('APERTURA', 'ANULACION_APERTURA'))
) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_document_kind_ck;

-- One APERTURA and at most one ANULACION_APERTURA per load and product (a product appears once in a load): the agreement's and the
-- trigger's lookups, and "a voided load's pair" in the branch-history guard.
CREATE UNIQUE INDEX stock_movement_opening_uq ON stock_movement (tenant_id, document_id, product_id, kind)
  WHERE document_type = 'STOCK_OPENING';

-- 4 ---------------------------------------------------------------------------------------------------------------------------------
-- The definition of V20261125100200 with the three changes of the header. Redefined in a versioned migration because a trigger
-- depends on it (db/CLAUDE.md, "Migrations"); CREATE OR REPLACE keeps its grants and its trigger.
CREATE OR REPLACE FUNCTION stock_movement_apply() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p_kind  text;
  b_q     bigint;
  b_v     bigint;
  b_seq   bigint;
  b_date  date;
  undone  bigint;
  first   bigint;
  c       record;
BEGIN
  -- BR-INV-021: the application writes an opening only as a line of an opening load; the owner's seeds keep theirs undocumented.
  IF NEW.kind = 'APERTURA' AND current_user = 'bba_app' AND NEW.document_type IS DISTINCT FROM 'STOCK_OPENING' THEN
    RAISE EXCEPTION 'stock_movement: the application writes an opening only with its load (BR-INV-021)'
      USING ERRCODE = 'check_violation';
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

  -- BR-INV-021: a load's line only where its product has no movement at the branch, a voided load's APERTURA and
  -- ANULACION_APERTURA aside (a load whose movement of the product there has its exit). Under the product's lock above.
  IF NEW.kind = 'APERTURA' AND NEW.document_type = 'STOCK_OPENING' AND EXISTS (
       SELECT 1 FROM public.stock_movement m
        WHERE m.tenant_id = NEW.tenant_id AND m.product_id = NEW.product_id AND m.branch_id = NEW.branch_id
          AND NOT (m.document_type IS NOT DISTINCT FROM 'STOCK_OPENING'
                   AND EXISTS (SELECT 1 FROM public.stock_movement x
                                WHERE x.tenant_id = m.tenant_id AND x.document_type = 'STOCK_OPENING'
                                  AND x.document_id = m.document_id AND x.product_id = m.product_id
                                  AND x.kind = 'ANULACION_APERTURA'))) THEN
    RAISE EXCEPTION 'stock_movement: an opening load''s line needs a product with no movement at the branch (BR-INV-021)'
      USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.quantity_out > 0 THEN
    IF NEW.quantity_out > b_q THEN
      RAISE EXCEPTION 'stock_movement: % out of % in stock (BR-INV-002)', NEW.quantity_out, b_q USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.kind = 'ANULACION_APERTURA' THEN
      -- BR-INV-022: the APERTURA of its load at the product and branch is the last movement there, and the exit takes out exactly
      -- its quantity and value, whatever the writer sent.
      SELECT kind, document_type, document_id, quantity_in, value_in INTO c FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND product_id = NEW.product_id AND branch_id = NEW.branch_id AND sequence = b_seq;
      IF NOT FOUND OR c.kind <> 'APERTURA' OR c.document_type IS DISTINCT FROM 'STOCK_OPENING'
         OR c.document_id IS DISTINCT FROM NEW.document_id OR c.quantity_in <> NEW.quantity_out THEN
        RAISE EXCEPTION 'stock_movement: an ANULACION_APERTURA mirrors its load''s APERTURA, the last movement there (BR-INV-022)'
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.value_out := c.value_in;
    ELSIF NEW.kind = 'ANULACION_COMPRA' THEN
      -- BR-INV-012: the COMPRA this exit mirrors is the latest of its invoice at the product and branch that no earlier exit of
      -- the invoice mirrors; after the invoice's first COMPRA there, only movements of the same invoice, or of a document whose
      -- movements there are all undone (a voided supplier invoice or a voided sale), may follow.
      SELECT count(*) INTO undone FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND document_type = 'SUPPLIER_INVOICE' AND document_id = NEW.document_id
         AND product_id = NEW.product_id AND branch_id = NEW.branch_id AND kind = 'ANULACION_COMPRA';
      SELECT sequence, quantity_in, value_in, balance_quantity, balance_value INTO c FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND document_type = 'SUPPLIER_INVOICE' AND document_id = NEW.document_id
         AND product_id = NEW.product_id AND branch_id = NEW.branch_id AND kind = 'COMPRA'
       ORDER BY sequence DESC OFFSET undone LIMIT 1;
      IF NOT FOUND OR c.quantity_in <> NEW.quantity_out THEN
        RAISE EXCEPTION 'stock_movement: an ANULACION_COMPRA mirrors its invoice''s latest COMPRA not yet undone (BR-INV-012)'
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.value_out := c.value_in;
      SELECT min(sequence) INTO first FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND document_type = 'SUPPLIER_INVOICE' AND document_id = NEW.document_id
         AND product_id = NEW.product_id AND branch_id = NEW.branch_id AND kind = 'COMPRA';
      IF EXISTS (SELECT 1 FROM public.stock_movement m
                  WHERE m.tenant_id = NEW.tenant_id AND m.product_id = NEW.product_id AND m.branch_id = NEW.branch_id
                    AND m.sequence > first
                    AND (m.document_type IS DISTINCT FROM 'SUPPLIER_INVOICE' OR m.document_id IS DISTINCT FROM NEW.document_id)
                    -- A document fully undone at the product and branch (as many movements of its undo kind as of the kind it
                    -- undoes) does not block. The undo pairs, one literal branch per document type so each partial index serves
                    -- its count: SUPPLIER_INVOICE COMPRA / ANULACION_COMPRA, SALE VENTA / ANULACION_VENTA (BR-INV-012 as widened
                    -- 2026-11-25). An opening (no document type, or since slice 12f a load's) and a transfer (no undo kind) still
                    -- block. IS NOT DISTINCT FROM: an opening's NULL type must not make the exception NULL (db-reviewer 2026-11-23,
                    -- B1).
                    AND NOT ((m.document_type IS NOT DISTINCT FROM 'SUPPLIER_INVOICE'
                              AND (SELECT count(*) FILTER (WHERE x.kind = 'COMPRA') = count(*) FILTER (WHERE x.kind = 'ANULACION_COMPRA')
                                     FROM public.stock_movement x
                                    WHERE x.tenant_id = m.tenant_id AND x.document_type = 'SUPPLIER_INVOICE'
                                      AND x.document_id = m.document_id AND x.product_id = m.product_id
                                      AND x.branch_id = m.branch_id))
                             OR (m.document_type IS NOT DISTINCT FROM 'SALE'
                                 AND (SELECT count(*) FILTER (WHERE x.kind = 'VENTA') = count(*) FILTER (WHERE x.kind = 'ANULACION_VENTA')
                                        FROM public.stock_movement x
                                       WHERE x.tenant_id = m.tenant_id AND x.document_type = 'SALE'
                                         AND x.document_id = m.document_id AND x.product_id = m.product_id
                                         AND x.branch_id = m.branch_id))))
         OR b_q - NEW.quantity_out <> c.balance_quantity - c.quantity_in
         OR b_v - NEW.value_out <> c.balance_value - c.value_in THEN
        RAISE EXCEPTION 'stock_movement: the stock moved since the purchase, so it is not undone (BR-INV-012)'
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      -- The whole value when the outflow empties the stock, otherwise its share at the average cost, half up, in exact numeric.
      NEW.value_out := CASE WHEN NEW.quantity_out = b_q THEN b_v
                            ELSE div(2 * b_v::numeric * NEW.quantity_out + b_q, 2 * b_q::numeric)::bigint END;
    END IF;
    NEW.balance_quantity := b_q - NEW.quantity_out;
    NEW.balance_value := b_v - NEW.value_out;
  ELSE
    IF NEW.kind = 'ANULACION_VENTA' THEN
      -- BR-INV-013: the VENTA this return mirrors is the latest of its sale at the product and branch that no earlier return of
      -- the sale mirrors (so two lines of one product come back in the reverse order of their exits); the return has that
      -- VENTA's quantity and takes its value as value_in, whatever the writer sent: the application cannot choose it.
      SELECT count(*) INTO undone FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND document_type = 'SALE' AND document_id = NEW.document_id
         AND product_id = NEW.product_id AND branch_id = NEW.branch_id AND kind = 'ANULACION_VENTA';
      SELECT sequence, quantity_out, value_out INTO c FROM public.stock_movement
       WHERE tenant_id = NEW.tenant_id AND document_type = 'SALE' AND document_id = NEW.document_id
         AND product_id = NEW.product_id AND branch_id = NEW.branch_id AND kind = 'VENTA'
       ORDER BY sequence DESC OFFSET undone LIMIT 1;
      IF NOT FOUND OR c.quantity_out <> NEW.quantity_in THEN
        RAISE EXCEPTION 'stock_movement: an ANULACION_VENTA mirrors its sale''s latest VENTA not yet returned (BR-INV-013)'
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.value_in := c.value_out;
    END IF;
    NEW.value_out := 0;
    NEW.balance_quantity := b_q + NEW.quantity_in;
    NEW.balance_value := b_v + NEW.value_in;
  END IF;
  NEW.sequence := b_seq + 1;
  RETURN NEW;
END
$$;

-- 5 ---------------------------------------------------------------------------------------------------------------------------------
-- The agreement of one load with its lines, its entry and its movements, as they stand at commit (BR-INV-021, BR-INV-022, BR-JRN-014).
CREATE FUNCTION stock_opening_agrees(p_tenant uuid, p_opening uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  o record;
BEGIN
  SELECT * INTO o FROM public.stock_opening WHERE tenant_id = p_tenant AND id = p_opening;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'stock_opening %: a load''s line, movement or entry needs its load (BR-INV-021, BR-JRN-014)', p_opening
      USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.stock_opening_line l WHERE l.tenant_id = o.tenant_id AND l.opening_id = o.id) <> o.line_count
     OR (SELECT COALESCE(sum(l.value), 0) FROM public.stock_opening_line l
          WHERE l.tenant_id = o.tenant_id AND l.opening_id = o.id) <> o.total
     OR (SELECT max(l.line_no) FROM public.stock_opening_line l WHERE l.tenant_id = o.tenant_id AND l.opening_id = o.id)
        <> o.line_count THEN
    RAISE EXCEPTION 'stock_opening %: its lines are numbered 1 to line_count and sum to its total (BR-INV-021)', o.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = o.tenant_id AND e.id = o.entry_id AND e.origin = 'INVENTORY' AND e.type = 'AP'
          AND e.document_type = 'STOCK_OPENING' AND e.document_id = o.id AND e.document_purpose = 'MAIN'
          AND e.entry_date = o.cut_date AND e.total = o.total AND e.reference = o.number AND e.line_count = o.line_count + 1
          AND e.status = CASE o.status WHEN 'CONTABILIZADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'stock_opening %: its entry must be its own AP entry of its cut date, total and number, posted while live and voided once annulled (BR-INV-021, BR-JRN-014)',
      o.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line j WHERE j.tenant_id = o.tenant_id AND j.entry_id = o.entry_id)
       <> o.line_count + 1
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line j
         LEFT JOIN public.stock_opening_line l ON l.tenant_id = o.tenant_id AND l.opening_id = o.id AND l.line_no = j.line_no
        WHERE j.tenant_id = o.tenant_id AND j.entry_id = o.entry_id
          AND NOT (j.branch_id = o.branch_id AND j.cost_center_id IS NOT DISTINCT FROM o.cost_center_id AND j.project_id IS NULL
                   AND ((j.line_no <= o.line_count AND l.line_no IS NOT NULL
                         AND j.account_id IS NOT DISTINCT FROM public.product_inventory_account(o.tenant_id, l.product_id)
                         AND j.debit = l.value AND j.credit = 0)
                        OR (j.line_no = o.line_count + 1 AND j.account_id = o.counter_account_id
                            AND j.credit = o.total AND j.debit = 0)))) THEN
    RAISE EXCEPTION 'stock_opening %: its entry debits each line''s value on its product''s fixed inventory account and credits the total on its counter account last, with its branch and cost centre (BR-INV-021, BR-INV-015)',
      o.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.stock_movement m
       WHERE m.tenant_id = o.tenant_id AND m.document_type = 'STOCK_OPENING' AND m.document_id = o.id AND m.kind = 'APERTURA')
       <> o.line_count
     OR EXISTS (
       SELECT 1 FROM public.stock_opening_line l
        WHERE l.tenant_id = o.tenant_id AND l.opening_id = o.id
          AND NOT EXISTS (
            SELECT 1 FROM public.stock_movement m
             WHERE m.tenant_id = o.tenant_id AND m.document_type = 'STOCK_OPENING' AND m.document_id = o.id
               AND m.product_id = l.product_id AND m.kind = 'APERTURA' AND m.branch_id = o.branch_id
               AND m.movement_date = o.cut_date AND m.quantity_in = l.quantity AND m.value_in = l.value
               AND m.document_number = o.number)) THEN
    RAISE EXCEPTION 'stock_opening %: each line enters as one APERTURA of its product, branch, cut date, quantity and value (BR-INV-021)',
      o.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.stock_movement m
       WHERE m.tenant_id = o.tenant_id AND m.document_type = 'STOCK_OPENING' AND m.document_id = o.id
         AND m.kind = 'ANULACION_APERTURA')
       <> (CASE o.status WHEN 'ANULADA' THEN o.line_count ELSE 0 END)
     OR (o.status = 'ANULADA' AND EXISTS (
       SELECT 1 FROM public.stock_opening_line l
        WHERE l.tenant_id = o.tenant_id AND l.opening_id = o.id
          AND NOT EXISTS (
            SELECT 1 FROM public.stock_movement m
             WHERE m.tenant_id = o.tenant_id AND m.document_type = 'STOCK_OPENING' AND m.document_id = o.id
               AND m.product_id = l.product_id AND m.kind = 'ANULACION_APERTURA' AND m.branch_id = o.branch_id
               AND m.movement_date = o.cut_date AND m.quantity_out = l.quantity AND m.value_out = l.value
               AND m.document_number = o.number))) THEN
    RAISE EXCEPTION 'stock_opening %: a voided load, and only a voided one, takes each line out at its value on its cut date (BR-INV-022)',
      o.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- One line or one movement of a load, on its own (db-reviewer 2026-12-08: the whole-load check once per row made a 499-line load's
-- commit grow with the square of its lines, about 19 s). The whole load is checked by the load's own trigger, which fires on its
-- insert and on its void, and by its entry's, which fires on the entry's insert and every change of its status, so every
-- transaction that creates or voids a load checks it whole. A line or a movement written in any other transaction meets only:
--   - a line: its load exists and its number is 1 to line_count; the whole check at the load's insert found exactly line_count
--     lines, numbered 1 to line_count, and a line is never updated or deleted, so a later line collides with the primary key;
--   - a movement: its load exists, has a line of its product, and the movement agrees with that line, its branch, cut date and
--     number; an ANULACION_APERTURA only of a load ANULADA; stock_movement_opening_uq allows one of each kind per load and
--     product, so the counts the whole check proved at the insert and at the void cannot grow.
-- No per-transaction memo: SET CONSTRAINTS ... IMMEDIATE could make one skip a real check.
CREATE FUNCTION stock_opening_row_agrees(p_tenant uuid, p_opening uuid, p_line_no integer, p_movement uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  o record;
  m record;
BEGIN
  SELECT * INTO o FROM public.stock_opening WHERE tenant_id = p_tenant AND id = p_opening;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'stock_opening %: a load''s line, movement or entry needs its load (BR-INV-021, BR-JRN-014)', p_opening
      USING ERRCODE = 'check_violation';
  END IF;
  IF p_line_no IS NOT NULL THEN
    IF p_line_no NOT BETWEEN 1 AND o.line_count THEN
      RAISE EXCEPTION 'stock_opening %: its lines are numbered 1 to line_count and sum to its total (BR-INV-021)', o.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  SELECT * INTO m FROM public.stock_movement WHERE tenant_id = p_tenant AND id = p_movement;
  IF m.kind = 'APERTURA' THEN
    IF NOT EXISTS (
         SELECT 1 FROM public.stock_opening_line l
          WHERE l.tenant_id = o.tenant_id AND l.opening_id = o.id AND l.product_id = m.product_id
            AND m.branch_id = o.branch_id AND m.movement_date = o.cut_date AND m.quantity_in = l.quantity
            AND m.value_in = l.value AND m.document_number = o.number) THEN
      RAISE EXCEPTION 'stock_opening %: each line enters as one APERTURA of its product, branch, cut date, quantity and value (BR-INV-021)',
        o.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF o.status <> 'ANULADA' OR NOT EXISTS (
         SELECT 1 FROM public.stock_opening_line l
          WHERE l.tenant_id = o.tenant_id AND l.opening_id = o.id AND l.product_id = m.product_id
            AND m.branch_id = o.branch_id AND m.movement_date = o.cut_date AND m.quantity_out = l.quantity
            AND m.value_out = l.value AND m.document_number = o.number) THEN
    RAISE EXCEPTION 'stock_opening %: a voided load, and only a voided one, takes each line out at its value on its cut date (BR-INV-022)',
      o.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- Each event is checked at commit against the rows as they stand then: the load whole, a line or a movement on its own.
CREATE FUNCTION stock_opening_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'stock_opening' THEN
    PERFORM public.stock_opening_agrees(NEW.tenant_id, NEW.id);
  ELSIF TG_TABLE_NAME = 'stock_opening_line' THEN
    PERFORM public.stock_opening_row_agrees(NEW.tenant_id, NEW.opening_id, NEW.line_no, NULL);
  ELSE
    PERFORM public.stock_opening_row_agrees(NEW.tenant_id, NEW.document_id, NULL, NEW.id);
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER stock_opening_check_tg
  AFTER INSERT OR UPDATE ON stock_opening DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION stock_opening_check();
CREATE CONSTRAINT TRIGGER stock_opening_line_check_tg
  AFTER INSERT ON stock_opening_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION stock_opening_check();
CREATE CONSTRAINT TRIGGER stock_movement_stock_opening_tg
  AFTER INSERT ON stock_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'STOCK_OPENING') EXECUTE FUNCTION stock_opening_check();

-- The journal's side: an entry naming a load is that load's entry, and agrees with it whenever it is inserted or changes state (a
-- void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_stock_opening_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.stock_opening o
                  WHERE o.tenant_id = NEW.tenant_id AND o.id = NEW.document_id AND o.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of an opening load is that load''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.stock_opening_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_stock_opening_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'STOCK_OPENING') EXECUTE FUNCTION journal_entry_stock_opening_check();

-- Called by the trigger functions, which run as the application role.
GRANT EXECUTE ON FUNCTION stock_opening_agrees(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION stock_opening_row_agrees(uuid, uuid, integer, uuid) TO bba_app;

-- 6 ---------------------------------------------------------------------------------------------------------------------------------
ALTER TABLE stock_opening ENABLE ROW LEVEL SECURITY;
ALTER TABLE stock_opening FORCE ROW LEVEL SECURITY;
CREATE POLICY stock_opening_isolation ON stock_opening
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE stock_opening_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE stock_opening_line FORCE ROW LEVEL SECURITY;
CREATE POLICY stock_opening_line_isolation ON stock_opening_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON stock_opening TO bba_app;
GRANT INSERT (id, tenant_id, number, branch_id, cost_center_id, cut_date, counter_account_id, total, line_count, source, entry_id,
  created_at, created_by, updated_at, updated_by) ON stock_opening TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON stock_opening TO bba_app;
GRANT SELECT, INSERT ON stock_opening_line TO bba_app;
