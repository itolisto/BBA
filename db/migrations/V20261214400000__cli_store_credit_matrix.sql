-- The store-credit instalment matrix, V270 build track T-AR, slice A1 (the user's approved list of 2026-12-14, `T-AR.md`; register
-- R-33, R-36, N-31). Owning module: partners (`partners.cli`): it owns only the matrix, which reads no sale. Implements: BR-CLI-019 (a
-- version's ranges: an amount ceiling giving the Souvenirs instalments of a first and of a second open purchase), BR-CLI-020 (the
-- versions, their states, one in the works and one in force, another person approves; R-36); UC-CLI-026..030.
--
-- The shape is the budget version's (`V20261209002300__rep_budget_version`, slice 18c), with ranges instead of lines:
--
-- store_credit_matrix: a numbered version (number unique per tenant), never deleted. Its guard holds the transitions:
--   - inserted BORRADOR at version 1 with the tenant's next number, naming at most the version in force (based_on_id; read FOR SHARE)
--     and no round, and naming it whenever the tenant has one;
--   - BORRADOR stays BORRADOR (a save of its ranges raises the version), goes EN_APROBACION naming a new OPEN STORE_CREDIT_MATRIX round
--     of the matrix whose SUBMIT step is by its creator, with a range at least, or DESCARTADA by its creator or by a user holding
--     store_credit_matrix.approve (an absent creator does not block the matrix);
--   - EN_APROBACION goes APROBADA (approved_at) only with that round APPROVED, back to BORRADOR only with it REJECTED;
--   - APROBADA goes REEMPLAZADA only when a newer version is APROBADA at commit (store_credit_matrix_superseded_tg, deferred); the
--     partial unique index store_credit_matrix_in_force_uq cannot be deferred, so the approval sets the version in force REEMPLAZADA
--     before the new one APROBADA;
--   - DESCARTADA and REEMPLAZADA are final; the number, the copy and the creator never change.
--   The round is read by current_round_id. The subject type STORE_CREDIT_MATRIX is admitted by the approval engine's registration
--   migration (ADR-0017, amendment for T-AR; db/CLAUDE.md, "Migrations"), never restated here: until it runs no matrix can be
--   submitted. The tie is one way (ADR-0017, amendment 3): nothing of partners sits on approval_round.
-- store_credit_matrix_range: (tenant_id, matrix_id, row_no), the ceiling in cents (1 to 10^12) and the instalments of a first and a
--   second purchase (1 to 120, V270 L28759). Written, changed and deleted only while its matrix is BORRADOR, under the matrix's row
--   lock. The ceilings strictly increase with the row number and the rows are numbered 1..n without gaps (V270 L28758): a deferred
--   check on the matrix runs at commit, once for a whole replacement. No standard columns of its own: replaced whole with its
--   draft, which carries who changed it and when (db/CLAUDE.md, "Tenancy").
--
-- Lock order (UC-CLI-026..030): a creation reads the matrix in force FOR SHARE; a change locks the matrix FOR NO KEY UPDATE, then its
-- ranges; a decision locks the matrix, then its round (ADR-0017, "Lock order"), then the matrix in force. A sale reads the matrix in
-- force without a lock (`partners.api.StoreCreditMatrices`).
--
-- Grants: store_credit_matrix_range gets DELETE (UC-CLI-028 replaces a draft's set); nothing deletes a matrix. The helper
-- store_credit_matrix_may_approve is an invoker function the matrix's guard calls as the writer, granted to bba_app (the pattern of
-- budget_version_may_approve). No definer function.

-- ---- store_credit_matrix ---------------------------------------------------------------------------------------------------------------

