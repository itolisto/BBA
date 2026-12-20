-- T-PRL-RUN RUN-3 (V338:Q6, V3-C4; BR-PRL-057; UC-PRL-095, UC-PRL-086, UC-PRL-087): the month's entries of overtime hours, extra bonus and
-- productivity incentive of a fixed-salary file.
--
-- payroll_monthly_entry: one live row per closing period (Q2 or MES) and labour file; it replaces the file's standing extra bonus and
-- productivity (BR-PRL-043) for that month and is the only source of a fixed-salary file's overtime hours. Owner: payroll. Resource columns
-- (version, updated_at, updated_by) as every payroll resource; nothing is ever deleted (a discarded entry stays DESCARTADA).
--
-- Status: BORRADOR (saved, editable), EN_PLANILLA (frozen by the run's submission), INTEGRADA (integrated by its approval), DESCARTADA. The
-- application moves the status; this file's guard proves what may change in each move:
--   content (hours, bonus, productivity, support, agreement, indicator) only BORRADOR -> BORRADOR (a save over the draft);
--   saved_by / saved_at only by a save or a discard (BORRADOR -> BORRADOR, BORRADOR -> DESCARTADA): they are the run's staleness mark
--     (UC-PRL-021 E9), so the run's own freeze, integration and thaw never move them;
--   BORRADOR -> EN_PLANILLA (the freeze; run_id is the submitted run), EN_PLANILLA -> INTEGRADA (the approval), and the thaws EN_PLANILLA or
--     INTEGRADA -> BORRADOR (the run returned to draft, voided or dropped; run_id cleared; the run is no longer live).
-- A content write, an insert or a discard is refused while the period's ORDINARIA run of the file's frequency has left its draft (the run
-- may exist as BORRADOR, or not at all); an entry is for a fixed-salary file (scheme <> TURNOS) whose frequency the period closes (Q2:
-- QUINCENAL; MES: MENSUAL and MENSUAL_ANTICIPO) and a value of hours or productivity above 0 needs the file's permission (BR-PRL-070).
--
-- Lock order (the application's, backend/CLAUDE.md): a write of an entry holds the period FOR SHARE (as a movement write does), then the
-- file; a run's preparation, recomputation, submission, approval, return and void hold the period FOR NO KEY UPDATE (`lockRun`), so the two
-- are ordered. The guard reads the period, then the file, then the
-- run, FOR SHARE, only as the last reader of rows the application already holds.

CREATE TABLE payroll_monthly_entry (
  id                  uuid        PRIMARY KEY,
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  period_id           uuid        NOT NULL,
  payroll_employee_id uuid        NOT NULL,
  -- Thousandths of an hour: 0 to 100 hours, at most two decimals.
  overtime_hours      bigint      NOT NULL DEFAULT 0 CONSTRAINT payroll_monthly_entry_hours_ck CHECK (overtime_hours BETWEEN 0 AND 100000 AND overtime_hours % 10 = 0),
  -- Cents: 0 to Q1,000,000.00.
  extra_bonus         bigint      NOT NULL DEFAULT 0 CONSTRAINT payroll_monthly_entry_bonus_ck CHECK (extra_bonus BETWEEN 0 AND 100000000),
  productivity        bigint      NOT NULL DEFAULT 0 CONSTRAINT payroll_monthly_entry_productivity_ck CHECK (productivity BETWEEN 0 AND 100000000),
  support             text        CONSTRAINT payroll_monthly_entry_support_ck
                                    CHECK (btrim(support) = support AND char_length(support) BETWEEN 3 AND 160 AND support !~ '[\x01-\x1f\x7f-\x9f]'),
  agreement           text        CONSTRAINT payroll_monthly_entry_agreement_ck
                                    CHECK (btrim(agreement) = agreement AND char_length(agreement) BETWEEN 3 AND 160 AND agreement !~ '[\x01-\x1f\x7f-\x9f]'),
  indicator           text        CONSTRAINT payroll_monthly_entry_indicator_ck
                                    CHECK (btrim(indicator) = indicator AND char_length(indicator) BETWEEN 3 AND 160 AND indicator !~ '[\x01-\x1f\x7f-\x9f]'),
  status              text        NOT NULL CONSTRAINT payroll_monthly_entry_status_ck
                                    CHECK (status IN ('BORRADOR', 'EN_PLANILLA', 'INTEGRADA', 'DESCARTADA')),
  run_id              uuid,
  saved_by            uuid        NOT NULL,
  saved_at            timestamptz NOT NULL,
  created_at          timestamptz NOT NULL DEFAULT now(),
  created_by          uuid        NOT NULL,
  updated_at          timestamptz NOT NULL DEFAULT now(),
  updated_by          uuid,
  version             bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_monthly_entry_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_monthly_entry_period_fk FOREIGN KEY (tenant_id, period_id) REFERENCES payroll_period (tenant_id, id),
  CONSTRAINT payroll_monthly_entry_employee_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id),
  CONSTRAINT payroll_monthly_entry_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id),
  -- A frozen or integrated entry names its run; a draft or a discarded one has none.
  CONSTRAINT payroll_monthly_entry_run_ck CHECK ((status IN ('EN_PLANILLA', 'INTEGRADA')) = (run_id IS NOT NULL)),
  -- Any hours are supported (a bonus or productivity that differs from the standing value is too: the application knows the standing
  -- value, the database only the hours); the agreement and the indicator of a productivity come together.
  CONSTRAINT payroll_monthly_entry_hours_support_ck CHECK (overtime_hours = 0 OR support IS NOT NULL),
  CONSTRAINT payroll_monthly_entry_agreement_pair_ck CHECK ((agreement IS NULL) = (indicator IS NULL))
);

