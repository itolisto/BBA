-- The run's flow of V270 and the payment's cheques (slice P1 of track T-PRL, 2026-12-14). Owning module: payroll (package prl).
-- Implements: BR-PRL-030 (rev.: RRHH submits, a second holder of payroll.review validates, a third holding payroll.approve approves,
-- a holder of payroll.close closes), BR-PRL-031 (rev.: the close posts the PL), BR-PRL-032 (rev.: a void applies to an APROBADA or CERRADA
-- unpaid run), BR-PRL-033 (rev.: the transfer total plus one cheque per CHEQUE employee), BR-PRL-034 (its deduction is written at the close),
-- BR-PRL-035 (rev.: a month owes for the closed runs), BR-PRL-036 (benefit runs), BR-PRL-040 (new: the closer is neither the preparer nor the
-- approver; the payer is none of the preparer, reviewer, approver and closer), BR-APR-001/002/007, BR-JRN-014, BR-JRN-016, BR-TRE-011.
-- UC-PRL-003, 006, 018, 019, 021..028, 043, 048, 049 and the reads of UC-PRL-050. Source: docs/decisions/lists/v270/T-PRL.md, P1.
-- After V20261214100000 (PAYROLL goes to two approval steps). The registration migration of the orchestrator admits the approval subject's
-- count, the document PAYROLL_PAYMENT's bank reference kinds and the rest of the shared codes; nothing of them is restated here.
--
-- The status of a run is now BORRADOR, EN_REVISION (submitted: a two-step PAYROLL round is OPEN), VALIDADA (the round holds its VALIDATE
-- step: the reviewer), APROBADA (the round is APPROVED: the approver; no entry yet), CERRADA (closed: the entry PL is posted, with the 20f
-- deductions), PAGADA, plus ANULADA and DESCARTADA. EN_APROBACION is gone. The entry exists from CERRADA on; an ANULADA run has one only if
-- it was closed (`closed_by` is set exactly then). A return to BORRADOR (from EN_REVISION by the reviewer, from VALIDADA by the approver)
-- leaves the round REJECTED and clears the review (`reviewed_by` and `reviewed_at`).
--
-- Existing rows. APROBADA runs hold their entry (the old approval posted), so they become CERRADA with closed_by and closed_at taken from
-- approved_by and approved_at; the same two columns are filled on the PAGADA and ANULADA runs that hold an entry (every such run was
-- approved and posted, and the new checks tie `closed_by` to the entry). The migration refuses to run while any run is EN_APROBACION
-- (the demo has none and production is not live): such a run holds a one-step round, which the two-step flow cannot continue.
--
-- The backfill and the guard. `payroll_run` and `payroll_payment` are under forced RLS, so FORCE is lifted on both for the backfill and
-- restored in this transaction (db/CLAUDE.md, "Tenancy"). The backfill sets closed_by = approved_by, which the closer-is-not-the-approver
-- clause of the new payroll_run_guard would refuse, and it moves rows from APROBADA to CERRADA without the entry's agreement being run
-- under a tenant: the run's guard, its deferred agreement (payroll_run_check_tg) and the month's contribution guard
-- (payroll_run_contribution_tg), and the payment's guard and deferred agreement, are disabled by name for those statements only, and enabled
-- again before the migration ends. Nothing is changed that the earlier proofs did not already hold.
--
-- Payment method. `payroll_employee.payment_method` (TRANSFERENCIA by default, or CHEQUE; V270 L33575) is read when the run is paid. The
-- file's guard (payroll_employee_guard, V20261211170400) freezes nothing but id, tenant, employee and creation, so the column changes with
-- the others on an active file; a terminated one never changes.
--
-- The payment. `payroll_payment.transfer_amount` is what goes by transfer and `transfer_reference` its bank reference (3 to 40 characters;
-- null exactly when nobody is paid by transfer, i.e. transfer_amount = 0). The existing payments were all by transfer: transfer_amount =
-- amount, and the reference they carry is the one their entry carries, the run's number. `payroll_payment_cheque` holds one cheque per
-- CHEQUE employee of the run: number (1 to 20 digits), amount (the employee's net on the run). A CHECK cannot hold a subquery, so the
-- proof `amount = transfer_amount + the cheques` and the cheques' agreement with the run's employees live in payroll_payment_cheques_agree,
-- run once per payment by one deferred trigger on the payment (AFTER INSERT) and one on each cheque (AFTER INSERT): a cheque added later
-- breaks the sum and is refused. The payment's guard adds the payer bar (BR-PRL-040): its recorder is none of the run's preparer,
-- reviewer, approver and closer; it takes a run that is CERRADA (P2 will also let an APROBADA advance be paid: not here) and demands
-- verified bank details only of the employees paid by transfer. The payment's entry EG debits SALARIES_PAYABLE as before and credits the
-- bank's ledger account with one line for the transfer total (when above 0) and one per cheque (BR-TRE-011): payroll_payment_agrees.
-- A paid run is PAGADA; a payment's void returns the run to CERRADA (it was APROBADA).
--
-- `payroll_payment_cheque` has no `version` and no `updated_*`: a cheque is written with its payment and never changed (its guard refuses
-- an update, nothing deletes), so the row carries its own who and when (db/SCHEMA_NOTES.md, "Tables without the full standard columns").
--
-- Other owners' objects that name the run's statuses, restated whole with the status literals only (coordinator-approved, T-PRL P1):
-- sales' sale_payroll_deduction_guard (the deduction is written while the run is APROBADA, i.e. at its close, before it turns CERRADA),
-- sale_payroll_deduction_agrees and sale_payroll_deduction_row_check (a standing run is CERRADA or PAGADA; ANULADA unchanged); payroll's own
-- payroll_period_reopen_guard, payroll_run_entry_agrees (the 20f block of V20261213650100 kept), payroll_contribution_shares,
-- payroll_contribution_guard, payroll_run_contribution_tg (the month's contributions are what the CLOSED runs carry; the trigger now
-- fires on APROBADA to CERRADA and on a void of a CERRADA run: a run voided before its close carried nothing) and
-- payroll_run_benefit_agrees (the live statuses). payroll_run_totals_agree and payroll_run_payment_agrees read no status of the old flow.
--
-- Indexes, each for a named query: `payroll_payment_cheque_employee_idx (tenant_id, payroll_employee_id)` the cheque's employee foreign
-- key and an employee's cheques; the payment's own foreign key is the prefix of `payroll_payment_cheque_employee_uq (tenant_id,
-- payment_id, payroll_employee_id)` (one cheque per employee and payment: the run's page, the bank file's complement and the payslip),
-- and `payroll_payment_cheque_number_uq (tenant_id, payment_id, cheque_number)` (a number is typed once per payment). The status index of
-- the run (`payroll_run_status_idx`) serves the reviewer's, approver's, closer's and payer's trays unchanged. A run has a handful of
-- cheques at the launch tenant (a few employees paid by cheque), at most one per employee.

-- ---- the employee's payment method ---------------------------------------------------------------------------------------------------

ALTER TABLE payroll_employee ADD COLUMN payment_method text NOT NULL DEFAULT 'TRANSFERENCIA'
  CONSTRAINT payroll_employee_payment_method_ck CHECK (payment_method IN ('TRANSFERENCIA', 'CHEQUE'));
GRANT INSERT (payment_method) ON payroll_employee TO bba_app;
GRANT UPDATE (payment_method) ON payroll_employee TO bba_app;

-- ---- the run's columns, its checks and the backfill -----------------------------------------------------------------------------------

ALTER TABLE payroll_run NO FORCE ROW LEVEL SECURITY;
ALTER TABLE payroll_payment NO FORCE ROW LEVEL SECURITY;

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM public.payroll_run WHERE status = 'EN_APROBACION') THEN
    RAISE EXCEPTION 'payroll_run: a run is still EN_APROBACION; approve or return it before this migration (T-PRL P1)';
  END IF;