CREATE TABLE store_credit_matrix (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  number            integer     NOT NULL CONSTRAINT store_credit_matrix_number_ck CHECK (number >= 1),
  status            text        NOT NULL DEFAULT 'BORRADOR' CONSTRAINT store_credit_matrix_status_ck
                                  CHECK (status IN ('BORRADOR', 'EN_APROBACION', 'APROBADA', 'REEMPLAZADA', 'DESCARTADA')),
  -- The version in force this one copied (BR-CLI-020), null while none was in force.
  based_on_id       uuid,
  -- The matrix's last round (the open one while EN_APROBACION; the closed one after a decision).
  current_round_id  uuid,
  approved_at       timestamptz,
  discarded_by      uuid,
  discarded_at      timestamptz,
  superseded_at     timestamptz,
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT store_credit_matrix_based_on_self_ck CHECK (based_on_id IS DISTINCT FROM id),
  CONSTRAINT store_credit_matrix_discarded_ck CHECK (
    (status = 'DESCARTADA') = (discarded_by IS NOT NULL AND discarded_at IS NOT NULL)
    AND (status = 'DESCARTADA' OR (discarded_by IS NULL AND discarded_at IS NULL))),
  CONSTRAINT store_credit_matrix_superseded_ck CHECK ((status = 'REEMPLAZADA') = (superseded_at IS NOT NULL)),
  CONSTRAINT store_credit_matrix_approved_ck CHECK ((status IN ('APROBADA', 'REEMPLAZADA')) = (approved_at IS NOT NULL)),
  -- A matrix past its draft names the round that took it there.
  CONSTRAINT store_credit_matrix_round_ck CHECK (status IN ('BORRADOR', 'DESCARTADA') OR current_round_id IS NOT NULL),
  CONSTRAINT store_credit_matrix_tenant_id_uq UNIQUE (tenant_id, id),
  -- The list in number order (UC-CLI-026) and the next number (UC-CLI-027).
  CONSTRAINT store_credit_matrix_number_uq UNIQUE (tenant_id, number),
  CONSTRAINT store_credit_matrix_based_on_fk FOREIGN KEY (tenant_id, based_on_id) REFERENCES store_credit_matrix (tenant_id, id),
  CONSTRAINT store_credit_matrix_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id)
);

-- BR-CLI-020: one version in the works (UC-CLI-027 E2); also the read of the open one.
CREATE UNIQUE INDEX store_credit_matrix_open_uq ON store_credit_matrix (tenant_id) WHERE status IN ('BORRADOR', 'EN_APROBACION');
-- BR-CLI-020: one version in force; also its read (UC-CLI-026, the copy of UC-CLI-027, a sale's plan UC-SAL-003 A18).
CREATE UNIQUE INDEX store_credit_matrix_in_force_uq ON store_credit_matrix (tenant_id) WHERE status = 'APROBADA';
-- The foreign keys' indexes.
CREATE INDEX store_credit_matrix_based_on_idx ON store_credit_matrix (tenant_id, based_on_id) WHERE based_on_id IS NOT NULL;
CREATE INDEX store_credit_matrix_round_idx ON store_credit_matrix (tenant_id, current_round_id) WHERE current_round_id IS NOT NULL;

-- ---- store_credit_matrix_range ---------------------------------------------------------------------------------------------------------

CREATE TABLE store_credit_matrix_range (
  tenant_id        uuid     NOT NULL REFERENCES tenant (id),
  matrix_id        uuid     NOT NULL,
  row_no           smallint NOT NULL CONSTRAINT store_credit_matrix_range_row_ck CHECK (row_no BETWEEN 1 AND 30),
  -- Cents: the Souvenirs amount up to which the row applies (the first row whose ceiling is not below the amount).
  ceiling          bigint   NOT NULL CONSTRAINT store_credit_matrix_range_ceiling_ck CHECK (ceiling BETWEEN 1 AND 1000000000000),
  first_purchase   smallint NOT NULL CONSTRAINT store_credit_matrix_range_first_ck CHECK (first_purchase BETWEEN 1 AND 120),
  second_purchase  smallint NOT NULL CONSTRAINT store_credit_matrix_range_second_ck CHECK (second_purchase BETWEEN 1 AND 120),
  -- A matrix's ranges in row order (UC-CLI-026, a sale's instalments, UC-SAL-003 A18).
  CONSTRAINT store_credit_matrix_range_pk PRIMARY KEY (tenant_id, matrix_id, row_no),
  CONSTRAINT store_credit_matrix_range_matrix_fk FOREIGN KEY (tenant_id, matrix_id) REFERENCES store_credit_matrix (tenant_id, id)
);

