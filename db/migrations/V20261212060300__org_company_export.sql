-- The company's data export (slice 23d, ADR-0026, UC-ORG-005..007, BR-ORG-004, BR-ORG-005). Owned by `org`.
--
-- One row per export asked for: PENDING while its job runs, READY with its file (a ZIP on the file store, ADR-0019 amendment 3) for
-- seven days, then EXPIRED with the file released; FAILED when the job failed. One export per company is PENDING at a time (the partial
-- unique index). The row never holds data: the table and row counts, the file's size and SHA-256. It has `requested_by` and
-- `created_at`/`updated_at`/`version` but no `created_by`/`updated_by`: the requester is the only person who ever creates it, and the
-- worker (no person) is the only one who updates it, so a second pair of columns would say nothing.

CREATE TABLE company_export (
  id               uuid        PRIMARY KEY,
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  job_id           uuid        NOT NULL,
  requested_by     uuid        NOT NULL,
  status           text        NOT NULL DEFAULT 'PENDING',
  file_id          uuid,
  sha256           text,
  size_bytes       bigint,
  table_count      integer,
  row_count        bigint,
  expires_at       timestamptz,
  downloaded_count integer     NOT NULL DEFAULT 0,
  created_at       timestamptz NOT NULL DEFAULT now(),
  updated_at       timestamptz NOT NULL DEFAULT now(),
  version          bigint      NOT NULL DEFAULT 1,
  CONSTRAINT company_export_job_fk FOREIGN KEY (tenant_id, job_id) REFERENCES job (tenant_id, id),
  CONSTRAINT company_export_job_uk UNIQUE (tenant_id, job_id),
  CONSTRAINT company_export_file_fk FOREIGN KEY (tenant_id, file_id) REFERENCES stored_file (tenant_id, id),
  CONSTRAINT company_export_status_ck CHECK (status IN ('PENDING', 'READY', 'FAILED', 'EXPIRED')),
  -- READY says what it holds; every other state holds no file.
  CONSTRAINT company_export_ready_ck CHECK (
    (status = 'READY') = (file_id IS NOT NULL AND sha256 IS NOT NULL AND size_bytes IS NOT NULL AND table_count IS NOT NULL
                          AND row_count IS NOT NULL AND expires_at IS NOT NULL)
    AND (status IN ('READY', 'EXPIRED') OR (sha256 IS NULL AND expires_at IS NULL))
    AND (status = 'READY' OR file_id IS NULL)
    AND (sha256 IS NULL OR sha256 ~ '^[0-9a-f]{64}$')),
  CONSTRAINT company_export_counts_ck CHECK (
    (size_bytes IS NULL OR size_bytes >= 0) AND (table_count IS NULL OR table_count >= 0) AND (row_count IS NULL OR row_count >= 0)
    AND downloaded_count >= 0)
);

ALTER TABLE company_export ENABLE ROW LEVEL SECURITY;
ALTER TABLE company_export FORCE ROW LEVEL SECURITY;
CREATE POLICY company_export_tenant ON company_export
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- One export running per company: the service answers ORG_EXPORT_RUNNING, this is the backstop under a race.
CREATE UNIQUE INDEX company_export_running_uk ON company_export (tenant_id) WHERE status = 'PENDING';
-- The list (newest first), the expiry pass (READY by expiry) and the file's reverse reference.
CREATE INDEX company_export_list_idx ON company_export (tenant_id, created_at DESC, id DESC);
CREATE INDEX company_export_expiry_idx ON company_export (tenant_id, expires_at, id) WHERE status = 'READY';
CREATE INDEX company_export_file_idx ON company_export (tenant_id, file_id) WHERE file_id IS NOT NULL;

GRANT SELECT ON company_export TO bba_app;
GRANT INSERT (id, tenant_id, job_id, requested_by, created_at, updated_at) ON company_export TO bba_app;
GRANT UPDATE (status, file_id, sha256, size_bytes, table_count, row_count, expires_at, downloaded_count, updated_at, version)
  ON company_export TO bba_app;

-- Every role: who and what an export is never changes, a state goes forward only (PENDING to READY or FAILED, READY to EXPIRED, which
-- lets go of the file), FAILED and EXPIRED are final, the version goes up by one, no delete.
CREATE FUNCTION company_export_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDING' THEN
      RAISE EXCEPTION 'company_export: an export is written PENDING' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.job_id, NEW.requested_by, NEW.created_at) IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.job_id, OLD.requested_by, OLD.created_at) THEN
    RAISE EXCEPTION 'company_export: id, tenant, job and requester never change' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'company_export: a change bumps the version by one' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status IN ('FAILED', 'EXPIRED') THEN
    RAISE EXCEPTION 'company_export: a failed or expired export never changes' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status <> OLD.status AND NOT ((OLD.status = 'PENDING' AND NEW.status IN ('READY', 'FAILED'))
                                       OR (OLD.status = 'READY' AND NEW.status = 'EXPIRED')) THEN
    RAISE EXCEPTION 'company_export: a state goes forward only' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'EXPIRED' AND NEW.file_id IS NOT NULL THEN
    RAISE EXCEPTION 'company_export: an expired export lets go of its file' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'READY' AND
     (NEW.sha256, NEW.size_bytes, NEW.table_count, NEW.row_count, NEW.expires_at) IS DISTINCT FROM
     (OLD.sha256, OLD.size_bytes, OLD.table_count, OLD.row_count, OLD.expires_at) THEN
    RAISE EXCEPTION 'company_export: a ready export keeps its file and counts' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'READY' AND NEW.status = 'READY' AND NEW.file_id IS DISTINCT FROM OLD.file_id THEN
    RAISE EXCEPTION 'company_export: a ready export keeps its file and counts' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.downloaded_count < OLD.downloaded_count THEN
    RAISE EXCEPTION 'company_export: the download count never goes down' USING ERRCODE = 'check_violation';
  END IF;
  -- A ready export names a file that is attached, made for this export and for this purpose (ADR-0019 amendment 3).
  IF NEW.status = 'READY' AND OLD.status = 'PENDING' AND NOT EXISTS (
       SELECT 1 FROM stored_file f
       WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.file_id AND f.status = 'ATTACHED'
         AND f.purpose = 'company-export' AND f.owner_id = NEW.id) THEN
    RAISE EXCEPTION 'company_export: a ready export names its own attached file' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER company_export_guard_tg BEFORE INSERT OR UPDATE ON company_export FOR EACH ROW EXECUTE FUNCTION company_export_guard();
CREATE TRIGGER company_export_no_delete_tg BEFORE DELETE ON company_export FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER company_export_no_truncate_tg BEFORE TRUNCATE ON company_export FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
