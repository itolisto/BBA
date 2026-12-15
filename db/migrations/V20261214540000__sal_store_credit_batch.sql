-- The monthly store-credit batch to RR.HH. and its return (V270 build, track T-AR, slice A2). Owning module: sales.
-- Implements: BR-SAL-047 (holds: the reconciliation of a held invoice), BR-SAL-048 (the batch), BR-TRE-018 (a batch claims its
--   reference once; its receipts claim nothing); UC-SAL-050..059 (list: backend/usecase/UseCase-SAL.md, "V270 slice A2").
--
-- New tables (all sales', tenant and RLS, no delete or truncate but where said):
--   store_credit_batch       one row per month emitted: EMITIDA at emission, APLICADA once RR.HH.'s return is applied. At most one
--                            EMITIDA at a time (store_credit_batch_open_uq), each month after every earlier one (the guard), never
--                            empty, and the person who applies is not the person who emitted (store_credit_batch_segregation_ck:
--                            R-36, in the database, ADMIN included). The reference, pay date, bank account and received amount of
--                            the application are set together with APLICADA and frozen. The sent totals (total, line_count,
--                            associate_count) are proved against the lines at commit (store_credit_batch_check).
--   store_credit_batch_line  the snapshot sent: one row per scheduled instalment still unpaid at the month. Inserted only with its
--                            batch (while it is EMITIDA at version 1), never changed or deleted. It refuses a sale that is not a live
--                            credit sale of its plan's customer, or that slice 20f's payroll recovery holds (a 20f plan or a live
--                            deduction): until slice A3 removes 20f, one sale is recovered by one path (BR-SAL-048).
--   store_credit_return_row  RR.HH.'s return as loaded: one row per associate, Abarrotes and Souvenirs, each at most what was sent.
--                            Replaced whole while the batch is EMITIDA (the application deletes and inserts: this is the one table
--                            here that grants DELETE); frozen once APLICADA.
--   store_credit_application what each batch line was paid by which receipt (the receipts the application writes, one per associate).
--                            Written only in the transaction that sets APLICADA, whose deferred agreement (store_credit_batch_check)
--                            proves: the applications total `received`, each line is paid at most its amount, each associate's
--                            applications per group equal the return row, and each receipt's applications per sale equal its
--                            receipt_application rows. A voided receipt's rows stay as history; what is due reads the live ones.
--   sale_store_credit_reconciliation  UC-SAL-057: who lifted the hold of an invoice, why, with what. Insert-only; the latest row of a
--                            sale counts. `fingerprint` is the text of the sale's outside movements when it was made, so a later
--                            outside movement differs from it and holds the invoice again (BR-SAL-047).
-- Changed: receipt gains store_credit_batch_id (the receipts of a batch point at it; they claim no bank reference of their own).
--
-- NOT restated here: bank_reference_document_kind_ck already admits STORE_CREDIT_BATCH / TRANSFERENCIA (the registration migration
--   V20261214000000__reg_v270_codes, T-AR's registered code, user decision "T-AR batch reference"); the approval objects; every
--   function and trigger of slice 20f (sale_payroll_*, payroll_receivable_copy): slice A3 removes them. The line guard only READS
--   sale_payroll_plan and sale_payroll_deduction.
--
-- Standard columns: store_credit_batch has all of them. The lines, return rows, applications and reconciliations are rows written with
--   or under their batch or sale (no version): created_at and created_by trace them; the return rows carry created_* of their load.
--
-- Lock order (backend/CLAUDE.md): emission, the batch's insert, then the sales FOR SHARE in id order (the guard reads them); apply,
--   the batch FOR NO KEY UPDATE, the bank account, then each associate's receipt in customer-code order.

-- ---- store_credit_batch ----------------------------------------------------------------------------------------------------------------

CREATE TABLE store_credit_batch (
  id               uuid        PRIMARY KEY,
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  month            date        NOT NULL CONSTRAINT store_credit_batch_month_ck
                                 CHECK (month >= DATE '2026-01-01' AND extract(day FROM month) = 1),
  status           text        NOT NULL DEFAULT 'EMITIDA' CONSTRAINT store_credit_batch_status_ck CHECK (status IN ('EMITIDA', 'APLICADA')),
  -- Cents and counts of what was sent; proved against the lines at commit.
  total            bigint      NOT NULL CONSTRAINT store_credit_batch_total_ck CHECK (total BETWEEN 1 AND 50000000000000),
  line_count       integer     NOT NULL CONSTRAINT store_credit_batch_line_count_ck CHECK (line_count BETWEEN 1 AND 100000),
  associate_count  integer     NOT NULL CONSTRAINT store_credit_batch_associate_count_ck CHECK (associate_count BETWEEN 1 AND 100000),
  emitted_by       uuid        NOT NULL,
  emitted_at       timestamptz NOT NULL,
  -- The application (UC-SAL-056), set together with APLICADA.
  reference        text        CONSTRAINT store_credit_batch_reference_ck CHECK (reference ~ '^[A-Za-z0-9/ -]{1,40}$' AND btrim(reference) = reference),
  pay_date         date        CONSTRAINT store_credit_batch_pay_date_ck CHECK (pay_date >= DATE '2026-01-01'),
  bank_account_id  uuid,
  received         bigint      CONSTRAINT store_credit_batch_received_ck CHECK (received BETWEEN 1 AND 50000000000000),
  applied_by       uuid,
  applied_at       timestamptz,
  created_at       timestamptz NOT NULL DEFAULT now(),
  created_by       uuid        NOT NULL,
  updated_at       timestamptz NOT NULL DEFAULT now(),
  updated_by       uuid,
  version          bigint      NOT NULL DEFAULT 1,
  CONSTRAINT store_credit_batch_applied_ck CHECK (
    (status = 'APLICADA') = (reference IS NOT NULL AND pay_date IS NOT NULL AND bank_account_id IS NOT NULL AND received IS NOT NULL
                             AND applied_by IS NOT NULL AND applied_at IS NOT NULL)
    AND (status = 'APLICADA' OR (reference IS NULL AND pay_date IS NULL AND bank_account_id IS NULL AND received IS NULL
                                 AND applied_by IS NULL AND applied_at IS NULL))),
  -- R-36 in the database: whoever emitted the batch cannot apply its return, ADMIN included.
  CONSTRAINT store_credit_batch_segregation_ck CHECK (applied_by IS NULL OR applied_by <> emitted_by),
  CONSTRAINT store_credit_batch_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT store_credit_batch_month_uq UNIQUE (tenant_id, month),
  CONSTRAINT store_credit_batch_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id)
);

-- One unapplied batch at a time (V270 L28875): the open-batch insert is the first lock of an emission.
CREATE UNIQUE INDEX store_credit_batch_open_uq ON store_credit_batch (tenant_id) WHERE status = 'EMITIDA';
-- The bank account's foreign key (a bank account is read only through its own screen, so no other reader).
CREATE INDEX store_credit_batch_bank_account_idx ON store_credit_batch (tenant_id, bank_account_id) WHERE bank_account_id IS NOT NULL;

CREATE FUNCTION store_credit_batch_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'EMITIDA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'store_credit_batch %: a batch is emitted EMITIDA at version 1 (BR-SAL-048)', NEW.month USING ERRCODE = 'check_violation';
    END IF;
    -- Each month after every earlier one (V270 L28876), whether applied or not.
    IF EXISTS (SELECT 1 FROM public.store_credit_batch b WHERE b.tenant_id = NEW.tenant_id AND b.month >= NEW.month) THEN
      RAISE EXCEPTION 'store_credit_batch %: a batch follows the month of every earlier one (BR-SAL-048)', NEW.month
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status = 'APLICADA' THEN
    RAISE EXCEPTION 'store_credit_batch %: an applied batch never changes (BR-SAL-048)', OLD.month USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.month <> OLD.month OR NEW.total <> OLD.total
     OR NEW.line_count <> OLD.line_count OR NEW.associate_count <> OLD.associate_count OR NEW.emitted_by <> OLD.emitted_by
     OR NEW.emitted_at <> OLD.emitted_at OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'store_credit_batch %: the month, the totals and the emission never change (BR-SAL-048)', OLD.month
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'store_credit_batch %: version goes up by one', OLD.month USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER store_credit_batch_guard_tg BEFORE INSERT OR UPDATE ON store_credit_batch
  FOR EACH ROW EXECUTE FUNCTION store_credit_batch_guard();
CREATE TRIGGER store_credit_batch_no_delete_tg BEFORE DELETE ON store_credit_batch FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER store_credit_batch_no_truncate_tg BEFORE TRUNCATE ON store_credit_batch FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- store_credit_batch_line -------------------------------------------------------------------------------------------------------------

CREATE TABLE store_credit_batch_line (
  tenant_id      uuid        NOT NULL REFERENCES tenant (id),
  batch_id       uuid        NOT NULL,
  line_no        integer     NOT NULL CONSTRAINT store_credit_batch_line_no_ck CHECK (line_no BETWEEN 1 AND 1000000),
  sale_id        uuid        NOT NULL,
  customer_id    uuid        NOT NULL,
  -- AB Abarrotes, SO Souvenirs.
  grp            text        NOT NULL CONSTRAINT store_credit_batch_line_grp_ck CHECK (grp IN ('AB', 'SO')),
  instalment     smallint    NOT NULL CONSTRAINT store_credit_batch_line_instalment_ck CHECK (instalment >= 1),
  of_instalments smallint    NOT NULL CONSTRAINT store_credit_batch_line_of_ck CHECK (of_instalments BETWEEN 1 AND 120),
  due_month      date        NOT NULL CONSTRAINT store_credit_batch_line_due_month_ck CHECK (extract(day FROM due_month) = 1),
  -- The instalment's scheduled cents and what was still unpaid of it at the month (what is sent).
  scheduled      bigint      NOT NULL CONSTRAINT store_credit_batch_line_scheduled_ck CHECK (scheduled BETWEEN 1 AND 50000000000000),
  amount         bigint      NOT NULL CONSTRAINT store_credit_batch_line_amount_ck CHECK (amount BETWEEN 1 AND 50000000000000),
  created_at     timestamptz NOT NULL DEFAULT now(),
  created_by     uuid        NOT NULL,
  PRIMARY KEY (tenant_id, batch_id, line_no),
  CONSTRAINT store_credit_batch_line_pair_ck CHECK (instalment <= of_instalments AND amount <= scheduled),
  CONSTRAINT store_credit_batch_line_ab_ck CHECK (grp = 'SO' OR (instalment = 1 AND of_instalments = 1)),
  CONSTRAINT store_credit_batch_line_instalment_uq UNIQUE (tenant_id, batch_id, sale_id, grp, instalment),
  CONSTRAINT store_credit_batch_line_batch_fk FOREIGN KEY (tenant_id, batch_id) REFERENCES store_credit_batch (tenant_id, id),
  CONSTRAINT store_credit_batch_line_sale_fk FOREIGN KEY (tenant_id, sale_id) REFERENCES sale (tenant_id, id),
  CONSTRAINT store_credit_batch_line_customer_fk FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id)
);

