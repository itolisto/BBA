\ir 000_guard.sql

-- The prototype's system accounts (MAP41, L11377) in the three demo tenants (provenance: README.md). Idempotent: a role is set only
-- when the tenant has no row for it. The ISR-withheld role has no account until the accountant answers a-01 (BR-COA-007).
-- Since increment 7d: CARD_RECEIVABLES on 112010103, "Clientes tarjetas de credito" in the V41 chart (the prototype's CXC_CARD, which its POS labels "Tarjetas por liquidar - POS"; BR-POS-003);
-- Since the fix round of 7d (2026-11-26, the user's decision): CASH_DIFFERENCE names a provisional company sub-account, 613010108
-- "Diferencias de caja (provisional)" under 6130101 OTROS GASTOS FINANCIEROS, added here as the company's own (origin COMPANY, the
-- column's default; UC-COA-005's rules, which account_company_guard keeps), pending the accountant's answer a-32 (README.md).
-- Since the fix round of 10a (2026-11-27, parity-10a P4, the user told): CARD_FEES names V41's own 613010104 "Comisiones Tarjeta
-- de credito" (group 6130101), for the accountant to confirm in a-33 (README.md). Stage 2 had seeded a provisional company
-- sub-account 613010109 instead; it is no longer added, and a database seeded before keeps it and its role until someone names
-- 613010104 on "Cuentas del sistema" (UC-COA-007): the seed only adds. V41's 613010102 "Comisiones Bancarias" stays the bank
-- debit notes' account, which a role may not name (BR-TRE-005).
-- Since slice T-SUP (2026-12-08, BR-SUP-010 as widened, BR-SUP-022): SUPPLIERS_FOREIGN, an EXTERIOR supplier's payables, names
-- V41's 211010105 "Proveedores Importaciones" (V231 L27127), provisional until the accountant confirms it.
-- Only adds: an account that already has the code, or a role that already has a row (even one naming no account), is left as it is.

BEGIN;

DO $$
DECLARE
  t uuid;
BEGIN
  FOR t IN SELECT id FROM (VALUES
    ('0193a5c2-7d10-7001-8a00-000000000001'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000002'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000003'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000004'::uuid)) AS demo (id) ORDER BY id
  LOOP
    PERFORM set_config('app.tenant_id', t::text, true);

    INSERT INTO account (tenant_id, code, name, parent_id, role)
    SELECT t, '613010108', 'Diferencias de caja (provisional)', parent.id, 'POSTING'
    FROM account parent
    WHERE parent.tenant_id = t AND parent.code = '6130101'
    ON CONFLICT (tenant_id, code) DO NOTHING;

    INSERT INTO system_account (tenant_id, role, account_id)
    SELECT t, v.role, a.id
    FROM (VALUES
      ('CASH', '111010101'), ('BANK', '111020101'), ('RECEIVABLES', '112010102'), ('VAT_CREDIT', '112020101'),
      ('INVENTORY', '113010201'), ('SUPPLIERS', '211010101'), ('VAT_DEBIT', '211020201'), ('SALES', '411010101'),
      ('SALES_RETURNS', '411010501'), ('COST_OF_SALES', '511010101'), ('CARD_RECEIVABLES', '112010103'),
      ('CASH_DIFFERENCE', '613010108'), ('CARD_FEES', '613010104'), ('SUPPLIERS_FOREIGN', '211010105')
    ) AS v (role, code)
    JOIN account a ON a.tenant_id = t AND a.code = v.code
    ORDER BY v.role
    ON CONFLICT (tenant_id, role) DO NOTHING;
  END LOOP;
END
$$;

COMMIT;
