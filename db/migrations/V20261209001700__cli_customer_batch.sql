-- The associates' roster batch (track T-AR, stage 3). Owning module: partners (package partners.cli). Implements: UC-CLI-010
-- (load a batch), UC-CLI-011 (list and see batches), UC-CLI-012 (decide a batch in bulk); BR-CLI-014 (the roster batch), with
-- BR-CLI-001 and BR-CLI-013 on each member.
--
-- 1. customer_batch: one load of the client's roster, written once with its members and never changed: the client's label for
--    the file (the file itself is never stored) and how many rows it held. No version and no updated_* columns, as an append-only
--    record (db/CLAUDE.md lists it): who and when are created_by and created_at, and its members carry their own versions. The
--    application role has SELECT and INSERT only; an update, a delete or a truncate is refused for every role. Its status is
--    never stored: the web derives it from its members' statuses (UC-CLI-011).
-- 2. customer.batch_id: the batch a customer was loaded by, set on insert only (no update grant, and a trigger refuses a change for
--    the owner too). A member enters only a batch its own transaction inserted (the batch's xmin, the batch not in a savepoint,
--    as dte_import_row's), as a SOCIO person (BR-CLI-014); what it becomes later (another segment, another type, another round)
--    is UC-CLI-004's and keeps it a member. customer_guard is untouched: a member is a new customer like any other (PENDIENTE_VALIDACION,
--    its own first round just submitted, BR-CLI-001).
-- 3. A batch holds exactly row_count members: a deferred check at the commit of the batch's insert.
--
-- Lock order of the bulk steps (UseCase-CLI.md, UC-CLI-012): the members FOR UPDATE in id order, then their rounds; the batch row
-- is never locked (it never changes, and the application role could not lock it without an update grant).

-- 1 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE customer_batch (
  id            uuid        PRIMARY KEY,
  tenant_id     uuid        NOT NULL REFERENCES tenant (id),
  -- The client's name for the file, such as the payroll month: one line, no control character.
  source_label  text        NOT NULL CONSTRAINT customer_batch_source_label_ck
                              CHECK (btrim(source_label) = source_label AND char_length(source_label) BETWEEN 1 AND 120
                                     AND source_label !~ '[\x01-\x1f\x7f-\x9f]'),
  row_count     integer     NOT NULL CONSTRAINT customer_batch_row_count_ck CHECK (row_count BETWEEN 1 AND 500),
  created_at    timestamptz NOT NULL DEFAULT now(),
  created_by    uuid,
  CONSTRAINT customer_batch_tenant_id_uq UNIQUE (tenant_id, id)
);

-- UC-CLI-011: the list's one sort, -createdAt then the id.
CREATE INDEX customer_batch_created_idx ON customer_batch (tenant_id, created_at, id);

CREATE FUNCTION customer_batch_frozen() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'customer_batch %: a batch is written once and never changed (BR-CLI-014)', OLD.id USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER customer_batch_no_update_tg BEFORE UPDATE ON customer_batch FOR EACH ROW EXECUTE FUNCTION customer_batch_frozen();
CREATE TRIGGER customer_batch_no_delete_tg BEFORE DELETE ON customer_batch FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER customer_batch_no_truncate_tg BEFORE TRUNCATE ON customer_batch FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 2 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE customer ADD COLUMN batch_id uuid;
ALTER TABLE customer ADD CONSTRAINT customer_batch_fk FOREIGN KEY (tenant_id, batch_id) REFERENCES customer_batch (tenant_id, id);

-- The foreign key's index, and UC-CLI-011's and UC-CLI-012's read of a batch's members in id order (the bulk steps' lock order).
CREATE INDEX customer_batch_member_idx ON customer (tenant_id, batch_id, id) WHERE batch_id IS NOT NULL;

CREATE FUNCTION customer_batch_member_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  made_now boolean;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.batch_id IS DISTINCT FROM OLD.batch_id THEN
      RAISE EXCEPTION 'customer %: the batch is set on insert only (BR-CLI-014)', OLD.code USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- Only into a batch inserted by this very transaction, the batch itself not in a savepoint (its xmin is then the top-level
  -- transaction's id), as a SOCIO person.
  SELECT b.xmin = pg_current_xact_id()::xid INTO made_now
    FROM public.customer_batch b WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.batch_id;
  IF made_now IS NOT TRUE THEN
    RAISE EXCEPTION 'customer %: a member enters only the batch its own load inserted (BR-CLI-014)', NEW.code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.segment <> 'SOCIO' OR NEW.customer_type <> 'PERSONA' THEN
    RAISE EXCEPTION 'customer %: a batch member is a SOCIO person (BR-CLI-014)', NEW.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER customer_batch_member_insert_tg
  BEFORE INSERT ON customer
  FOR EACH ROW WHEN (NEW.batch_id IS NOT NULL) EXECUTE FUNCTION customer_batch_member_guard();
CREATE TRIGGER customer_batch_member_update_tg
  BEFORE UPDATE OF batch_id ON customer
  FOR EACH ROW EXECUTE FUNCTION customer_batch_member_guard();

-- 3 ---------------------------------------------------------------------------------------------------------------
CREATE FUNCTION customer_batch_count_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  members integer;
BEGIN
  SELECT count(*) INTO members FROM public.customer c WHERE c.tenant_id = NEW.tenant_id AND c.batch_id = NEW.id;
  IF members <> NEW.row_count THEN
    RAISE EXCEPTION 'customer_batch %: % members for % rows (BR-CLI-014)', NEW.id, members, NEW.row_count
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER customer_batch_count_tg
  AFTER INSERT ON customer_batch DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION customer_batch_count_check();

-- ---- isolation and grants -------------------------------------------------------------------------------------------
ALTER TABLE customer_batch ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer_batch FORCE ROW LEVEL SECURITY;
CREATE POLICY customer_batch_isolation ON customer_batch
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON customer_batch TO bba_app;
GRANT INSERT (id, tenant_id, source_label, row_count, created_at, created_by) ON customer_batch TO bba_app;
GRANT INSERT (batch_id) ON customer TO bba_app;
