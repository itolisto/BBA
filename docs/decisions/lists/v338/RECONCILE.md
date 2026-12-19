# V338 lists: the reconciliation (2026-12-19)

The six track lists (`T-PRL-RUN`, `T-PRL-HR`, `T-TRE`, `T-FIN`, `T-UI`, `T-ASOC`) and ADR-0030 were reconciled so they agree before the user approves them in one batch. **Where a list and this file differ, this file wins.** The user's answers V338:Q10..Q16 (register "V338") are applied in the lists, each moved to a "Decided (V338:Qnn)" section. The user said to go with the recommendations on every open point; the few calls taken here on that authority are listed under "What still needs the user".

## 1. Totals

Counted by `ids.py` (a scratch script, not committed) over the six lists after the edits (last run after every edit below). Cross-references such as "TC-PAY-073-02 is T-PRL-HR's" are mentions, not claims.

| List | New UCs | Revised UCs | New rules | Revised rules | New error codes | Migrations |
|---|---|---|---|---|---|---|
| T-PRL-RUN | 21 | 30 | 13 | 23 | 27 | 5: `prl_run_lots_v338`, `prl_advance_rules_v338`, `prl_monthly_entries`, `prl_run_deductions`, `prl_operator_report` |
| T-PRL-HR | 30 | 24 | 13 | 9 | 21 | 7: `reg_v338_codes` and `prl_v338_file_columns` (PRL-0), `prl_personnel_movements`, `prl_personnel_control`, `prl_file_changes`, `prl_run_annex`, `prl_settlement_draft` |
| T-TRE | 3 | 11 | 2 | 4 | 2 | 1: `pay_salary_advance` |
| T-FIN | 0 | 7 | 2 | 0 | 0 | 1: `coa_account_create_settings` (F3) |
| T-UI | 1 | 8 | 2 | 1 (BR-AUTH-008, V338:Q12) | 0 | 0 |
| T-ASOC | 63 | 5 | 34 | 5 | 52 | 6: `coa_own_chart`, `aso_core`, `aso_savings`, `aso_loans`, `aso_collections`, `aso_posting` |
| **Total** | **118** | **75** (11 revised by two or three lists, §6) | **66** | **38** | **~102** | **20** |

- **Retired endpoints (ids never reused):** UC-PRL-006 `PATCH /api/v1/payroll/employees/{id}` (HR-3, replaced by UC-PRL-112..119); UC-PRL-009 `POST /api/v1/payroll/employees/{id}/termination` (HR-1, replaced by the Baja, UC-PRL-101); UC-PRL-049 `POST /api/v1/payroll/runs/{id}/close` (RUN-1). With them: the permission `payroll.close` (struck, "retired V338"), the error `PRL_CLOSER_NOT_INDEPENDENT`, the pending kind `PAYROLL_RUN_TO_CLOSE`. No other endpoint is retired.
- **New permissions:** `payroll.payment_control` (RUN-5) and the association's codes (T-ASOC, seeded in `…0003` only).
- **New Open conflicts:** #43 (RUN, carried advance), #44 (RUN, lot number), #48 (HR, suspension), #50 (HR, movement and file-change numbers), #55 (ASOC, numbers without year), #60 (UI, company switch). #49 is **not** opened (V338:Q10). Free: #45..#47, #51..#54, #56..#59.
- **Amendments:** ADR-0017 23..27 (§3); ADR-0019 amendment 4 (ASOC: content hash, `read`, XLSX); ADR-0028 amendment 1 (the rail, T-UI U1); ADR-0004 note (the switch, U2); ADR-0020 amendment note (U3); ADR-0006 unchanged (the switch types the password, V338:Q12); ADR-0030 (new; Accepted with T-ASOC S1).
- **New account:** 211020113 (RUN-4, the judicial-withholdings role; provisional). 112040113 already exists.

## 2. The registration migration

`db/migrations/V20261219000000__reg_v338_codes.sql`, slice PRL-0 (T-PRL-HR), written by the orchestrator, db-reviewer and advisor before its merge. Its full contents (each object restated whole from its newest text on main at `03028ece`, checked with `grep -l` over `db/migrations`; the diff against those texts adds only the lines marked "Registered here"):

