-- T-PRL-RUN RUN-2 (V338:Q6, V338:Q13; V3-C1, V3-C2): the fortnight advance per cut. Owner: payroll.
--
-- What this file does (UC-PRL-081, UC-PRL-082, UC-PRL-083; BR-PRL-054, BR-PRL-055):
--   1. payroll_run: the cut's general rate (default 50 %), the three confirmations (the excess over what is earned to the 15th, a cut that pays
--      nothing, the month's periodicity and earned salary), and the seal of the load (who, when, and a stamp of the rules, salaries and
--      dimensions it rests on). advance_account_id and bank_account_id are RUN-1's columns, set here at preparation. Every other kind of run
--      keeps the defaults and no account (payroll_run_cut_ck).
--   2. payroll_advance_rule: one row per advance run and labour file that departs from the general rate (the four modes), written while the
--      run is BORRADOR by its preparer. payroll_run_revision: the recall's history, append-only.
--   3. payroll_run_guard restated whole from V20261219050000 (its newest text): the submission of an advance needs its load confirmed by the
--      submitter, the month confirmed, the account and bank set and apart (or the zero cut confirmed); a change of the cut clears the
--      confirmation; the recall (EN_REVISION or VALIDADA to BORRADOR on a WITHDRAWN round, by the preparer, advances only); an advance keeps the
--      cut's bank through a return and a void of its payment.
--   4. payroll_run_totals_agree restated whole from V20261214580200 (its newest text): an advance past its draft may have no line (a cut that pays
--      nothing is PAGADA with no payment and no lot).
--   5. approval_step_guard (V20261213100000) and approval_round_withdrawn_check (V20261207235500) restated whole with a PAYROLL round
--      withdrawable (RECONCILE section 2): approval_round_withdrawn_ck is already widened by V20261219000000. A withdrawn PAYROLL round belongs
--      to an ANTICIPO run back in BORRADOR on that round, recalled by its preparer, who left a revision.
--
-- Not done here (RUN-2's later stage): the settlement's netting up to what is available and the carried balance (BR-PRL-026).
-- The carried balance is a read of the paid advances against the ANTICIPO_APLICADO lines (the ledger), so no memo concept is added.
--
-- Lock order: the period, the run, its round (the recall: the run, then its round withdrawn); the rules and the revision are written under
-- the run's lock. Indexes: the rule's primary key serves the run's rules and the employee's foreign key is the second key column's
-- index (payroll_advance_rule_employee_idx); the revision's primary key serves the run's history.

-- ---- 1. the run's cut ---------------------------------------------------------------------------------------------------------------
ALTER TABLE payroll_run ADD COLUMN general_rate_bp integer NOT NULL DEFAULT 5000
  CONSTRAINT payroll_run_general_rate_ck CHECK (general_rate_bp BETWEEN 0 AND 10000);
ALTER TABLE payroll_run ADD COLUMN excess_confirmed boolean NOT NULL DEFAULT false;
ALTER TABLE payroll_run ADD COLUMN zero_confirmed boolean NOT NULL DEFAULT false;
ALTER TABLE payroll_run ADD COLUMN month_confirmed boolean NOT NULL DEFAULT false;
ALTER TABLE payroll_run ADD COLUMN load_confirmed_by uuid;
ALTER TABLE payroll_run ADD COLUMN load_confirmed_at timestamptz;
ALTER TABLE payroll_run ADD COLUMN load_stamp text COLLATE "C" CONSTRAINT payroll_run_load_stamp_ck CHECK (load_stamp ~ '^[0-9a-f]{64}$');
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_load_ck
  CHECK ((load_confirmed_by IS NULL) = (load_confirmed_at IS NULL) AND (load_confirmed_by IS NULL) = (load_stamp IS NULL));
-- Only an advance has a cut: any other run keeps the defaults, no confirmation and no asset account.
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_cut_ck
  CHECK (kind = 'ANTICIPO' OR (general_rate_bp = 5000 AND NOT excess_confirmed AND NOT zero_confirmed AND NOT month_confirmed
                               AND load_confirmed_by IS NULL AND advance_account_id IS NULL)) NOT VALID;
ALTER TABLE payroll_run VALIDATE CONSTRAINT payroll_run_cut_ck;
GRANT INSERT (general_rate_bp, advance_account_id) ON payroll_run TO bba_app;
GRANT UPDATE (general_rate_bp, excess_confirmed, zero_confirmed, month_confirmed, load_confirmed_by, load_confirmed_at, load_stamp)
  ON payroll_run TO bba_app;

-- ---- 2. the rules and the recall's history ---------------------------------------------------------------------------------------------
CREATE TABLE payroll_advance_rule (
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  run_id              uuid        NOT NULL,
  payroll_employee_id uuid        NOT NULL,
  mode                text        NOT NULL CONSTRAINT payroll_advance_rule_mode_ck CHECK (mode IN ('GENERAL', 'PORCENTAJE', 'MONTO', 'OMITIR')),
  -- Basis points of the monthly salary (PORCENTAJE) or cents (MONTO); the reason of an omission (OMITIR, 3 to 160 characters).
  rate_bp             integer     CONSTRAINT payroll_advance_rule_rate_ck CHECK (rate_bp BETWEEN 0 AND 10000),
  amount              bigint      CONSTRAINT payroll_advance_rule_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  note                text        CONSTRAINT payroll_advance_rule_note_ck
                                    CHECK (btrim(note) = note AND char_length(note) BETWEEN 3 AND 160 AND note !~ '[\x01-\x1f\x7f-\x9f]'),
  created_at          timestamptz NOT NULL DEFAULT now(),
  created_by          uuid        NOT NULL,
  PRIMARY KEY (tenant_id, run_id, payroll_employee_id),
  CONSTRAINT payroll_advance_rule_mode_fields_ck
    CHECK ((mode = 'PORCENTAJE') = (rate_bp IS NOT NULL) AND (mode = 'MONTO') = (amount IS NOT NULL) AND (mode = 'OMITIR') = (note IS NOT NULL)),
  CONSTRAINT payroll_advance_rule_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id),
  CONSTRAINT payroll_advance_rule_employee_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id)
);
CREATE INDEX payroll_advance_rule_employee_idx ON payroll_advance_rule (tenant_id, payroll_employee_id);

CREATE FUNCTION payroll_advance_rule_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
BEGIN
  SELECT kind, status, prepared_by, load_confirmed_by INTO r FROM public.payroll_run
   WHERE tenant_id = COALESCE(NEW.tenant_id, OLD.tenant_id) AND id = COALESCE(NEW.run_id, OLD.run_id) FOR SHARE;
  -- A sealed load (its stamp covers the rules) is changed only after the run's own update has cleared the seal (db-reviewer, 2026-12-19).
  IF NOT FOUND OR r.kind <> 'ANTICIPO' OR r.status <> 'BORRADOR' OR r.load_confirmed_by IS NOT NULL THEN
    RAISE EXCEPTION 'payroll_advance_rule: the rules of an advance are written while its draft is prepared (BR-PRL-054)' USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' AND NEW.created_by IS DISTINCT FROM r.prepared_by THEN
    RAISE EXCEPTION 'payroll_advance_rule: written by the run''s preparer (BR-PRL-054)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN COALESCE(NEW, OLD);
END
$$;
CREATE TRIGGER payroll_advance_rule_guard_tg BEFORE INSERT OR DELETE ON payroll_advance_rule
  FOR EACH ROW EXECUTE FUNCTION payroll_advance_rule_guard();
CREATE TRIGGER payroll_advance_rule_no_truncate_tg BEFORE TRUNCATE ON payroll_advance_rule FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