-- The apply reads a batch's lines per associate in due order; a sale's lines serve the hold and the "has a batch line" tests of slice 20f's
-- recovery and of the preview (UC-SAL-050).
CREATE INDEX store_credit_batch_line_customer_idx ON store_credit_batch_line (tenant_id, batch_id, customer_id, due_month, line_no);
CREATE INDEX store_credit_batch_line_sale_idx ON store_credit_batch_line (tenant_id, sale_id);
CREATE INDEX store_credit_batch_line_customer_fk_idx ON store_credit_batch_line (tenant_id, customer_id);

CREATE FUNCTION store_credit_batch_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  b record;
  s record;
BEGIN
  IF TG_OP <> 'INSERT' THEN
    RAISE EXCEPTION 'store_credit_batch_line: a line is never changed or deleted (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  -- The batch row was created by this very transaction (its xmin is ours): a later transaction cannot add a line to a sent batch, so the
  -- totals proved at the commit of the emission stay true.
  SELECT x.status, x.version, x.month, (x.xmin = pg_current_xact_id()::xid) AS own INTO b
    FROM public.store_credit_batch x WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.batch_id;
  IF b.status IS DISTINCT FROM 'EMITIDA' OR b.version <> 1 OR NOT b.own THEN
    RAISE EXCEPTION 'store_credit_batch_line: lines are written with their batch, at its emission (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.due_month > b.month THEN
    RAISE EXCEPTION 'store_credit_batch_line: a line falls due on or before the batch''s month (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  -- The sale: a live credit sale, with the plan of the same customer.
  SELECT x.status, x.condition, x.fel_status, x.customer_id, q.customer_id AS plan_customer, q.groceries, q.souvenirs, q.first_month,
         q.instalments INTO s
    FROM public.sale x LEFT JOIN public.sale_store_credit q ON q.tenant_id = x.tenant_id AND q.sale_id = x.id
    WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.sale_id;
  IF s.status IS DISTINCT FROM 'EMITIDA' OR s.condition IS DISTINCT FROM 'CREDITO' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO'
     OR s.customer_id IS DISTINCT FROM NEW.customer_id OR s.plan_customer IS DISTINCT FROM NEW.customer_id THEN
    RAISE EXCEPTION 'store_credit_batch_line: a line names a live certified credit sale with a plan of the same customer (BR-SAL-048)'
      USING ERRCODE = 'check_violation';
  END IF;
  -- The instalment belongs to the plan: not before its first month, within its group, and (Souvenirs) within its instalments.
  IF NEW.due_month < s.first_month
     OR (NEW.grp = 'AB' AND NEW.scheduled > s.groceries) OR (NEW.grp = 'SO' AND NEW.scheduled > s.souvenirs)
     OR (NEW.grp = 'SO' AND (s.instalments IS NULL OR NEW.of_instalments <> s.instalments)) THEN
    RAISE EXCEPTION 'store_credit_batch_line: a line is an instalment of the sale''s plan (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  -- The same instalment sent again by a later batch (an unpaid shortfall, or after the void of a receipt) is the same instalment: one scheduled amount and one due month.
  IF EXISTS (SELECT 1 FROM public.store_credit_batch_line k
              WHERE k.tenant_id = NEW.tenant_id AND k.sale_id = NEW.sale_id AND k.grp = NEW.grp AND k.instalment = NEW.instalment
                AND (k.scheduled <> NEW.scheduled OR k.due_month <> NEW.due_month OR k.of_instalments <> NEW.of_instalments)) THEN
    RAISE EXCEPTION 'store_credit_batch_line: an instalment is sent as it was scheduled (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  -- Until slice A3 removes 20f: a sale is recovered by one path (BR-SAL-048). Read only.
  IF EXISTS (SELECT 1 FROM public.sale_payroll_plan p WHERE p.tenant_id = NEW.tenant_id AND p.sale_id = NEW.sale_id)
     OR EXISTS (SELECT 1 FROM public.sale_payroll_deduction d
                 WHERE d.tenant_id = NEW.tenant_id AND d.sale_id = NEW.sale_id AND d.released_at IS NULL) THEN
    RAISE EXCEPTION 'store_credit_batch_line: a sale recovered by the payroll run (slice 20f) is not in the batch (BR-SAL-048)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER store_credit_batch_line_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON store_credit_batch_line
  FOR EACH ROW EXECUTE FUNCTION store_credit_batch_line_guard();
