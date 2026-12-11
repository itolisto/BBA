-- An employee's own user never verifies its bank details (slice 14b stage 4, decided under the user's standing decision of
-- 2026-12-11). Owning module: partners (package partners.emp). Implements: BR-SUP-023 (as widened 2026-12-11), UC-SUP-014 E5.
--
-- Replaces `employee_guard()` (`CREATE OR REPLACE`; its trigger `employee_guard_tg` and the table's grants are kept), restated
-- whole from `V20261211120000__sup_employee`'s text with one added refusal: a verification (bank_verified switched on) whose writer,
-- `updated_by`, is the user linked to the employee, before or after the update (`OLD.user_id` or `NEW.user_id`), so neither linking
-- and verifying in one statement nor unlinking and verifying in one lets the employee verify their own details, even when someone
-- else set them. Who last set them stays barred by `employee_verified_ck`, unchanged.
--
-- The bar holds at the verification, on the link as it stands then. Two residuals, left open on purpose and reported to the user:
--   - linking a user later to an employee that user verified before (or unlinking, verifying and linking again) keeps that
--     verification: the details were checked by another person than the employee at the time;
--   - a person holding both `employee.update` and `employee.verify` (ADMIN) may unlink themselves in one request and verify in the
--     next, when someone else set the details.
-- UC-SUP-013 changes `user_id` and refuses nothing for it; its `employee.update` audit event records the change of `userId`.
-- Closing them would refuse a `user_id` change written by the old or the new linked user, or one naming the verifier while
-- verified: a new error flow of UC-SUP-013, not taken here.
-- An owner's write with no `updated_by` stamps no verifier, and `employee_verified_ck` refuses that verification on its own.
-- No table, index, trigger or grant changes; no definer function.

CREATE OR REPLACE FUNCTION employee_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  bank_changed boolean;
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
    IF NEW.bank_verified AND NOT OLD.bank_verified THEN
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
