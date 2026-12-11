-- A pay period's attendance and novedades, and their validation (slice 20c). Owning module: payroll (package prl.attendance).
-- Implements: UC-PRL-047 (open a period), UC-PRL-010..016; BR-PRL-021 (one period per company, kind and month, its dates fixed),
-- BR-PRL-022 (attendance rows), BR-PRL-023 (validated by someone who did none of it; frozen while VALIDADO), BR-PRL-011 (the
-- vacation days taken are the VACACION_DIAS novedades).
--
-- `payroll_period`: one per company, `kind` (`Q1` days 1 to 15, `Q2` 16 to the month's end, `MES` the whole month) and month (its
-- first day, `period_month`); its dates follow from them (`payroll_period_dates_ck`) and never change. Full standard columns. Its
-- guard holds for every role, `bba_owner` included:
--   - an insert is `ABIERTO` at version 1, with no validation, no reopening and no contributor;
--   - id, tenant, kind, month, dates and creation never change, and every update raises the version by one;
--   - `contributors` (the users who imported, corrected or recorded anything of the period) only grows; the application adds the
--     writer in the same update that raises the version, before it writes, and each child's guard checks the writer is there;
--   - the status moves `ABIERTO`/`REABIERTO` to `VALIDADO` (with who and when, by none of the contributors, the contributors left as
--     they are) and `VALIDADO` to `REABIERTO` (with the reason, who and when; the validation cleared); a `VALIDADO` period changes in
--     no other way.
-- `attendance_import` is append-only: one per accepted file, inserted while the period is not `VALIDADO` by a contributor. Its
-- `row_count` is proved at commit against its rows (`attendance_import_count_tg`, deferred), and a row enters only an import its
-- own transaction inserted (the import's `xmin`, the bank statement's pattern), so with rows never deleted nor moved the sum of a
-- period's `row_count` is its row count: UC-PRL-010 reads that sum (a `COUNT` of a page of 50 periods at the launch tenant's
-- volume took 98.9 ms, over `db/CLAUDE.md`'s rule 3).
-- `attendance_row`: one per employee, day, post and kind in the whole company (the unique key; a day of a file's rows lies in its
-- period), on a `PUESTO` line, of a `TURNOS` file, dated within its period, its import of the same period (composite foreign key).
-- Inserted and corrected only while the period is not `VALIDADO`, by a contributor; a correction carries its reason and leaves the
-- row's period, import, employee, post, date and holiday flag as they are; never deleted (BR-PRL-022: an import attaches rows).
-- `payroll_novelty`: one per period, file and kind; written, replaced and deleted only while the period is not `VALIDADO`, by a
-- contributor. Each child's guard reads the period `FOR SHARE`, so a write racing a validation waits for it and then refuses, and a
-- validation waits for the write and then sees its writer among the contributors.
--
-- Indexes, each for a named query of UseCase-PRL.md:
--   - `payroll_period_tenant_id_uq (tenant_id, id)`: the target of the children's composite foreign keys;
--   - `payroll_period_kind_month_uq (tenant_id, kind, period_month)`: BR-PRL-021, UC-PRL-047's insert-or-read, UC-PRL-010's
--     filters by month and kind;
--   - `payroll_period_start_idx (tenant_id, start_date, kind, id)`: UC-PRL-010's default order (`-startDate`, kind, id) and the
--     periods over a range of days (`VerifiedHours`, a few dozen a year);
--   - `attendance_import_period_uq (tenant_id, id, period_id)`: the target of the rows' foreign key (a row's import is of its period);
--   - `attendance_import_period_idx (tenant_id, period_id)`: the import's foreign key and UC-PRL-010's sum of a period's rows;
--   - `attendance_row_day_uq (tenant_id, payroll_employee_id, work_date, contract_line_id, kind)`: BR-PRL-022's duplicate
--     (UC-PRL-011 E4, UC-PRL-013 E4) and the file's foreign key;
--   - `attendance_row_period_idx (tenant_id, period_id, payroll_employee_id, work_date)`: UC-PRL-012's rows of a period by employee
--     and day, the counts of UC-PRL-010 and the period's foreign key;
--   - `attendance_row_line_idx (tenant_id, contract_line_id, work_date)`: `VerifiedHours` per line and day, `ContractReferences`
--     (a line named by a row) and the line's foreign key;
--   - `attendance_row_import_idx (tenant_id, import_id, period_id)`: the import's foreign key;
--   - `payroll_novelty_period_uq (tenant_id, period_id, payroll_employee_id, kind)`: one per kind (UC-PRL-014), a period's
--     novedades, UC-PRL-010's counts and the period's foreign key;
--   - `payroll_novelty_file_idx (tenant_id, payroll_employee_id)`: the file's vacation days taken (UC-PRL-005) and its foreign key.
-- Volume: about 9 000 rows a quincena at the launch tenant (600 guards), 24 periods a year; a request carries at most 2 500
-- rows (UC-PRL-011, under the platform's 1 MB body limit), so a quincena comes in a few imports. Measured in slice 20c:
-- `UseCase-PRL.md`, UC-PRL-010 "Counts" and UC-PRL-012.

CREATE TABLE payroll_period (
  id              uuid        PRIMARY KEY,
  tenant_id       uuid        NOT NULL REFERENCES tenant (id),
  kind            text        NOT NULL CONSTRAINT payroll_period_kind_ck CHECK (kind IN ('Q1', 'Q2', 'MES')),
  period_month    date        NOT NULL,
  start_date      date        NOT NULL,
  end_date        date        NOT NULL,
  novelty_status  text        NOT NULL CONSTRAINT payroll_period_status_ck CHECK (novelty_status IN ('ABIERTO', 'VALIDADO', 'REABIERTO')),
  validated_by    uuid,
  validated_at    timestamptz,
  reopen_reason   text        CONSTRAINT payroll_period_reopen_reason_ck
                                CHECK (btrim(reopen_reason) = reopen_reason AND char_length(reopen_reason) BETWEEN 1 AND 200
                                       AND reopen_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  reopened_by     uuid,
  reopened_at     timestamptz,
  contributors    uuid[]      NOT NULL DEFAULT '{}'
                                CONSTRAINT payroll_period_contributors_ck CHECK (array_position(contributors, NULL) IS NULL),
  created_at      timestamptz NOT NULL DEFAULT now(),
  created_by      uuid,
  updated_at      timestamptz NOT NULL DEFAULT now(),
  updated_by      uuid,
  version         bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_period_dates_ck CHECK (
    extract(day FROM period_month) = 1
    AND start_date = CASE kind WHEN 'Q2' THEN period_month + 15 ELSE period_month END
    AND end_date = CASE kind WHEN 'Q1' THEN period_month + 14 ELSE (period_month + interval '1 month')::date - 1 END),
  CONSTRAINT payroll_period_validated_ck CHECK (
    (novelty_status = 'VALIDADO') = (validated_at IS NOT NULL) AND (validated_at IS NULL) = (validated_by IS NULL)),
  CONSTRAINT payroll_period_reopened_ck CHECK (
    (reopen_reason IS NULL) = (reopened_at IS NULL) AND (reopened_at IS NULL) = (reopened_by IS NULL)
    AND (novelty_status <> 'REABIERTO' OR reopened_at IS NOT NULL)),
  CONSTRAINT payroll_period_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_period_kind_month_uq UNIQUE (tenant_id, kind, period_month)
);

CREATE INDEX payroll_period_start_idx ON payroll_period (tenant_id, start_date, kind, id);

CREATE TABLE attendance_import (
  id           uuid        PRIMARY KEY,
  tenant_id    uuid        NOT NULL REFERENCES tenant (id),
  period_id    uuid        NOT NULL,
  file_name    text        NOT NULL CONSTRAINT attendance_import_file_name_ck
                             CHECK (btrim(file_name) = file_name AND char_length(file_name) BETWEEN 1 AND 200
                                    AND file_name !~ '[\x01-\x1f\x7f-\x9f]'),
  file_sha256  text        NOT NULL CONSTRAINT attendance_import_sha_ck CHECK (file_sha256 ~ '^[0-9a-f]{64}$'),
  row_count    integer     NOT NULL CONSTRAINT attendance_import_rows_ck CHECK (row_count BETWEEN 1 AND 2500),
  -- Who imported it and when: the row is written once, so creation is its whole trace.
  created_at   timestamptz NOT NULL DEFAULT now(),
  created_by   uuid        NOT NULL,
  CONSTRAINT attendance_import_period_uq UNIQUE (tenant_id, id, period_id),
  CONSTRAINT attendance_import_period_fk FOREIGN KEY (tenant_id, period_id) REFERENCES payroll_period (tenant_id, id)
);

CREATE INDEX attendance_import_period_idx ON attendance_import (tenant_id, period_id);

CREATE TABLE attendance_row (
  id                   uuid        PRIMARY KEY,
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  period_id            uuid        NOT NULL,
  import_id            uuid        NOT NULL,
  payroll_employee_id  uuid        NOT NULL,
  contract_line_id     uuid        NOT NULL,
  work_date            date        NOT NULL,
  kind                 text        NOT NULL CONSTRAINT attendance_row_kind_ck CHECK (kind IN ('TURNO', 'RELEVO')),
  status               text        NOT NULL CONSTRAINT attendance_row_status_ck CHECK (status IN ('PRESENTE', 'AUSENCIA')),
  start_time           time,
  end_time             time,
  -- Thousandths of an hour (ADR-0005).
  hours                bigint      NOT NULL CONSTRAINT attendance_row_hours_ck CHECK (hours BETWEEN 0 AND 24000),
  rest_day             boolean     NOT NULL,
  -- From tax.api.LegalCalendar at the import, never typed (BR-PRL-022); the date never changes, so neither does it.
  holiday              boolean     NOT NULL,
  corrected_reason     text        CONSTRAINT attendance_row_reason_ck
                                     CHECK (btrim(corrected_reason) = corrected_reason AND char_length(corrected_reason) BETWEEN 1 AND 200
                                            AND corrected_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  last_changed_by      uuid        NOT NULL,
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid,
  updated_at           timestamptz NOT NULL DEFAULT now(),
  updated_by           uuid,
  version              bigint      NOT NULL DEFAULT 1,
  CONSTRAINT attendance_row_absence_ck CHECK (status = 'PRESENTE' OR hours = 0),
  CONSTRAINT attendance_row_day_uq UNIQUE (tenant_id, payroll_employee_id, work_date, contract_line_id, kind),
  CONSTRAINT attendance_row_period_fk FOREIGN KEY (tenant_id, period_id) REFERENCES payroll_period (tenant_id, id),
  CONSTRAINT attendance_row_import_fk FOREIGN KEY (tenant_id, import_id, period_id)
    REFERENCES attendance_import (tenant_id, id, period_id),
  CONSTRAINT attendance_row_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id),
  CONSTRAINT attendance_row_line_fk FOREIGN KEY (tenant_id, contract_line_id) REFERENCES customer_contract_line (tenant_id, id)
);

CREATE INDEX attendance_row_period_idx ON attendance_row (tenant_id, period_id, payroll_employee_id, work_date);
CREATE INDEX attendance_row_line_idx ON attendance_row (tenant_id, contract_line_id, work_date);
CREATE INDEX attendance_row_import_idx ON attendance_row (tenant_id, import_id, period_id);

CREATE TABLE payroll_novelty (
  id                   uuid        PRIMARY KEY,
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  period_id            uuid        NOT NULL,
  payroll_employee_id  uuid        NOT NULL,
  kind                 text        NOT NULL CONSTRAINT payroll_novelty_kind_ck
                                     CHECK (kind IN ('AUSENCIA_DIAS', 'VACACION_DIAS', 'HORAS_EXTRA', 'HORAS_DOBLES')),
  -- Thousandths of a day or of an hour (ADR-0005); a zero is no row. The bound per period is the application's (UC-PRL-014 E2):
  -- here at most 31 days of 24 hours.
  quantity             bigint      NOT NULL CONSTRAINT payroll_novelty_quantity_ck CHECK (quantity BETWEEN 1 AND 744000),
  reason               text        NOT NULL CONSTRAINT payroll_novelty_reason_ck
                                     CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 200
                                            AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  last_changed_by      uuid        NOT NULL,
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid,
  updated_at           timestamptz NOT NULL DEFAULT now(),
  updated_by           uuid,
  version              bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_novelty_period_uq UNIQUE (tenant_id, period_id, payroll_employee_id, kind),
  CONSTRAINT payroll_novelty_period_fk FOREIGN KEY (tenant_id, period_id) REFERENCES payroll_period (tenant_id, id),
  CONSTRAINT payroll_novelty_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id)
);

CREATE INDEX payroll_novelty_file_idx ON payroll_novelty (tenant_id, payroll_employee_id);

CREATE FUNCTION payroll_period_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 OR NEW.novelty_status <> 'ABIERTO' OR cardinality(NEW.contributors) <> 0 OR NEW.reopened_at IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_period: a new period is ABIERTO at version 1 with no contributor and no reopening (BR-PRL-021)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.kind <> OLD.kind OR NEW.period_month <> OLD.period_month
     OR NEW.start_date <> OLD.start_date OR NEW.end_date <> OLD.end_date
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_period %: its kind, month and dates never change (BR-PRL-021)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_period %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.contributors <@ NEW.contributors) THEN
    RAISE EXCEPTION 'payroll_period %: a contributor is never removed (BR-PRL-023)', OLD.id USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.novelty_status = 'VALIDADO' THEN
    -- Frozen: only its reopening, which leaves the contributors as they are.
    IF NEW.novelty_status <> 'REABIERTO' OR NEW.contributors <> OLD.contributors
       OR NEW.reopened_at IS NOT DISTINCT FROM OLD.reopened_at THEN
      RAISE EXCEPTION 'payroll_period %: a validated period changes only by a reopening of its own (BR-PRL-023)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.novelty_status = 'VALIDADO' THEN
    IF NEW.contributors <> OLD.contributors THEN
      RAISE EXCEPTION 'payroll_period %: nothing is recorded in the validation itself (BR-PRL-023)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.validated_by = ANY (NEW.contributors) THEN
      RAISE EXCEPTION 'payroll_period %: its validator imported, corrected or recorded something of it (BR-PRL-023)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.novelty_status <> OLD.novelty_status THEN
    RAISE EXCEPTION 'payroll_period %: only a validated period is reopened (BR-PRL-023)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.novelty_status <> 'VALIDADO'
     AND (NEW.reopen_reason IS DISTINCT FROM OLD.reopen_reason OR NEW.reopened_by IS DISTINCT FROM OLD.reopened_by
          OR NEW.reopened_at IS DISTINCT FROM OLD.reopened_at) THEN
    RAISE EXCEPTION 'payroll_period %: the reopening is written only by the reopening (BR-PRL-023)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- The period of a child row, held FOR SHARE (a validation waits for the write, a write waits for a validation), checked not
