-- The payroll run (slice 20d, lane D of the parity sprint). Owning module: payroll (package prl.run). Implements: UC-PRL-017..025;
-- BR-PRL-024..031 (what a run computes), BR-PRL-030 (the run, its approval and the three people), BR-PRL-031 (its entry PL),
-- BR-PRL-032 (its void), BR-APR-001/002/007, BR-JRN-014, BR-JRN-018, BR-JRN-019, BR-NUM-002 (`NOM-YYYY-NNNNNN`), ADR-0016 amendment 6,
-- ADR-0017 amendment 12. The registration migration V20261212000000 already admits the origin PAYROLL, the type PL, the document
-- PAYROLL_RUN, the approval subject PAYROLL and the sixteen roles; nothing of them is restated here.
--
-- `payroll_run`: one computation of a validated pay period, prepared (`BORRADOR`) by one person, sent to approval (`EN_APROBACION`, a
-- PAYROLL round of one step), approved by another (`APROBADA`, which posts its entry) or rejected (back to `BORRADOR`), discarded
-- (`DESCARTADA`) while a draft, or voided (`ANULADA`) while approved and unpaid; `PAGADA` and the way back to `APROBADA` are slice 20e's
-- payment (this migration admits neither transition: 20e's migration replaces `payroll_run_guard` with the payment's proof, so a run
-- cannot be marked paid, nor un-paid and voided, by a bare UPDATE meanwhile). Full standard columns.
--
-- The database keeps every invariant for every writer, `bba_owner` included (TC-PRL-017..025 break each one):
--   - payroll_run_guard: a run is inserted `BORRADOR` at version 1 on a period that is `VALIDADO` right now, copying that validation
--     (`validated_by`, `validated_at`: the stamp), prepared by someone other than the validator; the only changes are the transitions
--     above and a recomputation (`BORRADOR` to `BORRADOR`, which takes the period's current stamp). Every move out of `BORRADOR`
--     needs the period still `VALIDADO` with the same stamp (a period reopened and validated again leaves the draft stale: it is
--     recomputed first); approval needs its round APPROVED by someone who is neither its preparer nor its period's validator
--     (BR-PRL-030: three people act); a void is not the preparer's (BR-APR-007); a decided run's totals and stamp never change.
--   - payroll_run_line_guard: lines are written (and replaced) only while their run is `BORRADOR`, never updated.
--   - payroll_run_totals_agree (deferred, at commit, on the run): the totals and counts are the lines' (gross, deductions, net, employer
--     cost, provisions), each line's concept is one the run's kind allows, and a run past `BORRADOR` has lines. It hangs on the run's
--     row, not on each line, so a run of ten thousand lines costs one aggregate; the service updates the run in the transaction that
--     replaces its lines, and every transition re-runs the proof.
--   - payroll_run_entry_agrees (deferred, on the run and on its entry): a run `APROBADA`, `PAGADA` or `ANULADA` has its own entry PL,
--     origin PAYROLL, document PAYROLL_RUN, dated the period's last day, referencing the run's number, of the total the lines give
--     (gross + employer cost + provisions: the debits of BR-PRL-031) and POSTED while the run stands, VOIDED once annulled; a run in
--     any other status has none (BR-JRN-014: the journal cannot void it alone). Which role's account each line used is the service's
--     (the roles may be remapped later, which must not break a void).
--     Its entry also has no partner and no line on a dimension the run's own lines lack (a project only on a debit line).
--   - payroll_period_reopen_guard: a period with a live run past `BORRADOR` is not reopened.
--
-- `payroll_run_line` has no standard columns (no version, no `updated_*`): a line is written with its draft and replaced whole by its
-- recomputation, never updated (its guard refuses it), and the run carries the version and who changed it, as `purchase_order_line`.
-- `line_count` and `employee_count` are proofs against the lines at commit, not maintained counters (no COUNTERS.md row). Only the
-- draft's preparer recomputes it (the guard checks `updated_by`), so no second holder of the code (unless he forges the trace) rewrites what he will approve.
-- The guards read `payroll_period` and `payroll_run` under RLS: a backfill that lifts FORCE on one table only passes blind.
-- Measured (PayrollRunVolumeTest, 600 guards, 9 000 attendance rows, 21 earlier approved fortnights): prepare 0.8 s, recompute 0.8 s,
-- approve 0.3 s, one aggregate per proof.
--
-- Lock order (UseCase-PRL.md): the period `FOR NO KEY UPDATE`, then the run; the guards read the period `FOR SHARE`, so a reopening
-- (which holds the period first and then reads the runs) and a run's write never cross.
--
-- Indexes, each for a named query: `payroll_run_tenant_id_uq (tenant_id, id)` the target of the lines' and 20e's foreign keys;
-- `payroll_run_number_key (tenant_id, number)` BR-NUM-002 and UC-PRL-018's default sort `-number`; `payroll_run_live_uq` the one live
-- ORDINARIA per period and frequency (BR-PRL-030, `DESCARTADA` and `ANULADA` outside it); `payroll_run_period_idx (tenant_id, period_id,
-- status)` the runs of a period (the close check, the reopening guard, UC-PRL-018's filter) and the period's foreign key;
-- `payroll_run_status_idx (tenant_id, status, number)` the approver's and the payer's trays; `payroll_run_entry_uq` one run per entry;
-- `payroll_run_round_idx` the round's foreign key. Lines: the primary key (a run's lines in order), `payroll_run_line_employee_idx
-- (tenant_id, payroll_employee_id, run_id)` an employee's lines across runs (the year to date of BR-PRL-028, the salary book) and the
-- file's foreign key, and a partial index per optional dimension (their foreign keys). A company has a few dozen runs a year; a run of
-- 600 employees holds about 4 000 lines (about 10 000 at the launch tenant's guards with project splits).

CREATE TABLE payroll_run (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  number            text        COLLATE "C" NOT NULL CONSTRAINT payroll_run_number_ck CHECK (number ~ '^NOM-[0-9]{4}-[0-9]{6,7}$'),
  period_id         uuid        NOT NULL,
  -- The period's last day, copied (the guard checks it): the entry's date and the number's year (BR-NUM-002).
  period_end        date        NOT NULL,
  kind              text        NOT NULL CONSTRAINT payroll_run_kind_ck CHECK (kind IN ('ORDINARIA', 'COMPLEMENTARIA', 'AGUINALDO', 'BONO14')),
  frequency         text        NOT NULL CONSTRAINT payroll_run_frequency_ck CHECK (frequency IN ('QUINCENAL', 'MENSUAL')),
  status            text        NOT NULL CONSTRAINT payroll_run_status_ck
                                  CHECK (status IN ('BORRADOR', 'EN_APROBACION', 'APROBADA', 'PAGADA', 'ANULADA', 'DESCARTADA')),
  prepared_by       uuid        NOT NULL,
  -- The period's validation this computation rests on (BR-PRL-030): the stamp a stale draft is told by.
  validated_by      uuid        NOT NULL,
  validated_at      timestamptz NOT NULL,
  submitted_by      uuid,
  round_id          uuid,
  approved_by       uuid,
  approved_at       timestamptz,
  entry_id          uuid,
  void_reason       text        CONSTRAINT payroll_run_void_reason_ck
                                  CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                         AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at         timestamptz,
  voided_by         uuid,
  -- Cents. gross: every earning (the absences negative); deductions: the worker's IGSS, the ISR and the store deductions; net = gross -
  -- deductions; employer_cost: the employer's IGSS, INTECAP and IRTRA; provisions: the four monthly provisions (BR-PRL-026, 027, 029).
  gross             bigint      NOT NULL CONSTRAINT payroll_run_gross_ck CHECK (gross BETWEEN 0 AND 1000000000000),
  deductions        bigint      NOT NULL CONSTRAINT payroll_run_deductions_ck CHECK (deductions BETWEEN 0 AND 1000000000000),
  net               bigint      NOT NULL CONSTRAINT payroll_run_net_ck CHECK (net BETWEEN 0 AND 1000000000000),
  employer_cost     bigint      NOT NULL CONSTRAINT payroll_run_employer_ck CHECK (employer_cost BETWEEN 0 AND 1000000000000),
  provisions        bigint      NOT NULL CONSTRAINT payroll_run_provisions_ck CHECK (provisions BETWEEN 0 AND 1000000000000),
  employee_count    integer     NOT NULL CONSTRAINT payroll_run_employees_ck CHECK (employee_count BETWEEN 0 AND 100000),
  line_count        integer     NOT NULL CONSTRAINT payroll_run_lines_ck CHECK (line_count BETWEEN 0 AND 1000000),
  -- The legal parameters still PENDIENTE de revisión that the computation used (BR-PRL-038): shown on the run's page.
  pending_keys      text[]      NOT NULL DEFAULT '{}' CONSTRAINT payroll_run_pending_ck CHECK (array_position(pending_keys, NULL) IS NULL),
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_run_net_agrees_ck CHECK (net = gross - deductions),
  CONSTRAINT payroll_run_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM period_end)::integer),
  CONSTRAINT payroll_run_round_ck CHECK ((status IN ('EN_APROBACION', 'APROBADA', 'PAGADA', 'ANULADA')) <= (round_id IS NOT NULL)
                                         AND (round_id IS NULL OR submitted_by IS NOT NULL)),
  CONSTRAINT payroll_run_approved_ck CHECK (
    (status IN ('APROBADA', 'PAGADA', 'ANULADA')) = (approved_by IS NOT NULL AND approved_at IS NOT NULL)),
  CONSTRAINT payroll_run_entry_ck CHECK ((status IN ('APROBADA', 'PAGADA', 'ANULADA')) = (entry_id IS NOT NULL)),
  CONSTRAINT payroll_run_void_ck CHECK (
    (status = 'ANULADA') = (void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)
    AND (status = 'ANULADA' OR (void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL))),
  CONSTRAINT payroll_run_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_run_number_key UNIQUE (tenant_id, number),
  CONSTRAINT payroll_run_period_fk FOREIGN KEY (tenant_id, period_id) REFERENCES payroll_period (tenant_id, id),
  CONSTRAINT payroll_run_round_fk FOREIGN KEY (tenant_id, round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT payroll_run_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- One live ordinary run per period and frequency (BR-PRL-030; a discarded or voided one is not live).
CREATE UNIQUE INDEX payroll_run_live_uq ON payroll_run (tenant_id, period_id, frequency)
  WHERE kind = 'ORDINARIA' AND status IN ('BORRADOR', 'EN_APROBACION', 'APROBADA', 'PAGADA');
CREATE INDEX payroll_run_period_idx ON payroll_run (tenant_id, period_id, status);
CREATE INDEX payroll_run_status_idx ON payroll_run (tenant_id, status, number);
CREATE UNIQUE INDEX payroll_run_entry_uq ON payroll_run (tenant_id, entry_id) WHERE entry_id IS NOT NULL;
CREATE INDEX payroll_run_round_idx ON payroll_run (tenant_id, round_id) WHERE round_id IS NOT NULL;

CREATE TABLE payroll_run_line (
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  run_id               uuid        NOT NULL,
  line_no              integer     NOT NULL CONSTRAINT payroll_run_line_no_ck CHECK (line_no BETWEEN 1 AND 1000000),
  payroll_employee_id  uuid        NOT NULL,
  concept              text        NOT NULL CONSTRAINT payroll_run_line_concept_ck CHECK (concept IN (
                                     'SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION', 'BONIFICACION',
                                     'IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA', 'IGSS_PATRONAL', 'INTECAP', 'IRTRA',
                                     'PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE', 'PROVISION_VACATION',
                                     'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE')),
  -- Thousandths of a day or an hour for the concepts that have one (the absence's days, the overtime's hours), else null.
  quantity             bigint      CONSTRAINT payroll_run_line_quantity_ck CHECK (quantity BETWEEN 0 AND 744000),
  -- Cents: the absence is negative, every other concept positive (a zero is no line).
  amount               bigint      NOT NULL CONSTRAINT payroll_run_line_amount_ck CHECK (amount BETWEEN -1000000000000 AND 1000000000000 AND amount <> 0),
  branch_id            uuid        NOT NULL,
  cost_centre_id       uuid,
  business_line_id     uuid,
  project_id           uuid,
  adjust_reason        text        CONSTRAINT payroll_run_line_reason_ck
                                     CHECK (btrim(adjust_reason) = adjust_reason AND char_length(adjust_reason) BETWEEN 1 AND 200
                                            AND adjust_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  -- The employee's salary or file changed since the last approved run (BR-PRL-020); set on their first line.
  salary_changed       boolean     NOT NULL DEFAULT false,
  PRIMARY KEY (tenant_id, run_id, line_no),
  CONSTRAINT payroll_run_line_sign_ck CHECK ((concept = 'AUSENCIA') = (amount < 0)),
  CONSTRAINT payroll_run_line_reason_concept_ck CHECK ((concept = 'AJUSTE') = (adjust_reason IS NOT NULL)),
  CONSTRAINT payroll_run_line_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id),
  CONSTRAINT payroll_run_line_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id),
  CONSTRAINT payroll_run_line_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT payroll_run_line_cost_centre_fk FOREIGN KEY (tenant_id, cost_centre_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT payroll_run_line_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT payroll_run_line_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id)
);

