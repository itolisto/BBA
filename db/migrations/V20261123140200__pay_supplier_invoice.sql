-- Supplier invoices, their lines and the suppliers' payables balances; the purchase order follows its invoices. Owning module:
-- purchasing. Implements: UC-PAY-001..005, UC-PUR-001/002/009/010 (the invoiced statuses); BR-PAY-001..003, BR-PAY-007..012,
-- BR-PUR-002 (cancel only with nothing invoiced; L1: the validator does not reject at authorisation), BR-PUR-003 (L2: a quote
-- reference above Q5,000.00), BR-PUR-004 (the order's status follows the quantities its live invoices bill, never above the
-- ordered quantity), BR-PUR-005, BR-INV-011, BR-INV-012, BR-JRN-014, BR-SUP-002 (the stored balance), BR-NUM-002 (`CMP-YYYY-NNNNNN`).
--
-- The database keeps the invariants for every writer, the owner role included (TC-PAY-003-23 breaks each one):
-- - supplier_invoice_guard: an invoice is inserted CONTABILIZADA at version 1; the only change is CONTABILIZADA to ANULADA with
--   the void columns and the standard columns; every other column is frozen; ANULADA is terminal; no delete.
-- - supplier_invoice_line_guard: a line is never updated or deleted (no grant either).
-- - supplier_invoice_check (deferred, at commit, on the invoice and on its lines): the lines and the totals agree
--   (supplier_invoice_lines_agree), the invoice and its journal entry agree (supplier_invoice_entry_agrees, ADR-0016), the
--   order it bills agrees with what its live invoices bill (purchase_order_billing_agrees), and the invoice and its stock
--   movements agree (supplier_invoice_stock_agrees).
-- - journal_entry_supplier_invoice_tg (deferred, on journal_entry, WHEN document_type = 'SUPPLIER_INVOICE'): an entry of an
--   invoice is that invoice's entry and agrees with it; so the entry cannot be voided from the journal alone (BR-JRN-014).
-- - stock_movement_supplier_invoice_tg (deferred, on stock_movement, WHEN document_type = 'SUPPLIER_INVOICE'): a COMPRA exists only
--   for an INVENTARIO line of a live invoice (its product, branch, stock date, quantity and base), an ANULACION_COMPRA only for a
--   voided invoice, mirroring its COMPRA. With the journal's, these are the fourth and fifth triggers on a lower module's table
--   that name an upper module's table (db/CLAUDE.md, "BBA addition").
-- - purchase_order_guard rewritten: the statuses FACTURADA_PARCIAL and FACTURADA, moving among themselves and APROBADA; CANCELADA
--   from APROBADA only with no live invoice line naming the order; L1 and L2 (security review of 6b).
-- - purchase_order_billing_tg (deferred, on purchase_order): an order's status agrees with the quantities its live invoices bill.
-- - supplier_balance_write() (SECURITY DEFINER, the third definer trigger function of db/CLAUDE.md): the stored payables balance of
--   a supplier (C-004, db/COUNTERS.md), + total on insert, - total on the void, by delta; the application only reads it.
--
-- Lock order of every writer (UseCase-PAY.md, "Lock order"): record: the order FOR NO KEY UPDATE, the supplier FOR NO KEY UPDATE,
-- the branch and the dimension values FOR SHARE, the CMP counter, the posting (accounts, values, period, CO counter), the
-- products FOR NO KEY UPDATE in id order and their movements. Void: the invoice FOR NO KEY UPDATE, the order, the supplier, the
-- void of the entry (period, AJ counter, entry), the products and their movements. Every writer of the balance holds the
-- supplier's row, so the balance row is written by one transaction at a time per supplier.
--
-- Standard columns: supplier_invoice. Not on supplier_invoice_line (written once with its invoice, which carries the version and
-- who changed it) nor on supplier_balance (a counter row, derived from the invoices and rebuildable).

-- ---- purchase_order: the invoiced statuses --------------------------------------------------------------------------------------

ALTER TABLE purchase_order DROP CONSTRAINT purchase_order_status_ck;
ALTER TABLE purchase_order ADD CONSTRAINT purchase_order_status_ck CHECK (status IN (
  'BORRADOR', 'PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION', 'APROBADA', 'RECHAZADA', 'CANCELADA', 'FACTURADA_PARCIAL',
  'FACTURADA')) NOT VALID;
ALTER TABLE purchase_order VALIDATE CONSTRAINT purchase_order_status_ck;

ALTER TABLE purchase_order DROP CONSTRAINT purchase_order_round_ck;
ALTER TABLE purchase_order ADD CONSTRAINT purchase_order_round_ck CHECK (
  (status = 'BORRADOR' AND current_round_id IS NULL)
  OR (status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION', 'APROBADA', 'RECHAZADA', 'FACTURADA_PARCIAL', 'FACTURADA')
      AND current_round_id IS NOT NULL)
  OR status = 'CANCELADA') NOT VALID;
ALTER TABLE purchase_order VALIDATE CONSTRAINT purchase_order_round_ck;

-- ---- supplier_invoice ------------------------------------------------------------------------------------------------------------