```sql
-- V338 registration of the shared closed-list codes (written 2026-12-19 by the orchestrator, slice PRL-0 of T-PRL-HR; the lists:
-- docs/decisions/lists/v338/, reconciled in RECONCILE.md). Owning module: ledger (the roles and the journal's origin and document
-- checks), with the approval engine's subject checks and treasury's bank-reference check restated beside them: one migration, so that
-- no V338 track restates these whole constraints. Implements: nothing by itself (no table, no row, no behaviour); it only widens closed
-- lists, for BR-COA-007 (roles), BR-JRN-014 (origins and documents), BR-APR-001 (subjects; ADR-0017 amendments 23 to 27) and
-- BR-TRE-018 (bank-reference kinds). It adds no Kotlin enum value: a code is usable once its track's own migration, enum and guards
-- exist (ApprovalSubjectTypesTest checks the enum against the database). Precedent: V20261214000000__reg_v270_codes, followed in form.
--
-- RULE: the V338 tracks (T-PRL-RUN, T-PRL-HR, T-TRE, T-FIN, T-UI, T-ASOC) NEVER restate the objects below. A track that needs a code
-- missing here stops and reports it. A later migration that restates one of them copies this file's text (found with
-- grep -lE "CONSTRAINT <name>" db/migrations/*.sql | sort | tail -1).
--
-- Every object is restated whole from its newest definition on main at 03028ece, each value kept and the new ones added:
--   system_account_role_ck              V20261214000000__reg_v270_codes (54 roles; 55 after this file)
--   journal_entry_origin_check          V20261212000000__reg_v231_codes
--   journal_entry_origin_type_ck        V20261212000000__reg_v231_codes
--   journal_entry_document_ck           V20261214000000__reg_v270_codes
--   approval_round_subject_type_ck      V20261214000000__reg_v270_codes
--   approval_round_step_count_ck        V20261214510000__apr_payroll_two_steps (PAYROLL IN (1, 2): NOT the V270 file's text)
--   approval_subject_steps()            V20261214510000__apr_payroll_two_steps (PAYROLL -> 2; CREATE OR REPLACE keeps its grant)
--   approval_round_withdrawn_ck         V20261213100000__sal_sale_note
--   bank_reference_document_kind_ck     V20261214000000__reg_v270_codes
-- NOT restated (their newest text stands): journal_entry_type_check (DI and EG are already types);
--   bank_statement_line_claim_document_type_ck (no list claims a statement line for a lot payment or a disbursement).
-- Each constraint keeps its source's form (NOT VALID, then VALIDATE). Every existing row passes the wider check; validation reads the
-- tables without RLS. journal_entry and approval_round hold every tenant's rows: their ALTERs take ACCESS EXCLUSIVE locks until commit.
--
-- Codes added, with the slice that uses them:
--   system_account_role_ck          JUDICIAL_WITHHOLDINGS_PAYABLE (T-PRL-RUN RUN-4; account 211020113 provisional, a comment only)
--   journal_entry_origin_check      ASSOCIATION (T-ASOC S4, S6)
--   journal_entry_origin_type_ck    ASSOCIATION with DI and EG (T-ASOC S4, S6)
--   journal_entry_document_ck       PAYROLL PL on PAYROLL_PAYMENT (a lot's NOM) and PAYROLL_LOT (its PROV) (T-PRL-RUN RUN-1);
--                                   ASSOCIATION EG on ASSOCIATION_DISBURSEMENT (T-ASOC S4);
--                                   ASSOCIATION DI on ASSOCIATION_SAVING, ASSOCIATION_PAYMENT, ASSOCIATION_LOT (T-ASOC S6)
--   approval subjects and steps     PAYROLL_HELD_CASE {1} (amendment 23, RUN-1), PAYROLL_FILE_CHANGE {1} (24, HR-3),
--                                   ASOC_CREDIT {1} (25, S4), ASOC_RELEASE {2} (26, S4), ASOC_LOT_CANCEL {1} (27, S5)
--   approval_round_withdrawn_ck     PAYROLL (amendment 23: RUN-2's recall of a submitted run)
--   bank_reference_document_kind_ck ASSOCIATION_DISBURSEMENT with CHEQUE, ACH, ELECTRONICO (T-ASOC S4)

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
  'PAYROLL_ADVANCES', 'PAYROLL_COMMISSIONS', 'EMPLOYEE_LOANS', 'ASSOCIATION_FEES_PAYABLE',
  -- Registered here, T-PRL-RUN RUN-4 (V338:Q7, the judicial deduction's own role; provisional 211020113):
  'JUDICIAL_WITHHOLDINGS_PAYABLE'))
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
  -- Registered here, T-PRL-RUN RUN-1 (V338:Q5): a lot's NOM on its payment, its PROV on the lot.
  OR (origin = 'PAYROLL' AND type = 'PL' AND document_type IN ('PAYROLL_PAYMENT', 'PAYROLL_LOT') AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  -- Registered here, T-PRL P4: PAYROLL_BENEFIT_PAYMENT joins the payroll payments.
  OR (origin = 'PAYROLL' AND type = 'EG' AND document_type IN ('PAYROLL_PAYMENT', 'PAYROLL_CONTRIBUTION_PAYMENT',
                                                                'PAYROLL_BENEFIT_PAYMENT')
      AND document_id IS NOT NULL AND document_purpose = 'MAIN')
  OR (origin = 'LEDGER' AND type = 'CI' AND document_type = 'YEAR_CLOSE' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  -- Registered here, T-ASOC S4 (the disbursement's EG) and S6 (the subledger's DI entries):
  OR (origin = 'ASSOCIATION' AND type = 'EG' AND document_type = 'ASSOCIATION_DISBURSEMENT' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
  OR (origin = 'ASSOCIATION' AND type = 'DI' AND document_type IN ('ASSOCIATION_SAVING', 'ASSOCIATION_PAYMENT', 'ASSOCIATION_LOT')
      AND document_id IS NOT NULL AND document_purpose = 'MAIN')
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
                          'PAYROLL_HELD_CASE', 'PAYROLL_FILE_CHANGE', 'ASOC_CREDIT', 'ASOC_RELEASE', 'ASOC_LOT_CANCEL')) NOT VALID;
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
  -- Registered here (ADR-0017 amendments 23 to 27):
  OR (subject_type = 'PAYROLL_HELD_CASE' AND step_count = 1)
  OR (subject_type = 'PAYROLL_FILE_CHANGE' AND step_count = 1)
  OR (subject_type = 'ASOC_CREDIT' AND step_count = 1)
  OR (subject_type = 'ASOC_RELEASE' AND step_count = 2)
  OR (subject_type = 'ASOC_LOT_CANCEL' AND step_count = 1)) NOT VALID;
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
                           WHEN 'ASOC_RELEASE' THEN 2 WHEN 'ASOC_LOT_CANCEL' THEN 1 END
$$;

-- approval_round_withdrawn_ck ---------------------------------------------------------------------------------------------------
ALTER TABLE approval_round DROP CONSTRAINT approval_round_withdrawn_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_withdrawn_ck
  CHECK (status <> 'WITHDRAWN' OR subject_type IN ('SUPPLIER_INVOICE', 'PURCHASE_ORDER_REVISION', 'CUSTOMER_NOTE', 'SALE_NOTE',
                                                      'PAYROLL')) NOT VALID;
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
  -- Registered here (T-PRL P1 and P4, T-AR A2):
  OR (document_type IN ('PAYROLL_PAYMENT', 'PAYROLL_BENEFIT_PAYMENT') AND voucher_kind IN ('CHEQUE', 'TRANSFERENCIA'))
  OR (document_type = 'STORE_CREDIT_BATCH' AND voucher_kind = 'TRANSFERENCIA')
  -- Registered here, T-ASOC S4 (a loan's disbursement):
  OR (document_type = 'ASSOCIATION_DISBURSEMENT' AND voucher_kind IN ('CHEQUE', 'ACH', 'ELECTRONICO'))) NOT VALID;
ALTER TABLE bank_reference VALIDATE CONSTRAINT bank_reference_document_kind_ck;

```

