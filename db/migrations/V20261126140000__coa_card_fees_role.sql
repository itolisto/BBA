-- A system role for the card processors' commissions (increment 10a, stage 2). Owning module: ledger. Implements: UC-COA-006 (the
-- list, fourteen roles), UC-COA-007 (setting it); BR-COA-007 (the role list; one role per account), BR-TRE-014 (CARD_FEES: the
-- account a card settlement debits with the processor's commission; the V41 chart has none of its own, so a company names a
-- sub-account, UC-COA-005; the accountant's question a-33).
--
-- system_account_role_ck of V20261126100000__coa_cash_roles widened, nothing else: CARD_FEES joins the list. A role never set has
-- no row, so no existing row changes and every company starts with the role unnamed. The guards of system_account (BR-COA-007:
-- an active posting account, one role per account, V20261126110000) and system_account_bank_guard (BR-TRE-007: no bank account's
-- ledger account, V20261123110000) apply to it as to every role other than BANK; bank_movement_guard refuses any role's account as
-- a movement's other side (V20261126100300), so the commissions' account cannot be the bank fees' account a debit note uses
-- (BR-TRE-005). The order the list shows is the application's (SystemRole), not the database's.
--
-- The table holds a handful of rows per tenant; the ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. The check is
-- added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.

ALTER TABLE system_account DROP CONSTRAINT system_account_role_ck;
ALTER TABLE system_account ADD CONSTRAINT system_account_role_ck CHECK (role IN (
  'CASH', 'BANK', 'RECEIVABLES', 'VAT_CREDIT', 'INVENTORY', 'SUPPLIERS', 'VAT_DEBIT', 'SALES', 'SALES_RETURNS', 'COST_OF_SALES',
  'CASH_DIFFERENCE', 'CARD_RECEIVABLES', 'CARD_FEES', 'ISR_WITHHELD')) NOT VALID;
ALTER TABLE system_account VALIDATE CONSTRAINT system_account_role_ck;
