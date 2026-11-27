-- The journal takes the entries of a returned cheque (ADR-0016, increment 10a-2, stage 2). Owning module: ledger. Implements:
-- UC-SAL-011 (a return's entry: origin SALES, type EG, document RECEIPT_RETURN, purpose MAIN), UC-SAL-012 (its void through
-- Postings.voidFor); BR-SAL-022, BR-NUM-001 (EG, an existing type and series, shared), BR-JRN-014.
--
-- One check widened, nothing else:
-- - journal_entry_document_ck (its text of V20261127120200__jrn_deposit_correction_type, live until now): one branch added, an
--   entry of origin SALES of type EG may name a RECEIPT_RETURN with the purpose MAIN; every other branch is copied unchanged.
--     +  OR (origin = 'SALES' AND type = 'EG' AND document_type = 'RECEIPT_RETURN' AND document_id IS NOT NULL
--     +      AND document_purpose = 'MAIN')
-- journal_entry_origin_type_ck is not touched: the origin SALES already posts EG (V20261126100100__jrn_cash_types).
-- One live entry per document and purpose stays journal_entry_document_uq's. The agreement of a return with its entry is the sales
-- migration's (V20261127140100__sal_receipt_return). The return's debit lines copy the receipt's credit lines (BR-JRN-016 as
-- widened); the ledger's line guard exempts them in V20261127140200__jrn_receipt_return_line_exemption, after the sales migration
-- that proves them.
--
-- The table holds the entries of every tenant; the ALTERs take an ACCESS EXCLUSIVE lock until the migration commits. The check is
-- added NOT VALID and validated (every existing row passes the wider check); validation reads the table without RLS, so no FORCE is
-- lifted.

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
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;
