-- A statement line's claim may name a cash deposit's confirmation (slice 14e, 2026-12-11; gap G-06). Owning module: treasury.
-- Implements: BR-TRE-016 as widened (its sixth kind: UC-POS-021, a deposit in transit confirmed from a credit line and matched with it
-- in the same act; UC-POS-022, its void releases the claim), after sales' V20261211230100__pos_cash_deposit_confirmation, which owns
-- the claim's check for that type (bank_statement_line_claim_confirmation_tg, WHEN the type is CASH_DEPOSIT_CONFIRMATION only):
-- bank_statement_line_claim_document_type_ck takes only the types whose agreement trigger is installed, so a claim nothing checks can
-- never block a line for good (V20261127120100__tre_statement_line_claim, 1). With it the six claim-side triggers cover every type the
-- check admits, each type once: treasury's bank_statement_line_claim_check_tg (BANK_MOVEMENT, CARD_SETTLEMENT), sales'
-- bank_statement_line_claim_correction_tg (CASH_DEPOSIT_CORRECTION), bank_statement_line_claim_return_tg (RECEIPT_RETURN) and
-- bank_statement_line_claim_confirmation_tg (CASH_DEPOSIT_CONFIRMATION), and purchasing's bank_statement_line_claim_advance_refund_tg
-- (ADVANCE_REFUND).
--
-- One check widened, nothing else, restated whole from its live text on main at 0.200.19 (433d9ad3), found with
-- grep -lE "CONSTRAINT bank_statement_line_claim_document_type_ck" db/migrations/*.sql | sort | tail -1:
-- bank_statement_line_claim_document_type_ck from V20261211200100__tre_advance_refund_types (slice 14c-1 stage c, ADVANCE_REFUND kept):
-- + 'CASH_DEPOSIT_CONFIRMATION'. The bank reference registry is untouched: a confirmation claims no reference of its own; the deposit's
-- slip stays the deposit's claim (CASH_DEPOSIT, DEPOSITO) on the bank account it named (BR-TRE-018; decided with the slice).
-- Added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.

ALTER TABLE bank_statement_line_claim DROP CONSTRAINT bank_statement_line_claim_document_type_ck;
ALTER TABLE bank_statement_line_claim ADD CONSTRAINT bank_statement_line_claim_document_type_ck
  CHECK (document_type IN ('BANK_MOVEMENT', 'CARD_SETTLEMENT', 'CASH_DEPOSIT_CORRECTION', 'RECEIPT_RETURN', 'ADVANCE_REFUND',
                           'CASH_DEPOSIT_CONFIRMATION')) NOT VALID;
ALTER TABLE bank_statement_line_claim VALIDATE CONSTRAINT bank_statement_line_claim_document_type_ck;