-- ---- guards ------------------------------------------------------------------------------------------------------------------------------

-- BR-CLI-020: whether [p_user] is an active user of the company whose profile grants store_credit_matrix.approve (who may discard a
-- draft besides its creator).
CREATE FUNCTION store_credit_matrix_may_approve(p_tenant uuid, p_user uuid) RETURNS boolean
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT EXISTS (
    SELECT 1 FROM public.app_user u
      JOIN public.profile_permission p ON p.tenant_id = u.tenant_id AND p.profile_id = u.profile_id
                                      AND p.permission = 'store_credit_matrix.approve'
     WHERE u.tenant_id = p_tenant AND u.id = p_user AND u.active)
$$;

CREATE FUNCTION store_credit_matrix_guard() RETURNS trigger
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
    IF NEW.status <> 'BORRADOR' OR NEW.version <> 1 OR NEW.current_round_id IS NOT NULL OR NEW.approved_at IS NOT NULL
       OR NEW.discarded_by IS NOT NULL OR NEW.discarded_at IS NOT NULL OR NEW.superseded_at IS NOT NULL THEN
      RAISE EXCEPTION 'store_credit_matrix: a matrix is inserted BORRADOR at version 1, with no round (BR-CLI-020)'
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT max(number) INTO last_number FROM public.store_credit_matrix WHERE tenant_id = NEW.tenant_id;
    IF NEW.number <> coalesce(last_number, 0) + 1 THEN
      RAISE EXCEPTION 'store_credit_matrix: the next version must be number %', coalesce(last_number, 0) + 1
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.based_on_id IS NOT NULL THEN
      -- Shared until commit, so the version copied stays the one in force (an approval in flight replaces it first).
      SELECT status INTO base FROM public.store_credit_matrix WHERE tenant_id = NEW.tenant_id AND id = NEW.based_on_id FOR SHARE;
      IF base.status IS DISTINCT FROM 'APROBADA' THEN
        RAISE EXCEPTION 'store_credit_matrix: a new version copies the version in force (BR-CLI-020)' USING ERRCODE = 'check_violation';
      END IF;
    ELSIF EXISTS (SELECT 1 FROM public.store_credit_matrix WHERE tenant_id = NEW.tenant_id AND status = 'APROBADA') THEN
      RAISE EXCEPTION 'store_credit_matrix: a version is in force, so a new one copies it (BR-CLI-020)' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF OLD.status IN ('DESCARTADA', 'REEMPLAZADA') THEN
    RAISE EXCEPTION 'store_credit_matrix %: a % version never changes (BR-CLI-020)', OLD.number, OLD.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'store_credit_matrix %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.status = OLD.status THEN
    -- Only a draft is saved (its ranges replaced, UC-CLI-028): who and when, nothing else.
    IF OLD.status <> 'BORRADOR' THEN
      RAISE EXCEPTION 'store_credit_matrix %: a % version changes only its status (BR-CLI-020)', OLD.number, OLD.status
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'EN_APROBACION' THEN
    own := own || ARRAY['status', 'current_round_id'];
    -- BR-CLI-020, ADR-0017: a new open STORE_CREDIT_MATRIX round of this matrix, submitted by its creator; UC-CLI-029 E5: with a
    -- range at least (a range's write takes this row's lock first, store_credit_matrix_range_guard).
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round
     WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
    IF NEW.current_round_id IS NOT DISTINCT FROM OLD.current_round_id OR r.subject_type IS DISTINCT FROM 'STORE_CREDIT_MATRIX'
       OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN'
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                         AND actor_id = OLD.created_by) THEN
      RAISE EXCEPTION 'store_credit_matrix %: submitted only in a new open STORE_CREDIT_MATRIX round of its own, by its creator (BR-CLI-020)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.store_credit_matrix_range WHERE tenant_id = NEW.tenant_id AND matrix_id = NEW.id) THEN
      RAISE EXCEPTION 'store_credit_matrix %: submitted only with a range at least (UC-CLI-029)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'EN_APROBACION' AND NEW.status IN ('APROBADA', 'BORRADOR') THEN
    own := own || ARRAY['status'];
    IF NEW.status = 'APROBADA' THEN own := own || ARRAY['approved_at']; END IF;
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = OLD.current_round_id;
    IF NEW.status = 'APROBADA' AND r.status IS DISTINCT FROM 'APPROVED' THEN
      RAISE EXCEPTION 'store_credit_matrix %: APROBADA only with its round approved (BR-CLI-020)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status = 'BORRADOR' AND r.status IS DISTINCT FROM 'REJECTED' THEN
      RAISE EXCEPTION 'store_credit_matrix %: back to BORRADOR only with its round rejected (BR-CLI-020)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'DESCARTADA' THEN
    own := own || ARRAY['status', 'discarded_by', 'discarded_at'];
    -- BR-CLI-020: by its creator, or by a holder of store_credit_matrix.approve (an absent creator's draft does not block).
    IF NEW.discarded_by IS DISTINCT FROM OLD.created_by AND NOT public.store_credit_matrix_may_approve(NEW.tenant_id, NEW.discarded_by) THEN
      RAISE EXCEPTION 'store_credit_matrix %: discarded only by its creator or a holder of store_credit_matrix.approve (BR-CLI-020)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'REEMPLAZADA' THEN
    -- The newer version in force is checked at commit (store_credit_matrix_superseded_tg).
    own := own || ARRAY['status', 'superseded_at'];
  ELSE
    RAISE EXCEPTION 'store_credit_matrix %: % cannot go % (BR-CLI-020)', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;

  -- Everything else stays: the number, the copy, the creator, and the columns of the other transitions.
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'store_credit_matrix %: the change % -> % touches a column it may not (BR-CLI-020)', OLD.number, OLD.status,
      NEW.status USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER store_credit_matrix_guard_tg BEFORE INSERT OR UPDATE ON store_credit_matrix
  FOR EACH ROW EXECUTE FUNCTION store_credit_matrix_guard();
CREATE TRIGGER store_credit_matrix_no_delete_tg BEFORE DELETE ON store_credit_matrix FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER store_credit_matrix_no_truncate_tg BEFORE TRUNCATE ON store_credit_matrix
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- BR-CLI-020: a version is replaced only by a newer version in force at commit, set APROBADA in the same transaction.
CREATE FUNCTION store_credit_matrix_superseded() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.store_credit_matrix
                  WHERE tenant_id = NEW.tenant_id AND status = 'APROBADA' AND number > NEW.number) THEN
    RAISE EXCEPTION 'store_credit_matrix %: REEMPLAZADA only by a newer version in force (BR-CLI-020)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER store_credit_matrix_superseded_tg AFTER UPDATE OF status ON store_credit_matrix
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.status = 'REEMPLAZADA' AND OLD.status IS DISTINCT FROM 'REEMPLAZADA')
  EXECUTE FUNCTION store_credit_matrix_superseded();

