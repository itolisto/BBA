-- The approval engine, slice 18c (ADR-0017, amendment 7 of 2026-12-08). Owning module: approval.
-- Implements: BR-APR-001 (BUDGET, one step; user decision 2026-12-07, c-111 b), BR-REP-016; UC-REP-014, UC-REP-015, UC-REP-024.
--
-- The closed list of subject types gains BUDGET with the single count {1}: a budget version is submitted by its creator (the SUBMIT
-- step, budget.prepare), then approved or rejected by another holder of budget.approve (BR-APR-002 bars the submitter, as for every
-- one-step round). approval_round_subject_type_ck and approval_round_step_count_ck are replaced from their live text on main
-- (V20261209001900__apr_fixed_asset_movement_subject, slice 19b, PERIOD_REOPEN and FIXED_ASSET_MOVEMENT included) with BUDGET added,
-- and approval_subject_steps() from its live text (the same migration) by CREATE OR REPLACE, which keeps its grant (db/CLAUDE.md,
-- "Migrations"), so approval_round_guard sets the count at the insert; no reporting trigger on approval_round is needed (the count is fixed, as PAYMENT's). A version may have several rounds (a
-- rejected version returns to draft and is submitted again in a new round). reporting's budget_version_guard
-- (V20261209002300__rep_budget_version) ties the version's status to its round.
-- A BUDGET round is never withdrawn: approval_round_withdrawn_ck is unchanged (a draft is discarded only while no round is open).
--
-- Merge note (plan §5c, whole-constraint migrations): regenerated at the merge onto main dba1efa6 from 19b's text and renumbered
-- after main's V20261209002200; approval_round_fixed_asset_movement_one_ck (19b) is not touched. A branch that adds a subject type
-- after this one (T-INV's STOCK_ADJUSTMENT, ADR-0017 amendment 8) regenerates the two checks and the function from this file.
--
-- The checks are added NOT VALID and validated; validation reads the table without RLS, so no FORCE is lifted. No row changes.

ALTER TABLE approval_round DROP CONSTRAINT approval_round_subject_type_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_subject_type_ck
  CHECK (subject_type IN ('SUPPLIER', 'STOCK_TRANSFER', 'PURCHASE_ORDER', 'PAYMENT', 'CUSTOMER', 'SUPPLIER_INVOICE',
                          'PURCHASE_ORDER_REVISION', 'PERIOD_REOPEN', 'FIXED_ASSET_MOVEMENT', 'BUDGET')) NOT VALID;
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
  OR (subject_type = 'BUDGET' AND step_count = 1)) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_step_count_ck;

-- The single count a type allows, or NULL when it allows several (its subject module sets the round's count).
CREATE OR REPLACE FUNCTION approval_subject_steps(subject_type text) RETURNS integer
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE subject_type WHEN 'SUPPLIER' THEN 2 WHEN 'STOCK_TRANSFER' THEN 1 WHEN 'PAYMENT' THEN 1 WHEN 'CUSTOMER' THEN 2
                           WHEN 'SUPPLIER_INVOICE' THEN 1 WHEN 'PERIOD_REOPEN' THEN 1 WHEN 'FIXED_ASSET_MOVEMENT' THEN 1
                           WHEN 'BUDGET' THEN 1 END
$$;
