-- The DTEs the company received, imported from SAT's "DTE recibidos" (increment 10b, stage 1). Owning module: integrations (package
-- integrations.dte). Implements: UC-INT-001 (list the batches), UC-INT-002 (import a file), UC-INT-003 (see a batch and its analysed
-- rows), UC-INT-006 (discard a row); BR-INT-007 (a DTE imported once per company; an earlier row annulled by a later import, one
-- way), BR-INT-004 (an annulled DTE is stored and never recorded), BR-INT-005 (a discard with its reason, final). UC-INT-004 and
-- UC-INT-005 (recording a row, stage 2) use the transitions to REGISTRADA written here; the application role gets the grant on the
-- recording columns with them, not now.
--
-- 1. dte_import_batch: one import of a file, written once with its rows; after its insert only version, updated_at and updated_by
--    change, the version one higher each time (a record, a discard or a SAT annulment of one of its rows). Its counts, date range
--    and total are proved against its rows by a deferred check at the commit of its insert.
-- 2. dte_import_row: one DTE of a batch, as the file gave it. Inserted PENDIENTE only into a batch inserted in the same transaction
--    (the batch at version 1 with this transaction's xmin), so a batch's rows are those of its import. The guard allows: PENDIENTE
--    to REGISTRADA (an invoice and who and when recorded it), REGISTRADA to REGISTRADA with another invoice only when the previous
--    one is ANULADA, PENDIENTE to DESCARTADA and REGISTRADA to DESCARTADA when its invoice is ANULADA (the reason, who and when),
--    and sat_status VIGENTE to ANULADO with sat_status_changed_at in any status; DESCARTADA is terminal; every other column is
--    frozen; every update raises the version by one.
-- 3. The row and its invoice agree (a deferred check when invoice_id changes): the invoice is CONTABILIZADA, of the supplier whose
--    NIT is the row's, with the row's series and number (ignoring case), its authorisation when the row has one, its date and its
--    total. Built with stage 1 although only stage 2 links rows: the owner's fixtures of the stage 1 tests link real invoices and
--    are proved by it.
--
-- One DTE once per company (BR-INT-007): dte_import_row_dte_uq on the NIT, series and number upper-cased, and
-- dte_import_row_authorization_uq on the authorisation; the import skips a DTE either one finds, in an earlier batch in any
-- status or earlier in the same request, so neither index refuses an import of the application (two imports of a company are
-- serialised by a transaction-level advisory lock, UseCase-INT.md, "Lock order").
--
-- The column the design calls `authorization` is dte_authorization here (AUTHORIZATION is a reserved word of PostgreSQL), as on
-- supplier_invoice; the API field keeps the design's name.
--
-- Standard columns: both tables carry the full set. No delete grant on either; a delete or a truncate is refused for the owner
-- too. Money in cents (ADR-0005): a DTE's total 1 to 1 000 000 000 000 (the journal line's cap), its IVA and IDP 0 to the total.
-- Texts: a tab is allowed in the issuer's name, as in a bank's texts (UC-INT-002 E2), no other control character; the file name
-- and the discard reason are single lines (no control character at all, tab and line break included; the body validation refuses
-- them first, a departure from UC-INT-002 E2 and UC-INT-006 E2 that keeps every reason of the schema one line). The NIT is the supplier's form (BR-SUP-007): digits with
-- an optional final K, 2 to 13 characters, no leading zero.

