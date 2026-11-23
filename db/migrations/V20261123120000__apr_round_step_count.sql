-- The number of steps of a round, fixed per round when it opens (ADR-0017, amendment 2 of 2026-11-23, approved with
-- increment 6b). Owning module: approval. Implements: BR-APR-001 (a supplier is validated, then approved; a stock transfer is
-- authorised in one step; a purchase order in one or two steps by its approval level, BR-PUR-001), BR-APR-002 (unchanged).
--
-- Replaces the first amendment's "one count per subject type": a type now allows a set of counts, and each round keeps the one
-- it opened with in `step_count`, never changed. SUPPLIER allows {2}, STOCK_TRANSFER {1}, PURCHASE_ORDER {1, 2}. A check
-- refuses a count its type does not allow; a type with a single count gets it at insert (approval_round_guard); a type with
-- several gets it from its subject module's own trigger (purchasing's `approval_round_purchase_order_tg`, migration
-- pur_purchase_order), so the caller never chooses: the application role has no INSERT grant on the column. The step guard
-- reads the round's count instead of its type's. Both guards are replaced with CREATE OR REPLACE, which keeps their triggers
-- (db/CLAUDE.md, "Migrations"; never an edit of apr_approval_round or apr_round_steps). approval_subject_steps() (apr_round_steps)
-- is re-created here with the same body and grant, now documented as NULL for a type of several counts.

ALTER TABLE approval_round DROP CONSTRAINT approval_round_subject_type_ck;
ALTER TABLE approval_round ADD CONSTRAINT approval_round_subject_type_ck
  CHECK (subject_type IN ('SUPPLIER', 'STOCK_TRANSFER', 'PURCHASE_ORDER'));

ALTER TABLE approval_round ADD COLUMN step_count smallint;

-- The rounds already opened take their type's count. approval_round is under forced RLS, so the owner sees no row with no
-- tenant bound: FORCE is lifted for this statement only and restored in this transaction (db/CLAUDE.md, "Tenancy"). The deferred
-- supersession check fires for the SUPERSEDED rows updated here; it runs now, while the owner still sees every tenant's rows.
ALTER TABLE approval_round NO FORCE ROW LEVEL SECURITY;
UPDATE approval_round SET step_count = CASE subject_type WHEN 'SUPPLIER' THEN 2 ELSE 1 END;
SET CONSTRAINTS approval_round_superseded_tg IMMEDIATE;
SET CONSTRAINTS approval_round_superseded_tg DEFERRED;
ALTER TABLE approval_round FORCE ROW LEVEL SECURITY;

ALTER TABLE approval_round ALTER COLUMN step_count SET NOT NULL;
-- The counts each type allows. Every type of approval_round_subject_type_ck has its branch here.
ALTER TABLE approval_round ADD CONSTRAINT approval_round_step_count_ck CHECK (
  (subject_type = 'SUPPLIER' AND step_count = 2)
  OR (subject_type = 'STOCK_TRANSFER' AND step_count = 1)
  OR (subject_type = 'PURCHASE_ORDER' AND step_count IN (1, 2)));

-- The single count a type allows, or NULL when it allows several (its subject module sets the round's count).
CREATE OR REPLACE FUNCTION approval_subject_steps(subject_type text) RETURNS integer
LANGUAGE sql
IMMUTABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE subject_type WHEN 'SUPPLIER' THEN 2 WHEN 'STOCK_TRANSFER' THEN 1 END
$$;

-- As in apr_approval_round, plus: a round of a single-count type takes that count at insert; the count never changes.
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
  ELSIF NEW.closed_at IS DISTINCT FROM OLD.closed_at THEN
    RAISE EXCEPTION 'approval_round: the closing time changes only with the status' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- As in apr_round_steps, with the round's own step_count in place of its type's.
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
