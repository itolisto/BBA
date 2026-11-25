-- Sale invoices, their lines, the customers' receivables balances and the certification outbox (ADR-0018). Owning module: sales.
-- Implements: UC-SAL-001..005, UC-CLI-001/002 A3 and UC-CLI-008 E5 (the stored balance), UC-PER-003 E7 (the period hold's
-- count); BR-SAL-004 (the stored balance), BR-SAL-005, BR-SAL-006 (the lines' split), BR-SAL-010 (the FEL states), BR-SAL-011,
-- BR-SAL-012, BR-SAL-013, BR-SAL-014, BR-SAL-015 (the sale and its entries), BR-INV-013 (the sale and its stock), BR-CLI-005
-- (C-005), BR-JRN-014, BR-TRE-008, BR-NUM-002 (`VTA-YYYY-NNNNNN`), BR-INT-001, BR-PER-005.
--
-- The database keeps the invariants for every writer, the owner role included (TC-SAL-003-24 breaks each one):
-- - sale_guard (the FEL state machine): a sale is inserted EMITIDA and PENDIENTE at version 1 with its entry; the only changes are
--   PENDIENTE to CERTIFICADO (the DTE's data), PENDIENTE to RECHAZADO with EMITIDA to ANULADA (the certifier's code and the void's
--   time), CERTIFICADO to ANULACION_PENDIENTE (the void request), ANULACION_PENDIENTE back to CERTIFICADO (the refusal's code,
--   the request cleared) and ANULACION_PENDIENTE to ANULADO with EMITIDA to ANULADA (the cancellation and the void's time); each
--   changes only its own columns and the standard ones, the version one higher; every other column is frozen; ANULADA is
--   terminal; no delete. The table checks keep the FEL columns set exactly as the state says.
-- - sale_line_guard: a line is never updated or deleted (no grant either).
-- - sale_check (deferred, at commit, on the sale and on its lines): the lines and the totals agree (sale_lines_agree), the sale and
--   its two entries agree (sale_entry_agrees, ADR-0016), the sale and its stock agree (sale_stock_agrees), and its outbox rows
--   agree with its state (sale_outbox_agrees).
-- - journal_entry_sale_tg (deferred, on journal_entry, WHEN document_type = 'SALE'): an entry of a sale is that sale's entry of
--   its purpose and agrees with it, so neither entry can be voided from the journal alone (BR-JRN-014).
-- - stock_movement_sale_tg (deferred, on stock_movement, WHEN document_type = 'SALE'): a VENTA exists only for a PRODUCTO line of
--   a live sale (its product, the sale's branch, the stock date, its quantity and cost), an ANULACION_VENTA only for an annulled
--   sale, mirroring its VENTA. With the journal's these are the seventh and eighth triggers on a lower module's table that name an
--   upper module's table (db/CLAUDE.md, "BBA addition").
-- - sale_fel_outbox_guard and sale_fel_outbox_check (deferred): a queue row's sale and action never change, its attempts never go
--   down, a done row is frozen and is deleted only 90 days after it was done; an open CERTIFY row exists exactly while its sale is
--   PENDIENTE and an open CANCEL row exactly while it is ANULACION_PENDIENTE.
-- - customer_balance_write() (SECURITY DEFINER, the fourth definer trigger function of db/CLAUDE.md): the stored receivables
--   balance of a customer (C-005, db/COUNTERS.md), + total on the insert of a CREDITO sale, - total when a CREDITO sale becomes
--   ANULADA, by delta; the application only reads it. customer_balance_drift() reconciles it.
--
-- Lock order of every writer (UseCase-SAL.md, "Lock order"). Issue: the customer (FOR NO KEY UPDATE on credit, FOR SHARE for
-- cash), the dimension values FOR SHARE, the bank account (markUsed or FOR SHARE), the VTA counter, the sale entry (accounts,
-- values, period, VE counter), the products FOR NO KEY UPDATE in id order and their exits, the cost entry, the inserts. A result
-- of the certifier: the sale FOR NO KEY UPDATE. A rejection and a void's reversal: the sale, the customer (credit), the void of
-- the entries (period, AJ counter, entries), the products and their returns. A void's first transaction: the sale, then the
-- period shared. Every writer of the balance holds the customer's row, so one customer's balance changes one transaction at a time.
--
-- Standard columns: sale. Not on sale_line (written once with its sale, which carries the version and who changed it), nor on
-- customer_balance (a counter row, derived from the sales and rebuildable), nor on sale_fel_outbox (a queue row, as
-- outgoing_email: created and done times, no version).

-- ---- sale ------------------------------------------------------------------------------------------------------------------------

CREATE TABLE sale (
  id                       uuid        PRIMARY KEY,
  tenant_id                uuid        NOT NULL REFERENCES tenant (id),
  number                   text        COLLATE "C" NOT NULL CONSTRAINT sale_number_ck CHECK (number ~ '^VTA-[0-9]{4}-[0-9]{6,7}$'),
  customer_id              uuid        NOT NULL,
  -- The DTE's receiver as issued, frozen: the customer's NIT and legal name, or CF and "Consumidor Final".
  receiver_nit             text        NOT NULL CONSTRAINT sale_receiver_nit_ck CHECK (receiver_nit ~ '^[1-9][0-9]{0,11}[0-9K]$' OR receiver_nit = 'CF'),
  receiver_name            text        NOT NULL CONSTRAINT sale_receiver_name_ck
                                         CHECK (char_length(btrim(receiver_name)) BETWEEN 1 AND 200),
  -- BR-SAL-008: not before the first IVA rate on record (tax.api.TaxRates).
  sale_date                date        NOT NULL CONSTRAINT sale_date_ck CHECK (sale_date >= DATE '2026-01-01'),
  -- BR-SAL-004: the sale date plus the customer's credit days at issue on credit, the sale date for cash; frozen.
  due_date                 date        NOT NULL,
  -- BR-INV-013: the business date (Guatemala) of the issue, the date of its stock exits.
  stock_date               date        NOT NULL,
  branch_id                uuid        NOT NULL,
  cost_center_id           uuid,
  business_line_id         uuid,
  project_id               uuid,
  condition                text        NOT NULL CONSTRAINT sale_condition_ck CHECK (condition IN ('CONTADO', 'CREDITO')),
  -- A cash sale received on a bank account (BR-SAL-014, BR-TRE-008); null otherwise.
  bank_account_id          uuid,
  -- The account the sale entry debits: the receivables account, the CASH role's account or the bank account's ledger account.
  debit_account_id         uuid        NOT NULL,
  vat_exempt               boolean     NOT NULL,
  exemption_document       text        CONSTRAINT sale_exemption_document_ck
                                         CHECK (char_length(btrim(exemption_document)) BETWEEN 1 AND 60),
  -- BR-SAL-005: the IVA rate of the sale date, in basis points, stored whether or not exempt.
  vat_rate_bp              integer     NOT NULL CONSTRAINT sale_vat_rate_ck CHECK (vat_rate_bp BETWEEN 0 AND 10000),
  currency                 text        NOT NULL DEFAULT 'GTQ' CONSTRAINT sale_currency_ck CHECK (currency = 'GTQ'),
  -- Cents: at most 50 lines of Q10,000,000,000.00.
  subtotal                 bigint      NOT NULL CONSTRAINT sale_subtotal_ck CHECK (subtotal BETWEEN 1 AND 50000000000000),
  discount                 bigint      NOT NULL CONSTRAINT sale_discount_ck CHECK (discount >= 0),
  total                    bigint      NOT NULL CONSTRAINT sale_total_ck CHECK (total BETWEEN 1 AND 50000000000000),
  base_total               bigint      NOT NULL CONSTRAINT sale_base_total_ck CHECK (base_total >= 0),
  vat_total                bigint      NOT NULL CONSTRAINT sale_vat_total_ck CHECK (vat_total >= 0),
  -- The bases of the PRODUCTO and the SERVICIO lines, for the sales book (UC-SAL-005).
  goods_base               bigint      NOT NULL CONSTRAINT sale_goods_base_ck CHECK (goods_base >= 0),
  services_base            bigint      NOT NULL CONSTRAINT sale_services_base_ck CHECK (services_base >= 0),
  line_count               smallint    NOT NULL CONSTRAINT sale_line_count_ck CHECK (line_count BETWEEN 1 AND 50),
  notes                    text        CONSTRAINT sale_notes_ck CHECK (char_length(notes) BETWEEN 1 AND 500),
  status                   text        NOT NULL DEFAULT 'EMITIDA' CONSTRAINT sale_status_ck CHECK (status IN ('EMITIDA', 'ANULADA')),
  fel_status               text        NOT NULL DEFAULT 'PENDIENTE' CONSTRAINT sale_fel_status_ck
                                         CHECK (fel_status IN ('PENDIENTE', 'CERTIFICADO', 'RECHAZADO', 'ANULACION_PENDIENTE', 'ANULADO')),
  -- The certifier's authorisation (BR-INT-001).
  fel_uuid                 uuid,
  fel_series               text        CONSTRAINT sale_fel_series_ck CHECK (fel_series ~ '^[A-Za-z0-9-]{1,40}$'),
  fel_number               text        CONSTRAINT sale_fel_number_ck CHECK (fel_number ~ '^[A-Za-z0-9-]{1,40}$'),
  fel_certified_at         timestamptz,
  -- The certifier's code of a rejection, and of the last refused cancellation.
  fel_reject_code          text        CONSTRAINT sale_fel_reject_code_ck CHECK (fel_reject_code ~ '^[A-Za-z0-9._-]{1,40}$'),
  fel_cancel_refusal_code  text        CONSTRAINT sale_fel_cancel_refusal_code_ck CHECK (fel_cancel_refusal_code ~ '^[A-Za-z0-9._-]{1,40}$'),
  fel_cancelled_at         timestamptz,
  entry_id                 uuid        NOT NULL,
  cost_entry_id            uuid,
  void_reason              text        CONSTRAINT sale_void_reason_ck
                                         CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500),
  void_requested_at        timestamptz,
  void_requested_by        uuid,
  voided_at                timestamptz,
  voided_by                uuid,
  created_at               timestamptz NOT NULL DEFAULT now(),
  created_by               uuid        NOT NULL,
  updated_at               timestamptz NOT NULL DEFAULT now(),
  updated_by               uuid,
  version                  bigint      NOT NULL DEFAULT 1,
  -- BR-SAL-005, BR-SAL-006: the total is the subtotal less the discount, and the bases plus the IVA.
  CONSTRAINT sale_totals_ck CHECK (
    total = subtotal - discount AND total = base_total + vat_total AND base_total = goods_base + services_base),
  -- BR-SAL-007: an exempt sale has no IVA and keeps its customer's exemption document.
  CONSTRAINT sale_vat_ck CHECK (NOT vat_exempt OR vat_total = 0),
  CONSTRAINT sale_exemption_ck CHECK (vat_exempt = (exemption_document IS NOT NULL)),
  CONSTRAINT sale_dates_ck CHECK (due_date >= sale_date AND stock_date >= sale_date),
  -- BR-SAL-004: a cash sale is due on its date; only a cash sale is received on a bank account.
  CONSTRAINT sale_condition_due_ck CHECK (condition = 'CREDITO' OR due_date = sale_date),
  CONSTRAINT sale_bank_account_ck CHECK (bank_account_id IS NULL OR condition = 'CONTADO'),
  -- BR-NUM-002: the number's year is the sale date's.
  CONSTRAINT sale_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM sale_date)::integer),
  -- BR-SAL-010: the pairs of status and FEL state, and the FEL columns each state sets.
  CONSTRAINT sale_state_ck CHECK (
    (status = 'EMITIDA' AND fel_status IN ('PENDIENTE', 'CERTIFICADO', 'ANULACION_PENDIENTE'))
    OR (status = 'ANULADA' AND fel_status IN ('RECHAZADO', 'ANULADO'))),
  CONSTRAINT sale_fel_dte_ck CHECK (
    (fel_status IN ('CERTIFICADO', 'ANULACION_PENDIENTE', 'ANULADO'))
      = (fel_uuid IS NOT NULL AND fel_series IS NOT NULL AND fel_number IS NOT NULL AND fel_certified_at IS NOT NULL)
    AND (fel_status IN ('CERTIFICADO', 'ANULACION_PENDIENTE', 'ANULADO')
         OR (fel_uuid IS NULL AND fel_series IS NULL AND fel_number IS NULL AND fel_certified_at IS NULL))),
  CONSTRAINT sale_fel_reject_ck CHECK ((fel_status = 'RECHAZADO') = (fel_reject_code IS NOT NULL)),
  CONSTRAINT sale_fel_refusal_ck CHECK (
    fel_cancel_refusal_code IS NULL OR fel_status IN ('CERTIFICADO', 'ANULACION_PENDIENTE', 'ANULADO')),
  CONSTRAINT sale_fel_cancelled_ck CHECK ((fel_status = 'ANULADO') = (fel_cancelled_at IS NOT NULL)),
  CONSTRAINT sale_void_request_ck CHECK (
    (fel_status IN ('ANULACION_PENDIENTE', 'ANULADO'))
      = (void_reason IS NOT NULL AND void_requested_at IS NOT NULL AND void_requested_by IS NOT NULL)
    AND (fel_status IN ('ANULACION_PENDIENTE', 'ANULADO')
         OR (void_reason IS NULL AND void_requested_at IS NULL AND void_requested_by IS NULL))),
  -- Annulled: when and, but for a rejection by the worker, by whom.
  CONSTRAINT sale_voided_ck CHECK (
    (status = 'ANULADA') = (voided_at IS NOT NULL)
    AND (status = 'ANULADA' OR voided_by IS NULL)
    AND (fel_status <> 'ANULADO' OR voided_by IS NOT NULL)),
  CONSTRAINT sale_tenant_id_uq UNIQUE (tenant_id, id),
  -- The number sort and search of UC-SAL-001, and BR-NUM-002's uniqueness.
  CONSTRAINT sale_number_key UNIQUE (tenant_id, number),
  -- One sale per entry (ADR-0016); also the entry's foreign key.
  CONSTRAINT sale_entry_key UNIQUE (tenant_id, entry_id),
  CONSTRAINT sale_customer_fk FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id),
  CONSTRAINT sale_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT sale_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT sale_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT sale_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id),
  CONSTRAINT sale_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT sale_debit_account_fk FOREIGN KEY (tenant_id, debit_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT sale_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id),
  CONSTRAINT sale_cost_entry_fk FOREIGN KEY (tenant_id, cost_entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- UC-SAL-001's default sort (sale date, number, id, descending) and its date range.
CREATE INDEX sale_date_idx ON sale (tenant_id, sale_date, number, id);
-- The customer filter of UC-SAL-001 (the customer page's latest sales), and the customer's foreign key.
CREATE INDEX sale_customer_idx ON sale (tenant_id, customer_id, sale_date, number, id);
-- The total and due-date sorts of UC-SAL-001, the id as their tie break.
CREATE INDEX sale_total_idx ON sale (tenant_id, total, id);
CREATE INDEX sale_due_idx ON sale (tenant_id, due_date, id);
-- The branch filter of UC-SAL-001 and the branch's foreign key.
CREATE INDEX sale_branch_idx ON sale (tenant_id, branch_id, sale_date, number, id);
-- The period hold (BR-PER-005, UC-PER-003 E7) and the filter felStatus=PENDIENTE or ANULACION_PENDIENTE.
CREATE INDEX sale_fel_open_idx ON sale (tenant_id, sale_date) WHERE fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE');
-- The sales book (UC-SAL-005): the month's sales with a DTE, in the book's order.
CREATE INDEX sale_book_idx ON sale (tenant_id, sale_date, fel_series, fel_number, id)
  WHERE fel_status IN ('CERTIFICADO', 'ANULACION_PENDIENTE', 'ANULADO');
-- One sale per cost entry; also the cost entry's foreign key.
CREATE UNIQUE INDEX sale_cost_entry_key ON sale (tenant_id, cost_entry_id) WHERE cost_entry_id IS NOT NULL;
-- One sale per DTE authorisation.
CREATE UNIQUE INDEX sale_fel_uuid_key ON sale (tenant_id, fel_uuid) WHERE fel_uuid IS NOT NULL;
-- Foreign keys (a change of a dimension value's state or its delete, UC-DIM-004; a bank account; an account).
CREATE INDEX sale_cost_center_idx ON sale (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX sale_business_line_idx ON sale (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;
CREATE INDEX sale_project_idx ON sale (tenant_id, project_id) WHERE project_id IS NOT NULL;
CREATE INDEX sale_bank_account_idx ON sale (tenant_id, bank_account_id) WHERE bank_account_id IS NOT NULL;
CREATE INDEX sale_debit_account_idx ON sale (tenant_id, debit_account_id);

-- ---- sale_line -------------------------------------------------------------------------------------------------------------------

CREATE TABLE sale_line (
  tenant_id     uuid     NOT NULL REFERENCES tenant (id),
  sale_id       uuid     NOT NULL,
  line_no       smallint NOT NULL CONSTRAINT sale_line_no_ck CHECK (line_no BETWEEN 1 AND 50),
  product_id    uuid     NOT NULL,
  -- The product's kind at issue (BR-INV-003): only a PRODUCTO line moves stock and has a cost.
  product_kind  text     NOT NULL CONSTRAINT sale_line_product_kind_ck CHECK (product_kind IN ('PRODUCTO', 'SERVICIO')),
  description   text     CONSTRAINT sale_line_description_ck CHECK (
                           btrim(description) = description AND char_length(description) BETWEEN 1 AND 200),
  -- Thousandths and cents, IVA included (BR-SAL-005); list_price is the product's tier price for the quantity at issue (BR-INV-006).
  quantity      bigint   NOT NULL CONSTRAINT sale_line_quantity_ck CHECK (quantity BETWEEN 1 AND 1000000000),
  list_price    bigint   NOT NULL CONSTRAINT sale_line_list_price_ck CHECK (list_price BETWEEN 0 AND 1000000000000),
  unit_price    bigint   NOT NULL CONSTRAINT sale_line_unit_price_ck CHECK (unit_price BETWEEN 1 AND 1000000000000),
  -- quantity x unit price / 1000, rounded half up once per line, in exact numeric (ADR-0005).
  amount        bigint   NOT NULL GENERATED ALWAYS AS (round(quantity::numeric * unit_price / 1000)::bigint) STORED,
  -- The line's share of the header discount (BR-SAL-006), its base and its IVA (BR-SAL-005), cents.
  discount      bigint   NOT NULL CONSTRAINT sale_line_discount_ck CHECK (discount >= 0),
  base          bigint   NOT NULL CONSTRAINT sale_line_base_ck CHECK (base >= 0),
  vat           bigint   NOT NULL CONSTRAINT sale_line_vat_ck CHECK (vat >= 0),
  -- The value the stock exit took (BR-SAL-015); null for a SERVICIO.
  cost          bigint   CONSTRAINT sale_line_cost_ck CHECK (cost >= 0),
  CONSTRAINT sale_line_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  CONSTRAINT sale_line_split_ck CHECK (discount <= amount AND base + vat = amount - discount),
  CONSTRAINT sale_line_cost_kind_ck CHECK ((product_kind = 'PRODUCTO') = (cost IS NOT NULL)),
  -- A sale's lines in order (UC-SAL-002), the deferred checks, and the sale foreign key's index.
  PRIMARY KEY (tenant_id, sale_id, line_no),
  CONSTRAINT sale_line_sale_fk FOREIGN KEY (tenant_id, sale_id) REFERENCES sale (tenant_id, id),
  CONSTRAINT sale_line_product_fk FOREIGN KEY (tenant_id, product_id) REFERENCES product (tenant_id, id)
);

-- The product's foreign key.
CREATE INDEX sale_line_product_idx ON sale_line (tenant_id, product_id);

-- ---- customer_balance (C-005) ----------------------------------------------------------------------------------------------------

CREATE TABLE customer_balance (
  tenant_id    uuid   NOT NULL REFERENCES tenant (id),
  customer_id  uuid   NOT NULL,
  -- Cents: what the customer owes on its live credit sales (less its collections, increment 7b-2).
  balance      bigint NOT NULL DEFAULT 0 CONSTRAINT customer_balance_balance_ck CHECK (balance >= 0),
  -- A customer's balance (UC-SAL-003 E7, UC-CLI-008 E5, UC-CLI-001/002 A3); also the customer foreign key's index.
  PRIMARY KEY (tenant_id, customer_id),
  CONSTRAINT customer_balance_customer_fk FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id)
);

CREATE TRIGGER customer_balance_no_delete_tg BEFORE DELETE ON customer_balance FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER customer_balance_no_truncate_tg BEFORE TRUNCATE ON customer_balance
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- sale_fel_outbox -------------------------------------------------------------------------------------------------------------

-- One pending request to the certifier per sale and action (ADR-0018). The times are the application's clock.
CREATE TABLE sale_fel_outbox (
  id               uuid        PRIMARY KEY,
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  sale_id          uuid        NOT NULL,
  action           text        NOT NULL CONSTRAINT sale_fel_outbox_action_ck CHECK (action IN ('CERTIFY', 'CANCEL')),
  attempts         integer     NOT NULL DEFAULT 0 CONSTRAINT sale_fel_outbox_attempts_ck CHECK (attempts >= 0),
  next_attempt_at  timestamptz NOT NULL,
  -- Whoever holds the row until then calls the certifier; an expired claim is an unknown outcome (asked with find first).
  claimed_until    timestamptz,
  -- How the last attempt ended without settling the row: a code, never text.
  last_error       text        CONSTRAINT sale_fel_outbox_last_error_ck
                                 CHECK (last_error IN ('UNREACHABLE', 'TIMEOUT', 'CERTIFIER_ERROR', 'RECORD_FAILED')),
  created_at       timestamptz NOT NULL,
  done_at          timestamptz,
  CONSTRAINT sale_fel_outbox_done_ck CHECK (done_at IS NULL OR claimed_until IS NULL),
  CONSTRAINT sale_fel_outbox_sale_fk FOREIGN KEY (tenant_id, sale_id) REFERENCES sale (tenant_id, id)
);

-- One open row per sale and action (ADR-0018); the request's own lookup of its row.
CREATE UNIQUE INDEX sale_fel_outbox_open_uq ON sale_fel_outbox (tenant_id, sale_id, action) WHERE done_at IS NULL;
-- The worker's claim: the tenant's due rows, oldest first.
CREATE INDEX sale_fel_outbox_due_idx ON sale_fel_outbox (tenant_id, next_attempt_at, id) WHERE done_at IS NULL;
-- The sale's foreign key (done rows included), and the outbox check's lookup.
CREATE INDEX sale_fel_outbox_sale_idx ON sale_fel_outbox (tenant_id, sale_id);
-- The worker's daily purge of rows done 90 days ago.
CREATE INDEX sale_fel_outbox_done_idx ON sale_fel_outbox (tenant_id, done_at) WHERE done_at IS NOT NULL;

-- A queue row keeps its sale and action; its attempts never go down; once done it is frozen; it is deleted only 90 days after it
-- was done (the worker's purge). The age is the database's clock: a guard, not a time the application decides.
CREATE FUNCTION sale_fel_outbox_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    IF OLD.done_at IS NULL OR OLD.done_at > now() - interval '90 days' THEN
      RAISE EXCEPTION 'sale_fel_outbox: only a row done 90 days ago is deleted' USING ERRCODE = 'check_violation';
    END IF;
    RETURN OLD;
  END IF;
  IF TG_OP = 'INSERT' THEN
    IF NEW.done_at IS NOT NULL OR NEW.last_error IS NOT NULL THEN
      RAISE EXCEPTION 'sale_fel_outbox: a row is inserted open' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.sale_id, NEW.action, NEW.created_at) IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.sale_id, OLD.action, OLD.created_at) THEN
    RAISE EXCEPTION 'sale_fel_outbox: a row keeps its sale, action and creation' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.done_at IS NOT NULL THEN
    RAISE EXCEPTION 'sale_fel_outbox: a done row is frozen' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.attempts < OLD.attempts THEN
    RAISE EXCEPTION 'sale_fel_outbox: attempts never go down' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER sale_fel_outbox_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON sale_fel_outbox
  FOR EACH ROW EXECUTE FUNCTION sale_fel_outbox_guard();
CREATE TRIGGER sale_fel_outbox_no_truncate_tg BEFORE TRUNCATE ON sale_fel_outbox
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the sale's own guards -------------------------------------------------------------------------------------------------------

-- BR-SAL-010, for the owner too: the FEL state machine. Each transition changes only its own columns, the status pair, the update
-- trace and the version (one higher).
CREATE FUNCTION sale_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'EMITIDA' OR NEW.fel_status <> 'PENDIENTE' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'sale %: a sale is inserted EMITIDA and PENDIENTE at version 1 (BR-SAL-010)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.fel_status = 'PENDIENTE' AND NEW.fel_status = 'CERTIFICADO' AND OLD.status = 'EMITIDA' AND NEW.status = 'EMITIDA' THEN
    own := ARRAY['fel_uuid', 'fel_series', 'fel_number', 'fel_certified_at'];
  ELSIF OLD.fel_status = 'PENDIENTE' AND NEW.fel_status = 'RECHAZADO' AND OLD.status = 'EMITIDA' AND NEW.status = 'ANULADA' THEN
    own := ARRAY['fel_reject_code', 'voided_at', 'voided_by'];
  ELSIF OLD.fel_status = 'CERTIFICADO' AND NEW.fel_status = 'ANULACION_PENDIENTE' AND OLD.status = 'EMITIDA'
        AND NEW.status = 'EMITIDA' THEN
    own := ARRAY['void_reason', 'void_requested_at', 'void_requested_by'];
  ELSIF OLD.fel_status = 'ANULACION_PENDIENTE' AND NEW.fel_status = 'CERTIFICADO' AND OLD.status = 'EMITIDA'
        AND NEW.status = 'EMITIDA' THEN
    own := ARRAY['fel_cancel_refusal_code', 'void_reason', 'void_requested_at', 'void_requested_by'];
    IF NEW.fel_cancel_refusal_code IS NULL THEN
      RAISE EXCEPTION 'sale %: a refused cancellation keeps the certifier''s code (BR-SAL-012)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.fel_status = 'ANULACION_PENDIENTE' AND NEW.fel_status = 'ANULADO' AND OLD.status = 'EMITIDA'
        AND NEW.status = 'ANULADA' THEN
    own := ARRAY['fel_cancelled_at', 'voided_at', 'voided_by'];
  ELSE
    RAISE EXCEPTION 'sale %: % / % to % / % is not a change of BR-SAL-010', OLD.number, OLD.status, OLD.fel_status, NEW.status,
      NEW.fel_status USING ERRCODE = 'check_violation';
  END IF;
  own := own || ARRAY['status', 'fel_status', 'updated_at', 'updated_by', 'version'];
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'sale %: % to % changes only its own columns (BR-SAL-010)', OLD.number, OLD.fel_status, NEW.fel_status
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'sale %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER sale_guard_tg BEFORE INSERT OR UPDATE ON sale FOR EACH ROW EXECUTE FUNCTION sale_guard();
CREATE TRIGGER sale_no_delete_tg BEFORE DELETE ON sale FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER sale_no_truncate_tg BEFORE TRUNCATE ON sale FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- Lines are written once with their sale, for the owner too.
CREATE FUNCTION sale_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'sale_line: a line is written once with its sale, never changed or removed' USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER sale_line_guard_tg BEFORE UPDATE OR DELETE ON sale_line FOR EACH ROW EXECUTE FUNCTION sale_line_guard();
CREATE TRIGGER sale_line_no_truncate_tg BEFORE TRUNCATE ON sale_line FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the checks at commit --------------------------------------------------------------------------------------------------------

-- The lines and the totals (BR-SAL-005, BR-SAL-006): 1 to 50 lines numbered 1 to line_count; the subtotal, discount, bases and IVA
-- are the lines' sums, the goods and services bases those of the PRODUCTO and SERVICIO lines; each line's split follows the
-- stored rate (or has no IVA when exempt); each line's kind is its product's.
CREATE FUNCTION sale_lines_agree(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
  l  record;
BEGIN
  SELECT * INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale_line: its sale % does not exist', p_sale USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, max(line_no) AS hi, sum(amount) AS amount, sum(discount) AS discount, sum(base) AS base, sum(vat) AS vat,
         coalesce(sum(base) FILTER (WHERE product_kind = 'PRODUCTO'), 0) AS goods,
         coalesce(sum(base) FILTER (WHERE product_kind = 'SERVICIO'), 0) AS services,
         bool_and(CASE WHEN s.vat_exempt THEN vat = 0
                       ELSE base = round((amount - discount)::numeric * 10000 / (10000 + s.vat_rate_bp))::bigint END) AS split
    INTO l
    FROM public.sale_line WHERE tenant_id = p_tenant AND sale_id = p_sale;
  IF l.n <> s.line_count OR l.hi IS DISTINCT FROM s.line_count::integer THEN
    RAISE EXCEPTION 'sale %: % lines, numbered up to %, but line_count is % (BR-SAL-005)', s.number, l.n, l.hi, s.line_count
      USING ERRCODE = 'check_violation';
  END IF;
  IF l.amount IS DISTINCT FROM s.subtotal::numeric OR l.discount IS DISTINCT FROM s.discount::numeric
     OR l.base IS DISTINCT FROM s.base_total::numeric OR l.vat IS DISTINCT FROM s.vat_total::numeric
     OR l.goods IS DISTINCT FROM s.goods_base::numeric OR l.services IS DISTINCT FROM s.services_base::numeric THEN
    RAISE EXCEPTION 'sale %: its totals are not its lines'' sums (BR-SAL-005, BR-SAL-006)', s.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT l.split THEN
    RAISE EXCEPTION 'sale %: a line''s base and IVA do not follow the stored rate (BR-SAL-005)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.sale_line x
               JOIN public.product p ON p.tenant_id = x.tenant_id AND p.id = x.product_id
              WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND p.kind <> x.product_kind) THEN
    RAISE EXCEPTION 'sale %: a line''s kind is not its product''s (BR-INV-003)', s.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The sale and its entries (ADR-0016, BR-JRN-014, BR-SAL-014, BR-SAL-015): the sale entry is its own (SALES, VE, the document SALE
-- and MAIN), dated the sale date, of its total, its first line the debit of the total on debit_account_id, its reference the
-- sale's number; the cost entry exists exactly when a line has a cost above 0 and is its own (purpose COST), of the same date and
-- reference, of the lines' costs; both POSTED while the sale is EMITIDA and VOIDED once it is ANULADA. A cash sale received on a bank
-- account debits that account's ledger account, which has movements from then on (BR-TRE-008).
CREATE FUNCTION sale_entry_agrees(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s       record;
  state   text;
  cost    numeric;
BEGIN
  SELECT * INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale %: an entry of a sale needs its sale (BR-JRN-014)', p_sale USING ERRCODE = 'check_violation';
  END IF;
  state := CASE s.status WHEN 'EMITIDA' THEN 'POSTED' ELSE 'VOIDED' END;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = s.tenant_id AND e.id = s.entry_id AND e.origin = 'SALES' AND e.type = 'VE'
          AND e.document_type = 'SALE' AND e.document_id = s.id AND e.document_purpose = 'MAIN'
          AND e.entry_date = s.sale_date AND e.total = s.total AND e.reference = s.number AND e.status = state)
     OR NOT EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = s.tenant_id AND l.entry_id = s.entry_id AND l.line_no = 1 AND l.debit = s.total
          AND l.account_id = s.debit_account_id) THEN
    RAISE EXCEPTION 'sale %: its entry must be its own, of its date and total, debiting its account, posted while it is issued and voided once it is annulled (BR-JRN-014, BR-SAL-014)',
      s.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT sum(x.cost) FILTER (WHERE x.cost > 0) INTO cost FROM public.sale_line x WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale;
  IF (cost IS NOT NULL) <> (s.cost_entry_id IS NOT NULL)
     OR (s.cost_entry_id IS NOT NULL AND NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = s.tenant_id AND e.id = s.cost_entry_id AND e.origin = 'SALES' AND e.type = 'VE'
          AND e.document_type = 'SALE' AND e.document_id = s.id AND e.document_purpose = 'COST'
          AND e.entry_date = s.sale_date AND e.total = cost AND e.reference = s.number AND e.status = state)) THEN
    RAISE EXCEPTION 'sale %: its cost entry exists exactly when a line has a cost, of the lines'' costs, in the sale''s state (BR-SAL-015)',
      s.number USING ERRCODE = 'check_violation';
  END IF;
  IF s.bank_account_id IS NOT NULL AND NOT EXISTS (
       SELECT 1 FROM public.bank_account b
        WHERE b.tenant_id = s.tenant_id AND b.id = s.bank_account_id AND b.ledger_account_id = s.debit_account_id
          AND b.has_movements) THEN
    RAISE EXCEPTION 'sale %: a sale received on a bank account debits its ledger account, which then has movements (BR-TRE-008)',
      s.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The sale and its stock (BR-INV-013): its VENTA movements are its PRODUCTO lines (product, quantity, cost), at its branch, dated
-- its stock date, with its number; a live sale has no ANULACION_VENTA, an annulled one has one mirroring each VENTA, dated the
-- business date (Guatemala) of the annulment. Compared as multisets: lines carry no link to their movement.
CREATE FUNCTION sale_stock_agrees(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
BEGIN
  SELECT * INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'stock_movement: a movement of a sale needs its sale %', p_sale USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM public.stock_movement m
              WHERE m.tenant_id = p_tenant AND m.document_type = 'SALE' AND m.document_id = p_sale
                AND (m.branch_id <> s.branch_id OR m.document_number <> s.number
                     OR (m.kind = 'VENTA' AND m.movement_date <> s.stock_date)
                     OR (m.kind = 'ANULACION_VENTA'
                         AND (s.status <> 'ANULADA' OR m.movement_date <> (s.voided_at AT TIME ZONE 'America/Guatemala')::date))))
     OR EXISTS ((SELECT l.product_id, l.quantity, l.cost FROM public.sale_line l
                  WHERE l.tenant_id = p_tenant AND l.sale_id = p_sale AND l.product_kind = 'PRODUCTO'
                 EXCEPT ALL
                 SELECT m.product_id, m.quantity_out, m.value_out FROM public.stock_movement m
                  WHERE m.tenant_id = p_tenant AND m.document_type = 'SALE' AND m.document_id = p_sale AND m.kind = 'VENTA')
                UNION ALL
                (SELECT m.product_id, m.quantity_out, m.value_out FROM public.stock_movement m
                  WHERE m.tenant_id = p_tenant AND m.document_type = 'SALE' AND m.document_id = p_sale AND m.kind = 'VENTA'
                 EXCEPT ALL
                 SELECT l.product_id, l.quantity, l.cost FROM public.sale_line l
                  WHERE l.tenant_id = p_tenant AND l.sale_id = p_sale AND l.product_kind = 'PRODUCTO')) THEN
    RAISE EXCEPTION 'sale %: each product line has its VENTA at the sale''s branch and stock date, of its quantity and cost (BR-INV-013)',
      s.number USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS ((SELECT m.product_id, m.quantity_out, m.value_out FROM public.stock_movement m
               WHERE m.tenant_id = p_tenant AND m.document_type = 'SALE' AND m.document_id = p_sale AND m.kind = 'VENTA'
                 AND s.status = 'ANULADA'
              EXCEPT ALL
              SELECT m.product_id, m.quantity_in, m.value_in FROM public.stock_movement m
               WHERE m.tenant_id = p_tenant AND m.document_type = 'SALE' AND m.document_id = p_sale AND m.kind = 'ANULACION_VENTA')
             UNION ALL
             (SELECT m.product_id, m.quantity_in, m.value_in FROM public.stock_movement m
               WHERE m.tenant_id = p_tenant AND m.document_type = 'SALE' AND m.document_id = p_sale AND m.kind = 'ANULACION_VENTA'
              EXCEPT ALL
              SELECT m.product_id, m.quantity_out, m.value_out FROM public.stock_movement m
               WHERE m.tenant_id = p_tenant AND m.document_type = 'SALE' AND m.document_id = p_sale AND m.kind = 'VENTA'
                 AND s.status = 'ANULADA')) THEN
    RAISE EXCEPTION 'sale %: an annulled sale returns exactly what it took out, a live one nothing (BR-INV-013)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The sale and its outbox (ADR-0018): an open CERTIFY row exactly while the sale is PENDIENTE, an open CANCEL row exactly while
-- it is ANULACION_PENDIENTE; so a row is done only once its sale left that state.
CREATE FUNCTION sale_outbox_agrees(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s        record;
  certify  boolean;
  cancel   boolean;
BEGIN
  SELECT number, fel_status INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'sale_fel_outbox: its sale % does not exist', p_sale USING ERRCODE = 'check_violation';
  END IF;
  SELECT bool_or(action = 'CERTIFY') IS TRUE, bool_or(action = 'CANCEL') IS TRUE INTO certify, cancel
    FROM public.sale_fel_outbox WHERE tenant_id = p_tenant AND sale_id = p_sale AND done_at IS NULL;
  IF certify <> (s.fel_status = 'PENDIENTE') OR cancel <> (s.fel_status = 'ANULACION_PENDIENTE') THEN
    RAISE EXCEPTION 'sale %: % with an open CERTIFY row %, an open CANCEL row % (ADR-0018)', s.number, s.fel_status, certify, cancel
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- Each event is checked at commit against the rows as they stand then.
CREATE FUNCTION sale_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'sale_line' THEN
    PERFORM public.sale_lines_agree(NEW.tenant_id, NEW.sale_id);
    RETURN NULL;
  END IF;
  IF TG_TABLE_NAME = 'sale_fel_outbox' THEN
    PERFORM public.sale_outbox_agrees(NEW.tenant_id, NEW.sale_id);
    RETURN NULL;
  END IF;
  PERFORM public.sale_lines_agree(NEW.tenant_id, NEW.id);
  PERFORM public.sale_entry_agrees(NEW.tenant_id, NEW.id);
  PERFORM public.sale_stock_agrees(NEW.tenant_id, NEW.id);
  PERFORM public.sale_outbox_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER sale_check_tg
  AFTER INSERT OR UPDATE ON sale DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sale_check();
CREATE CONSTRAINT TRIGGER sale_line_check_tg
  AFTER INSERT ON sale_line DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sale_check();
CREATE CONSTRAINT TRIGGER sale_fel_outbox_check_tg
  AFTER INSERT OR UPDATE ON sale_fel_outbox DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sale_check();

-- The journal's side: an entry naming a sale is that sale's entry of its purpose, and agrees with it whenever it is inserted or
-- changes state (a void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_sale_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.sale s
                  WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.document_id
                    AND ((NEW.document_purpose = 'MAIN' AND s.entry_id = NEW.id)
                         OR (NEW.document_purpose = 'COST' AND s.cost_entry_id = NEW.id))) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a sale is that sale''s entry of its purpose (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.sale_entry_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_sale_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'SALE') EXECUTE FUNCTION journal_entry_sale_check();

-- The stock's side: a movement naming a sale agrees with it (a VENTA of a live sale, an ANULACION_VENTA of an annulled one).
CREATE FUNCTION stock_movement_sale_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.kind = 'VENTA' AND NOT EXISTS (
       SELECT 1 FROM public.sale s WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.document_id AND s.status = 'EMITIDA') THEN
    RAISE EXCEPTION 'stock_movement: a VENTA is the stock of an issued sale (BR-INV-013)' USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.sale_stock_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER stock_movement_sale_tg
  AFTER INSERT ON stock_movement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'SALE') EXECUTE FUNCTION stock_movement_sale_check();

-- Called by the trigger functions above, which run as the application role.
GRANT EXECUTE ON FUNCTION sale_lines_agree(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION sale_entry_agrees(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION sale_stock_agrees(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION sale_outbox_agrees(uuid, uuid) TO bba_app;

-- ---- the customer's balance (C-005) ----------------------------------------------------------------------------------------------

-- + total when a CREDITO sale is issued, - total when it is annulled (rejected or voided), by delta on the customer's row (created
-- on its first credit sale). Runs as the owner to write customer_balance, which the application only reads; under forced RLS it
-- writes only the bound tenant. Every writer holds the customer's row (FOR NO KEY UPDATE), so one customer's balance changes one
-- transaction at a time.
CREATE FUNCTION customer_balance_write() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n bigint;
BEGIN
  IF NEW.condition <> 'CREDITO' THEN
    RETURN NULL;
  END IF;
  IF TG_OP = 'INSERT' THEN
    INSERT INTO public.customer_balance (tenant_id, customer_id, balance) VALUES (NEW.tenant_id, NEW.customer_id, NEW.total)
    ON CONFLICT (tenant_id, customer_id) DO UPDATE SET balance = public.customer_balance.balance + EXCLUDED.balance;
  ELSIF OLD.status = 'EMITIDA' AND NEW.status = 'ANULADA' THEN
    UPDATE public.customer_balance SET balance = balance - OLD.total
     WHERE tenant_id = OLD.tenant_id AND customer_id = OLD.customer_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'customer_balance: no balance for the customer of an annulled sale' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NULL;
END
$$;

REVOKE ALL ON FUNCTION customer_balance_write() FROM PUBLIC;

CREATE TRIGGER sale_balance_tg AFTER INSERT OR UPDATE OF status ON sale FOR EACH ROW EXECUTE FUNCTION customer_balance_write();

-- Drift check of C-005 (db/CLAUDE.md, "Counters": reconciled, never repaired silently): the customers of the bound tenant whose
-- stored balance differs from the sum of their live credit sales' totals, either way. Empty when all is well. Read only.
CREATE FUNCTION customer_balance_drift()
RETURNS TABLE (customer_id uuid, stored_balance bigint, sold_balance numeric)
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH stored AS (
    SELECT b.customer_id, b.balance FROM public.customer_balance b WHERE b.tenant_id = public.app_current_tenant()
  ), sold AS (
    SELECT s.customer_id, sum(s.total) AS balance FROM public.sale s
     WHERE s.tenant_id = public.app_current_tenant() AND s.status = 'EMITIDA' AND s.condition = 'CREDITO'
     GROUP BY s.customer_id
  )
  SELECT coalesce(t.customer_id, v.customer_id), t.balance, v.balance
    FROM stored t FULL JOIN sold v ON v.customer_id = t.customer_id
   WHERE coalesce(t.balance, 0) <> coalesce(v.balance, 0)
   ORDER BY 1
$$;

GRANT EXECUTE ON FUNCTION customer_balance_drift() TO bba_app;

-- ---- isolation and grants --------------------------------------------------------------------------------------------------------

ALTER TABLE sale ENABLE ROW LEVEL SECURITY;
ALTER TABLE sale FORCE ROW LEVEL SECURITY;
CREATE POLICY sale_isolation ON sale
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE sale_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE sale_line FORCE ROW LEVEL SECURITY;
CREATE POLICY sale_line_isolation ON sale_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE customer_balance ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer_balance FORCE ROW LEVEL SECURITY;
CREATE POLICY customer_balance_isolation ON customer_balance
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE sale_fel_outbox ENABLE ROW LEVEL SECURITY;
ALTER TABLE sale_fel_outbox FORCE ROW LEVEL SECURITY;
CREATE POLICY sale_fel_outbox_isolation ON sale_fel_outbox
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-SAL-003 inserts a sale (status, FEL state and currency take their defaults) and its lines; the certifier's answers, the
-- rejection and UC-SAL-004 move its FEL state. Nothing deletes or updates a line; the balance is the definer trigger's; the
-- outbox rows are claimed, settled and, 90 days after done, purged by the worker.
GRANT SELECT ON sale TO bba_app;
GRANT INSERT (id, tenant_id, number, customer_id, receiver_nit, receiver_name, sale_date, due_date, stock_date, branch_id,
  cost_center_id, business_line_id, project_id, condition, bank_account_id, debit_account_id, vat_exempt, exemption_document,
  vat_rate_bp, subtotal, discount, total, base_total, vat_total, goods_base, services_base, line_count, notes, entry_id,
  cost_entry_id, created_at, created_by, updated_at, updated_by) ON sale TO bba_app;
GRANT UPDATE (status, fel_status, fel_uuid, fel_series, fel_number, fel_certified_at, fel_reject_code, fel_cancel_refusal_code,
  fel_cancelled_at, void_reason, void_requested_at, void_requested_by, voided_at, voided_by, updated_at, updated_by, version)
  ON sale TO bba_app;
GRANT SELECT ON sale_line TO bba_app;
GRANT INSERT (tenant_id, sale_id, line_no, product_id, product_kind, description, quantity, list_price, unit_price, discount, base,
  vat, cost) ON sale_line TO bba_app;
GRANT SELECT ON customer_balance TO bba_app;
GRANT SELECT, DELETE ON sale_fel_outbox TO bba_app;
GRANT INSERT (id, tenant_id, sale_id, action, attempts, next_attempt_at, claimed_until, created_at) ON sale_fel_outbox TO bba_app;
GRANT UPDATE (attempts, next_attempt_at, claimed_until, last_error, done_at) ON sale_fel_outbox TO bba_app;

-- Plans (db-reviewer 2026-11-25, EXPLAIN (ANALYZE, BUFFERS) as bba_app under forced RLS with the tenant bound, the four migrations
-- applied in a rolled-back transaction on the local database: 3 tenants of 10 000 sales each (11 months, about twice a year of 5 000;
-- 30 000 sales, 60 000 lines, 58 795 entries, 50 450 movements), 400 customers and 400 products per tenant, the busiest customer 534
-- sales; 90 open and 11 406 done outbox rows; warm. Loaded with triggers off and the five check triggers set ENABLE ALWAYS, so the
-- commit costs below are lower bounds; index-only scans show heap fetches (no VACUUM inside a transaction). Measured before the id
-- was added at the end of sale_customer_idx, sale_branch_idx and sale_fel_outbox_due_idx (INFO 2 of the review), which only removes
-- the incremental sorts noted below:
--   UC-SAL-001 default page: backward scan of sale_date_idx, limit 26, 0.056 ms, 30 buffers; offset 5 000 1.63 ms. saleDate asc 0.056;
--   number desc 0.077 and asc 0.064 (sale_number_key and an incremental sort); total 0.054 / 0.050 (total_idx); dueDate 0.058 / 0.050
--   (due_idx); two keys no index serves: total,-dueDate 0.097 ms and -dueDate,saleDate 0.108 ms (incremental sorts).
--   Customer filter 0.070 ms (the busiest, sale_customer_idx and an incremental sort), 0.058 ms (an average one); with sort total
--   0.34 ms, 532 buffers (534 rows, top-N heapsort). Branch filter 0.065 ms (branch_idx). felStatus=PENDIENTE 0.056 ms and with
--   ANULACION_PENDIENTE 0.053 ms (sale_fel_open_idx); CERTIFICADO 0.052 ms and a month 0.037 ms (date_idx); status=ANULADA 0.17 ms,
--   616 buffers (date_idx and a filter, 581 rows skipped); condition=CREDITO 0.042 ms. Generic plans (the driver's bound
--   parameters) are the same shape, 0.05 to 0.06 ms, the partial index still proven.
--   q (number, DTE number, name, NIT): 6.9 ms with no match, 7.2 to 7.9 ms with matches, a scan of the tenant's 10 000 rows and a
--   sort, about 0.7 ms per 1 000 rows (not indexable; revisit at about 85 000 rows of one tenant).
--   BR-PER-005 hold count: 0.040 ms (20 pending rows, index-only on sale_fel_open_idx), 0.017 ms for a month with 1; generic 0.031 ms.
--   UC-SAL-005 book: page of 50 0.060 ms, 55 buffers (sale_book_idx); page 10 0.28 ms; the whole month (902 rows) 0.28 ms; the
--   summary 0.30 ms, 913 buffers (902 rows, book_idx); the CSV's capped count 0.18 ms (index-only). Generic the same.
--   Customer balances: 25 ids 0.043 ms, 3 buffers (customer_balance_pkey); one 0.013 ms; the company total 0.068 ms (398 rows);
--   customer_balance_drift() of a tenant 2.2 ms. A sale by id FOR NO KEY UPDATE 0.043 ms; its lines 0.018 ms.
--   Outbox: the worker's claim of the due rows 1.34 ms for 21 claimed (sale_fel_outbox_open_uq, 30 open rows); in an outage (6 000
--   open, 5 950 due, 50 claimed) 2.40 ms custom and 1.63 ms generic (sale_fel_outbox_due_idx and an incremental sort, 376 buffers
--   including the guard and key triggers); the request's claim by sale and action 0.096 ms; release / unclaim / done 0.081 ms
--   (sale_fel_outbox_open_uq); the check's lookup 0.013 ms; the purge of 978 rows 1.15 ms (sale_fel_outbox_done_idx).
--   Stock: purchase void's moved-since check with 400 fully returned sales (800 movements) after the purchase 1.48 ms, 4 815 buffers
--   (false), the worst case with a live sale last 1.25 ms (true), an opening or a transfer after it blocks; the counts are
--   stock_movement_sale_idx. saleReturn's exits 0.030 ms; the trigger's pairing reads 0.031 and 0.027 ms; its last-movement read
--   0.021 ms.
--   Commit-time checks (lower bounds, journal and stock triggers off): per call sale_lines_agree 0.049 ms, sale_entry_agrees 0.059,
--   sale_stock_agrees 0.104, sale_outbox_agrees 0.018; an issue costs 0.60 ms for a 2-line sale and 12.3 ms for a 50-line one (each
--   line and movement reruns the sale's check), a certification 0.20 ms, a rejection or void's reversal 0.52 ms and 12.7 ms.
--   Rounding: round(n*10000/d) against the exact half-up integer formula, no mismatch in 3 000 000 samples (net up to 1e12, odd and
--   even divisors, rate 1200 half of them) nor in 3 000 000 line amounts.
