\ir 000_guard.sql

-- Demo labour files of the first company (slice 20a, UC-PRL-003, BR-PRL-019, BR-PRL-020; provenance: README.md). They belong to the
-- invented employees of 160_demo_employees.sql ("Colaborador demo 1" and "2", the two active ones), with invented codes, positions
-- and salaries at the 2026 minimum wage of their work centre or above it: never a real person's (V231's payroll roster is real people
-- and is not copied). One guard paid by attendance (TURNOS) and one administrator with a fixed salary and rest on Sunday, both at
-- the branch 0101 and hired in 2026. Written by human resources (rrhh@). The settings keep their defaults (no row). The guard is paid by cheque (T-PRL P1, UC-PRL-026) and the administrator by transfer, so a payment shows both. Idempotent: an
-- employee that already has a file is left as it is.

BEGIN;

DO $$
DECLARE
  t constant uuid := '0193a5c2-7d10-7001-8a00-000000000001';
  hr uuid;
  branch_id uuid;
  f record;
  cc uuid;
  bl uuid;
  emp uuid;
  fid uuid;
  today date;
  pkind text;
  pmonth date;
  pid uuid;
  iid uuid;
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  SELECT u.id INTO hr FROM app_user u WHERE u.tenant_id = t AND u.email = 'rrhh@example.test';
  SELECT b.id INTO branch_id FROM branch b WHERE b.tenant_id = t AND b.code = '0101';
  IF hr IS NULL OR branch_id IS NULL THEN
    RAISE EXCEPTION 'seed 170: run 030_demo_users.sql and 060_demo_dimensions.sql first';
  END IF;

  FOR f IN SELECT * FROM (VALUES
    -- employee's CUI, code, scheme, frequency, position, hire date, rest weekday, monthly salary (cents), payment method, cost
    -- centre and business line codes (060)
    ('1000000000101', 'G-0001', 'TURNOS', 'QUINCENAL', 'Agente de seguridad', DATE '2026-01-05', NULL::smallint, 400228::bigint, 'CHEQUE', '03', '08', 1),
    ('1000000000202', 'A-0001', 'SALARIO_FIJO', 'MENSUAL', 'Asistente administrativa', DATE '2026-03-02', 7::smallint, 550000::bigint, 'TRANSFERENCIA', '01', '08', 2),
    ('1000000000404', 'A-0002', 'SALARIO_FIJO', 'MENSUAL_ANTICIPO', 'Analista administrativo', DATE '2026-03-02', 7::smallint, 600000::bigint, 'TRANSFERENCIA', '01', '08', 3)
  ) AS v (cui, code, scheme, frequency, position, hire, rest, salary, method, cost_centre, business_line, ord) ORDER BY ord
  LOOP
    SELECT e.id INTO emp FROM employee e WHERE e.tenant_id = t AND e.cui = f.cui AND e.status = 'ACTIVO';
    CONTINUE WHEN emp IS NULL;
    SELECT c.id INTO cc FROM cost_center c WHERE c.tenant_id = t AND c.code = f.cost_centre;
    SELECT b.id INTO bl FROM business_line b WHERE b.tenant_id = t AND b.code = f.business_line;
    IF cc IS NULL OR bl IS NULL THEN
      RAISE EXCEPTION 'seed 170: run 060_demo_dimensions.sql first';
    END IF;
    IF EXISTS (SELECT 1 FROM payroll_employee p WHERE p.tenant_id = t AND p.employee_id = emp) THEN
      -- A file seeded before P2: it gets its dimensions (BR-PRL-041), nothing else changes.
      UPDATE payroll_employee p SET cost_centre_id = cc, business_line_id = bl, updated_by = hr, version = p.version + 1
      WHERE p.tenant_id = t AND p.employee_id = emp AND (p.cost_centre_id IS NULL OR p.business_line_id IS NULL);
      CONTINUE;
    END IF;

    fid := uuidv7();
    INSERT INTO payroll_employee (id, tenant_id, employee_id, employee_code, scheme, frequency, position, hire_date, work_centre,
      activity, rest_weekday, branch_id, cost_centre_id, business_line_id, payment_method, status, created_at, created_by, updated_at,
      updated_by)
    VALUES (fid, t, emp, f.code, f.scheme, f.frequency, f.position, f.hire, 'CE1', 'NO_AGRICOLA', f.rest, branch_id, cc, bl, f.method,
      'ACTIVO', now() - interval '3 days', hr, now() - interval '3 days', hr);
    INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, valid_from, monthly_salary, kind, created_at, created_by)
    VALUES (uuidv7(), t, fid, f.hire, f.salary, 'INGRESO', now() - interval '3 days', hr);
  END LOOP;

  -- Slice 20b (UC-PRL-008, BR-PRL-022): the guard G-0001 on the hotel's first post (110), from the hire date or the contract's
  -- start when later. Only while the file has no assignment.
  INSERT INTO payroll_post_assignment (id, tenant_id, payroll_employee_id, contract_line_id, valid_from, created_at, created_by)
  SELECT uuidv7(), t, p.id, l.id, greatest(p.hire_date, coalesce(l.valid_from, cc.valid_from, p.hire_date)),
    now() - interval '2 days', hr
  FROM payroll_employee p
  JOIN customer_contract cc ON cc.tenant_id = t AND cc.reference = 'CT-HOTEL-01'
  JOIN customer_contract_line l ON l.tenant_id = t AND l.contract_id = cc.id AND l.number = 1 AND l.kind = 'PUESTO'
  WHERE p.tenant_id = t AND p.employee_code = 'G-0001' AND p.status = 'ACTIVO'
    AND NOT EXISTS (SELECT 1 FROM payroll_post_assignment a WHERE a.tenant_id = t AND a.payroll_employee_id = p.id);

  -- Slice 20c (UC-PRL-047, UC-PRL-011; BR-PRL-021..023): the fortnight before today's, opened by rrhh and left ABIERTO for the
  -- operations head to validate, with an import of the guard G-0001's attendance on the hotel's posts: a shift every other day on
  -- post 1 while assigned, one absence, and one relief on post 2. Only when the period does not exist yet; nothing when G-0001 held no
  -- post in it (a seed run in the first days of January). The holiday mark follows tax.api.LegalCalendar's fixed days (Holy Week
  -- never falls in a fortnight the seed opens late in the year, and an earlier date with it is not marked).
  today := (now() AT TIME ZONE 'America/Guatemala')::date;
  IF extract(day FROM today) <= 15 THEN
    pkind := 'Q2';
    pmonth := (date_trunc('month', today) - interval '1 month')::date;
  ELSE
    pkind := 'Q1';
    pmonth := date_trunc('month', today)::date;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM payroll_period p WHERE p.tenant_id = t AND p.kind = pkind AND p.period_month = pmonth) THEN
    pid := uuidv7();
    INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status, created_at, created_by,
      updated_at, updated_by)
    VALUES (pid, t, pkind, pmonth, CASE pkind WHEN 'Q2' THEN pmonth + 15 ELSE pmonth END,
      CASE pkind WHEN 'Q1' THEN pmonth + 14 ELSE (pmonth + interval '1 month')::date - 1 END, 'ABIERTO',
      now() - interval '1 day', hr, now() - interval '1 day', hr);

    CREATE TEMP TABLE seed_attendance ON COMMIT DROP AS
    SELECT a.payroll_employee_id, l.id AS line_id, d.day::date AS work_date,
      CASE WHEN l.number = 2 THEN 'RELEVO' ELSE 'TURNO' END AS kind,
      CASE WHEN l.number = 1 AND d.n = 4 THEN 'AUSENCIA' ELSE 'PRESENTE' END AS status,
      CASE WHEN l.number = 2 THEN 12000 WHEN d.n = 4 THEN 0 ELSE 24000 END AS hours
    FROM payroll_period p
    JOIN payroll_employee g ON g.tenant_id = t AND g.employee_code = 'G-0001'
    JOIN payroll_post_assignment a ON a.tenant_id = t AND a.payroll_employee_id = g.id
    JOIN customer_contract_line l1 ON l1.tenant_id = t AND l1.id = a.contract_line_id
    JOIN customer_contract_line l ON l.tenant_id = t AND l.contract_id = l1.contract_id AND l.number IN (1, 2) AND l.kind = 'PUESTO'
    CROSS JOIN LATERAL generate_series(p.start_date, p.end_date, interval '1 day') WITH ORDINALITY AS d (day, n)
    WHERE p.tenant_id = t AND p.id = pid
      AND d.day::date BETWEEN a.valid_from AND coalesce(a.valid_to, 'infinity'::date)
      AND d.day::date BETWEEN g.hire_date AND coalesce(g.termination_date, 'infinity'::date)
      AND ((l.number = 1 AND d.n % 2 = 0) OR (l.number = 2 AND d.n = 5));

    IF EXISTS (SELECT 1 FROM seed_attendance) THEN
      -- The application's order (UC-PRL-011): the importer becomes a contributor (version + 1), then the import, then its rows.
      UPDATE payroll_period SET contributors = array_append(contributors, hr), version = version + 1, updated_by = hr
      WHERE tenant_id = t AND id = pid;
      iid := uuidv7();
      INSERT INTO attendance_import (id, tenant_id, period_id, file_name, file_sha256, row_count, created_at, created_by)
      SELECT iid, t, pid, 'asistencia-demo.csv', encode(sha256(convert_to('asistencia-demo ' || pid::text, 'UTF8')), 'hex'),
        count(*), now() - interval '1 day', hr
      FROM seed_attendance;
      INSERT INTO attendance_row (id, tenant_id, period_id, import_id, payroll_employee_id, contract_line_id, work_date, kind, status,
        start_time, end_time, hours, rest_day, holiday, last_changed_by, created_at, created_by, updated_at, updated_by)
      SELECT uuidv7(), t, pid, iid, s.payroll_employee_id, s.line_id, s.work_date, s.kind, s.status,
        CASE WHEN s.status = 'PRESENTE' THEN TIME '06:00' END,
        CASE WHEN s.status = 'AUSENCIA' THEN NULL WHEN s.kind = 'RELEVO' THEN TIME '18:00' ELSE TIME '06:00' END,
        s.hours, false,
        (extract(month FROM s.work_date), extract(day FROM s.work_date)) IN ((1, 1), (5, 1), (6, 30), (8, 15), (9, 15), (10, 20), (11, 1), (12, 25)),
        hr, now() - interval '1 day', hr, now() - interval '1 day', hr
      FROM seed_attendance s
      ORDER BY s.work_date, s.kind;
    END IF;
  END IF;
END
$$;

COMMIT;
