-- The journal's classes after slice 12e (D1, user 2026-12-01; c-20 c; BR-NUM-001 as revised 2026-12-07). Owning module: ledger
-- (ledger.jrn). Implements: UC-JRN-001 (a manual entry is DI, AJ or AP), UC-JRN-004 (a reversal is RV), UC-NUM-001 (the series RV
-- and AP), ADR-0021.
--
-- Until now `AJ` numbered every reversal. From here a reversal is `RV`, and `AJ` (ajuste) and `AP` (apertura) are manual classes like
-- `DI`. Every existing reversal is renamed, so the books never hold an `AJ` that means two things:
--   1. `journal_entry_type_check` gains RV and AP (its text of V20261125100000__jrn_sales_types, live until now).
--   2. `journal_entry_reversal_ck` (its text of V20261120100000__jrn_manual_reference) and `journal_entry_origin_type_ck` (its text of
--      V20261127120200__jrn_deposit_correction_type) are dropped for the rename, and added back after it: a reversal is RV; MANUAL
--      posts DI, AJ or AP; REVERSAL posts RV only (was: any type, the reversal check alone held it to AJ). Every other branch of the
--      origin check is copied unchanged. `journal_entry_number_ck` (the number's prefix is the type) is unchanged, and holds across
--      the rename because type and number change in one statement.
--   3. Every reversal (origin REVERSAL, type AJ) becomes type RV and its number `AJ-YYYY-NNNNNN` becomes `RV-YYYY-NNNNNN` (the same
--      year and sequence). No RV number existed before this migration, so the unique number cannot collide.
--   4. The copy of the number on each of their lines (`journal_entry_line.entry_number`, written by journal_entry_line_copy_entry)
--      follows.
--   4b. `journal_entry_reversal_idx`, the register's reversals-only index, is rebuilt `WHERE type = 'RV'` (it was on AJ, which from
--      here are manual adjustments): plan measured by `JournalIndexPlanTest` ("Register, reversals only").
--   5. The counters: every `number_sequence` row of type AJ becomes RV, keeping its last value, so the next reversal of a year
--      continues that year's sequence. Until now only reversals took AJ numbers (`JournalService.TYPE_REVERSAL`); the manual class
--      AJ starts its own counters at 1.
--
-- What is not renamed, on purpose: the audit log (`audit_event`), which is history written once and keeps the numbers as they were;
-- a manual entry's free `reference` text; and treasury's `bank_statement_outstanding.entry_number`, the frozen snapshot of a closed
-- bank reconciliation (treasury's table, written once at the close, like the audit log; a ledger migration does not write it). There
-- is no production data: the demo data and the seeds are loaded again (slice 12e stage 3).
--
-- Method (db/CLAUDE.md, "Tenancy and data types"; the db-reviewer checks it). The three tables are under forced RLS, so an owner
-- UPDATE with no tenant bound changes nothing, silently: FORCE is lifted on each for its statements and restored before the migration
-- ends. Three triggers refuse the rename, each disabled by name for its one statement and enabled again at once:
--   - `journal_entry_void_only_tg`: a journal entry changes only by a void (type and number are frozen);
--   - `journal_entry_line_append_only_tg`: a line is never updated;
--   - `number_sequence_step_tg`: a counter's type never changes.
-- No other trigger fires: the documents' deferred checks and treasury's reconciled guard fire on `UPDATE OF status`, which no
-- statement here touches, and nothing fires on an UPDATE of `journal_entry_line` besides the append-only guard. Flyway runs the file
-- in one transaction as the owner (bba_owner), so every DISABLE, NO FORCE and the rows changed are invisible to any other session
-- and each table stays ACCESS EXCLUSIVE until the commit; an error anywhere rolls back every step, the trigger states included.
-- `version`, `updated_at` and `updated_by` are not touched: the rename is not a change of the entry, and no audit event is written.

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_type_check;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_type_check
  CHECK (type IN ('DI', 'AJ', 'AP', 'RV', 'IN', 'EG', 'TB', 'CO', 'VE')) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_type_check;

-- 2 (dropped here, added back at the end) --------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_reversal_ck;
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_type_ck;

-- 3 and 4 ---------------------------------------------------------------------------------------------------------
-- The register's "reversals only" index (V20261118100300__jrn_performance, `WHERE type = 'AJ'`) follows the class: dropped before
-- the rename, so it is not kept row by row, and built again on RV after it (db-reviewer W1, 2026-12-07).
DROP INDEX journal_entry_reversal_idx;
ALTER TABLE journal_entry NO FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry_line NO FORCE ROW LEVEL SECURITY;

ALTER TABLE journal_entry DISABLE TRIGGER journal_entry_void_only_tg;
UPDATE journal_entry
   SET type = 'RV', number = 'RV' || substr(number, 3)
 WHERE origin = 'REVERSAL' AND type = 'AJ';
ALTER TABLE journal_entry ENABLE TRIGGER journal_entry_void_only_tg;

ALTER TABLE journal_entry_line DISABLE TRIGGER journal_entry_line_append_only_tg;
UPDATE journal_entry_line l
   SET entry_number = e.number
  FROM journal_entry e
 WHERE e.tenant_id = l.tenant_id AND e.id = l.entry_id
   AND e.origin = 'REVERSAL' AND l.entry_number IS DISTINCT FROM e.number;
ALTER TABLE journal_entry_line ENABLE TRIGGER journal_entry_line_append_only_tg;

ALTER TABLE journal_entry_line FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry FORCE ROW LEVEL SECURITY;
CREATE INDEX journal_entry_reversal_idx ON journal_entry (tenant_id, entry_date DESC, number DESC) WHERE type = 'RV';

-- 5 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE number_sequence NO FORCE ROW LEVEL SECURITY;
ALTER TABLE number_sequence DISABLE TRIGGER number_sequence_step_tg;
UPDATE number_sequence SET type = 'RV' WHERE type = 'AJ';
ALTER TABLE number_sequence ENABLE TRIGGER number_sequence_step_tg;
ALTER TABLE number_sequence FORCE ROW LEVEL SECURITY;

-- 2 (added back) --------------------------------------------------------------------------------------------------
-- A reversal says what it reverses, by id and by number, and is of type RV; nothing else names an entry it reverses.
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_reversal_ck CHECK (
  (origin = 'REVERSAL' AND type = 'RV' AND reversal_of IS NOT NULL AND reference IS NOT NULL AND reversal_of <> id)
  OR (origin <> 'REVERSAL' AND reversal_of IS NULL)
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_reversal_ck;

-- Which types each origin posts: a manual entry DI, AJ or AP; a reversal RV; the modules as before.
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_type_ck CHECK (
  (origin = 'MANUAL' AND type IN ('DI', 'AJ', 'AP')) OR (origin = 'REVERSAL' AND type = 'RV')
  OR (origin = 'TREASURY' AND type IN ('IN', 'EG', 'TB'))
  OR (origin = 'PURCHASING' AND type IN ('CO', 'EG')) OR (origin = 'SALES' AND type IN ('VE', 'IN', 'EG', 'TB'))
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_type_ck;
