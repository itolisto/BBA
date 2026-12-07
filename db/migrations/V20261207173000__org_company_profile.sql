-- The company's profile and its FEL establishments, each branch pointing to at most one (slice 23a). Owning module: org.
-- Implements: UC-ORG-001..004, UC-DIM-002..003 (a branch's establishment); BR-ORG-002 (one profile per company, its NIT in
-- BR-SUP-007's normal form), BR-ORG-003 (an establishment's code never changes; never deleted; not made inactive while an active
-- branch points to it; an active branch only on an active establishment).
--
-- Both tables carry the standard columns. The application writes them with plain SQL, a lock and a conditional update
-- (UseCase-ORG.md, "Locks"); the guards below check the same again for every writer, the owner role included.

-- 1 ---------------------------------------------------------------------------------------------------------------
-- One row per company, created by the first save (UC-ORG-002: If-Match "0"). Text: trimmed, no control characters (the API
-- trims and refuses them first). The NIT as BR-SUP-007 stores it: digits and an optional final K, no leading zero.
CREATE TABLE company_profile (
  id              uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id       uuid        NOT NULL REFERENCES tenant (id),
  legal_name      text        NOT NULL CONSTRAINT company_profile_legal_name_ck
                                CHECK (btrim(legal_name) = legal_name AND length(legal_name) BETWEEN 1 AND 200
                                       AND legal_name !~ '[\x01-\x1f\x7f-\x9f]'),
  trade_name      text        CONSTRAINT company_profile_trade_name_ck
                                CHECK (btrim(trade_name) = trade_name AND length(trade_name) BETWEEN 1 AND 200
                                       AND trade_name !~ '[\x01-\x1f\x7f-\x9f]'),
  nit             text        NOT NULL CONSTRAINT company_profile_nit_ck CHECK (nit ~ '^[1-9][0-9]{0,11}[0-9K]$'),
  fiscal_address  text        NOT NULL CONSTRAINT company_profile_fiscal_address_ck
                                CHECK (btrim(fiscal_address) = fiscal_address AND length(fiscal_address) BETWEEN 1 AND 300
                                       AND fiscal_address !~ '[\x01-\x1f\x7f-\x9f]'),
  dte_email       text        CONSTRAINT company_profile_dte_email_ck
                                CHECK (length(dte_email) <= 254 AND dte_email ~ '^[^@\s]+@[^@\s]+\.[^@\s]+$'),
  created_at      timestamptz NOT NULL DEFAULT now(),
  created_by      uuid,
  updated_at      timestamptz NOT NULL DEFAULT now(),
  updated_by      uuid,
  version         bigint      NOT NULL DEFAULT 1,
  -- One profile per company; also the read of UC-ORG-001 and the lock of UC-ORG-002.
  CONSTRAINT company_profile_tenant_uq UNIQUE (tenant_id)
);