CREATE TRIGGER store_credit_batch_line_no_truncate_tg BEFORE TRUNCATE ON store_credit_batch_line FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- store_credit_return_row -------------------------------------------------------------------------------------------------------------

CREATE TABLE store_credit_return_row (
  tenant_id    uuid        NOT NULL REFERENCES tenant (id),
  batch_id     uuid        NOT NULL,
  customer_id  uuid        NOT NULL,
  groceries    bigint      NOT NULL CONSTRAINT store_credit_return_row_groceries_ck CHECK (groceries BETWEEN 0 AND 50000000000000),
  souvenirs    bigint      NOT NULL CONSTRAINT store_credit_return_row_souvenirs_ck CHECK (souvenirs BETWEEN 0 AND 50000000000000),
  created_at   timestamptz NOT NULL DEFAULT now(),
  created_by   uuid        NOT NULL,
  PRIMARY KEY (tenant_id, batch_id, customer_id),
  CONSTRAINT store_credit_return_row_amount_ck CHECK (groceries + souvenirs > 0),
  CONSTRAINT store_credit_return_row_batch_fk FOREIGN KEY (tenant_id, batch_id) REFERENCES store_credit_batch (tenant_id, id),
  CONSTRAINT store_credit_return_row_customer_fk FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id)
);
CREATE INDEX store_credit_return_row_customer_idx ON store_credit_return_row (tenant_id, customer_id);

