-- A received DTE's lines from its FEL XML, the receiver's NIT and the XLSX and XML loads (slice 17-rest stage 3). Owning module:
-- integrations (package integrations.dte). Implements: BR-INT-009 (a DTE's lines, only from its XML, frozen, adding to its total
-- within one cent; a stored row with no lines given the lines of its XML once), BR-INT-007 as revised (a load of XML files is one
-- batch with no single SHA-256), UC-INT-002 as revised (sources XLSX and XML, A4 and A5), UC-INT-003 as revised (`lineCount`,
-- `receiverNit`), UC-INT-011 (a row's lines read in line order).
--
-- 1. dte_import_batch: `source` CSV, XLSX or XML; `file_sha256` null for XML; `line_count` (the lines the import stored, on its new
--    rows and on the stored rows it attached them to, 0 to 2 000) and `attached_count` (those stored rows, at most the skipped
--    ones). Frozen like its other counts by dte_import_batch_guard (unchanged: it freezes every column but the version, updated_at
--    and updated_by). dte_import_batch_check (V20261127180100's text, replaced) also proves that its own rows' lines are among its
--    `line_count`.
-- 2. dte_import_row: `line_count` (0 to 200) and `receiver_nit` (null or BR-SUP-007's form, from the XML only). dte_import_row_guard
--    (V20261207234500's live text, every clause kept) also allows, on a PENDIENTE row, `line_count` from 0 to 1..200 once, and
--    `receiver_nit` from null to a value in that same change; both are frozen otherwise. A new row is inserted with both.
-- 3. dte_import_row_line: one line of a row's XML. Inserted only into a PENDIENTE row written by the same transaction (its xmin:
--    inserted now with its line_count, or given its line_count now), with a line number within the row's line_count; never
--    updated, deleted or truncated (the owner role too). At commit, a deferred check on the row proves that it holds exactly
--    line_count lines and that their totals add to its total within one cent. With the primary key (one line per number) and the
--    guard's bound, a row's lines are complete and final once its line_count is set.
--
-- The design's `batch_id` on the line (UseCase-INT.md, "Entities") is left out: the line names its row, whose batch is fixed, and a
-- composite key on the batch would need a unique index of the rows on (tenant_id, batch_id, id) that no reader uses. The line's
-- texts: the description 1 to 500 characters with a tab allowed and no other control character; the unit 0 to 40 characters on
-- one line. Money in cents (ADR-0005), the quantity in thousandths of the DTE's unit. Standard columns: the line has `created_at`
-- and `created_by` only, being written once with its row's lines and never changed (its row carries the version and who changed it).
-- The deferred check runs on the row only, not on each line: a line enters only a row this transaction wrote, whose line_count
-- change or insert fires the check.
--
-- Review (db-reviewer 2026-12-10): PASS; W1 (a stored row given lines only with its batch's version raised in the same
-- transaction) and W2 (the batch's line_count bounded above by its own and its attached rows' lines) applied before the first apply.
-- Re-reviewed on the final text (db-reviewer 2026-12-10): PASS. Noted: the batch's attached_count is bounded, not proved against
-- the rows given lines (a direct writer could overstate it; it is frozen after); the W1 test refuses an import run inside a
-- savepoint (the batch's xmin would be a subtransaction's), and the service runs none.
--
-- Lock order (UseCase-INT.md, "Lock order", "Import with lines"): the import's advisory lock, the batches of the earlier rows it
-- annuls or attaches lines to FOR NO KEY UPDATE in id order, those rows in id order, the new batch and its rows, then the lines.
-- No new index: the line's primary key (tenant_id, row_id, line_no) serves UC-INT-011's read in line order, the deferred check's
-- aggregate and the foreign key to the row.

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE dte_import_batch DROP CONSTRAINT dte_import_batch_source_ck;
ALTER TABLE dte_import_batch ADD CONSTRAINT dte_import_batch_source_ck CHECK (source IN ('CSV', 'XLSX', 'XML'));
-- BR-INT-009: a load of up to 200 XML files has no single SHA-256 (each file's is in the import's audit event).
ALTER TABLE dte_import_batch ADD CONSTRAINT dte_import_batch_xml_sha_ck CHECK (source <> 'XML' OR file_sha256 IS NULL);
ALTER TABLE dte_import_batch
  ADD COLUMN line_count integer NOT NULL DEFAULT 0 CONSTRAINT dte_import_batch_line_count_ck CHECK (line_count BETWEEN 0 AND 2000),
  ADD COLUMN attached_count integer NOT NULL DEFAULT 0 CONSTRAINT dte_import_batch_attached_count_ck CHECK (attached_count >= 0);
-- Each stored row given lines is one of the request's skipped rows, and was given at least one line; only an XML load has lines.
ALTER TABLE dte_import_batch ADD CONSTRAINT dte_import_batch_lines_ck CHECK (
  attached_count <= skipped_count AND attached_count <= line_count AND (source = 'XML' OR line_count = 0));

-- At the commit of its insert, the batch's figures are those of its rows (V20261127180100's text), and since slice 17-rest its own
-- rows' lines are part of its line_count (the rest are the lines it attached to stored rows of earlier batches).
CREATE OR REPLACE FUNCTION dte_import_batch_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  b record;
  r record;
BEGIN
  SELECT bb.row_count, bb.skipped_count, bb.total, bb.date_from, bb.date_to, bb.line_count, bb.attached_count INTO b
    FROM public.dte_import_batch bb WHERE bb.tenant_id = NEW.tenant_id AND bb.id = NEW.id;
  SELECT count(*) AS n, coalesce(max(rr.position), 0) AS last, coalesce(sum(rr.total), 0) AS total, min(rr.issue_date) AS first_date,
         max(rr.issue_date) AS last_date, coalesce(sum(rr.line_count), 0) AS lines INTO r
    FROM public.dte_import_row rr WHERE rr.tenant_id = NEW.tenant_id AND rr.batch_id = NEW.id;
  IF (r.n, r.total, r.first_date, r.last_date) IS DISTINCT FROM (b.row_count::bigint, b.total, b.date_from, b.date_to)
     OR r.last > b.row_count + b.skipped_count THEN
    RAISE EXCEPTION 'dte_import_batch %: its row count, total and date range are those of its rows, at positions within its request (BR-INT-007)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  -- Its own rows' lines, plus at least one line for each stored row it attached lines to (db-reviewer 2026-12-10, W2).
  IF r.lines > b.line_count OR (b.attached_count = 0 AND r.lines <> b.line_count) OR b.line_count - r.lines < b.attached_count THEN
    RAISE EXCEPTION 'dte_import_batch %: its line count holds the lines of its own rows and of the rows it attached lines to (BR-INT-009)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

-- 2 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE dte_import_row
  ADD COLUMN line_count integer NOT NULL DEFAULT 0 CONSTRAINT dte_import_row_line_count_ck CHECK (line_count BETWEEN 0 AND 200),
  ADD COLUMN receiver_nit text CONSTRAINT dte_import_row_receiver_nit_ck CHECK (receiver_nit ~ '^[1-9][0-9]{0,11}[0-9K]$');

-- The row's guard: V20261207234500's text, every clause kept, with the lines' two columns (BR-INT-009).
CREATE OR REPLACE FUNCTION dte_import_row_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  b record;
  old_invoice text;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE' OR NEW.invoice_id IS NOT NULL OR NEW.recorded_at IS NOT NULL OR NEW.recorded_by IS NOT NULL
       OR NEW.discard_reason IS NOT NULL OR NEW.discarded_at IS NOT NULL OR NEW.discarded_by IS NOT NULL
       OR NEW.sat_status_changed_at IS NOT NULL OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'dte_import_row: a row is inserted PENDIENTE at version 1, with no invoice, discard or annulment (BR-INT-007)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- Only into a batch inserted by this very transaction, the batch itself not in a savepoint (its xmin is then the top-level
    -- xid; a later update of the batch raises its version, so 1 means never updated): a batch's rows are its import's.
    SELECT bb.version, bb.xmin = pg_current_xact_id()::xid AS made_now INTO b
      FROM public.dte_import_batch bb WHERE bb.tenant_id = NEW.tenant_id AND bb.id = NEW.batch_id;
    IF b.version IS DISTINCT FROM 1 OR NOT b.made_now THEN
      RAISE EXCEPTION 'dte_import_row: a row enters only the batch its own import inserts (BR-INT-007)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- The generated keys are not computed yet in a BEFORE trigger (NEW holds null); they follow the series and number, compared here.
  IF (to_jsonb(NEW) - ARRAY['status', 'invoice_id', 'recorded_at', 'recorded_by', 'discard_reason', 'discarded_at', 'discarded_by',
                            'sat_status', 'sat_status_changed_at', 'updated_at', 'updated_by', 'version', 'series_key', 'number_key',
                            'line_count', 'receiver_nit'])
     IS DISTINCT FROM
     (to_jsonb(OLD) - ARRAY['status', 'invoice_id', 'recorded_at', 'recorded_by', 'discard_reason', 'discarded_at', 'discarded_by',
                            'sat_status', 'sat_status_changed_at', 'updated_at', 'updated_by', 'version', 'series_key', 'number_key',
                            'line_count', 'receiver_nit']) THEN
    RAISE EXCEPTION 'dte_import_row %: the DTE as the file gave it is never edited (BR-INT-007)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'dte_import_row %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;

  -- BR-INT-009 (slice 17-rest): a pending row with no lines is given its XML's lines once, with the receiver's NIT when it had none.
  IF (NEW.line_count, NEW.receiver_nit) IS DISTINCT FROM (OLD.line_count, OLD.receiver_nit) THEN
    IF OLD.line_count <> 0 OR NEW.line_count = 0 OR OLD.status <> 'PENDIENTE' OR NEW.status <> 'PENDIENTE'
       OR (NEW.receiver_nit IS DISTINCT FROM OLD.receiver_nit AND OLD.receiver_nit IS NOT NULL) THEN
      RAISE EXCEPTION 'dte_import_row %: a pending row with no lines is given its lines once, and its receiver''s NIT only when it had none (BR-INT-009)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;

  -- SAT's state moves one way, VIGENTE to ANULADO, with the time a later import found it, in any status (BR-INT-007).
  IF NEW.sat_status IS DISTINCT FROM OLD.sat_status THEN
    IF OLD.sat_status <> 'VIGENTE' OR NEW.sat_status <> 'ANULADO' OR NEW.sat_status_changed_at IS NULL THEN
      RAISE EXCEPTION 'dte_import_row %: SAT''s state goes only from VIGENTE to ANULADO, with its time (BR-INT-007)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.sat_status_changed_at IS DISTINCT FROM OLD.sat_status_changed_at THEN
    RAISE EXCEPTION 'dte_import_row %: the time of SAT''s annulment changes only with it (BR-INT-007)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.invoice_id IS NOT NULL THEN
    SELECT i.status INTO old_invoice FROM public.supplier_invoice i WHERE i.tenant_id = OLD.tenant_id AND i.id = OLD.invoice_id;
  END IF;

  IF NEW.status = OLD.status THEN
    IF OLD.status = 'REGISTRADA' AND NEW.invoice_id IS DISTINCT FROM OLD.invoice_id THEN
      -- A2 of UC-INT-004: recorded again in place of an invoice voided since (a voided invoice frees its DTE, BR-PAY-002).
      IF old_invoice IS NULL OR old_invoice NOT IN ('ANULADA', 'DESCARTADA') OR NEW.recorded_at IS NOT DISTINCT FROM OLD.recorded_at THEN
        RAISE EXCEPTION 'dte_import_row %: a recorded row names another invoice, with its new record time, only once its invoice is voided or discarded (BR-INT-005)', OLD.id
          USING ERRCODE = 'check_violation';
      END IF;
      IF NEW.sat_status = 'ANULADO' THEN
        RAISE EXCEPTION 'dte_import_row %: a DTE annulled in SAT is never recorded (BR-INT-004)', OLD.id USING ERRCODE = 'check_violation';
      END IF;
    ELSIF (NEW.invoice_id, NEW.recorded_at, NEW.recorded_by, NEW.discard_reason, NEW.discarded_at, NEW.discarded_by)
          IS DISTINCT FROM (OLD.invoice_id, OLD.recorded_at, OLD.recorded_by, OLD.discard_reason, OLD.discarded_at, OLD.discarded_by) THEN
      RAISE EXCEPTION 'dte_import_row %: the record and the discard change only with the row''s status (BR-INT-005)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF OLD.status = 'PENDIENTE' AND NEW.status = 'REGISTRADA' THEN
    -- The table's check requires the invoice with who and when; the deferred check proves the invoice is the row's DTE.
    IF (NEW.discard_reason, NEW.discarded_at, NEW.discarded_by) IS DISTINCT FROM (OLD.discard_reason, OLD.discarded_at, OLD.discarded_by) THEN
      RAISE EXCEPTION 'dte_import_row %: a record does not discard (BR-INT-005)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.sat_status = 'ANULADO' THEN
      RAISE EXCEPTION 'dte_import_row %: a DTE annulled in SAT is never recorded (BR-INT-004)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.status = 'DESCARTADA' AND (OLD.status = 'PENDIENTE' OR (OLD.status = 'REGISTRADA' AND old_invoice IN ('ANULADA', 'DESCARTADA'))) THEN
    -- UC-INT-006 and its A1: the voided invoice stays linked, with who recorded it.
    IF (NEW.invoice_id, NEW.recorded_at, NEW.recorded_by) IS DISTINCT FROM (OLD.invoice_id, OLD.recorded_at, OLD.recorded_by) THEN
      RAISE EXCEPTION 'dte_import_row %: a discard keeps the row''s record as it was (BR-INT-005)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  RAISE EXCEPTION 'dte_import_row %: % to % is not a change a row makes (BR-INT-005; a recorded row is discarded only once its invoice is voided or discarded)',
    OLD.id, OLD.status, NEW.status USING ERRCODE = 'check_violation';
END
$$;

-- 3 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE dte_import_row_line (
  tenant_id    uuid        NOT NULL REFERENCES tenant (id),
  row_id       uuid        NOT NULL,
  line_no      integer     NOT NULL CONSTRAINT dte_import_row_line_no_ck CHECK (line_no BETWEEN 1 AND 200),
  description  text        NOT NULL CONSTRAINT dte_import_row_line_description_ck
                             CHECK (btrim(description) = description AND char_length(description) BETWEEN 1 AND 500
                                    AND description !~ '[\x01-\x08\x0a-\x1f\x7f-\x9f]'),
  unit         text        NOT NULL CONSTRAINT dte_import_row_line_unit_ck
                             CHECK (btrim(unit) = unit AND char_length(unit) <= 40 AND unit !~ '[\x01-\x1f\x7f-\x9f]'),
  kind         text        NOT NULL CONSTRAINT dte_import_row_line_kind_ck CHECK (kind IN ('B', 'S')),
  quantity     bigint      NOT NULL CONSTRAINT dte_import_row_line_quantity_ck CHECK (quantity BETWEEN 1 AND 999999999999),
  total        bigint      NOT NULL CONSTRAINT dte_import_row_line_total_ck CHECK (total BETWEEN 0 AND 1000000000000),
  vat          bigint      NOT NULL CONSTRAINT dte_import_row_line_vat_ck CHECK (vat >= 0),
  idp          bigint      NOT NULL CONSTRAINT dte_import_row_line_idp_ck CHECK (idp >= 0),
  other_tax    bigint      NOT NULL CONSTRAINT dte_import_row_line_other_tax_ck CHECK (other_tax >= 0),
  created_at   timestamptz NOT NULL DEFAULT now(),
  created_by   uuid,
  CONSTRAINT dte_import_row_line_pk PRIMARY KEY (tenant_id, row_id, line_no),
  CONSTRAINT dte_import_row_line_row_fk FOREIGN KEY (tenant_id, row_id) REFERENCES dte_import_row (tenant_id, id),
  -- Each tax is at most the line's total (UC-INT-002 E2 as revised).
  CONSTRAINT dte_import_row_line_taxes_ck CHECK (vat <= total AND idp <= total AND other_tax <= total)
);

-- A line enters only a PENDIENTE row this transaction wrote (inserted, or given its line_count), within its line_count.
CREATE FUNCTION dte_import_row_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'dte_import_row_line: a DTE''s lines never change (BR-INT-009)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT rr.status, rr.line_count, rr.xmin = pg_current_xact_id()::xid AS made_now INTO r
    FROM public.dte_import_row rr WHERE rr.tenant_id = NEW.tenant_id AND rr.id = NEW.row_id;
  IF r.status IS DISTINCT FROM 'PENDIENTE' OR r.made_now IS NOT TRUE OR NEW.line_no > r.line_count THEN
    RAISE EXCEPTION 'dte_import_row_line: a line enters only a pending row its own import writes, within its line count (BR-INT-009)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER dte_import_row_line_guard_tg BEFORE INSERT OR UPDATE ON dte_import_row_line
  FOR EACH ROW EXECUTE FUNCTION dte_import_row_line_guard();
CREATE TRIGGER dte_import_row_line_no_delete_tg BEFORE DELETE ON dte_import_row_line FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER dte_import_row_line_no_truncate_tg BEFORE TRUNCATE ON dte_import_row_line
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- At commit, a row given lines holds exactly line_count of them, adding to its total within one cent (BR-INT-009).
CREATE FUNCTION dte_import_row_lines_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
  l record;
BEGIN
  SELECT rr.line_count, rr.total INTO r FROM public.dte_import_row rr WHERE rr.tenant_id = NEW.tenant_id AND rr.id = NEW.id;
  SELECT count(*) AS n, coalesce(sum(ll.total), 0) AS total INTO l
    FROM public.dte_import_row_line ll WHERE ll.tenant_id = NEW.tenant_id AND ll.row_id = NEW.id;
  IF l.n <> r.line_count OR abs(l.total - r.total) > 1 THEN
    RAISE EXCEPTION 'dte_import_row %: a row holds its % lines, adding to its total within one cent (BR-INT-009)', NEW.id, r.line_count
      USING ERRCODE = 'check_violation';
  END IF;
  -- A stored row is given lines only by an import, which raises the row's batch's version in the same transaction (UC-INT-002 A4;
  -- db-reviewer 2026-12-10, W1): the batch's xmin is then this transaction's.
  IF TG_OP = 'UPDATE' AND NOT EXISTS (
       SELECT 1 FROM public.dte_import_batch bb
        WHERE bb.tenant_id = NEW.tenant_id AND bb.id = NEW.batch_id AND bb.xmin = pg_current_xact_id()::xid) THEN
    RAISE EXCEPTION 'dte_import_row %: a stored row is given its lines by an import that raises its batch''s version (BR-INT-009)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER dte_import_row_lines_insert_tg
  AFTER INSERT ON dte_import_row DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.line_count > 0) EXECUTE FUNCTION dte_import_row_lines_check();
CREATE CONSTRAINT TRIGGER dte_import_row_lines_update_tg
  AFTER UPDATE OF line_count ON dte_import_row DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.line_count IS DISTINCT FROM OLD.line_count) EXECUTE FUNCTION dte_import_row_lines_check();

-- ---- isolation and grants -------------------------------------------------------------------------------------------
ALTER TABLE dte_import_row_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE dte_import_row_line FORCE ROW LEVEL SECURITY;
CREATE POLICY dte_import_row_line_isolation ON dte_import_row_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON dte_import_row_line TO bba_app;
GRANT INSERT (tenant_id, row_id, line_no, description, unit, kind, quantity, total, vat, idp, other_tax, created_at, created_by)
  ON dte_import_row_line TO bba_app;
GRANT INSERT (line_count, attached_count) ON dte_import_batch TO bba_app;
GRANT INSERT (line_count, receiver_nit) ON dte_import_row TO bba_app;
GRANT UPDATE (line_count, receiver_nit) ON dte_import_row TO bba_app;

-- Writers: the lines are inserted in the import's own transaction, outside any savepoint (a row's xmin is then the top-level xid),
-- after the row they belong to is inserted with its line_count or given it by one UPDATE that raises its version by one.
