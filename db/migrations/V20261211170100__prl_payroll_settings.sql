-- The company's payroll settings (slice 20a). Owning module: payroll (package prl.settings). Implements: UC-PRL-001, UC-PRL-041;
-- BR-PRL-025 (the hour divisor), BR-PRL-029 (the provision rates). Company policy, not law: the law's values are `legal_parameter`.
--
-- One row per company, created by the first change (UC-PRL-041, `If-Match: "0"`); until then UC-PRL-001 answers the defaults at
-- version 0, as `cash_setting` does (UC-POS-008). Full standard columns.
--
-- The guard holds for every role: id, tenant and creation never change, and every update raises the version by one. A row is never
-- deleted. No index beyond the unique tenant: the row is read by its tenant alone.

CREATE TABLE payroll_settings (
  id                 uuid        PRIMARY KEY,
  tenant_id          uuid        NOT NULL REFERENCES tenant (id),
  -- Hours a monthly salary is divided by for the hourly rate: 240 = 30 days x 8 hours, the prototype's (BR-PRL-025).
  hour_divisor       integer     NOT NULL CONSTRAINT payroll_settings_hour_divisor_ck CHECK (hour_divisor BETWEEN 1 AND 744),
  -- Provision rates in basis points of the period's salary (BR-PRL-029).
  aguinaldo_bp       integer     NOT NULL CONSTRAINT payroll_settings_aguinaldo_bp_ck CHECK (aguinaldo_bp BETWEEN 0 AND 10000),
  bono14_bp          integer     NOT NULL CONSTRAINT payroll_settings_bono14_bp_ck CHECK (bono14_bp BETWEEN 0 AND 10000),
  severance_bp       integer     NOT NULL CONSTRAINT payroll_settings_severance_bp_ck CHECK (severance_bp BETWEEN 0 AND 10000),
  vacation_bp        integer     NOT NULL CONSTRAINT payroll_settings_vacation_bp_ck CHECK (vacation_bp BETWEEN 0 AND 10000),
  default_frequency  text        NOT NULL CONSTRAINT payroll_settings_frequency_ck CHECK (default_frequency IN ('QUINCENAL', 'MENSUAL')),
  created_at         timestamptz NOT NULL DEFAULT now(),
  created_by         uuid,
  updated_at         timestamptz NOT NULL DEFAULT now(),
  updated_by         uuid,
  version            bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_settings_tenant_uq UNIQUE (tenant_id)
);

CREATE FUNCTION payroll_settings_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'payroll_settings: a new row is at version 1' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_settings: id, tenant and creation never change' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_settings: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_settings_guard_tg
  BEFORE INSERT OR UPDATE ON payroll_settings
  FOR EACH ROW EXECUTE FUNCTION payroll_settings_guard();
CREATE TRIGGER payroll_settings_no_delete_tg BEFORE DELETE ON payroll_settings FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_settings_no_truncate_tg BEFORE TRUNCATE ON payroll_settings FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE payroll_settings ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_settings FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_settings_isolation ON payroll_settings
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON payroll_settings TO bba_app;
GRANT INSERT (id, tenant_id, hour_divisor, aguinaldo_bp, bono14_bp, severance_bp, vacation_bp, default_frequency, created_at,
  created_by, updated_at, updated_by) ON payroll_settings TO bba_app;
GRANT UPDATE (hour_divisor, aguinaldo_bp, bono14_bp, severance_bp, vacation_bp, default_frequency, updated_at, updated_by, version)
  ON payroll_settings TO bba_app;
