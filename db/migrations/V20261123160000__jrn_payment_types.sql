-- The journal takes the entries of supplier payments (ADR-0016). Owning module: ledger. Implements: UC-PAY-009 (step 7: a
-- payment's entry, type EG, origin PURCHASING, document SUPPLIER_PAYMENT), UC-PAY-010 (its void through Postings.voidFor);
-- BR-NUM-001 (type EG, shared with treasury), BR-PAY-018, BR-JRN-014.
--
-- 1. The checks of V20261123140000 widened: the origin PURCHASING posts CO for a SUPPLIER_INVOICE and EG for a SUPPLIER_PAYMENT
--    (the document and the type are tied, so the exemption of V20261123160300 cannot be reached by an invoice's entry). The agreement of a
--    payment with its entry is the purchasing migration's (pay_supplier_payment), as the invoice's was.
-- 2. The exemption of a payment's copied lines from the ledger's line guard (BR-JRN-015) is not here: it is the migration
--    V20261123160300__jrn_payment_line_exemption, applied after the purchasing migration that proves it
--    (V20261123160200__pay_supplier_payment), so the exemption is never live without its proof (db-reviewer 2026-11-23, B1).
--
-- The table holds the entries of every tenant; the ALTERs take an ACCESS EXCLUSIVE lock until the migration commits. The checks
-- are added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_type_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_type_ck CHECK (
  (origin = 'MANUAL' AND type = 'DI') OR origin = 'REVERSAL' OR (origin = 'TREASURY' AND type IN ('IN', 'EG', 'TB'))
  OR (origin = 'PURCHASING' AND type IN ('CO', 'EG'))
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_type_ck;

ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_document_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_document_ck CHECK (
  (document_type IS NULL AND document_id IS NULL AND document_purpose IS NULL AND origin IN ('MANUAL', 'REVERSAL'))
  OR (origin = 'TREASURY' AND document_type = 'BANK_MOVEMENT' AND document_id IS NOT NULL AND document_purpose = 'MAIN')
  OR (origin = 'PURCHASING' AND type = 'CO' AND document_type = 'SUPPLIER_INVOICE' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'PURCHASING' AND type = 'EG' AND document_type = 'SUPPLIER_PAYMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;
