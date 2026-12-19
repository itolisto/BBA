-- Drafts, return for correction and close of pay changes, and the return of staff documents (slice HR-3 stage B of T-PRL-HR, V338 parity
-- build, 2026-12-19). Owning module: payroll (package prl). Implements: BR-PRL-042 (revised: a pay change may be a draft, returned for
-- correction or closed "No autorizada"; one open change per employee counting drafts and returned ones; the value in force at the proposal
-- is kept and checked again), BR-PRL-047 (revised: a staff document is returned for correction instead of rejected), BR-PRL-078 (drafts,
-- return, corrected request sent as one revision more on a new round, the previous revision kept), BR-PRL-079 (the note), HR-1's rule
-- (the absence adjustment's column). UC-PRL-051, 053, 054, 059 (revised), UC-PRL-120..123 (new).
-- Source: docs/decisions/lists/v338/T-PRL-HR.md, HR-3, "Entities"; docs/decisions/lists/v338/RECONCILE.md, sections 4 and 7. Provisional
-- stamp: re-stamped past main's latest at the final rebase (RECONCILE section 4, "Migration stamps"), after V20261219500000 (stage A).
-- Starting texts: `payroll_pay_change_guard`, `payroll_staff_document_guard` and the constraints restated here are those of
-- V20261214580000__prl_pay_changes (no later migration touches them); `payroll_request_revision_guard` is stage A's (V20261219500000).
-- Nothing of the approval's checks is restated: PAYROLL_CHANGE is a subject of one step already and several rounds of one subject are the
-- engine's (a request returned and sent again opens round 2, 3...).
--
-- The pay change (`payroll_pay_change`). Status gains BORRADOR (saved, no round), DEVUELTA (returned by Gerencia, its latest round REJECTED)
-- and DESCARTADA (a draft thrown away); RECHAZADO stays and is shown "No autorizada" (a close: the round REJECTED, final, nothing applied).
--   - `round_id` becomes nullable: null exactly while BORRADOR or DESCARTADA (`payroll_pay_change_round_ck`);
--   - `revision` (1 and up): goes up by one each time a draft is sent or a returned change is corrected and sent; the revision it leaves is
--     kept first in `payroll_request_revision` (kind PAY_CHANGE) and the guard demands that row;
--   - `previous_amount` (cents): the value in force before the applied date that the proposer saw (the salary, or the concept of the kind);
--     null for a kind with none (PRESTAMO, COTIZACION_INCENTIVO) and when nothing was in force. The approval compares it with the value in
--     force then (PRL_REQUEST_STALE). Existing PENDIENTE changes get it from the same read, below;
--   - `decision_note` (1 to 300): the optional comment of an authorisation (APROBADO only). The note of a return or a close stays in
--     `reject_reason`, which the guard ties to the reason of the round's REJECT step, as before (one column per meaning, no duplicate).
-- The one-open rule: `payroll_pay_change_pending_uq` (PENDIENTE only) becomes `payroll_pay_change_open_uq` (BORRADOR, PENDIENTE, DEVUELTA).
-- The guard is rebuilt on stage A's shape (the columns each move may change, the rest frozen):
--   INSERT:  BORRADOR (no round) or PENDIENTE (its first round, just submitted by its proposer), for an ACTIVO file, not before the hire;
--   BORRADOR -> BORRADOR     a save: the content (amount, principal, opt_in, effective_from, support, agreement, indicator, previous_amount);
--   BORRADOR | DEVUELTA -> PENDIENTE   sent: the content, revision + 1, a new OPEN round of the subject (its latest) opened by the proposer
--                            alone, the decision cleared, the revision it leaves kept, an ACTIVO file;
--   BORRADOR -> DESCARTADA   no OPEN round;
--   PENDIENTE -> APROBADO    its round APPROVED with the resolver's APPROVE step; the date may move later (a run passed BORRADOR);
--   PENDIENTE -> DEVUELTA | RECHAZADO   its latest round REJECTED with the resolver's REJECT step whose reason is `reject_reason`;
-- APROBADO, RECHAZADO and DESCARTADA never change again. The resolver is never the proposer (`payroll_pay_change_sod_ck`, also the engine's
-- bar, BR-APR-002; an administrator included). The date's rule of BR-PRL-042 (the 1st or the 16th) is the existing check.
--
-- The staff document (`payroll_staff_document`). Status gains DEVUELTA (returned for correction, by the resolver, with the reason in
-- `reject_reason`); `revision` as above (kind STAFF_DOCUMENT); `salary_adjustment` (cents, only for AUSENCIA_SIN_GOCE: the backed adjustment
-- of HR-1's rule, 0 to 1 000 000 00 cents here, HR-1 ties it to the salary in force). Only UPDATE is granted on it here (UC-PRL-123); HR-1 adds the INSERT
-- grant when UC-PRL-055's recording takes the field. RECHAZADO stays for the rows that have it, but a
-- pending document now becomes APROBADO or DEVUELTA only. There is no round: the recorder corrects a returned document and sends it again
-- (DEVUELTA -> PENDIENTE: date_from, date_to, days, reference, salary_adjustment, revision + 1, the resolution cleared, written by the
-- recorder, the revision it leaves kept); an absence kind is checked against the live documents of the file and kind (PENDIENTE, APROBADO,
-- DEVUELTA) at insert and again at the send, the document itself excepted. An insert of kind SUSPENSION is refused: V338 registers a
-- suspension with the run (HR-1's movements); the documents already of that kind stay readable and decidable.
--
-- `payroll_request_revision_guard` (stage A's) admits the kinds PAY_CHANGE and STAFF_DOCUMENT: the revision is the one the request is at now
-- and the request is a BORRADOR or DEVUELTA pay change, a DEVUELTA document; MOVEMENT is still refused (HR-1's).
--
-- Indexes, each for a named query of UseCase-PRL.md:
--   - `payroll_pay_change_open_uq (tenant_id, payroll_employee_id) WHERE status IN ('BORRADOR', 'PENDIENTE', 'DEVUELTA')`: the one open
--     change per employee (UC-PRL-051 E4), its lookup and the file's pending-change reads (a status = 'PENDIENTE' predicate implies it).
-- No other: the lists and the stale check read through `payroll_pay_change_file_idx` and `payroll_staff_document_file_idx`.
--
-- Grants: only the columns each move writes. Lock order: the change (or document) FOR UPDATE, its round (the engine), the file.

-- ---- the pay change ----------------------------------------------------------------------------------------------------------------

ALTER TABLE payroll_pay_change ALTER COLUMN round_id DROP NOT NULL;
ALTER TABLE payroll_pay_change
  ADD COLUMN revision        integer NOT NULL DEFAULT 1 CONSTRAINT payroll_pay_change_revision_ck CHECK (revision >= 1),
  ADD COLUMN previous_amount bigint,
  ADD COLUMN decision_note   text CONSTRAINT payroll_pay_change_note_ck
                               CHECK (btrim(decision_note) = decision_note AND char_length(decision_note) BETWEEN 1 AND 300
                                      AND decision_note !~ '[\x01-\x1f\x7f-\x9f]');

ALTER TABLE payroll_pay_change ADD CONSTRAINT payroll_pay_change_previous_ck
  CHECK (previous_amount IS NULL
         OR (previous_amount >= 0 AND kind IN ('SUELDO', 'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'CUOTA_ASOCIACION'))) NOT VALID;
ALTER TABLE payroll_pay_change VALIDATE CONSTRAINT payroll_pay_change_previous_ck;

ALTER TABLE payroll_pay_change DROP CONSTRAINT payroll_pay_change_status_ck;
ALTER TABLE payroll_pay_change ADD CONSTRAINT payroll_pay_change_status_ck
  CHECK (status IN ('BORRADOR', 'PENDIENTE', 'DEVUELTA', 'APROBADO', 'RECHAZADO', 'DESCARTADA')) NOT VALID;
ALTER TABLE payroll_pay_change VALIDATE CONSTRAINT payroll_pay_change_status_ck;

ALTER TABLE payroll_pay_change DROP CONSTRAINT payroll_pay_change_decision_ck;
ALTER TABLE payroll_pay_change ADD CONSTRAINT payroll_pay_change_decision_ck CHECK (
  (status IN ('BORRADOR', 'PENDIENTE', 'DESCARTADA')
     AND resolved_by IS NULL AND resolved_at IS NULL AND reject_reason IS NULL AND decision_note IS NULL)
  OR (status = 'APROBADO' AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL AND reject_reason IS NULL)
  OR (status IN ('DEVUELTA', 'RECHAZADO')
     AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL AND reject_reason IS NOT NULL AND decision_note IS NULL)) NOT VALID;
ALTER TABLE payroll_pay_change VALIDATE CONSTRAINT payroll_pay_change_decision_ck;

-- The round: none while a draft or once discarded, one afterwards.
ALTER TABLE payroll_pay_change ADD CONSTRAINT payroll_pay_change_round_ck
  CHECK ((status IN ('BORRADOR', 'DESCARTADA')) = (round_id IS NULL)) NOT VALID;
ALTER TABLE payroll_pay_change VALIDATE CONSTRAINT payroll_pay_change_round_ck;

-- UC-PRL-051 E4: one open change per employee; a draft and a returned change count.
DROP INDEX payroll_pay_change_pending_uq;
CREATE UNIQUE INDEX payroll_pay_change_open_uq ON payroll_pay_change (tenant_id, payroll_employee_id)
  WHERE status IN ('BORRADOR', 'PENDIENTE', 'DEVUELTA');

-- The value each pending change saw: the same read the application makes at a proposal (the row in force before the applied date). One
-- statement over rows the guard would refuse to touch and tables read under forced RLS with no tenant bound: the owner lifts FORCE on the
-- three tables and disables the guard by name for it, and restores both before the migration ends (db/CLAUDE.md, "A migration cannot list
-- the tenants"). The new guard below is created after, so the trigger is the old one while it is off.
ALTER TABLE payroll_pay_change NO FORCE ROW LEVEL SECURITY;
ALTER TABLE payroll_salary NO FORCE ROW LEVEL SECURITY;
ALTER TABLE payroll_pay_concept NO FORCE ROW LEVEL SECURITY;
ALTER TABLE payroll_pay_change DISABLE TRIGGER payroll_pay_change_guard_tg;
UPDATE payroll_pay_change c SET previous_amount =
  CASE WHEN c.kind = 'SUELDO' THEN
         (SELECT s.monthly_salary FROM payroll_salary s WHERE s.tenant_id = c.tenant_id AND s.payroll_employee_id = c.payroll_employee_id
             AND s.valid_from < c.effective_from ORDER BY s.valid_from DESC LIMIT 1)
       ELSE
         (SELECT k.amount FROM payroll_pay_concept k WHERE k.tenant_id = c.tenant_id AND k.payroll_employee_id = c.payroll_employee_id
             AND k.kind = c.kind AND k.valid_from < c.effective_from ORDER BY k.valid_from DESC LIMIT 1)
  END
 WHERE c.status = 'PENDIENTE' AND c.kind IN ('SUELDO', 'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'CUOTA_ASOCIACION');
ALTER TABLE payroll_pay_change ENABLE TRIGGER payroll_pay_change_guard_tg;
ALTER TABLE payroll_pay_concept FORCE ROW LEVEL SECURITY;
ALTER TABLE payroll_salary FORCE ROW LEVEL SECURITY;
ALTER TABLE payroll_pay_change FORCE ROW LEVEL SECURITY;

CREATE OR REPLACE FUNCTION payroll_pay_change_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f_status text;
  f_hire   date;
  r        record;
  latest   integer;
  own      text[] := ARRAY['updated_at', 'updated_by', 'version'];
  content  text[] := ARRAY['amount', 'principal', 'opt_in', 'effective_from', 'support', 'agreement', 'indicator', 'previous_amount'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    -- BR-PRL-042: a new change is a draft, or pending with its first round just submitted by its proposer, for an active file.
    SELECT f.status, f.hire_date INTO f_status, f_hire
      FROM public.payroll_employee f WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id FOR SHARE;
    IF f_status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'payroll_pay_change %: only an active file takes a change (BR-PRL-042)', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.effective_from < f_hire THEN
      RAISE EXCEPTION 'payroll_pay_change %: no change before the hire (BR-PRL-042)', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> 1 OR NEW.revision <> 1 THEN
      RAISE EXCEPTION 'payroll_pay_change %: a new change is at version 1 and revision 1', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'PENDIENTE' THEN
      SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
       WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id FOR SHARE;
      IF r.subject_type IS DISTINCT FROM 'PAYROLL_CHANGE' OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN'
         OR r.number <> 1
         OR EXISTS (SELECT 1 FROM public.approval_step
                     WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind <> 'SUBMIT')
         OR NOT EXISTS (SELECT 1 FROM public.approval_step
                         WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'SUBMIT'
                           AND actor_id = NEW.proposed_by) THEN
        RAISE EXCEPTION 'payroll_pay_change %: a new change is PENDIENTE with its first round, just submitted by its proposer (BR-PRL-042)',
          NEW.id USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NEW.status <> 'BORRADOR' THEN
      RAISE EXCEPTION 'payroll_pay_change %: a new change is a draft or pending (BR-PRL-078)', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF OLD.status IN ('APROBADO', 'RECHAZADO', 'DESCARTADA') THEN
    RAISE EXCEPTION 'payroll_pay_change %: a % change never changes (BR-PRL-042)', OLD.id, OLD.status USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_pay_change %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'BORRADOR' THEN
    own := own || content;
    IF NEW.revision <> OLD.revision THEN
      RAISE EXCEPTION 'payroll_pay_change %: a draft saved keeps its revision (BR-PRL-078)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.effective_from < (SELECT f.hire_date FROM public.payroll_employee f
                              WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id) THEN
      RAISE EXCEPTION 'payroll_pay_change %: no change before the hire (BR-PRL-042)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('BORRADOR', 'DEVUELTA') AND NEW.status = 'PENDIENTE' THEN
    -- Sent: a new revision on a new round of the subject, its latest, opened by the proposer alone.
    own := own || content || ARRAY['status', 'round_id', 'revision', 'reject_reason', 'resolved_by', 'resolved_at'];
    SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id FOR SHARE;
    SELECT max(number) INTO latest FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND subject_type = 'PAYROLL_CHANGE' AND subject_id = NEW.id;
    IF NEW.revision <> OLD.revision + 1 OR NEW.round_id IS NOT DISTINCT FROM OLD.round_id
       OR r.subject_type IS DISTINCT FROM 'PAYROLL_CHANGE' OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN'
       OR r.number IS DISTINCT FROM latest
       OR EXISTS (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind <> 'SUBMIT')
       OR NOT EXISTS (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id
                         AND kind = 'SUBMIT' AND actor_id = NEW.proposed_by) THEN
      RAISE EXCEPTION 'payroll_pay_change %: sent as the next revision on a new open round of its own, by its proposer (BR-PRL-078)',
        OLD.id USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.payroll_request_revision
                    WHERE tenant_id = NEW.tenant_id AND subject_kind = 'PAY_CHANGE' AND subject_id = NEW.id AND revision = OLD.revision) THEN
      RAISE EXCEPTION 'payroll_pay_change %: the revision it leaves is kept first (BR-PRL-078)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    SELECT f.status, f.hire_date INTO f_status, f_hire
      FROM public.payroll_employee f WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id FOR SHARE;
    IF f_status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'payroll_pay_change %: only an active file takes a change (BR-PRL-042)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.effective_from < f_hire THEN
      RAISE EXCEPTION 'payroll_pay_change %: no change before the hire (BR-PRL-042)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'DESCARTADA' THEN
    own := own || ARRAY['status'];
    IF EXISTS (SELECT 1 FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND subject_type = 'PAYROLL_CHANGE'
                  AND subject_id = NEW.id AND status = 'OPEN') THEN
      RAISE EXCEPTION 'payroll_pay_change %: a discarded draft has no open round', OLD.id USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'APROBADO' THEN
    -- The date applied may move later at approval (a run passed BORRADOR since the proposal, BR-PRL-042), never earlier.
    own := own || ARRAY['status', 'resolved_by', 'resolved_at', 'effective_from', 'decision_note'];
    IF NEW.effective_from < OLD.effective_from THEN
      RAISE EXCEPTION 'payroll_pay_change %: the date moves later and only with the approval (BR-PRL-042)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND id = OLD.round_id FOR SHARE;
    -- The round approved by the resolver, who is not the proposer (the CHECK also bars it).
    IF r.subject_type IS DISTINCT FROM 'PAYROLL_CHANGE' OR r.subject_id IS DISTINCT FROM OLD.id OR r.status IS DISTINCT FROM 'APPROVED'
       OR NEW.updated_by IS DISTINCT FROM NEW.resolved_by OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = OLD.round_id AND kind = 'APPROVE'
            AND actor_id IS NOT DISTINCT FROM NEW.resolved_by) THEN
      RAISE EXCEPTION 'payroll_pay_change %: APROBADO only with its round approved by the resolver, who did not propose it (BR-PRL-042)',
        OLD.id USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status IN ('DEVUELTA', 'RECHAZADO') THEN
    own := own || ARRAY['status', 'resolved_by', 'resolved_at', 'reject_reason'];
    SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND id = OLD.round_id FOR SHARE;
    SELECT max(number) INTO latest FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND subject_type = 'PAYROLL_CHANGE' AND subject_id = NEW.id;
    IF r.subject_type IS DISTINCT FROM 'PAYROLL_CHANGE' OR r.subject_id IS DISTINCT FROM OLD.id OR r.status IS DISTINCT FROM 'REJECTED'
       OR r.number IS DISTINCT FROM latest OR NEW.updated_by IS DISTINCT FROM NEW.resolved_by OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = OLD.round_id AND kind = 'REJECT'
            AND actor_id IS NOT DISTINCT FROM NEW.resolved_by AND reason = NEW.reject_reason) THEN
      RAISE EXCEPTION 'payroll_pay_change %: % only with its latest round rejected by the resolver, with the same reason (BR-PRL-078)',
        OLD.id, NEW.status USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'payroll_pay_change %: % cannot go % (BR-PRL-078)', OLD.id, OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;

  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'payroll_pay_change %: the move % -> % touches a column it may not (BR-PRL-078)', OLD.id, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- the staff document ------------------------------------------------------------------------------------------------------------

ALTER TABLE payroll_staff_document
  ADD COLUMN revision          integer NOT NULL DEFAULT 1 CONSTRAINT payroll_staff_document_revision_ck CHECK (revision >= 1),
  ADD COLUMN salary_adjustment bigint;

ALTER TABLE payroll_staff_document ADD CONSTRAINT payroll_staff_document_adjustment_ck
  CHECK (salary_adjustment IS NULL OR (kind = 'AUSENCIA_SIN_GOCE' AND salary_adjustment BETWEEN 0 AND 100000000)) NOT VALID;
ALTER TABLE payroll_staff_document VALIDATE CONSTRAINT payroll_staff_document_adjustment_ck;

ALTER TABLE payroll_staff_document DROP CONSTRAINT payroll_staff_document_status_ck;
ALTER TABLE payroll_staff_document ADD CONSTRAINT payroll_staff_document_status_ck
  CHECK (status IN ('PENDIENTE', 'DEVUELTA', 'APROBADO', 'RECHAZADO')) NOT VALID;
ALTER TABLE payroll_staff_document VALIDATE CONSTRAINT payroll_staff_document_status_ck;

ALTER TABLE payroll_staff_document DROP CONSTRAINT payroll_staff_document_decision_ck;
ALTER TABLE payroll_staff_document ADD CONSTRAINT payroll_staff_document_decision_ck CHECK (
  (status = 'PENDIENTE' AND resolved_by IS NULL AND resolved_at IS NULL AND reject_reason IS NULL)
  OR (status = 'APROBADO' AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL AND reject_reason IS NULL)
  OR (status IN ('DEVUELTA', 'RECHAZADO') AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL AND reject_reason IS NOT NULL)) NOT VALID;
ALTER TABLE payroll_staff_document VALIDATE CONSTRAINT payroll_staff_document_decision_ck;

CREATE OR REPLACE FUNCTION payroll_staff_document_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f_status text;
  own      text[] := ARRAY['updated_at', 'updated_by', 'version'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    SELECT f.status INTO f_status FROM public.payroll_employee f
     WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id FOR SHARE;
    IF f_status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'payroll_staff_document %: only an active file takes a document (BR-PRL-047)', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    -- V338 HR-3: a suspension is registered with the run (HR-1's movements), no longer recorded as a document (BR-PRL-047).
    IF NEW.kind = 'SUSPENSION' THEN
      RAISE EXCEPTION 'payroll_staff_document %: a suspension is no longer recorded as a document (BR-PRL-047)', NEW.id
        USING ERRCODE = 'check_violation';
    END IF;
    -- UC-PRL-056: an absence kind does not overlap another live (PENDIENTE, DEVUELTA or APROBADO) document of the same file and kind.
    IF NEW.kind IN ('AUSENCIA_SIN_GOCE', 'SUSPENSION') AND NEW.status = 'PENDIENTE' AND EXISTS (
         SELECT 1 FROM public.payroll_staff_document d
          WHERE d.tenant_id = NEW.tenant_id AND d.payroll_employee_id = NEW.payroll_employee_id AND d.kind = NEW.kind
            AND d.status IN ('PENDIENTE', 'DEVUELTA', 'APROBADO') AND d.date_from <= NEW.date_to AND d.date_to >= NEW.date_from) THEN
      RAISE EXCEPTION 'payroll_staff_document %: an absence kind does not overlap a live document of the same file and kind (BR-PRL-047)', NEW.id
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR NEW.revision <> 1 OR NEW.created_by IS DISTINCT FROM NEW.recorded_by THEN
      RAISE EXCEPTION 'payroll_staff_document %: a new document is PENDIENTE at version 1, recorded by its creator (BR-PRL-047)', NEW.id
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_staff_document %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'PENDIENTE' AND NEW.status IN ('APROBADO', 'DEVUELTA') THEN
    own := own || ARRAY['status', 'resolved_by', 'resolved_at', 'reject_reason'];
    IF NEW.updated_by IS DISTINCT FROM NEW.resolved_by THEN
      RAISE EXCEPTION 'payroll_staff_document %: a pending document is resolved once, by its resolver (BR-PRL-047)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'DEVUELTA' AND NEW.status = 'PENDIENTE' THEN
    -- Corrected and sent again by its recorder: one revision more, the one it leaves kept first, the resolution cleared.
    own := own || ARRAY['date_from', 'date_to', 'days', 'reference', 'salary_adjustment', 'status', 'revision', 'resolved_by', 'resolved_at',
                        'reject_reason'];
    IF NEW.revision <> OLD.revision + 1 OR NEW.updated_by IS DISTINCT FROM OLD.recorded_by THEN
      RAISE EXCEPTION 'payroll_staff_document %: sent as the next revision, by its recorder (BR-PRL-078)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.payroll_request_revision
                    WHERE tenant_id = NEW.tenant_id AND subject_kind = 'STAFF_DOCUMENT' AND subject_id = NEW.id AND revision = OLD.revision) THEN
      RAISE EXCEPTION 'payroll_staff_document %: the revision it leaves is kept first (BR-PRL-078)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    SELECT f.status INTO f_status FROM public.payroll_employee f
     WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id FOR SHARE;
    IF f_status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'payroll_staff_document %: only an active file takes a document (BR-PRL-047)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.kind IN ('AUSENCIA_SIN_GOCE', 'SUSPENSION') AND EXISTS (
         SELECT 1 FROM public.payroll_staff_document d
          WHERE d.tenant_id = NEW.tenant_id AND d.payroll_employee_id = NEW.payroll_employee_id AND d.kind = NEW.kind AND d.id <> NEW.id
            AND d.status IN ('PENDIENTE', 'DEVUELTA', 'APROBADO') AND d.date_from <= NEW.date_to AND d.date_to >= NEW.date_from) THEN
      RAISE EXCEPTION 'payroll_staff_document %: an absence kind does not overlap a live document of the same file and kind (BR-PRL-047)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'payroll_staff_document %: % cannot go % (BR-PRL-047)', OLD.id, OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;

  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'payroll_staff_document %: the move % -> % touches a column it may not (BR-PRL-047)', OLD.id, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- the revisions -----------------------------------------------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION payroll_request_revision_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'payroll_request_revision: a revision is never changed (BR-PRL-078)' USING ERRCODE = 'check_violation';
  END IF;
  -- A revision is the one the request is at now, written just before a draft or a returned request is sent again: no other status leaves
  -- one. The snapshot's content is the application's (it is not compared with the request). MOVEMENT (HR-1's) is not kept yet.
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
  ELSE
    RAISE EXCEPTION 'payroll_request_revision: the revisions of % are not kept yet', NEW.subject_kind USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- grants ------------------------------------------------------------------------------------------------------------------------

-- UC-PRL-051 inserts a draft or a pending change with the value it saw; UC-PRL-121 saves a draft or sends a change again (its content,
-- status, round, revision and the cleared resolution); UC-PRL-122 discards a draft; UC-PRL-053, 054 and 120 decide (the comment of an
-- approval in `decision_note`, the note of a return or a close in `reject_reason`); UC-PRL-123 sends a returned document again.
GRANT INSERT (previous_amount) ON payroll_pay_change TO bba_app;
GRANT UPDATE (amount, principal, opt_in, support, agreement, indicator, previous_amount, round_id, revision, decision_note)
  ON payroll_pay_change TO bba_app;
GRANT UPDATE (date_from, date_to, days, reference, salary_adjustment, revision) ON payroll_staff_document TO bba_app;
