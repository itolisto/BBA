-- A match of book items alone (increment 10a-2, the user's decision of 2026-11-27, answer 2 to the 10a-2 design). Owning module:
-- treasury (package treasury.rec). Implements: UC-TRE-011 A5, BR-TRE-011 as revised (two or more book items of the statement's
-- bank account whose amounts add up to zero are matched together with no statement line: a deposit the bank never credited and its
-- FALTANTE correction, UC-POS-010 A5; any entry and its later correcting entry on the bank's ledger account).
--
-- Three checks of bank_match (V20261126130100__tre_bank_statement) widened, nothing else:
--
--   bank_match_line_count_ck   line_count BETWEEN 1 AND 200            ->  line_count BETWEEN 0 AND 200
--   bank_match_shape_ck        line_count = 1 OR item_count = 1        ->  (line_count >= 1 AND (line_count = 1 OR item_count = 1))
--                                                                          OR (line_count = 0 AND item_count >= 2 AND total = 0)
--   bank_match_total_ck        total <> 0                              ->  total <> 0 OR line_count = 0
--
-- The third is not in the design (UC-TRE-011 "For the build" named the first two): a match of no line totals zero, which the old
-- total check refused (the departure is recorded in UC-TRE-011, "For the build", with the build; db-reviewer 2026-11-27, W3). With lines a match still totals something other than zero, as before
-- (every line's amount is not zero and a match of lines is one to many or many to one, so its total is a line's sum; the old
-- check kept it, the new one keeps it for line_count >= 1). A match of no line and one item is refused by the shape: the old
-- shape let `item_count = 1` pass whatever the lines, which with line_count 0 would have been a match of one item alone.
--
-- Unchanged and enough for the rest (read again for this change):
-- - bank_match_check (deferred, per match): lines.n = line_count (0), items.n = item_count, Σ lines (0) = total = Σ items, so a
--   match of no line commits only when its items add up to zero; each item on the statement's bank's ledger account, not a
--   reversal, dated on or before the month end, POSTED when made; one live match per item (bank_match_item_line_uq).
-- - bank_match_guard: made and removed only in an ABIERTO statement whose previous is CERRADO (or the account's first).
-- - bank_statement_close_verify: every live match of a closed statement names POSTED entries; the outstanding lines are the
--   pending lines (a match of no line holds none).
-- - journal_entry_reconciled_guard (BR-TRE-013): an entry with a line in a live match of a CERRADO statement is not voided,
--   whatever the match holds.
--
-- bank_match holds the matches of every tenant; each ALTER takes an ACCESS EXCLUSIVE lock until the migration commits. The checks
-- are added NOT VALID and validated (every existing row passes the wider check); validation reads the table without RLS, so no
-- FORCE is lifted. No new index: the queries are the match's own (by its id, by its statement).

ALTER TABLE bank_match DROP CONSTRAINT bank_match_line_count_ck;
ALTER TABLE bank_match ADD CONSTRAINT bank_match_line_count_ck CHECK (line_count BETWEEN 0 AND 200) NOT VALID;
ALTER TABLE bank_match VALIDATE CONSTRAINT bank_match_line_count_ck;

-- BR-TRE-011: one to one, one to many or many to one, never many to many; or (10a-2) two or more book items alone adding up to zero.
ALTER TABLE bank_match DROP CONSTRAINT bank_match_shape_ck;
ALTER TABLE bank_match ADD CONSTRAINT bank_match_shape_ck CHECK (
  (line_count >= 1 AND (line_count = 1 OR item_count = 1))
  OR (line_count = 0 AND item_count >= 2 AND total = 0)
) NOT VALID;
ALTER TABLE bank_match VALIDATE CONSTRAINT bank_match_shape_ck;

ALTER TABLE bank_match DROP CONSTRAINT bank_match_total_ck;
ALTER TABLE bank_match ADD CONSTRAINT bank_match_total_ck CHECK (total <> 0 OR line_count = 0) NOT VALID;
ALTER TABLE bank_match VALIDATE CONSTRAINT bank_match_total_ck;
