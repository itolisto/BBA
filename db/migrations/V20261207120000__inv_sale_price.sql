-- Prices per branch, the price history and the pricing settings (slice 12d stage 1). Owning module: inventory.
-- Implements: UC-INV-023..028 and UC-INV-002/004/005 as revised; BR-INV-024 (the sale price at a branch: the branch price
-- replaces the tiers there), BR-INV-025 (every change of a base, tier or branch price leaves one history row, proved by the
-- database), BR-INV-026 (a price below the average cost is saved only when confirmed, and the row says so), BR-SAL-024 (the
-- associate rate, a company setting, 500 bp without a row), BR-INV-006 as revised (tiers change only through UC-INV-025).
--
-- product_branch_price  one row per product and branch; a composite foreign key to org's `branch`, so a branch that has a price is
--                       never deleted (BR-DIM-001's stance). Removing a price deletes its row; its history row is the record.
-- product_price_change  append-only (INSERT and SELECT only; no update, delete or truncate, for the owner too). `branch_id` null is
--                       a change of the base and tier prices. `before_prices` and `after_prices` are `[{fromQuantity, unitPrice}]`;
--                       a branch price is one tier from 0, and `[]` stands for "none" (a price removed, or none before). `reason`
--                       is required except on the row a product's creation writes (`branch_id` null, `before_prices` `[]`), whose
--                       first prices have no reason to give (UC-INV-004 as revised). `avg_cost` is the branch's average cost then
--                       (cents per unit, null without stock, and null on a base change, which may be checked at several branches:
--                       the audit event of UC-INV-025 keeps each branch's cost).
-- price_setting         one row per company, created by its first change (UC-INV-028), the `cash_setting` pattern: no row reads as
--                       500 bp at version 0.
--
-- The history guard (BR-INV-025) is a deferred constraint trigger on `product_price_tier` and `product_branch_price`, in the style
-- of `sale_entry_agrees`: at commit, a transaction that inserted, changed or deleted a product's tiers, or a branch price, must
-- also have inserted a history row for that product and branch (or base) whose `after_prices` are the prices as they stand at
-- commit (the tiers ascending, or the branch's one price, or `[]` once removed). It binds every role but the owner (`bba_owner`)
-- always, and the owner for a branch price; the owner's tiers are exempt (named, so a future role fails closed), because the demo seeds, the test fixtures and the backfills
-- create products with their tiers by plain SQL, in a transaction a later write (a first stock movement fixing the inventory
-- account) may already have taken past version 1 (db-reviewer, 2026-12-07). A history row with no reason (a product's creation,
-- `product_price_change_reason_required_ck`) is accepted only for a product this transaction inserted and has not changed since
-- (`product_price_change_creation`, before insert). Rows written inside a savepoint, or by a transaction of their own
-- (`REQUIRES_NEW`, `NESTED`), carry another xid and are not seen as this transaction's, so such a path fails at commit (closed):
-- the application uses none here. The guard proves the row exists and its `after_prices`; `before_prices`, `below_cost` and
-- `avg_cost` are the application's (BR-INV-025, BR-INV-026).
--
-- Lock order (UseCase-INV.md, UC-INV-024, UC-INV-025): the product FOR NO KEY UPDATE first (UC-INV-025 updates it; UC-INV-024
-- locks it), then the branch price row; the average cost is read from `stock_balance` without a lock (a figure of the moment; the
-- check runs only when a price is set, BR-INV-026). UC-INV-028 locks the company's setting row FOR UPDATE and nothing else.
--
-- Standard columns: product_branch_price and price_setting carry the full set. product_price_change is a record written once
-- (`changed_by`, `changed_at`, the application's clock), like `stock_movement`; no `version` or `updated_*`.

-- ---- product_branch_price ---------------------------------------------------------------------------------------------------

CREATE TABLE product_branch_price (
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  product_id  uuid        NOT NULL,
  branch_id   uuid        NOT NULL,
  -- Cents, IVA included (BR-INV-024); the bound of a tier price (`product_price_tier_price_ck`). A price of 0 is "no price": the
  -- row is removed instead.
  unit_price  bigint      NOT NULL CONSTRAINT product_branch_price_price_ck CHECK (unit_price BETWEEN 1 AND 99999999999),
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid        NOT NULL,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid        NOT NULL,
  version     bigint      NOT NULL DEFAULT 1,
  -- A product's prices at each branch (UC-INV-002, UC-SAL-003 through `Products.salePrices`); also the product's foreign key.
  PRIMARY KEY (tenant_id, product_id, branch_id),
  CONSTRAINT product_branch_price_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id),
  CONSTRAINT product_branch_price_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id)
);

-- The branch's foreign key (db/CLAUDE.md: every foreign key indexed); the price list (UC-INV-023) is driven from `product` and
-- probes this table by its primary key.
CREATE INDEX product_branch_price_branch_idx ON product_branch_price (tenant_id, branch_id, product_id);

-- Inserted at version 1; product, branch, tenant and creation never change; the version goes up by one.
CREATE FUNCTION product_branch_price_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'product_branch_price: a price is inserted at version 1' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.tenant_id <> OLD.tenant_id OR NEW.product_id <> OLD.product_id OR NEW.branch_id <> OLD.branch_id
     OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'product_branch_price: product, branch, tenant and creation never change' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'product_branch_price: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER product_branch_price_guard_tg BEFORE INSERT OR UPDATE ON product_branch_price
  FOR EACH ROW EXECUTE FUNCTION product_branch_price_guard();
CREATE TRIGGER product_branch_price_no_truncate_tg BEFORE TRUNCATE ON product_branch_price
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE product_branch_price ENABLE ROW LEVEL SECURITY;
ALTER TABLE product_branch_price FORCE ROW LEVEL SECURITY;
CREATE POLICY product_branch_price_isolation ON product_branch_price
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-INV-024 inserts, changes and removes a price; UC-INV-002, UC-INV-023 and the sale read them.
GRANT SELECT, DELETE ON product_branch_price TO bba_app;
GRANT INSERT (tenant_id, product_id, branch_id, unit_price, created_at, created_by, updated_at, updated_by)
  ON product_branch_price TO bba_app;
GRANT UPDATE (unit_price, updated_at, updated_by, version) ON product_branch_price TO bba_app;

-- ---- product_price_change ---------------------------------------------------------------------------------------------------

CREATE TABLE product_price_change (
  id             uuid        PRIMARY KEY,
  tenant_id      uuid        NOT NULL REFERENCES tenant (id),
  product_id     uuid        NOT NULL,
  -- Null: the base and tier prices (BR-INV-006); else the branch whose price changed (BR-INV-024).
  branch_id      uuid,
  before_prices  jsonb       NOT NULL CONSTRAINT product_price_change_before_ck CHECK (jsonb_typeof(before_prices) = 'array'),
  after_prices   jsonb       NOT NULL CONSTRAINT product_price_change_after_ck CHECK (jsonb_typeof(after_prices) = 'array'),
  reason         text        CONSTRAINT product_price_change_reason_ck
                               CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 5 AND 200
                                      AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  below_cost     boolean     NOT NULL DEFAULT false,
  -- Cents per unit at the branch when the price was set; null without stock there, and on a base change.
  avg_cost       bigint      CONSTRAINT product_price_change_avg_cost_ck CHECK (avg_cost >= 0),
  changed_by     uuid        NOT NULL,
  changed_at     timestamptz NOT NULL,
  -- Only a product's creation writes a row without a reason (its first base and tier prices).
  CONSTRAINT product_price_change_reason_required_ck
    CHECK (reason IS NOT NULL OR (branch_id IS NULL AND before_prices = '[]'::jsonb)),
  -- A branch price is one tier from 0, or none (BR-INV-024).
  CONSTRAINT product_price_change_branch_shape_ck
    CHECK (branch_id IS NULL OR (jsonb_array_length(before_prices) <= 1 AND jsonb_array_length(after_prices) <= 1)),
  CONSTRAINT product_price_change_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id),
  CONSTRAINT product_price_change_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id)
);