CREATE FUNCTION store_credit_return_row_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r      record;
  sent_ab bigint;
  sent_so bigint;
BEGIN
  IF TG_OP = 'DELETE' THEN
    SELECT x.status INTO r FROM public.store_credit_batch x WHERE x.tenant_id = OLD.tenant_id AND x.id = OLD.batch_id;
    IF r.status IS DISTINCT FROM 'EMITIDA' THEN
      RAISE EXCEPTION 'store_credit_return_row: the return changes only while its batch is EMITIDA (BR-SAL-048)' USING ERRCODE = 'check_violation';
    END IF;
    RETURN OLD;
  END IF;
  SELECT x.status INTO r FROM public.store_credit_batch x WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.batch_id;
  IF r.status IS DISTINCT FROM 'EMITIDA' THEN
    RAISE EXCEPTION 'store_credit_return_row: the return changes only while its batch is EMITIDA (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'store_credit_return_row: a return is replaced whole, never updated (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  -- Each associate once (the key) and each group at most what was sent.
  SELECT coalesce(sum(l.amount) FILTER (WHERE l.grp = 'AB'), 0), coalesce(sum(l.amount) FILTER (WHERE l.grp = 'SO'), 0)
    INTO sent_ab, sent_so
    FROM public.store_credit_batch_line l
    WHERE l.tenant_id = NEW.tenant_id AND l.batch_id = NEW.batch_id AND l.customer_id = NEW.customer_id;
  IF NEW.groceries > sent_ab OR NEW.souvenirs > sent_so THEN
    RAISE EXCEPTION 'store_credit_return_row: a group is returned at most what was sent (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER store_credit_return_row_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON store_credit_return_row
  FOR EACH ROW EXECUTE FUNCTION store_credit_return_row_guard();
CREATE TRIGGER store_credit_return_row_no_truncate_tg BEFORE TRUNCATE ON store_credit_return_row FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- receipt.store_credit_batch_id ---------------------------------------------------------------------------------------------------

-- Nullable: a receipt of the batch's application points at it. receipt_guard freezes every column but its own (to_jsonb(NEW) - own), so
-- this one is frozen at the insert without a restatement of the guard.
ALTER TABLE receipt ADD COLUMN store_credit_batch_id uuid;
ALTER TABLE receipt ADD CONSTRAINT receipt_store_credit_batch_fk
  FOREIGN KEY (tenant_id, store_credit_batch_id) REFERENCES store_credit_batch (tenant_id, id);
-- The foreign key's index, and the reader of a batch's receipts (UC-SAL-052).
CREATE INDEX receipt_store_credit_batch_idx ON receipt (tenant_id, store_credit_batch_id) WHERE store_credit_batch_id IS NOT NULL;
GRANT INSERT (store_credit_batch_id) ON receipt TO bba_app;

-- A receipt names a batch only while that batch is EMITIDA, the apply's own transaction (a separate trigger: receipt_guard is not restated).
CREATE FUNCTION receipt_store_credit_batch_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.store_credit_batch b
                  WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.store_credit_batch_id AND b.status = 'EMITIDA') THEN
    RAISE EXCEPTION 'receipt: a receipt of a store-credit batch is written by its application, while the batch is EMITIDA (BR-SAL-048)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER receipt_store_credit_batch_guard_tg BEFORE INSERT ON receipt
  FOR EACH ROW WHEN (NEW.store_credit_batch_id IS NOT NULL) EXECUTE FUNCTION receipt_store_credit_batch_guard();

