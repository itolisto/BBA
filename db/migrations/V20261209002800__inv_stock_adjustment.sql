-- The stock adjustments (slice 17-adj stage 2). Owning module: inventory. Implements: UC-INV-030..034 (the adjustments: list, page,
-- request, approval, rejection), UC-INV-003 (the kardex names an adjustment); BR-INV-030 (an adjustment, its reasons, its round),
-- BR-INV-031 (its posting), BR-INV-032 (internal consumption: the account is the one the request named), BR-INV-001, BR-INV-002,
-- BR-INV-009, BR-INV-012 (an adjustment's movement blocks a purchase void), BR-INV-015, BR-APR-002, BR-JRN-014, BR-NUM-002 (AJI).
--
-- 1. `stock_adjustment` (a request and its decision) and `stock_adjustment_line` (its lines). `stock_adjustment_line` has no
--    standard columns: the adjustment carries them (db/CLAUDE.md, "Tenancy and data types"). A line is written with its adjustment;
--    its value is set once (null to a value) while the adjustment is pending, by the approval that applies it, and never changes
--    after; it is never deleted.
-- 2. `stock_adjustment_guard` (the stock transfer's pattern, V20261121120100): an insert is PENDIENTE at version 1 with its own
--    first round, OPEN and just submitted by its recorder; the only change is PENDIENTE to APLICADO (the round APPROVED by the
--    updater) or RECHAZADO (the round REJECTED by the updater, with the same reason), the version up by one; a decided adjustment
--    never changes. The approval engine's own guards bar the requester from either step and refuse a VALIDATE on a one-step round.
--    `stock_adjustment_line_guard`: only `value`, only from null, only while the adjustment is PENDIENTE. Neither table is deleted
--    or truncated. There is no void (BR-INV-030): no state follows APLICADO.
-- 3. `stock_movement`: the kinds AJUSTE_ENTRADA (an inflow) and AJUSTE_SALIDA (an outflow) and the document type STOCK_ADJUSTMENT,
--    which names exactly those two. `stock_movement_kind_ck`, `stock_movement_document_type_ck` and
--    `stock_movement_document_kind_ck` are regenerated from their text of V20261208170100__inv_stock_opening, and
--    `stock_movement_kind_direction_ck` from its text of V20261125100200__inv_sale_kinds (12f did not touch it), each with the new
--    values only. `stock_movement_document_ck` is unchanged (an adjustment's movement names its document). `stock_movement_apply` is
--    unchanged: an AJUSTE_SALIDA takes its share of the branch's value at the average cost (BR-INV-001), never above the stock
--    (BR-INV-002), and an AJUSTE_ENTRADA its value_in, by the branches every outflow and inflow without a mirror already take; a
--    STOCK_ADJUSTMENT movement is not in the purchase void's "undone" list (no undo kind exists), so it blocks the void of an earlier
--    purchase (BR-INV-012), an opening load's line where it moved (BR-INV-021) and the load's void (BR-INV-022), as any movement.
--    A unique index holds one movement per adjustment and product (a product appears once in an adjustment).
-- 4. `stock_adjustment_agrees` (one adjustment as it stands at commit), run by the deferred constraint triggers on the adjustment
--    and on its entry (`journal_entry_stock_adjustment_tg`, the twenty-seventh trigger on a lower module's table, db/CLAUDE.md); a line
--    or a movement is checked on its own by `stock_adjustment_row_agrees` (12f's split: the whole check once per row grows with the
--    square of the lines). The whole check: the lines are exactly line_count, their directions the reason's (BR-INV-030); while
--    PENDIENTE or RECHAZADO no exit is valued and no movement names it; once APLICADO every line is valued, value_in and value_out
--    are the sums of the entries' and the exits' values, each line has exactly one movement of its kind (product, branch, applied_on,
--    quantity, value, number), and its entry (exactly when a value is above zero) is its own AJ, origin INVENTORY, its document date applied_on (13b's pattern),
--    its reference the number, POSTED: its first lines are the adjustment's lines of a value above zero, in line order, each on its
--    product's fixed inventory account (a debit for an entry, a credit for an exit), the rest the counterparts on the consumption
--    account (CONSUMO_INTERNO) or the account the role INVENTORY_ADJUSTMENT names now, at most one per business line; every line with
--    the adjustment's branch and cost centre and no project; and the entry balances within each business line, so each counterpart
--    is its business line's net difference (BR-INV-031). The business line of a product's line is the application's (the item's
--    effective one, or none when inactive, BR-DIM-002) and is not checked against the item here. An exit's value of 0 (a stock whose
--    average rounds to nothing) moves the stock and posts no line, as a sale's cost of 0 (V20261125100300__sal_sale).
-- 5. Isolation and grants.
-- 6. `product_guard`: an adjustment's line is history (BR-INV-010), as a transfer is, so a named product keeps its kind.
--
-- Renumbered at the merge onto main 737f2da3, after main's V20261209002400 (13b, T-PRICE, T-AR, 19b, 18c-d). None of them rewrote
-- product_guard (its live text V20261203100000), stock_movement_apply or the stock_movement checks restated above, so those texts
-- are still main's live ones. Since 13b the agreement compares the entry's document_date (BR-JRN-018); the adjustment posts on its
-- approval's business date, today, in a month that is always open, so its entry_date is the same day (BR-JRN-019: no void).
--
-- Not held by the database, the service's: the reason's extras naming a usable supplier, an account of family 6 that passes BR-INV-032
-- (the CHECK holds that one is named exactly for CONSUMO_INTERNO), an active branch, cost centre and products, the requester's and
-- approver's permissions, applied_on as the approval's business date.
--
-- Indexes, each for a named query: `(tenant_id, number)` unique, UC-INV-030's default sort; `(tenant_id, requested_on, id)` its date
-- sort; `(tenant_id, status, number)` its status filter (the pending queue); `(tenant_id, entry_id)` unique where set, the journal
-- side's lookup; `(tenant_id, current_round_id)` unique, the round's subject; the other foreign keys (branch, cost centre, supplier,
-- consumption account, product) each have theirs. A company records a few hundred adjustments a year, so no plan is attached; an
-- adjustment has at most 100 lines. The ALTERs of stock_movement take an ACCESS EXCLUSIVE lock until the migration commits; each
-- check is added NOT VALID and validated (every row passes the wider check; validation reads without RLS, so no FORCE is lifted).

-- 1 ---------------------------------------------------------------------------------------------------------------------------------
CREATE TABLE stock_adjustment (
  id                      uuid        PRIMARY KEY,
  tenant_id               uuid        NOT NULL REFERENCES tenant (id),
  number                  text        NOT NULL CONSTRAINT stock_adjustment_number_ck CHECK (number ~ '^AJI-[0-9]{4}-[0-9]{6,}$'),
  requested_on            date        NOT NULL,
  branch_id               uuid        NOT NULL,
  cost_center_id          uuid,
  reason                  text        NOT NULL CONSTRAINT stock_adjustment_reason_ck CHECK (reason IN (
                                        'REGALIA_PROVEEDOR', 'SOBRANTE_CONTEO', 'PRODUCTO_VENCIDO', 'PRODUCTO_DANADO', 'FALTANTE_CONTEO',
                                        'CAMBIO_PROVEEDOR', 'CONSUMO_INTERNO')),
  supplier_id             uuid,
  count_reference         text        CONSTRAINT stock_adjustment_count_reference_ck
                                        CHECK (btrim(count_reference) = count_reference AND char_length(count_reference) BETWEEN 1 AND 60
                                               AND count_reference !~ '[\x01-\x1f\x7f-\x9f]'),
  consumption_account_id  uuid,
  notes                   text        CONSTRAINT stock_adjustment_notes_ck
                                        CHECK (btrim(notes) = notes AND char_length(notes) BETWEEN 1 AND 500
                                               AND notes !~ '[\x01-\x1f\x7f-\x9f]'),
  line_count              integer     NOT NULL CONSTRAINT stock_adjustment_line_count_ck CHECK (line_count BETWEEN 1 AND 100),
  status                  text        NOT NULL DEFAULT 'PENDIENTE' CONSTRAINT stock_adjustment_status_ck
                                        CHECK (status IN ('PENDIENTE', 'APLICADO', 'RECHAZADO')),
  current_round_id        uuid        NOT NULL,
  applied_on              date,
  entry_id                uuid,
  value_in                bigint      CONSTRAINT stock_adjustment_value_in_ck CHECK (value_in BETWEEN 0 AND 9999999999999999),
  value_out               bigint      CONSTRAINT stock_adjustment_value_out_ck CHECK (value_out BETWEEN 0 AND 9999999999999999),
  rejection_reason        text        CONSTRAINT stock_adjustment_rejection_reason_ck
                                        CHECK (char_length(btrim(rejection_reason)) BETWEEN 1 AND 500),
  created_at              timestamptz NOT NULL DEFAULT now(),
  created_by              uuid,
  updated_at              timestamptz NOT NULL DEFAULT now(),
  updated_by              uuid,
  version                 bigint      NOT NULL DEFAULT 1,
  CONSTRAINT stock_adjustment_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT stock_adjustment_number_uq UNIQUE (tenant_id, number),
  CONSTRAINT stock_adjustment_round_uq UNIQUE (tenant_id, current_round_id),
  -- BR-NUM-002: the number's year is the request's.
  CONSTRAINT stock_adjustment_number_year_ck CHECK (
    CASE WHEN number ~ '^AJI-[0-9]{4}-' THEN substr(number, 5, 4)::integer = extract(year FROM requested_on)::integer ELSE false END),
  -- BR-INV-030: each reason's extra, and only its own.
  CONSTRAINT stock_adjustment_extras_ck CHECK (
    (supplier_id IS NOT NULL) = (reason IN ('REGALIA_PROVEEDOR', 'CAMBIO_PROVEEDOR'))
    AND (count_reference IS NOT NULL) = (reason IN ('SOBRANTE_CONTEO', 'FALTANTE_CONTEO'))
    AND (consumption_account_id IS NOT NULL) = (reason = 'CONSUMO_INTERNO')),
  -- The decision's columns follow the status; an applied adjustment has an entry exactly when a value is above zero.
  CONSTRAINT stock_adjustment_decision_ck CHECK (
    (status = 'PENDIENTE' AND applied_on IS NULL AND entry_id IS NULL AND value_in IS NULL AND value_out IS NULL
     AND rejection_reason IS NULL)
    OR (status = 'APLICADO' AND applied_on IS NOT NULL AND value_in IS NOT NULL AND value_out IS NOT NULL
        AND (entry_id IS NULL) = (value_in = 0 AND value_out = 0) AND rejection_reason IS NULL)
    OR (status = 'RECHAZADO' AND rejection_reason IS NOT NULL AND applied_on IS NULL AND entry_id IS NULL AND value_in IS NULL
        AND value_out IS NULL)),
  CONSTRAINT stock_adjustment_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT stock_adjustment_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT stock_adjustment_supplier_fk FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier (tenant_id, id),
  CONSTRAINT stock_adjustment_consumption_account_fk FOREIGN KEY (tenant_id, consumption_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT stock_adjustment_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT stock_adjustment_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

CREATE INDEX stock_adjustment_requested_idx ON stock_adjustment (tenant_id, requested_on, id);
CREATE INDEX stock_adjustment_status_idx ON stock_adjustment (tenant_id, status, number);
CREATE UNIQUE INDEX stock_adjustment_entry_uq ON stock_adjustment (tenant_id, entry_id) WHERE entry_id IS NOT NULL;
CREATE INDEX stock_adjustment_branch_idx ON stock_adjustment (tenant_id, branch_id);
CREATE INDEX stock_adjustment_cost_center_idx ON stock_adjustment (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX stock_adjustment_supplier_idx ON stock_adjustment (tenant_id, supplier_id) WHERE supplier_id IS NOT NULL;
CREATE INDEX stock_adjustment_consumption_account_idx ON stock_adjustment (tenant_id, consumption_account_id)
  WHERE consumption_account_id IS NOT NULL;

CREATE TABLE stock_adjustment_line (
  tenant_id      uuid    NOT NULL REFERENCES tenant (id),
  adjustment_id  uuid    NOT NULL,
  line_no        integer NOT NULL CONSTRAINT stock_adjustment_line_no_ck CHECK (line_no BETWEEN 1 AND 100),
  product_id     uuid    NOT NULL,
  direction      text    NOT NULL CONSTRAINT stock_adjustment_line_direction_ck CHECK (direction IN ('ENTRADA', 'SALIDA')),
  quantity       bigint  NOT NULL CONSTRAINT stock_adjustment_line_quantity_ck CHECK (quantity BETWEEN 1 AND 999999999999),
  -- An entry's value is above zero; an exit's is its share at the average cost, which may round to 0 (BR-INV-001).
  value          bigint  CONSTRAINT stock_adjustment_line_value_ck CHECK (
                           (direction = 'ENTRADA' AND value BETWEEN 1 AND 99999999999999)
                           OR (direction = 'SALIDA' AND value BETWEEN 0 AND 99999999999999)),
  CONSTRAINT stock_adjustment_line_pk PRIMARY KEY (tenant_id, adjustment_id, line_no),
  -- BR-INV-030: a product appears once in an adjustment.
  CONSTRAINT stock_adjustment_line_product_uq UNIQUE (tenant_id, adjustment_id, product_id),
  CONSTRAINT stock_adjustment_line_adjustment_fk FOREIGN KEY (tenant_id, adjustment_id)
    REFERENCES stock_adjustment (tenant_id, id),
  CONSTRAINT stock_adjustment_line_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);

CREATE INDEX stock_adjustment_line_product_idx ON stock_adjustment_line (tenant_id, product_id);

-- 2 ---------------------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION stock_adjustment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
BEGIN
  SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'STOCK_ADJUSTMENT' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'stock_adjustment %: the round is not this adjustment''s', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    -- BR-INV-030: a new adjustment is pending with its first round, just submitted by its recorder.
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR NEW.created_by IS NULL OR r.status <> 'OPEN' OR r.number <> 1
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT')
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                         AND actor_id = NEW.created_by) THEN
      RAISE EXCEPTION 'stock_adjustment %: a new adjustment is PENDIENTE at version 1 with its first round, just submitted by its recorder (BR-INV-030)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF (NEW.id, NEW.tenant_id, NEW.number, NEW.requested_on, NEW.branch_id, NEW.cost_center_id, NEW.reason, NEW.supplier_id,
      NEW.count_reference, NEW.consumption_account_id, NEW.notes, NEW.line_count, NEW.current_round_id, NEW.created_at,
      NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.number, OLD.requested_on, OLD.branch_id, OLD.cost_center_id, OLD.reason, OLD.supplier_id,
      OLD.count_reference, OLD.consumption_account_id, OLD.notes, OLD.line_count, OLD.current_round_id, OLD.created_at,
      OLD.created_by) THEN
    RAISE EXCEPTION 'stock_adjustment %: only the status and the decision''s columns change', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'stock_adjustment %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'PENDIENTE' OR NEW.status = 'PENDIENTE' THEN
    RAISE EXCEPTION 'stock_adjustment %: a change decides a pending adjustment, and a decided one never changes (BR-INV-030)',
      OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- The decision is the round's, taken by the updater (the engine's step guard has barred the requester, BR-APR-002).
  IF NEW.status = 'APLICADO' AND (r.status <> 'APPROVED' OR NOT EXISTS (
       SELECT 1 FROM public.approval_step
        WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'APPROVE'
          AND actor_id IS NOT DISTINCT FROM NEW.updated_by)) THEN
    RAISE EXCEPTION 'stock_adjustment %: APLICADO only with its round approved by the updater (BR-INV-030)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'RECHAZADO' AND (r.status <> 'REJECTED' OR NOT EXISTS (
       SELECT 1 FROM public.approval_step
        WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'REJECT'
          AND actor_id IS NOT DISTINCT FROM NEW.updated_by AND reason = NEW.rejection_reason)) THEN
    RAISE EXCEPTION 'stock_adjustment %: RECHAZADO only with its round rejected by the updater, with the same reason (BR-INV-030)',
      OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER stock_adjustment_guard_tg BEFORE INSERT OR UPDATE ON stock_adjustment
  FOR EACH ROW EXECUTE FUNCTION stock_adjustment_guard();
CREATE TRIGGER stock_adjustment_no_delete_tg BEFORE DELETE ON stock_adjustment FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER stock_adjustment_no_truncate_tg BEFORE TRUNCATE ON stock_adjustment
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- A line's value is set once, from null, while its adjustment is pending (the approval sets it before it decides the adjustment);
-- nothing else of a line changes, and a line is never deleted.
CREATE FUNCTION stock_adjustment_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'stock_adjustment_line: a line is never deleted (BR-INV-030)' USING ERRCODE = 'check_violation';
  END IF;
  IF (NEW.tenant_id, NEW.adjustment_id, NEW.line_no, NEW.product_id, NEW.direction, NEW.quantity)
     IS DISTINCT FROM (OLD.tenant_id, OLD.adjustment_id, OLD.line_no, OLD.product_id, OLD.direction, OLD.quantity)
     OR OLD.value IS NOT NULL OR NEW.value IS NULL
     OR NOT EXISTS (SELECT 1 FROM public.stock_adjustment a
                     WHERE a.tenant_id = NEW.tenant_id AND a.id = NEW.adjustment_id AND a.status = 'PENDIENTE') THEN
    RAISE EXCEPTION 'stock_adjustment_line: only a pending adjustment''s missing value is set, once (BR-INV-031)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER stock_adjustment_line_guard_tg BEFORE UPDATE OR DELETE ON stock_adjustment_line
  FOR EACH ROW EXECUTE FUNCTION stock_adjustment_line_guard();
CREATE TRIGGER stock_adjustment_line_no_truncate_tg BEFORE TRUNCATE ON stock_adjustment_line
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 3 ---------------------------------------------------------------------------------------------------------------------------------
ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_kind_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_kind_ck
  CHECK (kind IN ('APERTURA', 'TRASPASO_SALIDA', 'TRASPASO_ENTRADA', 'COMPRA', 'ANULACION_COMPRA', 'VENTA', 'ANULACION_VENTA',
                  'ANULACION_APERTURA', 'AJUSTE_ENTRADA', 'AJUSTE_SALIDA')) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_kind_ck;

-- Which kinds bring stock in (V20261125100200's list with AJUSTE_ENTRADA).
ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_kind_direction_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_kind_direction_ck
  CHECK ((kind IN ('APERTURA', 'TRASPASO_ENTRADA', 'COMPRA', 'ANULACION_VENTA', 'AJUSTE_ENTRADA')) = (quantity_in > 0)) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_kind_direction_ck;

ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_document_type_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_document_type_ck
  CHECK (document_type IN ('STOCK_TRANSFER', 'SUPPLIER_INVOICE', 'SALE', 'STOCK_OPENING', 'STOCK_ADJUSTMENT')) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_document_type_ck;

-- Each document type names its own kinds.
ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_document_kind_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_document_kind_ck CHECK (
  document_type IS NULL
  OR (document_type = 'STOCK_TRANSFER' AND kind IN ('TRASPASO_SALIDA', 'TRASPASO_ENTRADA'))
  OR (document_type = 'SUPPLIER_INVOICE' AND kind IN ('COMPRA', 'ANULACION_COMPRA'))
  OR (document_type = 'SALE' AND kind IN ('VENTA', 'ANULACION_VENTA'))
  OR (document_type = 'STOCK_OPENING' AND kind IN ('APERTURA', 'ANULACION_APERTURA'))
  OR (document_type = 'STOCK_ADJUSTMENT' AND kind IN ('AJUSTE_ENTRADA', 'AJUSTE_SALIDA'))
) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_document_kind_ck;

-- One movement per adjustment and product (a product appears once in an adjustment): the agreement's lookups, and the reason a
-- movement checked on its own cannot add to the counts the whole check proved.
CREATE UNIQUE INDEX stock_movement_adjustment_uq ON stock_movement (tenant_id, document_id, product_id)
  WHERE document_type = 'STOCK_ADJUSTMENT';

-- 4 ---------------------------------------------------------------------------------------------------------------------------------
-- The agreement of one adjustment with its lines, its movements and its entry, as they stand at commit (BR-INV-030, BR-INV-031,
-- BR-JRN-014).
CREATE FUNCTION stock_adjustment_agrees(p_tenant uuid, p_adjustment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a        record;
  counter  uuid;
  valued   integer;
BEGIN
  SELECT * INTO a FROM public.stock_adjustment WHERE tenant_id = p_tenant AND id = p_adjustment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'stock_adjustment %: a line, movement or entry of an adjustment needs its adjustment (BR-INV-030, BR-JRN-014)',
      p_adjustment USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.stock_adjustment_line l WHERE l.tenant_id = a.tenant_id AND l.adjustment_id = a.id)
       <> a.line_count
     OR (SELECT max(l.line_no) FROM public.stock_adjustment_line l WHERE l.tenant_id = a.tenant_id AND l.adjustment_id = a.id)
       <> a.line_count THEN
    RAISE EXCEPTION 'stock_adjustment %: its lines are numbered 1 to line_count (BR-INV-030)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-INV-030: the reason's directions; an exchange has both.
  IF EXISTS (SELECT 1 FROM public.stock_adjustment_line l
              WHERE l.tenant_id = a.tenant_id AND l.adjustment_id = a.id
                AND ((a.reason IN ('REGALIA_PROVEEDOR', 'SOBRANTE_CONTEO') AND l.direction <> 'ENTRADA')
                     OR (a.reason IN ('PRODUCTO_VENCIDO', 'PRODUCTO_DANADO', 'FALTANTE_CONTEO', 'CONSUMO_INTERNO')
                         AND l.direction <> 'SALIDA')))
     OR (a.reason = 'CAMBIO_PROVEEDOR' AND (
           NOT EXISTS (SELECT 1 FROM public.stock_adjustment_line l
                        WHERE l.tenant_id = a.tenant_id AND l.adjustment_id = a.id AND l.direction = 'ENTRADA')
           OR NOT EXISTS (SELECT 1 FROM public.stock_adjustment_line l
                           WHERE l.tenant_id = a.tenant_id AND l.adjustment_id = a.id AND l.direction = 'SALIDA'))) THEN
    RAISE EXCEPTION 'stock_adjustment %: its lines take the directions of its reason (BR-INV-030)', a.number
      USING ERRCODE = 'check_violation';
  END IF;

  IF a.status <> 'APLICADO' THEN
    -- Nothing moves, nothing posts and no exit is valued before the approval (BR-INV-030, BR-INV-031).
    IF EXISTS (SELECT 1 FROM public.stock_adjustment_line l
                WHERE l.tenant_id = a.tenant_id AND l.adjustment_id = a.id AND l.direction = 'SALIDA' AND l.value IS NOT NULL)
       OR EXISTS (SELECT 1 FROM public.stock_movement m
                   WHERE m.tenant_id = a.tenant_id AND m.document_type = 'STOCK_ADJUSTMENT' AND m.document_id = a.id)
       OR EXISTS (SELECT 1 FROM public.journal_entry e
                   WHERE e.tenant_id = a.tenant_id AND e.document_type = 'STOCK_ADJUSTMENT' AND e.document_id = a.id) THEN
      RAISE EXCEPTION 'stock_adjustment %: an adjustment not applied values no exit, moves no stock and posts no entry (BR-INV-031)',
        a.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;

  -- Applied: every line valued, the totals its sums.
  IF EXISTS (SELECT 1 FROM public.stock_adjustment_line l
              WHERE l.tenant_id = a.tenant_id AND l.adjustment_id = a.id AND l.value IS NULL)
     OR (SELECT COALESCE(sum(l.value) FILTER (WHERE l.direction = 'ENTRADA'), 0) FROM public.stock_adjustment_line l
          WHERE l.tenant_id = a.tenant_id AND l.adjustment_id = a.id) <> a.value_in
     OR (SELECT COALESCE(sum(l.value) FILTER (WHERE l.direction = 'SALIDA'), 0) FROM public.stock_adjustment_line l
          WHERE l.tenant_id = a.tenant_id AND l.adjustment_id = a.id) <> a.value_out THEN
    RAISE EXCEPTION 'stock_adjustment %: an applied adjustment values every line, and its totals are their sums (BR-INV-031)',
      a.number USING ERRCODE = 'check_violation';
  END IF;
  -- Each line moves once, as itself.
  IF (SELECT count(*) FROM public.stock_movement m
       WHERE m.tenant_id = a.tenant_id AND m.document_type = 'STOCK_ADJUSTMENT' AND m.document_id = a.id) <> a.line_count
     OR EXISTS (
       SELECT 1 FROM public.stock_adjustment_line l
        WHERE l.tenant_id = a.tenant_id AND l.adjustment_id = a.id
          AND NOT EXISTS (
            SELECT 1 FROM public.stock_movement m
             WHERE m.tenant_id = a.tenant_id AND m.document_type = 'STOCK_ADJUSTMENT' AND m.document_id = a.id
               AND m.product_id = l.product_id AND m.branch_id = a.branch_id AND m.movement_date = a.applied_on
               AND m.document_number = a.number
               AND ((l.direction = 'ENTRADA' AND m.kind = 'AJUSTE_ENTRADA' AND m.quantity_in = l.quantity AND m.value_in = l.value)
                    OR (l.direction = 'SALIDA' AND m.kind = 'AJUSTE_SALIDA' AND m.quantity_out = l.quantity
                        AND m.value_out = l.value)))) THEN
    RAISE EXCEPTION 'stock_adjustment %: each line moves once on the approval''s date, its kind, product, branch, quantity and value (BR-INV-031)',
      a.number USING ERRCODE = 'check_violation';
  END IF;

  -- The entry, exactly when a value is above zero (stock_adjustment_decision_ck); none names it otherwise.
  IF a.entry_id IS NULL THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = a.tenant_id AND e.document_type = 'STOCK_ADJUSTMENT' AND e.document_id = a.id) THEN
      RAISE EXCEPTION 'stock_adjustment %: an adjustment of no value posts no entry (BR-INV-031)', a.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = a.tenant_id AND e.id = a.entry_id AND e.origin = 'INVENTORY' AND e.type = 'AJ'
          AND e.document_type = 'STOCK_ADJUSTMENT' AND e.document_id = a.id AND e.document_purpose = 'MAIN'
          AND e.document_date = a.applied_on AND e.reference = a.number AND e.status = 'POSTED') THEN
    RAISE EXCEPTION 'stock_adjustment %: its entry is its own AJ entry of its approval''s date and number, posted (BR-INV-031, BR-JRN-014)',
      a.number USING ERRCODE = 'check_violation';
  END IF;
  -- The counterpart's account: the consumption account the request named, else the one the role names now (BR-INV-031).
  counter := CASE WHEN a.reason = 'CONSUMO_INTERNO' THEN a.consumption_account_id
                  ELSE (SELECT s.account_id FROM public.system_account s
                         WHERE s.tenant_id = a.tenant_id AND s.role = 'INVENTORY_ADJUSTMENT') END;
  SELECT count(*) INTO valued FROM public.stock_adjustment_line l
   WHERE l.tenant_id = a.tenant_id AND l.adjustment_id = a.id AND l.value > 0;
  IF EXISTS (
       WITH product_lines AS (
         SELECT row_number() OVER (ORDER BY l.line_no) AS entry_line, l.product_id, l.direction, l.value
           FROM public.stock_adjustment_line l
          WHERE l.tenant_id = a.tenant_id AND l.adjustment_id = a.id AND l.value > 0)
       SELECT 1 FROM public.journal_entry_line j
         LEFT JOIN product_lines p ON p.entry_line = j.line_no
        WHERE j.tenant_id = a.tenant_id AND j.entry_id = a.entry_id
          AND NOT (j.branch_id IS NOT DISTINCT FROM a.branch_id AND j.cost_center_id IS NOT DISTINCT FROM a.cost_center_id
                   AND j.project_id IS NULL
                   AND ((j.line_no <= valued AND p.entry_line IS NOT NULL
                         AND j.account_id IS NOT DISTINCT FROM public.product_inventory_account(a.tenant_id, p.product_id)
                         AND j.debit = CASE p.direction WHEN 'ENTRADA' THEN p.value ELSE 0 END
                         AND j.credit = CASE p.direction WHEN 'SALIDA' THEN p.value ELSE 0 END)
                        OR (j.line_no > valued AND j.account_id IS NOT DISTINCT FROM counter))))
     OR (SELECT count(*) FROM public.journal_entry_line j
          WHERE j.tenant_id = a.tenant_id AND j.entry_id = a.entry_id AND j.line_no <= valued) <> valued
     -- At most one counterpart per business line, and the entry balanced within each, so each counterpart is its business line's
     -- net difference and an exchange worth the same in a business line has none there (BR-INV-031).
     OR (SELECT count(*) - count(DISTINCT COALESCE(j.business_line_id, '00000000-0000-0000-0000-000000000000'::uuid))
           FROM public.journal_entry_line j
          WHERE j.tenant_id = a.tenant_id AND j.entry_id = a.entry_id AND j.line_no > valued) <> 0
     OR EXISTS (SELECT 1 FROM public.journal_entry_line j
                 WHERE j.tenant_id = a.tenant_id AND j.entry_id = a.entry_id
                 GROUP BY j.business_line_id HAVING sum(j.debit) <> sum(j.credit)) THEN
    RAISE EXCEPTION 'stock_adjustment %: its entry posts each valued line on its product''s fixed inventory account, then one counterpart per business line for its net on the consumption or the role''s account, with its branch and cost centre (BR-INV-031, BR-INV-015)',
      a.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- One line or one movement of an adjustment, on its own. The whole adjustment is checked by its own trigger, which fires on its insert
