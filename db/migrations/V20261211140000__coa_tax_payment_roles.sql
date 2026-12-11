-- The five system roles of the other taxes paid to SAT (slice 14h, 2026-12-11; gap G-13; N-9 b and b1, provisional). Owning module:
-- ledger. Implements: UC-COA-006 (the list, twenty-seven roles), UC-COA-007 (setting them), UC-PAY-020 as revised (an IMPUESTO
-- payment debits the account of its tax type's role, BR-PAY-030, BR-TAX-026), UC-TRE-007 as revised (each role's account is closed
-- to a bank movement's other side by the existing role clause, BR-TRE-005 as widened by the user's N-9 b1, 2026-12-08); BR-COA-007
-- (the role list; one role per account).
--
-- ISR_PAYABLE (V41 211020202 "Isr por pagar"), ISR_ANNUAL_PAYABLE (211020205 "ISR por pagar anual"), ISR_PREPAYMENT (112020103
-- "I.S.R. Pagos Trimestrales", an asset), ISO_PAYABLE (211020209 "I.S.O.") and VAT_SPECIAL_WITHHELD (211020206 "Iva facturas
-- especiales"): each names an existing V41 account in the demo seed (070), the accounts V231's `taxOptions152` L26461 names. IVA's
-- payment uses VAT_DEBIT (211020201). ISR on salaries (211020203 "ISR empleados") has no role yet: it waits for payroll (slice 20g).
--
-- system_account_role_ck of V20261211110300__coa_cash_difference_roles (slice 15b stage 4, the live text on main at 0.200.13:
-- SUPPLIERS_FOREIGN, ASSET_WRITE_OFF, INVENTORY_ADJUSTMENT, ASSET_SALE_REVENUE, ASSET_SALE_COST, FUEL_IDP, CASH_SHORTAGE_RECEIVABLE
-- and CASH_OVERAGE kept) widened, nothing else: the five roles join the list. A role never set has no row, so no existing row changes
-- and every company starts with them unnamed. The guards of system_account (BR-COA-007: an active posting account, one role per
-- account), system_account_bank_guard (BR-TRE-007) and system_account_item_guard (BR-INV-015) apply to them as to every role other
-- than BANK. bank_movement_guard (V20261126100300) refuses at insert a bank movement's other side that any role names, so no treasury
-- change is needed. The order the list shows is the application's (SystemRole), not the database's.
--
-- The table holds a handful of rows per tenant; the ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. The check is
-- added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.
-- A branch that adds a role after this one restates the check from this file (numbered at the merge after main's latest migration).

ALTER TABLE system_account DROP CONSTRAINT system_account_role_ck;
ALTER TABLE system_account ADD CONSTRAINT system_account_role_ck CHECK (role IN (
  'CASH', 'BANK', 'RECEIVABLES', 'VAT_CREDIT', 'INVENTORY', 'SUPPLIERS', 'SUPPLIERS_FOREIGN', 'VAT_DEBIT', 'SALES', 'SALES_RETURNS',
  'COST_OF_SALES', 'CASH_DIFFERENCE', 'CARD_RECEIVABLES', 'CARD_FEES', 'ISR_WITHHELD', 'ASSET_WRITE_OFF',
  'INVENTORY_ADJUSTMENT', 'ASSET_SALE_REVENUE', 'ASSET_SALE_COST', 'FUEL_IDP', 'CASH_SHORTAGE_RECEIVABLE', 'CASH_OVERAGE',
  'ISR_PAYABLE', 'ISR_ANNUAL_PAYABLE', 'ISR_PREPAYMENT', 'ISO_PAYABLE', 'VAT_SPECIAL_WITHHELD'))
  NOT VALID;
ALTER TABLE system_account VALIDATE CONSTRAINT system_account_role_ck;
