-- The journal takes the entries of a cash deposit's corrections (ADR-0016, increment 10a-2). Owning module: ledger. Implements:
-- UC-POS-010 (a correction's entry: origin SALES, document CASH_DEPOSIT_CORRECTION, purpose MAIN; type TB for OTRA_CUENTA, EG for
-- FALTANTE, IN for SOBRANTE), UC-POS-011 (its void through Postings.voidFor); BR-NUM-001 (TB, EG and IN, existing types and series:
-- TB treasury's, now shared with the corrections), BR-POS-009, BR-JRN-014.
--
-- Two checks widened, nothing else:
-- - journal_entry_origin_type_ck (its text of V20261126100100__jrn_cash_types, live until now: V20261126140100 did not touch it):
--   the origin SALES posts VE, IN, EG or TB (was VE, IN or EG).
-- - journal_entry_document_ck (its text of V20261126140100__jrn_card_settlement_type, live until now): one branch added, an entry
--   of origin SALES of type TB, EG or IN may name a CASH_DEPOSIT_CORRECTION with the purpose MAIN; every other branch is copied
--   unchanged, so TB with origin SALES names nothing else.
-- One live entry per document and purpose stays journal_entry_document_uq's. The agreement of a correction with its entry is the
-- sales migration's (V20261127120300__pos_deposit_correction). No line of the entry copies another entry's, so the exemptions of
-- BR-JRN-015 and BR-JRN-016 (the ledger's line guard) do not reach it.
--
-- The table holds the entries of every tenant; the ALTERs take an ACCESS EXCLUSIVE lock until the migration commits. The checks are
-- added NOT VALID and validated (every existing row passes the wider checks); validation reads the table without RLS, so no FORCE is
-- lifted.

ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_type_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_type_ck CHECK (
  (origin = 'MANUAL' AND type = 'DI') OR origin = 'REVERSAL' OR (origin = 'TREASURY' AND type IN ('IN', 'EG', 'TB'))
  OR (origin = 'PURCHASING' AND type IN ('CO', 'EG')) OR (origin = 'SALES' AND type IN ('VE', 'IN', 'EG', 'TB'))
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
  OR (origin = 'SALES' AND type = 'VE' AND document_type = 'SALE' AND document_id IS NOT NULL
      AND document_purpose IN ('MAIN', 'COST'))
  OR (origin = 'SALES' AND type = 'IN' AND document_type IN ('RECEIPT', 'CASH_DEPOSIT', 'CASH_SESSION') AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'SALES' AND type = 'EG' AND document_type = 'CASH_SESSION' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'SALES' AND type IN ('TB', 'EG', 'IN') AND document_type = 'CASH_DEPOSIT_CORRECTION' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;
