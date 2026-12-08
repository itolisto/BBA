-- Quotes (cotizaciones) and their conversion into a sale. Owning module: sales (package sales.quote). Implements: UC-SAL-020..024,
-- UC-SAL-003 (revision 15a: a sale names the quote it converts), UC-SAL-001/002 (revision 15a: a sale's quote); BR-SAL-030 (a
-- quote), BR-SAL-031 (its conversion), BR-SAL-005 and BR-SAL-006 (the figures, the sale's arithmetic), BR-SAL-007 (no IVA for a
-- valid exemption), BR-NUM-002 (`COT-YYYY-NNNNNN`), BR-INV-017 (a quote line names a product for sale: the application's check).
-- Slice 15a, stage 1 (2026-12-07).
--
-- The database keeps the invariants for every writer, the owner role included (TC-SAL-022-09 breaks each one):
-- - quote_guard: a quote is inserted ABIERTA at version 1; ANULADA is terminal; number, created_at and created_by never change; a
--   change goes up one version; while a live (EMITIDA) sale names the quote nothing changes (it reads CONVERTIDA, BR-SAL-031); the
--   cancel (ABIERTA to ANULADA) changes only its own columns (the reason, when and who) and the standard ones; a content change keeps
--   the status ABIERTA. No delete (refuse_delete), no truncate.
-- - Both guards refuse to run outside READ COMMITTED: their read of the live sale must see one committed while they waited.
-- - quote_line_guard: a line is never updated; it is inserted or deleted only while its quote is ABIERTA and no live sale names it,
--   under the quote's row lock (FOR NO KEY UPDATE, which waits for a conversion holding the quote FOR SHARE, and then sees its sale).
-- - quote_check (deferred, at commit, on the quote and on the insert or delete of a line): 1 to 50 lines numbered 1 to line_count,
--   the quote's subtotal, discount, base and IVA the lines' sums, each line's split at the stored rate (no IVA when exempt), the
--   sale's own arithmetic (BR-SAL-005, BR-SAL-006).
-- - sale_quote_check_tg (BEFORE INSERT on sale, WHEN quote_id IS NOT NULL): the quote is taken FOR SHARE (so a concurrent cancel or
--   change of its lines waits for the sale, and the sale waits for them), it must be ABIERTA, and when it names a customer the sale
--   must be for that customer. sale_quote_live_key: at most one EMITIDA sale per quote. A new trigger of its own: no function of
--   sal_sale (sale_guard, sale_insert_check) is replaced, so the other tracks' replacements of them stay untouched. sale_guard
--   already freezes quote_id after the insert (it compares every column outside its own list as jsonb).
--
-- The quote's state CONVERTIDA (a live sale names it) and VENCIDA (ABIERTA, unconverted, valid_until before today in Guatemala) are
-- derived on each read, never stored: a sale rejected by the certifier or voided (ANULADA) frees the quote without a write.
--
-- Lock order: a conversion (UC-SAL-003 with quoteId) locks the quote FOR NO KEY UPDATE first, then takes UC-SAL-003's own locks
-- (the customer first); the trigger's FOR SHARE is then its own. A change or a cancel (UC-SAL-023, UC-SAL-024) locks the quote
-- FOR NO KEY UPDATE, then shares the customer (Customers.share) and reads the products. Creating one shares the customer before
-- the insert (the partners' rule, UseCase-SAL.md, "Entities"). Always quote, then customer, then products: no cycle with a sale
-- (which never touches a quote it does not name) or a customer's stop (the customer alone).
--
-- Standard columns: quote. Not on quote_line (replaced whole with its quote, which carries the version and who changed it), as
-- purchase_order_line.

-- ---- quote -----------------------------------------------------------------------------------------------------------------------

CREATE TABLE quote (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  number            text        COLLATE "C" NOT NULL CONSTRAINT quote_number_ck CHECK (number ~ '^COT-[0-9]{4}-[0-9]{6,7}$'),
  -- BR-SAL-030: not before the first IVA rate on record; not after today is the application's (it moves with the clock).
  quote_date        date        NOT NULL CONSTRAINT quote_date_ck CHECK (quote_date >= DATE '2026-01-01'),
  validity_days     smallint    NOT NULL CONSTRAINT quote_validity_days_ck CHECK (validity_days BETWEEN 1 AND 365),
  -- Valid through the quote date plus its validity (BR-SAL-030, BR-SAL-031).
  valid_until       date        NOT NULL GENERATED ALWAYS AS (quote_date + validity_days::integer) STORED,
  -- The party, exactly one: an ACTIVO customer (the application's check, BR-CLI-001), or a prospect.
  customer_id       uuid,
  prospect_name     text        CONSTRAINT quote_prospect_name_ck
                                  CHECK (btrim(prospect_name) = prospect_name AND char_length(prospect_name) BETWEEN 1 AND 200),
  -- Normalised as a customer's NIT (digits and K, no leading zero); not unique.
  prospect_nit      text        CONSTRAINT quote_prospect_nit_ck CHECK (prospect_nit ~ '^[1-9][0-9]{0,11}[0-9K]$'),
  prospect_contact  text        CONSTRAINT quote_prospect_contact_ck
                                  CHECK (btrim(prospect_contact) = prospect_contact AND char_length(prospect_contact) BETWEEN 1 AND 200),
  branch_id         uuid        NOT NULL,
  notes             text        CONSTRAINT quote_notes_ck CHECK (btrim(notes) = notes AND char_length(notes) BETWEEN 1 AND 500),
  currency          text        NOT NULL DEFAULT 'GTQ' CONSTRAINT quote_currency_ck CHECK (currency = 'GTQ'),
  -- BR-SAL-005: the IVA rate of the quote date, stored whether or not exempt; BR-SAL-007: the customer's exemption valid on that date.
  vat_rate_bp       integer     NOT NULL CONSTRAINT quote_vat_rate_ck CHECK (vat_rate_bp BETWEEN 0 AND 10000),
  vat_exempt        boolean     NOT NULL,
  -- Cents, as a sale's.
  subtotal          bigint      NOT NULL CONSTRAINT quote_subtotal_ck CHECK (subtotal BETWEEN 1 AND 50000000000000),
  discount          bigint      NOT NULL CONSTRAINT quote_discount_ck CHECK (discount >= 0),
  total             bigint      NOT NULL CONSTRAINT quote_total_ck CHECK (total BETWEEN 1 AND 50000000000000),
  base_total        bigint      NOT NULL CONSTRAINT quote_base_total_ck CHECK (base_total >= 0),
  vat_total         bigint      NOT NULL CONSTRAINT quote_vat_total_ck CHECK (vat_total >= 0),
  line_count        smallint    NOT NULL CONSTRAINT quote_line_count_ck CHECK (line_count BETWEEN 1 AND 50),
  status            text        NOT NULL DEFAULT 'ABIERTA' CONSTRAINT quote_status_ck CHECK (status IN ('ABIERTA', 'ANULADA')),
  cancel_reason     text        CONSTRAINT quote_cancel_reason_ck
                                  CHECK (btrim(cancel_reason) = cancel_reason AND char_length(cancel_reason) BETWEEN 1 AND 500),
  cancelled_at      timestamptz,
  cancelled_by      uuid,
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT quote_party_ck CHECK (
    (customer_id IS NULL) <> (prospect_name IS NULL)
    AND (customer_id IS NULL OR (prospect_nit IS NULL AND prospect_contact IS NULL))),
  -- BR-SAL-007: only a customer's exemption; an exempt quote has no IVA.
  CONSTRAINT quote_vat_ck CHECK ((NOT vat_exempt OR (customer_id IS NOT NULL AND vat_total = 0))),
  -- BR-SAL-005, BR-SAL-006: the total is the subtotal less the discount, and the bases plus the IVA.
  CONSTRAINT quote_totals_ck CHECK (total = subtotal - discount AND total = base_total + vat_total),
  CONSTRAINT quote_cancel_ck CHECK (
    (status = 'ANULADA') = (cancel_reason IS NOT NULL AND cancelled_at IS NOT NULL AND cancelled_by IS NOT NULL)
    AND (status = 'ANULADA' OR (cancel_reason IS NULL AND cancelled_at IS NULL AND cancelled_by IS NULL))),
  -- BR-NUM-002: the number's year is the quote date's.
  CONSTRAINT quote_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM quote_date)::integer),
  CONSTRAINT quote_tenant_id_uq UNIQUE (tenant_id, id),
  -- The number sort and search of UC-SAL-020, and BR-NUM-002's uniqueness.
  CONSTRAINT quote_number_key UNIQUE (tenant_id, number),
  CONSTRAINT quote_customer_fk FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id),
  CONSTRAINT quote_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id)
);

