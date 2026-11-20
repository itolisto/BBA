-- An account's default cost centre, business line and project, which the entry screen gives a new line on the account
-- (BR-DIM-002; UC-COA-004, UC-COA-002..003 answer them). Owning module: ledger. Implements: BR-DIM-002 (a value an account
-- names as its default is not deleted: the foreign keys refuse it, UC-DIM-004 E3), BR-COA-004 (the defaults, like the other
-- settings, only on a posting account).
--
-- 1. Three nullable columns, each a composite foreign key to its kind's table (migration dim_dimension_values), so a default
--    is a value of the right kind in the same tenant. Adding a nullable column without a default rewrites nothing.
-- 2. One partial index per column, for its foreign key (a delete of the value looks up the accounts that name it) and for
--    UC-DIM-004's check: a handful of accounts name a value, out of a few hundred.
-- 3. The settings check grows the three columns: a grouping account names no default.

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE account
  ADD COLUMN default_cost_center_id uuid,
  ADD COLUMN default_business_line_id uuid,
  ADD COLUMN default_project_id uuid;

ALTER TABLE account
  ADD CONSTRAINT account_default_cost_center_fk FOREIGN KEY (tenant_id, default_cost_center_id)
    REFERENCES cost_center (tenant_id, id),
  ADD CONSTRAINT account_default_business_line_fk FOREIGN KEY (tenant_id, default_business_line_id)
    REFERENCES business_line (tenant_id, id),
  ADD CONSTRAINT account_default_project_fk FOREIGN KEY (tenant_id, default_project_id)
    REFERENCES project (tenant_id, id);

-- 2 ---------------------------------------------------------------------------------------------------------------
CREATE INDEX account_default_cost_center_idx ON account (tenant_id, default_cost_center_id)
  WHERE default_cost_center_id IS NOT NULL;
CREATE INDEX account_default_business_line_idx ON account (tenant_id, default_business_line_id)
  WHERE default_business_line_id IS NOT NULL;
CREATE INDEX account_default_project_idx ON account (tenant_id, default_project_id)
  WHERE default_project_id IS NOT NULL;

-- 3 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE account DROP CONSTRAINT account_settings_ck;
ALTER TABLE account ADD CONSTRAINT account_settings_ck CHECK (
  role = 'POSTING' OR NOT (budgetable OR require_cost_center OR require_business_line OR require_project
                           OR default_cost_center_id IS NOT NULL OR default_business_line_id IS NOT NULL
                           OR default_project_id IS NOT NULL)
);

GRANT UPDATE (default_cost_center_id, default_business_line_id, default_project_id) ON account TO bba_app;
