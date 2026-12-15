-- The annual goal and the simulation, V270 T-BUD B4 (the user's approved T-BUD list, 2026-12-14, N-24 and N-29; ADR-0029). Owning module:
-- reporting (`reporting.rep`). Implements BR-REP-037 (a version's optional annual goal of the result before tax) and BR-REP-035 (the
-- parameters of the simulation a person saves with a draft or a segment, kept for the record and never recomputed); UC-REP-013, UC-REP-035,
-- UC-REP-037, UC-REP-045, UC-REP-046.
--
-- budget_version.goal: cents, any sign, |goal| <= 3 000 000 000 000 (Q30,000,000,000.00; V270 L30434), null when none. Set or cleared with a
--   draft's lines; a version made from a segment's approval and a draft copied from the version in force take the goal in force
--   (the application copies it at the insert, the guard leaves an inserted row alone).
-- budget_version.simulation and budget_segment.simulation: the parameters of the simulation, a JSON object, null when none. A segment has
--   no goal. The application refuses more than 64 KB (65 536 bytes of the compact text it received, UC-REP-013 E11); the check is the
--   backstop at twice that, since jsonb's own text adds a space after each colon and comma.
-- Both guards are restated whole (budget_version_guard as in rep_budget_segment, budget_segment_guard as in rep_budget_segment) with one
--   change each: a draft saved with its lines (the status staying BORRADOR) may also change `goal` and `simulation` (a segment
--   `simulation`); every other transition still leaves them as they were (the guards' "everything else stays" test).

-- ---- the columns -------------------------------------------------------------------------------------------------------------------

ALTER TABLE budget_version
  ADD COLUMN goal bigint,
  ADD COLUMN simulation jsonb,
  ADD CONSTRAINT budget_version_goal_ck CHECK (goal IS NULL OR goal BETWEEN -3000000000000 AND 3000000000000),
  ADD CONSTRAINT budget_version_simulation_ck CHECK (
    simulation IS NULL OR (jsonb_typeof(simulation) = 'object' AND octet_length(simulation::text) <= 131072));

ALTER TABLE budget_segment
  ADD COLUMN simulation jsonb,
  ADD CONSTRAINT budget_segment_simulation_ck CHECK (
    simulation IS NULL OR (jsonb_typeof(simulation) = 'object' AND octet_length(simulation::text) <= 131072));

-- ---- guards ------------------------------------------------------------------------------------------------------------------------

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
    -- BR-REP-037, BR-REP-035: a draft's save may set or clear its goal and the simulation that made its lines.
    own := own || ARRAY['goal', 'simulation'];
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

CREATE OR REPLACE FUNCTION budget_segment_guard() RETURNS trigger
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
    -- BR-REP-035: a draft segment's save may set or clear the simulation that made its lines.
    own := own || ARRAY['simulation'];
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

-- ---- grants ------------------------------------------------------------------------------------------------------------------------

-- A version is inserted with the goal it copies; a draft's save sets goal and simulation (UC-REP-013); a segment's, its simulation
-- (UC-REP-035). Nothing else widens: the version's other columns keep their grants.
GRANT INSERT (goal) ON budget_version TO bba_app;
GRANT UPDATE (goal, simulation) ON budget_version TO bba_app;
GRANT UPDATE (simulation) ON budget_segment TO bba_app;
