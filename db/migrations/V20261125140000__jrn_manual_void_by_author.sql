-- Whoever posted a manual journal entry cannot void it (BR-APR-007, Draft, the user's decision 2026-11-25, "Refuse for every void").
-- Owning module: ledger. Implements: UC-JRN-004 (E11). The application refuses it first (JournalService.void,
-- `ledger.api.refuseVoidByAuthor`, JRN_VOID_BY_AUTHOR); this is the database's half, for every writer, the owner role included
-- (TC-JRN-004-24).
--
-- journal_entry_void_only, replaced (its sixth definition, after V20261122100000__jrn_entry_document, the text live before this
-- migration). The only change, one test added after the reversal's (BR-JRN-008):
--
--   +  -- BR-APR-007: whoever posted a manual entry cannot void it. A void names its voider in updated_by (NOT NULL; the table has
--   +  -- no voided_by), so an owner's UPDATE that leaves the trace as it was is refused too.
--   +  IF OLD.origin = 'MANUAL' AND NEW.updated_by = OLD.created_by THEN
--   +    RAISE EXCEPTION 'journal_entry %: whoever posted a manual entry cannot void it (BR-APR-007)', OLD.number;
--   +  END IF;
--
-- Only MANUAL entries: a document's entry (origin TREASURY, PURCHASING or SALES) is voided through its document, whose own guard
-- applies the rule to the document's author (a supplier payment's entry is posted by its approver, a sale's reversal on a rejection
-- runs as the issuer: neither is the person the rule names); a REVERSAL is never voided. The rows already voided are not judged
-- again: the guard runs on the transition. Replaced with CREATE OR REPLACE, which keeps its trigger (db/CLAUDE.md, "Migrations").
-- Its messages keep the function's style (no SQLSTATE of their own); none reaches a client (the application answers first).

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
  -- BR-APR-007: whoever posted a manual entry cannot void it. A void names its voider in updated_by (NOT NULL; the table has
  -- no voided_by), so an owner's UPDATE that leaves the trace as it was is refused too.
  IF OLD.origin = 'MANUAL' AND NEW.updated_by = OLD.created_by THEN
    RAISE EXCEPTION 'journal_entry %: whoever posted a manual entry cannot void it (BR-APR-007)', OLD.number;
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

-- No grant: the application already updates updated_by on a void; the function keeps its trigger and its owner.