PRL-0's second migration is `V20261219000100__prl_v338_file_columns.sql` (T-PRL-HR, PRL-0).

**Found at PRL-0's merge (2026-12-19, db-reviewer and advisor).** Admitting `PAYROLL` in `approval_round_withdrawn_ck` is inert on its own: a recall also needs `approval_step_guard` and `approval_round_withdrawn_check` restated so a `PAYROLL` round may be withdrawn. **RUN-2's migration restates both** (from their newest text, additions only), with RUN-2's tests of the recall.

## 3. ADR-0017 amendment numbers (in merge order of the slices that bring their guards)

| No. | Subject | Steps | Withdrawable | Slice | Drafted in |
|---|---|---|---|---|---|
| 23 | `PAYROLL_HELD_CASE`; and `PAYROLL` becomes withdrawable (the recall) | {1} | `PAYROLL` yes; the case no | RUN-1 (case), RUN-2 (recall) | T-PRL-RUN |
| 24 | `PAYROLL_FILE_CHANGE` | {1} | no | HR-3 | T-PRL-HR |
| 25 | `ASOC_CREDIT` (`approve_unlimited` above the limit) | {1} | no | ASOC S4 | T-ASOC, ADR-0030 |
| 26 | `ASOC_RELEASE` (two people, two seats) | {2} | no | ASOC S4 | T-ASOC, ADR-0030 |
| 27 | `ASOC_LOT_CANCEL` | {1} | no | ASOC S5 | T-ASOC, ADR-0030 |

