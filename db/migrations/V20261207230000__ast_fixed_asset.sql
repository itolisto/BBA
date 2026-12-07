-- The fixed-asset classes and the fixed assets. Owning module: assets. Implements: UC-AST-001 (the classes), UC-AST-002, UC-AST-003,
-- UC-AST-005 (the assets: list, page, change and the void of a mistaken opening asset) and UC-AST-006 (the opening load), slice 19a
-- stages 1 and 3; BR-AST-001 (the classes, provisional a-69 a), BR-AST-002 (an asset's rate never above its class's, provisional
-- a-76), BR-AST-006 (an asset's class names its own asset account), BR-AST-008 (an opening asset's amounts), BR-NUM-002 (the AF code).
--
-- What this migration admits is what stages 1 and 3 create: an opening asset (`origin` `CARGA_INICIAL`), `ACTIVO` or `ANULADO`.
-- Slice 19a stage 2 (the asset from a supplier invoice's `ACTIVO_FIJO` line, after slice 12c rewrites the invoice lines) adds in its
-- own forward migration the invoice columns and their composite foreign key to `supplier_invoice_line`, the origin `FACTURA`, the
-- status `PENDIENTE` (with class, branch, cost centre and start month then nullable while pending) and the invoice agreement check;
-- stage 4 (the depreciation) adds `depreciation_run` and `depreciation_line` and freezes class, start month, cost, rate, the opening
-- amounts, branch and cost centre once a live depreciation line exists (BR-AST-006). Nothing here posts.
--
-- `fixed_asset_class` has no write endpoint in slice 19 (BR-AST-001: a change is a migration until the accountant answers a-69); a
-- company's classes come from `db/seeds/130_demo_fixed_asset_classes.sql`, so the application role only reads them, unlocked (a row
-- lock needs an UPDATE grant it does not hold; `fixed_asset_guard` checks the class again at every asset write). A later migration
-- that changes a class's rate, `active` or accounts takes `LOCK TABLE fixed_asset IN SHARE ROW EXCLUSIVE MODE` first, so no asset
-- write reads the class between its check and its commit (db-reviewer 2026-12-07); the class guard below refuses the changes that
-- would strand the class's live assets. That guard reads `fixed_asset` under RLS: a migration changing classes binds each tenant,
-- or lifts FORCE on both tables, never on `fixed_asset_class` alone (it would see no assets and pass blind).
--
-- Month columns (`start_month`, `depreciated_through`) are dates on the first day of their month (the wire format is `YYYY-MM`).
-- Standard columns: all present on both tables. No seed data here (db/seeds/).

-- ---- fixed_asset_class ------------------------------------------------------------------------------------------------------

