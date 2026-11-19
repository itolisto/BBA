-- The debits and credits of each account in each accounting period, kept as the journal is written. Owning module: ledger.
-- Implements: db/CLAUDE.md "Counters", rule 1 (exact money figures are stored; user decision 2026-11-18), for UC-FIN-001 and
-- UC-FIN-004..006 (trial balance and statements read a few hundred of these rows instead of summing the lines).
-- Register: db/COUNTERS.md, C-001.
--
-- Nobody writes this table directly: the application role has SELECT only. A statement-level trigger on the lines adds each
-- statement's lines to it, grouped by account and period and taken in account order, so two postings that share accounts
-- lock the balance rows in the same order and cannot deadlock (a row trigger would lock them in line order). Lines are
-- append-only, so a balance only ever grows; a void adds its reversal's lines like any other entry.
-- The trigger function is SECURITY DEFINER because the writer of a line has no privilege here; under forced RLS it still
-- writes only the tenant bound to the transaction.
-- No standard columns: a balance is not a resource, it is derived from the lines and can be rebuilt from them.

CREATE TABLE account_period_balance (
  tenant_id   uuid   NOT NULL REFERENCES tenant (id),
  period_id   uuid   NOT NULL,
  account_id  uuid   NOT NULL,
  debit       bigint NOT NULL DEFAULT 0 CHECK (debit >= 0),
  credit      bigint NOT NULL DEFAULT 0 CHECK (credit >= 0),
  -- Serves the trial balance and the statements: every account of the periods of a range.
  PRIMARY KEY (tenant_id, period_id, account_id),
  CONSTRAINT account_period_balance_period_fk FOREIGN KEY (tenant_id, period_id) REFERENCES accounting_period (tenant_id, id),
  CONSTRAINT account_period_balance_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id)
);

-- Serves the opening balance of one account (UC-FIN-003) and covers the foreign key to account.
CREATE INDEX account_period_balance_account_idx ON account_period_balance (tenant_id, account_id, period_id);

ALTER TABLE account_period_balance ENABLE ROW LEVEL SECURITY;
ALTER TABLE account_period_balance FORCE ROW LEVEL SECURITY;

CREATE POLICY account_period_balance_isolation ON account_period_balance
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON account_period_balance TO bba_app;

-- Existing lines (local and test stacks; there is no production yet). A migration cannot list tenants under forced RLS
-- (db/CLAUDE.md), so FORCE is lifted on the two tables for this statement and restored before the migration ends.
ALTER TABLE journal_entry_line NO FORCE ROW LEVEL SECURITY;
ALTER TABLE account_period_balance NO FORCE ROW LEVEL SECURITY;
INSERT INTO account_period_balance (tenant_id, period_id, account_id, debit, credit)
SELECT tenant_id, period_id, account_id, sum(debit), sum(credit)
FROM journal_entry_line
GROUP BY tenant_id, period_id, account_id;
ALTER TABLE account_period_balance FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry_line FORCE ROW LEVEL SECURITY;

CREATE FUNCTION account_period_balance_add() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  INSERT INTO public.account_period_balance (tenant_id, period_id, account_id, debit, credit)
  SELECT tenant_id, period_id, account_id, sum(debit), sum(credit)
  FROM new_lines
  GROUP BY tenant_id, period_id, account_id
  -- A fixed order: every writer locks the balance rows of an entry account by account.
  ORDER BY tenant_id, account_id, period_id
  ON CONFLICT (tenant_id, period_id, account_id) DO UPDATE
    SET debit = public.account_period_balance.debit + EXCLUDED.debit,
        credit = public.account_period_balance.credit + EXCLUDED.credit;
  RETURN NULL;
END
$$;

REVOKE ALL ON FUNCTION account_period_balance_add() FROM PUBLIC;

CREATE TRIGGER journal_entry_line_balance_tg
  AFTER INSERT ON journal_entry_line
  REFERENCING NEW TABLE AS new_lines
  FOR EACH STATEMENT EXECUTE FUNCTION account_period_balance_add();

-- Drift check (db/CLAUDE.md, "Counters": a counter is reconciled, never repaired silently): the rows of the bound tenant
-- whose stored balance differs from the sum of its lines, either way. Empty when all is well. Read only.
CREATE FUNCTION account_period_balance_drift()
RETURNS TABLE (period_id uuid, account_id uuid, stored_debit bigint, stored_credit bigint, lines_debit bigint, lines_credit bigint)
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH lines AS (
    SELECT l.period_id, l.account_id, sum(l.debit)::bigint AS debit, sum(l.credit)::bigint AS credit
    FROM public.journal_entry_line l
    WHERE l.tenant_id = public.app_current_tenant()
    GROUP BY l.period_id, l.account_id
  ), stored AS (
    SELECT b.period_id, b.account_id, b.debit, b.credit
    FROM public.account_period_balance b
    WHERE b.tenant_id = public.app_current_tenant()
  )
  SELECT coalesce(s.period_id, l.period_id), coalesce(s.account_id, l.account_id),
         coalesce(s.debit, 0), coalesce(s.credit, 0), coalesce(l.debit, 0), coalesce(l.credit, 0)
  FROM stored s FULL JOIN lines l ON l.period_id = s.period_id AND l.account_id = s.account_id
  WHERE coalesce(s.debit, 0) <> coalesce(l.debit, 0) OR coalesce(s.credit, 0) <> coalesce(l.credit, 0)
$$;

GRANT EXECUTE ON FUNCTION account_period_balance_drift() TO bba_app;

-- The balances are never emptied in one statement, not even by the owner.
CREATE TRIGGER account_period_balance_no_truncate_tg
  BEFORE TRUNCATE ON account_period_balance FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
