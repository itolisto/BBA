-- The point of sale's cash sessions (sesiones de caja) and their deposits; the sales and receipts a session counts. Owning module:
-- sales (package sales.pos). Implements: UC-POS-001..006, and the 7d changes of UC-SAL-003 (a cash sale in Caja or by card names
-- its issuer's open session; a card sale debits the CARD_RECEIVABLES account; the cash tendered), UC-SAL-009 (a cash receipt names
-- its recorder's open session), UC-SAL-004 and UC-SAL-010 (a counted document's void); BR-POS-001 (the session, one open per
-- cashier and branch), BR-POS-002 (the deposit), BR-POS-003 (the card form, the cash tendered), BR-POS-004 (what a session
-- counts), BR-POS-005 (the frozen figures), BR-POS-006 (the close and its difference), BR-APR-007 (a deposit is not voided by its
-- author), BR-TRE-008 (a deposit marks its bank account used), BR-JRN-014, BR-NUM-002 (`CAJ-YYYY-NNNNNN`).
--
-- The database keeps the invariants for every writer, the owner role included (TC-POS-005-12, TC-POS-004-09, TC-POS-006-08 and
-- TC-POS-003-05 break each one):
-- - cash_session_guard: a session is inserted ABIERTA at version 1 with none of the close's columns, its cashier its creator; the
--   only change is ABIERTA to CERRADA, setting the close's columns and the standard ones, the version one higher; every other
--   column is frozen; CERRADA is terminal; no delete. At that change the frozen totals (cash sales, cash receipts, card sales,
--   deposits) must be the sums of the session's live documents then (cash_session_totals), so a close cannot freeze figures of
--   its own choosing. The table checks keep the close's columns set exactly when CERRADA, expected_cash = opening_float +
--   cash_sales + cash_receipts - deposits, difference = counted_cash - expected_cash, a note with a difference, closed_by the
--   cashier, the close's entry exactly when the difference is not zero, and the close's dimensions only with one; and no close
--   while a counted sale is still pending certification (UC-POS-005 E5).
-- - cash_session_open_key: one ABIERTA session per cashier and branch (BR-POS-001), also when two openings run at once.
-- - cash_session_check (deferred, at commit, on the session) and journal_entry_cash_session_tg (deferred, on journal_entry, WHEN
--   document_type = 'CASH_SESSION'): the session and its close entry agree (cash_session_entry_agrees): the entry is its own,
--   POSTED, of type EG for a shortage and IN for an overage, dated the close date, of two lines of the difference's absolute value,
--   line 1 on the CASH role's account and line 2 on the CASH_DIFFERENCE role's (both named, on two different accounts), both with
--   the session's branch and the close's
--   dimensions; no entry names a session that does not name it back, and the entry is never voided (BR-JRN-014).
-- - cash_deposit_guard: a deposit is inserted PENDIENTE_CONCILIACION at version 1; the only change is to ANULADO with its reason,
--   who and when, only while its session is ABIERTA and never by its author (BR-APR-007); ANULADO is terminal; every other column
--   is frozen; no delete.
-- - cash_deposit_insert_check: a deposit fits the drawer: its session, locked FOR NO KEY UPDATE, is ABIERTA and its cashier made
--   the deposit; the amount is not above the session's expected cash then (BR-POS-002); it credits the account the CASH role
--   names then and debits the ledger account of its bank account, active and in GTQ.
-- - cash_deposit_check (deferred, on the deposit) and journal_entry_cash_deposit_tg (deferred, on journal_entry, WHEN
--   document_type = 'CASH_DEPOSIT'): the deposit and its entry agree (cash_deposit_entry_agrees): POSTED while
--   PENDIENTE_CONCILIACION and VOIDED once ANULADO, its own (SALES, IN, CASH_DEPOSIT, MAIN), dated the deposit date, of the amount,
--   its reference the slip reference, line 1 the debit on debit_account_id and line 2 the credit on credit_account_id, both with
--   the session's branch and no other dimension; its bank account has movements and still names debit_account_id (BR-TRE-008).
-- - sale_insert_check (new) and receipt_insert_check (replaced): a sale received in CASH or CARD, and an EFECTIVO receipt, names an
--   ABIERTA session of its creator, read FOR SHARE, at the sale's branch (BR-POS-004); a CARD sale debits the account the
--   CARD_RECEIVABLES role names then (BR-POS-003). On insert only: the sales and receipts issued before 7d name no session.
-- - cash_session_document_lock (sale_cash_session_lock_tg, receipt_cash_session_lock_tg): the annulment of a counted sale or
--   receipt holds its session FOR SHARE, for every writer (BR-POS-005).
--   With the two halves on journal_entry, the tenth and eleventh triggers on a lower module's table that name an upper module's
--   table (db/CLAUDE.md, "BBA addition").
--
-- The expected cash of an open session is computed, never stored (UseCase-POS.md, "Entities", and the db-reviewer's verdict on
-- db/CLAUDE.md "Counters" rule 1 recorded below): cash_session_totals reads the session's live documents through the partial
-- indexes below, in a statement of its own after the caller has locked the session (a sum in the locking statement could miss a
-- document whose commit released the lock: under READ COMMITTED a statement's snapshot is taken before its lock wait). The
-- function is VOLATILE, so each of its reads takes a fresh snapshot.
--
-- Lock order of every writer (UseCase-POS.md, "Lock order"). Open: the branch FOR SHARE, the CAJ counter, the insert. Deposit: the
-- session FOR NO KEY UPDATE, its expected cash, the bank account (markUsed or FOR SHARE), the posting (accounts, branch, period,
-- IN counter), the insert. A deposit's void: the session FOR NO KEY UPDATE, the deposit FOR NO KEY UPDATE, the void of the entry
-- (period, AJ counter, entry). Close: the session FOR NO KEY UPDATE, its documents read, with a difference the posting (accounts,
-- dimensions, period, IN or EG counter), the update. A counted sale's issue takes the session FOR SHARE after the customer and the
-- dimensions and before the VTA counter; a counted sale's reversal after the sale; a cash receipt after its sales and the customer
-- and before the REC counter; a cash receipt's void after the receipt, its sales and the customer. The only writers that take the
-- session FOR NO KEY UPDATE take nothing a FOR SHARE holder took before the session, so no cycle.
--
-- received_in is filled on the sales already issued (BANK_ACCOUNT where bank_account_id is set, else CASH): sale is under forced
-- RLS and a migration cannot list tenants, so FORCE is lifted for that statement only, and the sale's guard (which refuses any
-- change that is not a FEL transition) and its deferred check (which would rerun every agreement check per row) are suspended for
-- it; all three come back before the migration ends (the precedent of V20261119110000). sale_received_in_condition_ck is then
-- added validated, so a backfill that reached no row fails the migration instead of passing silently.
--
-- Standard columns: cash_session, cash_deposit.

