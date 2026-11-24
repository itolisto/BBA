-- The subject type PAYMENT: a supplier payment is approved or rejected in one step after its preparation (ADR-0017, amendment 3
-- of 2026-11-23). Owning module: approval. Implements: BR-APR-001 (a supplier payment has one approval or rejection, for any
-- amount), BR-PAY-017; UC-PAY-008 (step 9, the round opened at the preparation), UC-PAY-009, UC-PAY-011.
--
-- The closed list of subject types gains PAYMENT with the single count {1}: approval_round_subject_type_ck and
-- approval_round_step_count_ck are replaced (the existing rows of the three other types pass both), and approval_subject_steps()
-- answers 1 for it, so approval_round_guard sets the count at the insert, as for STOCK_TRANSFER; no purchasing trigger on
-- approval_round is needed (unlike PURCHASE_ORDER). The step guard (apr_round_step_count) already reads the round's count, so a
-- VALIDATE on a PAYMENT round is refused there. approval_subject_steps() is replaced with CREATE OR REPLACE, which keeps its
-- grant (db/CLAUDE.md, "Migrations").
--
-- A PAYMENT subject has one round only (approval_round_payment_one_ck): a wrong payment is rejected and prepared again
-- (BR-PAY-017), never resubmitted, so a second round could only supersede the first and strand the payment, which names it
-- (db-reviewer 2026-11-23, W1).
--
-- The checks are added NOT VALID and validated; validation reads the table without RLS, so no FORCE is lifted.

ALTER TABLE approval_round DROP CONSTRAINT approval_round_subject_type_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_subject_type_ck
  CHECK (subject_type IN ('SUPPLIER', 'STOCK_TRANSFER', 'PURCHASE_ORDER', 'PAYMENT')) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_subject_type_ck;

ALTER TABLE approval_round DROP CONSTRAINT approval_round_step_count_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_step_count_ck CHECK (
  (subject_type = 'SUPPLIER' AND step_count = 2)
  OR (subject_type = 'STOCK_TRANSFER' AND step_count = 1)
  OR (subject_type = 'PURCHASE_ORDER' AND step_count IN (1, 2))
  OR (subject_type = 'PAYMENT' AND step_count = 1)) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_step_count_ck;

ALTER TABLE approval_round ADD CONSTRAINT approval_round_payment_one_ck CHECK (subject_type <> 'PAYMENT' OR number = 1) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_payment_one_ck;

-- The single count a type allows, or NULL when it allows several (its subject module sets the round's count).
CREATE OR REPLACE FUNCTION approval_subject_steps(subject_type text) RETURNS integer
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE subject_type WHEN 'SUPPLIER' THEN 2 WHEN 'STOCK_TRANSFER' THEN 1 WHEN 'PAYMENT' THEN 1 END
$$;
