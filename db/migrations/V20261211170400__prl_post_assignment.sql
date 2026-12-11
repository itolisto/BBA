-- A guard's post from a date (slice 20b). Owning module: payroll (package prl.employee). Implements: UC-PRL-008 (assign a guard to
-- a post), UC-PRL-005 (the file's assignments), UC-PRL-009 as revised (a termination ends the open assignment); BR-PRL-022.
--
-- `payroll_post_assignment`: a `TURNOS` file's post, a `PUESTO` line of an institutional customer's contract (`partners`'
-- `customer_contract_line`, composite foreign key, NO ACTION: a named line is never deleted, BR-BIL-005), from `valid_from`, open
-- while `valid_to` is null. Append-only but for its end: inserted open, for an ACTIVO `TURNOS` file, on or after its hire date and
-- after the file's latest assignment's start, on a `PUESTO` line; its only change is `valid_to`, set once, on or after its start,
-- with who and when (`ended_*`); never deleted or truncated. One open assignment per file (`payroll_post_assignment_open_uq`): a new
-- one ends the open one the day before it starts, in the same transaction (the application ends first, then inserts). The line's
-- dates and its contract's (in force on `valid_from`) are the application's check, read under the customer's shared lock.
-- The application locks the file `FOR UPDATE` before it writes an assignment; the guard reads the file `FOR SHARE` itself, so a direct
-- SQL termination racing an assignment waits for it, as the salary's guard does.
--
-- No two of a file's assignments overlap: a new one starts after the latest start and after the latest end (the open one is ended
-- first, so its end is there to compare). The labour file's guard is restated (below) so that a direct SQL change of the file
-- keeps its assignments too: no hire date after the first one's start, no change of scheme away from `TURNOS` while one is open,
-- no termination while one is open or dated before the latest start or end.
--
-- Indexes, each for a named query of UseCase-PRL.md:
--   - `payroll_post_assignment_file_from_uq (tenant_id, payroll_employee_id, valid_from)`: a file's assignments newest first
--     (UC-PRL-005), its latest start (UC-PRL-008 E2), the post of a guard on a date (20c's attendance) and the file's foreign key;
--   - `payroll_post_assignment_open_uq (tenant_id, payroll_employee_id) WHERE valid_to IS NULL`: one open per file (BR-PRL-022);
--   - `payroll_post_assignment_line_idx (tenant_id, contract_line_id)`: the line's foreign key and `ContractReferences` (whether
--     something names a line or a contract, UC-CLI-015 A2, UC-CLI-023 A1).

CREATE TABLE payroll_post_assignment (
  id                   uuid        PRIMARY KEY,
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  payroll_employee_id  uuid        NOT NULL,
  contract_line_id     uuid        NOT NULL,
  valid_from           date        NOT NULL,
  valid_to             date,
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid,
  ended_at             timestamptz,
  ended_by             uuid,
  CONSTRAINT payroll_post_assignment_dates_ck CHECK (valid_to IS NULL OR valid_to >= valid_from),
  CONSTRAINT payroll_post_assignment_ended_ck CHECK ((valid_to IS NULL) = (ended_at IS NULL)),
  CONSTRAINT payroll_post_assignment_file_from_uq UNIQUE (tenant_id, payroll_employee_id, valid_from),
  CONSTRAINT payroll_post_assignment_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id),
  CONSTRAINT payroll_post_assignment_line_fk FOREIGN KEY (tenant_id, contract_line_id)
    REFERENCES customer_contract_line (tenant_id, id)
);

CREATE UNIQUE INDEX payroll_post_assignment_open_uq ON payroll_post_assignment (tenant_id, payroll_employee_id) WHERE valid_to IS NULL;
CREATE INDEX payroll_post_assignment_line_idx ON payroll_post_assignment (tenant_id, contract_line_id);