-- ---- cash_session ----------------------------------------------------------------------------------------------------------------

CREATE TABLE cash_session (
  id                      uuid        PRIMARY KEY,
  tenant_id               uuid        NOT NULL REFERENCES tenant (id),
  number                  text        COLLATE "C" NOT NULL CONSTRAINT cash_session_number_ck CHECK (number ~ '^CAJ-[0-9]{4}-[0-9]{6,7}$'),
  branch_id               uuid        NOT NULL,
  -- The user who opened it (BR-POS-001); equal to created_by.
  cashier_id              uuid        NOT NULL,
  -- The business date (Guatemala) of the opening; the number's year.
  opening_date            date        NOT NULL CONSTRAINT cash_session_opening_date_ck CHECK (opening_date >= DATE '2026-01-01'),
  opened_at               timestamptz NOT NULL,
  -- Cents: the float in the drawer at the opening (BR-POS-001: 0 or more, 0 by default; at most Q1,000,000.00).
  opening_float           bigint      NOT NULL CONSTRAINT cash_session_opening_float_ck CHECK (opening_float BETWEEN 0 AND 100000000),
  status                  text        NOT NULL DEFAULT 'ABIERTA' CONSTRAINT cash_session_status_ck CHECK (status IN ('ABIERTA', 'CERRADA')),
  -- Set exactly at the close (BR-POS-006): the session's totals then, in cents.
  cash_sales              bigint      CONSTRAINT cash_session_cash_sales_ck CHECK (cash_sales >= 0),
  cash_receipts           bigint      CONSTRAINT cash_session_cash_receipts_ck CHECK (cash_receipts >= 0),
  card_sales              bigint      CONSTRAINT cash_session_card_sales_ck CHECK (card_sales >= 0),
  deposits                bigint      CONSTRAINT cash_session_deposits_ck CHECK (deposits >= 0),
  -- May be below 0: a counted document voided after its cash was deposited (BR-POS-005).
  expected_cash           bigint,
  counted_cash            bigint      CONSTRAINT cash_session_counted_cash_ck CHECK (counted_cash BETWEEN 0 AND 100000000000),
  difference              bigint,
  close_notes             text        CONSTRAINT cash_session_close_notes_ck
                                        CHECK (btrim(close_notes) = close_notes AND char_length(close_notes) BETWEEN 1 AND 500),
  closed_at               timestamptz,
  closed_by               uuid,
  close_date              date,
  close_cost_center_id    uuid,
  close_business_line_id  uuid,
  close_project_id        uuid,
  close_entry_id          uuid,
  created_at              timestamptz NOT NULL DEFAULT now(),
  created_by              uuid        NOT NULL,
  updated_at              timestamptz NOT NULL DEFAULT now(),
  updated_by              uuid,
  version                 bigint      NOT NULL DEFAULT 1,
  -- BR-NUM-002: the number's year is the opening date's.
  CONSTRAINT cash_session_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM opening_date)::integer),
  CONSTRAINT cash_session_cashier_ck CHECK (cashier_id = created_by),
  -- BR-POS-006: the close's figures exactly when CERRADA; none of the close's columns while ABIERTA.
  CONSTRAINT cash_session_close_ck CHECK (
    (status = 'CERRADA' AND cash_sales IS NOT NULL AND cash_receipts IS NOT NULL AND card_sales IS NOT NULL AND deposits IS NOT NULL
     AND expected_cash IS NOT NULL AND counted_cash IS NOT NULL AND difference IS NOT NULL AND closed_at IS NOT NULL
     AND closed_by IS NOT NULL AND close_date IS NOT NULL)
    OR (status = 'ABIERTA' AND cash_sales IS NULL AND cash_receipts IS NULL AND card_sales IS NULL AND deposits IS NULL
        AND expected_cash IS NULL AND counted_cash IS NULL AND difference IS NULL AND close_notes IS NULL AND closed_at IS NULL
        AND closed_by IS NULL AND close_date IS NULL AND close_cost_center_id IS NULL AND close_business_line_id IS NULL
        AND close_project_id IS NULL AND close_entry_id IS NULL)),
  CONSTRAINT cash_session_expected_ck CHECK (expected_cash = opening_float + cash_sales + cash_receipts - deposits),
  CONSTRAINT cash_session_difference_ck CHECK (difference = counted_cash - expected_cash),
  CONSTRAINT cash_session_notes_ck CHECK (difference = 0 OR close_notes IS NOT NULL),
  CONSTRAINT cash_session_closed_by_ck CHECK (closed_by = cashier_id),
  CONSTRAINT cash_session_close_date_ck CHECK (close_date >= opening_date),
  -- The close's entry exactly when there is a difference to post; the close's dimensions only for that entry.
  CONSTRAINT cash_session_entry_ck CHECK ((close_entry_id IS NOT NULL) = (difference IS NOT NULL AND difference <> 0)),
  CONSTRAINT cash_session_close_dimensions_ck CHECK (
    difference <> 0 OR (close_cost_center_id IS NULL AND close_business_line_id IS NULL AND close_project_id IS NULL)),
  CONSTRAINT cash_session_tenant_id_uq UNIQUE (tenant_id, id),
  -- The number sort of UC-POS-001, and BR-NUM-002's uniqueness.
  CONSTRAINT cash_session_number_key UNIQUE (tenant_id, number),
  CONSTRAINT cash_session_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT cash_session_cost_center_fk FOREIGN KEY (tenant_id, close_cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT cash_session_business_line_fk FOREIGN KEY (tenant_id, close_business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT cash_session_project_fk FOREIGN KEY (tenant_id, close_project_id) REFERENCES project (tenant_id, id),
  CONSTRAINT cash_session_entry_fk FOREIGN KEY (tenant_id, close_entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- UC-POS-001's default sort (opened at, then number, then id, descending) and its date range.
CREATE INDEX cash_session_opened_idx ON cash_session (tenant_id, opened_at, id);
-- The opening-date range of UC-POS-001 (`from`, `to`): the design named cash_session_opened_idx for it, but the filter is on the
-- business date, which that index does not hold (db-reviewer 2026-11-26, W4).
CREATE INDEX cash_session_opening_date_idx ON cash_session (tenant_id, opening_date, id);
-- A cashier's own sessions (UC-POS-001 for cash.operate, `mine`, A2) and the cashier filter.
CREATE INDEX cash_session_cashier_idx ON cash_session (tenant_id, cashier_id, opened_at, id);
-- The branch filter of UC-POS-001, and the branch's foreign key.
CREATE INDEX cash_session_branch_idx ON cash_session (tenant_id, branch_id, opened_at, id);
-- BR-POS-001: one open session per cashier and branch; and the lookup of the issuer's open session (UC-SAL-003, UC-SAL-009).
CREATE UNIQUE INDEX cash_session_open_key ON cash_session (tenant_id, cashier_id, branch_id) WHERE status = 'ABIERTA';
-- One session per close entry; also the entry's foreign key.
CREATE UNIQUE INDEX cash_session_close_entry_key ON cash_session (tenant_id, close_entry_id) WHERE close_entry_id IS NOT NULL;
-- The foreign keys of the close's dimensions.
CREATE INDEX cash_session_cost_center_idx ON cash_session (tenant_id, close_cost_center_id) WHERE close_cost_center_id IS NOT NULL;
CREATE INDEX cash_session_business_line_idx ON cash_session (tenant_id, close_business_line_id)
  WHERE close_business_line_id IS NOT NULL;
CREATE INDEX cash_session_project_idx ON cash_session (tenant_id, close_project_id) WHERE close_project_id IS NOT NULL;

-- ---- cash_deposit ----------------------------------------------------------------------------------------------------------------

CREATE TABLE cash_deposit (
  id                 uuid        PRIMARY KEY,
  tenant_id          uuid        NOT NULL REFERENCES tenant (id),
  cash_session_id    uuid        NOT NULL,
  bank_account_id    uuid        NOT NULL,
  -- Read at the deposit (BR-POS-002): the bank account's ledger account, and the CASH role's account.
  debit_account_id   uuid        NOT NULL,
  credit_account_id  uuid        NOT NULL,
  -- The business date (Guatemala) of the deposit; its entry's date.
  deposit_date       date        NOT NULL CONSTRAINT cash_deposit_date_ck CHECK (deposit_date >= DATE '2026-01-01'),
  -- Cents: a journal line is at most Q10,000,000,000.00 (BR-JRN-012).
  amount             bigint      NOT NULL CONSTRAINT cash_deposit_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  -- The deposit slip's number, trimmed (a bank movement's reference's characters, BR-TRE-004).
  slip_reference     text        NOT NULL CONSTRAINT cash_deposit_slip_reference_ck
                                   CHECK (slip_reference ~ '^[A-Za-z0-9/ -]{1,30}$' AND btrim(slip_reference) = slip_reference),
  -- The reconciliation's status comes with increment 10.
  status             text        NOT NULL DEFAULT 'PENDIENTE_CONCILIACION' CONSTRAINT cash_deposit_status_ck
                                   CHECK (status IN ('PENDIENTE_CONCILIACION', 'ANULADO')),
  entry_id           uuid        NOT NULL,
  void_reason        text        CONSTRAINT cash_deposit_void_reason_ck
                                   CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500),
  voided_at          timestamptz,
  voided_by          uuid,
  created_at         timestamptz NOT NULL DEFAULT now(),
  created_by         uuid        NOT NULL,
  updated_at         timestamptz NOT NULL DEFAULT now(),
  updated_by         uuid,
  version            bigint      NOT NULL DEFAULT 1,
  CONSTRAINT cash_deposit_void_ck CHECK (
    (status = 'ANULADO') = (void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)
    AND (status = 'ANULADO' OR (void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL))),
  CONSTRAINT cash_deposit_tenant_id_uq UNIQUE (tenant_id, id),
  -- One deposit per entry (ADR-0016); also the entry's foreign key.
  CONSTRAINT cash_deposit_entry_key UNIQUE (tenant_id, entry_id),
  CONSTRAINT cash_deposit_session_fk FOREIGN KEY (tenant_id, cash_session_id) REFERENCES cash_session (tenant_id, id),
  CONSTRAINT cash_deposit_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT cash_deposit_debit_account_fk FOREIGN KEY (tenant_id, debit_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT cash_deposit_credit_account_fk FOREIGN KEY (tenant_id, credit_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT cash_deposit_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- A session's deposits in order (UC-POS-002), its deposits' total (the expected cash), and the session's foreign key. The status
-- is included beside the amount (the design names the amount only) so the total of the live ones reads the index alone.
CREATE INDEX cash_deposit_session_idx ON cash_deposit (tenant_id, cash_session_id, created_at, id) INCLUDE (amount, status);
-- The foreign keys of the bank account and the two accounts.
CREATE INDEX cash_deposit_bank_account_idx ON cash_deposit (tenant_id, bank_account_id);
CREATE INDEX cash_deposit_debit_account_idx ON cash_deposit (tenant_id, debit_account_id);
CREATE INDEX cash_deposit_credit_account_idx ON cash_deposit (tenant_id, credit_account_id);

-- ---- what a session counts: the sale's and the receipt's columns -----------------------------------------------------------------

-- BR-POS-003, BR-POS-004: where a cash sale was received, the session that counts a CASH or CARD one, and the cash tendered.
ALTER TABLE sale
  ADD COLUMN received_in      text   CONSTRAINT sale_received_in_ck CHECK (received_in IN ('CASH', 'CARD', 'BANK_ACCOUNT')),
  ADD COLUMN cash_session_id  uuid,
  ADD COLUMN cash_tendered    bigint CONSTRAINT sale_cash_tendered_ck CHECK (cash_tendered BETWEEN 1 AND 1000000000000);

-- The sales already issued (the local and test stacks; there is no production yet): BANK_ACCOUNT where a bank account is named,
-- else CASH, on every CONTADO sale. See the header for why FORCE and the two triggers are suspended for this statement.
ALTER TABLE sale NO FORCE ROW LEVEL SECURITY;
ALTER TABLE sale DISABLE TRIGGER sale_guard_tg;
ALTER TABLE sale DISABLE TRIGGER sale_check_tg;
UPDATE sale SET received_in = CASE WHEN bank_account_id IS NOT NULL THEN 'BANK_ACCOUNT' ELSE 'CASH' END WHERE condition = 'CONTADO';
ALTER TABLE sale ENABLE TRIGGER sale_check_tg;
ALTER TABLE sale ENABLE TRIGGER sale_guard_tg;
ALTER TABLE sale FORCE ROW LEVEL SECURITY;

ALTER TABLE sale
  -- Set exactly on CONTADO (validated: every sale passes after the backfill).
  ADD CONSTRAINT sale_received_in_condition_ck CHECK ((condition = 'CONTADO') = (received_in IS NOT NULL)),
  ADD CONSTRAINT sale_received_in_bank_ck CHECK ((received_in IS NOT DISTINCT FROM 'BANK_ACCOUNT') = (bank_account_id IS NOT NULL)),
  -- Only a CASH or CARD sale names a session; the sales issued before 7d name none, so the insert check requires it, not this.
  ADD CONSTRAINT sale_cash_session_ck CHECK (cash_session_id IS NULL OR coalesce(received_in IN ('CASH', 'CARD'), false)),
  -- BR-POS-003: the cash tendered only on a sale received in CASH, at least its total.
  ADD CONSTRAINT sale_cash_tendered_kind_ck CHECK (
    cash_tendered IS NULL OR coalesce(received_in = 'CASH' AND cash_tendered >= total, false)),
  ADD CONSTRAINT sale_cash_session_fk FOREIGN KEY (tenant_id, cash_session_id) REFERENCES cash_session (tenant_id, id);

-- A session's sales in order (UC-POS-002), its figures (cash_session_totals: the CASH and CARD totals of the live ones and the
-- count still pending certification), and the session's foreign key. fel_status is included beside the design's three columns for
-- that count.
CREATE INDEX sale_cash_session_idx ON sale (tenant_id, cash_session_id, created_at, id) INCLUDE (received_in, status, fel_status, total)
  WHERE cash_session_id IS NOT NULL;

-- BR-POS-004: the session that counts an EFECTIVO receipt (set exactly on those recorded from 7d, by the insert check).
ALTER TABLE receipt
  ADD COLUMN cash_session_id uuid,
  ADD CONSTRAINT receipt_cash_session_ck CHECK (cash_session_id IS NULL OR form = 'EFECTIVO'),
  ADD CONSTRAINT receipt_cash_session_fk FOREIGN KEY (tenant_id, cash_session_id) REFERENCES cash_session (tenant_id, id);

-- A session's receipts in order (UC-POS-002), the total of the posted ones, and the session's foreign key.
CREATE INDEX receipt_cash_session_idx ON receipt (tenant_id, cash_session_id, created_at, id) INCLUDE (status, amount)
  WHERE cash_session_id IS NOT NULL;

-- ---- the expected cash -----------------------------------------------------------------------------------------------------------

-- BR-POS-001, BR-POS-004, BR-POS-005: the totals of a session's live documents now: its EMITIDA sales received in CASH and in CARD,
-- its CONTABILIZADO receipts, its deposits not ANULADO, and how many of its sales are still PENDIENTE (which hold the close,
-- BR-POS-006). The expected cash is opening_float + cash_sales + cash_receipts - deposits. VOLATILE (the default), so each read
-- takes a fresh snapshot: the callers lock the session first, in a statement of their own, and read this after.
CREATE FUNCTION cash_session_totals(p_tenant uuid, p_session uuid,
  OUT cash_sales bigint, OUT cash_receipts bigint, OUT card_sales bigint, OUT deposits bigint, OUT pending bigint)
LANGUAGE sql
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT
    coalesce((SELECT sum(s.total) FROM public.sale s
               WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'CASH' AND s.status = 'EMITIDA'), 0)::bigint,
    coalesce((SELECT sum(r.amount) FROM public.receipt r
               WHERE r.tenant_id = p_tenant AND r.cash_session_id = p_session AND r.status = 'CONTABILIZADO'), 0)::bigint,
    coalesce((SELECT sum(s.total) FROM public.sale s
               WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'CARD' AND s.status = 'EMITIDA'), 0)::bigint,
    coalesce((SELECT sum(d.amount) FROM public.cash_deposit d
               WHERE d.tenant_id = p_tenant AND d.cash_session_id = p_session AND d.status <> 'ANULADO'), 0)::bigint,
    (SELECT count(*) FROM public.sale s
      WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in IN ('CASH', 'CARD') AND s.status = 'EMITIDA'
        AND s.fel_status = 'PENDIENTE')::bigint
$$;

-- ---- the session's guards --------------------------------------------------------------------------------------------------------

-- BR-POS-001, BR-POS-006, for the owner too: inserted ABIERTA at version 1; the only change is the close, which sets only the
-- close's columns and the update trace, the version one higher, and freezes the totals of the session's live documents now.
CREATE FUNCTION cash_session_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[] := ARRAY['status', 'cash_sales', 'cash_receipts', 'card_sales', 'deposits', 'expected_cash', 'counted_cash',
                      'difference', 'close_notes', 'closed_at', 'closed_by', 'close_date', 'close_cost_center_id',
                      'close_business_line_id', 'close_project_id', 'close_entry_id', 'updated_at', 'updated_by', 'version'];
  t   record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ABIERTA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_session %: a session is inserted ABIERTA at version 1 (BR-POS-001)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'ABIERTA' AND NEW.status = 'CERRADA') THEN
    RAISE EXCEPTION 'cash_session %: % to % is not a change of BR-POS-001', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'cash_session %: a close changes only its own columns (BR-POS-006)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'cash_session %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- The UPDATE holds the session's row, which every writer of a counted document holds FOR SHARE: the sums are read after it.
  SELECT * INTO t FROM public.cash_session_totals(OLD.tenant_id, OLD.id);
  IF NEW.cash_sales IS DISTINCT FROM t.cash_sales OR NEW.cash_receipts IS DISTINCT FROM t.cash_receipts
     OR NEW.card_sales IS DISTINCT FROM t.card_sales OR NEW.deposits IS DISTINCT FROM t.deposits THEN
    RAISE EXCEPTION 'cash_session %: the close freezes the totals of its live documents (cash %, receipts %, card %, deposits %) (BR-POS-006)',
      OLD.number, t.cash_sales, t.cash_receipts, t.card_sales, t.deposits USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-006, BR-SAL-011: no close while a counted sale is still pending certification (UC-POS-005 E5).
  IF t.pending > 0 THEN
    RAISE EXCEPTION 'cash_session %: % counted sale(s) still pending certification (BR-POS-006)', OLD.number, t.pending
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER cash_session_guard_tg BEFORE INSERT OR UPDATE ON cash_session FOR EACH ROW EXECUTE FUNCTION cash_session_guard();
CREATE TRIGGER cash_session_no_delete_tg BEFORE DELETE ON cash_session FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER cash_session_no_truncate_tg BEFORE TRUNCATE ON cash_session FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- The session and its close entry (ADR-0016, BR-JRN-014, BR-POS-006). A session without a difference has no entry (the table
-- check), and the journal's side refuses any entry that names a session not naming it back.
CREATE FUNCTION cash_session_entry_agrees(p_tenant uuid, p_session uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s          record;
  amount     bigint;
  cash       uuid;
  diff       uuid;
BEGIN
  SELECT * INTO s FROM public.cash_session WHERE tenant_id = p_tenant AND id = p_session;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'cash_session %: an entry of a cash session needs its session (BR-JRN-014)', p_session
      USING ERRCODE = 'check_violation';
  END IF;
  IF s.close_entry_id IS NULL THEN
    RETURN;
  END IF;
  amount := abs(s.difference);
  SELECT account_id INTO cash FROM public.system_account WHERE tenant_id = s.tenant_id AND role = 'CASH';
  SELECT account_id INTO diff FROM public.system_account WHERE tenant_id = s.tenant_id AND role = 'CASH_DIFFERENCE';
  -- An unnamed role would make the line comparisons below NULL, and so vacuous; two roles on one account would post nothing.
  IF cash IS NULL OR diff IS NULL OR cash = diff THEN
    RAISE EXCEPTION 'cash_session %: its close entry needs the CASH and CASH_DIFFERENCE roles on two different accounts (BR-POS-006, BR-COA-007)',
      s.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = s.tenant_id AND e.id = s.close_entry_id AND e.origin = 'SALES'
          AND e.type = CASE WHEN s.difference < 0 THEN 'EG' ELSE 'IN' END
          AND e.document_type = 'CASH_SESSION' AND e.document_id = s.id AND e.document_purpose = 'MAIN'
          AND e.entry_date = s.close_date AND e.total = amount AND e.reference = s.number AND e.line_count = 2
          AND e.status = 'POSTED') THEN
    RAISE EXCEPTION 'cash_session %: its close entry must be its own, posted, of the difference''s sign, date and amount (BR-JRN-014, BR-POS-006)',
      s.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = s.tenant_id AND l.entry_id = s.close_entry_id) <> 2
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = s.tenant_id AND l.entry_id = s.close_entry_id
          AND NOT (
            l.branch_id IS NOT DISTINCT FROM s.branch_id AND l.cost_center_id IS NOT DISTINCT FROM s.close_cost_center_id
            AND l.business_line_id IS NOT DISTINCT FROM s.close_business_line_id
            AND l.project_id IS NOT DISTINCT FROM s.close_project_id
            AND ((l.line_no = 1 AND l.account_id = cash
                  AND (CASE WHEN s.difference < 0 THEN l.credit ELSE l.debit END) = amount
                  AND (CASE WHEN s.difference < 0 THEN l.debit ELSE l.credit END) = 0)
                 OR (l.line_no = 2 AND l.account_id = diff
                     AND (CASE WHEN s.difference < 0 THEN l.debit ELSE l.credit END) = amount
                     AND (CASE WHEN s.difference < 0 THEN l.credit ELSE l.debit END) = 0)))) THEN
    RAISE EXCEPTION 'cash_session %: its close entry moves the cash account on line 1 and the cash-difference account on line 2, with the session''s branch and the close''s dimensions (BR-POS-006)',
      s.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION cash_session_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.cash_session_entry_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER cash_session_check_tg
  AFTER INSERT OR UPDATE ON cash_session DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION cash_session_check();

-- The journal's side: an entry naming a cash session is that session's close entry, and agrees with it whenever it is inserted or
-- changes state (a void of the entry is refused at commit: the close entry stays POSTED, BR-JRN-014).
CREATE FUNCTION journal_entry_cash_session_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.cash_session s
                  WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.document_id AND s.close_entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a cash session is that session''s close entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.cash_session_entry_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_cash_session_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'CASH_SESSION') EXECUTE FUNCTION journal_entry_cash_session_check();

