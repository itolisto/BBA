-- The budget's segments, V270 T-BUD B2 (the user's approved T-BUD list, 2026-12-14; ADR-0029; ADR-0017 amendment 19 registered the subject
-- type BUDGET_SEGMENT, one step, in reg_v270_codes). Owning module: reporting (`reporting.rep`). Implements BR-REP-030 (a segment: cells
-- of one year a line manager or a preparer sends, no two open segments sharing a cell), BR-REP-031 (who edits, who approves: never an
-- editor), BR-REP-032 (the floor, the application's check) and the merge of an approved segment into a new version in force;
-- UC-REP-031..039. The approval constraints are not written here (db/CLAUDE.md: the registration migration is the orchestrator's).
--
-- budget_line_manager: who may prepare the cells of a business line, per company and not per year. Deletable (audited).
-- budget_segment: a year's numbered set of cells, kind INICIAL or AJUSTE. Never deleted. Its guard holds the transitions:
--   - inserted BORRADOR at version 1 with the next number of its year and no round;
--   - BORRADOR stays BORRADOR (a save of its lines raises the version), goes EN_APROBACION naming a new OPEN BUDGET_SEGMENT round of
--     the segment whose SUBMIT step is by one of its editors, with a line at least, or DESCARTADA by its creator or a holder of
--     budget.approve;
--   - EN_APROBACION goes APROBADA only with that round APPROVED and the version it made (merged_version_id, whose segment_id is this
--     one), back to BORRADOR only with it REJECTED (a new submission then opens another round);
--   - APROBADA and DESCARTADA are final; the year, number, kind, scope, base and creator never change.
-- budget_segment_line: one per cell and segment (NULLS NOT DISTINCT, as budget_line); `before_m01..12` is the amount in force when it
--   was saved (0 for a cell the version in force does not carry), `m01..m12` the amount sent. Written only while its segment is
--   BORRADOR, under the segment's row lock (budget_segment_line_guard takes it FOR NO KEY UPDATE). That no two open segments of a year
--   share a cell is the application's check under the year's advisory lock (BR-REP-030), as the open version of a year was.
-- budget_segment_editor: who saved the segment (BR-REP-031); the approval engine bars each of them from approving it (recordEdit).
-- budget_version: + segment_id, the segment whose approval made it. The open-version index now leaves such versions out: a segment's
--   version is inserted BORRADOR (copying the version in force), the version in force goes REEMPLAZADA and the new one APROBADA, all in
--   the transaction of the approval; budget_version_segment_tg refuses a commit that leaves one of them any other way.
-- Standard columns: budget_line_manager has no updated_*/version (a row is inserted or deleted, never changed); budget_segment_line and
--   budget_segment_editor are written with their segment and carry no who/when of their own but the editor's created_at (as budget_line).
--
-- Lock order: the segment FOR NO KEY UPDATE (If-Match), then its round (the engine's), then the year's advisory lock, then the version
-- in force and the year's periods FOR SHARE (as UC-REP-015).

-- ---- budget_line_manager ------------------------------------------------------------------------------------------------------------

CREATE TABLE budget_line_manager (
  id               uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  business_line_id uuid        NOT NULL,
  user_id          uuid        NOT NULL,
  created_by       uuid        NOT NULL,
  created_at       timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT budget_line_manager_uq UNIQUE (tenant_id, business_line_id, user_id),
  CONSTRAINT budget_line_manager_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT budget_line_manager_user_fk FOREIGN KEY (tenant_id, user_id) REFERENCES app_user (tenant_id, id)
);

-- A user's lines (the segment's permission checks) and the foreign keys' index of the unique constraint's other order.
CREATE INDEX budget_line_manager_user_idx ON budget_line_manager (tenant_id, user_id);

-- ---- budget_segment -----------------------------------------------------------------------------------------------------------------

CREATE TABLE budget_segment (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  fiscal_year       integer     NOT NULL CONSTRAINT budget_segment_fiscal_year_ck CHECK (fiscal_year BETWEEN 2000 AND 2999),
  number            integer     NOT NULL CONSTRAINT budget_segment_number_ck CHECK (number >= 1),
  kind              text        NOT NULL CONSTRAINT budget_segment_kind_ck CHECK (kind IN ('INICIAL', 'AJUSTE')),
  status            text        NOT NULL DEFAULT 'BORRADOR' CONSTRAINT budget_segment_status_ck
                                  CHECK (status IN ('BORRADOR', 'EN_APROBACION', 'APROBADA', 'DESCARTADA')),
  scope             text        NOT NULL CONSTRAINT budget_segment_scope_ck
                                  CHECK (btrim(scope) = scope AND char_length(scope) BETWEEN 1 AND 300),
  -- The version in force when the segment was created (null when the year had none), kept for the record: BR-REP-030 compares each
  -- cell's `before` with the version in force at the approval, not this.
  based_on_id       uuid,
  current_round_id  uuid,
  merged_version_id uuid,
  discarded_by      uuid,
  discarded_at      timestamptz,
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT budget_segment_discarded_ck CHECK (
    (status = 'DESCARTADA') = (discarded_by IS NOT NULL AND discarded_at IS NOT NULL)),
  CONSTRAINT budget_segment_round_ck CHECK (status IN ('BORRADOR', 'DESCARTADA') OR current_round_id IS NOT NULL),
  CONSTRAINT budget_segment_merged_ck CHECK ((status = 'APROBADA') = (merged_version_id IS NOT NULL)),
  CONSTRAINT budget_segment_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT budget_segment_year_number_uq UNIQUE (tenant_id, fiscal_year, number),
  CONSTRAINT budget_segment_based_on_fk FOREIGN KEY (tenant_id, based_on_id) REFERENCES budget_version (tenant_id, id),
  CONSTRAINT budget_segment_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT budget_segment_merged_fk FOREIGN KEY (tenant_id, merged_version_id) REFERENCES budget_version (tenant_id, id)
);

-- The year's list by status (UC-REP-032) and the open segments of a year (BR-REP-030's overlap check).
CREATE INDEX budget_segment_year_idx ON budget_segment (tenant_id, fiscal_year, status, number);
CREATE INDEX budget_segment_based_on_idx ON budget_segment (tenant_id, based_on_id) WHERE based_on_id IS NOT NULL;
CREATE INDEX budget_segment_round_idx ON budget_segment (tenant_id, current_round_id) WHERE current_round_id IS NOT NULL;
CREATE INDEX budget_segment_merged_idx ON budget_segment (tenant_id, merged_version_id) WHERE merged_version_id IS NOT NULL;

-- ---- budget_segment_line and its editors ------------------------------------------------------------------------------------------

CREATE TABLE budget_segment_line (
  id               uuid    PRIMARY KEY DEFAULT uuidv7(),
  tenant_id        uuid    NOT NULL REFERENCES tenant (id),
  segment_id       uuid    NOT NULL,
  account_id       uuid    NOT NULL,
  cost_center_id   uuid,
  business_line_id uuid,
  before_m01 bigint NOT NULL CONSTRAINT budget_segment_line_b01_ck CHECK (before_m01 BETWEEN -30000000000 AND 30000000000),
  before_m02 bigint NOT NULL CONSTRAINT budget_segment_line_b02_ck CHECK (before_m02 BETWEEN -30000000000 AND 30000000000),
  before_m03 bigint NOT NULL CONSTRAINT budget_segment_line_b03_ck CHECK (before_m03 BETWEEN -30000000000 AND 30000000000),
  before_m04 bigint NOT NULL CONSTRAINT budget_segment_line_b04_ck CHECK (before_m04 BETWEEN -30000000000 AND 30000000000),
  before_m05 bigint NOT NULL CONSTRAINT budget_segment_line_b05_ck CHECK (before_m05 BETWEEN -30000000000 AND 30000000000),
  before_m06 bigint NOT NULL CONSTRAINT budget_segment_line_b06_ck CHECK (before_m06 BETWEEN -30000000000 AND 30000000000),
  before_m07 bigint NOT NULL CONSTRAINT budget_segment_line_b07_ck CHECK (before_m07 BETWEEN -30000000000 AND 30000000000),
  before_m08 bigint NOT NULL CONSTRAINT budget_segment_line_b08_ck CHECK (before_m08 BETWEEN -30000000000 AND 30000000000),
  before_m09 bigint NOT NULL CONSTRAINT budget_segment_line_b09_ck CHECK (before_m09 BETWEEN -30000000000 AND 30000000000),
  before_m10 bigint NOT NULL CONSTRAINT budget_segment_line_b10_ck CHECK (before_m10 BETWEEN -30000000000 AND 30000000000),
  before_m11 bigint NOT NULL CONSTRAINT budget_segment_line_b11_ck CHECK (before_m11 BETWEEN -30000000000 AND 30000000000),
  before_m12 bigint NOT NULL CONSTRAINT budget_segment_line_b12_ck CHECK (before_m12 BETWEEN -30000000000 AND 30000000000),
  m01 bigint NOT NULL CONSTRAINT budget_segment_line_m01_ck CHECK (m01 BETWEEN -30000000000 AND 30000000000),
  m02 bigint NOT NULL CONSTRAINT budget_segment_line_m02_ck CHECK (m02 BETWEEN -30000000000 AND 30000000000),
  m03 bigint NOT NULL CONSTRAINT budget_segment_line_m03_ck CHECK (m03 BETWEEN -30000000000 AND 30000000000),
  m04 bigint NOT NULL CONSTRAINT budget_segment_line_m04_ck CHECK (m04 BETWEEN -30000000000 AND 30000000000),
  m05 bigint NOT NULL CONSTRAINT budget_segment_line_m05_ck CHECK (m05 BETWEEN -30000000000 AND 30000000000),
  m06 bigint NOT NULL CONSTRAINT budget_segment_line_m06_ck CHECK (m06 BETWEEN -30000000000 AND 30000000000),
  m07 bigint NOT NULL CONSTRAINT budget_segment_line_m07_ck CHECK (m07 BETWEEN -30000000000 AND 30000000000),
  m08 bigint NOT NULL CONSTRAINT budget_segment_line_m08_ck CHECK (m08 BETWEEN -30000000000 AND 30000000000),
  m09 bigint NOT NULL CONSTRAINT budget_segment_line_m09_ck CHECK (m09 BETWEEN -30000000000 AND 30000000000),
  m10 bigint NOT NULL CONSTRAINT budget_segment_line_m10_ck CHECK (m10 BETWEEN -30000000000 AND 30000000000),
  m11 bigint NOT NULL CONSTRAINT budget_segment_line_m11_ck CHECK (m11 BETWEEN -30000000000 AND 30000000000),
  m12 bigint NOT NULL CONSTRAINT budget_segment_line_m12_ck CHECK (m12 BETWEEN -30000000000 AND 30000000000),
  CONSTRAINT budget_segment_line_segment_fk FOREIGN KEY (tenant_id, segment_id) REFERENCES budget_segment (tenant_id, id),
  CONSTRAINT budget_segment_line_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT budget_segment_line_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT budget_segment_line_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  -- One line per cell of a segment, "Sin asignar" equal to "Sin asignar" (BR-REP-014), as budget_line.
  CONSTRAINT budget_segment_line_cell_uq UNIQUE NULLS NOT DISTINCT (tenant_id, segment_id, account_id, cost_center_id, business_line_id)
);

-- The overlap check reads a cell across the year's open segments; the foreign keys' indexes.
CREATE INDEX budget_segment_line_account_idx ON budget_segment_line (tenant_id, account_id);
CREATE INDEX budget_segment_line_cost_center_idx ON budget_segment_line (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX budget_segment_line_business_line_idx ON budget_segment_line (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;

CREATE TABLE budget_segment_editor (
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  segment_id  uuid        NOT NULL,
  user_id     uuid        NOT NULL,
  created_at  timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT budget_segment_editor_pk PRIMARY KEY (tenant_id, segment_id, user_id),
  CONSTRAINT budget_segment_editor_segment_fk FOREIGN KEY (tenant_id, segment_id) REFERENCES budget_segment (tenant_id, id),
  CONSTRAINT budget_segment_editor_user_fk FOREIGN KEY (tenant_id, user_id) REFERENCES app_user (tenant_id, id)
);
-- The segments a person saved (UC-REP-032, a line manager without `budget.read`); also the user foreign key's index.
CREATE INDEX budget_segment_editor_user_idx ON budget_segment_editor (tenant_id, user_id);

-- ---- budget_version: the segment that made it -----------------------------------------------------------------------------------------

ALTER TABLE budget_version
  ADD COLUMN segment_id uuid,
  ADD CONSTRAINT budget_version_segment_fk FOREIGN KEY (tenant_id, segment_id) REFERENCES budget_segment (tenant_id, id);
-- One segment makes one version; this is also the foreign key's index.
CREATE UNIQUE INDEX budget_version_segment_uq ON budget_version (tenant_id, segment_id) WHERE segment_id IS NOT NULL;

-- BR-REP-015: one whole version in the works per year; a segment's version is never in the works past its approval's transaction.
DROP INDEX budget_version_open_uq;
CREATE UNIQUE INDEX budget_version_open_uq ON budget_version (tenant_id, fiscal_year)
  WHERE status IN ('BORRADOR', 'EN_APROBACION') AND segment_id IS NULL;

-- ---- guards -------------------------------------------------------------------------------------------------------------------------

-- The version's guard, restated whole (budget_line's cells and the first 18c rules stay): a version with a segment_id is inserted
-- BORRADOR copying the version in force (or none when the year had none), from a segment in approval whose round is APPROVED, and goes
-- BORRADOR -> APROBADA at once naming that round; it never goes through EN_APROBACION.
CREATE OR REPLACE FUNCTION budget_version_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[] := ARRAY['updated_at', 'updated_by', 'version'];
  last_number integer;
  base record;
  r record;
  s record;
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
    IF NEW.segment_id IS NOT NULL THEN
      -- BR-REP-030: the version a segment's approval makes, from that segment in approval with its round approved.
      SELECT g.fiscal_year, g.status, g.current_round_id INTO s FROM public.budget_segment g
       WHERE g.tenant_id = NEW.tenant_id AND g.id = NEW.segment_id;
      IF s.fiscal_year IS DISTINCT FROM NEW.fiscal_year OR s.status IS DISTINCT FROM 'EN_APROBACION'
         OR NOT EXISTS (SELECT 1 FROM public.approval_round
                         WHERE tenant_id = NEW.tenant_id AND id = s.current_round_id AND subject_type = 'BUDGET_SEGMENT'
                           AND subject_id = NEW.segment_id AND status = 'APPROVED') THEN
        RAISE EXCEPTION 'budget_version: a segment''s version comes from that segment in approval with its round approved (BR-REP-030)'
          USING ERRCODE = 'check_violation';
      END IF;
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
    IF OLD.segment_id IS NOT NULL THEN
      RAISE EXCEPTION 'budget_version % of %: a segment''s version is never submitted (BR-REP-030)', OLD.number, OLD.fiscal_year
        USING ERRCODE = 'check_violation';
    END IF;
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
  ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'APROBADA' THEN
    -- BR-REP-030: only a segment's version, at once, naming its segment's approved round.
    own := own || ARRAY['status', 'current_round_id'];
    IF OLD.segment_id IS NULL OR NOT EXISTS (
         SELECT 1 FROM public.budget_segment g
           JOIN public.approval_round a ON a.tenant_id = g.tenant_id AND a.id = g.current_round_id
          WHERE g.tenant_id = NEW.tenant_id AND g.id = OLD.segment_id AND g.status = 'EN_APROBACION'
            AND a.id = NEW.current_round_id AND a.subject_type = 'BUDGET_SEGMENT' AND a.subject_id = g.id AND a.status = 'APPROVED') THEN
      RAISE EXCEPTION 'budget_version % of %: BORRADOR cannot go APROBADA, only a segment''s version with its round approved does (BR-REP-030)',
        OLD.number, OLD.fiscal_year USING ERRCODE = 'check_violation';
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
    IF OLD.segment_id IS NOT NULL THEN
      RAISE EXCEPTION 'budget_version % of %: a segment''s version is never discarded (BR-REP-030)', OLD.number, OLD.fiscal_year
        USING ERRCODE = 'check_violation';
    END IF;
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

  -- Everything else stays: the year, number, copy, reason, creator, segment, and the columns of the other transitions.
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'budget_version % of %: the change % -> % touches a column it may not (BR-REP-015)', OLD.number, OLD.fiscal_year,
      OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- BR-REP-030: a version inserted for a segment ends the transaction in force (or replaced by a later one): it is never left in the works.
CREATE FUNCTION budget_version_segment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v record;
BEGIN
  SELECT number, fiscal_year, status INTO v FROM public.budget_version WHERE tenant_id = NEW.tenant_id AND id = NEW.id;
  IF v.status NOT IN ('APROBADA', 'REEMPLAZADA') THEN
    RAISE EXCEPTION 'budget_version % of %: a segment''s version is in force at commit (BR-REP-030)', v.number, v.fiscal_year
      USING ERRCODE = 'check_violation';
  END IF;
  -- Neither the version nor its segment changes state alone: the segment is APROBADA and names this version.
  IF NOT EXISTS (SELECT 1 FROM public.budget_segment
                  WHERE tenant_id = NEW.tenant_id AND id = NEW.segment_id AND status = 'APROBADA' AND merged_version_id = NEW.id) THEN
    RAISE EXCEPTION 'budget_version % of %: its segment is not APROBADA with this version merged (BR-REP-030)', v.number, v.fiscal_year
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER budget_version_segment_tg AFTER INSERT ON budget_version
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.segment_id IS NOT NULL)
  EXECUTE FUNCTION budget_version_segment_check();

-- BR-REP-031: the segment's guard (the transitions above).
CREATE FUNCTION budget_segment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[] := ARRAY['updated_at', 'updated_by', 'version'];
  last_number integer;
  r record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'BORRADOR' OR NEW.version <> 1 OR NEW.current_round_id IS NOT NULL OR NEW.merged_version_id IS NOT NULL
       OR NEW.discarded_by IS NOT NULL OR NEW.discarded_at IS NOT NULL THEN
      RAISE EXCEPTION 'budget_segment: a segment is inserted BORRADOR at version 1, with no round (BR-REP-030)'
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT max(number) INTO last_number FROM public.budget_segment
     WHERE tenant_id = NEW.tenant_id AND fiscal_year = NEW.fiscal_year;
    IF NEW.number <> coalesce(last_number, 0) + 1 THEN
      RAISE EXCEPTION 'budget_segment: segment % of % must be number %', NEW.number, NEW.fiscal_year, coalesce(last_number, 0) + 1
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF OLD.status IN ('DESCARTADA', 'APROBADA') THEN
    RAISE EXCEPTION 'budget_segment % of %: a % segment never changes (BR-REP-030)', OLD.number, OLD.fiscal_year, OLD.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'budget_segment % of %: version goes up by one', OLD.number, OLD.fiscal_year USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.status = OLD.status THEN
    IF OLD.status <> 'BORRADOR' THEN
      RAISE EXCEPTION 'budget_segment % of %: a % segment changes only its status (BR-REP-030)', OLD.number, OLD.fiscal_year,
        OLD.status USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'EN_APROBACION' THEN
    own := own || ARRAY['status', 'current_round_id'];
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
    IF NEW.current_round_id IS NOT DISTINCT FROM OLD.current_round_id OR r.subject_type IS DISTINCT FROM 'BUDGET_SEGMENT'
       OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN'
       OR NOT EXISTS (SELECT 1 FROM public.approval_step st
                       JOIN public.budget_segment_editor e ON e.tenant_id = st.tenant_id AND e.segment_id = NEW.id AND e.user_id = st.actor_id
                      WHERE st.tenant_id = NEW.tenant_id AND st.round_id = NEW.current_round_id AND st.kind = 'SUBMIT') THEN
      RAISE EXCEPTION 'budget_segment % of %: submitted only in a new open BUDGET_SEGMENT round of its own, by an editor (BR-REP-031)',
        OLD.number, OLD.fiscal_year USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.budget_segment_line WHERE tenant_id = NEW.tenant_id AND segment_id = NEW.id) THEN
      RAISE EXCEPTION 'budget_segment % of %: submitted only with a line at least (UC-REP-036)', OLD.number, OLD.fiscal_year
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'EN_APROBACION' AND NEW.status = 'APROBADA' THEN
    own := own || ARRAY['status', 'merged_version_id'];
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = OLD.current_round_id;
    IF r.status IS DISTINCT FROM 'APPROVED' OR NOT EXISTS (
         SELECT 1 FROM public.budget_version v
          WHERE v.tenant_id = NEW.tenant_id AND v.id = NEW.merged_version_id AND v.segment_id = NEW.id
            AND v.fiscal_year = NEW.fiscal_year) THEN
      RAISE EXCEPTION 'budget_segment % of %: APROBADA only with its round approved and the version it made (BR-REP-030)',
        OLD.number, OLD.fiscal_year USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'EN_APROBACION' AND NEW.status = 'BORRADOR' THEN
    own := own || ARRAY['status'];
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = OLD.current_round_id;
    IF r.status IS DISTINCT FROM 'REJECTED' THEN
      RAISE EXCEPTION 'budget_segment % of %: back to BORRADOR only with its round rejected (BR-REP-031)', OLD.number,
        OLD.fiscal_year USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'DESCARTADA' THEN
    own := own || ARRAY['status', 'discarded_by', 'discarded_at'];
    IF NEW.discarded_by IS DISTINCT FROM OLD.created_by AND NOT public.budget_version_may_approve(NEW.tenant_id, NEW.discarded_by) THEN
      RAISE EXCEPTION 'budget_segment % of %: discarded only by its creator or a holder of budget.approve (BR-REP-031)', OLD.number,
        OLD.fiscal_year USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'budget_segment % of %: % cannot go % (BR-REP-030)', OLD.number, OLD.fiscal_year, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;

  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'budget_segment % of %: the change % -> % touches a column it may not (BR-REP-030)', OLD.number, OLD.fiscal_year,
      OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER budget_segment_guard_tg BEFORE INSERT OR UPDATE ON budget_segment
  FOR EACH ROW EXECUTE FUNCTION budget_segment_guard();
