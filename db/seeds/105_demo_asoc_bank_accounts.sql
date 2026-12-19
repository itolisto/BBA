\ir 000_guard.sql

-- The Asociación Solidarista's bank accounts (T-ASOC S1, ADR-0030), in its tenant only (...0003): one on each of the five accounts its own
-- chart flags as a bank (data/asoc_chart.csv, `bank` true: 1110201, 1110202, 1110205, 1110206 and 1110207), at banks of
-- `org.api.BankInstitutions`' list, with INVENTED numbers (no real account number is read or copied; the V338 payload's are not used).
-- The BANK role of 075 names the first. Idempotent: a ledger account that already has an active bank account is left as it is.

BEGIN;

DO $$
DECLARE
  t constant uuid := '0193a5c2-7d10-7001-8a00-000000000003';
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  IF NOT EXISTS (SELECT 1 FROM account WHERE tenant_id = t AND code = '1110201') THEN
    RAISE EXCEPTION 'seed 105: run 045_demo_asoc_chart.sql first';
  END IF;

  INSERT INTO bank_account (tenant_id, name, bank_name, bank_code, account_type, account_number, ledger_account_id)
  SELECT t, v.name, v.bank_name, v.bank_code, v.account_type, v.account_number, a.id
  FROM (VALUES
    ('1110201', 'Monetaria principal de la asociación', 'Banco Industrial', 'BI', 'MONETARIA', '000-300001-1'),
    ('1110202', 'Monetaria de operaciones', 'BAC Credomatic', 'BAC', 'MONETARIA', '900-300002-2'),
    ('1110205', 'Monetaria de préstamos', 'G&T Continental', 'GYT', 'MONETARIA', '300-300003-3'),
    ('1110206', 'Ahorro de reserva', 'Banrural', 'BANRURAL', 'AHORRO', '400-300004-4'),
    ('1110207', 'Ahorro de aportes', 'Banco Promerica', 'PROMERICA', 'AHORRO', '500-300005-5')
  ) AS v (ledger_code, name, bank_name, bank_code, account_type, account_number)
  JOIN account a ON a.tenant_id = t AND a.code = v.ledger_code
  ORDER BY v.ledger_code
  ON CONFLICT (tenant_id, ledger_account_id) WHERE active DO NOTHING;
END
$$;

COMMIT;
