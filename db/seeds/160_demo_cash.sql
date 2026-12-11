\ir 000_guard.sql

-- The till's settings of the first company (ASTRA's stand-in) and the practice company (slice 15b; UseCase-POS.md, BR-POS-007):
-- the cash-difference limit at Q0.00 (c-43, D6, user 2026-12-10), so every close with a difference waits for a second person's
-- review (UC-POS-007). The code's default for a company that never set one stays Q100.00; the second company and the association
-- keep it. Since slice 15b stage 1 also two cash terminals per active branch of the same two companies (BR-POS-010), and since stage 5
-- a third, the spare in which the treasurer or the accountant opens the session a cashier's shortage repayment is counted in
-- (BR-POS-014, list 15b "Raised" 3). Only adds: a company that already has its setting or a terminal's code keeps it.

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
    -- Three cash terminals per active branch (BR-POS-010, UC-POS-013): CAJA-01 for the cashier, CAJA-02 for the supervisor who
    -- takes a session too, CAJA-03 the spare for whoever records a shortage repayment (list 15b, Raised 3). A terminal that
    -- already has its code at the branch is left as it is.
    INSERT INTO cash_terminal (id, tenant_id, branch_id, code, name, created_by, updated_by)
    SELECT uuidv7(), c.tenant_id, b.id, t.code, t.name, who, who
      FROM branch b
     CROSS JOIN (VALUES ('CAJA-01', 'Caja 1'), ('CAJA-02', 'Caja 2'), ('CAJA-03', 'Caja 3')) AS t (code, name)
     WHERE b.tenant_id = c.tenant_id AND b.active
     ORDER BY b.code, t.code
    ON CONFLICT (tenant_id, branch_id, code) DO NOTHING;
  END LOOP;
END
$$;

COMMIT;
