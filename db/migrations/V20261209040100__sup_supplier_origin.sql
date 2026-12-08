-- A supplier's origin, country and foreign tax id (slice T-SUP, stage 2). Owning module: partners. Implements: UC-SUP-003,
-- UC-SUP-004; BR-SUP-022 (LOCAL in GT with a NIT, EXTERIOR elsewhere with a foreign tax id; the origin fixed at creation),
-- BR-SUP-007 as revised (the foreign tax id unique per country), BR-SUP-008 as revised (IVA NO_APLICA for EXTERIOR only; the
-- request's new defaults are the application's, item 5).
--
-- 1. Three columns. origin and country are added NOT NULL with a constant default ('LOCAL', 'GT'): every existing supplier is local
--    and Guatemalan, and PostgreSQL adds such a column without rewriting the table. The defaults stay, for an insert that names
--    neither (the owner role's fixtures); the application always sends both. foreign_tax_id is nullable: stored upper case, letters
--    and digits only (the application removes spaces, dots, dashes and slashes, BR-SUP-007).
-- 2. nit becomes nullable: an EXTERIOR supplier has none. supplier_nit_ck (V20261124140000) is unchanged and passes a NULL;
--    supplier_nit_uq is unchanged (NULLs never collide). supplier_origin_ck ties the identifiers and the country to the origin.
-- 3. supplier_foreign_tax_id_uq: one supplier per country and identifier in a company (LOCAL rows have NULL and never collide).
--    It is also the lookup of UC-SUP-003 E3's check.
-- 4. supplier_vat_regime_ck rewritten with NO_APLICA (this table's own check, no other track restates it), and
--    supplier_vat_regime_origin_ck keeps NO_APLICA to EXTERIOR suppliers.
-- 5. credit_days keeps its column default of 30: the application always sends the field (0 when the request has none since
--    slice T-SUP, BR-SUP-008 as revised), so the column default serves only the owner role's seeds and test fixtures, which
--    rely on it; changing it would move their due dates and nothing else.
-- 6. supplier_guard (V20261121100100, never replaced since) replaced from its live text with one change: origin never changes, as
--    id, tenant and code.
-- 7. Grants: origin is inserted, never updated; country and foreign_tax_id are inserted and updated (UC-SUP-004, a sensitive
--    change, BR-SUP-001).
--
-- No supplier names 211010105 for a reason this migration could see: no company names SUPPLIERS_FOREIGN yet
-- (V20261209040000), so a local supplier that names the account the role will name is refused at its next save or posting
-- (BR-SUP-010), not here. The demo seeds name none.
--
-- The table holds hundreds of rows per tenant at most; each ALTER takes an ACCESS EXCLUSIVE lock until the migration commits, and
-- the new checks and the unique index read every row once.

ALTER TABLE supplier
  ADD COLUMN origin text NOT NULL DEFAULT 'LOCAL' CONSTRAINT supplier_origin_value_ck CHECK (origin IN ('LOCAL', 'EXTERIOR')),
  ADD COLUMN country text NOT NULL DEFAULT 'GT' CONSTRAINT supplier_country_ck CHECK (country ~ '^[A-Z]{2}$'),
  ADD COLUMN foreign_tax_id text CONSTRAINT supplier_foreign_tax_id_ck CHECK (foreign_tax_id ~ '^[A-Z0-9]{1,30}$');

ALTER TABLE supplier ALTER COLUMN nit DROP NOT NULL;

-- BR-SUP-022, BR-SUP-007.
ALTER TABLE supplier ADD CONSTRAINT supplier_origin_ck CHECK (
  (origin = 'LOCAL' AND nit IS NOT NULL AND foreign_tax_id IS NULL AND country = 'GT')
  OR (origin = 'EXTERIOR' AND nit IS NULL AND foreign_tax_id IS NOT NULL AND country <> 'GT'));

-- BR-SUP-007: unique per country; also UC-SUP-003 E3's lookup.
ALTER TABLE supplier ADD CONSTRAINT supplier_foreign_tax_id_uq UNIQUE (tenant_id, country, foreign_tax_id);

-- BR-SUP-008 as revised.
ALTER TABLE supplier DROP CONSTRAINT supplier_vat_regime_ck;
ALTER TABLE supplier ADD CONSTRAINT supplier_vat_regime_ck CHECK (vat_regime IN ('GENERAL_12', 'PEQUENO', 'EXENTO', 'NO_APLICA'));
ALTER TABLE supplier ADD CONSTRAINT supplier_vat_regime_origin_ck CHECK (vat_regime <> 'NO_APLICA' OR origin = 'EXTERIOR');

-- BR-SUP-003, for the owner too; since slice T-SUP also BR-SUP-022: the origin never changes. The rest is the text of
-- V20261121100100 unchanged.
CREATE OR REPLACE FUNCTION supplier_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
  validated boolean;
BEGIN
  SELECT subject_type, subject_id, status INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'SUPPLIER' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'supplier %: the current round is not this supplier''s', NEW.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status IN ('PENDIENTE_VALIDACION', 'PENDIENTE_APROBACION') AND r.status <> 'OPEN' THEN
    RAISE EXCEPTION 'supplier %: a supplier under review has an open round', NEW.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'PENDIENTE_APROBACION' THEN
    SELECT EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'VALIDATE') INTO validated;
    IF NOT validated THEN
      RAISE EXCEPTION 'supplier %: awaiting approval only after validation', NEW.code USING ERRCODE = 'check_violation';
    END IF;
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE_VALIDACION' THEN
      RAISE EXCEPTION 'supplier %: a new supplier waits for review', NEW.code USING ERRCODE = 'check_violation';
    END IF;
    -- Its first round, submitted and not yet validated (db-reviewer 2026-11-21: otherwise it could never move forward).
    IF NOT EXISTS (SELECT 1 FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id AND number = 1)
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT')
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT') THEN
      RAISE EXCEPTION 'supplier %: a new supplier names its first round, just submitted', NEW.code USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code THEN
    RAISE EXCEPTION 'supplier %: id, tenant and code never change', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  -- BR-SUP-022 (slice T-SUP): the origin is chosen at the request and never changes.
  IF NEW.origin <> OLD.origin THEN
    RAISE EXCEPTION 'supplier %: the origin never changes', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'supplier %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.current_round_id <> OLD.current_round_id AND NEW.status <> 'PENDIENTE_VALIDACION' THEN
    RAISE EXCEPTION 'supplier %: a new round starts at PENDIENTE_VALIDACION', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-002: a change of the supplier's data during its round is by someone the round knows (its submitter or an editor), so
  -- segregation can bar them; the application records the EDIT step before the change.
  IF OLD.status IN ('PENDIENTE_VALIDACION', 'PENDIENTE_APROBACION') AND NEW.current_round_id = OLD.current_round_id
     AND (to_jsonb(NEW) - ARRAY['status', 'updated_at', 'updated_by', 'version'])
         IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'updated_at', 'updated_by', 'version'])
     AND NOT EXISTS (SELECT 1 FROM public.approval_step
                      WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind IN ('SUBMIT', 'EDIT')
                        AND actor_id = NEW.updated_by) THEN
    RAISE EXCEPTION 'supplier %: a change during review is recorded in the round first (BR-APR-002)', OLD.code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status IS DISTINCT FROM OLD.status THEN
    IF NEW.status = 'PENDIENTE_VALIDACION' AND NEW.current_round_id = OLD.current_round_id THEN
      RAISE EXCEPTION 'supplier %: back to review only with a new round', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'PENDIENTE_APROBACION' AND OLD.status <> 'PENDIENTE_VALIDACION' THEN
      RAISE EXCEPTION 'supplier %: awaiting approval only from review', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'ACTIVO' AND NOT (
         (OLD.status = 'PENDIENTE_APROBACION' AND r.status = 'APPROVED')
         OR (OLD.status = 'INACTIVO' AND NEW.current_round_id = OLD.current_round_id AND r.status = 'APPROVED')) THEN
      RAISE EXCEPTION 'supplier %: ACTIVO only by approval or from INACTIVO', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'RECHAZADO' AND NOT (OLD.status IN ('PENDIENTE_VALIDACION', 'PENDIENTE_APROBACION') AND r.status = 'REJECTED') THEN
      RAISE EXCEPTION 'supplier %: RECHAZADO only by a rejection', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status IN ('INACTIVO', 'BLOQUEADO') AND OLD.status <> 'ACTIVO' THEN
      RAISE EXCEPTION 'supplier %: only an active supplier is stopped', OLD.code USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- UC-SUP-003 inserts the three; UC-SUP-004 changes the country and the foreign tax id, never the origin.
GRANT INSERT (origin, country, foreign_tax_id) ON supplier TO bba_app;
GRANT UPDATE (country, foreign_tax_id) ON supplier TO bba_app;