CREATE TRIGGER budget_segment_no_delete_tg BEFORE DELETE ON budget_segment FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER budget_segment_no_truncate_tg BEFORE TRUNCATE ON budget_segment FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- BR-REP-030: a segment's line is written, changed or deleted only while its segment is a draft, under the segment's row lock; its
-- account a posting account. Its keys never change.
CREATE FUNCTION budget_segment_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  line public.budget_segment_line;
  g record;
  a record;
BEGIN
  line := CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
  IF TG_OP = 'UPDATE' AND (NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.segment_id <> OLD.segment_id
                           OR NEW.account_id <> OLD.account_id
                           OR NEW.cost_center_id IS DISTINCT FROM OLD.cost_center_id
                           OR NEW.business_line_id IS DISTINCT FROM OLD.business_line_id) THEN
    RAISE EXCEPTION 'budget_segment_line: a line keeps its segment, account and dimensions' USING ERRCODE = 'check_violation';
  END IF;
  SELECT status, number, fiscal_year INTO g FROM public.budget_segment
   WHERE tenant_id = line.tenant_id AND id = line.segment_id FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'budget_segment_line: its segment % does not exist', line.segment_id USING ERRCODE = 'check_violation';
  END IF;
  IF g.status <> 'BORRADOR' THEN
    RAISE EXCEPTION 'budget_segment % of %: its lines change only while it is BORRADOR (BR-REP-030)', g.number, g.fiscal_year
      USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    SELECT role, code INTO a FROM public.account WHERE tenant_id = NEW.tenant_id AND id = NEW.account_id;
    IF a.role IS DISTINCT FROM 'POSTING' THEN
      RAISE EXCEPTION 'budget_segment_line: account % is not a posting account (BR-REP-030)', coalesce(a.code, '?')
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN line;
END
$$;

