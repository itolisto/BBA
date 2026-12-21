-- T-ASOC numbering (V338:Q17, user 2026-12-21; BR-NUM-002; BR-ASO-003, BR-ASO-007, BR-ASO-015, BR-ASO-018, BR-ASO-020, BR-ASO-021, BR-ASO-022,
-- BR-ASO-024, BR-ASO-028): every series of the association takes `TIPO-YYYY-NNNNNN` from `number_sequence`, as the rest of the system does.
--
-- Eleven numbers change their format, and each table's CHECK says it:
--   association_member.member_number        ASO-NNNNNN     -> ASO-YYYY-NNNNNN  (the year of the member's creation)
--   association_saving.saving_number         AH-NNNNNN      -> AH-YYYY-NNNNNN   (the year of the record's date)
--   association_loan.folio                   SC-NNNNNN      -> SC-YYYY-NNNNNN   (the quote's year)
--   association_loan.contract_number         CT-NNNNNN      -> CT-YYYY-NNNNNN   (the approval's year)
--   association_loan.promissory_number       PG-NNNNNN      -> PG-YYYY-NNNNNN   (the pagaré's issue year)
--   association_loan.loan_number             PR-NNNNNN      -> PR-YYYY-NNNNNN   (the release's second signature)
--   association_loan.order_number            SD-NNNNNN      -> SD-YYYY-NNNNNN   (the same)
--   association_disbursement.number          DS-NNNNNN      -> DS-YYYY-NNNNNN   (the disbursement's date)
--   association_loan_payment.number          CB-NNNNNN      -> CB-YYYY-NNNNNN   (the payment's date; a lot's rows, the return's date)
--   association_instalment_exception.number  EX-NNNNNN     -> EX-YYYY-NNNNNN   (the request's date)
--   association_lot.number                   RH-YYYYMM-NNN  -> RH-YYYY-NNNNNN   (the lot's month's year)
--
-- The lot's month is its own column (`association_lot.month`, with its check and the open lot's unique index): the number no longer carries it,
-- so `association_lot_number_month_ck`, which read the month back out of the number, is dropped.
--
-- Nothing is renumbered (user, 2026-12-21): a database holding a row in the old format fails the tightened checks and the migration with it;
-- a populated local or AWS database is reset with the user's yes before this migration, and seed 200 loads the new literals with their
-- counter rows. The numbers are issued by `NumberSequences` (the counter row of the company, type and year is the lock), so the advisory
-- locks `association.member:`, `association.saving:` and `association.loan:` and the `max + 1` reads are gone from the code.
-- No table, column, index, guard or grant changes, only these checks.
ALTER TABLE association_member DROP CONSTRAINT association_member_number_ck;
ALTER TABLE association_member
  ADD CONSTRAINT association_member_number_ck CHECK (member_number ~ '^ASO-[0-9]{4}-[0-9]{6,7}$');

ALTER TABLE association_saving DROP CONSTRAINT association_saving_number_ck;
ALTER TABLE association_saving
  ADD CONSTRAINT association_saving_number_ck CHECK (saving_number ~ '^AH-[0-9]{4}-[0-9]{6,7}$');

ALTER TABLE association_loan
  DROP CONSTRAINT association_loan_folio_ck,
  DROP CONSTRAINT association_loan_contract_ck,
  DROP CONSTRAINT association_loan_promissory_ck,
  DROP CONSTRAINT association_loan_loan_number_ck,
  DROP CONSTRAINT association_loan_order_number_ck;
ALTER TABLE association_loan
  ADD CONSTRAINT association_loan_folio_ck CHECK (folio ~ '^SC-[0-9]{4}-[0-9]{6,7}$'),
  ADD CONSTRAINT association_loan_contract_ck CHECK (contract_number ~ '^CT-[0-9]{4}-[0-9]{6,7}$'),
  ADD CONSTRAINT association_loan_promissory_ck CHECK (promissory_number ~ '^PG-[0-9]{4}-[0-9]{6,7}$'),
  ADD CONSTRAINT association_loan_loan_number_ck CHECK (loan_number ~ '^PR-[0-9]{4}-[0-9]{6,7}$'),
  ADD CONSTRAINT association_loan_order_number_ck CHECK (order_number ~ '^SD-[0-9]{4}-[0-9]{6,7}$');

ALTER TABLE association_disbursement DROP CONSTRAINT association_disbursement_number_ck;
ALTER TABLE association_disbursement
  ADD CONSTRAINT association_disbursement_number_ck CHECK (number ~ '^DS-[0-9]{4}-[0-9]{6,7}$');

ALTER TABLE association_loan_payment DROP CONSTRAINT association_payment_number_ck;
ALTER TABLE association_loan_payment
  ADD CONSTRAINT association_payment_number_ck CHECK (number ~ '^CB-[0-9]{4}-[0-9]{6,7}$');

ALTER TABLE association_instalment_exception DROP CONSTRAINT association_exception_number_ck;
ALTER TABLE association_instalment_exception
  ADD CONSTRAINT association_exception_number_ck CHECK (number ~ '^EX-[0-9]{4}-[0-9]{6,7}$');

ALTER TABLE association_lot
  DROP CONSTRAINT association_lot_number_ck,
  DROP CONSTRAINT association_lot_number_month_ck;
ALTER TABLE association_lot
  ADD CONSTRAINT association_lot_number_ck CHECK (number ~ '^RH-[0-9]{4}-[0-9]{6,7}$');