CREATE TABLE supplier_invoice (
  id                 uuid        PRIMARY KEY,
  tenant_id          uuid        NOT NULL REFERENCES tenant (id),
  number             text        COLLATE "C" NOT NULL CONSTRAINT supplier_invoice_number_ck CHECK (number ~ '^CMP-[0-9]{4}-[0-9]{6,7}$'),
  supplier_id        uuid        NOT NULL,
  -- The DTE's series and number as typed (BR-PAY-002 compares them upper-cased), and its authorisation (a UUID) when given.
  dte_series         text        NOT NULL CONSTRAINT supplier_invoice_dte_series_ck CHECK (dte_series ~ '^[A-Za-z0-9-]{1,20}$'),
  dte_number         text        NOT NULL CONSTRAINT supplier_invoice_dte_number_ck CHECK (dte_number ~ '^[A-Za-z0-9-]{1,20}$'),
  dte_authorization  uuid,
  -- The series and number upper-cased, as BR-PAY-002 compares them: plain columns, so the duplicate check's lookup is an index
  -- condition under RLS (upper() is not leakproof and would stay a filter; db-reviewer 2026-11-23, W2).
  dte_series_key     text        NOT NULL GENERATED ALWAYS AS (upper(dte_series)) STORED,
  dte_number_key     text        NOT NULL GENERATED ALWAYS AS (upper(dte_number)) STORED,
  -- BR-PAY-009: not before the first IVA rate on record (tax.api.TaxRates).
  invoice_date       date        NOT NULL CONSTRAINT supplier_invoice_date_ck CHECK (invoice_date >= DATE '2026-01-01'),
  -- BR-PAY-007: the invoice date plus the supplier's credit days at recording, frozen.
  due_date           date        NOT NULL,
  -- BR-INV-011: the business date (Guatemala) of the recording, the date of its stock.
  stock_date         date        NOT NULL,
  branch_id          uuid        NOT NULL,
  cost_center_id     uuid,
  business_line_id   uuid,
  project_id         uuid,
  purchase_order_id  uuid,
  vat_credit         boolean     NOT NULL,
  -- BR-PAY-008: the IVA rate of the invoice date, in basis points, stored whether or not credit is claimed.
  vat_rate_bp        integer     NOT NULL CONSTRAINT supplier_invoice_vat_rate_ck CHECK (vat_rate_bp BETWEEN 0 AND 10000),
  currency           text        NOT NULL DEFAULT 'GTQ' CONSTRAINT supplier_invoice_currency_ck CHECK (currency = 'GTQ'),
  -- Cents: at most 50 lines of Q10,000,000,000.00.
  total              bigint      NOT NULL CONSTRAINT supplier_invoice_total_ck CHECK (total BETWEEN 1 AND 50000000000000),
  base_total         bigint      NOT NULL CONSTRAINT supplier_invoice_base_total_ck CHECK (base_total >= 0),
  vat_total          bigint      NOT NULL CONSTRAINT supplier_invoice_vat_total_ck CHECK (vat_total >= 0),
  line_count         smallint    NOT NULL CONSTRAINT supplier_invoice_line_count_ck CHECK (line_count BETWEEN 1 AND 50),
  notes              text        CONSTRAINT supplier_invoice_notes_ck CHECK (char_length(notes) BETWEEN 1 AND 500),
  status             text        NOT NULL DEFAULT 'CONTABILIZADA' CONSTRAINT supplier_invoice_status_ck
                                   CHECK (status IN ('CONTABILIZADA', 'ANULADA')),
  entry_id           uuid        NOT NULL,
  void_reason        text        CONSTRAINT supplier_invoice_void_reason_ck
                                   CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500),
  voided_at          timestamptz,
  voided_by          uuid,
  created_at         timestamptz NOT NULL DEFAULT now(),
  created_by         uuid        NOT NULL,
  updated_at         timestamptz NOT NULL DEFAULT now(),
  updated_by         uuid,
  version            bigint      NOT NULL DEFAULT 1,
  CONSTRAINT supplier_invoice_totals_ck CHECK (total = base_total + vat_total),
  CONSTRAINT supplier_invoice_vat_ck CHECK (vat_credit OR vat_total = 0),
  CONSTRAINT supplier_invoice_dates_ck CHECK (due_date >= invoice_date AND stock_date >= invoice_date),
  -- BR-NUM-002: the number's year is the invoice date's.
  CONSTRAINT supplier_invoice_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM invoice_date)::integer),
  CONSTRAINT supplier_invoice_void_ck CHECK (
    (status = 'ANULADA') = (void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)
    AND (status = 'ANULADA' OR (void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL))),
  CONSTRAINT supplier_invoice_tenant_id_uq UNIQUE (tenant_id, id),
  -- The number sort and search of UC-PAY-001, and BR-NUM-002's uniqueness.
  CONSTRAINT supplier_invoice_number_key UNIQUE (tenant_id, number),
  -- One invoice per entry (ADR-0016); also the entry's foreign key.
  CONSTRAINT supplier_invoice_entry_key UNIQUE (tenant_id, entry_id),
  CONSTRAINT supplier_invoice_supplier_fk FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier (tenant_id, id),
  CONSTRAINT supplier_invoice_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT supplier_invoice_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT supplier_invoice_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT supplier_invoice_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id),
  CONSTRAINT supplier_invoice_order_fk FOREIGN KEY (tenant_id, purchase_order_id) REFERENCES purchase_order (tenant_id, id),
  CONSTRAINT supplier_invoice_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- UC-PAY-001's default sort (invoice date, number, id, descending) and its date range.
CREATE INDEX supplier_invoice_date_idx ON supplier_invoice (tenant_id, invoice_date, number, id);
-- The supplier filter of UC-PAY-001 and UC-PAY-005, and the supplier's foreign key.
CREATE INDEX supplier_invoice_supplier_idx ON supplier_invoice (tenant_id, supplier_id, invoice_date, number);
-- The order filter of UC-PAY-001, the order's invoices (UC-PUR-002), the pending sums (UC-PUR-010), the order's foreign key.
CREATE INDEX supplier_invoice_order_idx ON supplier_invoice (tenant_id, purchase_order_id) WHERE purchase_order_id IS NOT NULL;
-- `open=true` with a supplier (UC-PAY-001, a row of "Cuentas por pagar" opens it): 131 buffers against 276 without it for a
-- supplier of 300 invoices (db-reviewer 2026-11-23, W3). The aging (UC-PAY-005) does not use it: its "not voided at asOf" clause
-- reads the tenant's invoices (1.5 ms at 5 000 a year, plans below).
CREATE INDEX supplier_invoice_open_idx ON supplier_invoice (tenant_id, supplier_id) WHERE status = 'CONTABILIZADA';
-- The total and due-date sorts of UC-PAY-001, the id as their tie break.
CREATE INDEX supplier_invoice_total_idx ON supplier_invoice (tenant_id, total, id);
CREATE INDEX supplier_invoice_due_idx ON supplier_invoice (tenant_id, due_date, id);
-- BR-PAY-002: one live invoice per supplier, DTE series and number, ignoring case (behind UC-PAY-003 E9).
CREATE UNIQUE INDEX supplier_invoice_dte_uq ON supplier_invoice (tenant_id, supplier_id, dte_series_key, dte_number_key)
  WHERE status <> 'ANULADA';
