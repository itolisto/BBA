-- A journal entry that names a bank movement is checked when it is inserted, not only when its status changes. Owning module:
-- treasury. Implements: BR-TRE-006 (UC-TRE-007, UC-TRE-008); security review of 2026-11-23, finding L1.
--
-- V20261122100100 checked the journal's side only on `UPDATE OF status`, so an entry inserted with `document_type =
-- 'BANK_MOVEMENT'` and no movement (a future bug in a caller of Postings.post, or a hand-written repair) would have committed,
-- and could then never be voided: the journal refuses it (UC-JRN-004 E10) and no movement leads to it. The check function now
-- also requires the named movement to point back at this very entry, and the trigger fires on insert too. A reversal carries no
-- document and is not checked. The function is redefined here, in a versioned migration, because a trigger depends on it
-- (db/CLAUDE.md, "Migrations"); its definition in V20261122100100 is superseded.

CREATE OR REPLACE FUNCTION journal_entry_bank_movement_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (
       SELECT 1 FROM public.bank_movement m
        WHERE m.tenant_id = NEW.tenant_id AND m.id = NEW.document_id AND m.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a bank movement is that movement''s entry (BR-TRE-006)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.bank_movement_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

DROP TRIGGER journal_entry_bank_movement_tg ON journal_entry;
CREATE CONSTRAINT TRIGGER journal_entry_bank_movement_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'BANK_MOVEMENT') EXECUTE FUNCTION journal_entry_bank_movement_check();

-- Cost: one more deferred check per bank movement recorded, an index lookup on bank_movement's primary key (tenant_id, id)
-- and the agreement check that the movement's own trigger already runs; no other entry type is affected (the WHEN clause).
