-- V270 registration of the shared closed-list codes (written 2026-12-14). Owning module: ledger (the roles and the journal's document
-- check), with the approval engine's subject checks and treasury's bank-reference check restated beside them: one migration, so that
-- no V270 track restates these whole constraints. Implements: nothing by itself (no table, no row, no behaviour); it only widens closed
-- lists, for BR-COA-007 (the role list), BR-JRN-014 (documents), BR-APR-001 (subjects) and BR-TRE-018 (bank-reference kinds); UC-COA-006,
-- UC-COA-007, UC-JRN-001 and UC-APR-001 are the use cases whose lists widen; the slices that use the bank-reference kinds are T-PRL P1 and
-- P4 and T-AR A2 (their use cases are written with their slices).
-- It adds no Kotlin enum value: a code
-- is usable once its track's own migration, enum and guards exist (ApprovalSubjectTypesTest checks the enum against the database, not
-- the database against the enum). The precedent is V20261212000000__reg_v231_codes, which this file follows in form.
--
-- RULE: the V270 tracks (T-PRL, T-BUD, T-AR) NEVER restate the objects below. A track that needs a code missing here stops and reports
-- it. A later migration of a track adds its guards, tables and agreements, not these constraints. A migration that restates one of
-- them after this file copies this file's text (found with grep -lE "CONSTRAINT <name>" db/migrations/*.sql | sort | tail -1).
-- ONE EXCEPTION, by design: T-PRL's P1 (slice prl_run_flow_v270) restates approval_round_step_count_ck and approval_subject_steps()
-- from THIS file's text to change PAYROLL's count from 1 to 2 (ADR-0017 amendment 22; the check then allows PAYROLL IN (1, 2), the closed rounds keeping 1); it does so with its own guard and code, and this
-- file leaves PAYROLL at 1, as V20261212000000 has it. T-PRL.md says "the registration migration" does it; it does not (user's brief).
--
-- Every object is restated whole from its newest definition on main at f268d828, each value kept and the new ones added:
--   system_account_role_ck              V20261212035000__coa_customer_side_roles (50 roles, VAT_WITHHELD_RECEIVED among them)
--   journal_entry_document_ck           V20261212000000__reg_v231_codes
--   approval_round_subject_type_ck      V20261212000000__reg_v231_codes
--   approval_round_step_count_ck        V20261212000000__reg_v231_codes
--   approval_subject_steps()            V20261212000000__reg_v231_codes (CREATE OR REPLACE: its grant is kept)
--   bank_reference_document_kind_ck     V20261211200100__tre_advance_refund_types
-- NOT restated, because no list of the three tracks adds a code to them (their newest text stands):
--   journal_entry_type_check, journal_entry_origin_check, journal_entry_origin_type_ck (V20261212000000): every payroll entry the
--     lists post is origin PAYROLL with type PL or EG, which the check already admits (P1 and P2: "journal_entry_document_ck
--     untouched"; P4's benefit payment is an EG); T-BUD posts nothing; T-AR's receipts are SALES / IN / RECEIPT entries.
--   approval_round_withdrawn_ck (V20261213100000): the three new subjects are not withdrawable (each list says so), PAYROLL stays out.
--   bank_statement_line_claim_document_type_ck (V20261211230200): no list names a statement-line claim for a payroll payment, a
--     benefit payment or a store-credit batch, and the check admits only the types whose claim-side agreement trigger is installed
--     (V20261211200100's header), so a claim nothing checks can never block a line for good. The track that adds such a claim
--     restates it with its trigger and reports the exception to this file's rule.
-- Each constraint keeps its source's form (NOT VALID, then VALIDATE). Every existing row passes the wider check; validation reads
-- the tables without RLS, so no FORCE is lifted. journal_entry holds every tenant's rows: its ALTER takes an ACCESS EXCLUSIVE lock
-- until the migration commits.
--
-- Codes added, with their track and slice (the list that names them):
--
-- system_account_role_ck (4 roles added, 54 in all; each role's account is provisional and a comment only: no system_account row is
-- written, and a role no company has named has no row):
--   T-PRL P2 (R-46, a-71; the user's decision "T-PRL D-1", 2026-12-14, option b):
--     PAYROLL_ADVANCES            new provisional 112040113 "Anticipos de nomina (provisional)" under 1120401 (V41's 112040105
--                                 already holds ADVANCES, and a role has one account)
--     PAYROLL_COMMISSIONS         612010102 (the commission line of P3's pay changes, debited by the PL)
--     EMPLOYEE_LOANS              112040101 (P3's loan instalment, credited by the PL)
--     ASSOCIATION_FEES_PAYABLE    211020301 (P3's association fee, credited by the PL)
--   Their first use: P2 (PAYROLL_ADVANCES) and P3 (the other three, "From P3 it also debits PAYROLL_COMMISSIONS and credits
--   EMPLOYEE_LOANS and ASSOCIATION_FEES_PAYABLE").
--
-- journal_entry_document_ck (origin / type / document type / purposes):
--   PAYROLL / EG / PAYROLL_BENEFIT_PAYMENT / MAIN    T-PRL P4 (a cash application of aguinaldo, Bono 14 or severance)
--   (P1's and P2's payment EG keep PAYROLL / EG / PAYROLL_PAYMENT, already admitted.)
--
-- approval_round_subject_type_ck, approval_round_step_count_ck, approval_subject_steps() (3 subjects, each one step; approval_subject_steps
-- answers 1 for each; ADR-0017 amendments 19, 20 and 21, accepted by the user 2026-12-14 with the three lists):
--   BUDGET_SEGMENT        T-BUD B2     (amendment 19)
--   PAYROLL_CHANGE        T-PRL P3     (amendment 20)
--   STORE_CREDIT_MATRIX   T-AR A1      (amendment 21)
--   PAYROLL is left at 1 here (amendment 22: P1 changes it, see the exception in the RULE above).
--
-- bank_reference_document_kind_ck (3 document types added; every voucher kind named is already in bank_reference_voucher_kind_ck):
--   PAYROLL_PAYMENT / CHEQUE, TRANSFERENCIA            T-PRL P1 (the payment's one transfer reference and one reference per cheque)
--   PAYROLL_BENEFIT_PAYMENT / CHEQUE, TRANSFERENCIA    T-PRL P4 (a benefit application's payment)
--   STORE_CREDIT_BATCH / TRANSFERENCIA                 T-AR A2 (the batch claims RR.HH.'s one reference once; its receipts claim
--                                                      nothing; the user's decision "T-AR batch reference", 2026-12-14)
--
-- TRADE-OFF: a code is admitted before its guards exist. The roles and subjects above have no table, guard or Kotlin enum value
-- until their track lands, so until then only direct SQL by the owner or a track's own code could write them; the application cannot
-- name a code it has no enum value for. A bank reference of a new document type is claimed by its track's own code in the same
-- transaction as the document, and the registry holds no foreign key to the document.

-- system_account_role_ck --------------------------------------------------------------------------------------------------------
ALTER TABLE system_account DROP CONSTRAINT system_account_role_ck;
ALTER TABLE system_account ADD CONSTRAINT system_account_role_ck CHECK (role IN (
  'CASH', 'BANK', 'RECEIVABLES', 'VAT_CREDIT', 'INVENTORY', 'SUPPLIERS', 'SUPPLIERS_FOREIGN', 'VAT_DEBIT', 'SALES', 'SALES_RETURNS',
  'COST_OF_SALES', 'CASH_DIFFERENCE', 'CARD_RECEIVABLES', 'CARD_FEES', 'ISR_WITHHELD', 'ASSET_WRITE_OFF',
  'INVENTORY_ADJUSTMENT', 'ASSET_SALE_REVENUE', 'ASSET_SALE_COST', 'FUEL_IDP', 'CASH_SHORTAGE_RECEIVABLE', 'CASH_OVERAGE',
  'ISR_PAYABLE', 'ISR_ANNUAL_PAYABLE', 'ISR_PREPAYMENT', 'ISO_PAYABLE', 'VAT_SPECIAL_WITHHELD', 'ADVANCES', 'CASH_IN_TRANSIT',
  -- Registered by V20261212000000:
  'SUPPLIER_DEBIT_BALANCES', 'DUCA_PAYABLE', 'YEAR_RESULT', 'CUSTOMER_ADVANCES',
  'PAYROLL_SALARIES', 'PAYROLL_SEVERANCE', 'PAYROLL_VACATION', 'PAYROLL_AGUINALDO', 'PAYROLL_BONO14', 'PAYROLL_INCENTIVE_BONUS',
  'PAYROLL_EMPLOYER_CONTRIBUTIONS', 'SALARIES_PAYABLE', 'IGSS_EMPLOYEE_PAYABLE', 'IGSS_EMPLOYER_PAYABLE', 'IRTRA_PAYABLE',
  'ISR_SALARIES_WITHHELD', 'PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE', 'PROVISION_VACATION',
  -- Slice 14f (V20261212035000):
  'VAT_WITHHELD_RECEIVED',
  -- Registered here, T-PRL P2 and P3 (see the header for each role's provisional account):
  'PAYROLL_ADVANCES', 'PAYROLL_COMMISSIONS', 'EMPLOYEE_LOANS', 'ASSOCIATION_FEES_PAYABLE'))
  NOT VALID;
ALTER TABLE system_account VALIDATE CONSTRAINT system_account_role_ck;

-- journal_entry_document_ck -----------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_document_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_document_ck CHECK (
  (document_type IS NULL AND document_id IS NULL AND document_purpose IS NULL AND origin IN ('MANUAL', 'REVERSAL'))
  OR (origin = 'TREASURY' AND document_type = 'BANK_MOVEMENT' AND document_id IS NOT NULL AND document_purpose = 'MAIN')
  OR (origin = 'TREASURY' AND type = 'IN' AND document_type = 'CARD_SETTLEMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'PURCHASING' AND type = 'CO' AND document_type = 'SUPPLIER_INVOICE' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'PURCHASING' AND type = 'EG' AND document_type = 'SUPPLIER_PAYMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'PURCHASING' AND type = 'EG' AND document_type = 'SAT_PAYMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'PURCHASING' AND type = 'IN' AND document_type = 'ADVANCE_REFUND' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'SALES' AND type = 'VE' AND document_type = 'SALE' AND document_id IS NOT NULL
      AND document_purpose IN ('MAIN', 'COST'))
  OR (origin = 'SALES' AND type = 'IN' AND document_type IN ('RECEIPT', 'CASH_DEPOSIT', 'CASH_SESSION') AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'SALES' AND type = 'EG' AND document_type = 'CASH_SESSION' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'SALES' AND type IN ('TB', 'EG', 'IN') AND document_type = 'CASH_DEPOSIT_CORRECTION' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'SALES' AND type = 'EG' AND document_type = 'RECEIPT_RETURN' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'SALES' AND type = 'IN' AND document_type = 'CASH_SHORTAGE_REPAYMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'SALES' AND type IN ('TB', 'EG') AND document_type = 'CASH_DEPOSIT_CONFIRMATION' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'ASSETS' AND type = 'DEP' AND document_type = 'DEPRECIATION_RUN' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'INVENTORY' AND type = 'AP' AND document_type = 'STOCK_OPENING' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'ASSETS' AND type = 'BAJ' AND document_type = 'FIXED_ASSET_MOVEMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'INVENTORY' AND type = 'AJ' AND document_type = 'STOCK_ADJUSTMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  -- Registered by V20261212000000, from the lists of the parity sprint:
  OR (origin = 'SALES' AND type = 'AJ' AND document_type = 'CUSTOMER_NOTE' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'SALES' AND type = 'VE' AND document_type = 'SALE_NOTE' AND document_id IS NOT NULL
      AND document_purpose IN ('MAIN', 'COST'))
  OR (origin = 'PURCHASING' AND type = 'CO' AND document_type IN ('EXPENSE_REPORT', 'SUPPLIER_CREDIT_NOTE', 'IMPORT_DUCA', 'IMPORT_FILE')
      AND document_id IS NOT NULL AND document_purpose = 'MAIN')
  OR (origin = 'PURCHASING' AND type = 'AJ' AND document_type = 'SUPPLIER_REGULARISATION' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'PAYROLL' AND type = 'PL' AND document_type = 'PAYROLL_RUN' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  -- Registered here, T-PRL P4: PAYROLL_BENEFIT_PAYMENT joins the payroll payments.
  OR (origin = 'PAYROLL' AND type = 'EG' AND document_type IN ('PAYROLL_PAYMENT', 'PAYROLL_CONTRIBUTION_PAYMENT',
                                                                'PAYROLL_BENEFIT_PAYMENT')
      AND document_id IS NOT NULL AND document_purpose = 'MAIN')
  OR (origin = 'LEDGER' AND type = 'CI' AND document_type = 'YEAR_CLOSE' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;

-- approval_round_subject_type_ck, approval_round_step_count_ck, approval_subject_steps() ----------------------------------------
ALTER TABLE approval_round DROP CONSTRAINT approval_round_subject_type_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_subject_type_ck
  CHECK (subject_type IN ('SUPPLIER', 'STOCK_TRANSFER', 'PURCHASE_ORDER', 'PAYMENT', 'CUSTOMER', 'SUPPLIER_INVOICE',
                          'PURCHASE_ORDER_REVISION', 'PERIOD_REOPEN', 'FIXED_ASSET_MOVEMENT', 'BUDGET', 'STOCK_ADJUSTMENT',
                          'SAT_PAYMENT',
                          'CUSTOMER_NOTE', 'SALE_NOTE', 'EXPENSE_REPORT', 'SUPPLIER_REGULARISATION', 'THIRD_PARTY', 'IMPORT_CLOSE',
                          'PAYROLL', 'YEAR_CLOSE',
                          'BUDGET_SEGMENT', 'PAYROLL_CHANGE', 'STORE_CREDIT_MATRIX')) NOT VALID;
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
  OR (subject_type = 'SAT_PAYMENT' AND step_count = 1)
  OR (subject_type = 'CUSTOMER_NOTE' AND step_count = 1)
  OR (subject_type = 'SALE_NOTE' AND step_count = 1)
  OR (subject_type = 'EXPENSE_REPORT' AND step_count = 1)
  OR (subject_type = 'SUPPLIER_REGULARISATION' AND step_count = 1)
  OR (subject_type = 'THIRD_PARTY' AND step_count = 1)
  OR (subject_type = 'IMPORT_CLOSE' AND step_count = 1)
  OR (subject_type = 'PAYROLL' AND step_count = 1)
  OR (subject_type = 'YEAR_CLOSE' AND step_count = 1)
  -- Registered here (amendments 19, 20, 21):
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
                           WHEN 'PAYROLL' THEN 1 WHEN 'YEAR_CLOSE' THEN 1
                           WHEN 'BUDGET_SEGMENT' THEN 1 WHEN 'PAYROLL_CHANGE' THEN 1 WHEN 'STORE_CREDIT_MATRIX' THEN 1 END
$$;

-- bank_reference_document_kind_ck -----------------------------------------------------------------------------------------------
ALTER TABLE bank_reference DROP CONSTRAINT bank_reference_document_kind_ck;
ALTER TABLE bank_reference ADD CONSTRAINT bank_reference_document_kind_ck CHECK (
  (document_type = 'SUPPLIER_PAYMENT' AND voucher_kind IN ('CHEQUE', 'ACH', 'ELECTRONICO'))
  OR (document_type = 'SAT_PAYMENT' AND voucher_kind = 'BANCASAT')
  OR (document_type = 'BANK_MOVEMENT' AND voucher_kind IN ('DEPOSITO', 'NOTA_CREDITO', 'NOTA_DEBITO', 'TRANSFERENCIA'))
  OR (document_type = 'RECEIPT' AND voucher_kind IN ('DEPOSITO', 'TRANSFERENCIA'))
  OR (document_type = 'CASH_DEPOSIT' AND voucher_kind = 'DEPOSITO')
  OR (document_type = 'ADVANCE_REFUND' AND voucher_kind = 'DEPOSITO')
  -- Registered here (T-PRL P1 and P4, T-AR A2):
  OR (document_type IN ('PAYROLL_PAYMENT', 'PAYROLL_BENEFIT_PAYMENT') AND voucher_kind IN ('CHEQUE', 'TRANSFERENCIA'))
  OR (document_type = 'STORE_CREDIT_BATCH' AND voucher_kind = 'TRANSFERENCIA')) NOT VALID;
ALTER TABLE bank_reference VALIDATE CONSTRAINT bank_reference_document_kind_ck;
