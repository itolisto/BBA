-- Two system roles for the sale of a fixed asset (slice 19c stage 1). Owning module: ledger. Implements: UC-COA-006 (the list, nineteen
-- roles), UC-COA-007 (setting them), UC-AST-013 as revised (E11: a sale's disposal entry needs ASSET_SALE_COST when the asset has a
-- book value), UC-SAL-003 as revised (stage 2: a sale line of an asset credits ASSET_SALE_REVENUE); BR-COA-007 (the role list; one
-- role per account), BR-AST-017 (the sale of an asset: the sale credits its price, gross, to ASSET_SALE_REVENUE, and the disposal
-- entry debits the book value to ASSET_SALE_COST; provisional on the accountant's answer to a-70 a, whose option b, the net result to
-- 613010205 or 613010106, would change both entries).
--
-- system_account_role_ck of V20261209002600__coa_inventory_adjustment_role (slice 17-adj, main's live text: SUPPLIERS_FOREIGN,
-- ASSET_WRITE_OFF and INVENTORY_ADJUSTMENT kept) widened, nothing else: ASSET_SALE_REVENUE (V41's 421010101 "Venta de activos fijos")
-- and ASSET_SALE_COST (V41's 511020801 "Costo en venta de activos") join the list. A role never set has no row, so no existing row
-- changes and every company starts with both unnamed (the demo names them in its seed).
-- The guards of system_account (BR-COA-007: an active posting account, one role per account), system_account_bank_guard (BR-TRE-007)
-- and system_account_item_guard (BR-INV-015: no account an item or a node names under another kind) apply to them as to every role
-- other than BANK. The order the list shows is the application's (SystemRole), not the database's.
--
-- The table holds a handful of rows per tenant; the ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. The check is
-- added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.
-- A branch that adds a role after this one restates the check from this file (numbered at the merge after main's latest migration).

ALTER TABLE system_account DROP CONSTRAINT system_account_role_ck;
ALTER TABLE system_account ADD CONSTRAINT system_account_role_ck CHECK (role IN (
  'CASH', 'BANK', 'RECEIVABLES', 'VAT_CREDIT', 'INVENTORY', 'SUPPLIERS', 'SUPPLIERS_FOREIGN', 'VAT_DEBIT', 'SALES', 'SALES_RETURNS',
  'COST_OF_SALES', 'CASH_DIFFERENCE', 'CARD_RECEIVABLES', 'CARD_FEES', 'ISR_WITHHELD', 'ASSET_WRITE_OFF',
  'INVENTORY_ADJUSTMENT', 'ASSET_SALE_REVENUE', 'ASSET_SALE_COST')) NOT VALID;
ALTER TABLE system_account VALIDATE CONSTRAINT system_account_role_ck;
