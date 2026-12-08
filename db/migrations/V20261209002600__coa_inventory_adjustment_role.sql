-- A system role for the stock adjustments' counterpart (slice 17-adj stage 2). Owning module: ledger. Implements: UC-COA-006 (the
-- list, seventeen roles), UC-COA-007 (setting it), UC-INV-033 (E6: the role names no account); BR-COA-007 (the role list; one role per
-- account), BR-INV-031 (INVENTORY_ADJUSTMENT: the account an approved adjustment posts its net difference to, unless it is an internal
-- consumption; R-11 a, 2026-12-08: 612010160 "Ajuste de inventario de mermas y regalias", provisional until the accountant answers).
--
-- system_account_role_ck of V20261209002100__jrn_asset_write_off_type (slice 19b stage 2, main's live text; SUPPLIERS_FOREIGN and
-- ASSET_WRITE_OFF kept) widened, nothing else: INVENTORY_ADJUSTMENT joins the list. A role never set has no row, so no existing row
-- changes and every company starts with the role unnamed (the demo names it in its seed).
-- The guards of system_account (BR-COA-007: an active posting account, one role per account), system_account_bank_guard (BR-TRE-007)
-- and system_account_item_guard (BR-INV-015: no account an item or a node names under another kind) apply to it as to every role
-- other than BANK. The order the list shows is the application's (SystemRole), not the database's.
--
-- The table holds a handful of rows per tenant; the ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. The check is
-- added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.
-- Regenerated at the merge onto main 737f2da3 from 19b's text; a branch that adds a role after this one restates it from this file.

ALTER TABLE system_account DROP CONSTRAINT system_account_role_ck;
ALTER TABLE system_account ADD CONSTRAINT system_account_role_ck CHECK (role IN (
  'CASH', 'BANK', 'RECEIVABLES', 'VAT_CREDIT', 'INVENTORY', 'SUPPLIERS', 'SUPPLIERS_FOREIGN', 'VAT_DEBIT', 'SALES', 'SALES_RETURNS',
  'COST_OF_SALES', 'CASH_DIFFERENCE', 'CARD_RECEIVABLES', 'CARD_FEES', 'ISR_WITHHELD', 'ASSET_WRITE_OFF',
  'INVENTORY_ADJUSTMENT')) NOT VALID;
ALTER TABLE system_account VALIDATE CONSTRAINT system_account_role_ck;