CREATE FUNCTION payroll_post_assignment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f_status  text;
  f_scheme  text;
  f_hire    date;
  line_kind text;
  last_from date;
  last_to   date;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.payroll_employee_id <> OLD.payroll_employee_id
       OR NEW.contract_line_id <> OLD.contract_line_id OR NEW.valid_from <> OLD.valid_from
       OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
      RAISE EXCEPTION 'payroll_post_assignment %: only its end is ever written (BR-PRL-022)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.valid_to IS NOT NULL OR NEW.valid_to IS NULL THEN
      RAISE EXCEPTION 'payroll_post_assignment %: an assignment is ended once (BR-PRL-022)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.valid_to IS NOT NULL OR NEW.ended_at IS NOT NULL OR NEW.ended_by IS NOT NULL THEN
    RAISE EXCEPTION 'payroll_post_assignment: a new assignment is open (BR-PRL-022)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT f.status, f.scheme, f.hire_date INTO f_status, f_scheme, f_hire
    FROM public.payroll_employee f
   WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id
     FOR SHARE;
  IF f_status IS DISTINCT FROM 'ACTIVO' OR f_scheme IS DISTINCT FROM 'TURNOS' THEN
    RAISE EXCEPTION 'payroll_post_assignment: only an active guard''s file takes a post (BR-PRL-022)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.valid_from < f_hire THEN
    RAISE EXCEPTION 'payroll_post_assignment: no post before the hire (BR-PRL-022)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT max(a.valid_from), max(a.valid_to) INTO last_from, last_to
    FROM public.payroll_post_assignment a
   WHERE a.tenant_id = NEW.tenant_id AND a.payroll_employee_id = NEW.payroll_employee_id;
  IF last_from IS NOT NULL AND NEW.valid_from <= last_from THEN
    RAISE EXCEPTION 'payroll_post_assignment: a new post starts after the latest one (BR-PRL-022)' USING ERRCODE = 'check_violation';
  END IF;
  -- The open one is ended before the next is inserted (the open index), so the previous end is known here: no two overlap.
  IF last_to IS NOT NULL AND NEW.valid_from <= last_to THEN
    RAISE EXCEPTION 'payroll_post_assignment: a new post starts after the previous one ends (BR-PRL-022)'
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT l.kind INTO line_kind
    FROM public.customer_contract_line l
   WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.contract_line_id;
  IF line_kind IS DISTINCT FROM 'PUESTO' THEN
    RAISE EXCEPTION 'payroll_post_assignment: a guard is assigned to a post, not a rental (BR-PRL-022)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_post_assignment_guard_tg
  BEFORE INSERT OR UPDATE ON payroll_post_assignment
  FOR EACH ROW EXECUTE FUNCTION payroll_post_assignment_guard();
CREATE TRIGGER payroll_post_assignment_no_delete_tg BEFORE DELETE ON payroll_post_assignment
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_post_assignment_no_truncate_tg BEFORE TRUNCATE ON payroll_post_assignment
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- Restated from V20261211170200 (its live text, the only definition): every clause kept, the assignments' checks added after the
-- salaries'. The file's row lock (this update's) is what an assignment's guard waits for with its `FOR SHARE`, so an assignment in
-- flight is seen here once it commits (each statement of the function reads afresh).
CREATE OR REPLACE FUNCTION payroll_employee_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  first_from date;
  last_from  date;
  post_first date;
  post_last  date;
  post_end   date;
  post_open  boolean;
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

  SELECT min(a.valid_from), max(a.valid_from), max(a.valid_to), bool_or(a.valid_to IS NULL)
    INTO post_first, post_last, post_end, post_open
    FROM public.payroll_post_assignment a
   WHERE a.tenant_id = NEW.tenant_id AND a.payroll_employee_id = NEW.id;
  IF post_first IS NOT NULL AND NEW.hire_date > post_first THEN
    RAISE EXCEPTION 'payroll_employee %: no post before the hire (BR-PRL-022)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF post_open AND NEW.scheme IS DISTINCT FROM 'TURNOS' THEN
    RAISE EXCEPTION 'payroll_employee %: a guard with a post stays in TURNOS (BR-PRL-022)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'BAJA' AND (post_open OR NEW.termination_date < post_last OR NEW.termination_date < post_end) THEN
    RAISE EXCEPTION 'payroll_employee %: the termination ends the post first, on or after its start (BR-PRL-019, BR-PRL-022)',
      OLD.employee_code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

ALTER TABLE payroll_post_assignment ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_post_assignment FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_post_assignment_isolation ON payroll_post_assignment
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-008 inserts an assignment and ends the open one; UC-PRL-009 ends it. Nothing deletes.
GRANT SELECT ON payroll_post_assignment TO bba_app;
GRANT INSERT (id, tenant_id, payroll_employee_id, contract_line_id, valid_from, created_at, created_by) ON payroll_post_assignment TO bba_app;
GRANT UPDATE (valid_to, ended_at, ended_by) ON payroll_post_assignment TO bba_app;
