-- Performance of the journal after the review of 2026-11-18 (db-reviewer, written findings in docs/reviews/2026-11-18-plain-sql.md).
-- Implements: UC-JRN-001 (posting cost), UC-JRN-002 (register filters, text search, the account filter), and prepares
-- the stored balances of UC-FIN. Owning module: ledger. Forward-only: the four journal migrations are applied.
--
-- 1. The deferred completeness check runs in full only when it can find something new. A line insert runs it for line 1
--    or for a line past the entry's stored count; any other line belongs to an entry whose own deferred check (same
--    transaction) or whose line 1 / overflowing line already runs it, and a repeated number fails the unique key. An
--    n-line entry now costs O(n) at commit instead of O(n^2). The queries name the tenant, so they use the indexes.
-- 2. A void's mirror check compares one way only: the line counts are already equal and line numbers are unique.
-- 3. Lines carry their entry's date and period, copied by a trigger from the entry (never from the caller), so the
--    filter by account and the coming balances read the lines alone, in date order.
-- 4. Partial indexes for the register's rare filters (voided entries, reversals); none for the text search (see 4).
-- 5. The counter row is updated in place (HOT) on every posting: half-empty pages keep its updates on one page.

-- 1 ---------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION journal_entry_complete() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  -- The same function serves both tables, and PL/pgSQL refuses a field the row does not have: read it through jsonb.
  v_row jsonb := to_jsonb(NEW);
  v_entry uuid := (CASE TG_TABLE_NAME WHEN 'journal_entry' THEN v_row ->> 'id' ELSE v_row ->> 'entry_id' END)::uuid;
  v_tenant uuid := (v_row ->> 'tenant_id')::uuid;
  e record;
  s record;
BEGIN
  SELECT total, line_count, origin, reversal_of INTO e FROM public.journal_entry WHERE tenant_id = v_tenant AND id = v_entry;
  -- A line in the middle of a set: the entry's own check, or the check of its line 1 or of a line past the count, covers it.
  IF TG_TABLE_NAME = 'journal_entry_line' AND e.total IS NOT NULL
     AND (v_row ->> 'line_no')::int <> 1 AND (v_row ->> 'line_no')::int <= e.line_count THEN
    RETURN NULL;
  END IF;
  SELECT count(*) AS n, coalesce(sum(debit), 0) AS debits, coalesce(sum(credit), 0) AS credits,
         coalesce(min(line_no), 0) AS first_no, coalesce(max(line_no), 0) AS last_no
    INTO s FROM public.journal_entry_line WHERE tenant_id = v_tenant AND entry_id = v_entry;
  IF e.total IS NULL OR s.n < 2 OR s.n <> e.line_count OR s.first_no <> 1 OR s.last_no <> s.n
     OR s.debits <> s.credits OR s.debits <> e.total THEN
    RAISE EXCEPTION 'journal_entry %: its lines do not match its total and line count, or do not balance (BR-JRN-001)', v_entry;
  END IF;
  IF e.origin = 'REVERSAL' AND NOT EXISTS (
       SELECT 1 FROM public.journal_entry
       WHERE tenant_id = v_tenant AND id = e.reversal_of AND status = 'VOIDED' AND reversed_by = v_entry) THEN
    RAISE EXCEPTION 'journal_entry %: a reversal exists only together with the void of its original (BR-JRN-005)', v_entry;
  END IF;
  RETURN NULL;
END
$$;

-- 2 ---------------------------------------------------------------------------------------------------------------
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
      NEW.total, NEW.line_count, NEW.reference, NEW.reversal_of, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.number, OLD.type, OLD.origin, OLD.entry_date, OLD.period_id, OLD.concept, OLD.currency,
      OLD.total, OLD.line_count, OLD.reference, OLD.reversal_of, OLD.created_at, OLD.created_by) THEN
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
ALTER TABLE journal_entry_line ADD COLUMN entry_date date, ADD COLUMN period_id uuid;