-- Foreign keys (a change of a dimension value's state or its delete, UC-DIM-004).
CREATE INDEX supplier_invoice_branch_idx ON supplier_invoice (tenant_id, branch_id);
CREATE INDEX supplier_invoice_cost_center_idx ON supplier_invoice (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX supplier_invoice_business_line_idx ON supplier_invoice (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;
CREATE INDEX supplier_invoice_project_idx ON supplier_invoice (tenant_id, project_id) WHERE project_id IS NOT NULL;

-- ---- supplier_invoice_line -------------------------------------------------------------------------------------------------------

CREATE TABLE supplier_invoice_line (
  tenant_id          uuid     NOT NULL REFERENCES tenant (id),
  invoice_id         uuid     NOT NULL,
  line_no            smallint NOT NULL CONSTRAINT supplier_invoice_line_no_ck CHECK (line_no BETWEEN 1 AND 50),
  kind               text     NOT NULL CONSTRAINT supplier_invoice_line_kind_ck CHECK (kind IN ('INVENTARIO', 'ACTIVO_FIJO', 'GASTO')),
  -- On an order's invoice: the header's order and one of its lines; both null on a direct invoice.
  purchase_order_id  uuid,
  order_line_no      smallint,
  product_id         uuid,
  description        text     CONSTRAINT supplier_invoice_line_description_ck CHECK (
                                btrim(description) = description AND char_length(description) BETWEEN 1 AND 200),
  -- An ACTIVO_FIJO or GASTO line's account; an INVENTARIO line posts to the INVENTORY role's account, which its entry keeps.
  account_id         uuid,
  -- Thousandths and cents, IVA included (BR-PAY-009).
  quantity           bigint   NOT NULL CONSTRAINT supplier_invoice_line_quantity_ck CHECK (quantity BETWEEN 1 AND 1000000000),
  unit_price         bigint   NOT NULL CONSTRAINT supplier_invoice_line_unit_price_ck CHECK (unit_price BETWEEN 1 AND 1000000000000),
  -- quantity x unit price / 1000, rounded half up once per line, in exact numeric (ADR-0005).
  amount             bigint   NOT NULL GENERATED ALWAYS AS (round(quantity::numeric * unit_price / 1000)::bigint) STORED,
  base               bigint   NOT NULL CONSTRAINT supplier_invoice_line_base_ck CHECK (base >= 0),
  vat                bigint   NOT NULL CONSTRAINT supplier_invoice_line_vat_ck CHECK (vat >= 0),
  CONSTRAINT supplier_invoice_line_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  CONSTRAINT supplier_invoice_line_split_ck CHECK (base + vat = amount),
  CONSTRAINT supplier_invoice_line_product_ck CHECK ((kind = 'INVENTARIO') = (product_id IS NOT NULL)),
  CONSTRAINT supplier_invoice_line_account_ck CHECK ((kind <> 'INVENTARIO') = (account_id IS NOT NULL)),
  CONSTRAINT supplier_invoice_line_description_required_ck CHECK (kind = 'INVENTARIO' OR description IS NOT NULL),
  CONSTRAINT supplier_invoice_line_order_ck CHECK ((purchase_order_id IS NULL) = (order_line_no IS NULL)),
  -- An invoice's lines in order (UC-PAY-002), the deferred checks, and the invoice foreign key's index.
  PRIMARY KEY (tenant_id, invoice_id, line_no),
  CONSTRAINT supplier_invoice_line_invoice_fk FOREIGN KEY (tenant_id, invoice_id) REFERENCES supplier_invoice (tenant_id, id),
  CONSTRAINT supplier_invoice_line_order_line_fk FOREIGN KEY (tenant_id, purchase_order_id, order_line_no)
    REFERENCES purchase_order_line (tenant_id, order_id, line_no),
  CONSTRAINT supplier_invoice_line_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id),
  CONSTRAINT supplier_invoice_line_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id)
);

-- The quantities an order's lines are billed (UC-PUR-002, UC-PUR-010, UC-PAY-003 step 7, the billing check), and the order
-- line foreign key.
CREATE INDEX supplier_invoice_line_order_idx ON supplier_invoice_line (tenant_id, purchase_order_id, order_line_no)
  WHERE purchase_order_id IS NOT NULL;
-- Foreign keys.
CREATE INDEX supplier_invoice_line_product_idx ON supplier_invoice_line (tenant_id, product_id) WHERE product_id IS NOT NULL;
CREATE INDEX supplier_invoice_line_account_idx ON supplier_invoice_line (tenant_id, account_id) WHERE account_id IS NOT NULL;

-- ---- supplier_balance (C-004) ----------------------------------------------------------------------------------------------------

CREATE TABLE supplier_balance (
  tenant_id    uuid   NOT NULL REFERENCES tenant (id),
  supplier_id  uuid   NOT NULL,
  -- Cents: what the company owes the supplier on its live invoices (less its payments, increment 6c-2).
  balance      bigint NOT NULL DEFAULT 0 CONSTRAINT supplier_balance_balance_ck CHECK (balance >= 0),
  -- A supplier's balance (UC-PAY-003 E10, UC-SUP-008 E5); also the supplier foreign key's index.
  PRIMARY KEY (tenant_id, supplier_id),
  CONSTRAINT supplier_balance_supplier_fk FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier (tenant_id, id)
);

CREATE TRIGGER supplier_balance_no_delete_tg BEFORE DELETE ON supplier_balance FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER supplier_balance_no_truncate_tg BEFORE TRUNCATE ON supplier_balance
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the invoice's own guards ----------------------------------------------------------------------------------------------------

-- BR-PAY-011, for the owner too: inserted CONTABILIZADA at version 1; the only change is CONTABILIZADA to ANULADA, with the void
-- columns, the update trace and the version one higher.
CREATE FUNCTION supplier_invoice_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'CONTABILIZADA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'supplier_invoice %: an invoice is inserted CONTABILIZADA at version 1', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status <> 'CONTABILIZADA' OR NEW.status <> 'ANULADA' THEN
    RAISE EXCEPTION 'supplier_invoice %: the only change is CONTABILIZADA to ANULADA (BR-PAY-011)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- The generated keys are not computed yet in a BEFORE trigger (NEW holds null); they follow the series and number, compared here.
  IF (to_jsonb(NEW) - ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version', 'dte_series_key',
                            'dte_number_key'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version',
                                             'dte_series_key', 'dte_number_key']) THEN
    RAISE EXCEPTION 'supplier_invoice %: a void changes only the status, its reason, who and when', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'supplier_invoice %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER supplier_invoice_guard_tg BEFORE INSERT OR UPDATE ON supplier_invoice
  FOR EACH ROW EXECUTE FUNCTION supplier_invoice_guard();
