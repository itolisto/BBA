-- The approval engine, slice 12c stage 4 (ADR-0017, amendment 5 as extended 2026-12-07). Owning module: approval. Implements:
-- BR-APR-001 (PURCHASE_ORDER_REVISION, one or two steps), BR-PUR-010 (a revision is approved again, or withdrawn by its proposer),
-- BR-PAY-023 (a discarded invoice's open round is closed); UC-PUR-011..015, UC-PAY-015.
--
-- 1. The subject type PURCHASE_ORDER_REVISION, the correction of an approved purchase order (c-62 b): approval_round_subject_type_ck
--    and approval_round_step_count_ck gain it with the counts {1, 2}. approval_subject_steps() answers NULL for it (unchanged: a type
--    it does not name), so purchasing's trigger on approval_round sets each round's count from the revised total's level
--    (V20261207220100), as for PURCHASE_ORDER; a round nobody counted is refused by NOT NULL.
-- 2. A round may be withdrawn: a WITHDRAW step closes an OPEN round as WITHDRAWN. Two subjects need it, and no existing closure
--    fits them: a revision withdrawn by its proposer (UC-PUR-015), and a waiting supplier invoice discarded, possibly by its recorder
--    (UC-PAY-015; db-reviewer W5 of stage 3: the discard left its round OPEN). Both are by the round's submitter, whom
--    approval_step_guard bars from every closing step, and SUPERSEDED needs a newer round of the subject at commit.
--    - The step carries no reason (approval_step_reject_reason_ck unchanged); the subject keeps its own (a discard's reason).
--    - Segregation does not apply to it: the subject module decides who withdraws, and its guard checks it (the revision: its
--      proposer; the invoice: whoever discards it, with supplier_invoice.post).
--    - Only the two subject types whose guards have a withdrawn end admit it (approval_round_withdrawn_ck), so a withdrawal can
--      never leave a supplier, a transfer, an order, a payment or a customer pending with no open round.
--    - One closing step per round: approval_step_one_close_uq gains WITHDRAW.
--
-- Replaced with CREATE OR REPLACE (their triggers and grants kept, db/CLAUDE.md "Migrations"): approval_round_guard (live text:
-- V20261123120000; WITHDRAWN only with its step), approval_step_guard (live text: V20261123120000; WITHDRAW after the submission,
-- by anyone, on the two types), approval_step_close (live text: V20261121100000; WITHDRAW closes the round WITHDRAWN). The trigger
-- approval_step_close_tg is dropped and created again: its WHEN names the closing kinds.
--
-- Merge note: slice 13 adds PERIOD_REOPEN to the two subject checks in parallel, and slice 12c's stage 3 added SUPPLIER_INVOICE
-- (V20261207210300). Whichever merges second regenerates the two checks from their live text (ADR-0017, amendment 5, "Where it is
-- kept"; plan hazard of whole-constraint migrations).
--
-- The checks are added NOT VALID and validated; validation reads the table without RLS, so no FORCE is lifted. No row changes.

-- ---- 1. the subject type --------------------------------------------------------------------------------------------------------

ALTER TABLE approval_round DROP CONSTRAINT approval_round_subject_type_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_subject_type_ck
  CHECK (subject_type IN ('SUPPLIER', 'STOCK_TRANSFER', 'PURCHASE_ORDER', 'PAYMENT', 'CUSTOMER', 'SUPPLIER_INVOICE',
                          'PURCHASE_ORDER_REVISION')) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_subject_type_ck;

ALTER TABLE approval_round DROP CONSTRAINT approval_round_step_count_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_step_count_ck CHECK (
  (subject_type = 'SUPPLIER' AND step_count = 2)
  OR (subject_type = 'STOCK_TRANSFER' AND step_count = 1)
  OR (subject_type = 'PURCHASE_ORDER' AND step_count IN (1, 2))
  OR (subject_type = 'PAYMENT' AND step_count = 1)
  OR (subject_type = 'CUSTOMER' AND step_count = 2)
  OR (subject_type = 'SUPPLIER_INVOICE' AND step_count = 1)
  OR (subject_type = 'PURCHASE_ORDER_REVISION' AND step_count IN (1, 2))) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_step_count_ck;

-- ---- 2. the withdrawal ----------------------------------------------------------------------------------------------------------

ALTER TABLE approval_round DROP CONSTRAINT approval_round_status_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_status_ck
  CHECK (status IN ('OPEN', 'APPROVED', 'REJECTED', 'SUPERSEDED', 'WITHDRAWN')) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_status_ck;

ALTER TABLE approval_round ADD CONSTRAINT approval_round_withdrawn_ck
  CHECK (status <> 'WITHDRAWN' OR subject_type IN ('SUPPLIER_INVOICE', 'PURCHASE_ORDER_REVISION')) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_withdrawn_ck;

ALTER TABLE approval_step DROP CONSTRAINT approval_step_kind_ck;
ALTER TABLE approval_step ADD CONSTRAINT approval_step_kind_ck
  CHECK (kind IN ('SUBMIT', 'EDIT', 'VALIDATE', 'APPROVE', 'REJECT', 'WITHDRAW')) NOT VALID;
ALTER TABLE approval_step VALIDATE CONSTRAINT approval_step_kind_ck;

DROP INDEX approval_step_one_close_uq;
CREATE UNIQUE INDEX approval_step_one_close_uq ON approval_step (tenant_id, round_id) WHERE kind IN ('APPROVE', 'REJECT', 'WITHDRAW');

-- V20261123120000's definition, plus: WITHDRAWN only with a withdrawal step.
CREATE OR REPLACE FUNCTION approval_round_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  last_number integer;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'OPEN' THEN
      RAISE EXCEPTION 'approval_round: a round opens OPEN' USING ERRCODE = 'check_violation';
    END IF;
    SELECT max(number) INTO last_number FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND subject_type = NEW.subject_type AND subject_id = NEW.subject_id;
    IF NEW.number <> coalesce(last_number, 0) + 1 THEN
      RAISE EXCEPTION 'approval_round: round % of the subject must be number %', NEW.number, coalesce(last_number, 0) + 1
        USING ERRCODE = 'check_violation';
    END IF;
    -- A type of several counts is left alone: its subject module's trigger sets the count, and NOT NULL refuses a round nobody
    -- counted. A count sent for a single-count type that differs is refused by approval_round_step_count_ck.
    IF NEW.step_count IS NULL THEN
      NEW.step_count := public.approval_subject_steps(NEW.subject_type);
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.subject_type <> OLD.subject_type
     OR NEW.subject_id <> OLD.subject_id OR NEW.number <> OLD.number OR NEW.opened_at <> OLD.opened_at
     OR NEW.step_count IS DISTINCT FROM OLD.step_count THEN
    RAISE EXCEPTION 'approval_round: only the status and the closing time change' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status IS DISTINCT FROM OLD.status THEN
    IF OLD.status <> 'OPEN' THEN
      RAISE EXCEPTION 'approval_round: a closed round stays closed' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'APPROVED' AND NOT EXISTS
         (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.id AND kind = 'APPROVE') THEN
      RAISE EXCEPTION 'approval_round: approved only by an approval step' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'REJECTED' AND NOT EXISTS
         (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.id AND kind = 'REJECT') THEN
      RAISE EXCEPTION 'approval_round: rejected only by a rejection step' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'WITHDRAWN' AND NOT EXISTS
         (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.id AND kind = 'WITHDRAW') THEN
      RAISE EXCEPTION 'approval_round: withdrawn only by a withdrawal step' USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.closed_at IS DISTINCT FROM OLD.closed_at THEN
    RAISE EXCEPTION 'approval_round: the closing time changes only with the status' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- V20261123120000's definition, plus: a withdrawal follows the submission, by anyone (the subject decides who), on the two types
-- that admit it; it is not a decision, so segregation does not bar it.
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
    IF r_type NOT IN ('SUPPLIER_INVOICE', 'PURCHASE_ORDER_REVISION') THEN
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

-- V20261121100000's definition, plus: a withdrawal closes the round WITHDRAWN.
CREATE OR REPLACE FUNCTION approval_step_close() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  UPDATE public.approval_round
     SET status = CASE NEW.kind WHEN 'APPROVE' THEN 'APPROVED' WHEN 'REJECT' THEN 'REJECTED' ELSE 'WITHDRAWN' END,
         closed_at = NEW.occurred_at
   WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
  RETURN NULL;
END
$$;

DROP TRIGGER approval_step_close_tg ON approval_step;
CREATE TRIGGER approval_step_close_tg
  AFTER INSERT ON approval_step
  FOR EACH ROW WHEN (NEW.kind IN ('APPROVE', 'REJECT', 'WITHDRAW')) EXECUTE FUNCTION approval_step_close();
