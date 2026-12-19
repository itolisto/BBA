\ir 000_guard.sql

-- The official V41 chart of accounts, loaded into the demo tenants but the association's (T-ASOC S1, ADR-0030: its own chart is
-- 045_demo_asoc_chart.sql) from data/chart_of_accounts_v41.csv
-- (provenance: README.md). Idempotent. Run from this directory: \copy reads the file relative to where psql
-- was started (the compose seed service starts it here).
-- level and family are computed by the database from the code (BR-COA-001, BR-COA-005). Every account here is the
-- catalogue's, so it names origin OFFICIAL: the column's default is the company's own (BR-COA-006).

BEGIN;

CREATE TEMP TABLE seed_account (
  code text PRIMARY KEY, name text NOT NULL, role text NOT NULL, status text NOT NULL, parent_code text,
  source_type text, source_cost_center text, source_page integer, source_note text
) ON COMMIT DROP;

\copy seed_account FROM 'data/chart_of_accounts_v41.csv' WITH (FORMAT csv, HEADER true)

-- RLS is forced, so each tenant's accounts are written with that tenant bound. Shorter codes first: an
-- account's parent has a shorter code and must exist before it.
DO $$
DECLARE
  t uuid;
  code_length integer;
BEGIN
  FOR t IN SELECT id FROM (VALUES
    ('0193a5c2-7d10-7001-8a00-000000000001'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000002'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000004'::uuid)) AS demo (id) ORDER BY id
  LOOP
    PERFORM set_config('app.tenant_id', t::text, true);

    FOREACH code_length IN ARRAY ARRAY[1, 2, 3, 5, 7, 9]
    LOOP
      INSERT INTO account
        (tenant_id, code, name, parent_id, role, status, origin, source_type, source_cost_center, source_page, source_note)
      SELECT t, s.code, s.name, parent.id, s.role, s.status, 'OFFICIAL', s.source_type, s.source_cost_center, s.source_page,
             s.source_note
      FROM seed_account s
      LEFT JOIN account parent ON parent.tenant_id = t AND parent.code = s.parent_code
      WHERE length(s.code) = code_length
      ORDER BY s.code
      ON CONFLICT (tenant_id, code) DO NOTHING;
    END LOOP;
  END LOOP;
END
$$;

COMMIT;
