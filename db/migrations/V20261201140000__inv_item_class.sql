-- The item catalogue: the classes, families and subfamilies a company classifies its products in, with the accounts and the
-- default business line their items inherit. Owning module: inventory. Implements: UC-INV-012..014 (slice 12a, stage 1);
-- BR-INV-014 (the catalogue: three levels, an immutable code, parent and level, nothing deleted, a node with active children
-- is not deactivated), BR-INV-015 (the accounts of a node: only their storage here; the nature checks are the service's and the
-- cross-module guards come with stage 3).
--
-- A node's `level` and `path` are set by the database from its parent and never change (the codes from the class down, joined
-- with '/': `AB/BEB`). The unique `(tenant_id, path)` is also the default sort of UC-INV-012 and makes a code unique among the
-- children of one parent. The parent is locked FOR SHARE by the insert trigger, so a concurrent deactivation of the parent waits
-- (it needs the row lock) and a concurrent insert under a parent being deactivated waits for it, then sees it inactive.
--
-- `product.class_id` (nullable, any level) is added here because UC-INV-012 counts the products on each node; the product's own
-- account columns, the grant of `class_id` and the replacement of `product_guard` are stage 2.
--
-- Standard columns: all present. Foreign keys to `account` and `business_line` follow `customer` (they include `tenant_id`).
-- No seed data here (db/seeds/).

