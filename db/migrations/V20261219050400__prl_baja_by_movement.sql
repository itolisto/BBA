-- Slice HR-1 stage 3 of T-PRL-HR (V338 parity build, 2026-12-19): UC-PRL-009 is retired, a file ends only by an authorised Baja.
-- Owning module: payroll. Implements: BR-PRL-019 (a file ends by an authorised Baja), BR-PRL-071 (the run's approval authorises the
-- fortnight's movements; a Baja and its file move together), BR-PRL-022 (a guard's post is accepted for a registered hire, UC-PRL-008).
-- Source: docs/decisions/lists/v338/T-PRL-HR.md, HR-1 "Entities" and "Design"; RECONCILE.md contract 1. Stamp from HR-1's range (RECONCILE
-- section 4), past main's latest at the final rebase.
-- Starting texts, each restated WHOLE from its newest live text: `payroll_employee_guard` is V20261219050200's (the only change: ACTIVO ->
-- BAJA needs an AUTORIZADA Baja movement of the file whose date is the termination date), `payroll_personnel_movement_agree` is
-- V20261219050200's (the only change: an authorised Baja's file is BAJA by the end of the transaction, as an authorised Alta's is
-- active), `payroll_post_assignment_guard` is V20261211170400's, its only definition (the only change: a file `ALTA_REGISTRADA` takes a
-- post, as an operation and not pay: UC-PRL-008, the list's "Design"). No table, column, index, grant or data changes.

CREATE OR REPLACE FUNCTION payroll_employee_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  first_from date;
  last_from  date;
  post_first date;
  post_last  date;
  post_end   date;
  post_open  boolean;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 OR NEW.status NOT IN ('ACTIVO', 'ALTA_REGISTRADA') THEN
      RAISE EXCEPTION 'payroll_employee %: a new file is ACTIVO (the initial load) or ALTA_REGISTRADA (a hire), at version 1 (BR-PRL-019)',
        NEW.employee_code USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.employee_id <> OLD.employee_id
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_employee %: id, tenant, employee and creation never change', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_employee %: version goes up by one', OLD.employee_code USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'BAJA' THEN
    RAISE EXCEPTION 'payroll_employee %: a terminated file never changes (BR-PRL-019)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'ALTA_RETIRADA' THEN
    RAISE EXCEPTION 'payroll_employee %: the file of a withdrawn Alta never changes (BR-PRL-071)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'ACTIVO' AND NEW.status NOT IN ('ACTIVO', 'BAJA') THEN
    RAISE EXCEPTION 'payroll_employee %: an active file is terminated, never hired again (BR-PRL-019)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'ACTIVO' AND NEW.status = 'BAJA' AND NOT EXISTS (
       SELECT 1 FROM public.payroll_personnel_movement m
        WHERE m.tenant_id = NEW.tenant_id AND m.payroll_employee_id = NEW.id AND m.kind = 'BAJA' AND m.status = 'AUTORIZADA'
          AND m.effective_from = NEW.termination_date
        FOR SHARE) THEN
    -- The Baja movement is the authority (UC-PRL-009 is retired): the file ends only with an authorised Baja, on its date (BR-PRL-019, BR-PRL-071).
    RAISE EXCEPTION 'payroll_employee %: an active file is terminated only with its authorised Baja, on its date (BR-PRL-019, BR-PRL-071)',
      OLD.employee_code USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'ALTA_REGISTRADA' AND NEW.status <> 'ALTA_REGISTRADA' THEN
    -- The hire movement is the authority: authorised with the run it activates the file, withdrawn it retires it (BR-PRL-071).
    IF NEW.status NOT IN ('ACTIVO', 'ALTA_RETIRADA') OR NOT EXISTS (
         SELECT 1 FROM public.payroll_personnel_movement m
          WHERE m.tenant_id = NEW.tenant_id AND m.payroll_employee_id = NEW.id AND m.kind = 'ALTA'
            AND m.status = CASE NEW.status WHEN 'ACTIVO' THEN 'AUTORIZADA' ELSE 'RETIRADA' END
          FOR SHARE)
       OR (NEW.status = 'ACTIVO' AND NOT EXISTS (
         SELECT 1 FROM public.payroll_salary s
          WHERE s.tenant_id = NEW.tenant_id AND s.payroll_employee_id = NEW.id AND s.kind = 'INGRESO')) THEN
      RAISE EXCEPTION 'payroll_employee %: a registered hire becomes active with its authorised Alta and withdrawn with its withdrawn one (BR-PRL-071)',
        OLD.employee_code USING ERRCODE = 'check_violation';
    END IF;
  END IF;

  SELECT min(s.valid_from), max(s.valid_from) INTO first_from, last_from
    FROM public.payroll_salary s
   WHERE s.tenant_id = NEW.tenant_id AND s.payroll_employee_id = NEW.id;
  IF first_from IS NOT NULL AND NEW.hire_date > first_from THEN
    RAISE EXCEPTION 'payroll_employee %: no salary before the hire (BR-PRL-020)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'BAJA' AND last_from IS NOT NULL AND NEW.termination_date < last_from THEN
    RAISE EXCEPTION 'payroll_employee %: ended before its latest salary (BR-PRL-019)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;

  SELECT min(a.valid_from), max(a.valid_from), max(a.valid_to), bool_or(a.valid_to IS NULL)
    INTO post_first, post_last, post_end, post_open
    FROM public.payroll_post_assignment a
   WHERE a.tenant_id = NEW.tenant_id AND a.payroll_employee_id = NEW.id;
  IF post_first IS NOT NULL AND NEW.hire_date > post_first THEN
    RAISE EXCEPTION 'payroll_employee %: no post before the hire (BR-PRL-022)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF post_open AND NEW.scheme IS DISTINCT FROM 'TURNOS' THEN
    RAISE EXCEPTION 'payroll_employee %: a guard with a post stays in TURNOS (BR-PRL-022)', OLD.employee_code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'BAJA' AND (post_open OR NEW.termination_date < post_last OR NEW.termination_date < post_end) THEN
    RAISE EXCEPTION 'payroll_employee %: the termination ends the post first, on or after its start (BR-PRL-019, BR-PRL-022)',
      OLD.employee_code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE OR REPLACE FUNCTION payroll_personnel_movement_agree() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  file_status text;
