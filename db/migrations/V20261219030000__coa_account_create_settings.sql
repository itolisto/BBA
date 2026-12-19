-- The control settings and the default dimensions a posting sub-account may carry from its creation, saved with the account in
-- one INSERT so the row is born whole at version 1 (UC-COA-005 A4). Owning module: ledger (ledger.coa). Implements: BR-COA-006
-- (the company's own account is created by this one path), BR-COA-004 (the three "Exigir" flags, set at creation as well as
-- later; the service needs `account.update` for them, as UC-COA-004 does), BR-DIM-002 (the three defaults).
--
-- 1. One column grant. The columns exist since V20261113120400__coa_account and V20261120170100__coa_account_default_dimensions;
--    only the INSERT grant on them is new (the UPDATE grants stay). No journal, period or posting-date object is touched.
--
-- The database's second line is unchanged: `account_settings_ck`, as V20261120170100 restates it, still refuses a flag or a
-- default on a grouping account, and the composite foreign keys still refuse a default that is not a value of its kind in the
-- same tenant. That a default is an ACTIVE value is the service's check (UC-COA-005 step 7, as UC-COA-004's), not the
-- database's. `budgetable` and `partner_kind` stay UPDATE-only (UC-COA-004).

-- 1 ---------------------------------------------------------------------------------------------------------------
GRANT INSERT (require_cost_center, require_business_line, require_project,
              default_cost_center_id, default_business_line_id, default_project_id) ON account TO bba_app;