-- ---- the deposit's guards --------------------------------------------------------------------------------------------------------

-- BR-POS-002, BR-APR-007, for the owner too: inserted PENDIENTE_CONCILIACION at version 1; the only change is the void, while the
-- session is ABIERTA (read FOR SHARE: a close waits for it), never by its author, changing only its own columns and the update
-- trace, the version one higher.
CREATE FUNCTION cash_deposit_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own     text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
  status  text;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE_CONCILIACION' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_deposit: a deposit is inserted PENDIENTE_CONCILIACION at version 1 (BR-POS-002)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'PENDIENTE_CONCILIACION' AND NEW.status = 'ANULADO') THEN
    RAISE EXCEPTION 'cash_deposit: % to % is not a change of BR-POS-002', OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'cash_deposit: a void changes only its own columns (BR-POS-002)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'cash_deposit: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded the deposit cannot void it (voided_by is set exactly when ANULADO, cash_deposit_void_ck).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'cash_deposit: whoever recorded a deposit cannot void it (BR-APR-007)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT s.status INTO status FROM public.cash_session s WHERE s.tenant_id = OLD.tenant_id AND s.id = OLD.cash_session_id FOR SHARE;
  IF status IS DISTINCT FROM 'ABIERTA' THEN
    RAISE EXCEPTION 'cash_deposit: a deposit is voided only while its session is open (BR-POS-002)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER cash_deposit_guard_tg BEFORE INSERT OR UPDATE ON cash_deposit FOR EACH ROW EXECUTE FUNCTION cash_deposit_guard();
