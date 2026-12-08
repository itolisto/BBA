-- A system role for the payables of suppliers from abroad (slice T-SUP, stage 2). Owning module: ledger. Implements: UC-COA-006 (the
-- list, fifteen roles), UC-COA-007 (setting it); BR-COA-007 (the role list; one role per account), BR-SUP-010 and BR-SUP-022 (an
-- EXTERIOR supplier's payables are this role's account; the demo names V41's 211010105, provisional for the accountant).
--
-- system_account_role_ck of V20261126140000__coa_card_fees_role widened, nothing else: SUPPLIERS_FOREIGN joins the list. A whole-
-- constraint rewrite: slices 14h, 16, T-INV and 14c restate the same check in parallel, so each regenerates it from the live text at
-- its merge. A role never set has no row, so no existing row changes and every company starts with the role unnamed. The guards of
-- system_account (BR-COA-007: an active posting account, one role per account) and system_account_bank_guard (BR-TRE-007) apply to
-- it as to every role other than BANK. The subledger-group guards (BR-TRE-007's group of RECEIVABLES, SUPPLIERS and INVENTORY in
-- bank_account_guard and system_account_bank_guard, BR-INV-015's item_account_controlled) are deliberately not widened: they
-- protect the group of SUPPLIERS_FOREIGN's account only while it shares SUPPLIERS' group, as the demo's 211010105 shares 2110101
-- with 211010101; the database does not force that. Adding the role to their lists waits for the accountant's confirmation of
-- the account, and for the other tracks that restate those functions (db-reviewer 2026-12-08, W1; listed in the slice's report).
-- The order the list shows is the application's (SystemRole), not the database's.
--
-- The table holds a handful of rows per tenant; the ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. The check is
-- added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.

ALTER TABLE system_account DROP CONSTRAINT system_account_role_ck;
ALTER TABLE system_account ADD CONSTRAINT system_account_role_ck CHECK (role IN (
  'CASH', 'BANK', 'RECEIVABLES', 'VAT_CREDIT', 'INVENTORY', 'SUPPLIERS', 'SUPPLIERS_FOREIGN', 'VAT_DEBIT', 'SALES', 'SALES_RETURNS',
  'COST_OF_SALES', 'CASH_DIFFERENCE', 'CARD_RECEIVABLES', 'CARD_FEES', 'ISR_WITHHELD')) NOT VALID;
ALTER TABLE system_account VALIDATE CONSTRAINT system_account_role_ck;
