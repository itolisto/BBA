-- Cash deposits in transit and their confirmation (slice 14e, 2026-12-11; gap G-06; A3, a-46 a, c-85 a, c-86 a, c-87 c; the 14e list's
-- decisions taken under the user's standing decision of 2026-12-11). Owning module: sales (package sales.pos). Implements: UC-POS-021
-- (confirm a deposit in transit, from a statement line or as never credited), UC-POS-022 (void a confirmation), UC-POS-023 (the
-- deposits' list), UC-POS-004 and UC-POS-006 as revised (a deposit posts to transit; its void refused once confirmed), UC-POS-010 as
-- revised (corrections only for the deposits made before 14e), UC-POS-020 as revised (the confirmations' shortages put on a cashier
-- are owed); BR-POS-015 and BR-POS-016 (new), BR-POS-002, BR-POS-009, BR-POS-014, BR-TRE-008, BR-TRE-015, BR-TRE-016, BR-APR-007,
-- BR-JRN-014. After the ledger's V20261211230000__coa_cash_in_transit_role; before treasury's V20261211230200 (the claim's type) and the
-- ledger's V20261211230300 (the entry's document type), each admitted only once the check of this file exists.
--
-- 1. cash_deposit.in_transit (boolean): added NOT NULL DEFAULT false, so every deposit made before 14e keeps its meaning (posted to its
--    bank's ledger account, PENDIENTE_CONCILIACION, its reconciliation and its corrections, BR-POS-009) without a rewrite or a trigger
--    firing; then its default turns true, and the guard (3) refuses any other insert: every deposit from 14e on is in transit. Frozen
--    by the guard's every-other-column clause. Nothing is migrated (the list's decision 5).
-- 2. cash_deposit_status_ck, restated whole from V20261126100200__pos_cash_session.sql (line 174, the live text: a column constraint
--    never restated since, found with grep -lE "CONSTRAINT cash_deposit_status_ck"): an older deposit PENDIENTE_CONCILIACION or ANULADO,
--    as before; one in transit EN_TRANSITO, CONFIRMADO (its live confirmation) or ANULADO. The column's default turns EN_TRANSITO.
-- 3. cash_deposit_guard, replaced (CREATE OR REPLACE, its trigger kept) from V20261127120300__pos_deposit_correction.sql (line 414, the
--    live text, grep -lE "FUNCTION (public\.)?cash_deposit_guard\("):
--      insert:  EN_TRANSITO and in transit at version 1 (was PENDIENTE_CONCILIACION at version 1);
--      + EN_TRANSITO <-> CONFIRMADO, its own columns only (a confirmation and its void, BR-POS-015; the agreement proves the pair);
--      the void: from PENDIENTE_CONCILIACION or EN_TRANSITO (was PENDIENTE_CONCILIACION alone), so CONFIRMADO is never voided;
--      its every other clause kept (author, session state, live corrections).
-- 4. cash_deposit_insert_check, replaced from V20261211110600__pos_cash_shortage_repayment.sql (line 452, the live text): its last
--    clause, "a deposit debits the ledger account of its active bank account in GTQ", becomes two: the debit is the account the
--    CASH_IN_TRANSIT role names, and the bank account it names (the confirmation's default) is active and in GTQ; the rest kept.
-- 5. cash_deposit_entry_agrees, replaced from V20261209000700__jrn_posting_date.sql (the live text): the entry POSTED unless the
--    deposit is ANULADO (was: POSTED while PENDIENTE_CONCILIACION, else VOIDED); the bank's mark (BR-TRE-008) checked for older
--    deposits only (a deposit in transit marks nothing, its confirmation does); + CONFIRMADO exactly while a live confirmation names it.
--    cash_deposit_check and journal_entry_cash_deposit_check call it unchanged.
-- 6. cash_deposit_confirmation (new): one row per confirmation of a deposit in transit, ACREDITADO from an imported statement line of
--    any active GTQ bank account of the company (its bank account and that account's ledger account stored), NO_ACREDITADO without one
--    (credited 0); the signed difference (credited less deposited) posts to the account its role names, stored as read: an overage to
--    CASH_OVERAGE, a shortage to CASH_SHORTAGE_RECEIVABLE when put on the session's cashier (cashier_id, copied and frozen: the debtor,
--    BR-POS-014) or to CASH_DIFFERENCE when the company bears it (BR-POS-016). One live per deposit (a partial unique index).
-- 7. cash_deposit_confirmation_guard: inserted REGISTRADA at version 1 for an EN_TRANSITO deposit (in transit) of an ABIERTA or
--    CERRADA session, by neither the deposit's author nor the session's cashier, naming that cashier, its difference the credited
--    amount less the deposit's, not dated before the deposit, its difference's account the role's now and its bank account active in
--    GTQ on that ledger account; the only change is REGISTRADA to ANULADA with the void's columns, by its updater, neither its author
--    (BR-APR-007) nor the cashier, and a shortage put on the cashier is voided only while what the cashier owes covers it, read under
--    15b's transaction-level advisory lock on (tenant, cashier) (BR-POS-014: what a cashier owes never goes below zero; the 14e list
--    is silent, decided with the slice and reported). Every other column frozen. No delete, no truncate. Lock order as the
--    application's: the deposit's session FOR SHARE, then the deposit FOR NO KEY UPDATE (the session before the deposit, as every
--    other writer of a deposit: its void, its corrections, the close).
-- 8. cash_deposit_confirmation_agrees (deferred, ADR-0016's document pattern): its own entry (SALES, TB when ACREDITADO, EG when not,
--    CASH_DEPOSIT_CONFIRMATION, MAIN), its document_date the confirmation's date (BR-JRN-018, as every type since 13b), the deposit's
--    slip as the reference, POSTED while REGISTRADA and VOIDED once ANULADA, of the lines in this order: Dr the bank's ledger account
--    the credited amount (absent at 0), the difference on its account (Dr a shortage, Cr an overage; absent at 0), Cr the deposit's
--    transit account (its debit account) the deposit's amount; every line with the session's branch and the confirmation's dimensions.
--    The bank account marked (BR-TRE-008); a live confirmation's deposit CONFIRMADO; recorded from a line, matched with it alone in this
--    transaction within the line's window (BR-TRE-015, as a correction and a cheque's return); holding the line's claim while live and
--    releasing it once voided (BR-TRE-016). Run by its own trigger and by two on lower modules' tables: journal_entry_cash_deposit_
--    confirmation_tg on journal_entry (the thirty-third trigger on a lower module's table) and bank_statement_line_claim_
--    confirmation_tg on treasury's bank_statement_line_claim (the thirty-fourth), each type's claim check owned by its document module.
-- 9. cash_shortage_owed, replaced from V20261211110600__pos_cash_shortage_repayment.sql (line 144, the live text; grep -lE "FUNCTION
--    (public\.)?cash_shortage_owed\("): + the live confirmations' shortages borne by the cashier (BR-POS-014 as revised). The
--    repayment's guard (cash_shortage_repayment_guard) reads it, so its bound widens without being restated.
-- 10. Indexes, each for a named read: the deposits' list (UC-POS-023) and the period's warning (UC-PER-006, BR-PER-008) by status and
--    date; the confirmation's live one per deposit, its entry, its line, what a cashier owes (partial), its foreign keys.
--
-- Money in cents (ADR-0005). The confirmation's entry copies no other entry's lines, so no line guard exemption comes with it. No new
-- definer function. Writers: no savepoint between a confirmation's insert and its match (the match's xmin test, as a correction's).

-- 1 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE cash_deposit ADD COLUMN in_transit boolean NOT NULL DEFAULT false;
ALTER TABLE cash_deposit ALTER COLUMN in_transit SET DEFAULT true;

-- 2 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE cash_deposit DROP CONSTRAINT cash_deposit_status_ck;
ALTER TABLE cash_deposit ADD CONSTRAINT cash_deposit_status_ck CHECK (
  (NOT in_transit AND status IN ('PENDIENTE_CONCILIACION', 'ANULADO'))
  OR (in_transit AND status IN ('EN_TRANSITO', 'CONFIRMADO', 'ANULADO'))) NOT VALID;
ALTER TABLE cash_deposit VALIDATE CONSTRAINT cash_deposit_status_ck;
ALTER TABLE cash_deposit ALTER COLUMN status SET DEFAULT 'EN_TRANSITO';

-- 6 (the table first: the functions below read it) ------------------------------------------------------------------------------
CREATE TABLE cash_deposit_confirmation (
  id                      uuid        PRIMARY KEY,
  tenant_id               uuid        NOT NULL REFERENCES tenant (id),
  cash_deposit_id         uuid        NOT NULL,
  -- The deposit's session's cashier, copied: the debtor of a shortage put on them (BR-POS-014). No foreign key, as cash_session's.
  cashier_id              uuid        NOT NULL,
  kind                    text        NOT NULL CONSTRAINT cash_deposit_confirmation_kind_value_ck
                                        CHECK (kind IN ('ACREDITADO', 'NO_ACREDITADO')),
  -- ACREDITADO: the statement line, its statement's bank account and that account's ledger account (maybe not the deposit's own).
  statement_line_id       uuid,
  bank_account_id         uuid,
  bank_ledger_account_id  uuid,
  -- BR-TRE-015's window for a line; the day of record for NO_ACREDITADO.
  confirmation_date       date        NOT NULL CONSTRAINT cash_deposit_confirmation_date_ck
                                        CHECK (confirmation_date >= DATE '2026-01-01'),
  -- Cents: the line's amount; 0 when never credited.
  credited_amount         bigint      NOT NULL CONSTRAINT cash_deposit_confirmation_credited_ck
                                        CHECK (credited_amount BETWEEN 0 AND 1000000000000),
  -- Cents, signed: credited less deposited (the guard proves it against the deposit).
  difference              bigint      NOT NULL CONSTRAINT cash_deposit_confirmation_difference_range_ck
                                        CHECK (difference BETWEEN -1000000000000 AND 1000000000000),
  -- Exactly when difference < 0: who bears the shortage (BR-POS-016).
  shortage_bearer         text        CONSTRAINT cash_deposit_confirmation_bearer_value_ck
                                        CHECK (shortage_bearer IN ('CASHIER', 'COMPANY')),
  -- The difference's account as the role named it at the record (CASH_OVERAGE, CASH_SHORTAGE_RECEIVABLE or CASH_DIFFERENCE).
  difference_account_id   uuid,
  reason                  text        CONSTRAINT cash_deposit_confirmation_reason_text_ck
                                        CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 500
                                               AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  cost_center_id          uuid,
  business_line_id        uuid,
  project_id              uuid,
  entry_id                uuid        NOT NULL,
  status                  text        NOT NULL DEFAULT 'REGISTRADA' CONSTRAINT cash_deposit_confirmation_status_ck
                                        CHECK (status IN ('REGISTRADA', 'ANULADA')),
  void_reason             text        CONSTRAINT cash_deposit_confirmation_void_reason_ck
                                        CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                               AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at               timestamptz,
  voided_by               uuid,
  created_at              timestamptz NOT NULL DEFAULT now(),
  created_by              uuid        NOT NULL,
  updated_at              timestamptz NOT NULL DEFAULT now(),
  updated_by              uuid,
  version                 bigint      NOT NULL DEFAULT 1,
  CONSTRAINT cash_deposit_confirmation_tenant_id_uq UNIQUE (tenant_id, id),
  -- One confirmation per entry (ADR-0016); also the entry's foreign key.
  CONSTRAINT cash_deposit_confirmation_entry_key UNIQUE (tenant_id, entry_id),
  CONSTRAINT cash_deposit_confirmation_kind_ck CHECK (
    (kind = 'ACREDITADO' AND statement_line_id IS NOT NULL AND bank_account_id IS NOT NULL AND bank_ledger_account_id IS NOT NULL
     AND credited_amount > 0)
    OR (kind = 'NO_ACREDITADO' AND statement_line_id IS NULL AND bank_account_id IS NULL AND bank_ledger_account_id IS NULL
        AND credited_amount = 0)),
  CONSTRAINT cash_deposit_confirmation_bearer_ck CHECK ((difference < 0) = (shortage_bearer IS NOT NULL)),
  CONSTRAINT cash_deposit_confirmation_difference_account_ck CHECK ((difference = 0) = (difference_account_id IS NULL)),
  CONSTRAINT cash_deposit_confirmation_reason_ck CHECK (difference = 0 OR reason IS NOT NULL),
  -- BR-POS-015: the session's cashier never confirms (the deposit's author is the guard's, it reads the deposit).
  CONSTRAINT cash_deposit_confirmation_cashier_ck CHECK (created_by <> cashier_id),
  CONSTRAINT cash_deposit_confirmation_void_ck CHECK (
    (status = 'REGISTRADA' AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADA' AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL
        AND voided_by <> created_by AND voided_by <> cashier_id)),
  CONSTRAINT cash_deposit_confirmation_deposit_fk FOREIGN KEY (tenant_id, cash_deposit_id) REFERENCES cash_deposit (tenant_id, id),
  CONSTRAINT cash_deposit_confirmation_statement_line_fk FOREIGN KEY (tenant_id, statement_line_id)
    REFERENCES bank_statement_line (tenant_id, id),
  CONSTRAINT cash_deposit_confirmation_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT cash_deposit_confirmation_bank_ledger_fk FOREIGN KEY (tenant_id, bank_ledger_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT cash_deposit_confirmation_difference_account_fk FOREIGN KEY (tenant_id, difference_account_id)
    REFERENCES account (tenant_id, id),
  CONSTRAINT cash_deposit_confirmation_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id),
  CONSTRAINT cash_deposit_confirmation_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT cash_deposit_confirmation_business_line_fk FOREIGN KEY (tenant_id, business_line_id)
    REFERENCES business_line (tenant_id, id),
  CONSTRAINT cash_deposit_confirmation_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id)
);

-- 10 --------------------------------------------------------------------------------------------------------------------------
-- BR-POS-015: one live confirmation per deposit (UC-POS-021 E: a second one waits for the first's commit and fails).
CREATE UNIQUE INDEX cash_deposit_confirmation_live_uq ON cash_deposit_confirmation (tenant_id, cash_deposit_id)
  WHERE status = 'REGISTRADA';
-- A deposit's confirmations, newest first (UC-POS-023, UC-POS-002), and the deposit's foreign key.
CREATE INDEX cash_deposit_confirmation_deposit_idx ON cash_deposit_confirmation (tenant_id, cash_deposit_id, created_at, id);
-- The statement line's foreign key and a line's document (UC-TRE-021's book item).
CREATE INDEX cash_deposit_confirmation_statement_line_idx ON cash_deposit_confirmation (tenant_id, statement_line_id)
  WHERE statement_line_id IS NOT NULL;
-- What a cashier owes (cash_shortage_owed, UC-POS-017 E5, UC-POS-020): the live shortages put on them.
CREATE INDEX cash_deposit_confirmation_cashier_owed_idx ON cash_deposit_confirmation (tenant_id, cashier_id) INCLUDE (difference)
  WHERE shortage_bearer = 'CASHIER' AND status = 'REGISTRADA';
-- The foreign keys (a change of an account's or a value's state, a bank account's).
CREATE INDEX cash_deposit_confirmation_bank_account_idx ON cash_deposit_confirmation (tenant_id, bank_account_id)
  WHERE bank_account_id IS NOT NULL;
CREATE INDEX cash_deposit_confirmation_bank_ledger_idx ON cash_deposit_confirmation (tenant_id, bank_ledger_account_id)
  WHERE bank_ledger_account_id IS NOT NULL;
CREATE INDEX cash_deposit_confirmation_difference_account_idx ON cash_deposit_confirmation (tenant_id, difference_account_id)
  WHERE difference_account_id IS NOT NULL;
CREATE INDEX cash_deposit_confirmation_cost_center_idx ON cash_deposit_confirmation (tenant_id, cost_center_id)
  WHERE cost_center_id IS NOT NULL;
CREATE INDEX cash_deposit_confirmation_business_line_idx ON cash_deposit_confirmation (tenant_id, business_line_id)
  WHERE business_line_id IS NOT NULL;
CREATE INDEX cash_deposit_confirmation_project_idx ON cash_deposit_confirmation (tenant_id, project_id)
  WHERE project_id IS NOT NULL;
-- UC-POS-023's default read (a status, oldest first: depositDate, then id) and the period's warning (BR-PER-008: the deposits in
-- transit dated up to a month's end), both by status then date.
CREATE INDEX cash_deposit_status_date_idx ON cash_deposit (tenant_id, status, deposit_date, id);

-- 3 ---------------------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION cash_deposit_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own     text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
  status  text;
BEGIN
  IF TG_OP = 'INSERT' THEN
    -- BR-POS-015 (slice 14e): every deposit from 14e on is in transit.
    IF NEW.status <> 'EN_TRANSITO' OR NOT NEW.in_transit OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_deposit: a deposit is inserted EN_TRANSITO, in transit, at version 1 (BR-POS-002, BR-POS-015)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- BR-POS-015: its confirmation marks it CONFIRMADO, the confirmation's void puts it back (cash_deposit_entry_agrees proves the pair).
  IF (OLD.status = 'EN_TRANSITO' AND NEW.status = 'CONFIRMADO') OR (OLD.status = 'CONFIRMADO' AND NEW.status = 'EN_TRANSITO') THEN
    IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) OR NEW.void_reason IS NOT NULL THEN
      RAISE EXCEPTION 'cash_deposit: its confirmation or the confirmation''s void changes only its status (BR-POS-015)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'cash_deposit: version goes up by one' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status IN ('PENDIENTE_CONCILIACION', 'EN_TRANSITO') AND NEW.status = 'ANULADO') THEN
    RAISE EXCEPTION 'cash_deposit: % to % is not a change of BR-POS-002 or BR-POS-015', OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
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
  -- BR-POS-002 (2026-11-26): a deposit made after its session's close is voided while the session stays closed.
  IF status IS DISTINCT FROM 'ABIERTA' AND NOT (status = 'CERRADA' AND OLD.after_close) THEN
    RAISE EXCEPTION 'cash_deposit: a deposit is voided only while its session is open (BR-POS-002)' USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-009 (10a-2): a deposit with a live correction is not voided; its corrections are voided first (UC-POS-011).
  IF EXISTS (SELECT 1 FROM public.cash_deposit_correction c
              WHERE c.tenant_id = OLD.tenant_id AND c.cash_deposit_id = OLD.id AND c.status = 'REGISTRADA') THEN
    RAISE EXCEPTION 'cash_deposit: a deposit with live corrections is not voided (BR-POS-009)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 4 ---------------------------------------------------------------------------------------------------------------------------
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
  -- BR-POS-015 (slice 14e): a deposit debits the account the CASH_IN_TRANSIT role names until its confirmation.
  IF NOT EXISTS (SELECT 1 FROM public.system_account a
                  WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CASH_IN_TRANSIT' AND a.account_id = NEW.debit_account_id) THEN
    RAISE EXCEPTION 'cash_deposit: a deposit debits the account the CASH_IN_TRANSIT role names (BR-POS-015)'
      USING ERRCODE = 'check_violation';
  END IF;
  -- The bank account it names (its confirmation's default) is the company's, active and in GTQ; it is no longer marked here.
  IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                  WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.active AND b.currency = 'GTQ') THEN
    RAISE EXCEPTION 'cash_deposit: a deposit names an active bank account in GTQ (BR-POS-002, BR-POS-015)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 5 ---------------------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.cash_deposit_entry_agrees(p_tenant uuid, p_deposit uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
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
          AND e.document_date = d.deposit_date AND e.total = d.amount AND e.reference = d.slip_reference AND e.line_count = 2
          AND e.status = CASE d.status WHEN 'ANULADO' THEN 'VOIDED' ELSE 'POSTED' END) THEN
    RAISE EXCEPTION 'cash_deposit %: its entry must be its own, of its date, amount and slip, posted until it is annulled and voided once it is (BR-JRN-014, BR-POS-002)',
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
    RAISE EXCEPTION 'cash_deposit %: its entry debits its debit account (the bank''s, or in transit the transit account) on line 1 and credits the cash account on line 2, with the session''s branch (BR-POS-002, BR-POS-015)',
      d.slip_reference USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-008: a deposit made before 14e marked its bank account; one in transit marks nothing (its confirmation does).
  IF NOT d.in_transit AND NOT EXISTS (
       SELECT 1 FROM public.bank_account b
        WHERE b.tenant_id = d.tenant_id AND b.id = d.bank_account_id AND b.has_movements
          AND b.ledger_account_id = d.debit_account_id) THEN
    RAISE EXCEPTION 'cash_deposit %: its bank account is marked as having movements and still names the account it debited (BR-TRE-008)',
      d.slip_reference USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-015: CONFIRMADO exactly while a live confirmation names it.
  IF (d.status = 'CONFIRMADO') <> EXISTS (
       SELECT 1 FROM public.cash_deposit_confirmation c
        WHERE c.tenant_id = d.tenant_id AND c.cash_deposit_id = d.id AND c.status = 'REGISTRADA') THEN
    RAISE EXCEPTION 'cash_deposit %: it is CONFIRMADO exactly while a live confirmation names it (BR-POS-015)', d.slip_reference
      USING ERRCODE = 'check_violation';
  END IF;
END
$function$;

-- 7 ---------------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION cash_deposit_confirmation_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own      text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
  sid      uuid;
  s        record;
  d        record;
  wanted   text;
  owed     bigint;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'REGISTRADA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_deposit_confirmation: a confirmation is inserted REGISTRADA at version 1 (BR-POS-015)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- The session before the deposit, as every writer of a deposit (the application holds both already).
    SELECT cash_session_id INTO sid FROM public.cash_deposit WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_deposit_id;
    SELECT status, cashier_id INTO s FROM public.cash_session WHERE tenant_id = NEW.tenant_id AND id = sid FOR SHARE;
    SELECT * INTO d FROM public.cash_deposit WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_deposit_id FOR NO KEY UPDATE;
    IF NOT d.in_transit OR d.status IS DISTINCT FROM 'EN_TRANSITO' THEN
      RAISE EXCEPTION 'cash_deposit_confirmation: only a deposit in transit (EN_TRANSITO) is confirmed (BR-POS-015)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF s.status NOT IN ('ABIERTA', 'CERRADA') THEN
      RAISE EXCEPTION 'cash_deposit_confirmation: a deposit is confirmed while its session is open or closed, not in review (BR-POS-015)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.cashier_id IS DISTINCT FROM s.cashier_id THEN
      RAISE EXCEPTION 'cash_deposit_confirmation: it names its deposit''s session''s cashier (BR-POS-014)' USING ERRCODE = 'check_violation';
    END IF;
    -- BR-POS-015, BR-APR-002: neither the deposit's author nor the session's cashier confirms it.
    IF NEW.created_by = d.created_by OR NEW.created_by = s.cashier_id THEN
      RAISE EXCEPTION 'cash_deposit_confirmation: neither the deposit''s author nor its session''s cashier confirms it (BR-POS-015)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.difference <> NEW.credited_amount - d.amount THEN
      RAISE EXCEPTION 'cash_deposit_confirmation: its difference is the credited amount less the deposit''s (BR-POS-016)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.confirmation_date < d.deposit_date THEN
      RAISE EXCEPTION 'cash_deposit_confirmation: a confirmation is not dated before its deposit (BR-POS-015)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-POS-016: the difference posts to the account its role names now.
    wanted := CASE WHEN NEW.difference > 0 THEN 'CASH_OVERAGE'
                 WHEN NEW.shortage_bearer = 'CASHIER' THEN 'CASH_SHORTAGE_RECEIVABLE'
                 WHEN NEW.shortage_bearer = 'COMPANY' THEN 'CASH_DIFFERENCE' END;
    IF wanted IS NOT NULL AND NOT EXISTS (
         SELECT 1 FROM public.system_account a
          WHERE a.tenant_id = NEW.tenant_id AND a.role = wanted AND a.account_id = NEW.difference_account_id) THEN
      RAISE EXCEPTION 'cash_deposit_confirmation: its difference posts to the account the % role names (BR-POS-016)', wanted
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-POS-015, BR-TRE-008: credited on an active bank account in GTQ of the company, on that account's ledger account.
    IF NEW.kind = 'ACREDITADO' AND NOT EXISTS (
         SELECT 1 FROM public.bank_account b
          WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.active AND b.currency = 'GTQ'
            AND b.ledger_account_id = NEW.bank_ledger_account_id) THEN
      RAISE EXCEPTION 'cash_deposit_confirmation: credited on an active bank account in GTQ, on its ledger account (BR-POS-015)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'REGISTRADA' AND NEW.status = 'ANULADA') THEN
    RAISE EXCEPTION 'cash_deposit_confirmation: % to % is not a change of BR-POS-015', OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'cash_deposit_confirmation: a void changes only its own columns (BR-POS-015)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 OR NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_at IS DISTINCT FROM NEW.updated_at THEN
    RAISE EXCEPTION 'cash_deposit_confirmation: a void is recorded for its updater, the version up by one'
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007, BR-POS-014: neither its author nor the cashier voids it (cash_deposit_confirmation_void_ck behind this).
  IF NEW.voided_by = OLD.created_by OR NEW.voided_by = OLD.cashier_id THEN
    RAISE EXCEPTION 'cash_deposit_confirmation: its author or the session''s cashier does not void it (BR-APR-007, BR-POS-014)'
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-014: a shortage put on the cashier leaves what they owe only while that covers it, under the cashier's lock (15b's).
  IF OLD.shortage_bearer = 'CASHIER' THEN
    PERFORM pg_advisory_xact_lock(
      hashtextextended('sales.shortage-repayment:' || OLD.tenant_id::text || ':' || OLD.cashier_id::text, 0));
    owed := public.cash_shortage_owed(OLD.tenant_id, OLD.cashier_id);
    IF owed + OLD.difference < 0 THEN
      RAISE EXCEPTION 'cash_deposit_confirmation: its void would leave the cashier owing % below zero, the shortage repaid (BR-POS-014)',
        owed + OLD.difference USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER cash_deposit_confirmation_guard_tg BEFORE INSERT OR UPDATE ON cash_deposit_confirmation
  FOR EACH ROW EXECUTE FUNCTION cash_deposit_confirmation_guard();
CREATE TRIGGER cash_deposit_confirmation_no_delete_tg BEFORE DELETE ON cash_deposit_confirmation
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER cash_deposit_confirmation_no_truncate_tg BEFORE TRUNCATE ON cash_deposit_confirmation
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 8 ---------------------------------------------------------------------------------------------------------------------------
-- The agreement of one confirmation with its entry, its deposit, its statement line and its claim, as all stand at commit.
-- [p_recorded]: the event is the confirmation's own insert, when its line's match is checked as made in this transaction.
CREATE FUNCTION cash_deposit_confirmation_agrees(p_tenant uuid, p_confirmation uuid, p_recorded boolean) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  k       record;
  d       record;
  x       record;
  branch  uuid;
  n       integer;
  diff_no integer;
BEGIN
  SELECT * INTO k FROM public.cash_deposit_confirmation WHERE tenant_id = p_tenant AND id = p_confirmation;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'cash_deposit_confirmation %: an entry or a claim of a confirmation needs its confirmation (BR-JRN-014)',
      p_confirmation USING ERRCODE = 'check_violation';
  END IF;
  SELECT * INTO d FROM public.cash_deposit WHERE tenant_id = k.tenant_id AND id = k.cash_deposit_id;
  SELECT s.branch_id INTO branch FROM public.cash_session s WHERE s.tenant_id = d.tenant_id AND s.id = d.cash_session_id;
  diff_no := CASE WHEN k.credited_amount > 0 THEN 2 ELSE 1 END;
  n := diff_no + CASE WHEN k.difference <> 0 THEN 1 ELSE 0 END;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = k.tenant_id AND e.id = k.entry_id AND e.origin = 'SALES'
          AND e.type = CASE k.kind WHEN 'ACREDITADO' THEN 'TB' ELSE 'EG' END
          AND e.document_type = 'CASH_DEPOSIT_CONFIRMATION' AND e.document_id = k.id AND e.document_purpose = 'MAIN'
          AND e.document_date = k.confirmation_date AND e.total = greatest(k.credited_amount, d.amount)
          AND e.reference = d.slip_reference AND e.line_count = n
          AND e.status = CASE k.status WHEN 'REGISTRADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'cash_deposit_confirmation %: its entry must be its own, TB when credited and EG when not, of its date, total and the deposit''s slip, posted while registered and voided once annulled (BR-JRN-014, BR-POS-015)',
      k.id USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-015, BR-POS-016: Dr the bank the credited amount, the difference on its account, Cr transit the deposit's amount.
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = k.tenant_id AND l.entry_id = k.entry_id) <> n
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = k.tenant_id AND l.entry_id = k.entry_id
          AND NOT (
            l.branch_id IS NOT DISTINCT FROM branch AND l.cost_center_id IS NOT DISTINCT FROM k.cost_center_id
            AND l.business_line_id IS NOT DISTINCT FROM k.business_line_id AND l.project_id IS NOT DISTINCT FROM k.project_id
            AND ((l.line_no = 1 AND k.credited_amount > 0 AND l.account_id = k.bank_ledger_account_id
                  AND l.debit = k.credited_amount AND l.credit = 0)
                 OR (l.line_no = diff_no AND k.difference <> 0 AND l.account_id = k.difference_account_id
                     AND l.debit = greatest(-k.difference, 0) AND l.credit = greatest(k.difference, 0))
                 OR (l.line_no = n AND l.account_id = d.debit_account_id AND l.credit = d.amount AND l.debit = 0)))) THEN
    RAISE EXCEPTION 'cash_deposit_confirmation %: its entry debits the bank the credited amount, posts the difference on its account and credits the deposit''s transit account its amount, with the session''s branch and its dimensions (BR-POS-015, BR-POS-016)',
      k.id USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-008: the credited bank account is marked as having movements and still names the account its entry debits.
  IF k.kind = 'ACREDITADO' AND NOT EXISTS (
       SELECT 1 FROM public.bank_account b
        WHERE b.tenant_id = k.tenant_id AND b.id = k.bank_account_id AND b.has_movements
          AND b.ledger_account_id = k.bank_ledger_account_id) THEN
    RAISE EXCEPTION 'cash_deposit_confirmation %: its bank account is marked as having movements and still names the account it debits (BR-TRE-008)',
      k.id USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-015: the deposit is CONFIRMADO exactly while a live confirmation names it, proved from this side too, so a confirmation's
  -- void that leaves its deposit CONFIRMADO is refused whoever writes it (db-reviewer 2026-12-11, F1).
  IF (d.status = 'CONFIRMADO') <> EXISTS (
       SELECT 1 FROM public.cash_deposit_confirmation c
        WHERE c.tenant_id = k.tenant_id AND c.cash_deposit_id = k.cash_deposit_id AND c.status = 'REGISTRADA') THEN
    RAISE EXCEPTION 'cash_deposit_confirmation %: its deposit is CONFIRMADO exactly while a live confirmation names it (BR-POS-015)', k.id
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-015: credited from a line, matched with it alone in this transaction: a movement line of its bank account of the credited
  -- amount, in an open statement, with line 1 of its entry alone, dated within the line's window.
  IF p_recorded AND k.kind = 'ACREDITADO' AND NOT EXISTS (
       SELECT 1 FROM public.bank_statement_line l
         JOIN public.bank_match m ON m.tenant_id = l.tenant_id AND m.id = l.match_id
         JOIN public.bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id
         JOIN public.bank_match_item i ON i.tenant_id = m.tenant_id AND i.match_id = m.id
        WHERE l.tenant_id = k.tenant_id AND l.id = k.statement_line_id AND l.status = 'CONCILIADA' AND l.kind = 'MOVIMIENTO'
          AND l.bank_account_id = k.bank_account_id AND l.amount = k.credited_amount
          AND m.status = 'ACTIVA' AND m.xmin = pg_current_xact_id()::xid AND m.line_count = 1 AND m.item_count = 1
          AND i.entry_id = k.entry_id AND i.line_no = 1 AND s.status = 'ABIERTO'
          AND k.confirmation_date >= l.line_date AND k.confirmation_date >= make_date(s.year, s.month, 1)
          AND k.confirmation_date < make_date(s.year, s.month, 1) + interval '1 month') THEN
    RAISE EXCEPTION 'cash_deposit_confirmation %: credited from a statement line, it is matched with it when it is recorded, dated within the line''s window (BR-TRE-015)',
      k.id USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-016: credited from a line, it holds the line's claim for its entry, live while it is and released once voided; never
  -- credited, it holds none.
  SELECT c.statement_line_id, c.entry_id, c.status INTO x FROM public.bank_statement_line_claim c
   WHERE c.tenant_id = k.tenant_id AND c.document_type = 'CASH_DEPOSIT_CONFIRMATION' AND c.document_id = k.id;
  IF (k.statement_line_id IS NULL AND FOUND)
     OR (k.statement_line_id IS NOT NULL AND (NOT FOUND
         OR (x.statement_line_id, x.entry_id, x.status)
            IS DISTINCT FROM (k.statement_line_id, k.entry_id, CASE k.status WHEN 'REGISTRADA' THEN 'ACTIVA' ELSE 'LIBERADA' END))) THEN
    RAISE EXCEPTION 'cash_deposit_confirmation %: credited from a statement line, it holds the line''s claim while registered and releases it once annulled (BR-TRE-016)',
      k.id USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION cash_deposit_confirmation_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.cash_deposit_confirmation_agrees(NEW.tenant_id, NEW.id, TG_OP = 'INSERT');
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER cash_deposit_confirmation_check_tg
  AFTER INSERT OR UPDATE ON cash_deposit_confirmation DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION cash_deposit_confirmation_check();

-- The journal's side: an entry naming a confirmation is that confirmation's entry, and agrees with it whenever it is inserted or
-- changes state (a void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_cash_deposit_confirmation_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.cash_deposit_confirmation k
                  WHERE k.tenant_id = NEW.tenant_id AND k.id = NEW.document_id AND k.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a deposit confirmation is that confirmation''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.cash_deposit_confirmation_agrees(NEW.tenant_id, NEW.document_id, false);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_cash_deposit_confirmation_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'CASH_DEPOSIT_CONFIRMATION') EXECUTE FUNCTION journal_entry_cash_deposit_confirmation_check();

-- The claim's side for this type, owned here (treasury's migrations do not read sales' tables): a live claim of this type names a
-- confirmation credited from that line, with its entry, whoever writes the claim.
CREATE FUNCTION bank_statement_line_claim_confirmation_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.cash_deposit_confirmation k
                  WHERE k.tenant_id = NEW.tenant_id AND k.id = NEW.document_id AND k.statement_line_id = NEW.statement_line_id
                    AND k.entry_id = NEW.entry_id) THEN
    RAISE EXCEPTION 'bank_statement_line_claim %: it names a deposit confirmation credited from its line, with its entry (BR-TRE-016)',
      NEW.id USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.cash_deposit_confirmation_agrees(NEW.tenant_id, NEW.document_id, false);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER bank_statement_line_claim_confirmation_tg
  AFTER INSERT OR UPDATE ON bank_statement_line_claim DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'CASH_DEPOSIT_CONFIRMATION') EXECUTE FUNCTION bank_statement_line_claim_confirmation_check();

-- Called by the trigger functions, which run as the application role.
GRANT EXECUTE ON FUNCTION cash_deposit_confirmation_agrees(uuid, uuid, boolean) TO bba_app;

-- 9 ---------------------------------------------------------------------------------------------------------------------------
-- BR-POS-014 as revised (slice 14e): what [p_cashier] owes now (cents, never below zero by the guards' bounds): the shortages put on
-- them at a close and at a deposit's confirmation, less their live repayments. VOLATILE: the callers take the cashier's advisory lock
-- first, in a statement of their own, and read this after.
CREATE OR REPLACE FUNCTION cash_shortage_owed(p_tenant uuid, p_cashier uuid) RETURNS bigint
LANGUAGE sql
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT (coalesce((SELECT sum(-s.difference) FROM public.cash_session s
                     WHERE s.tenant_id = p_tenant AND s.cashier_id = p_cashier AND s.shortage_bearer = 'CASHIER'), 0)
          + coalesce((SELECT sum(-k.difference) FROM public.cash_deposit_confirmation k
                       WHERE k.tenant_id = p_tenant AND k.cashier_id = p_cashier AND k.shortage_bearer = 'CASHIER'
                         AND k.status = 'REGISTRADA'), 0)
          - coalesce((SELECT sum(r.amount) FROM public.cash_shortage_repayment r
                       WHERE r.tenant_id = p_tenant AND r.debtor_id = p_cashier AND r.status = 'REGISTRADO'), 0))::bigint
$$;

-- ---- isolation and grants ------------------------------------------------------------------------------------------
ALTER TABLE cash_deposit_confirmation ENABLE ROW LEVEL SECURITY;
ALTER TABLE cash_deposit_confirmation FORCE ROW LEVEL SECURITY;
CREATE POLICY cash_deposit_confirmation_isolation ON cash_deposit_confirmation
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-POS-021 inserts a confirmation (status and version take their defaults); UC-POS-022 voids it. Nothing deletes one.
GRANT SELECT ON cash_deposit_confirmation TO bba_app;
GRANT INSERT (id, tenant_id, cash_deposit_id, cashier_id, kind, statement_line_id, bank_account_id, bank_ledger_account_id,
  confirmation_date, credited_amount, difference, shortage_bearer, difference_account_id, reason, cost_center_id, business_line_id,
  project_id, entry_id, created_at, created_by, updated_at, updated_by) ON cash_deposit_confirmation TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON cash_deposit_confirmation TO bba_app;
