-- The finiquito draft (slice HR-5 stage 1 of T-PRL-HR, V338 parity build, 2026-12-19). Owning module: payroll (package prl.settlement).
-- Implements: BR-PRL-082 (a finiquito is a draft that posts nothing and pays nothing: one per labour file, overwritten by each save, its
-- typed figures stored and its computation never stored), UC-PRL-036 (save), UC-PRL-037 (see), UC-PRL-038 (list). V338:Q7 (labour items
-- provisional), V338:Q10 (the finiquito covers benefits only: the typed wages, incentive and productivity of V338's form are not kept).
-- Source: docs/decisions/lists/v338/T-PRL-HR.md, HR-5, "Entities"; ASTRA338 L38951-39028. Stamp from the parallel range 047000-048499
-- (docs/decisions/lists/v338/RECONCILE.md, section 4); re-stamped past main's latest at the final rebase if it moved.
--
-- `payroll_settlement_draft` holds one row per labour file, `ACTIVO` or `BAJA` (`payroll_settlement_draft_file_uq`, one per file and
-- tenant): `last_day` (on or after the file's hire date: the guard proves it, a CHECK cannot read another table), `cause`,
-- `severance_decision` (`SI`, `NO`, `PENDIENTE`), `basis` (3 to 200 characters), and the typed figures. Cents are `bigint` and bounded
-- (a base, a paid amount or an average component 0 to 100 000 000, severance paid outside 0 to 1 000 000 000); days are thousandths
-- (carried 0 to 1 000 000, annual 15 000 to 365 000, used 0 to 1 000 000); `average_months` 1 to 6. The bounds give the exact arithmetic
-- of the application a defined maximum (no overflow of a `Long`). Nothing computed is stored.
--
-- Full standard columns (`created_*`, `updated_*`, `version`); `saved_by` and `saved_at` are the draft's last save as V338 prints it
-- ("preparado por"), and the guard keeps them equal to `updated_by` and `updated_at` (every save replaces the whole draft).
--
-- The guard `payroll_settlement_draft_guard` holds for every role (the model is `payroll_settings_guard`): a new row is at version 1; id,
-- tenant, file and creation never change; every update raises the version by one; and on both, the file belongs to the tenant and the
-- last day is on or after its hire date (the guard relies on the application's lock of the file; a later change of the hire date does not
-- re-prove a saved draft, the next save does, and UC-PRL-037 recomputes what it reads). The row is never deleted or truncated.
--
-- Indexes, each for a named query of UseCase-PRL.md:
--   - `payroll_settlement_draft_file_uq (tenant_id, payroll_employee_id)`: UC-PRL-036's and UC-PRL-037's draft of one file, the one per
--     file, and the file's foreign key;
--   - none for UC-PRL-038's list: a company has hundreds of files, so a draft per file is hundreds of rows, sorted in the query over the
--     tenant's own rows (each sort ends in the draft's `id`).
--
-- Lock order of a save (UC-PRL-036): the labour file `FOR UPDATE` (serialising two first saves), then the draft.

CREATE TABLE payroll_settlement_draft (
  id                     uuid        PRIMARY KEY,
  tenant_id              uuid        NOT NULL REFERENCES tenant (id),
  payroll_employee_id    uuid        NOT NULL,
  last_day               date        NOT NULL CONSTRAINT payroll_settlement_draft_last_day_ck
                                       CHECK (last_day BETWEEN DATE '2000-01-01' AND DATE '2199-12-31'),
  cause                  text        NOT NULL CONSTRAINT payroll_settlement_draft_cause_ck
                                       CHECK (cause IN ('DESPIDO_INJUSTIFICADO', 'DESPIDO_JUSTIFICADO', 'DESPIDO_INDIRECTO', 'RENUNCIA', 'OTRA')),
  severance_decision     text        NOT NULL CONSTRAINT payroll_settlement_draft_decision_ck
                                       CHECK (severance_decision IN ('SI', 'NO', 'PENDIENTE')),
  basis                  text        NOT NULL CONSTRAINT payroll_settlement_draft_basis_ck
                                       CHECK (btrim(basis) = basis AND char_length(basis) BETWEEN 3 AND 200 AND basis !~ '[\x01-\x1f\x7f-\x9f]'),
  -- Cents.
  aguinaldo_base         bigint      NOT NULL CONSTRAINT payroll_settlement_draft_aguinaldo_base_ck CHECK (aguinaldo_base BETWEEN 0 AND 100000000),
  aguinaldo_paid         bigint      NOT NULL CONSTRAINT payroll_settlement_draft_aguinaldo_paid_ck CHECK (aguinaldo_paid BETWEEN 0 AND 100000000),
  bono14_base            bigint      NOT NULL CONSTRAINT payroll_settlement_draft_bono14_base_ck CHECK (bono14_base BETWEEN 0 AND 100000000),
  bono14_paid            bigint      NOT NULL CONSTRAINT payroll_settlement_draft_bono14_paid_ck CHECK (bono14_paid BETWEEN 0 AND 100000000),
  -- Days, thousandths.
  vacation_carry_days    bigint      NOT NULL CONSTRAINT payroll_settlement_draft_carry_ck CHECK (vacation_carry_days BETWEEN 0 AND 1000000),
  vacation_annual_days   bigint      NOT NULL CONSTRAINT payroll_settlement_draft_annual_ck CHECK (vacation_annual_days BETWEEN 15000 AND 365000),
  vacation_used_days     bigint      NOT NULL CONSTRAINT payroll_settlement_draft_used_ck CHECK (vacation_used_days BETWEEN 0 AND 1000000),
  -- Cents.
  vacation_base          bigint      NOT NULL CONSTRAINT payroll_settlement_draft_vacation_base_ck CHECK (vacation_base BETWEEN 0 AND 100000000),
  severance_base         bigint      NOT NULL CONSTRAINT payroll_settlement_draft_severance_base_ck CHECK (severance_base BETWEEN 0 AND 100000000),
  average_months         integer     NOT NULL CONSTRAINT payroll_settlement_draft_months_ck CHECK (average_months BETWEEN 1 AND 6),
  aguinaldo_in_average   bigint      NOT NULL CONSTRAINT payroll_settlement_draft_agu_avg_ck CHECK (aguinaldo_in_average BETWEEN 0 AND 100000000),
  bono14_in_average      bigint      NOT NULL CONSTRAINT payroll_settlement_draft_bono_avg_ck CHECK (bono14_in_average BETWEEN 0 AND 100000000),
  severance_paid_outside bigint      NOT NULL CONSTRAINT payroll_settlement_draft_outside_ck
                                       CHECK (severance_paid_outside BETWEEN 0 AND 1000000000),
  saved_by               uuid        NOT NULL,
  saved_at               timestamptz NOT NULL,
  created_at             timestamptz NOT NULL DEFAULT now(),
  created_by             uuid        NOT NULL,
  updated_at             timestamptz NOT NULL DEFAULT now(),
  updated_by             uuid,
  version                bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_settlement_draft_file_uq UNIQUE (tenant_id, payroll_employee_id),
  CONSTRAINT payroll_settlement_draft_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id)
);

