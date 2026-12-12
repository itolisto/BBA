-- The journal takes the entries of a cash deposit's confirmation (slice 14e, 2026-12-11; gap G-06; A3, c-85 a, c-86 a). Owning module:
-- ledger. Implements: UC-POS-021 and UC-POS-022 (a confirmation's entry: origin SALES, type TB when the bank credited it from a
-- statement line, EG when it never did, document CASH_DEPOSIT_CONFIRMATION, purpose MAIN); BR-POS-015, BR-POS-016, BR-JRN-014,
-- BR-NUM-001 (SALES posts TB and EG already: no series of its own, the confirmation is known by its entry's number, the list's
-- decision 6). After sales' V20261211230100__pos_cash_deposit_confirmation, which installs the confirmation's agreement
-- (journal_entry_cash_deposit_confirmation_tg), so the type is admitted only once its check exists.
--
-- One check widened, nothing else, restated whole from its live text on main at 0.200.19 (433d9ad3), found with
-- grep -lE "CONSTRAINT journal_entry_document_ck" db/migrations/*.sql | sort | tail -1:
-- journal_entry_document_ck from V20261211200200__jrn_advance_refund_type (slice 14c-1 stage c, ADVANCE_REFUND kept), with one branch
-- added after CASH_SHORTAGE_REPAYMENT's: (origin = 'SALES' AND type IN ('TB', 'EG') AND document_type = 'CASH_DEPOSIT_CONFIRMATION'
-- AND document_id IS NOT NULL AND document_purpose = 'MAIN').
-- journal_entry_origin_type_ck is untouched (SALES already admits TB and EG, V20261211200200's text); journal_entry_type_check already
-- admits both; 13b's journal_entry_document_date_ck is untouched. One live entry per document and purpose stays
-- journal_entry_document_uq's. A new document type of an existing caller of Postings (sales), so no ADR-0016 amendment (10a-2's, 15b's
-- and 14c-1's precedent). The entry copies no other entry's lines, so the ledger's line guard gains no exemption.
--
-- The table holds the entries of every tenant; the ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. The check is
-- added NOT VALID and validated (every existing row passes the wider check); validation reads the table without RLS, so no FORCE is
-- lifted. A branch that merges after this restates it from this text, or drops the confirmation silently.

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
  OR (origin = 'SALES' AND type IN ('TB', 'EG') AND document_type = 'CASH_DEPOSIT_CONFIRMATION' AND document_id IS NOT NULL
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
