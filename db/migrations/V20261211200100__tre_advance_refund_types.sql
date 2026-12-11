-- A statement line's claim and a bank reference may name an advance's refund (slice 14c-1 part c, 2026-12-11). Owning module: treasury.
-- Implements: BR-TRE-016 and BR-TRE-018 as widened (UC-PAY-033 A1, UC-PAY-034), after purchasing's V20261211200000__pay_advance_refund,
-- which owns the claim's check for that type (bank_statement_line_claim_advance_refund_tg, WHEN the type is ADVANCE_REFUND only):
-- bank_statement_line_claim_document_type_ck takes only the types whose agreement trigger is installed, so a claim nothing checks can
-- never block a line for good (V20261127120100__tre_statement_line_claim, 1). With it the five claim-side triggers cover every type the
-- check admits, each type once: treasury's bank_statement_line_claim_check_tg (BANK_MOVEMENT, CARD_SETTLEMENT), sales'
-- bank_statement_line_claim_correction_tg (CASH_DEPOSIT_CORRECTION) and bank_statement_line_claim_return_tg (RECEIPT_RETURN), and
-- purchasing's bank_statement_line_claim_advance_refund_tg (ADVANCE_REFUND).
--
-- Two checks widened, nothing else, each restated whole from its live text on main at 0.200.17 (808d12b0):
-- 1. bank_statement_line_claim_document_type_ck from V20261127140300__tre_claim_return_type: + 'ADVANCE_REFUND'.
-- 2. bank_reference_document_kind_ck from V20261211130000__tre_bank_reference (the kinds each document type claims): + a refund's
--    deposit slip, (document_type = 'ADVANCE_REFUND' AND voucher_kind = 'DEPOSITO') (BR-PAY-031, BR-TRE-018). The registry keeps no
--    agreement trigger: the refund claims and releases its reference in the application, as every caller.
-- Each added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.

ALTER TABLE bank_statement_line_claim DROP CONSTRAINT bank_statement_line_claim_document_type_ck;
ALTER TABLE bank_statement_line_claim ADD CONSTRAINT bank_statement_line_claim_document_type_ck
  CHECK (document_type IN ('BANK_MOVEMENT', 'CARD_SETTLEMENT', 'CASH_DEPOSIT_CORRECTION', 'RECEIPT_RETURN', 'ADVANCE_REFUND')) NOT VALID;
ALTER TABLE bank_statement_line_claim VALIDATE CONSTRAINT bank_statement_line_claim_document_type_ck;

ALTER TABLE bank_reference DROP CONSTRAINT bank_reference_document_kind_ck;
ALTER TABLE bank_reference ADD CONSTRAINT bank_reference_document_kind_ck CHECK (
  (document_type = 'SUPPLIER_PAYMENT' AND voucher_kind IN ('CHEQUE', 'ACH', 'ELECTRONICO'))
  OR (document_type = 'SAT_PAYMENT' AND voucher_kind = 'BANCASAT')
  OR (document_type = 'BANK_MOVEMENT' AND voucher_kind IN ('DEPOSITO', 'NOTA_CREDITO', 'NOTA_DEBITO', 'TRANSFERENCIA'))
  OR (document_type = 'RECEIPT' AND voucher_kind IN ('DEPOSITO', 'TRANSFERENCIA'))
  OR (document_type = 'CASH_DEPOSIT' AND voucher_kind = 'DEPOSITO')
  OR (document_type = 'ADVANCE_REFUND' AND voucher_kind = 'DEPOSITO')) NOT VALID;
ALTER TABLE bank_reference VALIDATE CONSTRAINT bank_reference_document_kind_ck;