-- UC-INV-026 newest first, filtered by product (and the history guard's lookup of this transaction's row for a product and branch);
-- the product's foreign key.
CREATE INDEX product_price_change_product_idx ON product_price_change (tenant_id, product_id, changed_at DESC, id DESC);
-- UC-INV-026 newest first with no product filter, or by dates.
CREATE INDEX product_price_change_changed_idx ON product_price_change (tenant_id, changed_at DESC, id DESC);
-- UC-INV-026 filtered by branch; the branch's foreign key (partial: base changes carry none).
CREATE INDEX product_price_change_branch_idx ON product_price_change (tenant_id, branch_id, changed_at DESC, id DESC)
  WHERE branch_id IS NOT NULL;

CREATE FUNCTION product_price_change_refuse() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'product_price_change: a history row is never changed or deleted (BR-INV-025)' USING ERRCODE = 'check_violation';
END
$$;

-- A row with no reason is a product's creation (UC-INV-004): only for a product this very transaction inserted and has not
-- changed since (version 1, its xmin the current transaction's), so an existing product's history cannot gain one.
CREATE FUNCTION product_price_change_creation() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.reason IS NULL AND NOT EXISTS (
       SELECT 1 FROM public.product p
       WHERE p.tenant_id = NEW.tenant_id AND p.id = NEW.product_id AND p.version = 1 AND p.xmin = pg_current_xact_id()::xid) THEN
    RAISE EXCEPTION 'product %: a price change needs a reason, except at the product''s creation (BR-INV-024)', NEW.product_id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER product_price_change_creation_tg BEFORE INSERT ON product_price_change
  FOR EACH ROW EXECUTE FUNCTION product_price_change_creation();
CREATE TRIGGER product_price_change_append_only_tg BEFORE UPDATE OR DELETE ON product_price_change
  FOR EACH ROW EXECUTE FUNCTION product_price_change_refuse();
CREATE TRIGGER product_price_change_no_truncate_tg BEFORE TRUNCATE ON product_price_change
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE product_price_change ENABLE ROW LEVEL SECURITY;
ALTER TABLE product_price_change FORCE ROW LEVEL SECURITY;
CREATE POLICY product_price_change_isolation ON product_price_change
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON product_price_change TO bba_app;
GRANT INSERT (id, tenant_id, product_id, branch_id, before_prices, after_prices, reason, below_cost, avg_cost, changed_by,
  changed_at) ON product_price_change TO bba_app;

-- ---- the history guard (BR-INV-025) -----------------------------------------------------------------------------------------

CREATE FUNCTION product_price_change_required() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  tid uuid;
  pid uuid;
  bid uuid;
  wanted jsonb;
BEGIN
  -- A record's field is resolved only when its statement runs, so the branch is read only on the table that has one.
  IF TG_OP = 'DELETE' THEN
    tid := OLD.tenant_id; pid := OLD.product_id;
    IF TG_TABLE_NAME = 'product_branch_price' THEN bid := OLD.branch_id; END IF;
  ELSE
    tid := NEW.tenant_id; pid := NEW.product_id;
    IF TG_TABLE_NAME = 'product_branch_price' THEN bid := NEW.branch_id; END IF;
  END IF;
  -- The owner's tiers (seeds, fixtures, backfills): see the header.
  IF bid IS NULL AND current_user = 'bba_owner' THEN
    RETURN NULL;
  END IF;
  -- The prices as they stand now, at commit, in the history's shape.
  IF bid IS NULL THEN
    SELECT coalesce(jsonb_agg(jsonb_build_object('fromQuantity', t.from_quantity, 'unitPrice', t.unit_price)
                              ORDER BY t.from_quantity), '[]'::jsonb)
      INTO wanted
      FROM public.product_price_tier t WHERE t.tenant_id = tid AND t.product_id = pid;
  ELSE
    SELECT coalesce((SELECT jsonb_build_array(jsonb_build_object('fromQuantity', 0, 'unitPrice', b.unit_price))
                       FROM public.product_branch_price b
                      WHERE b.tenant_id = tid AND b.product_id = pid AND b.branch_id = bid), '[]'::jsonb)
      INTO wanted;
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.product_price_change c
       WHERE c.tenant_id = tid AND c.product_id = pid AND c.branch_id IS NOT DISTINCT FROM bid
         AND c.xmin = pg_current_xact_id()::xid AND c.after_prices = wanted) THEN
    RAISE EXCEPTION 'product %: a price changed without its history row (BR-INV-025)', pid USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER product_price_tier_history_tg
  AFTER INSERT OR UPDATE OR DELETE ON product_price_tier DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION product_price_change_required();
