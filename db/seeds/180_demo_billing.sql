\ir 000_guard.sql

-- A validated month of attendance for batch billing's demo (slice 21a, UC-BIL-004, UC-BIL-012; BR-PRL-023, BR-BIL-008;
-- provenance: README.md). The hotel's contract CT-HOTEL-01 (110) bills by month, so its pre-invoice needs every day of a month
-- VALIDADO: September 2026, a fixed month (so the e2e spec names it) clear of the months the e2e specs open themselves
-- (payroll.attendance: 2026-07 and 2026-08 MES, 2026-10 Q1) and of the fortnight 170 leaves ABIERTO; nothing before it has ended. Opened by rrhh@ as a MES
-- period, one import of the invented guard G-0001's attendance while it holds post 1 (a 24-hour shift every other day on post 1,
-- one 12-hour relief on post 2), then validated by operaciones@, who did none of it: the application's order (UC-PRL-047,
-- UC-PRL-011, UC-PRL-015). No pre-invoice is seeded: the e2e spec and the demo generate it. Idempotent: a period that exists is
-- left as it is; nothing is written when G-0001 held no post in the month.

BEGIN;

DO $$
DECLARE
  t constant uuid := '0193a5c2-7d10-7001-8a00-000000000001';
  hr uuid;
  ops uuid;
  today date;
  pmonth date;
  pid uuid;
  iid uuid;
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  SELECT u.id INTO hr FROM app_user u WHERE u.tenant_id = t AND u.email = 'rrhh@example.test';
  SELECT u.id INTO ops FROM app_user u WHERE u.tenant_id = t AND u.email = 'operaciones@example.test';
  IF hr IS NULL OR ops IS NULL THEN
    RAISE EXCEPTION 'seed 180: run 030_demo_users.sql and 170_demo_payroll.sql first';
  END IF;

  today := (now() AT TIME ZONE 'America/Guatemala')::date;
  pmonth := DATE '2026-09-01';
  IF today < DATE '2026-10-01'
     OR EXISTS (SELECT 1 FROM payroll_period p WHERE p.tenant_id = t AND p.period_month = pmonth) THEN
    RETURN;
  END IF;

  CREATE TEMP TABLE seed_billing_attendance ON COMMIT DROP AS
  SELECT a.payroll_employee_id, l.id AS line_id, d.day::date AS work_date,
    CASE WHEN l.number = 2 THEN 'RELEVO' ELSE 'TURNO' END AS kind,
    CASE WHEN l.number = 2 THEN 12000 ELSE 24000 END AS hours
  FROM payroll_employee g
  JOIN payroll_post_assignment a ON a.tenant_id = t AND a.payroll_employee_id = g.id
  JOIN customer_contract_line l1 ON l1.tenant_id = t AND l1.id = a.contract_line_id
  JOIN customer_contract_line l ON l.tenant_id = t AND l.contract_id = l1.contract_id AND l.number IN (1, 2) AND l.kind = 'PUESTO'
  CROSS JOIN LATERAL generate_series(pmonth, (pmonth + interval '1 month')::date - 1, interval '1 day') WITH ORDINALITY AS d (day, n)
  WHERE g.tenant_id = t AND g.employee_code = 'G-0001'
    AND d.day::date BETWEEN a.valid_from AND coalesce(a.valid_to, 'infinity'::date)
    AND d.day::date BETWEEN g.hire_date AND coalesce(g.termination_date, 'infinity'::date)
    AND ((l.number = 1 AND d.n % 2 = 1) OR (l.number = 2 AND d.n = 10));
  IF NOT EXISTS (SELECT 1 FROM seed_billing_attendance) THEN
    RETURN;
  END IF;

  pid := uuidv7();
  INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status, created_at, created_by,
    updated_at, updated_by)
  VALUES (pid, t, 'MES', pmonth, pmonth, (pmonth + interval '1 month')::date - 1, 'ABIERTO',
    now() - interval '2 days', hr, now() - interval '2 days', hr);

  -- The importer becomes a contributor (version + 1), then the import, then its rows (UC-PRL-011).
  UPDATE payroll_period SET contributors = array_append(contributors, hr), version = version + 1, updated_by = hr
  WHERE tenant_id = t AND id = pid;
  iid := uuidv7();
  INSERT INTO attendance_import (id, tenant_id, period_id, file_name, file_sha256, row_count, created_at, created_by)
  SELECT iid, t, pid, 'asistencia-demo-mes.csv', encode(sha256(convert_to('asistencia-demo-mes ' || pid::text, 'UTF8')), 'hex'),
    count(*), now() - interval '2 days', hr
  FROM seed_billing_attendance;
  INSERT INTO attendance_row (id, tenant_id, period_id, import_id, payroll_employee_id, contract_line_id, work_date, kind, status,
    start_time, end_time, hours, rest_day, holiday, last_changed_by, created_at, created_by, updated_at, updated_by)
  SELECT uuidv7(), t, pid, iid, s.payroll_employee_id, s.line_id, s.work_date, s.kind, 'PRESENTE', TIME '06:00',
    CASE WHEN s.kind = 'RELEVO' THEN TIME '18:00' ELSE TIME '06:00' END, s.hours, false,
    (extract(month FROM s.work_date), extract(day FROM s.work_date)) IN ((1, 1), (5, 1), (6, 30), (8, 15), (9, 15), (10, 20), (11, 1), (12, 25)),
    hr, now() - interval '2 days', hr, now() - interval '2 days', hr
  FROM seed_billing_attendance s
  ORDER BY s.work_date, s.kind;

  -- Validated by the operations head, who did none of it (UC-PRL-015, BR-PRL-023).
  UPDATE payroll_period SET novelty_status = 'VALIDADO', validated_by = ops, validated_at = now() - interval '1 day',
    version = version + 1, updated_at = now() - interval '1 day', updated_by = ops
  WHERE tenant_id = t AND id = pid;
END
$$;

COMMIT;
