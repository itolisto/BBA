-- The accounts a company adds below the official chart. Owning module: ledger (ledger.coa).
-- Implements: UC-COA-005; BR-COA-006 (a sub-account extends an active grouping account by one level, is no account's code nor the
-- beginning of one, receives postings at level 6 and groups at levels 2 to 5, and is marked as the company's own).
--
-- 1. `origin`: `OFFICIAL` for the catalogue's accounts, `COMPANY` for those a company adds. Every row today is the catalogue's (loaded
--    by the seed or a test fixture), so the column is added as `OFFICIAL`; its default then becomes `COMPANY`. The application may
--    name only the columns granted in 4, so every account it creates is the company's own and it can never create an official one;
--    the seed and the fixtures, which load the catalogue as the owner, name `OFFICIAL`.
-- 2. Names: no spaces at the ends and no control character (U+0001-U+001F, U+007F-U+009F, written as a range so the check does not
--    depend on the database's locale), as the API refuses (`JsonBody.string(singleLine = true)`). Every name of the catalogue passes.
-- 3. BR-COA-006 as a last line behind the service's checks (UC-COA-005 steps 6 and 7): a check for the role of a company account
--    (posting exactly at level 6), and a trigger for what a check cannot see because it reads other rows: the parent is an active
--    grouping account, the code is the parent's followed by the digits of the next level, and no account's code begins with it.
--    The exact code is the unique index's (`account_tenant_code_uq`), which also decides between two creations at once.
-- 4. Grants: INSERT on the columns a creation names. The others take their defaults: status `ACTIVE`, currency `GTQ`, the four
--    settings off, no source columns, `origin` `COMPANY`, version 1; `id` from `uuidv7()`.
--
-- The family counts of UC-COA-001 stay a COUNT (the decision V20261113120400 asked to take again when accounts could be created;
-- db/CLAUDE.md "Counters"): not money and no free filters (rules 1 and 2), about 0.13 ms at 118 000 rows (V20261113120400's plans),
-- far under 20% of the 60 ms budget and under 5 ms (rules 3 and 4), so rule 5: aggregate. Accounts are created by hand, a few a
-- month, and a tenant's chart stays in the hundreds of rows.
--
-- Flyway runs the file in one transaction; the first statement's exclusive lock on account is held until it commits (postings read
-- their accounts FOR SHARE, so they wait). The table holds a few hundred rows per tenant.

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE account ADD COLUMN origin text NOT NULL DEFAULT 'OFFICIAL' CHECK (origin IN ('OFFICIAL', 'COMPANY'));
ALTER TABLE account ALTER COLUMN origin SET DEFAULT 'COMPANY';

-- 2 ---------------------------------------------------------------------------------------------------------------
-- One statement: the exclusive lock of 1 is held until the migration commits, so a NOT VALID step would buy nothing.
ALTER TABLE account ADD CONSTRAINT account_name_ck CHECK (btrim(name) = name AND name !~ '[\x01-\x1f\x7f-\x9f]');

-- 3 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE account ADD CONSTRAINT account_company_role_ck CHECK (origin = 'OFFICIAL' OR (role = 'POSTING') = (length(code) = 9));

CREATE FUNCTION account_company_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  parent public.account%ROWTYPE;
  next_length integer;
BEGIN
  IF NEW.origin = 'OFFICIAL' THEN
    RETURN NEW;
  END IF;
  -- Locked shared, so the parent cannot change its status between this check and the insert's commit.
  SELECT * INTO parent FROM public.account WHERE tenant_id = NEW.tenant_id AND id = NEW.parent_id FOR SHARE;
  IF NOT FOUND OR parent.role <> 'GROUP' OR parent.status <> 'ACTIVE' THEN
    RAISE EXCEPTION 'account %: a company account hangs from an active grouping account', NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  -- The code lengths of the six levels are 1, 2, 3, 5, 7 and 9 (BR-COA-001); a level-6 parent has no next one.
  next_length := CASE length(parent.code) WHEN 1 THEN 2 WHEN 2 THEN 3 WHEN 3 THEN 5 WHEN 5 THEN 7 WHEN 7 THEN 9 END;
  IF left(NEW.code, length(parent.code)) <> parent.code OR length(NEW.code) IS DISTINCT FROM next_length THEN
    RAISE EXCEPTION 'account %: the code is its parent''s followed by the digits of the next level', NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  -- An account below the new code would get a parent other than the account its code begins with (UC-COA-002, TC-COA-002-05).
  IF EXISTS (
    SELECT 1 FROM public.account a
    WHERE a.tenant_id = NEW.tenant_id AND a.code <> NEW.code AND left(a.code, length(NEW.code)) = NEW.code
  ) THEN
    RAISE EXCEPTION 'account %: an account''s code already begins with it', NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER account_company_guard_tg
  BEFORE INSERT ON account
  FOR EACH ROW EXECUTE FUNCTION account_company_guard();

-- 4 ---------------------------------------------------------------------------------------------------------------
GRANT INSERT (tenant_id, code, name, parent_id, role, created_at, created_by, updated_at, updated_by) ON account TO bba_app;

-- Plans (db/CLAUDE.md, "Indexes"), EXPLAIN (ANALYZE, BUFFERS) as bba_app with the tenant bound, local demo data (364 accounts per
-- tenant), by db-reviewer, 2026-11-20:
--   UC-COA-005 step 7, the account whose code is the new one or begins with it (`AccountRepository.firstCodeFrom`):
--     Limit -> Index Only Scan using account_tenant_code_uq, Index Cond (tenant_id = $1), Filter (left(code, n) = $code);
--     0.02 to 0.05 ms when found, about 0.09 ms (146 buffers, the whole tenant) when not.
--   The trigger's EXISTS: a sequential read of the table's 728 rows, 0.19 ms.
-- Both run a few times a month on a chart of hundreds of rows per tenant: no index of their own is justified.
