\ir 000_guard.sql

-- The prototype's system accounts (MAP41, L11377) in the three demo tenants (provenance: README.md). Idempotent: a role is set only
-- when the tenant has no row for it. The ISR-withheld role names V41's 211020204 "Retenciones por pagar" since slice 14a (a-01 c).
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
-- Since track T-AR (2026-12-08, the user's answer N-7 b): RECEIVABLES names a provisional company sub-account, 112010107 "Clientes
-- locales (provisional)" under 1120101 CLIENTES, the receivables account V231 uses for every customer, added here as the company's own
-- (origin COMPANY, as 613010108; not in the official V41 file) pending the accountant's answer. 112010101 and 112010102 stay in the
-- chart for the customers that name them (BR-CLI-012) and for the entries already posted there; no entry is moved. A database seeded
-- before keeps RECEIVABLES on 112010102 (the seed only adds) until someone names 112010107 on "Cuentas del sistema" (UC-COA-007).
-- Since slice 19b stage 2 (2026-12-08): ASSET_WRITE_OFF names V41's 613010106 "Perdida en venta de Activos fijos" (group 6130101),
-- the account an asset's write-off debits with its book value (BR-AST-015), provisional until the accountant answers a-70 a (README.md).
-- Since slice 17-adj (2026-12-08, BR-INV-031, R-11 a, c-53 a): INVENTORY_ADJUSTMENT, an approved stock adjustment's counterpart,
-- names 612010160 "Ajuste de inventario de mermas y regalías (provisional)", a company sub-account under 6120101 GASTOS DE
-- OPERACION added here as 613010108 is (V41 ends that group at 612010159), provisional until the accountant confirms it.
-- Since slice 19c stage 1 (2026-12-09, BR-AST-017, a-70 a): ASSET_SALE_REVENUE names V41's 421010101 "Venta de activos fijos" (the price
-- of an asset a sale invoice sells, gross) and ASSET_SALE_COST V41's 511020801 "Costo en venta de activos" (the book value its disposal
-- entry debits), both provisional until the accountant answers a-70 a (option b would post the net result to 613010205 or 613010106).
-- Since slice 17-rest stage 5 (2026-12-10, BR-TAX-030, a-13 a, a-14 b): FUEL_IDP, the IDP of a fuel purchase, names 612010161
-- "IDP sobre combustibles (provisional)", a company sub-account under 6120101 GASTOS DE OPERACION added here as 612010160 is (the
-- user, 2026-12-10, following a-66's recommendation), provisional until the accountant answers a-66. V41's 612010128 "Impuestos y
-- contribuciones" stays open to expense lines, and 612010129 "Combustibles y lubricantes" keeps the fuel itself (a role's account is
-- closed to invoice expense lines, BR-PAY-009).
-- Since slice 15b stage 4 (2026-12-11, BR-POS-013, c-52 a, D7): CASH_SHORTAGE_RECEIVABLE, a cash shortage the reviewer puts on the
-- cashier, names 112040111 "Faltantes de caja por cobrar a cajeros (provisional)" under 1120401 OTRAS CUENTAS POR COBRAR (V41 ends that
-- group at 112040110), and CASH_OVERAGE, a cash overage, names 421010105 "Sobrantes de caja (provisional)" under 4210101 INGRESOS
-- VARIOS (V41 ends it at 421010104); both company sub-accounts added here as 613010108 is, provisional until the accountant answers
-- a-32. CASH_DIFFERENCE keeps 613010108 for the shortages the company bears and the deposit corrections.
-- Since slice 14h (2026-12-11, BR-TAX-026, BR-PAY-030, N-9 b and b1): the five tax roles name existing V41 accounts, those V231's
-- `taxOptions152` L26461 names: ISR_PAYABLE 211020202 "Isr por pagar", ISR_ANNUAL_PAYABLE 211020205 "ISR por pagar anual",
-- ISR_PREPAYMENT 112020103 "I.S.R. Pagos Trimestrales" (an asset), ISO_PAYABLE 211020209 "I.S.O." and VAT_SPECIAL_WITHHELD 211020206
-- "Iva facturas especiales"; all provisional until the accountant answers N-9. Naming them closes them to a bank movement's other
-- side (BR-TRE-005, the user's N-9 b1) and to an invoice's expense lines (BR-PAY-009). 211020203 "ISR empleados" waits for payroll.
-- Since slice 14c-1 (2026-12-11, BR-PAY-045, a-52 a): ADVANCES names V41's 112040105 "Cuentas por Liquidar", where supplier, import and
-- employee advances live from their payment to their settlement; provisional until the accountant answers a-52.
-- Since slice 14e (2026-12-11, BR-POS-015, a-46 a): CASH_IN_TRANSIT names V41's 111020115 "Depositos en transito", where a cash
-- session's deposit waits for treasury's confirmation from the bank's statement line; provisional until the accountant answers a-46.
-- Since slice 14d-1 (2026-12-11, BR-PAY-049, 14-rest conflict #5): SUPPLIER_DEBIT_BALANCES, what a supplier's credit note leaves owed
-- back to the company, names 112040112 "Saldos a favor con proveedores (provisional)" under 1120401 OTRAS CUENTAS POR COBRAR, added
-- here as the company's own like 112040111; provisional until the accountant answers.
-- Since slice 14f (2026-12-11, BR-SAL-035, the advance of slice 14f stage 3, a-63 a, a-39 a): CUSTOMER_ADVANCES, the advance a customer pays with its own
-- FEL invoice until a later sale applies it, names 211020111 "Anticipos de clientes (provisional)" under 2110201 CUENTAS POR PAGAR (V41
-- ends that group at 211020110), a company sub-account added here as 613010108 is (not V231's 211020101 "Anticipos y Varios por
-- pagar", which a role would close to its other uses, nor the chart's 112010104 "Clientes anticipos", an asset); and
-- VAT_WITHHELD_RECEIVED, the IVA a withholding agent customer or a card processor withholds, names V41's 112020106 "IVA Retenciones".
-- Both provisional until the accountant answers a-63 and a-39.
-- Since slice 20d (2026-12-12, BR-PRL-031, a-71 a): the sixteen payroll roles, on V41's 6120101xx, 211030101, 2110201xx, 2310102xx
-- accounts and the provisional 211020112 (IRTRA); provisional until the accountant answers a-71.
-- Since slice 22 (2026-12-12, BR-JRN-020, c-56 a): YEAR_RESULT names V41's 311040101 "Ganancia del Ejercicio", where the year-end closing entry
-- takes the year's result; provisional until the accountant answers a-55.
-- Since slice P2 of track T-PRL (2026-12-14, BR-PRL-021, BR-COA-007, the user's decision D-1): PAYROLL_ADVANCES, the fortnight advance's debit
-- until its settlement nets it, names 112040113 "Anticipos de nómina (provisional)", a company sub-account under 1120401 OTRAS CUENTAS POR
-- COBRAR added here as 112040111 is (V41 ends that group at 112040110; 112040111 and 112040112 are the company's own), provisional until the
-- accountant answers; and the three roles of slice P3 name V41's accounts, unclaimed until now: PAYROLL_COMMISSIONS 612010102
-- "Comisiones", EMPLOYEE_LOANS 112040101 "Cuentas por cobrar varias" and ASSOCIATION_FEES_PAYABLE 211020301 "Asociacion solidarista de
-- Corporacion Gral de".
-- The association (tenant ...0003) has its own chart: its roles are 075_demo_asoc_system_accounts.sql's (T-ASOC S1).
-- Only adds: an account that already has the code, or a role that already has a row (even one naming no account), is left as it is.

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

    INSERT INTO account (tenant_id, code, name, parent_id, role)
    SELECT t, '613010108', 'Diferencias de caja (provisional)', parent.id, 'POSTING'
    FROM account parent
    WHERE parent.tenant_id = t AND parent.code = '6130101'
    ON CONFLICT (tenant_id, code) DO NOTHING;

    INSERT INTO account (tenant_id, code, name, parent_id, role)
    SELECT t, '112010107', 'Clientes locales (provisional)', parent.id, 'POSTING'
    FROM account parent
    WHERE parent.tenant_id = t AND parent.code = '1120101'
    ON CONFLICT (tenant_id, code) DO NOTHING;

    -- The defaults 060_demo_dimensions.sql gives 112010102 (META41: cost centre 02, business line 05, neither required), so the
    -- receivables lines keep the dimensions they had before the role moved; only an account with none is changed.
    UPDATE account a
    SET default_cost_center_id = cc.id, default_business_line_id = bl.id, version = a.version + 1, updated_at = now()
    FROM cost_center cc, business_line bl
    WHERE a.tenant_id = t AND a.code = '112010107' AND a.default_cost_center_id IS NULL AND a.default_business_line_id IS NULL
      AND cc.tenant_id = t AND cc.code = '02' AND bl.tenant_id = t AND bl.code = '05';

    INSERT INTO account (tenant_id, code, name, parent_id, role)
    SELECT t, '612010160', 'Ajuste de inventario de mermas y regalías (provisional)', parent.id, 'POSTING'
    FROM account parent
    WHERE parent.tenant_id = t AND parent.code = '6120101'
    ON CONFLICT (tenant_id, code) DO NOTHING;

    INSERT INTO account (tenant_id, code, name, parent_id, role)
    SELECT t, '612010161', 'IDP sobre combustibles (provisional)', parent.id, 'POSTING'
    FROM account parent
    WHERE parent.tenant_id = t AND parent.code = '6120101'
    ON CONFLICT (tenant_id, code) DO NOTHING;

    INSERT INTO account (tenant_id, code, name, parent_id, role)
    SELECT t, '112040111', 'Faltantes de caja por cobrar a cajeros (provisional)', parent.id, 'POSTING'
    FROM account parent
    WHERE parent.tenant_id = t AND parent.code = '1120401'
    ON CONFLICT (tenant_id, code) DO NOTHING;

    INSERT INTO account (tenant_id, code, name, parent_id, role)
    SELECT t, '112040112', 'Saldos a favor con proveedores (provisional)', parent.id, 'POSTING'
    FROM account parent
    WHERE parent.tenant_id = t AND parent.code = '1120401'
    ON CONFLICT (tenant_id, code) DO NOTHING;

    INSERT INTO account (tenant_id, code, name, parent_id, role)
    SELECT t, '421010105', 'Sobrantes de caja (provisional)', parent.id, 'POSTING'
    FROM account parent
    WHERE parent.tenant_id = t AND parent.code = '4210101'
    ON CONFLICT (tenant_id, code) DO NOTHING;

    INSERT INTO account (tenant_id, code, name, parent_id, role)
    SELECT t, '211020111', 'Anticipos de clientes (provisional)', parent.id, 'POSTING'
    FROM account parent
    WHERE parent.tenant_id = t AND parent.code = '2110201'
    ON CONFLICT (tenant_id, code) DO NOTHING;

    INSERT INTO account (tenant_id, code, name, parent_id, role)
    SELECT t, '112040113', 'Anticipos de nómina (provisional)', parent.id, 'POSTING'
    FROM account parent
    WHERE parent.tenant_id = t AND parent.code = '1120401'
    ON CONFLICT (tenant_id, code) DO NOTHING;

    -- Since slice 20d (2026-12-12, a-71 a): IRTRA is paid to another payee than IGSS, so its payable is a new provisional account
    -- beside 211020104; every other payroll role names a V41 account.
    INSERT INTO account (tenant_id, code, name, parent_id, role)
    SELECT t, '211020112', 'Cuota IRTRA por pagar (provisional)', parent.id, 'POSTING'
    FROM account parent
    WHERE parent.tenant_id = t AND parent.code = '2110201'
    ON CONFLICT (tenant_id, code) DO NOTHING;

    -- Since T-PRL-RUN RUN-4 (V338:Q7, BR-PRL-058): a court-ordered withholding is its own payable, not IRTRA's or the ISR's.
    INSERT INTO account (tenant_id, code, name, parent_id, role)
    SELECT t, '211020113', 'Retenciones judiciales por pagar (provisional)', parent.id, 'POSTING'
    FROM account parent
    WHERE parent.tenant_id = t AND parent.code = '2110201'
    ON CONFLICT (tenant_id, code) DO NOTHING;

    -- Since T-REF stage 4 (V344:Q3, BR-SAL-050): what is owed back to a customer is its own payable.
    INSERT INTO account (tenant_id, code, name, parent_id, role)
    SELECT t, '211020114', 'Reembolsos a clientes por pagar (provisional)', parent.id, 'POSTING'
    FROM account parent
    WHERE parent.tenant_id = t AND parent.code = '2110201'
    ON CONFLICT (tenant_id, code) DO NOTHING;

    INSERT INTO system_account (tenant_id, role, account_id)
    SELECT t, v.role, a.id
    FROM (VALUES
      ('CASH', '111010101'), ('BANK', '111020101'), ('RECEIVABLES', '112010107'), ('VAT_CREDIT', '112020101'),
      ('INVENTORY', '113010201'), ('SUPPLIERS', '211010101'), ('VAT_DEBIT', '211020201'), ('SALES', '411010101'),
      ('SALES_RETURNS', '411010501'), ('COST_OF_SALES', '511010101'), ('CARD_RECEIVABLES', '112010103'),
      ('CASH_DIFFERENCE', '613010108'), ('CARD_FEES', '613010104'), ('SUPPLIERS_FOREIGN', '211010105'),
      ('ASSET_WRITE_OFF', '613010106'),
      ('INVENTORY_ADJUSTMENT', '612010160'),
      ('ASSET_SALE_REVENUE', '421010101'), ('ASSET_SALE_COST', '511020801'),
      ('FUEL_IDP', '612010161'),
      ('CASH_SHORTAGE_RECEIVABLE', '112040111'), ('CASH_OVERAGE', '421010105'),
      ('ISR_PAYABLE', '211020202'), ('ISR_ANNUAL_PAYABLE', '211020205'), ('ISR_PREPAYMENT', '112020103'),
      ('ISO_PAYABLE', '211020209'), ('VAT_SPECIAL_WITHHELD', '211020206'),
      ('ISR_WITHHELD', '211020204'),
      ('ADVANCES', '112040105'),
      ('CASH_IN_TRANSIT', '111020115'), ('SUPPLIER_DEBIT_BALANCES', '112040112'),
      ('DUCA_PAYABLE', '211020208'),
      ('CUSTOMER_ADVANCES', '211020111'), ('VAT_WITHHELD_RECEIVED', '112020106'),
      ('PAYROLL_SALARIES', '612010101'), ('PAYROLL_SEVERANCE', '612010103'), ('PAYROLL_VACATION', '612010104'),
      ('PAYROLL_AGUINALDO', '612010105'), ('PAYROLL_BONO14', '612010106'), ('PAYROLL_INCENTIVE_BONUS', '612010107'),
      ('PAYROLL_EMPLOYER_CONTRIBUTIONS', '612010108'), ('SALARIES_PAYABLE', '211030101'), ('IGSS_EMPLOYEE_PAYABLE', '211020103'),
      ('IGSS_EMPLOYER_PAYABLE', '211020104'), ('IRTRA_PAYABLE', '211020112'), ('ISR_SALARIES_WITHHELD', '211020203'),
      ('PROVISION_AGUINALDO', '231010201'), ('PROVISION_BONO14', '231010202'), ('PROVISION_SEVERANCE', '231010203'),
      ('PROVISION_VACATION', '231010204'),
      ('YEAR_RESULT', '311040101'),
      ('PAYROLL_ADVANCES', '112040113'), ('PAYROLL_COMMISSIONS', '612010102'), ('EMPLOYEE_LOANS', '112040101'),
      ('ASSOCIATION_FEES_PAYABLE', '211020301'), ('JUDICIAL_WITHHOLDINGS_PAYABLE', '211020113'),
      ('CUSTOMER_REFUNDS_PAYABLE', '211020114')
    ) AS v (role, code)
    JOIN account a ON a.tenant_id = t AND a.code = v.code
    ORDER BY v.role
    ON CONFLICT (tenant_id, role) DO NOTHING;
  END LOOP;
END
$$;

COMMIT;