-- VALIDADO and, for a write that names its writer, with the writer among the contributors (BR-PRL-023). Answers its dates.
CREATE FUNCTION payroll_period_writable(p_tenant uuid, p_period uuid, p_writer uuid, OUT p_start date, OUT p_end date)
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  st      text;
  writers uuid[];
BEGIN
  SELECT p.novelty_status, p.contributors, p.start_date, p.end_date INTO st, writers, p_start, p_end
    FROM public.payroll_period p
   WHERE p.tenant_id = p_tenant AND p.id = p_period
     FOR SHARE;
  IF st IS NULL OR st = 'VALIDADO' THEN
    RAISE EXCEPTION 'payroll_period %: a validated period''s attendance and novedades are frozen (BR-PRL-023)', p_period
      USING ERRCODE = 'check_violation';
  END IF;
  IF p_writer IS NOT NULL AND NOT (p_writer = ANY (writers)) THEN
    RAISE EXCEPTION 'payroll_period %: its writer is one of its contributors (BR-PRL-023)', p_period USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION attendance_import_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'attendance_import %: an import is never changed (BR-PRL-022)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.payroll_period_writable(NEW.tenant_id, NEW.period_id, NEW.created_by);
  RETURN NEW;
END
$$;

-- At commit: an import holds exactly `row_count` rows (read through `attendance_row_import_idx`).
CREATE FUNCTION attendance_import_count_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n bigint;
BEGIN
  SELECT count(*) INTO n FROM public.attendance_row r WHERE r.tenant_id = NEW.tenant_id AND r.import_id = NEW.id;
  IF n <> NEW.row_count THEN
    RAISE EXCEPTION 'attendance_import %: % rows, not its row_count % (BR-PRL-022)', NEW.id, n, NEW.row_count
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE FUNCTION attendance_row_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  d_start   date;
  d_end     date;
  f_scheme  text;
  line_kind text;
