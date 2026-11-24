-- The subject type CUSTOMER: a customer is requested, validated by a second person and approved by a third, as a supplier
-- (ADR-0017, amendment 4 of 2026-11-24). Owning module: approval. Implements: BR-APR-001 (CUSTOMER, two steps), BR-CLI-001;
-- UC-CLI-003 (the first round, opened at the request), UC-CLI-004 (a new round for a sensitive change or a resubmission),
-- UC-CLI-005..007, UC-CLI-009 (a new round when a blocked customer is reactivated).
--
-- The closed list of subject types gains CUSTOMER with the single count {2}: approval_round_subject_type_ck and
-- approval_round_step_count_ck are replaced (the existing rows of the four other types pass both), and approval_subject_steps()
-- answers 2 for it, so approval_round_guard sets the count at the insert, as for SUPPLIER; no partners trigger on approval_round
-- is needed. A customer may have many rounds, as a supplier (no one-round check like PAYMENT's). approval_subject_steps() is
-- replaced with CREATE OR REPLACE, which keeps its grant (db/CLAUDE.md, "Migrations").
--
-- The checks are added NOT VALID and validated; validation reads the table without RLS, so no FORCE is lifted.

ALTER TABLE approval_round DROP CONSTRAINT approval_round_subject_type_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_subject_type_ck
  CHECK (subject_type IN ('SUPPLIER', 'STOCK_TRANSFER', 'PURCHASE_ORDER', 'PAYMENT', 'CUSTOMER')) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_subject_type_ck;

ALTER TABLE approval_round DROP CONSTRAINT approval_round_step_count_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_step_count_ck CHECK (
  (subject_type = 'SUPPLIER' AND step_count = 2)
  OR (subject_type = 'STOCK_TRANSFER' AND step_count = 1)
  OR (subject_type = 'PURCHASE_ORDER' AND step_count IN (1, 2))
  OR (subject_type = 'PAYMENT' AND step_count = 1)
  OR (subject_type = 'CUSTOMER' AND step_count = 2)) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_step_count_ck;

-- The single count a type allows, or NULL when it allows several (its subject module sets the round's count).
CREATE OR REPLACE FUNCTION approval_subject_steps(subject_type text) RETURNS integer
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE subject_type WHEN 'SUPPLIER' THEN 2 WHEN 'STOCK_TRANSFER' THEN 1 WHEN 'PAYMENT' THEN 1 WHEN 'CUSTOMER' THEN 2 END
$$;
