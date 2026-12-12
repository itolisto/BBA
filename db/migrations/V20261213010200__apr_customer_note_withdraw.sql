-- A customer note's requester may withdraw it (slice 15c, 2026-12-12; ADR-0017 amendment 5 as extended again; BR-SAL-036, UC-SAL-032).
-- Owning module: approval. V20261212000000 registered the subject CUSTOMER_NOTE (one step) but kept it out of the withdrawable subjects;
-- this restates, from their newest text (V20261207235000__apr_round_withdrawal_revision_subject, the only definition of each):
--   - approval_round_withdrawn_ck: WITHDRAWN also for CUSTOMER_NOTE (dropped and added NOT VALID, then validated: no round of the type
--     can be WITHDRAWN yet);
--   - approval_step_guard: a WITHDRAW step is admitted on a CUSTOMER_NOTE round too (the only change: the type list).
-- approval_round_guard and approval_step_close need no change for a new subject (their texts name no type), so they are not restated;
-- the subject 15d (SALE_NOTE) adds restates this constraint and this function from this file's text. A customer note's guard
-- (customer_note_guard) allows RETIRADA only with its round WITHDRAWN by the note's own requester, so the withdrawal cannot strand it.

ALTER TABLE approval_round DROP CONSTRAINT approval_round_withdrawn_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_withdrawn_ck
  CHECK (status <> 'WITHDRAWN' OR subject_type IN ('SUPPLIER_INVOICE', 'PURCHASE_ORDER_REVISION', 'CUSTOMER_NOTE')) NOT VALID;
ALTER TABLE approval_round VALIDATE CONSTRAINT approval_round_withdrawn_ck;

-- V20261207235000's definition; the type list of the WITHDRAW branch is the only change.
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
    IF r_type NOT IN ('SUPPLIER_INVOICE', 'PURCHASE_ORDER_REVISION', 'CUSTOMER_NOTE') THEN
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