CREATE INDEX payroll_run_line_employee_idx ON payroll_run_line (tenant_id, payroll_employee_id, run_id);
CREATE INDEX payroll_run_line_branch_idx ON payroll_run_line (tenant_id, branch_id);
CREATE INDEX payroll_run_line_cost_centre_idx ON payroll_run_line (tenant_id, cost_centre_id) WHERE cost_centre_id IS NOT NULL;
CREATE INDEX payroll_run_line_business_line_idx ON payroll_run_line (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;
CREATE INDEX payroll_run_line_project_idx ON payroll_run_line (tenant_id, project_id) WHERE project_id IS NOT NULL;

-- ---- guards ------------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION payroll_run_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p  record;
  r  record;
  a  record;
BEGIN
  -- The period, held FOR SHARE: a reopening of it (which takes it FOR NO KEY UPDATE) waits for this write, and this write waits for it.
  SELECT novelty_status, validated_by, validated_at, kind, end_date INTO p FROM public.payroll_period
   WHERE tenant_id = NEW.tenant_id AND id = NEW.period_id FOR SHARE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_run %: its period does not exist', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.period_end <> p.end_date OR (p.kind = 'MES') <> (NEW.frequency = 'MENSUAL') THEN
    RAISE EXCEPTION 'payroll_run %: its end date and frequency are its period''s (BR-PRL-021)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'BORRADOR' OR NEW.version <> 1 OR NEW.round_id IS NOT NULL OR NEW.entry_id IS NOT NULL OR NEW.submitted_by IS NOT NULL
       OR NEW.approved_by IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a run is inserted BORRADOR at version 1, with no round and no entry (BR-PRL-030)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF p.novelty_status <> 'VALIDADO' OR p.validated_by IS DISTINCT FROM NEW.validated_by OR p.validated_at IS DISTINCT FROM NEW.validated_at THEN
      RAISE EXCEPTION 'payroll_run %: a run copies the validation of its period, which must be VALIDADO (BR-PRL-030)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.prepared_by = NEW.validated_by THEN
      RAISE EXCEPTION 'payroll_run %: whoever validated the novedades does not prepare the run (BR-PRL-030)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.number <> OLD.number OR NEW.period_id <> OLD.period_id
     OR NEW.kind <> OLD.kind OR NEW.frequency <> OLD.frequency OR NEW.prepared_by <> OLD.prepared_by
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_run %: its number, period, kind, frequency, preparer and creation never change', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_run %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'BORRADOR' THEN
    -- A recomputation: the period is validated now, and the run takes that validation.
    IF p.novelty_status <> 'VALIDADO' OR p.validated_by IS DISTINCT FROM NEW.validated_by OR p.validated_at IS DISTINCT FROM NEW.validated_at
       OR NEW.validated_by = NEW.prepared_by OR NEW.updated_by IS DISTINCT FROM NEW.prepared_by THEN
      RAISE EXCEPTION 'payroll_run %: recomputed by its preparer, on its period''s current validation (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.submitted_by IS DISTINCT FROM OLD.submitted_by OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a recomputation changes the figures only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- Every other move keeps the figures and the stamp as they were.
  IF NEW.gross <> OLD.gross OR NEW.deductions <> OLD.deductions OR NEW.net <> OLD.net OR NEW.employer_cost <> OLD.employer_cost
     OR NEW.provisions <> OLD.provisions OR NEW.employee_count <> OLD.employee_count OR NEW.line_count <> OLD.line_count
     OR NEW.validated_by <> OLD.validated_by OR NEW.validated_at <> OLD.validated_at OR NEW.pending_keys <> OLD.pending_keys THEN
    RAISE EXCEPTION 'payroll_run %: a run''s figures and validation change only by a recomputation of its draft (BR-PRL-030)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;

  -- The round, its submitter and the approval's time are set by their own move only.
  IF NOT (OLD.status = 'BORRADOR' AND NEW.status = 'EN_APROBACION') AND NEW.submitted_by IS DISTINCT FROM OLD.submitted_by THEN
    RAISE EXCEPTION 'payroll_run %: its submitter is set by its submission only', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'EN_APROBACION' AND NEW.status = 'APROBADA') AND NEW.approved_at IS DISTINCT FROM OLD.approved_at THEN
    RAISE EXCEPTION 'payroll_run %: its approval''s time is set by its approval only', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status IN ('APROBADA', 'PAGADA', 'ANULADA') AND NEW.round_id IS DISTINCT FROM OLD.round_id THEN
    RAISE EXCEPTION 'payroll_run %: a decided run keeps its round', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'EN_APROBACION' THEN
    IF p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at THEN
      RAISE EXCEPTION 'payroll_run %: its period was reopened or validated again since it was computed (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    IF r.subject_type IS DISTINCT FROM 'PAYROLL' OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN'
       OR NEW.round_id IS NOT DISTINCT FROM OLD.round_id
       OR NOT EXISTS (SELECT 1 FROM public.approval_step s WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.round_id
                       AND s.kind = 'SUBMIT' AND s.actor_id = NEW.submitted_by) THEN
      RAISE EXCEPTION 'payroll_run %: submitted on a new PAYROLL round of its own, open and submitted by its submitter (BR-PRL-030)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.entry_id IS NOT NULL OR NEW.approved_by IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a submission has no entry and no approver', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'EN_APROBACION' AND NEW.status = 'APROBADA' THEN
    IF p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at THEN
      RAISE EXCEPTION 'payroll_run %: its period was reopened or validated again since it was computed (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.entry_id IS NULL THEN
      RAISE EXCEPTION 'payroll_run %: approved on its own round, with its entry (BR-PRL-030)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    SELECT s.actor_id INTO a FROM public.approval_step s
     WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.round_id AND s.kind = 'APPROVE' ORDER BY s.id LIMIT 1;
    IF r.status IS DISTINCT FROM 'APPROVED' OR a.actor_id IS DISTINCT FROM NEW.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: APROBADA only with its round approved by its approver (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.approved_by = NEW.prepared_by OR NEW.approved_by = NEW.validated_by THEN
      RAISE EXCEPTION 'payroll_run %: its approver is neither its preparer nor its period''s validator (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'EN_APROBACION' AND NEW.status = 'BORRADOR' THEN
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR r.status IS DISTINCT FROM 'REJECTED' OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: back to BORRADOR only with its round rejected (BR-PRL-030)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'DESCARTADA' THEN
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a discard changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'ANULADA' THEN
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a void keeps its entry and its approval', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-007: whoever prepared a run cannot void it, the owner role included.
    IF NEW.voided_by IS NOT DISTINCT FROM OLD.prepared_by THEN
      RAISE EXCEPTION 'payroll_run %: whoever prepared a run cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    -- APROBADA to PAGADA and back are slice 20e's: its migration replaces this function with the payment's proof.
    RAISE EXCEPTION 'payroll_run %: % to % is not a transition of BR-PRL-030', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_run_guard_tg BEFORE INSERT OR UPDATE ON payroll_run
  FOR EACH ROW EXECUTE FUNCTION payroll_run_guard();
CREATE TRIGGER payroll_run_no_delete_tg BEFORE DELETE ON payroll_run FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_run_no_truncate_tg BEFORE TRUNCATE ON payroll_run FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- Lines are written and replaced only while the run is a draft (the run held FOR SHARE: a submission waits for the lines being written).
CREATE FUNCTION payroll_run_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  st text;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'payroll_run_line: a line is replaced with its run''s recomputation, never changed (BR-PRL-030)'
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT status INTO st FROM public.payroll_run
   WHERE tenant_id = CASE TG_OP WHEN 'DELETE' THEN OLD.tenant_id ELSE NEW.tenant_id END
     AND id = CASE TG_OP WHEN 'DELETE' THEN OLD.run_id ELSE NEW.run_id END FOR SHARE;
  IF st IS DISTINCT FROM 'BORRADOR' THEN
    RAISE EXCEPTION 'payroll_run_line: the lines of a run change only while it is BORRADOR (BR-PRL-030)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN CASE TG_OP WHEN 'DELETE' THEN OLD ELSE NEW END;
END
$$;

CREATE TRIGGER payroll_run_line_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON payroll_run_line
  FOR EACH ROW EXECUTE FUNCTION payroll_run_line_guard();
CREATE TRIGGER payroll_run_line_no_truncate_tg BEFORE TRUNCATE ON payroll_run_line FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- A period with a run past its draft is not reopened (UC-PRL-016 E4, reason RUN).
CREATE FUNCTION payroll_period_reopen_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF OLD.novelty_status = 'VALIDADO' AND NEW.novelty_status = 'REABIERTO'
     AND EXISTS (SELECT 1 FROM public.payroll_run r
                  WHERE r.tenant_id = OLD.tenant_id AND r.period_id = OLD.id AND r.status IN ('EN_APROBACION', 'APROBADA', 'PAGADA')) THEN
    RAISE EXCEPTION 'payroll_period %: a period with a run past its draft is not reopened (BR-PRL-023)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_period_reopen_guard_tg BEFORE UPDATE OF novelty_status ON payroll_period
  FOR EACH ROW EXECUTE FUNCTION payroll_period_reopen_guard();

-- ---- the checks at commit ------------------------------------------------------------------------------------------------------------

-- The run's lines and its figures (BR-PRL-026, BR-PRL-030): one aggregate over the run's lines.
CREATE FUNCTION payroll_run_totals_agree(p_tenant uuid, p_run uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
  s  record;
BEGIN
  SELECT * INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = p_run;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_run_line: its run % does not exist', p_run USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, count(DISTINCT payroll_employee_id) AS emp,
         coalesce(sum(amount) FILTER (WHERE concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES',
                                                         'VACACION', 'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE')), 0) AS gross,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA')), 0) AS deductions,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_PATRONAL', 'INTECAP', 'IRTRA')), 0) AS employer,
         coalesce(sum(amount) FILTER (WHERE concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE',
                                                         'PROVISION_VACATION')), 0) AS provisions,
         count(*) FILTER (WHERE NOT (CASE r.kind
                WHEN 'ORDINARIA' THEN concept NOT IN ('AJUSTE', 'AGUINALDO_PAGO', 'BONO14_PAGO')
                WHEN 'COMPLEMENTARIA' THEN concept = 'AJUSTE'
                WHEN 'AGUINALDO' THEN concept IN ('AGUINALDO_PAGO', 'ISR')
                ELSE concept IN ('BONO14_PAGO', 'ISR') END)) AS foreign_concepts
    INTO s
    FROM public.payroll_run_line WHERE tenant_id = r.tenant_id AND run_id = r.id;
  IF s.n <> r.line_count OR s.emp <> r.employee_count OR s.gross <> r.gross OR s.deductions <> r.deductions OR s.employer <> r.employer_cost
     OR s.provisions <> r.provisions THEN
    RAISE EXCEPTION 'payroll_run %: its figures are not its lines'' (BR-PRL-026, BR-PRL-030)', r.number USING ERRCODE = 'check_violation';
  END IF;
  IF s.foreign_concepts > 0 THEN
    RAISE EXCEPTION 'payroll_run %: a % run holds only the concepts of its kind (BR-PRL-030, BR-PRL-036)', r.number, r.kind
      USING ERRCODE = 'check_violation';
  END IF;
  IF r.status NOT IN ('BORRADOR', 'DESCARTADA') AND s.n = 0 THEN
    RAISE EXCEPTION 'payroll_run %: a run past its draft has lines (BR-PRL-030)', r.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The run and its entry (BR-PRL-031, BR-JRN-014).
