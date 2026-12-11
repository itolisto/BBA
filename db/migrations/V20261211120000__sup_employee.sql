-- The employee record EMP (slice 14b stage 4, gap G-15; the list `14-rest-v231.md`, decided under the user's standing decision of
-- 2026-12-11). Owning module: partners (package partners.emp). Implements: UC-SUP-010..015; BR-SUP-023 (the record: EMP, a unique
-- CUI, bank details verified by another person than who last set them, the verification cleared on their change), BR-NUM-002 (the
-- `EMP-YYYY-NNNNNN` code).
--
-- One row per employee of the company, a payee (14c-2), the custodian of a petty-cash fund (14c-3, through `user_id`) and the person
-- payroll's labour file names (20a, `payroll_employee.employee_id`). An employee is never deleted. The company's own payroll code
-- is payroll's, not here. Real people enter only through the company's own UI: seeds and tests use invented employees.
--
-- The guard holds for every role, `bba_owner` included, and stamps the traces itself rather than trusting the writer:
--   - an insert is ACTIVO, at version 1, unverified, with no status change; its bank details, when it has any, are set by its
--     creator (`bank_details_set_by` and `_at` are written from `created_by` and `created_at`, whatever the writer sent);
--   - id, tenant, code and creation never change, and every update raises the version by one;
--   - a change of any bank column (`bank_code`, `bank_name`, `bank_account_type`, `bank_account_number`) stamps who and when from
--     `updated_by` and `updated_at`, and clears the verification; switching the verification on in that same update is refused;
--   - the verification is switched on only while ACTIVO, never by `bank_details_set_by` (`employee_verified_ck`, a row check, so
--     no write of any role leaves a row verified by its setter), and its who and when are stamped from `updated_by` and `updated_at`;
--     it is switched off only by a change of the bank details;
--   - a status change stamps who and when from `updated_by` and `updated_at` and needs a new reason: one that differs from the
--     reason it replaces, since a reason left out of the update would carry the old one into the new change (db-reviewer
--     2026-12-11; UC-SUP-015 E2 refuses a reason that repeats the last one word for word); with no status change the reason may not
--     change, and its who and when keep their values.
-- The traces are the guard's alone: `bba_app` holds no privilege on `bank_details_set_by` and `_at`, `bank_verified_by` and `_at`,
-- `status_changed_by` and `_at`, so it cannot even try to write them; the application always writes `updated_at` and
-- `updated_by` from its clock and session, and they are what the guard stamps from. Clearing the three bank details keeps who last
-- set them (the change was theirs) and clears the verification.
-- `bank_code` comes from `org.api.BankInstitutions` with stage 14b-5 (null until then); it counts as a bank detail already, so 14b-5
-- adds its list without rewriting this guard. The bank details are all three or none (`employee_bank_complete_ck`).
--
-- Standard columns; the version goes up by one on every change. `user_id` names the company user who is this employee (optional,
-- one employee per user): a composite foreign key to auth's `app_user`, which is never deleted.
--
-- Indexes, each for a named query of UseCase-SUP.md:
--   - `employee_code_uq (tenant_id, code)`: UC-SUP-010's default sort and the lookup by code;
--   - `employee_cui_uq (tenant_id, cui)`: BR-SUP-023, a CUI unique among the company's employees, and UC-SUP-012 E3's lookup;
--   - `employee_status_idx (tenant_id, status, code)`: UC-SUP-010's status filter, in code order;
--   - `employee_name_idx (tenant_id, name, id)`: UC-SUP-010's sort by name;
--   - `employee_user_uq (tenant_id, user_id) WHERE user_id IS NOT NULL`: one employee per user, and the foreign key's index;
--   - `employee_tenant_id_uq (tenant_id, id)`: the target of the composite foreign keys of the tables that will name an employee
--     (a payment's line, 14c-2; a petty-cash fund, 14c-3; payroll's labour file, 20a).
-- A company has hundreds of employees (about 600 guards at the launch tenant); the search reads them through the tenant's index.

