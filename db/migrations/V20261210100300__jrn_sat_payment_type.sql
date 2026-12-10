-- The journal takes the entries of a payment to SAT (slice 14a stage 3). Owning module: ledger. Implements: UC-PAY-021, UC-PAY-023
-- (a payment to SAT's entry: origin PURCHASING, type EG, document SAT_PAYMENT, purpose MAIN); BR-PAY-027, BR-JRN-014.
--
-- One check widened, nothing else: journal_entry_document_ck is restated whole from its live text on this branch,
-- V20261209002500__jrn_stock_adjustment_type (slice 17-adj stage 2, which kept 19b's, 12f's and 13a's values), with one branch
-- added: (origin = 'PURCHASING' AND type = 'EG' AND document_type = 'SAT_PAYMENT' AND document_id IS NOT NULL AND document_purpose =
-- 'MAIN'). journal_entry_origin_type_ck already admits PURCHASING with EG (a supplier payment's), journal_entry_origin_check admits
-- PURCHASING, journal_entry_type_check admits EG: none is touched; nor is 13b's journal_entry_document_date_ck. One live entry per
-- document and purpose stays journal_entry_document_uq's. The agreement of a payment to SAT with its entry is purchasing's migration
-- (V20261210100500__pay_sat_payment). The entry copies no other entry's lines, so the ledger's line guard gains no exemption: its
-- debit lines on the role ISR_WITHHELD's account pass the active and the required-dimension checks like any line.
--
-- The table holds the entries of every tenant; the ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. The check is
-- added NOT VALID and validated (every existing row passes the wider check: no entry is SAT_PAYMENT yet); validation reads the table
-- without RLS, so no FORCE is lifted. A branch that rebases onto a newer rewrite of this check restates it from that text.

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
