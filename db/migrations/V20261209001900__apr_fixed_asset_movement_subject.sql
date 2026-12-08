-- The approval engine, slice 19b stage 1 (ADR-0017, amendment 10, numbered by the coordinator). Owning module: approval. Implements: BR-APR-001
-- (revised by the user's answer on the 19b list, plan §5f: an asset's movement in one step by another holder of fixed_asset.move),
-- BR-AST-016; UC-AST-011, UC-AST-013, UC-AST-014.
--
-- The closed list of subject types gains FIXED_ASSET_MOVEMENT with the single count {1}: a holder of fixed_asset.move requests an
-- asset's transfer (TRASLADO; slice 19b stage 1), its write-off (BAJA; stage 2) or the authorisation of its sale (VENTA; slice 19c,
-- the user's answer 1 (b) on the 19c list), another holder approves or rejects it (BR-APR-002 bars the requester, as for every
-- one-step round). approval_round_subject_type_ck and approval_round_step_count_ck are replaced from their live text
-- (V20261209000000__apr_period_reopen_subject), and approval_subject_steps() from its live text (the same migration) by CREATE OR
-- REPLACE, which keeps its grant (db/CLAUDE.md, "Migrations"). Every existing subject, PERIOD_REOPEN included, keeps its branch.
-- Renumbered at the merge after main's V20261209001800; no migration since V20261209000000 rewrote these three.
--
-- A FIXED_ASSET_MOVEMENT subject has one round only (approval_round_fixed_asset_movement_one_ck), as a PAYMENT (V20261123160100): a
-- wrong request is rejected and requested again (BR-AST-016), never resubmitted, so a second round could only supersede the first and
-- strand the movement, which names it. Its round is never withdrawn: approval_round_withdrawn_ck is unchanged.
--
-- Merge note (plan §5c, whole-constraint migrations): any branch that adds a subject type in parallel (18c's budgets) regenerates these
-- two checks and the function from main's live text at its rebase.
--
-- The checks are added NOT VALID and validated; validation reads the table without RLS, so no FORCE is lifted. No row changes.

ALTER TABLE approval_round DROP CONSTRAINT approval_round_subject_type_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_subject_type_ck
  CHECK (subject_type IN ('SUPPLIER', 'STOCK_TRANSFER', 'PURCHASE_ORDER', 'PAYMENT', 'CUSTOMER', 'SUPPLIER_INVOICE',
                          'PURCHASE_ORDER_REVISION', 'PERIOD_REOPEN', 'FIXED_ASSET_MOVEMENT')) NOT VALID;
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
  OR (subject_type = 'FIXED_ASSET_MOVEMENT' AND step_count = 1)) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_step_count_ck;

ALTER TABLE approval_round ADD CONSTRAINT approval_round_fixed_asset_movement_one_ck
  CHECK (subject_type <> 'FIXED_ASSET_MOVEMENT' OR number = 1) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_fixed_asset_movement_one_ck;

-- The single count a type allows, or NULL when it allows several (its subject module sets the round's count).
CREATE OR REPLACE FUNCTION approval_subject_steps(subject_type text) RETURNS integer
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE subject_type WHEN 'SUPPLIER' THEN 2 WHEN 'STOCK_TRANSFER' THEN 1 WHEN 'PAYMENT' THEN 1 WHEN 'CUSTOMER' THEN 2
                           WHEN 'SUPPLIER_INVOICE' THEN 1 WHEN 'PERIOD_REOPEN' THEN 1 WHEN 'FIXED_ASSET_MOVEMENT' THEN 1 END
$$;