-- ---- store_credit_application -----------------------------------------------------------------------------------------------------------

CREATE TABLE store_credit_application (
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  batch_id    uuid        NOT NULL,
  line_no     integer     NOT NULL,
  receipt_id  uuid        NOT NULL,
  amount      bigint      NOT NULL CONSTRAINT store_credit_application_amount_ck CHECK (amount BETWEEN 1 AND 50000000000000),
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid        NOT NULL,
  PRIMARY KEY (tenant_id, batch_id, line_no, receipt_id),
  CONSTRAINT store_credit_application_line_fk FOREIGN KEY (tenant_id, batch_id, line_no)
    REFERENCES store_credit_batch_line (tenant_id, batch_id, line_no),
  CONSTRAINT store_credit_application_receipt_fk FOREIGN KEY (tenant_id, receipt_id) REFERENCES receipt (tenant_id, id)
);
-- What a sale's group has been paid (the due amounts and the ledger read it through the line) and a receipt's rows (its void, UC-SAL-010).
CREATE INDEX store_credit_application_receipt_idx ON store_credit_application (tenant_id, receipt_id);

CREATE FUNCTION store_credit_application_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  b text;
  r record;
  l record;
BEGIN
  IF TG_OP <> 'INSERT' THEN
    RAISE EXCEPTION 'store_credit_application: a row is never changed or deleted (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT x.status INTO b FROM public.store_credit_batch x WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.batch_id;
  IF b IS DISTINCT FROM 'EMITIDA' THEN
    RAISE EXCEPTION 'store_credit_application: written while its batch is applied, in that transaction (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT x.customer_id, x.store_credit_batch_id INTO r FROM public.receipt x WHERE x.tenant_id = NEW.tenant_id AND x.id = NEW.receipt_id;
  SELECT x.customer_id INTO l FROM public.store_credit_batch_line x
    WHERE x.tenant_id = NEW.tenant_id AND x.batch_id = NEW.batch_id AND x.line_no = NEW.line_no;
  IF r.store_credit_batch_id IS DISTINCT FROM NEW.batch_id OR r.customer_id IS DISTINCT FROM l.customer_id THEN
    RAISE EXCEPTION 'store_credit_application: a receipt of the batch, of the line''s associate (BR-SAL-048)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER store_credit_application_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON store_credit_application
  FOR EACH ROW EXECUTE FUNCTION store_credit_application_guard();
