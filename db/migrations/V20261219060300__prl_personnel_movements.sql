-- Personnel movements: Alta, Baja and IGSS suspension authorised with the run (slice HR-1 stage 1 of T-PRL-HR, V338 parity build,
-- 2026-12-19). Owning module: payroll (package prl.hr). Implements: BR-PRL-071 (a movement is recorded in the open fortnight, one live
-- per employee, takes effect in the fortnight's run at once and is authorised by the run's approval), BR-PRL-072 (the Alta: the file opens
-- ALTA_REGISTRADA, its INGRESO salary row and optional BONO_EXTRA concept written with it), BR-PRL-073 (the suspension's columns: dates,
-- reference, backed adjustment, proof; recorded by stage 2), BR-PRL-074 (the Baja), BR-PRL-078 (a corrected movement is a new revision, the
-- previous kept), BR-PRL-019, BR-PRL-020, BR-PRL-043 (revised), BR-NUM-002 (the series MOV, taken by the application). UC-PRL-100..108.
-- Source: docs/decisions/lists/v338/T-PRL-HR.md, HR-1, "Entities"; ASTRA338 L37257-37440, L36424-36459, L38610-38612. Stamp from HR-1's
-- range (RECONCILE section 4), past main's latest at the final rebase.
-- Starting texts (each restated WHOLE from its newest live text; the registration migration's objects are not restated): `payroll_employee_guard`
-- is V20261211170400's, the file's status check V20261211170200's, `payroll_salary_guard` is V20261219050000's, `payroll_pay_concept_guard` is
-- V20261214580000's, `payroll_request_revision_guard` is V20261219046100's.
--
-- The movement (`payroll_personnel_movement`). `kind` ALTA, BAJA or SUSPENSION; `status` BORRADOR (a draft: typed values in `draft_data`, no
-- effect), REGISTRADA (takes effect in the fortnight's run), AUTORIZADA (the run's approval authorised it), RETIRADA (withdrawn with a reason)
-- or DESCARTADA (a discarded draft). `number` is `MOV-YYYY-NNNNNN` from the numbering module, taken when first saved (a draft included; a
-- discarded draft keeps it). `period_id` and `frequency` are the fortnight's control it belongs to (the run's period and frequency: a
-- MENSUAL_ANTICIPO file's advance sits on a Q1 period). `payroll_employee_id` (the file) is null only on an Alta draft; a draft of a Baja or a
-- suspension holds its file. A draft holds no period, dates or reference (its typed values are `draft_data`, which the application never
-- validates), a registered movement no `draft_data`. Per kind, once registered: an ALTA has `effective_from` (the hire date) and possibly the
-- `employer_igss_number` it proposes while the settings hold none; a BAJA has `effective_from` (the termination date), a `reference` of 3 to
-- 100 and an optional `reason` of up to 200; a SUSPENSION has `effective_from` and `effective_to` (a last day that may fall months later),
-- a `reference`, the backed `salary_adjustment` (cents; the application bounds it by the salary in force) and its four proof columns
-- (ADR-0019: a PDF, JPEG or PNG of at most 1 048 576 bytes, kept with the movement, a withdrawn one included). `revision` goes up by one
-- each time a registered movement is corrected; the revision it leaves is kept first in `payroll_request_revision` (kind MOVEMENT) and the
-- guard demands that row. AUTORIZADA holds the authorising `run_id`, `authorised_by` and `authorised_at`; RETIRADA holds `withdrawn_by`,
-- `withdrawn_at` and `withdraw_reason` (3 to 300). `recorded_by` is who first saved it; only the recorder corrects, withdraws or discards
-- (the application's rule, as HR-3's proposer).
--
-- One live movement per employee: BORRADOR (with an employee) or REGISTRADA (`payroll_movement_live_uq`), which also serialises two
-- movements recorded at once for the same file.
--
-- The guard `payroll_personnel_movement_guard` (the model is `payroll_file_change_guard`): inserted BORRADOR or REGISTRADA at version 1 and
-- revision 1; the status moves only
--   BORRADOR -> BORRADOR (a save: only `draft_data` changes), REGISTRADA (the completion: the values, the employee of an Alta, `draft_data`
--   cleared, revision unchanged), DESCARTADA (nothing else changes);
--   REGISTRADA -> REGISTRADA (a correction: the values, revision + 1, the previous revision kept), AUTORIZADA (a run of the same period and
--   frequency whose PAYROLL round is APPROVED; the run, who and when), RETIRADA (who, when and the reason);
-- AUTORIZADA, RETIRADA and DESCARTADA never change; every other column is frozen by each move. A movement is registered or corrected
-- against its file as the application leaves it: an ALTA over a file ALTA_REGISTRADA hired on `effective_from`, a BAJA or SUSPENSION over an
-- ACTIVO file (a BAJA not before the hire) of the same frequency, its dates inside the period.
--
-- The file (`payroll_employee`). `status` gains ALTA_REGISTRADA (an Alta not yet authorised) and ALTA_RETIRADA (a withdrawn Alta). The guard
-- (restated): a file is inserted ACTIVO (the initial load, UC-PRL-003) or ALTA_REGISTRADA (a hire); ALTA_REGISTRADA -> ACTIVO only with an
-- AUTORIZADA hire movement of the file, -> ALTA_RETIRADA only with a RETIRADA one, and keeps the dated checks of any file meanwhile (no
-- salary or post before the hire); ACTIVO -> BAJA is as today (stage 3 of HR-1 retires UC-PRL-009 and then requires an AUTORIZADA Baja);
-- BAJA and ALTA_RETIRADA files never change. `payroll_employee_employee_uq` becomes a partial unique index that leaves out ALTA_RETIRADA (a
-- new Alta after a withdrawn one), a BAJA file still blocks a re-hire (BR-PRL-019); new `payroll_employee_igss_uq (tenant_id, igss_number)`
-- on the same terms (V338 checks every file, terminated included). The seeds and `scripts/demo-data.py` set no IGSS number, but before
-- this slice nothing checked an IGSS number's uniqueness, so a database fed through the screen may hold one twice, and a failed index would
-- stop the whole migration. The migration therefore never fails on it and never rewrites a file: while no two covered files share an IGSS
-- number the index covers every file not ALTA_RETIRADA; if two do, it covers only the files created from this migration's instant on, and the
-- application's check (BR-PRL-072, every file) keeps refusing a new Alta or a change to a number an older file holds. The files that
-- share a number are counted in a NOTICE (the company finds them) for the company to correct through an IDENTIDAD file change (HR-3).
--
-- The salary (`payroll_salary`). The guard takes the INGRESO row of an ALTA_REGISTRADA file (the Alta writes it) and lets that row's
-- `valid_from` and `monthly_salary` change while the file is ALTA_REGISTRADA (the correction of a registered Alta), nothing else.
-- The concept (`payroll_pay_concept`). `movement_id` (an Alta's extra bonus, kind BONO_EXTRA, `valid_from` the hire date, no approved
-- change): exactly one of `change_id` and `movement_id`; the day-1-or-16 rule belongs to the change's rows; the row's `amount` and
-- `valid_from` may change while the movement is REGISTRADA and the file ALTA_REGISTRADA (the correction), nothing else.
-- `payroll_request_revision_guard` admits kind MOVEMENT for a BORRADOR or REGISTRADA movement at that revision.
--
-- Indexes, each for a named query of UseCase-PRL.md:
--   - `payroll_movement_number_uq (tenant_id, number)`: the number's uniqueness (BR-NUM-002) and UC-PRL-106's sort by number;
--   - `payroll_movement_live_uq (tenant_id, payroll_employee_id) WHERE status IN ('BORRADOR','REGISTRADA') AND payroll_employee_id IS NOT NULL`:
--     the one live movement per employee (UC-PRL-100/101 E-pending) and its lookup;
--   - `payroll_movement_employee_idx (tenant_id, payroll_employee_id)`: UC-PRL-106's movements of one employee and the file's foreign key;
--   - `payroll_movement_period_idx (tenant_id, period_id, frequency, status)`: `PersonnelMovements.registered(period, frequency)` (the run's
--     annex and makers bar) and UC-PRL-106's filter by period and frequency, and the period's foreign key;
--   - `payroll_movement_run_idx (tenant_id, run_id) WHERE run_id IS NOT NULL`: the authorising run's foreign key;
--   - `payroll_movement_created_idx (tenant_id, created_at DESC, id DESC)`: UC-PRL-106's default order, newest first.
-- A company records a few hundred movements a year, so no plan beyond these indexes.
--
-- Lock order (backend/CLAUDE.md): recording or correcting: the period FOR SHARE, then for an Alta the advisory lock `payroll.employee-code:<tenant>`,
-- the partner, the file, the salary, the movement, the concept; for a Baja or a suspension the file FOR UPDATE; then the movement. Authorising
-- with the run (stage 3): after the period and the run, their files in id order, then the movements in id order (a correction takes the file
-- before the movement too, so the two never wait for each other), the settings row.

-- ---- the file ---------------------------------------------------------------------------------------------------------------------

ALTER TABLE payroll_employee DROP CONSTRAINT payroll_employee_status_ck;
ALTER TABLE payroll_employee ADD CONSTRAINT payroll_employee_status_ck
  CHECK (status IN ('ACTIVO', 'BAJA', 'ALTA_REGISTRADA', 'ALTA_RETIRADA')) NOT VALID;
ALTER TABLE payroll_employee VALIDATE CONSTRAINT payroll_employee_status_ck;

ALTER TABLE payroll_employee DROP CONSTRAINT payroll_employee_employee_uq;
CREATE UNIQUE INDEX payroll_employee_employee_uq ON payroll_employee (tenant_id, employee_id) WHERE status <> 'ALTA_RETIRADA';
-- The count reads every company's files: the table's forced row-level security is lifted for it and restored right after.
ALTER TABLE payroll_employee NO FORCE ROW LEVEL SECURITY;
DO $migration$
DECLARE
  shared integer;
BEGIN
  SELECT count(*) INTO shared FROM (
    SELECT 1 FROM payroll_employee WHERE igss_number IS NOT NULL AND status <> 'ALTA_RETIRADA'
    GROUP BY tenant_id, igss_number HAVING count(*) > 1) d;
  IF shared = 0 THEN
    CREATE UNIQUE INDEX payroll_employee_igss_uq ON payroll_employee (tenant_id, igss_number)
      WHERE igss_number IS NOT NULL AND status <> 'ALTA_RETIRADA';
  ELSE
    RAISE NOTICE 'payroll_employee: % IGSS number(s) are held by more than one file; the unique index covers only the files created from now on', shared;
    EXECUTE format(
      'CREATE UNIQUE INDEX payroll_employee_igss_uq ON payroll_employee (tenant_id, igss_number) '
      || 'WHERE igss_number IS NOT NULL AND status <> ''ALTA_RETIRADA'' AND created_at >= %L::timestamptz', clock_timestamp());
  END IF;
END
$migration$;
ALTER TABLE payroll_employee FORCE ROW LEVEL SECURITY;

-- ---- the movement -----------------------------------------------------------------------------------------------------------------

CREATE TABLE payroll_personnel_movement (
  id                   uuid        PRIMARY KEY,
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  number               text        COLLATE "C" NOT NULL CONSTRAINT payroll_movement_number_ck CHECK (number ~ '^MOV-[0-9]{4}-[0-9]{6,7}$'),
  kind                 text        NOT NULL CONSTRAINT payroll_movement_kind_ck CHECK (kind IN ('ALTA', 'BAJA', 'SUSPENSION')),
  status               text        NOT NULL CONSTRAINT payroll_movement_status_ck
                                     CHECK (status IN ('BORRADOR', 'REGISTRADA', 'AUTORIZADA', 'RETIRADA', 'DESCARTADA')),
  period_id            uuid,
  frequency            text        CONSTRAINT payroll_movement_frequency_ck CHECK (frequency IN ('QUINCENAL', 'MENSUAL', 'MENSUAL_ANTICIPO')),
  payroll_employee_id  uuid,
  effective_from       date,
  effective_to         date,
  reference            text        CONSTRAINT payroll_movement_reference_ck
                                     CHECK (btrim(reference) = reference AND char_length(reference) BETWEEN 3 AND 100
                                            AND reference !~ '[\x01-\x1f\x7f-\x9f]'),
  reason               text        CONSTRAINT payroll_movement_reason_ck
                                     CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 200 AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  employer_igss_number text        CONSTRAINT payroll_movement_employer_igss_ck CHECK (employer_igss_number ~ '^[0-9]{1,20}$'),
  -- Cents; the application bounds it by the salary in force.
  salary_adjustment    bigint      CONSTRAINT payroll_movement_adjustment_ck CHECK (salary_adjustment BETWEEN 0 AND 1000000000),
  proof_key            text        CONSTRAINT payroll_movement_proof_key_ck CHECK (char_length(proof_key) BETWEEN 1 AND 300),
  proof_name           text        CONSTRAINT payroll_movement_proof_name_ck
                                     CHECK (btrim(proof_name) = proof_name AND char_length(proof_name) BETWEEN 1 AND 200
                                            AND proof_name !~ '[\x01-\x1f\x7f-\x9f]'),
  proof_mime           text        CONSTRAINT payroll_movement_proof_mime_ck CHECK (proof_mime IN ('application/pdf', 'image/jpeg', 'image/png')),
  proof_size           bigint      CONSTRAINT payroll_movement_proof_size_ck CHECK (proof_size BETWEEN 1 AND 1048576),
  draft_data           jsonb,
  revision             integer     NOT NULL DEFAULT 1 CONSTRAINT payroll_movement_revision_ck CHECK (revision >= 1),
  run_id               uuid,
  authorised_by        uuid,
  authorised_at        timestamptz,
  withdrawn_by         uuid,
  withdrawn_at         timestamptz,
  withdraw_reason      text        CONSTRAINT payroll_movement_withdraw_reason_ck
                                     CHECK (btrim(withdraw_reason) = withdraw_reason AND char_length(withdraw_reason) BETWEEN 3 AND 300
                                            AND withdraw_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  recorded_by          uuid        NOT NULL,
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid        NOT NULL,
  updated_at           timestamptz NOT NULL DEFAULT now(),
  updated_by           uuid,
  version              bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_movement_number_uq UNIQUE (tenant_id, number),
  CONSTRAINT payroll_movement_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_movement_period_fk FOREIGN KEY (tenant_id, period_id) REFERENCES payroll_period (tenant_id, id),
  CONSTRAINT payroll_movement_employee_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id),
  CONSTRAINT payroll_movement_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id),
  -- A draft holds its typed values and nothing registered; a registered movement holds no draft.
  -- A draft holds a form's typed values: a bound on its size (the application bounds each field).
  CONSTRAINT payroll_movement_draft_size_ck CHECK (draft_data IS NULL OR pg_column_size(draft_data) <= 65536),
  CONSTRAINT payroll_movement_draft_ck CHECK (
    (status IN ('BORRADOR', 'DESCARTADA')) = (draft_data IS NOT NULL) AND (draft_data IS NULL OR jsonb_typeof(draft_data) = 'object')),
  CONSTRAINT payroll_movement_draft_shape_ck CHECK (status NOT IN ('BORRADOR', 'DESCARTADA') OR (
    period_id IS NULL AND frequency IS NULL AND effective_from IS NULL AND effective_to IS NULL AND reference IS NULL AND reason IS NULL
    AND employer_igss_number IS NULL AND salary_adjustment IS NULL AND proof_key IS NULL AND proof_name IS NULL AND proof_mime IS NULL
    AND proof_size IS NULL AND run_id IS NULL AND authorised_by IS NULL AND authorised_at IS NULL AND withdrawn_by IS NULL
    AND withdrawn_at IS NULL AND withdraw_reason IS NULL AND (payroll_employee_id IS NULL) = (kind = 'ALTA'))),
  CONSTRAINT payroll_movement_registered_ck CHECK (status IN ('BORRADOR', 'DESCARTADA') OR (
    payroll_employee_id IS NOT NULL AND period_id IS NOT NULL AND frequency IS NOT NULL AND effective_from IS NOT NULL)),
  CONSTRAINT payroll_movement_alta_ck CHECK (kind <> 'ALTA' OR status IN ('BORRADOR', 'DESCARTADA') OR (
    effective_to IS NULL AND reference IS NULL AND reason IS NULL AND salary_adjustment IS NULL AND proof_key IS NULL)),
  CONSTRAINT payroll_movement_baja_ck CHECK (kind <> 'BAJA' OR status IN ('BORRADOR', 'DESCARTADA') OR (
    reference IS NOT NULL AND effective_to IS NULL AND employer_igss_number IS NULL AND salary_adjustment IS NULL AND proof_key IS NULL)),
  CONSTRAINT payroll_movement_suspension_ck CHECK (kind <> 'SUSPENSION' OR status IN ('BORRADOR', 'DESCARTADA') OR (
    effective_to IS NOT NULL AND effective_to >= effective_from AND reference IS NOT NULL AND reason IS NULL AND employer_igss_number IS NULL
    AND salary_adjustment IS NOT NULL AND proof_key IS NOT NULL AND proof_name IS NOT NULL AND proof_mime IS NOT NULL
    AND proof_size IS NOT NULL)),
  CONSTRAINT payroll_movement_proof_ck CHECK (
    (proof_key IS NULL) = (proof_name IS NULL) AND (proof_key IS NULL) = (proof_mime IS NULL) AND (proof_key IS NULL) = (proof_size IS NULL)),
  CONSTRAINT payroll_movement_authorised_ck CHECK (
    (status = 'AUTORIZADA' AND run_id IS NOT NULL AND authorised_by IS NOT NULL AND authorised_at IS NOT NULL)
    OR (status <> 'AUTORIZADA' AND run_id IS NULL AND authorised_by IS NULL AND authorised_at IS NULL)),
  CONSTRAINT payroll_movement_withdrawn_ck CHECK (
    (status = 'RETIRADA' AND withdrawn_by IS NOT NULL AND withdrawn_at IS NOT NULL AND withdraw_reason IS NOT NULL)
    OR (status <> 'RETIRADA' AND withdrawn_by IS NULL AND withdrawn_at IS NULL AND withdraw_reason IS NULL))
);