END
$$;

ALTER TABLE payroll_run DROP CONSTRAINT payroll_run_status_ck;
ALTER TABLE payroll_run DROP CONSTRAINT payroll_run_round_ck;
ALTER TABLE payroll_run DROP CONSTRAINT payroll_run_approved_ck;
ALTER TABLE payroll_run DROP CONSTRAINT payroll_run_entry_ck;
DROP INDEX payroll_run_live_uq;

ALTER TABLE payroll_run ADD COLUMN reviewed_by uuid;
ALTER TABLE payroll_run ADD COLUMN reviewed_at timestamptz;
ALTER TABLE payroll_run ADD COLUMN closed_by uuid;
ALTER TABLE payroll_run ADD COLUMN closed_at timestamptz;

ALTER TABLE payroll_payment ADD COLUMN transfer_amount bigint;
ALTER TABLE payroll_payment ADD COLUMN transfer_reference text;

ALTER TABLE payroll_run DISABLE TRIGGER payroll_run_guard_tg;
ALTER TABLE payroll_run DISABLE TRIGGER payroll_run_check_tg;
ALTER TABLE payroll_run DISABLE TRIGGER payroll_run_contribution_tg;
ALTER TABLE payroll_payment DISABLE TRIGGER payroll_payment_guard_tg;
ALTER TABLE payroll_payment DISABLE TRIGGER payroll_payment_check_tg;

UPDATE payroll_run
   SET status = CASE status WHEN 'APROBADA' THEN 'CERRADA' ELSE status END,
       closed_by = approved_by, closed_at = approved_at
 WHERE entry_id IS NOT NULL AND status IN ('APROBADA', 'PAGADA', 'ANULADA');

UPDATE payroll_payment y SET transfer_amount = y.amount, transfer_reference = r.number
  FROM payroll_run r WHERE r.tenant_id = y.tenant_id AND r.id = y.run_id;


ALTER TABLE payroll_run ENABLE TRIGGER payroll_run_guard_tg;
ALTER TABLE payroll_run ENABLE TRIGGER payroll_run_check_tg;
ALTER TABLE payroll_run ENABLE TRIGGER payroll_run_contribution_tg;
ALTER TABLE payroll_payment ENABLE TRIGGER payroll_payment_guard_tg;
ALTER TABLE payroll_payment ENABLE TRIGGER payroll_payment_check_tg;

ALTER TABLE payroll_run FORCE ROW LEVEL SECURITY;
ALTER TABLE payroll_payment FORCE ROW LEVEL SECURITY;

ALTER TABLE payroll_payment ALTER COLUMN transfer_amount SET NOT NULL;
ALTER TABLE payroll_payment ADD CONSTRAINT payroll_payment_transfer_amount_ck CHECK (transfer_amount BETWEEN 0 AND amount);
ALTER TABLE payroll_payment ADD CONSTRAINT payroll_payment_transfer_reference_ck
  CHECK (transfer_reference IS NULL OR (btrim(transfer_reference) = transfer_reference AND char_length(transfer_reference) BETWEEN 3 AND 40
                                        AND transfer_reference !~ '[\x01-\x1f\x7f-\x9f]'));
ALTER TABLE payroll_payment ADD CONSTRAINT payroll_payment_transfer_ck CHECK ((transfer_amount = 0) = (transfer_reference IS NULL));

