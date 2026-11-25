-- The journal takes the entries of customer receipts (ADR-0016). Owning module: ledger. Implements: UC-SAL-009 (step 9: a
-- receipt's entry, type IN, origin SALES, document RECEIPT with the purpose MAIN), UC-SAL-010 (its void through Postings.voidFor);
-- BR-NUM-001 (type IN, already a type and a series, shared with treasury's deposits and bank credit notes), BR-SAL-019, BR-JRN-014.
--
-- The checks of V20261125100000 widened, nothing else: the origin SALES posts VE or IN (was VE only), and an entry of origin SALES
-- of type IN names a RECEIPT with its purpose MAIN; an entry of origin SALES of type VE still names a SALE with MAIN or COST, so
-- neither document can borrow the other's type. One live entry per document and purpose stays journal_entry_document_uq's. The
-- agreement of a receipt with its entry is the sales migration's (V20261125120100__sal_receipt), and the exemption of its copied
-- credit lines from the ledger's line guard is V20261125120200__jrn_receipt_line_exemption, applied after it (BR-JRN-016).
--
-- The table holds the entries of every tenant; the ALTERs take an ACCESS EXCLUSIVE lock until the migration commits. The checks
-- are added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.

-- Which types each origin posts (the reversal's AJ is journal_entry_reversal_ck's).
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_type_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_type_ck CHECK (
  (origin = 'MANUAL' AND type = 'DI') OR origin = 'REVERSAL' OR (origin = 'TREASURY' AND type IN ('IN', 'EG', 'TB'))
  OR (origin = 'PURCHASING' AND type IN ('CO', 'EG')) OR (origin = 'SALES' AND type IN ('VE', 'IN'))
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
  OR (origin = 'SALES' AND type = 'IN' AND document_type = 'RECEIPT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;