CREATE TRIGGER cash_deposit_no_delete_tg BEFORE DELETE ON cash_deposit FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER cash_deposit_no_truncate_tg BEFORE TRUNCATE ON cash_deposit FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- BR-POS-002, at the insert: the deposit fits the drawer. The session is locked FOR NO KEY UPDATE (as the application's deposit
-- locks it first), and its totals are read after the lock, in a statement of their own.
CREATE FUNCTION cash_deposit_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
  t  record;
BEGIN
  SELECT status, cashier_id, opening_float, number INTO s FROM public.cash_session
   WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR NO KEY UPDATE;
  IF s.status IS DISTINCT FROM 'ABIERTA' OR s.cashier_id IS DISTINCT FROM NEW.created_by THEN
    RAISE EXCEPTION 'cash_deposit: a deposit is made by the cashier of an open session (BR-POS-001, BR-POS-002)'
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT * INTO t FROM public.cash_session_totals(NEW.tenant_id, NEW.cash_session_id);
  IF NEW.amount > s.opening_float + t.cash_sales + t.cash_receipts - t.deposits THEN
    RAISE EXCEPTION 'cash_deposit: % is above the expected cash % of session % (BR-POS-002)', NEW.amount,
      s.opening_float + t.cash_sales + t.cash_receipts - t.deposits, s.number USING ERRCODE = 'check_violation';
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

