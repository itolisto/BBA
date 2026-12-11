-- The journal takes the entries of an advance's refund (slice 14c-1 part c, 2026-12-11; gap G-20; N-10 b, 3.14 a, 14-v231 decision 2).
-- Owning module: ledger. Implements: UC-PAY-033 and UC-PAY-034 (a refund's entry: origin PURCHASING, type IN, document
-- ADVANCE_REFUND, purpose MAIN); BR-PAY-031, BR-JRN-014, BR-NUM-001 (PURCHASING posts IN). After purchasing's
-- V20261211200000__pay_advance_refund, which installs the refund's agreement (journal_entry_advance_refund_tg), so the type is admitted
-- only once its check exists.
--
-- Two checks widened, nothing else, each restated whole from its live text on main at 0.200.17 (808d12b0), found with
-- grep -lE "CONSTRAINT <name>" db/migrations/*.sql | sort | tail -1:
-- 1. journal_entry_origin_type_ck from V20261209002500__jrn_stock_adjustment_type: the origin PURCHASING admits type IN beside CO and
--    EG (a refund is money coming in):  (origin = 'PURCHASING' AND type IN ('CO', 'EG'))  ->  ... type IN ('CO', 'EG', 'IN')).
-- 2. journal_entry_document_ck from V20261211110500__jrn_cash_shortage_repayment_type, with one branch added after SAT_PAYMENT's:
--    (origin = 'PURCHASING' AND type = 'IN' AND document_type = 'ADVANCE_REFUND' AND document_id IS NOT NULL AND document_purpose =
--    'MAIN').
-- journal_entry_type_check already admits IN; 13b's journal_entry_document_date_ck is untouched. One live entry per document and
-- purpose stays journal_entry_document_uq's. A new document type of an existing caller of Postings (purchasing), so no ADR-0016
-- amendment (15b's and 10a-2's precedent). The entry copies no other entry's lines, so the ledger's line guard gains no exemption.
--
-- The table holds the entries of every tenant; each ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. Each check is
-- added NOT VALID and validated (every existing row passes the wider check); validation reads the table without RLS, so no FORCE is
-- lifted. A branch that merges after this restates both from this text, or drops the refund silently.

ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_type_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_type_ck CHECK (
  (origin = 'MANUAL' AND type IN ('DI', 'AJ', 'AP')) OR (origin = 'REVERSAL' AND type = 'RV')
  OR (origin = 'TREASURY' AND type IN ('IN', 'EG', 'TB'))
  OR (origin = 'PURCHASING' AND type IN ('CO', 'EG', 'IN')) OR (origin = 'SALES' AND type IN ('VE', 'IN', 'EG', 'TB'))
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
  OR (origin = 'PURCHASING' AND type = 'EG' AND document_type = 'SAT_PAYMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'PURCHASING' AND type = 'IN' AND document_type = 'ADVANCE_REFUND' AND document_id IS NOT NULL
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
  OR (origin = 'SALES' AND type = 'IN' AND document_type = 'CASH_SHORTAGE_REPAYMENT' AND document_id IS NOT NULL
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
