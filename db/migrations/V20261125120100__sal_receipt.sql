-- Customer receipts (cobros) and their applications to the sales they collect; the customer's stored balance follows them; a sale
-- with a posted receipt cannot be voided. Owning module: sales. Implements: UC-SAL-006..010, and the 7b-2 changes of
-- UC-SAL-001/002/004 and UC-CLI-008; BR-SAL-009 (a sale with a posted receipt is not voided), BR-SAL-017 (what a receipt collects,
-- the amounts held), BR-SAL-018 (where it is received), BR-SAL-019 (the posting), BR-SAL-020 (the void), BR-SAL-021 (the aging's
-- index), BR-CLI-005 (C-005), BR-TRE-008 (a receipt into a bank account counts as one of its movements), BR-JRN-014, BR-JRN-016
-- (the proof of the copied credit lines; the exemption it proves is V20261125120200__jrn_receipt_line_exemption, applied after
-- this migration), BR-NUM-002 (`REC-YYYY-NNNNNN`).
--
-- The database keeps the invariants for every writer, the owner role included (TC-SAL-009-18 breaks each one):
-- - receipt_guard: a receipt is inserted CONTABILIZADO at version 1 with its entry; the only change is CONTABILIZADO to ANULADO
--   (the void's columns and the standard ones, the version one higher); every other column is frozen; ANULADO is terminal; no
--   delete. The table checks keep the bank account and the reference as the form says, and the void's columns as the status says.
-- - receipt_insert_check: at the insert, a cash receipt debits the account the CASH role names then, and a bank form the ledger
--   account of its bank account, active and in GTQ (BR-SAL-018). On insert only: a role may name another account later.
-- - receipt_application_guard: an application is never updated or deleted (no grant either).
-- - receipt_check (deferred, at commit, on the receipt and on its applications): the applications and the amount agree, each of
--   the receipt's customer, CREDITO and dated on or before the receipt (receipt_applications_agree); what a sale's posted receipts
--   apply stays within its total and the sale is a live certified one (sale_receipts_hold, run for each application inserted,
--   locking the sale); and the receipt and its entry agree, with the bank account's mark (receipt_entry_agrees).
-- - journal_entry_receipt_tg (deferred, on journal_entry, WHEN document_type = 'RECEIPT'): an entry of a receipt is that receipt's
--   entry and agrees with it, its credit lines copying line 1 of the entries of the sales collected (BR-JRN-016), so the entry
--   cannot be voided from the journal alone (BR-JRN-014), and the ledger guard's exemption of those lines (migration
--   V20261125120200__jrn_receipt_line_exemption, after this one) is proven here. The ninth trigger on a lower module's table that
--   names an upper module's table (db/CLAUDE.md, "BBA addition").
-- - sale_guard (V20261125100300) replaced: a sale goes from CERTIFICADO to ANULACION_PENDIENTE, or becomes ANULADA, only while no
--   posted receipt applies to it (BR-SAL-009). Its previous text is kept but for that one added test.
-- - customer_balance_write() (SECURITY DEFINER, V20261125100300) replaced to follow the receipts too: - amount when a receipt is
--   inserted, + amount when it becomes ANULADO (receipt_balance_tg), by delta under the customer's row lock that every writer takes
--   first; no new definer function. customer_balance_drift() replaced: the live credit sales less the posted receipts.
--
-- Lock order of every writer (UseCase-SAL.md, "The receipts", "Lock order"). Record: the sales named FOR NO KEY UPDATE in id order,
-- the customer (FOR NO KEY UPDATE), the bank account (markUsed or FOR SHARE), the REC counter, the posting (accounts, values,
-- period, IN counter), the inserts. Void: the receipt, its sales in id order, the customer, the void of the entry. A sale's void
-- reads its receipts under the sale's lock, which every receipt writer takes first. The commit-time hold check locks each sale
-- again (FOR NO KEY UPDATE), so two writers that skip the application cannot both pass it unseen (the stance of
-- supplier_invoice_payments_hold); every application writer already holds it. The check locks them in the order the applications
-- were inserted, not in id order: a data fix that writes applications by hand locks the sales in id order first.
--
-- Standard columns: receipt. Not on receipt_application (written once with its receipt, which carries the version and who changed
-- it).