-- 2 ---------------------------------------------------------------------------------------------------------------
-- A company's establishments registered with SAT. The code range 1 to 999 is Draft until INFILE's specification (slice 23e).
CREATE TABLE fel_establishment (
  id          uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  code        integer     NOT NULL CONSTRAINT fel_establishment_code_ck CHECK (code BETWEEN 1 AND 999),
  name        text        NOT NULL CONSTRAINT fel_establishment_name_ck
                            CHECK (btrim(name) = name AND length(name) BETWEEN 1 AND 120 AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  address     text        NOT NULL CONSTRAINT fel_establishment_address_ck
                            CHECK (btrim(address) = address AND length(address) BETWEEN 1 AND 300
                                   AND address !~ '[\x01-\x1f\x7f-\x9f]'),
  -- branch.department's 22 codes (UseCase-DIM.md, "Entities").
  department  text        CONSTRAINT fel_establishment_department_ck CHECK (department IN (
                            'GUA', 'AVE', 'BVE', 'IZA', 'CHI', 'ZAC', 'PRO', 'JUT', 'JAL', 'SRO', 'CHM',
                            'SAC', 'ESC', 'QUE', 'SMA', 'TOT', 'SOL', 'RET', 'SUC', 'HUE', 'QUI', 'PET')),
  active      boolean     NOT NULL DEFAULT true,
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid,
  version     bigint      NOT NULL DEFAULT 1,
  -- The list of UC-ORG-001 in code order, and UC-ORG-003's refusal of a code in use.
  CONSTRAINT fel_establishment_tenant_code_uq UNIQUE (tenant_id, code),
  -- The target of branch_establishment_fk (ADR-0004).
  CONSTRAINT fel_establishment_tenant_id_uq UNIQUE (tenant_id, id)
);

-- 3 ---------------------------------------------------------------------------------------------------------------
-- A branch's establishment (UC-DIM-002, UC-DIM-003). Nullable: a branch that does not sell has none (decision 6 of the list).
ALTER TABLE branch ADD COLUMN establishment_id uuid;
ALTER TABLE branch ADD CONSTRAINT branch_establishment_fk
  FOREIGN KEY (tenant_id, establishment_id) REFERENCES fel_establishment (tenant_id, id);
-- Foreign-key index (db/CLAUDE.md, "Indexes"); also UC-ORG-001's branches of each establishment and UC-ORG-004's count of an
-- establishment's active branches under its lock. Partial: most branches of a company that does not sell have none.
CREATE INDEX branch_establishment_idx ON branch (tenant_id, establishment_id) WHERE establishment_id IS NOT NULL;

-- 4 ---------------------------------------------------------------------------------------------------------------
-- The profile's id and tenant never change; the version goes up by one on every change.
CREATE FUNCTION company_profile_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id THEN
    RAISE EXCEPTION 'company_profile: id and tenant never change (BR-ORG-002)';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'company_profile: version goes up by one';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER company_profile_guard_tg BEFORE UPDATE ON company_profile FOR EACH ROW EXECUTE FUNCTION company_profile_guard();

-- An establishment's id, tenant and code never change; it is not made inactive while an active branch points to it. The update
-- already holds the row FOR NO KEY UPDATE, which conflicts with the FOR SHARE a branch's change takes (branch_establishment_guard),
-- so the count below waits for such a change and then sees it (each statement of this function takes a new snapshot).
CREATE FUNCTION fel_establishment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code THEN
    RAISE EXCEPTION 'fel_establishment: id, tenant and code never change (BR-ORG-003)';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'fel_establishment: version goes up by one';
  END IF;
  IF OLD.active AND NOT NEW.active AND EXISTS (
    SELECT 1 FROM public.branch b
    WHERE b.tenant_id = NEW.tenant_id AND b.establishment_id = NEW.id AND b.active
  ) THEN
    RAISE EXCEPTION 'fel_establishment: an active branch points to it (BR-ORG-003)';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER fel_establishment_guard_tg BEFORE UPDATE ON fel_establishment
  FOR EACH ROW EXECUTE FUNCTION fel_establishment_guard();

-- An active branch only on an active establishment: checked when the pointer is set or changed, or when the branch becomes
-- active, with the establishment read FOR SHARE, so a deactivation of it waits for this change or this change for the
-- deactivation (read again after the wait: an inactive establishment is refused).
CREATE FUNCTION branch_establishment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  is_active boolean;
BEGIN
  IF NEW.establishment_id IS NULL OR NOT NEW.active THEN
    RETURN NEW;
  END IF;
  IF TG_OP = 'UPDATE' AND NEW.establishment_id IS NOT DISTINCT FROM OLD.establishment_id AND OLD.active THEN
    RETURN NEW;
  END IF;
  SELECT e.active INTO is_active
  FROM public.fel_establishment e
  WHERE e.tenant_id = NEW.tenant_id AND e.id = NEW.establishment_id
  FOR SHARE;
  -- A missing establishment is the foreign key's to refuse.
  IF is_active IS NOT NULL AND NOT is_active THEN
    RAISE EXCEPTION 'branch: an active branch cannot point to an inactive establishment (BR-ORG-003)';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER branch_establishment_guard_tg BEFORE INSERT OR UPDATE OF establishment_id, active ON branch
  FOR EACH ROW EXECUTE FUNCTION branch_establishment_guard();

-- 5 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE company_profile ENABLE ROW LEVEL SECURITY;
ALTER TABLE company_profile FORCE ROW LEVEL SECURITY;
CREATE POLICY company_profile_isolation ON company_profile
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE fel_establishment ENABLE ROW LEVEL SECURITY;
ALTER TABLE fel_establishment FORCE ROW LEVEL SECURITY;
CREATE POLICY fel_establishment_isolation ON fel_establishment
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- 6 ---------------------------------------------------------------------------------------------------------------
-- UC-ORG-002 inserts the profile once and changes its fields; UC-ORG-003 inserts an establishment, UC-ORG-004 changes its name,
-- address, department and active flag; nothing is deleted. A branch's establishment is written by UC-DIM-002 and UC-DIM-003.
-- UPDATE on some column also lets the application lock an establishment FOR SHARE or FOR NO KEY UPDATE.
GRANT SELECT ON company_profile, fel_establishment TO bba_app;
GRANT INSERT (id, tenant_id, legal_name, trade_name, nit, fiscal_address, dte_email, created_at, created_by, updated_at, updated_by)
  ON company_profile TO bba_app;
GRANT UPDATE (legal_name, trade_name, nit, fiscal_address, dte_email, updated_at, updated_by, version) ON company_profile TO bba_app;
GRANT INSERT (id, tenant_id, code, name, address, department, created_at, created_by, updated_at, updated_by)
  ON fel_establishment TO bba_app;
GRANT UPDATE (name, address, department, active, updated_at, updated_by, version) ON fel_establishment TO bba_app;
GRANT INSERT (establishment_id) ON branch TO bba_app;
GRANT UPDATE (establishment_id) ON branch TO bba_app;

-- Plans: a company holds one profile, a handful of establishments and tens of branches, so every read is an index lookup on a
-- unique key (company_profile_tenant_uq, fel_establishment_tenant_code_uq, fel_establishment_tenant_id_uq) or on
-- branch_establishment_idx. Not measured: tens of rows per company at most (db-reviewer, 2026-12-07).
