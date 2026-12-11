-- The two system roles that split a cash session's difference by its sign and its bearer (slice 15b stage 4, 2026-12-11; c-52 a,
-- provisional). Owning module: ledger. Implements: UC-COA-006 (the list, twenty-two roles), UC-COA-007 (setting them), UC-POS-005
-- and UC-POS-007 as revised (the close's line 2 by sign and bearer); BR-COA-007 (the role list; one role per account), BR-POS-013
-- (new: a shortage the reviewer puts on the cashier debits CASH_SHORTAGE_RECEIVABLE, an overage credits CASH_OVERAGE; a shortage
-- the company bears keeps CASH_DIFFERENCE). The accounts are the accountant's answer to a-32, still open: the demo seed names
-- 112040111 and 421010105, company sub-accounts under 1120401 and 4210101 (not in the V41 file), as 613010108 is.
--
-- system_account_role_ck of V20261210130000__coa_fuel_idp_role (slice 17-rest stage 5, the live text on main at 0.200.9:
-- SUPPLIERS_FOREIGN, ASSET_WRITE_OFF, INVENTORY_ADJUSTMENT, ASSET_SALE_REVENUE, ASSET_SALE_COST and FUEL_IDP kept) widened,
-- nothing else: CASH_SHORTAGE_RECEIVABLE and CASH_OVERAGE join the list. A role never set has no row, so no existing row changes
-- and every company starts with both unnamed. The guards of system_account (BR-COA-007: an active posting account, one role per
-- account), system_account_bank_guard (BR-TRE-007) and system_account_item_guard (BR-INV-015) apply to them as to every role
-- other than BANK. The order the list shows is the application's (SystemRole), not the database's.
--
-- The table holds a handful of rows per tenant; the ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. The check is
-- added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.
-- A branch that adds a role after this one restates the check from this file (numbered at the merge after main's latest migration).

ALTER TABLE system_account DROP CONSTRAINT system_account_role_ck;
ALTER TABLE system_account ADD CONSTRAINT system_account_role_ck CHECK (role IN (
  'CASH', 'BANK', 'RECEIVABLES', 'VAT_CREDIT', 'INVENTORY', 'SUPPLIERS', 'SUPPLIERS_FOREIGN', 'VAT_DEBIT', 'SALES', 'SALES_RETURNS',
  'COST_OF_SALES', 'CASH_DIFFERENCE', 'CARD_RECEIVABLES', 'CARD_FEES', 'ISR_WITHHELD', 'ASSET_WRITE_OFF',
  'INVENTORY_ADJUSTMENT', 'ASSET_SALE_REVENUE', 'ASSET_SALE_COST', 'FUEL_IDP', 'CASH_SHORTAGE_RECEIVABLE', 'CASH_OVERAGE'))
  NOT VALID;
ALTER TABLE system_account VALIDATE CONSTRAINT system_account_role_ck;