CREATE TRIGGER store_credit_application_no_truncate_tg BEFORE TRUNCATE ON store_credit_application FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the batch's deferred agreements -----------------------------------------------------------------------------------------------------

-- BR-SAL-048: at the commit of an emission, the sent totals equal the lines; at the commit of an application, the applications agree
-- with the return, the lines and the receipts. One check on the batch (never a whole check per row: db/CLAUDE.md).
CREATE FUNCTION store_credit_batch_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n bigint;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NOT EXISTS (
         SELECT 1 FROM public.store_credit_batch_line l WHERE l.tenant_id = NEW.tenant_id AND l.batch_id = NEW.id
         HAVING sum(l.amount) = NEW.total AND count(*) = NEW.line_count AND count(DISTINCT l.customer_id) = NEW.associate_count) THEN
      RAISE EXCEPTION 'store_credit_batch %: the totals sent equal the lines, and a batch is never empty (BR-SAL-048)', NEW.month
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  -- The application (status turned APLICADA): the applications total what was received, and RR.HH.'s return.
  SELECT coalesce(sum(a.amount), 0) INTO n FROM public.store_credit_application a WHERE a.tenant_id = NEW.tenant_id AND a.batch_id = NEW.id;
  IF n <> NEW.received THEN
    RAISE EXCEPTION 'store_credit_batch %: the applications total the amount received (BR-SAL-048)', NEW.month USING ERRCODE = 'check_violation';
  END IF;
  -- Each line paid at most what was sent.
  IF EXISTS (SELECT 1 FROM public.store_credit_application a JOIN public.store_credit_batch_line l
               ON l.tenant_id = a.tenant_id AND l.batch_id = a.batch_id AND l.line_no = a.line_no
              WHERE a.tenant_id = NEW.tenant_id AND a.batch_id = NEW.id
              GROUP BY a.line_no, l.amount HAVING sum(a.amount) > l.amount) THEN
    RAISE EXCEPTION 'store_credit_batch %: a line is paid at most what was sent (BR-SAL-048)', NEW.month USING ERRCODE = 'check_violation';
  END IF;
  -- An instalment is paid at most what was scheduled, across every batch that listed it: the live receipts only, so a voided receipt's
  -- instalment can be sent again.
  IF EXISTS (SELECT 1
               FROM public.store_credit_batch_line l
              WHERE l.tenant_id = NEW.tenant_id AND l.batch_id = NEW.id
                AND l.scheduled < (SELECT coalesce(sum(a.amount), 0)
                                     FROM public.store_credit_batch_line k
                                     JOIN public.store_credit_application a
                                       ON a.tenant_id = k.tenant_id AND a.batch_id = k.batch_id AND a.line_no = k.line_no
                                     JOIN public.receipt r ON r.tenant_id = a.tenant_id AND r.id = a.receipt_id AND r.status = 'CONTABILIZADO'
                                    WHERE k.tenant_id = l.tenant_id AND k.sale_id = l.sale_id AND k.grp = l.grp
                                      AND k.instalment = l.instalment)) THEN
    RAISE EXCEPTION 'store_credit_batch %: an instalment is paid at most what was scheduled (BR-SAL-048)', NEW.month
      USING ERRCODE = 'check_violation';
  END IF;
  -- Each associate's applications per group equal the return row (a missing row is 0).
  IF EXISTS (
       SELECT 1
         FROM (SELECT l.customer_id, coalesce(sum(a.amount) FILTER (WHERE l.grp = 'AB'), 0) AS ab,
                      coalesce(sum(a.amount) FILTER (WHERE l.grp = 'SO'), 0) AS so
                 FROM public.store_credit_batch_line l
                 LEFT JOIN public.store_credit_application a ON a.tenant_id = l.tenant_id AND a.batch_id = l.batch_id AND a.line_no = l.line_no
                WHERE l.tenant_id = NEW.tenant_id AND l.batch_id = NEW.id GROUP BY l.customer_id) x
         LEFT JOIN public.store_credit_return_row r ON r.tenant_id = NEW.tenant_id AND r.batch_id = NEW.id AND r.customer_id = x.customer_id
        WHERE x.ab <> coalesce(r.groceries, 0) OR x.so <> coalesce(r.souvenirs, 0)) THEN
    RAISE EXCEPTION 'store_credit_batch %: the applications of each associate equal RR.HH.''s return (BR-SAL-048)', NEW.month
      USING ERRCODE = 'check_violation';
  END IF;
  -- Each receipt of the batch, per sale, equals its applications; each receipt of the batch is applied by its lines.
  IF EXISTS (
       SELECT 1
         FROM (SELECT x.receipt_id, l.sale_id, sum(x.amount) AS amount
                 FROM public.store_credit_application x
                 JOIN public.store_credit_batch_line l ON l.tenant_id = x.tenant_id AND l.batch_id = x.batch_id AND l.line_no = x.line_no
                WHERE x.tenant_id = NEW.tenant_id AND x.batch_id = NEW.id GROUP BY x.receipt_id, l.sale_id) a
         FULL JOIN (SELECT ra.receipt_id, ra.sale_id, ra.amount
                      FROM public.receipt_application ra JOIN public.receipt r ON r.tenant_id = ra.tenant_id AND r.id = ra.receipt_id
                     WHERE ra.tenant_id = NEW.tenant_id AND r.store_credit_batch_id = NEW.id) c
           ON c.receipt_id = a.receipt_id AND c.sale_id = a.sale_id
        WHERE a.amount IS DISTINCT FROM c.amount) THEN
    RAISE EXCEPTION 'store_credit_batch %: each receipt of the batch applies to each sale what its lines were paid (BR-SAL-048)', NEW.month
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER store_credit_batch_emitted_check_tg AFTER INSERT ON store_credit_batch
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION store_credit_batch_check();
CREATE CONSTRAINT TRIGGER store_credit_batch_applied_check_tg AFTER UPDATE OF status ON store_credit_batch
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.status = 'APLICADA') EXECUTE FUNCTION store_credit_batch_check();