-- and on its decision, and by its entry's, which fires on the entry's insert and every change of its status, so every transaction
-- that requests or decides an adjustment checks it whole. A line or a movement written in any other transaction meets only:
--   - a line inserted: its adjustment exists and its number is 1 to line_count; the whole check at the adjustment's insert found
--     exactly line_count lines, and a line is never deleted, so a later line collides with the primary key;
--   - a line's value set: its adjustment is APLICADO at commit (the line guard allowed it only while PENDIENTE, so the decision
--     happened in this transaction, and that decision's whole check runs too);
--   - a movement: its adjustment is APLICADO and has a line of its product the movement agrees with (kind, branch, date, quantity,
--     value, number); stock_movement_adjustment_uq allows one per adjustment and product, so the count the whole check proved at the
--     approval cannot grow.
CREATE FUNCTION stock_adjustment_row_agrees(p_tenant uuid, p_adjustment uuid, p_line_no integer, p_movement uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a record;
  m record;
BEGIN
  SELECT * INTO a FROM public.stock_adjustment WHERE tenant_id = p_tenant AND id = p_adjustment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'stock_adjustment %: a line, movement or entry of an adjustment needs its adjustment (BR-INV-030, BR-JRN-014)',
      p_adjustment USING ERRCODE = 'check_violation';
  END IF;
  IF p_line_no IS NOT NULL THEN
    IF p_line_no NOT BETWEEN 1 AND a.line_count THEN
      RAISE EXCEPTION 'stock_adjustment %: its lines are numbered 1 to line_count (BR-INV-030)', a.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF p_movement IS NULL THEN
    -- A line's value set: only by the approval that applies the adjustment.
    IF a.status <> 'APLICADO' THEN
      RAISE EXCEPTION 'stock_adjustment %: a line''s value is set only by the approval that applies it (BR-INV-031)', a.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  SELECT * INTO m FROM public.stock_movement WHERE tenant_id = p_tenant AND id = p_movement;
  IF a.status <> 'APLICADO' OR NOT EXISTS (
       SELECT 1 FROM public.stock_adjustment_line l
        WHERE l.tenant_id = a.tenant_id AND l.adjustment_id = a.id AND l.product_id = m.product_id
          AND m.branch_id = a.branch_id AND m.movement_date = a.applied_on AND m.document_number = a.number
          AND ((l.direction = 'ENTRADA' AND m.kind = 'AJUSTE_ENTRADA' AND m.quantity_in = l.quantity AND m.value_in = l.value)
               OR (l.direction = 'SALIDA' AND m.kind = 'AJUSTE_SALIDA' AND m.quantity_out = l.quantity
                   AND m.value_out = l.value))) THEN
    RAISE EXCEPTION 'stock_adjustment %: each line moves once on the approval''s date, its kind, product, branch, quantity and value (BR-INV-031)',
      a.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- Each event is checked at commit against the rows as they stand then: the adjustment whole, a line or a movement on its own.
CREATE FUNCTION stock_adjustment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'stock_adjustment' THEN
    PERFORM public.stock_adjustment_agrees(NEW.tenant_id, NEW.id);
  ELSIF TG_TABLE_NAME = 'stock_adjustment_line' THEN
    IF TG_OP = 'INSERT' THEN
      PERFORM public.stock_adjustment_row_agrees(NEW.tenant_id, NEW.adjustment_id, NEW.line_no, NULL);
    ELSE
      PERFORM public.stock_adjustment_row_agrees(NEW.tenant_id, NEW.adjustment_id, NULL, NULL);
    END IF;
  ELSE
    PERFORM public.stock_adjustment_row_agrees(NEW.tenant_id, NEW.document_id, NULL, NEW.id);
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER stock_adjustment_check_tg
  AFTER INSERT OR UPDATE ON stock_adjustment DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION stock_adjustment_check();
CREATE CONSTRAINT TRIGGER stock_adjustment_line_check_tg
  AFTER INSERT OR UPDATE ON stock_adjustment_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION stock_adjustment_check();
CREATE CONSTRAINT TRIGGER stock_movement_stock_adjustment_tg
  AFTER INSERT ON stock_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'STOCK_ADJUSTMENT') EXECUTE FUNCTION stock_adjustment_check();