CREATE TRIGGER cash_deposit_insert_check_tg BEFORE INSERT ON cash_deposit FOR EACH ROW EXECUTE FUNCTION cash_deposit_insert_check();

-- The deposit and its entry (ADR-0016, BR-JRN-014, BR-POS-002, BR-TRE-008).
CREATE FUNCTION cash_deposit_entry_agrees(p_tenant uuid, p_deposit uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  d       record;
  branch  uuid;
BEGIN
  SELECT * INTO d FROM public.cash_deposit WHERE tenant_id = p_tenant AND id = p_deposit;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'cash_deposit %: an entry of a deposit needs its deposit (BR-JRN-014)', p_deposit USING ERRCODE = 'check_violation';
  END IF;
  SELECT s.branch_id INTO branch FROM public.cash_session s WHERE s.tenant_id = d.tenant_id AND s.id = d.cash_session_id;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = d.tenant_id AND e.id = d.entry_id AND e.origin = 'SALES' AND e.type = 'IN'
          AND e.document_type = 'CASH_DEPOSIT' AND e.document_id = d.id AND e.document_purpose = 'MAIN'
          AND e.entry_date = d.deposit_date AND e.total = d.amount AND e.reference = d.slip_reference AND e.line_count = 2
          AND e.status = CASE d.status WHEN 'PENDIENTE_CONCILIACION' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'cash_deposit %: its entry must be its own, of its date, amount and slip, posted while pending and voided once annulled (BR-JRN-014, BR-POS-002)',
      d.slip_reference USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = d.tenant_id AND l.entry_id = d.entry_id) <> 2
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = d.tenant_id AND l.entry_id = d.entry_id
          AND NOT (
            l.branch_id IS NOT DISTINCT FROM branch AND l.cost_center_id IS NULL AND l.business_line_id IS NULL
            AND l.project_id IS NULL
            AND ((l.line_no = 1 AND l.account_id = d.debit_account_id AND l.debit = d.amount AND l.credit = 0)
                 OR (l.line_no = 2 AND l.account_id = d.credit_account_id AND l.credit = d.amount AND l.debit = 0)))) THEN
    RAISE EXCEPTION 'cash_deposit %: its entry debits the bank''s account on line 1 and credits the cash account on line 2, with the session''s branch (BR-POS-002)',
      d.slip_reference USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.bank_account b
        WHERE b.tenant_id = d.tenant_id AND b.id = d.bank_account_id AND b.has_movements
          AND b.ledger_account_id = d.debit_account_id) THEN
    RAISE EXCEPTION 'cash_deposit %: its bank account is marked as having movements and still names the account it debited (BR-TRE-008)',
      d.slip_reference USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION cash_deposit_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.cash_deposit_entry_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER cash_deposit_check_tg
  AFTER INSERT OR UPDATE ON cash_deposit DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION cash_deposit_check();