-- Existing lines (the local and test stacks; there is no production yet) get their entry's values. RLS is forced and a
-- migration cannot list tenants (db/CLAUDE.md), so FORCE is lifted for this statement only, and the append-only trigger,
-- which refuses every UPDATE of a line, is suspended for it. Both come back before the migration ends.
ALTER TABLE journal_entry_line NO FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry NO FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry_line DISABLE TRIGGER journal_entry_line_append_only_tg;
UPDATE journal_entry_line l
   SET entry_date = e.entry_date, period_id = e.period_id
  FROM journal_entry e
 WHERE e.tenant_id = l.tenant_id AND e.id = l.entry_id;
ALTER TABLE journal_entry_line ENABLE TRIGGER journal_entry_line_append_only_tg;
ALTER TABLE journal_entry FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry_line FORCE ROW LEVEL SECURITY;

ALTER TABLE journal_entry_line ALTER COLUMN entry_date SET NOT NULL, ALTER COLUMN period_id SET NOT NULL;

-- The copy is the entry's, whatever the caller sent: a line can never sit at another date or period than its entry.
CREATE FUNCTION journal_entry_line_copy_entry() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  e record;
BEGIN
  SELECT entry_date, period_id INTO e FROM public.journal_entry WHERE tenant_id = NEW.tenant_id AND id = NEW.entry_id;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'journal_entry_line: its entry does not exist';
  END IF;
  NEW.entry_date := e.entry_date;
  NEW.period_id := e.period_id;
  RETURN NEW;
END
$$;

CREATE TRIGGER journal_entry_line_copy_entry_tg
  BEFORE INSERT ON journal_entry_line
  FOR EACH ROW EXECUTE FUNCTION journal_entry_line_copy_entry();

-- Serves the register filtered by account (UC-JRN-002) in date order, the general ledger of an account (UC-FIN-003) and
-- the rebuild of stored balances; leads with (tenant_id, account_id), so it also covers the foreign key to account, which
-- the older (tenant_id, account_id, entry_id) index served.
CREATE INDEX journal_entry_line_account_date_idx ON journal_entry_line (tenant_id, account_id, entry_date DESC, entry_id);
DROP INDEX journal_entry_line_account_idx;

-- 4 ---------------------------------------------------------------------------------------------------------------
-- The register filtered by state or type (UC-JRN-002): voided entries and reversals are a small share, so walking the
-- full date index to find 51 of them reads most of it. Their own partial indexes keep the same order.
CREATE INDEX journal_entry_voided_idx ON journal_entry (tenant_id, entry_date DESC, number DESC) WHERE status = 'VOIDED';
CREATE INDEX journal_entry_reversal_idx ON journal_entry (tenant_id, entry_date DESC, number DESC) WHERE type = 'AJ';

-- The register's text search (UC-JRN-002 A1) gets no index, on purpose. A trigram GIN index was tried: under forced RLS the
-- planner never uses it, because ILIKE is not leakproof and so cannot run inside an index scan before the policy's check
-- (measured 2026-11-18, JournalIndexPlanTest: a sequential scan either way). The search is bounded instead: a range of at
-- most 366 days when `q` is sent, where it reads at most one year of one tenant.

-- 5 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE number_sequence SET (fillfactor = 50);

-- Plans after this migration and V20261118100400 (db/CLAUDE.md, "Indexes"): EXPLAIN (ANALYZE, BUFFERS) as bba_app, tenant bound,
-- parallel workers off, 2026-11-18, from JournalIndexPlanTest: one busy tenant with three years, 360 000 entries and
-- 720 000 lines, 1% voided with their reversals, next to 20 small tenants; PostgreSQL 18. Execution times:
--   register, three years, first page 0.15 ms; deepest page allowed (rows 9 801 to 10 000) 3.4 ms; voided only 0.05 ms
--   (journal_entry_voided_idx); reversals only 0.05 ms (journal_entry_reversal_idx); by number descending 0.04 ms
--   (journal_entry_tenant_number_uq, no sort); by account on every entry 0.5 ms, on 1 entry in 50 15 ms, on 1 in 1 000 2.1 ms
--   (journal_entry_line_account_date_idx); accounts of a 500-line entry locked shared 0.5 ms; idempotency purge batch 0.03 ms.
--   Text search over one year, a term that matches nothing: 72 ms, a sequential read of the year (no index can serve it
--   under RLS, see 4); accepted, and bounded to a year by the API.
-- A 500-line entry now posts in about 70 ms and is voided in about 60 ms (JournalPostRaceApiTest), against 80 and 70 before.
