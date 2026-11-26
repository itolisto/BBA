-- Two system roles for the point of sale's cash sessions (increment 7d). Owning module: ledger. Implements: UC-COA-006 (the list,
-- thirteen roles), UC-COA-007 (setting them); BR-COA-007 (the role list), BR-POS-003 (CARD_RECEIVABLES: the account a card sale
-- at the counter debits, the prototype's CXC_CARD, 112010103 in the demo seeds), BR-POS-006 (CASH_DIFFERENCE, "Diferencias de
-- caja": the account a cash session's shortage or overage posts to; the V41 chart has none, so a company names a sub-account of
-- its own, UC-COA-005; the accountant's question a-32).
--
-- system_account_role_ck of V20261120180000 widened, nothing else: the two roles join the list. A role never set has no row, so
-- no existing row changes and every company starts with both roles unnamed. The guards of system_account (BR-COA-007: an active
-- posting account) and system_account_bank_guard (BR-TRE-007: no bank account's ledger account, V20261123110000) apply to them as
-- to every role other than BANK. The order the list shows is the application's (SystemRole), not the database's.
--
-- The table holds a handful of rows per tenant; the ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. The check is
-- added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.

ALTER TABLE system_account DROP CONSTRAINT system_account_role_ck;
ALTER TABLE system_account ADD CONSTRAINT system_account_role_ck CHECK (role IN (
  'CASH', 'BANK', 'RECEIVABLES', 'VAT_CREDIT', 'INVENTORY', 'SUPPLIERS', 'VAT_DEBIT', 'SALES', 'SALES_RETURNS', 'COST_OF_SALES',
  'CASH_DIFFERENCE', 'CARD_RECEIVABLES', 'ISR_WITHHELD')) NOT VALID;
ALTER TABLE system_account VALIDATE CONSTRAINT system_account_role_ck;
