-- The "Control de personal" of a fortnight: its three declarations and its confirmation (slice HR-2 stage 1 of T-PRL-HR, V338 parity build,
-- 2026-12-20). Owning module: payroll (package prl.hr). Implements: BR-PRL-075 (the roster, computed by the application; only its fingerprint
-- is stored, at the confirmation), BR-PRL-076 (the declarations and the confirmation), UC-PRL-109..111. Source:
-- docs/decisions/lists/v338/T-PRL-HR.md, HR-2, "Entities"; ASTRA338 L35619-35697, L39076-39099. Stamp from HR-2's range (RECONCILE section 4:
-- `07`, between HR-1's `06` and RUN-2's `08`), past main's latest at the final rebase. This migration creates two tables and restates nothing.
--
-- The control (`payroll_hr_control`). One per period and frequency (`payroll_hr_control_period_uq`), created by the first declaration of
-- its fortnight (the application inserts it `ON CONFLICT DO NOTHING` and then locks it `FOR UPDATE`, after the period `FOR SHARE`:
-- backend/CLAUDE.md, lock orders). `frequency` is the one the movements and the run use (`QUINCENAL`, `MENSUAL`, `MENSUAL_ANTICIPO`; the
-- period's kind a frequency runs on is the application's check, as `MovementWindow` does for a movement). The confirmation is three columns that
-- are all set or all null: `confirmed_by`, `confirmed_at` and `roster_fingerprint` (the SHA-256 of the roster as it stood, 64 lower-case hex
-- characters). A control may be confirmed again (the three columns change together, version + 1) when its roster changed, and the guard demands
-- that the three kinds have each at least one declaration before it is confirmed. Whether an answer or a confirmation is still current is never
-- stored: the application compares the fingerprints with the live movements and files each time it reads.
--
-- The declarations (`payroll_hr_declaration`). Append-only, the history V338 keeps (L35673): one row per answer a person gave, never changed
-- or deleted (the guard refuses UPDATE and the table refuses DELETE and TRUNCATE), the latest per kind and control being the answer. `kind` is
-- `ALTA`, `BAJA` or `SUSPENSION`; `answer` is the "Sí" or "No"; `fingerprint` is the SHA-256 (64 hex) of the kind's movements it saw;
-- `movement_ids` are those movements (a "Sí" has at least one, a "No" none: `payroll_hr_declaration_answer_ck`); `declared_by` and `declared_at`
-- are the person and the instant. No `version`, `created_*` or `updated_*`: an append-only record with its own who and when, as
-- `audit_event` (db/SCHEMA_NOTES.md, "Tables without the full standard columns").
--
-- Indexes, each for a named query of UseCase-PRL.md:
--   - `payroll_hr_control_period_uq (tenant_id, period_id, frequency)`: the one control of a fortnight (UC-PRL-109, 110, 111, and the gate), and the
--     period's foreign key;
--   - `payroll_hr_declaration_control_idx (tenant_id, control_id, kind, declared_at DESC, id DESC)`: the latest declaration of each kind and the
--     whole history of a control, newest first (UC-PRL-109), and the control's foreign key.
-- A company declares three answers a fortnight, a handful of rows a year: no plan beyond these indexes.
--
-- Lock order (backend/CLAUDE.md, the "Movements" bullet): the period FOR SHARE, then the control FOR UPDATE; a declaration is inserted
-- under the control's lock.

CREATE TABLE payroll_hr_control (
  id                 uuid        PRIMARY KEY,
  tenant_id          uuid        NOT NULL REFERENCES tenant (id),
  period_id          uuid        NOT NULL,
  frequency          text        NOT NULL CONSTRAINT payroll_hr_control_frequency_ck CHECK (frequency IN ('QUINCENAL', 'MENSUAL', 'MENSUAL_ANTICIPO')),
  confirmed_by       uuid,
  confirmed_at       timestamptz,
  roster_fingerprint text        CONSTRAINT payroll_hr_control_fingerprint_ck CHECK (roster_fingerprint ~ '^[0-9a-f]{64}$'),
  created_at         timestamptz NOT NULL DEFAULT now(),
  created_by         uuid        NOT NULL,
  updated_at         timestamptz NOT NULL DEFAULT now(),
  updated_by         uuid,
  version            bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_hr_control_period_uq UNIQUE (tenant_id, period_id, frequency),
  CONSTRAINT payroll_hr_control_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_hr_control_period_fk FOREIGN KEY (tenant_id, period_id) REFERENCES payroll_period (tenant_id, id),
  -- The confirmation is whole or absent.
  CONSTRAINT payroll_hr_control_confirmation_ck CHECK (
    (confirmed_by IS NULL) = (confirmed_at IS NULL) AND (confirmed_by IS NULL) = (roster_fingerprint IS NULL))
);

CREATE TABLE payroll_hr_declaration (
  id            uuid        PRIMARY KEY,
  tenant_id     uuid        NOT NULL REFERENCES tenant (id),
  control_id    uuid        NOT NULL,
  kind          text        NOT NULL CONSTRAINT payroll_hr_declaration_kind_ck CHECK (kind IN ('ALTA', 'BAJA', 'SUSPENSION')),
  answer        boolean     NOT NULL,
  fingerprint   text        NOT NULL CONSTRAINT payroll_hr_declaration_fingerprint_ck CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
  movement_ids  uuid[]      NOT NULL,
  declared_by   uuid        NOT NULL,
  declared_at   timestamptz NOT NULL,
  CONSTRAINT payroll_hr_declaration_control_fk FOREIGN KEY (tenant_id, control_id) REFERENCES payroll_hr_control (tenant_id, id),
  -- "Sí" names the movements it declares, "No" none (BR-PRL-076).
  CONSTRAINT payroll_hr_declaration_answer_ck CHECK (answer = (cardinality(movement_ids) > 0)),
  CONSTRAINT payroll_hr_declaration_ids_ck CHECK (array_position(movement_ids, NULL) IS NULL AND cardinality(movement_ids) <= 500)
);

