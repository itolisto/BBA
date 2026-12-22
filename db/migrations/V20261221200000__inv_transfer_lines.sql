-- A stock transfer has one or more lines. Owning module: inventory. Implements: BR-INV-043 (UX audit decision UX-31), UC-INV-008..011
-- and UC-INV-044; refines BR-INV-005, whose statement stands.
--
-- 1. `stock_transfer_line` (tenant_id, transfer_id, line_no, product_id, quantity, value): the transfer's products, 1 to 100, a product
--    once (`stock_transfer_line_product_uq`, BR-INV-043), numbered 1 to `line_count`. The line's `value` is set once, from null, while
--    the transfer is PENDIENTE (the authorisation values each line before it completes the transfer), as the adjustment's line
--    (V20261209002800). A line is never deleted. It has none of the standard columns (`created_*`, `updated_*`, `version`): it is
--    written once with its transfer, which carries them, and only that one value is ever set.
-- 2. The backfill: every transfer recorded before this one becomes a transfer of one line (line 1: its product, its quantity, its
--    value when COMPLETADO). `stock_transfer` is under forced RLS and a migration binds no tenant (db/CLAUDE.md, "Tenancy"): FORCE is
--    lifted on it for the one statement and restored below; the new table gets its triggers and its RLS after the rows are in.
-- 3. `stock_transfer`'s `product_id` and `quantity` are kept but made NULLable, with a COMMENT, and written by nothing: the
--    application role's INSERT on them is revoked and the guard freezes them (they live on the lines now). Dropping them is
--    irreversible and waits for the user's approval (docs/backlog.md, B-058: with the columns go their foreign key and index).
--    `stock_transfer` also gains `line_count` (1 to 100, the proof that the lines are complete: a deferred trigger finds exactly
--    1..line_count at the insert's commit; a proof, not a counter, db/CLAUDE.md "Rules learned from the slices", 20d). Every existing row has one line.
-- 4. `stock_transfer_guard` is restated whole from V20261121120100 (its latest text): COMPLETADO needs the round approved, every line
--    valued, the transfer's value their sum, and for each line a TRASPASO_SALIDA at the origin and a TRASPASO_ENTRADA at the
--    destination of that quantity and value, dated `completed_on`, carrying the number (and no other movement of the transfer);
--    RECHAZADO needs every value null. `stock_movement_transfer_uq` keeps one movement per transfer, product and kind (it replaces `stock_movement_document_uq`).
-- 5. `stock_movement_document_check` (a transfer's movement exists only for its completed transfer) is restated whole from
--    V20261121120100 (its only text): the movement agrees with the transfer's line of its product, by `stock_transfer_line_pk`
--    and `stock_transfer_line_product_uq`.
-- 6. `product_guard` is restated whole from V20261209002800 (its latest text): the transfer source of BR-INV-010 reads
--    `stock_transfer_line` (`stock_transfer_line_product_idx`).
--
-- Reads: the lines by their primary key `(tenant_id, transfer_id, line_no)`; a product's lines by `stock_transfer_line_product_idx`.
-- No seed or demo data here: the seed 090 writes its transfer with its line.

-- 1 ---------------------------------------------------------------------------------------------------------------------------------
CREATE TABLE stock_transfer_line (
  tenant_id    uuid    NOT NULL REFERENCES tenant (id),
  transfer_id  uuid    NOT NULL,
  line_no      integer NOT NULL CONSTRAINT stock_transfer_line_no_ck CHECK (line_no BETWEEN 1 AND 100),
  product_id   uuid    NOT NULL,
  quantity     bigint  NOT NULL CONSTRAINT stock_transfer_line_quantity_ck CHECK (quantity BETWEEN 1 AND 999999999999),
  -- The value that moved, at the origin's average cost; set when the transfer is authorised (it may round to 0, BR-INV-001).
  value        bigint  CONSTRAINT stock_transfer_line_value_ck CHECK (value BETWEEN 0 AND 99999999999999),
  CONSTRAINT stock_transfer_line_pk PRIMARY KEY (tenant_id, transfer_id, line_no),
  -- BR-INV-043: a product appears once in a transfer.
  CONSTRAINT stock_transfer_line_product_uq UNIQUE (tenant_id, transfer_id, product_id),
  CONSTRAINT stock_transfer_line_transfer_fk FOREIGN KEY (tenant_id, transfer_id) REFERENCES stock_transfer (tenant_id, id),
  CONSTRAINT stock_transfer_line_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);

CREATE INDEX stock_transfer_line_product_idx ON stock_transfer_line (tenant_id, product_id);

-- 2 ---------------------------------------------------------------------------------------------------------------------------------
ALTER TABLE stock_transfer NO FORCE ROW LEVEL SECURITY;

INSERT INTO stock_transfer_line (tenant_id, transfer_id, line_no, product_id, quantity, value)
SELECT t.tenant_id, t.id, 1, t.product_id, t.quantity, t.value FROM stock_transfer t ORDER BY t.tenant_id, t.id;

-- 3 ---------------------------------------------------------------------------------------------------------------------------------
ALTER TABLE stock_transfer ADD COLUMN line_count integer NOT NULL DEFAULT 1
  CONSTRAINT stock_transfer_line_count_ck CHECK (line_count BETWEEN 1 AND 100);
ALTER TABLE stock_transfer ALTER COLUMN line_count DROP DEFAULT;
ALTER TABLE stock_transfer ALTER COLUMN product_id DROP NOT NULL;
ALTER TABLE stock_transfer ALTER COLUMN quantity DROP NOT NULL;
COMMENT ON COLUMN stock_transfer.product_id IS 'deprecated by UX-31, kept until the user approves the drop; written by nothing (the lines hold it)';
COMMENT ON COLUMN stock_transfer.quantity IS 'deprecated by UX-31, kept until the user approves the drop; written by nothing (the lines hold it)';
REVOKE INSERT (product_id, quantity) ON stock_transfer FROM bba_app;

ALTER TABLE stock_transfer FORCE ROW LEVEL SECURITY;

GRANT INSERT (line_count) ON stock_transfer TO bba_app;

-- The lines' own table: RLS and grants after the rows are in.
ALTER TABLE stock_transfer_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE stock_transfer_line FORCE ROW LEVEL SECURITY;
CREATE POLICY stock_transfer_line_isolation ON stock_transfer_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON stock_transfer_line TO bba_app;
GRANT INSERT (tenant_id, transfer_id, line_no, product_id, quantity) ON stock_transfer_line TO bba_app;
GRANT UPDATE (value) ON stock_transfer_line TO bba_app;

-- A line is inserted with its PENDIENTE transfer, in a slot it declared; its value is set once, while the transfer is PENDIENTE;
-- nothing else changes and a line is never deleted.
CREATE FUNCTION stock_transfer_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  t record;
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'stock_transfer_line: a line is never deleted (BR-INV-043)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT status, line_count, number INTO t FROM public.stock_transfer WHERE tenant_id = NEW.tenant_id AND id = NEW.transfer_id;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'stock_transfer_line: a line needs its transfer (BR-INV-043)' USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    IF t.status <> 'PENDIENTE' OR NEW.line_no > t.line_count OR NEW.value IS NOT NULL THEN
      RAISE EXCEPTION 'stock_transfer %: a line is written with its pending transfer, in a slot 1 to line_count, unvalued (BR-INV-043)',
        t.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (NEW.tenant_id, NEW.transfer_id, NEW.line_no, NEW.product_id, NEW.quantity)
     IS DISTINCT FROM (OLD.tenant_id, OLD.transfer_id, OLD.line_no, OLD.product_id, OLD.quantity)
     OR OLD.value IS NOT NULL OR NEW.value IS NULL OR t.status <> 'PENDIENTE' THEN
    RAISE EXCEPTION 'stock_transfer %: only a pending transfer''s missing line value is set, once (BR-INV-043)', t.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER stock_transfer_line_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON stock_transfer_line
  FOR EACH ROW EXECUTE FUNCTION stock_transfer_line_guard();
CREATE TRIGGER stock_transfer_line_no_truncate_tg BEFORE TRUNCATE ON stock_transfer_line
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- At the insert's commit the transfer has exactly its lines 1 to line_count (a later line has no free slot: the key is taken).
CREATE FUNCTION stock_transfer_lines_agree() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF (SELECT count(*) FROM public.stock_transfer_line l WHERE l.tenant_id = NEW.tenant_id AND l.transfer_id = NEW.id) <> NEW.line_count
     OR (SELECT max(l.line_no) FROM public.stock_transfer_line l WHERE l.tenant_id = NEW.tenant_id AND l.transfer_id = NEW.id)
        IS DISTINCT FROM NEW.line_count THEN
    RAISE EXCEPTION 'stock_transfer %: its lines are numbered 1 to line_count (BR-INV-043)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER stock_transfer_lines_agree_tg AFTER INSERT ON stock_transfer
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION stock_transfer_lines_agree();

-- One movement per transfer, product and kind (a product is once in a transfer): the agreement's count cannot grow. It replaces
-- `stock_movement_document_uq` (V20261121120100: one movement per transfer and kind), which a transfer of several lines breaks.
DROP INDEX stock_movement_document_uq;
CREATE UNIQUE INDEX stock_movement_transfer_uq ON stock_movement (tenant_id, document_id, product_id, kind)
  WHERE document_type = 'STOCK_TRANSFER';

-- 4 ---------------------------------------------------------------------------------------------------------------------------------
-- BR-INV-005 and BR-INV-043, for the owner too. A transfer is inserted PENDIENTE with its own first round, just submitted; only its
-- status, value, completion date and standard columns change; COMPLETADO needs the round approved, every line valued and both
-- movements of every line written, RECHAZADO the round rejected and no line valued; a closed transfer stays closed.
CREATE OR REPLACE FUNCTION stock_transfer_guard() RETURNS trigger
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
    IF NEW.status <> 'PENDIENTE' OR r.status <> 'OPEN' OR r.number <> 1 OR NEW.product_id IS NOT NULL OR NEW.quantity IS NOT NULL
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT')
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT') THEN
      RAISE EXCEPTION 'stock_transfer %: a new transfer is PENDIENTE with its first round, just submitted, with no deprecated column', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.number <> OLD.number OR NEW.requested_on <> OLD.requested_on
     OR NEW.origin_branch_id <> OLD.origin_branch_id OR NEW.destination_branch_id <> OLD.destination_branch_id
     OR NEW.line_count <> OLD.line_count OR NEW.current_round_id <> OLD.current_round_id
     OR NEW.product_id IS DISTINCT FROM OLD.product_id OR NEW.quantity IS DISTINCT FROM OLD.quantity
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
       -- Every line valued, the transfer's value their sum.
       AND NOT EXISTS (SELECT 1 FROM public.stock_transfer_line l
                        WHERE l.tenant_id = NEW.tenant_id AND l.transfer_id = NEW.id AND l.value IS NULL)
       AND NEW.value = (SELECT COALESCE(sum(l.value), 0) FROM public.stock_transfer_line l
                         WHERE l.tenant_id = NEW.tenant_id AND l.transfer_id = NEW.id)
       -- Two movements per line and no other.
       AND (SELECT count(*) FROM public.stock_movement m
             WHERE m.tenant_id = NEW.tenant_id AND m.document_type = 'STOCK_TRANSFER' AND m.document_id = NEW.id)
           = 2 * NEW.line_count
       AND NOT EXISTS (
             SELECT 1 FROM public.stock_transfer_line l
              WHERE l.tenant_id = NEW.tenant_id AND l.transfer_id = NEW.id
                AND NOT (
                  EXISTS (SELECT 1 FROM public.stock_movement m
                           WHERE m.tenant_id = NEW.tenant_id AND m.document_type = 'STOCK_TRANSFER' AND m.document_id = NEW.id
                             AND m.kind = 'TRASPASO_SALIDA' AND m.branch_id = NEW.origin_branch_id AND m.product_id = l.product_id
                             AND m.quantity_out = l.quantity AND m.value_out = l.value AND m.document_number = NEW.number
                             AND m.movement_date = NEW.completed_on)
                  AND EXISTS (SELECT 1 FROM public.stock_movement m
                               WHERE m.tenant_id = NEW.tenant_id AND m.document_type = 'STOCK_TRANSFER' AND m.document_id = NEW.id
                                 AND m.kind = 'TRASPASO_ENTRADA' AND m.branch_id = NEW.destination_branch_id
                                 AND m.product_id = l.product_id AND m.quantity_in = l.quantity AND m.value_in = l.value
                                 AND m.document_number = NEW.number AND m.movement_date = NEW.completed_on)))) THEN
    RAISE EXCEPTION 'stock_transfer %: COMPLETADO only approved, every line valued and both movements of every line written',
      OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'RECHAZADO' AND (
       r.status <> 'REJECTED' OR NEW.value IS NOT NULL
       OR EXISTS (SELECT 1 FROM public.stock_transfer_line l
                   WHERE l.tenant_id = NEW.tenant_id AND l.transfer_id = NEW.id AND l.value IS NOT NULL)) THEN
    RAISE EXCEPTION 'stock_transfer %: RECHAZADO only by a rejection', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'PENDIENTE' THEN
    RAISE EXCEPTION 'stock_transfer %: a change of a transfer closes it', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 5 ---------------------------------------------------------------------------------------------------------------------------------
-- BR-INV-005 the other way round: a transfer's movement exists only for its completed transfer, with its number, branch, date, and
-- the quantity and value of its line of that product (checked at commit, after the transfer is marked COMPLETADO).
CREATE OR REPLACE FUNCTION stock_movement_document_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (
       SELECT 1 FROM public.stock_transfer t
         JOIN public.stock_transfer_line l ON l.tenant_id = t.tenant_id AND l.transfer_id = t.id AND l.product_id = NEW.product_id
        WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.document_id AND t.status = 'COMPLETADO'
          AND t.number = NEW.document_number AND t.completed_on = NEW.movement_date
          AND ((NEW.kind = 'TRASPASO_SALIDA' AND t.origin_branch_id = NEW.branch_id AND l.quantity = NEW.quantity_out
                AND l.value = NEW.value_out)
            OR (NEW.kind = 'TRASPASO_ENTRADA' AND t.destination_branch_id = NEW.branch_id AND l.quantity = NEW.quantity_in
                AND l.value = NEW.value_in))) THEN
    RAISE EXCEPTION 'stock_movement: a transfer movement needs its completed transfer (BR-INV-005)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

-- 6 ---------------------------------------------------------------------------------------------------------------------------------
-- BR-INV-010: a transfer's line is history. Regenerated (`CREATE OR REPLACE`, its trigger and grants kept) from V20261209002800's text
-- with the transfer source read from the lines.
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
       OR EXISTS (SELECT 1 FROM public.stock_transfer_line t WHERE t.tenant_id = OLD.tenant_id AND t.product_id = OLD.id)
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
