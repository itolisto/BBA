-- The number of journal lines of each account in each accounting period, kept beside its debits and credits. Owning module: ledger.
-- Implements: UC-COA-002 and UC-COA-003 (`lineCount`: the account's lines in any state, the prototype's "Partidas registradas",
-- L11672); db/CLAUDE.md "Counters"; register db/COUNTERS.md, C-002.
--
-- Why stored (db/CLAUDE.md, "Counters", rule 3): every account of a page of the chart carries its count. Counted from the lines, a
-- page of 200 accounts reads every line of those accounts: a p95 of 65 ms at three years of a busy tenant (JournalIndexPlanTest,
-- 720 000 lines, 2026-11-20), more than the whole 60 ms budget. Summed from the stored counts it is 0.7 ms. The counter adds no row
-- and no lock: it lives in the balance row that every posting already updates, in the statement that already updates it.
--
-- 1. The column. 2. Its value for the lines already written (local and test stacks; there is no production yet): FORCE is lifted on
--    the two tables for this statement and restored before the migration ends, as V20261119100000 did, because a migration cannot
--    list the tenants under forced RLS (db/CLAUDE.md). 3. The trigger function adds the statement's count of lines like its debits
--    and credits. 4. The drift check compares the count too; its result gains two columns, so it is dropped and created again, with
--    its grant.
--
-- Flyway runs the file in one transaction. Its first statement takes the exclusive lock on both tables in the order a posting takes
-- them (the lines, then the balances their trigger writes), so it cannot deadlock with a posting in flight: that posting commits
-- first and the backfill counts its lines, and every later posting waits until the migration commits and then runs the new function.

LOCK TABLE journal_entry_line, account_period_balance IN ACCESS EXCLUSIVE MODE;

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE account_period_balance ADD COLUMN line_count bigint NOT NULL DEFAULT 0 CHECK (line_count >= 0);

-- 2 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry_line NO FORCE ROW LEVEL SECURITY;
ALTER TABLE account_period_balance NO FORCE ROW LEVEL SECURITY;
UPDATE account_period_balance b
SET line_count = l.lines
FROM (
  SELECT tenant_id, period_id, account_id, count(*) AS lines
  FROM journal_entry_line
  GROUP BY tenant_id, period_id, account_id
) l
WHERE b.tenant_id = l.tenant_id AND b.period_id = l.period_id AND b.account_id = l.account_id;
ALTER TABLE account_period_balance FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry_line FORCE ROW LEVEL SECURITY;

-- 3 ---------------------------------------------------------------------------------------------------------------
-- The definition of V20261119100000 with the count added; SECURITY DEFINER and the search path are restated, since CREATE OR REPLACE
-- replaces them too. The grants (none: PUBLIC revoked) are kept.
CREATE OR REPLACE FUNCTION account_period_balance_add() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  INSERT INTO public.account_period_balance (tenant_id, period_id, account_id, debit, credit, line_count)
  SELECT tenant_id, period_id, account_id, sum(debit), sum(credit), count(*)
  FROM new_lines
  GROUP BY tenant_id, period_id, account_id
  -- A fixed order: every writer locks the balance rows of an entry account by account.
  ORDER BY tenant_id, account_id, period_id
  ON CONFLICT (tenant_id, period_id, account_id) DO UPDATE
    SET debit = public.account_period_balance.debit + EXCLUDED.debit,
        credit = public.account_period_balance.credit + EXCLUDED.credit,
        line_count = public.account_period_balance.line_count + EXCLUDED.line_count;
  RETURN NULL;
END
$$;

-- 4 ---------------------------------------------------------------------------------------------------------------
-- The rows of the bound tenant whose stored debits, credits or count of lines differ from their lines, either way. Empty when all is
-- well. Read only. Its callers read only how many rows it returns.
DROP FUNCTION account_period_balance_drift();

CREATE FUNCTION account_period_balance_drift()
RETURNS TABLE (
  period_id uuid, account_id uuid,
  stored_debit bigint, stored_credit bigint, stored_lines bigint,
  lines_debit bigint, lines_credit bigint, lines_count bigint
)
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH lines AS (
    SELECT l.period_id, l.account_id, sum(l.debit)::bigint AS debit, sum(l.credit)::bigint AS credit, count(*) AS lines
    FROM public.journal_entry_line l
    WHERE l.tenant_id = public.app_current_tenant()
    GROUP BY l.period_id, l.account_id
  ), stored AS (
    SELECT b.period_id, b.account_id, b.debit, b.credit, b.line_count
    FROM public.account_period_balance b
    WHERE b.tenant_id = public.app_current_tenant()
  )
  SELECT coalesce(s.period_id, l.period_id), coalesce(s.account_id, l.account_id),
         coalesce(s.debit, 0), coalesce(s.credit, 0), coalesce(s.line_count, 0),
         coalesce(l.debit, 0), coalesce(l.credit, 0), coalesce(l.lines, 0)
  FROM stored s FULL JOIN lines l ON l.period_id = s.period_id AND l.account_id = s.account_id
  WHERE coalesce(s.debit, 0) <> coalesce(l.debit, 0)
     OR coalesce(s.credit, 0) <> coalesce(l.credit, 0)
     OR coalesce(s.line_count, 0) <> coalesce(l.lines, 0)
$$;

GRANT EXECUTE ON FUNCTION account_period_balance_drift() TO bba_app;