CREATE TRIGGER budget_segment_line_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON budget_segment_line
  FOR EACH ROW EXECUTE FUNCTION budget_segment_line_guard();
CREATE TRIGGER budget_segment_line_no_truncate_tg BEFORE TRUNCATE ON budget_segment_line FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- BR-REP-031: an editor is written once while the segment is a draft and never changed or removed.
CREATE FUNCTION budget_segment_editor_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  g record;
BEGIN
  SELECT status, number, fiscal_year INTO g FROM public.budget_segment
   WHERE tenant_id = NEW.tenant_id AND id = NEW.segment_id FOR NO KEY UPDATE;
  IF NOT FOUND OR g.status <> 'BORRADOR' THEN
    RAISE EXCEPTION 'budget_segment_editor: editors are added only while the segment is BORRADOR (BR-REP-031)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER budget_segment_editor_guard_tg BEFORE INSERT ON budget_segment_editor
  FOR EACH ROW EXECUTE FUNCTION budget_segment_editor_guard();
CREATE TRIGGER budget_segment_editor_no_change_tg BEFORE UPDATE OR DELETE ON budget_segment_editor
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER budget_segment_editor_no_truncate_tg BEFORE TRUNCATE ON budget_segment_editor
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- isolation and grants ------------------------------------------------------------------------------------------------------------