CREATE TABLE employee (
  id                    uuid        PRIMARY KEY,
  tenant_id             uuid        NOT NULL REFERENCES tenant (id),
  code                  text        NOT NULL CONSTRAINT employee_code_ck CHECK (code ~ '^EMP-[0-9]{4}-[0-9]{6,7}$'),
  name                  text        NOT NULL CONSTRAINT employee_name_ck
                                      CHECK (btrim(name) = name AND char_length(name) BETWEEN 1 AND 200
                                             AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  -- The DPI's CUI: 13 digits, leading zeros kept (BR-CLI-002's format).
  cui                   text        NOT NULL CONSTRAINT employee_cui_ck CHECK (cui ~ '^[0-9]{13}$'),
  -- Optional; BR-SUP-007's stored NIT: digits with an optional final K, no leading zero.
  nit                   text        CONSTRAINT employee_nit_ck CHECK (nit ~ '^[1-9][0-9]{0,11}[0-9K]$'),
  status                text        NOT NULL CONSTRAINT employee_status_ck CHECK (status IN ('ACTIVO', 'INACTIVO')),
  -- The last status change's reason, who and when; null while the status never changed.
  status_reason         text        CONSTRAINT employee_status_reason_ck
                                      CHECK (btrim(status_reason) = status_reason AND char_length(status_reason) BETWEEN 1 AND 500
                                             AND status_reason !~ '[\x01-\x08\x0b\x0c\x0e-\x1f\x7f-\x9f]'),
  status_changed_at     timestamptz,
  status_changed_by     uuid,
  bank_code             text        CONSTRAINT employee_bank_code_ck CHECK (bank_code ~ '^[A-Z0-9_]{2,20}$'),
  bank_name             text        CONSTRAINT employee_bank_name_ck
                                      CHECK (btrim(bank_name) = bank_name AND char_length(bank_name) BETWEEN 1 AND 80
                                             AND bank_name !~ '[\x01-\x1f\x7f-\x9f]'),
  bank_account_type     text        CONSTRAINT employee_bank_account_type_ck CHECK (bank_account_type IN ('MONETARIA', 'AHORRO')),
  bank_account_number   text        CONSTRAINT employee_bank_account_number_ck
                                      CHECK (btrim(bank_account_number) = bank_account_number
                                             AND char_length(bank_account_number) BETWEEN 1 AND 40
                                             AND bank_account_number !~ '[\x01-\x1f\x7f-\x9f]'),
  -- Who last set or changed the bank details, and when; null while they were never set (kept when they are cleared).
  bank_details_set_by   uuid,
  bank_details_set_at   timestamptz,
  bank_verified         boolean     NOT NULL DEFAULT false,
  bank_verified_by      uuid,
  bank_verified_at      timestamptz,
  user_id               uuid,
  created_at            timestamptz NOT NULL DEFAULT now(),
  created_by            uuid,
  updated_at            timestamptz NOT NULL DEFAULT now(),
  updated_by            uuid,
  version               bigint      NOT NULL DEFAULT 1,
  CONSTRAINT employee_status_change_ck CHECK (
    (status_reason IS NULL) = (status_changed_at IS NULL) AND (status_changed_at IS NULL) = (status_changed_by IS NULL)),
  -- The three details together or none; a bank code only with them.
  CONSTRAINT employee_bank_complete_ck CHECK (
    ((bank_name IS NULL) = (bank_account_type IS NULL) AND (bank_account_type IS NULL) = (bank_account_number IS NULL))
    AND (bank_code IS NULL OR bank_account_number IS NOT NULL)),
  CONSTRAINT employee_bank_set_ck CHECK (
    (bank_details_set_by IS NULL) = (bank_details_set_at IS NULL)
    AND (bank_account_number IS NULL OR bank_details_set_by IS NOT NULL)),
  -- BR-SUP-023: verified with its who and when, only over complete details, never by who last set them.
  CONSTRAINT employee_verified_ck CHECK (
    bank_verified = (bank_verified_by IS NOT NULL)
    AND (bank_verified_by IS NULL) = (bank_verified_at IS NULL)
    AND (NOT bank_verified OR (bank_account_number IS NOT NULL AND bank_verified_by IS DISTINCT FROM bank_details_set_by))),
  CONSTRAINT employee_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT employee_code_uq UNIQUE (tenant_id, code),
  CONSTRAINT employee_cui_uq UNIQUE (tenant_id, cui),
  CONSTRAINT employee_user_fk FOREIGN KEY (tenant_id, user_id) REFERENCES app_user (tenant_id, id)
);

CREATE INDEX employee_status_idx ON employee (tenant_id, status, code);
CREATE INDEX employee_name_idx ON employee (tenant_id, name, id);
CREATE UNIQUE INDEX employee_user_uq ON employee (tenant_id, user_id) WHERE user_id IS NOT NULL;

CREATE FUNCTION employee_guard() RETURNS trigger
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

CREATE TRIGGER employee_guard_tg
  BEFORE INSERT OR UPDATE ON employee
  FOR EACH ROW EXECUTE FUNCTION employee_guard();

-- An employee is never deleted, for the owner too.
CREATE TRIGGER employee_no_delete_tg BEFORE DELETE ON employee FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER employee_no_truncate_tg BEFORE TRUNCATE ON employee FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE employee ENABLE ROW LEVEL SECURITY;
ALTER TABLE employee FORCE ROW LEVEL SECURITY;
CREATE POLICY employee_isolation ON employee
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-SUP-012 inserts; UC-SUP-013..015 update the data, the status with its reason and the verification flag; the guard alone writes
-- the traces (no grant on them); nothing deletes. bank_code is granted now so stage 14b-5 needs no grant of its own.
GRANT SELECT ON employee TO bba_app;
GRANT INSERT (id, tenant_id, code, name, cui, nit, status, bank_code, bank_name, bank_account_type, bank_account_number, user_id,
  created_at, created_by, updated_at, updated_by) ON employee TO bba_app;
GRANT UPDATE (name, cui, nit, status, status_reason, bank_code, bank_name, bank_account_type, bank_account_number, bank_verified,
  user_id, updated_at, updated_by, version) ON employee TO bba_app;