CREATE TABLE payroll_run_revision (
  tenant_id    uuid        NOT NULL REFERENCES tenant (id),
  run_id       uuid        NOT NULL,
  revision     integer     NOT NULL CONSTRAINT payroll_run_revision_no_ck CHECK (revision BETWEEN 1 AND 1000),
  prepared_by  uuid        NOT NULL,
  reviewed_by  uuid,
  -- What the run held when it was recalled: the cut's rate, accounts and confirmations, and each file's line and rule.
  snapshot     jsonb       NOT NULL,
  recalled_by  uuid        NOT NULL,
  recalled_at  timestamptz NOT NULL DEFAULT now(),
  -- The round this recall withdrew: one revision for each round, which the withdrawal's own check looks for.
  round_id     uuid        NOT NULL,
  PRIMARY KEY (tenant_id, run_id, revision),
  CONSTRAINT payroll_run_revision_round_uq UNIQUE (tenant_id, round_id),
  CONSTRAINT payroll_run_revision_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id)
);

CREATE FUNCTION payroll_run_revision_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
BEGIN
  SELECT kind, status, prepared_by, round_id INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.run_id FOR SHARE;
  IF NOT FOUND OR r.kind <> 'ANTICIPO' OR r.status <> 'BORRADOR' OR NEW.recalled_by IS DISTINCT FROM r.prepared_by
     OR NEW.round_id IS DISTINCT FROM r.round_id
     OR NEW.prepared_by IS DISTINCT FROM r.prepared_by
     OR NEW.revision <> (SELECT count(*) + 1 FROM public.payroll_run_revision v WHERE v.tenant_id = NEW.tenant_id AND v.run_id = NEW.run_id) THEN
    RAISE EXCEPTION 'payroll_run_revision: kept for an advance recalled by its preparer, numbered in turn (BR-PRL-054)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER payroll_run_revision_guard_tg BEFORE INSERT ON payroll_run_revision FOR EACH ROW EXECUTE FUNCTION payroll_run_revision_guard();
CREATE FUNCTION payroll_run_revision_written_once() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'payroll_run_revision: a revision is written once (BR-PRL-054)' USING ERRCODE = 'check_violation';
END
$$;
CREATE TRIGGER payroll_run_revision_no_update_tg BEFORE UPDATE ON payroll_run_revision FOR EACH ROW EXECUTE FUNCTION payroll_run_revision_written_once();
CREATE TRIGGER payroll_run_revision_no_delete_tg BEFORE DELETE ON payroll_run_revision FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_run_revision_no_truncate_tg BEFORE TRUNCATE ON payroll_run_revision FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE payroll_advance_rule ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_advance_rule FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_advance_rule_isolation ON payroll_advance_rule
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE payroll_run_revision ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_run_revision FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_run_revision_isolation ON payroll_run_revision
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT, DELETE ON payroll_advance_rule TO bba_app;
GRANT INSERT (tenant_id, run_id, payroll_employee_id, mode, rate_bp, amount, note, created_at, created_by) ON payroll_advance_rule TO bba_app;
GRANT SELECT ON payroll_run_revision TO bba_app;
GRANT INSERT (tenant_id, run_id, revision, prepared_by, reviewed_by, snapshot, recalled_by, recalled_at, round_id) ON payroll_run_revision TO bba_app;

-- ---- 3. payroll_run_guard, restated whole from V20261219050000 --------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION payroll_run_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p  record;
  r  record;
  a  record;
