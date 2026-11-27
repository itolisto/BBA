-- A statement line's claim may name a cheque's return (increment 10a-2, stage 2). Owning module: treasury. Implements: BR-TRE-016 as
-- widened (UC-SAL-011 A1, UC-SAL-012), after the sales migration V20261127140100__sal_receipt_return, which owns the claim's check for
-- that type (bank_statement_line_claim_return_tg, WHEN the type is RECEIPT_RETURN only): bank_statement_line_claim_document_type_ck
-- takes only the types whose agreement trigger is installed, so a claim nothing checks can never block a line for good
-- (V20261127120100__tre_statement_line_claim, 1). With it the four claim-side triggers cover every type the check admits, each type
-- once: treasury's bank_statement_line_claim_check_tg (BANK_MOVEMENT, CARD_SETTLEMENT), sales' bank_statement_line_claim_correction_tg
-- (CASH_DEPOSIT_CORRECTION) and bank_statement_line_claim_return_tg (RECEIPT_RETURN).
--
-- bank_statement_line_claim_document_type_ck widened, nothing else (its text of V20261127120400__tre_claim_correction_type):
--   document_type IN ('BANK_MOVEMENT', 'CARD_SETTLEMENT', 'CASH_DEPOSIT_CORRECTION')
--   ->  document_type IN ('BANK_MOVEMENT', 'CARD_SETTLEMENT', 'CASH_DEPOSIT_CORRECTION', 'RECEIPT_RETURN')
-- Added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.

ALTER TABLE bank_statement_line_claim DROP CONSTRAINT bank_statement_line_claim_document_type_ck;
ALTER TABLE bank_statement_line_claim ADD CONSTRAINT bank_statement_line_claim_document_type_ck
  CHECK (document_type IN ('BANK_MOVEMENT', 'CARD_SETTLEMENT', 'CASH_DEPOSIT_CORRECTION', 'RECEIPT_RETURN')) NOT VALID;
ALTER TABLE bank_statement_line_claim VALIDATE CONSTRAINT bank_statement_line_claim_document_type_ck;
