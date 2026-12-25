-- V344 registration of T-REF's closed-list codes (2026-12-24; the approved list docs/decisions/lists/v344/T-REF.md, "Database
-- restatements"). Owning module: ledger (the roles and the journal's origin and document checks), with the approval engine's subject
-- checks and treasury's bank-reference check restated beside them: one migration, so that no later T-REF stage restates these whole
-- constraints. Implements: nothing by itself (no table, no row, no behaviour); it only widens closed lists, for BR-COA-007 (roles),
-- BR-JRN-014 (documents), BR-APR-001 (subjects; ADR-0017 amendment 28) and BR-TRE-018 (bank-reference kinds). Of these codes only
-- SALE_NOTE / TRANSFERENCIA is used when this file merges (UC-SAL-036); each other one is usable once its stage's own migration,
-- Kotlin value and guards exist (stages 4 to 6 of T-REF). Precedent: V20261219000000__reg_v338_codes, followed in form.
--
-- A later migration that restates one of these objects copies this file's text (found with
-- grep -lE "CONSTRAINT <name>" db/migrations/*.sql | sort | tail -1).
--
-- Every object is restated whole from its newest definition, V20261219000000__reg_v338_codes, each value kept and the new ones added:
--   system_account_role_ck              55 roles; 56 after this file
--   journal_entry_origin_check          restated as it was, no value added (SALES is an origin already)
--   journal_entry_origin_type_ck        restated as it was, no value added (SALES already posts EG and AJ)
--   journal_entry_document_ck           CUSTOMER_REFUND (SALES, EG) and CUSTOMER_REFUND_TRANSFER (SALES, AJ)
--   approval_round_subject_type_ck      CUSTOMER_REFUND
--   approval_round_step_count_ck        CUSTOMER_REFUND, one step
--   approval_subject_steps()            CUSTOMER_REFUND -> 1 (CREATE OR REPLACE keeps its grant)
--   approval_round_withdrawn_ck         CUSTOMER_REFUND
--   bank_reference_document_kind_ck     CUSTOMER_REFUND with CHEQUE, TRANSFERENCIA; SALE_NOTE with TRANSFERENCIA
-- Each constraint keeps its source's form (NOT VALID, then VALIDATE). Every existing row passes the wider check; validation reads the
-- tables without RLS. journal_entry and approval_round hold every tenant's rows: their ALTERs take ACCESS EXCLUSIVE locks until commit.
--
-- NOT covered here: withdrawing a CUSTOMER_REFUND round also needs `approval_step_guard` and `approval_round_withdrawn_check`
-- restated by stage 5's own migration, from their newest text (V20261219060700__prl_advance_rules_v338). This file widens the
-- round's check only.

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
  -- Registered by V20261214000000, T-PRL P2 and P3:
  'PAYROLL_ADVANCES', 'PAYROLL_COMMISSIONS', 'EMPLOYEE_LOANS', 'ASSOCIATION_FEES_PAYABLE',
  -- Registered by V20261219000000, T-PRL-RUN RUN-4 (V338:Q7, the judicial deduction's own role; provisional 211020113):
  'JUDICIAL_WITHHOLDINGS_PAYABLE',
  -- Registered here, T-REF stage 4 (V344:Q3; what is owed back to a customer, provisional 211020114):
  'CUSTOMER_REFUNDS_PAYABLE'))
  NOT VALID;
ALTER TABLE system_account VALIDATE CONSTRAINT system_account_role_ck;

-- journal_entry_origin_check ----------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_check;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_check
  CHECK (origin IN ('MANUAL', 'REVERSAL', 'TREASURY', 'PURCHASING', 'SALES', 'ASSETS', 'INVENTORY', 'LEDGER', 'PAYROLL',
                    'ASSOCIATION')) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_check;

-- journal_entry_origin_type_ck --------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_type_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_type_ck CHECK (
  (origin = 'MANUAL' AND type IN ('DI', 'AJ', 'AP')) OR (origin = 'REVERSAL' AND type = 'RV')
  OR (origin = 'TREASURY' AND type IN ('IN', 'EG', 'TB'))
  OR (origin = 'PURCHASING' AND type IN ('CO', 'EG', 'IN', 'AJ')) OR (origin = 'SALES' AND type IN ('VE', 'IN', 'EG', 'TB', 'AJ'))
  OR (origin = 'ASSETS' AND type IN ('DEP', 'BAJ'))
  OR (origin = 'INVENTORY' AND type IN ('AP', 'AJ'))
  OR (origin = 'LEDGER' AND type = 'CI')
  OR (origin = 'PAYROLL' AND type IN ('PL', 'EG'))
  OR (origin = 'ASSOCIATION' AND type IN ('DI', 'EG'))
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_type_ck;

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
  -- Registered by V20261219000000, T-PRL-RUN RUN-1 (V338:Q5): a lot's NOM on its payment, its PROV on the lot.
  OR (origin = 'PAYROLL' AND type = 'PL' AND document_type IN ('PAYROLL_PAYMENT', 'PAYROLL_LOT') AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  -- Registered by V20261214000000, T-PRL P4: PAYROLL_BENEFIT_PAYMENT joins the payroll payments.
  OR (origin = 'PAYROLL' AND type = 'EG' AND document_type IN ('PAYROLL_PAYMENT', 'PAYROLL_CONTRIBUTION_PAYMENT',
                                                                'PAYROLL_BENEFIT_PAYMENT')
      AND document_id IS NOT NULL AND document_purpose = 'MAIN')
  OR (origin = 'LEDGER' AND type = 'CI' AND document_type = 'YEAR_CLOSE' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  -- Registered by V20261219000000, T-ASOC S4 (the disbursement's EG) and S6 (the subledger's DI entries):
  OR (origin = 'ASSOCIATION' AND type = 'EG' AND document_type = 'ASSOCIATION_DISBURSEMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'ASSOCIATION' AND type = 'DI' AND document_type IN ('ASSOCIATION_SAVING', 'ASSOCIATION_PAYMENT', 'ASSOCIATION_LOT')
      AND document_id IS NOT NULL AND document_purpose = 'MAIN')
  -- Registered here, T-REF: a refund to a customer (stage 5) and the transfer between the receivable and the refund payable (4, 6).
  OR (origin = 'SALES' AND type = 'EG' AND document_type = 'CUSTOMER_REFUND' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'SALES' AND type = 'AJ' AND document_type = 'CUSTOMER_REFUND_TRANSFER' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;

-- approval_round_subject_type_ck ------------------------------------------------------------------------------------------------
ALTER TABLE approval_round DROP CONSTRAINT approval_round_subject_type_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_subject_type_ck
  CHECK (subject_type IN ('SUPPLIER', 'STOCK_TRANSFER', 'PURCHASE_ORDER', 'PAYMENT', 'CUSTOMER', 'SUPPLIER_INVOICE',
                          'PURCHASE_ORDER_REVISION', 'PERIOD_REOPEN', 'FIXED_ASSET_MOVEMENT', 'BUDGET', 'STOCK_ADJUSTMENT',
                          'SAT_PAYMENT',
                          'CUSTOMER_NOTE', 'SALE_NOTE', 'EXPENSE_REPORT', 'SUPPLIER_REGULARISATION', 'THIRD_PARTY', 'IMPORT_CLOSE',
                          'PAYROLL', 'YEAR_CLOSE',
                          'BUDGET_SEGMENT', 'PAYROLL_CHANGE', 'STORE_CREDIT_MATRIX',
                          'PAYROLL_HELD_CASE', 'PAYROLL_FILE_CHANGE', 'ASOC_CREDIT', 'ASOC_RELEASE', 'ASOC_LOT_CANCEL',
                          'CUSTOMER_REFUND')) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_subject_type_ck;

-- approval_round_step_count_ck --------------------------------------------------------------------------------------------------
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
  OR (subject_type = 'STORE_CREDIT_MATRIX' AND step_count = 1)
  -- Registered by V20261219000000 (ADR-0017 amendments 23 to 27):
  OR (subject_type = 'PAYROLL_HELD_CASE' AND step_count = 1)
  OR (subject_type = 'PAYROLL_FILE_CHANGE' AND step_count = 1)
  OR (subject_type = 'ASOC_CREDIT' AND step_count = 1)
  OR (subject_type = 'ASOC_RELEASE' AND step_count = 2)
  OR (subject_type = 'ASOC_LOT_CANCEL' AND step_count = 1)
  -- Registered here (ADR-0017 amendment 28):
  OR (subject_type = 'CUSTOMER_REFUND' AND step_count = 1)) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_step_count_ck;

-- approval_subject_steps() ------------------------------------------------------------------------------------------------------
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
                           WHEN 'BUDGET_SEGMENT' THEN 1 WHEN 'PAYROLL_CHANGE' THEN 1 WHEN 'STORE_CREDIT_MATRIX' THEN 1
                           WHEN 'PAYROLL_HELD_CASE' THEN 1 WHEN 'PAYROLL_FILE_CHANGE' THEN 1 WHEN 'ASOC_CREDIT' THEN 1
                           WHEN 'ASOC_RELEASE' THEN 2 WHEN 'ASOC_LOT_CANCEL' THEN 1 WHEN 'CUSTOMER_REFUND' THEN 1 END
$$;

-- approval_round_withdrawn_ck ---------------------------------------------------------------------------------------------------
ALTER TABLE approval_round DROP CONSTRAINT approval_round_withdrawn_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_withdrawn_ck
  CHECK (status <> 'WITHDRAWN' OR subject_type IN ('SUPPLIER_INVOICE', 'PURCHASE_ORDER_REVISION', 'CUSTOMER_NOTE', 'SALE_NOTE',
                                                      'PAYROLL', 'CUSTOMER_REFUND')) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_withdrawn_ck;

-- bank_reference_document_kind_ck -----------------------------------------------------------------------------------------------
ALTER TABLE bank_reference DROP CONSTRAINT bank_reference_document_kind_ck;
ALTER TABLE bank_reference ADD CONSTRAINT bank_reference_document_kind_ck CHECK (
  (document_type = 'SUPPLIER_PAYMENT' AND voucher_kind IN ('CHEQUE', 'ACH', 'ELECTRONICO'))
  OR (document_type = 'SAT_PAYMENT' AND voucher_kind = 'BANCASAT')
  OR (document_type = 'BANK_MOVEMENT' AND voucher_kind IN ('DEPOSITO', 'NOTA_CREDITO', 'NOTA_DEBITO', 'TRANSFERENCIA'))
  OR (document_type = 'RECEIPT' AND voucher_kind IN ('DEPOSITO', 'TRANSFERENCIA'))
  OR (document_type = 'CASH_DEPOSIT' AND voucher_kind = 'DEPOSITO')
  OR (document_type = 'ADVANCE_REFUND' AND voucher_kind = 'DEPOSITO')
  -- Registered by V20261214000000 (T-PRL P1 and P4, T-AR A2):
  OR (document_type IN ('PAYROLL_PAYMENT', 'PAYROLL_BENEFIT_PAYMENT') AND voucher_kind IN ('CHEQUE', 'TRANSFERENCIA'))
  OR (document_type = 'STORE_CREDIT_BATCH' AND voucher_kind = 'TRANSFERENCIA')
  -- Registered by V20261219000000, T-ASOC S4 (a loan's disbursement):
  OR (document_type = 'ASSOCIATION_DISBURSEMENT' AND voucher_kind IN ('CHEQUE', 'ACH', 'ELECTRONICO'))
  -- Registered here, T-REF: a refund to a customer (stage 5) and a sale note refunded to a bank account (stage 2).
  OR (document_type = 'CUSTOMER_REFUND' AND voucher_kind IN ('CHEQUE', 'TRANSFERENCIA'))
  OR (document_type = 'SALE_NOTE' AND voucher_kind = 'TRANSFERENCIA')) NOT VALID;
ALTER TABLE bank_reference VALIDATE CONSTRAINT bank_reference_document_kind_ck;
