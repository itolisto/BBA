-- The depreciation's entry type (slice 19a stage 4). Owning module: ledger. Implements: UC-AST-007 (a month's depreciation posts one
-- entry), UC-AST-009 (its void reverses it), UC-NUM-001 (the series DEP); BR-NUM-001 (the type DEP joins the catalogue with the module
-- that posts it, origin ASSETS: the 19 list's decision 3, user 2026-12-07; asset codes keep AF, BR-NUM-002), BR-AST-009, BR-JRN-014.
-- Before V20261208150100__ast_depreciation, whose deferred check proves a DEPRECIATION_RUN entry is its run's.
--
-- journal_entry's four checks are restated whole, each from its text on main as of V20261207150100__jrn_reversal_class (the type
-- check and the origin-type check) and V20261127140000__jrn_receipt_return_type (the document check) and V20261125100000__jrn_sales_types
-- (the origin check), each widened by one value or one branch and nothing else; dropped and added NOT VALID, then validated (every row
-- passes: no row is ASSETS or DEP yet). A branch that rebases onto a newer rewrite of any of them restates it from that text.
--   1. journal_entry_origin_check: + 'ASSETS'.
--   2. journal_entry_type_check: + 'DEP'.
--   3. journal_entry_origin_type_ck: + (origin = 'ASSETS' AND type = 'DEP').
--   4. journal_entry_document_ck: + (origin = 'ASSETS' AND type = 'DEP' AND document_type = 'DEPRECIATION_RUN' AND document_id IS NOT
--      NULL AND document_purpose = 'MAIN').
-- The number check (`^[A-Z]{2,4}-`, V20261117110300) and number_sequence's type check (`^[A-Z]{2,4}$`) already admit DEP. No function,
-- trigger or grant changes; the line guard's exemptions (BR-JRN-015, BR-JRN-016) do not name DEPRECIATION_RUN: its lines copy nothing.

-- 1 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_check;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_check
  CHECK (origin IN ('MANUAL', 'REVERSAL', 'TREASURY', 'PURCHASING', 'SALES', 'ASSETS')) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_check;

-- 2 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_type_check;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_type_check
  CHECK (type IN ('DI', 'AJ', 'AP', 'RV', 'IN', 'EG', 'TB', 'CO', 'VE', 'DEP')) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_type_check;

-- 3 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_type_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_type_ck CHECK (
  (origin = 'MANUAL' AND type IN ('DI', 'AJ', 'AP')) OR (origin = 'REVERSAL' AND type = 'RV')
  OR (origin = 'TREASURY' AND type IN ('IN', 'EG', 'TB'))
  OR (origin = 'PURCHASING' AND type IN ('CO', 'EG')) OR (origin = 'SALES' AND type IN ('VE', 'IN', 'EG', 'TB'))
  OR (origin = 'ASSETS' AND type = 'DEP')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_type_ck;

-- 4 ---------------------------------------------------------------------------------------------------------------------------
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
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;