-- The run's checks for the new statuses, each restated whole and added NOT VALID, then validated.
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_status_ck
  CHECK (status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA', 'ANULADA', 'DESCARTADA')) NOT VALID;
ALTER TABLE payroll_run VALIDATE CONSTRAINT payroll_run_status_ck;
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_round_ck
  CHECK ((status IN ('EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA', 'ANULADA')) <= (round_id IS NOT NULL)
         AND (round_id IS NULL OR submitted_by IS NOT NULL)) NOT VALID;
ALTER TABLE payroll_run VALIDATE CONSTRAINT payroll_run_round_ck;
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_approved_ck
  CHECK ((status IN ('APROBADA', 'CERRADA', 'PAGADA', 'ANULADA')) = (approved_by IS NOT NULL AND approved_at IS NOT NULL)) NOT VALID;
ALTER TABLE payroll_run VALIDATE CONSTRAINT payroll_run_approved_ck;
-- The entry exists from CERRADA on; an annulled run has one only if it was closed (closed_by is set exactly then).
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_entry_ck
  CHECK ((status IN ('CERRADA', 'PAGADA') OR (status = 'ANULADA' AND closed_by IS NOT NULL)) = (entry_id IS NOT NULL)) NOT VALID;
ALTER TABLE payroll_run VALIDATE CONSTRAINT payroll_run_entry_ck;

-- The two new stamps. The review is cleared by a return, so a draft holds none; the runs migrated from the one-step approval hold none
-- either (they are CERRADA), which the guard, not this check, requires of a run reviewed from now on.
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_reviewed_ck
  CHECK ((reviewed_by IS NULL) = (reviewed_at IS NULL)
         AND (reviewed_by IS NULL OR status IN ('VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA', 'ANULADA'))
         AND ((status IN ('VALIDADA', 'APROBADA')) <= (reviewed_by IS NOT NULL)));
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_closed_ck
  CHECK ((closed_by IS NULL) = (closed_at IS NULL)
         AND ((status IN ('CERRADA', 'PAGADA')) <= (closed_by IS NOT NULL))
         AND (closed_by IS NULL OR status IN ('CERRADA', 'PAGADA', 'ANULADA')));

-- One live ordinary run per period and frequency (BR-PRL-030; a discarded or voided one is not live).
CREATE UNIQUE INDEX payroll_run_live_uq ON payroll_run (tenant_id, period_id, frequency)
  WHERE kind = 'ORDINARIA' AND status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA');

GRANT UPDATE (reviewed_by, reviewed_at, closed_by, closed_at) ON payroll_run TO bba_app;
GRANT INSERT (transfer_amount, transfer_reference) ON payroll_payment TO bba_app;

-- ---- the run's guard and its agreements -------------------------------------------------------------------------------------------------

-- payroll_run_guard, restated whole from V20261212076000__prl_payroll_payment (the newest text; V20261212040000 is its first). Moves: the
-- submission now opens EN_REVISION (a two-step PAYROLL round) in place of EN_APROBACION; the review (EN_REVISION to VALIDADA, the round's
-- VALIDATE step), the approval (VALIDADA to APROBADA, the round APPROVED, which no longer posts) and the close (APROBADA to CERRADA, the
-- closer neither preparer nor approver, with the entry) are new; a return to BORRADOR leaves from EN_REVISION or VALIDADA with the round
-- REJECTED and the review cleared; a void leaves from APROBADA (no entry) or CERRADA (the entry stays, its closer is not the voider);
-- payment and its void move between CERRADA and PAGADA. Every clause of the earlier text is kept.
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
       OR NEW.reviewed_by IS NOT NULL OR NEW.approved_by IS NOT NULL OR NEW.closed_by IS NOT NULL THEN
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
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.submitted_by IS DISTINCT FROM OLD.submitted_by OR NEW.entry_id IS NOT NULL
       OR NEW.reviewed_by IS DISTINCT FROM OLD.reviewed_by OR NEW.reviewed_at IS DISTINCT FROM OLD.reviewed_at
       OR NEW.closed_by IS DISTINCT FROM OLD.closed_by OR NEW.closed_at IS DISTINCT FROM OLD.closed_at THEN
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

  -- The round, its submitter, the review, the approval and the close are set by their own move only.
  IF NOT (OLD.status = 'BORRADOR' AND NEW.status = 'EN_REVISION') AND NEW.submitted_by IS DISTINCT FROM OLD.submitted_by THEN
    RAISE EXCEPTION 'payroll_run %: its submitter is set by its submission only', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'BORRADOR' AND NEW.status = 'EN_REVISION') AND NEW.round_id IS DISTINCT FROM OLD.round_id THEN
    RAISE EXCEPTION 'payroll_run %: a run keeps its round until it is submitted again', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'EN_REVISION' AND NEW.status = 'VALIDADA') AND NOT (OLD.status IN ('EN_REVISION', 'VALIDADA') AND NEW.status = 'BORRADOR')
     AND (NEW.reviewed_by IS DISTINCT FROM OLD.reviewed_by OR NEW.reviewed_at IS DISTINCT FROM OLD.reviewed_at) THEN
    RAISE EXCEPTION 'payroll_run %: its review is set by its review only', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'VALIDADA' AND NEW.status = 'APROBADA')
     AND (NEW.approved_by IS DISTINCT FROM OLD.approved_by OR NEW.approved_at IS DISTINCT FROM OLD.approved_at) THEN
    RAISE EXCEPTION 'payroll_run %: its approval is set by its approval only', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'APROBADA' AND NEW.status = 'CERRADA')
     AND (NEW.closed_by IS DISTINCT FROM OLD.closed_by OR NEW.closed_at IS DISTINCT FROM OLD.closed_at) THEN
    RAISE EXCEPTION 'payroll_run %: its close is set by its close only', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'EN_REVISION' THEN
    IF p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at THEN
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
  ELSIF OLD.status = 'EN_REVISION' AND NEW.status = 'VALIDADA' THEN
    IF p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at THEN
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
    IF p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at THEN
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
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR r.status IS DISTINCT FROM 'REJECTED' OR NEW.entry_id IS NOT NULL
       OR NEW.reviewed_by IS NOT NULL OR NEW.reviewed_at IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: back to BORRADOR only with its round rejected and its review cleared (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'DESCARTADA' THEN
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a discard changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'CERRADA' THEN
    -- The close (BR-PRL-031, BR-PRL-040): posts the run's entry (proved at commit). The closer is neither the preparer nor the approver,
    -- checked here on the transition, the owner role included (the migration's backfill of earlier approvals runs with this trigger off).
    IF p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at THEN
      RAISE EXCEPTION 'payroll_run %: its period was reopened or validated again since it was computed (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.entry_id IS NULL OR NEW.closed_by IS NULL OR NEW.closed_at IS NULL OR NEW.round_id IS DISTINCT FROM OLD.round_id
       OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: closed with its entry and its closer, on its approved round (BR-PRL-031)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    IF r.status IS DISTINCT FROM 'APPROVED' THEN
      RAISE EXCEPTION 'payroll_run %: CERRADA only on its approved round (BR-PRL-030)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.closed_by = NEW.prepared_by OR NEW.closed_by = NEW.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: its closer is neither its preparer nor its approver (BR-PRL-040)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'ANULADA' THEN
    -- Voided before the close: it has no entry and no deductions to undo.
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
  ELSIF OLD.status = 'CERRADA' AND NEW.status = 'PAGADA' THEN
    -- Slice 20e (BR-PRL-033): paid by its one live payment, of its whole net, recorded before this move (the payment's own guard read the
    -- run CERRADA and its figures, and its entry is proved at commit).
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a payment changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id
                    AND y.status = 'PAGADO' AND y.amount = NEW.net) THEN
      RAISE EXCEPTION 'payroll_run %: PAGADA only with its live payment of its whole net (BR-PRL-033)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PAGADA' AND NEW.status = 'CERRADA' THEN
    -- Slice 20e (UC-PRL-029): back to CERRADA only once its payment is voided, none live.
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a payment''s void changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id AND y.status = 'PAGADO')
       OR NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id
                       AND y.status = 'ANULADO') THEN
      RAISE EXCEPTION 'payroll_run %: back to CERRADA only with its payment voided (BR-PRL-033)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'payroll_run %: % to % is not a transition of BR-PRL-030', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- payroll_period_reopen_guard, restated whole from V20261212040000__prl_payroll_run (its only text): the statuses past the draft.
CREATE OR REPLACE FUNCTION payroll_period_reopen_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF OLD.novelty_status = 'VALIDADO' AND NEW.novelty_status = 'REABIERTO'
     AND EXISTS (SELECT 1 FROM public.payroll_run r
                  WHERE r.tenant_id = OLD.tenant_id AND r.period_id = OLD.id AND r.status IN ('EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA')) THEN
    RAISE EXCEPTION 'payroll_period %: a period with a run past its draft is not reopened (BR-PRL-023)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- payroll_run_entry_agrees, restated whole from V20261213650100__sal_payroll_instalment_balances (the newest text; its first is
