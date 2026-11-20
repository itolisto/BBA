-- Journal lines carry a branch, a cost centre, a business line and a project (ADR-0015). Owning module: ledger.
-- Implements: BR-JRN-013 (a manual line carries the dimensions its account requires, every value it carries is active, and a
-- reversal mirrors its original's), which supersedes BR-JRN-009 (an account that required a dimension was refused); UC-JRN-001,
-- UC-JRN-003, UC-JRN-004, and the bounded count of lines per value of UC-DIM-001.
--
-- 1. Four nullable columns, written once with the line like the rest of it (the application has no UPDATE on lines). The
--    region is not stored: it follows from the branch, which never changes region (BR-ORG-001). Adding nullable columns
--    without a default rewrites nothing; the foreign keys are validated over columns that are all null.
-- 2. One partial index per column: its foreign key (a delete of the value, UC-DIM-004) and the bounded count of lines per value
--    (UC-DIM-001, LIMIT 1001). No index for reporting by dimension until a use case names its query (ADR-0015).
-- 3. journal_entry_line_account_guard, replaced (its second definition, after V20261118100400): from a row trigger to one check
--    per statement over the inserted lines (section 3 says why). A manual line's account is an active posting account as before;
--    instead of refusing an account that requires a dimension, the line must carry it; each value the lines carry is active,
--    locked FOR SHARE so that an inactivation waits for the posting's commit (BR-JRN-013). A reversal's lines are still not
--    checked: a void stays possible after a value or an account was deactivated.
-- 4. journal_entry_void_only, redefined (its fourth definition, after V20261120110000): the mirror check of a void compares the
--    four columns too, so a reversal cannot differ from what it reverses. Every other rule is unchanged.
--
-- Cost (ADR-0015, "Cost, measured before it is accepted"; JournalPostingCostTest, three runs of the final guard, the median of the
-- runs' p95, in milliseconds; one busy tenant with a year of 120 000 entries, every loaded line on a branch, a business line and a cost centre,
-- six in ten on one; postings through JournalService). "No dimension" and "Four dimensions" ran in the same runs on this schema:
-- lines with none, and lines carrying all four, six in ten on the busy cost centre. "Before" is the schema before this migration
-- (row guard of V20261118100400), measured earlier the same day by the test's first version, on lines with no dimension: context
-- only, see below.
--
--   Case                     Before   No dimension   Four dimensions   Four against none
--   Post 2 lines, 1 poster      5.9            3.8               3.9                 +3%
--   Post 2 lines, 8            73.1           47.3              44.0                 -7%
--   Post 2 lines, 32          320.2          248.0             200.1                -19%
--   Post 500 lines, 1          46.4           33.9              50.3                +48%
--   Post 500 lines, 8         578.5          398.7             590.3                +48%
--   Post 500 lines, 32       2062.5         1523.8            2309.7                +52%
--   Void 2 lines, 1             6.6            4.1               3.9                 -5%
--   Void 2 lines, 8            73.2           54.5              59.8                +10%
--   Void 500 lines, 1          40.0           29.2              46.4                +59%
--   Void 500 lines, 8         486.2          333.0             492.7                +48%
--   WAL per 2-line entry                          4008              5172                +29%  (bytes)
--   WAL per 500-line entry                      333832            541728                +62%  (bytes)
--
-- The gate of +15% is met for entries of a few lines and NOT for 500-line entries: carrying four dimensions costs them 48% to 59%
-- against the same schema with none. That same-run comparison is the one to read: "Before" was measured in an earlier session,
-- and "No dimension" is faster than it although it does at least the same work, so the difference between sessions is drift.
-- What remains is the four foreign-key checks per line and the four index entries per line, which the ADR keeps because the
-- foreign keys refuse a wrong kind and a delete under a posting. Whether to accept it is the user's decision
-- (ADR-0015, "Outcome of the measurement"). The first version of this migration, with a row guard reading each value per line,
-- cost a 2-line entry +24% and a 500-line entry +61% serially (one run). A p95 under concurrency moves by up to 40% run to run.

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry_line
  ADD COLUMN branch_id uuid,
  ADD COLUMN cost_center_id uuid,
  ADD COLUMN business_line_id uuid,
  ADD COLUMN project_id uuid;

ALTER TABLE journal_entry_line
  ADD CONSTRAINT journal_entry_line_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  ADD CONSTRAINT journal_entry_line_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  ADD CONSTRAINT journal_entry_line_business_line_fk FOREIGN KEY (tenant_id, business_line_id)
    REFERENCES business_line (tenant_id, id),
  ADD CONSTRAINT journal_entry_line_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id);

