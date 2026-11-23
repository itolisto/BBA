-- The journal takes the entries of supplier invoices (ADR-0016). Owning module: ledger. Implements: UC-PAY-003 (step 9: an
-- invoice's entry, type CO, origin PURCHASING, document SUPPLIER_INVOICE), UC-PAY-004 (its void through Postings.voidFor);
-- BR-NUM-001 (type CO), BR-PAY-012, BR-JRN-014.
--
-- The checks of V20261122100000 widened, nothing else: the type CO, the origin PURCHASING, which posts CO only, and an entry of
-- origin PURCHASING names a SUPPLIER_INVOICE with its purpose MAIN. The agreement of an invoice with its entry is the purchasing
-- migration's (pay_supplier_invoice), as the bank movement's was treasury's.
--
-- The table holds the entries of every tenant; the ALTERs take an ACCESS EXCLUSIVE lock until the migration commits. The checks
-- are added NOT VALID and validated (every existing row is MANUAL, REVERSAL or TREASURY and passes); validation reads the table
-- without RLS, so no FORCE is lifted.

ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_type_check;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_type_check CHECK (type IN ('DI', 'AJ', 'IN', 'EG', 'TB', 'CO')) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_type_check;

ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_check;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_check
  CHECK (origin IN ('MANUAL', 'REVERSAL', 'TREASURY', 'PURCHASING')) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_check;

-- Which types each origin posts (the reversal's AJ is journal_entry_reversal_ck's).
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_type_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_type_ck CHECK (
  (origin = 'MANUAL' AND type = 'DI') OR origin = 'REVERSAL' OR (origin = 'TREASURY' AND type IN ('IN', 'EG', 'TB'))
  OR (origin = 'PURCHASING' AND type = 'CO')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_type_ck;

-- The document each origin posts for.
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_document_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_document_ck CHECK (
  (document_type IS NULL AND document_id IS NULL AND document_purpose IS NULL AND origin IN ('MANUAL', 'REVERSAL'))
  OR (origin = 'TREASURY' AND document_type = 'BANK_MOVEMENT' AND document_id IS NOT NULL AND document_purpose = 'MAIN')
  OR (origin = 'PURCHASING' AND document_type = 'SUPPLIER_INVOICE' AND document_id IS NOT NULL AND document_purpose = 'MAIN')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;