-- V20261212040000): only the statuses that hold an entry change, and the 20f block (the deductions' agreement and the receivable credit
-- lines) is kept unchanged. T-AR A3 restates it after this.
CREATE OR REPLACE FUNCTION payroll_run_entry_agrees(p_tenant uuid, p_run uuid) RETURNS void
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
  -- The entry exists from CERRADA on; an annulled run has one only if it was closed.
  IF NOT (r.status IN ('CERRADA', 'PAGADA') OR (r.status = 'ANULADA' AND r.closed_by IS NOT NULL)) THEN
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
          AND NOT (j.credit > 0 AND public.payroll_receivable_copy(j.tenant_id, r.id, j.account_id, j.branch_id, j.cost_center_id,
                                                                    j.business_line_id, j.project_id))
          AND NOT EXISTS (SELECT 1 FROM dims d WHERE d.branch_id IS NOT DISTINCT FROM j.branch_id
                             AND d.cost_centre_id IS NOT DISTINCT FROM j.cost_center_id
                             AND d.business_line_id IS NOT DISTINCT FROM j.business_line_id
                             AND (j.project_id IS NULL OR d.project_id = j.project_id))) THEN
    RAISE EXCEPTION 'payroll_run %: its entry''s lines carry the dimensions of the run''s lines and no other (BR-PRL-031)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- 20f (BR-PRL-034, BR-JRN-016): the deductions' own agreement, then the entry's receivable credit lines: one for each account and
  -- dimensions of the debit line of the entry of each deducted sale, of the sum of that group's deductions, and no other line that
  -- is a copy.
  PERFORM public.sale_payroll_deduction_agrees(r.tenant_id, r.id);
  IF EXISTS (
       WITH g AS MATERIALIZED (
              SELECT sl.account_id, sl.branch_id, sl.cost_center_id, sl.business_line_id, sl.project_id, sum(d.amount) AS amt
                FROM public.sale_payroll_deduction d
                JOIN public.sale s ON s.tenant_id = d.tenant_id AND s.id = d.sale_id
                JOIN public.journal_entry_line sl ON sl.tenant_id = s.tenant_id AND sl.entry_id = s.entry_id AND sl.line_no = 1
               WHERE d.tenant_id = r.tenant_id AND d.payroll_run_id = r.id
               GROUP BY 1, 2, 3, 4, 5)
       SELECT 1 FROM g
        WHERE (SELECT count(*) FROM public.journal_entry_line j
                WHERE j.tenant_id = r.tenant_id AND j.entry_id = r.entry_id AND j.account_id = g.account_id
                  AND j.debit = 0 AND j.credit = g.amt
                  AND j.branch_id IS NOT DISTINCT FROM g.branch_id AND j.cost_center_id IS NOT DISTINCT FROM g.cost_center_id
                  AND j.business_line_id IS NOT DISTINCT FROM g.business_line_id
                  AND j.project_id IS NOT DISTINCT FROM g.project_id) <> 1) THEN
    RAISE EXCEPTION 'payroll_run %: its entry credits each deducted sale''s receivable account, on the dimensions of the sale''s own debit line, with the sum of the run''s deductions there (BR-PRL-034, BR-JRN-016)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- ---- the payment ---------------------------------------------------------------------------------------------------------------------

-- payroll_payment_guard, restated whole from V20261212076000__prl_payroll_payment (its only text). Changes: the run is CERRADA, not
-- APROBADA; the payer bar (BR-PRL-040); verified bank details only for the employees paid by transfer; the split columns never change.
CREATE OR REPLACE FUNCTION payroll_payment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r      record;
  active boolean;
  bad    integer;
BEGIN
  -- The run, held FOR SHARE: a void or a change of it waits for this write, and this write waits for it.
  SELECT number, status, net, period_end, prepared_by, reviewed_by, approved_by, closed_by INTO r FROM public.payroll_run
   WHERE tenant_id = NEW.tenant_id AND id = NEW.run_id FOR SHARE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment: its run does not exist' USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PAGADO' OR NEW.version <> 1 OR r.status <> 'CERRADA' THEN
      RAISE EXCEPTION 'payroll_payment of %: inserted PAGADO at version 1 on a CERRADA run (BR-PRL-033)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.amount <> r.net OR NEW.payment_date < r.period_end THEN
      RAISE EXCEPTION 'payroll_payment of %: the run''s whole net, dated on or after its period''s end (BR-PRL-033)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PRL-040: the payer is none of the four people who prepared, reviewed, approved and closed the run, the owner role included.
    IF NEW.created_by IS NOT DISTINCT FROM r.prepared_by OR NEW.created_by IS NOT DISTINCT FROM r.reviewed_by
       OR NEW.created_by IS NOT DISTINCT FROM r.approved_by OR NEW.created_by IS NOT DISTINCT FROM r.closed_by THEN
      RAISE EXCEPTION 'payroll_payment of %: the payer is none of the run''s preparer, reviewer, approver and closer (BR-PRL-040)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT b.active INTO active FROM public.bank_account b WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id FOR SHARE;
    IF active IS DISTINCT FROM true THEN
      RAISE EXCEPTION 'payroll_payment of %: paid from an active bank account (BR-TRE-008)', r.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-SUP-023, BR-PAY-015: every employee of the run paid by transfer has verified bank details (the partner's flag, which a change of
    -- the details clears). A CHEQUE employee needs none: the method is read now, and the cheques' agreement (deferred) proves who holds one.
    SELECT count(*) INTO bad
      FROM (SELECT DISTINCT l.payroll_employee_id FROM public.payroll_run_line l
             WHERE l.tenant_id = NEW.tenant_id AND l.run_id = NEW.run_id) f
      JOIN public.payroll_employee pe ON pe.tenant_id = NEW.tenant_id AND pe.id = f.payroll_employee_id
      JOIN public.employee e ON e.tenant_id = pe.tenant_id AND e.id = pe.employee_id
     WHERE pe.payment_method = 'TRANSFERENCIA' AND NOT e.bank_verified;
    IF bad > 0 THEN
      RAISE EXCEPTION 'payroll_payment of %: % employees paid by transfer have no verified bank details (BR-PRL-033, BR-SUP-023)', r.number, bad
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.run_id <> OLD.run_id OR NEW.bank_account_id <> OLD.bank_account_id
     OR NEW.payment_date <> OLD.payment_date OR NEW.amount <> OLD.amount OR NEW.entry_id <> OLD.entry_id
     OR NEW.transfer_amount <> OLD.transfer_amount OR NEW.transfer_reference IS DISTINCT FROM OLD.transfer_reference
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_payment of %: its run, account, date, amount, split, entry and recorder never change', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_payment of %: version goes up by one', r.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'PAGADO' OR NEW.status <> 'ANULADO' THEN
    RAISE EXCEPTION 'payroll_payment of %: its only change is the void, PAGADO to ANULADO (UC-PRL-029)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded a payment cannot void it, the owner role included.
  IF NEW.voided_by IS NOT DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_payment of %: whoever recorded a payment cannot void it (BR-APR-007)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF r.status <> 'PAGADA' THEN
    RAISE EXCEPTION 'payroll_payment of %: voided while its run is PAGADA, which then goes back to CERRADA (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- the cheques ---------------------------------------------------------------------------------------------------------------------

