-- T-ASOC S1, stage 3: the association's core (ADR-0030, V338:Q1, Q6; UC-ASO-001..014, BR-ASO-001..006, 010, 016, 033; owner module
-- `association`). A company is an association when it has a row in `association_settings`; the module's endpoints answer
-- ASO_NOT_ENABLED without it. Six tables:
--   * `association_settings`: the company's switch and the Gerencia's approval limit (cents; 0 sends every credit to the Junta).
--   * `association_account_default`: the account each association operation posts to by default (BR-ASO-002), one per key.
--   * `association_member`: the associates (BR-ASO-003, BR-ASO-004), with `association_member_guard`.
--   * `association_payroll_instruction`: the member's payroll deduction instruction, append-only (BR-ASO-005, BR-ASO-006).
--   * `association_rate_agreement`: the Board's rate agreements by band, append-only (BR-ASO-010).
--   * `association_log`: V338's "bitacora", append-only (a code and a JSON of codes and amounts, never text).
-- Standard columns: the three append-only tables carry their own who and when and no `version` or `updated_*` (db/CLAUDE.md, "Standard
-- columns"; db/SCHEMA_NOTES.md, "Tables without the full standard columns"). Money is integer cents, rates are basis points.
-- Business dates are read in America/Guatemala. The application role never deletes.

-- 1 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE association_settings (
  tenant_id        uuid        PRIMARY KEY REFERENCES tenant (id),
  approval_limit   bigint      NOT NULL DEFAULT 0 CHECK (approval_limit >= 0),
  limit_reference  text        CONSTRAINT association_settings_limit_ref_ck CHECK (char_length(limit_reference) BETWEEN 1 AND 200),
  limit_set_by     uuid,
  limit_set_at     timestamptz,
  created_at       timestamptz NOT NULL DEFAULT now(),
  created_by       uuid,
  updated_at       timestamptz NOT NULL DEFAULT now(),
  updated_by       uuid,
  version          bigint      NOT NULL DEFAULT 1
);

CREATE TABLE association_account_default (
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  key         text        NOT NULL CONSTRAINT association_account_default_key_ck CHECK (key IN (
                'SAVINGS_ORDINARY', 'SAVINGS_EXTRAORDINARY', 'EMPLOYER_CONTRIBUTION', 'EMPLOYER_RECEIVABLE', 'LOAN_FINANCIAMIENTO',
                'LOAN_EXTRAFINANCIAMIENTO', 'LOAN_BONO14', 'LOAN_AGUINALDO', 'INTEREST_INCOME')),
  account_id  uuid        NOT NULL,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid,
  PRIMARY KEY (tenant_id, key),
  CONSTRAINT association_account_default_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id)
);
CREATE INDEX association_account_default_account_ix ON association_account_default (tenant_id, account_id);

