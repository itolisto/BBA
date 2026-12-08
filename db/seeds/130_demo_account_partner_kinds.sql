\ir 000_guard.sql

-- The partner kind of the demo's partner-control accounts (slice 12e, BR-COA-008, BR-JRN-017), in both demo tenants: a manual line
-- on one of them names a partner of that kind. From the V41 chart (data/chart_of_accounts_v41.csv) and the system roles of
-- 070_demo_system_accounts.sql:
--   - SUPPLIER: the payables group PROVEEDORES (2110101), 211010101..211010105; the role SUPPLIERS names 211010101.
--   - CUSTOMER: the receivables group CLIENTES (1120101), 112010101, 112010102, 112010104, 112010105, 112010106 and, since track
--     T-AR, 112010107 (the role RECEIVABLES, a provisional company account added by 070). Left without a kind: 112010103, "Clientes tarjetas de credito" (the role CARD_RECEIVABLES: its counterpart is the
--     card processor, settled by treasury's card settlements, not a customer) and 112010199, the provision for bad debts.
-- Fills only an empty kind: an account whose kind someone has set (UC-COA-004) is left as it is. Idempotent.

BEGIN;

DO $$
DECLARE
  t uuid;
BEGIN
  FOR t IN SELECT id FROM (VALUES
    ('0193a5c2-7d10-7001-8a00-000000000001'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000002'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000004'::uuid)) AS demo (id) ORDER BY id
  LOOP
    PERFORM set_config('app.tenant_id', t::text, true);
    IF NOT EXISTS (SELECT 1 FROM account WHERE tenant_id = t AND code = '211010101') THEN
      RAISE EXCEPTION 'seed 130: run 040_demo_chart.sql first';
    END IF;
    UPDATE account a
       SET partner_kind = v.kind
      FROM (VALUES
        ('211010101', 'SUPPLIER'), ('211010102', 'SUPPLIER'), ('211010103', 'SUPPLIER'), ('211010104', 'SUPPLIER'),
        ('211010105', 'SUPPLIER'),
        ('112010101', 'CUSTOMER'), ('112010102', 'CUSTOMER'), ('112010104', 'CUSTOMER'), ('112010105', 'CUSTOMER'),
        ('112010106', 'CUSTOMER'), ('112010107', 'CUSTOMER')
      ) AS v (code, kind)
     WHERE a.tenant_id = t AND a.code = v.code AND a.partner_kind IS NULL AND a.role = 'POSTING';
  END LOOP;
END
$$;

COMMIT;
