-- A change of an employee's linked user clears its bank verification (slice 14b stage 4, decided under the user's standing
-- decision of 2026-12-11). Owning module: partners (package partners.emp). Implements: BR-SUP-023 (as widened 2026-12-11),
-- UC-SUP-013 (a change of `userId` clears the verification, as a change of the details does).
--
-- Replaces `employee_guard()` (`CREATE OR REPLACE`; its trigger `employee_guard_tg` and the table's grants are kept), restated
-- whole from `V20261211120200__sup_employee_linked_verify`'s text with one added arm, in the branch with no change of the bank
-- details and before the other verification arms: when `user_id` changes (link, unlink or relink), the update must leave
-- `bank_verified` false, or it is refused (a verified row whose link changes with the flag kept, and a link change that switches
-- it on); the verifier and its time are then cleared by the guard, since `bba_app` holds no privilege on them. Unlike a change of
-- the details, where the guard clears the flag itself, here the writer clears it (the coordinator's call, 2026-12-11); the
-- service writes `bank_verified = false` in the same update. Without this arm, the existing refusal of a verification cleared
-- with no change of the details would refuse that very update.
--
-- What it closes of the residuals `V20261211120200` names: a verification never survives a later link or relink, so no row is
-- ever linked to a user and verified by that user. What stays: a holder of `employee.update` and `employee.verify` may unlink
-- themselves and verify the row in the next request while it stays unlinked (the unlink has nothing to clear on an unverified
-- row); linking them back clears it again. The `employee.update` audit event records each change of `userId`.
-- No table, index, trigger or grant changes; no definer function.

CREATE OR REPLACE FUNCTION employee_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  bank_changed boolean;
  link_changed boolean;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 OR NEW.status <> 'ACTIVO' OR NEW.bank_verified OR NEW.bank_verified_by IS NOT NULL
       OR NEW.bank_verified_at IS NOT NULL OR NEW.status_reason IS NOT NULL OR NEW.status_changed_at IS NOT NULL
       OR NEW.status_changed_by IS NOT NULL THEN
      RAISE EXCEPTION 'employee %: a new employee is ACTIVO, unverified, at version 1 (BR-SUP-023)', NEW.code
        USING ERRCODE = 'check_violation';
    END IF;
    -- Its bank details, when it has any, were set by its creator.
    IF NEW.bank_code IS NOT NULL OR NEW.bank_name IS NOT NULL OR NEW.bank_account_type IS NOT NULL
       OR NEW.bank_account_number IS NOT NULL THEN
      NEW.bank_details_set_by := NEW.created_by;
      NEW.bank_details_set_at := NEW.created_at;
    ELSE
      NEW.bank_details_set_by := NULL;
      NEW.bank_details_set_at := NULL;
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.code <> OLD.code
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'employee %: id, tenant, code and creation never change', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'employee %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
  END IF;

  -- BR-SUP-023: a change of the bank details is stamped with its writer and clears the verification.
  bank_changed := (NEW.bank_code, NEW.bank_name, NEW.bank_account_type, NEW.bank_account_number)
                  IS DISTINCT FROM (OLD.bank_code, OLD.bank_name, OLD.bank_account_type, OLD.bank_account_number);
  IF bank_changed THEN
    IF NEW.bank_verified AND NOT OLD.bank_verified THEN
      RAISE EXCEPTION 'employee %: bank details are verified apart from their change (BR-SUP-023)', OLD.code
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.bank_details_set_by := NEW.updated_by;
    NEW.bank_details_set_at := NEW.updated_at;
    NEW.bank_verified := false;
    NEW.bank_verified_by := NULL;
    NEW.bank_verified_at := NULL;
  ELSE
    NEW.bank_details_set_by := OLD.bank_details_set_by;
    NEW.bank_details_set_at := OLD.bank_details_set_at;
    link_changed := NEW.user_id IS DISTINCT FROM OLD.user_id;
    IF link_changed THEN
      -- BR-SUP-023 (2026-12-11): a change of the linked user (link, unlink, relink) leaves the details unverified; the writer
      -- clears the flag in the same update, and switching it on with the change is refused alike.
      IF NEW.bank_verified THEN
        RAISE EXCEPTION 'employee %: a change of the linked user clears the bank verification (BR-SUP-023)', OLD.code
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.bank_verified_by := NULL;
      NEW.bank_verified_at := NULL;
    ELSIF NEW.bank_verified AND NOT OLD.bank_verified THEN
      IF NEW.status <> 'ACTIVO' OR OLD.status <> 'ACTIVO' THEN
        RAISE EXCEPTION 'employee %: only an active employee''s bank details are verified (BR-SUP-023)', OLD.code
          USING ERRCODE = 'check_violation';
      END IF;
      -- BR-SUP-023 (2026-12-11): never by the employee's own user, linked before or by this very update.
      IF NEW.updated_by IS NOT NULL
         AND (NEW.updated_by = NEW.user_id OR NEW.updated_by = OLD.user_id) THEN
        RAISE EXCEPTION 'employee %: an employee''s own user does not verify its bank details (BR-SUP-023)', OLD.code
          USING ERRCODE = 'check_violation';
      END IF;
      -- employee_verified_ck refuses the verifier who set them, and a verification of no details.
      NEW.bank_verified_by := NEW.updated_by;
      NEW.bank_verified_at := NEW.updated_at;
    ELSIF OLD.bank_verified AND NOT NEW.bank_verified THEN
      RAISE EXCEPTION 'employee %: a verification is cleared only by a change of the bank details (BR-SUP-023)', OLD.code
        USING ERRCODE = 'check_violation';
    ELSE
      NEW.bank_verified_by := OLD.bank_verified_by;
      NEW.bank_verified_at := OLD.bank_verified_at;
    END IF;
  END IF;

  -- UC-SUP-015: a status change carries its reason; its who and when are its writer's.
  IF NEW.status IS DISTINCT FROM OLD.status THEN
    IF NEW.status_reason IS NULL OR NEW.status_reason IS NOT DISTINCT FROM OLD.status_reason THEN
      RAISE EXCEPTION 'employee %: a status change has a reason of its own (BR-SUP-023)', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    NEW.status_changed_by := NEW.updated_by;
    NEW.status_changed_at := NEW.updated_at;
  ELSE
    IF NEW.status_reason IS DISTINCT FROM OLD.status_reason THEN
      RAISE EXCEPTION 'employee %: a reason changes only with the status (BR-SUP-023)', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    NEW.status_changed_by := OLD.status_changed_by;
    NEW.status_changed_at := OLD.status_changed_at;
  END IF;
  RETURN NEW;
END
$$;