CREATE UNIQUE INDEX payroll_monthly_entry_live_uq ON payroll_monthly_entry (tenant_id, period_id, payroll_employee_id) WHERE status <> 'DESCARTADA';
-- The period's grid (UC-PRL-086) and the run's stale check (UC-PRL-021 E9) read the entries of a period; the unique index is partial.
CREATE INDEX payroll_monthly_entry_period_idx ON payroll_monthly_entry (tenant_id, period_id);
-- The run's makers and the thaw read the entries frozen into a run.
CREATE INDEX payroll_monthly_entry_run_idx ON payroll_monthly_entry (tenant_id, run_id) WHERE run_id IS NOT NULL;
-- Serves the foreign key to the labour file (its row's update or delete looks the entries up).
CREATE INDEX payroll_monthly_entry_employee_idx ON payroll_monthly_entry (tenant_id, payroll_employee_id);

CREATE FUNCTION payroll_monthly_entry_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f       record;
  p       record;
  r       record;
  content boolean;
  saved   boolean;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 OR NEW.status <> 'BORRADOR' THEN
      RAISE EXCEPTION 'payroll_monthly_entry: a new entry is a draft at version 1 (BR-PRL-057)' USING ERRCODE = 'check_violation';
    END IF;
    content := true;
    saved := true;
  ELSE
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'payroll_monthly_entry: version goes up by one' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.tenant_id <> OLD.tenant_id OR NEW.period_id <> OLD.period_id OR NEW.payroll_employee_id <> OLD.payroll_employee_id
       OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
      RAISE EXCEPTION 'payroll_monthly_entry: the period and the file of an entry never change' USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.status = 'DESCARTADA' THEN
      RAISE EXCEPTION 'payroll_monthly_entry: a discarded entry never changes (BR-PRL-057)' USING ERRCODE = 'check_violation';
    END IF;
    -- The moves: a save, a discard, the freeze, the integration, the thaws.
    IF NOT ((OLD.status = 'BORRADOR' AND NEW.status IN ('BORRADOR', 'EN_PLANILLA', 'DESCARTADA'))
         OR (OLD.status = 'EN_PLANILLA' AND NEW.status IN ('INTEGRADA', 'BORRADOR'))
         OR (OLD.status = 'INTEGRADA' AND NEW.status = 'BORRADOR')) THEN
      RAISE EXCEPTION 'payroll_monthly_entry: a % entry does not become %', OLD.status, NEW.status USING ERRCODE = 'check_violation';
    END IF;
    content := OLD.status = 'BORRADOR' AND NEW.status = 'BORRADOR';
    saved := OLD.status = 'BORRADOR' AND NEW.status IN ('BORRADOR', 'DESCARTADA');
    IF NOT content AND (NEW.overtime_hours <> OLD.overtime_hours OR NEW.extra_bonus <> OLD.extra_bonus OR NEW.productivity <> OLD.productivity
         OR NEW.support IS DISTINCT FROM OLD.support OR NEW.agreement IS DISTINCT FROM OLD.agreement
         OR NEW.indicator IS DISTINCT FROM OLD.indicator) THEN
      RAISE EXCEPTION 'payroll_monthly_entry: only a save over a draft changes its values (BR-PRL-057)' USING ERRCODE = 'check_violation';
    END IF;
    IF saved AND NEW.saved_at <= OLD.saved_at THEN
      RAISE EXCEPTION 'payroll_monthly_entry: a save or a discard moves saved_at forward, the staleness mark of a run (BR-PRL-057)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT saved AND (NEW.saved_by <> OLD.saved_by OR NEW.saved_at <> OLD.saved_at) THEN
      RAISE EXCEPTION 'payroll_monthly_entry: only a save or a discard moves saved_at, the staleness mark of a run (BR-PRL-057)'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;

  SELECT kind INTO p FROM public.payroll_period WHERE tenant_id = NEW.tenant_id AND id = NEW.period_id FOR SHARE;
  SELECT scheme, frequency, overtime_allowed, productivity_allowed INTO f
    FROM public.payroll_employee WHERE tenant_id = NEW.tenant_id AND id = NEW.payroll_employee_id FOR SHARE;
  IF content OR NEW.status = 'DESCARTADA' THEN
    -- A write of the draft or its discard: the run has not left its draft. A discard never needs the file to fit any more (its scheme
    -- or frequency may have changed since the save): only a write of values does.
    IF content AND (f.frequency IS NULL OR p.kind IS NULL OR f.scheme = 'TURNOS' OR NOT (
         (p.kind = 'Q2' AND f.frequency = 'QUINCENAL') OR (p.kind = 'MES' AND f.frequency IN ('MENSUAL', 'MENSUAL_ANTICIPO')))) THEN
      RAISE EXCEPTION 'payroll_monthly_entry: an entry is for a fixed-salary file whose frequency the period closes (BR-PRL-057)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF content AND ((NEW.overtime_hours > 0 AND NOT f.overtime_allowed) OR (NEW.productivity > 0 AND NOT f.productivity_allowed)) THEN
      RAISE EXCEPTION 'payroll_monthly_entry: hours or productivity above 0 for a file without the permission (BR-PRL-057, BR-PRL-070)'
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT status INTO r FROM public.payroll_run
     WHERE tenant_id = NEW.tenant_id AND period_id = NEW.period_id AND frequency = f.frequency AND kind = 'ORDINARIA'
       AND status IN ('EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA') LIMIT 1 FOR SHARE;
    IF FOUND THEN
      RAISE EXCEPTION 'payroll_monthly_entry: the period''s run has left its draft (BR-PRL-057)' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF TG_OP = 'UPDATE' AND NEW.status = 'EN_PLANILLA' THEN
    -- The freeze names the run that is being submitted: the period's and the file's frequency's.
    SELECT period_id, frequency, kind, status INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.run_id FOR SHARE;
    IF NOT FOUND OR r.kind <> 'ORDINARIA' OR r.period_id <> NEW.period_id OR r.frequency <> f.frequency THEN
      RAISE EXCEPTION 'payroll_monthly_entry: an entry is frozen only by the ordinary run of its period and frequency (BR-PRL-057)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- The freeze is the submission's: the run is still BORRADOR or just sent.
    IF OLD.status = 'BORRADOR' AND r.status NOT IN ('BORRADOR', 'EN_REVISION') THEN
      RAISE EXCEPTION 'payroll_monthly_entry: an entry is frozen only into a run being submitted (BR-PRL-057)' USING ERRCODE = 'check_violation';
    END IF;
    -- ... and only for a file the run pays: an entry of one the roster leaves out is never marked paid (BR-PRL-057).
    IF OLD.status = 'BORRADOR' AND NOT EXISTS (SELECT 1 FROM public.payroll_run_line
         WHERE tenant_id = NEW.tenant_id AND run_id = NEW.run_id AND payroll_employee_id = NEW.payroll_employee_id) THEN
      RAISE EXCEPTION 'payroll_monthly_entry: an entry is frozen only into a run that has a line of its file (BR-PRL-057)'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF TG_OP = 'UPDATE' AND NEW.status = 'INTEGRADA' THEN
    -- The integration is the approval's: the same run, now approved.
    SELECT status INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.run_id FOR SHARE;
    IF NEW.run_id IS DISTINCT FROM OLD.run_id OR NOT FOUND OR r.status <> 'APROBADA' THEN
      RAISE EXCEPTION 'payroll_monthly_entry: an entry is integrated by the approval of the run it was frozen into (BR-PRL-057)'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF TG_OP = 'UPDATE' AND NEW.status = 'BORRADOR' AND OLD.status <> 'BORRADOR' THEN
    -- A thaw: the run it was frozen into is a draft again, voided or dropped.
    SELECT status INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = OLD.run_id FOR SHARE;
    IF NOT FOUND OR r.status NOT IN ('BORRADOR', 'ANULADA', 'DESCARTADA') THEN
      RAISE EXCEPTION 'payroll_monthly_entry: an entry is thawed only when its run is a draft again, voided or dropped (BR-PRL-057)'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_monthly_entry_guard_tg BEFORE INSERT OR UPDATE ON payroll_monthly_entry
  FOR EACH ROW EXECUTE FUNCTION payroll_monthly_entry_guard();
CREATE TRIGGER payroll_monthly_entry_no_delete_tg BEFORE DELETE ON payroll_monthly_entry
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_monthly_entry_no_truncate_tg BEFORE TRUNCATE ON payroll_monthly_entry
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE payroll_monthly_entry ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_monthly_entry FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_monthly_entry_isolation ON payroll_monthly_entry
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON payroll_monthly_entry TO bba_app;
GRANT INSERT (id, tenant_id, period_id, payroll_employee_id, overtime_hours, extra_bonus, productivity, support, agreement, indicator, status,
  saved_by, saved_at, created_at, created_by, updated_at, updated_by) ON payroll_monthly_entry TO bba_app;
GRANT UPDATE (overtime_hours, extra_bonus, productivity, support, agreement, indicator, status, run_id, saved_by, saved_at, updated_at,
  updated_by, version) ON payroll_monthly_entry TO bba_app;
