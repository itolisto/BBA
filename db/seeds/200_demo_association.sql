\ir 000_guard.sql

-- The demo association's member services (T-ASOC S1, ADR-0030, UC-ASO-001..014), in its tenant only (...0003): the settings that make
-- the company an association, the initial rates table, two default accounts and eight SYNTHETIC members ("Asociado demo N", codes
-- ASD-NNN, addresses at example.test) in every status. No name, code, salary or account number of the V338 payload is read or copied.
-- Needs 025, 030, 045 and the association_* tables (aso_core, aso_savings). Idempotent: a company that already has settings is left as it is,
-- and one that already has savings records keeps them (T-ASOC S2: two months of payroll savings, a deposit and a withdrawal, below).
--
-- PROVISIONAL, for the accountant and the Board: the Gerencia's limit (Q50,000.00, "Límite provisional de prueba"), the initial rates
-- (the first and third loan bands at 1450 and 1350 bps, vehicle at 1200 bps; the Q100,000.01-101,000.00 band and the savings yield undefined = "Por definir", T-ASOC list) and the
-- default accounts (only the two the chart names plainly; the other seven stay unset until the accountant chooses).

BEGIN;

DO $$
DECLARE
  t constant uuid := '0193a5c2-7d10-7001-8a00-000000000003';
  op uuid;
  mgr uuid;
  n int;
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  IF EXISTS (SELECT 1 FROM association_settings WHERE tenant_id = t) THEN
    RETURN;
  END IF;
  SELECT id INTO op FROM app_user WHERE tenant_id = t AND email = 'operaciones3@example.test';
  SELECT id INTO mgr FROM app_user WHERE tenant_id = t AND email = 'gerencia3@example.test';
  IF op IS NULL OR mgr IS NULL THEN
    RAISE EXCEPTION 'seed 200: run 025_demo_asoc_profiles.sql and 030_demo_users.sql first';
  END IF;
  IF (SELECT count(*) FROM account WHERE tenant_id = t AND code IN ('312', '42102')) <> 2 THEN
    RAISE EXCEPTION 'seed 200: run 045_demo_asoc_chart.sql first';
  END IF;

  INSERT INTO association_settings (tenant_id, approval_limit, limit_reference, limit_set_by, limit_set_at, created_by, updated_by)
  VALUES (t, 5000000, 'Límite provisional de prueba', op, now(), op, op);

  INSERT INTO association_account_default (tenant_id, key, account_id)
  SELECT t, v.key, a.id
  FROM (VALUES ('EMPLOYER_CONTRIBUTION', '312'), ('INTEREST_INCOME', '42102')) AS v (key, code)
  JOIN account a ON a.tenant_id = t AND a.code = v.code;

  -- Initial rates ("Base inicial", before any Board act); the savings yield is "Por definir" (a null rate).
  INSERT INTO association_rate_agreement (tenant_id, band, rate_bps, effective_on, act_reference, reason, recorded_by)
  VALUES (t, 'HASTA_100K', 1450, DATE '2026-01-01', 'Base inicial', 'Tasa inicial de prueba', NULL),
         (t, 'TRAMO_100K_101K', NULL, DATE '2026-01-01', 'Base inicial', 'Por definir por la Junta', NULL),
         (t, 'MAYOR_101K', 1350, DATE '2026-01-01', 'Base inicial', 'Tasa inicial de prueba', NULL),
         (t, 'VEHICULO', 1200, DATE '2026-01-01', 'Base inicial', 'Tasa inicial de prueba', NULL),
         (t, 'RENDIMIENTO_AHORRO', NULL, DATE '2026-01-01', 'Base inicial', 'Por definir por la Junta', NULL);

  -- Eight members, one more than the highest number each, in every status. Bank details are set by operaciones3 and, for some,
  -- verified by gerencia3 (another person, BR-ASO-004). The numbers are invented.
  INSERT INTO association_member (tenant_id, member_number, employer_code, legacy_code, name, position, area, work_email, hired_on,
                                  affiliated_on, left_on, status, bank_code, bank_name, bank_account_type, bank_account_number,
                                  created_by, updated_by)
  VALUES
    (t, 'ASO-2026-000001', 'ASD-001', 'LEG-001', 'Asociado demo 1', 'Analista', 'Operaciones', 'asociado1@example.test', '2018-03-01', '2019-01-15', NULL, 'ACTIVO', 'BI', 'Banco Industrial', 'MONETARIA', '100-000001-1', op, op),
    (t, 'ASO-2026-000002', 'ASD-002', NULL, 'Asociado demo 2', 'Supervisor', 'Operaciones', 'asociado2@example.test', '2017-06-01', '2018-02-01', NULL, 'ACTIVO', 'BAC', 'BAC Credomatic', 'AHORRO', '200-000002-2', op, op),
    (t, 'ASO-2026-000003', 'ASD-003', NULL, 'Asociado demo 3', 'Contador', 'Finanzas', 'asociado3@example.test', '2020-01-10', '2021-03-01', NULL, 'ACTIVO', 'GYT', 'G&T Continental', 'MONETARIA', '300-000003-3', op, op),
    (t, 'ASO-2026-000004', 'ASD-004', NULL, 'Asociado demo 4', 'Asistente', 'Administración', 'asociado4@example.test', '2022-05-02', '2022-06-01', NULL, 'ACTIVO', NULL, NULL, NULL, NULL, op, op),
    (t, 'ASO-2026-000005', 'ASD-005', NULL, 'Asociado demo 5', 'Auxiliar', 'Bodega', 'asociado5@example.test', '2026-09-01', NULL, NULL, 'POR_CONFIRMAR', NULL, NULL, NULL, NULL, op, op),
    (t, 'ASO-2026-000006', 'ASD-006', NULL, 'Asociado demo 6', 'Auxiliar', 'Bodega', NULL, '2026-10-15', NULL, NULL, 'POR_CONFIRMAR', 'BANRURAL', 'Banrural', 'AHORRO', '400-000006-6', op, op),
    (t, 'ASO-2026-000007', 'ASD-007', 'LEG-007', 'Asociado demo 7', 'Guardia', 'Seguridad', NULL, '2016-02-01', '2016-03-01', NULL, 'ACTIVO', 'PROMERICA', 'Banco Promerica', 'MONETARIA', '500-000007-7', op, op),
    (t, 'ASO-2026-000008', 'ASD-008', NULL, 'Asociado demo 8', 'Guardia', 'Seguridad', NULL, '2019-08-01', '2019-09-01', NULL, 'ACTIVO', NULL, NULL, NULL, NULL, op, op);

  -- The numbers are `ASO-YYYY-NNNNNN` (BR-NUM-002, BR-ASO-003): the counter of 2026 is moved up one by one to the eight members, so the first member
  -- the API creates this year is the ninth (the pattern of 160_demo_employees.sql).
  FOR i IN 1..8 LOOP  -- a counter starts at 1 and moves up by one (number_sequence's triggers)
    INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES (t, 'ASO', 2026, 1)
    ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1;
  END LOOP;

  -- The first three members' details are verified by another person; member 7's stay unverified.
  UPDATE association_member
     SET bank_verified_by = mgr, bank_verified_at = now(), updated_by = mgr
   WHERE tenant_id = t AND member_number IN ('ASO-2026-000001', 'ASO-2026-000002', 'ASO-2026-000003');

  -- Payroll instructions (append-only): the active members enabled from their affiliation month on; member 2 raises its extraordinary
  -- deduction later; member 4's is pending; member 7 left, so its last one is suspended from the leaving month.
  INSERT INTO association_payroll_instruction (tenant_id, member_id, effective_month, state, base_salary, ordinary_bps, extra_mode,
                                               extra_bps, extra_amount, other_amount, other_label, created_by)
  SELECT t, m.id, v.month, v.state, v.base_salary, v.ordinary_bps, v.extra_mode, v.extra_bps, v.extra_amount, v.other_amount, v.other_label, op
  FROM (VALUES
    ('ASO-2026-000001', '2026-01', 'HABILITADA', 450000, 500, 'NO_APLICA', NULL::int, NULL::bigint, 0, NULL::text),
    ('ASO-2026-000002', '2026-01', 'HABILITADA', 600000, 600, 'NO_APLICA', NULL, NULL, 0, NULL),
    ('ASO-2026-000002', '2026-07', 'HABILITADA', 600000, 600, 'PORCENTAJE', 1000, NULL, 0, NULL),
    ('ASO-2026-000003', '2026-01', 'HABILITADA', 800000, 400, 'MONTO_FIJO', NULL, 20000, 5000, 'Seguro'),
    ('ASO-2026-000004', '2026-01', 'PENDIENTE', 0, 0, 'NO_APLICA', NULL, NULL, 0, NULL),
    ('ASO-2026-000007', '2026-01', 'HABILITADA', 500000, 500, 'NO_APLICA', NULL, NULL, 0, NULL),
    ('ASO-2026-000007', '2026-03', 'SUSPENDIDA', 500000, 500, 'NO_APLICA', NULL, NULL, 0, NULL)
  ) AS v (member_number, month, state, base_salary, ordinary_bps, extra_mode, extra_bps, extra_amount, other_amount, other_label)
  JOIN association_member m ON m.tenant_id = t AND m.member_number = v.member_number
  ORDER BY v.member_number, v.month;

  -- The two leavers are inserted ACTIVO (an enabled instruction needs an active member) and leave afterwards.
  UPDATE association_member SET status = 'INACTIVO', left_on = DATE '2026-03-31', updated_by = op WHERE tenant_id = t AND member_number = 'ASO-2026-000007';
  UPDATE association_member SET status = 'INACTIVO', left_on = DATE '2026-06-30', updated_by = op WHERE tenant_id = t AND member_number = 'ASO-2026-000008';

  INSERT INTO association_log (tenant_id, actor, event, subject_type, detail)
  VALUES (t, op, 'association_settings.seed', 'SETTINGS', '{"reference":"Límite provisional de prueba"}'::jsonb);
END
$$;

-- T-ASOC S2: the demo's savings (UC-ASO-020..026, BR-ASO-007, BR-ASO-008), synthetic and deterministic. Two months of payroll savings
-- (2026-09 and 2026-10) of the three enabled members 1 to 3, as their instructions expect (the ordinary amount is the base x its bps,
-- the extraordinary one the instruction's, the employer's 300 bps of the base, half-up), but for member 3's October ordinary amount, which
-- differs and is flagged with its reason; one deposit and one withdrawal of member 1. All recorded by operaciones3 (the manager voids them:
-- BR-APR-007). `association_saving_guard` also fires for the seed: the members are ACTIVO and every date is from their affiliation to today.
DO $$
DECLARE
  t constant uuid := '0193a5c2-7d10-7001-8a00-000000000003';
  op uuid;
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  IF NOT EXISTS (SELECT 1 FROM association_settings WHERE tenant_id = t) OR EXISTS (SELECT 1 FROM association_saving WHERE tenant_id = t) THEN
    RETURN;
  END IF;
  SELECT id INTO op FROM app_user WHERE tenant_id = t AND email = 'operaciones3@example.test';
  IF op IS NULL THEN
    RAISE EXCEPTION 'seed 200: run 030_demo_users.sql first';
  END IF;

  INSERT INTO association_saving (tenant_id, saving_number, member_id, kind, channel, saving_date, month, reference, ordinary,
                                  extraordinary, employer, salary, flagged, reason, created_by, updated_by)
  SELECT t, v.number, m.id, v.kind, v.channel, v.day, to_char(v.day::timestamp, 'YYYY-MM'), v.reference, v.ordinary, v.extraordinary,
         v.employer, v.salary, v.flagged, v.reason, op, op
  FROM (VALUES
    ('AH-2026-000001', 'ASO-2026-000001', 'PLANILLA', NULL::text, DATE '2026-09-30', 'Planilla 2026-09', 22500::bigint, 0::bigint, 13500::bigint, 450000::bigint, false, NULL::text),
    ('AH-2026-000002', 'ASO-2026-000002', 'PLANILLA', NULL, DATE '2026-09-30', 'Planilla 2026-09', 36000, 60000, 18000, 600000, false, NULL),
    ('AH-2026-000003', 'ASO-2026-000003', 'PLANILLA', NULL, DATE '2026-09-30', 'Planilla 2026-09', 32000, 20000, 24000, 800000, false, NULL),
    ('AH-2026-000004', 'ASO-2026-000001', 'DEPOSITO', 'CAJA', DATE '2026-10-05', 'Depósito en caja', 100000, 0, 0, NULL, false, NULL),
    ('AH-2026-000005', 'ASO-2026-000001', 'PLANILLA', NULL, DATE '2026-10-31', 'Planilla 2026-10', 22500, 0, 13500, 450000, false, NULL),
    ('AH-2026-000006', 'ASO-2026-000002', 'PLANILLA', NULL, DATE '2026-10-31', 'Planilla 2026-10', 36000, 60000, 18000, 600000, false, NULL),
    ('AH-2026-000007', 'ASO-2026-000003', 'PLANILLA', NULL, DATE '2026-10-31', 'Planilla 2026-10', 40000, 20000, 24000, 800000, true, 'Ajuste de planilla confirmado por Recursos Humanos'),
    ('AH-2026-000008', 'ASO-2026-000001', 'RETIRO', 'BANCO', DATE '2026-10-20', 'Retiro por transferencia', -50000, 0, 0, NULL, false, NULL)
  ) AS v (number, member_number, kind, channel, day, reference, ordinary, extraordinary, employer, salary, flagged, reason)
  JOIN association_member m ON m.tenant_id = t AND m.member_number = v.member_number
  ORDER BY v.number;

  -- `AH-YYYY-NNNNNN` (BR-NUM-002, BR-ASO-007): the counter of 2026 stands at the eight records.
  FOR i IN 1..8 LOOP  -- a counter starts at 1 and moves up by one (number_sequence's triggers)
    INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES (t, 'AH', 2026, 1)
    ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1;
  END LOOP;

  INSERT INTO association_log (tenant_id, actor, event, subject_type, detail)
  VALUES (t, op, 'association_saving.seed', 'ASSOCIATION_SAVING', '{"records":8}'::jsonb);
END
$$;

COMMIT;