BEGIN
  IF NEW.kind = 'BAJA' AND NEW.status = 'AUTORIZADA' AND OLD.status IS DISTINCT FROM NEW.status THEN
    SELECT f.status INTO file_status FROM public.payroll_employee f WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id;
    IF file_status IS DISTINCT FROM 'BAJA' THEN
      RAISE EXCEPTION 'payroll_personnel_movement %: the authorised Baja and its file move together (BR-PRL-071)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.kind = 'ALTA' AND NEW.status IN ('AUTORIZADA', 'RETIRADA') AND OLD.status IS DISTINCT FROM NEW.status THEN
    SELECT f.status INTO file_status FROM public.payroll_employee f WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id;
    IF file_status IS NULL
       OR (NEW.status = 'AUTORIZADA' AND file_status NOT IN ('ACTIVO', 'BAJA'))
       OR (NEW.status = 'RETIRADA' AND file_status <> 'ALTA_RETIRADA') THEN
      RAISE EXCEPTION 'payroll_personnel_movement %: the % Alta and its file move together (BR-PRL-071)', NEW.number, NEW.status
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NULL;
END
$$;

CREATE OR REPLACE FUNCTION payroll_post_assignment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f_status  text;
  f_scheme  text;
  f_hire    date;
  line_kind text;
  last_from date;
  last_to   date;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.payroll_employee_id <> OLD.payroll_employee_id
       OR NEW.contract_line_id <> OLD.contract_line_id OR NEW.valid_from <> OLD.valid_from
       OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
      RAISE EXCEPTION 'payroll_post_assignment %: only its end is ever written (BR-PRL-022)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.valid_to IS NOT NULL OR NEW.valid_to IS NULL THEN
      RAISE EXCEPTION 'payroll_post_assignment %: an assignment is ended once (BR-PRL-022)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.valid_to IS NOT NULL OR NEW.ended_at IS NOT NULL OR NEW.ended_by IS NOT NULL THEN
    RAISE EXCEPTION 'payroll_post_assignment: a new assignment is open (BR-PRL-022)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT f.status, f.scheme, f.hire_date INTO f_status, f_scheme, f_hire
    FROM public.payroll_employee f
   WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id
     FOR SHARE;
  IF f_status NOT IN ('ACTIVO', 'ALTA_REGISTRADA') OR f_status IS NULL OR f_scheme IS DISTINCT FROM 'TURNOS' THEN
    RAISE EXCEPTION 'payroll_post_assignment: only an active guard''s file (or a registered hire''s) takes a post (BR-PRL-022)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.valid_from < f_hire THEN
    RAISE EXCEPTION 'payroll_post_assignment: no post before the hire (BR-PRL-022)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT max(a.valid_from), max(a.valid_to) INTO last_from, last_to
    FROM public.payroll_post_assignment a
   WHERE a.tenant_id = NEW.tenant_id AND a.payroll_employee_id = NEW.payroll_employee_id;
  IF last_from IS NOT NULL AND NEW.valid_from <= last_from THEN
    RAISE EXCEPTION 'payroll_post_assignment: a new post starts after the latest one (BR-PRL-022)' USING ERRCODE = 'check_violation';
  END IF;
  -- The open one is ended before the next is inserted (the open index), so the previous end is known here: no two overlap.
  IF last_to IS NOT NULL AND NEW.valid_from <= last_to THEN
    RAISE EXCEPTION 'payroll_post_assignment: a new post starts after the previous one ends (BR-PRL-022)'
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT l.kind INTO line_kind
    FROM public.customer_contract_line l
   WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.contract_line_id;
  IF line_kind IS DISTINCT FROM 'PUESTO' THEN
    RAISE EXCEPTION 'payroll_post_assignment: a guard is assigned to a post, not a rental (BR-PRL-022)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