CREATE TABLE payroll_payment_cheque (
  id                  uuid        PRIMARY KEY,
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  payment_id          uuid        NOT NULL,
  payroll_employee_id uuid        NOT NULL,
  cheque_number       text        COLLATE "C" NOT NULL CONSTRAINT payroll_payment_cheque_number_ck CHECK (cheque_number ~ '^[0-9]{1,20}$'),
  -- Cents: the employee's net on the run.
  amount              bigint      NOT NULL CONSTRAINT payroll_payment_cheque_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  created_at          timestamptz NOT NULL DEFAULT now(),
  created_by          uuid        NOT NULL,
  CONSTRAINT payroll_payment_cheque_employee_uq UNIQUE (tenant_id, payment_id, payroll_employee_id),
  CONSTRAINT payroll_payment_cheque_number_uq UNIQUE (tenant_id, payment_id, cheque_number),
  CONSTRAINT payroll_payment_cheque_payment_fk FOREIGN KEY (tenant_id, payment_id) REFERENCES payroll_payment (tenant_id, id),
  CONSTRAINT payroll_payment_cheque_employee_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id)
);

CREATE INDEX payroll_payment_cheque_employee_idx ON payroll_payment_cheque (tenant_id, payroll_employee_id);

-- A cheque is written with its payment (still PAGADO, of a run that has the employee, who is paid by cheque) and never changed.
CREATE FUNCTION payroll_payment_cheque_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y      record;
  method text;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'payroll_payment_cheque: a cheque is written with its payment, never changed (BR-PRL-033)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT status, run_id INTO y FROM public.payroll_payment WHERE tenant_id = NEW.tenant_id AND id = NEW.payment_id FOR SHARE;
  IF NOT FOUND OR y.status <> 'PAGADO' THEN
    RAISE EXCEPTION 'payroll_payment_cheque: a cheque belongs to a live payment (BR-PRL-033)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT pe.payment_method INTO method FROM public.payroll_employee pe
   WHERE pe.tenant_id = NEW.tenant_id AND pe.id = NEW.payroll_employee_id
     AND EXISTS (SELECT 1 FROM public.payroll_run_line l WHERE l.tenant_id = pe.tenant_id AND l.run_id = y.run_id
                  AND l.payroll_employee_id = pe.id);
  IF method IS DISTINCT FROM 'CHEQUE' THEN
    RAISE EXCEPTION 'payroll_payment_cheque: a cheque is for an employee of the run who is paid by cheque (BR-PRL-033)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_payment_cheque_guard_tg BEFORE INSERT OR UPDATE ON payroll_payment_cheque
  FOR EACH ROW EXECUTE FUNCTION payroll_payment_cheque_guard();
