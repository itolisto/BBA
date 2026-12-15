-- PAYROLL goes from one approval step to two (SUBMIT, VALIDATE, APPROVE, shaped like SUPPLIER). Owning module: approval.
-- Implements: BR-APR-001 (rev.: PAYROLL has 2 steps), BR-APR-002 (unchanged: the validator cannot approve; who submitted or
-- edited cannot validate or approve), BR-PRL-030 (rev.: RRHH submits, another holder of payroll.review validates, a third holding
-- payroll.approve approves). UC-PRL-021, 022. ADR-0017 amendment (number at merge): PAYROLL {1} -> {2}.
-- Source: docs/decisions/lists/v270/T-PRL.md, P1, "Design".
--
-- A round keeps the count it opened with (V20261123120000__apr_round_step_count): the rounds already closed on one step keep 1,
-- so approval_round_step_count_ck allows PAYROLL IN (1, 2), and the rounds opened from now on take 2 from
-- approval_subject_steps('PAYROLL') at insert (approval_round_guard). Nothing else about the subjects changes.
--
-- Both objects are restated WHOLE from their live text (V20261214000000__reg_v270_codes, "approval_round_step_count_ck" and
-- "approval_subject_steps", which carry the three V270 subjects); only the PAYROLL branch differs. This is the one restatement of
-- them the registration allows (ADR-0017 amendment 22).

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
  OR (subject_type = 'SAT_PAYMENT' AND step_count = 1)
  OR (subject_type = 'CUSTOMER_NOTE' AND step_count = 1)
  OR (subject_type = 'SALE_NOTE' AND step_count = 1)
  OR (subject_type = 'EXPENSE_REPORT' AND step_count = 1)
  OR (subject_type = 'SUPPLIER_REGULARISATION' AND step_count = 1)
  OR (subject_type = 'THIRD_PARTY' AND step_count = 1)
  OR (subject_type = 'IMPORT_CLOSE' AND step_count = 1)
  OR (subject_type = 'PAYROLL' AND step_count IN (1, 2))
  OR (subject_type = 'YEAR_CLOSE' AND step_count = 1)
  OR (subject_type = 'BUDGET_SEGMENT' AND step_count = 1)
  OR (subject_type = 'PAYROLL_CHANGE' AND step_count = 1)
  OR (subject_type = 'STORE_CREDIT_MATRIX' AND step_count = 1)) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_step_count_ck;

CREATE OR REPLACE FUNCTION approval_subject_steps(subject_type text) RETURNS integer
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE subject_type WHEN 'SUPPLIER' THEN 2 WHEN 'STOCK_TRANSFER' THEN 1 WHEN 'PAYMENT' THEN 1 WHEN 'CUSTOMER' THEN 2
                           WHEN 'SUPPLIER_INVOICE' THEN 1 WHEN 'PERIOD_REOPEN' THEN 1 WHEN 'FIXED_ASSET_MOVEMENT' THEN 1
                           WHEN 'BUDGET' THEN 1 WHEN 'STOCK_ADJUSTMENT' THEN 1 WHEN 'SAT_PAYMENT' THEN 1
                           WHEN 'CUSTOMER_NOTE' THEN 1 WHEN 'SALE_NOTE' THEN 1 WHEN 'EXPENSE_REPORT' THEN 1
                           WHEN 'SUPPLIER_REGULARISATION' THEN 1 WHEN 'THIRD_PARTY' THEN 1 WHEN 'IMPORT_CLOSE' THEN 1
                           WHEN 'PAYROLL' THEN 2 WHEN 'YEAR_CLOSE' THEN 1
                           WHEN 'BUDGET_SEGMENT' THEN 1 WHEN 'PAYROLL_CHANGE' THEN 1 WHEN 'STORE_CREDIT_MATRIX' THEN 1 END
$$;