-- 2 ---------------------------------------------------------------------------------------------------------------
CREATE INDEX journal_entry_line_branch_idx ON journal_entry_line (tenant_id, branch_id) WHERE branch_id IS NOT NULL;
CREATE INDEX journal_entry_line_cost_center_idx ON journal_entry_line (tenant_id, cost_center_id)
  WHERE cost_center_id IS NOT NULL;
CREATE INDEX journal_entry_line_business_line_idx ON journal_entry_line (tenant_id, business_line_id)
  WHERE business_line_id IS NOT NULL;
CREATE INDEX journal_entry_line_project_idx ON journal_entry_line (tenant_id, project_id) WHERE project_id IS NOT NULL;

-- 3 ---------------------------------------------------------------------------------------------------------------
-- The line guard becomes one check per statement over the inserted lines (ADR-0015, "Cost": the row trigger with a lookup of
-- the account and of each value per line failed the measured budget). It keeps every rule of its row version and adds BR-JRN-013:
-- a manual line's account is an active posting account (BR-JRN-003, BR-JRN-011); the line carries the dimensions its account
-- requires; each value it carries is active, the distinct values locked FOR SHARE in id order, so an inactivation waits for the
-- posting's commit. A value that does not exist, or is of another kind, is the foreign keys' to refuse. A reversal's lines are
-- not checked: a void stays possible after a value or an account was deactivated, and journal_entry_void_only checks the mirror.
DROP TRIGGER journal_entry_line_account_guard_tg ON journal_entry_line;

CREATE OR REPLACE FUNCTION journal_entry_line_account_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE a.role <> 'POSTING' OR a.status <> 'ACTIVE'
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual entry uses active posting accounts (BR-JRN-003, BR-JRN-011)';
  END IF;
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE (a.require_cost_center AND n.cost_center_id IS NULL)
       OR (a.require_business_line AND n.business_line_id IS NULL)
       OR (a.require_project AND n.project_id IS NULL)
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line carries the dimensions its account requires (BR-JRN-013)';
  END IF;
  -- Each kind: the distinct values of the manual lines, locked shared in id order, then read. The locking select is aggregated
  -- over, never filtered from outside: an outer condition would be pushed into it and lock only the rows it keeps (db-reviewer,
  -- 2026-11-20: an EXISTS ... WHERE NOT active locked only the inactive values). A statement inserts the lines of one tenant (RLS).
  IF coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.branch v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.branch_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.branch_id IS NOT NULL)
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.cost_center v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.cost_center_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.cost_center_id IS NOT NULL)
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.business_line v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.business_line_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.business_line_id IS NOT NULL)
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.project v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.project_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.project_id IS NOT NULL)
      ORDER BY v.id FOR SHARE
    ) locked), false) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line carries active dimension values only (BR-JRN-013)';
  END IF;
  RETURN NULL;
END
$$;

CREATE TRIGGER journal_entry_line_account_guard_tg
  AFTER INSERT ON journal_entry_line
  REFERENCING NEW TABLE AS new_lines
  FOR EACH STATEMENT EXECUTE FUNCTION journal_entry_line_account_guard();

-- 4 ---------------------------------------------------------------------------------------------------------------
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
  -- One direction is enough: both have line_count lines and line numbers are unique per entry. EXCEPT compares nulls as equal,
  -- so a line with no value of a kind matches a reversal's line with none.
  IF EXISTS (
       SELECT line_no, account_id, debit, credit, branch_id, cost_center_id, business_line_id, project_id
       FROM public.journal_entry_line
       WHERE tenant_id = OLD.tenant_id AND entry_id = OLD.id
       EXCEPT
       SELECT line_no, account_id, credit, debit, branch_id, cost_center_id, business_line_id, project_id
       FROM public.journal_entry_line
       WHERE tenant_id = OLD.tenant_id AND entry_id = NEW.reversed_by
     ) THEN
    RAISE EXCEPTION 'journal_entry: the reversal''s lines must mirror the entry''s (BR-JRN-005, BR-JRN-013)';
  END IF;
  RETURN NEW;
END
$$;

-- No grant: the application already has INSERT and SELECT on the whole of journal_entry_line, and nothing more.