T-PRL-HR's draft had `ASOC_CREDIT` {2} and `ASOC_CREDIT_RELEASE` {2}: replaced by T-ASOC's and ADR-0030's three subjects. HR numbered its own subject 23 and RUN its own 23: RUN keeps 23, HR takes 24. No amendment for personnel movements (authorised by the run's `PAYROLL` round) or the salary advance (`PAYMENT` {1}). Amendments are written into ADR-0017 when their slice merges, in this numbering even if HR-3 merges before RUN-1.

## 4. The merge queue

**Serial merges, one at a time, in this order** (each waits for the one before it to be on main, `scripts/verify.sh` green, the advisor where the slice touches money, posting, void, RLS, approvals or migrations):

| # | Slice | Why it is serial | Waits for |
|---|---|---|---|
| 1 | **PRL-0** (T-PRL-HR): `reg_v338_codes`, `prl_v338_file_columns`, the HR seams (no-op `PersonnelMovements`, `PersonnelControl`, `PersonnelAnnexes`) | registration; every track depends on it | — |
| 2 | **T-TRE stage 1**: the `payroll.api` seam (`SalaryAdvanceWindow`, `SalaryAdvances`) and the edge `purchasing -> payroll` in `backend/CLAUDE.md`'s module table | module table; RUN-1 and RUN-4 call it | 1 |
| 3 | **T-FIN F3**: "Nueva subcuenta", UC-COA-005, BR-COA-006 | ledger core; S1 rebases on its text | 1 |
| 4 | **T-ASOC S1 stage 1**: `coa_own_chart`, the classifier reroute | ledger core; reporting's statements | 3, and the ASTRA golden committed on main first (§8) |
| 5 | **RUN-1** (T-PRL-RUN): lots, payment posting, held cases, UC-PRL-049 retired | posting rewrite; payroll's run service | 1, 2 |
| 6 | **HR-1**: movements; replaces the `PersonnelMovements` no-op; UC-PRL-009 retired | approval of the run, file statuses | 5 (its stage 4 also 2) |
| 7 | **HR-2**: the control and the gate | changes every run fixture | 6 |
| 8 | **RUN-2**: advance rules, recall (`PAYROLL` withdrawn) | run service | 7 |
| 9 | **T-TRE stage 2**: `pay_salary_advance`, the `SUELDO` payment posting | posting | 2, 8 |
| 10 | **RUN-4**: month-end, deductions, the advance's settlement | posting | 9 |
| 11 | **HR-4**: the run's annex | run approval | 7, 10, HR-3 |
| 12 | **ASOC S4 stage 3**: the disbursement's EG and its void | posting | 4, 5, S3 |
| 13 | **ASOC S6** (DI posting, the close check) | posting, period close | 12, S2, S5 |
| 14 | **RUN-5 stage 3**: the four-dimension split | posting | 10, line count measured (RUN-D3) |
| — | **T-UI U2 backend** (the switch): floating | sign-in and tenancy | 1; takes the next free serial slot, never beside another serial merge |

