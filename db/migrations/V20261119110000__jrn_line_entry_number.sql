-- UC-FIN-003 (general ledger of an account), UC-FIN-002 (journal book), UC-JRN-002 (register filtered by account).
-- From the review of the reports' SQL (docs/reviews/2026-11-19-reports-sql.md, findings 2 and 7):
--
-- 1. A line carries its entry's number (`entry_number`), copied by the trigger that already copies the date and the period.
--    The general ledger is ordered by date, number and line; with the number only on the entry, the order needed a join and
--    a sort of every line of the account on the first day of the page, so an account with thousands of lines on one day paid
--    for all of them on every page. With the number on the line, one index holds the whole order and a page is a range of it.
-- 2. One index replaces `journal_entry_line_account_date_idx`: same leading columns (tenant, account, date), then the number
--    and the line, with the entry id included for the register's account filter. It still covers the foreign key to account.
-- 3. An entry's number is compared byte by byte (`COLLATE "C"`, as `account.code` already is): its order is then the same on
--    every operating system and after any locale upgrade. For the format TIPO-YYYY-NNNNNN the order does not change.
--
-- No column of this migration is written by the application: `bba_app` inserts a line without `entry_number`, and whatever
-- a caller sent is replaced by the entry's.

-- 3 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry ALTER COLUMN number TYPE text COLLATE "C";

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry_line ADD COLUMN entry_number text COLLATE "C";

-- Existing lines (the local and test stacks; there is no production yet) get their entry's number. RLS is forced and a
-- migration cannot list tenants (db/CLAUDE.md), so FORCE is lifted for this statement only, and the append-only trigger,
-- which refuses every UPDATE of a line, is suspended for it. Both come back before the migration ends.
ALTER TABLE journal_entry_line NO FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry NO FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry_line DISABLE TRIGGER journal_entry_line_append_only_tg;
UPDATE journal_entry_line l
   SET entry_number = e.number
  FROM journal_entry e
 WHERE e.tenant_id = l.tenant_id AND e.id = l.entry_id;
ALTER TABLE journal_entry_line ENABLE TRIGGER journal_entry_line_append_only_tg;
ALTER TABLE journal_entry FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry_line FORCE ROW LEVEL SECURITY;

ALTER TABLE journal_entry_line ALTER COLUMN entry_number SET NOT NULL;

-- Redefines journal_entry_line_copy_entry() of V20261118100300 (db/CLAUDE.md, "Migrations": one current definition, changed
-- only by CREATE OR REPLACE in a new versioned migration); its trigger and grants stay as they are.
-- The copy is the entry's, whatever the caller sent: a line can never sit at another date, period or number than its entry.
-- An entry's date, period and number never change (trigger journal_entry_void_only), so the copies never go stale.
CREATE OR REPLACE FUNCTION journal_entry_line_copy_entry() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  e record;
BEGIN
  SELECT entry_date, period_id, number INTO e FROM public.journal_entry WHERE tenant_id = NEW.tenant_id AND id = NEW.entry_id;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'journal_entry_line: its entry does not exist';
  END IF;
  NEW.entry_date := e.entry_date;
  NEW.period_id := e.period_id;
  NEW.entry_number := e.number;
  RETURN NEW;
END
$$;

-- 2 ---------------------------------------------------------------------------------------------------------------
-- Serves the general ledger of an account in its order (UC-FIN-003: date, number, line; a later page is the range after the
-- cursor's key), the register filtered by account (UC-JRN-002: lines of the account in a date range, joined by the included
-- entry id), the sums of an account's lines over the days of a month (the opening and the totals of UC-FIN-003) and the
-- foreign key to account.
CREATE INDEX journal_entry_line_account_book_idx
    ON journal_entry_line (tenant_id, account_id, entry_date, entry_number, line_no) INCLUDE (entry_id);
DROP INDEX journal_entry_line_account_date_idx;
