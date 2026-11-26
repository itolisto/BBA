-- A bank movement may not post against an account a system role names, the cash account included (BR-TRE-005 as revised by the
-- user, 2026-11-26, increment 7d: cash reaches a bank only through a cash session's deposit, BR-POS-002). Owning module: treasury.
-- Implements: UC-TRE-007 (E4, REFERENCE_NOT_ALLOWED on counterpartAccountId; TC-POS-004-11). The application refuses it first
-- (BankMovementService's counterpart check, which no longer exempts the CASH role); this is the database's half, for every
-- writer, the owner role included.
--
-- Until now the database kept no part of BR-TRE-005: only the application checked the other side. The design (UseCase-POS.md,
-- "Implementation Status") asks the movement's counterpart check to refuse the cash account; this migration adds that check to the
-- guard's INSERT branch, with the role clause of the revised rule (any system role, which the application refuses as well). The
-- other clauses of BR-TRE-005 (a grouping account, a bank account's ledger account, the group of a controlled account, an inactive
-- account) stay the application's, as before. On insert only: the movements recorded before 7d against the cash account are not
-- judged again and can still be voided (the guard's UPDATE branch is unchanged). The role is read without a lock: a role named
-- at the same moment as a movement is recorded can pass both (the race noted for BR-TRE-005, db-reviewer I3, 2026-11-22).
--
-- bank_movement_guard, replaced (its third definition, after V20261125140100__tre_movement_void_by_author, the text live before
-- this migration). The only change, in the INSERT branch after the status and version test:
--
--   +    -- BR-TRE-005 (revised 2026-11-26): the other side of a deposit or a bank note is not an account a system role names,
--   +    -- the cash account included.
--   +    IF NEW.counterpart_account_id IS NOT NULL AND EXISTS (
--   +         SELECT 1 FROM public.system_account s
--   +          WHERE s.tenant_id = NEW.tenant_id AND s.account_id = NEW.counterpart_account_id) THEN
--   +      RAISE EXCEPTION 'bank_movement: the other side is not an account a system role names (BR-TRE-005)'
--   +        USING ERRCODE = 'check_violation';
--   +    END IF;
--
-- Replaced with CREATE OR REPLACE, which keeps its trigger (db/CLAUDE.md, "Migrations"). Cost: one lookup per movement recorded
-- through system_account_account_idx (tenant_id, account_id), a handful of rows per tenant.

CREATE OR REPLACE FUNCTION bank_movement_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'REGISTRADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'bank_movement: a movement is inserted REGISTRADO at version 1' USING ERRCODE = 'check_violation';
    END IF;
    -- BR-TRE-005 (revised 2026-11-26): the other side of a deposit or a bank note is not an account a system role names,
    -- the cash account included.
    IF NEW.counterpart_account_id IS NOT NULL AND EXISTS (
         SELECT 1 FROM public.system_account s
          WHERE s.tenant_id = NEW.tenant_id AND s.account_id = NEW.counterpart_account_id) THEN
      RAISE EXCEPTION 'bank_movement: the other side is not an account a system role names (BR-TRE-005)'
        USING ERRCODE = 'check_violation';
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
