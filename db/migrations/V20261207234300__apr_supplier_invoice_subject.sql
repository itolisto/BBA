-- The subject type SUPPLIER_INVOICE: a supplier invoice that differs from its purchase order waits for another person's
-- authorisation, approved or rejected in one step after its submission (ADR-0017, amendment 5 of 2026-12-07; slice 12c stage 3).
-- Owning module: approval. Implements: BR-APR-001 (SUPPLIER_INVOICE, one step), BR-PAY-021, BR-PAY-022; UC-PAY-003 (the round opened
-- at the recording of an invoice with a difference), UC-PAY-012, UC-PAY-013.
--
-- The closed list of subject types gains SUPPLIER_INVOICE with the single count {1}: approval_round_subject_type_ck and
-- approval_round_step_count_ck are replaced (the existing rows of the five other types pass both), and approval_subject_steps()
-- answers 1 for it, so approval_round_guard sets the count at the insert, as for PAYMENT; no purchasing trigger on approval_round is
-- needed. An invoice may have several rounds (a new one after its order's revision, c-62 b), so no one-round check like PAYMENT's.
-- approval_subject_steps() is replaced with CREATE OR REPLACE, which keeps its grant (db/CLAUDE.md, "Migrations").
--
-- Merge note: slice 13 adds PERIOD_REOPEN to the same two checks and the same function in parallel. Whichever merges second
-- regenerates this migration's three statements from the live text (ADR-0017, amendment 5, "Where it is kept").
--
-- The checks are added NOT VALID and validated; validation reads the table without RLS, so no FORCE is lifted.

ALTER TABLE approval_round DROP CONSTRAINT approval_round_subject_type_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_subject_type_ck
  CHECK (subject_type IN ('SUPPLIER', 'STOCK_TRANSFER', 'PURCHASE_ORDER', 'PAYMENT', 'CUSTOMER', 'SUPPLIER_INVOICE')) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_subject_type_ck;

ALTER TABLE approval_round DROP CONSTRAINT approval_round_step_count_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_step_count_ck CHECK (
  (subject_type = 'SUPPLIER' AND step_count = 2)
  OR (subject_type = 'STOCK_TRANSFER' AND step_count = 1)
  OR (subject_type = 'PURCHASE_ORDER' AND step_count IN (1, 2))
  OR (subject_type = 'PAYMENT' AND step_count = 1)
  OR (subject_type = 'CUSTOMER' AND step_count = 2)
  OR (subject_type = 'SUPPLIER_INVOICE' AND step_count = 1)) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_step_count_ck;

-- The single count a type allows, or NULL when it allows several (its subject module sets the round's count).
CREATE OR REPLACE FUNCTION approval_subject_steps(subject_type text) RETURNS integer
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE subject_type WHEN 'SUPPLIER' THEN 2 WHEN 'STOCK_TRANSFER' THEN 1 WHEN 'PAYMENT' THEN 1 WHEN 'CUSTOMER' THEN 2
                           WHEN 'SUPPLIER_INVOICE' THEN 1 END
$$;
