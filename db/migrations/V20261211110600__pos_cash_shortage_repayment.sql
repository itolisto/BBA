-- Slice 15b stage 5 (2026-12-11; D5, user 2026-12-10; Raised 1-4 taken as recommended, user 2026-12-11): what a cashier owes for
-- the shortages put on them, and the cashier's repayment. Owning module: sales (package sales.pos). Implements: UC-POS-017 (record a
-- repayment), UC-POS-018 (list them), UC-POS-019 (void one), UC-POS-020 (what each cashier owes), UC-POS-001, UC-POS-002 and
-- UC-POS-005 as revised (a session counts its repayments); BR-POS-014 (new), BR-POS-001, BR-POS-002, BR-POS-004, BR-POS-005 and
-- BR-POS-006 as revised, BR-APR-007, BR-JRN-014. After the ledger's V20261211110500__jrn_cash_shortage_repayment_type.
--
-- 1. cash_session.shortage_repayments (cents): the session's live repayments frozen at the count, as the cash receipts are; 0 while
--    the session is ABIERTA (cash_session_shortage_repayments_open_ck), so a rejected review puts it back to 0. NOT NULL DEFAULT 0:
--    PostgreSQL adds it without rewriting the table or firing a trigger, and every session counted before had no repayment, so no
--    backfill is needed and every existing row passes the restated cash_session_expected_ck (from V20261126100200:118, the live
--    text): expected_cash = opening_float + cash_sales + cash_receipts + shortage_repayments - deposits. Unlike the other frozen
--    figures it is 0, not NULL, while open: a hand-written close (fixtures, data fixes) that names no repayment keeps its meaning.
-- 2. cash_shortage_repayment: one row per repayment (RF-YYYY-NNNNNN, BR-NUM-002 widened by the user's word, Raised 1), the cash
--    the debtor hands over at the till, counted in the recorder's own ABIERTA session (BR-POS-004) at its branch; its entry posted
--    in the same transaction through ledger.api.Postings. The two accounts its entry names are stored as read at the record.
-- 3. cash_shortage_owed(tenant, cashier): what a cashier owes now, the shortages put on them (shortage_bearer = 'CASHIER', BR-POS-013)
--    less their live repayments. Invoker SQL; the callers hold the cashier's advisory lock and read it in a statement of its own.
-- 4. cash_shortage_repayment_guard: an insert is REGISTRADO at version 1, in an ABIERTA session whose cashier is its recorder
--    (created_by, held FOR SHARE: the application's order), its recorder not its debtor, its accounts the CASH and
--    CASH_SHORTAGE_RECEIVABLE roles' now, its amount within what the debtor owes, read under the transaction-level advisory lock
--    ('sales.shortage-repayment:' || tenant || ':' || debtor) the application takes first (re-entrant: the guard takes it again
--    for any writer). The only change is REGISTRADO to ANULADO with the void's columns, by its updater, neither its author
--    (BR-APR-007) nor its debtor (BR-POS-014), the session held FOR SHARE so that a count sees it committed or not; every other
--    column frozen. No delete, no truncate.
-- 5. The repayment and its entry agree at commit (the document pattern of db/CLAUDE.md, "BBA addition"; the thirtieth trigger on a
--    lower module's table is journal_entry_cash_shortage_repayment_tg): its own entry (SALES, IN, CASH_SHORTAGE_REPAYMENT, MAIN),
--    its document_date the repayment's date (BR-JRN-018, as every type since 13b), its amount, its number as the reference,
--    POSTED while REGISTRADO and VOIDED once ANULADO, of two lines of the amount: line 1 debit the stored debit account (cash), line 2
--    credit the stored credit account, both with the session's branch and the repayment's dimensions.
-- 6. cash_session_totals is dropped and created again (its OUT columns grow, which CREATE OR REPLACE cannot do; its callers are the
--    plpgsql guards below, which read it by column name, and the application's explicit column lists), from
--    V20261211110200__sal_sale_mixed_payment.sql (line 197), the live text, with one OUT column appended; the grant is restated:
--      + OUT shortage_repayments bigint:  coalesce((SELECT sum(r.amount) FROM public.cash_shortage_repayment r
--                                           WHERE ... r.cash_session_id = p_session AND r.status = 'REGISTRADO'), 0)
-- 7. cash_session_guard is replaced (CREATE OR REPLACE, its trigger kept), from V20261211110400__pos_cash_shortage_bearer.sql
--    (line 65), stage 4's text, live until this migration:
--      own:  + 'shortage_repayments'          (confirm unchanged: a confirmation keeps the frozen figure)
--      the totals' check:  + OR NEW.shortage_repayments IS DISTINCT FROM t.shortage_repayments, its message naming it
-- 8. cash_deposit_insert_check is replaced (CREATE OR REPLACE, its trigger kept), from V20261126120000__pos_deposit_after_close.sql
--    (line 96), the live text: an open session's document cash, which a deposit may take (BR-POS-002), counts its repayments:
--      - NEW.amount > t.cash_sales + t.cash_receipts - t.deposits
--      + NEW.amount > t.cash_sales + t.cash_receipts + t.shortage_repayments - t.deposits   (and in the message)
--    A closed session's remainder (cash_session_to_deposit) reads the count, which holds the repaid cash already.
-- 9. cash_session_cashier_shortage_idx (partial, shortage_bearer = 'CASHIER'): what a cashier owes (the guard, UC-POS-017 E5,
--    UC-POS-020) and the sessions list's filter on the cashier's shortages (UC-POS-001, stage 4).
--
-- Lock order (UseCase-POS.md, "Lock order"): a repayment takes the recorder's session FOR SHARE, the debtor's advisory lock, the RF
-- counter, Postings.post (the IN counter, the accounts and dimensions shared, the period shared), the insert; its void the
-- session FOR SHARE, the repayment FOR NO KEY UPDATE, Postings.voidFor, the update. A close holds the session FOR NO KEY UPDATE, so
-- a repayment or its void waits for it, or the close for them.
--
-- Money in cents (ADR-0005): a repayment's amount within 1 to 1 000 000 000 000, the journal line's cap. No new definer function.

-- 1 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE cash_session ADD COLUMN shortage_repayments bigint NOT NULL DEFAULT 0
  CONSTRAINT cash_session_shortage_repayments_ck CHECK (shortage_repayments >= 0);
-- BR-POS-014: the live repayments are frozen at the count; while open the figure is computed, the column 0.
ALTER TABLE cash_session ADD CONSTRAINT cash_session_shortage_repayments_open_ck
  CHECK (status <> 'ABIERTA' OR shortage_repayments = 0);
ALTER TABLE cash_session DROP CONSTRAINT cash_session_expected_ck;
ALTER TABLE cash_session ADD CONSTRAINT cash_session_expected_ck
  CHECK (expected_cash = opening_float + cash_sales + cash_receipts + shortage_repayments - deposits) NOT VALID;
ALTER TABLE cash_session VALIDATE CONSTRAINT cash_session_expected_ck;

-- 9 ---------------------------------------------------------------------------------------------------------------------------
CREATE INDEX cash_session_cashier_shortage_idx ON cash_session (tenant_id, cashier_id) INCLUDE (difference)
  WHERE shortage_bearer = 'CASHIER';

-- 2 ---------------------------------------------------------------------------------------------------------------------------
CREATE TABLE cash_shortage_repayment (
  id                 uuid        PRIMARY KEY,
  tenant_id          uuid        NOT NULL REFERENCES tenant (id),
  -- BR-NUM-002: RF-YYYY-NNNNNN, the year of its date.
  number             text        NOT NULL CONSTRAINT cash_shortage_repayment_number_ck CHECK (number ~ '^RF-[0-9]{4}-[0-9]{6,}$'),
  -- The cashier whose borne shortages it repays (a user of the company, as cash_session.cashier_id; no foreign key, as it).
  debtor_id          uuid        NOT NULL,
  -- The recorder's ABIERTA session that counts it; its branch is the repayment's.
  cash_session_id    uuid        NOT NULL,
  repayment_date     date        NOT NULL CONSTRAINT cash_shortage_repayment_date_ck CHECK (repayment_date >= DATE '2026-01-01'),
  amount             bigint      NOT NULL CONSTRAINT cash_shortage_repayment_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  reason             text        CONSTRAINT cash_shortage_repayment_reason_ck
                                   CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 500
                                          AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  cost_center_id     uuid,
  business_line_id   uuid,
  project_id         uuid,
  debit_account_id   uuid        NOT NULL,
  credit_account_id  uuid        NOT NULL,
  entry_id           uuid        NOT NULL,
  status             text        NOT NULL DEFAULT 'REGISTRADO' CONSTRAINT cash_shortage_repayment_status_ck
                                   CHECK (status IN ('REGISTRADO', 'ANULADO')),
  void_reason        text        CONSTRAINT cash_shortage_repayment_void_reason_ck
                                   CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                          AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at          timestamptz,
  voided_by          uuid,
  created_at         timestamptz NOT NULL DEFAULT now(),
  created_by         uuid        NOT NULL,
  updated_at         timestamptz NOT NULL DEFAULT now(),
  updated_by         uuid,
  version            bigint      NOT NULL DEFAULT 1,
  CONSTRAINT cash_shortage_repayment_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT cash_shortage_repayment_number_key UNIQUE (tenant_id, number),
  CONSTRAINT cash_shortage_repayment_number_year_ck CHECK (substr(number, 4, 4)::integer = extract(year FROM repayment_date)::integer),
  -- One repayment per entry (ADR-0016); also the entry's foreign key.
  CONSTRAINT cash_shortage_repayment_entry_key UNIQUE (tenant_id, entry_id),
  -- BR-POS-014: the debtor never records it.
  CONSTRAINT cash_shortage_repayment_debtor_ck CHECK (created_by <> debtor_id),
  CONSTRAINT cash_shortage_repayment_accounts_ck CHECK (debit_account_id <> credit_account_id),
  CONSTRAINT cash_shortage_repayment_void_ck CHECK (
    (status = 'REGISTRADO' AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADO' AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL
        AND voided_by <> created_by AND voided_by <> debtor_id)),
  CONSTRAINT cash_shortage_repayment_session_fk FOREIGN KEY (tenant_id, cash_session_id) REFERENCES cash_session (tenant_id, id),
  CONSTRAINT cash_shortage_repayment_debit_account_fk FOREIGN KEY (tenant_id, debit_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT cash_shortage_repayment_credit_account_fk FOREIGN KEY (tenant_id, credit_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT cash_shortage_repayment_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id),
  CONSTRAINT cash_shortage_repayment_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT cash_shortage_repayment_business_line_fk FOREIGN KEY (tenant_id, business_line_id)
    REFERENCES business_line (tenant_id, id),
  CONSTRAINT cash_shortage_repayment_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id)
);

-- What a cashier owes (cash_shortage_owed, UC-POS-020) and a cashier's repayments in the list (UC-POS-018's cashierId).
CREATE INDEX cash_shortage_repayment_debtor_idx ON cash_shortage_repayment (tenant_id, debtor_id, status) INCLUDE (amount);
-- The session's totals (cash_session_totals), its page (UC-POS-002) and the list's sessionId; the session's foreign key.
CREATE INDEX cash_shortage_repayment_session_idx ON cash_shortage_repayment (tenant_id, cash_session_id) INCLUDE (status, amount);
-- UC-POS-018's default sort: the date, then the number, then the id, descending.
CREATE INDEX cash_shortage_repayment_date_idx ON cash_shortage_repayment (tenant_id, repayment_date DESC, number DESC, id DESC);
-- UC-POS-018's sort by amount (backend/CLAUDE.md, "Lists always have a sort": each sortable field backed by an index).
CREATE INDEX cash_shortage_repayment_amount_idx ON cash_shortage_repayment (tenant_id, amount, id);
-- The foreign keys (a change of an account's or a value's state).
CREATE INDEX cash_shortage_repayment_debit_account_idx ON cash_shortage_repayment (tenant_id, debit_account_id);
CREATE INDEX cash_shortage_repayment_credit_account_idx ON cash_shortage_repayment (tenant_id, credit_account_id);
CREATE INDEX cash_shortage_repayment_cost_center_idx ON cash_shortage_repayment (tenant_id, cost_center_id)
  WHERE cost_center_id IS NOT NULL;
CREATE INDEX cash_shortage_repayment_business_line_idx ON cash_shortage_repayment (tenant_id, business_line_id)
  WHERE business_line_id IS NOT NULL;
CREATE INDEX cash_shortage_repayment_project_idx ON cash_shortage_repayment (tenant_id, project_id) WHERE project_id IS NOT NULL;

-- 3 ---------------------------------------------------------------------------------------------------------------------------
-- BR-POS-014: what [p_cashier] owes now (cents, never below zero by the guard's bound): the shortages put on them less their live
-- repayments. VOLATILE: the callers take the cashier's advisory lock first, in a statement of their own, and read this after.
CREATE FUNCTION cash_shortage_owed(p_tenant uuid, p_cashier uuid) RETURNS bigint
LANGUAGE sql
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT (coalesce((SELECT sum(-s.difference) FROM public.cash_session s
                     WHERE s.tenant_id = p_tenant AND s.cashier_id = p_cashier AND s.shortage_bearer = 'CASHIER'), 0)
          - coalesce((SELECT sum(r.amount) FROM public.cash_shortage_repayment r
                       WHERE r.tenant_id = p_tenant AND r.debtor_id = p_cashier AND r.status = 'REGISTRADO'), 0))::bigint
$$;

GRANT EXECUTE ON FUNCTION cash_shortage_owed(uuid, uuid) TO bba_app;

-- 4 ---------------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION cash_shortage_repayment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own   text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
  s     record;
  owed  bigint;
BEGIN
  -- The session FOR SHARE (the application holds it already; an owner's write takes it here), so a count waits for the
  -- repayment or its void, and they for the count.
  SELECT status, cashier_id, branch_id, number INTO s FROM public.cash_session
   WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR SHARE;
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'REGISTRADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_shortage_repayment %: a repayment is inserted REGISTRADO at version 1 (BR-POS-014)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-POS-004, BR-POS-014: counted in the recorder's own open session.
    IF s.status IS DISTINCT FROM 'ABIERTA' OR s.cashier_id IS DISTINCT FROM NEW.created_by THEN
      RAISE EXCEPTION 'cash_shortage_repayment %: a repayment is counted in its recorder''s open session (BR-POS-004, BR-POS-014)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.created_by = NEW.debtor_id THEN
      RAISE EXCEPTION 'cash_shortage_repayment %: the debtor does not record their own repayment (BR-POS-014)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.system_account a
                    WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CASH' AND a.account_id = NEW.debit_account_id)
       OR NOT EXISTS (SELECT 1 FROM public.system_account a
                       WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CASH_SHORTAGE_RECEIVABLE'
                         AND a.account_id = NEW.credit_account_id) THEN
      RAISE EXCEPTION 'cash_shortage_repayment %: it debits the CASH role''s account and credits the CASH_SHORTAGE_RECEIVABLE role''s (BR-POS-014)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-POS-014: within what the debtor owes, under the debtor's lock (two repayments at once wait for each other).
    PERFORM pg_advisory_xact_lock(
      hashtextextended('sales.shortage-repayment:' || NEW.tenant_id::text || ':' || NEW.debtor_id::text, 0));
    owed := public.cash_shortage_owed(NEW.tenant_id, NEW.debtor_id);
    IF NEW.amount > owed THEN
      RAISE EXCEPTION 'cash_shortage_repayment %: % is above what the cashier owes % (BR-POS-014)', NEW.number, NEW.amount, owed
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'REGISTRADO' AND NEW.status = 'ANULADO') THEN
    RAISE EXCEPTION 'cash_shortage_repayment %: % to % is not a change of BR-POS-014', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'cash_shortage_repayment %: a void changes only its own columns (BR-POS-014)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 OR NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_at IS DISTINCT FROM NEW.updated_at THEN
    RAISE EXCEPTION 'cash_shortage_repayment %: a void is recorded for its updater, the version up by one', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007, BR-POS-014: neither its author nor its debtor voids it (cash_shortage_repayment_void_ck behind this).
  IF NEW.voided_by = OLD.created_by OR NEW.voided_by = OLD.debtor_id THEN
    RAISE EXCEPTION 'cash_shortage_repayment %: its author or its debtor does not void it (BR-APR-007, BR-POS-014)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER cash_shortage_repayment_guard_tg BEFORE INSERT OR UPDATE ON cash_shortage_repayment
  FOR EACH ROW EXECUTE FUNCTION cash_shortage_repayment_guard();
CREATE TRIGGER cash_shortage_repayment_no_delete_tg BEFORE DELETE ON cash_shortage_repayment
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER cash_shortage_repayment_no_truncate_tg BEFORE TRUNCATE ON cash_shortage_repayment
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 5 ---------------------------------------------------------------------------------------------------------------------------
-- The agreement of one repayment with its entry, as both stand at commit.
CREATE FUNCTION cash_shortage_repayment_agrees(p_tenant uuid, p_repayment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r       record;
  branch  uuid;
BEGIN
  SELECT * INTO r FROM public.cash_shortage_repayment WHERE tenant_id = p_tenant AND id = p_repayment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'cash_shortage_repayment %: an entry of a repayment needs its repayment (BR-JRN-014)', p_repayment
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT s.branch_id INTO branch FROM public.cash_session s WHERE s.tenant_id = r.tenant_id AND s.id = r.cash_session_id;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = r.tenant_id AND e.id = r.entry_id AND e.origin = 'SALES' AND e.type = 'IN'
          AND e.document_type = 'CASH_SHORTAGE_REPAYMENT' AND e.document_id = r.id AND e.document_purpose = 'MAIN'
          AND e.document_date = r.repayment_date AND e.total = r.amount AND e.reference = r.number AND e.line_count = 2
          AND e.status = CASE r.status WHEN 'REGISTRADO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'cash_shortage_repayment %: its entry must be its own, IN, of its date, amount and number, posted while registered and voided once annulled (BR-JRN-014, BR-POS-014)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id) <> 2
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = r.tenant_id AND l.entry_id = r.entry_id
          AND NOT (
            l.branch_id IS NOT DISTINCT FROM branch AND l.cost_center_id IS NOT DISTINCT FROM r.cost_center_id
            AND l.business_line_id IS NOT DISTINCT FROM r.business_line_id AND l.project_id IS NOT DISTINCT FROM r.project_id
            AND ((l.line_no = 1 AND l.account_id = r.debit_account_id AND l.debit = r.amount AND l.credit = 0)
                 OR (l.line_no = 2 AND l.account_id = r.credit_account_id AND l.credit = r.amount AND l.debit = 0)))) THEN
    RAISE EXCEPTION 'cash_shortage_repayment %: its entry debits cash on line 1 and credits the cashier''s receivable on line 2, of its amount, with the session''s branch and its dimensions (BR-POS-014)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION cash_shortage_repayment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.cash_shortage_repayment_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER cash_shortage_repayment_check_tg
  AFTER INSERT OR UPDATE ON cash_shortage_repayment DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION cash_shortage_repayment_check();

-- The journal's side: an entry naming a repayment is that repayment's entry, and agrees with it whenever it is inserted or changes
-- state (a void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_cash_shortage_repayment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.cash_shortage_repayment r
                  WHERE r.tenant_id = NEW.tenant_id AND r.id = NEW.document_id AND r.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a shortage repayment is that repayment''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.cash_shortage_repayment_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_cash_shortage_repayment_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'CASH_SHORTAGE_REPAYMENT') EXECUTE FUNCTION journal_entry_cash_shortage_repayment_check();

-- Called by the trigger functions, which run as the application role.
GRANT EXECUTE ON FUNCTION cash_shortage_repayment_agrees(uuid, uuid) TO bba_app;

-- 6 ---------------------------------------------------------------------------------------------------------------------------
DROP FUNCTION cash_session_totals(uuid, uuid);
CREATE FUNCTION cash_session_totals(p_tenant uuid, p_session uuid,
  OUT cash_sales bigint, OUT cash_receipts bigint, OUT card_sales bigint, OUT deposits bigint, OUT pending bigint,
  OUT shortage_repayments bigint)
LANGUAGE sql
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT
    (coalesce((SELECT sum(s.total) FROM public.sale s
                WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'CASH' AND s.status = 'EMITIDA'), 0)
     + coalesce((SELECT sum(s.cash_amount) FROM public.sale s
                WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'MIXED' AND s.status = 'EMITIDA'), 0)
    )::bigint,
    coalesce((SELECT sum(r.amount) FROM public.receipt r
               WHERE r.tenant_id = p_tenant AND r.cash_session_id = p_session AND r.status = 'CONTABILIZADO'), 0)::bigint,
    (coalesce((SELECT sum(s.total) FROM public.sale s
                WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'CARD' AND s.status = 'EMITIDA'), 0)
     + coalesce((SELECT sum(s.card_amount) FROM public.sale s
                WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'MIXED' AND s.status = 'EMITIDA'), 0)
    )::bigint,
    coalesce((SELECT sum(d.amount) FROM public.cash_deposit d
               WHERE d.tenant_id = p_tenant AND d.cash_session_id = p_session AND d.status <> 'ANULADO'), 0)::bigint,
    (SELECT count(*) FROM public.sale s
      WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in IN ('CASH', 'CARD', 'MIXED')
        AND s.status = 'EMITIDA' AND s.fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE'))::bigint,
    coalesce((SELECT sum(r.amount) FROM public.cash_shortage_repayment r
               WHERE r.tenant_id = p_tenant AND r.cash_session_id = p_session AND r.status = 'REGISTRADO'), 0)::bigint
$$;

GRANT EXECUTE ON FUNCTION cash_session_totals(uuid, uuid) TO bba_app;

-- 7 ---------------------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION cash_session_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[] := ARRAY['status', 'cash_sales', 'cash_receipts', 'card_sales', 'deposits', 'expected_cash', 'counted_cash',
                      'difference', 'close_notes', 'closed_at', 'closed_by', 'close_date', 'close_cost_center_id',
                      'close_business_line_id', 'close_project_id', 'close_entry_id', 'updated_at', 'updated_by', 'version',
                      'reviewed_by', 'reviewed_at', 'review_reason', 'shortage_bearer', 'shortage_repayments'];
  -- BR-POS-007: what a review's confirmation sets; everything else the count froze stays.
  confirm text[] := ARRAY['status', 'close_entry_id', 'reviewed_by', 'reviewed_at', 'review_reason', 'updated_at', 'updated_by',
                          'version', 'shortage_bearer'];
  t   record;
  lim bigint;
  term record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ABIERTA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_session %: a session is inserted ABIERTA at version 1 (BR-POS-001)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-POS-010 (slice 15b): a new session names an active terminal of its own branch, shared until the commit so that a
    -- deactivation waits for the opening and then sees the session.
    IF NEW.terminal_id IS NULL THEN
      RAISE EXCEPTION 'cash_session %: a session is opened on a terminal (BR-POS-010)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT branch_id, status INTO term FROM public.cash_terminal
     WHERE tenant_id = NEW.tenant_id AND id = NEW.terminal_id FOR SHARE;
    IF NOT FOUND OR term.status <> 'ACTIVA' OR term.branch_id <> NEW.branch_id THEN
      RAISE EXCEPTION 'cash_session %: its terminal is an active terminal of its branch (BR-POS-010)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- BR-POS-001, BR-POS-007: a close (to CERRADA within the limit, to EN_REVISION above it), a review's confirmation
  -- (EN_REVISION to CERRADA) or its rejection (EN_REVISION to ABIERTA, the count discarded by the table's checks).
  IF NOT ((OLD.status = 'ABIERTA' AND NEW.status IN ('CERRADA', 'EN_REVISION'))
          OR (OLD.status = 'EN_REVISION' AND NEW.status IN ('CERRADA', 'ABIERTA'))) THEN
    RAISE EXCEPTION 'cash_session %: % to % is not a change of BR-POS-001', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'EN_REVISION' AND NEW.status = 'CERRADA'
     AND ((to_jsonb(NEW) - confirm) IS DISTINCT FROM (to_jsonb(OLD) - confirm) OR NEW.reviewed_by IS NULL) THEN
    RAISE EXCEPTION 'cash_session %: a review''s confirmation sets only its entry and its review, keeping the count (BR-POS-007)',
      OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'cash_session %: a close changes only its own columns (BR-POS-006)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'cash_session %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- A review (BR-POS-007) changes no figure: the count froze them when the session left ABIERTA. Who reviews, confirming or
  -- rejecting, is neither its cashier nor who counted it, and a confirmation names that person as its reviewer.
  IF OLD.status = 'EN_REVISION' THEN
    IF NEW.updated_by IS NULL OR NEW.updated_by = OLD.cashier_id OR NEW.updated_by = OLD.closed_by
       OR (NEW.status = 'CERRADA' AND NEW.updated_by IS DISTINCT FROM NEW.reviewed_by) THEN
      RAISE EXCEPTION 'cash_session %: its cashier or who counted it does not review it (BR-POS-007)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- BR-POS-007: a close is not a review.
  IF NEW.reviewed_by IS NOT NULL THEN
    RAISE EXCEPTION 'cash_session %: a close carries no review (BR-POS-007)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-008: who counts is the cashier, unless the cashier is no longer an active user holding cash.operate; and who counts
  -- is who writes the close.
  IF NEW.closed_by IS DISTINCT FROM NEW.updated_by THEN
    RAISE EXCEPTION 'cash_session %: the close is written by who counted it (BR-POS-008)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.closed_by IS DISTINCT FROM OLD.cashier_id AND public.cash_session_cashier_operates(OLD.tenant_id, OLD.cashier_id) THEN
    RAISE EXCEPTION 'cash_session %: only its cashier closes it while the cashier can (BR-POS-008)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-007: within the company's limit (10000 cents without a row) the close ends it; above it the close waits for review.
  -- The setting's row is shared, so a change of the limit waits for the close, which read the same value; a company's first
  -- setting committed between the application's read (no row: the default) and this one is refused here, failing closed (db-reviewer
  -- 2026-11-26, I2: rare, the close is sent again).
  SELECT difference_limit INTO lim FROM public.cash_setting WHERE tenant_id = OLD.tenant_id FOR SHARE;
  lim := coalesce(lim, 10000);
  IF (NEW.status = 'CERRADA') IS DISTINCT FROM (abs(NEW.difference) <= lim) THEN
    RAISE EXCEPTION 'cash_session %: a difference of % against a limit of % closes as % (BR-POS-007)', OLD.number,
      NEW.difference, lim, CASE WHEN abs(NEW.difference) <= lim THEN 'CERRADA' ELSE 'EN_REVISION' END
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-013 (D4, slice 15b): a shortage that posts at the close, within the limit, is the company's; only a reviewer puts one on
  -- the cashier.
  IF NEW.status = 'CERRADA' AND NEW.difference < 0 AND NEW.shortage_bearer IS DISTINCT FROM 'COMPANY' THEN
    RAISE EXCEPTION 'cash_session %: a shortage closed within the limit is borne by the company (BR-POS-013)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- The UPDATE holds the session's row, which every writer of a counted document holds FOR SHARE: the sums are read after it.
  SELECT * INTO t FROM public.cash_session_totals(OLD.tenant_id, OLD.id);
  IF NEW.cash_sales IS DISTINCT FROM t.cash_sales OR NEW.cash_receipts IS DISTINCT FROM t.cash_receipts
     OR NEW.card_sales IS DISTINCT FROM t.card_sales OR NEW.deposits IS DISTINCT FROM t.deposits
     OR NEW.shortage_repayments IS DISTINCT FROM t.shortage_repayments THEN
    RAISE EXCEPTION 'cash_session %: the close freezes the totals of its live documents (cash %, receipts %, card %, deposits %, repayments %) (BR-POS-006, BR-POS-014)',
      OLD.number, t.cash_sales, t.cash_receipts, t.card_sales, t.deposits, t.shortage_repayments USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-006, BR-SAL-011: no close while a counted sale is still pending certification or cancellation (UC-POS-005 E5).
  IF t.pending > 0 THEN
    RAISE EXCEPTION 'cash_session %: % counted sale(s) still pending certification or cancellation (BR-POS-006)', OLD.number, t.pending
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 8 ---------------------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION cash_deposit_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
  t  record;
BEGIN
  SELECT status, cashier_id, opening_float, number INTO s FROM public.cash_session
   WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR NO KEY UPDATE;
  -- BR-POS-002 (2026-11-26, a closed session's deposit): a closed session takes, from anyone the application lets deposit (its
  -- cashier, or who holds cash.read and cash.operate), at most what remains to deposit, and the deposit is marked as made after the
  -- close; an open one only from its cashier, as before; a session in review none.
  IF s.status = 'CERRADA' THEN
    IF NEW.amount > coalesce(public.cash_session_to_deposit(NEW.tenant_id, NEW.cash_session_id), -1) THEN
      RAISE EXCEPTION 'cash_deposit: % is above what remains to deposit % of closed session % (BR-POS-002)', NEW.amount,
        public.cash_session_to_deposit(NEW.tenant_id, NEW.cash_session_id), s.number USING ERRCODE = 'check_violation';
    END IF;
    NEW.after_close := true;
  ELSIF s.status IS DISTINCT FROM 'ABIERTA' OR s.cashier_id IS DISTINCT FROM NEW.created_by THEN
    RAISE EXCEPTION 'cash_deposit: a deposit is made by the cashier of an open session (BR-POS-001, BR-POS-002)'
      USING ERRCODE = 'check_violation';
  ELSE
    NEW.after_close := false;
  END IF;
  SELECT * INTO t FROM public.cash_session_totals(NEW.tenant_id, NEW.cash_session_id);
  -- BR-POS-002 (fix round 2026-11-26, M1 (a)): only the documents' cash is deposited, never the opening float; since slice 15b
  -- stage 5 the repayments counted in the session are documents' cash (BR-POS-014).
  IF s.status = 'ABIERTA' AND NEW.amount > t.cash_sales + t.cash_receipts + t.shortage_repayments - t.deposits THEN
    RAISE EXCEPTION 'cash_deposit: % is above the document cash % of session % (BR-POS-002)', NEW.amount,
      t.cash_sales + t.cash_receipts + t.shortage_repayments - t.deposits, s.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.system_account a
                  WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CASH' AND a.account_id = NEW.credit_account_id) THEN
    RAISE EXCEPTION 'cash_deposit: a deposit credits the account the CASH role names (BR-POS-002)' USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                  WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.ledger_account_id = NEW.debit_account_id
                    AND b.active AND b.currency = 'GTQ') THEN
    RAISE EXCEPTION 'cash_deposit: a deposit debits the ledger account of its active bank account in GTQ (BR-POS-002)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- isolation and grants ------------------------------------------------------------------------------------------
ALTER TABLE cash_shortage_repayment ENABLE ROW LEVEL SECURITY;
ALTER TABLE cash_shortage_repayment FORCE ROW LEVEL SECURITY;
CREATE POLICY cash_shortage_repayment_isolation ON cash_shortage_repayment
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-POS-017 inserts a repayment (status and version take their defaults); UC-POS-019 voids it. Nothing deletes one. The close
-- (UC-POS-005) freezes the session's repayments and a review's rejection puts them back to 0 (UC-POS-007).
GRANT SELECT ON cash_shortage_repayment TO bba_app;
GRANT INSERT (id, tenant_id, number, debtor_id, cash_session_id, repayment_date, amount, reason, cost_center_id, business_line_id,
  project_id, debit_account_id, credit_account_id, entry_id, created_at, created_by, updated_at, updated_by)
  ON cash_shortage_repayment TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON cash_shortage_repayment TO bba_app;
GRANT UPDATE (shortage_repayments) ON cash_session TO bba_app;
