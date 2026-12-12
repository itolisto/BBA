-- Parity sprint, registration of the remaining V231 codes (written 2026-12-11). Owning module: ledger (the journal and the roles), with the
-- approval engine's subject checks and inventory's stock-movement checks restated beside them: one migration, so that no lane
-- restates these whole constraints again. Implements: nothing by itself (no table, no row, no behaviour); it only widens closed
-- lists, for BR-COA-007 (the role list), BR-NUM-001 (entry types), BR-JRN-014 (documents), BR-APR-001 (subjects), BR-INV-001
-- (stock kinds); UC-COA-006, UC-JRN-001, UC-APR-001 and UC-INV-007 are the use cases whose lists widen. It adds no Kotlin enum value: a code is usable once its lane's own migration, enum and guards exist.
--
-- RULE: the lanes of the parity sprint NEVER restate the objects below. A lane that needs a code missing here stops and reports it.
-- A later migration of a lane adds its guards, tables and agreements, not these constraints. A migration that restates one of them
-- after this file copies this file's text (found with grep -lE "CONSTRAINT <name>" db/migrations/*.sql | sort | tail -1).
--
-- Every object is restated whole from main's newest definition at 0.200.21 (828fd1cd), each value kept and the new ones added:
--   journal_entry_type_check            V20261209002100__jrn_asset_write_off_type
--   journal_entry_origin_check          V20261208170000__jrn_stock_opening_type
--   journal_entry_origin_type_ck        V20261211200200__jrn_advance_refund_type
--   journal_entry_document_ck           V20261211230300__jrn_deposit_confirmation_type
--   system_account_role_ck              V20261211230000__coa_cash_in_transit_role
--   approval_round_subject_type_ck      V20261210100400__apr_sat_payment_subject
--   approval_round_step_count_ck        V20261210100400__apr_sat_payment_subject
--   approval_subject_steps()            V20261210100400__apr_sat_payment_subject (CREATE OR REPLACE: its grant is kept)
--   stock_movement_kind_ck, _kind_direction_ck, _document_type_ck, _document_kind_ck   V20261209002800__inv_stock_adjustment
-- bank_statement_line_claim_document_type_ck and bank_reference_document_kind_ck are NOT restated: no remaining list adds a code
-- to either (their newest text, V20261211230200 and V20261211200100, stands).
-- Each constraint keeps its source's form (NOT VALID, then VALIDATE). Every existing row passes the wider check; validation reads
-- the tables without RLS, so no FORCE is lifted. journal_entry and stock_movement hold every tenant's rows: each ALTER takes an
-- ACCESS EXCLUSIVE lock until the migration commits.
--
-- Codes added, with their slice (the list that names them); REGISTERED-CODES.md of the sprint plan holds the same table.
--
-- journal_entry_type_check:
--   CI  (22, G-02: the year-end closing entry)          PL  (20d: a payroll run's entry)
-- journal_entry_origin_check:
--   LEDGER (22)                                         PAYROLL (20d)
-- journal_entry_origin_type_ck:
--   SALES + AJ (15c: the customer regularisation note, sharing the AJ series with manual and inventory adjustments)
--   PURCHASING + AJ (14d-2: the supplier regularisation note)
--   LEDGER + CI (22)                                    PAYROLL + PL, EG (20d)
-- journal_entry_document_ck (origin / type / document type / purposes):
--   SALES / AJ / CUSTOMER_NOTE / MAIN (15c)             SALES / VE / SALE_NOTE / MAIN, COST (15d: NCV and NDV)
--   PURCHASING / CO / EXPENSE_REPORT / MAIN (14c-2)     PURCHASING / CO / SUPPLIER_CREDIT_NOTE / MAIN (14d-1)
--   PURCHASING / AJ / SUPPLIER_REGULARISATION / MAIN (14d-2)
--   PURCHASING / CO / IMPORT_DUCA, IMPORT_FILE / MAIN (16c, 16d: the DUCA and the file's close, decision 2)
--   PAYROLL / PL / PAYROLL_RUN / MAIN (20d)
--   PAYROLL / EG / PAYROLL_PAYMENT, PAYROLL_CONTRIBUTION_PAYMENT / MAIN (20d, 20e, 20g: all three branches in 20d's one rewrite)
--   LEDGER / CI / YEAR_CLOSE / MAIN (22)
-- system_account_role_ck (20 roles added, 49 in all; each role's provisional account is a comment only, no system_account row is written, and a
-- role no company has named has no row):
--   SUPPLIER_DEBIT_BALANCES (14d-1)   new provisional 112040112 "Saldos a favor con proveedores"
--   DUCA_PAYABLE (16c)                211020208, provisional
--   YEAR_RESULT (22)                  V41's 311040101, named by c-56 a
--   CUSTOMER_ADVANCES (14f's role, named by 15d: an NCV on an advance debits it)   new provisional 211020111
--   20d, the sixteen payroll roles (decision 6, a-71 a):
--     PAYROLL_SALARIES 612010101, PAYROLL_SEVERANCE 612010103, PAYROLL_VACATION 612010104, PAYROLL_AGUINALDO 612010105,
--     PAYROLL_BONO14 612010106, PAYROLL_INCENTIVE_BONUS 612010107, PAYROLL_EMPLOYER_CONTRIBUTIONS 612010108,
--     SALARIES_PAYABLE 211030101, IGSS_EMPLOYEE_PAYABLE 211020103, IGSS_EMPLOYER_PAYABLE 211020104,
--     IRTRA_PAYABLE 211020112 (a new provisional "Cuota IRTRA por pagar"), ISR_SALARIES_WITHHELD 211020203,
--     PROVISION_AGUINALDO 231010201, PROVISION_BONO14 231010202, PROVISION_SEVERANCE 231010203, PROVISION_VACATION 231010204
-- approval_round_subject_type_ck, approval_round_step_count_ck, approval_subject_steps() (8 subjects, each one step, as its list
-- states; approval_subject_steps answers 1 for each):
--   CUSTOMER_NOTE (15c)   SALE_NOTE (15d)   EXPENSE_REPORT (14c-2)   SUPPLIER_REGULARISATION (14d-2)
--   THIRD_PARTY (14b-2: named by 14-rest's "Touches the serial core" and ADR-0017 amendment 9, accepted under the standing decision)
--   IMPORT_CLOSE (16d)   PAYROLL (20d)   YEAR_CLOSE (22)
--   None of them is added to approval_round_withdrawn_ck: 15c and 15d name a withdrawal, which restates that check and the engine's
--   step guards in their lane.
-- stock_movement_kind_ck (7 kinds):
--   DEVOLUCION_VENTA (in), ANULACION_DEVOLUCION_VENTA (out) with document type SALE_NOTE (15d)
--   DEVOLUCION_COMPRA (out), ANULACION_DEVOLUCION_COMPRA (in) with document type SUPPLIER_CREDIT_NOTE (14d-1)
--   IMPORTACION (in) with document type IMPORT_FILE (16d)
--   COSTO_POSTERIOR, ANULACION_COSTO_POSTERIOR with the existing document type SUPPLIER_INVOICE (16e: value-only movements, no
--   quantity, so neither is in the "brings stock in" list of stock_movement_kind_direction_ck)
-- stock_movement_kind_direction_ck: DEVOLUCION_VENTA, ANULACION_DEVOLUCION_COMPRA and IMPORTACION join the kinds that bring stock in.
-- stock_movement_document_type_ck: SALE_NOTE, SUPPLIER_CREDIT_NOTE, IMPORT_FILE.
-- stock_movement_document_kind_ck: each new document type names its kinds as above; SUPPLIER_INVOICE gains the two late-cost kinds.
--   stock_movement_direction_ck and stock_movement_value_side_ck (one quantity above 0; a value needs its quantity) are NOT touched:
--   16e alone changes them, and until it does a late-cost row is refused by them.
-- Not registered here: 14f's other role VAT_WITHHELD_RECEIVED (112020106; no list of this migration names it), the payment-line
-- kinds of supplier_payment_line_kind_ck (each kind comes with its shape, in the one purchasing lane), a withdrawal for the two new
-- notes, the claim and bank-reference kinds (no remaining list adds one).
--
-- 14f COLLISION: 14f is built apart and restates system_account_role_ck too. Whichever merges second restates from main's newest
-- text, which must hold this file's roles; a 14f migration that restates from older text drops them, and this file, if it sorts after
-- a 14f role migration, must be rebuilt from that text (CUSTOMER_ADVANCES is already here, VAT_WITHHELD_RECEIVED is not).
--
-- TRADE-OFF: a code is admitted before its guards exist. The journal documents above have no agreement trigger, no table and no
-- Kotlin enum until their lane lands, so until then only direct SQL by the owner or a lane's own code could write them; the
-- application cannot name a code it has no enum value for. stock_movement_document_kind_ck starts with "document_type IS NULL OR",
-- so a document-less kind such as IMPORTACION passes it; stock_movement_apply (V20261208170100) treats the new kinds by its generic
-- branches (an inflow kind takes its value_in, an outflow kind the average-cost exit), and each lane adds the guard of its own kind.

-- journal_entry_type_check ------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_type_check;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_type_check
  CHECK (type IN ('DI', 'AJ', 'AP', 'RV', 'IN', 'EG', 'TB', 'CO', 'VE', 'DEP', 'BAJ', 'CI', 'PL')) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_type_check;

-- journal_entry_origin_check ----------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_check;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_check
  CHECK (origin IN ('MANUAL', 'REVERSAL', 'TREASURY', 'PURCHASING', 'SALES', 'ASSETS', 'INVENTORY', 'LEDGER', 'PAYROLL')) NOT VALID;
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
  -- Registered here, from the lists of the parity sprint (see the header):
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
  OR (origin = 'PAYROLL' AND type = 'EG' AND document_type IN ('PAYROLL_PAYMENT', 'PAYROLL_CONTRIBUTION_PAYMENT')
      AND document_id IS NOT NULL AND document_purpose = 'MAIN')
  OR (origin = 'LEDGER' AND type = 'CI' AND document_type = 'YEAR_CLOSE' AND document_id IS NOT NULL
      AND document_purpose = 'MAIN')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;

-- system_account_role_ck --------------------------------------------------------------------------------------------------------
ALTER TABLE system_account DROP CONSTRAINT system_account_role_ck;
ALTER TABLE system_account ADD CONSTRAINT system_account_role_ck CHECK (role IN (
  'CASH', 'BANK', 'RECEIVABLES', 'VAT_CREDIT', 'INVENTORY', 'SUPPLIERS', 'SUPPLIERS_FOREIGN', 'VAT_DEBIT', 'SALES', 'SALES_RETURNS',
  'COST_OF_SALES', 'CASH_DIFFERENCE', 'CARD_RECEIVABLES', 'CARD_FEES', 'ISR_WITHHELD', 'ASSET_WRITE_OFF',
  'INVENTORY_ADJUSTMENT', 'ASSET_SALE_REVENUE', 'ASSET_SALE_COST', 'FUEL_IDP', 'CASH_SHORTAGE_RECEIVABLE', 'CASH_OVERAGE',
  'ISR_PAYABLE', 'ISR_ANNUAL_PAYABLE', 'ISR_PREPAYMENT', 'ISO_PAYABLE', 'VAT_SPECIAL_WITHHELD', 'ADVANCES', 'CASH_IN_TRANSIT',
  -- Registered here (see the header for each role's provisional account):
  'SUPPLIER_DEBIT_BALANCES', 'DUCA_PAYABLE', 'YEAR_RESULT', 'CUSTOMER_ADVANCES',
  'PAYROLL_SALARIES', 'PAYROLL_SEVERANCE', 'PAYROLL_VACATION', 'PAYROLL_AGUINALDO', 'PAYROLL_BONO14', 'PAYROLL_INCENTIVE_BONUS',
  'PAYROLL_EMPLOYER_CONTRIBUTIONS', 'SALARIES_PAYABLE', 'IGSS_EMPLOYEE_PAYABLE', 'IGSS_EMPLOYER_PAYABLE', 'IRTRA_PAYABLE',
  'ISR_SALARIES_WITHHELD', 'PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE', 'PROVISION_VACATION'))
  NOT VALID;
ALTER TABLE system_account VALIDATE CONSTRAINT system_account_role_ck;

-- approval_round_subject_type_ck, approval_round_step_count_ck, approval_subject_steps() ----------------------------------------
ALTER TABLE approval_round DROP CONSTRAINT approval_round_subject_type_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_subject_type_ck
  CHECK (subject_type IN ('SUPPLIER', 'STOCK_TRANSFER', 'PURCHASE_ORDER', 'PAYMENT', 'CUSTOMER', 'SUPPLIER_INVOICE',
                          'PURCHASE_ORDER_REVISION', 'PERIOD_REOPEN', 'FIXED_ASSET_MOVEMENT', 'BUDGET', 'STOCK_ADJUSTMENT',
                          'SAT_PAYMENT',
                          'CUSTOMER_NOTE', 'SALE_NOTE', 'EXPENSE_REPORT', 'SUPPLIER_REGULARISATION', 'THIRD_PARTY', 'IMPORT_CLOSE',
                          'PAYROLL', 'YEAR_CLOSE')) NOT VALID;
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
  OR (subject_type = 'YEAR_CLOSE' AND step_count = 1)) NOT VALID;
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
                           WHEN 'PAYROLL' THEN 1 WHEN 'YEAR_CLOSE' THEN 1 END
$$;

-- stock_movement ----------------------------------------------------------------------------------------------------------------
ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_kind_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_kind_ck
  CHECK (kind IN ('APERTURA', 'TRASPASO_SALIDA', 'TRASPASO_ENTRADA', 'COMPRA', 'ANULACION_COMPRA', 'VENTA', 'ANULACION_VENTA',
                  'ANULACION_APERTURA', 'AJUSTE_ENTRADA', 'AJUSTE_SALIDA',
                  'DEVOLUCION_VENTA', 'ANULACION_DEVOLUCION_VENTA', 'DEVOLUCION_COMPRA', 'ANULACION_DEVOLUCION_COMPRA',
                  'IMPORTACION', 'COSTO_POSTERIOR', 'ANULACION_COSTO_POSTERIOR')) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_kind_ck;

-- Which kinds bring stock in (V20261209002800's list with DEVOLUCION_VENTA, ANULACION_DEVOLUCION_COMPRA and IMPORTACION). The two
-- late-cost kinds have no quantity, so neither is in the list.
ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_kind_direction_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_kind_direction_ck
  CHECK ((kind IN ('APERTURA', 'TRASPASO_ENTRADA', 'COMPRA', 'ANULACION_VENTA', 'AJUSTE_ENTRADA', 'DEVOLUCION_VENTA',
                   'ANULACION_DEVOLUCION_COMPRA', 'IMPORTACION')) = (quantity_in > 0)) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_kind_direction_ck;

ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_document_type_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_document_type_ck
  CHECK (document_type IN ('STOCK_TRANSFER', 'SUPPLIER_INVOICE', 'SALE', 'STOCK_OPENING', 'STOCK_ADJUSTMENT', 'SALE_NOTE',
                           'SUPPLIER_CREDIT_NOTE', 'IMPORT_FILE')) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_document_type_ck;

-- Each document type names its own kinds.
ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_document_kind_ck;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_document_kind_ck CHECK (
  document_type IS NULL
  OR (document_type = 'STOCK_TRANSFER' AND kind IN ('TRASPASO_SALIDA', 'TRASPASO_ENTRADA'))
  OR (document_type = 'SUPPLIER_INVOICE' AND kind IN ('COMPRA', 'ANULACION_COMPRA', 'COSTO_POSTERIOR', 'ANULACION_COSTO_POSTERIOR'))
  OR (document_type = 'SALE' AND kind IN ('VENTA', 'ANULACION_VENTA'))
  OR (document_type = 'STOCK_OPENING' AND kind IN ('APERTURA', 'ANULACION_APERTURA'))
  OR (document_type = 'STOCK_ADJUSTMENT' AND kind IN ('AJUSTE_ENTRADA', 'AJUSTE_SALIDA'))
  OR (document_type = 'SALE_NOTE' AND kind IN ('DEVOLUCION_VENTA', 'ANULACION_DEVOLUCION_VENTA'))
  OR (document_type = 'SUPPLIER_CREDIT_NOTE' AND kind IN ('DEVOLUCION_COMPRA', 'ANULACION_DEVOLUCION_COMPRA'))
  OR (document_type = 'IMPORT_FILE' AND kind = 'IMPORTACION')
) NOT VALID;
ALTER TABLE stock_movement VALIDATE CONSTRAINT stock_movement_document_kind_ck;