-- UC-SAL-020: the default sort (-quoteDate, then number, then id) and the date range.
CREATE INDEX quote_date_idx ON quote (tenant_id, quote_date, number, id);
-- UC-SAL-020's customer filter and the customer's foreign key.
CREATE INDEX quote_customer_idx ON quote (tenant_id, customer_id, quote_date, number, id) WHERE customer_id IS NOT NULL;
-- The branch's foreign key.
CREATE INDEX quote_branch_idx ON quote (tenant_id, branch_id);

-- ---- quote_line ------------------------------------------------------------------------------------------------------------------

CREATE TABLE quote_line (
  tenant_id     uuid     NOT NULL REFERENCES tenant (id),
  quote_id      uuid     NOT NULL,
  line_no       smallint NOT NULL CONSTRAINT quote_line_no_ck CHECK (line_no BETWEEN 1 AND 50),
  product_id    uuid     NOT NULL,
  -- The product's kind when the line was written (shown only; a quote moves no stock).
  product_kind  text     NOT NULL CONSTRAINT quote_line_product_kind_ck CHECK (product_kind IN ('PRODUCTO', 'SERVICIO')),
  description   text     CONSTRAINT quote_line_description_ck CHECK (
                           btrim(description) = description AND char_length(description) BETWEEN 1 AND 200),
  quantity      bigint   NOT NULL CONSTRAINT quote_line_quantity_ck CHECK (quantity BETWEEN 1 AND 1000000000),
  -- The product's tier price for the quantity when the line was written (BR-INV-006), shown only; the unit price IVA included.
  list_price    bigint   NOT NULL CONSTRAINT quote_line_list_price_ck CHECK (list_price BETWEEN 0 AND 1000000000000),
  unit_price    bigint   NOT NULL CONSTRAINT quote_line_unit_price_ck CHECK (unit_price BETWEEN 1 AND 1000000000000),
  -- As sale_line's: quantity x unit price / 1000, rounded half up, in exact numeric (ADR-0005).
  amount        bigint   NOT NULL GENERATED ALWAYS AS (round(quantity::numeric * unit_price / 1000)::bigint) STORED,
  discount      bigint   NOT NULL CONSTRAINT quote_line_discount_ck CHECK (discount >= 0),
  base          bigint   NOT NULL CONSTRAINT quote_line_base_ck CHECK (base >= 0),
  vat           bigint   NOT NULL CONSTRAINT quote_line_vat_ck CHECK (vat >= 0),
  CONSTRAINT quote_line_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  CONSTRAINT quote_line_split_ck CHECK (discount <= amount AND base + vat = amount - discount),
  -- A quote's lines in order (UC-SAL-021), the deferred check, and the quote foreign key's index.
  PRIMARY KEY (tenant_id, quote_id, line_no),
  CONSTRAINT quote_line_quote_fk FOREIGN KEY (tenant_id, quote_id) REFERENCES quote (tenant_id, id),
  CONSTRAINT quote_line_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);