CREATE TRIGGER supplier_invoice_no_delete_tg BEFORE DELETE ON supplier_invoice FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER supplier_invoice_no_truncate_tg BEFORE TRUNCATE ON supplier_invoice
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- Lines are written once with their invoice, for the owner too.
CREATE FUNCTION supplier_invoice_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'supplier_invoice_line: a line is written once with its invoice, never changed or removed'
    USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER supplier_invoice_line_guard_tg BEFORE UPDATE OR DELETE ON supplier_invoice_line
  FOR EACH ROW EXECUTE FUNCTION supplier_invoice_line_guard();
CREATE TRIGGER supplier_invoice_line_no_truncate_tg BEFORE TRUNCATE ON supplier_invoice_line
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the checks at commit --------------------------------------------------------------------------------------------------------

-- The lines and the totals (BR-PAY-008, BR-PAY-009, BR-PUR-005): 1 to 50 lines numbered 1 to line_count; the totals are the
-- lines' sums; each line's split follows the stored rate (with credit) or has no IVA (without); each line names the header's
-- order (or none), an order's invoice names each order line at most once, with the order line's kind and product.
CREATE FUNCTION supplier_invoice_lines_agree(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i  record;
  s  record;
BEGIN
  SELECT * INTO i FROM public.supplier_invoice WHERE tenant_id = p_tenant AND id = p_invoice;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_invoice_line: its invoice % does not exist', p_invoice USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, max(line_no) AS hi, sum(amount) AS amount, sum(base) AS base, sum(vat) AS vat,
         count(DISTINCT order_line_no) AS order_lines, count(order_line_no) AS named,
         bool_and(purchase_order_id IS NOT DISTINCT FROM i.purchase_order_id) AS same_order,
         bool_and(CASE WHEN i.vat_credit THEN base = round(amount::numeric * 10000 / (10000 + i.vat_rate_bp))::bigint
                       ELSE vat = 0 END) AS split
    INTO s
    FROM public.supplier_invoice_line WHERE tenant_id = p_tenant AND invoice_id = p_invoice;
  IF s.n <> i.line_count OR s.hi IS DISTINCT FROM i.line_count::integer THEN
    RAISE EXCEPTION 'supplier_invoice %: % lines, numbered up to %, but line_count is % (BR-PAY-009)', i.number, s.n, s.hi,
      i.line_count USING ERRCODE = 'check_violation';
  END IF;
  IF s.amount IS DISTINCT FROM i.total::numeric OR s.base IS DISTINCT FROM i.base_total::numeric
     OR s.vat IS DISTINCT FROM i.vat_total::numeric THEN
    RAISE EXCEPTION 'supplier_invoice %: its totals are not its lines'' sums (BR-PAY-008)', i.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.split THEN
    RAISE EXCEPTION 'supplier_invoice %: a line''s base and IVA do not follow the stored rate (BR-PAY-008)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.same_order OR s.order_lines <> s.named THEN
    RAISE EXCEPTION 'supplier_invoice %: each line names the invoice''s order, each order line once (BR-PUR-005)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.supplier_invoice_line l
               JOIN public.purchase_order_line o
                 ON o.tenant_id = l.tenant_id AND o.order_id = l.purchase_order_id AND o.line_no = l.order_line_no
              WHERE l.tenant_id = p_tenant AND l.invoice_id = p_invoice
                AND (o.kind <> l.kind OR o.product_id IS DISTINCT FROM l.product_id)) THEN
    RAISE EXCEPTION 'supplier_invoice %: a line bills an order line of another kind or product (BR-PUR-005)', i.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The invoice and its entry (ADR-0016, BR-JRN-014, BR-PAY-012): the entry is the invoice's own (PURCHASING, CO, the document
