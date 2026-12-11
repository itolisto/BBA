\ir 000_guard.sql

-- The till's settings of the first company (ASTRA's stand-in) and the practice company (slice 15b; UseCase-POS.md, BR-POS-007):
-- the cash-difference limit at Q0.00 (c-43, D6, user 2026-12-10), so every close with a difference waits for a second person's
-- review (UC-POS-007). The code's default for a company that never set one stays Q100.00; the second company and the association
-- keep it. Only adds: a company that already has its setting keeps it.

BEGIN;

DO $$
DECLARE
  c record;
  who uuid;
BEGIN
  FOR c IN SELECT * FROM (VALUES
    ('0193a5c2-7d10-7001-8a00-000000000001'::uuid, 'admin@example.test'),
    ('0193a5c2-7d10-7001-8a00-000000000004'::uuid, 'supervisor4@example.test')) AS v (tenant_id, email) ORDER BY v.tenant_id
  LOOP
    PERFORM set_config('app.tenant_id', c.tenant_id::text, true);
    SELECT u.id INTO who FROM app_user u WHERE u.tenant_id = c.tenant_id AND u.email = c.email;
    IF who IS NULL THEN
      RAISE EXCEPTION 'seed 160: run 030_demo_users.sql first';
    END IF;
    INSERT INTO cash_setting (id, tenant_id, difference_limit, created_by, updated_by)
    VALUES (uuidv7(), c.tenant_id, 0, who, who)
    ON CONFLICT (tenant_id) DO NOTHING;
  END LOOP;
END
$$;

COMMIT;
