-- The number of steps of a round, fixed per subject type (ADR-0017, amendment of 2026-11-21, approved with increment 5).
-- Owning module: approval. Implements: BR-APR-001 (a supplier is validated, then approved; a stock transfer is authorised in
-- one step, BR-INV-005), BR-APR-002 (in both, by nobody who submitted or changed the round); first one-step user UC-INV-010/011.
--
-- The count is the database's, never a caller's: approval_subject_steps() answers it from the subject type, and the step guard
-- reads it from the round's own subject type, which never changes (approval_round_guard). A SUPPLIER round therefore cannot be
-- approved without a validation, whatever the application sends. The guard is replaced with CREATE OR REPLACE, which keeps its
-- trigger (db/CLAUDE.md, "Migrations").

ALTER TABLE approval_round DROP CONSTRAINT approval_round_subject_type_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_subject_type_ck CHECK (subject_type IN ('SUPPLIER', 'STOCK_TRANSFER'));

-- 2: SUBMIT, VALIDATE, then APPROVE. 1: SUBMIT, then APPROVE. Every type the check above allows has a row here.
CREATE FUNCTION approval_subject_steps(subject_type text) RETURNS integer
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE subject_type WHEN 'SUPPLIER' THEN 2 WHEN 'STOCK_TRANSFER' THEN 1 END
$$;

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
  SELECT status, subject_type INTO r_status, r_type
    FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id FOR UPDATE;
  IF r_status IS DISTINCT FROM 'OPEN' THEN
    RAISE EXCEPTION 'approval_step: the round is not open' USING ERRCODE = 'check_violation';
  END IF;
  steps := public.approval_subject_steps(r_type);
  IF steps IS NULL THEN
    RAISE EXCEPTION 'approval_step: subject type % has no step count', r_type USING ERRCODE = 'check_violation';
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
  IF NEW.actor_id = submitter OR is_editor THEN
    RAISE EXCEPTION 'approval_step: who submitted or changed the round cannot % it (BR-APR-002)', lower(NEW.kind)
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.kind = 'VALIDATE' THEN
    IF steps = 1 THEN
      RAISE EXCEPTION 'approval_step: a % round has no validation', r_type USING ERRCODE = 'check_violation';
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

-- The guard runs as the writer, so the writer calls the count (the owner's functions have no PUBLIC grant).
GRANT EXECUTE ON FUNCTION approval_subject_steps(text) TO bba_app;
