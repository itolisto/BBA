-- The journal takes the entries of an opening load of stock (ADR-0016, amendment 4, accepted 2026-12-08; slice 12f). Owning module:
-- ledger. Implements: UC-INV-021 (a load's entry: origin INVENTORY, type AP, document STOCK_OPENING, purpose MAIN), UC-INV-022 (its
-- void through Postings.voidFor); BR-INV-021, BR-NUM-001 (AP, the series of slice 12e, shared with the manual AP entries), BR-JRN-014.
--
-- Three checks widened, nothing else; each is restated whole from its live text on main, which for all three is
-- V20261208150000__jrn_depreciation_type (slice 19a stage 4: origin ASSETS, type DEP, document DEPRECIATION_RUN), so every value and
-- branch of that migration is kept (plan 5c, "Whole-constraint migrations"; renumbered after it at the merge of 12f, 2026-12-08):
-- - journal_entry_origin_check: + 'INVENTORY'.
-- - journal_entry_origin_type_ck: + (origin = 'INVENTORY' AND type = 'AP').
-- - journal_entry_document_ck: + (origin = 'INVENTORY' AND type = 'AP' AND document_type = 'STOCK_OPENING' AND document_id IS NOT
--   NULL AND document_purpose = 'MAIN').
-- journal_entry_type_check is not touched: its text of V20261208150000 already admits AP (since V20261207150100) and DEP.
-- One live entry per document and purpose stays journal_entry_document_uq's. The agreement of a load with its entry is inventory's
-- migration (V20261208170100__inv_stock_opening). The load's entry copies no other entry's lines, so the ledger's line guard gains no
-- exemption; the partner columns stay MANUAL's (journal_entry_partner_ck).
--
-- The table holds the entries of every tenant; the ALTERs take an ACCESS EXCLUSIVE lock until the migration commits. Each check is
-- added NOT VALID and validated (every existing row passes the wider check: no row is INVENTORY yet); validation reads the table
-- without RLS, so no FORCE is lifted. A branch that rebases onto a newer rewrite of any of them restates it from that text.

ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_check;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_check
  CHECK (origin IN ('MANUAL', 'REVERSAL', 'TREASURY', 'PURCHASING', 'SALES', 'ASSETS', 'INVENTORY')) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_check;

ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_type_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_type_ck CHECK (
  (origin = 'MANUAL' AND type IN ('DI', 'AJ', 'AP')) OR (origin = 'REVERSAL' AND type = 'RV')
  OR (origin = 'TREASURY' AND type IN ('IN', 'EG', 'TB'))
  OR (origin = 'PURCHASING' AND type IN ('CO', 'EG')) OR (origin = 'SALES' AND type IN ('VE', 'IN', 'EG', 'TB'))
  OR (origin = 'ASSETS' AND type = 'DEP')
  OR (origin = 'INVENTORY' AND type = 'AP')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_type_ck;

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
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;
