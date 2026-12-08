-- Margin pricing and the margin lights (track T-PRICE stage 1, V231 parity). Owning module: inventory.
-- Implements: UC-INV-024 and UC-INV-025 as revised (a price set by a margin on a cost: the method recorded, user answer 4-K c),
-- UC-INV-026 as revised (the method shown), UC-INV-023 as revised (the light), UC-INV-029 and UC-INV-040 (the light rules);
-- BR-INV-040 (a margin's price, its cost source), BR-INV-027 (the margin lights), BR-INV-025 as revised (the history names how a
-- price was set), BR-INV-028 (the last net purchase as a cost source; read from purchasing, nothing stored here).
--
-- 1. product_price_change gains how a price was set: `method` (`TYPED` or `MARGIN`; null on the rows written before, read as
--    `TYPED`), and for `MARGIN` the margin in basis points (`margin_bp`, 0 to 9 999), the cost source (`cost_source`, `AVERAGE` or
--    `LAST_PURCHASE`) and the cost the margin was taken on (`cost_basis`, cents per unit, 1 or more). One check binds the shape
--    (`product_price_change_method_ck`): the three are set exactly for `MARGIN` (each term null-safe: a check passes on null, so a
--    `MARGIN` row missing one would otherwise pass; db-reviewer 2026-12-08). The table stays append-only (its triggers are
--    unchanged); adding nullable columns rewrites nothing and fires no row trigger. The history guard
--    (`product_price_change_required`) is unchanged: it proves the row and its `after_prices`, the rest is the application's.
-- 2. margin_light_rule: one row per company (`node_id` null, the root) or per catalogue node, with the bands' thresholds
--    `start_bp` < `end_bp`, both 0 to 9 999 (BR-INV-027). No root row reads as 2 000 / 3 000 (V231 `inicio:2000, fin:3000`), the
--    `price_setting` pattern. Clearing a node's or the root's rule deletes its row ("Usar regla superior"); its history row is the
--    record. Unique (tenant_id, node_id) for the nodes, and a partial unique index for the one root row (nulls are distinct).
--    The database proves the record: the deferred `margin_light_rule_history_tg` refuses at commit a rule inserted, changed or
--    deleted without a history row of the same transaction for its node whose thresholds after are the rule as it then stands
--    (none once deleted), BR-INV-025's pattern (`product_price_change_required`). The owner (`bba_owner`: seeds, fixtures) is
--    exempt, as for the tiers.
-- 3. margin_light_rule_change: append-only (INSERT and SELECT only; no update, delete or truncate, for the owner too), one row per
--    change with the thresholds before and after (both null: none; after null: cleared), the reason, who and when.
--
-- Lock order (UC-INV-040): the rule's row FOR UPDATE (a first rule is inserted `ON CONFLICT DO NOTHING` and a lost race answers
-- 412); nothing else is locked: a node is never deleted (BR-INV-014), its foreign key holds it.
--
-- Standard columns: margin_light_rule carries the full set; margin_light_rule_change is a record written once (`changed_by`,
-- `changed_at`, the application's clock), as product_price_change.

-- ---- product_price_change: the method -----------------------------------------------------------------------------------------

ALTER TABLE product_price_change
  ADD COLUMN method      text   CONSTRAINT product_price_change_method_value_ck CHECK (method IN ('TYPED', 'MARGIN')),
  ADD COLUMN margin_bp   integer,
  ADD COLUMN cost_source text,
  ADD COLUMN cost_basis  bigint,
  ADD CONSTRAINT product_price_change_method_ck CHECK (
    CASE WHEN method = 'MARGIN'
      THEN coalesce(margin_bp BETWEEN 0 AND 9999, false) AND coalesce(cost_source IN ('AVERAGE', 'LAST_PURCHASE'), false)
           AND coalesce(cost_basis >= 1, false)
      ELSE margin_bp IS NULL AND cost_source IS NULL AND cost_basis IS NULL
    END);

GRANT INSERT (method, margin_bp, cost_source, cost_basis) ON product_price_change TO bba_app;

-- ---- margin_light_rule --------------------------------------------------------------------------------------------------------

CREATE TABLE margin_light_rule (
  id          uuid        PRIMARY KEY,
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  -- Null: the company's rule (the root); else the catalogue node whose items it covers (BR-INV-027).
  node_id     uuid,
  start_bp    integer     NOT NULL CONSTRAINT margin_light_rule_start_ck CHECK (start_bp BETWEEN 0 AND 9999),
  end_bp      integer     NOT NULL CONSTRAINT margin_light_rule_end_ck CHECK (end_bp BETWEEN 0 AND 9999),
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid        NOT NULL,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid        NOT NULL,
  version     bigint      NOT NULL DEFAULT 1,
  CONSTRAINT margin_light_rule_bands_ck CHECK (start_bp < end_bp),
  -- One rule per node; also the node's foreign key index (db/CLAUDE.md) and UC-INV-040's lookup.
  CONSTRAINT margin_light_rule_node_uq UNIQUE (tenant_id, node_id),
  CONSTRAINT margin_light_rule_node_fk FOREIGN KEY (tenant_id, node_id) REFERENCES item_class (tenant_id, id)
);

-- One root rule per company (UC-INV-040's lookup of `root`).
CREATE UNIQUE INDEX margin_light_rule_root_uq ON margin_light_rule (tenant_id) WHERE node_id IS NULL;

-- Inserted at version 1; id, tenant, node and creation never change; the version goes up by one (as price_setting).
CREATE FUNCTION margin_light_rule_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'margin_light_rule: a rule is inserted at version 1' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.node_id IS DISTINCT FROM OLD.node_id
     OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'margin_light_rule: id, tenant, node and creation never change' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'margin_light_rule: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER margin_light_rule_guard_tg BEFORE INSERT OR UPDATE ON margin_light_rule
  FOR EACH ROW EXECUTE FUNCTION margin_light_rule_guard();
CREATE TRIGGER margin_light_rule_no_truncate_tg BEFORE TRUNCATE ON margin_light_rule
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE margin_light_rule ENABLE ROW LEVEL SECURITY;
ALTER TABLE margin_light_rule FORCE ROW LEVEL SECURITY;
CREATE POLICY margin_light_rule_isolation ON margin_light_rule
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-INV-029 and the price list read the rules; UC-INV-040 inserts, changes (FOR UPDATE needs the UPDATE grant) and clears them.
GRANT SELECT, DELETE ON margin_light_rule TO bba_app;
GRANT INSERT (id, tenant_id, node_id, start_bp, end_bp, created_at, created_by, updated_at, updated_by) ON margin_light_rule TO bba_app;
GRANT UPDATE (start_bp, end_bp, updated_at, updated_by, version) ON margin_light_rule TO bba_app;

-- ---- margin_light_rule_change -------------------------------------------------------------------------------------------------

CREATE TABLE margin_light_rule_change (
  id               uuid        PRIMARY KEY,
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  -- Null: the root's rule.
  node_id          uuid,
  before_start_bp  integer,
  before_end_bp    integer,
  after_start_bp   integer,
  after_end_bp     integer,
  reason           text        NOT NULL CONSTRAINT margin_light_rule_change_reason_ck
                                 CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 5 AND 200
                                        AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  changed_by       uuid        NOT NULL,
  changed_at       timestamptz NOT NULL,
  -- Each side is a whole rule or none; a change changes something.
  CONSTRAINT margin_light_rule_change_before_ck
    CHECK ((before_start_bp IS NULL) = (before_end_bp IS NULL) AND (before_start_bp IS NULL OR before_start_bp < before_end_bp)),
  CONSTRAINT margin_light_rule_change_after_ck
    CHECK ((after_start_bp IS NULL) = (after_end_bp IS NULL) AND (after_start_bp IS NULL OR after_start_bp < after_end_bp)),
  CONSTRAINT margin_light_rule_change_changes_ck
    CHECK (before_start_bp IS DISTINCT FROM after_start_bp OR before_end_bp IS DISTINCT FROM after_end_bp),
  CONSTRAINT margin_light_rule_change_node_fk FOREIGN KEY (tenant_id, node_id) REFERENCES item_class (tenant_id, id)
);

-- UC-INV-029's history, newest first.
CREATE INDEX margin_light_rule_change_changed_idx ON margin_light_rule_change (tenant_id, changed_at DESC, id DESC);
-- The node's foreign key (partial: the root's rows carry none).
CREATE INDEX margin_light_rule_change_node_idx ON margin_light_rule_change (tenant_id, node_id) WHERE node_id IS NOT NULL;

CREATE FUNCTION margin_light_rule_change_refuse() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'margin_light_rule_change: a history row is never changed or deleted (BR-INV-027)' USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER margin_light_rule_change_append_only_tg BEFORE UPDATE OR DELETE ON margin_light_rule_change
  FOR EACH ROW EXECUTE FUNCTION margin_light_rule_change_refuse();
CREATE TRIGGER margin_light_rule_change_no_truncate_tg BEFORE TRUNCATE ON margin_light_rule_change
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE margin_light_rule_change ENABLE ROW LEVEL SECURITY;
ALTER TABLE margin_light_rule_change FORCE ROW LEVEL SECURITY;
CREATE POLICY margin_light_rule_change_isolation ON margin_light_rule_change
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON margin_light_rule_change TO bba_app;
GRANT INSERT (id, tenant_id, node_id, before_start_bp, before_end_bp, after_start_bp, after_end_bp, reason, changed_by, changed_at)
  ON margin_light_rule_change TO bba_app;

-- ---- the record proved at commit (BR-INV-027) ---------------------------------------------------------------------------------

CREATE FUNCTION margin_light_rule_change_required() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  tid uuid;
  nid uuid;
  s integer;
  e integer;
BEGIN
  IF current_user = 'bba_owner' THEN
    RETURN NULL;
  END IF;
  IF TG_OP = 'DELETE' THEN
    tid := OLD.tenant_id; nid := OLD.node_id;
  ELSE
    tid := NEW.tenant_id; nid := NEW.node_id;
  END IF;
  -- The rule as it stands at commit (none once deleted).
  SELECT r.start_bp, r.end_bp INTO s, e
    FROM public.margin_light_rule r WHERE r.tenant_id = tid AND r.node_id IS NOT DISTINCT FROM nid;
  IF NOT EXISTS (
       SELECT 1 FROM public.margin_light_rule_change c
       WHERE c.tenant_id = tid AND c.node_id IS NOT DISTINCT FROM nid AND c.xmin = pg_current_xact_id()::xid
         AND c.after_start_bp IS NOT DISTINCT FROM s AND c.after_end_bp IS NOT DISTINCT FROM e) THEN
    RAISE EXCEPTION 'margin_light_rule %: a rule changed without its history row (BR-INV-027)', coalesce(nid::text, 'root')
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER margin_light_rule_history_tg
  AFTER INSERT OR UPDATE OR DELETE ON margin_light_rule DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION margin_light_rule_change_required();
