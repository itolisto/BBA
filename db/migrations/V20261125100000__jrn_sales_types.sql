-- The journal takes the entries of sale invoices (ADR-0016). Owning module: ledger. Implements: UC-SAL-003 (steps 9 and 11: a
-- sale's entry and its cost entry, type VE, origin SALES, document SALE with the purposes MAIN and COST), UC-SAL-004 (their void
-- through Postings.voidFor); BR-NUM-001 (type VE), BR-SAL-014, BR-SAL-015, BR-JRN-014.
--
-- The checks of V20261123160000 widened, nothing else: the type VE, the origin SALES, which posts VE only, and an entry of origin
-- SALES names a SALE with its purpose MAIN (the sale entry) or COST (the cost entry). One live entry per document and purpose
-- stays journal_entry_document_uq's, so a sale has at most two live entries. The agreement of a sale with its entries is the sales
-- migration's (sal_sale), as the supplier invoice's was purchasing's.
--
-- The table holds the entries of every tenant; the ALTERs take an ACCESS EXCLUSIVE lock until the migration commits. The checks
-- are added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.

ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_type_check;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_type_check CHECK (type IN ('DI', 'AJ', 'IN', 'EG', 'TB', 'CO', 'VE')) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_type_check;

ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_check;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_check
  CHECK (origin IN ('MANUAL', 'REVERSAL', 'TREASURY', 'PURCHASING', 'SALES')) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_check;

-- Which types each origin posts (the reversal's AJ is journal_entry_reversal_ck's).
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_type_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_type_ck CHECK (
  (origin = 'MANUAL' AND type = 'DI') OR origin = 'REVERSAL' OR (origin = 'TREASURY' AND type IN ('IN', 'EG', 'TB'))
  OR (origin = 'PURCHASING' AND type IN ('CO', 'EG')) OR (origin = 'SALES' AND type = 'VE')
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
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;