CREATE TABLE item_class (
  id                    uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id             uuid        NOT NULL REFERENCES tenant (id),
  code                  text        COLLATE "C" NOT NULL CONSTRAINT item_class_code_ck CHECK (code ~ '^[A-Z0-9]{1,6}$'),
  name                  text        NOT NULL CONSTRAINT item_class_name_ck
                                      CHECK (btrim(name) = name AND char_length(name) BETWEEN 1 AND 100 AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  -- Set by item_class_insert_guard from the parent; 1 class, 2 family, 3 subfamily.
  level                 smallint    NOT NULL CONSTRAINT item_class_level_ck CHECK (level BETWEEN 1 AND 3),
  parent_id             uuid,
  path                  text        COLLATE "C" NOT NULL CONSTRAINT item_class_path_ck CHECK (path ~ '^[A-Z0-9]{1,6}(/[A-Z0-9]{1,6}){0,2}$'),
  active                boolean     NOT NULL DEFAULT true,
  inventory_account_id  uuid,
  sales_account_id      uuid,
  cost_account_id       uuid,
  business_line_id      uuid,
  created_at            timestamptz NOT NULL DEFAULT now(),
  created_by            uuid,
  updated_at            timestamptz NOT NULL DEFAULT now(),
  updated_by            uuid,
  version               bigint      NOT NULL DEFAULT 1,
  CONSTRAINT item_class_tenant_id_uq UNIQUE (tenant_id, id),
  -- The default sort of UC-INV-012, and the code unique among the nodes of one parent.
  CONSTRAINT item_class_path_uq UNIQUE (tenant_id, path),
  CONSTRAINT item_class_parent_fk FOREIGN KEY (tenant_id, parent_id) REFERENCES item_class (tenant_id, id),
  -- A class has no parent and every other node has one; the path has one code per level and ends with this node's.
  CONSTRAINT item_class_level_parent_ck CHECK ((level = 1) = (parent_id IS NULL)),
  CONSTRAINT item_class_path_level_ck CHECK (array_length(string_to_array(path, '/'), 1) = level AND split_part(path, '/', level) = code),
  CONSTRAINT item_class_inventory_account_fk FOREIGN KEY (tenant_id, inventory_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT item_class_sales_account_fk FOREIGN KEY (tenant_id, sales_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT item_class_cost_account_fk FOREIGN KEY (tenant_id, cost_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT item_class_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id)
);

-- The children of a node (UC-INV-012 `childCount` and `parentId`, UC-INV-014's deactivation check, the subtree of UC-INV-001).
CREATE INDEX item_class_parent_idx ON item_class (tenant_id, parent_id) WHERE parent_id IS NOT NULL;

-- The foreign keys' indexes (db/CLAUDE.md), partial because most nodes name none: "which nodes name this account or this
-- business line?", asked by a system role naming an account (UC-COA-007 E6, from stage 3) and by the stage 3 guard on `account`;
-- they also serve the foreign keys' own checks. The dimensions' in-use check (UC-DIM-004) relies on the foreign key and the
-- constraint-violation mapping, as for `customer`, not on a query of this table.
CREATE INDEX item_class_inventory_account_idx ON item_class (tenant_id, inventory_account_id) WHERE inventory_account_id IS NOT NULL;
CREATE INDEX item_class_sales_account_idx ON item_class (tenant_id, sales_account_id) WHERE sales_account_id IS NOT NULL;
CREATE INDEX item_class_cost_account_idx ON item_class (tenant_id, cost_account_id) WHERE cost_account_id IS NOT NULL;
CREATE INDEX item_class_business_line_idx ON item_class (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;

-- BR-INV-014: a node's level and path come from its parent, which must be active and above the third level; a node starts active.
CREATE FUNCTION item_class_insert_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p record;
BEGIN
  IF NOT NEW.active THEN
    RAISE EXCEPTION 'item_class %: a node starts active', NEW.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.parent_id IS NULL THEN
    NEW.level := 1;
    NEW.path := NEW.code;
  ELSE
    SELECT c.level, c.path, c.active INTO p
      FROM public.item_class c WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.parent_id FOR SHARE;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'item_class %: its parent does not exist', NEW.code USING ERRCODE = 'foreign_key_violation';
    END IF;
    IF p.level >= 3 THEN
      RAISE EXCEPTION 'item_class %: a subfamily has no child nodes', NEW.code USING ERRCODE = 'check_violation';
    END IF;
    IF NOT p.active THEN
      RAISE EXCEPTION 'item_class %: its parent is inactive', NEW.code USING ERRCODE = 'check_violation';
    END IF;
    NEW.level := p.level + 1;
    NEW.path := p.path || '/' || NEW.code;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER item_class_insert_guard_tg BEFORE INSERT ON item_class FOR EACH ROW EXECUTE FUNCTION item_class_insert_guard();

-- BR-INV-014: id, tenant, code, parent, level and path never change; the version goes up by one; a node with active children is
-- not deactivated; a node whose parent is inactive is not reactivated.
CREATE FUNCTION item_class_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  parent_active boolean;
BEGIN
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code OR NEW.parent_id IS DISTINCT FROM OLD.parent_id
     OR NEW.level <> OLD.level OR NEW.path <> OLD.path THEN
    RAISE EXCEPTION 'item_class %: id, tenant, code, parent, level and path never change', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'item_class %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.active AND NOT NEW.active AND EXISTS (
       SELECT 1 FROM public.item_class c WHERE c.tenant_id = OLD.tenant_id AND c.parent_id = OLD.id AND c.active) THEN
    RAISE EXCEPTION 'item_class %: it has active child nodes', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NOT OLD.active AND NEW.active AND NEW.parent_id IS NOT NULL THEN
    SELECT c.active INTO parent_active FROM public.item_class c WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.parent_id FOR SHARE;
    IF parent_active IS DISTINCT FROM true THEN
      RAISE EXCEPTION 'item_class %: its parent is inactive', OLD.code USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER item_class_guard_tg BEFORE UPDATE ON item_class FOR EACH ROW EXECUTE FUNCTION item_class_guard();
CREATE TRIGGER item_class_no_delete_tg BEFORE DELETE ON item_class FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER item_class_no_truncate_tg BEFORE TRUNCATE ON item_class FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE item_class ENABLE ROW LEVEL SECURITY;
ALTER TABLE item_class FORCE ROW LEVEL SECURITY;
CREATE POLICY item_class_isolation ON item_class
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- level and path are not insertable: the trigger sets them.
GRANT SELECT ON item_class TO bba_app;
GRANT INSERT (id, tenant_id, code, name, parent_id, active, inventory_account_id, sales_account_id, cost_account_id,
  business_line_id, created_at, created_by, updated_at, updated_by) ON item_class TO bba_app;
GRANT UPDATE (name, active, inventory_account_id, sales_account_id, cost_account_id, business_line_id, updated_at, updated_by,
  version) ON item_class TO bba_app;

-- ---- product.class_id ---------------------------------------------------------------------------------------------------------

-- A product sits on no node or on one node of any level (BR-INV-014). Nullable: every existing product has none.
ALTER TABLE product ADD COLUMN class_id uuid;
ALTER TABLE product ADD CONSTRAINT product_class_fk FOREIGN KEY (tenant_id, class_id) REFERENCES item_class (tenant_id, id);

-- The class filter of UC-INV-001 and the product count of each node of UC-INV-012.
CREATE INDEX product_class_idx ON product (tenant_id, class_id) WHERE class_id IS NOT NULL;

-- Plans (db-reviewer, 2026-12-01, a throwaway Postgres 18 with 322 nodes and 5,000 products, 3,020 of them on nodes). The list
-- of UC-INV-012 (a page of 201 rows: two LEFT JOINs to the parent and the grandparent on the unique (tenant_id, id), a top-N sort
-- on path and id, then two correlated COUNTs per listed row) ran in 2.0 ms and 3.9k buffer hits; `child_count` reads
-- item_class_parent_idx, `product_count` is an index-only scan of product_class_idx (about 0.006 ms per row); the total is a plain
-- count(*) of 0.05 ms; the row lock of a change (FOR NO KEY UPDATE OF c) 0.14 ms. The table is small by construction (tens to a few
-- hundred nodes per company), so no stored counter: UseCase-INV.md, UC-INV-012, "Counts".
