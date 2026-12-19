-- T-ASOC S2, stage 1: the association's savings and contributions (ADR-0030, V338:Q1; UC-ASO-020..026, BR-ASO-007, BR-ASO-008,
-- BR-ASO-009; owner module `association`). One table:
--   * `association_saving`: a member's payroll savings of a month (`PLANILLA`: the salary, the ordinary and extraordinary savings
--     the member saved and the employer's contribution, confirmed by HR), a deposit (`DEPOSITO`) or a withdrawal (`RETIRO`) of ordinary
--     or extraordinary savings. Append-only but voidable: once written only `status`, the void's who, when and reason, and the
--     audit columns change (`association_saving_guard`). Amounts are signed integer cents, negative for a `RETIRO`.
-- A member's balances are the sums of its `REGISTRADO` rows. BR-ASO-008 (no balance below zero at any date) needs the whole history, so
-- the application checks it under the member's row lock (`FOR NO KEY UPDATE`, then the savings rows); a `CHECK` cannot read other rows
-- and a trigger that replays the history would repeat the application, so the database keeps the row-level shape only: the signs per
-- kind, the channel, the flag and its reason, the void's three columns, one live `PLANILLA` per member and month (a partial unique
-- index), and, in the guard, the member's status, the date's range and who may void.
-- `month` is stored (`YYYY-MM`, checked equal to the date's) so that the partial index names plain columns, never an expression.
-- `entry_id` is S6's (the posting to the ledger): no foreign key and no application grant yet; the guard lets it be set once.
-- Standard columns: the full set (`version`, `updated_*`), since a void is an update. Business dates are read in America/Guatemala.
-- The application role never deletes.

-- 1 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE association_saving (
  id             uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id      uuid        NOT NULL REFERENCES tenant (id),
  saving_number  text        NOT NULL CONSTRAINT association_saving_number_ck CHECK (saving_number ~ '^AH-[0-9]{6,}$'),
  member_id      uuid        NOT NULL,
  kind           text        NOT NULL CONSTRAINT association_saving_kind_ck CHECK (kind IN ('PLANILLA', 'DEPOSITO', 'RETIRO')),
  channel        text        CONSTRAINT association_saving_channel_ck CHECK (channel IN ('CAJA', 'BANCO', 'TRANSFERENCIA')),
  saving_date    date        NOT NULL,
  month          text        NOT NULL CONSTRAINT association_saving_month_ck CHECK (month = to_char(saving_date::timestamp, 'YYYY-MM')),
  reference      text        NOT NULL CONSTRAINT association_saving_reference_ck
                               CHECK (btrim(reference) = reference AND char_length(reference) BETWEEN 1 AND 60 AND reference !~ '[\x01-\x1f\x7f-\x9f]'),
  ordinary       bigint      NOT NULL DEFAULT 0,
  extraordinary  bigint      NOT NULL DEFAULT 0,
  employer       bigint      NOT NULL DEFAULT 0,
  salary         bigint      CONSTRAINT association_saving_salary_ck CHECK (salary > 0),
  flagged        boolean     NOT NULL DEFAULT false,
  reason         text        CONSTRAINT association_saving_reason_ck CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 300),
  status         text        NOT NULL DEFAULT 'REGISTRADO' CONSTRAINT association_saving_status_ck CHECK (status IN ('REGISTRADO', 'ANULADO')),
  entry_id       uuid,
  voided_by      uuid,
  voided_at      timestamptz,
  void_reason    text        CONSTRAINT association_saving_void_reason_ck CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 300),
  created_at     timestamptz NOT NULL DEFAULT now(),
  created_by     uuid,
  updated_at     timestamptz NOT NULL DEFAULT now(),
  updated_by     uuid,
  version        bigint      NOT NULL DEFAULT 1,
  CONSTRAINT association_saving_member_fk FOREIGN KEY (tenant_id, member_id) REFERENCES association_member (tenant_id, id),
  CONSTRAINT association_saving_number_uq UNIQUE (tenant_id, saving_number),
  -- A payroll record has no channel; a movement has one.
  CONSTRAINT association_saving_channel_kind_ck CHECK (
    (kind = 'PLANILLA' AND channel IS NULL) OR (kind IN ('DEPOSITO', 'RETIRO') AND channel IS NOT NULL)),
  -- BR-ASO-007, BR-ASO-008: the signs per kind. The employer's contribution is a payroll record's alone.
  CONSTRAINT association_saving_signs_ck CHECK (
    (kind = 'PLANILLA' AND ordinary >= 0 AND extraordinary >= 0 AND employer >= 0 AND salary IS NOT NULL)
    OR (kind = 'DEPOSITO' AND ordinary >= 0 AND extraordinary >= 0 AND employer = 0 AND salary IS NULL)
    OR (kind = 'RETIRO' AND ordinary <= 0 AND extraordinary <= 0 AND employer = 0 AND salary IS NULL)),
  CONSTRAINT association_saving_nonzero_ck CHECK (ordinary <> 0 OR extraordinary <> 0 OR employer <> 0),
  -- BR-ASO-007: a record that differs from what is expected says why; only a payroll record is flagged.
  CONSTRAINT association_saving_flag_ck CHECK ((NOT flagged OR reason IS NOT NULL) AND (kind = 'PLANILLA' OR (NOT flagged AND reason IS NULL))),
  CONSTRAINT association_saving_void_ck CHECK (
    (status = 'REGISTRADO' AND voided_by IS NULL AND voided_at IS NULL AND void_reason IS NULL)
    OR (status = 'ANULADO' AND voided_by IS NOT NULL AND voided_at IS NOT NULL AND void_reason IS NOT NULL))
);
-- BR-ASO-007: one live payroll record per member and month (the application checks it first; this is the backstop).
CREATE UNIQUE INDEX association_saving_payroll_month_uq ON association_saving (tenant_id, member_id, month)
  WHERE kind = 'PLANILLA' AND status = 'REGISTRADO';