-- The journal's side: an entry naming a deposit is that deposit's entry, and agrees with it whenever it is inserted or changes
-- state (a void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_cash_deposit_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.cash_deposit d
                  WHERE d.tenant_id = NEW.tenant_id AND d.id = NEW.document_id AND d.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a deposit is that deposit''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.cash_deposit_entry_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_cash_deposit_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'CASH_DEPOSIT') EXECUTE FUNCTION journal_entry_cash_deposit_check();

-- ---- a counted document belongs to an open session of its author (BR-POS-004) --------------------------------------------------

-- New: at the insert of a sale. A CASH or CARD sale names an ABIERTA session of its issuer at its branch, read FOR SHARE (a close
-- or a deposit waits for the sale, and the sale for them); a CARD sale debits the account the CARD_RECEIVABLES role names now
-- (BR-POS-003). Not on update: the sales issued before 7d name no session.
CREATE FUNCTION sale_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s record;
BEGIN
  IF NEW.received_in IN ('CASH', 'CARD') THEN
    SELECT status, cashier_id, branch_id INTO s FROM public.cash_session
     WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR SHARE;
    IF s.status IS DISTINCT FROM 'ABIERTA' OR s.cashier_id IS DISTINCT FROM NEW.created_by OR s.branch_id IS DISTINCT FROM NEW.branch_id THEN
      RAISE EXCEPTION 'sale %: a sale received in cash or by card names an open cash session of its issuer at its branch (BR-POS-004)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.received_in = 'CARD' AND NOT EXISTS (
       SELECT 1 FROM public.system_account a
        WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CARD_RECEIVABLES' AND a.account_id = NEW.debit_account_id) THEN
    RAISE EXCEPTION 'sale %: a card sale debits the account the CARD_RECEIVABLES role names (BR-POS-003)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER sale_insert_check_tg BEFORE INSERT ON sale FOR EACH ROW EXECUTE FUNCTION sale_insert_check();

