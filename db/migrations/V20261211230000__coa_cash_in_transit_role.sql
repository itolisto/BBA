-- The system role of the cash deposits in transit (slice 14e, 2026-12-11; gap G-06; A3, a-46 a, provisional). Owning module: ledger.
-- Implements: UC-COA-006 (the list, twenty-nine roles), UC-COA-007 (setting it), UC-POS-004 as revised (a session's deposit debits the
-- account the role names, BR-POS-015), UC-POS-021 (its confirmation credits it), UC-TRE-007 as revised (the role's account is closed to a
-- bank movement's other side by the existing role clause, BR-TRE-005 as reworded: conflict #19, decided under the user's standing
-- decision of 2026-12-11); BR-COA-007 (the role list; one role per account).
--
-- CASH_IN_TRANSIT names V41's 111020115 "Depósitos en tránsito" in the demo seed (070), beside the banks under 111, so cash sent to the
-- bank is still cash (the cash-flow statement and the boards count every posting account under 111: no flow, no figure moves).
--
-- system_account_role_ck of V20261211160000__coa_advances_role (slice 14c-1, the live text on main at 0.200.19, 433d9ad3, found with
-- grep -lE "CONSTRAINT system_account_role_ck" db/migrations/*.sql | sort | tail -1: twenty-eight roles, ADVANCES, the five tax roles,
-- SUPPLIERS_FOREIGN, ASSET_WRITE_OFF, INVENTORY_ADJUSTMENT, ASSET_SALE_REVENUE, ASSET_SALE_COST, FUEL_IDP, CASH_SHORTAGE_RECEIVABLE and
-- CASH_OVERAGE kept) widened, nothing else: CASH_IN_TRANSIT joins the list. A role never set has no row, so no existing row changes
-- and every company starts with it unnamed (a deposit then answers SAL_SYSTEM_ACCOUNT_MISSING). The guards of system_account
-- (BR-COA-007), system_account_bank_guard (BR-TRE-007) and system_account_item_guard (BR-INV-015) apply to it as to every role other
-- than BANK. bank_movement_guard refuses at insert a bank movement's other side that any role names, so no treasury change is needed.
--
-- The table holds a handful of rows per tenant; the ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. The check is
-- added NOT VALID and validated (every existing row passes); validation reads the table without RLS, so no FORCE is lifted.
-- A branch that adds a role after this one restates the check from this file (numbered at the merge after main's latest migration).

ALTER TABLE system_account DROP CONSTRAINT system_account_role_ck;
ALTER TABLE system_account ADD CONSTRAINT system_account_role_ck CHECK (role IN (
  'CASH', 'BANK', 'RECEIVABLES', 'VAT_CREDIT', 'INVENTORY', 'SUPPLIERS', 'SUPPLIERS_FOREIGN', 'VAT_DEBIT', 'SALES', 'SALES_RETURNS',
  'COST_OF_SALES', 'CASH_DIFFERENCE', 'CARD_RECEIVABLES', 'CARD_FEES', 'ISR_WITHHELD', 'ASSET_WRITE_OFF',
  'INVENTORY_ADJUSTMENT', 'ASSET_SALE_REVENUE', 'ASSET_SALE_COST', 'FUEL_IDP', 'CASH_SHORTAGE_RECEIVABLE', 'CASH_OVERAGE',
  'ISR_PAYABLE', 'ISR_ANNUAL_PAYABLE', 'ISR_PREPAYMENT', 'ISO_PAYABLE', 'VAT_SPECIAL_WITHHELD', 'ADVANCES', 'CASH_IN_TRANSIT'))
  NOT VALID;
ALTER TABLE system_account VALIDATE CONSTRAINT system_account_role_ck;