-- SUPPLIER_INVOICE and MAIN), dated the invoice date, of its total with credits summing it, its reference the invoice's number,
-- POSTED while the invoice is CONTABILIZADA and VOIDED once it is ANULADA.
CREATE FUNCTION supplier_invoice_entry_agrees(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i  record;
BEGIN
  SELECT * INTO i FROM public.supplier_invoice WHERE tenant_id = p_tenant AND id = p_invoice;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_invoice %: an entry of a supplier invoice needs its invoice (BR-JRN-014)', p_invoice
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = i.tenant_id AND e.id = i.entry_id AND e.origin = 'PURCHASING' AND e.type = 'CO'
          AND e.document_type = 'SUPPLIER_INVOICE' AND e.document_id = i.id AND e.document_purpose = 'MAIN'
          AND e.entry_date = i.invoice_date AND e.total = i.total AND e.reference = i.number
          AND e.status = CASE i.status WHEN 'CONTABILIZADA' THEN 'POSTED' ELSE 'VOIDED' END)
     OR (SELECT sum(l.credit) FROM public.journal_entry_line l WHERE l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id)
        IS DISTINCT FROM i.total::numeric THEN
    RAISE EXCEPTION 'supplier_invoice %: its entry must be its own, of its date and total, posted while it is recorded and voided once it is annulled (BR-JRN-014, BR-PAY-012)',
      i.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The invoice and its stock (BR-INV-011, BR-INV-012): its COMPRA movements are its INVENTARIO lines (product, quantity, base), at
-- its branch, dated its stock date, with its number; a live invoice has no ANULACION_COMPRA, a voided one has one mirroring each
-- COMPRA, dated the business date (Guatemala) of the void. Compared as multisets: lines carry no link to their movement.
CREATE FUNCTION supplier_invoice_stock_agrees(p_tenant uuid, p_invoice uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  i  record;
BEGIN
  SELECT * INTO i FROM public.supplier_invoice WHERE tenant_id = p_tenant AND id = p_invoice;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'stock_movement: a movement of a supplier invoice needs its invoice %', p_invoice USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.stock_movement m
              WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = p_invoice
                AND (m.branch_id <> i.branch_id OR m.document_number <> i.number
                     OR (m.kind = 'COMPRA' AND m.movement_date <> i.stock_date)
                     OR (m.kind = 'ANULACION_COMPRA'
                         AND (i.status <> 'ANULADA' OR m.movement_date <> (i.voided_at AT TIME ZONE 'America/Guatemala')::date))))
     OR EXISTS ((SELECT l.product_id, l.quantity, l.base FROM public.supplier_invoice_line l
                  WHERE l.tenant_id = p_tenant AND l.invoice_id = p_invoice AND l.kind = 'INVENTARIO'
                 EXCEPT ALL
                 SELECT m.product_id, m.quantity_in, m.value_in FROM public.stock_movement m
                  WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = p_invoice
                    AND m.kind = 'COMPRA')
                UNION ALL
                (SELECT m.product_id, m.quantity_in, m.value_in FROM public.stock_movement m
                  WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = p_invoice
                    AND m.kind = 'COMPRA'
                 EXCEPT ALL
                 SELECT l.product_id, l.quantity, l.base FROM public.supplier_invoice_line l
                  WHERE l.tenant_id = p_tenant AND l.invoice_id = p_invoice AND l.kind = 'INVENTARIO')) THEN
    RAISE EXCEPTION 'supplier_invoice %: each inventory line has its COMPRA at the invoice''s branch and stock date (BR-INV-011)',
      i.number USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS ((SELECT m.product_id, m.quantity_in, m.value_in FROM public.stock_movement m
               WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = p_invoice
                 AND m.kind = 'COMPRA' AND i.status = 'ANULADA'
              EXCEPT ALL
              SELECT m.product_id, m.quantity_out, m.value_out FROM public.stock_movement m
               WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = p_invoice
                 AND m.kind = 'ANULACION_COMPRA')
             UNION ALL
             (SELECT m.product_id, m.quantity_out, m.value_out FROM public.stock_movement m
               WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = p_invoice
                 AND m.kind = 'ANULACION_COMPRA'
              EXCEPT ALL
              SELECT m.product_id, m.quantity_in, m.value_in FROM public.stock_movement m
               WHERE m.tenant_id = p_tenant AND m.document_type = 'SUPPLIER_INVOICE' AND m.document_id = p_invoice
                 AND m.kind = 'COMPRA' AND i.status = 'ANULADA')) THEN
    RAISE EXCEPTION 'supplier_invoice %: a voided invoice takes out exactly what it put in, a live one nothing (BR-INV-012)',
      i.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- BR-PUR-004: an order's status agrees with what its live invoices bill (nothing: APROBADA; every line in full: FACTURADA; else
