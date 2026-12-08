-- Price batches (track T-PRICE stage 2, V231 parity: "Modificar precios"). Owning module: inventory.
-- Implements: UC-INV-042 (publish a batch), UC-INV-026 as revised (each history row's batch and its filter); UC-INV-041 (the
-- preview) stores nothing. BR-INV-040 (a batch is one list, the base or one branch, with one reason, all or none, numbered
-- `MP-YYYY-NNNNNN`), BR-INV-025 as revised (a history row names its batch), BR-NUM-002 as revised (the type `MP`; the counter's
-- type check `^[A-Z]{2,4}$` already admits it, so `number_sequence` is untouched).
--
-- 1. price_batch: one row per published batch, written once and never changed (INSERT and SELECT only; no update, delete or
--    truncate, for the owner too): its number, the list (`branch_id`, null for the base and tier prices), the reason, how many
--    lines and how many of them were confirmed below cost, who and when. The 500-line cap of a batch (user answer 4 (a),
--    2026-12-08) is the application's, not a check: a larger batch would be a job, not a wider check.
-- 2. product_price_change gains `batch_id` (null for a single change), a composite foreign key to the batch, and the index of
--    UC-INV-026's filter (also the foreign key's).
-- 3. The batch proved at commit (`price_batch_lines_tg`, deferred, on the batch's insert): it has exactly `line_count` history
--    rows, one per product, each written by this transaction, with the batch's list and reason, and `below_cost_count` of them
--    below cost. A history row enters only a batch its own transaction inserted (`product_price_change_batch_tg`, before insert;
--    the batch outside any savepoint, its xmin the top-level transaction's), so no later row changes a batch's count. Both apply
--    to the owner too: a batch is never seeded.
--
-- Lock order (UC-INV-042): the products `FOR NO KEY UPDATE` in id order, then the branch `FOR SHARE` (a branch batch), then each
-- line's branch price row `FOR UPDATE`; the number is taken last, after every check, so a refused batch takes none (BR-NUM-002).
--
-- Standard columns: price_batch is a record written once (`created_by`, `created_at`, the application's clock), as
-- product_price_change.
-- `line_count` and `below_cost_count` are written once and proved at commit, so they are not counters kept up to date
-- (db/COUNTERS.md has no row for them).

-- ---- price_batch --------------------------------------------------------------------------------------------------------------

CREATE TABLE price_batch (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  number            text        COLLATE "C" NOT NULL CONSTRAINT price_batch_number_ck CHECK (number ~ '^MP-[0-9]{4}-[0-9]{6,7}$'),
  -- Null: the base list (the products' base prices); else the branch whose prices the batch set.
  branch_id         uuid,
  reason            text        NOT NULL CONSTRAINT price_batch_reason_ck
                                  CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 5 AND 200
                                         AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  line_count        integer     NOT NULL CONSTRAINT price_batch_line_count_ck CHECK (line_count >= 1),
  below_cost_count  integer     NOT NULL,
  created_by        uuid        NOT NULL,
  created_at        timestamptz NOT NULL,
  CONSTRAINT price_batch_below_cost_ck CHECK (below_cost_count BETWEEN 0 AND line_count),
  -- UC-INV-026's filter by number, and the number's uniqueness (BR-NUM-002).
  CONSTRAINT price_batch_number_uq UNIQUE (tenant_id, number),
  -- The target of the history's composite foreign key.
  CONSTRAINT price_batch_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT price_batch_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id)
);

-- The branch's foreign key (partial: base batches carry none).
CREATE INDEX price_batch_branch_idx ON price_batch (tenant_id, branch_id) WHERE branch_id IS NOT NULL;

CREATE FUNCTION price_batch_refuse() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'price_batch: a batch is never changed or deleted (BR-INV-040)' USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER price_batch_append_only_tg BEFORE UPDATE OR DELETE ON price_batch
  FOR EACH ROW EXECUTE FUNCTION price_batch_refuse();
CREATE TRIGGER price_batch_no_truncate_tg BEFORE TRUNCATE ON price_batch
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE price_batch ENABLE ROW LEVEL SECURITY;
ALTER TABLE price_batch FORCE ROW LEVEL SECURITY;
CREATE POLICY price_batch_isolation ON price_batch
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON price_batch TO bba_app;
GRANT INSERT (id, tenant_id, number, branch_id, reason, line_count, below_cost_count, created_by, created_at)
  ON price_batch TO bba_app;

-- ---- product_price_change: the batch -------------------------------------------------------------------------------------------

ALTER TABLE product_price_change
  ADD COLUMN batch_id uuid,
  ADD CONSTRAINT product_price_change_batch_fk FOREIGN KEY (tenant_id, batch_id) REFERENCES price_batch (tenant_id, id);

-- UC-INV-026 filtered by batch number (after the number's lookup), newest first; the batch's foreign key and the commit check's
-- count (partial: single changes carry none).
CREATE INDEX product_price_change_batch_idx ON product_price_change (tenant_id, batch_id, changed_at DESC, id DESC)
  WHERE batch_id IS NOT NULL;

GRANT INSERT (batch_id) ON product_price_change TO bba_app;

-- A history row names only a batch its own transaction inserted, the batch outside any savepoint.
CREATE FUNCTION product_price_change_batch() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (
       SELECT 1 FROM public.price_batch b
       WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.batch_id AND b.xmin = pg_current_xact_id()::xid) THEN
    RAISE EXCEPTION 'product_price_change: a row joins only a batch of its own transaction (BR-INV-040)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER product_price_change_batch_tg BEFORE INSERT ON product_price_change
  FOR EACH ROW WHEN (NEW.batch_id IS NOT NULL) EXECUTE FUNCTION product_price_change_batch();

-- ---- the batch proved at commit (BR-INV-040) ----------------------------------------------------------------------------------

CREATE FUNCTION price_batch_lines() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n integer;
  products integer;
  below integer;
  stray integer;
BEGIN
  SELECT count(*), count(DISTINCT c.product_id), count(*) FILTER (WHERE c.below_cost),
         count(*) FILTER (WHERE c.xmin <> pg_current_xact_id()::xid OR c.branch_id IS DISTINCT FROM NEW.branch_id
                                OR c.reason IS DISTINCT FROM NEW.reason OR c.changed_by IS DISTINCT FROM NEW.created_by
                                OR c.changed_at IS DISTINCT FROM NEW.created_at)
    INTO n, products, below, stray
    FROM public.product_price_change c
   WHERE c.tenant_id = NEW.tenant_id AND c.batch_id = NEW.id;
  IF n <> NEW.line_count OR products <> n OR below <> NEW.below_cost_count OR stray <> 0 THEN
    RAISE EXCEPTION 'price_batch %: % rows for % products, % below cost, % off the batch; it says % and % (BR-INV-040)',
      NEW.number, n, products, below, stray, NEW.line_count, NEW.below_cost_count USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER price_batch_lines_tg
  AFTER INSERT ON price_batch DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION price_batch_lines();
