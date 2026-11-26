-- The journal takes the entries of the point of sale's cash sessions (ADR-0016, increment 7d). Owning module: ledger. Implements:
-- UC-POS-004 (a deposit's entry: type IN, origin SALES, document CASH_DEPOSIT, purpose MAIN), UC-POS-006 (its void through
-- Postings.voidFor), UC-POS-005 (a close's entry with a difference: type IN for an overage, EG for a shortage, origin SALES,
-- document CASH_SESSION, purpose MAIN; never voided); BR-NUM-001 (IN and EG, existing types and series, shared with treasury and
-- the receipts), BR-POS-002, BR-POS-006, BR-JRN-014.
--
-- The checks of V20261125120000 widened, nothing else: the origin SALES posts VE, IN or EG (was VE or IN); an entry of origin
-- SALES of type IN names a RECEIPT, a CASH_DEPOSIT or a CASH_SESSION, and one of type EG only a CASH_SESSION, each with the
-- purpose MAIN; an entry of type VE still names a SALE with MAIN or COST. One live entry per document and purpose stays
-- journal_entry_document_uq's. The agreement of a deposit and of a session with their entries is the sales migration's
-- (V20261126100200__pos_cash_session). No line of these entries copies another entry's, so the exemptions of BR-JRN-015 and
-- BR-JRN-016 (the ledger line guard) do not reach them.
--
-- The table holds the entries of every tenant; the ALTERs take an ACCESS EXCLUSIVE lock until the migration commits. The checks
-- are added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.

-- Which types each origin posts (the reversal's AJ is journal_entry_reversal_ck's).
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_type_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_type_ck CHECK (
  (origin = 'MANUAL' AND type = 'DI') OR origin = 'REVERSAL' OR (origin = 'TREASURY' AND type IN ('IN', 'EG', 'TB'))
  OR (origin = 'PURCHASING' AND type IN ('CO', 'EG')) OR (origin = 'SALES' AND type IN ('VE', 'IN', 'EG'))
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_type_ck;

-- The document each origin posts for, and with which purposes.
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_document_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_document_ck CHECK (
  (document_type IS NULL AND document_id IS NULL AND document_purpose IS NULL AND origin IN ('MANUAL', 'REVERSAL'))
  OR (origin = 'TREASURY' AND document_type = 'BANK_MOVEMENT' AND document_id IS NOT NULL AND document_purpose = 'MAIN')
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
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;