-- FACTURADA_PARCIAL), and no order line is billed above its quantity. An order in any other status is billed nothing.
CREATE FUNCTION purchase_order_billing_agrees(p_tenant uuid, p_order uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  o_status  text;
  o_number  text;
  over      boolean;
  billed    numeric;
  full_     boolean;
  wanted    text;
BEGIN
  -- The order's row, locked as every writer of its invoices locks it first (the application already holds it), so two writers
  -- that skip the application cannot both pass this check without seeing each other's lines (db-reviewer 2026-11-23, W1).
  SELECT status, number INTO o_status, o_number FROM public.purchase_order WHERE tenant_id = p_tenant AND id = p_order
     FOR NO KEY UPDATE;
  SELECT bool_or(coalesce(b.q, 0) > ol.quantity), coalesce(sum(b.q), 0), bool_and(coalesce(b.q, 0) = ol.quantity)
    INTO over, billed, full_
    FROM public.purchase_order_line ol
    LEFT JOIN (SELECT l.order_line_no, sum(l.quantity) AS q
                 FROM public.supplier_invoice_line l
                 JOIN public.supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id AND i.status = 'CONTABILIZADA'
                WHERE l.tenant_id = p_tenant AND l.purchase_order_id = p_order
                GROUP BY l.order_line_no) b ON b.order_line_no = ol.line_no
   WHERE ol.tenant_id = p_tenant AND ol.order_id = p_order;
  IF over THEN
    RAISE EXCEPTION 'purchase_order %: a line is billed above its quantity (BR-PUR-004)', o_number USING ERRCODE = 'check_violation';
  END IF;
  wanted := CASE WHEN billed = 0 THEN 'APROBADA' WHEN full_ THEN 'FACTURADA' ELSE 'FACTURADA_PARCIAL' END;
  IF o_status IN ('APROBADA', 'FACTURADA_PARCIAL', 'FACTURADA') THEN
    IF o_status <> wanted THEN
      RAISE EXCEPTION 'purchase_order %: % while its live invoices make it % (BR-PUR-004)', o_number, o_status, wanted
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF billed > 0 THEN
    RAISE EXCEPTION 'purchase_order %: a % order is not invoiced (BR-PUR-005)', o_number, o_status USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- Each event is checked at commit against the rows as they stand then.
CREATE FUNCTION supplier_invoice_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'supplier_invoice_line' THEN
    PERFORM public.supplier_invoice_lines_agree(NEW.tenant_id, NEW.invoice_id);
    RETURN NULL;
  END IF;
  PERFORM public.supplier_invoice_lines_agree(NEW.tenant_id, NEW.id);
  IF NEW.purchase_order_id IS NOT NULL THEN
    PERFORM public.purchase_order_billing_agrees(NEW.tenant_id, NEW.purchase_order_id);
  END IF;
  PERFORM public.supplier_invoice_entry_agrees(NEW.tenant_id, NEW.id);
  PERFORM public.supplier_invoice_stock_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER supplier_invoice_check_tg
  AFTER INSERT OR UPDATE ON supplier_invoice DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION supplier_invoice_check();
CREATE CONSTRAINT TRIGGER supplier_invoice_line_check_tg
  AFTER INSERT ON supplier_invoice_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION supplier_invoice_check();

-- The journal's side: an entry naming a supplier invoice is that invoice's entry, and agrees with it whenever it is inserted or
-- changes state (a void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_supplier_invoice_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.supplier_invoice i
                  WHERE i.tenant_id = NEW.tenant_id AND i.id = NEW.document_id AND i.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a supplier invoice is that invoice''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.supplier_invoice_entry_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_supplier_invoice_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'SUPPLIER_INVOICE') EXECUTE FUNCTION journal_entry_supplier_invoice_check();

-- The stock's side: a movement naming a supplier invoice agrees with it (a COMPRA of a live invoice, an ANULACION_COMPRA of a
-- voided one).
CREATE FUNCTION stock_movement_supplier_invoice_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.kind = 'COMPRA' AND NOT EXISTS (
       SELECT 1 FROM public.supplier_invoice i
        WHERE i.tenant_id = NEW.tenant_id AND i.id = NEW.document_id AND i.status = 'CONTABILIZADA') THEN
    RAISE EXCEPTION 'stock_movement: a COMPRA is the stock of a recorded supplier invoice (BR-INV-011)' USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.supplier_invoice_stock_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER stock_movement_supplier_invoice_tg
  AFTER INSERT ON stock_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'SUPPLIER_INVOICE') EXECUTE FUNCTION stock_movement_supplier_invoice_check();

-- The order's side: a change of an order's status agrees with what its live invoices bill.
CREATE FUNCTION purchase_order_billing_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.purchase_order_billing_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER purchase_order_billing_tg
  AFTER UPDATE OF status ON purchase_order DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION purchase_order_billing_check();