CREATE CONSTRAINT TRIGGER product_branch_price_history_tg
  AFTER INSERT OR UPDATE OR DELETE ON product_branch_price DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION product_price_change_required();

-- ---- price_setting ----------------------------------------------------------------------------------------------------------

CREATE TABLE price_setting (
  id                     uuid        PRIMARY KEY,
  tenant_id              uuid        NOT NULL REFERENCES tenant (id),
  -- Basis points of the associate discount (BR-SAL-024): 0 to 50 %. No row means 500 (5 %).
  associate_discount_bp  integer     NOT NULL CONSTRAINT price_setting_associate_ck CHECK (associate_discount_bp BETWEEN 0 AND 5000),
  created_at             timestamptz NOT NULL DEFAULT now(),
  created_by             uuid        NOT NULL,
  updated_at             timestamptz NOT NULL DEFAULT now(),
  updated_by             uuid        NOT NULL,
  version                bigint      NOT NULL DEFAULT 1,
  CONSTRAINT price_setting_tenant_key UNIQUE (tenant_id)
);

-- Inserted at version 1; a change raises the version by one and keeps the row's id, tenant and creation (as cash_setting).
CREATE FUNCTION price_setting_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'price_setting: a setting is inserted at version 1' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'price_setting: id, tenant and creation never change' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'price_setting: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER price_setting_guard_tg BEFORE INSERT OR UPDATE ON price_setting FOR EACH ROW EXECUTE FUNCTION price_setting_guard();
CREATE TRIGGER price_setting_no_delete_tg BEFORE DELETE ON price_setting FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER price_setting_no_truncate_tg BEFORE TRUNCATE ON price_setting FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE price_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE price_setting FORCE ROW LEVEL SECURITY;
CREATE POLICY price_setting_isolation ON price_setting
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-INV-027 and the price list read it; UC-INV-028 inserts the first row and changes it (FOR UPDATE needs the UPDATE grant);
-- the sale reads the rate (stage 3). Nothing deletes it.
GRANT SELECT ON price_setting TO bba_app;
GRANT INSERT (id, tenant_id, associate_discount_bp, created_at, created_by, updated_at, updated_by) ON price_setting TO bba_app;
GRANT UPDATE (associate_discount_bp, updated_at, updated_by, version) ON price_setting TO bba_app;