CREATE FUNCTION payroll_run_entry_agrees(p_tenant uuid, p_run uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
BEGIN
  SELECT * INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = p_run;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_run %: an entry of a payroll run needs its run (BR-JRN-014)', p_run USING ERRCODE = 'check_violation';
  END IF;
  IF r.status NOT IN ('APROBADA', 'PAGADA', 'ANULADA') THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = r.tenant_id AND e.document_type = 'PAYROLL_RUN' AND e.document_id = r.id) THEN
      RAISE EXCEPTION 'payroll_run %: a % run has no entry (BR-PRL-031)', r.number, r.status USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = r.tenant_id AND e.id = r.entry_id AND e.origin = 'PAYROLL' AND e.type = 'PL'
          AND e.document_type = 'PAYROLL_RUN' AND e.document_id = r.id AND e.document_purpose = 'MAIN'
          AND e.document_date = r.period_end AND e.reference = r.number
          AND e.total = r.gross + r.employer_cost + r.provisions AND e.partner_id IS NULL
          AND e.status = CASE r.status WHEN 'ANULADA' THEN 'VOIDED' ELSE 'POSTED' END) THEN
    RAISE EXCEPTION 'payroll_run %: its entry must be its own PL, dated its period''s last day, of the total its lines give, posted while the run stands and voided once annulled (BR-PRL-031, BR-JRN-014)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- No line of the entry carries a dimension the run's own lines lack (a project only on a debit line, so a line with none matches
  -- any project of its branch, cost centre and business line). The accounts are the roles', which may be remapped later.
  IF EXISTS (
       WITH dims AS MATERIALIZED (SELECT DISTINCT branch_id, cost_centre_id, business_line_id, project_id
                       FROM public.payroll_run_line WHERE tenant_id = r.tenant_id AND run_id = r.id)
       SELECT 1 FROM public.journal_entry_line j
        WHERE j.tenant_id = r.tenant_id AND j.entry_id = r.entry_id
          AND NOT EXISTS (SELECT 1 FROM dims d WHERE d.branch_id IS NOT DISTINCT FROM j.branch_id
                             AND d.cost_centre_id IS NOT DISTINCT FROM j.cost_center_id
                             AND d.business_line_id IS NOT DISTINCT FROM j.business_line_id
                             AND (j.project_id IS NULL OR d.project_id = j.project_id))) THEN
    RAISE EXCEPTION 'payroll_run %: its entry''s lines carry the dimensions of the run''s lines and no other (BR-PRL-031)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION payroll_run_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.payroll_run_totals_agree(NEW.tenant_id, NEW.id);
  PERFORM public.payroll_run_entry_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER payroll_run_check_tg
  AFTER INSERT OR UPDATE ON payroll_run DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION payroll_run_check();

