\ir 000_guard.sql

-- The 2026 fiscal year, opened in the three demo tenants: twelve open months each (UC-PER-002), so the demo can post a journal
-- entry without opening the year first. Idempotent. RLS is forced, so each tenant is bound before its rows are written.

BEGIN;

DO $$
DECLARE
  t uuid;
BEGIN
  FOR t IN SELECT id FROM (VALUES
    ('0193a5c2-7d10-7001-8a00-000000000001'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000002'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000003'::uuid)) AS demo (id) ORDER BY id
  LOOP
    PERFORM set_config('app.tenant_id', t::text, true);

    INSERT INTO accounting_period (tenant_id, year, month)
    SELECT t, 2026, month FROM generate_series(1, 12) AS month
    ON CONFLICT (tenant_id, year, month) DO NOTHING;
  END LOOP;
END
$$;

COMMIT;