-- UC-ASO-022, BR-ASO-008: a member's records in the order of its ledger (this also serves the foreign key).
CREATE INDEX association_saving_member_ix ON association_saving (tenant_id, member_id, saving_date, created_at, id);
-- UC-ASO-026: the month's records of a kind.
CREATE INDEX association_saving_month_ix ON association_saving (tenant_id, month, kind, id);

-- 2 ---------------------------------------------------------------------------------------------------------------
-- The shape that no CHECK can hold (it reads the member) and what may change afterwards. The application checks the same first.
CREATE FUNCTION association_saving_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  member public.association_member%ROWTYPE;
  -- The application's day: created_at is stamped from its Clock (db/CLAUDE.md, "Times the application decides on"), never SQL now().
  today date := (NEW.created_at AT TIME ZONE 'America/Guatemala')::date;
BEGIN
  IF TG_OP = 'INSERT' THEN
    -- The member's row first, as the application does: a record and a change of the member's status take turns.
    SELECT * INTO member FROM public.association_member WHERE tenant_id = NEW.tenant_id AND id = NEW.member_id FOR NO KEY UPDATE;
    IF member.status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'association_saving: the member of % is not ACTIVO', NEW.saving_number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.saving_date < member.affiliated_on OR NEW.saving_date > today THEN
      RAISE EXCEPTION 'association_saving %: the date is outside the member''s affiliation to today', NEW.saving_number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status <> 'REGISTRADO' OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'association_saving %: a record is written REGISTRADO and unposted', NEW.saving_number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- An update: only the void (and, once, the posting's entry) changes a record.
  IF (NEW.id, NEW.tenant_id, NEW.saving_number, NEW.member_id, NEW.kind, NEW.channel, NEW.saving_date, NEW.month, NEW.reference,
      NEW.ordinary, NEW.extraordinary, NEW.employer, NEW.salary, NEW.flagged, NEW.reason, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.saving_number, OLD.member_id, OLD.kind, OLD.channel, OLD.saving_date, OLD.month, OLD.reference,
      OLD.ordinary, OLD.extraordinary, OLD.employer, OLD.salary, OLD.flagged, OLD.reason, OLD.created_at, OLD.created_by) THEN
    RAISE EXCEPTION 'association_saving %: only the void changes a record', OLD.saving_number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'REGISTRADO' THEN
    RAISE EXCEPTION 'association_saving %: a void record does not change', OLD.saving_number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'association_saving %: every change raises the version by one', OLD.saving_number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.entry_id IS NOT NULL AND NEW.entry_id IS DISTINCT FROM OLD.entry_id THEN
    RAISE EXCEPTION 'association_saving %: the posting''s entry is set once', OLD.saving_number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status IS DISTINCT FROM OLD.status THEN
    IF NEW.status <> 'ANULADO' THEN
      RAISE EXCEPTION 'association_saving %: a record only turns ANULADO', OLD.saving_number USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'association_saving %: a posted record is not voided here', OLD.saving_number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.voided_by IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'association_saving %: the voider is the person who updates', OLD.saving_number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-007: whoever recorded it does not void it (the application refuses it first, JRN_VOID_BY_AUTHOR).
    IF OLD.created_by IS NOT NULL AND NEW.voided_by = OLD.created_by THEN
      RAISE EXCEPTION 'association_saving %: a record is voided by another person than whoever recorded it', OLD.saving_number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF (NEW.voided_by, NEW.voided_at, NEW.void_reason) IS DISTINCT FROM (OLD.voided_by, OLD.voided_at, OLD.void_reason) THEN
    RAISE EXCEPTION 'association_saving %: the void is written once', OLD.saving_number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER association_saving_guard_tg BEFORE INSERT OR UPDATE ON association_saving
  FOR EACH ROW EXECUTE FUNCTION association_saving_guard();

-- 3 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE association_saving ENABLE ROW LEVEL SECURITY;
ALTER TABLE association_saving FORCE ROW LEVEL SECURITY;
CREATE POLICY association_saving_isolation ON association_saving
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON association_saving TO bba_app;
GRANT INSERT (id, tenant_id, saving_number, member_id, kind, channel, saving_date, month, reference, ordinary, extraordinary, employer,
              salary, flagged, reason, created_at, created_by, updated_at, updated_by)
  ON association_saving TO bba_app;
GRANT UPDATE (status, voided_by, voided_at, void_reason, updated_at, updated_by, version) ON association_saving TO bba_app;
