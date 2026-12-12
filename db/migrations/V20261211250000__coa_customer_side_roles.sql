-- The two system roles of the customer side (slice 14f, 2026-12-11; gaps G-39, G-40; R2, a-63 a, a-39 a, c-50 a, provisional).
-- Owning module: ledger. Implements: UC-COA-006 (the list, thirty-one roles), UC-COA-007 (setting them), UC-SAL-009 as revised (the
-- IVA a customer withholds is debited to the account VAT_WITHHELD_RECEIVED names, BR-SAL-035), UC-TRE-015 as revised (a card
-- settlement's IVA withheld by the processor, the same role, BR-TRE-014), UC-SAL-003 as revised (a customer advance credits its base
-- to the account CUSTOMER_ADVANCES names and an applied advance moves it back, slice 14f stage 3); BR-COA-007 (the role list;
-- one role per account).
--
-- In the demo seed (070): CUSTOMER_ADVANCES names 211020111 "Anticipos de clientes (provisional)", a company sub-account under 2110201
-- added there (not V41's 211020101 "Anticipos y Varios por pagar", which a role would close to its other uses; not 112010104
-- "Clientes anticipos", an asset of the receivables group), and VAT_WITHHELD_RECEIVED names V41's 112020106 "IVA Retenciones".
--
-- system_account_role_ck of V20261211230000__coa_cash_in_transit_role (slice 14e, the live text on main at 0.200.21, 587aa481, found
-- with grep -lE "CONSTRAINT system_account_role_ck" db/migrations/*.sql | sort | tail -1: twenty-nine roles, CASH_IN_TRANSIT, ADVANCES,
-- the five tax roles, SUPPLIERS_FOREIGN, ASSET_WRITE_OFF, INVENTORY_ADJUSTMENT, ASSET_SALE_REVENUE, ASSET_SALE_COST, FUEL_IDP,
-- CASH_SHORTAGE_RECEIVABLE and CASH_OVERAGE kept) widened, nothing else: CUSTOMER_ADVANCES and VAT_WITHHELD_RECEIVED join the list.
-- A role never set has no row, so no existing row changes and every company starts with both unnamed (a withholding or an advance
-- then answers SAL_SYSTEM_ACCOUNT_MISSING, a settlement with a withholding TRE_SYSTEM_ACCOUNT_MISSING). The guards of system_account
-- (BR-COA-007), system_account_bank_guard (BR-TRE-007) and system_account_item_guard (BR-INV-015) apply to them as to every role other
-- than BANK; bank_movement_guard refuses at insert a bank movement's other side that any role names (BR-TRE-005).
--
-- The table holds a handful of rows per tenant; the ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. The check is
-- added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.
-- A branch that adds a role after this one restates the check from this file (numbered at the merge after main's latest migration).

ALTER TABLE system_account DROP CONSTRAINT system_account_role_ck;
ALTER TABLE system_account ADD CONSTRAINT system_account_role_ck CHECK (role IN (
  'CASH', 'BANK', 'RECEIVABLES', 'VAT_CREDIT', 'INVENTORY', 'SUPPLIERS', 'SUPPLIERS_FOREIGN', 'VAT_DEBIT', 'SALES', 'SALES_RETURNS',
  'COST_OF_SALES', 'CASH_DIFFERENCE', 'CARD_RECEIVABLES', 'CARD_FEES', 'ISR_WITHHELD', 'ASSET_WRITE_OFF',
  'INVENTORY_ADJUSTMENT', 'ASSET_SALE_REVENUE', 'ASSET_SALE_COST', 'FUEL_IDP', 'CASH_SHORTAGE_RECEIVABLE', 'CASH_OVERAGE',
  'ISR_PAYABLE', 'ISR_ANNUAL_PAYABLE', 'ISR_PREPAYMENT', 'ISO_PAYABLE', 'VAT_SPECIAL_WITHHELD', 'ADVANCES', 'CASH_IN_TRANSIT',
  'CUSTOMER_ADVANCES', 'VAT_WITHHELD_RECEIVED'))
  NOT VALID;
ALTER TABLE system_account VALIDATE CONSTRAINT system_account_role_ck;
