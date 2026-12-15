\ir 000_guard.sql

-- The demo's budget line managers (V270 T-BUD B2, UC-REP-031, BR-REP-030): the logistics manager of each of the first two companies
-- manages the business line 01 (Transporte), so the demo can show a manager preparing a segment of their line that the finance
-- manager approves. No segment is seeded: a segment is created through the application (the e2e spec and the demo do). Idempotent:
-- an assignment that exists is left as it is.

BEGIN;

DO $$
DECLARE
  r record;
  uid uuid;
  line uuid;
BEGIN
  FOR r IN SELECT * FROM (VALUES
    ('0193a5c2-7d10-7001-8a00-000000000001'::uuid, 'logistica@example.test'),
    ('0193a5c2-7d10-7001-8a00-000000000002'::uuid, 'logistica2@example.test')
  ) AS v (tenant, email) LOOP
    PERFORM set_config('app.tenant_id', r.tenant::text, true);
    SELECT u.id INTO uid FROM app_user u WHERE u.tenant_id = r.tenant AND u.email = r.email;
    SELECT b.id INTO line FROM business_line b WHERE b.tenant_id = r.tenant AND b.code = '01';
    IF uid IS NULL OR line IS NULL THEN
      RAISE EXCEPTION 'seed 185: run 030_demo_users.sql and 060_demo_dimensions.sql first';
    END IF;
    INSERT INTO budget_line_manager (id, tenant_id, business_line_id, user_id, created_by)
    VALUES (uuidv7(), r.tenant, line, uid, uid)
    ON CONFLICT (tenant_id, business_line_id, user_id) DO NOTHING;
  END LOOP;
END
$$;

COMMIT;