-- 1 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE dte_import_batch (
  id              uuid        PRIMARY KEY,
  tenant_id       uuid        NOT NULL REFERENCES tenant (id),
  source          text        NOT NULL CONSTRAINT dte_import_batch_source_ck CHECK (source = 'CSV'),
  file_name       text        NOT NULL CONSTRAINT dte_import_batch_file_name_ck
                                CHECK (btrim(file_name) = file_name AND char_length(file_name) BETWEEN 1 AND 200
                                       AND file_name !~ '[\x01-\x1f\x7f-\x9f]'),
  file_sha256     text        CONSTRAINT dte_import_batch_file_sha256_ck CHECK (file_sha256 ~ '^[0-9a-f]{64}$'),
  row_count       integer     NOT NULL CONSTRAINT dte_import_batch_row_count_ck CHECK (row_count BETWEEN 0 AND 2000),
  skipped_count   integer     NOT NULL CONSTRAINT dte_import_batch_skipped_count_ck CHECK (skipped_count BETWEEN 0 AND 2000),
  omitted_count   integer     NOT NULL CONSTRAINT dte_import_batch_omitted_count_ck CHECK (omitted_count BETWEEN 0 AND 1000000),
  annulled_count  integer     NOT NULL CONSTRAINT dte_import_batch_annulled_count_ck CHECK (annulled_count BETWEEN 0 AND 2000),
  date_from       date,
  date_to         date,
  total           bigint      NOT NULL CONSTRAINT dte_import_batch_total_ck CHECK (total BETWEEN 0 AND 2000000000000000),
  created_at      timestamptz NOT NULL DEFAULT now(),
  created_by      uuid,
  updated_at      timestamptz NOT NULL DEFAULT now(),
  updated_by      uuid,
  version         bigint      NOT NULL DEFAULT 1,
  CONSTRAINT dte_import_batch_tenant_id_uq UNIQUE (tenant_id, id),
  -- A request holds 1 to 2 000 rows, each stored or skipped; each earlier row found annulled is one skipped row's (BR-INT-007).
  CONSTRAINT dte_import_batch_counts_ck CHECK (row_count + skipped_count BETWEEN 1 AND 2000 AND annulled_count <= skipped_count),
  -- The first and last issue date of the stored rows, null exactly when none was stored (UC-INT-002 A1).
  CONSTRAINT dte_import_batch_dates_ck CHECK (
    (row_count = 0) = (date_from IS NULL) AND (date_from IS NULL) = (date_to IS NULL) AND date_from <= date_to),
  -- Each stored row's total is at least one cent.
  CONSTRAINT dte_import_batch_total_rows_ck CHECK (total >= row_count AND (row_count > 0 OR total = 0))
);

-- UC-INT-001: the default sort (-importedAt, then the id) and the importedFrom / importedTo range on the import's time.
CREATE INDEX dte_import_batch_created_idx ON dte_import_batch (tenant_id, created_at, id);
-- UC-INT-001: the sort by dateFrom.
CREATE INDEX dte_import_batch_date_idx ON dte_import_batch (tenant_id, date_from, id);