BEGIN
  SELECT w.p_start, w.p_end INTO d_start, d_end FROM public.payroll_period_writable(NEW.tenant_id, NEW.period_id, NEW.last_changed_by) w;
  IF TG_OP = 'UPDATE' THEN
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.period_id <> OLD.period_id OR NEW.import_id <> OLD.import_id
       OR NEW.payroll_employee_id <> OLD.payroll_employee_id OR NEW.contract_line_id <> OLD.contract_line_id
       OR NEW.work_date <> OLD.work_date OR NEW.holiday <> OLD.holiday
       OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
      RAISE EXCEPTION 'attendance_row %: a correction changes the hours, status, kind, times and rest day only (BR-PRL-022)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'attendance_row %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.corrected_reason IS NULL THEN
      RAISE EXCEPTION 'attendance_row %: a correction carries its reason (BR-PRL-022)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.version <> 1 OR NEW.corrected_reason IS NOT NULL THEN
    RAISE EXCEPTION 'attendance_row: a new row is at version 1 with no correction' USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.attendance_import i
                 WHERE i.tenant_id = NEW.tenant_id AND i.id = NEW.import_id AND i.xmin = pg_current_xact_id()::xid) THEN
    RAISE EXCEPTION 'attendance_row: a row enters only the import its own transaction wrote (BR-PRL-022)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.work_date < d_start OR NEW.work_date > d_end THEN
    RAISE EXCEPTION 'attendance_row: a row is dated within its period (BR-PRL-022)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT f.scheme INTO f_scheme FROM public.payroll_employee f WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id;
  IF f_scheme IS DISTINCT FROM 'TURNOS' THEN
    RAISE EXCEPTION 'attendance_row: attendance is a guard''s (BR-PRL-022)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT l.kind INTO line_kind FROM public.customer_contract_line l WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.contract_line_id;
  IF line_kind IS DISTINCT FROM 'PUESTO' THEN
    RAISE EXCEPTION 'attendance_row: a row is at a post, not a rental (BR-PRL-022)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE FUNCTION payroll_novelty_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    PERFORM public.payroll_period_writable(OLD.tenant_id, OLD.period_id, NULL);
    RETURN OLD;
  END IF;
  IF TG_OP = 'UPDATE' THEN
    -- UC-PRL-014 replaces an employee's novedades (delete and insert); a row is never changed in place.
    RAISE EXCEPTION 'payroll_novelty %: replaced, never updated (BR-PRL-023)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.payroll_period_writable(NEW.tenant_id, NEW.period_id, NEW.last_changed_by);
  IF NEW.version <> 1 THEN
    RAISE EXCEPTION 'payroll_novelty: a new novelty is at version 1' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- The guards' helper is called by the application role's writes (a trigger runs as the invoker): the bootstrap revokes PUBLIC's
