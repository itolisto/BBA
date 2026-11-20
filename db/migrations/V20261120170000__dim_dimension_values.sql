-- The dimension values of a tenant: regions, the branches of each region, cost centres, business lines and projects
-- (ADR-0015: one table per kind, so a foreign key to the right table refuses a value of the wrong kind). Owning module: org.
-- Implements: UC-DIM-001..004; BR-DIM-003 (code shapes, unique per kind, never changed), BR-ORG-001 (a branch belongs to one
-- region for its whole life, and its code begins with the region's), BR-DIM-001 (a value something references is not deleted:
-- the foreign keys of journal_entry_line, account and branch refuse it, migrations jrn_line_dimensions and
-- coa_account_default_dimensions).
--
-- Every table has the standard columns. A unique (tenant_id, code) serves the list in code order and the search by code; a
-- unique (tenant_id, id) is the target of the composite foreign keys of other tables (ADR-0004). A tenant holds tens of values
-- of each kind, so the list's other filters (active, the name search, a region's branches) and its sort by name read that
-- handful of rows and need no index of their own: the sort by name is an in-memory sort, a recorded exception to backend/CLAUDE.md,
-- "Lists always have a sort" (UseCase-DIM.md, UC-DIM-001). Plans: at the end of this file.

-- 1 ---------------------------------------------------------------------------------------------------------------
-- Text columns: trimmed, no control characters (the API trims and refuses them first, UC-DIM-002).
CREATE TABLE region (
  id          uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  code        text        NOT NULL CONSTRAINT region_code_ck CHECK (code ~ '^[0-9]{2}$'),
  name        text        NOT NULL CONSTRAINT region_name_ck
                            CHECK (btrim(name) = name AND length(name) BETWEEN 1 AND 80 AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  active      boolean     NOT NULL DEFAULT true,
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid,
  version     bigint      NOT NULL DEFAULT 1,
  CONSTRAINT region_tenant_code_uq UNIQUE (tenant_id, code),
  -- The target of branch_region_fk: a branch names its region's id and code together.
  CONSTRAINT region_tenant_id_code_uq UNIQUE (tenant_id, id, code)
);

CREATE TABLE branch (
  id           uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id    uuid        NOT NULL REFERENCES tenant (id),
  region_id    uuid        NOT NULL,
  -- A copy of the region's code under the composite foreign key, so that "the branch's code begins with its region's" is a
  -- check on this row. The region's code never changes (dimension_value_guard), so the copy never goes stale.
  region_code  text        NOT NULL,
  code         text        NOT NULL,
  name         text        NOT NULL CONSTRAINT branch_name_ck
                             CHECK (btrim(name) = name AND length(name) BETWEEN 1 AND 80 AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  -- Guatemala's 22 departments, the prototype's codes (DEPTS L3545; UseCase-DIM.md, "Entities").
  department   text        CONSTRAINT branch_department_ck CHECK (department IN (
                             'GUA', 'AVE', 'BVE', 'IZA', 'CHI', 'ZAC', 'PRO', 'JUT', 'JAL', 'SRO', 'CHM',
                             'SAC', 'ESC', 'QUE', 'SMA', 'TOT', 'SOL', 'RET', 'SUC', 'HUE', 'QUI', 'PET')),
  active       boolean     NOT NULL DEFAULT true,
  created_at   timestamptz NOT NULL DEFAULT now(),
  created_by   uuid,
  updated_at   timestamptz NOT NULL DEFAULT now(),
  updated_by   uuid,
  version      bigint      NOT NULL DEFAULT 1,
  CONSTRAINT branch_code_ck CHECK (code ~ '^[0-9]{4}$' AND left(code, 2) = region_code),
  CONSTRAINT branch_tenant_code_uq UNIQUE (tenant_id, code),
  CONSTRAINT branch_tenant_id_uq UNIQUE (tenant_id, id),
  -- No ON UPDATE CASCADE: nothing may move a branch's region under it (BR-ORG-001).
  CONSTRAINT branch_region_fk FOREIGN KEY (tenant_id, region_id, region_code) REFERENCES region (tenant_id, id, code)
);

-- Foreign-key index; also the branch count of a region (UC-DIM-001) and the delete check of a region (UC-DIM-004).
CREATE INDEX branch_region_idx ON branch (tenant_id, region_id, region_code);

CREATE TABLE cost_center (
  id          uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  code        text        NOT NULL CONSTRAINT cost_center_code_ck CHECK (code ~ '^[0-9]{2}$'),
  name        text        NOT NULL CONSTRAINT cost_center_name_ck
                            CHECK (btrim(name) = name AND length(name) BETWEEN 1 AND 80 AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  owner       text        CONSTRAINT cost_center_owner_ck
                            CHECK (btrim(owner) = owner AND length(owner) BETWEEN 1 AND 80 AND owner !~ '[\x01-\x1f\x7f-\x9f]'),
  active      boolean     NOT NULL DEFAULT true,
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid,
  version     bigint      NOT NULL DEFAULT 1,
  CONSTRAINT cost_center_tenant_code_uq UNIQUE (tenant_id, code),
  CONSTRAINT cost_center_tenant_id_uq UNIQUE (tenant_id, id)
);

CREATE TABLE business_line (
  id           uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id    uuid        NOT NULL REFERENCES tenant (id),
  code         text        NOT NULL CONSTRAINT business_line_code_ck CHECK (code ~ '^[0-9]{2}$'),
  name         text        NOT NULL CONSTRAINT business_line_name_ck
                             CHECK (btrim(name) = name AND length(name) BETWEEN 1 AND 80 AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  legacy_code  text        CONSTRAINT business_line_legacy_code_ck
                             CHECK (btrim(legacy_code) = legacy_code AND length(legacy_code) BETWEEN 1 AND 20
                                    AND legacy_code !~ '[\x01-\x1f\x7f-\x9f]'),
  active       boolean     NOT NULL DEFAULT true,
  created_at   timestamptz NOT NULL DEFAULT now(),
  created_by   uuid,
  updated_at   timestamptz NOT NULL DEFAULT now(),
  updated_by   uuid,
  version      bigint      NOT NULL DEFAULT 1,
  CONSTRAINT business_line_tenant_code_uq UNIQUE (tenant_id, code),
  CONSTRAINT business_line_tenant_id_uq UNIQUE (tenant_id, id)
);

CREATE TABLE project (
  id          uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  code        text        NOT NULL CONSTRAINT project_code_ck CHECK (code ~ '^[0-9]{3}$'),
  name        text        NOT NULL CONSTRAINT project_name_ck
                            CHECK (btrim(name) = name AND length(name) BETWEEN 1 AND 80 AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  active      boolean     NOT NULL DEFAULT true,
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid,
  version     bigint      NOT NULL DEFAULT 1,
  CONSTRAINT project_tenant_code_uq UNIQUE (tenant_id, code),
  CONSTRAINT project_tenant_id_uq UNIQUE (tenant_id, id)
);

-- 2 ---------------------------------------------------------------------------------------------------------------
-- A value's id, tenant and code never change (BR-DIM-003), nor a branch's region (BR-ORG-001); the version goes up by one on
-- every change (standard columns, If-Match). For the owner role too: the application's grants already leave these columns out.
CREATE FUNCTION dimension_value_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code THEN
    RAISE EXCEPTION '%: a value''s id, tenant and code never change (BR-DIM-003)', TG_TABLE_NAME;
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION '%: version goes up by one', TG_TABLE_NAME;
  END IF;
  RETURN NEW;
END
$$;

CREATE FUNCTION branch_region_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.region_id <> OLD.region_id OR NEW.region_code <> OLD.region_code THEN
    RAISE EXCEPTION 'branch: a branch never changes region (BR-ORG-001)';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER region_guard_tg BEFORE UPDATE ON region FOR EACH ROW EXECUTE FUNCTION dimension_value_guard();
CREATE TRIGGER branch_guard_tg BEFORE UPDATE ON branch FOR EACH ROW EXECUTE FUNCTION dimension_value_guard();
CREATE TRIGGER branch_region_guard_tg BEFORE UPDATE ON branch FOR EACH ROW EXECUTE FUNCTION branch_region_guard();
CREATE TRIGGER cost_center_guard_tg BEFORE UPDATE ON cost_center FOR EACH ROW EXECUTE FUNCTION dimension_value_guard();
CREATE TRIGGER business_line_guard_tg BEFORE UPDATE ON business_line FOR EACH ROW EXECUTE FUNCTION dimension_value_guard();
CREATE TRIGGER project_guard_tg BEFORE UPDATE ON project FOR EACH ROW EXECUTE FUNCTION dimension_value_guard();

-- 3 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE region ENABLE ROW LEVEL SECURITY;
ALTER TABLE region FORCE ROW LEVEL SECURITY;
CREATE POLICY region_isolation ON region
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE branch ENABLE ROW LEVEL SECURITY;
ALTER TABLE branch FORCE ROW LEVEL SECURITY;
CREATE POLICY branch_isolation ON branch
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE cost_center ENABLE ROW LEVEL SECURITY;
ALTER TABLE cost_center FORCE ROW LEVEL SECURITY;
CREATE POLICY cost_center_isolation ON cost_center
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE business_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE business_line FORCE ROW LEVEL SECURITY;
CREATE POLICY business_line_isolation ON business_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE project ENABLE ROW LEVEL SECURITY;
ALTER TABLE project FORCE ROW LEVEL SECURITY;
CREATE POLICY project_isolation ON project
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- 4 ---------------------------------------------------------------------------------------------------------------
-- UC-DIM-002 inserts, UC-DIM-003 changes the name, the active flag and the kind's own field, UC-DIM-004 deletes. The code, a
-- branch's region and the creation trace are never updated. UPDATE on some column also lets the posting read a value
-- FOR SHARE (journal_entry_line_account_guard).
GRANT SELECT, DELETE ON region, branch, cost_center, business_line, project TO bba_app;
GRANT INSERT (id, tenant_id, code, name, created_at, created_by, updated_at, updated_by) ON region TO bba_app;
GRANT INSERT (id, tenant_id, region_id, region_code, code, name, department, created_at, created_by, updated_at, updated_by)
  ON branch TO bba_app;
GRANT INSERT (id, tenant_id, code, name, owner, created_at, created_by, updated_at, updated_by) ON cost_center TO bba_app;
GRANT INSERT (id, tenant_id, code, name, legacy_code, created_at, created_by, updated_at, updated_by) ON business_line TO bba_app;
GRANT INSERT (id, tenant_id, code, name, created_at, created_by, updated_at, updated_by) ON project TO bba_app;
GRANT UPDATE (name, active, updated_at, updated_by, version) ON region, project TO bba_app;
GRANT UPDATE (name, active, department, updated_at, updated_by, version) ON branch TO bba_app;
GRANT UPDATE (name, active, owner, updated_at, updated_by, version) ON cost_center TO bba_app;
GRANT UPDATE (name, active, legacy_code, updated_at, updated_by, version) ON business_line TO bba_app;

-- Plans (db/CLAUDE.md, "Indexes"), EXPLAIN (ANALYZE, BUFFERS) as bba_app with the tenant bound, local demo data (the seeded values
-- of 060_demo_dimensions.sql), by db-reviewer, 2026-11-20:
--   The list, `WHERE tenant_id = $1 ORDER BY code, id LIMIT 26` (cost centres): Bitmap Heap Scan on cost_center_tenant_id_uq, then
--     a Sort in memory; 0.07 ms, 8 buffers. With `active` and a code or name filter: the same plan, 0.03 ms.
--   A region's branches, `WHERE tenant_id = $1 AND region_id = $2`: Index Scan using branch_region_idx, then a Sort; 0.05 ms.
--   Branches per region (UC-DIM-001 branchCount, UC-DIM-004 E2): Index Only Scan using branch_region_idx; 0.06 ms.
--   The foreign-key probes of a delete (journal_entry_line's four columns, account's three defaults) use their partial indexes:
--     an unused value costs 0.02 ms on 250 000 lines. The bounded count of lines per value at volume: migration
--     jrn_line_dimensions and db/COUNTERS.md.