-- 2 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE dte_import_row (
  id                     uuid        PRIMARY KEY,
  tenant_id              uuid        NOT NULL REFERENCES tenant (id),
  batch_id               uuid        NOT NULL,
  position               integer     NOT NULL CONSTRAINT dte_import_row_position_ck CHECK (position BETWEEN 1 AND 2000),
  issuer_nit             text        NOT NULL CONSTRAINT dte_import_row_issuer_nit_ck CHECK (issuer_nit ~ '^[1-9][0-9]{0,11}[0-9K]$'),
  issuer_name            text        NOT NULL CONSTRAINT dte_import_row_issuer_name_ck
                                       CHECK (btrim(issuer_name) = issuer_name AND char_length(issuer_name) BETWEEN 1 AND 200
                                              AND issuer_name !~ '[\x01-\x08\x0a-\x1f\x7f-\x9f]'),
  dte_type               text        NOT NULL CONSTRAINT dte_import_row_dte_type_ck CHECK (dte_type ~ '^[A-Z]{2,10}$'),
  series                 text        NOT NULL CONSTRAINT dte_import_row_series_ck CHECK (series ~ '^[A-Za-z0-9-]{1,20}$'),
  number                 text        NOT NULL CONSTRAINT dte_import_row_number_ck CHECK (number ~ '^[A-Za-z0-9-]{1,20}$'),
  -- BR-INT-007: the DTE's key ignores case, as supplier_invoice's (BR-PAY-002).
  series_key             text        NOT NULL GENERATED ALWAYS AS (upper(series)) STORED,
  number_key             text        NOT NULL GENERATED ALWAYS AS (upper(number)) STORED,
  dte_authorization      uuid,
  issue_date             date        NOT NULL CONSTRAINT dte_import_row_issue_date_ck CHECK (issue_date >= DATE '2026-01-01'),
  sat_status             text        NOT NULL CONSTRAINT dte_import_row_sat_status_ck CHECK (sat_status IN ('VIGENTE', 'ANULADO')),
  sat_status_changed_at  timestamptz,
  currency               text        NOT NULL CONSTRAINT dte_import_row_currency_ck CHECK (currency ~ '^[A-Z]{3}$'),
  total                  bigint      NOT NULL CONSTRAINT dte_import_row_total_ck CHECK (total BETWEEN 1 AND 1000000000000),
  vat                    bigint      CONSTRAINT dte_import_row_vat_ck CHECK (vat BETWEEN 0 AND 1000000000000),
  idp                    bigint      CONSTRAINT dte_import_row_idp_ck CHECK (idp BETWEEN 0 AND 1000000000000),
  status                 text        NOT NULL DEFAULT 'PENDIENTE' CONSTRAINT dte_import_row_status_ck
                                       CHECK (status IN ('PENDIENTE', 'REGISTRADA', 'DESCARTADA')),
  invoice_id             uuid,
  recorded_at            timestamptz,
  recorded_by            uuid,
  discard_reason         text        CONSTRAINT dte_import_row_discard_reason_ck
                                       CHECK (btrim(discard_reason) = discard_reason AND char_length(discard_reason) BETWEEN 1 AND 500
                                              AND discard_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  discarded_at           timestamptz,
  discarded_by           uuid,
  created_at             timestamptz NOT NULL DEFAULT now(),
  created_by             uuid,
  updated_at             timestamptz NOT NULL DEFAULT now(),
  updated_by             uuid,
  version                bigint      NOT NULL DEFAULT 1,
  CONSTRAINT dte_import_row_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT dte_import_row_batch_fk FOREIGN KEY (tenant_id, batch_id) REFERENCES dte_import_batch (tenant_id, id),
  -- A cross-module foreign key (db/CLAUDE.md): purchasing owns the invoice and never learns the row exists.
  CONSTRAINT dte_import_row_invoice_fk FOREIGN KEY (tenant_id, invoice_id) REFERENCES supplier_invoice (tenant_id, id),
  -- The IVA and the IDP are parts of the total (UC-INT-002 E2).
  CONSTRAINT dte_import_row_taxes_ck CHECK (coalesce(vat, 0) + coalesce(idp, 0) <= total),
  -- An invoice with who and when recorded it, together; a REGISTRADA row names one, a PENDIENTE row none; a DESCARTADA row keeps
  -- the voided invoice it had (UC-INT-006 A1).
  CONSTRAINT dte_import_row_recorded_ck CHECK (
    (invoice_id IS NULL) = (recorded_at IS NULL) AND (recorded_at IS NULL) = (recorded_by IS NULL)
    AND (status <> 'REGISTRADA' OR invoice_id IS NOT NULL) AND (status <> 'PENDIENTE' OR invoice_id IS NULL)),
  CONSTRAINT dte_import_row_discarded_ck CHECK (
    (status = 'DESCARTADA') = (discard_reason IS NOT NULL)
    AND (discard_reason IS NULL) = (discarded_at IS NULL) AND (discarded_at IS NULL) = (discarded_by IS NULL)),
  -- The time a later import found it annulled; a row imported ANULADO has none (UC-INT-002 A3).
  CONSTRAINT dte_import_row_sat_ck CHECK (sat_status_changed_at IS NULL OR sat_status = 'ANULADO')
);

-- UC-INT-003: a batch's rows read whole in position order (sorted in memory afterwards, at most 2 000); UC-INT-001's recorded and
-- discarded counts of a page's batches; the batch's foreign key and its commit-time check.
CREATE UNIQUE INDEX dte_import_row_batch_key ON dte_import_row (tenant_id, batch_id, position);
-- BR-INT-007: a DTE once per company, and UC-INT-002's lookup of the request's DTEs among the earlier rows.
CREATE UNIQUE INDEX dte_import_row_dte_uq ON dte_import_row (tenant_id, issuer_nit, series_key, number_key);
CREATE UNIQUE INDEX dte_import_row_authorization_uq ON dte_import_row (tenant_id, dte_authorization)
  WHERE dte_authorization IS NOT NULL;
-- One row per invoice (UC-INT-004 links it), and the foreign key.
CREATE UNIQUE INDEX dte_import_row_invoice_key ON dte_import_row (tenant_id, invoice_id) WHERE invoice_id IS NOT NULL;

-- ---- the batch's guard ----------------------------------------------------------------------------------------------
CREATE FUNCTION dte_import_batch_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'dte_import_batch: a batch is inserted at version 1' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (to_jsonb(NEW) - ARRAY['version', 'updated_at', 'updated_by'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['version', 'updated_at', 'updated_by']) THEN
    RAISE EXCEPTION 'dte_import_batch %: a batch is written once; only its version, updated_at and updated_by change (BR-INT-007)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'dte_import_batch %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER dte_import_batch_guard_tg BEFORE INSERT OR UPDATE ON dte_import_batch
  FOR EACH ROW EXECUTE FUNCTION dte_import_batch_guard();
CREATE TRIGGER dte_import_batch_no_delete_tg BEFORE DELETE ON dte_import_batch FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER dte_import_batch_no_truncate_tg BEFORE TRUNCATE ON dte_import_batch
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- At the commit of its insert, the batch's figures are those of its rows: their count, the sum of their totals and their first
-- and last date. Each row keeps its position in the request (UC-INT-002 step 5), so a skipped DTE leaves a gap: the positions are
-- distinct (dte_import_row_batch_key) and within the request's rows (row_count + skipped_count). Rows enter a batch only in its own
-- transaction (the row's guard), so the figures cannot change afterwards (db-reviewer 2026-11-27, B1).
CREATE FUNCTION dte_import_batch_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  b record;
  r record;
BEGIN
  SELECT bb.row_count, bb.skipped_count, bb.total, bb.date_from, bb.date_to INTO b
    FROM public.dte_import_batch bb WHERE bb.tenant_id = NEW.tenant_id AND bb.id = NEW.id;
  SELECT count(*) AS n, coalesce(max(rr.position), 0) AS last, coalesce(sum(rr.total), 0) AS total, min(rr.issue_date) AS first_date,
         max(rr.issue_date) AS last_date INTO r
    FROM public.dte_import_row rr WHERE rr.tenant_id = NEW.tenant_id AND rr.batch_id = NEW.id;
  IF (r.n, r.total, r.first_date, r.last_date) IS DISTINCT FROM (b.row_count::bigint, b.total, b.date_from, b.date_to)
     OR r.last > b.row_count + b.skipped_count THEN
    RAISE EXCEPTION 'dte_import_batch %: its row count, total and date range are those of its rows, at positions within its request (BR-INT-007)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER dte_import_batch_check_tg
  AFTER INSERT ON dte_import_batch DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION dte_import_batch_check();

-- ---- the row's guard ------------------------------------------------------------------------------------------------
CREATE FUNCTION dte_import_row_guard() RETURNS trigger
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
                            'sat_status', 'sat_status_changed_at', 'updated_at', 'updated_by', 'version', 'series_key', 'number_key'])
     IS DISTINCT FROM
     (to_jsonb(OLD) - ARRAY['status', 'invoice_id', 'recorded_at', 'recorded_by', 'discard_reason', 'discarded_at', 'discarded_by',
                            'sat_status', 'sat_status_changed_at', 'updated_at', 'updated_by', 'version', 'series_key', 'number_key']) THEN
    RAISE EXCEPTION 'dte_import_row %: the DTE as the file gave it is never edited (BR-INT-007)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'dte_import_row %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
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
      IF old_invoice IS DISTINCT FROM 'ANULADA' OR NEW.recorded_at IS NOT DISTINCT FROM OLD.recorded_at THEN
        RAISE EXCEPTION 'dte_import_row %: a recorded row names another invoice, with its new record time, only once its invoice is voided (BR-INT-005)', OLD.id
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
  IF NEW.status = 'DESCARTADA' AND (OLD.status = 'PENDIENTE' OR (OLD.status = 'REGISTRADA' AND old_invoice = 'ANULADA')) THEN
    -- UC-INT-006 and its A1: the voided invoice stays linked, with who recorded it.
    IF (NEW.invoice_id, NEW.recorded_at, NEW.recorded_by) IS DISTINCT FROM (OLD.invoice_id, OLD.recorded_at, OLD.recorded_by) THEN
      RAISE EXCEPTION 'dte_import_row %: a discard keeps the row''s record as it was (BR-INT-005)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  RAISE EXCEPTION 'dte_import_row %: % to % is not a change a row makes (BR-INT-005; a recorded row is discarded only once its invoice is voided)',
    OLD.id, OLD.status, NEW.status USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER dte_import_row_guard_tg BEFORE INSERT OR UPDATE ON dte_import_row FOR EACH ROW EXECUTE FUNCTION dte_import_row_guard();
CREATE TRIGGER dte_import_row_no_delete_tg BEFORE DELETE ON dte_import_row FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER dte_import_row_no_truncate_tg BEFORE TRUNCATE ON dte_import_row FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 3: the row and its invoice agree, read at commit as they stand then (UC-INT-004 links them; BR-INT-005).
CREATE FUNCTION dte_import_row_invoice_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
  i record;
BEGIN
  SELECT rr.invoice_id, rr.issuer_nit, rr.series_key, rr.number_key, rr.dte_authorization, rr.issue_date, rr.total INTO r
    FROM public.dte_import_row rr WHERE rr.tenant_id = NEW.tenant_id AND rr.id = NEW.id;
  IF r.invoice_id IS NULL THEN
    RETURN NULL; -- the table's check refuses a REGISTRADA row without one
  END IF;
  SELECT si.status, s.nit, si.dte_series_key, si.dte_number_key, si.dte_authorization, si.invoice_date, si.total INTO i
    FROM public.supplier_invoice si JOIN public.supplier s ON s.tenant_id = si.tenant_id AND s.id = si.supplier_id
   WHERE si.tenant_id = NEW.tenant_id AND si.id = r.invoice_id;
  IF i.status IS DISTINCT FROM 'CONTABILIZADA' OR i.nit IS DISTINCT FROM r.issuer_nit OR i.dte_series_key IS DISTINCT FROM r.series_key
     OR i.dte_number_key IS DISTINCT FROM r.number_key
     OR (r.dte_authorization IS NOT NULL AND i.dte_authorization IS DISTINCT FROM r.dte_authorization)
     OR i.invoice_date IS DISTINCT FROM r.issue_date OR i.total IS DISTINCT FROM r.total THEN
    RAISE EXCEPTION 'dte_import_row %: a row names a live invoice of its own DTE: the supplier of its NIT, its series, number, authorisation, date and total (BR-INT-005)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER dte_import_row_invoice_tg
  AFTER UPDATE OF invoice_id ON dte_import_row DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.invoice_id IS DISTINCT FROM OLD.invoice_id) EXECUTE FUNCTION dte_import_row_invoice_check();