-- BR-CLI-019, BR-CLI-020: a range is written, changed or deleted only while its matrix is a draft, under the matrix's row lock. Its
-- keys never change.
CREATE FUNCTION store_credit_matrix_range_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  rng public.store_credit_matrix_range;
  v record;
BEGIN
  rng := CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
  IF TG_OP = 'UPDATE' AND (NEW.tenant_id <> OLD.tenant_id OR NEW.matrix_id <> OLD.matrix_id OR NEW.row_no <> OLD.row_no) THEN
    RAISE EXCEPTION 'store_credit_matrix_range: a range keeps its matrix and row' USING ERRCODE = 'check_violation';
  END IF;
  -- The matrix's row lock: waits for a submission or a discard in flight, then sees its status.
  SELECT status, number INTO v FROM public.store_credit_matrix
   WHERE tenant_id = rng.tenant_id AND id = rng.matrix_id FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'store_credit_matrix_range: its matrix % does not exist', rng.matrix_id USING ERRCODE = 'check_violation';
  END IF;
  IF v.status <> 'BORRADOR' THEN
    RAISE EXCEPTION 'store_credit_matrix %: its ranges change only while it is BORRADOR (BR-CLI-020)', v.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN rng;
END
$$;

CREATE TRIGGER store_credit_matrix_range_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON store_credit_matrix_range
  FOR EACH ROW EXECUTE FUNCTION store_credit_matrix_range_guard();
