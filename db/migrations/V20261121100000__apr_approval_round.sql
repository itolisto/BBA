-- The approval engine: rounds and their steps (ADR-0017). Owning module: approval. Implements: BR-APR-002 (segregation of
-- duties within a round, by user id), the order of BR-APR-001's steps; first user UC-SUP-003..009.
--
-- A round is one pass of a subject (a supplier today) through submission, validation and final approval. Its steps are
-- append-only. A trigger on the steps refuses a step out of order or by a person segregation bars, and closes the round on an
-- approval or a rejection; so the rule holds for the owner role too. The subject keeps its own status and names its current
-- round (the supplier's migration).
--
-- Standard columns: a round has none but its times (opened by the subject's request, closed by a step or a new round; the
-- steps record who); a step is written once and never changed, like audit_event.

CREATE TABLE approval_round (
  id            uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id     uuid        NOT NULL REFERENCES tenant (id),
  subject_type  text        NOT NULL CONSTRAINT approval_round_subject_type_ck CHECK (subject_type IN ('SUPPLIER')),
  subject_id    uuid        NOT NULL,
  number        integer     NOT NULL CONSTRAINT approval_round_number_ck CHECK (number >= 1),
  status        text        NOT NULL DEFAULT 'OPEN'
                            CONSTRAINT approval_round_status_ck CHECK (status IN ('OPEN', 'APPROVED', 'REJECTED', 'SUPERSEDED')),
  opened_at     timestamptz NOT NULL,
  closed_at     timestamptz,
  CONSTRAINT approval_round_closed_ck CHECK ((status = 'OPEN') = (closed_at IS NULL)),
  CONSTRAINT approval_round_tenant_id_uq UNIQUE (tenant_id, id),
  -- Serves a subject's history (UC-SUP-002) in round order.
  CONSTRAINT approval_round_subject_number_uq UNIQUE (tenant_id, subject_type, subject_id, number)
);

-- One open round per subject.
CREATE UNIQUE INDEX approval_round_one_open_uq ON approval_round (tenant_id, subject_type, subject_id) WHERE status = 'OPEN';

CREATE TABLE approval_step (
  id           uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id    uuid        NOT NULL REFERENCES tenant (id),
  round_id     uuid        NOT NULL,
  kind         text        NOT NULL CONSTRAINT approval_step_kind_ck CHECK (kind IN ('SUBMIT', 'EDIT', 'VALIDATE', 'APPROVE', 'REJECT')),
  actor_id     uuid        NOT NULL,
  occurred_at  timestamptz NOT NULL,
  reason       text        CONSTRAINT approval_step_reason_ck CHECK (reason IS NULL OR char_length(btrim(reason)) BETWEEN 1 AND 500),
  CONSTRAINT approval_step_reject_reason_ck CHECK ((kind = 'REJECT') = (reason IS NOT NULL)),
  CONSTRAINT approval_step_round_fk FOREIGN KEY (tenant_id, round_id) REFERENCES approval_round (tenant_id, id)
);

-- A round's steps in order (the history, and the guard's reads); also the foreign key's index.
CREATE INDEX approval_step_round_idx ON approval_step (tenant_id, round_id, occurred_at, id);

-- A round opens with the next number of its subject, and only moves from OPEN to a closed status: APPROVED or REJECTED only
-- with the step that says so, SUPERSEDED when a new round replaces it.
CREATE FUNCTION approval_round_guard() RETURNS trigger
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
    RETURN NEW;
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.subject_type <> OLD.subject_type
     OR NEW.subject_id <> OLD.subject_id OR NEW.number <> OLD.number OR NEW.opened_at <> OLD.opened_at THEN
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

CREATE TRIGGER approval_round_guard_tg
  BEFORE INSERT OR UPDATE ON approval_round
  FOR EACH ROW EXECUTE FUNCTION approval_round_guard();

-- BR-APR-001 order and BR-APR-002 segregation. The round is locked first, so two steps of one round are decided one after
-- the other. SUBMIT opens the round; EDIT may follow at any time; VALIDATE once, by no submitter or editor; APPROVE after it,
-- by none of them nor the validator; REJECT by no submitter or editor, before an approval.
CREATE FUNCTION approval_step_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r_status   text;
  submitter  uuid;
  validator  uuid;
  is_editor  boolean;
  has_steps  boolean;