-- Called by the trigger functions above, which run as the application role.
GRANT EXECUTE ON FUNCTION supplier_invoice_lines_agree(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION supplier_invoice_entry_agrees(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION supplier_invoice_stock_agrees(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION purchase_order_billing_agrees(uuid, uuid) TO bba_app;

-- ---- the supplier's balance (C-004) ----------------------------------------------------------------------------------------------

-- + total when an invoice is recorded, - total when it is voided, by delta on the supplier's row (created on its first invoice).
-- Runs as the owner to write supplier_balance, which the application only reads; under forced RLS it writes only the bound
-- tenant. Every writer holds the supplier's row (FOR NO KEY UPDATE), so one supplier's balance changes one transaction at a time.
CREATE FUNCTION supplier_balance_write() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n bigint;
BEGIN
  IF TG_OP = 'INSERT' THEN
    INSERT INTO public.supplier_balance (tenant_id, supplier_id, balance) VALUES (NEW.tenant_id, NEW.supplier_id, NEW.total)
    ON CONFLICT (tenant_id, supplier_id) DO UPDATE SET balance = public.supplier_balance.balance + EXCLUDED.balance;
  ELSIF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
    UPDATE public.supplier_balance SET balance = balance - OLD.total
     WHERE tenant_id = OLD.tenant_id AND supplier_id = OLD.supplier_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a voided invoice' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NULL;
END
$$;

REVOKE ALL ON FUNCTION supplier_balance_write() FROM PUBLIC;

CREATE TRIGGER supplier_invoice_balance_tg AFTER INSERT OR UPDATE OF status ON supplier_invoice
  FOR EACH ROW EXECUTE FUNCTION supplier_balance_write();

-- Drift check of C-004 (db/CLAUDE.md, "Counters": reconciled, never repaired silently): the suppliers of the bound tenant whose
-- stored balance differs from the sum of their live invoices' totals, either way. Empty when all is well. Read only.
CREATE FUNCTION supplier_balance_drift()
RETURNS TABLE (supplier_id uuid, stored_balance bigint, invoiced_balance numeric)
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH stored AS (
    SELECT b.supplier_id, b.balance FROM public.supplier_balance b WHERE b.tenant_id = public.app_current_tenant()
  ), invoiced AS (
    SELECT i.supplier_id, sum(i.total) AS balance FROM public.supplier_invoice i
     WHERE i.tenant_id = public.app_current_tenant() AND i.status = 'CONTABILIZADA'
     GROUP BY i.supplier_id
  )
  SELECT coalesce(s.supplier_id, v.supplier_id), s.balance, v.balance
    FROM stored s FULL JOIN invoiced v ON v.supplier_id = s.supplier_id
   WHERE coalesce(s.balance, 0) <> coalesce(v.balance, 0)
   ORDER BY 1
$$;

GRANT EXECUTE ON FUNCTION supplier_balance_drift() TO bba_app;

-- ---- purchase_order_guard rewritten ----------------------------------------------------------------------------------------------

-- The definition of V20261123120100 with the invoiced statuses (BR-PUR-004), the cancellation of an approved order only with
-- nothing invoiced (BR-PUR-002), L1 (at authorisation the round's validator does not reject, BR-PUR-002) and L2 (a total above
-- Q5,000.00 is submitted only with a quote reference, BR-PUR-003). Redefined in a versioned migration because a trigger depends
-- on it (db/CLAUDE.md, "Migrations").
CREATE OR REPLACE FUNCTION purchase_order_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r          record;
  submitted  boolean;
  validated  boolean;
  other      boolean;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'BORRADOR' OR NEW.current_round_id IS NOT NULL THEN
      RAISE EXCEPTION 'purchase_order %: a new order is a draft with no round', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.number <> OLD.number OR NEW.created_at <> OLD.created_at
     OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'purchase_order %: id, tenant, number and creation never change', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'purchase_order %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- A draft is changed, submitted and cancelled by its creator only.
  IF OLD.status = 'BORRADOR' AND NEW.updated_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'purchase_order %: a draft is changed by its creator only (BR-PUR-002)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Once submitted, the content never changes: only the status, the round (at the submission), the cancellation and the
  -- standard columns. approval_level follows total, which is frozen.
  IF OLD.status <> 'BORRADOR'
     AND (to_jsonb(NEW) - ARRAY['status', 'current_round_id', 'cancel_reason', 'cancelled_at', 'cancelled_by', 'approval_level',
                                'updated_at', 'updated_by', 'version'])
         IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'current_round_id', 'cancel_reason', 'cancelled_at', 'cancelled_by',
                                                 'approval_level', 'updated_at', 'updated_by', 'version']) THEN
    RAISE EXCEPTION 'purchase_order %: a submitted order''s content never changes (BR-PUR-002)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.current_round_id IS DISTINCT FROM OLD.current_round_id
     AND NOT (OLD.status = 'BORRADOR' AND NEW.status = 'PENDIENTE_REVISION') THEN
    RAISE EXCEPTION 'purchase_order %: the round is named once, at the submission', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF (OLD.cancel_reason, OLD.cancelled_at, OLD.cancelled_by) IS DISTINCT FROM (NEW.cancel_reason, NEW.cancelled_at, NEW.cancelled_by)
     AND NOT (OLD.status IN ('BORRADOR', 'APROBADA') AND NEW.status = 'CANCELADA') THEN
    RAISE EXCEPTION 'purchase_order %: the cancellation is set only by cancelling', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.status IS NOT DISTINCT FROM OLD.status THEN
    RETURN NEW;
  END IF;

  -- No row (no round) leaves every field of r null, which the checks below refuse where a round is needed.
  SELECT subject_type, subject_id, status, step_count INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF NEW.current_round_id IS NOT NULL
     AND (r.subject_type IS DISTINCT FROM 'PURCHASE_ORDER' OR r.subject_id IS DISTINCT FROM NEW.id) THEN
    RAISE EXCEPTION 'purchase_order %: the round is not this order''s', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'PENDIENTE_REVISION' THEN
    -- The submission is the creator's (BR-PUR-002), so segregation bars the creator from every later step.
    SELECT EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                      AND actor_id = OLD.created_by),
           EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT')
      INTO submitted, other;
    IF r.status IS DISTINCT FROM 'OPEN' OR NOT submitted OR other THEN
      RAISE EXCEPTION 'purchase_order %: submitted with an open round of its own, just submitted', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- The submitting statement may still change the total (the freeze starts after it), so the round's count is compared with
    -- the total the order is frozen at (BR-PUR-001; db-reviewer 2026-11-23, B1).
    IF r.step_count IS DISTINCT FROM (CASE WHEN NEW.total <= 500000 THEN 1 ELSE 2 END) THEN
      RAISE EXCEPTION 'purchase_order %: the round has % steps, not those of a total of % (BR-PUR-001)', OLD.number, r.step_count,
        NEW.total USING ERRCODE = 'check_violation';
    END IF;
    -- L2 (BR-PUR-003): above Q5,000.00 an order is submitted with its quote reference.
    IF NEW.total > 500000 AND NEW.quote_reference IS NULL THEN
      RAISE EXCEPTION 'purchase_order %: a total of % is submitted with a quote reference (BR-PUR-003)', OLD.number, NEW.total
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE_REVISION' AND NEW.status = 'PENDIENTE_AUTORIZACION' THEN
    SELECT EXISTS (SELECT 1 FROM public.approval_step
                    WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'VALIDATE') INTO validated;
    IF r.status IS DISTINCT FROM 'OPEN' OR r.step_count IS DISTINCT FROM 2 OR NOT validated THEN
      RAISE EXCEPTION 'purchase_order %: awaiting authorisation only after the review of a two-step round', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION') AND NEW.status = 'APROBADA' THEN
    IF r.status IS DISTINCT FROM 'APPROVED' OR (OLD.status = 'PENDIENTE_REVISION' AND r.step_count IS DISTINCT FROM 1) THEN
      RAISE EXCEPTION 'purchase_order %: APROBADA only with its round approved', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION') AND NEW.status = 'RECHAZADA' THEN
    IF r.status IS DISTINCT FROM 'REJECTED' THEN
      RAISE EXCEPTION 'purchase_order %: RECHAZADA only with its round rejected', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- L1 (BR-PUR-002): at authorisation, the round's validator does not reject.
    IF OLD.status = 'PENDIENTE_AUTORIZACION' AND EXISTS (
         SELECT 1 FROM public.approval_step j
           JOIN public.approval_step v ON v.tenant_id = j.tenant_id AND v.round_id = j.round_id AND v.kind = 'VALIDATE'
          WHERE j.tenant_id = NEW.tenant_id AND j.round_id = NEW.current_round_id AND j.kind = 'REJECT'
            AND j.actor_id = v.actor_id) THEN
      RAISE EXCEPTION 'purchase_order %: the round''s validator does not reject it at authorisation (BR-PUR-002)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status IN ('APROBADA', 'FACTURADA_PARCIAL', 'FACTURADA') AND NEW.status IN ('APROBADA', 'FACTURADA_PARCIAL', 'FACTURADA') THEN
    NULL; -- the invoices bill it (BR-PUR-004): purchase_order_billing_tg checks the status against them at commit.
  ELSIF OLD.status IN ('BORRADOR', 'APROBADA') AND NEW.status = 'CANCELADA' THEN
    -- The cancellation's columns: purchase_order_cancelled_ck. An approved order only with nothing invoiced (BR-PUR-002).
    IF OLD.status = 'APROBADA' AND EXISTS (
         SELECT 1 FROM public.supplier_invoice_line l
           JOIN public.supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id AND i.status = 'CONTABILIZADA'
          WHERE l.tenant_id = NEW.tenant_id AND l.purchase_order_id = NEW.id) THEN
      RAISE EXCEPTION 'purchase_order %: an order with a live invoice is not cancelled (BR-PUR-002)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'purchase_order %: % to % is not a transition of BR-PUR-002', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- isolation and grants --------------------------------------------------------------------------------------------------------

