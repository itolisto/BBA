-- The approval engine, slice 13a (ADR-0017 as amended by ADR-0023, accepted 2026-12-08). Owning module: approval. Implements: BR-APR-001
-- (revised by the user's Decision 1 on the 13 list, 2026-12-07: a period's reopening in one step), BR-PER-009; UC-PER-004,
-- UC-PER-005.
--
-- The closed list of subject types gains PERIOD_REOPEN with the single count {1}: a holder of period.reopen requests, another holder
-- approves or rejects (BR-APR-002 bars the requester, as for every one-step round). approval_round_subject_type_ck and
-- approval_round_step_count_ck are replaced from their live text (V20261207235000) with PERIOD_REOPEN added, and
-- approval_subject_steps() from its live text (V20261207234300) by CREATE OR REPLACE, which keeps its grant (db/CLAUDE.md,
-- "Migrations"). A PERIOD_REOPEN round is never withdrawn: approval_round_withdrawn_ck is unchanged.
--
-- Merge note (plan §5c, whole-constraint migrations): any branch that adds a subject type in parallel (19b's asset moves and
-- write-offs, 18c's budgets) regenerates these two checks and the function from main's live text at its rebase.
--
-- The checks are added NOT VALID and validated; validation reads the table without RLS, so no FORCE is lifted. No row changes.

ALTER TABLE approval_round DROP CONSTRAINT approval_round_subject_type_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_subject_type_ck
  CHECK (subject_type IN ('SUPPLIER', 'STOCK_TRANSFER', 'PURCHASE_ORDER', 'PAYMENT', 'CUSTOMER', 'SUPPLIER_INVOICE',
                          'PURCHASE_ORDER_REVISION', 'PERIOD_REOPEN')) NOT VALID;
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
  OR (subject_type = 'PERIOD_REOPEN' AND step_count = 1)) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_step_count_ck;

-- The single count a type allows, or NULL when it allows several (its subject module sets the round's count).
CREATE OR REPLACE FUNCTION approval_subject_steps(subject_type text) RETURNS integer
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE subject_type WHEN 'SUPPLIER' THEN 2 WHEN 'STOCK_TRANSFER' THEN 1 WHEN 'PAYMENT' THEN 1 WHEN 'CUSTOMER' THEN 2
                           WHEN 'SUPPLIER_INVOICE' THEN 1 WHEN 'PERIOD_REOPEN' THEN 1 END
$$;
