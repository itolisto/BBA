\ir 000_guard.sql

-- Demo bank accounts of the first company and of the practice company (T-PRICE, N-4 b: a cash session's deposit needs one)
-- (provenance: README.md): one on each of the two V41 bank accounts the prototype's
-- system map and chart name (MAP41 BANCO 111020101 Banco Industrial; 111020102 BAC in quetzales). Synthetic numbers.
-- Idempotent: a ledger account that already has an active bank account is left as it is.

BEGIN;

DO $$
DECLARE
  t uuid;
BEGIN
  FOR t IN SELECT id FROM (VALUES
    ('0193a5c2-7d10-7001-8a00-000000000001'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000004'::uuid)) AS demo (id) ORDER BY id
  LOOP
  PERFORM set_config('app.tenant_id', t::text, true);
  IF NOT EXISTS (SELECT 1 FROM account WHERE tenant_id = t AND code = '111020101') THEN
    RAISE EXCEPTION 'seed 100: run 040_demo_chart.sql first';
  END IF;

  INSERT INTO bank_account (tenant_id, name, bank_name, bank_code, account_type, account_number, ledger_account_id)
  SELECT t, v.name, v.bank_name, v.bank_code, v.account_type, v.account_number, a.id
  FROM (VALUES
    ('111020101', 'BI Monetaria principal', 'Banco Industrial', 'BI', 'MONETARIA', '000-123456-7'),
    ('111020102', 'BAC Monetaria quetzales', 'BAC Credomatic', 'BAC', 'MONETARIA', '900-112233-4')
  ) AS v (ledger_code, name, bank_name, bank_code, account_type, account_number)
  JOIN account a ON a.tenant_id = t AND a.code = v.ledger_code
  ORDER BY v.ledger_code
  ON CONFLICT (tenant_id, ledger_account_id) WHERE active DO NOTHING;
  END LOOP;
END
$$;

COMMIT;
