-- The budget, slice 18c (user, 2026-12-08: the 18c list; c-46 b, c-110 b, c-111 b). Owning module: reporting (`reporting.rep`; decision
-- 1 of the list: reporting writes only its own budget tables, which feed no posting). Its first tables. Implements: BR-REP-014 (a
-- line: an account of the result families, an annual amount and twelve months adding up to it), BR-REP-015 (numbered versions, their
-- states, one in the works and one in force per year), BR-REP-016 (who discards; the submitter is the creator); UC-REP-010..015,
-- UC-REP-023, UC-REP-024.
--
-- budget_version: a fiscal year's numbered version, never deleted. Its guard holds the transitions:
--   - inserted BORRADOR at version 1 with the next number of its year, naming at most the year's version in force (based_on_id,
--     then with a reason: budget_version_reason_ck, keyed on the copy and not on the number, since a year's version 1 may be
--     discarded; read FOR SHARE) and no round, and copying it whenever the year has one;
--   - BORRADOR stays BORRADOR (a save of its lines raises the version), goes EN_APROBACION naming a new OPEN BUDGET round of the
--     version whose SUBMIT step is by its creator, with a line at least, or DESCARTADA by its creator or by a user holding budget.approve;
--   - EN_APROBACION goes APROBADA only with that round APPROVED, back to BORRADOR only with it REJECTED;
--   - APROBADA goes REEMPLAZADA only when a newer version of the year is APROBADA at commit (budget_version_superseded_tg, deferred).
--     budget_version_in_force_uq is a partial unique index and cannot be deferred, so the approval sets the version in force
--     REEMPLAZADA before the new one APROBADA;
--   - DESCARTADA and REEMPLAZADA are final; the year, number, copy, reason and creator never change.
--   The round is read by the version's current_round_id; the subject type BUDGET is admitted by the approval engine's own migration
--   (its migration apr_budget_subject, slice 18c stage 3; ADR-0017 amendment 7), so until it runs no version can be submitted. The tie is one way,
--   as a supplier payment's (ADR-0017, amendment 3): nothing of reporting sits on approval_round.
-- budget_line: one per account and version, primary key (tenant_id, version_id, account_id); the annual amount above 0 and twelve
--   months of 0 or more adding up to it (a row check: twelve columns, not a child table, so no deferred trigger is needed). Written,
--   changed and deleted only while its version is BORRADOR, under the version's row lock (budget_line_guard takes it FOR NO KEY
--   UPDATE, so a line written by direct SQL waits for a submission and then sees it); its account a POSTING account of families 4, 5
--   and 6. Whether the account is budgetable and active is the application's check on new lines only (a copy keeps its lines,
--   BR-REP-014), as is BR-REP-018 (a closed month keeps the amount in force: it moves with the periods' close).
--   No standard columns of its own: replaced whole with its draft, which carries who changed it and when (db/CLAUDE.md, "Tenancy").
--
-- Lock order (UseCase-REP.md, "Slice 18c"): the year's transaction-level advisory lock for a creation, then the version in force FOR
-- SHARE; for a change, the version FOR NO KEY UPDATE, then its lines; for a decision, the version, then its round (ADR-0017, "Lock
-- order"), then the year's advisory lock (the same key as a creation's, so a creation never reads the year between the old version
-- replaced and the new one approved), then the year's version in force.
--
-- Grants: budget_line gets DELETE: UC-REP-013 replaces a draft's set of lines (the lines not sent are deleted). Nothing deletes a
-- version. The helper budget_version_may_approve is an invoker function the version's guard calls as the writer, granted to bba_app
-- (the pattern of cash_session_cashier_operates). No definer function.

-- ---- budget_version ----------------------------------------------------------------------------------------------------------------

CREATE TABLE budget_version (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  fiscal_year       integer     NOT NULL CONSTRAINT budget_version_fiscal_year_ck CHECK (fiscal_year BETWEEN 2000 AND 2999),
  number            integer     NOT NULL CONSTRAINT budget_version_number_ck CHECK (number >= 1),
  status            text        NOT NULL DEFAULT 'BORRADOR' CONSTRAINT budget_version_status_ck
                                  CHECK (status IN ('BORRADOR', 'EN_APROBACION', 'APROBADA', 'REEMPLAZADA', 'DESCARTADA')),
  -- The version in force this one copied (BR-REP-015), null for a year's first version.
  based_on_id       uuid,
  reason            text        CONSTRAINT budget_version_reason_text_ck
                                  CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 5 AND 200),
  -- The version's last round (the open one while EN_APROBACION; the closed one after a decision).
  current_round_id  uuid,
  discarded_by      uuid,
  discarded_at      timestamptz,
  superseded_at     timestamptz,
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  -- BR-REP-015: a modification (a copy of the version in force) says why.
  CONSTRAINT budget_version_reason_ck CHECK (based_on_id IS NULL OR reason IS NOT NULL),
  CONSTRAINT budget_version_based_on_self_ck CHECK (based_on_id IS DISTINCT FROM id),
  CONSTRAINT budget_version_discarded_ck CHECK (
    (status = 'DESCARTADA') = (discarded_by IS NOT NULL AND discarded_at IS NOT NULL)
    AND (status = 'DESCARTADA' OR (discarded_by IS NULL AND discarded_at IS NULL))),
  CONSTRAINT budget_version_superseded_ck CHECK ((status = 'REEMPLAZADA') = (superseded_at IS NOT NULL)),
  -- A version past its draft names the round that took it there.
  CONSTRAINT budget_version_round_ck CHECK (status IN ('BORRADOR', 'DESCARTADA') OR current_round_id IS NOT NULL),
  CONSTRAINT budget_version_tenant_id_uq UNIQUE (tenant_id, id),
  -- The year's list in number order (UC-REP-010) and the next number of the year (UC-REP-012).
  CONSTRAINT budget_version_year_number_uq UNIQUE (tenant_id, fiscal_year, number),
  CONSTRAINT budget_version_based_on_fk FOREIGN KEY (tenant_id, based_on_id) REFERENCES budget_version (tenant_id, id),
  CONSTRAINT budget_version_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id)
);

