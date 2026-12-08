-- A supplier's documents (slice T-SUP, stage 3). Owning module: partners. Implements: UC-SUP-020..023; BR-SUP-020 (PDF, JPEG,
-- PNG or WebP up to 10 000 000 bytes, a name of 1 to 100 characters, at most 30 live per supplier, removed with a reason and
-- kept); ADR-0019 as amended 2026-12-08 (the purpose `supplier-document`).
--
-- The file is `platform`'s `stored_file` row, named by a composite foreign key as a product's photo is
-- (V20261204110000__inv_product_photo). A deferred check proves, whoever writes the row, that the file it names is attached, the
-- supplier's own, of the purpose `supplier-document` and the part `file`, with the type and size the row copies: the application
-- attaches it in the transaction that inserts the row (`SupplierDocumentService`). A removal releases the file and clears
-- `file_id` in one transaction, so the row never names a file the nightly purge may take.
--
-- The limit of 30 is the application's, counted under the supplier's lock `FOR NO KEY UPDATE` (BR-SUP-020); the database keeps the
-- record: no delete, and the only change is the removal, once, with who and why, the file cleared.

CREATE TABLE supplier_document (
  id              uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id       uuid        NOT NULL REFERENCES tenant (id),
  supplier_id     uuid        NOT NULL,
  file_id         uuid,
  name            text        NOT NULL,
  content_type    text        NOT NULL,
  size            bigint      NOT NULL,
  removed_at      timestamptz,
  removed_by      uuid,
  removed_reason  text,
  created_at      timestamptz NOT NULL DEFAULT now(),
  created_by      uuid        NOT NULL,
  updated_at      timestamptz NOT NULL DEFAULT now(),
  updated_by      uuid        NOT NULL,
  version         bigint      NOT NULL DEFAULT 1,
  CONSTRAINT supplier_document_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT supplier_document_supplier_fk FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier (tenant_id, id),
  CONSTRAINT supplier_document_file_fk FOREIGN KEY (tenant_id, file_id) REFERENCES stored_file (tenant_id, id),
  CONSTRAINT supplier_document_name_ck CHECK (char_length(name) BETWEEN 1 AND 100 AND name = btrim(name) AND name !~ '[[:cntrl:]]'),
  CONSTRAINT supplier_document_type_ck CHECK (content_type IN ('application/pdf', 'image/jpeg', 'image/png', 'image/webp')),
  CONSTRAINT supplier_document_size_ck CHECK (size BETWEEN 1 AND 10000000),
  CONSTRAINT supplier_document_reason_ck CHECK (
    char_length(removed_reason) BETWEEN 1 AND 500 AND removed_reason = btrim(removed_reason)),
  -- Live: a file and no removal; removed: who, when and why, and no file.
  CONSTRAINT supplier_document_removed_ck CHECK (
    (removed_at IS NULL AND removed_by IS NULL AND removed_reason IS NULL AND file_id IS NOT NULL)
    OR (removed_at IS NOT NULL AND removed_by IS NOT NULL AND removed_reason IS NOT NULL AND file_id IS NULL))
);

-- UC-SUP-020's list by supplier, newest first (sorted by name, the same few rows are sorted by PostgreSQL), and UC-SUP-022's count
-- of the live documents under the supplier's lock: one supplier's rows are at most 30 live and the removed ones.
CREATE INDEX supplier_document_supplier_idx ON supplier_document (tenant_id, supplier_id, created_at, id);
-- Serves the foreign key: the purge's DELETE of a stored file checks that no document names it. Partial: a removed one names none.
-- Unique: a file is one document's, so removing one never releases a file another still names (db-reviewer 2026-12-08, W1).
CREATE UNIQUE INDEX supplier_document_file_idx ON supplier_document (tenant_id, file_id) WHERE file_id IS NOT NULL;

CREATE FUNCTION supplier_document_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'supplier_document %: a document is removed, never deleted (BR-SUP-020)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    IF NEW.removed_at IS NOT NULL OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'supplier_document %: a document is written live, at version 1', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.removed_at IS NOT NULL THEN
    RAISE EXCEPTION 'supplier_document %: a removed document never changes (BR-SUP-020)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.removed_at IS NULL
     OR (NEW.id, NEW.tenant_id, NEW.supplier_id, NEW.name, NEW.content_type, NEW.size, NEW.created_at, NEW.created_by)
        IS DISTINCT FROM (OLD.id, OLD.tenant_id, OLD.supplier_id, OLD.name, OLD.content_type, OLD.size, OLD.created_at, OLD.created_by)
     OR NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'supplier_document %: the only change is its removal, once, and the version goes up by one (BR-SUP-020)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER supplier_document_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON supplier_document
  FOR EACH ROW EXECUTE FUNCTION supplier_document_guard();
CREATE TRIGGER supplier_document_no_truncate_tg BEFORE TRUNCATE ON supplier_document
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

CREATE FUNCTION supplier_document_file_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f public.stored_file%ROWTYPE;
BEGIN
  SELECT * INTO f FROM public.stored_file s WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.file_id;
  IF f.status IS DISTINCT FROM 'ATTACHED' OR f.purpose <> 'supplier-document' OR f.part <> 'file'
     OR f.owner_id <> NEW.supplier_id OR f.content_type <> NEW.content_type OR f.size <> NEW.size THEN
    RAISE EXCEPTION 'supplier_document %: names a file that is not the supplier''s attached document', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER supplier_document_file_check_tg AFTER INSERT ON supplier_document
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION supplier_document_file_check();

ALTER TABLE supplier_document ENABLE ROW LEVEL SECURITY;
ALTER TABLE supplier_document FORCE ROW LEVEL SECURITY;
CREATE POLICY supplier_document_isolation ON supplier_document
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-SUP-022 inserts; UC-SUP-023 removes; nothing deletes.
GRANT SELECT ON supplier_document TO bba_app;
GRANT INSERT (id, tenant_id, supplier_id, file_id, name, content_type, size, created_at, created_by, updated_at, updated_by)
  ON supplier_document TO bba_app;
GRANT UPDATE (file_id, removed_at, removed_by, removed_reason, updated_at, updated_by, version) ON supplier_document TO bba_app;
