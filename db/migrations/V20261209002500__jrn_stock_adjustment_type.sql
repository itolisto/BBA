-- The journal takes the entries of an approved stock adjustment (slice 17-adj stage 2). Owning module: ledger. Implements: UC-INV-033
-- (an adjustment's entry: origin INVENTORY, type AJ, document STOCK_ADJUSTMENT, purpose MAIN); BR-INV-031, BR-NUM-001 (AJ, the
-- series of the manual AJ entries, shared), BR-JRN-014.
--
-- Two checks widened, nothing else; each is restated whole from its live text on main, which for both is
-- V20261209002100__jrn_asset_write_off_type (slice 19b stage 2: ASSETS admits BAJ, document FIXED_ASSET_MOVEMENT), so every value and
-- branch of that migration and of 12f's before it is kept (plan 5c, "Whole-constraint migrations"):
-- - journal_entry_origin_type_ck: the INVENTORY branch takes AJ beside AP.
-- - journal_entry_document_ck: + (origin = 'INVENTORY' AND type = 'AJ' AND document_type = 'STOCK_ADJUSTMENT' AND document_id IS NOT
--   NULL AND document_purpose = 'MAIN').
-- journal_entry_origin_check (V20261208170000: INVENTORY admitted) and journal_entry_type_check (V20261209002100: AJ admitted since
-- the journal's first migration) are not touched; nor is 13b's journal_entry_document_date_ck. One live entry per document and purpose stays journal_entry_document_uq's. The
-- agreement of an adjustment with its entry is inventory's migration (V20261209002800__inv_stock_adjustment). The entry copies no
-- other entry's lines, so the ledger's line guard gains no exemption; the partner columns stay MANUAL's (journal_entry_partner_ck).
-- A manual entry's class (ADR-0021) is its origin MANUAL with its type: an INVENTORY entry of type AJ is no manual adjustment, and
-- the journal's void refuses it as any document's entry (JRN_ENTRY_BELONGS_TO_DOCUMENT).
--
-- The table holds the entries of every tenant; the ALTERs take an ACCESS EXCLUSIVE lock until the migration commits. Each check is
-- added NOT VALID and validated (every existing row passes the wider check: no INVENTORY entry is AJ yet); validation reads the
-- table without RLS, so no FORCE is lifted. Regenerated at the merge onto main 737f2da3 from 19b's text and renumbered after main's
-- V20261209002400; a branch that rebases onto a newer rewrite of either restates it from that text.

ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_type_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_type_ck CHECK (
  (origin = 'MANUAL' AND type IN ('DI', 'AJ', 'AP')) OR (origin = 'REVERSAL' AND type = 'RV')
  OR (origin = 'TREASURY' AND type IN ('IN', 'EG', 'TB'))
  OR (origin = 'PURCHASING' AND type IN ('CO', 'EG')) OR (origin = 'SALES' AND type IN ('VE', 'IN', 'EG', 'TB'))
  OR (origin = 'ASSETS' AND type IN ('DEP', 'BAJ'))
  OR (origin = 'INVENTORY' AND type IN ('AP', 'AJ'))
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
  OR (origin = 'ASSETS' AND type = 'BAJ' AND document_type = 'FIXED_ASSET_MOVEMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'INVENTORY' AND type = 'AJ' AND document_type = 'STOCK_ADJUSTMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;