-- ---- sale_store_credit_reconciliation ------------------------------------------------------------------------------------------------------

CREATE TABLE sale_store_credit_reconciliation (
  id                  uuid        PRIMARY KEY,
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  sale_id             uuid        NOT NULL,
  -- OUTSIDE_PAYMENT and CHANGED: what was settled outside the batch by group; OUT_OF_RANGE and THIRD_PURCHASE: the instalments set.
  kind                text        NOT NULL CONSTRAINT sale_store_credit_reconciliation_kind_ck
                                    CHECK (kind IN ('OUTSIDE_PAYMENT', 'CHANGED', 'OUT_OF_RANGE', 'THIRD_PURCHASE')),
  groceries_outside   bigint      CONSTRAINT sale_store_credit_reconciliation_groceries_ck CHECK (groceries_outside BETWEEN 0 AND 50000000000000),
  souvenirs_outside   bigint      CONSTRAINT sale_store_credit_reconciliation_souvenirs_ck CHECK (souvenirs_outside BETWEEN 0 AND 50000000000000),
  instalments         smallint    CONSTRAINT sale_store_credit_reconciliation_instalments_ck CHECK (instalments BETWEEN 1 AND 120),
  -- The sale's outside movements as text when the hold was lifted (BR-SAL-047): any later difference holds it again.
  fingerprint         text        NOT NULL CONSTRAINT sale_store_credit_reconciliation_fingerprint_ck CHECK (char_length(fingerprint) BETWEEN 0 AND 4000),
  reason              text        NOT NULL CONSTRAINT sale_store_credit_reconciliation_reason_ck
                                    CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 5 AND 500),
  created_at          timestamptz NOT NULL DEFAULT now(),
  created_by          uuid        NOT NULL,
  CONSTRAINT sale_store_credit_reconciliation_shape_ck CHECK (
    (kind IN ('OUTSIDE_PAYMENT', 'CHANGED') AND groceries_outside IS NOT NULL AND souvenirs_outside IS NOT NULL AND instalments IS NULL)
    OR (kind IN ('OUT_OF_RANGE', 'THIRD_PURCHASE') AND groceries_outside IS NULL AND souvenirs_outside IS NULL AND instalments IS NOT NULL)),
  CONSTRAINT sale_store_credit_reconciliation_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT sale_store_credit_reconciliation_plan_fk FOREIGN KEY (tenant_id, sale_id) REFERENCES sale_store_credit (tenant_id, sale_id)
);
-- A sale's latest reconciliation (the holds, the schedule): by creation, newest first.
CREATE INDEX sale_store_credit_reconciliation_sale_idx ON sale_store_credit_reconciliation (tenant_id, sale_id, created_at DESC, id DESC);

