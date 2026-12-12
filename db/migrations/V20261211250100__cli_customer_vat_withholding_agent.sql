-- A customer designated by SAT as an IVA withholding agent (slice 14f, 2026-12-11; gap G-40; a-39 a, c-88 b). Owning module: partners
-- (partners.cli). Implements: UC-CLI-001..004 as revised (the mark shown, set and changed), BR-CLI-017 (a mark set by customer.update,
-- audited, not a sensitive change: BR-CLI-004 unchanged), read by sales at a receipt that discounts the IVA a customer withholds
-- (BR-SAL-035: only from an agent, checked when the receipt is inserted, receipt_insert_check of V20261211250200).
--
-- customer_guard (V20261124120100) is read, not replaced: it freezes nothing by name, and a change during review is recorded in the
-- round first as any other column's (BR-APR-002). Every existing customer is not an agent (the default); the ALTER with a constant
-- default rewrites no row. No index: nothing lists customers by the mark.

ALTER TABLE customer ADD COLUMN vat_withholding_agent boolean NOT NULL DEFAULT false;

GRANT INSERT (vat_withholding_agent), UPDATE (vat_withholding_agent) ON customer TO bba_app;