-- BR-REP-015: one version in the works per year (UC-REP-012 E2); also the read of the year's open version.
CREATE UNIQUE INDEX budget_version_open_uq ON budget_version (tenant_id, fiscal_year)
  WHERE status IN ('BORRADOR', 'EN_APROBACION');
-- BR-REP-015: one version in force per year; also its read (UC-REP-010, UC-REP-011, UC-REP-012's copy, 18d).
CREATE UNIQUE INDEX budget_version_in_force_uq ON budget_version (tenant_id, fiscal_year) WHERE status = 'APROBADA';
-- The foreign keys' indexes.
CREATE INDEX budget_version_based_on_idx ON budget_version (tenant_id, based_on_id) WHERE based_on_id IS NOT NULL;
CREATE INDEX budget_version_round_idx ON budget_version (tenant_id, current_round_id) WHERE current_round_id IS NOT NULL;

-- ---- budget_line ---------------------------------------------------------------------------------------------------------------------

CREATE TABLE budget_line (
  tenant_id   uuid    NOT NULL REFERENCES tenant (id),
  version_id  uuid    NOT NULL,
  account_id  uuid    NOT NULL,
  -- Cents, in the account's own direction (BR-REP-014): above 0, at most Q1 000 000 000 000.00 so a year's sums stay exact.
  annual      bigint  NOT NULL CONSTRAINT budget_line_annual_ck CHECK (annual BETWEEN 1 AND 100000000000000),
  m01         bigint  NOT NULL CONSTRAINT budget_line_m01_ck CHECK (m01 >= 0),
  m02         bigint  NOT NULL CONSTRAINT budget_line_m02_ck CHECK (m02 >= 0),
  m03         bigint  NOT NULL CONSTRAINT budget_line_m03_ck CHECK (m03 >= 0),
  m04         bigint  NOT NULL CONSTRAINT budget_line_m04_ck CHECK (m04 >= 0),
  m05         bigint  NOT NULL CONSTRAINT budget_line_m05_ck CHECK (m05 >= 0),
  m06         bigint  NOT NULL CONSTRAINT budget_line_m06_ck CHECK (m06 >= 0),
  m07         bigint  NOT NULL CONSTRAINT budget_line_m07_ck CHECK (m07 >= 0),
  m08         bigint  NOT NULL CONSTRAINT budget_line_m08_ck CHECK (m08 >= 0),
  m09         bigint  NOT NULL CONSTRAINT budget_line_m09_ck CHECK (m09 >= 0),
  m10         bigint  NOT NULL CONSTRAINT budget_line_m10_ck CHECK (m10 >= 0),
  m11         bigint  NOT NULL CONSTRAINT budget_line_m11_ck CHECK (m11 >= 0),
  m12         bigint  NOT NULL CONSTRAINT budget_line_m12_ck CHECK (m12 >= 0),
  -- BR-REP-014: the months add up to the annual amount.
  CONSTRAINT budget_line_months_ck CHECK (annual = m01 + m02 + m03 + m04 + m05 + m06 + m07 + m08 + m09 + m10 + m11 + m12),
  -- A version's lines (UC-REP-011, the copy of UC-REP-012, the save of UC-REP-013) and one account's line in a version (UC-REP-010's
  -- accountId; 18d's reads).
  CONSTRAINT budget_line_pk PRIMARY KEY (tenant_id, version_id, account_id),
  CONSTRAINT budget_line_version_fk FOREIGN KEY (tenant_id, version_id) REFERENCES budget_version (tenant_id, id),
  CONSTRAINT budget_line_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id)
);

-- The foreign key to account (a change of the chart reads it).
CREATE INDEX budget_line_account_idx ON budget_line (tenant_id, account_id);

-- ---- guards -------------------------------------------------------------------------------------------------------------------------

-- BR-REP-016: whether [p_user] is an active user of the company whose profile grants budget.approve (who may discard a draft besides
-- its creator). Reads auth's tables, which the application role already reads; their primary keys serve it.
CREATE FUNCTION budget_version_may_approve(p_tenant uuid, p_user uuid) RETURNS boolean
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT EXISTS (
    SELECT 1 FROM public.app_user u
      JOIN public.profile_permission p ON p.tenant_id = u.tenant_id AND p.profile_id = u.profile_id AND p.permission = 'budget.approve'
     WHERE u.tenant_id = p_tenant AND u.id = p_user AND u.active)
$$;

CREATE FUNCTION budget_version_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[] := ARRAY['updated_at', 'updated_by', 'version'];
  last_number integer;
  base record;
  r record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'BORRADOR' OR NEW.version <> 1 OR NEW.current_round_id IS NOT NULL OR NEW.discarded_by IS NOT NULL
       OR NEW.discarded_at IS NOT NULL OR NEW.superseded_at IS NOT NULL THEN
      RAISE EXCEPTION 'budget_version: a version is inserted BORRADOR at version 1, with no round (BR-REP-015)'
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT max(number) INTO last_number FROM public.budget_version
     WHERE tenant_id = NEW.tenant_id AND fiscal_year = NEW.fiscal_year;
    IF NEW.number <> coalesce(last_number, 0) + 1 THEN
      RAISE EXCEPTION 'budget_version: version % of % must be number %', NEW.number, NEW.fiscal_year, coalesce(last_number, 0) + 1
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.based_on_id IS NOT NULL THEN
      -- Shared until commit, so the version copied stays the one in force (an approval in flight replaces it first).
      SELECT fiscal_year, status INTO base FROM public.budget_version WHERE tenant_id = NEW.tenant_id AND id = NEW.based_on_id
         FOR SHARE;
      IF base.fiscal_year IS DISTINCT FROM NEW.fiscal_year OR base.status IS DISTINCT FROM 'APROBADA' THEN
        RAISE EXCEPTION 'budget_version: a modification copies its year''s version in force (BR-REP-015)'
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF EXISTS (SELECT 1 FROM public.budget_version
                   WHERE tenant_id = NEW.tenant_id AND fiscal_year = NEW.fiscal_year AND status = 'APROBADA') THEN
      -- BR-REP-015: while the year has a version in force, a new version is a modification of it (its copy, with a reason).
      RAISE EXCEPTION 'budget_version: % has a version in force, so a new version copies it (BR-REP-015)', NEW.fiscal_year
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF OLD.status IN ('DESCARTADA', 'REEMPLAZADA') THEN
    RAISE EXCEPTION 'budget_version % of %: a % version never changes (BR-REP-015)', OLD.number, OLD.fiscal_year, OLD.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'budget_version % of %: version goes up by one', OLD.number, OLD.fiscal_year USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.status = OLD.status THEN
    -- Only a draft is saved (its lines replaced, UC-REP-013): who and when, nothing else.
    IF OLD.status <> 'BORRADOR' THEN
      RAISE EXCEPTION 'budget_version % of %: a % version changes only its status (BR-REP-015)', OLD.number, OLD.fiscal_year,
        OLD.status USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'EN_APROBACION' THEN
    own := own || ARRAY['status', 'current_round_id'];
    -- BR-REP-016, ADR-0017: a new open BUDGET round of this version, submitted by its creator; UC-REP-014 E5: with a line at
    -- least (a line's write takes this row's lock first, budget_line_guard, so none is added or removed under the check).
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
    IF NEW.current_round_id IS NOT DISTINCT FROM OLD.current_round_id OR r.subject_type IS DISTINCT FROM 'BUDGET'
       OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN'
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                         AND actor_id = OLD.created_by) THEN
      RAISE EXCEPTION 'budget_version % of %: submitted only in a new open BUDGET round of its own, by its creator (BR-REP-016)',
        OLD.number, OLD.fiscal_year USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.budget_line WHERE tenant_id = NEW.tenant_id AND version_id = NEW.id) THEN
      RAISE EXCEPTION 'budget_version % of %: submitted only with a line at least (UC-REP-014)', OLD.number, OLD.fiscal_year
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'EN_APROBACION' AND NEW.status IN ('APROBADA', 'BORRADOR') THEN
    own := own || ARRAY['status'];
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = OLD.current_round_id;
    IF NEW.status = 'APROBADA' AND r.status IS DISTINCT FROM 'APPROVED' THEN
      RAISE EXCEPTION 'budget_version % of %: APROBADA only with its round approved (BR-REP-015)', OLD.number, OLD.fiscal_year
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'BORRADOR' AND r.status IS DISTINCT FROM 'REJECTED' THEN
      RAISE EXCEPTION 'budget_version % of %: back to BORRADOR only with its round rejected (BR-REP-015)', OLD.number,
        OLD.fiscal_year USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'DESCARTADA' THEN
    own := own || ARRAY['status', 'discarded_by', 'discarded_at'];
    -- BR-REP-016: by its creator, or by a holder of budget.approve (an absent creator's draft does not block the year).
    IF NEW.discarded_by IS DISTINCT FROM OLD.created_by AND NOT public.budget_version_may_approve(NEW.tenant_id, NEW.discarded_by) THEN
      RAISE EXCEPTION 'budget_version % of %: discarded only by its creator or a holder of budget.approve (BR-REP-016)', OLD.number,
        OLD.fiscal_year USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'REEMPLAZADA' THEN
    -- The newer version in force is checked at commit (budget_version_superseded_tg).
    own := own || ARRAY['status', 'superseded_at'];
  ELSE
    RAISE EXCEPTION 'budget_version % of %: % cannot go % (BR-REP-015)', OLD.number, OLD.fiscal_year, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;

  -- Everything else stays: the year, number, copy, reason, creator, and the columns of the other transitions.
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'budget_version % of %: the change % -> % touches a column it may not (BR-REP-015)', OLD.number, OLD.fiscal_year,
      OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER budget_version_guard_tg BEFORE INSERT OR UPDATE ON budget_version
  FOR EACH ROW EXECUTE FUNCTION budget_version_guard();
CREATE TRIGGER budget_version_no_delete_tg BEFORE DELETE ON budget_version FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER budget_version_no_truncate_tg BEFORE TRUNCATE ON budget_version FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- BR-REP-015: a version is replaced only by a newer version of its year in force at commit, set APROBADA in the same transaction
-- (only one version is APROBADA per year, budget_version_in_force_uq, and the replaced one held that place until this change).
CREATE FUNCTION budget_version_superseded() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.budget_version
                  WHERE tenant_id = NEW.tenant_id AND fiscal_year = NEW.fiscal_year AND status = 'APROBADA' AND number > NEW.number) THEN
    RAISE EXCEPTION 'budget_version % of %: REEMPLAZADA only by a newer version of its year in force (BR-REP-015)', NEW.number,
      NEW.fiscal_year USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER budget_version_superseded_tg AFTER UPDATE OF status ON budget_version
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.status = 'REEMPLAZADA' AND OLD.status IS DISTINCT FROM 'REEMPLAZADA')
  EXECUTE FUNCTION budget_version_superseded();