CREATE FUNCTION payroll_settlement_draft_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f_hire date;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'payroll_settlement_draft: a new draft is at version 1' USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.payroll_employee_id <> OLD.payroll_employee_id
       OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
      RAISE EXCEPTION 'payroll_settlement_draft: id, tenant, file and creation never change (BR-PRL-082)' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'payroll_settlement_draft: version goes up by one' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.saved_at IS DISTINCT FROM NEW.updated_at OR NEW.saved_by IS DISTINCT FROM NEW.updated_by THEN
    RAISE EXCEPTION 'payroll_settlement_draft: the last save is the last update (BR-PRL-082)' USING ERRCODE = 'check_violation';
  END IF;
  -- The last day worked is on or after the hire (BR-PRL-082); the file is read under the tenant's RLS, so another company's is not seen.
  SELECT f.hire_date INTO f_hire FROM public.payroll_employee f WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id;
  IF f_hire IS NULL OR NEW.last_day < f_hire THEN
    RAISE EXCEPTION 'payroll_settlement_draft: the last day is on or after the file''s hire date (BR-PRL-082)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_settlement_draft_guard_tg BEFORE INSERT OR UPDATE ON payroll_settlement_draft
  FOR EACH ROW EXECUTE FUNCTION payroll_settlement_draft_guard();
CREATE TRIGGER payroll_settlement_draft_no_delete_tg BEFORE DELETE ON payroll_settlement_draft FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_settlement_draft_no_truncate_tg BEFORE TRUNCATE ON payroll_settlement_draft
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE payroll_settlement_draft ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_settlement_draft FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_settlement_draft_isolation ON payroll_settlement_draft
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-036 inserts the draft and replaces its figures; UC-PRL-037 and UC-PRL-038 read it. Nothing deletes.
GRANT SELECT ON payroll_settlement_draft TO bba_app;
GRANT INSERT (id, tenant_id, payroll_employee_id, last_day, cause, severance_decision, basis, aguinaldo_base, aguinaldo_paid, bono14_base,
  bono14_paid, vacation_carry_days, vacation_annual_days, vacation_used_days, vacation_base, severance_base, average_months,
  aguinaldo_in_average, bono14_in_average, severance_paid_outside, saved_by, saved_at, created_at, created_by, updated_at, updated_by)
  ON payroll_settlement_draft TO bba_app;
GRANT UPDATE (last_day, cause, severance_decision, basis, aguinaldo_base, aguinaldo_paid, bono14_base, bono14_paid, vacation_carry_days,
  vacation_annual_days, vacation_used_days, vacation_base, severance_base, average_months, aguinaldo_in_average, bono14_in_average,
  severance_paid_outside, saved_by, saved_at, updated_at, updated_by, version) ON payroll_settlement_draft TO bba_app;