-- The journal's side: an entry naming an adjustment is that adjustment's entry, and agrees with it whenever it is inserted or changes
-- state (a void of the entry alone is refused at commit: an applied adjustment's entry stays POSTED, BR-INV-030, BR-JRN-014).
CREATE FUNCTION journal_entry_stock_adjustment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.stock_adjustment a
                  WHERE a.tenant_id = NEW.tenant_id AND a.id = NEW.document_id AND a.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a stock adjustment is that adjustment''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.stock_adjustment_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_stock_adjustment_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'STOCK_ADJUSTMENT') EXECUTE FUNCTION journal_entry_stock_adjustment_check();

-- Called by the trigger functions, which run as the application role.
GRANT EXECUTE ON FUNCTION stock_adjustment_agrees(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION stock_adjustment_row_agrees(uuid, uuid, integer, uuid) TO bba_app;

-- 5 ---------------------------------------------------------------------------------------------------------------------------------
ALTER TABLE stock_adjustment ENABLE ROW LEVEL SECURITY;
ALTER TABLE stock_adjustment FORCE ROW LEVEL SECURITY;
CREATE POLICY stock_adjustment_isolation ON stock_adjustment
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE stock_adjustment_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE stock_adjustment_line FORCE ROW LEVEL SECURITY;
CREATE POLICY stock_adjustment_line_isolation ON stock_adjustment_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON stock_adjustment TO bba_app;
GRANT INSERT (id, tenant_id, number, requested_on, branch_id, cost_center_id, reason, supplier_id, count_reference,
  consumption_account_id, notes, line_count, current_round_id, created_at, created_by, updated_at, updated_by)
  ON stock_adjustment TO bba_app;
GRANT UPDATE (status, applied_on, entry_id, value_in, value_out, rejection_reason, updated_at, updated_by, version)
  ON stock_adjustment TO bba_app;
GRANT SELECT, INSERT ON stock_adjustment_line TO bba_app;
GRANT UPDATE (value) ON stock_adjustment_line TO bba_app;

-- 6 ---------------------------------------------------------------------------------------------------------------------------------
-- BR-INV-010: an adjustment's line is history, as a transfer is, so an adjustment keeps its products' kind from its request on.
-- Regenerated (`CREATE OR REPLACE`, its trigger and grants kept) from the text of V20261203100000__inv_product_inventory_fixed, which
-- no later migration replaced, with the third source only; `stock_adjustment_line_product_idx` serves the probe.
CREATE OR REPLACE FUNCTION product_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code THEN
    RAISE EXCEPTION 'product %: id, tenant and code never change', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.kind <> OLD.kind THEN
    PERFORM 1 FROM public.product p WHERE p.tenant_id = OLD.tenant_id AND p.id = OLD.id FOR UPDATE;
  END IF;
  IF NEW.kind <> OLD.kind AND (
       EXISTS (SELECT 1 FROM public.stock_movement m WHERE m.tenant_id = OLD.tenant_id AND m.product_id = OLD.id)
       OR EXISTS (SELECT 1 FROM public.stock_transfer t WHERE t.tenant_id = OLD.tenant_id AND t.product_id = OLD.id)
       OR EXISTS (SELECT 1 FROM public.stock_adjustment_line l WHERE l.tenant_id = OLD.tenant_id AND l.product_id = OLD.id)) THEN
    RAISE EXCEPTION 'product %: a product with stock history keeps its kind (BR-INV-010)', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.inventory_account_id IS NOT NULL AND NEW.inventory_account_id IS DISTINCT FROM OLD.inventory_account_id
     AND EXISTS (SELECT 1 FROM public.stock_movement m WHERE m.tenant_id = OLD.tenant_id AND m.product_id = OLD.id) THEN
    RAISE EXCEPTION 'product %: its inventory account is fixed by its stock movements (BR-INV-015)', OLD.code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'product %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
