-- The import file (IMP), its lines, its DUCA and its advances, and a supplier invoice's file. Owning module: purchasing.
-- Implements: UC-PUR-020..026 (list, see, create, change or cancel a file; record and void its DUCA; detach an advance's leftover and
-- attach one), UC-PAY-003 as revised (an import invoice names its file), UC-SUP-008 as revised (SUP_HAS_OPEN_IMPORTS); BR-PUR-015
-- (the file), BR-PUR-017 (the DUCA), BR-PUR-021 (detaching), BR-PUR-022, BR-NUM-002 as widened (IMP), BR-COA-007 (DUCA_PAYABLE),
-- BR-INT-014 (a rate a DUCA cites is not voided) (slice 16c, gap G-29; the list `16-v231.md`, a-48 c, a-50 a, a-53 a, c-103 a, R-9,
-- Decisions 1 and 2). After V20261212030100__pay_foreign_invoice. The close of a file (CIERRE_SOLICITADO, CERRADO, its approval, the
-- allocation and the stock) is slice 16d's; its columns are here so that stage adds none, and it restates import_file_guard.
-- The SAT payment kind DUCA (UC-PAY-020, UC-PAY-021 as revised) and the refusal of a DUCA's void while that payment is pending or
-- posted (PUR_DUCA_PAID) are not built here: sat_payment has no kind DUCA on main.
--
-- 1. import_file: one row per file (IMP-YYYY-NNNNNN, the year of its date): the supplier from abroad it imports from, the branch,
--    the dates, the shipment reference, the currency USD, and the rate, null until a DUCA fixes it (a-48 c) with the stored rate's
--    id. Status ABIERTO, CIERRE_SOLICITADO, CERRADO or CANCELADO; this stage moves ABIERTO to CANCELADO only. The rubros ticked
--    reviewed (rubros_reviewed, the cost rubros only), and the columns the close writes.
-- 2. import_file_line: a product, a quantity in thousandths and an amount in USD cents; the columns the close writes (base_gtq,
--    allocated, landed_total) are null until then. Inserted and deleted only while the file is ABIERTO, with no live DUCA and no
--    live invoice of the file (the lines are replaced whole by a change of the open file); never updated by the application here.
-- 3. import_duca: the DUCA, one live per file: its number and date, the rate of that date (the stored rate's id), the DAI and the IVA
--    in quetzales (cents), the three accounts it posts to (the role ADVANCES's, VAT_CREDIT's and DUCA_PAYABLE's when it posted), its
--    entry. Inserted CONTABILIZADA, annulled by another person than its recorder (BR-APR-007), only while the file is ABIERTO and no
--    live invoice of the file bills merchandise at its rate.
-- 4. import_duca_agrees: the DUCA's entry is its own (CO, PURCHASING, IMPORT_DUCA, of its date, total and number), debits the DAI to the
--    ADVANCES account and the IVA to the VAT_CREDIT account and credits both to the DUCA_PAYABLE account, each line with the file's
--    branch and no other dimension; the file's rate is the live DUCA's, null when none.
-- 5. import_file_advance: an advance of kind IMPORTACION of the file's supplier attached to the file; a detach records its reason,
--    who and when; one live attachment per advance.
-- 6. supplier_invoice.import_file_id: an import invoice's file (the file's supplier, USD, the file ABIERTO, each merchandise line a
--    product of the file's lines, and a DUCA recorded first when it has merchandise lines: PUR_IMPORT_RATE_MISSING, a-64 a).
-- 7. exchange_rate_import_duca_tg: a rate is not voided while a live DUCA cites it (BR-INT-014), beside 16b's invoice trigger.
--
-- import_file_line and import_file_advance carry no created_*/updated_*/version columns: a line is replaced whole (delete and insert,
-- while the file is open and empty) and an attachment changes only by its one detach, so the file's own version and trace record both.
-- supplier_invoice_entry_agrees is not restated: an import (USD) invoice applies no advance (supplier_invoice_foreign_ck), so its
-- advance-account check never meets the import lines debited to the same account; slice 16d restates it when that is lifted.
--
-- Functions are new; nothing of main is restated. RLS and FORCE on every table. The grants name the columns the application writes.

-- ---- 1. the file ------------------------------------------------------------------------------------------------------------------

CREATE TABLE import_file (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  number            text        COLLATE "C" NOT NULL CONSTRAINT import_file_number_ck CHECK (number ~ '^IMP-[0-9]{4}-[0-9]{6,}$'),
  supplier_id       uuid        NOT NULL,
  branch_id         uuid        NOT NULL,
  file_date         date        NOT NULL CONSTRAINT import_file_date_ck CHECK (file_date >= DATE '2026-01-01'),
  eta               date,
  shipment_ref      text        CONSTRAINT import_file_shipment_ck
                                  CHECK (btrim(shipment_ref) = shipment_ref AND char_length(shipment_ref) BETWEEN 1 AND 80
                                         AND shipment_ref !~ '[\x01-\x1f\x7f-\x9f]'),
  currency          text        NOT NULL DEFAULT 'USD' CONSTRAINT import_file_currency_ck CHECK (currency = 'USD'),
  rate              numeric(18,6) CONSTRAINT import_file_rate_ck CHECK (rate > 0 AND rate < 1000),
  rate_id           uuid,
  status            text        NOT NULL DEFAULT 'ABIERTO' CONSTRAINT import_file_status_ck
                                  CHECK (status IN ('ABIERTO', 'CIERRE_SOLICITADO', 'CERRADO', 'CANCELADO')),
  rubros_reviewed   text[]      NOT NULL DEFAULT '{}' CONSTRAINT import_file_reviewed_ck CHECK (
                                  rubros_reviewed <@ ARRAY['FLETE_INTERNACIONAL', 'SEGURO', 'DAI', 'AGENTE_ADUANERO', 'TRANSPORTE_LOCAL',
                                                           'IMPUESTOS_NO_RECUPERABLES', 'OTROS_COSTOS']::text[]
                                  AND array_position(rubros_reviewed, NULL) IS NULL),
  -- Slice 16d: the close's round, its entry and its date.
  current_round_id  uuid,
  close_entry_id    uuid,
  closed_on         date,
  cancel_reason     text        CONSTRAINT import_file_cancel_reason_ck
                                  CHECK (btrim(cancel_reason) = cancel_reason AND char_length(cancel_reason) BETWEEN 1 AND 500
                                         AND cancel_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  cancelled_at      timestamptz,
  cancelled_by      uuid,
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT import_file_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT import_file_number_key UNIQUE (tenant_id, number),
  CONSTRAINT import_file_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM file_date)::integer),
  CONSTRAINT import_file_rate_pair_ck CHECK ((rate IS NULL) = (rate_id IS NULL)),
  CONSTRAINT import_file_cancel_ck CHECK (
    (status = 'CANCELADO') = (cancel_reason IS NOT NULL)
    AND (cancel_reason IS NULL) = (cancelled_at IS NULL) AND (cancel_reason IS NULL) = (cancelled_by IS NULL)),
  CONSTRAINT import_file_closed_ck CHECK ((status = 'CERRADO') = (closed_on IS NOT NULL AND close_entry_id IS NOT NULL)),
  CONSTRAINT import_file_supplier_fk FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier (tenant_id, id),
  CONSTRAINT import_file_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT import_file_rate_fk FOREIGN KEY (tenant_id, rate_id) REFERENCES exchange_rate (tenant_id, id)
);

-- UC-PUR-020's default sort (the date, then the number, newest first; the id), its date filter.
CREATE INDEX import_file_date_idx ON import_file (tenant_id, file_date, number, id);
-- A supplier's files (UC-PUR-020's filter, the supplier's stop hold, UC-PAY-003's file choice) and the foreign key.
CREATE INDEX import_file_supplier_idx ON import_file (tenant_id, supplier_id, status);
-- The foreign keys of the branch and the rate.
CREATE INDEX import_file_branch_idx ON import_file (tenant_id, branch_id);
CREATE INDEX import_file_rate_idx ON import_file (tenant_id, rate_id) WHERE rate_id IS NOT NULL;

