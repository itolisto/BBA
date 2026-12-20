\ir 000_guard.sql

-- Demo employees of the first company (slice 14b stage 4, UC-SUP-010..015, BR-SUP-023; provenance: README.md). Invented names, CUIs
-- and bank accounts: never a real person's (V231's payroll roster is real people and is not copied). Their bank details are set
-- by the accountant (contador@), so the first is verified by the finance manager (finanzas@), as the guard requires (another
-- person than who set them); the second waits for verification; the third has none and is inactive, with its reason; the fourth
-- (T-PRL P2, for the labour file A-0002 of 170) is verified like the first. Their codes
-- come from the company's EMP series like any other (BR-NUM-002). Idempotent: an employee whose CUI exists is left as it is, and no
-- number is taken for it.

BEGIN;

DO $$
DECLARE
  t constant uuid := '0193a5c2-7d10-7001-8a00-000000000001';
  accountant uuid;
  manager uuid;
  e record;
  eid uuid;
  num bigint;
  yr int := extract(year FROM (now() AT TIME ZONE 'America/Guatemala'))::int;
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  SELECT u.id INTO accountant FROM app_user u WHERE u.tenant_id = t AND u.email = 'contador@example.test';
  SELECT u.id INTO manager FROM app_user u WHERE u.tenant_id = t AND u.email = 'finanzas@example.test';
  IF accountant IS NULL OR manager IS NULL THEN
    RAISE EXCEPTION 'seed 160: run 030_demo_users.sql first';
  END IF;

  FOR e IN SELECT * FROM (VALUES
    -- name, cui, nit, bank name, account type, account number, final state, order, bank code (T-TRE: the verified ones can be paid by an
    -- ACH transfer, BR-PAY-042; the code is the institution's, not the paying account's)
    ('Colaborador demo 1', '1000000000101', '9000011', 'Banco Demo', 'MONETARIA', '0001000101', 'VERIFICADO', 1, 'BAM'),
    ('Colaborador demo 2', '1000000000202', NULL, 'Banco Demo', 'AHORRO', '0002000202', 'POR_VERIFICAR', 2, NULL),
    ('Colaborador demo 3', '1000000000303', NULL, NULL, NULL, NULL, 'INACTIVO', 3, NULL),
    ('Colaborador demo 4', '1000000000404', NULL, 'Banco Demo', 'MONETARIA', '0004000404', 'VERIFICADO', 4, 'BAM')
  ) AS v (name, cui, nit, bank_name, account_type, account_number, final_state, ord, bank_code) ORDER BY ord
  LOOP
    CONTINUE WHEN EXISTS (SELECT 1 FROM employee WHERE tenant_id = t AND cui = e.cui);

    INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES (t, 'EMP', yr, 1)
    ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1
    RETURNING last_value INTO num;

    eid := uuidv7();
    INSERT INTO employee (id, tenant_id, code, name, cui, nit, status, bank_name, bank_account_type, bank_account_number, bank_code,
      created_at, created_by, updated_at, updated_by)
    VALUES (eid, t, format('EMP-%s-%s', yr, lpad(num::text, 6, '0')), e.name, e.cui, e.nit, 'ACTIVO', e.bank_name,
      e.account_type, e.account_number, e.bank_code, now() - interval '5 days', accountant, now() - interval '5 days', accountant);

    IF e.final_state = 'VERIFICADO' THEN
      UPDATE employee SET bank_verified = true, updated_at = now() - interval '4 days', updated_by = manager, version = version + 1
      WHERE tenant_id = t AND id = eid;
    ELSIF e.final_state = 'INACTIVO' THEN
      UPDATE employee SET status = 'INACTIVO', status_reason = 'Baja de demostración', updated_at = now() - interval '4 days',
        updated_by = manager, version = version + 1
      WHERE tenant_id = t AND id = eid;
    END IF;
  END LOOP;
END
$$;

COMMIT;