CREATE INDEX payroll_hr_declaration_control_idx ON payroll_hr_declaration (tenant_id, control_id, kind, declared_at DESC, id DESC);

-- ---- the control's guard ---------------------------------------------------------------------------------------------------------

CREATE FUNCTION payroll_hr_control_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  declared integer;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 OR NEW.confirmed_at IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_hr_control: a new control is unconfirmed at version 1 (BR-PRL-076)' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_hr_control: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.period_id <> OLD.period_id OR NEW.frequency <> OLD.frequency
     OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'payroll_hr_control: only the confirmation changes (BR-PRL-076)' USING ERRCODE = 'check_violation';
  END IF;
  -- A confirmation is replaced by a later one, never withdrawn.
  IF OLD.confirmed_at IS NOT NULL AND (NEW.confirmed_at IS NULL OR NEW.confirmed_at < OLD.confirmed_at) THEN
    RAISE EXCEPTION 'payroll_hr_control: a confirmation is only replaced by a later one (BR-PRL-076)' USING ERRCODE = 'check_violation';
  END IF;
  -- A confirmation needs the three kinds declared at least once (the application checks that they are current).
  IF NEW.confirmed_at IS NOT NULL THEN
    SELECT count(DISTINCT d.kind) INTO declared
      FROM public.payroll_hr_declaration d WHERE d.tenant_id = NEW.tenant_id AND d.control_id = NEW.id;
    IF declared <> 3 THEN
      RAISE EXCEPTION 'payroll_hr_control: a control is confirmed only with the three declarations made (BR-PRL-076)' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_hr_control_guard_tg BEFORE INSERT OR UPDATE ON payroll_hr_control
  FOR EACH ROW EXECUTE FUNCTION payroll_hr_control_guard();
CREATE TRIGGER payroll_hr_control_no_delete_tg BEFORE DELETE ON payroll_hr_control
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_hr_control_no_truncate_tg BEFORE TRUNCATE ON payroll_hr_control
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the declarations' guard: append-only ---------------------------------------------------------------------------------------

-- A declaration names real movements: distinct ones of its tenant, its kind and its control's period and frequency.
CREATE FUNCTION payroll_hr_declaration_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  c record;
  matched integer;
BEGIN
  SELECT period_id, frequency INTO c FROM public.payroll_hr_control WHERE tenant_id = NEW.tenant_id AND id = NEW.control_id;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_hr_declaration: the control does not exist' USING ERRCODE = 'foreign_key_violation';
  END IF;
  IF cardinality(NEW.movement_ids) > 0 THEN
    SELECT count(*) INTO matched FROM public.payroll_personnel_movement m
      WHERE m.tenant_id = NEW.tenant_id AND m.id = ANY (NEW.movement_ids) AND m.kind = NEW.kind
        AND m.period_id = c.period_id AND m.frequency = c.frequency;
    IF matched <> cardinality(NEW.movement_ids) OR (SELECT count(DISTINCT x) FROM unnest(NEW.movement_ids) AS x) <> cardinality(NEW.movement_ids) THEN
      RAISE EXCEPTION 'payroll_hr_declaration: the movements are not distinct movements of the kind in the control (BR-PRL-076)'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_hr_declaration_guard_tg BEFORE INSERT ON payroll_hr_declaration
  FOR EACH ROW EXECUTE FUNCTION payroll_hr_declaration_guard();

CREATE FUNCTION payroll_hr_declaration_refuse_update() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'payroll_hr_declaration: an answer is kept as it was given; a new one is a new row (BR-PRL-076)' USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER payroll_hr_declaration_no_update_tg BEFORE UPDATE ON payroll_hr_declaration
  FOR EACH ROW EXECUTE FUNCTION payroll_hr_declaration_refuse_update();
CREATE TRIGGER payroll_hr_declaration_no_delete_tg BEFORE DELETE ON payroll_hr_declaration
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_hr_declaration_no_truncate_tg BEFORE TRUNCATE ON payroll_hr_declaration
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- row-level security and grants ------------------------------------------------------------------------------------------------

ALTER TABLE payroll_hr_control ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_hr_control FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_hr_control_isolation ON payroll_hr_control
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE payroll_hr_declaration ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_hr_declaration FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_hr_declaration_isolation ON payroll_hr_declaration
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-110 creates the control with the first declaration and appends the declarations; UC-PRL-111 confirms. Nothing deletes.
GRANT SELECT ON payroll_hr_control TO bba_app;
GRANT INSERT (id, tenant_id, period_id, frequency, created_at, created_by, updated_at, updated_by) ON payroll_hr_control TO bba_app;
GRANT UPDATE (confirmed_by, confirmed_at, roster_fingerprint, updated_at, updated_by, version) ON payroll_hr_control TO bba_app;
GRANT SELECT ON payroll_hr_declaration TO bba_app;
GRANT INSERT (id, tenant_id, control_id, kind, answer, fingerprint, movement_ids, declared_by, declared_at) ON payroll_hr_declaration TO bba_app;