-- BR-REP-014, BR-REP-015: a line is written, changed or deleted only while its version is a draft, under the version's row lock; its
-- account a posting account of the result families. Its keys never change.
CREATE FUNCTION budget_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  line public.budget_line;
  v record;
  a record;
BEGIN
  line := CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
  IF TG_OP = 'UPDATE' AND (NEW.tenant_id <> OLD.tenant_id OR NEW.version_id <> OLD.version_id OR NEW.account_id <> OLD.account_id) THEN
    RAISE EXCEPTION 'budget_line: a line keeps its version and account' USING ERRCODE = 'check_violation';
  END IF;
  -- The version's row lock: waits for a submission or a discard in flight, then sees its status.
  SELECT status, number, fiscal_year INTO v FROM public.budget_version
   WHERE tenant_id = line.tenant_id AND id = line.version_id FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'budget_line: its version % does not exist', line.version_id USING ERRCODE = 'check_violation';
  END IF;
  IF v.status <> 'BORRADOR' THEN
    RAISE EXCEPTION 'budget_version % of %: its lines change only while it is BORRADOR (BR-REP-015)', v.number, v.fiscal_year
      USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    SELECT role, family, code INTO a FROM public.account WHERE tenant_id = NEW.tenant_id AND id = NEW.account_id;
    IF a.role IS DISTINCT FROM 'POSTING' OR a.family NOT IN ('INCOME', 'COST', 'EXPENSE') THEN
      RAISE EXCEPTION 'budget_line: account % is not a posting account of families 4, 5 or 6 (BR-REP-014)', coalesce(a.code, '?')
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN line;
END
$$;