-- The journal's side: an entry naming a payroll run is that run's entry, and agrees with it whenever it is inserted or changes state.
CREATE FUNCTION journal_entry_payroll_run_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.payroll_run r WHERE r.tenant_id = NEW.tenant_id AND r.id = NEW.document_id AND r.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a payroll run is that run''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.payroll_run_entry_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_payroll_run_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'PAYROLL_RUN') EXECUTE FUNCTION journal_entry_payroll_run_check();

-- Called by the trigger functions above, which run as the application role.
GRANT EXECUTE ON FUNCTION payroll_run_totals_agree(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION payroll_run_entry_agrees(uuid, uuid) TO bba_app;

-- ---- isolation and grants ----------------------------------------------------------------------------------------------------------

ALTER TABLE payroll_run ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_run FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_run_isolation ON payroll_run
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE payroll_run_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_run_line FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_run_line_isolation ON payroll_run_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-017 inserts the run with its lines; UC-PRL-020 replaces the lines and the figures; UC-PRL-021..025 move its state. Nothing
-- deletes a run; a draft's lines are deleted by its recomputation.
GRANT SELECT ON payroll_run TO bba_app;
GRANT INSERT (id, tenant_id, number, period_id, period_end, kind, frequency, status, prepared_by, validated_by, validated_at, gross,
  deductions, net, employer_cost, provisions, employee_count, line_count, pending_keys, created_at, created_by, updated_at, updated_by)
  ON payroll_run TO bba_app;
GRANT UPDATE (status, validated_by, validated_at, submitted_by, round_id, approved_by, approved_at, entry_id, void_reason, voided_at,
  voided_by, gross, deductions, net, employer_cost, provisions, employee_count, line_count, pending_keys, updated_at, updated_by,
  version) ON payroll_run TO bba_app;
GRANT SELECT, INSERT, DELETE ON payroll_run_line TO bba_app;
