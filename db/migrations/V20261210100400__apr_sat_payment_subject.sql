-- The approval engine, slice 14a stage 3 (ADR-0017 amendment 11, Proposed). Owning module: approval. Implements: BR-PAY-027 (a
-- payment to SAT prepared by one person and approved or rejected by another), BR-APR-002; UC-PAY-020 (the round its preparation
-- opens), UC-PAY-021, UC-PAY-022.
--
-- The closed list of subject types gains SAT_PAYMENT with the single count {1}: a holder of payment.prepare prepares, another holder
-- of payment.approve approves or rejects (BR-APR-002 bars the preparer, as for every one-step round). approval_round_subject_type_ck
-- and approval_round_step_count_ck are replaced from their live text on this branch (V20261209002700__apr_stock_adjustment_subject,
-- slice 17-adj: PERIOD_REOPEN, FIXED_ASSET_MOVEMENT, BUDGET and STOCK_ADJUSTMENT kept) with SAT_PAYMENT added, and
-- approval_subject_steps() from its live text (the same migration) by CREATE OR REPLACE, which keeps its grant (db/CLAUDE.md,
-- "Migrations"). approval_round_fixed_asset_movement_one_ck (19b) and approval_round_withdrawn_ck are not touched: a SAT_PAYMENT
-- round is never withdrawn (a pending payment to SAT is rejected, not withdrawn, UC-PAY-020).
--
-- A branch that adds a subject type after this one (T-SUP's third parties, ADR-0017 amendment 9) regenerates the two checks and the
-- function from this file. The checks are added NOT VALID and validated; validation reads the table without RLS, so no FORCE is
-- lifted. No row changes.

ALTER TABLE approval_round DROP CONSTRAINT approval_round_subject_type_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_subject_type_ck
  CHECK (subject_type IN ('SUPPLIER', 'STOCK_TRANSFER', 'PURCHASE_ORDER', 'PAYMENT', 'CUSTOMER', 'SUPPLIER_INVOICE',
                          'PURCHASE_ORDER_REVISION', 'PERIOD_REOPEN', 'FIXED_ASSET_MOVEMENT', 'BUDGET', 'STOCK_ADJUSTMENT',
                          'SAT_PAYMENT')) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_subject_type_ck;

ALTER TABLE approval_round DROP CONSTRAINT approval_round_step_count_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_step_count_ck CHECK (
  (subject_type = 'SUPPLIER' AND step_count = 2)
  OR (subject_type = 'STOCK_TRANSFER' AND step_count = 1)
  OR (subject_type = 'PURCHASE_ORDER' AND step_count IN (1, 2))
  OR (subject_type = 'PAYMENT' AND step_count = 1)
  OR (subject_type = 'CUSTOMER' AND step_count = 2)
  OR (subject_type = 'SUPPLIER_INVOICE' AND step_count = 1)
  OR (subject_type = 'PURCHASE_ORDER_REVISION' AND step_count IN (1, 2))
  OR (subject_type = 'PERIOD_REOPEN' AND step_count = 1)
  OR (subject_type = 'FIXED_ASSET_MOVEMENT' AND step_count = 1)
  OR (subject_type = 'BUDGET' AND step_count = 1)
  OR (subject_type = 'STOCK_ADJUSTMENT' AND step_count = 1)
  OR (subject_type = 'SAT_PAYMENT' AND step_count = 1)) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_step_count_ck;

-- The single count a type allows, or NULL when it allows several (its subject module sets the round's count).
CREATE OR REPLACE FUNCTION approval_subject_steps(subject_type text) RETURNS integer
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE subject_type WHEN 'SUPPLIER' THEN 2 WHEN 'STOCK_TRANSFER' THEN 1 WHEN 'PAYMENT' THEN 1 WHEN 'CUSTOMER' THEN 2
                           WHEN 'SUPPLIER_INVOICE' THEN 1 WHEN 'PERIOD_REOPEN' THEN 1 WHEN 'FIXED_ASSET_MOVEMENT' THEN 1
                           WHEN 'BUDGET' THEN 1 WHEN 'STOCK_ADJUSTMENT' THEN 1 WHEN 'SAT_PAYMENT' THEN 1 END
$$;
