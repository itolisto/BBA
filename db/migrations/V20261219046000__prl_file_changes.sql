-- File-change requests in five scopes and the revisions of payroll requests (slice HR-3 stage A of T-PRL-HR, V338 parity build,
-- 2026-12-19). Owning module: payroll (package prl). Implements: BR-PRL-077 (every change to a labour file is a request in one of five
-- scopes, proposed by a holder of payroll.employee and authorised by another holder of payroll_change.approve through a one-step
-- PAYROLL_FILE_CHANGE round; one open request per employee and scope; one PENDIENTE change of the employer's IGSS number per company),
-- BR-PRL-078 (a draft has no round; a returned or closed request ends its round REJECTED; a corrected request is sent on a new round with
-- the previous revision kept), BR-PRL-079 (the decision note), BR-NUM-002 (the series FI, taken by the application). UC-PRL-112..119.
-- Source: docs/decisions/lists/v338/T-PRL-HR.md, HR-3, "Entities"; ADR-0017 amendment 24; docs/decisions/lists/v338/RECONCILE.md, sections 2
-- and 7. Provisional stamp: re-stamped past main's latest at the final rebase (RECONCILE section 4, "Migration stamps").
-- After V20261219000000 (reg_v338_codes), which already admits the approval subject PAYROLL_FILE_CHANGE with one step in
-- `approval_round_subject_type_ck`, `approval_round_step_count_ck` and `approval_subject_steps()`: nothing of the approval's checks is
-- restated here, and PAYROLL_FILE_CHANGE is not in `approval_round_withdrawn_ck` (a request is returned or closed, never withdrawn).
--
-- The request. `payroll_file_change` holds a change of one file in one scope (IDENTIDAD, CONTRATO, PAGO, ORGANIZACION, LIBRO). `before` and
-- `after` are jsonb objects with the same keys, the JSON names of the changed fields only (`before` is what the proposer saw, read again at
-- the authorisation; a null value is a cleared optional field); the keys a scope may carry are the application's to check, the guard checks
-- that the two carry the same non-empty set. `support` is 3 to 160 characters, required but for LIBRO and a draft (BORRADOR). `round_id` is
-- the request's current round: null while a draft, the open round while PENDIENTE, the approved round once AUTORIZADA, the rejected round
-- of a return or a close. `revision` goes up by one each time a draft is sent or a returned request is corrected and sent. `decision_note`
-- is the note of a return or a close (required, 1 to 300), or the optional comment of an authorisation; `decided_by` is never `proposed_by`
-- (a CHECK as well as the engine's bar, BR-APR-002; an administrator included). `number` is `FI-YYYY-NNNNNN` from the numbering module,
-- taken when the request is first saved.
--
-- The guard `payroll_file_change_guard` (the model is `payroll_pay_change_guard` of V20261214580000 and `budget_segment_guard`, the built
-- several-rounds subjects): a new request is BORRADOR with no round, or PENDIENTE with its first round just submitted by its proposer, for
-- an ACTIVO file; the status moves only along
--   BORRADOR -> BORRADOR (a save of the draft: before, after and support change),
--   BORRADOR -> PENDIENTE (sent: revision + 1, a new OPEN round of the subject, its latest, with only the proposer's SUBMIT step),
--   BORRADOR -> DESCARTADA (no OPEN round of the subject),
--   DEVUELTA -> PENDIENTE (corrected and sent: as above, the decision cleared, an ACTIVO file),
--   PENDIENTE -> AUTORIZADA (its round APPROVED with the decider's APPROVE step),
--   PENDIENTE -> DEVUELTA or NO_AUTORIZADA (its round REJECTED, the subject's latest, with the decider's REJECT step whose reason is the
--   decision note);
-- AUTORIZADA, NO_AUTORIZADA and DESCARTADA never change again; every other column is frozen by each move. A send needs the row of
-- `payroll_request_revision` of the revision it leaves, which the application inserts first.
--
-- `payroll_request_revision` is the append-only record of the revisions of the four kinds of payroll request (MOVEMENT, FILE_CHANGE,
-- PAY_CHANGE, STAFF_DOCUMENT). HR-3 creates it because it merges before HR-1, which owns the movements; HR-3 stage A writes FILE_CHANGE rows
-- only, and for them the guard demands the request exists at exactly that revision. It has no `version` and no `updated_*`: a row is
-- written once and never changed (the guard refuses an update), so only `recorded_by` and `recorded_at` are kept.
--
-- Indexes, each for a named query of UseCase-PRL.md:
--   - `payroll_file_change_number_uq (tenant_id, number)`: the number's uniqueness (BR-NUM-002) and a request found by its number;
--   - `payroll_file_change_round_uq (tenant_id, round_id) WHERE round_id IS NOT NULL`: one request per round, and the round's foreign key;
--   - `payroll_file_change_file_idx (tenant_id, payroll_employee_id, id)`: UC-PRL-115's requests of one employee and the file's foreign key;
--   - `payroll_file_change_open_uq (tenant_id, payroll_employee_id, scope) WHERE status IN ('BORRADOR', 'PENDIENTE', 'DEVUELTA')`: the one
--     open request per employee and scope (UC-PRL-112 E4) and its lookup;
--   - `payroll_file_change_employer_igss_uq (tenant_id) WHERE status = 'PENDIENTE' AND scope = 'IDENTIDAD' AND jsonb_exists(after,
--     'employerIgssNumber')`: the one pending change of the employer's IGSS number per company (UC-PRL-112 E4); `jsonb_exists` is the
--     function behind the operator `?`, which a JDBC statement would read as a parameter;
--   - `payroll_request_revision_subject_uq (tenant_id, subject_kind, subject_id, revision)`: UC-PRL-116's revisions of a request in order,
--     the guard's check of the revision a send leaves, and the uniqueness.
-- A company proposes a few requests a month, so no plan beyond these indexes; the lists sort the company's few hundred rows.
--
-- Lock order of an authorisation (UC-PRL-117): the request, its round (the engine), the file, the employee record, the settings row.

-- ---- the request ------------------------------------------------------------------------------------------------------------------

CREATE TABLE payroll_file_change (
  id                   uuid        PRIMARY KEY,
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  number               text        COLLATE "C" NOT NULL CONSTRAINT payroll_file_change_number_ck CHECK (number ~ '^FI-[0-9]{4}-[0-9]{6,7}$'),
  payroll_employee_id  uuid        NOT NULL,
  scope                text        NOT NULL CONSTRAINT payroll_file_change_scope_ck
                                     CHECK (scope IN ('IDENTIDAD', 'CONTRATO', 'PAGO', 'ORGANIZACION', 'LIBRO')),
  before               jsonb       NOT NULL CONSTRAINT payroll_file_change_before_ck CHECK (jsonb_typeof(before) = 'object'),
  after                jsonb       NOT NULL CONSTRAINT payroll_file_change_after_ck CHECK (jsonb_typeof(after) = 'object'),
  support              text        CONSTRAINT payroll_file_change_support_ck
                                     CHECK (btrim(support) = support AND char_length(support) BETWEEN 3 AND 160 AND support !~ '[\x01-\x1f\x7f-\x9f]'),
  status               text        NOT NULL DEFAULT 'PENDIENTE' CONSTRAINT payroll_file_change_status_ck
                                     CHECK (status IN ('BORRADOR', 'PENDIENTE', 'DEVUELTA', 'AUTORIZADA', 'NO_AUTORIZADA', 'DESCARTADA')),
  round_id             uuid,
  revision             integer     NOT NULL DEFAULT 1 CONSTRAINT payroll_file_change_revision_ck CHECK (revision >= 1),
  decision_note        text        CONSTRAINT payroll_file_change_note_ck
                                     CHECK (btrim(decision_note) = decision_note AND char_length(decision_note) BETWEEN 1 AND 300
                                            AND decision_note !~ '[\x01-\x1f\x7f-\x9f]'),
  proposed_by          uuid        NOT NULL,
  decided_by           uuid,
  decided_at           timestamptz,
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid        NOT NULL,
  updated_at           timestamptz NOT NULL DEFAULT now(),
  updated_by           uuid,
  version              bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_file_change_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_file_change_number_uq UNIQUE (tenant_id, number),
  -- A support is required but for LIBRO (L38616) and a draft.
  CONSTRAINT payroll_file_change_support_required_ck CHECK (status = 'BORRADOR' OR scope = 'LIBRO' OR support IS NOT NULL),
  -- The round: none while a draft or once discarded, one afterwards.
  CONSTRAINT payroll_file_change_round_ck CHECK ((status IN ('BORRADOR', 'DESCARTADA')) = (round_id IS NULL)),
  -- The decision's columns, by status; the decider is never the proposer (BR-PRL-077, BR-APR-002).
  CONSTRAINT payroll_file_change_decision_ck CHECK (
    (status IN ('BORRADOR', 'PENDIENTE', 'DESCARTADA') AND decided_by IS NULL AND decided_at IS NULL AND decision_note IS NULL)
    OR (status = 'AUTORIZADA' AND decided_by IS NOT NULL AND decided_at IS NOT NULL)
    OR (status IN ('DEVUELTA', 'NO_AUTORIZADA') AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND decision_note IS NOT NULL)),
  CONSTRAINT payroll_file_change_sod_ck CHECK (decided_by IS NULL OR decided_by <> proposed_by),
  CONSTRAINT payroll_file_change_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id),
  CONSTRAINT payroll_file_change_round_fk FOREIGN KEY (tenant_id, round_id) REFERENCES approval_round (tenant_id, id)
);

CREATE UNIQUE INDEX payroll_file_change_round_uq ON payroll_file_change (tenant_id, round_id) WHERE round_id IS NOT NULL;
-- UC-PRL-115: the requests of one employee, and the file's foreign key.
CREATE INDEX payroll_file_change_file_idx ON payroll_file_change (tenant_id, payroll_employee_id, id);
-- UC-PRL-112 E4: one open request per employee and scope; a draft and a returned request count.
CREATE UNIQUE INDEX payroll_file_change_open_uq ON payroll_file_change (tenant_id, payroll_employee_id, scope)
  WHERE status IN ('BORRADOR', 'PENDIENTE', 'DEVUELTA');
-- UC-PRL-112 E4: one pending change of the employer's IGSS number per company (V338 L38654).
CREATE UNIQUE INDEX payroll_file_change_employer_igss_uq ON payroll_file_change (tenant_id)
  WHERE status = 'PENDIENTE' AND scope = 'IDENTIDAD' AND jsonb_exists(after, 'employerIgssNumber');

CREATE FUNCTION payroll_file_change_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f_status text;
  r        record;
  b_keys   text[];
  a_keys   text[];
  own      text[] := ARRAY['updated_at', 'updated_by', 'version'];
  latest   integer;
BEGIN
  SELECT coalesce(array_agg(k ORDER BY k), ARRAY[]::text[]) INTO b_keys FROM jsonb_object_keys(NEW.before) AS k;
  SELECT coalesce(array_agg(k ORDER BY k), ARRAY[]::text[]) INTO a_keys FROM jsonb_object_keys(NEW.after) AS k;
  IF cardinality(a_keys) = 0 OR a_keys <> b_keys THEN
    RAISE EXCEPTION 'payroll_file_change %: before and after carry the same fields, at least one (BR-PRL-077)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    SELECT f.status INTO f_status FROM public.payroll_employee f
     WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id FOR SHARE;
    IF f_status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'payroll_file_change %: only an active file takes a request (BR-PRL-077)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> 1 OR NEW.revision <> 1 THEN
      RAISE EXCEPTION 'payroll_file_change %: a new request is at version 1 and revision 1', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'PENDIENTE' THEN
      SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
       WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id FOR SHARE;
      IF r.subject_type IS DISTINCT FROM 'PAYROLL_FILE_CHANGE' OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN'
         OR r.number <> 1
         OR EXISTS (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind <> 'SUBMIT')
         OR NOT EXISTS (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id
                           AND kind = 'SUBMIT' AND actor_id = NEW.proposed_by) THEN
        RAISE EXCEPTION 'payroll_file_change %: a new request is PENDIENTE with its first round, just submitted by its proposer (BR-PRL-077)',
          NEW.number USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NEW.status <> 'BORRADOR' THEN
      RAISE EXCEPTION 'payroll_file_change %: a new request is a draft or pending (BR-PRL-078)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF OLD.status IN ('AUTORIZADA', 'NO_AUTORIZADA', 'DESCARTADA') THEN
    RAISE EXCEPTION 'payroll_file_change %: a % request never changes (BR-PRL-078)', OLD.number, OLD.status USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_file_change %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'BORRADOR' THEN
    own := own || ARRAY['before', 'after', 'support'];
    IF NEW.revision <> OLD.revision THEN
      RAISE EXCEPTION 'payroll_file_change %: a draft saved keeps its revision (BR-PRL-078)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('BORRADOR', 'DEVUELTA') AND NEW.status = 'PENDIENTE' THEN
    -- Sent: a new revision on a new round of the subject, its latest, opened by the proposer alone.
    own := own || ARRAY['before', 'after', 'support', 'status', 'round_id', 'revision', 'decision_note', 'decided_by', 'decided_at'];
    SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id FOR SHARE;
    SELECT max(number) INTO latest FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND subject_type = 'PAYROLL_FILE_CHANGE' AND subject_id = NEW.id;
    IF NEW.revision <> OLD.revision + 1 OR NEW.round_id IS NOT DISTINCT FROM OLD.round_id
       OR r.subject_type IS DISTINCT FROM 'PAYROLL_FILE_CHANGE' OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN'
       OR r.number IS DISTINCT FROM latest
       OR EXISTS (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind <> 'SUBMIT')
       OR NOT EXISTS (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id
                         AND kind = 'SUBMIT' AND actor_id = NEW.proposed_by) THEN
      RAISE EXCEPTION 'payroll_file_change %: sent as the next revision on a new open round of its own, by its proposer (BR-PRL-078)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.payroll_request_revision
                    WHERE tenant_id = NEW.tenant_id AND subject_kind = 'FILE_CHANGE' AND subject_id = NEW.id AND revision = OLD.revision) THEN
      RAISE EXCEPTION 'payroll_file_change %: the revision it leaves is kept first (BR-PRL-078)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    SELECT f.status INTO f_status FROM public.payroll_employee f
     WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id FOR SHARE;
    IF f_status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'payroll_file_change %: only an active file takes a request (BR-PRL-077)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'DESCARTADA' THEN
    own := own || ARRAY['status'];
    IF EXISTS (SELECT 1 FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND subject_type = 'PAYROLL_FILE_CHANGE'
                  AND subject_id = NEW.id AND status = 'OPEN') THEN
      RAISE EXCEPTION 'payroll_file_change %: a discarded draft has no open round', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status IN ('AUTORIZADA', 'DEVUELTA', 'NO_AUTORIZADA') THEN
    own := own || ARRAY['status', 'decision_note', 'decided_by', 'decided_at'];
    SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND id = OLD.round_id FOR SHARE;
    IF NEW.updated_by IS DISTINCT FROM NEW.decided_by THEN
      RAISE EXCEPTION 'payroll_file_change %: the decision is written by its decider', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'AUTORIZADA' THEN
      IF r.status IS DISTINCT FROM 'APPROVED' OR NOT EXISTS (
           SELECT 1 FROM public.approval_step
            WHERE tenant_id = NEW.tenant_id AND round_id = OLD.round_id AND kind = 'APPROVE' AND actor_id IS NOT DISTINCT FROM NEW.decided_by) THEN
        RAISE EXCEPTION 'payroll_file_change %: AUTORIZADA only with its round approved by the decider, who did not propose it (BR-PRL-077)',
          OLD.number USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      SELECT max(number) INTO latest FROM public.approval_round
       WHERE tenant_id = NEW.tenant_id AND subject_type = 'PAYROLL_FILE_CHANGE' AND subject_id = NEW.id;
      IF r.status IS DISTINCT FROM 'REJECTED' OR r.number IS DISTINCT FROM latest OR NOT EXISTS (
           SELECT 1 FROM public.approval_step
            WHERE tenant_id = NEW.tenant_id AND round_id = OLD.round_id AND kind = 'REJECT'
              AND actor_id IS NOT DISTINCT FROM NEW.decided_by AND reason = NEW.decision_note) THEN
        RAISE EXCEPTION 'payroll_file_change %: % only with its latest round rejected by the decider, with the same note (BR-PRL-078)',
          OLD.number, NEW.status USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  ELSE
    RAISE EXCEPTION 'payroll_file_change %: % cannot go % (BR-PRL-078)', OLD.number, OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;

  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'payroll_file_change %: the move % -> % touches a column it may not (BR-PRL-078)', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_file_change_guard_tg BEFORE INSERT OR UPDATE ON payroll_file_change
  FOR EACH ROW EXECUTE FUNCTION payroll_file_change_guard();
CREATE TRIGGER payroll_file_change_no_delete_tg BEFORE DELETE ON payroll_file_change FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_file_change_no_truncate_tg BEFORE TRUNCATE ON payroll_file_change FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the revisions ----------------------------------------------------------------------------------------------------------------

CREATE TABLE payroll_request_revision (
  id            uuid        PRIMARY KEY,
  tenant_id     uuid        NOT NULL REFERENCES tenant (id),
  subject_kind  text        NOT NULL CONSTRAINT payroll_request_revision_kind_ck
                              CHECK (subject_kind IN ('MOVEMENT', 'FILE_CHANGE', 'PAY_CHANGE', 'STAFF_DOCUMENT')),
  -- Not a foreign key: the subject is one of four tables; the guard checks the one this slice writes and refuses the rest for now.
  subject_id    uuid        NOT NULL,
  revision      integer     NOT NULL CONSTRAINT payroll_request_revision_revision_ck CHECK (revision >= 1),
  -- What that revision asked and how it ended: values, support, status, the note that returned it, who decided and when, its round.
  snapshot      jsonb       NOT NULL CONSTRAINT payroll_request_revision_snapshot_ck CHECK (jsonb_typeof(snapshot) = 'object'),
  note          text        CONSTRAINT payroll_request_revision_note_ck CHECK (char_length(note) BETWEEN 1 AND 500),
  recorded_by   uuid        NOT NULL,
  recorded_at   timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT payroll_request_revision_subject_uq UNIQUE (tenant_id, subject_kind, subject_id, revision)
);

CREATE FUNCTION payroll_request_revision_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'payroll_request_revision: a revision is never changed (BR-PRL-078)' USING ERRCODE = 'check_violation';
  END IF;
  -- The other three kinds (MOVEMENT, PAY_CHANGE, STAFF_DOCUMENT) are admitted by the check for the slices that own them (HR-1 and the pay
  -- changes' revision); each of those restates this function with its own existence and revision check, and until then none is written.
  IF NEW.subject_kind <> 'FILE_CHANGE' THEN
    RAISE EXCEPTION 'payroll_request_revision: the revisions of % are not kept yet', NEW.subject_kind USING ERRCODE = 'check_violation';
  END IF;
  -- A revision of a file change is the one the request is at now, written just before a draft or a returned request is sent again:
  -- no other status leaves one. The snapshot's content is the application's (it is not compared with the request).
  IF NOT EXISTS (
       SELECT 1 FROM public.payroll_file_change c
        WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.subject_id AND c.revision = NEW.revision
          AND c.status IN ('BORRADOR', 'DEVUELTA')) THEN
    RAISE EXCEPTION 'payroll_request_revision: the file change % is not a draft or a returned request at revision %',
      NEW.subject_id, NEW.revision USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_request_revision_guard_tg BEFORE INSERT OR UPDATE ON payroll_request_revision
  FOR EACH ROW EXECUTE FUNCTION payroll_request_revision_guard();
CREATE TRIGGER payroll_request_revision_no_delete_tg BEFORE DELETE ON payroll_request_revision FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_request_revision_no_truncate_tg BEFORE TRUNCATE ON payroll_request_revision
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- isolation and grants ---------------------------------------------------------------------------------------------------------

ALTER TABLE payroll_file_change ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_file_change FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_file_change_isolation ON payroll_file_change
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE payroll_request_revision ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_request_revision FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_request_revision_isolation ON payroll_request_revision
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-112 proposes (or drafts) a request; UC-PRL-113 saves a draft or sends a request again (its content, status, round, revision and
-- the cleared decision); UC-PRL-114 discards a draft; UC-PRL-117..119 decide it. Nothing deletes. A revision is inserted and read, never
-- updated.
GRANT SELECT ON payroll_file_change TO bba_app;
GRANT INSERT (id, tenant_id, number, payroll_employee_id, scope, before, after, support, status, round_id, revision, proposed_by,
  created_at, created_by, updated_at, updated_by) ON payroll_file_change TO bba_app;
GRANT UPDATE (before, after, support, status, round_id, revision, decision_note, decided_by, decided_at, updated_at, updated_by, version)
  ON payroll_file_change TO bba_app;
GRANT SELECT ON payroll_request_revision TO bba_app;
GRANT INSERT (id, tenant_id, subject_kind, subject_id, revision, snapshot, note, recorded_by, recorded_at) ON payroll_request_revision TO bba_app;