-- EXECUTE on the owner's functions.
GRANT EXECUTE ON FUNCTION payroll_period_writable(uuid, uuid, uuid) TO bba_app;

CREATE TRIGGER payroll_period_guard_tg BEFORE INSERT OR UPDATE ON payroll_period
  FOR EACH ROW EXECUTE FUNCTION payroll_period_guard();
CREATE TRIGGER payroll_period_no_delete_tg BEFORE DELETE ON payroll_period FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_period_no_truncate_tg BEFORE TRUNCATE ON payroll_period FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

CREATE TRIGGER attendance_import_guard_tg BEFORE INSERT OR UPDATE ON attendance_import
  FOR EACH ROW EXECUTE FUNCTION attendance_import_guard();
CREATE CONSTRAINT TRIGGER attendance_import_count_tg AFTER INSERT ON attendance_import DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION attendance_import_count_check();
CREATE TRIGGER attendance_import_no_delete_tg BEFORE DELETE ON attendance_import FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER attendance_import_no_truncate_tg BEFORE TRUNCATE ON attendance_import
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

CREATE TRIGGER attendance_row_guard_tg BEFORE INSERT OR UPDATE ON attendance_row
  FOR EACH ROW EXECUTE FUNCTION attendance_row_guard();
CREATE TRIGGER attendance_row_no_delete_tg BEFORE DELETE ON attendance_row FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER attendance_row_no_truncate_tg BEFORE TRUNCATE ON attendance_row FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