CREATE TABLE fixed_asset_class (
  id                      uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id               uuid        NOT NULL REFERENCES tenant (id),
  code                    text        COLLATE "C" NOT NULL CONSTRAINT fixed_asset_class_code_ck CHECK (code ~ '^[A-Z0-9]{1,10}$'),
  name                    text        NOT NULL CONSTRAINT fixed_asset_class_name_ck
                                        CHECK (btrim(name) = name AND char_length(name) BETWEEN 1 AND 100 AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  -- Basis points of the cost depreciated in a year: 3333 is 33.33 % (BR-AST-001, BR-TAX-013's maximums). No class at 0 %: land has
  -- no V41 account and is not a class (BR-AST-001).
  rate_bp                 integer     NOT NULL CONSTRAINT fixed_asset_class_rate_ck CHECK (rate_bp BETWEEN 1 AND 10000),
  asset_account_id        uuid        NOT NULL,
  accumulated_account_id  uuid        NOT NULL,
  expense_account_id      uuid        NOT NULL,
  active                  boolean     NOT NULL DEFAULT true,
  created_at              timestamptz NOT NULL DEFAULT now(),
  created_by              uuid,
  updated_at              timestamptz NOT NULL DEFAULT now(),
  updated_by              uuid,
  version                 bigint      NOT NULL DEFAULT 1,
  CONSTRAINT fixed_asset_class_tenant_id_uq UNIQUE (tenant_id, id),
  -- The default sort of UC-AST-001.
  CONSTRAINT fixed_asset_class_code_uq UNIQUE (tenant_id, code),
  -- BR-AST-001: no two classes share an asset account, so an asset account names its class (the asset line's class, stage 2).
  CONSTRAINT fixed_asset_class_asset_account_uq UNIQUE (tenant_id, asset_account_id),
  CONSTRAINT fixed_asset_class_accounts_distinct_ck CHECK (
    asset_account_id <> accumulated_account_id AND asset_account_id <> expense_account_id
    AND accumulated_account_id <> expense_account_id),
  CONSTRAINT fixed_asset_class_asset_account_fk FOREIGN KEY (tenant_id, asset_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT fixed_asset_class_accumulated_account_fk FOREIGN KEY (tenant_id, accumulated_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT fixed_asset_class_expense_account_fk FOREIGN KEY (tenant_id, expense_account_id) REFERENCES account (tenant_id, id)
);

-- The foreign keys' indexes (db/CLAUDE.md); the asset account's is the unique constraint above.
CREATE INDEX fixed_asset_class_accumulated_account_idx ON fixed_asset_class (tenant_id, accumulated_account_id);
CREATE INDEX fixed_asset_class_expense_account_idx ON fixed_asset_class (tenant_id, expense_account_id);

-- BR-AST-001: an active class names three active posting accounts of the chart; id, tenant and code never change; the version goes
-- up by one. Checked on every write of a class, never later: an account inactivated afterwards is answered by the use cases that
-- need it (the depreciation's posting refuses an inactive account, BR-JRN-003). While an ACTIVO asset names the class, its asset
-- account does not change and its rate does not fall below that asset's own (BR-AST-006, BR-AST-002), or the asset's next write
-- would fail in `fixed_asset_guard`; the accumulated and expense accounts may change (they only steer later postings).
CREATE FUNCTION fixed_asset_class_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  usable int;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code THEN
      RAISE EXCEPTION 'fixed_asset_class %: id, tenant and code never change', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'fixed_asset_class %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.asset_account_id <> OLD.asset_account_id AND EXISTS (
         SELECT 1 FROM public.fixed_asset f
          WHERE f.tenant_id = OLD.tenant_id AND f.class_id = OLD.id AND f.status = 'ACTIVO') THEN
      RAISE EXCEPTION 'fixed_asset_class %: its asset account does not change while an ACTIVO asset names it (BR-AST-006)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.rate_bp < OLD.rate_bp AND EXISTS (
         SELECT 1 FROM public.fixed_asset f
          WHERE f.tenant_id = OLD.tenant_id AND f.class_id = OLD.id AND f.status = 'ACTIVO' AND f.rate_bp > NEW.rate_bp) THEN
      RAISE EXCEPTION 'fixed_asset_class %: its rate does not fall below an ACTIVO asset''s own (BR-AST-002)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.active THEN
    SELECT count(*) INTO usable FROM public.account a
     WHERE a.tenant_id = NEW.tenant_id
       AND a.id IN (NEW.asset_account_id, NEW.accumulated_account_id, NEW.expense_account_id)
       AND a.role = 'POSTING' AND a.status = 'ACTIVE';
    IF usable <> 3 THEN
      RAISE EXCEPTION 'fixed_asset_class %: an active class names three active posting accounts (BR-AST-001)', NEW.code
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER fixed_asset_class_guard_tg BEFORE INSERT OR UPDATE ON fixed_asset_class
  FOR EACH ROW EXECUTE FUNCTION fixed_asset_class_guard();
CREATE TRIGGER fixed_asset_class_no_delete_tg BEFORE DELETE ON fixed_asset_class FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER fixed_asset_class_no_truncate_tg BEFORE TRUNCATE ON fixed_asset_class
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE fixed_asset_class ENABLE ROW LEVEL SECURITY;
ALTER TABLE fixed_asset_class FORCE ROW LEVEL SECURITY;
CREATE POLICY fixed_asset_class_isolation ON fixed_asset_class
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- No write endpoint in slice 19 (BR-AST-001): the application only reads the classes.
GRANT SELECT ON fixed_asset_class TO bba_app;

-- ---- fixed_asset ------------------------------------------------------------------------------------------------------------

CREATE TABLE fixed_asset (
  id                    uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id             uuid        NOT NULL REFERENCES tenant (id),
  -- AF-YYYY-NNNNNN from `numbering` (BR-NUM-002: the year of the business date it is created; seven digits past 999 999).
  code                  text        COLLATE "C" NOT NULL CONSTRAINT fixed_asset_code_ck CHECK (code ~ '^AF-[0-9]{4}-[0-9]{6,7}$'),
  previous_code         text        CONSTRAINT fixed_asset_previous_code_ck
                                      CHECK (btrim(previous_code) = previous_code AND char_length(previous_code) BETWEEN 1 AND 40
                                             AND previous_code !~ '[\x01-\x1f\x7f-\x9f]'),
  description           text        NOT NULL CONSTRAINT fixed_asset_description_ck
                                      CHECK (btrim(description) = description AND char_length(description) BETWEEN 1 AND 200
                                             AND description !~ '[\x01-\x1f\x7f-\x9f]'),
  serial                text        CONSTRAINT fixed_asset_serial_ck
                                      CHECK (btrim(serial) = serial AND char_length(serial) BETWEEN 1 AND 60 AND serial !~ '[\x01-\x1f\x7f-\x9f]'),
  custodian             text        CONSTRAINT fixed_asset_custodian_ck
                                      CHECK (btrim(custodian) = custodian AND char_length(custodian) BETWEEN 1 AND 100
                                             AND custodian !~ '[\x01-\x1f\x7f-\x9f]'),
  -- Stage 2 widens it with FACTURA (header).
  origin                text        NOT NULL CONSTRAINT fixed_asset_origin_ck CHECK (origin IN ('CARGA_INICIAL')),
  -- An opening asset's document of reference (its original invoice, a deed), free text.
  reference             text        CONSTRAINT fixed_asset_reference_ck
                                      CHECK (btrim(reference) = reference AND char_length(reference) BETWEEN 1 AND 100
                                             AND reference !~ '[\x01-\x1f\x7f-\x9f]'),
  acquisition_date      date        NOT NULL,
  cost                  bigint      NOT NULL CONSTRAINT fixed_asset_cost_ck CHECK (cost BETWEEN 1 AND 100000000000000),
  -- The class's asset account (BR-AST-006; the guard below).
  asset_account_id      uuid        NOT NULL,
  class_id              uuid        NOT NULL,
  -- The asset's own annual rate, at most its class's (the guard below; provisional a-76).
  rate_bp               integer     NOT NULL CONSTRAINT fixed_asset_rate_ck CHECK (rate_bp BETWEEN 1 AND 10000),
  branch_id             uuid        NOT NULL,
  cost_center_id        uuid        NOT NULL,
  business_line_id      uuid,
  start_month           date        NOT NULL,
  opening_accumulated   bigint      NOT NULL DEFAULT 0,
  depreciated_through   date,
  status                text        NOT NULL DEFAULT 'ACTIVO' CONSTRAINT fixed_asset_status_ck CHECK (status IN ('ACTIVO', 'ANULADO')),
  void_reason           text        CONSTRAINT fixed_asset_void_reason_ck
                                      CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                             AND void_reason !~ '[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]'),
  voided_at             timestamptz,
  voided_by             uuid,
  created_at            timestamptz NOT NULL DEFAULT now(),
  created_by            uuid,
  updated_at            timestamptz NOT NULL DEFAULT now(),
  updated_by            uuid,
  version               bigint      NOT NULL DEFAULT 1,
  CONSTRAINT fixed_asset_tenant_id_uq UNIQUE (tenant_id, id),
  -- The default sort of UC-AST-002 and the code's uniqueness.
  CONSTRAINT fixed_asset_code_uq UNIQUE (tenant_id, code),
  CONSTRAINT fixed_asset_start_month_ck CHECK (
    extract(day FROM start_month) = 1 AND start_month >= date_trunc('month', acquisition_date::timestamp)::date),
  -- BR-AST-008: the loaded accumulated depreciation is 0 to the cost, and the month it covers through is named exactly when it is
  -- above 0, not before the start month.
  CONSTRAINT fixed_asset_opening_ck CHECK (
    opening_accumulated BETWEEN 0 AND cost
    AND (opening_accumulated > 0) = (depreciated_through IS NOT NULL)
    AND (depreciated_through IS NULL OR (extract(day FROM depreciated_through) = 1 AND depreciated_through >= start_month))),
  -- An opening asset's previous code and reference only (stage 2's invoice assets carry neither).
  CONSTRAINT fixed_asset_opening_fields_ck CHECK (origin = 'CARGA_INICIAL' OR (previous_code IS NULL AND reference IS NULL)),
  CONSTRAINT fixed_asset_void_ck CHECK (
    (status = 'ANULADO') = (void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)),
  CONSTRAINT fixed_asset_class_fk FOREIGN KEY (tenant_id, class_id) REFERENCES fixed_asset_class (tenant_id, id),
  CONSTRAINT fixed_asset_asset_account_fk FOREIGN KEY (tenant_id, asset_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT fixed_asset_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT fixed_asset_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT fixed_asset_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id)
);

-- UC-AST-001's asset count per class and UC-AST-002's class filter; UC-AST-010 groups by class.
CREATE INDEX fixed_asset_class_idx ON fixed_asset (tenant_id, class_id);
-- UC-AST-002's branch filter and the branch's foreign key. The location sort (branch code, cost centre code, code) goes through the
-- joins and is sorted in memory: hundreds of rows per company (UseCase-AST.md, "Volume").
CREATE INDEX fixed_asset_branch_idx ON fixed_asset (tenant_id, branch_id, cost_center_id);
-- UC-AST-002's cost-centre filter; the cost centre's foreign key.
CREATE INDEX fixed_asset_cost_center_idx ON fixed_asset (tenant_id, cost_center_id);
-- UC-AST-002's sort `acquisitionDate`, ending with the unique tiebreaker.
CREATE INDEX fixed_asset_acquisition_idx ON fixed_asset (tenant_id, acquisition_date, id);
-- The other foreign keys' indexes (db/CLAUDE.md); the business line is optional, so partial.
CREATE INDEX fixed_asset_asset_account_idx ON fixed_asset (tenant_id, asset_account_id);
CREATE INDEX fixed_asset_business_line_idx ON fixed_asset (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;

-- BR-AST-006, BR-AST-002 (a-76), BR-AST-008 and UC-AST-005: what the table's checks cannot see.
--   * A new asset is ACTIVO, of an active class.
--   * An ACTIVO asset sits on its class's asset account, at a rate above 0 and at most its class's.
--   * id, tenant, code, origin and the creation columns never change; the version goes up by one.
--   * ACTIVO becomes ANULADO and nothing else, with no other business column changed in the same write; an ANULADO asset never
--     changes again.
--   * An ACTIVO asset's branch and cost centre never change (a move is slice 19b's transfer).
CREATE FUNCTION fixed_asset_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  c record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ACTIVO' THEN
      RAISE EXCEPTION 'fixed_asset %: an asset starts ACTIVO', NEW.code USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code OR NEW.origin <> OLD.origin
       OR NEW.created_at <> OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
      RAISE EXCEPTION 'fixed_asset %: id, tenant, code, origin and creation never change', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'fixed_asset %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.status = 'ANULADO' THEN
      RAISE EXCEPTION 'fixed_asset %: an ANULADO asset never changes', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.branch_id <> OLD.branch_id OR NEW.cost_center_id <> OLD.cost_center_id THEN
      RAISE EXCEPTION 'fixed_asset %: an ACTIVO asset keeps its branch and cost centre', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'ANULADO' AND (
         NEW.previous_code IS DISTINCT FROM OLD.previous_code OR NEW.description <> OLD.description
         OR NEW.serial IS DISTINCT FROM OLD.serial OR NEW.custodian IS DISTINCT FROM OLD.custodian
         OR NEW.reference IS DISTINCT FROM OLD.reference OR NEW.acquisition_date <> OLD.acquisition_date OR NEW.cost <> OLD.cost
         OR NEW.asset_account_id <> OLD.asset_account_id OR NEW.class_id <> OLD.class_id OR NEW.rate_bp <> OLD.rate_bp
         OR NEW.business_line_id IS DISTINCT FROM OLD.business_line_id OR NEW.start_month <> OLD.start_month
         OR NEW.opening_accumulated <> OLD.opening_accumulated
         OR NEW.depreciated_through IS DISTINCT FROM OLD.depreciated_through) THEN
      RAISE EXCEPTION 'fixed_asset %: a void changes nothing but the status and its reason (BR-AST-008)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.status = 'ACTIVO' THEN
    SELECT k.asset_account_id, k.rate_bp, k.active INTO c
      FROM public.fixed_asset_class k WHERE k.tenant_id = NEW.tenant_id AND k.id = NEW.class_id;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'fixed_asset %: its class does not exist', NEW.code USING ERRCODE = 'foreign_key_violation';
    END IF;
    IF NEW.asset_account_id <> c.asset_account_id THEN
      RAISE EXCEPTION 'fixed_asset %: an ACTIVO asset sits on its class''s asset account (BR-AST-006)', NEW.code
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.rate_bp > c.rate_bp THEN
      RAISE EXCEPTION 'fixed_asset %: its rate is at most its class''s (BR-AST-002)', NEW.code USING ERRCODE = 'check_violation';
    END IF;
    IF (TG_OP = 'INSERT' OR NEW.class_id <> OLD.class_id) AND NOT c.active THEN
      RAISE EXCEPTION 'fixed_asset %: its class is inactive', NEW.code USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER fixed_asset_guard_tg BEFORE INSERT OR UPDATE ON fixed_asset FOR EACH ROW EXECUTE FUNCTION fixed_asset_guard();
CREATE TRIGGER fixed_asset_no_delete_tg BEFORE DELETE ON fixed_asset FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER fixed_asset_no_truncate_tg BEFORE TRUNCATE ON fixed_asset FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE fixed_asset ENABLE ROW LEVEL SECURITY;
ALTER TABLE fixed_asset FORCE ROW LEVEL SECURITY;
CREATE POLICY fixed_asset_isolation ON fixed_asset
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- Inserted by the opening load (UC-AST-006); changed by UC-AST-005. Branch and cost centre are not updatable (the guard's rule
-- for an ACTIVO asset; slice 19b's transfer brings its own grant), nor are code, origin and the creation columns.
GRANT SELECT ON fixed_asset TO bba_app;
GRANT INSERT (id, tenant_id, code, previous_code, description, serial, custodian, origin, reference, acquisition_date, cost,
  asset_account_id, class_id, rate_bp, branch_id, cost_center_id, business_line_id, start_month, opening_accumulated,
  depreciated_through, created_at, created_by, updated_at, updated_by) ON fixed_asset TO bba_app;
GRANT UPDATE (previous_code, description, serial, custodian, reference, acquisition_date, cost, asset_account_id, class_id, rate_bp,
  business_line_id, start_month, opening_accumulated, depreciated_through, status, void_reason, voided_at, voided_by, updated_at,
  updated_by, version) ON fixed_asset TO bba_app;
