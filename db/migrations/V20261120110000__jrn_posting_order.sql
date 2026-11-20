-- UC-FIN-002 (journal book) and UC-FIN-003 (general ledger): inside a day, entries in the order they were posted.
-- BR-FIN-001 (a voided entry and its reversal are both in the books, the reversal now after it) and BR-JRN-005 (the void guard
-- is redefined, its rules unchanged).
-- From the review of the prototype (docs/reviews/2026-11-20-prototype-coverage.md, P7; decided by the user on 2026-11-20): the
-- books were ordered by date and then by number, so a reversal (`AJ-`, carrying its original's date) came before the entry it
-- reverses, and a day read grouped by type. The prototype orders by date and then by creation (`postings` L12103).
--
-- 1. `journal_entry.posting_seq`: taken from one sequence when the entry is inserted. Only its order within a company is used,
--    and no answer shows it (a cursor names the entry by its number and the server looks the value up), so no answer tells a
--    company anything about another. The one thing left: `bba_app` needs USAGE on the sequence for the trigger, and USAGE lets it
--    read the sequence's last value (`pg_sequences`), the count of entries of every company together, through raw SQL only. Nobody chooses it: `bba_app` holds INSERT on the whole table, so a column grant
--    could not keep it out, and the trigger `journal_entry_posting_order_tg` sets it on every insert whatever the insert says.
--    It never changes: `bba_app` has no UPDATE on it, and `journal_entry_void_only` now refuses it like the other columns.
--    The value is taken when the row is inserted, which is the moment of posting while an entry is posted on save; when
--    drafts exist (UC-APR), it must be taken when a draft is posted instead. It is taken at insert, not at commit: two postings
--    of one day can commit in the opposite order, so a page of the open month read while they run may stop before an entry
--    that commits later with a lower value, and the next page never shows it. The order by number had the same gap for an
--    entry dated back; a gap-free order under concurrent posting would need a value taken at commit.
-- 2. A line carries its entry's value (`journal_entry_line.posting_seq`), copied by the trigger that already copies the date,
--    the period and the number, so the general ledger's whole order is on the line.
-- 3. Indexes: `journal_entry_book_uq` (tenant, date, posting order) serves the journal book in its order and makes the
--    keyset key unique; `journal_entry_line_account_book_idx` is rebuilt with the posting order in place of the number.
--
-- Existing rows (the local and test stacks; there is no production yet) are numbered in the order they were created, a
-- reversal after its original when both have the same creation time.
--
-- Measured at three years of a busy tenant (360 000 entries, 720 000 lines; ReportPlanTest and JournalIndexPlanTest under
-- `scripts/verify.sh --full`, as the application role, each statement run once before it is timed): journal book, first page
-- and a page near the end of a year, 0.05 ms each on `journal_entry_book_uq` with no sort; general ledger pages 0.15 to 0.22 ms
-- on `journal_entry_line_account_book_idx`, also inside a day with 10 000 lines of the account; the entry a cursor names,
-- 0.02 ms; the register filtered by an account, 0.2 to 6 ms, unchanged. The plans themselves are written by those tests to
-- `backend/build/report-plans.txt` and `backend/build/index-plans.txt`; the two that matter:
--   Index Scan using journal_entry_book_uq on journal_entry e  Index Cond: ((tenant_id = ...) AND (entry_date >= ...) AND
--     (entry_date <= ...) AND (entry_date >= ...) AND (ROW(entry_date, posting_seq) > ROW(..., ...)))   (no Sort node)
--   Index Scan using journal_entry_line_account_book_idx on journal_entry_line l  Index Cond: ((tenant_id = ...) AND
--     (account_id = ...) AND (entry_date >= ...) AND (entry_date <= ...) AND (ROW(entry_date, posting_seq, line_no) > ROW(...)))
--
-- At production size this file would lock both tables for the whole migration (one transaction: the backfill, the NOT NULL
-- scans and the index builds). Done then in steps: the nullable column, a batched backfill per tenant under
-- `SET LOCAL app.tenant_id`, `CREATE INDEX CONCURRENTLY` outside a transaction, a CHECK added NOT VALID then validated.

-- 1 ---------------------------------------------------------------------------------------------------------------
CREATE SEQUENCE journal_entry_posting_seq AS bigint;
GRANT USAGE ON SEQUENCE journal_entry_posting_seq TO bba_app;
ALTER TABLE journal_entry ADD COLUMN posting_seq bigint;

-- RLS is forced and a migration cannot list tenants (db/CLAUDE.md), so FORCE is lifted for these statements only; the
-- void-only and append-only triggers, which refuse these updates, are suspended for them. All come back below.
ALTER TABLE journal_entry NO FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry_line NO FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry DISABLE TRIGGER journal_entry_void_only_tg;
ALTER TABLE journal_entry_line DISABLE TRIGGER journal_entry_line_append_only_tg;
UPDATE journal_entry e
   SET posting_seq = o.seq
  FROM (SELECT tenant_id, id,
               row_number() OVER (ORDER BY created_at, (origin = 'REVERSAL'), number, id) AS seq
          FROM journal_entry) AS o
 WHERE e.tenant_id = o.tenant_id AND e.id = o.id;
SELECT setval('journal_entry_posting_seq', coalesce(max(posting_seq), 0) + 1, false) FROM journal_entry;

-- 2 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry_line ADD COLUMN posting_seq bigint;
UPDATE journal_entry_line l
   SET posting_seq = e.posting_seq
  FROM journal_entry e
 WHERE e.tenant_id = l.tenant_id AND e.id = l.entry_id;
ALTER TABLE journal_entry_line ENABLE TRIGGER journal_entry_line_append_only_tg;
ALTER TABLE journal_entry ENABLE TRIGGER journal_entry_void_only_tg;
ALTER TABLE journal_entry_line FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry FORCE ROW LEVEL SECURITY;

ALTER TABLE journal_entry ALTER COLUMN posting_seq SET NOT NULL;
ALTER SEQUENCE journal_entry_posting_seq OWNED BY journal_entry.posting_seq;
ALTER TABLE journal_entry_line ALTER COLUMN posting_seq SET NOT NULL;

CREATE FUNCTION journal_entry_posting_order() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  NEW.posting_seq := nextval('public.journal_entry_posting_seq');
  RETURN NEW;
END
$$;
CREATE TRIGGER journal_entry_posting_order_tg BEFORE INSERT ON journal_entry
  FOR EACH ROW EXECUTE FUNCTION journal_entry_posting_order();

-- Redefines journal_entry_line_copy_entry() of V20261119110000 (db/CLAUDE.md, "Migrations": one current definition, changed
-- only by CREATE OR REPLACE in a new versioned migration); its trigger and grants stay as they are.
CREATE OR REPLACE FUNCTION journal_entry_line_copy_entry() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  e record;
BEGIN
  SELECT entry_date, period_id, number, posting_seq INTO e
    FROM public.journal_entry WHERE tenant_id = NEW.tenant_id AND id = NEW.entry_id;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'journal_entry_line: its entry does not exist';
  END IF;
  NEW.entry_date := e.entry_date;
  NEW.period_id := e.period_id;
  NEW.entry_number := e.number;
  NEW.posting_seq := e.posting_seq;
  RETURN NEW;
END
$$;

-- Redefines journal_entry_void_only() of V20261118100300 the same way (its third definition, after V20261117110300): the posting
-- order joins the columns a void cannot touch; every other rule is unchanged.
CREATE OR REPLACE FUNCTION journal_entry_void_only() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
BEGIN
  IF OLD.status <> 'POSTED' OR NEW.status <> 'VOIDED' THEN
    RAISE EXCEPTION 'journal_entry: the only change is POSTED to VOIDED (BR-JRN-005)';
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.number, NEW.type, NEW.origin, NEW.entry_date, NEW.period_id, NEW.concept, NEW.currency,
      NEW.total, NEW.line_count, NEW.reference, NEW.reversal_of, NEW.created_at, NEW.created_by, NEW.posting_seq)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.number, OLD.type, OLD.origin, OLD.entry_date, OLD.period_id, OLD.concept, OLD.currency,
      OLD.total, OLD.line_count, OLD.reference, OLD.reversal_of, OLD.created_at, OLD.created_by, OLD.posting_seq) THEN
    RAISE EXCEPTION 'journal_entry: a void changes only status, reason, reversal, version and update trace';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'journal_entry: version goes up by one';
  END IF;
  IF OLD.origin = 'REVERSAL' THEN
    RAISE EXCEPTION 'journal_entry: a reversal cannot be voided (BR-JRN-008)';
  END IF;
  SELECT origin, reversal_of, entry_date, period_id, total, line_count INTO r
  FROM public.journal_entry WHERE id = NEW.reversed_by AND tenant_id = OLD.tenant_id;
  IF NOT FOUND OR r.origin <> 'REVERSAL' OR r.reversal_of <> OLD.id OR r.entry_date <> OLD.entry_date
     OR r.period_id <> OLD.period_id OR r.total <> OLD.total OR r.line_count <> OLD.line_count THEN
    RAISE EXCEPTION 'journal_entry: the reversal named by a void must be this entry''s reversal (BR-JRN-005)';
  END IF;
  -- One direction is enough: both have line_count lines and line numbers are unique per entry.
  IF EXISTS (
       SELECT line_no, account_id, debit, credit FROM public.journal_entry_line
       WHERE tenant_id = OLD.tenant_id AND entry_id = OLD.id
       EXCEPT
       SELECT line_no, account_id, credit, debit FROM public.journal_entry_line
       WHERE tenant_id = OLD.tenant_id AND entry_id = NEW.reversed_by
     ) THEN
    RAISE EXCEPTION 'journal_entry: the reversal''s lines must mirror the entry''s (BR-JRN-005)';
  END IF;
  RETURN NEW;
END
$$;

-- 3 ---------------------------------------------------------------------------------------------------------------
-- The journal book in its order (UC-FIN-002: a page is the range after the cursor's date and posting order). Unique, so the
-- keyset key names one entry.
CREATE UNIQUE INDEX journal_entry_book_uq ON journal_entry (tenant_id, entry_date, posting_seq);

-- The general ledger of an account in its order (UC-FIN-003: date, posting order, line), the register filtered by account
-- (UC-JRN-002, joined by the included entry id), the sums of an account's lines over the days of a month and the foreign key
-- to account. Same name and leading columns as the index it replaces.
DROP INDEX journal_entry_line_account_book_idx;
CREATE INDEX journal_entry_line_account_book_idx
    ON journal_entry_line (tenant_id, account_id, entry_date, posting_seq, line_no) INCLUDE (entry_id);
