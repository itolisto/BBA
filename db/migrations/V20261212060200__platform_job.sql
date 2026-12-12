-- Background jobs (slice 23d, ADR-0026, API_CONVENTIONS.md section 9). Owned by `platform`; the first user is the company's data export
-- (UC-ORG-005, UC-ORG-008, BR-ORG-004).
--
-- One row per job: QUEUED when asked, RUNNING while a worker holds its lease, SUCCEEDED or FAILED at the end. A terminal job never
-- changes and no job is deleted. The worker claims with a conditional update and writes the end state fenced by the attempt number.

-- No `updated_by`: only the worker updates a job (no person), and `created_by` names the person who asked for it.
CREATE TABLE job (
  id             uuid        PRIMARY KEY,
  tenant_id      uuid        NOT NULL REFERENCES tenant (id),
  type           text        NOT NULL,
  status         text        NOT NULL DEFAULT 'QUEUED',
  progress_done  bigint      NOT NULL DEFAULT 0,
  progress_total bigint      NOT NULL DEFAULT 0,
  result         jsonb,
  error_code     text,
  error_params   jsonb,
  attempts       integer     NOT NULL DEFAULT 0,
  claimed_until  timestamptz,
  finished_at    timestamptz,
  created_at     timestamptz NOT NULL DEFAULT now(),
  created_by     uuid        NOT NULL,
  updated_at     timestamptz NOT NULL DEFAULT now(),
  version        bigint      NOT NULL DEFAULT 1,
  CONSTRAINT job_tenant_id_uk UNIQUE (tenant_id, id),
  CONSTRAINT job_type_ck CHECK (type ~ '^[A-Z][A-Z0-9_]{1,39}$'),
  CONSTRAINT job_status_ck CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED')),
  CONSTRAINT job_progress_ck CHECK (progress_done >= 0 AND progress_total >= 0),
  -- The end state says what it is: a result only on success, an error only on failure, a finish time on both.
  CONSTRAINT job_result_ck CHECK (result IS NULL OR status = 'SUCCEEDED'),
  CONSTRAINT job_error_ck CHECK ((error_code IS NOT NULL) = (status = 'FAILED')),
  CONSTRAINT job_finished_ck CHECK ((finished_at IS NOT NULL) = (status IN ('SUCCEEDED', 'FAILED'))),
  -- A lease belongs to a running job only: a RUNNING row without one could never be taken again.
  CONSTRAINT job_lease_ck CHECK ((status = 'RUNNING') = (claimed_until IS NOT NULL) OR status IN ('SUCCEEDED', 'FAILED'))
);

ALTER TABLE job ENABLE ROW LEVEL SECURITY;
ALTER TABLE job FORCE ROW LEVEL SECURITY;
CREATE POLICY job_tenant ON job
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- The worker's claim and the recovery pass: the jobs not finished, by company (a small partial set; the claim sorts it).
CREATE INDEX job_open_idx ON job (tenant_id, status, claimed_until) WHERE status IN ('QUEUED', 'RUNNING');

GRANT SELECT ON job TO bba_app;
GRANT INSERT (id, tenant_id, type, created_by, created_at, updated_at) ON job TO bba_app;
GRANT UPDATE (status, progress_done, progress_total, result, error_code, error_params, attempts, claimed_until, finished_at, updated_at, version)
  ON job TO bba_app;

-- Every role: who and what a job is never changes, a finished job is final, the version goes up by one, no delete.
CREATE FUNCTION job_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'QUEUED' THEN
      RAISE EXCEPTION 'job: a job is written QUEUED' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.type, NEW.created_by, NEW.created_at) IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.type, OLD.created_by, OLD.created_at) THEN
    RAISE EXCEPTION 'job: id, tenant, type and creator never change' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status IN ('SUCCEEDED', 'FAILED') THEN
    RAISE EXCEPTION 'job: a finished job never changes' USING ERRCODE = 'check_violation';
  END IF;
  -- The state goes forward only, and the attempt number, the worker's fence, never goes down.
  IF NEW.status <> OLD.status AND NOT ((OLD.status = 'QUEUED' AND NEW.status = 'RUNNING')
                                       OR (OLD.status = 'RUNNING' AND NEW.status IN ('SUCCEEDED', 'FAILED'))) THEN
    RAISE EXCEPTION 'job: a state goes forward only' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.attempts < OLD.attempts THEN
    RAISE EXCEPTION 'job: the attempt number never goes down' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'job: a change bumps the version by one' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER job_guard_tg BEFORE INSERT OR UPDATE ON job FOR EACH ROW EXECUTE FUNCTION job_guard();
CREATE TRIGGER job_no_delete_tg BEFORE DELETE ON job FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER job_no_truncate_tg BEFORE TRUNCATE ON job FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