-- A file's lines (UC-PUR-021) and the foreign key of the product.
CREATE TABLE import_file_line (
  id              uuid        PRIMARY KEY,
  tenant_id       uuid        NOT NULL REFERENCES tenant (id),
  file_id         uuid        NOT NULL,
  line_no         integer     NOT NULL CONSTRAINT import_file_line_no_ck CHECK (line_no BETWEEN 1 AND 500),
  product_id      uuid        NOT NULL,
  quantity        bigint      NOT NULL CONSTRAINT import_file_line_quantity_ck CHECK (quantity BETWEEN 1 AND 1000000000000),
  amount_usd      bigint      NOT NULL CONSTRAINT import_file_line_amount_ck CHECK (amount_usd BETWEEN 1 AND 1000000000000),
  -- Slice 16d, written at the close.
  base_gtq        bigint      CONSTRAINT import_file_line_base_ck CHECK (base_gtq >= 0),
  allocated       bigint      CONSTRAINT import_file_line_allocated_ck CHECK (allocated >= 0),
  landed_total    bigint      CONSTRAINT import_file_line_landed_ck CHECK (landed_total >= 0),
  CONSTRAINT import_file_line_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT import_file_line_no_uq UNIQUE (tenant_id, file_id, line_no),
  CONSTRAINT import_file_line_product_uq UNIQUE (tenant_id, file_id, product_id),
  CONSTRAINT import_file_line_file_fk FOREIGN KEY (tenant_id, file_id) REFERENCES import_file (tenant_id, id),
  CONSTRAINT import_file_line_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);

