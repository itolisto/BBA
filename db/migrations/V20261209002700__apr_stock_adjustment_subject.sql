-- The approval engine, slice 17-adj stage 2 (ADR-0017 amendment 8, accepted by the user 2026-12-08). Owning module: approval.
-- Implements: BR-INV-030 (an adjustment approved or rejected by another person), BR-APR-002; UC-INV-032 (the round its request
-- opens), UC-INV-033, UC-INV-034.
--
-- The closed list of subject types gains STOCK_ADJUSTMENT with the single count {1}: a holder of stock_adjustment.create requests,
-- another holder of stock_adjustment.approve approves or rejects (BR-APR-002 bars the requester, as for every one-step round).
-- approval_round_subject_type_ck and approval_round_step_count_ck are replaced from their live text on main
-- (V20261209002400__apr_budget_subject, slice 18c: PERIOD_REOPEN, FIXED_ASSET_MOVEMENT and BUDGET kept) with STOCK_ADJUSTMENT added,
-- and approval_subject_steps() from its live text (the same migration) by CREATE OR REPLACE, which keeps its grant (db/CLAUDE.md,
-- "Migrations"). approval_round_fixed_asset_movement_one_ck (19b) is not touched. A STOCK_ADJUSTMENT round is never withdrawn:
-- approval_round_withdrawn_ck is unchanged (an adjustment has no withdrawal, UC-INV-034 E4).
--
-- Merge note (plan 5c, whole-constraint migrations): regenerated at the merge onto main 737f2da3 from 18c's text and renumbered after
-- main's V20261209002400; a branch that adds a subject type after this one (T-SUP's third parties, ADR-0017 amendment 9) regenerates
-- the two checks and the function from this file.
--
-- The checks are added NOT VALID and validated; validation reads the table without RLS, so no FORCE is lifted. No row changes.

ALTER TABLE approval_round DROP CONSTRAINT approval_round_subject_type_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_subject_type_ck
  CHECK (subject_type IN ('SUPPLIER', 'STOCK_TRANSFER', 'PURCHASE_ORDER', 'PAYMENT', 'CUSTOMER', 'SUPPLIER_INVOICE',
                          'PURCHASE_ORDER_REVISION', 'PERIOD_REOPEN', 'FIXED_ASSET_MOVEMENT', 'BUDGET', 'STOCK_ADJUSTMENT')) NOT VALID;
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
  OR (subject_type = 'STOCK_ADJUSTMENT' AND step_count = 1)) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_step_count_ck;

-- The single count a type allows, or NULL when it allows several (its subject module sets the round's count).
CREATE OR REPLACE FUNCTION approval_subject_steps(subject_type text) RETURNS integer
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE subject_type WHEN 'SUPPLIER' THEN 2 WHEN 'STOCK_TRANSFER' THEN 1 WHEN 'PAYMENT' THEN 1 WHEN 'CUSTOMER' THEN 2
                           WHEN 'SUPPLIER_INVOICE' THEN 1 WHEN 'PERIOD_REOPEN' THEN 1 WHEN 'FIXED_ASSET_MOVEMENT' THEN 1
                           WHEN 'BUDGET' THEN 1 WHEN 'STOCK_ADJUSTMENT' THEN 1 END
$$;