ALTER TABLE supplier_invoice ENABLE ROW LEVEL SECURITY;
ALTER TABLE supplier_invoice FORCE ROW LEVEL SECURITY;
CREATE POLICY supplier_invoice_isolation ON supplier_invoice
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE supplier_invoice_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE supplier_invoice_line FORCE ROW LEVEL SECURITY;
CREATE POLICY supplier_invoice_line_isolation ON supplier_invoice_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE supplier_balance ENABLE ROW LEVEL SECURITY;
ALTER TABLE supplier_balance FORCE ROW LEVEL SECURITY;
CREATE POLICY supplier_balance_isolation ON supplier_balance
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PAY-003 inserts an invoice (status and currency take their defaults) and its lines; UC-PAY-004 voids it. Nothing deletes or
-- updates a line; the balance is the definer trigger's.
GRANT SELECT ON supplier_invoice TO bba_app;
GRANT INSERT (id, tenant_id, number, supplier_id, dte_series, dte_number, dte_authorization, invoice_date, due_date, stock_date,
  branch_id, cost_center_id, business_line_id, project_id, purchase_order_id, vat_credit, vat_rate_bp, total, base_total, vat_total,
  line_count, notes, entry_id, created_at, created_by, updated_at, updated_by) ON supplier_invoice TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON supplier_invoice TO bba_app;
GRANT SELECT ON supplier_invoice_line TO bba_app;
GRANT INSERT (tenant_id, invoice_id, line_no, kind, purchase_order_id, order_line_no, product_id, description, account_id, quantity,
  unit_price, base, vat) ON supplier_invoice_line TO bba_app;
GRANT SELECT ON supplier_balance TO bba_app;

-- Plans (db-reviewer 2026-11-23, EXPLAIN (ANALYZE, BUFFERS) as the owner under forced RLS, the three migrations applied in a
-- rolled-back transaction on the local database: 6 tenants of 5 000 invoices each (30 000; 90 000 lines), 300 suppliers, 400
-- products, 1 800 orders, about 7 240 stock movements; the busiest supplier 310 invoices; warm, tenant bound):
--   UC-PAY-001 default page: backward index scan of supplier_invoice_date_idx, limit 51, 0.04 ms, 55 buffers; offset 3 000 0.77 ms;
--   invoiceDate ascending 0.04 ms; a month 0.04 ms (date_idx). Sorts: total 0.03 ms (total_idx), -number 0.06 ms (number_key and an
--   incremental sort), dueDate 0.04 ms (due_idx). Supplier filter 0.04 ms (supplier_idx); supplier + open 0.15 ms, 131 buffers
--   (open_idx; 276 without it); open alone 0.03 ms and ANULADA alone 0.25 ms (date_idx and a filter); the order filter 0.03 ms
--   (order_idx); q 1.59 ms (a scan of the tenant's rows and a sort: not indexable).
--   BR-PAY-002's check: measured with the upper() expression index at 0.12 ms, 296 buffers (upper() is not leakproof, so it stayed a
--   filter under RLS); the stored keys give an index condition on all four columns, 3 buffers (verified by the reviewer).
--   UC-PAY-005: today, the page 1.53 ms and the totals 1.37 ms (a scan of the tenant's invoices, hash aggregate, hash join to
--   supplier, top-N); at a past date 1.26 ms; one supplier 0.17 ms (supplier_idx).
--   The billed sums of an order 0.03 ms (supplier_invoice_line_order_idx and the invoice's key), of 20 orders 0.16 ms; an order's
--   invoices 0.02 ms (order_idx); the cancel guard's EXISTS 0.02 ms; a supplier's balance 0.01 ms (its key); an invoice's lines
--   0.02 ms; a void's COMPRA movements 0.02 ms (stock_movement_supplier_invoice_idx, the type a literal) and the moved-since check
--   0.015 ms (stock_movement_sequence_uq); the trigger's pairing reads 0.01 ms each.
--   Commit-time checks: supplier_invoice_lines_agree 0.25 ms, supplier_invoice_stock_agrees 0.55 ms, purchase_order_billing_agrees
--   0.25 ms; each line and movement reruns the invoice's check, so a 3-line invoice costs about 5.6 ms at commit, a 50-line one
--   about 12 ms and its void about 14 ms (lower bounds, the journal's triggers off). supplier_balance_drift() of a tenant 0.70 ms.
