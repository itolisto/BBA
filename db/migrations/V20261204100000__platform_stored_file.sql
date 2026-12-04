-- The register of the file store's objects (ADR-0019; slice 12a-3, UC-INV-016, UC-INV-017, UC-INV-018, BR-INV-019).
--
-- Owned by `platform` (`platform.api.files.FileStorage`): one row per object, written PENDING when a client asks to upload,
-- ATTACHED when its owner confirms it, RELEASED when its owner replaces or removes it. The nightly housekeeping deletes the object
-- of a row RELEASED or PENDING an hour past its upload's expiry, then the row (object first: a crash leaves a row to retry).
--
-- Standard columns: no `updated_by` (the owner's audit event says who attached or released a file; the purge is housekeeping).
-- The object key is made by the server and checked here: `t/<tenant>/<purpose>/<owner>/<id>`, so a row can never name another
-- company's object (ADR-0004).

CREATE TABLE stored_file (
  id           uuid        PRIMARY KEY,
  tenant_id    uuid        NOT NULL REFERENCES tenant (id),
  upload_id    uuid        NOT NULL,
  part         text        NOT NULL,
  purpose      text        NOT NULL,
  owner_id     uuid        NOT NULL,
  object_key   text        NOT NULL,
  content_type text        NOT NULL,
  size         bigint      NOT NULL,
  status       text        NOT NULL DEFAULT 'PENDING',
  expires_at   timestamptz NOT NULL,
  released_at  timestamptz,
  created_at   timestamptz NOT NULL DEFAULT now(),
  created_by   uuid        NOT NULL,
  updated_at   timestamptz NOT NULL DEFAULT now(),
  version      bigint      NOT NULL DEFAULT 1,
  -- The target of the owners' composite foreign keys (a product names its photo by (tenant_id, id)).
  CONSTRAINT stored_file_tenant_id_uk UNIQUE (tenant_id, id),
  -- Serves the confirm: the parts of one upload, locked together.
  CONSTRAINT stored_file_upload_part_uk UNIQUE (tenant_id, upload_id, part),
  CONSTRAINT stored_file_part_ck CHECK (part ~ '^[a-z][a-z0-9-]{0,29}$'),
  CONSTRAINT stored_file_purpose_ck CHECK (purpose ~ '^[a-z][a-z0-9-]{0,39}$'),
  CONSTRAINT stored_file_key_ck CHECK (object_key = 't/' || tenant_id::text || '/' || purpose || '/' || owner_id::text || '/' || id::text),
  CONSTRAINT stored_file_type_ck CHECK (content_type ~ '^[a-z]+/[a-z0-9.+-]{1,80}$'),
  CONSTRAINT stored_file_size_ck CHECK (size > 0),
  CONSTRAINT stored_file_status_ck CHECK (status IN ('PENDING', 'ATTACHED', 'RELEASED')),
  CONSTRAINT stored_file_released_ck CHECK ((status = 'RELEASED') = (released_at IS NOT NULL))
);

ALTER TABLE stored_file ENABLE ROW LEVEL SECURITY;
ALTER TABLE stored_file FORCE ROW LEVEL SECURITY;
CREATE POLICY stored_file_tenant ON stored_file
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- A row is written PENDING; it only moves PENDING -> ATTACHED -> RELEASED, nothing else about it changes, and an ATTACHED row is
-- never deleted (its owner names it). The column grants bind the application only; this binds every role (db review 2026-12-04).
CREATE FUNCTION stored_file_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDING' THEN
      RAISE EXCEPTION 'stored_file: a file is written PENDING' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF TG_OP = 'DELETE' THEN
    IF OLD.status = 'ATTACHED' THEN
      RAISE EXCEPTION 'stored_file: an attached file is released before it is deleted' USING ERRCODE = 'check_violation';
    END IF;
    RETURN OLD;
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.upload_id, NEW.part, NEW.purpose, NEW.owner_id, NEW.object_key, NEW.content_type, NEW.size,
      NEW.expires_at, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.upload_id, OLD.part, OLD.purpose, OLD.owner_id, OLD.object_key, OLD.content_type, OLD.size,
      OLD.expires_at, OLD.created_at, OLD.created_by) THEN
    RAISE EXCEPTION 'stored_file: only the status changes' USING ERRCODE = 'check_violation';
  END IF;
  IF NOT ((OLD.status = 'PENDING' AND NEW.status = 'ATTACHED') OR (OLD.status = 'ATTACHED' AND NEW.status = 'RELEASED')) THEN
    RAISE EXCEPTION 'stored_file: % cannot become %', OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'stored_file: a change bumps the version by one' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER stored_file_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON stored_file
  FOR EACH ROW EXECUTE FUNCTION stored_file_guard();

GRANT SELECT, INSERT, DELETE ON stored_file TO bba_app;
-- The other columns are fixed at insert: column grants keep the application from rewriting a key, an owner or a size.
GRANT UPDATE (status, released_at, updated_at, version) ON stored_file TO bba_app;

-- Serves the purge (one tenant bound per run, RLS being forced): the rows not ATTACHED, in id order; the purge reads them, deletes
-- their objects with no lock held, then deletes the rows still due (ADR-0019). Plan (db-reviewer 2026-12-04, PG 18, one company of
-- 600 000 attached, 50 released and 2 000 pending rows): an index scan of this index, about 1 ms, reading only the rows not attached.
-- Attached files are nearly every row of the table, so the partial index stays small.
CREATE INDEX stored_file_purge_idx ON stored_file (tenant_id, id) WHERE status <> 'ATTACHED';
