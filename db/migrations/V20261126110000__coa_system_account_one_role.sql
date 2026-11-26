-- One system role per account (BR-COA-007, UC-COA-007 E7; the user's decision M2 of the 7d fix round, 2026-11-26): an account is
-- named by at most one role of a company, so no posting by role can put two lines of one entry on one account (a cash session's
-- difference against the cash account itself, the reason found by the security review of 7d).
--
-- Existing rows, checked before this migration: the seeds name eleven roles on eleven different accounts in each demo company
-- (db/seeds/070_demo_system_accounts.sql), the local database held no account named by two roles (2026-11-26), and the api tests
-- create their own tenants. There is no production yet, so the index is built where it can only succeed.
--
-- system_account_account_key replaces system_account_account_idx (the same columns and predicate, now unique): the foreign key's
-- lookup, the account's guard (account_system_role_guard) and the bank movement's role check (V20261126100300) read it as they read
-- the old one. The application answers COA_ACCOUNT_ROLE_TAKEN first (UC-COA-007 step 4), holding the account FOR NO KEY UPDATE, so
-- two changes naming one account at once take turns and the second reads the first's row and answers the same code
-- (TC-COA-007-14); this index refuses any other writer.

CREATE UNIQUE INDEX system_account_account_key ON system_account (tenant_id, account_id) WHERE account_id IS NOT NULL;
DROP INDEX system_account_account_idx;