CREATE FUNCTION sale_store_credit_reconciliation_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  q record;
BEGIN
  IF TG_OP <> 'INSERT' THEN
    RAISE EXCEPTION 'sale_store_credit_reconciliation: a reconciliation is never changed or deleted (BR-SAL-047)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT p.groceries, p.souvenirs, p.instalments INTO q FROM public.sale_store_credit p WHERE p.tenant_id = NEW.tenant_id AND p.sale_id = NEW.sale_id;
  IF NEW.kind IN ('OUTSIDE_PAYMENT', 'CHANGED') THEN
    IF NEW.groceries_outside > q.groceries OR NEW.souvenirs_outside > q.souvenirs THEN
      RAISE EXCEPTION 'sale_store_credit_reconciliation: what was settled outside is at most the plan''s group (BR-SAL-047)'
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF q.souvenirs <= 0 THEN
    RAISE EXCEPTION 'sale_store_credit_reconciliation: instalments only for a plan with Souvenirs (BR-SAL-047)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER sale_store_credit_reconciliation_guard_tg BEFORE INSERT OR UPDATE OR DELETE ON sale_store_credit_reconciliation
  FOR EACH ROW EXECUTE FUNCTION sale_store_credit_reconciliation_guard();
CREATE TRIGGER sale_store_credit_reconciliation_no_truncate_tg BEFORE TRUNCATE ON sale_store_credit_reconciliation
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- isolation and grants ------------------------------------------------------------------------------------------------------------------

ALTER TABLE store_credit_batch ENABLE ROW LEVEL SECURITY;
ALTER TABLE store_credit_batch FORCE ROW LEVEL SECURITY;
CREATE POLICY store_credit_batch_isolation ON store_credit_batch
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE store_credit_batch_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE store_credit_batch_line FORCE ROW LEVEL SECURITY;
CREATE POLICY store_credit_batch_line_isolation ON store_credit_batch_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE store_credit_return_row ENABLE ROW LEVEL SECURITY;
ALTER TABLE store_credit_return_row FORCE ROW LEVEL SECURITY;
CREATE POLICY store_credit_return_row_isolation ON store_credit_return_row
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE store_credit_application ENABLE ROW LEVEL SECURITY;
ALTER TABLE store_credit_application FORCE ROW LEVEL SECURITY;
CREATE POLICY store_credit_application_isolation ON store_credit_application
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE sale_store_credit_reconciliation ENABLE ROW LEVEL SECURITY;
ALTER TABLE sale_store_credit_reconciliation FORCE ROW LEVEL SECURITY;
CREATE POLICY sale_store_credit_reconciliation_isolation ON sale_store_credit_reconciliation
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON store_credit_batch, store_credit_batch_line, store_credit_return_row, store_credit_application,
  sale_store_credit_reconciliation TO bba_app;
GRANT INSERT (id, tenant_id, month, total, line_count, associate_count, emitted_by, emitted_at, created_at, created_by, updated_at, updated_by)
  ON store_credit_batch TO bba_app;
GRANT UPDATE (status, reference, pay_date, bank_account_id, received, applied_by, applied_at, updated_at, updated_by, version)
  ON store_credit_batch TO bba_app;
GRANT INSERT (tenant_id, batch_id, line_no, sale_id, customer_id, grp, instalment, of_instalments, due_month, scheduled, amount,
              created_at, created_by) ON store_credit_batch_line TO bba_app;
GRANT INSERT (tenant_id, batch_id, customer_id, groceries, souvenirs, created_at, created_by) ON store_credit_return_row TO bba_app;
GRANT DELETE ON store_credit_return_row TO bba_app;
GRANT INSERT (tenant_id, batch_id, line_no, receipt_id, amount, created_at, created_by) ON store_credit_application TO bba_app;
GRANT INSERT (id, tenant_id, sale_id, kind, groceries_outside, souvenirs_outside, instalments, fingerprint, reason, created_at, created_by)
  ON sale_store_credit_reconciliation TO bba_app;