-- BR-POS-005: a counted sale or receipt changes status (its annulment) only while holding its session FOR SHARE, whoever writes it,
-- so a deposit, a deposit's void or a close (FOR NO KEY UPDATE) sees it annulled or not, never in between. The application takes
-- the lock first in the same order (the reversal after the sale, the receipt's void after its sales and customer); for it this is
-- a no-op on a lock it already holds (db-reviewer 2026-11-26, W2).
CREATE FUNCTION cash_session_document_lock() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF OLD.cash_session_id IS NOT NULL AND NEW.status IS DISTINCT FROM OLD.status THEN
    PERFORM 1 FROM public.cash_session WHERE tenant_id = OLD.tenant_id AND id = OLD.cash_session_id FOR SHARE;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER sale_cash_session_lock_tg BEFORE UPDATE OF status ON sale FOR EACH ROW EXECUTE FUNCTION cash_session_document_lock();
CREATE TRIGGER receipt_cash_session_lock_tg BEFORE UPDATE OF status ON receipt
  FOR EACH ROW EXECUTE FUNCTION cash_session_document_lock();

-- receipt_insert_check, replaced (its second definition, after V20261125120100__sal_receipt, the text live before this migration).
-- The only change, one block added in the EFECTIVO branch after the CASH role's test:
--
--   +    -- BR-POS-004 (7d): a cash receipt names an open cash session of its recorder, read FOR SHARE.
--   +    SELECT status, cashier_id INTO cs FROM public.cash_session
--   +     WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR SHARE;
--   +    IF cs.status IS DISTINCT FROM 'ABIERTA' OR cs.cashier_id IS DISTINCT FROM NEW.created_by THEN
--   +      RAISE EXCEPTION 'receipt %: a cash receipt names an open cash session of its recorder (BR-POS-004)', NEW.number
--   +        USING ERRCODE = 'check_violation';
--   +    END IF;
--
-- with its DECLARE (`cs record;`; not `s`, the alias the CASH role's test already uses). The receipt has no branch of its own: the application finds the session by the branch the body
-- names (UC-SAL-009 E12). Replaced with CREATE OR REPLACE, which keeps its trigger (db/CLAUDE.md, "Migrations").
CREATE OR REPLACE FUNCTION receipt_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  cs record;
BEGIN
  IF NEW.form = 'EFECTIVO' THEN
    IF NOT EXISTS (SELECT 1 FROM public.system_account s
                    WHERE s.tenant_id = NEW.tenant_id AND s.role = 'CASH' AND s.account_id = NEW.debit_account_id) THEN
      RAISE EXCEPTION 'receipt %: a cash receipt debits the account the CASH role names (BR-SAL-018)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-POS-004 (7d): a cash receipt names an open cash session of its recorder, read FOR SHARE.
    SELECT status, cashier_id INTO cs FROM public.cash_session
     WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR SHARE;
    IF cs.status IS DISTINCT FROM 'ABIERTA' OR cs.cashier_id IS DISTINCT FROM NEW.created_by THEN
      RAISE EXCEPTION 'receipt %: a cash receipt names an open cash session of its recorder (BR-POS-004)', NEW.number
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

-- Called by the trigger functions above, which run as the application role; cash_session_totals also by the application.
GRANT EXECUTE ON FUNCTION cash_session_totals(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION cash_session_entry_agrees(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION cash_deposit_entry_agrees(uuid, uuid) TO bba_app;

-- ---- isolation and grants --------------------------------------------------------------------------------------------------------

ALTER TABLE cash_session ENABLE ROW LEVEL SECURITY;
ALTER TABLE cash_session FORCE ROW LEVEL SECURITY;
CREATE POLICY cash_session_isolation ON cash_session
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE cash_deposit ENABLE ROW LEVEL SECURITY;
ALTER TABLE cash_deposit FORCE ROW LEVEL SECURITY;
CREATE POLICY cash_deposit_isolation ON cash_deposit
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-POS-003 inserts a session (status takes its default); UC-POS-005 closes it. UC-POS-004 inserts a deposit; UC-POS-006 voids
-- it. Nothing deletes either. The UPDATE grant on cash_session also lets the documents lock it FOR SHARE. UC-SAL-003 and UC-SAL-009
-- insert the new columns of a sale and a receipt.
GRANT SELECT ON cash_session TO bba_app;
GRANT INSERT (id, tenant_id, number, branch_id, cashier_id, opening_date, opened_at, opening_float, created_at, created_by,
  updated_at, updated_by) ON cash_session TO bba_app;
GRANT UPDATE (status, cash_sales, cash_receipts, card_sales, deposits, expected_cash, counted_cash, difference, close_notes,
  closed_at, closed_by, close_date, close_cost_center_id, close_business_line_id, close_project_id, close_entry_id, updated_at,
  updated_by, version) ON cash_session TO bba_app;
GRANT SELECT ON cash_deposit TO bba_app;
GRANT INSERT (id, tenant_id, cash_session_id, bank_account_id, debit_account_id, credit_account_id, deposit_date, amount,
  slip_reference, entry_id, created_at, created_by, updated_at, updated_by) ON cash_deposit TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON cash_deposit TO bba_app;
GRANT INSERT (received_in, cash_session_id, cash_tendered) ON sale TO bba_app;
GRANT INSERT (cash_session_id) ON receipt TO bba_app;

-- The Counters verdict (db-reviewer 2026-11-26, on db/CLAUDE.md "Counters" rule 1, which would store an exact money figure):
-- AGREE that the expected cash is computed. The totals of a 400-sale session cost 0.22 ms inline and 0.48 ms through the function
-- (0.08 / 0.39 ms for a typical one), far under rule 3's 12 ms and rule 4's 5 ms; a computed figure cannot drift; the decision
-- points (a deposit's amount, its void, the close) read it after the session's lock in a statement of their own, and the close's
-- guard checks the frozen totals again (a wrong cash_sales and an omitted live deposit refused); a counter would make every sale,
-- receipt and void of the cashier write the session row, serialising them behind each other and every deposit. Conditions, both
-- met: the annulment paths hold the session too, in the database as well (cash_session_document_lock), and the reliance on READ
-- COMMITTED is stated (db/COUNTERS.md).
--
-- Plans (db-reviewer 2026-11-26, EXPLAIN (ANALYZE, BUFFERS), the four 7d migrations applied in a rolled-back transaction on the
-- local database, as bba_owner under forced RLS with the tenant bound (bba_app cannot be assumed from bba_owner on this stack),
-- jit off, warm, custom plans unless stated; loaded with user triggers off, then on; ANALYZE; index-only scans show heap fetches).
-- Main run: 4 000 sessions of one tenant in 11 months (13 a day, 9 branches, 40 cashiers, 20 open), 238 325 counted sales (70%
-- CASH, 30% CARD, 2% rejected, about 60 a session, one of 400), 19 994 cash receipts, 5 590 deposits (5% voided), 284 235 entries;
-- 800 sessions of a second tenant. Stress run: 40 000 sessions of one tenant.
--   UC-POS-001 default page (-openedAt): backward scan of cash_session_opened_idx and an incremental sort (number, id), limit 51,
--   0.064 ms, 4 buffers; offset 2 000 0.84 ms, 117 buffers. openedAt asc 0.054; -number and number 0.062 (cash_session_number_key,
--   incremental sort on id). Filters: mine 0.062 ms (cashier_idx); mine and ABIERTA 0.035 (open_key); branch 0.063 (branch_idx);
--   branch and cashier 0.061; ABIERTA 0.047 (open_key, 20 rows); CERRADA 0.064; mine sorted by number 0.109, 102 buffers.
--   Date range: without an index a Seq Scan of the tenant's sessions, 0.19 ms, 177 buffers, and at 40 000 sessions an old narrow
--   range 4.1 to 5.8 ms, 35 259 buffers; with cash_session_opening_date_idx (added for it) 0.15 ms, 4 buffers.
--   Generic plans (bound parameters): default 0.045 ms; mine 0.059; branch 0.044; status = ANY(ABIERTA) 0.42 ms (open_key not
--   provable from a generic parameter, the opened index walked with a filter; 7.6 ms at 40 000 sessions); the custom plans use
--   open_key, and the lookups of an open session (shareOpen, openOf) inline 'ABIERTA'.
--   A session by id FOR NO KEY UPDATE 0.025 ms; FOR SHARE 0.015; the open session of a cashier at a branch FOR SHARE 0.015 ms.
--   cash_session_totals: five index-only reads (sale_cash_session_idx three times, receipt_cash_session_idx,
--   cash_deposit_session_idx); 20 open sessions of a list page in one LATERAL statement (CashSessions.totalsOf) 1.7 ms.
--   A session's sales 0.108 ms (400 rows, 30 buffers), receipts 0.015 ms, deposits 0.014 ms, deposits FOR NO KEY UPDATE 0.018 ms;
--   the active GTQ bank accounts 0.016 ms.
--   Writes (all user triggers on): a deposit's insert 0.74 ms (cash_deposit_guard 0.09, cash_deposit_insert_check 0.48 with the
--   totals of a 400-sale session); its commit-time checks 2.6 ms, cash_deposit_entry_agrees alone 0.40 to 0.47 ms. A deposit's void:
--   guard 0.17 ms, update 0.32, commit-time 1.2 ms. A close with a shortage: cash_session_guard 0.36 ms (the totals), update 0.61,
--   commit-time 1.3 ms, cash_session_entry_agrees alone 0.35 to 0.37 ms; a close without a difference: guard 0.14, update 0.27,
--   commit-time 0.13 ms. A sale's insert: sale_guard 0.11 ms, sale_insert_check 0.13 (CARD 0.10); a receipt's insert,
--   receipt_insert_check 0.14 ms.
--   cash_session_document_lock (pass 2): on a counted sale's annulment 0.26 ms of a 2.1 ms UPDATE, on a counted receipt's 0.15 ms of
--   0.86 ms; it does not fire for a certification (fel_status only) nor for a pre-7d document (no session).
--   The backfill, dry-run on synthetic pre-7d rows of two tenants (the local database has no sales): every CONTADO sale filled
--   (CASH or BANK_ACCOUNT as its bank account says), no CREDITO one, no version or updated_at changed, the checks validated, the
--   triggers and FORCE back; afterwards a pre-7d cash sale is still certified, rejected or voided, and a pre-7d cash receipt voided.
