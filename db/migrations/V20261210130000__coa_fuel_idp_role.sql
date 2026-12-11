-- The system role of the IDP on fuel purchases (slice 17-rest stage 5, part D; provisional). Owning module: ledger. Implements:
-- UC-COA-006 (the list, twenty roles), UC-COA-007 (setting it), UC-PAY-003 as revised (the invoice's entry debits its IDP to the
-- role's account; E11 when the role names none); BR-COA-007 (the role list; one role per account), BR-TAX-030 (provisional: the IDP
-- of a purchase posts to FUEL_IDP; the account is the accountant's answer to a-66, still open, so the demo seed names an existing
-- V41 account and no account is added to the chart), BR-TAX-024.
--
-- system_account_role_ck of V20261209004000__coa_asset_sale_roles (slice 19c, the live text on main after slice 14a, which added no
-- role: SUPPLIERS_FOREIGN, ASSET_WRITE_OFF, INVENTORY_ADJUSTMENT, ASSET_SALE_REVENUE and ASSET_SALE_COST kept) widened, nothing
-- else: FUEL_IDP joins the list. A role never set has no row, so no existing row changes and every company starts with it unnamed.
-- The guards of system_account (BR-COA-007: an active posting account, one role per account), system_account_bank_guard (BR-TRE-007)
-- and system_account_item_guard (BR-INV-015) apply to it as to every role other than BANK. The order the list shows is the
-- application's (SystemRole), not the database's.
--
-- The table holds a handful of rows per tenant; the ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. The check is
-- added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.
-- A branch that adds a role after this one restates the check from this file (numbered at the merge after main's latest migration).

ALTER TABLE system_account DROP CONSTRAINT system_account_role_ck;
ALTER TABLE system_account ADD CONSTRAINT system_account_role_ck CHECK (role IN (
  'CASH', 'BANK', 'RECEIVABLES', 'VAT_CREDIT', 'INVENTORY', 'SUPPLIERS', 'SUPPLIERS_FOREIGN', 'VAT_DEBIT', 'SALES', 'SALES_RETURNS',
  'COST_OF_SALES', 'CASH_DIFFERENCE', 'CARD_RECEIVABLES', 'CARD_FEES', 'ISR_WITHHELD', 'ASSET_WRITE_OFF',
  'INVENTORY_ADJUSTMENT', 'ASSET_SALE_REVENUE', 'ASSET_SALE_COST', 'FUEL_IDP')) NOT VALID;
ALTER TABLE system_account VALIDATE CONSTRAINT system_account_role_ck;