-- ---- isolation and grants -------------------------------------------------------------------------------------------
ALTER TABLE dte_import_batch ENABLE ROW LEVEL SECURITY;
ALTER TABLE dte_import_batch FORCE ROW LEVEL SECURITY;
CREATE POLICY dte_import_batch_isolation ON dte_import_batch
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE dte_import_row ENABLE ROW LEVEL SECURITY;
ALTER TABLE dte_import_row FORCE ROW LEVEL SECURITY;
CREATE POLICY dte_import_row_isolation ON dte_import_row
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON dte_import_batch TO bba_app;
GRANT INSERT (id, tenant_id, source, file_name, file_sha256, row_count, skipped_count, omitted_count, annulled_count, date_from, date_to,
  total, created_at, created_by, updated_at, updated_by) ON dte_import_batch TO bba_app;
GRANT UPDATE (version, updated_at, updated_by) ON dte_import_batch TO bba_app;
GRANT SELECT ON dte_import_row TO bba_app;
GRANT INSERT (id, tenant_id, batch_id, position, issuer_nit, issuer_name, dte_type, series, number, dte_authorization, issue_date,
  sat_status, currency, total, vat, idp, created_at, created_by, updated_at, updated_by) ON dte_import_row TO bba_app;
-- Stage 1: a discard (UC-INT-006) and an annulment found by an import (UC-INT-002). The record's columns (invoice_id, recorded_at,
-- recorded_by) are granted with UC-INT-004 and UC-INT-005.
GRANT UPDATE (status, discard_reason, discarded_at, discarded_by, sat_status, sat_status_changed_at, updated_at, updated_by, version)
  ON dte_import_row TO bba_app;