-- The product's foreign key.
CREATE INDEX quote_line_product_idx ON quote_line (tenant_id, product_id);

-- ---- sale.quote_id ---------------------------------------------------------------------------------------------------------------

ALTER TABLE sale ADD COLUMN quote_id uuid;
ALTER TABLE sale ADD CONSTRAINT sale_quote_fk FOREIGN KEY (tenant_id, quote_id) REFERENCES quote (tenant_id, id);
-- The quote's foreign key, its sales (UC-SAL-021) and UC-SAL-001's filter quoteId.
CREATE INDEX sale_quote_idx ON sale (tenant_id, quote_id) WHERE quote_id IS NOT NULL;
-- BR-SAL-031: at most one live sale per quote; also the guard's and the reads' lookup of the live sale.
CREATE UNIQUE INDEX sale_quote_live_key ON sale (tenant_id, quote_id) WHERE quote_id IS NOT NULL AND status = 'EMITIDA';

-- ---- guards ----------------------------------------------------------------------------------------------------------------------

-- Whether a live sale names the quote (it reads CONVERTIDA). Volatile, so each call reads with a fresh snapshot in READ COMMITTED,
-- after the caller holds the quote's row lock.
CREATE FUNCTION quote_converted(p_tenant uuid, p_quote uuid) RETURNS boolean
LANGUAGE sql
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT EXISTS (SELECT 1 FROM public.sale s WHERE s.tenant_id = p_tenant AND s.quote_id = p_quote AND s.status = 'EMITIDA');
$$;

