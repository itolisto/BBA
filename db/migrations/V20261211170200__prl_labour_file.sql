-- The labour file and its dated salaries (slice 20a). Owning module: payroll (package prl.employee). Implements: UC-PRL-003..007,
-- UC-PRL-009; BR-PRL-019 (one file per employee partner, a company code, BAJA final), BR-PRL-020 (dated salaries, never changed in
-- place; the minimum wage is the application's check, read from `legal_parameter` at the salary's date, BR-PRL-038, so a fixture or
-- seed dated before the first loaded minimum is not refused by the database), BR-PRL-017.
--
-- `payroll_employee`, one per employee partner (`partners`' `employee`, composite foreign key; a partner is never deleted). Full
-- standard columns. Its guard holds for every role, `bba_owner` included:
--   - an insert is ACTIVO at version 1 with no termination;
--   - id, tenant, employee and creation never change, and every update raises the version by one;
--   - a BAJA file never changes again (a re-hire is not designed); a status change is only ACTIVO to BAJA, and carries the
--     termination's date and reason (`payroll_employee_termination_ck`), on or after the latest salary's start;
--   - the hire date never passes the first salary's start (no salary before the hire).
-- `payroll_salary` is append-only: inserted for an ACTIVO file, on or after its hire date, never updated, deleted or truncated. The
-- first row of a file is its `INGRESO` (one per file, a partial unique index) and every later one a `CAMBIO` after it, with a reason.
-- The application locks the file `FOR UPDATE` before it writes a salary; the guard reads the file `FOR SHARE` itself, so a direct
-- SQL termination or hire-date change racing a salary waits for it and then refuses (db-reviewer 2026-12-11).
--
-- Indexes, each for a named query of UseCase-PRL.md:
--   - `payroll_employee_tenant_id_uq (tenant_id, id)`: the target of the composite foreign keys naming a file (salaries; 20b's
--     assignments, 20c's attendance and novedades);
--   - `payroll_employee_employee_uq (tenant_id, employee_id)`: BR-PRL-019, one file per partner (UC-PRL-003 E4), the partner's
--     foreign key, and UC-PRL-004's `q` once `partners` answers the matching employees;
--   - `payroll_employee_code_uq (tenant_id, employee_code)`: the code unique (UC-PRL-003 E4, UC-PRL-006 E4), UC-PRL-004's default
--     sort, and 20c's attendance rows read by code;
--   - `payroll_employee_status_idx (tenant_id, status, employee_code, id)`: UC-PRL-004's status filter in code order;
--   - `payroll_employee_hire_idx (tenant_id, hire_date, id)`: UC-PRL-004's sort by hire date;
--   - `payroll_employee_branch_idx (tenant_id, branch_id)`: UC-PRL-004's branch filter and the branch's foreign key;
--   - partial indexes on the optional cost centre, business line and project: their foreign keys (db/CLAUDE.md, "Indexes").
--   - `payroll_salary_file_from_uq (tenant_id, payroll_employee_id, valid_from)`: BR-PRL-020 (one salary per date, UC-PRL-007 E2),
--     the salary in force on a date (the latest start on or before it), the history newest first and the file's foreign key.
-- A company has hundreds of files (about 600 at the launch tenant) and a few salaries each a year.

CREATE TABLE payroll_employee (
  id                  uuid        PRIMARY KEY,
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  employee_id         uuid        NOT NULL,
  -- The company's own code (BR-PRL-019): what a SOCIO customer's employee_code matches (BR-PRL-034), the customer's shape.
  employee_code       text        NOT NULL CONSTRAINT payroll_employee_code_ck
                                    CHECK (btrim(employee_code) = employee_code AND char_length(employee_code) BETWEEN 1 AND 20
                                           AND employee_code !~ '[\x01-\x1f\x7f-\x9f]'),
  scheme              text        NOT NULL CONSTRAINT payroll_employee_scheme_ck CHECK (scheme IN ('TURNOS', 'SALARIO_FIJO')),
  frequency           text        NOT NULL CONSTRAINT payroll_employee_frequency_ck CHECK (frequency IN ('QUINCENAL', 'MENSUAL')),
  position            text        NOT NULL CONSTRAINT payroll_employee_position_ck
                                    CHECK (btrim(position) = position AND char_length(position) BETWEEN 1 AND 80
                                           AND position !~ '[\x01-\x1f\x7f-\x9f]'),
  hire_date           date        NOT NULL,
  termination_date    date,
  termination_reason  text        CONSTRAINT payroll_employee_termination_reason_ck
                                    CHECK (btrim(termination_reason) = termination_reason
                                           AND char_length(termination_reason) BETWEEN 1 AND 200
                                           AND termination_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  work_centre         text        NOT NULL CONSTRAINT payroll_employee_work_centre_ck CHECK (work_centre IN ('CE1', 'CE2')),
  activity            text        NOT NULL CONSTRAINT payroll_employee_activity_ck
                                    CHECK (activity IN ('NO_AGRICOLA', 'AGRICOLA', 'EXPORTADORA')),
  igss_number         text        CONSTRAINT payroll_employee_igss_ck CHECK (igss_number ~ '^[0-9]{1,20}$'),
  -- 1 Monday to 7 Sunday (ISO); a guard's rest days come from the attendance file.
  rest_weekday        smallint    CONSTRAINT payroll_employee_rest_weekday_ck CHECK (rest_weekday BETWEEN 1 AND 7),
  branch_id           uuid        NOT NULL,
  cost_centre_id      uuid,
  business_line_id    uuid,
  project_id          uuid,
  status              text        NOT NULL CONSTRAINT payroll_employee_status_ck CHECK (status IN ('ACTIVO', 'BAJA')),
  created_at          timestamptz NOT NULL DEFAULT now(),
  created_by          uuid,
  updated_at          timestamptz NOT NULL DEFAULT now(),
  updated_by          uuid,
  version             bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_employee_termination_ck CHECK (
    (status = 'BAJA') = (termination_date IS NOT NULL) AND (termination_date IS NULL) = (termination_reason IS NULL)
    AND (termination_date IS NULL OR termination_date >= hire_date)),
  CONSTRAINT payroll_employee_rest_ck CHECK (scheme = 'SALARIO_FIJO' OR rest_weekday IS NULL),
  CONSTRAINT payroll_employee_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_employee_employee_uq UNIQUE (tenant_id, employee_id),
  CONSTRAINT payroll_employee_code_uq UNIQUE (tenant_id, employee_code),
  CONSTRAINT payroll_employee_employee_fk FOREIGN KEY (tenant_id, employee_id) REFERENCES employee (tenant_id, id),
  CONSTRAINT payroll_employee_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT payroll_employee_cost_centre_fk FOREIGN KEY (tenant_id, cost_centre_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT payroll_employee_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT payroll_employee_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id)
);

CREATE INDEX payroll_employee_status_idx ON payroll_employee (tenant_id, status, employee_code, id);
CREATE INDEX payroll_employee_hire_idx ON payroll_employee (tenant_id, hire_date, id);
CREATE INDEX payroll_employee_branch_idx ON payroll_employee (tenant_id, branch_id);
CREATE INDEX payroll_employee_cost_centre_idx ON payroll_employee (tenant_id, cost_centre_id) WHERE cost_centre_id IS NOT NULL;
CREATE INDEX payroll_employee_business_line_idx ON payroll_employee (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;
CREATE INDEX payroll_employee_project_idx ON payroll_employee (tenant_id, project_id) WHERE project_id IS NOT NULL;

CREATE TABLE payroll_salary (
  id                   uuid        PRIMARY KEY,
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  payroll_employee_id  uuid        NOT NULL,
  valid_from           date        NOT NULL,
  -- Cents a month (BR-PRL-020); up to Q1,000,000.00.
  monthly_salary       bigint      NOT NULL CONSTRAINT payroll_salary_amount_ck CHECK (monthly_salary BETWEEN 1 AND 100000000),
  kind                 text        NOT NULL CONSTRAINT payroll_salary_kind_ck CHECK (kind IN ('INGRESO', 'CAMBIO')),
  reason               text        CONSTRAINT payroll_salary_reason_ck
                                     CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 200
                                            AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  -- Who set it and when: the row is written once, so creation is its whole trace.
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid,
  CONSTRAINT payroll_salary_reason_kind_ck CHECK (kind = 'INGRESO' OR reason IS NOT NULL),
  CONSTRAINT payroll_salary_file_from_uq UNIQUE (tenant_id, payroll_employee_id, valid_from),
  CONSTRAINT payroll_salary_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id)
);

-- One INGRESO per file: the opening's salary.
CREATE UNIQUE INDEX payroll_salary_first_uq ON payroll_salary (tenant_id, payroll_employee_id) WHERE kind = 'INGRESO';

CREATE FUNCTION payroll_employee_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  first_from date;
  last_from  date;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 OR NEW.status <> 'ACTIVO' THEN
      RAISE EXCEPTION 'payroll_employee %: a new file is ACTIVO at version 1 (BR-PRL-019)', NEW.employee_code
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.employee_id <> OLD.employee_id
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_employee %: id, tenant, employee and creation never change', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_employee %: version goes up by one', OLD.employee_code USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'BAJA' THEN
    RAISE EXCEPTION 'payroll_employee %: a terminated file never changes (BR-PRL-019)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;

  SELECT min(s.valid_from), max(s.valid_from) INTO first_from, last_from
    FROM public.payroll_salary s
   WHERE s.tenant_id = NEW.tenant_id AND s.payroll_employee_id = NEW.id;
  IF first_from IS NOT NULL AND NEW.hire_date > first_from THEN
    RAISE EXCEPTION 'payroll_employee %: no salary before the hire (BR-PRL-020)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'BAJA' AND last_from IS NOT NULL AND NEW.termination_date < last_from THEN
    RAISE EXCEPTION 'payroll_employee %: ended before its latest salary (BR-PRL-019)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_employee_guard_tg
  BEFORE INSERT OR UPDATE ON payroll_employee
  FOR EACH ROW EXECUTE FUNCTION payroll_employee_guard();
CREATE TRIGGER payroll_employee_no_delete_tg BEFORE DELETE ON payroll_employee FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_employee_no_truncate_tg BEFORE TRUNCATE ON payroll_employee FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

CREATE FUNCTION payroll_salary_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f_status text;
  f_hire   date;
  first_from date;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'payroll_salary %: a salary is never changed (BR-PRL-020)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  -- Shared, so a termination or a hire-date change of the file waits for this salary and then sees it (a direct SQL change
  -- included; the application already holds the file FOR UPDATE).
  SELECT f.status, f.hire_date INTO f_status, f_hire
    FROM public.payroll_employee f
   WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id
     FOR SHARE;
  IF f_status IS DISTINCT FROM 'ACTIVO' THEN
    RAISE EXCEPTION 'payroll_salary: only an active file takes a salary (BR-PRL-019)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.valid_from < f_hire THEN
    RAISE EXCEPTION 'payroll_salary: no salary before the hire (BR-PRL-020)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT min(s.valid_from) INTO first_from
    FROM public.payroll_salary s
   WHERE s.tenant_id = NEW.tenant_id AND s.payroll_employee_id = NEW.payroll_employee_id;
  IF NEW.kind = 'INGRESO' AND first_from IS NOT NULL THEN
    RAISE EXCEPTION 'payroll_salary: the opening salary is the first (BR-PRL-020)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.kind = 'CAMBIO' AND (first_from IS NULL OR NEW.valid_from <= first_from) THEN
    RAISE EXCEPTION 'payroll_salary: a change follows the opening salary (BR-PRL-020)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_salary_guard_tg
  BEFORE INSERT OR UPDATE ON payroll_salary
  FOR EACH ROW EXECUTE FUNCTION payroll_salary_guard();
CREATE TRIGGER payroll_salary_no_delete_tg BEFORE DELETE ON payroll_salary FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_salary_no_truncate_tg BEFORE TRUNCATE ON payroll_salary FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE payroll_employee ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_employee FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_employee_isolation ON payroll_employee
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE payroll_salary ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_salary FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_salary_isolation ON payroll_salary
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-003 inserts a file; UC-PRL-006 changes its data, UC-PRL-009 ends it; UC-PRL-003 and UC-PRL-007 insert salaries. Nothing
-- deletes; a salary is never updated (no grant).
GRANT SELECT ON payroll_employee TO bba_app;
GRANT INSERT (id, tenant_id, employee_id, employee_code, scheme, frequency, position, hire_date, work_centre, activity, igss_number,
  rest_weekday, branch_id, cost_centre_id, business_line_id, project_id, status, created_at, created_by, updated_at, updated_by)
  ON payroll_employee TO bba_app;
GRANT UPDATE (employee_code, scheme, frequency, position, hire_date, termination_date, termination_reason, work_centre, activity,
  igss_number, rest_weekday, branch_id, cost_centre_id, business_line_id, project_id, status, updated_at, updated_by, version)
  ON payroll_employee TO bba_app;
GRANT SELECT ON payroll_salary TO bba_app;
GRANT INSERT (id, tenant_id, payroll_employee_id, valid_from, monthly_salary, kind, reason, created_at, created_by)
  ON payroll_salary TO bba_app;
