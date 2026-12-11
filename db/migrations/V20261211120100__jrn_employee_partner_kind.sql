-- The employee as a partner kind (slice 14b stage 4, gap G-15; BR-COA-008 and BR-JRN-017 as revised, Draft). Owning module: ledger
-- (ledger.coa, ledger.jrn). Implements: UC-COA-004 (an account's `partnerKind` may be `EMPLOYEE`), UC-JRN-001 (a manual entry may name
-- an employee of the company, `ledger.api.PartnerDirectory` implemented by `partners` over its `employee`), UC-JRN-002 (the filter by
-- an employee), UC-JRN-004 (the reversal's partner).
--
-- Both checks are restated whole, each widened by `EMPLOYEE` only, as their first migrations said they would be ("`EMPLOYEE` (14b)
-- widens both together"):
--   - `account_partner_kind_ck`, from its only definition, `V20261207150000__coa_account_partner_kind` (live text):
--       -  partner_kind IS NULL OR (partner_kind IN ('CUSTOMER', 'SUPPLIER') AND role = 'POSTING')
--       +  partner_kind IS NULL OR (partner_kind IN ('CUSTOMER', 'SUPPLIER', 'EMPLOYEE') AND role = 'POSTING')
--   - `journal_entry_partner_ck`, from its only definition, `V20261207150200__jrn_entry_partner` (live text; the later
--     `V20261208170000__jrn_stock_opening_type` and `V20261209002500__jrn_stock_adjustment_type` name it in comments only):
--       -  OR (partner_kind IN ('CUSTOMER', 'SUPPLIER') AND partner_id IS NOT NULL AND origin IN ('MANUAL', 'REVERSAL'))
--       +  OR (partner_kind IN ('CUSTOMER', 'SUPPLIER', 'EMPLOYEE') AND partner_id IS NOT NULL AND origin IN ('MANUAL', 'REVERSAL'))
-- Each is dropped and added again `NOT VALID`, then validated, in Flyway's one transaction (the precedent of
-- `V20261210130000__coa_fuel_idp_role`): no other session sees the table without it. Every existing row passes, since each passed
-- the narrower check; validation reads the table without RLS, so no FORCE is lifted.
--
-- No function changes: the fourth block of `journal_entry_line_account_guard` compares a line's partner kind with its account's
-- and lists no kinds; `journal_entry_line_copy_entry`, `journal_entry_insert_guard` and `journal_entry_void_only` copy and compare
-- the two columns whatever their value. No foreign key to `employee`: the partner tables are `partners`', above `ledger`; the
-- application checks the partner under its lock (`PartnerDirectory.share`), and an employee is never deleted.

ALTER TABLE account DROP CONSTRAINT account_partner_kind_ck;
ALTER TABLE account ADD CONSTRAINT account_partner_kind_ck CHECK (
  partner_kind IS NULL OR (partner_kind IN ('CUSTOMER', 'SUPPLIER', 'EMPLOYEE') AND role = 'POSTING')
) NOT VALID;
ALTER TABLE account VALIDATE CONSTRAINT account_partner_kind_ck;

ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_partner_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_partner_ck CHECK (
  (partner_kind IS NULL AND partner_id IS NULL)
  OR (partner_kind IN ('CUSTOMER', 'SUPPLIER', 'EMPLOYEE') AND partner_id IS NOT NULL AND origin IN ('MANUAL', 'REVERSAL'))
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_partner_ck;