CREATE TRIGGER payroll_novelty_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON payroll_novelty
  FOR EACH ROW EXECUTE FUNCTION payroll_novelty_guard();
CREATE TRIGGER payroll_novelty_no_truncate_tg BEFORE TRUNCATE ON payroll_novelty FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE payroll_period ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_period FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_period_isolation ON payroll_period
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE attendance_import ENABLE ROW LEVEL SECURITY;
ALTER TABLE attendance_import FORCE ROW LEVEL SECURITY;
CREATE POLICY attendance_import_isolation ON attendance_import
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE attendance_row ENABLE ROW LEVEL SECURITY;
ALTER TABLE attendance_row FORCE ROW LEVEL SECURITY;
CREATE POLICY attendance_row_isolation ON attendance_row
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE payroll_novelty ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_novelty FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_novelty_isolation ON payroll_novelty
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-047 inserts a period; UC-PRL-011, 013 and 014 add their writer and raise its version; UC-PRL-015 validates it and UC-PRL-016
-- reopens it. UC-PRL-011 inserts an import and its rows; UC-PRL-013 corrects a row; UC-PRL-014 replaces an employee's novedades
-- (deleted and inserted). Nothing else deletes.
GRANT SELECT ON payroll_period TO bba_app;
GRANT INSERT (id, tenant_id, kind, period_month, start_date, end_date, novelty_status, created_at, created_by, updated_at, updated_by)
  ON payroll_period TO bba_app;
GRANT UPDATE (novelty_status, validated_by, validated_at, reopen_reason, reopened_by, reopened_at, contributors, updated_at, updated_by,
  version) ON payroll_period TO bba_app;
GRANT SELECT ON attendance_import TO bba_app;
GRANT INSERT (id, tenant_id, period_id, file_name, file_sha256, row_count, created_at, created_by) ON attendance_import TO bba_app;
GRANT SELECT ON attendance_row TO bba_app;
GRANT INSERT (id, tenant_id, period_id, import_id, payroll_employee_id, contract_line_id, work_date, kind, status, start_time, end_time,
  hours, rest_day, holiday, last_changed_by, created_at, created_by, updated_at, updated_by) ON attendance_row TO bba_app;
GRANT UPDATE (kind, status, start_time, end_time, hours, rest_day, corrected_reason, last_changed_by, updated_at, updated_by, version)
  ON attendance_row TO bba_app;
GRANT SELECT, DELETE ON payroll_novelty TO bba_app;
GRANT INSERT (id, tenant_id, period_id, payroll_employee_id, kind, quantity, reason, last_changed_by, created_at, created_by,
  updated_at, updated_by) ON payroll_novelty TO bba_app;