CREATE TRIGGER payroll_payment_cheque_no_delete_tg BEFORE DELETE ON payroll_payment_cheque FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_payment_cheque_no_truncate_tg BEFORE TRUNCATE ON payroll_payment_cheque
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- The payment's split against its cheques (BR-PRL-033), at commit, once per payment: amount = transfer_amount + the cheques; each cheque is
-- its employee's net on the run (the gross concepts less the worker's IGSS, the ISR and the store deductions, as the payment's entry
-- debits them); every employee of the run paid by cheque with a net has his cheque. Run when a payment is inserted and when a cheque is.
CREATE FUNCTION payroll_payment_cheques_agree(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y       record;
  r       record;
  cheques bigint;
BEGIN
  SELECT * INTO y FROM public.payroll_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment_cheque: its payment % does not exist', p_payment USING ERRCODE = 'check_violation';
  END IF;
  SELECT number INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = y.run_id;
  SELECT coalesce(sum(amount), 0) INTO cheques FROM public.payroll_payment_cheque WHERE tenant_id = p_tenant AND payment_id = p_payment;
  IF y.amount <> y.transfer_amount + cheques THEN
    RAISE EXCEPTION 'payroll_payment of %: its amount is the transfer plus its cheques (BR-PRL-033)', r.number USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       WITH emp_net AS MATERIALIZED (
          SELECT payroll_employee_id,
                 sum(CASE WHEN concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA') THEN -amount ELSE 0 END) AS net
            FROM public.payroll_run_line WHERE tenant_id = p_tenant AND run_id = y.run_id GROUP BY payroll_employee_id)
       SELECT 1 FROM public.payroll_payment_cheque c
        WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment
          AND NOT EXISTS (SELECT 1 FROM emp_net n WHERE n.payroll_employee_id = c.payroll_employee_id AND n.net = c.amount)
       UNION ALL
       SELECT 1 FROM emp_net n
         JOIN public.payroll_employee pe ON pe.tenant_id = p_tenant AND pe.id = n.payroll_employee_id
        WHERE pe.payment_method = 'CHEQUE' AND n.net <> 0
          AND NOT EXISTS (SELECT 1 FROM public.payroll_payment_cheque c
                           WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment AND c.payroll_employee_id = n.payroll_employee_id)) THEN
    RAISE EXCEPTION 'payroll_payment of %: one cheque for each employee paid by cheque, of his net on the run (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION payroll_payment_cheques_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  -- Two statements, not one CASE: plpgsql resolves every branch of an expression against NEW, and the payment has no payment_id.
  IF TG_TABLE_NAME = 'payroll_payment' THEN
    PERFORM public.payroll_payment_cheques_agree(NEW.tenant_id, NEW.id);
  ELSE
    PERFORM public.payroll_payment_cheques_agree(NEW.tenant_id, NEW.payment_id);
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER payroll_payment_cheques_tg
  AFTER INSERT ON payroll_payment DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION payroll_payment_cheques_check();
CREATE CONSTRAINT TRIGGER payroll_payment_cheque_check_tg
  AFTER INSERT ON payroll_payment_cheque DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION payroll_payment_cheques_check();

GRANT EXECUTE ON FUNCTION payroll_payment_cheques_agree(uuid, uuid) TO bba_app;

ALTER TABLE payroll_payment_cheque ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_payment_cheque FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_payment_cheque_isolation ON payroll_payment_cheque
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-026 inserts the cheques with their payment; nothing updates or deletes one.
GRANT SELECT ON payroll_payment_cheque TO bba_app;
GRANT INSERT (id, tenant_id, payment_id, payroll_employee_id, cheque_number, amount, created_at, created_by) ON payroll_payment_cheque TO bba_app;

-- payroll_payment_agrees, restated whole from V20261212076000__prl_payroll_payment (its only text): the bank's credit is the transfer
-- total and one line per cheque; every other proof (the entry's own EG, the debits per dimension, the run's side) is kept.
CREATE OR REPLACE FUNCTION payroll_payment_agrees(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y      record;
  r      record;
  bank   uuid;
  s      record;
  expect bigint[];
  got    bigint[];
BEGIN
  SELECT * INTO y FROM public.payroll_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment %: an entry of a payroll payment needs its payment (BR-JRN-014)', p_payment
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, status, net INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = y.run_id;
  IF y.amount <> r.net OR (y.status = 'PAGADO' AND r.status <> 'PAGADA') THEN
    RAISE EXCEPTION 'payroll_payment of %: the run''s whole net, and its run PAGADA while it stands (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = y.tenant_id AND e.id = y.entry_id AND e.origin = 'PAYROLL' AND e.type = 'EG'
          AND e.document_type = 'PAYROLL_PAYMENT' AND e.document_id = y.id AND e.document_purpose = 'MAIN'
          AND e.document_date = y.payment_date AND e.reference = r.number AND e.total = y.amount AND e.partner_id IS NULL
          AND e.status = CASE y.status WHEN 'ANULADO' THEN 'VOIDED' ELSE 'POSTED' END) THEN
    RAISE EXCEPTION 'payroll_payment of %: its entry must be its own EG, dated the payment''s date, of the net, posted while the payment stands and voided once annulled (BR-PRL-033, BR-JRN-014)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT ledger_account_id INTO bank FROM public.bank_account WHERE tenant_id = y.tenant_id AND id = y.bank_account_id;
  SELECT count(*) AS n,
         count(*) FILTER (WHERE credit > 0 AND debit = 0 AND account_id = bank AND branch_id IS NULL
                           AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL) AS bank_lines,
         count(*) FILTER (WHERE debit > 0 AND credit = 0 AND project_id IS NULL) AS debit_lines,
         coalesce(sum(debit), 0) AS debits, coalesce(sum(credit), 0) AS credits,
         count(DISTINCT account_id) FILTER (WHERE debit > 0) AS debit_accounts
    INTO s
    FROM public.journal_entry_line WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id;
  IF s.n <> s.bank_lines + s.debit_lines OR s.debit_accounts <> 1 OR s.debits <> y.amount OR s.credits <> y.amount THEN
    RAISE EXCEPTION 'payroll_payment of %: credits on the bank account''s ledger account with no dimension, and debits on one account with no project (BR-PRL-033)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The bank's credit lines are one for the transfer total (when above 0) and one per cheque, each its own amount, so each bank
  -- movement is one book item (BR-TRE-011): the sorted amounts of the two sides are the same.
  SELECT coalesce(array_agg(v ORDER BY v), '{}') INTO expect
    FROM (SELECT y.transfer_amount AS v WHERE y.transfer_amount > 0
          UNION ALL
          SELECT c.amount FROM public.payroll_payment_cheque c WHERE c.tenant_id = y.tenant_id AND c.payment_id = y.id) x;
  SELECT coalesce(array_agg(credit ORDER BY credit), '{}') INTO got
    FROM public.journal_entry_line
   WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id AND credit > 0 AND debit = 0 AND account_id = bank AND branch_id IS NULL
     AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL;
  IF expect IS DISTINCT FROM got THEN
    RAISE EXCEPTION 'payroll_payment of %: one credit line on the bank account for the transfer total and one for each cheque (BR-PRL-033, BR-TRE-011)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The debits carry the dimensions the run's own lines do, each for the net of the lines there: gross concepts less the worker's IGSS,
  -- the ISR and the store deductions (the run's entry credited SALARIES_PAYABLE so).
  IF EXISTS (
       WITH run_net AS MATERIALIZED (
          SELECT branch_id, cost_centre_id AS cost_center_id, business_line_id,
                 sum(CASE WHEN concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA') THEN -amount ELSE 0 END) AS net
            FROM public.payroll_run_line WHERE tenant_id = y.tenant_id AND run_id = y.run_id
           GROUP BY branch_id, cost_centre_id, business_line_id),
       paid AS MATERIALIZED (
          SELECT branch_id, cost_center_id, business_line_id, sum(debit) AS net FROM public.journal_entry_line
           WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id AND debit > 0
           GROUP BY branch_id, cost_center_id, business_line_id)
       SELECT 1 FROM run_net a
        WHERE a.net <> 0 AND NOT EXISTS (SELECT 1 FROM paid p WHERE p.branch_id IS NOT DISTINCT FROM a.branch_id
                                           AND p.cost_center_id IS NOT DISTINCT FROM a.cost_center_id
                                           AND p.business_line_id IS NOT DISTINCT FROM a.business_line_id AND p.net = a.net)
       UNION ALL
       SELECT 1 FROM paid p
        WHERE NOT EXISTS (SELECT 1 FROM run_net a WHERE a.net <> 0 AND p.branch_id IS NOT DISTINCT FROM a.branch_id
                                           AND p.cost_center_id IS NOT DISTINCT FROM a.cost_center_id
                                           AND p.business_line_id IS NOT DISTINCT FROM a.business_line_id AND p.net = a.net)) THEN
    RAISE EXCEPTION 'payroll_payment of %: its debit lines are the run''s net per branch, cost centre and business line (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;

  -- The run's side, whichever row moved: a payment voided with its entry while its run stays PAGADA leaves the run unpaid in fact
  -- (db-reviewer 2026-12-12). The run's own check (PAGADA exactly while one live payment stands) is the same function.
  PERFORM public.payroll_run_payment_agrees(y.tenant_id, y.run_id);
END
$$;

-- ---- other owners' objects, status literals only ----------------------------------------------------------------------------------

-- sale_payroll_deduction_guard, restated whole from V20261213650000__sal_payroll_instalment_tables (its only text): the insert is allowed
-- while the run is APROBADA (the deduction is written at the close; it was EN_APROBACION, at the approval). Nothing else changes.
CREATE OR REPLACE FUNCTION sale_payroll_deduction_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
  p  record;
  r  record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.released_at IS NOT NULL THEN
      RAISE EXCEPTION 'sale_payroll_deduction: a deduction is inserted live' USING ERRCODE = 'check_violation';
    END IF;
    SELECT x.number, x.condition, x.status, x.fel_status, x.sale_date INTO s
      FROM public.sale x WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.sale_id;
    IF NOT FOUND OR s.condition <> 'CREDITO' OR s.status <> 'EMITIDA' OR s.fel_status <> 'CERTIFICADO' THEN
      RAISE EXCEPTION 'sale_payroll_deduction: a deduction applies to a live certified credit sale (BR-PRL-034, BR-SAL-011)' USING ERRCODE = 'check_violation';
    END IF;
    SELECT first_period_end INTO p FROM public.sale_payroll_plan WHERE tenant_id = NEW.tenant_id AND sale_id = NEW.sale_id;
    IF NOT FOUND OR NEW.period_end < p.first_period_end OR NEW.period_end <= s.sale_date THEN
      RAISE EXCEPTION 'sale %: a deduction needs the sale''s plan and a pay period that ends on or after its first one (BR-PRL-034)', s.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT kind, period_end, status INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.payroll_run_id;
    IF NOT FOUND OR r.kind <> 'ORDINARIA' OR r.period_end <> NEW.period_end THEN
      RAISE EXCEPTION 'sale %: only an ordinary run of the deduction''s pay period takes one (BR-PRL-034)', s.number USING ERRCODE = 'check_violation';
    END IF;
    -- Written by the run's close, before the run's entry posts and the run turns CERRADA: so only while the run is APROBADA. A late insert
    -- would move a balance the run's lines and entry never proved (the run's agreement fires only when the run or its entry changes).
    IF r.status <> 'APROBADA' THEN
      RAISE EXCEPTION 'sale %: a deduction is written while its run is approved and being closed, not a % one (BR-PRL-034)', s.number, r.status
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.released_at IS NOT NULL
     OR NEW.released_at IS NULL
     OR NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.sale_id <> OLD.sale_id OR NEW.payroll_run_id <> OLD.payroll_run_id
     OR NEW.period_end <> OLD.period_end OR NEW.amount <> OLD.amount OR NEW.applied_at <> OLD.applied_at
     OR NEW.applied_by <> OLD.applied_by OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'sale_payroll_deduction: a deduction changes only by its release, once (BR-PRL-034)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
-- sale_payroll_deduction_agrees, restated whole from V20261213650100__sal_payroll_instalment_balances (its only text): a standing run is
-- CERRADA or PAGADA (it was APROBADA or PAGADA); ANULADA is unchanged. It runs from payroll_run_entry_agrees, which returns first for an
-- annulled run that was never closed, so that run (no entry, no deductions) never reaches it.
CREATE OR REPLACE FUNCTION sale_payroll_deduction_agrees(p_tenant uuid, p_run uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r      record;
  d      record;
  lines  bigint;
BEGIN
  SELECT number, status INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = p_run;
  IF NOT FOUND THEN
    RETURN;
  END IF;
  SELECT count(*) AS n, count(*) FILTER (WHERE released_at IS NULL) AS live, coalesce(sum(amount), 0) AS total INTO d
    FROM public.sale_payroll_deduction WHERE tenant_id = p_tenant AND payroll_run_id = p_run;
  IF r.status NOT IN ('CERRADA', 'PAGADA', 'ANULADA') THEN
    IF d.n > 0 THEN
      RAISE EXCEPTION 'payroll_run %: a % run has no store deductions (BR-PRL-034)', r.number, r.status USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF r.status = 'ANULADA' AND d.live <> 0 THEN
    RAISE EXCEPTION 'payroll_run %: an annulled run releases its store deductions (BR-PRL-032, BR-PRL-034)', r.number USING ERRCODE = 'check_violation';
  END IF;
  IF r.status <> 'ANULADA' AND d.live <> d.n THEN
    RAISE EXCEPTION 'payroll_run %: a standing run''s store deductions are all live (BR-PRL-034)', r.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT coalesce(sum(amount), 0) INTO lines FROM public.payroll_run_line
   WHERE tenant_id = p_tenant AND run_id = p_run AND concept = 'DESCUENTO_TIENDA';
  IF d.total <> lines THEN
    RAISE EXCEPTION 'payroll_run %: its store deductions add up to % and its DESCUENTO_TIENDA lines to % (BR-PRL-034)', r.number, d.total, lines
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;
-- sale_payroll_deduction_row_check, restated whole from V20261213650100__sal_payroll_instalment_balances (its only text): a live
-- deduction belongs to a CERRADA or PAGADA run (it was APROBADA or PAGADA).
CREATE OR REPLACE FUNCTION sale_payroll_deduction_row_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  st  text;
BEGIN
  PERFORM public.sale_receipts_hold(NEW.tenant_id, NEW.sale_id);
  SELECT status INTO st FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.payroll_run_id;
  IF NEW.released_at IS NULL AND (st IS NULL OR st NOT IN ('CERRADA', 'PAGADA')) THEN
    RAISE EXCEPTION 'sale_payroll_deduction: a live deduction belongs to a closed run, not a % one (BR-PRL-034)', st USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.released_at IS NOT NULL AND st IS DISTINCT FROM 'ANULADA' THEN
    RAISE EXCEPTION 'sale_payroll_deduction: a deduction is released only with its run annulled (BR-PRL-032, BR-PRL-034)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

-- payroll_contribution_shares, restated whole from V20261213040000__prl_contribution_payment (its only text): a month owes for the CLOSED
-- runs (CERRADA or PAGADA), as it owed for the approved ones (BR-PRL-035, rev.).
CREATE OR REPLACE FUNCTION payroll_contribution_shares(p_tenant uuid, p_kind text, p_month date)
RETURNS TABLE (share text, branch_id uuid, cost_center_id uuid, business_line_id uuid, amount bigint)
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE WHEN l.concept = 'IGSS_LABORAL' THEN 'E' WHEN l.concept IN ('IGSS_PATRONAL', 'INTECAP') THEN 'P' ELSE 'I' END,
         l.branch_id, l.cost_centre_id, l.business_line_id, sum(l.amount)::bigint
    FROM public.payroll_run_line l
    JOIN public.payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id
    JOIN public.payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id
   WHERE l.tenant_id = p_tenant AND r.status IN ('CERRADA', 'PAGADA') AND p.period_month = p_month
     AND ((p_kind = 'IGSS' AND l.concept IN ('IGSS_LABORAL', 'IGSS_PATRONAL', 'INTECAP')) OR (p_kind = 'IRTRA' AND l.concept = 'IRTRA'))
   GROUP BY 1, 2, 3, 4
  HAVING sum(l.amount) <> 0
$$;

-- payroll_contribution_guard, restated whole from V20261213040000__prl_contribution_payment (its only text): the same statuses.
CREATE OR REPLACE FUNCTION payroll_contribution_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  owed   bigint;
  latest date;
  active boolean;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PAGADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'payroll_contribution_payment %: inserted PAGADO at version 1 (BR-PRL-035)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    -- The month's periods, held FOR NO KEY UPDATE (the service already holds it, so no upgrade): a run's approval or void, which holds its
    -- period at least FOR SHARE, waits for this write, and this write waits for it, so each sees the other's committed state.
    PERFORM 1 FROM public.payroll_period WHERE tenant_id = NEW.tenant_id AND period_month = NEW.period_month ORDER BY id FOR NO KEY UPDATE;
    SELECT coalesce(sum(s.amount), 0) INTO owed FROM public.payroll_contribution_shares(NEW.tenant_id, NEW.kind, NEW.period_month) s;
    IF owed <= 0 OR NEW.amount <> owed THEN
      RAISE EXCEPTION 'payroll_contribution_payment %: the amount is what the month''s closed runs owe of the kind, above 0 (BR-PRL-035)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT max(r.period_end) INTO latest
      FROM public.payroll_run r JOIN public.payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id
     WHERE r.tenant_id = NEW.tenant_id AND p.period_month = NEW.period_month AND r.status IN ('CERRADA', 'PAGADA');
    IF NEW.payment_date < latest THEN
      RAISE EXCEPTION 'payroll_contribution_payment %: dated on or after the last period end of the month''s runs (BR-PRL-035)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT b.active INTO active FROM public.bank_account b WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id FOR SHARE;
    IF active IS DISTINCT FROM true THEN
      RAISE EXCEPTION 'payroll_contribution_payment %: paid from an active bank account (BR-TRE-008)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.number <> OLD.number OR NEW.kind <> OLD.kind
     OR NEW.period_month <> OLD.period_month OR NEW.bank_account_id <> OLD.bank_account_id OR NEW.payment_date <> OLD.payment_date
     OR NEW.amount <> OLD.amount OR NEW.entry_id <> OLD.entry_id
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_contribution_payment %: its number, kind, month, account, date, amount, entry and recorder never change', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_contribution_payment %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'PAGADO' OR NEW.status <> 'ANULADO' THEN
    RAISE EXCEPTION 'payroll_contribution_payment %: its only change is the void, PAGADO to ANULADO (UC-PRL-032)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded a payment cannot void it, the owner role included.
  IF NEW.voided_by IS NOT DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_contribution_payment %: whoever recorded a payment cannot void it (BR-APR-007)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- payroll_run_contribution_tg, restated from V20261213040000__prl_contribution_payment: a run's contributions enter the month at its close
-- (APROBADA to CERRADA) and leave it when a closed run is voided; a run voided before its close carried nothing, so it is no longer held.
DROP TRIGGER payroll_run_contribution_tg ON payroll_run;
-- Named to fire before payroll_run_guard_tg (alphabetical order): the period is read FOR SHARE first, as the guard does.
CREATE TRIGGER payroll_run_contribution_tg BEFORE UPDATE OF status ON payroll_run
  FOR EACH ROW WHEN ((OLD.status = 'APROBADA' AND NEW.status = 'CERRADA') OR (OLD.status = 'CERRADA' AND NEW.status = 'ANULADA'))
  EXECUTE FUNCTION payroll_run_contribution_guard();

-- payroll_run_benefit_agrees, restated whole from V20261213030000__prl_benefit_runs (its only text): the live statuses are BORRADOR,
-- EN_REVISION, VALIDADA, APROBADA, CERRADA and PAGADA (EN_APROBACION is gone).
CREATE OR REPLACE FUNCTION payroll_run_benefit_agrees(p_tenant uuid, p_run uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
BEGIN
  SELECT * INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = p_run;
  IF NOT FOUND OR r.kind NOT IN ('AGUINALDO', 'BONO14') THEN
    RETURN;
  END IF;
  IF r.status NOT IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA') THEN
    -- A first half that is no longer live (voided or discarded) leaves no live second half paying an employee without a live first half.
    IF r.aguinaldo_part = 'FIRST_HALF' AND EXISTS (
         SELECT 1 FROM public.payroll_run_line l2
           JOIN public.payroll_run r2 ON r2.tenant_id = l2.tenant_id AND r2.id = l2.run_id AND r2.kind = 'AGUINALDO'
                                      AND r2.aguinaldo_part = 'SECOND_HALF'
                                      AND r2.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA')
                                      AND extract(year FROM r2.period_end) = extract(year FROM r.period_end)
          WHERE l2.tenant_id = r.tenant_id AND l2.concept = 'AGUINALDO_PAGO'
            AND l2.payroll_employee_id IN (SELECT payroll_employee_id FROM public.payroll_run_line
                                            WHERE tenant_id = r.tenant_id AND run_id = r.id AND concept = 'AGUINALDO_PAGO')
            AND NOT EXISTS (
                  SELECT 1 FROM public.payroll_run_line l3
                    JOIN public.payroll_run r3 ON r3.tenant_id = l3.tenant_id AND r3.id = l3.run_id AND r3.kind = 'AGUINALDO'
                                               AND r3.aguinaldo_part = 'FIRST_HALF'
                                               AND r3.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA')
                                               AND extract(year FROM r3.period_end) = extract(year FROM r.period_end)
                   WHERE l3.tenant_id = r.tenant_id AND l3.payroll_employee_id = l2.payroll_employee_id
                     AND l3.concept = 'AGUINALDO_PAGO')) THEN
      RAISE EXCEPTION 'payroll_run %: the first half of an aguinaldo stays while a second half of the same year follows it (BR-PRL-036)',
        r.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF EXISTS (
       SELECT 1 FROM public.payroll_run_line l
         JOIN public.payroll_run_line l2 ON l2.tenant_id = l.tenant_id AND l2.payroll_employee_id = l.payroll_employee_id
                                         AND l2.run_id <> l.run_id AND l2.concept IN ('AGUINALDO_PAGO', 'BONO14_PAGO')
         JOIN public.payroll_run r2 ON r2.tenant_id = l2.tenant_id AND r2.id = l2.run_id AND r2.kind = r.kind
                                    AND r2.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA')
                                    AND extract(year FROM r2.period_end) = extract(year FROM r.period_end)
        WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.concept IN ('AGUINALDO_PAGO', 'BONO14_PAGO')
          AND coalesce(r.aguinaldo_part, '-') || '/' || coalesce(r2.aguinaldo_part, '-')
              NOT IN ('FIRST_HALF/SECOND_HALF', 'SECOND_HALF/FIRST_HALF')) THEN
    RAISE EXCEPTION 'payroll_run %: an employee is paid once a year in a % run, but for the two halves (BR-PRL-036)', r.number, r.kind
      USING ERRCODE = 'check_violation';
  END IF;
  IF r.aguinaldo_part = 'SECOND_HALF' AND EXISTS (
       SELECT 1 FROM (SELECT DISTINCT payroll_employee_id FROM public.payroll_run_line
                       WHERE tenant_id = r.tenant_id AND run_id = r.id) e
        WHERE NOT EXISTS (
                SELECT 1 FROM public.payroll_run_line l2
                  JOIN public.payroll_run r2 ON r2.tenant_id = l2.tenant_id AND r2.id = l2.run_id
                 WHERE l2.tenant_id = r.tenant_id AND l2.payroll_employee_id = e.payroll_employee_id AND l2.concept = 'AGUINALDO_PAGO'
                   AND r2.kind = 'AGUINALDO' AND r2.aguinaldo_part = 'FIRST_HALF'
                   AND r2.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA')
                   AND extract(year FROM r2.period_end) = extract(year FROM r.period_end))) THEN
    RAISE EXCEPTION 'payroll_run %: the second half of an aguinaldo follows a first half of the same year (BR-PRL-036)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;
