-- The journal takes the entries of the card settlements (ADR-0016, increment 10a, stage 2). Owning module: ledger. Implements:
-- UC-TRE-015 (a settlement's entry: type IN, origin TREASURY, document CARD_SETTLEMENT, purpose MAIN), UC-TRE-018 (its void through
-- Postings.voidFor); BR-TRE-014, BR-NUM-001 (IN, an existing type and series, shared with the bank movements, the receipts and the
-- cash deposits), BR-JRN-014.
--
-- journal_entry_document_ck of V20261126100100__jrn_cash_types widened, nothing else: one branch added, an entry of origin
-- TREASURY of type IN may name a CARD_SETTLEMENT with the purpose MAIN; every other branch is copied unchanged. The origin's types
-- (journal_entry_origin_type_ck: TREASURY posts IN, EG or TB) already allow it. One live entry per document and purpose stays
-- journal_entry_document_uq's. The agreement of a settlement with its entry is treasury's migration
-- (V20261126140200__tre_card_settlement). No line of the entry copies another entry's, so the exemptions of BR-JRN-015 and
-- BR-JRN-016 (the ledger's line guard) do not reach it.
--
-- The table holds the entries of every tenant; the ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. The check is
-- added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.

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
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;
