-- UC-JRN-001 (a manual entry may carry the reference of the document behind it), UC-FIN-002 (shown in the journal book);
-- BR-JRN-005 and BR-JRN-008 (a reversal still names the entry it reverses).
-- From the review of the prototype (docs/reviews/2026-11-20-prototype-coverage.md, P2): the prototype's entry form has a
-- "Referencia" field (L9016), stores it (L2853) and prints it in the journal book. Until now only a reversal could carry one.
--
-- 1. `journal_entry_reversal_ck` no longer requires an entry that is not a reversal to have no reference. A reversal still
--    names what it reverses by id and by number (`journal_entry_insert_guard` checks the number is its original's).
-- 2. A reference is never blank, has no spaces at its ends and holds no control character (U+0001-U+001F, U+007F-U+009F,
--    written as a range so the check does not depend on the database's locale). The API refuses the same characters
--    (`JsonBody.string(singleLine = true)`), so a reference it accepts is never refused here. The length limit (30) stays as
--    it was (`journal_entry_reference_check`).
--
-- Flyway runs the file in one transaction, so the exclusive lock the first statement takes on the table is held until the
-- whole migration commits, through both validations: reads and writes wait for it. Every existing row passes (the old check
-- implies the new one, and no row has a reference that is not a reversal's number) and the table is small today.

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_reversal_ck;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_reversal_ck CHECK (
  (origin = 'REVERSAL' AND type = 'AJ' AND reversal_of IS NOT NULL AND reference IS NOT NULL AND reversal_of <> id)
  OR (origin <> 'REVERSAL' AND reversal_of IS NULL)
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_reversal_ck;

-- 2 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_reference_ck CHECK (
  reference IS NULL OR (btrim(reference) = reference AND reference <> '' AND reference !~ '[\x01-\x1f\x7f-\x9f]')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_reference_ck;