CREATE TRIGGER store_credit_matrix_range_no_truncate_tg BEFORE TRUNCATE ON store_credit_matrix_range
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- BR-CLI-019: at commit, a matrix's ranges are numbered 1..n and their ceilings strictly increase (V270 L28758). It runs once per
-- matrix and statement-batch of changes (a whole replacement is one check), by a constraint trigger deferred to commit.
CREATE FUNCTION store_credit_matrix_range_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  m uuid := CASE WHEN TG_OP = 'DELETE' THEN OLD.matrix_id ELSE NEW.matrix_id END;
  t uuid := CASE WHEN TG_OP = 'DELETE' THEN OLD.tenant_id ELSE NEW.tenant_id END;
  n integer;
  top integer;
  bad integer;
BEGIN
  SELECT count(*), coalesce(max(row_no), 0) INTO n, top FROM public.store_credit_matrix_range WHERE tenant_id = t AND matrix_id = m;
  IF n <> top THEN
    RAISE EXCEPTION 'store_credit_matrix_range: the rows of matrix % are numbered 1..n without gaps (BR-CLI-019)', m
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) INTO bad FROM (
    SELECT ceiling > lag(ceiling) OVER (ORDER BY row_no) AS ok, lag(ceiling) OVER (ORDER BY row_no) AS previous
      FROM public.store_credit_matrix_range WHERE tenant_id = t AND matrix_id = m) x
   WHERE x.previous IS NOT NULL AND NOT x.ok;
  IF bad > 0 THEN
    RAISE EXCEPTION 'store_credit_matrix_range: the ceilings of matrix % strictly increase (BR-CLI-019)', m
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER store_credit_matrix_range_check_tg AFTER INSERT OR UPDATE OR DELETE ON store_credit_matrix_range
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION store_credit_matrix_range_check();

-- ---- isolation and grants ----------------------------------------------------------------------------------------------------------------

ALTER TABLE store_credit_matrix ENABLE ROW LEVEL SECURITY;
ALTER TABLE store_credit_matrix FORCE ROW LEVEL SECURITY;
CREATE POLICY store_credit_matrix_isolation ON store_credit_matrix
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE store_credit_matrix_range ENABLE ROW LEVEL SECURITY;
ALTER TABLE store_credit_matrix_range FORCE ROW LEVEL SECURITY;
CREATE POLICY store_credit_matrix_range_isolation ON store_credit_matrix_range
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-CLI-027 inserts a matrix (and copies its ranges); UC-CLI-028 saves a draft (who and when) and replaces its ranges; UC-CLI-029,
-- UC-CLI-030 and the discard move its status. Nothing deletes a matrix.
GRANT SELECT ON store_credit_matrix TO bba_app;
GRANT INSERT (id, tenant_id, number, based_on_id, created_at, created_by, updated_at, updated_by)
  ON store_credit_matrix TO bba_app;
GRANT UPDATE (status, current_round_id, approved_at, discarded_by, discarded_at, superseded_at, updated_at, updated_by, version)
  ON store_credit_matrix TO bba_app;
GRANT SELECT, DELETE ON store_credit_matrix_range TO bba_app;
GRANT INSERT (tenant_id, matrix_id, row_no, ceiling, first_purchase, second_purchase) ON store_credit_matrix_range TO bba_app;
GRANT UPDATE (ceiling, first_purchase, second_purchase) ON store_credit_matrix_range TO bba_app;
GRANT EXECUTE ON FUNCTION store_credit_matrix_may_approve(uuid, uuid) TO bba_app;