-- 2 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE association_member (
  id                    uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id             uuid        NOT NULL REFERENCES tenant (id),
  member_number         text        NOT NULL CONSTRAINT association_member_number_ck CHECK (member_number ~ '^ASO-[0-9]{6,}$'),
  employer_code         text        NOT NULL CONSTRAINT association_member_employer_code_ck
                                      CHECK (btrim(employer_code) = employer_code AND char_length(employer_code) BETWEEN 1 AND 20),
  legacy_code           text        CONSTRAINT association_member_legacy_code_ck
                                      CHECK (btrim(legacy_code) = legacy_code AND char_length(legacy_code) BETWEEN 1 AND 20),
  name                  text        NOT NULL CONSTRAINT association_member_name_ck
                                      CHECK (btrim(name) = name AND char_length(name) BETWEEN 1 AND 200 AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  position              text        CONSTRAINT association_member_position_ck CHECK (char_length(position) BETWEEN 1 AND 100),
  area                  text        CONSTRAINT association_member_area_ck CHECK (char_length(area) BETWEEN 1 AND 100),
  work_email            text        CONSTRAINT association_member_email_ck CHECK (char_length(work_email) BETWEEN 3 AND 200),
  phone                 text        CONSTRAINT association_member_phone_ck CHECK (char_length(phone) BETWEEN 1 AND 30),
  address               text        CONSTRAINT association_member_address_ck CHECK (char_length(address) BETWEEN 1 AND 300),
  hired_on              date,
  affiliated_on         date,
  left_on               date,
  status                text        NOT NULL DEFAULT 'POR_CONFIRMAR'
                                      CONSTRAINT association_member_status_ck CHECK (status IN ('POR_CONFIRMAR', 'ACTIVO', 'INACTIVO')),
  bank_code             text        CONSTRAINT association_member_bank_code_ck CHECK (bank_code ~ '^[A-Z0-9_]{2,20}$'),
  bank_name             text        CONSTRAINT association_member_bank_name_ck CHECK (char_length(bank_name) BETWEEN 1 AND 80),
  bank_account_type     text        CONSTRAINT association_member_bank_type_ck CHECK (bank_account_type IN ('MONETARIA', 'AHORRO')),
  bank_account_number   text        CONSTRAINT association_member_bank_number_ck CHECK (bank_account_number ~ '^[0-9][0-9 -]{4,32}[0-9]$'),
  bank_set_by           uuid,
  bank_set_at           timestamptz,
  bank_verified_by      uuid,
  bank_verified_at      timestamptz,
  created_at            timestamptz NOT NULL DEFAULT now(),
  created_by            uuid,
  updated_at            timestamptz NOT NULL DEFAULT now(),
  updated_by            uuid,
  version               bigint      NOT NULL DEFAULT 1,
  CONSTRAINT association_member_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT association_member_number_uq UNIQUE (tenant_id, member_number),
  CONSTRAINT association_member_employer_code_uq UNIQUE (tenant_id, employer_code),
  -- BR-ASO-004: the bank details are given whole or not at all; a verification needs them and the person who set them.
  CONSTRAINT association_member_bank_whole_ck CHECK (
    (bank_code IS NULL) = (bank_name IS NULL) AND (bank_code IS NULL) = (bank_account_type IS NULL)
    AND (bank_code IS NULL) = (bank_account_number IS NULL)),
  CONSTRAINT association_member_verified_ck CHECK (
    (bank_verified_by IS NULL) = (bank_verified_at IS NULL) AND (bank_verified_by IS NULL OR bank_code IS NOT NULL))
);
CREATE UNIQUE INDEX association_member_legacy_code_uq ON association_member (tenant_id, legacy_code) WHERE legacy_code IS NOT NULL;
-- UC-ASO-003: the list by name, then id.
CREATE INDEX association_member_name_ix ON association_member (tenant_id, name, id);

-- BR-ASO-003 and BR-ASO-004, kept by the database as well as by the application.
CREATE FUNCTION association_member_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  -- The application's day: updated_at is stamped from its Clock (db/CLAUDE.md, "Times the application decides on"), never SQL now().
  today date := (NEW.updated_at AT TIME ZONE 'America/Guatemala')::date;
  bank_changed boolean;
BEGIN
  IF NEW.status = 'ACTIVO' AND (NEW.affiliated_on IS NULL OR NEW.affiliated_on > today
       OR (NEW.hired_on IS NOT NULL AND NEW.hired_on > NEW.affiliated_on)) THEN
    RAISE EXCEPTION 'association_member %: an ACTIVO member needs an affiliation date from the hire date to today', NEW.member_number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'INACTIVO' AND (NEW.left_on IS NULL OR NEW.left_on > today
       OR (NEW.affiliated_on IS NOT NULL AND NEW.left_on < NEW.affiliated_on)) THEN
    RAISE EXCEPTION 'association_member %: an INACTIVO member needs a leaving date from the affiliation date to today', NEW.member_number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.left_on IS NOT NULL AND NEW.status <> 'INACTIVO' THEN
    RAISE EXCEPTION 'association_member %: a leaving date only on an INACTIVO member', NEW.member_number USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    bank_changed := NEW.bank_code IS NOT NULL;
  ELSE
    bank_changed := (NEW.bank_code, NEW.bank_account_type, NEW.bank_account_number)
                    IS DISTINCT FROM (OLD.bank_code, OLD.bank_account_type, OLD.bank_account_number);
  END IF;
  IF bank_changed THEN
    -- A change of the details stamps who and when, and clears the verification (BR-ASO-004).
    NEW.bank_set_by := CASE WHEN NEW.bank_code IS NULL THEN NULL ELSE COALESCE(NEW.updated_by, NEW.created_by) END;
    NEW.bank_set_at := CASE WHEN NEW.bank_code IS NULL THEN NULL ELSE NEW.updated_at END;
    IF TG_OP = 'UPDATE' AND NEW.bank_verified_by IS DISTINCT FROM OLD.bank_verified_by AND NEW.bank_verified_by IS NOT NULL THEN
      RAISE EXCEPTION 'association_member %: the details cannot change and be verified in one update', NEW.member_number
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.bank_verified_by := NULL;
    NEW.bank_verified_at := NULL;
  ELSIF TG_OP = 'UPDATE' AND NEW.bank_verified_by IS NOT NULL AND NEW.bank_verified_by IS DISTINCT FROM OLD.bank_verified_by THEN
    -- The verifier is not whoever last set the details (BR-ASO-004, BR-APR-002).
    IF NEW.bank_verified_by = NEW.bank_set_by THEN
      RAISE EXCEPTION 'association_member %: the bank details are verified by another person than whoever set them', NEW.member_number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER association_member_guard_tg BEFORE INSERT OR UPDATE ON association_member
  FOR EACH ROW EXECUTE FUNCTION association_member_guard();

-- 3 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE association_payroll_instruction (
  id               uuid        PRIMARY KEY DEFAULT uuidv7(),
  -- The order of writing: the latest of a month is the one with the highest seq (a version 7 id is random within a millisecond).
  seq              bigint      GENERATED ALWAYS AS IDENTITY,
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  member_id        uuid        NOT NULL,
  effective_month  text        NOT NULL CONSTRAINT association_instruction_month_ck CHECK (effective_month ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
  state            text        NOT NULL CONSTRAINT association_instruction_state_ck CHECK (state IN ('PENDIENTE', 'HABILITADA', 'SUSPENDIDA')),
  base_salary      bigint      NOT NULL DEFAULT 0 CHECK (base_salary >= 0),
  ordinary_bps     integer     NOT NULL DEFAULT 0 CHECK (ordinary_bps BETWEEN 0 AND 10000),
  extra_mode       text        NOT NULL DEFAULT 'NO_APLICA' CONSTRAINT association_instruction_extra_mode_ck
                                 CHECK (extra_mode IN ('NO_APLICA', 'PORCENTAJE', 'MONTO_FIJO')),
  extra_bps        integer     CONSTRAINT association_instruction_extra_bps_ck CHECK (extra_bps BETWEEN 0 AND 2700),
  extra_amount     bigint      CONSTRAINT association_instruction_extra_amount_ck CHECK (extra_amount >= 0),
  other_amount     bigint      NOT NULL DEFAULT 0 CHECK (other_amount >= 0),
  other_label      text        CONSTRAINT association_instruction_other_label_ck CHECK (char_length(other_label) BETWEEN 1 AND 100),
  created_at       timestamptz NOT NULL DEFAULT now(),
  created_by       uuid,
  CONSTRAINT association_instruction_member_fk FOREIGN KEY (tenant_id, member_id) REFERENCES association_member (tenant_id, id),
  CONSTRAINT association_instruction_extra_ck CHECK (
    (extra_mode = 'NO_APLICA' AND extra_bps IS NULL AND extra_amount IS NULL)
    OR (extra_mode = 'PORCENTAJE' AND extra_bps IS NOT NULL AND extra_amount IS NULL)
    OR (extra_mode = 'MONTO_FIJO' AND extra_bps IS NULL AND extra_amount IS NOT NULL)),
  CONSTRAINT association_instruction_other_ck CHECK (other_amount = 0 OR other_label IS NOT NULL),
  CONSTRAINT association_instruction_enabled_ck CHECK (state <> 'HABILITADA' OR (base_salary > 0 AND ordinary_bps >= 300))
);
-- UC-ASO-010: a member's history, the latest first.
CREATE INDEX association_instruction_member_ix ON association_payroll_instruction (tenant_id, member_id, effective_month DESC, seq DESC);

-- BR-ASO-005: a month is never before the last one's; an enabled instruction needs an active member and a month from the affiliation's.
CREATE FUNCTION association_instruction_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  member public.association_member%ROWTYPE;
  last_month text;
BEGIN
  SELECT * INTO member FROM public.association_member WHERE tenant_id = NEW.tenant_id AND id = NEW.member_id FOR NO KEY UPDATE;
  SELECT max(i.effective_month) INTO last_month FROM public.association_payroll_instruction i
    WHERE i.tenant_id = NEW.tenant_id AND i.member_id = NEW.member_id;
  IF last_month IS NOT NULL AND NEW.effective_month < last_month THEN
    RAISE EXCEPTION 'association_payroll_instruction: the month % is before the last one, %', NEW.effective_month, last_month
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.state = 'HABILITADA' AND (member.status <> 'ACTIVO' OR NEW.effective_month < to_char(member.affiliated_on, 'YYYY-MM')) THEN
    RAISE EXCEPTION 'association_payroll_instruction: an enabled instruction needs an active member and a month from its affiliation'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER association_instruction_guard_tg BEFORE INSERT ON association_payroll_instruction
  FOR EACH ROW EXECUTE FUNCTION association_instruction_guard();

-- 4 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE association_rate_agreement (
  id             uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id      uuid        NOT NULL REFERENCES tenant (id),
  band           text        NOT NULL CONSTRAINT association_rate_band_ck CHECK (band IN (
                   'HASTA_100K', 'TRAMO_100K_101K', 'MAYOR_101K', 'VEHICULO', 'RENDIMIENTO_AHORRO')),
  -- Null only in the seed's initial rows ("Por definir": the band cannot be formalised until an agreement names a rate).
  rate_bps       integer     CONSTRAINT association_rate_bps_ck CHECK (rate_bps BETWEEN 1 AND 10000),
  effective_on   date        NOT NULL,
  previous_bps   integer     CONSTRAINT association_rate_previous_ck CHECK (previous_bps BETWEEN 1 AND 10000),
  act_reference  text        NOT NULL CONSTRAINT association_rate_act_ck CHECK (btrim(act_reference) = act_reference AND char_length(act_reference) BETWEEN 1 AND 100),
  reason         text        NOT NULL CONSTRAINT association_rate_reason_ck CHECK (char_length(reason) BETWEEN 1 AND 500),
  recorded_by    uuid,
  recorded_at    timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT association_rate_agreement_uq UNIQUE (tenant_id, band, act_reference, effective_on)
);
CREATE INDEX association_rate_band_ix ON association_rate_agreement (tenant_id, band, effective_on DESC, id DESC);

-- BR-ASO-010: a row dated before a later row of its band is refused.
CREATE FUNCTION association_rate_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  -- Two writers of one company's rates take turns on the settings row (UC-ASO-012 takes it first too).
  PERFORM 1 FROM public.association_settings WHERE tenant_id = NEW.tenant_id FOR NO KEY UPDATE;
  IF EXISTS (SELECT 1 FROM public.association_rate_agreement r
             WHERE r.tenant_id = NEW.tenant_id AND r.band = NEW.band AND r.effective_on > NEW.effective_on) THEN
    RAISE EXCEPTION 'association_rate_agreement: a later agreement of the band % exists', NEW.band USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER association_rate_guard_tg BEFORE INSERT ON association_rate_agreement
  FOR EACH ROW EXECUTE FUNCTION association_rate_guard();

-- 5 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE association_log (
  id            uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id     uuid        NOT NULL REFERENCES tenant (id),
  at            timestamptz NOT NULL DEFAULT now(),
  actor         uuid,
  seat          text,
  event         text        NOT NULL CONSTRAINT association_log_event_ck CHECK (event ~ '^[a-z_.]{3,60}$'),
  subject_type  text        NOT NULL CONSTRAINT association_log_subject_type_ck CHECK (subject_type ~ '^[A-Z_]{2,40}$'),
  subject_id    uuid,
  detail        jsonb       NOT NULL DEFAULT '{}'::jsonb,
  flag          boolean     NOT NULL DEFAULT false
);
CREATE INDEX association_log_at_ix ON association_log (tenant_id, at DESC, id DESC);

-- 6 ---------------------------------------------------------------------------------------------------------------
DO $$
DECLARE
  t text;
BEGIN
  FOREACH t IN ARRAY ARRAY['association_settings', 'association_account_default', 'association_member',
                           'association_payroll_instruction', 'association_rate_agreement', 'association_log']
  LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    EXECUTE format('CREATE POLICY %I ON %I USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant())',
                   t || '_isolation', t);
    EXECUTE format('GRANT SELECT ON %I TO bba_app', t);
  END LOOP;
END
$$;

-- The settings row is created by the seed (and, later, onboarding); the application changes the limit and the audit columns.
GRANT UPDATE (approval_limit, limit_reference, limit_set_by, limit_set_at, updated_at, updated_by, version) ON association_settings TO bba_app;
GRANT INSERT, UPDATE (account_id, updated_at, updated_by) ON association_account_default TO bba_app;
GRANT INSERT (id, tenant_id, member_number, employer_code, legacy_code, name, position, area, work_email, phone, address, hired_on,
              affiliated_on, left_on, status, bank_code, bank_name, bank_account_type, bank_account_number, created_at, created_by,
              updated_at, updated_by)
  ON association_member TO bba_app;
GRANT UPDATE (employer_code, legacy_code, name, position, area, work_email, phone, address, hired_on, affiliated_on, left_on, status,
              bank_code, bank_name, bank_account_type, bank_account_number, bank_verified_by, bank_verified_at, updated_at, updated_by,
              version)
  ON association_member TO bba_app;
GRANT INSERT ON association_payroll_instruction TO bba_app;
GRANT INSERT ON association_rate_agreement TO bba_app;
GRANT INSERT ON association_log TO bba_app;