CREATE FUNCTION quote_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[] := ARRAY['status', 'cancel_reason', 'cancelled_at', 'cancelled_by', 'updated_at', 'updated_by', 'version'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ABIERTA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'quote %: a quote is inserted ABIERTA at version 1 (BR-SAL-030)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF current_setting('transaction_isolation') <> 'read committed' THEN
    -- quote_converted() must see a sale committed while this waited for the quote's row lock: a fresh snapshot per statement.
    RAISE EXCEPTION 'quote: its guards need READ COMMITTED (BR-SAL-031)' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'ANULADA' THEN
    RAISE EXCEPTION 'quote %: a cancelled quote never changes (BR-SAL-030)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'quote %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.number <> OLD.number OR NEW.created_at <> OLD.created_at
     OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'quote %: its number and who created it never change (BR-SAL-030)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-SAL-031: a quote a live sale names is not changed or cancelled. The row lock is held here (a BEFORE UPDATE trigger runs on
  -- the locked row), so a conversion that held the quote FOR SHARE has committed or rolled back.
  IF public.quote_converted(OLD.tenant_id, OLD.id) THEN
    RAISE EXCEPTION 'quote %: a live sale names it (BR-SAL-031)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'ANULADA' THEN
    -- valid_until, a stored generated column, is still null in NEW in a BEFORE trigger; it follows quote_date and validity_days.
    IF (to_jsonb(NEW) - (own || 'valid_until'::text)) IS DISTINCT FROM (to_jsonb(OLD) - (own || 'valid_until'::text)) THEN
      RAISE EXCEPTION 'quote %: a cancel changes only its own columns (BR-SAL-030)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER quote_guard_tg BEFORE INSERT OR UPDATE ON quote FOR EACH ROW EXECUTE FUNCTION quote_guard();
CREATE TRIGGER quote_no_delete_tg BEFORE DELETE ON quote FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER quote_no_truncate_tg BEFORE TRUNCATE ON quote FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- A line is replaced (deleted and inserted) only while its quote may change, never updated.
CREATE FUNCTION quote_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  line public.quote_line;
  q record;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'quote_line: a line is never changed; the quote''s lines are replaced whole' USING ERRCODE = 'check_violation';
  END IF;
  IF current_setting('transaction_isolation') <> 'read committed' THEN
    -- quote_converted() must see a sale committed while this waited for the quote's row lock: a fresh snapshot per statement.
    RAISE EXCEPTION 'quote: its guards need READ COMMITTED (BR-SAL-031)' USING ERRCODE = 'check_violation';
  END IF;
  line := CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
  -- The quote's row lock: waits for a conversion holding it FOR SHARE, so the check below sees its sale.
  SELECT status, number INTO q FROM public.quote WHERE tenant_id = line.tenant_id AND id = line.quote_id FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'quote_line: its quote % does not exist', line.quote_id USING ERRCODE = 'check_violation';
  END IF;
  IF q.status <> 'ABIERTA' OR public.quote_converted(line.tenant_id, line.quote_id) THEN
    RAISE EXCEPTION 'quote %: its lines change only while it is ABIERTA and not converted (BR-SAL-030, BR-SAL-031)', q.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END
$$;

