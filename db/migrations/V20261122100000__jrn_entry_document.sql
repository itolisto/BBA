-- An entry knows the document a module posted it for (ADR-0016). Owning module: ledger. Implements: UC-JRN-002/003 (the
-- `document` of an entry), UC-JRN-004 E10 (BR-JRN-014: such an entry is voided from its document), UC-TRE-007/008 (the first
-- module that posts); BR-NUM-001 (types IN, EG, TB).
--
-- 1. The document columns: type, id and purpose, all three set on a module's entry and all three empty on a manual entry and
--    on a reversal (the reversal points at its original, which carries the document). The origin decides which: MANUAL and
--    REVERSAL have none, TREASURY has a BANK_MOVEMENT. Each new module widens these checks with its own origin and documents.
-- 2. Types and origins: IN, EG and TB posted by TREASURY; a manual entry stays DI and a reversal AJ.
-- 3. One live entry per document and purpose: a unique index among the posted entries that have a document. A voided entry
--    leaves it, and a reversal has no document. It also serves Postings.voidFor's lookup of a document's live entries.
-- 4. The void guard keeps the document columns unchanged, like every other column a void does not touch.
--
-- The table holds the entries of every tenant; the ALTERs take an ACCESS EXCLUSIVE lock until the migration commits. Adding
-- nullable columns rewrites nothing; the checks are added NOT VALID and validated (every existing row is MANUAL or REVERSAL,
-- with no document, and passes).

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry
  ADD COLUMN document_type    text,
  ADD COLUMN document_id      uuid,
  ADD COLUMN document_purpose text;

ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_document_ck CHECK (
  (document_type IS NULL AND document_id IS NULL AND document_purpose IS NULL AND origin IN ('MANUAL', 'REVERSAL'))
  OR (origin = 'TREASURY' AND document_type = 'BANK_MOVEMENT' AND document_id IS NOT NULL AND document_purpose = 'MAIN')
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_ck;

-- 2 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_type_check;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_type_check CHECK (type IN ('DI', 'AJ', 'IN', 'EG', 'TB')) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_type_check;
ALTER TABLE journal_entry DROP CONSTRAINT journal_entry_origin_check;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_check CHECK (origin IN ('MANUAL', 'REVERSAL', 'TREASURY')) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_check;
-- Which types each origin posts (the reversal's AJ is journal_entry_reversal_ck's).
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_origin_type_ck CHECK (
  (origin = 'MANUAL' AND type = 'DI') OR origin = 'REVERSAL' OR (origin = 'TREASURY' AND type IN ('IN', 'EG', 'TB'))
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_origin_type_ck;

-- 3 ---------------------------------------------------------------------------------------------------------------
CREATE UNIQUE INDEX journal_entry_document_uq ON journal_entry (tenant_id, document_type, document_id, document_purpose)
  WHERE status = 'POSTED' AND document_type IS NOT NULL;

-- 4 ---------------------------------------------------------------------------------------------------------------
-- The definition of V20261120170200 with the three document columns in the unchanged tuple.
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
      NEW.total, NEW.line_count, NEW.reference, NEW.reversal_of, NEW.created_at, NEW.created_by, NEW.posting_seq,
      NEW.document_type, NEW.document_id, NEW.document_purpose)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.number, OLD.type, OLD.origin, OLD.entry_date, OLD.period_id, OLD.concept, OLD.currency,
      OLD.total, OLD.line_count, OLD.reference, OLD.reversal_of, OLD.created_at, OLD.created_by, OLD.posting_seq,
      OLD.document_type, OLD.document_id, OLD.document_purpose) THEN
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

-- No grant: the application inserts whole rows of journal_entry already, and a void updates none of the new columns.

-- Plan (db-reviewer 2026-11-22, the fixture of V20261122100100: 121 500 entries, 15 000 with a document): Postings.voidFor's
-- lookup of a document's live entries (JournalService.liveEntriesOf), with literals and as a generic plan: Index Scan on
-- journal_entry_document_uq (the partial predicate proven from document_type = $2), 1 row, 0.02 ms, 4 buffers. The index is
-- 1.3 MB for 15 000 documents.
