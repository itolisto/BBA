\ir 000_guard.sql

-- The Asociación Solidarista's own chart of accounts, in its tenant only (...0003) (T-ASOC S1, ADR-0030, V338:Q8 and Q14): the
-- 192 accounts of data/asoc_chart.csv, written by scripts/asoc-chart-seed.py from the V338 payload's trial balance (codes and names
-- only, no balance; the names of people and of other companies are replaced by generic ones; provenance: README.md). Idempotent.
-- Run from this directory: \copy reads the file relative to where psql was started (the compose seed service starts it here).
--
-- The company's chart scheme is `OWN` (ledger_chart_setting), so its codes of 1, 2, 3, 5 and 7 digits are its own levels and the
-- statements classify by each account's chart_family and result_section (BR-COA-001, BR-FIN-004). Every account names origin OFFICIAL,
-- as the catalogue's do (the column's default is the company's own, BR-COA-006). PROVISIONAL, for the accountant: the families and
-- sections of the result accounts (the script's header), and which posting accounts are budgetable: the posting accounts under 41, 42,
-- 43, 44, 511, 512, 513 and 52, V338's budget families.

BEGIN;

CREATE TEMP TABLE seed_asoc_account (
  code text PRIMARY KEY, name text NOT NULL, role text NOT NULL, parent_code text, chart_family text, result_section text,
  use_code text, bank boolean NOT NULL
) ON COMMIT DROP;

\copy seed_asoc_account FROM 'data/asoc_chart.csv' WITH (FORMAT csv, HEADER true)

DO $$
DECLARE
  t constant uuid := '0193a5c2-7d10-7001-8a00-000000000003';
  code_length integer;
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  IF NOT EXISTS (SELECT 1 FROM tenant WHERE id = t) THEN
    RAISE EXCEPTION 'seed 045: run 010_demo_tenants.sql first';
  END IF;

  INSERT INTO ledger_chart_setting (tenant_id, chart_scheme) VALUES (t, 'OWN') ON CONFLICT (tenant_id) DO NOTHING;

  -- Shorter codes first: an account's parent has a shorter code and must exist before it.
  FOR code_length IN SELECT DISTINCT length(code) FROM seed_asoc_account ORDER BY 1
  LOOP
    INSERT INTO account (tenant_id, code, name, parent_id, role, status, origin, chart_family, result_section)
    SELECT t, s.code, s.name, parent.id, s.role, 'ACTIVE', 'OFFICIAL', s.chart_family, s.result_section
    FROM seed_asoc_account s
    LEFT JOIN account parent ON parent.tenant_id = t AND parent.code = s.parent_code
    WHERE length(s.code) = code_length
    ORDER BY s.code
    ON CONFLICT (tenant_id, code) DO NOTHING;
  END LOOP;

  UPDATE account
  SET budgetable = true
  WHERE tenant_id = t AND role = 'POSTING' AND budgetable = false
    AND (code LIKE '41%' OR code LIKE '42%' OR code LIKE '43%' OR code LIKE '44%' OR code LIKE '511%' OR code LIKE '512%'
         OR code LIKE '513%' OR code LIKE '52%');
END
$$;

COMMIT;