CREATE UNIQUE INDEX payroll_movement_live_uq ON payroll_personnel_movement (tenant_id, payroll_employee_id)
  WHERE status IN ('BORRADOR', 'REGISTRADA') AND payroll_employee_id IS NOT NULL;
CREATE INDEX payroll_movement_employee_idx ON payroll_personnel_movement (tenant_id, payroll_employee_id);
CREATE INDEX payroll_movement_period_idx ON payroll_personnel_movement (tenant_id, period_id, frequency, status);
CREATE INDEX payroll_movement_run_idx ON payroll_personnel_movement (tenant_id, run_id) WHERE run_id IS NOT NULL;
CREATE INDEX payroll_movement_created_idx ON payroll_personnel_movement (tenant_id, created_at DESC, id DESC);

CREATE FUNCTION payroll_personnel_movement_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f        record;
  p        record;
  r        record;
  movable   text[] := ARRAY['updated_at', 'updated_by', 'version'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 OR NEW.revision <> 1 OR NEW.status NOT IN ('BORRADOR', 'REGISTRADA') THEN
      RAISE EXCEPTION 'payroll_personnel_movement %: a new movement is a draft or registered, at version 1 and revision 1 (BR-PRL-071)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'payroll_personnel_movement %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.status IN ('AUTORIZADA', 'RETIRADA', 'DESCARTADA') THEN
      RAISE EXCEPTION 'payroll_personnel_movement %: a % movement never changes (BR-PRL-071)', OLD.number, OLD.status USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.status = 'BORRADOR' AND NEW.status = 'BORRADOR' THEN
      movable := movable || ARRAY['draft_data'];
    ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'DESCARTADA' THEN
      movable := movable || ARRAY['status'];
    ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'REGISTRADA' THEN
      movable := movable || ARRAY['status', 'draft_data', 'payroll_employee_id', 'period_id', 'frequency', 'effective_from', 'effective_to',
        'reference', 'reason', 'employer_igss_number', 'salary_adjustment', 'proof_key', 'proof_name', 'proof_mime', 'proof_size'];
      IF OLD.payroll_employee_id IS NOT NULL AND NEW.payroll_employee_id IS DISTINCT FROM OLD.payroll_employee_id THEN
        RAISE EXCEPTION 'payroll_personnel_movement %: the draft''s employee does not change', OLD.number USING ERRCODE = 'check_violation';
      END IF;
      IF NEW.revision <> OLD.revision THEN
        RAISE EXCEPTION 'payroll_personnel_movement %: a draft''s completion keeps its revision', OLD.number USING ERRCODE = 'check_violation';
      END IF;
    ELSIF OLD.status = 'REGISTRADA' AND NEW.status = 'REGISTRADA' THEN
      movable := movable || ARRAY['revision', 'period_id', 'frequency', 'effective_from', 'effective_to', 'reference', 'reason',
        'employer_igss_number', 'salary_adjustment', 'proof_key', 'proof_name', 'proof_mime', 'proof_size'];
      IF NEW.revision <> OLD.revision + 1 THEN
        RAISE EXCEPTION 'payroll_personnel_movement %: a correction is the next revision (BR-PRL-078)', OLD.number USING ERRCODE = 'check_violation';
      END IF;
      IF NOT EXISTS (SELECT 1 FROM public.payroll_request_revision v
                      WHERE v.tenant_id = OLD.tenant_id AND v.subject_kind = 'MOVEMENT' AND v.subject_id = OLD.id AND v.revision = OLD.revision) THEN
        RAISE EXCEPTION 'payroll_personnel_movement %: the revision a correction leaves is kept first (BR-PRL-078)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF OLD.status = 'REGISTRADA' AND NEW.status = 'AUTORIZADA' THEN
      movable := movable || ARRAY['status', 'run_id', 'authorised_by', 'authorised_at'];
      SELECT run.period_id, run.frequency, run.kind, a.status AS round_status, a.subject_type INTO r
        FROM public.payroll_run run
        LEFT JOIN public.approval_round a ON a.tenant_id = run.tenant_id AND a.id = run.round_id
       WHERE run.tenant_id = NEW.tenant_id AND run.id = NEW.run_id FOR SHARE OF run;
      IF NOT FOUND OR r.period_id <> NEW.period_id OR r.frequency <> NEW.frequency OR r.kind NOT IN ('ORDINARIA', 'ANTICIPO')
         OR r.subject_type IS DISTINCT FROM 'PAYROLL' OR r.round_status IS DISTINCT FROM 'APPROVED' THEN
        RAISE EXCEPTION 'payroll_personnel_movement %: authorised only with the approved run of its period and frequency (BR-PRL-071)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF OLD.status = 'REGISTRADA' AND NEW.status = 'RETIRADA' THEN
      movable := movable || ARRAY['status', 'withdrawn_by', 'withdrawn_at', 'withdraw_reason'];
    ELSE
      RAISE EXCEPTION 'payroll_personnel_movement %: a % movement does not become %', OLD.number, OLD.status, NEW.status
        USING ERRCODE = 'check_violation';
    END IF;
    IF (to_jsonb(NEW) - movable) IS DISTINCT FROM (to_jsonb(OLD) - movable) THEN
      RAISE EXCEPTION 'payroll_personnel_movement %: only the columns of this move change (BR-PRL-071)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;

  -- A draft takes a Baja's or a suspension's file active; a registration (or a correction) takes the file as the application leaves it.
  IF NEW.status = 'BORRADOR' AND NEW.payroll_employee_id IS NOT NULL THEN
    SELECT status INTO f FROM public.payroll_employee WHERE tenant_id = NEW.tenant_id AND id = NEW.payroll_employee_id FOR SHARE;
    IF NOT FOUND OR f.status <> 'ACTIVO' THEN
      RAISE EXCEPTION 'payroll_personnel_movement %: a draft of a Baja or a suspension is for an active file (BR-PRL-071)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.status = 'REGISTRADA' THEN
    SELECT status, hire_date, frequency INTO f FROM public.payroll_employee
     WHERE tenant_id = NEW.tenant_id AND id = NEW.payroll_employee_id FOR SHARE;
    IF NOT FOUND OR f.frequency IS DISTINCT FROM NEW.frequency
       OR (NEW.kind = 'ALTA' AND (f.status <> 'ALTA_REGISTRADA' OR f.hire_date <> NEW.effective_from OR NOT EXISTS (
             SELECT 1 FROM public.payroll_salary s
              WHERE s.tenant_id = NEW.tenant_id AND s.payroll_employee_id = NEW.payroll_employee_id AND s.kind = 'INGRESO')))
       OR (NEW.kind = 'BAJA' AND (f.status <> 'ACTIVO' OR NEW.effective_from < f.hire_date))
       OR (NEW.kind = 'SUSPENSION' AND (f.status <> 'ACTIVO' OR NEW.effective_from < f.hire_date)) THEN
      RAISE EXCEPTION 'payroll_personnel_movement %: the file does not fit the movement (BR-PRL-071)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    SELECT start_date, end_date INTO p FROM public.payroll_period WHERE tenant_id = NEW.tenant_id AND id = NEW.period_id FOR SHARE;
    IF NOT FOUND
       OR (NEW.kind <> 'SUSPENSION' AND NEW.effective_from NOT BETWEEN p.start_date AND p.end_date)
       OR (NEW.kind = 'SUSPENSION' AND (NEW.effective_to < p.start_date OR NEW.effective_from > p.end_date)) THEN
      RAISE EXCEPTION 'payroll_personnel_movement %: the dates are not in the period (BR-PRL-071)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_personnel_movement_guard_tg BEFORE INSERT OR UPDATE ON payroll_personnel_movement
  FOR EACH ROW EXECUTE FUNCTION payroll_personnel_movement_guard();
-- An Alta's decision and its file move together: by the end of the transaction an authorised Alta's file is active (or already ended) and
-- a withdrawn one's is ALTA_RETIRADA, so neither can be left behind (BR-PRL-071).
CREATE OR REPLACE FUNCTION payroll_personnel_movement_agree() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  file_status text;
BEGIN
  IF NEW.kind = 'ALTA' AND NEW.status IN ('AUTORIZADA', 'RETIRADA') AND OLD.status IS DISTINCT FROM NEW.status THEN
    SELECT f.status INTO file_status FROM public.payroll_employee f WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id;
    IF file_status IS NULL
       OR (NEW.status = 'AUTORIZADA' AND file_status NOT IN ('ACTIVO', 'BAJA'))
       OR (NEW.status = 'RETIRADA' AND file_status <> 'ALTA_RETIRADA') THEN
      RAISE EXCEPTION 'payroll_personnel_movement %: the % Alta and its file move together (BR-PRL-071)', NEW.number, NEW.status
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER payroll_personnel_movement_agree_tg AFTER UPDATE ON payroll_personnel_movement
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION payroll_personnel_movement_agree();

CREATE TRIGGER payroll_personnel_movement_no_delete_tg BEFORE DELETE ON payroll_personnel_movement
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_personnel_movement_no_truncate_tg BEFORE TRUNCATE ON payroll_personnel_movement
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE payroll_personnel_movement ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_personnel_movement FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_personnel_movement_isolation ON payroll_personnel_movement
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-100, 101 record (or draft) a movement; UC-PRL-104 saves, completes or corrects it; UC-PRL-105 withdraws or discards it;
-- UC-PRL-103 (stage 2) writes the proof columns; UC-PRL-022 (stage 3) authorises it. Nothing deletes.
GRANT SELECT ON payroll_personnel_movement TO bba_app;
GRANT INSERT (id, tenant_id, number, kind, status, period_id, frequency, payroll_employee_id, effective_from, effective_to, reference, reason,
  employer_igss_number, salary_adjustment, proof_key, proof_name, proof_mime, proof_size, draft_data, revision, recorded_by, created_at,
  created_by, updated_at, updated_by) ON payroll_personnel_movement TO bba_app;
GRANT UPDATE (status, period_id, frequency, payroll_employee_id, effective_from, effective_to, reference, reason, employer_igss_number,
  salary_adjustment, proof_key, proof_name, proof_mime, proof_size, draft_data, revision, run_id, authorised_by, authorised_at,
  withdrawn_by, withdrawn_at, withdraw_reason, updated_at, updated_by, version) ON payroll_personnel_movement TO bba_app;

-- ---- the revisions of a movement --------------------------------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION payroll_request_revision_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'payroll_request_revision: a revision is never changed (BR-PRL-078)' USING ERRCODE = 'check_violation';
  END IF;
  -- A revision is the one the request is at now, written just before a draft or a returned request is sent again (or a registered
  -- movement is corrected): no other status leaves one. The snapshot's content is the application's (it is not compared with the request).
  IF NEW.subject_kind = 'FILE_CHANGE' THEN
    IF NOT EXISTS (
         SELECT 1 FROM public.payroll_file_change c
          WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.subject_id AND c.revision = NEW.revision
            AND c.status IN ('BORRADOR', 'DEVUELTA')) THEN
      RAISE EXCEPTION 'payroll_request_revision: the file change % is not a draft or a returned request at revision %',
        NEW.subject_id, NEW.revision USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.subject_kind = 'PAY_CHANGE' THEN
    IF NOT EXISTS (
         SELECT 1 FROM public.payroll_pay_change c
          WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.subject_id AND c.revision = NEW.revision
            AND c.status IN ('BORRADOR', 'DEVUELTA')) THEN
      RAISE EXCEPTION 'payroll_request_revision: the pay change % is not a draft or a returned request at revision %',
        NEW.subject_id, NEW.revision USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.subject_kind = 'STAFF_DOCUMENT' THEN
    IF NOT EXISTS (
         SELECT 1 FROM public.payroll_staff_document d
          WHERE d.tenant_id = NEW.tenant_id AND d.id = NEW.subject_id AND d.revision = NEW.revision AND d.status = 'DEVUELTA') THEN
      RAISE EXCEPTION 'payroll_request_revision: the staff document % is not a returned document at revision %',
        NEW.subject_id, NEW.revision USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.subject_kind = 'MOVEMENT' THEN
    IF NOT EXISTS (
         SELECT 1 FROM public.payroll_personnel_movement m
          WHERE m.tenant_id = NEW.tenant_id AND m.id = NEW.subject_id AND m.revision = NEW.revision
            AND m.status IN ('BORRADOR', 'REGISTRADA')) THEN
      RAISE EXCEPTION 'payroll_request_revision: the movement % is not a draft or a registered movement at revision %',
        NEW.subject_id, NEW.revision USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'payroll_request_revision: the revisions of % are not kept yet', NEW.subject_kind USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- the file's guard -------------------------------------------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION payroll_employee_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  first_from date;
  last_from  date;
  post_first date;
  post_last  date;
  post_end   date;
  post_open  boolean;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 OR NEW.status NOT IN ('ACTIVO', 'ALTA_REGISTRADA') THEN
      RAISE EXCEPTION 'payroll_employee %: a new file is ACTIVO (the initial load) or ALTA_REGISTRADA (a hire), at version 1 (BR-PRL-019)',
        NEW.employee_code USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.employee_id <> OLD.employee_id
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_employee %: id, tenant, employee and creation never change', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_employee %: version goes up by one', OLD.employee_code USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'BAJA' THEN
    RAISE EXCEPTION 'payroll_employee %: a terminated file never changes (BR-PRL-019)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'ALTA_RETIRADA' THEN
    RAISE EXCEPTION 'payroll_employee %: the file of a withdrawn Alta never changes (BR-PRL-071)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'ACTIVO' AND NEW.status NOT IN ('ACTIVO', 'BAJA') THEN
    RAISE EXCEPTION 'payroll_employee %: an active file is terminated, never hired again (BR-PRL-019)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'ALTA_REGISTRADA' AND NEW.status <> 'ALTA_REGISTRADA' THEN
    -- The hire movement is the authority: authorised with the run it activates the file, withdrawn it retires it (BR-PRL-071).
    IF NEW.status NOT IN ('ACTIVO', 'ALTA_RETIRADA') OR NOT EXISTS (
         SELECT 1 FROM public.payroll_personnel_movement m
          WHERE m.tenant_id = NEW.tenant_id AND m.payroll_employee_id = NEW.id AND m.kind = 'ALTA'
            AND m.status = CASE NEW.status WHEN 'ACTIVO' THEN 'AUTORIZADA' ELSE 'RETIRADA' END
          FOR SHARE)
       OR (NEW.status = 'ACTIVO' AND NOT EXISTS (
         SELECT 1 FROM public.payroll_salary s
          WHERE s.tenant_id = NEW.tenant_id AND s.payroll_employee_id = NEW.id AND s.kind = 'INGRESO')) THEN
      RAISE EXCEPTION 'payroll_employee %: a registered hire becomes active with its authorised Alta and withdrawn with its withdrawn one (BR-PRL-071)',
        OLD.employee_code USING ERRCODE = 'check_violation';
    END IF;
  END IF;

  SELECT min(s.valid_from), max(s.valid_from) INTO first_from, last_from
    FROM public.payroll_salary s
   WHERE s.tenant_id = NEW.tenant_id AND s.payroll_employee_id = NEW.id;
  IF first_from IS NOT NULL AND NEW.hire_date > first_from THEN
    RAISE EXCEPTION 'payroll_employee %: no salary before the hire (BR-PRL-020)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'BAJA' AND last_from IS NOT NULL AND NEW.termination_date < last_from THEN
    RAISE EXCEPTION 'payroll_employee %: ended before its latest salary (BR-PRL-019)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;

  SELECT min(a.valid_from), max(a.valid_from), max(a.valid_to), bool_or(a.valid_to IS NULL)
    INTO post_first, post_last, post_end, post_open
    FROM public.payroll_post_assignment a
   WHERE a.tenant_id = NEW.tenant_id AND a.payroll_employee_id = NEW.id;
  IF post_first IS NOT NULL AND NEW.hire_date > post_first THEN
    RAISE EXCEPTION 'payroll_employee %: no post before the hire (BR-PRL-022)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF post_open AND NEW.scheme IS DISTINCT FROM 'TURNOS' THEN
    RAISE EXCEPTION 'payroll_employee %: a guard with a post stays in TURNOS (BR-PRL-022)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'BAJA' AND (post_open OR NEW.termination_date < post_last OR NEW.termination_date < post_end) THEN
    RAISE EXCEPTION 'payroll_employee %: the termination ends the post first, on or after its start (BR-PRL-019, BR-PRL-022)',
      OLD.employee_code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- the salary's guard -----------------------------------------------------------------------------------------------------------

GRANT UPDATE (valid_from, monthly_salary) ON payroll_salary TO bba_app;

CREATE OR REPLACE FUNCTION payroll_salary_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f_status text;
  f_hire   date;
  first_from date;
  cs         record;
  chg        date;
  prev       bigint;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    -- BR-PRL-020, BR-PRL-072: only the opening salary of a registered Alta is corrected (its amount and its date, with the hire's).
    IF OLD.kind <> 'INGRESO' OR (to_jsonb(NEW) - ARRAY['valid_from', 'monthly_salary']) IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['valid_from', 'monthly_salary']) THEN
      RAISE EXCEPTION 'payroll_salary %: a salary is never changed (BR-PRL-020)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    SELECT f.status, f.hire_date INTO f_status, f_hire
      FROM public.payroll_employee f
     WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id
       FOR SHARE;
    IF f_status IS DISTINCT FROM 'ALTA_REGISTRADA' THEN
      RAISE EXCEPTION 'payroll_salary %: a salary is never changed (BR-PRL-020)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.valid_from < f_hire THEN
      RAISE EXCEPTION 'payroll_salary: no salary before the hire (BR-PRL-020)' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- Shared, so a termination or a hire-date change of the file waits for this salary and then sees it (a direct SQL change
  -- included; the application already holds the file FOR UPDATE).
  SELECT f.status, f.hire_date INTO f_status, f_hire
    FROM public.payroll_employee f
   WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id
     FOR SHARE;
  IF f_status IS DISTINCT FROM 'ACTIVO' AND NOT (f_status = 'ALTA_REGISTRADA' AND NEW.kind = 'INGRESO') THEN
    RAISE EXCEPTION 'payroll_salary: only an active file takes a salary (BR-PRL-019)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.valid_from < f_hire THEN
    RAISE EXCEPTION 'payroll_salary: no salary before the hire (BR-PRL-020)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT min(s.valid_from) INTO first_from
    FROM public.payroll_salary s
   WHERE s.tenant_id = NEW.tenant_id AND s.payroll_employee_id = NEW.payroll_employee_id;
  IF NEW.kind = 'CASO' THEN
    -- The previous salary of a held case (BR-PRL-052; security review 2026-12-19): the case is the employee's, answered SUELDO_ANTERIOR and
    -- awaiting its release; the row is dated like the change of the run's period it overrides and holds the salary in force before that change.
    SELECT c.outcome, c.stage, c.payroll_employee_id, p.start_date, p.end_date INTO cs
      FROM public.payroll_held_case c
      JOIN public.payroll_run r ON r.tenant_id = c.tenant_id AND r.id = c.run_id
      JOIN public.payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id
     WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.held_case_id FOR SHARE OF c;
    IF NOT FOUND OR cs.payroll_employee_id <> NEW.payroll_employee_id OR cs.outcome IS DISTINCT FROM 'SUELDO_ANTERIOR' OR cs.stage <> 'GERENCIA' THEN
      RAISE EXCEPTION 'payroll_salary: a case salary belongs to the employee''s held case answered with the previous salary, awaiting its release (BR-PRL-052)'
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT s.valid_from INTO chg FROM public.payroll_salary s
     WHERE s.tenant_id = NEW.tenant_id AND s.payroll_employee_id = NEW.payroll_employee_id AND s.kind <> 'CASO'
       AND s.valid_from BETWEEN cs.start_date AND cs.end_date ORDER BY s.valid_from DESC LIMIT 1;
    SELECT s.monthly_salary INTO prev FROM public.payroll_salary s
     WHERE s.tenant_id = NEW.tenant_id AND s.payroll_employee_id = NEW.payroll_employee_id AND s.kind <> 'CASO' AND s.valid_from < chg
     ORDER BY s.valid_from DESC LIMIT 1;
    IF chg IS NULL OR prev IS NULL OR NEW.valid_from <> chg OR NEW.monthly_salary <> prev THEN
      RAISE EXCEPTION 'payroll_salary: a case salary is dated as the period''s change and holds the salary before it (BR-PRL-052, BR-PRL-020)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.kind = 'INGRESO' AND first_from IS NOT NULL THEN
    RAISE EXCEPTION 'payroll_salary: the opening salary is the first (BR-PRL-020)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.kind = 'CAMBIO' AND (first_from IS NULL OR NEW.valid_from <= first_from) THEN
    RAISE EXCEPTION 'payroll_salary: a change follows the opening salary (BR-PRL-020)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- the standing concept ---------------------------------------------------------------------------------------------------------

ALTER TABLE payroll_pay_concept ADD COLUMN movement_id uuid;
ALTER TABLE payroll_pay_concept ALTER COLUMN change_id DROP NOT NULL;
ALTER TABLE payroll_pay_concept DROP CONSTRAINT payroll_pay_concept_from_ck;
ALTER TABLE payroll_pay_concept ADD CONSTRAINT payroll_pay_concept_from_ck
  CHECK (movement_id IS NOT NULL OR extract(day FROM valid_from) IN (1, 16)) NOT VALID;
ALTER TABLE payroll_pay_concept VALIDATE CONSTRAINT payroll_pay_concept_from_ck;
ALTER TABLE payroll_pay_concept ADD CONSTRAINT payroll_pay_concept_origin_ck
  CHECK ((change_id IS NULL) <> (movement_id IS NULL) AND (movement_id IS NULL OR kind = 'BONO_EXTRA')) NOT VALID;
ALTER TABLE payroll_pay_concept VALIDATE CONSTRAINT payroll_pay_concept_origin_ck;
ALTER TABLE payroll_pay_concept ADD CONSTRAINT payroll_pay_concept_movement_uq UNIQUE (tenant_id, movement_id);
ALTER TABLE payroll_pay_concept ADD CONSTRAINT payroll_pay_concept_movement_fk
  FOREIGN KEY (tenant_id, movement_id) REFERENCES payroll_personnel_movement (tenant_id, id);

GRANT INSERT (movement_id) ON payroll_pay_concept TO bba_app;
GRANT UPDATE (amount, valid_from) ON payroll_pay_concept TO bba_app;

CREATE OR REPLACE FUNCTION payroll_pay_concept_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  c        record;
  f        record;
  m        record;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    -- BR-PRL-043: a concept is never changed, but for the extra bonus of a registered Alta (its amount and date, with the hire's).
    IF OLD.movement_id IS NULL OR (to_jsonb(NEW) - ARRAY['amount', 'valid_from']) IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['amount', 'valid_from']) THEN
      RAISE EXCEPTION 'payroll_pay_concept %: a concept is never changed (BR-PRL-043)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.movement_id IS NOT NULL THEN
    -- BR-PRL-072: written with the Alta that carries it, from the hire date, while the movement is registered and the file not yet active.
    SELECT k.kind, k.status, k.payroll_employee_id INTO m FROM public.payroll_personnel_movement k
     WHERE k.tenant_id = NEW.tenant_id AND k.id = NEW.movement_id FOR SHARE;
    SELECT x.status, x.hire_date INTO f FROM public.payroll_employee x
     WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.payroll_employee_id FOR SHARE;
    IF m.kind IS DISTINCT FROM 'ALTA' OR m.status IS DISTINCT FROM 'REGISTRADA' OR m.payroll_employee_id IS DISTINCT FROM NEW.payroll_employee_id
       OR NEW.kind <> 'BONO_EXTRA' OR f.status <> 'ALTA_REGISTRADA' OR f.hire_date <> NEW.valid_from THEN
      RAISE EXCEPTION 'payroll_pay_concept: an Alta''s bonus is written from the hire date of its own registered Alta (BR-PRL-072, BR-PRL-043)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- Shared, so the change is not resolved again while the concept is written (the application holds the change, its round and the file).
  SELECT k.payroll_employee_id, k.kind, k.status, k.amount, k.effective_from, k.opt_in INTO c FROM public.payroll_pay_change k
   WHERE k.tenant_id = NEW.tenant_id AND k.id = NEW.change_id FOR SHARE;
  IF NOT FOUND OR c.status <> 'APROBADO' OR c.payroll_employee_id <> NEW.payroll_employee_id OR c.kind <> NEW.kind
     OR c.amount <> NEW.amount OR c.effective_from <> NEW.valid_from OR c.opt_in IS DISTINCT FROM NEW.opt_in THEN
    RAISE EXCEPTION 'payroll_pay_concept: written only by an approved change of the same file, kind, amount, date and opt-in (BR-PRL-043)'
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT x.status INTO f FROM public.payroll_employee x
   WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.payroll_employee_id FOR SHARE;
  IF f.status IS DISTINCT FROM 'ACTIVO' THEN
    RAISE EXCEPTION 'payroll_pay_concept: only an active file takes a concept (BR-PRL-043)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