CREATE TRIGGER budget_line_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON budget_line
  FOR EACH ROW EXECUTE FUNCTION budget_line_guard();
CREATE TRIGGER budget_line_no_truncate_tg BEFORE TRUNCATE ON budget_line FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- isolation and grants ------------------------------------------------------------------------------------------------------------

ALTER TABLE budget_version ENABLE ROW LEVEL SECURITY;
ALTER TABLE budget_version FORCE ROW LEVEL SECURITY;
CREATE POLICY budget_version_isolation ON budget_version
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE budget_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE budget_line FORCE ROW LEVEL SECURITY;
CREATE POLICY budget_line_isolation ON budget_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-REP-012 inserts a version (and copies its lines); UC-REP-013 saves a draft (who and when) and replaces its lines; UC-REP-014,
-- UC-REP-015, UC-REP-023 and UC-REP-024 move its status. Nothing deletes a version.
GRANT SELECT ON budget_version TO bba_app;
GRANT INSERT (id, tenant_id, fiscal_year, number, based_on_id, reason, created_at, created_by, updated_at, updated_by)
  ON budget_version TO bba_app;
GRANT UPDATE (status, current_round_id, discarded_by, discarded_at, superseded_at, updated_at, updated_by, version)
  ON budget_version TO bba_app;
GRANT SELECT, DELETE ON budget_line TO bba_app;
GRANT INSERT (tenant_id, version_id, account_id, annual, m01, m02, m03, m04, m05, m06, m07, m08, m09, m10, m11, m12)
  ON budget_line TO bba_app;
GRANT UPDATE (annual, m01, m02, m03, m04, m05, m06, m07, m08, m09, m10, m11, m12) ON budget_line TO bba_app;
GRANT EXECUTE ON FUNCTION budget_version_may_approve(uuid, uuid) TO bba_app;