-- Writers: the batch is inserted outside any savepoint (a PL/pgSQL EXCEPTION block or a NESTED transaction is one), in its own
-- statement before its rows' (a CTE inserting both in one statement would not see the batch); an owner's repair of a row is one
-- UPDATE that raises its version by one. A record is refused while SAT shows the DTE annulled (BR-INT-004); a record followed by
-- an annulment is allowed (UC-INT-002, TC-INT-002-04).
--
-- Review (db-reviewer 2026-11-27, first pass) applied before the first apply: B1, the batch check allows the gaps a skipped DTE
-- leaves in the positions; W4, a record refused while sat_status is ANULADO; W5, the savepoint rule stated; INFO, a relink takes a
-- new recorded_at. B2 (a tab or a line break in the discard reason and the file name) is answered by the body validation, which
-- refuses every control character in both (single-line texts, as every other reason of the schema): no input reaches the checks.
--
-- Second pass (db-reviewer 2026-11-27): PASS; its three plan warnings answered at volume below (the open orders, the series and
-- number join, the earlier rows of an import, with their generic plans), and a batch's rows read in position order alone (unique
-- in the batch, so no tiebreaker and no sort).
--
-- Plans (DteIndexPlanTest, -PvolumeTests; EXPLAIN (ANALYZE, BUFFERS) as the application role, tenant bound, parallel workers off,
-- warm): one tenant, 60 batches of 2 000 rows (120 000 rows, one in ten discarded), 20 000 supplier invoices of 50 suppliers (half
-- with an authorisation, one in twenty voided), 400 approved orders of two lines, one invoice in 40 billing one; analysed.
--   UC-INT-001 the default page and the importedFrom / importedTo count: 0.03 ms and 0.02 ms (60 batches are two pages: a scan;
--     dte_import_batch_created_idx and _date_idx serve the sorts once the table grows).
--   UC-INT-001 the recorded and discarded counts of a page of 50 batches (100 000 rows, most of the table): a scan and a
--     HashAggregate, 20 ms, inside the 60 ms budget; a page of real batches holds far fewer rows.
--   UC-INT-003 a batch's 2 000 rows: Index Scan on dte_import_row_batch_key in position order, no sort; 0.33 ms.
--   UC-INT-002 a request's 2 000 DTEs among the stored rows: custom plan a hash join over the rows for the keys (cheaper than 2 000
--     probes at this size) and dte_import_row_authorization_uq for the authorisations, 26 ms; generic plan probes
--     dte_import_row_dte_uq and dte_import_row_authorization_uq, 6.7 ms.
--   ReceivedDteChecks: 1 000 authorisations on supplier_invoice_dte_authorization_idx 0.78 ms; 2 000 supplier, series and number
--     keys a hash join over the live invoices 4.3 ms (generic plan on supplier_invoice_dte_uq, 2.7 ms); the open orders of 50
--     suppliers with their billed quantities (supplier_invoice_line_order_idx) 1.7 ms; 2 000 invoice states on supplier_invoice_pkey
--     0.81 ms; Suppliers.byNits on supplier_nit_uq 0.03 ms.
--   The whole read of a 2 000-row batch through the API (TC-INT-003-10): 23 statements, about 30 ms, as many as for 20 rows.