**Parallel, merging when green** (each rebases onto main and re-runs `verify.sh` and its areas' e2e before merging): T-FIN F1 and F2; T-UI U1 (stage 1 early: it unblocks the `associates` group and the payroll ids), U3, U4, U5 (after F1); HR-3 and HR-5 (from PRL-0); RUN-3; RUN-5 stages 1 and 2; T-TRE stages 3 to 5; ASOC S1 stages 2 to 4, S2, S3, S4 stages 1 and 2 (after S3), S5 (after S4). RUN-3 touches the run's computation (UC-PRL-017, 021, 022, 014): it merges when green and rebases onto whichever of RUN-1, HR-2 and RUN-2 merged first; RUN-4 does not wait for it. A slice that edits `backend/CLAUDE.md`'s module table (T-TRE stage 1, ASOC S1 stage 3) merges alone. UC-REP-004 (`Pending.kt`) is revised by RUN, HR and ASOC: whichever merges later rebases.

**UC-PRL-006's PATCH and the flags.** PRL-0 lets the PATCH take the new file flags and HR-3 retires it, in parallel. Rule: no T-PRL-RUN test sets the flags through the PATCH; they use a test-support fixture from the start, so HR-3's retirement breaks none, and HR-3 moves the PATCH's own tests to UC-PRL-112 and 117.

**Each list's "Slice order" now points here.** RUN-1 refuses the `RETIRAR_*` outcomes with `PRL_CASE_OUTCOME_INVALID` until HR-1 replaces the no-op; HR-1 lands their tests.

### Migration stamps

- All V338 migrations are later than `V20261214590300` (main's latest). PRL-0 is fixed: `V20261219000000`, `V20261219000100`.
- **Serial slices take `V20261219<row>0000`, by queue row**, so they sort in merge order: F3 `03` (`coa_account_create_settings`), S1 stage 1 `04` (`coa_own_chart`), RUN-1 `05`, HR-1 `06`, HR-2 `07`, RUN-2 `08`, T-TRE stage 2 `09`, RUN-4 `10`, HR-4 `11`, S4 `12` (`aso_loans`, its stage 1 carries the migration), S6 `13` (`aso_posting`). T-TRE stage 1 and RUN-5 stage 3 have no migration of their own.
- **Parallel slices** (`aso_core`, `aso_savings`, `aso_collections`, `prl_monthly_entries`, `prl_file_changes`, `prl_settlement_draft`, `prl_operator_report`) take no placeholder: each stamps at its final rebase.
- **Parallel slices that merge before RUN-1 (orchestrator, 2026-12-19):** stamp between main's latest and RUN-1's `050000`, so the serial placeholders keep their stamps: HR-3 takes `V20261219046000` and `046100`; later HR slices `047000` to `048499`, ASOC S2 and S3 `048500` to `049999`.
- **Binding rule:** Flyway runs in order (no `outOfOrder`), so at its final rebase every slice, serial or parallel, checks that its unmerged migrations are later than main's latest, and re-stamps them past it if not, keeping their own order; a merged migration is never re-stamped. The stamps never change the queue.

## 5. The salary advance's account (task 3)

- **T-TRE debits, RUN-4 credits the same account.** The extraordinary salary advance is a PAY `SUELDO` advance (V338:Q16 a). Its approval stores `advance.account_id` from the role `ADVANCES` (112040105; `V20261211160200__pay_advance.sql:77`), its payment debits that account, and `SalaryAdvances.open` returns it; RUN-4's NOM credits the stored `accountId` (BR-PRL-059), never the role re-read, so it clears even if the role moves. V338 does the same with one fixed account (`accounts.bridge` 112040105; ASTRA338 L27748, L36410, L34877, credited at L35361).
- **Distinct from the Q1 advance's account.** RUN-2's fortnight advance (BR-PRL-055) uses a per-cut account (default `PAYROLL_ADVANCES`; V338's `assetCode`, L34985-34988). The run line keeps which account each deduction clears (`salary_advance_account_id`), and BR-PRL-056's book check compares, per account, `ANTICIPO_APLICADO` and `ANTICIPO_EXTRAORDINARIO` separately. Written in T-PRL-RUN (BR-PRL-056, RUN-4 "Design") and T-TRE (TRE-1 "Design").

## 6. Collisions found and fixed

The script checked every new id against the repo and the other lists (UC, BR, TC, error, permission, conflict, account, number series). **No new UC, BR, error or permission id exists in the repo or in two lists.** Found and fixed:

1. **TC-PAY-073-01** in T-TRE and T-PRL-HR: HR's test becomes TC-PAY-073-02.
2. **TC numbers on the use cases several slices revise** (UC-PRL-017, 020, 021, 022, 023, 026, 029, 048, 051; UC-PAY-071, 073; UC-REP-004; UC-COA-005; UC-JRN-003): blocks below; T-FIN keeps TC-COA-005-19..24 and T-ASOC 25..28; T-FIN keeps TC-JRN-003-11, 12 and T-UI 13.
3. **ADR-0017 amendment 23** claimed by RUN and HR; **ASOC subjects** drafted differently by HR: §3.
4. **`approval_round_withdrawn_ck`**: HR left it alone, RUN-2 needs `PAYROLL`: admitted in §2.
5. **BR-NUM-002 (Confirmed)** does not list the new series `LOT` (RUN), `MOV`, `FI` and the yearless `EM-` (HR), nor the association's yearless series (ASOC): Open conflicts #44, #50, #55, decided provisionally under V338:Q6; BR-NUM-002 widened through `add-business-rule`.
6. **Conflict #49** was drafted by HR: not opened (V338:Q10).
7. **File purposes** `ASSOCIATION_*` in upper case break `stored_file_purpose_ck` (lower-kebab): `association-promissory-note`, `association-lot-file`, `association-lot-return`.
8. **Cross-list `file:line` citations** (which drift as lists change): replaced by section names in T-PRL-HR, T-ASOC and ADR-0030.

| Use case (max today) | Blocks |
|---|---|
| UC-PRL-022 (20) | RUN-1 21..29; HR-1 30..34; HR-2 35..39; HR-4 40..44; RUN-2 45..49; RUN-4 50..54 |
| UC-PRL-021 (05) | RUN-1 06..10; HR-2 11..15; HR-4 16..20; RUN-2 21..25; RUN-4 26..30 |
| UC-PRL-017 (29) | HR-2 30..34; RUN-2 35..39; RUN-3 40..44; RUN-4 45..49; RUN-5 50..54 |
| UC-PRL-020 (03) | HR-2 04..08; RUN-2 09..13; RUN-3 14..18; RUN-4 19..23 |
| UC-PRL-048 (07) | RUN-1 08..12; HR-2 13..17; HR-4 18..22 |
| UC-PRL-026 (12) | RUN-1 13..24; RUN-2 25..29; RUN-4 30..34 |
| UC-PRL-023 (05) | RUN-1 06..10 |
| UC-PRL-029 (05) | RUN-1 06..10; RUN-4 11..15 |
| UC-PRL-051 (09) | HR-3 10..14; RUN-3 15..19 |
| UC-REP-004 (18) | RUN-1 19..23; HR-3 24..28; ASOC S4 29..33 |
| UC-PAY-071 (new, T-TRE) | T-TRE 01..13; HR-1 14..15 if it needs one |
| UC-PAY-073 (new, T-TRE) | T-TRE 01; HR-1 02 |

## 7. Contracts made to agree

1. **HR's internal interfaces** (`payroll.prl.hr`, declared with no-ops by PRL-0): `PersonnelMovements.authoriseWithRun(runId, periodId, frequency, approver, heldEmployeeIds)`, `withdrawForCase(movementId, reason, actor)`, `authoriseForCase(movementId, runId, actor)`, `registered(periodId, frequency)`; `PersonnelControl.roster(periodId, frequency)`, `requireConfirmed(periodId, frequency)`, `makers(periodId, frequency)`; `PersonnelAnnexes.freeze(runId)`, `requireUnchanged(runId)`. RUN's makers bar now reads `PersonnelControl.makers` (it named `PersonnelMovements` before).
2. **`payroll.api.SalaryAdvances`** (T-TRE's): `open(employeeIds, runId)`, `decide(runId, runNumber, monthEnd, decisions, actor)`, `release(runId, actor)`, `settle(runId, employeeIds, entryId, actor)`, `unsettle(entryId, actor)`; RUN's calls gained `actor`. **`SalaryAdvanceWindow.check(employeeId, date)`** reasons `NO_FILE`, `FILE_NOT_ACTIVE`, `HIRED_AFTER`, `MONTH_IN_PROCESS`, and `PENDING_MOVEMENT` added by HR-1 stage 4.
3. **The personnel gate** (BR-PRL-076) applies to ordinary and advance runs of every frequency and scheme (V338:Q11); `COMPLEMENTARIA`, `AGUINALDO`, `BONO14` outside.
4. **Menu:** "Proceso" (`payroll-process`) has five children: `payroll-hires`, `payroll-terminations`, `payroll-suspensions`, **`payroll-staff-control`** (HR-2's "Control de personal", ours, after "Suspensiones del IGSS"), `payroll`; HR declares them with `group: 'payroll'`, floor `payroll.read`, never editing `rail.ts`. Routes: `/nomina/personal/control` declared before `/nomina/personal/:kind` (`altas`, `bajas`, `suspensiones`). T-ASOC: **13** entries in `associates` (V338:Q15) and `loan-disbursements` in `treasury`.
5. **The demo person** `direccion@example.test`, `ADMIN` in `…0001` and `…0003` (T-UI U2), holds every association code in `…0003`; it never signs a release twice (§8).
6. **F3 before ASOC S1 stage 1** on UC-COA-005 and BR-COA-006 (queue 3, 4). **U4** calls `IncomeSection.of(code)` today; if it merges after S1 stage 1 it calls `IncomeSection.of(account)`.
7. **ASOC and ADR-0030** no longer say the company switch is left out: T-UI U2 builds it for every company. "T-BUD" (not a V338 list) replaced by T-FIN and T-UI U4.
8. **BR-PRL-073's absence adjustment** is computed by HR-2 (HR had left it "to confirm with T-PRL-RUN"; RUN lists no such change).
9. **The advance hold** (RUN-2) reads `PersonnelControl.roster(periodId, frequency)` at the cut: its `SUSPENSION_VIGENTE` exclusions (`SALARIO_FIJO` only, V338:Q11) and the included files whose projected termination is on or before the cut are `OMITIR`; the held Baja's days are paid by the month-end run up to the termination date (V338:Q10).
10. **A Baja's proration** (V338:Q10): a registered Baja is authorised only with the run's approval, so while the lines are computed the file is still `ACTIVO` with no termination date. HR-2's revision of UC-PRL-017 and 020 prorates such a file from the roster's projected termination (BR-PRL-019's arithmetic as built, fed the projected date); the authorisation then writes the same date to the file.
11. **The finiquito is benefits only** (V338:Q10): BR-PRL-082 drops V338's typed wages, incentive and productivity of the last days (the run pays them), and `payroll_settlement_draft` loses those three columns.
12. **RUN-1's lot entries no longer resolve `SALARIES_PAYABLE`** (the NOM credits the bank), so the role list a lot's NOM and PROV need drops it; only a legacy `CERRADA` run's payment still needs it.

## 8. Stated requirements

- **ASTRA's statements byte-identical (T-ASOC S1, V338:Q14).** Before S1 stage 1 reroutes the classifier, a golden of `…0001`'s balance sheet, income statement, results by dimension, business-line matrix, monthly results, budget income statement and sections (and U4's simulation, F2's "Todas las cuentas" if merged) is generated from main's code and committed to main in its own commit; S1 asserts it byte for byte after the reroute. A golden regenerated on the branch is refused at review.
- **What works in `…0003` with `CASH`, `SALARIES_PAYABLE` and `YEAR_RESULT` unset** (T-ASOC S1 "Taken provisionally", by module): payroll computes, but a run's approval and a lot's payment answer `PRL_SYSTEM_ACCOUNT_MISSING` until IGSS, IRTRA, ISR-withheld, commissions, advances, loans and association-fees roles are named (`PayrollRunEntry.kt:80-100`); treasury works (`BANK` mapped), card settlements answer `TRE_SYSTEM_ACCOUNT_MISSING`; budgets work (`result_section`); the monthly close works, the year close answers `PER_SYSTEM_ACCOUNT_MISSING` (`YEAR_RESULT`); cash sessions and the point of sale answer `SAL_SYSTEM_ACCOUNT_MISSING` (`CASH`); the association's own postings need no role.
- **`platform.api.xlsx` (T-ASOC S3, ADR-0030).** The writer is an **extraction** of `sales`' internal `StoreCreditXlsx`, `XlsxSheet` and `MoneyCell` (`backend/modules/sales/.../sal/StoreCreditXlsx.kt`, used by `StoreCreditBatchService.kt:296` and `StoreCreditLedgerService.kt:286`); `sales` is switched to it in the same stage, its bytes proved unchanged by UC-SAL-054's tests. **There is no server reader**: the store-credit return is read in the browser (`web/projects/ui/src/lib/xlsx.ts`, UC-SAL-055). The server reader is new code, a port of that reader's contract run on the same fixtures, because BR-ASO-025 ties the stored file's hash to the rows applied.
- **Two release signatures from two different people (BR-ASO-020).** The first is the `ASOC_RELEASE` round's `VALIDATE`, the second its `APPROVE`; the engine never gives one user both (BR-APR-002), however many seat codes the user holds (`ADMIN`, i.e. `admin3@` and `direccion@`, holds all three in the demo). TC-ASO-050: `admin3@` signs once and is refused the second; the demo story signs with `presidencia3@` and `tesoreriajd3@`.
- **Re-hiring a terminated person (T-PRL-HR HR-1).** Not possible in this build, as in V338 (ASTRA338 L38610-38612: the DPI and IGSS check reads every file, terminated included). Both unique indexes exclude only `ALTA_RETIRADA`, so a `BAJA` file keeps its CUI and IGSS number and a new Alta answers `PRL_HIRE_IDENTITY_TAKEN`. BR-PRL-072's wording was corrected to say so. A re-hire is a backlog item.

## 9. Irreversible steps (each needs the user's go when reached)

1. **The AWS demo's `…0003`**: the association's chart and seeds replace the demo tenant's chart; the AWS database must be re-seeded (no migration can turn ASTRA's chart into the association's in place).
2. **RUN-1's migration refuses in-flight runs** that a lot cannot take; the local demo leaves runs `CERRADA` (`scripts/demo-data.py`), the AWS database must be checked before deploying.
3. **Retired endpoints and `payroll.close`** (UC-PRL-006, 009, 049): the web and the demo script stop calling them in the same slices.
4. **HR-1's unique IGSS index** fails if the AWS data hold duplicate IGSS numbers: check first (the seeds hold none).
5. **RUN-1's `payroll_salary` unique-key change** (held cases' `SUELDO_ANTERIOR`) and **ASOC S1's `account.family` rewrite** (`SET EXPRESSION`): forward-only.
6. **BR-AUTH-005 superseded** by BR-AUTH-014 (T-UI U2).
7. **The local database reset** for seeds that skip `…0003`'s ASTRA rows.
8. **Push and release 0.338.0** wait for ASOC S6 and the whole `verify.sh --e2e`.

## 10. What still needs the user

Taken on the "go with your recommendations" authority, to confirm or reverse:
1. **A Baja in the first fortnight holds the leaver's advance** (contract 9, as V338): someone leaving by the 15th gets no fortnight advance, and all their days are paid by the month-end run, up to two weeks later than a stayer's first half. Paying the advance instead could leave a carried balance on someone who has left.
2. **The server XLSX reader** is new code (a port of the browser reader), not an extraction: no server reader exists to extract.
3. **Conflicts #44, #50, #55**: the new number series (`LOT`, `MOV`, `FI`, yearless `EM-`, and the association's yearless series) widen BR-NUM-002, a Confirmed rule, provisionally under V338:Q6.
4. **The switch starts fresh session limits** (8 h absolute from the switch), since the password is typed again (V338:Q12); BR-AUTH-008 is revised to count the switch's password among the checks outside sign-in.
5. **Re-hire refused** (as V338): a backlog item, not built.
6. **The AWS checks** of §9 items 2 and 4 before the first V338 deploy.