CREATE INDEX import_file_line_product_idx ON import_file_line (tenant_id, product_id);

-- ---- 2. the DUCA ------------------------------------------------------------------------------------------------------------------

CREATE TABLE import_duca (
  id                  uuid        PRIMARY KEY,
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  file_id             uuid        NOT NULL,
  duca_number         text        NOT NULL CONSTRAINT import_duca_number_ck
                                    CHECK (btrim(duca_number) = duca_number AND char_length(duca_number) BETWEEN 1 AND 40
                                           AND duca_number !~ '[\x01-\x1f\x7f-\x9f]'),
  duca_date           date        NOT NULL CONSTRAINT import_duca_date_ck CHECK (duca_date >= DATE '2026-01-01'),
  rate                numeric(18,6) NOT NULL CONSTRAINT import_duca_rate_ck CHECK (rate > 0 AND rate < 1000),
  rate_id             uuid        NOT NULL,
  rate_date           date        NOT NULL,
  dai                 bigint      NOT NULL CONSTRAINT import_duca_dai_ck CHECK (dai BETWEEN 0 AND 1000000000000),
  iva                 bigint      NOT NULL CONSTRAINT import_duca_iva_ck CHECK (iva BETWEEN 0 AND 1000000000000),
  dai_account_id      uuid        NOT NULL,
  iva_account_id      uuid        NOT NULL,
  payable_account_id  uuid        NOT NULL,
  status              text        NOT NULL DEFAULT 'CONTABILIZADA' CONSTRAINT import_duca_status_ck
                                    CHECK (status IN ('CONTABILIZADA', 'ANULADA')),
  entry_id            uuid        NOT NULL,
  void_reason         text        CONSTRAINT import_duca_void_reason_ck
                                    CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                           AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at           timestamptz,
  voided_by           uuid,
  created_at          timestamptz NOT NULL DEFAULT now(),
  created_by          uuid        NOT NULL,
  updated_at          timestamptz NOT NULL DEFAULT now(),
  updated_by          uuid,
  version             bigint      NOT NULL DEFAULT 1,
  CONSTRAINT import_duca_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT import_duca_entry_key UNIQUE (tenant_id, entry_id),
  CONSTRAINT import_duca_amounts_ck CHECK (dai + iva > 0),
  CONSTRAINT import_duca_accounts_ck CHECK (dai_account_id <> iva_account_id AND dai_account_id <> payable_account_id
                                           AND iva_account_id <> payable_account_id),
  CONSTRAINT import_duca_rate_date_ck CHECK (rate_date <= duca_date AND duca_date <= rate_date + 7),
  -- BR-APR-007: annulled by another person than its recorder.
  CONSTRAINT import_duca_void_ck CHECK (
    (status = 'CONTABILIZADA' AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADA' AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL
        AND voided_by <> created_by)),
  CONSTRAINT import_duca_file_fk FOREIGN KEY (tenant_id, file_id) REFERENCES import_file (tenant_id, id),
  CONSTRAINT import_duca_rate_fk FOREIGN KEY (tenant_id, rate_id) REFERENCES exchange_rate (tenant_id, id),
  CONSTRAINT import_duca_dai_account_fk FOREIGN KEY (tenant_id, dai_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT import_duca_iva_account_fk FOREIGN KEY (tenant_id, iva_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT import_duca_payable_account_fk FOREIGN KEY (tenant_id, payable_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT import_duca_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- One live DUCA per file (BR-PUR-017), and one live per number of the company.
CREATE UNIQUE INDEX import_duca_file_live_uq ON import_duca (tenant_id, file_id) WHERE status = 'CONTABILIZADA';
CREATE UNIQUE INDEX import_duca_number_live_uq ON import_duca (tenant_id, duca_number) WHERE status = 'CONTABILIZADA';
-- The rate's hold (BR-INT-014) and the foreign key.
CREATE INDEX import_duca_rate_idx ON import_duca (tenant_id, rate_id);
-- The foreign keys of the three accounts.
CREATE INDEX import_duca_dai_account_idx ON import_duca (tenant_id, dai_account_id);
CREATE INDEX import_duca_iva_account_idx ON import_duca (tenant_id, iva_account_id);
CREATE INDEX import_duca_payable_account_idx ON import_duca (tenant_id, payable_account_id);
-- A file's DUCAs in every state (UC-PUR-021): the unique index above covers the live one only.
CREATE INDEX import_duca_file_idx ON import_duca (tenant_id, file_id, created_at);

-- ---- 3. the advances of a file ----------------------------------------------------------------------------------------------------

CREATE TABLE import_file_advance (
  id               uuid        PRIMARY KEY,
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  file_id          uuid        NOT NULL,
  advance_id       uuid        NOT NULL,
  attached_at      timestamptz NOT NULL DEFAULT now(),
  attached_by      uuid        NOT NULL,
  detached_at      timestamptz,
  detached_by      uuid,
  detached_reason  text        CONSTRAINT import_file_advance_reason_ck
                                 CHECK (btrim(detached_reason) = detached_reason AND char_length(detached_reason) BETWEEN 1 AND 500
                                        AND detached_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  CONSTRAINT import_file_advance_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT import_file_advance_detach_ck CHECK (
    (detached_reason IS NULL) = (detached_at IS NULL) AND (detached_reason IS NULL) = (detached_by IS NULL)),
  CONSTRAINT import_file_advance_file_fk FOREIGN KEY (tenant_id, file_id) REFERENCES import_file (tenant_id, id),
  CONSTRAINT import_file_advance_advance_fk FOREIGN KEY (tenant_id, advance_id) REFERENCES advance (tenant_id, id)
);

-- BR-PUR-021: an advance is attached to one file at a time.
CREATE UNIQUE INDEX import_file_advance_live_uq ON import_file_advance (tenant_id, advance_id) WHERE detached_at IS NULL;
-- A file's attachments (UC-PUR-021, the cancel's check) and the foreign key.
CREATE INDEX import_file_advance_file_idx ON import_file_advance (tenant_id, file_id, attached_at);
CREATE INDEX import_file_advance_advance_idx ON import_file_advance (tenant_id, advance_id);

-- ---- 4. the invoice's file --------------------------------------------------------------------------------------------------------

ALTER TABLE supplier_invoice
  ADD COLUMN import_file_id uuid,
  ADD CONSTRAINT supplier_invoice_import_file_fk FOREIGN KEY (tenant_id, import_file_id) REFERENCES import_file (tenant_id, id),
  ADD CONSTRAINT supplier_invoice_import_file_ck CHECK (import_file_id IS NULL OR currency = 'USD');
-- A file's invoices (UC-PUR-021, the cancel's, the DUCA void's and the line edit's checks) and the foreign key.
CREATE INDEX supplier_invoice_import_file_idx ON supplier_invoice (tenant_id, import_file_id) WHERE import_file_id IS NOT NULL;
GRANT INSERT (import_file_id) ON supplier_invoice TO bba_app;

-- ---- 5. the guards ----------------------------------------------------------------------------------------------------------------

-- What keeps a file's lines and attachments fixed: a live DUCA or a live invoice of the file (BR-PUR-017, BR-PUR-022).
CREATE FUNCTION import_file_has_documents(p_tenant uuid, p_file uuid) RETURNS boolean
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT EXISTS (SELECT 1 FROM public.import_duca d WHERE d.tenant_id = p_tenant AND d.file_id = p_file AND d.status = 'CONTABILIZADA')
      OR EXISTS (SELECT 1 FROM public.supplier_invoice i WHERE i.tenant_id = p_tenant AND i.import_file_id = p_file AND i.status <> 'ANULADA')
$$;

CREATE FUNCTION import_file_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own  text[] := ARRAY['eta', 'shipment_ref', 'rubros_reviewed', 'rate', 'rate_id', 'status', 'cancel_reason', 'cancelled_at',
                       'cancelled_by', 'updated_at', 'updated_by', 'version'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ABIERTO' OR NEW.version <> 1 OR NEW.rate IS NOT NULL OR NEW.cancel_reason IS NOT NULL
       OR NEW.current_round_id IS NOT NULL OR NEW.close_entry_id IS NOT NULL OR NEW.closed_on IS NOT NULL
       OR cardinality(NEW.rubros_reviewed) <> 0 THEN
      RAISE EXCEPTION 'import_file %: inserted ABIERTO at version 1, with no rate, no close and no cancellation (BR-PUR-015)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-SUP-002 / UC-PUR-022: the supplier is from abroad.
    IF NOT EXISTS (SELECT 1 FROM public.supplier s WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.supplier_id AND s.origin = 'EXTERIOR') THEN
      RAISE EXCEPTION 'import_file %: its supplier is one from abroad (BR-PUR-015)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'import_file %: only the dates, the shipment, the reviewed rubros, the rate, the status and the update trace change (BR-PUR-015)',
      OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'import_file %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- A check cannot hold a subquery, so the reviewed rubros' distinctness is proved here.
  IF cardinality(NEW.rubros_reviewed) <> (SELECT count(DISTINCT x) FROM unnest(NEW.rubros_reviewed) AS x) THEN
    RAISE EXCEPTION 'import_file %: a rubro is ticked once (BR-PUR-015)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 16c: only an open file changes; the close's states are slice 16d's, which restates this guard.
  IF OLD.status <> 'ABIERTO' OR NEW.status NOT IN ('ABIERTO', 'CANCELADO') THEN
    RAISE EXCEPTION 'import_file %: % to % is not a change of BR-PUR-015', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'CANCELADO' AND (public.import_file_has_documents(OLD.tenant_id, OLD.id)
       OR EXISTS (SELECT 1 FROM public.import_file_advance a WHERE a.tenant_id = OLD.tenant_id AND a.file_id = OLD.id AND a.detached_at IS NULL)) THEN
    RAISE EXCEPTION 'import_file %: cancelled only while nothing is attached (BR-PUR-015)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'CANCELADO' AND (NEW.rate IS DISTINCT FROM OLD.rate OR NEW.rubros_reviewed IS DISTINCT FROM OLD.rubros_reviewed
       OR NEW.eta IS DISTINCT FROM OLD.eta OR NEW.shipment_ref IS DISTINCT FROM OLD.shipment_ref) THEN
    RAISE EXCEPTION 'import_file %: a cancellation changes nothing else (BR-PUR-015)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER import_file_guard_tg BEFORE INSERT OR UPDATE ON import_file FOR EACH ROW EXECUTE FUNCTION import_file_guard();
CREATE TRIGGER import_file_no_delete_tg BEFORE DELETE ON import_file FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER import_file_no_truncate_tg BEFORE TRUNCATE ON import_file FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

CREATE FUNCTION import_file_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f  record;
  r  record := CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
BEGIN
  SELECT status, number INTO f FROM public.import_file WHERE tenant_id = r.tenant_id AND id = r.file_id;
  IF NOT FOUND OR f.status <> 'ABIERTO' OR public.import_file_has_documents(r.tenant_id, r.file_id) THEN
    RAISE EXCEPTION 'import_file %: its lines change only while it is open with no DUCA and no invoice (BR-PUR-015)', f.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN r;
END
$$;

CREATE TRIGGER import_file_line_guard_tg BEFORE INSERT OR DELETE ON import_file_line FOR EACH ROW EXECUTE FUNCTION import_file_line_guard();
CREATE TRIGGER import_file_line_no_truncate_tg BEFORE TRUNCATE ON import_file_line FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

CREATE FUNCTION import_duca_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own  text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
  f    record;
BEGIN
  SELECT status, number, supplier_id INTO f FROM public.import_file WHERE tenant_id = NEW.tenant_id AND id = NEW.file_id;
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'CONTABILIZADA' OR NEW.version <> 1 OR NEW.void_reason IS NOT NULL THEN
      RAISE EXCEPTION 'import_duca %: inserted CONTABILIZADA at version 1, with no void (BR-PUR-017)', NEW.duca_number
        USING ERRCODE = 'check_violation';
    END IF;
    IF f.status IS DISTINCT FROM 'ABIERTO' THEN
      RAISE EXCEPTION 'import_duca %: its file % is open (BR-PUR-017)', NEW.duca_number, f.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA') THEN
    RAISE EXCEPTION 'import_duca %: % to % is not a change of BR-PUR-017', OLD.duca_number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'import_duca %: a void changes only its own columns (BR-PUR-017)', OLD.duca_number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 OR NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_at IS DISTINCT FROM NEW.updated_at THEN
    RAISE EXCEPTION 'import_duca %: a void is recorded for its updater, the version up by one', OLD.duca_number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: its recorder does not void it (import_duca_void_ck behind this).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'import_duca %: its recorder does not void it (BR-APR-007)', OLD.duca_number USING ERRCODE = 'check_violation';
  END IF;
  IF f.status IS DISTINCT FROM 'ABIERTO' THEN
    RAISE EXCEPTION 'import_duca %: voided only while its file % is open (BR-PUR-017)', OLD.duca_number, f.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PUR-017: a live invoice of the file bills merchandise only once the DUCA fixed the file's rate (the invoice itself converts at
  -- its own date's stored rate, BR-PUR-022; the file's rate is slice 16d's allocation base).
  IF EXISTS (SELECT 1 FROM public.supplier_invoice i
               JOIN public.supplier_invoice_line l ON l.tenant_id = i.tenant_id AND l.invoice_id = i.id
              WHERE i.tenant_id = OLD.tenant_id AND i.import_file_id = OLD.file_id AND i.status <> 'ANULADA'
                AND l.kind = 'IMPORTACION' AND l.rubro = 'MERCADERIA') THEN
    RAISE EXCEPTION 'import_duca %: a live invoice of the file bills merchandise at its rate (BR-PUR-017)', OLD.duca_number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER import_duca_guard_tg BEFORE INSERT OR UPDATE ON import_duca FOR EACH ROW EXECUTE FUNCTION import_duca_guard();
CREATE TRIGGER import_duca_no_delete_tg BEFORE DELETE ON import_duca FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER import_duca_no_truncate_tg BEFORE TRUNCATE ON import_duca FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

CREATE FUNCTION import_file_advance_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f  record;
  a  record;
BEGIN
  SELECT status, number, supplier_id INTO f FROM public.import_file WHERE tenant_id = NEW.tenant_id AND id = NEW.file_id;
  IF f.status IS DISTINCT FROM 'ABIERTO' THEN
    RAISE EXCEPTION 'import_file %: its advances change only while it is open (BR-PUR-021)', f.number USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    IF NEW.detached_at IS NOT NULL THEN
      RAISE EXCEPTION 'import_file %: an advance is attached whole, not detached (BR-PUR-021)', f.number USING ERRCODE = 'check_violation';
    END IF;
    SELECT kind, supplier_id, status, number INTO a FROM public.advance WHERE tenant_id = NEW.tenant_id AND id = NEW.advance_id;
    IF a.kind IS DISTINCT FROM 'IMPORTACION' OR a.supplier_id IS DISTINCT FROM f.supplier_id
       OR a.status NOT IN ('PENDIENTE_PAGO', 'PAGADO') THEN
      RAISE EXCEPTION 'import_file %: it takes an import advance of its supplier, not cancelled (BR-PUR-021)', f.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.detached_at IS NOT NULL OR NEW.detached_at IS NULL
     OR (to_jsonb(NEW) - ARRAY['detached_at', 'detached_by', 'detached_reason'])
        IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['detached_at', 'detached_by', 'detached_reason']) THEN
    RAISE EXCEPTION 'import_file %: an attachment changes only by its one detach (BR-PUR-021)', f.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER import_file_advance_guard_tg BEFORE INSERT OR UPDATE ON import_file_advance
  FOR EACH ROW EXECUTE FUNCTION import_file_advance_guard();
CREATE TRIGGER import_file_advance_no_delete_tg BEFORE DELETE ON import_file_advance FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER import_file_advance_no_truncate_tg BEFORE TRUNCATE ON import_file_advance FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- 6. the DUCA's agreement at commit --------------------------------------------------------------------------------------------

-- The agreement of one DUCA with its file, its rate and its entry, as all stand at commit; and the file's rate with its live DUCA.
CREATE FUNCTION import_duca_agrees(p_tenant uuid, p_duca uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  d  record;
  f  record;
BEGIN
  SELECT * INTO d FROM public.import_duca WHERE tenant_id = p_tenant AND id = p_duca;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'import_duca %: an entry of a DUCA needs its DUCA (BR-JRN-014)', p_duca USING ERRCODE = 'check_violation';
  END IF;
  SELECT * INTO f FROM public.import_file WHERE tenant_id = d.tenant_id AND id = d.file_id;
  -- BR-INT-003: the DUCA converts at a stored rate of its date or the 7 days before, USD.
  IF NOT EXISTS (SELECT 1 FROM public.exchange_rate r
                  WHERE r.tenant_id = d.tenant_id AND r.id = d.rate_id AND r.currency = 'USD' AND r.rate = d.rate
                    AND r.rate_date = d.rate_date AND (d.status <> 'CONTABILIZADA' OR r.status = 'ACTIVE')
                  FOR SHARE OF r) THEN
    RAISE EXCEPTION 'import_duca %: it cites a stored rate of US dollars, of that figure and date (BR-INT-003, BR-PUR-017)', d.duca_number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = d.tenant_id AND e.id = d.entry_id AND e.origin = 'PURCHASING' AND e.type = 'CO'
          AND e.document_type = 'IMPORT_DUCA' AND e.document_id = d.id AND e.document_purpose = 'MAIN'
          AND e.document_date = d.duca_date AND e.total = d.dai + d.iva AND e.reference = d.duca_number
          AND e.line_count = (CASE WHEN d.dai > 0 THEN 1 ELSE 0 END) + (CASE WHEN d.iva > 0 THEN 1 ELSE 0 END) + 1
          AND e.status = CASE d.status WHEN 'CONTABILIZADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'import_duca %: its entry must be its own, CO, of its date, total and number, posted while posted and voided once annulled (BR-JRN-014, BR-PUR-017)',
      d.duca_number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PUR-017: the DAI debits the account of the role ADVANCES, the IVA the credit account, and the sum credits the DUCA's payable,
  -- each line with the file's branch and no other dimension.
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = d.tenant_id AND l.entry_id = d.entry_id)
       <> (CASE WHEN d.dai > 0 THEN 1 ELSE 0 END) + (CASE WHEN d.iva > 0 THEN 1 ELSE 0 END) + 1
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = d.tenant_id AND l.entry_id = d.entry_id
          AND NOT (
            l.branch_id IS NOT DISTINCT FROM f.branch_id AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL
            AND ((d.dai > 0 AND l.account_id = d.dai_account_id AND l.debit = d.dai AND l.credit = 0)
                 OR (d.iva > 0 AND l.account_id = d.iva_account_id AND l.debit = d.iva AND l.credit = 0)
                 OR (l.account_id = d.payable_account_id AND l.credit = d.dai + d.iva AND l.debit = 0))))
     OR (d.dai > 0 AND NOT EXISTS (SELECT 1 FROM public.journal_entry_line l WHERE l.tenant_id = d.tenant_id AND l.entry_id = d.entry_id
                                      AND l.account_id = d.dai_account_id AND l.debit = d.dai))
     OR (d.iva > 0 AND NOT EXISTS (SELECT 1 FROM public.journal_entry_line l WHERE l.tenant_id = d.tenant_id AND l.entry_id = d.entry_id
                                      AND l.account_id = d.iva_account_id AND l.debit = d.iva))
     OR NOT EXISTS (SELECT 1 FROM public.journal_entry_line l WHERE l.tenant_id = d.tenant_id AND l.entry_id = d.entry_id
                       AND l.account_id = d.payable_account_id AND l.credit = d.dai + d.iva) THEN
    RAISE EXCEPTION 'import_duca %: its entry debits the DAI and the IVA and credits the DUCA''s payable for their sum, each with the file''s branch and no other dimension (BR-PUR-017)',
      d.duca_number USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.import_file_agrees(d.tenant_id, d.file_id);
END
$$;

-- The file's rate is the live DUCA's, and null when there is none (a-48 c).
CREATE FUNCTION import_file_agrees(p_tenant uuid, p_file uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f  record;
  live_rate_id  uuid;
  live_rate     numeric;
BEGIN
  SELECT * INTO f FROM public.import_file WHERE tenant_id = p_tenant AND id = p_file;
  IF NOT FOUND THEN
    RETURN;
  END IF;
  SELECT d.rate_id, d.rate INTO live_rate_id, live_rate
    FROM public.import_duca d WHERE d.tenant_id = f.tenant_id AND d.file_id = f.id AND d.status = 'CONTABILIZADA';
  IF f.status <> 'CANCELADO' AND f.rate IS NULL AND EXISTS (
       SELECT 1 FROM public.supplier_invoice i
         JOIN public.supplier_invoice_line l ON l.tenant_id = i.tenant_id AND l.invoice_id = i.id
        WHERE i.tenant_id = f.tenant_id AND i.import_file_id = f.id AND i.status <> 'ANULADA'
          AND l.kind = 'IMPORTACION' AND l.rubro = 'MERCADERIA') THEN
    RAISE EXCEPTION 'import_file %: a live invoice bills merchandise, so the file keeps the rate of its DUCA (BR-PUR-017)', f.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF f.status <> 'CANCELADO' AND (f.rate_id IS DISTINCT FROM live_rate_id OR f.rate IS DISTINCT FROM live_rate) THEN
    RAISE EXCEPTION 'import_file %: its rate is that of its live DUCA, and none without one (BR-PUR-017)', f.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION import_duca_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.import_duca_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER import_duca_check_tg
  AFTER INSERT OR UPDATE ON import_duca DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION import_duca_check();

CREATE FUNCTION import_file_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.import_file_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER import_file_check_tg
  AFTER UPDATE OF rate, rate_id, status ON import_file DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION import_file_check();

-- The journal's side: an entry naming a DUCA is that DUCA's entry, and agrees with it whenever it is inserted or changes state (a
-- void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_import_duca_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.import_duca d
                  WHERE d.tenant_id = NEW.tenant_id AND d.id = NEW.document_id AND d.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a DUCA is that DUCA''s entry (BR-JRN-014)', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.import_duca_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_import_duca_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'IMPORT_DUCA') EXECUTE FUNCTION journal_entry_import_duca_check();

-- ---- 7. an invoice's file (UC-PAY-003 as revised) ----------------------------------------------------------------------------------

CREATE FUNCTION supplier_invoice_import_agrees() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f  record;
BEGIN
  -- FOR SHARE: a cancel or a DUCA's void that has not committed is waited for, and their own checks then see this invoice.
  SELECT * INTO f FROM public.import_file WHERE tenant_id = NEW.tenant_id AND id = NEW.import_file_id FOR SHARE;
  IF NOT FOUND OR f.status <> 'ABIERTO' OR f.supplier_id <> NEW.supplier_id OR f.currency <> NEW.currency THEN
    RAISE EXCEPTION 'supplier_invoice %: its import file is open, of its supplier and in its currency (BR-PUR-022)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- a-64 a: merchandise is billed at the file's rate, fixed by its DUCA first; and only the file's own products.
  IF EXISTS (SELECT 1 FROM public.supplier_invoice_line l
              WHERE l.tenant_id = NEW.tenant_id AND l.invoice_id = NEW.id AND l.rubro = 'MERCADERIA')
     AND f.rate IS NULL THEN
    RAISE EXCEPTION 'supplier_invoice %: merchandise is recorded after the file''s DUCA fixes its rate (BR-PUR-022)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.supplier_invoice_line l
              WHERE l.tenant_id = NEW.tenant_id AND l.invoice_id = NEW.id AND l.rubro = 'MERCADERIA'
                AND NOT EXISTS (SELECT 1 FROM public.import_file_line x
                                 WHERE x.tenant_id = l.tenant_id AND x.file_id = NEW.import_file_id AND x.product_id = l.product_id)) THEN
    RAISE EXCEPTION 'supplier_invoice %: its merchandise lines name products of the file (BR-PUR-022)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER supplier_invoice_import_tg AFTER INSERT ON supplier_invoice
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.import_file_id IS NOT NULL)
  EXECUTE FUNCTION supplier_invoice_import_agrees();

-- ---- 8. a rate a DUCA cites -------------------------------------------------------------------------------------------------------

CREATE FUNCTION exchange_rate_import_duca() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM public.import_duca d
              WHERE d.tenant_id = NEW.tenant_id AND d.rate_id = NEW.id AND d.status = 'CONTABILIZADA') THEN
    RAISE EXCEPTION 'exchange_rate %: a live DUCA converts at it, so it is not voided (BR-INT-014)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER exchange_rate_import_duca_tg BEFORE UPDATE OF status ON exchange_rate
  FOR EACH ROW WHEN (NEW.status = 'VOIDED' AND OLD.status = 'ACTIVE') EXECUTE FUNCTION exchange_rate_import_duca();

