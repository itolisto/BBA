\ir 000_guard.sql

-- Demo labour files of the first company (slice 20a, UC-PRL-003, BR-PRL-019, BR-PRL-020; provenance: README.md). They belong to the
-- invented employees of 160_demo_employees.sql ("Colaborador demo 1" and "2", the two active ones), with invented codes, positions
-- and salaries at the 2026 minimum wage of their work centre or above it: never a real person's (V231's payroll roster is real people
-- and is not copied). One guard paid by attendance (TURNOS) and one administrator with a fixed salary and rest on Sunday, both at
-- the branch 0101 and hired in 2026. Written by human resources (rrhh@). The settings keep their defaults (no row). Idempotent: an
-- employee that already has a file is left as it is.

BEGIN;

DO $$
DECLARE
  t constant uuid := '0193a5c2-7d10-7001-8a00-000000000001';
  hr uuid;
  branch_id uuid;
  f record;
  emp uuid;
  fid uuid;
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  SELECT u.id INTO hr FROM app_user u WHERE u.tenant_id = t AND u.email = 'rrhh@example.test';
  SELECT b.id INTO branch_id FROM branch b WHERE b.tenant_id = t AND b.code = '0101';
  IF hr IS NULL OR branch_id IS NULL THEN
    RAISE EXCEPTION 'seed 170: run 030_demo_users.sql and 060_demo_dimensions.sql first';
  END IF;

  FOR f IN SELECT * FROM (VALUES
    -- employee's CUI, code, scheme, frequency, position, hire date, rest weekday, monthly salary (cents)
    ('1000000000101', 'G-0001', 'TURNOS', 'QUINCENAL', 'Agente de seguridad', DATE '2026-01-05', NULL::smallint, 400228::bigint, 1),
    ('1000000000202', 'A-0001', 'SALARIO_FIJO', 'MENSUAL', 'Asistente administrativa', DATE '2026-03-02', 7::smallint, 550000::bigint, 2)
  ) AS v (cui, code, scheme, frequency, position, hire, rest, salary, ord) ORDER BY ord
  LOOP
    SELECT e.id INTO emp FROM employee e WHERE e.tenant_id = t AND e.cui = f.cui AND e.status = 'ACTIVO';
    CONTINUE WHEN emp IS NULL;
    CONTINUE WHEN EXISTS (SELECT 1 FROM payroll_employee p WHERE p.tenant_id = t AND p.employee_id = emp);

    fid := uuidv7();
    INSERT INTO payroll_employee (id, tenant_id, employee_id, employee_code, scheme, frequency, position, hire_date, work_centre,
      activity, rest_weekday, branch_id, status, created_at, created_by, updated_at, updated_by)
    VALUES (fid, t, emp, f.code, f.scheme, f.frequency, f.position, f.hire, 'CE1', 'NO_AGRICOLA', f.rest, branch_id, 'ACTIVO',
      now() - interval '3 days', hr, now() - interval '3 days', hr);
    INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, valid_from, monthly_salary, kind, created_at, created_by)
    VALUES (uuidv7(), t, fid, f.hire, f.salary, 'INGRESO', now() - interval '3 days', hr);
  END LOOP;
END
$$;

COMMIT;