CREATE TRIGGER quote_line_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON quote_line FOR EACH ROW EXECUTE FUNCTION quote_line_guard();
CREATE TRIGGER quote_line_no_truncate_tg BEFORE TRUNCATE ON quote_line FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- The lines and the totals (BR-SAL-005, BR-SAL-006), the sale's arithmetic (sale_lines_agree): 1 to 50 lines numbered 1 to
-- line_count; the subtotal, discount, bases and IVA are the lines' sums; each line's split follows the stored rate (or has no IVA
-- when exempt).
CREATE FUNCTION quote_lines_agree(p_tenant uuid, p_quote uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
  l  record;
BEGIN
  SELECT * INTO s FROM public.quote WHERE tenant_id = p_tenant AND id = p_quote;
  IF NOT FOUND THEN
    RETURN; -- nothing deletes a quote; a line's quote is its foreign key
  END IF;
  SELECT count(*) AS n, max(line_no) AS hi, sum(amount) AS amount, sum(discount) AS discount, sum(base) AS base, sum(vat) AS vat,
         bool_and(CASE WHEN s.vat_exempt THEN vat = 0
                       ELSE base = round((amount - discount)::numeric * 10000 / (10000 + s.vat_rate_bp))::bigint END) AS split
    INTO l
    FROM public.quote_line WHERE tenant_id = p_tenant AND quote_id = p_quote;
  IF l.n <> s.line_count OR l.hi IS DISTINCT FROM s.line_count::integer THEN
    RAISE EXCEPTION 'quote %: % lines, numbered up to %, but line_count is % (BR-SAL-030)', s.number, l.n, l.hi, s.line_count
      USING ERRCODE = 'check_violation';
  END IF;
  IF l.amount IS DISTINCT FROM s.subtotal::numeric OR l.discount IS DISTINCT FROM s.discount::numeric
     OR l.base IS DISTINCT FROM s.base_total::numeric OR l.vat IS DISTINCT FROM s.vat_total::numeric THEN
    RAISE EXCEPTION 'quote %: its totals are not its lines'' sums (BR-SAL-005, BR-SAL-006)', s.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT l.split THEN
    RAISE EXCEPTION 'quote %: a line''s base and IVA do not follow the stored rate (BR-SAL-005)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION quote_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'quote_line' THEN
    IF TG_OP = 'DELETE' THEN
      PERFORM public.quote_lines_agree(OLD.tenant_id, OLD.quote_id);
    ELSE
      PERFORM public.quote_lines_agree(NEW.tenant_id, NEW.quote_id);
    END IF;
    RETURN NULL;
  END IF;
  PERFORM public.quote_lines_agree(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER quote_check_tg
  AFTER INSERT OR UPDATE ON quote DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION quote_check();
CREATE CONSTRAINT TRIGGER quote_line_check_tg
  AFTER INSERT OR DELETE ON quote_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION quote_check();

-- BR-SAL-031: a sale names only an ABIERTA quote, for the quote's customer when it names one. The quote taken FOR SHARE until the
-- sale commits, so a cancel or a change of its lines waits for it (and then sees the live sale), or the sale waits for them.
CREATE FUNCTION sale_quote_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  q record;
BEGIN
  SELECT number, status, customer_id INTO q FROM public.quote WHERE tenant_id = NEW.tenant_id AND id = NEW.quote_id FOR SHARE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale %: its quote % does not exist', NEW.number, NEW.quote_id USING ERRCODE = 'foreign_key_violation';
  END IF;
  IF q.status <> 'ABIERTA' THEN
    RAISE EXCEPTION 'sale %: quote % is %, not ABIERTA (BR-SAL-031)', NEW.number, q.number, q.status USING ERRCODE = 'check_violation';
  END IF;
  IF q.customer_id IS NOT NULL AND q.customer_id <> NEW.customer_id THEN
    RAISE EXCEPTION 'sale %: quote % is for another customer (BR-SAL-031)', NEW.number, q.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER sale_quote_check_tg BEFORE INSERT ON sale FOR EACH ROW WHEN (NEW.quote_id IS NOT NULL)
  EXECUTE FUNCTION sale_quote_check();

GRANT EXECUTE ON FUNCTION quote_converted(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION quote_lines_agree(uuid, uuid) TO bba_app;

-- ---- isolation and grants --------------------------------------------------------------------------------------------------------

ALTER TABLE quote ENABLE ROW LEVEL SECURITY;
ALTER TABLE quote FORCE ROW LEVEL SECURITY;
CREATE POLICY quote_isolation ON quote
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE quote_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE quote_line FORCE ROW LEVEL SECURITY;
CREATE POLICY quote_line_isolation ON quote_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-SAL-022 inserts a quote and its lines; UC-SAL-023 changes its content and replaces its lines (delete and insert); UC-SAL-024
-- cancels it. Nothing deletes a quote or updates a line. UC-SAL-003 stores the quote a sale converts.
GRANT SELECT ON quote TO bba_app;
GRANT INSERT (id, tenant_id, number, quote_date, validity_days, customer_id, prospect_name, prospect_nit, prospect_contact, branch_id,
  notes, vat_rate_bp, vat_exempt, subtotal, discount, total, base_total, vat_total, line_count, created_at, created_by, updated_at,
  updated_by) ON quote TO bba_app;
GRANT UPDATE (quote_date, validity_days, customer_id, prospect_name, prospect_nit, prospect_contact, branch_id, notes, vat_rate_bp,
  vat_exempt, subtotal, discount, total, base_total, vat_total, line_count, status, cancel_reason, cancelled_at, cancelled_by,
  updated_at, updated_by, version) ON quote TO bba_app;
GRANT SELECT, DELETE ON quote_line TO bba_app;
GRANT INSERT (tenant_id, quote_id, line_no, product_id, product_kind, description, quantity, list_price, unit_price, discount, base,
  vat) ON quote_line TO bba_app;
GRANT INSERT (quote_id) ON sale TO bba_app;