BEGIN
  SELECT status INTO r_status FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id FOR UPDATE;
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
  IF NEW.kind = 'VALIDATE' AND validator IS NOT NULL THEN
    RAISE EXCEPTION 'approval_step: the round is already validated' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.kind = 'APPROVE' THEN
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

CREATE TRIGGER approval_step_guard_tg
  BEFORE INSERT ON approval_step
  FOR EACH ROW EXECUTE FUNCTION approval_step_guard();

-- An approval or a rejection closes the round.
CREATE FUNCTION approval_step_close() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  UPDATE public.approval_round
     SET status = CASE NEW.kind WHEN 'APPROVE' THEN 'APPROVED' ELSE 'REJECTED' END, closed_at = NEW.occurred_at
   WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
  RETURN NULL;
END
$$;

CREATE TRIGGER approval_step_close_tg
  AFTER INSERT ON approval_step
  FOR EACH ROW WHEN (NEW.kind IN ('APPROVE', 'REJECT')) EXECUTE FUNCTION approval_step_close();

-- Append-only, for the owner too.
CREATE FUNCTION approval_step_append_only() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'approval_step: steps are never changed or removed' USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER approval_step_append_only_tg
  BEFORE UPDATE OR DELETE ON approval_step
  FOR EACH ROW EXECUTE FUNCTION approval_step_append_only();

-- One submission, one validation and one approval per round, whatever the isolation level of the writer (db-reviewer
-- 2026-11-21: the guard's row lock alone serialises only under READ COMMITTED).
CREATE UNIQUE INDEX approval_step_one_submit_uq ON approval_step (tenant_id, round_id) WHERE kind = 'SUBMIT';
CREATE UNIQUE INDEX approval_step_one_validate_uq ON approval_step (tenant_id, round_id) WHERE kind = 'VALIDATE';
CREATE UNIQUE INDEX approval_step_one_close_uq ON approval_step (tenant_id, round_id) WHERE kind IN ('APPROVE', 'REJECT');

ALTER TABLE approval_round ADD CONSTRAINT approval_round_closed_after_ck CHECK (closed_at IS NULL OR closed_at >= opened_at);

-- A round is SUPERSEDED only by a newer round of its subject, checked at commit: otherwise its subject would be left under
-- review with no open round, and stuck.
CREATE FUNCTION approval_round_superseded_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.approval_round
                  WHERE tenant_id = NEW.tenant_id AND subject_type = NEW.subject_type AND subject_id = NEW.subject_id
                    AND number > NEW.number) THEN
    RAISE EXCEPTION 'approval_round: a superseded round has a newer one' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER approval_round_superseded_tg
  AFTER UPDATE ON approval_round DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.status = 'SUPERSEDED') EXECUTE FUNCTION approval_round_superseded_check();

-- Rounds and steps are never removed (ADR-0017), for the owner too.
CREATE TRIGGER approval_round_no_delete_tg BEFORE DELETE ON approval_round FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER approval_round_no_truncate_tg BEFORE TRUNCATE ON approval_round FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
CREATE TRIGGER approval_step_no_truncate_tg BEFORE TRUNCATE ON approval_step FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE approval_round ENABLE ROW LEVEL SECURITY;
ALTER TABLE approval_round FORCE ROW LEVEL SECURITY;
CREATE POLICY approval_round_isolation ON approval_round
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE approval_step ENABLE ROW LEVEL SECURITY;
ALTER TABLE approval_step FORCE ROW LEVEL SECURITY;
CREATE POLICY approval_step_isolation ON approval_step
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- A round is opened and closed (SUPERSEDED by the application, APPROVED or REJECTED by the step trigger, which runs as the
-- caller); steps are only inserted and read.
GRANT SELECT ON approval_round, approval_step TO bba_app;
GRANT INSERT (id, tenant_id, subject_type, subject_id, number, opened_at) ON approval_round TO bba_app;
GRANT UPDATE (status, closed_at) ON approval_round TO bba_app;
GRANT INSERT (id, tenant_id, round_id, kind, actor_id, occurred_at, reason) ON approval_step TO bba_app;

-- Plans (db-reviewer, 2026-11-21, 505 and 500 suppliers in two tenants through the real path, ANALYZEd, as bba_app): a subject's
-- history reads approval_round_subject_number_uq then approval_step_round_idx, 0.08 ms; the summaries of 20 rounds, 0.17 ms;
-- the next round number, an index-only scan backward, 0.06 ms.