ALTER TABLE budget_line_manager ENABLE ROW LEVEL SECURITY;
ALTER TABLE budget_line_manager FORCE ROW LEVEL SECURITY;
CREATE POLICY budget_line_manager_isolation ON budget_line_manager
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE budget_segment ENABLE ROW LEVEL SECURITY;
ALTER TABLE budget_segment FORCE ROW LEVEL SECURITY;
CREATE POLICY budget_segment_isolation ON budget_segment
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE budget_segment_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE budget_segment_line FORCE ROW LEVEL SECURITY;
CREATE POLICY budget_segment_line_isolation ON budget_segment_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE budget_segment_editor ENABLE ROW LEVEL SECURITY;
ALTER TABLE budget_segment_editor FORCE ROW LEVEL SECURITY;
CREATE POLICY budget_segment_editor_isolation ON budget_segment_editor
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-REP-031 assigns and removes line managers; UC-REP-034 inserts a segment, UC-REP-035 replaces its lines (and saves it), UC-REP-036..039
-- move its status; UC-REP-037 inserts the version the segment makes (with its segment_id) and copies the lines.
GRANT SELECT, DELETE ON budget_line_manager TO bba_app;
GRANT INSERT (id, tenant_id, business_line_id, user_id, created_by, created_at) ON budget_line_manager TO bba_app;
GRANT SELECT ON budget_segment TO bba_app;
GRANT INSERT (id, tenant_id, fiscal_year, number, kind, scope, based_on_id, created_at, created_by, updated_at, updated_by)
  ON budget_segment TO bba_app;
GRANT UPDATE (status, current_round_id, merged_version_id, discarded_by, discarded_at, updated_at, updated_by, version)
  ON budget_segment TO bba_app;
GRANT SELECT, DELETE ON budget_segment_line TO bba_app;
GRANT INSERT (tenant_id, segment_id, account_id, cost_center_id, business_line_id,
              before_m01, before_m02, before_m03, before_m04, before_m05, before_m06, before_m07, before_m08, before_m09, before_m10,
              before_m11, before_m12, m01, m02, m03, m04, m05, m06, m07, m08, m09, m10, m11, m12) ON budget_segment_line TO bba_app;
GRANT UPDATE (before_m01, before_m02, before_m03, before_m04, before_m05, before_m06, before_m07, before_m08, before_m09, before_m10,
              before_m11, before_m12, m01, m02, m03, m04, m05, m06, m07, m08, m09, m10, m11, m12) ON budget_segment_line TO bba_app;
GRANT SELECT, INSERT ON budget_segment_editor TO bba_app;
GRANT INSERT (segment_id) ON budget_version TO bba_app;