-- ---- receipt ---------------------------------------------------------------------------------------------------------------------

CREATE TABLE receipt (
  id                 uuid        PRIMARY KEY,
  tenant_id          uuid        NOT NULL REFERENCES tenant (id),
  number             text        COLLATE "C" NOT NULL CONSTRAINT receipt_number_ck CHECK (number ~ '^REC-[0-9]{4}-[0-9]{6,7}$'),
  customer_id        uuid        NOT NULL,
  receipt_date       date        NOT NULL CONSTRAINT receipt_date_ck CHECK (receipt_date >= DATE '2026-01-01'),
  -- BR-SAL-018: cash into the CASH role's account, or a bank form into one of the company's bank accounts.
  form               text        NOT NULL CONSTRAINT receipt_form_ck CHECK (form IN ('EFECTIVO', 'TRANSFERENCIA', 'DEPOSITO', 'CHEQUE')),
  bank_account_id    uuid,
  -- BR-SAL-019: the account the entry debits, read at recording: the CASH role's account or the bank account's ledger account.
  debit_account_id   uuid        NOT NULL,
  -- The bank's reference, the deposit slip's number or the customer's cheque number, trimmed; optional for cash.
  reference          text        CONSTRAINT receipt_reference_ck CHECK (reference ~ '^[A-Za-z0-9/ -]{1,40}$' AND btrim(reference) = reference),
  currency           text        NOT NULL DEFAULT 'GTQ' CONSTRAINT receipt_currency_ck CHECK (currency = 'GTQ'),
  -- Cents: the entry's debit is the amount, and a journal line is at most Q10,000,000,000.00 (BR-JRN-012).
  amount             bigint      NOT NULL CONSTRAINT receipt_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  application_count  smallint    NOT NULL CONSTRAINT receipt_application_count_ck CHECK (application_count BETWEEN 1 AND 50),
  notes              text        CONSTRAINT receipt_notes_ck CHECK (char_length(notes) BETWEEN 1 AND 500),
  status             text        NOT NULL DEFAULT 'CONTABILIZADO' CONSTRAINT receipt_status_ck CHECK (status IN ('CONTABILIZADO', 'ANULADO')),
  entry_id           uuid        NOT NULL,
  void_reason        text        CONSTRAINT receipt_void_reason_ck
                                   CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500),
  voided_at          timestamptz,
  voided_by          uuid,
  created_at         timestamptz NOT NULL DEFAULT now(),
  created_by         uuid        NOT NULL,
  updated_at         timestamptz NOT NULL DEFAULT now(),
  updated_by         uuid,
  version            bigint      NOT NULL DEFAULT 1,
  -- BR-NUM-002: the number's year is the receipt date's.
  CONSTRAINT receipt_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM receipt_date)::integer),
  -- BR-SAL-018: a bank form names its bank account and its reference; cash names no bank account.
  CONSTRAINT receipt_form_bank_ck CHECK ((form <> 'EFECTIVO') = (bank_account_id IS NOT NULL)),
  CONSTRAINT receipt_form_reference_ck CHECK (form = 'EFECTIVO' OR reference IS NOT NULL),
  CONSTRAINT receipt_void_ck CHECK (
    (status = 'ANULADO') = (void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)
    AND (status = 'ANULADO' OR (void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL))),
  CONSTRAINT receipt_tenant_id_uq UNIQUE (tenant_id, id),
  -- The number sort of UC-SAL-007, and BR-NUM-002's uniqueness.
  CONSTRAINT receipt_number_key UNIQUE (tenant_id, number),
  -- One receipt per entry (ADR-0016); also the entry's foreign key.
  CONSTRAINT receipt_entry_key UNIQUE (tenant_id, entry_id),
  CONSTRAINT receipt_customer_fk FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id),
  CONSTRAINT receipt_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT receipt_debit_account_fk FOREIGN KEY (tenant_id, debit_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT receipt_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- UC-SAL-007's default sort (receipt date, number, id, descending) and its date range.
CREATE INDEX receipt_date_idx ON receipt (tenant_id, receipt_date, number, id);
-- The amount sort of UC-SAL-007, the id as its tie break.
CREATE INDEX receipt_amount_idx ON receipt (tenant_id, amount, id);
-- The customer filter of UC-SAL-007 (the customer page's latest receipts, UC-CLI-002), and the customer's foreign key.
CREATE INDEX receipt_customer_idx ON receipt (tenant_id, customer_id, receipt_date, number, id);
-- The bank account filter of UC-SAL-007, and the bank account's foreign key.
CREATE INDEX receipt_bank_account_idx ON receipt (tenant_id, bank_account_id, receipt_date, number, id)
  WHERE bank_account_id IS NOT NULL;
-- The debit account's foreign key.
CREATE INDEX receipt_debit_account_idx ON receipt (tenant_id, debit_account_id);

-- ---- receipt_application ---------------------------------------------------------------------------------------------------------

CREATE TABLE receipt_application (
  tenant_id   uuid     NOT NULL REFERENCES tenant (id),
  receipt_id  uuid     NOT NULL,
  line_no     smallint NOT NULL CONSTRAINT receipt_application_line_no_ck CHECK (line_no BETWEEN 1 AND 50),
  sale_id     uuid     NOT NULL,
  -- Cents: the part of the receipt applied to the sale (BR-SAL-017).
  amount      bigint   NOT NULL CONSTRAINT receipt_application_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  -- A receipt's applications in order (UC-SAL-008), the deferred checks, and the receipt foreign key's index.
  PRIMARY KEY (tenant_id, receipt_id, line_no),
  -- A sale once per receipt (BR-SAL-017).
  CONSTRAINT receipt_application_sale_uq UNIQUE (tenant_id, receipt_id, sale_id),
  CONSTRAINT receipt_application_receipt_fk FOREIGN KEY (tenant_id, receipt_id) REFERENCES receipt (tenant_id, id),
  CONSTRAINT receipt_application_sale_fk FOREIGN KEY (tenant_id, sale_id) REFERENCES sale (tenant_id, id)
);

-- A sale's balance and receipts (UC-SAL-001, UC-SAL-002, UC-SAL-006, UC-SAL-008, the checks of the record, of a sale's void and
-- of the commit-time hold), and the sale foreign key's index.
CREATE INDEX receipt_application_sale_idx ON receipt_application (tenant_id, sale_id) INCLUDE (receipt_id, amount);

-- ---- on sale: the aging's read ---------------------------------------------------------------------------------------------------

-- UC-SAL-001's `open` with `customerId` and `sort=dueDate` (the receipt page's read of a customer's open sales, UC-SAL-009): the
-- one query it serves, 0.24 ms against 0.83 ms without it for the busiest customer (db-reviewer 2026-11-25). The aging (UC-SAL-006)
-- plans the same with or without it.
CREATE INDEX sale_credit_customer_idx ON sale (tenant_id, customer_id, due_date, id) WHERE condition = 'CREDITO';

-- ---- the receipt's own guards ----------------------------------------------------------------------------------------------------

-- BR-SAL-020, for the owner too: inserted CONTABILIZADO at version 1; the only change is the void, which changes only its own
-- columns and the update trace, the version one higher.
CREATE FUNCTION receipt_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'CONTABILIZADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'receipt %: a receipt is inserted CONTABILIZADO at version 1 (BR-SAL-020)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO') THEN
    RAISE EXCEPTION 'receipt %: % to % is not a change of BR-SAL-020', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'receipt %: a void changes only its own columns (BR-SAL-020)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'receipt %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER receipt_guard_tg BEFORE INSERT OR UPDATE ON receipt FOR EACH ROW EXECUTE FUNCTION receipt_guard();
CREATE TRIGGER receipt_no_delete_tg BEFORE DELETE ON receipt FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER receipt_no_truncate_tg BEFORE TRUNCATE ON receipt FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- BR-SAL-018, BR-SAL-019, at the insert only: a cash receipt debits the account the CASH role names now; a bank form debits its
-- bank account's ledger account, the bank account active and in GTQ.
CREATE FUNCTION receipt_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.form = 'EFECTIVO' THEN
    IF NOT EXISTS (SELECT 1 FROM public.system_account s
                    WHERE s.tenant_id = NEW.tenant_id AND s.role = 'CASH' AND s.account_id = NEW.debit_account_id) THEN
      RAISE EXCEPTION 'receipt %: a cash receipt debits the account the CASH role names (BR-SAL-018)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NOT EXISTS (SELECT 1 FROM public.bank_account b
                     WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.ledger_account_id = NEW.debit_account_id
                       AND b.active AND b.currency = 'GTQ') THEN
    RAISE EXCEPTION 'receipt %: a bank receipt debits the ledger account of its active bank account in GTQ (BR-SAL-018)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER receipt_insert_check_tg BEFORE INSERT ON receipt FOR EACH ROW EXECUTE FUNCTION receipt_insert_check();

