-- A statement line's claim may name a cash deposit's correction (increment 10a-2, stage 1). Owning module: treasury. Implements:
-- BR-TRE-016 as widened (UC-POS-010 A1, UC-POS-011), after the sales migration V20261127120300__pos_deposit_correction, which owns
-- the claim's check for that type (bank_statement_line_claim_correction_tg): bank_statement_line_claim_document_type_ck takes only
-- the types whose agreement trigger is installed, so a claim nothing checks can never block a line for good
-- (V20261127120100__tre_statement_line_claim, 1).
--
-- bank_statement_line_claim_document_type_ck widened, nothing else:
--   document_type IN ('BANK_MOVEMENT', 'CARD_SETTLEMENT')  ->  document_type IN ('BANK_MOVEMENT', 'CARD_SETTLEMENT', 'CASH_DEPOSIT_CORRECTION')
-- RECEIPT_RETURN (UC-SAL-011) is added with stage 2, after its own check. Added NOT VALID and validated (every existing row passes);
-- validation reads the table without RLS, so no FORCE is lifted.

ALTER TABLE bank_statement_line_claim DROP CONSTRAINT bank_statement_line_claim_document_type_ck;
ALTER TABLE bank_statement_line_claim ADD CONSTRAINT bank_statement_line_claim_document_type_ck
  CHECK (document_type IN ('BANK_MOVEMENT', 'CARD_SETTLEMENT', 'CASH_DEPOSIT_CORRECTION')) NOT VALID;
ALTER TABLE bank_statement_line_claim VALIDATE CONSTRAINT bank_statement_line_claim_document_type_ck;
