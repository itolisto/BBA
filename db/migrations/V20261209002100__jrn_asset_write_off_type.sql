-- An asset's write-off entry and its system role (slice 19b stage 2). Owning module: ledger. Implements: UC-AST-013 (an approved
-- write-off posts one entry), UC-AST-015 (its void reverses it), UC-NUM-001 (the series BAJ), UC-COA-007 (the role ASSET_WRITE_OFF);
-- BR-NUM-001 (the type BAJ, origin ASSETS: the 19b list's Conflict 1, accepted by the user 2026-12-08), BR-AST-015, BR-COA-007,
-- BR-JRN-014. Before V20261209002200__ast_fixed_asset_write_off, whose deferred check proves a FIXED_ASSET_MOVEMENT entry is its
-- movement's.
--
-- Four checks restated whole from their live text on main, each widened by one value or one branch and nothing else; dropped and
-- added NOT VALID, then validated (every row passes the wider check: no row is BAJ, FIXED_ASSET_MOVEMENT or ASSET_WRITE_OFF yet):
--   1. journal_entry_type_check (live text V20261208150000__jrn_depreciation_type): + 'BAJ'.
--   2. journal_entry_origin_type_ck (live text V20261208170000__jrn_stock_opening_type): ASSETS admits BAJ beside DEP.
--   3. journal_entry_document_ck (live text V20261208170000): + (origin = 'ASSETS' AND type = 'BAJ' AND document_type =
--      'FIXED_ASSET_MOVEMENT' AND document_id IS NOT NULL AND document_purpose = 'MAIN').
--   4. system_account_role_ck (live text V20261209000300__coa_suppliers_foreign_role, SUPPLIERS_FOREIGN kept): + 'ASSET_WRITE_OFF',
--      the account a write-off debits
--      with the asset's book value (provisional, a-70 a: V41's 613010106 "Perdida en venta de Activos fijos", seeded by
--      db/seeds/070_demo_system_accounts.sql). A role never set has no row, so every company starts with it unnamed; the guards of
--      system_account (BR-COA-007, BR-TRE-007, BR-INV-015) apply to it as to every role other than BANK.
-- journal_entry_origin_check is not touched: its text of V20261208170000 already admits ASSETS. The number check (`^[A-Z]{2,4}-`)
-- and number_sequence's type check (`^[A-Z]{2,4}$`) already admit BAJ. No function, trigger or grant changes; the line guard's
-- exemptions (BR-JRN-015, BR-JRN-016) do not name FIXED_ASSET_MOVEMENT: its lines copy nothing.
--
-- The tables hold every tenant's rows; the ALTERs take an ACCESS EXCLUSIVE lock until the migration commits. Validation reads the
-- tables without RLS, so no FORCE is lifted. A branch that rebases onto a newer rewrite of any of them restates it from that text.
-- Renumbered at the merge after main's V20261209001800 (13b, T-PRICE, T-AR); none of those rewrote these four checks (13b keeps
-- its document_date rule in journal_entry_document_date_ck, apart), so the texts above are still main's live ones.

-- 1 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_type_check;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_type_check
  CHECK (type IN ('DI', 'AJ', 'AP', 'RV', 'IN', 'EG', 'TB', 'CO', 'VE', 'DEP', 'BAJ')) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_type_check;

-- 2 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_type_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_type_ck CHECK (
  (origin = 'MANUAL' AND type IN ('DI', 'AJ', 'AP')) OR (origin = 'REVERSAL' AND type = 'RV')
  OR (origin = 'TREASURY' AND type IN ('IN', 'EG', 'TB'))
  OR (origin = 'PURCHASING' AND type IN ('CO', 'EG')) OR (origin = 'SALES' AND type IN ('VE', 'IN', 'EG', 'TB'))
  OR (origin = 'ASSETS' AND type IN ('DEP', 'BAJ'))
  OR (origin = 'INVENTORY' AND type = 'AP')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_type_ck;

-- 3 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_document_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_document_ck CHECK (
  (document_type IS NULL AND document_id IS NULL AND document_purpose IS NULL AND origin IN ('MANUAL', 'REVERSAL'))
  OR (origin = 'TREASURY' AND document_type = 'BANK_MOVEMENT' AND document_id IS NOT NULL AND document_purpose = 'MAIN')
  OR (origin = 'TREASURY' AND type = 'IN' AND document_type = 'CARD_SETTLEMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'PURCHASING' AND type = 'CO' AND document_type = 'SUPPLIER_INVOICE' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'PURCHASING' AND type = 'EG' AND document_type = 'SUPPLIER_PAYMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'SALES' AND type = 'VE' AND document_type = 'SALE' AND document_id IS NOT NULL
      AND document_purpose IN ('MAIN', 'COST'))
  OR (origin = 'SALES' AND type = 'IN' AND document_type IN ('RECEIPT', 'CASH_DEPOSIT', 'CASH_SESSION') AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'SALES' AND type = 'EG' AND document_type = 'CASH_SESSION' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'SALES' AND type IN ('TB', 'EG', 'IN') AND document_type = 'CASH_DEPOSIT_CORRECTION' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'SALES' AND type = 'EG' AND document_type = 'RECEIPT_RETURN' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'ASSETS' AND type = 'DEP' AND document_type = 'DEPRECIATION_RUN' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'INVENTORY' AND type = 'AP' AND document_type = 'STOCK_OPENING' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'ASSETS' AND type = 'BAJ' AND document_type = 'FIXED_ASSET_MOVEMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;

-- 4 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE system_account DROP CONSTRAINT system_account_role_ck;
ALTER TABLE system_account ADD CONSTRAINT system_account_role_ck CHECK (role IN (
  'CASH', 'BANK', 'RECEIVABLES', 'VAT_CREDIT', 'INVENTORY', 'SUPPLIERS', 'SUPPLIERS_FOREIGN', 'VAT_DEBIT', 'SALES', 'SALES_RETURNS',
  'COST_OF_SALES', 'CASH_DIFFERENCE', 'CARD_RECEIVABLES', 'CARD_FEES', 'ISR_WITHHELD', 'ASSET_WRITE_OFF')) NOT VALID;
ALTER TABLE system_account VALIDATE CONSTRAINT system_account_role_ck;