-- ---- RLS and grants ---------------------------------------------------------------------------------------------------------------

ALTER TABLE import_file ENABLE ROW LEVEL SECURITY;
ALTER TABLE import_file FORCE ROW LEVEL SECURITY;
CREATE POLICY import_file_isolation ON import_file
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE import_file_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE import_file_line FORCE ROW LEVEL SECURITY;
CREATE POLICY import_file_line_isolation ON import_file_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE import_duca ENABLE ROW LEVEL SECURITY;
ALTER TABLE import_duca FORCE ROW LEVEL SECURITY;
CREATE POLICY import_duca_isolation ON import_duca
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE import_file_advance ENABLE ROW LEVEL SECURITY;
ALTER TABLE import_file_advance FORCE ROW LEVEL SECURITY;
CREATE POLICY import_file_advance_isolation ON import_file_advance
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON import_file, import_file_line, import_duca, import_file_advance TO bba_app;
GRANT INSERT (id, tenant_id, number, supplier_id, branch_id, file_date, eta, shipment_ref, created_at, created_by, updated_at,
  updated_by) ON import_file TO bba_app;
GRANT UPDATE (eta, shipment_ref, rubros_reviewed, rate, rate_id, status, cancel_reason, cancelled_at, cancelled_by, updated_at,
  updated_by, version) ON import_file TO bba_app;
GRANT INSERT (id, tenant_id, file_id, line_no, product_id, quantity, amount_usd) ON import_file_line TO bba_app;
GRANT DELETE ON import_file_line TO bba_app;
GRANT INSERT (id, tenant_id, file_id, duca_number, duca_date, rate, rate_id, rate_date, dai, iva, dai_account_id, iva_account_id,
  payable_account_id, entry_id, created_at, created_by, updated_at, updated_by) ON import_duca TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON import_duca TO bba_app;
GRANT INSERT (id, tenant_id, file_id, advance_id, attached_at, attached_by) ON import_file_advance TO bba_app;
GRANT UPDATE (detached_at, detached_by, detached_reason) ON import_file_advance TO bba_app;
GRANT EXECUTE ON FUNCTION import_file_has_documents(uuid, uuid), import_duca_agrees(uuid, uuid), import_file_agrees(uuid, uuid)
  TO bba_app;
