\ir 000_guard.sql

-- The Asociación Solidarista's system accounts (T-ASOC S1, ADR-0030, V338:Q8), in its tenant only (...0003): the roles whose V41 code a
-- `use` of V338's trial balance names (the `use` column of data/asoc_chart.csv, the V41 code in it) are given the association's own
-- account of that `use`. 18 of the 35 `use` codes land on a role of 070_demo_system_accounts.sql's table; the other 17 name none and
-- stay in the CSV as a note. PROVISIONAL, for the accountant. Only adds: a role that already has a row is left as it is.

BEGIN;

DO $$
DECLARE
  t constant uuid := '0193a5c2-7d10-7001-8a00-000000000003';
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  IF NOT EXISTS (SELECT 1 FROM account WHERE tenant_id = t AND code = '1110201') THEN
    RAISE EXCEPTION 'seed 075: run 045_demo_asoc_chart.sql first';
  END IF;

  INSERT INTO system_account (tenant_id, role, account_id)
  SELECT t, v.role, a.id
  FROM (VALUES
    ('BANK', '1110201'), ('CASH_IN_TRANSIT', '1110203'), ('VAT_CREDIT', '1120401'), ('ISR_PREPAYMENT', '1120404'),
    ('VAT_DEBIT', '21301'), ('ISR_PAYABLE', '21302'), ('ISR_WITHHELD', '21304'),
    ('PROVISION_AGUINALDO', '23101'), ('PROVISION_BONO14', '23102'), ('PROVISION_SEVERANCE', '23103'),
    ('PROVISION_VACATION', '23104'),
    ('PAYROLL_SALARIES', '51201'), ('PAYROLL_SEVERANCE', '51202'), ('PAYROLL_VACATION', '51203'), ('PAYROLL_AGUINALDO', '51204'),
    ('PAYROLL_BONO14', '51205'), ('PAYROLL_INCENTIVE_BONUS', '51206'), ('PAYROLL_EMPLOYER_CONTRIBUTIONS', '51207')
  ) AS v (role, code)
  JOIN account a ON a.tenant_id = t AND a.code = v.code
  ORDER BY v.role
  ON CONFLICT (tenant_id, role) DO NOTHING;
END
$$;

COMMIT;