-- Applications are written once with their receipt, for the owner too.
CREATE FUNCTION receipt_application_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'receipt_application: an application is written once with its receipt, never changed or removed'
    USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER receipt_application_guard_tg BEFORE UPDATE OR DELETE ON receipt_application
  FOR EACH ROW EXECUTE FUNCTION receipt_application_guard();
CREATE TRIGGER receipt_application_no_truncate_tg BEFORE TRUNCATE ON receipt_application
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the checks at commit --------------------------------------------------------------------------------------------------------

-- The applications and the amount (BR-SAL-017): 1 to 50 applications numbered 1 to application_count, the amount their sum, each
-- application's sale of the receipt's customer, on credit, and dated on or before the receipt date.
CREATE FUNCTION receipt_applications_agree(p_tenant uuid, p_receipt uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
  a  record;
BEGIN
  SELECT * INTO r FROM public.receipt WHERE tenant_id = p_tenant AND id = p_receipt;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'receipt_application: its receipt % does not exist', p_receipt USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, max(x.line_no) AS hi, sum(x.amount) AS amount,
         bool_and(s.customer_id = r.customer_id AND s.condition = 'CREDITO' AND s.sale_date <= r.receipt_date) AS theirs
    INTO a
    FROM public.receipt_application x
    JOIN public.sale s ON s.tenant_id = x.tenant_id AND s.id = x.sale_id
   WHERE x.tenant_id = p_tenant AND x.receipt_id = p_receipt;
  IF a.n <> r.application_count OR a.hi IS DISTINCT FROM r.application_count::integer THEN
    RAISE EXCEPTION 'receipt %: % applications, numbered up to %, but application_count is % (BR-SAL-017)', r.number, a.n, a.hi,
      r.application_count USING ERRCODE = 'check_violation';
  END IF;
  IF a.amount IS DISTINCT FROM r.amount::numeric THEN
    RAISE EXCEPTION 'receipt %: its amount is not its applications'' sum (BR-SAL-017)', r.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT a.theirs THEN
    RAISE EXCEPTION 'receipt %: each application collects a credit sale of its customer dated on or before it (BR-SAL-017)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- BR-SAL-017, BR-SAL-011: what a sale's posted receipts apply is at most its total, and only a live certified sale takes them. The
-- sale's row is locked first, as every receipt writer and a sale's void lock it.
CREATE FUNCTION sale_receipts_hold(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s     record;
  held  numeric;
BEGIN
  SELECT number, status, fel_status, total INTO s FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale FOR NO KEY UPDATE;
  SELECT coalesce(sum(x.amount), 0) INTO held
    FROM public.receipt_application x
    JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
   WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO';
  IF held > 0 AND (s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO') THEN
    RAISE EXCEPTION 'sale %: a % / % sale has a posted receipt (BR-SAL-011, BR-SAL-017)', s.number, s.status, s.fel_status
      USING ERRCODE = 'check_violation';
  END IF;
  IF held > s.total THEN
    RAISE EXCEPTION 'sale %: its posted receipts apply % of a total of % (BR-SAL-017)', s.number, held, s.total
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The receipt and its entry (ADR-0016, BR-JRN-014, BR-JRN-016, BR-SAL-019, BR-TRE-008): a posted receipt names a POSTED entry and a
-- voided one a VOIDED entry, its own (SALES, IN, RECEIPT, MAIN), dated the receipt date, of its amount, its reference the receipt's
-- number, of application_count + 1 lines: line 1 the debit of the amount on debit_account_id with no dimension, and line n + 1 the
-- credit of application n's amount on the account and the four dimension values of line 1 of the entry of the sale it collects
-- (that sale's debit, on its debit_account_id, BR-SAL-014). A bank receipt's bank account has movements and still names the account
-- it debited.
CREATE FUNCTION receipt_entry_agrees(p_tenant uuid, p_receipt uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
BEGIN
  SELECT * INTO r FROM public.receipt WHERE tenant_id = p_tenant AND id = p_receipt;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'receipt %: an entry of a receipt needs its receipt (BR-JRN-014)', p_receipt USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = r.tenant_id AND e.id = r.entry_id AND e.origin = 'SALES' AND e.type = 'IN'
          AND e.document_type = 'RECEIPT' AND e.document_id = r.id AND e.document_purpose = 'MAIN'
          AND e.entry_date = r.receipt_date AND e.total = r.amount AND e.reference = r.number
          AND e.line_count = r.application_count + 1
          AND e.status = CASE r.status WHEN 'CONTABILIZADO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'receipt %: its entry must be its own, of its date and amount, posted while it is posted and voided once it is annulled (BR-JRN-014, BR-SAL-019)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id)
       <> r.application_count + 1
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id
          AND NOT (
            (l.line_no = 1 AND l.debit = r.amount AND l.credit = 0 AND l.account_id = r.debit_account_id
             AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR EXISTS (
              SELECT 1 FROM public.receipt_application x
                JOIN public.sale s ON s.tenant_id = x.tenant_id AND s.id = x.sale_id
                JOIN public.journal_entry_line sl ON sl.tenant_id = s.tenant_id AND sl.entry_id = s.entry_id AND sl.line_no = 1
               WHERE x.tenant_id = r.tenant_id AND x.receipt_id = r.id AND x.line_no = l.line_no - 1
                 AND l.credit = x.amount AND l.debit = 0 AND sl.debit >= x.amount AND sl.account_id = s.debit_account_id
                 AND sl.account_id = l.account_id
                 AND sl.branch_id IS NOT DISTINCT FROM l.branch_id AND sl.cost_center_id IS NOT DISTINCT FROM l.cost_center_id
                 AND sl.business_line_id IS NOT DISTINCT FROM l.business_line_id
                 AND sl.project_id IS NOT DISTINCT FROM l.project_id))) THEN
    RAISE EXCEPTION 'receipt %: its entry debits the amount on its account first, and each credit copies the debit line of the entry of the sale it collects (BR-JRN-016, BR-SAL-019)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  IF r.bank_account_id IS NOT NULL AND NOT EXISTS (
       SELECT 1 FROM public.bank_account b
        WHERE b.tenant_id = r.tenant_id AND b.id = r.bank_account_id AND b.has_movements
          AND b.ledger_account_id = r.debit_account_id) THEN
    RAISE EXCEPTION 'receipt %: its bank account is marked as having movements and still names the account it debited (BR-TRE-008)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- Each event is checked at commit against the rows as they stand then. An application's insert checks its receipt's applications
-- and its sale's holds; a receipt's insert or void checks its applications and its entry. A void only frees what was applied, so
-- it locks no sale.
CREATE FUNCTION receipt_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_TABLE_NAME = 'receipt_application' THEN
    PERFORM public.receipt_applications_agree(NEW.tenant_id, NEW.receipt_id);
    PERFORM public.sale_receipts_hold(NEW.tenant_id, NEW.sale_id);
    RETURN NULL;
  END IF;
  PERFORM public.receipt_applications_agree(NEW.tenant_id, NEW.id);
  PERFORM public.receipt_entry_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER receipt_check_tg
  AFTER INSERT OR UPDATE ON receipt DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION receipt_check();
CREATE CONSTRAINT TRIGGER receipt_application_check_tg
  AFTER INSERT ON receipt_application DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION receipt_check();

-- The journal's side: an entry naming a receipt is that receipt's entry, and agrees with it whenever it is inserted or changes
-- state (a void of the entry alone is refused at commit, BR-JRN-014; a receipt entry whose credit lines are not its sales' debit
-- lines is refused, BR-JRN-016).
CREATE FUNCTION journal_entry_receipt_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.receipt r
                  WHERE r.tenant_id = NEW.tenant_id AND r.id = NEW.document_id AND r.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a receipt is that receipt''s entry (BR-JRN-014, BR-JRN-016)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.receipt_entry_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_receipt_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'RECEIPT') EXECUTE FUNCTION journal_entry_receipt_check();

-- Called by the trigger functions above, which run as the application role.
GRANT EXECUTE ON FUNCTION receipt_applications_agree(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION sale_receipts_hold(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION receipt_entry_agrees(uuid, uuid) TO bba_app;

-- ---- the sale's status guard: no void while a posted receipt applies (BR-SAL-009) -----------------------------------------------

-- V20261125100300's definition with one test added: a sale goes from CERTIFICADO to ANULACION_PENDIENTE, or becomes ANULADA, only
-- while no CONTABILIZADO receipt applies to it. Read under the sale's row lock, which the UPDATE holds and every receipt writer
-- takes first, so a receipt and a void of one sale serialise. Replaced with CREATE OR REPLACE, which keeps its trigger
-- (db/CLAUDE.md, "Migrations").
CREATE OR REPLACE FUNCTION sale_guard() RETURNS trigger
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
  -- BR-SAL-009 (7b-2): no void, asked or done, while a posted receipt applies to the sale.
  IF (NEW.fel_status = 'ANULACION_PENDIENTE' OR NEW.status = 'ANULADA')
     AND EXISTS (SELECT 1 FROM public.receipt_application x
                   JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
                  WHERE x.tenant_id = OLD.tenant_id AND x.sale_id = OLD.id AND r.status = 'CONTABILIZADO') THEN
    RAISE EXCEPTION 'sale %: a sale with a posted receipt is not voided; its receipts are voided first (BR-SAL-009)', OLD.number
      USING ERRCODE = 'check_violation';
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

-- ---- the customer's balance (C-005) ----------------------------------------------------------------------------------------------

-- V20261125100300's definition with the receipts' branch: on receipt, - amount when it is inserted (it is always CONTABILIZADO)
-- and + amount when it becomes ANULADO; the sales' branch unchanged. SECURITY DEFINER and the search path are restated, since
-- CREATE OR REPLACE replaces the whole definition; the owner and the revoked PUBLIC grant are kept (and revoked again).
CREATE OR REPLACE FUNCTION customer_balance_write() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n      bigint;
  delta  bigint;
BEGIN
  IF TG_TABLE_NAME = 'receipt' THEN
    IF TG_OP = 'INSERT' THEN
      delta := -NEW.amount;
    ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO' THEN
      delta := NEW.amount;
    ELSE
      RETURN NULL;
    END IF;
    UPDATE public.customer_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id AND customer_id = NEW.customer_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'customer_balance: no balance for the customer of a receipt' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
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

CREATE TRIGGER receipt_balance_tg AFTER INSERT OR UPDATE OF status ON receipt FOR EACH ROW EXECUTE FUNCTION customer_balance_write();

-- Drift check of C-005, replaced (same result columns): the customers of the bound tenant whose stored balance differs from their
-- live credit sales' totals less their posted receipts' amounts, either way. Empty when all is well. Read only.
CREATE OR REPLACE FUNCTION customer_balance_drift()
RETURNS TABLE (customer_id uuid, stored_balance bigint, sold_balance numeric)
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH stored AS (
    SELECT b.customer_id, b.balance FROM public.customer_balance b WHERE b.tenant_id = public.app_current_tenant()
  ), sold AS (
    SELECT x.customer_id, sum(x.amount) AS balance FROM (
      SELECT s.customer_id, s.total AS amount FROM public.sale s
       WHERE s.tenant_id = public.app_current_tenant() AND s.status = 'EMITIDA' AND s.condition = 'CREDITO'
      UNION ALL
      SELECT r.customer_id, -r.amount FROM public.receipt r
       WHERE r.tenant_id = public.app_current_tenant() AND r.status = 'CONTABILIZADO'
    ) x
    GROUP BY x.customer_id
  )
  SELECT coalesce(t.customer_id, v.customer_id), t.balance, v.balance
    FROM stored t FULL JOIN sold v ON v.customer_id = t.customer_id
   WHERE coalesce(t.balance, 0) <> coalesce(v.balance, 0)
   ORDER BY 1
$$;

-- ---- isolation and grants --------------------------------------------------------------------------------------------------------

ALTER TABLE receipt ENABLE ROW LEVEL SECURITY;
ALTER TABLE receipt FORCE ROW LEVEL SECURITY;
CREATE POLICY receipt_isolation ON receipt
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE receipt_application ENABLE ROW LEVEL SECURITY;
ALTER TABLE receipt_application FORCE ROW LEVEL SECURITY;
CREATE POLICY receipt_application_isolation ON receipt_application
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-SAL-009 inserts a receipt (status and currency take their defaults) and its applications; UC-SAL-010 voids it. Nothing
-- deletes a receipt or updates or deletes an application; the balance is the definer trigger's.
GRANT SELECT ON receipt TO bba_app;
GRANT INSERT (id, tenant_id, number, customer_id, receipt_date, form, bank_account_id, debit_account_id, reference, amount,
  application_count, notes, entry_id, created_at, created_by, updated_at, updated_by) ON receipt TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON receipt TO bba_app;
GRANT SELECT ON receipt_application TO bba_app;
GRANT INSERT (tenant_id, receipt_id, line_no, sale_id, amount) ON receipt_application TO bba_app;

-- Plans (db-reviewer 2026-11-25, EXPLAIN (ANALYZE, BUFFERS) as bba_app under forced RLS with the tenant bound, the three migrations
-- applied in a rolled-back transaction on the local database: 3 tenants of 10 000 sales each (about 70% credit; 6 537 live credit
-- sales, 3 477 open), 400 customers per tenant, the busiest 368 sales; about 5 900 receipts per tenant (4.7% voided) with 11 300
-- applications (1 to 3 per receipt); warm, lists of 50 (LIMIT 51). Loaded in replica mode, so foreign keys and the ledger, stock
-- and sale-check triggers were off: the commit costs below are lower bounds. Only the receipt and application checks, the receipt
-- balance trigger, sale_guard, journal_entry_receipt_tg and the ledger line guard were enabled for them. No VACUUM inside a
-- transaction, so index-only scans show heap fetches. Run-to-run noise in buffers (aging 1 128 to 2 171, drift 762 to 1 711)
-- comes from dead tuples left by the rolled-back loads; this is the final run. Measured before the id was added at the end of
-- receipt_customer_idx and receipt_bank_account_idx (W1 of the review), which only removes the sorts of their default-sort pages.
--   UC-SAL-007 default page: backward scan of receipt_date_idx, 0.035 ms, 20 buffers; offset 5 000 2.7 ms, 182 buffers (bitmap
--   scan and a sort of 5 880 rows); receiptDate asc 0.032; number desc 0.048 and asc 0.072 (receipt_number_key and a sort);
--   amount desc / asc 0.029 / 0.028 (receipt_amount_idx); amount desc, receiptDate desc 0.052 (incremental sort). Customer filter
--   0.046 ms (the busiest, receipt_customer_idx), 0.025 ms (an average one); with sort amount 0.084 ms, 114 buffers (top-N heapsort).
--   Bank account filter 0.044 ms (receipt_bank_account_idx); status ANULADO 0.14 ms, 645 buffers (date_idx and a filter, 5% of rows);
--   CONTABILIZADO 0.026; form CHEQUE 0.092 ms, 136 buffers; two forms 0.039; a month 0.029; from only 0.030; customer + ANULADO 0.043.
--   q (number, reference) 1.5 ms with or without a match, 182 buffers (not indexable, about 0.3 ms per 1 000 rows; revisit at about
--   50 000 receipts of one tenant). Generic plans (bound parameters) the same shapes: default 0.051 ms, customer 0.067 ms.
--   UC-SAL-008: the receipt by id 0.011 ms; its applications 0.012; the sales of 3 applications 0.019; collected for 3 sales 0.031 ms
--   (receipt_application_sale_idx index-only and receipt_tenant_id_uq), 41 buffers.
--   Record: the sales locked FOR NO KEY UPDATE in id order 0.027 ms (3) and 0.105 ms (50), 214 buffers; collected for 50 sales
--   0.156 ms, 424 buffers (generic 0.22); Postings.lines of one sale entry 0.010 ms (once per application, up to 50). Void: the
--   receipt FOR NO KEY UPDATE 0.017 ms; the sale void's E6 read (collected for one sale) 0.025 ms.
--   UC-SAL-001 with open (3 477 of 6 537 live credit sales open): alone, default sort 0.50 ms, 1 346 buffers (sale_date_idx
--   backward, the receipts' sum per row; generic 0.58); offset 1 000 6.8 ms, 22 251 buffers; sort dueDate 0.48, total 0.36;
--   with customerId and sort dueDate 0.24 ms, 646 buffers, the busiest (sale_credit_customer_idx; generic 0.28; 0.83 ms without
--   the index), 0.094 ms an average one (140 buffers); with customerId and the default sort 0.87 ms, 2 311 buffers
--   (sale_credit_customer_idx and a top-N sort; 0.18 ms through sale_customer_idx without it); open=false 0.27 ms. The per-page
--   balance read (50 ids) is collected, 0.156 ms. UC-SAL-002: the receipts of a sale 0.025 ms (3 receipts), 0.014 ms (none), 15
--   and 3 buffers.
--   UC-SAL-006 (6 537 live credit sales, 11 300 applications of the tenant): at today the page 8.9 to 9.3 ms (sort total or name,
--   1 197 buffers) and the totals 8.7 ms, 1 128 buffers, so about 18 ms a request; the CSV 9.2 ms; at 2026-06-30 6.3 ms and 5.8 ms;
--   one customer (the busiest) 0.60 / 0.50 ms today and 0.34 / 0.31 ms in the past; generic plans 8.8 ms and 0.62 ms; the same with
--   or without sale_credit_customer_idx. About 1.3 ms per 1 000 live credit sales: the 12 ms of rule 3 is reached at about 9 000
--   (revisit then). The aging at today equals the sum of customer_balance (6 140 743 377 cents, both).
--   sale_guard's added EXISTS: 0.023 ms, 7 buffers (a sale with 3 receipts), 0.015 ms, 3 buffers (none); the void request's UPDATE
--   of a sale 0.9 ms with the guard, and refused for a sale with a posted receipt. customer_balance_drift() of a tenant 2.0 ms,
--   762 buffers (empty after the record and void runs).
--   Commit-time checks (SET CONSTRAINTS ALL IMMEDIATE after the inserts, warm; the first call of a session costs 2.1 ms from plan
--   caching): a receipt of 1 application 0.63 ms, of 3 applications 0.54 ms, of 50 applications 5.5 to 5.9 ms (each application's
--   insert reruns the receipt's check, 0.12 ms, and the sale's hold, 0.07 ms); per call receipt_entry_agrees 0.37 ms for 50
--   applications. Their inserts: the entry 0.22 ms, its lines through the ledger line guard 0.41 / 0.42 / 0.73 ms (2, 4 and 51
--   lines), the receipt 0.2 ms, the applications 0.12 / 0.12 / 0.30 ms. A void: the entry and receipt UPDATEs 0.21 to 0.31 ms each
--   and the checks 0.35 / 0.33 / 0.75 to 0.81 ms (1, 3, 50 applications).
