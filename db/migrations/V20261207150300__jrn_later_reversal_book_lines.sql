-- Slice 12e stage 1b: the book items of an account when a manual entry's reversal is dated after it (ADR-0021; user decision
-- 2026-12-07, conflict #13, option (a); BR-TRE-011 as revised; UC-TRE-011, UC-TRE-013, UC-TRE-019, UC-TRE-021, UC-JRN-004).
--
-- account_book_lines(p_account, p_through), replaced. Until now it left out every voided entry and every reversal, because the pair
-- shared one date and cancelled out. A reversal may now be dated later than its original (V20261207150200__jrn_entry_partner), so
-- a reconciliation whose month falls between the two dates no longer tied: the account's balance held the original's line and the
-- book items held neither. Now:
--   - a POSTED entry that is not a reversal is a book item, as before;
--   - a voided entry whose reversal is dated after it stays a book item (it is in the books from its own date on);
--   - a reversal dated after its original is a book item of its own;
--   - a voided entry and its reversal of one date are both left out, as before (they cancel out on that date).
-- So the sum of the book items up to any date still equals the account's balance up to it (AccountLines.balance): what is left out
-- is only pairs of one date ("apart": the guards date a reversal on or after its original, so a reversal apart is a later one).
--
-- The answer gains two columns at its end: entry_status (POSTED or VOIDED: a voided entry is now a book item and the reconciliation
-- shows it as such) and counterpart_entry_id (a voided entry's reversal, or a reversal's original: the pair a match of book items
-- alone takes freely, BR-TRE-011 as revised). A function's result type cannot be changed in place, so it is dropped and created
-- again in this transaction; nothing in the database depends on it (treasury calls it from the application's SQL only).
--
-- Everything else is kept from V20261126130000__jrn_reconciliation: security invoker, tenant-bound in its own condition, LANGUAGE
-- sql, STABLE, one SELECT, no SET clause (so the planner inlines it into the caller's anti-join), every name
-- schema-qualified.

-- How a pair dated apart is told (db-reviewer 2026-12-07, blocker 1): by a column of the entry itself. The first draft asked
-- "posted and not a reversal, OR one of a pair dated apart" with two correlated EXISTS on the counterpart; the planner costs a
-- sublink in an OR for every line, the estimate crossed jit_above_cost, and the deep page and the totals of a busy account went
-- from 27 and 42 ms to 73 and 241 ms. A hashed subplan, a COST 1 helper, a LEFT JOIN of the counterpart, a UNION ALL and two
-- NOT EXISTS were measured too: each moved the posted lines off their plan (seq scans and sorts) or paid a call per line. A filter
-- on the entry's own column, counterpart_date (below), keeps the old plan (the line index in order, the entry by primary key).
-- ReconciliationIndexPlanTest (-PvolumeTests) now seeds one entry in twenty voided, its reversal three days later (one in forty on
-- its own date), and asserts no Function Scan and no JIT in the book items' plans. On 2026-12-07, on a machine under heavy load
-- (load average 8 to 50), the old function and this one in the same run, four rounds: deep page 51-66 ms against 35-43 ms, the
-- outstanding totals 55-56 ms against 58-61 ms (this one also sums the pairs dated apart, about 2 400 more lines). In a quieter
-- run of the test alone: first page 0.29 ms, deep page 35 ms, by amount 10 ms, outstanding totals 54 ms (inside the 60 ms budget),
-- candidate pairs 29 ms. Under the heaviest load the totals passed the budget by a few ms, as the old function's nearly did.
--
-- `journal_entry.counterpart_date`: the date of the entry's counterpart, a reversal's original or a voided entry's reversal; null
-- for any other entry. Set by the database only, as a line's date, period and number are (journal_entry_line_copy_entry):
-- `journal_entry_counterpart_date` assigns it on every INSERT (the original's date, or null) and every UPDATE (the reversal's date
-- when the update names the reversal, a void; else the old value), whatever the caller sent. bba_app's column-level UPDATE grant
-- does not name it, so no caller can send it on an update anyway. Its trigger sorts before every other BEFORE trigger of the table
-- (journal_entry_counterpart_date_tg < insert_guard, number_guard, posting_order, reconciled, void_only); none of those reads the
-- column, and each still checks the reversal it reads itself, so the order only means the row they see carries it. Any origin: a
-- document's reversal keeps its date today, and slice 13b, which may date it later, needs no change here.
--
-- Backfill: every reversal and every voided entry gets its counterpart's date (no production data; the demo and seeds are loaded
-- again, as V20261207150100 says). The table is under forced RLS, so FORCE is lifted for the statement and restored; the void-only
-- guard refuses any other update, so it is disabled by name for the statement and enabled again at once; nothing else fires (the
-- reconciled guard and the documents' deferred checks fire on UPDATE OF status). Flyway runs the file in one transaction as the
-- owner: nobody else sees the steps, and an error rolls every one back, the trigger state included. `version`, `updated_at` and
-- `updated_by` are not touched and no audit event is written: the column restates a fact the rows already held.

ALTER TABLE journal_entry ADD COLUMN counterpart_date date;

ALTER TABLE journal_entry NO FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry DISABLE TRIGGER journal_entry_void_only_tg;
UPDATE journal_entry e
   SET counterpart_date = c.entry_date
  FROM journal_entry c
 WHERE c.tenant_id = e.tenant_id AND c.id = coalesce(e.reversal_of, e.reversed_by);
ALTER TABLE journal_entry ENABLE TRIGGER journal_entry_void_only_tg;
ALTER TABLE journal_entry FORCE ROW LEVEL SECURITY;

CREATE FUNCTION journal_entry_counterpart_date() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    NEW.counterpart_date := (SELECT o.entry_date FROM public.journal_entry o
                              WHERE o.tenant_id = NEW.tenant_id AND o.id = NEW.reversal_of);
  ELSIF NEW.reversed_by IS DISTINCT FROM OLD.reversed_by THEN
    NEW.counterpart_date := (SELECT r.entry_date FROM public.journal_entry r
                              WHERE r.tenant_id = NEW.tenant_id AND r.id = NEW.reversed_by);
  ELSE
    NEW.counterpart_date := OLD.counterpart_date;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER journal_entry_counterpart_date_tg BEFORE INSERT OR UPDATE ON journal_entry
  FOR EACH ROW EXECUTE FUNCTION journal_entry_counterpart_date();

COMMENT ON COLUMN journal_entry.counterpart_date IS
  'The date of a reversal''s original, or of a voided entry''s reversal; set by journal_entry_counterpart_date_tg only (ADR-0021).';

DROP FUNCTION account_book_lines(uuid, date);

CREATE FUNCTION account_book_lines(p_account uuid, p_through date)
RETURNS TABLE (
  entry_id             uuid,
  line_no              integer,
  account_id           uuid,
  entry_date           date,
  posting_seq          bigint,
  debit                bigint,
  credit               bigint,
  description          text,
  entry_number         text,
  entry_type           text,
  origin               text,
  document_type        text,
  document_id          uuid,
  reference            text,
  concept              text,
  entry_status         text,
  counterpart_entry_id uuid
)
LANGUAGE sql
STABLE
AS $$
  SELECT l.entry_id, l.line_no, l.account_id, l.entry_date, l.posting_seq, l.debit, l.credit, l.description,
         e.number, e.type, e.origin, e.document_type, e.document_id, e.reference, e.concept,
         e.status, coalesce(e.reversal_of, e.reversed_by)
    FROM public.journal_entry_line l
    JOIN public.journal_entry e ON e.tenant_id = l.tenant_id AND e.id = l.entry_id
   WHERE l.tenant_id = public.app_current_tenant()
     AND l.account_id = p_account
     AND l.entry_date <= p_through
     AND ((e.status = 'POSTED' AND e.origin <> 'REVERSAL') OR e.counterpart_date <> e.entry_date)
$$;

REVOKE ALL ON FUNCTION account_book_lines(uuid, date) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION account_book_lines(uuid, date) TO bba_app;

COMMENT ON FUNCTION account_book_lines(uuid, date) IS
  'The book items of an account up to a date (BR-TRE-011): lines of POSTED entries that are not reversals, and of a voided entry '
  'and its reversal when the reversal is dated after it. Invoker, tenant-bound, inlined.';
