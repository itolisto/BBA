-- The fortnight advance and its monthly settlement (slice P2 of track T-PRL, 2026-12-14). Owning module: payroll (package prl).
-- Implements: BR-PRL-021 (rev., R-44: a MENSUAL_ANTICIPO file is advanced in Q1 and settled in MES, less the advance paid; the settlement waits
-- until the month's advance is PAGADA; a month with no live advance settles whole), BR-PRL-026 (rev.: the advance netted is a deduction),
-- BR-PRL-031 (rev.: the advance has no run entry, its EG is its payment's), BR-PRL-033 (an APROBADA advance is paid; its void is refused while
-- a live settlement nets it), BR-PRL-030/040 (the advance follows P1's flow without CERRADA), BR-COA-007 (rev.: the advance role, seed 070).
-- UC-PRL-003, 006, 017 (rev.), 026, 029, 047, 049, 050. Source: docs/decisions/lists/v270/T-PRL.md, P2; user decision D-1 (the advance role names
-- the new provisional account 112040113, seeds/070_demo_system_accounts.sql).
-- After V20261214510100 (P1), whose text of every object restated here is the starting point. The registration migration of the
-- orchestrator (V20261214000000) already admits the roles PAYROLL_ADVANCES, PAYROLL_COMMISSIONS, EMPLOYEE_LOANS and
-- ASSOCIATION_FEES_PAYABLE; nothing of the ledger's, the approval's or the bank reference's checks is restated here.
--
-- The file. `payroll_employee.frequency` gains MENSUAL_ANTICIPO, allowed only with the scheme SALARIO_FIJO (`payroll_employee_advance_ck`; the
-- file's guard ties no frequency to a scheme and stays as built, R-44). `payroll_settings.default_frequency` and the four `*_bp` rates are not
-- touched: the rates stay in the table, unread, and are dropped when a-71 is answered.
--
-- The run. `kind` gains ANTICIPO and `frequency` MENSUAL_ANTICIPO. An ANTICIPO run (frequency always MENSUAL_ANTICIPO) sits on a Q1 period;
-- a MENSUAL_ANTICIPO settlement is an ORDINARIA run on a MES period (`payroll_run_advance_ck`; the guard's MES-to-MENSUAL tie now reads MES as
-- MENSUAL or MENSUAL_ANTICIPO). `payroll_run_live_uq` covers ORDINARIA and ANTICIPO (one live advance per Q1 period, as one live ordinary run
-- per period and frequency). An ANTICIPO reads no novelty, so it needs no VALIDADO period and carries no validation stamp: `validated_by` and
-- `validated_at` become nullable and are null exactly for an ANTICIPO (`payroll_run_validated_ck`); the guard skips every period-validation
-- clause for it, and `payroll_period_reopen_guard` no longer counts it as a run that holds the period shut. An ANTICIPO follows P1's flow
-- BORRADOR, EN_REVISION, VALIDADA, APROBADA, PAGADA without CERRADA: it has no closer (`closed_by` and `closed_at` stay null), no run entry
-- (`payroll_run_entry_ck`, `payroll_run_entry_agrees`: its EG is its payment's), no store deduction (the sales guard already takes ORDINARIA
-- only) and no contribution (the month's contribution trigger fires on a close only). The payer bar of the payment therefore reads the
-- preparer, reviewer and approver only (the closer is null). An APROBADA advance is paid (APROBADA to PAGADA) and its payment's void returns
-- it to APROBADA (BR-PRL-033), never to CERRADA; its void (APROBADA to ANULADA) keeps P1's clauses.
--
-- Its advance. A settlement names the advance it nets in `payroll_run.advance_run_id` (set at insert, never changed; null for any other run):
-- the month's one live ANTICIPO, in the Q1 period of the same `period_month`. `payroll_run_advance_tie`, called by the run's guard at insert,
-- on a recomputation of the draft and on its submission, takes that ANTICIPO FOR SHARE (the lock order of a settlement: its period FOR SHARE,
-- which the guard takes first, then the month's ANTICIPO) and demands: a live advance that is not PAGADA refuses the settlement (BR-PRL-021:
-- "waits until the advance is PAGADA"); a PAGADA one must be the one named; with none live the settlement names none and settles whole. So a
-- live settlement always names a PAGADA advance. The advance's side: the payment's void (PAGADA to APROBADA of an ANTICIPO) is refused while a
-- live settlement (any status BORRADOR..PAGADA) nets it, the settlement's rows read FOR SHARE after P1's order (the payment, the run, its
-- period); and an ANTICIPO cannot be prepared while a live settlement of its month exists (the month would be settled whole already). The
-- first lock order has one cycle PostgreSQL resolves by aborting one side: a settlement recomputed or submitted (it holds its own row) while
-- the advance's payment is voided (it holds the advance's row); neither side commits a wrong state. Two gaps stay, as P1's note on benefit
-- runs: a settlement and an advance of the same month prepared at the same instant, and the MES period created by the settlement's own
-- transaction, are not serialised, because the other's insert is not yet visible; the application's own checks refuse the second.
-- `payroll_run_advance_live_uq (tenant_id, advance_run_id) WHERE advance_run_id IS NOT NULL AND live` serves the foreign key, the advance's
-- void lookup and the rule that two live settlements never net one advance.
--
-- The lines. `payroll_run_line.concept` gains ANTICIPO (the earning of an advance run, one per employee) and ANTICIPO_APLICADO (a positive
-- deduction of the settlement, inside `deductions`, so net = gross - deductions holds and gross, the IGSS and ISR bases and the salary book are
-- untouched; one per employee, equal to that employee's ANTICIPO line of the advance). `payroll_run_line_sign_ck` is unchanged. P3 restates the
-- concept check after this one. The concept check keeps DESCUENTO_TIENDA (T-AR's slice A3 removes it, not this). `payroll_run_totals_agree`
-- is restated: an ANTICIPO run holds ANTICIPO lines only; ANTICIPO counts in gross and ANTICIPO_APLICADO in deductions; the settlement's
-- ANTICIPO_APLICADO lines are the netted advance's ANTICIPO lines one by one, each of the advance netted in full.
-- `payroll_run_line_advance_uq (tenant_id, payroll_employee_id, run_id, concept) WHERE concept IN (ANTICIPO, ANTICIPO_APLICADO)`: one each
-- per employee and run; the settlement's proof joins the two runs by employee.
--
-- The payment. The payment guard takes a CERRADA run, or an APROBADA run of kind ANTICIPO. An advance is paid by transfer whole
-- (`transfer_amount = amount`, no cheque: the guard of the cheques refuses one, the agreement asks none) so its EG credits the bank in one line;
-- every employee of an advance needs verified bank details, whatever the method of the file (the advance has no cheque to settle it by).
-- The payment's entry check keeps the shape of P1's (credit lines on the bank, debits per line and centre; the debit account is the
-- run's role account, which the code resolves, as it resolves SALARIES_PAYABLE: no proof names the account, since a role may be remapped
-- later), with the net per line and centre now counting ANTICIPO as an earning and ANTICIPO_APLICADO as a deduction (also in the cheques'
-- agreement, so a cheque employee's cheque is his net of the advance).
--
-- Unchanged on purpose: payroll_run_contribution_tg (an ANTICIPO never closes), the sales guards of the store deduction, payroll_contribution_*
-- (an ANTICIPO carries no IGSS or IRTRA line), payroll_run_benefit_agrees (benefit kinds only), payroll_run_payment_agrees (PAGADA exactly while
-- one live payment stands, whatever the kind), journal_entry_payroll_payment_check, the stamps' checks `payroll_run_status_ck`,
-- `payroll_run_round_ck`, `payroll_run_approved_ck` and `payroll_run_reviewed_ck`, and every check the registration migration restated.

-- ---- the file's frequency ------------------------------------------------------------------------------------------------------------

ALTER TABLE payroll_employee DROP CONSTRAINT payroll_employee_frequency_ck;
ALTER TABLE payroll_employee ADD CONSTRAINT payroll_employee_frequency_ck
  CHECK (frequency IN ('QUINCENAL', 'MENSUAL', 'MENSUAL_ANTICIPO')) NOT VALID;
ALTER TABLE payroll_employee VALIDATE CONSTRAINT payroll_employee_frequency_ck;
ALTER TABLE payroll_employee ADD CONSTRAINT payroll_employee_advance_ck
  CHECK (frequency <> 'MENSUAL_ANTICIPO' OR scheme = 'SALARIO_FIJO') NOT VALID;
ALTER TABLE payroll_employee VALIDATE CONSTRAINT payroll_employee_advance_ck;

-- ---- the run's columns and checks ---------------------------------------------------------------------------------------------------

ALTER TABLE payroll_run DROP CONSTRAINT payroll_run_kind_ck;
ALTER TABLE payroll_run DROP CONSTRAINT payroll_run_frequency_ck;
ALTER TABLE payroll_run DROP CONSTRAINT payroll_run_entry_ck;
ALTER TABLE payroll_run DROP CONSTRAINT payroll_run_closed_ck;
DROP INDEX payroll_run_live_uq;

-- An advance reads no novelty: it has no validation stamp (null exactly for an ANTICIPO).
ALTER TABLE payroll_run ALTER COLUMN validated_by DROP NOT NULL;
ALTER TABLE payroll_run ALTER COLUMN validated_at DROP NOT NULL;
-- The advance a settlement nets (null for every other run).
ALTER TABLE payroll_run ADD COLUMN advance_run_id uuid;

ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_kind_ck
  CHECK (kind IN ('ORDINARIA', 'COMPLEMENTARIA', 'AGUINALDO', 'BONO14', 'ANTICIPO')) NOT VALID;
ALTER TABLE payroll_run VALIDATE CONSTRAINT payroll_run_kind_ck;
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_frequency_ck
  CHECK (frequency IN ('QUINCENAL', 'MENSUAL', 'MENSUAL_ANTICIPO')) NOT VALID;
ALTER TABLE payroll_run VALIDATE CONSTRAINT payroll_run_frequency_ck;
-- The entry exists from CERRADA on, and an annulled run has one only if it was closed (closed_by is set exactly then); an ANTICIPO never has one.
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_entry_ck
  CHECK (CASE WHEN kind = 'ANTICIPO' THEN entry_id IS NULL
              ELSE (status IN ('CERRADA', 'PAGADA') OR (status = 'ANULADA' AND closed_by IS NOT NULL)) = (entry_id IS NOT NULL) END) NOT VALID;
ALTER TABLE payroll_run VALIDATE CONSTRAINT payroll_run_entry_ck;
-- The closer: a closed run has one, and an ANTICIPO never does.
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_closed_ck
  CHECK ((closed_by IS NULL) = (closed_at IS NULL)
         AND ((status IN ('CERRADA', 'PAGADA') AND kind <> 'ANTICIPO') <= (closed_by IS NOT NULL))
         AND (closed_by IS NULL OR (kind <> 'ANTICIPO' AND status IN ('CERRADA', 'PAGADA', 'ANULADA')))) NOT VALID;
ALTER TABLE payroll_run VALIDATE CONSTRAINT payroll_run_closed_ck;
-- Defence in depth beside the guard's refusal of the close and the entry's and closer's checks above: an advance is never CERRADA.
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_advance_open_ck CHECK (kind <> 'ANTICIPO' OR status <> 'CERRADA') NOT VALID;
ALTER TABLE payroll_run VALIDATE CONSTRAINT payroll_run_advance_open_ck;
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_validated_ck
  CHECK ((validated_by IS NULL) = (validated_at IS NULL) AND (kind = 'ANTICIPO') = (validated_by IS NULL)) NOT VALID;
ALTER TABLE payroll_run VALIDATE CONSTRAINT payroll_run_validated_ck;
-- An advance is the run of the MENSUAL_ANTICIPO files; a settlement (which alone names an advance) is an ordinary run of them.
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_advance_ck
  CHECK ((kind <> 'ANTICIPO' OR frequency = 'MENSUAL_ANTICIPO')
         AND (advance_run_id IS NULL OR (kind = 'ORDINARIA' AND frequency = 'MENSUAL_ANTICIPO'))) NOT VALID;
ALTER TABLE payroll_run VALIDATE CONSTRAINT payroll_run_advance_ck;
ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_advance_fk
  FOREIGN KEY (tenant_id, advance_run_id) REFERENCES payroll_run (tenant_id, id);

-- One live ordinary run per period and frequency, and one live advance per period (BR-PRL-030; a discarded or voided one is not live).
CREATE UNIQUE INDEX payroll_run_live_uq ON payroll_run (tenant_id, period_id, frequency)
  WHERE kind IN ('ORDINARIA', 'ANTICIPO') AND status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA');
CREATE UNIQUE INDEX payroll_run_advance_live_uq ON payroll_run (tenant_id, advance_run_id)
  WHERE advance_run_id IS NOT NULL AND status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA');

-- The whole foreign key's index, not only the live one above: the cascade of the key's own checks (a delete or a key change of an advance,
-- the lookups of a voided or discarded settlement that still names it) reads every row that names an advance, whatever its status.
CREATE INDEX payroll_run_advance_ref_idx ON payroll_run (tenant_id, advance_run_id) WHERE advance_run_id IS NOT NULL;

GRANT INSERT (advance_run_id) ON payroll_run TO bba_app;

-- ---- the lines -------------------------------------------------------------------------------------------------------------------------

-- The concept check, restated whole from V20261212040000__prl_payroll_run (its only text; DESCUENTO_TIENDA kept), with the advance's two.
ALTER TABLE payroll_run_line DROP CONSTRAINT payroll_run_line_concept_ck;
ALTER TABLE payroll_run_line ADD CONSTRAINT payroll_run_line_concept_ck CHECK (concept IN (
  'SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION', 'BONIFICACION',
  'IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA', 'IGSS_PATRONAL', 'INTECAP', 'IRTRA',
  'PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE', 'PROVISION_VACATION',
  'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO', 'ANTICIPO_APLICADO')) NOT VALID;
ALTER TABLE payroll_run_line VALIDATE CONSTRAINT payroll_run_line_concept_ck;

CREATE UNIQUE INDEX payroll_run_line_advance_uq ON payroll_run_line (tenant_id, payroll_employee_id, run_id, concept)
  WHERE concept IN ('ANTICIPO', 'ANTICIPO_APLICADO');

-- ---- the settlement's tie to its advance --------------------------------------------------------------------------------------------

-- Called by payroll_run_guard (below) with the row's own values and its period's month. A settlement is an ORDINARIA run of a MENSUAL_ANTICIPO
-- frequency; any other run names no advance (payroll_run_advance_ck).
CREATE FUNCTION payroll_run_advance_tie(p_tenant uuid, p_number text, p_kind text, p_frequency text, p_advance uuid, p_month date)
RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a  record;
BEGIN
  IF NOT (p_kind = 'ORDINARIA' AND p_frequency = 'MENSUAL_ANTICIPO') THEN
    RETURN;
  END IF;
  -- The month's one live advance, held FOR SHARE: a void of its payment (which takes it FOR NO KEY UPDATE) waits for this write, and this
  -- write waits for it.
  SELECT x.id, x.status INTO a
    FROM public.payroll_run x
    JOIN public.payroll_period xp ON xp.tenant_id = x.tenant_id AND xp.id = x.period_id
   WHERE x.tenant_id = p_tenant AND x.kind = 'ANTICIPO' AND xp.period_month = p_month
     AND x.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA')
   FOR SHARE OF x;
  IF NOT FOUND THEN
    IF p_advance IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: it nets an advance that is not live (BR-PRL-021)', p_number USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF a.status <> 'PAGADA' THEN
    RAISE EXCEPTION 'payroll_run %: the settlement waits until the month''s advance is paid (BR-PRL-021)', p_number
      USING ERRCODE = 'check_violation';
  END IF;
  IF p_advance IS DISTINCT FROM a.id THEN
    RAISE EXCEPTION 'payroll_run %: the settlement nets the month''s paid advance (BR-PRL-021)', p_number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

GRANT EXECUTE ON FUNCTION payroll_run_advance_tie(uuid, text, text, text, uuid, date) TO bba_app;

-- ---- the run's guard and its agreements --------------------------------------------------------------------------------------------

-- payroll_run_guard, restated whole from V20261212076000__prl_payroll_payment (the newest text; V20261212040000 is its first). Moves: the
-- submission now opens EN_REVISION (a two-step PAYROLL round) in place of EN_APROBACION; the review (EN_REVISION to VALIDADA, the round's
-- VALIDATE step), the approval (VALIDADA to APROBADA, the round APPROVED, which no longer posts) and the close (APROBADA to CERRADA, the
-- closer neither preparer nor approver, with the entry) are new; a return to BORRADOR leaves from EN_REVISION or VALIDADA with the round
-- REJECTED and the review cleared; a void leaves from APROBADA (no entry) or CERRADA (the entry stays, its closer is not the voider);
-- payment and its void move between CERRADA and PAGADA. Every clause of the earlier text is kept.
-- (This text is P1's, V20261214510100, with these moves of P2.) An ANTICIPO sits on a Q1 period and carries no validation stamp, so every
-- clause that reads its period's validation is skipped for it; it is never CERRADA, it is paid from APROBADA (APROBADA to PAGADA) and its
-- payment's void returns it to APROBADA, refused while a live settlement nets it; it cannot be prepared once a live settlement of its month
-- exists; a settlement is tied to its advance by payroll_run_advance_tie at insert, recomputation and submission; advance_run_id never changes.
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
      IF NEW.validated_by IS NOT NULL OR NEW.validated_at IS NOT NULL OR NEW.updated_by IS DISTINCT FROM NEW.prepared_by THEN
        RAISE EXCEPTION 'payroll_run %: an advance is recomputed by its preparer and carries no validation (BR-PRL-021)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF p.novelty_status <> 'VALIDADO' OR p.validated_by IS DISTINCT FROM NEW.validated_by OR p.validated_at IS DISTINCT FROM NEW.validated_at
       OR NEW.validated_by = NEW.prepared_by OR NEW.updated_by IS DISTINCT FROM NEW.prepared_by THEN
      RAISE EXCEPTION 'payroll_run %: recomputed by its preparer, on its period''s current validation (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.payroll_run_advance_tie(NEW.tenant_id, NEW.number, NEW.kind, NEW.frequency, NEW.advance_run_id, p.period_month);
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
    -- A settlement is submitted once the month's advance is paid and netted (BR-PRL-021).
    PERFORM public.payroll_run_advance_tie(NEW.tenant_id, NEW.number, NEW.kind, NEW.frequency, NEW.advance_run_id, p.period_month);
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
    IF NEW.kind = 'ANTICIPO' THEN
      RAISE EXCEPTION 'payroll_run %: an advance is never closed: it has no run entry (BR-PRL-031)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.kind <> 'ANTICIPO' AND (p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at) THEN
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
  ELSIF (OLD.status = 'CERRADA' AND NEW.status = 'PAGADA' AND NEW.kind <> 'ANTICIPO')
     OR (OLD.status = 'APROBADA' AND NEW.status = 'PAGADA' AND NEW.kind = 'ANTICIPO') THEN
    -- Slice 20e (BR-PRL-033): paid by its one live payment, of its whole net, recorded before this move (the payment's own guard read the
    -- run CERRADA, or APROBADA for an advance, and its figures, and its entry is proved at commit).
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a payment changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id
                    AND y.status = 'PAGADO' AND y.amount = NEW.net) THEN
      RAISE EXCEPTION 'payroll_run %: PAGADA only with its live payment of its whole net (BR-PRL-033)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF (OLD.status = 'PAGADA' AND NEW.status = 'CERRADA' AND NEW.kind <> 'ANTICIPO')
     OR (OLD.status = 'PAGADA' AND NEW.status = 'APROBADA' AND NEW.kind = 'ANTICIPO') THEN
    -- Slice 20e (UC-PRL-029): back to CERRADA (an advance: to APROBADA) only once its payment is voided, none live.
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a payment''s void changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id AND y.status = 'PAGADO')
       OR NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id
                       AND y.status = 'ANULADO') THEN
      RAISE EXCEPTION 'payroll_run %: back to CERRADA only with its payment voided (BR-PRL-033)', OLD.number
        USING ERRCODE = 'check_violation';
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
    END IF;
  ELSE
    RAISE EXCEPTION 'payroll_run %: % to % is not a transition of BR-PRL-030', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- payroll_period_reopen_guard, restated whole from V20261214510100__prl_run_flow_v270 (P1, its newest text): an advance reads no novelty, so
-- it does not hold its period's validation shut.
CREATE OR REPLACE FUNCTION payroll_period_reopen_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF OLD.novelty_status = 'VALIDADO' AND NEW.novelty_status = 'REABIERTO'
     AND EXISTS (SELECT 1 FROM public.payroll_run r
                  WHERE r.tenant_id = OLD.tenant_id AND r.period_id = OLD.id AND r.kind <> 'ANTICIPO'
                    AND r.status IN ('EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA')) THEN
    RAISE EXCEPTION 'payroll_period %: a period with a run past its draft is not reopened (BR-PRL-023)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- payroll_run_entry_agrees, restated whole from V20261214510100__prl_run_flow_v270 (P1, its newest text): an ANTICIPO never has a run entry
-- (its EG is its payment's), whatever its status; every other clause, and the 20f block, are P1's. T-AR A3 restates it after this.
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
  IF r.kind = 'ANTICIPO' THEN
    IF r.entry_id IS NOT NULL OR EXISTS (SELECT 1 FROM public.journal_entry e
                                          WHERE e.tenant_id = r.tenant_id AND e.document_type = 'PAYROLL_RUN' AND e.document_id = r.id) THEN
      RAISE EXCEPTION 'payroll_run %: an advance has no run entry, its entry is its payment''s (BR-PRL-031)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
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

-- payroll_payment_guard, restated whole from V20261214510100__prl_run_flow_v270 (P1, its newest text). Moves of P2: the run is CERRADA, or
-- APROBADA of kind ANTICIPO; an advance is paid whole by transfer (no cheque) and every one of its employees needs verified bank details; the
-- payer bar is P1's (the advance's closer is null, so it reads the preparer, reviewer and approver only).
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
  SELECT number, kind, status, net, period_end, prepared_by, reviewed_by, approved_by, closed_by INTO r FROM public.payroll_run
   WHERE tenant_id = NEW.tenant_id AND id = NEW.run_id FOR SHARE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment: its run does not exist' USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PAGADO' OR NEW.version <> 1
       OR NOT ((r.kind <> 'ANTICIPO' AND r.status = 'CERRADA') OR (r.kind = 'ANTICIPO' AND r.status = 'APROBADA')) THEN
      RAISE EXCEPTION 'payroll_payment of %: inserted PAGADO at version 1 on a CERRADA run, or an APROBADA advance (BR-PRL-033)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF r.kind = 'ANTICIPO' AND NEW.transfer_amount <> NEW.amount THEN
      RAISE EXCEPTION 'payroll_payment of %: an advance is paid whole by transfer (BR-PRL-033)', r.number USING ERRCODE = 'check_violation';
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
    -- An advance has no cheque: all its employees are paid by transfer.
    SELECT count(*) INTO bad
      FROM (SELECT DISTINCT l.payroll_employee_id FROM public.payroll_run_line l
             WHERE l.tenant_id = NEW.tenant_id AND l.run_id = NEW.run_id) f
      JOIN public.payroll_employee pe ON pe.tenant_id = NEW.tenant_id AND pe.id = f.payroll_employee_id
      JOIN public.employee e ON e.tenant_id = pe.tenant_id AND e.id = pe.employee_id
     WHERE (pe.payment_method = 'TRANSFERENCIA' OR r.kind = 'ANTICIPO') AND NOT e.bank_verified;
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

-- payroll_payment_cheque_guard, restated whole from V20261214510100__prl_run_flow_v270 (P1, its only text): the payment of an ANTICIPO takes
-- no cheque. A cheque is written with its payment (still PAGADO, of a run that has the employee, who is paid by cheque) and never changed.
CREATE OR REPLACE FUNCTION payroll_payment_cheque_guard() RETURNS trigger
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
  IF EXISTS (SELECT 1 FROM public.payroll_run x WHERE x.tenant_id = NEW.tenant_id AND x.id = y.run_id AND x.kind = 'ANTICIPO') THEN
    RAISE EXCEPTION 'payroll_payment_cheque: an advance is paid by transfer, with no cheque (BR-PRL-033)' USING ERRCODE = 'check_violation';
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

-- payroll_payment_cheques_agree, restated whole from V20261214510100__prl_run_flow_v270 (P1, its only text). The payment's split against its
-- cheques (BR-PRL-033), at commit, once per payment: amount = transfer_amount + the cheques; each cheque is its employee's net on the run
-- (the gross concepts, the advance included, less the worker's IGSS, the ISR, the store deductions and the advance netted, as the payment's
-- entry debits them); every employee of the run paid by cheque with a net has his cheque, except on an advance, which has none and takes
-- none. Run when a payment is inserted and when a cheque is.
CREATE OR REPLACE FUNCTION payroll_payment_cheques_agree(p_tenant uuid, p_payment uuid) RETURNS void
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
  SELECT number, kind INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = y.run_id;
  SELECT coalesce(sum(amount), 0) INTO cheques FROM public.payroll_payment_cheque WHERE tenant_id = p_tenant AND payment_id = p_payment;
  IF y.amount <> y.transfer_amount + cheques OR (r.kind = 'ANTICIPO' AND cheques <> 0) THEN
    RAISE EXCEPTION 'payroll_payment of %: its amount is the transfer plus its cheques, an advance having none (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       WITH emp_net AS MATERIALIZED (
          SELECT payroll_employee_id,
                 sum(CASE WHEN concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA', 'ANTICIPO_APLICADO') THEN -amount ELSE 0 END) AS net
            FROM public.payroll_run_line WHERE tenant_id = p_tenant AND run_id = y.run_id GROUP BY payroll_employee_id)
       SELECT 1 FROM public.payroll_payment_cheque c
        WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment
          AND NOT EXISTS (SELECT 1 FROM emp_net n WHERE n.payroll_employee_id = c.payroll_employee_id AND n.net = c.amount)
       UNION ALL
       SELECT 1 FROM emp_net n
         JOIN public.payroll_employee pe ON pe.tenant_id = p_tenant AND pe.id = n.payroll_employee_id
        WHERE pe.payment_method = 'CHEQUE' AND n.net <> 0 AND r.kind <> 'ANTICIPO'
          AND NOT EXISTS (SELECT 1 FROM public.payroll_payment_cheque c
                           WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment AND c.payroll_employee_id = n.payroll_employee_id)) THEN
    RAISE EXCEPTION 'payroll_payment of %: one cheque for each employee paid by cheque, of his net on the run (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- payroll_payment_agrees, restated whole from V20261214510100__prl_run_flow_v270 (P1, its newest text): the net per line and centre counts an
-- advance's ANTICIPO as an earning and the settlement's ANTICIPO_APLICADO as a deduction; an advance's payment is whole by transfer, so its
-- bank credit is the one line of the transfer total. Every other proof (the entry's own EG, the run's side) is P1's.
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
  SELECT number, kind, status, net INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = y.run_id;
  IF y.amount <> r.net OR (y.status = 'PAGADO' AND r.status <> 'PAGADA') OR (r.kind = 'ANTICIPO' AND y.transfer_amount <> y.amount) THEN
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
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA', 'ANTICIPO_APLICADO') THEN -amount ELSE 0 END) AS net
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

-- ---- the totals ----------------------------------------------------------------------------------------------------------------------

-- payroll_run_totals_agree, restated whole from V20261213030000__prl_benefit_runs (the newest text). Moves of P2: ANTICIPO counts in gross and
-- ANTICIPO_APLICADO in deductions; an ANTICIPO run holds ANTICIPO lines only and no other kind holds one; ANTICIPO_APLICADO belongs to the
-- ordinary run that names its advance, line by line the advance's ANTICIPO of the same employee, and every ANTICIPO of that advance is netted.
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
                                                         'VACACION', 'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO')), 0) AS gross,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA', 'ANTICIPO_APLICADO')), 0) AS deductions,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_PATRONAL', 'INTECAP', 'IRTRA')), 0) AS employer,
         coalesce(sum(amount) FILTER (WHERE concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE',
                                                         'PROVISION_VACATION')), 0) AS provisions,
         count(*) FILTER (WHERE NOT (CASE r.kind
                WHEN 'ORDINARIA' THEN concept NOT IN ('AJUSTE', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'ANTICIPO')
                WHEN 'ANTICIPO' THEN concept = 'ANTICIPO'
                WHEN 'COMPLEMENTARIA' THEN concept = 'AJUSTE'
                WHEN 'AGUINALDO' THEN concept IN ('AGUINALDO_PAGO', 'PROVISION_AGUINALDO')
                ELSE concept IN ('BONO14_PAGO', 'PROVISION_BONO14') END)) AS foreign_concepts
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
  -- The advance netted (BR-PRL-021, BR-PRL-026): each ANTICIPO_APLICADO of the settlement is its employee's ANTICIPO of the advance it names,
  -- and each ANTICIPO of that advance is netted in full. A run that names no advance holds none.
  IF EXISTS (
       SELECT 1 FROM public.payroll_run_line l
        WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.concept = 'ANTICIPO_APLICADO'
          AND NOT (r.advance_run_id IS NOT NULL AND EXISTS (
                SELECT 1 FROM public.payroll_run_line a
                 WHERE a.tenant_id = r.tenant_id AND a.run_id = r.advance_run_id AND a.payroll_employee_id = l.payroll_employee_id
                   AND a.concept = 'ANTICIPO' AND a.amount = l.amount)))
     OR (r.advance_run_id IS NOT NULL AND EXISTS (
           SELECT 1 FROM public.payroll_run_line a
            WHERE a.tenant_id = r.tenant_id AND a.run_id = r.advance_run_id AND a.concept = 'ANTICIPO'
              AND NOT EXISTS (SELECT 1 FROM public.payroll_run_line l
                               WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.payroll_employee_id = a.payroll_employee_id
                                 AND l.concept = 'ANTICIPO_APLICADO' AND l.amount = a.amount))) THEN
    RAISE EXCEPTION 'payroll_run %: its ANTICIPO_APLICADO lines are the advance it names, employee by employee and in full (BR-PRL-021, BR-PRL-026)',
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
END
$$;