BEGIN
  -- The period, held FOR SHARE: a reopening of it (which takes it FOR NO KEY UPDATE) waits for this write, and this write waits for it.
  SELECT novelty_status, validated_by, validated_at, kind, end_date, period_month INTO p FROM public.payroll_period
   WHERE tenant_id = NEW.tenant_id AND id = NEW.period_id FOR SHARE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_run %: its period does not exist', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.period_end <> p.end_date THEN
    RAISE EXCEPTION 'payroll_run %: its end date and frequency are its period''s (BR-PRL-021)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- The frequency and the period's kind: an advance sits on Q1; any other run on MES is MENSUAL or MENSUAL_ANTICIPO, off MES it is neither.
  IF NEW.kind = 'ANTICIPO' THEN
    IF p.kind <> 'Q1' OR NEW.frequency <> 'MENSUAL_ANTICIPO' THEN
      RAISE EXCEPTION 'payroll_run %: an advance sits on the first fortnight (Q1) of the MENSUAL_ANTICIPO files (BR-PRL-021)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF (p.kind = 'MES') <> (NEW.frequency IN ('MENSUAL', 'MENSUAL_ANTICIPO')) THEN
    RAISE EXCEPTION 'payroll_run %: its end date and frequency are its period''s (BR-PRL-021)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'BORRADOR' OR NEW.version <> 1 OR NEW.round_id IS NOT NULL OR NEW.entry_id IS NOT NULL OR NEW.submitted_by IS NOT NULL
       OR NEW.reviewed_by IS NOT NULL OR NEW.approved_by IS NOT NULL OR NEW.closed_by IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a run is inserted BORRADOR at version 1, with no round and no entry (BR-PRL-030)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.kind = 'ANTICIPO' THEN
      -- An advance reads no novelty: no validated period, no stamp. Once the month is settled whole (a live settlement exists) it is too late.
      IF NEW.validated_by IS NOT NULL OR NEW.validated_at IS NOT NULL THEN
        RAISE EXCEPTION 'payroll_run %: an advance carries no validation (BR-PRL-021)', NEW.number USING ERRCODE = 'check_violation';
      END IF;
      IF EXISTS (SELECT 1 FROM public.payroll_run s JOIN public.payroll_period sp ON sp.tenant_id = s.tenant_id AND sp.id = s.period_id
                  WHERE s.tenant_id = NEW.tenant_id AND s.kind = 'ORDINARIA' AND s.frequency = 'MENSUAL_ANTICIPO'
                    AND sp.period_month = p.period_month
                    AND s.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA')) THEN
        RAISE EXCEPTION 'payroll_run %: the month has a live settlement already, so it takes no advance (BR-PRL-021)', NEW.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      IF p.novelty_status <> 'VALIDADO' OR p.validated_by IS DISTINCT FROM NEW.validated_by OR p.validated_at IS DISTINCT FROM NEW.validated_at THEN
        RAISE EXCEPTION 'payroll_run %: a run copies the validation of its period, which must be VALIDADO (BR-PRL-030)', NEW.number
          USING ERRCODE = 'check_violation';
      END IF;
      IF NEW.prepared_by = NEW.validated_by THEN
        RAISE EXCEPTION 'payroll_run %: whoever validated the novedades does not prepare the run (BR-PRL-030)', NEW.number
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    IF NEW.kind <> 'ANTICIPO' AND NEW.bank_account_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a run''s bank is fixed by its first lot''s payment (BR-PRL-051)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.payroll_run_advance_tie(NEW.tenant_id, NEW.number, NEW.kind, NEW.frequency, NEW.advance_run_id, p.period_month);
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.number <> OLD.number OR NEW.period_id <> OLD.period_id
     OR NEW.kind <> OLD.kind OR NEW.frequency <> OLD.frequency OR NEW.prepared_by <> OLD.prepared_by
     OR NEW.advance_run_id IS DISTINCT FROM OLD.advance_run_id
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_run %: its number, period, kind, frequency, advance, preparer and creation never change', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_run %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'BORRADOR' THEN
    -- A recomputation: the period is validated now, and the run takes that validation (an advance takes none).
    IF NEW.kind = 'ANTICIPO' THEN
      IF NEW.validated_by IS NOT NULL OR NEW.validated_at IS NOT NULL THEN
        RAISE EXCEPTION 'payroll_run %: an advance carries no validation (BR-PRL-021)', OLD.number USING ERRCODE = 'check_violation';
      END IF;
      IF NEW.load_confirmed_by IS NOT NULL
         AND (OLD.load_confirmed_by IS DISTINCT FROM NEW.load_confirmed_by OR OLD.load_stamp IS DISTINCT FROM NEW.load_stamp
              OR OLD.load_confirmed_at IS DISTINCT FROM NEW.load_confirmed_at) THEN
        -- RUN-2 (BR-PRL-054): the confirmation of the load seals the cut as it stands: by the one who confirms, changing nothing else.
        IF NEW.updated_by IS DISTINCT FROM NEW.load_confirmed_by OR NEW.gross <> OLD.gross OR NEW.net <> OLD.net OR NEW.line_count <> OLD.line_count
           OR NEW.employee_count <> OLD.employee_count OR NEW.general_rate_bp <> OLD.general_rate_bp
           OR NEW.deductions <> OLD.deductions OR NEW.employer_cost <> OLD.employer_cost OR NEW.provisions <> OLD.provisions
           OR NEW.pending_keys IS DISTINCT FROM OLD.pending_keys
           OR NEW.excess_confirmed <> OLD.excess_confirmed OR NEW.zero_confirmed <> OLD.zero_confirmed OR NEW.month_confirmed <> OLD.month_confirmed
           OR NEW.advance_account_id IS DISTINCT FROM OLD.advance_account_id OR NEW.bank_account_id IS DISTINCT FROM OLD.bank_account_id THEN
          RAISE EXCEPTION 'payroll_run %: the confirmation of the load changes the confirmation only (BR-PRL-054)', OLD.number
            USING ERRCODE = 'check_violation';
        END IF;
      ELSIF NEW.load_confirmed_by IS NOT NULL OR NEW.load_confirmed_at IS NOT NULL OR NEW.load_stamp IS NOT NULL
            OR NEW.updated_by IS DISTINCT FROM NEW.prepared_by THEN
        RAISE EXCEPTION 'payroll_run %: an advance is recomputed by its preparer and a change clears the confirmation of its load (BR-PRL-021, BR-PRL-054)',
          OLD.number USING ERRCODE = 'check_violation';
      END IF;
    ELSIF p.novelty_status <> 'VALIDADO' OR p.validated_by IS DISTINCT FROM NEW.validated_by OR p.validated_at IS DISTINCT FROM NEW.validated_at
       OR NEW.validated_by = NEW.prepared_by OR NEW.updated_by IS DISTINCT FROM NEW.prepared_by THEN
      RAISE EXCEPTION 'payroll_run %: recomputed by its preparer, on its period''s current validation (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.payroll_run_advance_tie(NEW.tenant_id, NEW.number, NEW.kind, NEW.frequency, NEW.advance_run_id, p.period_month);
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.submitted_by IS DISTINCT FROM OLD.submitted_by OR NEW.entry_id IS NOT NULL
       OR NEW.reviewed_by IS DISTINCT FROM OLD.reviewed_by OR NEW.reviewed_at IS DISTINCT FROM OLD.reviewed_at
       OR NEW.closed_by IS DISTINCT FROM OLD.closed_by OR NEW.closed_at IS DISTINCT FROM OLD.closed_at
       OR (NEW.kind <> 'ANTICIPO' AND NEW.bank_account_id IS DISTINCT FROM OLD.bank_account_id) THEN
      RAISE EXCEPTION 'payroll_run %: a recomputation changes the figures only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- The run's accounts: the bank is set and cleared only by a lot's payment (the move APROBADA to APROBADA, below); the advance's account is
  -- set while the draft is prepared (RUN-2) and never after. Every other move keeps both as they were (security review, 2026-12-19).
  IF NEW.bank_account_id IS DISTINCT FROM OLD.bank_account_id AND NOT (OLD.status = 'APROBADA' AND NEW.status = 'APROBADA') THEN
    RAISE EXCEPTION 'payroll_run %: its bank is set and cleared by a lot''s payment only (BR-PRL-051)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.advance_account_id IS DISTINCT FROM OLD.advance_account_id AND NOT (OLD.status = 'BORRADOR' AND NEW.status = 'BORRADOR') THEN
    RAISE EXCEPTION 'payroll_run %: its advance account is set while the draft is prepared only (BR-PRL-021)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;

  -- RUN-2 (BR-PRL-054): the cut's rate and confirmations are set while the draft is prepared only; the confirmation of the load is cleared by
  -- every move back to BORRADOR (a return, a recall) and kept by the others.
  IF NEW.general_rate_bp <> OLD.general_rate_bp OR NEW.excess_confirmed <> OLD.excess_confirmed OR NEW.zero_confirmed <> OLD.zero_confirmed
     OR NEW.month_confirmed <> OLD.month_confirmed THEN
    RAISE EXCEPTION 'payroll_run %: the cut''s rate and confirmations change while the draft is prepared only (BR-PRL-054)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status IN ('EN_REVISION', 'VALIDADA', 'APROBADA') AND NEW.status = 'BORRADOR' THEN
    IF NEW.load_confirmed_by IS NOT NULL OR NEW.load_confirmed_at IS NOT NULL OR NEW.load_stamp IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a return to draft clears the confirmation of the load (BR-PRL-054)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.load_confirmed_by IS DISTINCT FROM OLD.load_confirmed_by OR NEW.load_confirmed_at IS DISTINCT FROM OLD.load_confirmed_at
        OR NEW.load_stamp IS DISTINCT FROM OLD.load_stamp THEN
    RAISE EXCEPTION 'payroll_run %: the confirmation of the load changes while the draft is prepared only (BR-PRL-054)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;

  -- Every other move keeps the figures and the stamp as they were.
  IF NEW.gross <> OLD.gross OR NEW.deductions <> OLD.deductions OR NEW.net <> OLD.net OR NEW.employer_cost <> OLD.employer_cost
     OR NEW.provisions <> OLD.provisions OR NEW.employee_count <> OLD.employee_count OR NEW.line_count <> OLD.line_count
     OR NEW.validated_by IS DISTINCT FROM OLD.validated_by OR NEW.validated_at IS DISTINCT FROM OLD.validated_at
     OR NEW.pending_keys <> OLD.pending_keys THEN
    RAISE EXCEPTION 'payroll_run %: a run''s figures and validation change only by a recomputation of its draft (BR-PRL-030)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;

  -- The round, its submitter, the review, the approval and the close are set by their own move only.
  IF NOT (OLD.status = 'BORRADOR' AND NEW.status = 'EN_REVISION') AND NEW.submitted_by IS DISTINCT FROM OLD.submitted_by THEN
    RAISE EXCEPTION 'payroll_run %: its submitter is set by its submission only', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'BORRADOR' AND NEW.status = 'EN_REVISION') AND NEW.round_id IS DISTINCT FROM OLD.round_id THEN
    RAISE EXCEPTION 'payroll_run %: a run keeps its round until it is submitted again', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'EN_REVISION' AND NEW.status = 'VALIDADA') AND NOT (OLD.status IN ('EN_REVISION', 'VALIDADA', 'APROBADA') AND NEW.status = 'BORRADOR')
     AND (NEW.reviewed_by IS DISTINCT FROM OLD.reviewed_by OR NEW.reviewed_at IS DISTINCT FROM OLD.reviewed_at) THEN
    RAISE EXCEPTION 'payroll_run %: its review is set by its review only', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'VALIDADA' AND NEW.status = 'APROBADA') AND NOT (OLD.status = 'APROBADA' AND NEW.status = 'BORRADOR')
     AND (NEW.approved_by IS DISTINCT FROM OLD.approved_by OR NEW.approved_at IS DISTINCT FROM OLD.approved_at) THEN
    RAISE EXCEPTION 'payroll_run %: its approval is set by its approval only', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'APROBADA' AND NEW.status = 'CERRADA')
     AND (NEW.closed_by IS DISTINCT FROM OLD.closed_by OR NEW.closed_at IS DISTINCT FROM OLD.closed_at) THEN
    RAISE EXCEPTION 'payroll_run %: its close is set by its close only', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'EN_REVISION' THEN
    IF NEW.kind <> 'ANTICIPO' AND (p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at) THEN
      RAISE EXCEPTION 'payroll_run %: its period was reopened or validated again since it was computed (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT subject_type, subject_id, status, step_count INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    IF r.subject_type IS DISTINCT FROM 'PAYROLL' OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN'
       OR r.step_count IS DISTINCT FROM 2
       OR NEW.round_id IS NOT DISTINCT FROM OLD.round_id
       OR NOT EXISTS (SELECT 1 FROM public.approval_step s WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.round_id
                       AND s.kind = 'SUBMIT' AND s.actor_id = NEW.submitted_by) THEN
      RAISE EXCEPTION 'payroll_run %: submitted on a new two-step PAYROLL round of its own, open and submitted by its submitter (BR-PRL-030)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.entry_id IS NOT NULL OR NEW.reviewed_by IS NOT NULL OR NEW.approved_by IS NOT NULL OR NEW.closed_by IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a submission has no entry, reviewer, approver or closer', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PRL-051: the recipients' snapshot is taken with the submission, one row for each employee of the run's lines and no other.
    IF EXISTS (SELECT 1 FROM (SELECT DISTINCT payroll_employee_id FROM public.payroll_run_line
                               WHERE tenant_id = NEW.tenant_id AND run_id = NEW.id) f
                WHERE NOT EXISTS (SELECT 1 FROM public.payroll_run_recipient q WHERE q.tenant_id = NEW.tenant_id AND q.run_id = NEW.id
                                   AND q.payroll_employee_id = f.payroll_employee_id))
       OR EXISTS (SELECT 1 FROM public.payroll_run_recipient q WHERE q.tenant_id = NEW.tenant_id AND q.run_id = NEW.id
                   AND NOT EXISTS (SELECT 1 FROM public.payroll_run_line l WHERE l.tenant_id = NEW.tenant_id AND l.run_id = NEW.id
                                    AND l.payroll_employee_id = q.payroll_employee_id)) THEN
      RAISE EXCEPTION 'payroll_run %: submitted with the recipients'' snapshot of its employees (BR-PRL-051)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- A settlement is submitted once the month's advance is paid and netted (BR-PRL-021).
    PERFORM public.payroll_run_advance_tie(NEW.tenant_id, NEW.number, NEW.kind, NEW.frequency, NEW.advance_run_id, p.period_month);
    -- RUN-2 (BR-PRL-054, BR-PRL-055): an advance is submitted by the one who confirmed its load, with the month confirmed, the cut's asset
    -- account and bank set and different when it pays, and the zero cut confirmed when it pays nothing. The stamp's currency is the service's.
    IF NEW.kind = 'ANTICIPO' THEN
      IF NEW.load_confirmed_by IS DISTINCT FROM NEW.submitted_by OR NEW.load_stamp IS NULL OR NOT NEW.month_confirmed
         OR (NEW.net = 0 AND NOT NEW.zero_confirmed)
         OR (NEW.net > 0 AND (NEW.advance_account_id IS NULL OR NEW.bank_account_id IS NULL
             OR EXISTS (SELECT 1 FROM public.bank_account b WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id
                         AND b.ledger_account_id = NEW.advance_account_id))) THEN
        RAISE EXCEPTION 'payroll_run %: an advance is submitted by who confirmed its load, with its month confirmed, its account and bank set and apart, or the zero cut confirmed (BR-PRL-054, BR-PRL-055)',
          OLD.number USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  ELSIF OLD.status = 'EN_REVISION' AND NEW.status = 'VALIDADA' THEN
    IF NEW.kind <> 'ANTICIPO' AND (p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at) THEN
      RAISE EXCEPTION 'payroll_run %: its period was reopened or validated again since it was computed (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.entry_id IS NOT NULL OR NEW.approved_by IS NOT NULL OR NEW.closed_by IS NOT NULL
       OR NEW.reviewed_by IS NULL OR NEW.reviewed_at IS NULL THEN
      RAISE EXCEPTION 'payroll_run %: reviewed on its own round, with its reviewer and no entry, approver or closer (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    SELECT s.actor_id INTO a FROM public.approval_step s
     WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.round_id AND s.kind = 'VALIDATE' ORDER BY s.id LIMIT 1;
    IF r.status IS DISTINCT FROM 'OPEN' OR a.actor_id IS DISTINCT FROM NEW.reviewed_by THEN
      RAISE EXCEPTION 'payroll_run %: VALIDADA only with its open round holding the validation of its reviewer (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.reviewed_by = NEW.prepared_by OR NEW.reviewed_by = NEW.validated_by THEN
      RAISE EXCEPTION 'payroll_run %: its reviewer is neither its preparer nor its period''s validator (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'VALIDADA' AND NEW.status = 'APROBADA' THEN
    IF NEW.kind <> 'ANTICIPO' AND (p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at) THEN
      RAISE EXCEPTION 'payroll_run %: its period was reopened or validated again since it was computed (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.entry_id IS NOT NULL OR NEW.closed_by IS NOT NULL
       OR NEW.approved_by IS NULL OR NEW.approved_at IS NULL THEN
      RAISE EXCEPTION 'payroll_run %: approved on its own round, with its approver and no entry or closer (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    SELECT s.actor_id INTO a FROM public.approval_step s
     WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.round_id AND s.kind = 'APPROVE' ORDER BY s.id LIMIT 1;
    IF r.status IS DISTINCT FROM 'APPROVED' OR a.actor_id IS DISTINCT FROM NEW.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: APROBADA only with its round approved by its approver (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.approved_by = NEW.prepared_by OR NEW.approved_by = NEW.validated_by OR NEW.approved_by IS NOT DISTINCT FROM NEW.reviewed_by THEN
      RAISE EXCEPTION 'payroll_run %: its approver is neither its preparer, its reviewer nor its period''s validator (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('EN_REVISION', 'VALIDADA') AND NEW.status = 'BORRADOR' THEN
    -- A return (BR-PRL-030): the round is rejected, and the review it had is cleared with it.
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    -- RUN-2 (BR-PRL-054): an advance's preparer may also recall it: its round is WITHDRAWN, by the preparer, who updates the run.
    IF NEW.round_id IS DISTINCT FROM OLD.round_id
       OR NOT (r.status = 'REJECTED' OR (r.status = 'WITHDRAWN' AND NEW.kind = 'ANTICIPO' AND NEW.updated_by = NEW.prepared_by
                                         AND EXISTS (SELECT 1 FROM public.approval_step s WHERE s.tenant_id = NEW.tenant_id
                                                      AND s.round_id = NEW.round_id AND s.kind = 'WITHDRAW' AND s.actor_id = NEW.prepared_by)))
       OR NEW.entry_id IS NOT NULL OR NEW.reviewed_by IS NOT NULL OR NEW.reviewed_at IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: back to BORRADOR only with its round rejected (or an advance recalled by its preparer) and its review cleared (BR-PRL-030, BR-PRL-054)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'DESCARTADA' THEN
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a discard changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'CERRADA' THEN
    -- T-PRL-RUN RUN-1 (V338:Q5; V338 L35968): there is no month-end close any more. The one run that still closes is a run whose total net
    -- is 0: it posts its one PL at its approval and ends CERRADA, its approver the closer. Every other run is paid by lots (BR-PRL-051).
    IF NEW.kind = 'ANTICIPO' THEN
      RAISE EXCEPTION 'payroll_run %: an advance is never closed: it has no run entry (BR-PRL-031)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.net <> 0 OR EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id) THEN
      RAISE EXCEPTION 'payroll_run %: only a run whose net is 0 and that has no lot is closed (BR-PRL-031)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at THEN
      RAISE EXCEPTION 'payroll_run %: its period was reopened or validated again since it was computed (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.entry_id IS NULL OR NEW.closed_by IS NULL OR NEW.closed_at IS NULL OR NEW.round_id IS DISTINCT FROM OLD.round_id
       OR NEW.approved_by IS DISTINCT FROM OLD.approved_by OR NEW.closed_by IS DISTINCT FROM NEW.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: closed with its entry, its approver the closer, on its approved round (BR-PRL-031)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    IF r.status IS DISTINCT FROM 'APPROVED' THEN
      RAISE EXCEPTION 'payroll_run %: CERRADA only on its approved round (BR-PRL-030)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'APROBADA' THEN
    -- The first lot's payment fixes the run's bank (set from null only to the bank of a live lot payment of the run); it is cleared when the
    -- last lot payment is voided (never while one is live), and never changes to another account.
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by OR NEW.round_id IS DISTINCT FROM OLD.round_id
       OR (OLD.bank_account_id IS NOT NULL AND NEW.bank_account_id IS NOT NULL AND NEW.bank_account_id <> OLD.bank_account_id)
       OR (OLD.bank_account_id IS NULL AND NEW.bank_account_id IS NOT NULL
           AND NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id AND y.status = 'PAGADO'
                            AND y.lot_id IS NOT NULL AND y.bank_account_id = NEW.bank_account_id))
       OR (NEW.kind = 'ANTICIPO' AND OLD.bank_account_id IS NOT NULL AND NEW.bank_account_id IS NULL AND NEW.advance_account_id IS NOT NULL)
       OR (OLD.bank_account_id IS NOT NULL AND NEW.bank_account_id IS NULL
           AND EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id AND y.status = 'PAGADO'
                        AND y.lot_id IS NOT NULL)) THEN
      RAISE EXCEPTION 'payroll_run %: an approved run changes only its bank, set to the bank of a lot payment and cleared with none (BR-PRL-051)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'BORRADOR' THEN
    -- A return from APROBADA (UC-PRL-023, BR-PRL-030): its round is already APPROVED (the engine's rejection is not used), its lots are dropped
    -- and none is paid, no held case is live, nothing was posted; the reviewer and approver stamps are cleared.
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR r.status IS DISTINCT FROM 'APPROVED' OR NEW.entry_id IS NOT NULL
       OR NEW.reviewed_by IS NOT NULL OR NEW.reviewed_at IS NOT NULL OR NEW.approved_by IS NOT NULL OR NEW.approved_at IS NOT NULL
       OR (NEW.kind <> 'ANTICIPO' AND NEW.bank_account_id IS NOT NULL)
       OR (NEW.kind = 'ANTICIPO' AND NEW.bank_account_id IS DISTINCT FROM OLD.bank_account_id) THEN
      RAISE EXCEPTION 'payroll_run %: back to BORRADOR only on its approved round, with its review and approval cleared (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id AND t.status IN ('POR_PAGAR', 'PAGADO'))
       OR EXISTS (SELECT 1 FROM public.payroll_held_case c WHERE c.tenant_id = NEW.tenant_id AND c.run_id = NEW.id AND c.removed_by IS NULL) THEN
      RAISE EXCEPTION 'payroll_run %: a return waits until its lots are dropped and no held case is live (BR-PRL-030, BR-PRL-051)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'ANULADA' THEN
    -- Voided before any payment: it has no entry and no deductions to undo, and no lot of it is paid (BR-PRL-032).
    IF EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id AND t.status IN ('POR_PAGAR', 'PAGADO')) THEN
      RAISE EXCEPTION 'payroll_run %: a void waits until its lots are dropped, none paid (BR-PRL-032)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.entry_id IS NOT NULL OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a void before the close has no entry and keeps its approval', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-007: whoever prepared a run cannot void it, the owner role included.
    IF NEW.voided_by IS NOT DISTINCT FROM OLD.prepared_by THEN
      RAISE EXCEPTION 'payroll_run %: whoever prepared a run cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'CERRADA' AND NEW.status = 'ANULADA' THEN
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a void keeps its entry and its approval', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-007, BR-PRL-032: whoever prepared a run or closed it (recorded its entry) cannot void it, the owner role included.
    IF NEW.voided_by IS NOT DISTINCT FROM OLD.prepared_by OR NEW.voided_by IS NOT DISTINCT FROM OLD.closed_by THEN
      RAISE EXCEPTION 'payroll_run %: whoever prepared or closed a run cannot void it (BR-APR-007, BR-PRL-032)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'CERRADA' AND NEW.status = 'PAGADA' AND NEW.kind <> 'ANTICIPO' THEN
    -- A legacy run (closed before RUN-1, BR-PRL-033): paid by its one live payment, of its whole net, recorded before this move.
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a payment changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id
                    AND y.status = 'PAGADO' AND y.lot_id IS NULL AND y.amount = NEW.net) THEN
      RAISE EXCEPTION 'payroll_run %: PAGADA only with its live payment of its whole net (BR-PRL-033)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'PAGADA' THEN
    -- BR-PRL-033, BR-PRL-051: paid when its last lot is paid and no held case is open; a zero advance has nothing to pay; an advance approved
    -- before the lots existed is paid whole by its one payment, as built.
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a payment changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id) THEN
      IF NOT EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id AND t.status = 'PAGADO')
         OR EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id AND t.status = 'POR_PAGAR')
         OR EXISTS (SELECT 1 FROM public.payroll_held_case c WHERE c.tenant_id = NEW.tenant_id AND c.run_id = NEW.id
                     AND c.removed_by IS NULL AND c.stage <> 'RESUELTA') THEN
        RAISE EXCEPTION 'payroll_run %: PAGADA only once every lot is paid and no held case is open (BR-PRL-033, BR-PRL-051)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NEW.kind = 'ANTICIPO' AND NEW.net = 0 THEN
      NULL;
    ELSIF NEW.kind = 'ANTICIPO' THEN
      IF NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id
                      AND y.status = 'PAGADO' AND y.lot_id IS NULL AND y.amount = NEW.net) THEN
        RAISE EXCEPTION 'payroll_run %: PAGADA only with its live payment of its whole net (BR-PRL-033)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      RAISE EXCEPTION 'payroll_run %: an approved run is paid by its lots (BR-PRL-051)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PAGADA' AND NEW.status = 'CERRADA' AND NEW.kind <> 'ANTICIPO' AND OLD.entry_id IS NOT NULL THEN
    -- A legacy run's payment voided (UC-PRL-029): back to CERRADA only once its payment is voided, none live.
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a payment''s void changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id AND y.status = 'PAGADO')
       OR NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id
                       AND y.status = 'ANULADO') THEN
      RAISE EXCEPTION 'payroll_run %: back to CERRADA only with its payment voided (BR-PRL-033)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PAGADA' AND NEW.status = 'APROBADA' THEN
    -- The void of a lot's payment (UC-PRL-029): the lot is POR_PAGAR again; an advance approved before the lots existed has its payment voided.
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a payment''s void changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id) THEN
      IF NOT EXISTS (SELECT 1 FROM public.payroll_lot t WHERE t.tenant_id = NEW.tenant_id AND t.run_id = NEW.id AND t.status = 'POR_PAGAR') THEN
        RAISE EXCEPTION 'payroll_run %: back to APROBADA only with a lot to pay again (BR-PRL-033)', OLD.number USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NEW.kind <> 'ANTICIPO' OR EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id
                                             AND y.status = 'PAGADO')
          OR NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id AND y.status = 'ANULADO') THEN
      RAISE EXCEPTION 'payroll_run %: back to APROBADA only with its payment voided (BR-PRL-033)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- An advance's payment is not voided while a live settlement nets it (BR-PRL-033, P2): the settlement's rows held FOR SHARE, after the
    -- payment, the run and its period (P1's order), so a settlement being written waits for this void and sees the advance unpaid.
    IF NEW.kind = 'ANTICIPO' THEN
      PERFORM 1 FROM public.payroll_run s
       WHERE s.tenant_id = NEW.tenant_id AND s.advance_run_id = NEW.id
         AND s.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA') FOR SHARE;
      IF FOUND THEN
        RAISE EXCEPTION 'payroll_run %: its payment is not voided while a live settlement nets the advance (BR-PRL-033)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
      -- RUN-2 (BR-PRL-056): nor while a live settlement of a later month nets part of it as a carried balance: one that holds an
      -- ANTICIPO_APLICADO line of an employee this advance paid. The same rule as the service's (PayrollRunService.liveSettlementOf), so no
      -- writer outside the service can leave a settlement that nets more than the paid advances hold.
      PERFORM 1 FROM public.payroll_run s
        JOIN public.payroll_period sp ON sp.tenant_id = s.tenant_id AND sp.id = s.period_id
        JOIN public.payroll_period ap ON ap.tenant_id = NEW.tenant_id AND ap.id = NEW.period_id
       WHERE s.tenant_id = NEW.tenant_id AND s.kind = 'ORDINARIA'
         AND s.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA')
         AND sp.period_month > ap.period_month
         AND EXISTS (SELECT 1 FROM public.payroll_run_line l
                       JOIN public.payroll_run_line b ON b.tenant_id = l.tenant_id AND b.run_id = NEW.id AND b.concept = 'ANTICIPO'
                                                      AND b.payroll_employee_id = l.payroll_employee_id
                      WHERE l.tenant_id = s.tenant_id AND l.run_id = s.id AND l.concept = 'ANTICIPO_APLICADO')
         FOR SHARE OF s;
      IF FOUND THEN
        RAISE EXCEPTION 'payroll_run %: its payment is not voided while a live settlement of a later month nets part of the advance (BR-PRL-056)',
          OLD.number USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  ELSE
    RAISE EXCEPTION 'payroll_run %: % to % is not a transition of BR-PRL-030', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;


-- ---- 4. payroll_run_totals_agree, restated whole from V20261214580200 --------------------------------------------------------------------
-- The balance of an employee's file carried into the month p_month (BR-PRL-056): the ANTICIPO of the advances paid in the months before, less the
-- ANTICIPO_APLICADO of the live settlements of the months before (those of the run p_exclude aside). A read, with no table of its own.
CREATE FUNCTION payroll_advance_carried(p_tenant uuid, p_file uuid, p_month date, p_exclude uuid) RETURNS bigint
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT greatest(0::bigint,
    coalesce((SELECT sum(l.amount) FROM public.payroll_run_line l
                JOIN public.payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id
                JOIN public.payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id
               WHERE l.tenant_id = p_tenant AND l.payroll_employee_id = p_file AND l.concept = 'ANTICIPO'
                 AND r.kind = 'ANTICIPO' AND r.status = 'PAGADA' AND p.period_month < p_month), 0)
    - coalesce((SELECT sum(l.amount) FROM public.payroll_run_line l
                JOIN public.payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id
                JOIN public.payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id
               WHERE l.tenant_id = p_tenant AND l.payroll_employee_id = p_file AND l.concept = 'ANTICIPO_APLICADO'
                 AND r.kind = 'ORDINARIA' AND r.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA') AND r.id <> p_exclude AND p.period_month < p_month), 0))
$$;
GRANT EXECUTE ON FUNCTION payroll_advance_carried(uuid, uuid, date, uuid) TO bba_app;

CREATE OR REPLACE FUNCTION payroll_run_totals_agree(p_tenant uuid, p_run uuid) RETURNS void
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
                                                         'VACACION', 'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO',
                                                         'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'APLICACION_NETEADA')), 0) AS gross,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO',
                                                         'PRESTAMO_ABONO', 'CUOTA_ASOCIACION')), 0) AS deductions,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_PATRONAL', 'INTECAP', 'IRTRA')), 0) AS employer,
         coalesce(sum(amount) FILTER (WHERE concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE',
                                                         'PROVISION_VACATION')), 0) AS provisions,
         count(*) FILTER (WHERE NOT (CASE r.kind
                WHEN 'ORDINARIA' THEN concept NOT IN ('AJUSTE', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'ANTICIPO', 'APLICACION_NETEADA')
                WHEN 'ANTICIPO' THEN concept = 'ANTICIPO'
                WHEN 'COMPLEMENTARIA' THEN concept = 'AJUSTE'
                WHEN 'AGUINALDO' THEN concept IN ('AGUINALDO_PAGO', 'PROVISION_AGUINALDO', 'APLICACION_NETEADA')
                ELSE concept IN ('BONO14_PAGO', 'PROVISION_BONO14', 'APLICACION_NETEADA') END)) AS foreign_concepts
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
  IF r.status NOT IN ('BORRADOR', 'DESCARTADA') AND s.n = 0 AND r.kind <> 'ANTICIPO' THEN
    RAISE EXCEPTION 'payroll_run %: a run past its draft has lines (BR-PRL-030)', r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The advance netted (BR-PRL-021, BR-PRL-026, BR-PRL-056; RUN-2): a settlement nets, for each employee, at most the ANTICIPO of the advance it names
  -- plus the balance carried from the earlier months (the advances paid before, less what the live settlements before netted), and never, over all
  -- the live settlements of the employee, more than the paid advances. What is not netted stays carried (the service nets the most the month's
  -- pay allows). A settlement that names no advance may still net a carried balance.
  IF EXISTS (
       SELECT 1 FROM public.payroll_run_line l
        WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.concept = 'ANTICIPO_APLICADO'
          AND (l.amount > coalesce((SELECT sum(a.amount) FROM public.payroll_run_line a
                                        WHERE a.tenant_id = r.tenant_id AND a.run_id = r.advance_run_id
                                          AND a.payroll_employee_id = l.payroll_employee_id AND a.concept = 'ANTICIPO'), 0)
                             + public.payroll_advance_carried(r.tenant_id, l.payroll_employee_id,
                                 (SELECT pp.period_month FROM public.payroll_period pp WHERE pp.tenant_id = r.tenant_id AND pp.id = r.period_id), r.id)
               OR (SELECT coalesce(sum(x.amount), 0) FROM public.payroll_run_line x JOIN public.payroll_run xr ON xr.tenant_id = x.tenant_id AND xr.id = x.run_id
                    WHERE x.tenant_id = r.tenant_id AND x.payroll_employee_id = l.payroll_employee_id AND x.concept = 'ANTICIPO_APLICADO'
                      AND xr.kind = 'ORDINARIA' AND xr.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA'))
                  > (SELECT coalesce(sum(y.amount), 0) FROM public.payroll_run_line y JOIN public.payroll_run yr ON yr.tenant_id = y.tenant_id AND yr.id = y.run_id
                      WHERE y.tenant_id = r.tenant_id AND y.payroll_employee_id = l.payroll_employee_id AND y.concept = 'ANTICIPO'
                        AND yr.kind = 'ANTICIPO' AND yr.status = 'PAGADA'))) THEN
    RAISE EXCEPTION 'payroll_run %: its ANTICIPO_APLICADO lines are at most the advance it names and the balance carried, employee by employee (BR-PRL-021, BR-PRL-026, BR-PRL-056)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- A benefit run's provision line is only the shortfall of its employee's payment (BR-PRL-036): never more than it.
  IF r.kind IN ('AGUINALDO', 'BONO14') AND EXISTS (
       SELECT 1 FROM public.payroll_run_line
        WHERE tenant_id = r.tenant_id AND run_id = r.id
        GROUP BY payroll_employee_id
       HAVING coalesce(sum(amount) FILTER (WHERE concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14')), 0)
              > coalesce(sum(amount) FILTER (WHERE concept IN ('AGUINALDO_PAGO', 'BONO14_PAGO')), 0)) THEN
    RAISE EXCEPTION 'payroll_run %: a provision line of a % run is the shortfall of its employee''s payment, at most that payment (BR-PRL-036)',
      r.number, r.kind USING ERRCODE = 'check_violation';
  END IF;
  -- T-PRL P4 (BR-PRL-036 rev., UC-PRL-017): a benefit run's netted applications are one negative line of the employee, APLICACION_NETEADA, which
  -- counts as an earning, so the payment line S and the line -A make the employee's net S - A. At most one for an employee, below 0, and never
  -- more than the employee's payment line (a net of 0 is allowed: the applications cover the payment). Only an AGUINALDO or BONO14 run holds one
  -- (the kind filter above). That the amounts are the employee's PAGADA applications of the cycle is the application's and the close's.
  IF EXISTS (
       SELECT 1 FROM public.payroll_run_line
        WHERE tenant_id = r.tenant_id AND run_id = r.id
        GROUP BY payroll_employee_id
       HAVING count(*) FILTER (WHERE concept = 'APLICACION_NETEADA') > 1
           OR count(*) FILTER (WHERE concept = 'APLICACION_NETEADA' AND amount > 0) > 0
           OR coalesce(sum(amount) FILTER (WHERE concept IN ('AGUINALDO_PAGO', 'BONO14_PAGO', 'APLICACION_NETEADA')), 0) < 0) THEN
    RAISE EXCEPTION 'payroll_run %: an employee has at most one APLICACION_NETEADA line, below 0 and at most his payment (BR-PRL-036)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;


-- ---- 5. a PAYROLL round may be withdrawn (the preparer's recall) -----------------------------------------------------------------------
-- approval_step_guard, restated whole from V20261213100000__sal_sale_note: the only change is PAYROLL among the subjects whose round takes a
-- WITHDRAW step. The segregation (who submitted or edited cannot validate or approve) is untouched.
CREATE OR REPLACE FUNCTION approval_step_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r_status   text;
  r_type     text;
  steps      integer;
  submitter  uuid;
  validator  uuid;
  is_editor  boolean;
  has_steps  boolean;
BEGIN
  SELECT status, subject_type, step_count INTO r_status, r_type, steps
    FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id FOR UPDATE;
  IF r_status IS DISTINCT FROM 'OPEN' THEN
    RAISE EXCEPTION 'approval_step: the round is not open' USING ERRCODE = 'check_violation';
  END IF;
  SELECT EXISTS (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id),
         (SELECT actor_id FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'SUBMIT'),
         (SELECT actor_id FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'VALIDATE'),
         EXISTS (SELECT 1 FROM public.approval_step
                  WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'EDIT' AND actor_id = NEW.actor_id)
    INTO has_steps, submitter, validator, is_editor;

  IF NEW.kind = 'SUBMIT' THEN
    IF has_steps THEN
      RAISE EXCEPTION 'approval_step: a round is submitted once, first' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF submitter IS NULL THEN
    RAISE EXCEPTION 'approval_step: the round has no submission' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.kind = 'EDIT' THEN
    RETURN NEW;
  END IF;
  IF NEW.kind = 'WITHDRAW' THEN
    IF r_type NOT IN ('SUPPLIER_INVOICE', 'PURCHASE_ORDER_REVISION', 'CUSTOMER_NOTE', 'SALE_NOTE', 'PAYROLL') THEN
      RAISE EXCEPTION 'approval_step: a % round is not withdrawn', r_type USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.actor_id = submitter OR is_editor THEN
    RAISE EXCEPTION 'approval_step: who submitted or changed the round cannot % it (BR-APR-002)', lower(NEW.kind)
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.kind = 'VALIDATE' THEN
    IF steps = 1 THEN
      RAISE EXCEPTION 'approval_step: a one-step % round has no validation', r_type USING ERRCODE = 'check_violation';
    END IF;
    IF validator IS NOT NULL THEN
      RAISE EXCEPTION 'approval_step: the round is already validated' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.kind = 'APPROVE' AND steps = 2 THEN
    IF validator IS NULL THEN
      RAISE EXCEPTION 'approval_step: approval comes after validation' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.actor_id = validator THEN
      RAISE EXCEPTION 'approval_step: the validator cannot approve (BR-APR-002)' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- approval_round_withdrawn_check, restated whole from V20261207235500__pay_compare_waiting_invoice: a PAYROLL branch. A withdrawn PAYROLL round
-- is, at commit, the round of an ANTICIPO run that is BORRADOR again, recalled by its preparer (the withdrawer) who updated it and kept the
-- revision of what it held (BR-PRL-054).
CREATE OR REPLACE FUNCTION approval_round_withdrawn_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  withdrawer uuid;
BEGIN
  SELECT actor_id INTO withdrawer FROM public.approval_step
   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.id AND kind = 'WITHDRAW';
  IF NEW.subject_type = 'PURCHASE_ORDER_REVISION' AND NEW.status IN ('APPROVED', 'REJECTED') AND NOT EXISTS (
       SELECT 1 FROM public.purchase_order_revision
        WHERE tenant_id = NEW.tenant_id AND id = NEW.subject_id AND current_round_id = NEW.id
          AND status = CASE NEW.status WHEN 'APPROVED' THEN 'APROBADA' ELSE 'RECHAZADA' END) THEN
    RAISE EXCEPTION 'approval_round %: a purchase order revision''s round is % only with it (BR-PUR-010)', NEW.id, lower(NEW.status)
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status <> 'WITHDRAWN' THEN
    RETURN NULL;
  END IF;
  -- BR-PAY-023: discarded by the withdrawer; posted by the withdrawer's comparison on that round; or waiting again on a newer open
  -- round the withdrawer submitted.
  IF NEW.subject_type = 'SUPPLIER_INVOICE' AND NOT EXISTS (
       SELECT 1 FROM public.supplier_invoice si
        WHERE si.tenant_id = NEW.tenant_id AND si.id = NEW.subject_id
          AND ((si.current_round_id = NEW.id AND si.status = 'DESCARTADA' AND si.discarded_by = withdrawer)
            OR (si.current_round_id = NEW.id AND si.status = 'CONTABILIZADA' AND si.posted_by = withdrawer)
            OR (si.current_round_id <> NEW.id AND si.status = 'PENDIENTE_AUTORIZACION' AND si.updated_by = withdrawer
                AND EXISTS (SELECT 1 FROM public.approval_round nr
                              JOIN public.approval_step ns ON ns.tenant_id = nr.tenant_id AND ns.round_id = nr.id AND ns.kind = 'SUBMIT'
                             WHERE nr.tenant_id = si.tenant_id AND nr.id = si.current_round_id AND nr.status = 'OPEN'
                               AND nr.subject_type = 'SUPPLIER_INVOICE' AND nr.subject_id = si.id AND ns.actor_id = withdrawer)))) THEN
    RAISE EXCEPTION 'approval_round %: a supplier invoice''s round is withdrawn only by its discard or its comparison (BR-PAY-023)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.subject_type = 'PURCHASE_ORDER_REVISION' AND NOT EXISTS (
       SELECT 1 FROM public.purchase_order_revision
        WHERE tenant_id = NEW.tenant_id AND id = NEW.subject_id AND current_round_id = NEW.id AND status = 'RETIRADA'
          AND created_by = withdrawer) THEN
    RAISE EXCEPTION 'approval_round %: a purchase order revision''s round is withdrawn only by its proposer, with it (BR-PUR-010)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.subject_type = 'PAYROLL' AND NOT EXISTS (
       SELECT 1 FROM public.payroll_run r
        WHERE r.tenant_id = NEW.tenant_id AND r.id = NEW.subject_id AND r.round_id = NEW.id AND r.kind = 'ANTICIPO' AND r.status = 'BORRADOR'
          AND r.prepared_by = withdrawer AND r.updated_by = withdrawer
          AND EXISTS (SELECT 1 FROM public.payroll_run_revision v WHERE v.tenant_id = r.tenant_id AND v.run_id = r.id AND v.round_id = NEW.id AND v.recalled_by = withdrawer)) THEN
    RAISE EXCEPTION 'approval_round %: a payroll round is withdrawn only by the recall of an advance by its preparer (BR-PRL-054)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

-- payroll_lot_entry_lines, restated whole from V20261219050000 (its newest text) with one change (BR-PRL-055, T-PRL-RUN RUN-2): the credit of
-- ANTICIPO_APLICADO (role PAYROLL_ADVANCES) is on the asset account of the cut of the advance the settlement nets (payroll_run.advance_run_id), as
-- the advance's EG debited it; an advance with no account of its own (approved before RUN-2) keeps the role's. The posting and every proof read it here.
CREATE OR REPLACE FUNCTION payroll_lot_entry_lines(p_tenant uuid, p_lot uuid, p_provisions boolean)
RETURNS TABLE (role text, account_id uuid, debit bigint, credit bigint, branch_id uuid, cost_centre_id uuid, business_line_id uuid,
               project_id uuid)
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH sums AS (
    SELECT q.concept, q.branch_id, q.cost_centre_id, q.business_line_id, q.project_id, sum(q.amount) AS amount
      FROM public.payroll_lot_lines(p_tenant, p_lot) q
     WHERE p_provisions IS NULL
        OR (q.concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE', 'PROVISION_VACATION')) = p_provisions
     GROUP BY q.concept, q.branch_id, q.cost_centre_id, q.business_line_id, q.project_id),
  debit_role(concept, role) AS (VALUES
    ('SALARIO', 'PAYROLL_SALARIES'), ('AUSENCIA', 'PAYROLL_SALARIES'), ('RELEVO_ORDINARIO', 'PAYROLL_SALARIES'),
    ('HORAS_EXTRA', 'PAYROLL_SALARIES'), ('HORAS_DOBLES', 'PAYROLL_SALARIES'), ('AJUSTE', 'PAYROLL_SALARIES'),
    ('VACACION', 'PROVISION_VACATION'), ('BONIFICACION', 'PAYROLL_INCENTIVE_BONUS'), ('COMISION', 'PAYROLL_COMMISSIONS'),
    ('BONO_EXTRA', 'PAYROLL_INCENTIVE_BONUS'), ('INCENTIVO_PRODUCTIVIDAD', 'PAYROLL_INCENTIVE_BONUS'),
    ('AGUINALDO_PAGO', 'PROVISION_AGUINALDO'), ('BONO14_PAGO', 'PROVISION_BONO14'),
    ('IGSS_PATRONAL', 'PAYROLL_EMPLOYER_CONTRIBUTIONS'), ('INTECAP', 'PAYROLL_EMPLOYER_CONTRIBUTIONS'),
    ('IRTRA', 'PAYROLL_EMPLOYER_CONTRIBUTIONS'), ('PROVISION_AGUINALDO', 'PAYROLL_AGUINALDO'),
    ('PROVISION_BONO14', 'PAYROLL_BONO14'), ('PROVISION_SEVERANCE', 'PAYROLL_SEVERANCE'), ('PROVISION_VACATION', 'PAYROLL_VACATION')),
  credit_role(concept, role) AS (VALUES
    ('IGSS_LABORAL', 'IGSS_EMPLOYEE_PAYABLE'), ('ISR', 'ISR_SALARIES_WITHHELD'), ('IGSS_PATRONAL', 'IGSS_EMPLOYER_PAYABLE'),
    ('INTECAP', 'IGSS_EMPLOYER_PAYABLE'), ('IRTRA', 'IRTRA_PAYABLE'), ('PROVISION_AGUINALDO', 'PROVISION_AGUINALDO'),
    ('PROVISION_BONO14', 'PROVISION_BONO14'), ('PROVISION_SEVERANCE', 'PROVISION_SEVERANCE'),
    ('PROVISION_VACATION', 'PROVISION_VACATION'), ('ANTICIPO_APLICADO', 'PAYROLL_ADVANCES'), ('PRESTAMO_ABONO', 'EMPLOYEE_LOANS'),
    ('CUOTA_ASOCIACION', 'ASSOCIATION_FEES_PAYABLE')),
  parts AS (
    -- BR-PRL-036: the application netted (-A) takes from the debit of the payment line on the same role and dimensions.
    SELECT CASE WHEN (SELECT r.kind FROM public.payroll_lot t JOIN public.payroll_run r ON r.tenant_id = t.tenant_id AND r.id = t.run_id
                       WHERE t.tenant_id = p_tenant AND t.id = p_lot) = 'BONO14' THEN 'PROVISION_BONO14' ELSE 'PROVISION_AGUINALDO' END AS role,
           false AS is_credit, s.branch_id, s.cost_centre_id, s.business_line_id, s.project_id, s.amount
      FROM sums s WHERE s.concept = 'APLICACION_NETEADA'
    UNION ALL
    SELECT d.role, false, s.branch_id, s.cost_centre_id, s.business_line_id, s.project_id, s.amount
      FROM sums s JOIN debit_role d ON d.concept = s.concept
    UNION ALL
    SELECT c.role, true, s.branch_id, s.cost_centre_id, s.business_line_id, NULL::uuid, s.amount
      FROM sums s JOIN credit_role c ON c.concept = s.concept
    UNION ALL
    SELECT 'SALARIES_PAYABLE', true, s.branch_id, s.cost_centre_id, s.business_line_id, NULL::uuid,
           CASE WHEN s.concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION', 'BONIFICACION',
                                   'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'AGUINALDO_PAGO', 'BONO14_PAGO',
                                   'APLICACION_NETEADA', 'AJUSTE', 'ANTICIPO') THEN s.amount
                WHEN s.concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO', 'PRESTAMO_ABONO', 'CUOTA_ASOCIACION') THEN -s.amount
                ELSE 0 END
      FROM sums s),
  total AS (
    SELECT p.role, p.is_credit, p.branch_id, p.cost_centre_id, p.business_line_id, p.project_id, sum(p.amount) AS amount
      FROM parts p GROUP BY p.role, p.is_credit, p.branch_id, p.cost_centre_id, p.business_line_id, p.project_id
    HAVING sum(p.amount) <> 0)
  SELECT t.role, coalesce(cut.advance_account_id, a.account_id),
         CASE WHEN t.is_credit THEN 0 ELSE t.amount END, CASE WHEN t.is_credit THEN t.amount ELSE 0 END,
         t.branch_id, t.cost_centre_id, t.business_line_id, t.project_id
    FROM total t
    LEFT JOIN public.system_account a ON a.tenant_id = p_tenant AND a.role = t.role
    -- RUN-2 (BR-PRL-055): the settlement credits the account its advance's cut chose (the role's, for an advance with none).
    LEFT JOIN LATERAL (SELECT d.advance_account_id
                         FROM public.payroll_lot l
                         JOIN public.payroll_run s ON s.tenant_id = l.tenant_id AND s.id = l.run_id
                         JOIN public.payroll_run d ON d.tenant_id = s.tenant_id AND d.id = s.advance_run_id
                        WHERE l.tenant_id = p_tenant AND l.id = p_lot) cut ON t.role = 'PAYROLL_ADVANCES' AND t.is_credit
   ORDER BY t.is_credit,
            array_position(ARRAY['PAYROLL_SALARIES', 'PAYROLL_COMMISSIONS', 'PAYROLL_INCENTIVE_BONUS', 'PAYROLL_EMPLOYER_CONTRIBUTIONS',
                                 'PAYROLL_AGUINALDO', 'PAYROLL_BONO14', 'PAYROLL_SEVERANCE', 'PAYROLL_VACATION', 'PROVISION_AGUINALDO',
                                 'PROVISION_BONO14', 'PROVISION_VACATION', 'SALARIES_PAYABLE', 'IGSS_EMPLOYEE_PAYABLE',
                                 'ISR_SALARIES_WITHHELD', 'IGSS_EMPLOYER_PAYABLE', 'IRTRA_PAYABLE', 'PROVISION_SEVERANCE',
                                 'PAYROLL_ADVANCES', 'EMPLOYEE_LOANS', 'ASSOCIATION_FEES_PAYABLE'], t.role),
            t.branch_id NULLS FIRST, t.cost_centre_id NULLS FIRST, t.business_line_id NULLS FIRST, t.project_id NULLS FIRST
$$;

