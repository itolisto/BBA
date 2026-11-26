-- Whoever recorded a bank movement cannot void it (BR-APR-007, Draft, the user's decision 2026-11-25, "Refuse for every void").
-- Owning module: treasury. Implements: UC-TRE-008 (E8). The application refuses it first (the movement's void,
-- `ledger.api.refuseVoidByAuthor`, JRN_VOID_BY_AUTHOR); this is the database's half, for every writer, the owner role included
-- (TC-TRE-008-08).
--
-- bank_movement_guard, replaced (its second definition, after V20261122100100__tre_bank_movement, the text live before this
-- migration). The only change, one test added after the frozen columns' and the version's:
--
--   +  -- BR-APR-007: whoever recorded the movement cannot void it (voided_by is set exactly when ANULADO, bank_movement_void_ck).
--   +  IF NEW.voided_by = OLD.created_by THEN
--   +    RAISE EXCEPTION 'bank_movement: whoever recorded a movement cannot void it (BR-APR-007)' USING ERRCODE = 'check_violation';
--   +  END IF;
--
-- bank_movement.created_by is nullable (V20261122100100): a movement with no created_by has no author to compare, and the test
-- passes for it. The movements already voided are not judged again: the guard runs on the transition, and ANULADO is terminal.
-- Replaced with CREATE OR REPLACE, which keeps its trigger (db/CLAUDE.md, "Migrations").

CREATE OR REPLACE FUNCTION bank_movement_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'REGISTRADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'bank_movement: a movement is inserted REGISTRADO at version 1' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status <> 'REGISTRADO' OR NEW.status <> 'ANULADO' THEN
    RAISE EXCEPTION 'bank_movement: the only change is REGISTRADO to ANULADO (BR-TRE-006)' USING ERRCODE = 'check_violation';
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.kind, NEW.bank_account_id, NEW.destination_bank_account_id, NEW.counterpart_account_id,
      NEW.movement_date, NEW.amount, NEW.bank_reference, NEW.concept, NEW.branch_id, NEW.cost_center_id, NEW.business_line_id,
      NEW.project_id, NEW.entry_id, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.kind, OLD.bank_account_id, OLD.destination_bank_account_id, OLD.counterpart_account_id,
      OLD.movement_date, OLD.amount, OLD.bank_reference, OLD.concept, OLD.branch_id, OLD.cost_center_id, OLD.business_line_id,
      OLD.project_id, OLD.entry_id, OLD.created_at, OLD.created_by) THEN
    RAISE EXCEPTION 'bank_movement: a void changes only the state, its reason, who and when' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'bank_movement: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded the movement cannot void it (voided_by is set exactly when ANULADO, bank_movement_void_ck).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'bank_movement: whoever recorded a movement cannot void it (BR-APR-007)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
