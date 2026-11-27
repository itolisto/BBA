-- Returned cheques (increment 10a-2, stage 2). Owning module: sales (package sales.rec). Implements: UC-SAL-011 (a CHEQUE receipt's
-- return, posted at once, optionally from the bank's debit line and matched with it), UC-SAL-012 (its void by another person than
-- its author, refused once a sale it reopened was collected again or voided), UC-SAL-010 E3 (a returned receipt is not voided);
-- BR-SAL-022, BR-SAL-017, BR-SAL-018, BR-SAL-020, BR-CLI-005 (C-005), BR-APR-007, BR-JRN-014, BR-JRN-016 (the proof of the copied
-- debit lines; the exemption it proves is V20261127140200__jrn_receipt_return_line_exemption, applied after this migration),
-- BR-TRE-008, BR-TRE-015, BR-TRE-016. After the ledger's V20261127140000__jrn_receipt_return_type and treasury's
-- V20261127120100__tre_statement_line_claim.
--
-- 1. receipt_return: one row per return of a receipt, its entry posted in the same transaction through ledger.api.Postings. A return
--    voided keeps its row, so a receipt may hold several returns, one REGISTRADA at most (receipt_return_live_key). Standard columns.
--    receipt_status_ck widened: a receipt is CONTABILIZADO, ANULADO or DEVUELTO.
-- 2. receipt_return_guard: an insert is REGISTRADA at version 1, of a CONTABILIZADO CHEQUE receipt (locked FOR NO KEY UPDATE first,
--    as the application locks it), of the receipt's amount, crediting the receipt's debit_account_id, dated not before the receipt.
--    The only change is REGISTRADA to ANULADA with the void's columns, by its updater, who is not its author (BR-APR-007); every
--    other column frozen. No delete, no truncate.
-- 3. The return and its entry agree at commit (the document pattern of db/CLAUDE.md, "BBA addition"; the sixteenth trigger on a
--    lower module's table is journal_entry_receipt_return_tg): its own entry (SALES, EG, RECEIPT_RETURN, MAIN), dated return_date,
--    of its amount, its reference the receipt's number, posted while REGISTRADA and voided once ANULADA, of application_count + 1
--    lines: line 1 the credit of the amount on credit_account_id with no dimension, line n + 1 the debit, on the account and the four
--    dimension values of the receipt's entry line n + 1 (the credit of application n), of that line's amount, compared with that
--    line itself; so every debit line the ledger exempts (BR-JRN-016) is proven a copy. The receipt's bank account has movements and
--    still names the account the return credits (BR-TRE-008). A REGISTRADA return's receipt is DEVUELTO, and a DEVUELTO receipt has
--    exactly one REGISTRADA return (receipt_return_state_agrees, also run by the receipt's own check). Recorded from a statement line:
--    at its insert, the line matched in this transaction with line 1 of its entry alone, in an open statement, a movement line of the
--    receipt's bank account of the amount below zero, the return dated within the line's window (BR-TRE-015); and always the line's
--    claim (treasury's bank_statement_line_claim, BR-TRE-016) for its entry, ACTIVA while REGISTRADA, LIBERADA once ANULADA; without
--    a line, no claim.
-- 4. The claim's side for this type: bank_statement_line_claim_return_tg, a constraint trigger of this module on treasury's claim
--    table (WHEN the document type is RECEIPT_RETURN, only: treasury's trigger covers BANK_MOVEMENT and CARD_SETTLEMENT, the
--    correction's CASH_DEPOSIT_CORRECTION; the seventeenth trigger on a lower module's table), so no claim names a return that is not
--    recorded from that line with that entry, whoever writes the claim. Treasury's V20261127140300__tre_claim_return_type then lets
--    the claim name this type.
-- 5. Replaced, each only adding (the unified diffs, old to new):
--
--    receipt_guard (its third definition; base V20261125140300__sal_void_by_author):
--      @@ after the INSERT branch @@
--      +  -- BR-SAL-022 (10a-2): a cheque's return and its void, each in the transaction of the return's insert or void: the status,
--      +  -- the update trace and the version only, and DEVUELTO exactly while a REGISTRADA return names the receipt (the return is
--      +  -- inserted before the receipt turns DEVUELTO, and voided before it turns back).
--      +  IF (OLD.status = 'CONTABILIZADO' AND NEW.status = 'DEVUELTO') OR (OLD.status = 'DEVUELTO' AND NEW.status = 'CONTABILIZADO') THEN
--      +    IF (to_jsonb(NEW) - returned) IS DISTINCT FROM (to_jsonb(OLD) - returned) THEN RAISE ...; END IF;
--      +    IF NEW.version <> OLD.version + 1 THEN RAISE ...; END IF;
--      +    IF (NEW.status = 'DEVUELTO') IS DISTINCT FROM EXISTS (... REGISTRADA return of OLD.id ...) THEN RAISE ...; END IF;
--      +    RETURN NEW;
--      +  END IF;
--         IF NOT (OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO') THEN
--      with `returned text[] := ARRAY['status', 'updated_at', 'updated_by', 'version'];` added to its DECLARE. So ANULADO stays
--      reachable from CONTABILIZADO only (a DEVUELTO receipt is not voided, UC-SAL-010 E3), and DEVUELTO is not terminal.
--
--    receipt_entry_agrees (its second definition; base V20261125120100__sal_receipt): a DEVUELTO receipt keeps its entry POSTED.
--      -          AND e.status = CASE r.status WHEN 'CONTABILIZADO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
--      +          AND e.status = CASE r.status WHEN 'CONTABILIZADO' THEN 'POSTED' WHEN 'DEVUELTO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
--
--    receipt_check (its second definition; base V20261125120100__sal_receipt), the receipt's branch:
--         PERFORM public.receipt_entry_agrees(NEW.tenant_id, NEW.id);
--      +  -- BR-SAL-022 (10a-2): DEVUELTO exactly while a REGISTRADA return names it.
--      +  PERFORM public.receipt_return_state_agrees(NEW.tenant_id, NEW.id);
--      +  -- BR-SAL-017, BR-SAL-022 (UC-SAL-012 E7, E8): back to CONTABILIZADO, its applications count again, so each sale holds them
--      +  -- (sale_receipts_hold, locking the sales in id order, as the application locks them).
--      +  IF TG_OP = 'UPDATE' AND OLD.status = 'DEVUELTO' AND NEW.status = 'CONTABILIZADO' THEN
--      +    FOR a IN SELECT x.sale_id FROM public.receipt_application x
--      +              WHERE x.tenant_id = NEW.tenant_id AND x.receipt_id = NEW.id ORDER BY x.sale_id LOOP
--      +      PERFORM public.sale_receipts_hold(NEW.tenant_id, a.sale_id);
--      +    END LOOP;
--      +  END IF;
--         RETURN NULL;
--      with `DECLARE a record;`.
--
--    customer_balance_write (SECURITY DEFINER; its third definition; base V20261125120100__sal_receipt), the receipt's branch:
--         ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO' THEN
--           delta := NEW.amount;
--      +  -- BR-CLI-005, BR-SAL-022 (10a-2): a returned cheque's receipt stops counting, and counts again at its return's void.
--      +  ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'DEVUELTO' THEN
--      +    delta := NEW.amount;
--      +  ELSIF OLD.status = 'DEVUELTO' AND NEW.status = 'CONTABILIZADO' THEN
--      +    delta := -NEW.amount;
--         ELSE
--    No new definer function (db/CLAUDE.md); the owner and the revoked PUBLIC grant are kept (and revoked again).
--
--    Not replaced, read for this change: sale_guard (it refuses a sale's void only while a CONTABILIZADO receipt applies, so a sale
--    whose receipts are returned is voidable, UC-SAL-011 A4), sale_receipts_hold (it counts CONTABILIZADO receipts: run by
--    receipt_check above for a receipt applied again), customer_balance_drift (live credit sales less CONTABILIZADO receipts: a
--    DEVUELTO receipt is in neither), receipt_insert_check (insert only; a receipt is never inserted DEVUELTO), receipt_applications_
--    agree, journal_entry_receipt_check and cash_session_document_lock (a CHEQUE receipt names no cash session).
--
-- Lock order (UseCase-SAL.md, "The returned cheques", "Lock order", as built): a return, the receipt FOR NO KEY UPDATE, its sales in
-- id order FOR NO KEY UPDATE, the customer FOR NO KEY UPDATE, the receipt's bank account FOR SHARE, from a line treasury's statement
-- and line (StatementPostings.lockLine), the posting, the match and the claim, the insert of the return and the receipt's update;
-- its void, the receipt, the live return FOR NO KEY UPDATE, the sales in id order, the customer, Postings.voidFor, the claim's
-- release, the updates. The guard's receipt lock and receipt_check's sale locks are taken again in the same order, held already.
-- A maintenance void of a return by hand locks its receipt first (SELECT ... FOR NO KEY UPDATE), as the application does: an
-- UPDATE of the return alone locks the return before the receipt (db-reviewer 2026-11-27, I2).
--
-- Money in cents (ADR-0005): a return's amount is its receipt's, within 1 to 1 000 000 000 000.

-- 1 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE receipt_return (
  id                 uuid        PRIMARY KEY,
  tenant_id          uuid        NOT NULL REFERENCES tenant (id),
  receipt_id         uuid        NOT NULL,
  -- Today in Guatemala, or from a statement line a day of its window (BR-TRE-015); never before the receipt (the guard).
  return_date        date        NOT NULL CONSTRAINT receipt_return_date_ck CHECK (return_date >= DATE '2026-01-01'),
  amount             bigint      NOT NULL CONSTRAINT receipt_return_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  -- The receipt's debit_account_id: its bank account's ledger account, which line 1 of the return's entry credits.
  credit_account_id  uuid        NOT NULL,
  reason             text        NOT NULL CONSTRAINT receipt_return_reason_ck
                                   CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 500),
  statement_line_id  uuid,
  status             text        NOT NULL DEFAULT 'REGISTRADA' CONSTRAINT receipt_return_status_ck
                                   CHECK (status IN ('REGISTRADA', 'ANULADA')),
  entry_id           uuid        NOT NULL,
  void_reason        text        CONSTRAINT receipt_return_void_reason_ck
                                   CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500),
  voided_at          timestamptz,
  voided_by          uuid,
  created_at         timestamptz NOT NULL DEFAULT now(),
  created_by         uuid        NOT NULL,
  updated_at         timestamptz NOT NULL DEFAULT now(),
  updated_by         uuid,
  version            bigint      NOT NULL DEFAULT 1,
  CONSTRAINT receipt_return_tenant_id_uq UNIQUE (tenant_id, id),
  -- One return per entry (ADR-0016); also the entry's foreign key.
  CONSTRAINT receipt_return_entry_key UNIQUE (tenant_id, entry_id),
  CONSTRAINT receipt_return_void_ck CHECK (
    (status = 'REGISTRADA' AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADA' AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)),
  CONSTRAINT receipt_return_receipt_fk FOREIGN KEY (tenant_id, receipt_id) REFERENCES receipt (tenant_id, id),
  CONSTRAINT receipt_return_credit_account_fk FOREIGN KEY (tenant_id, credit_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT receipt_return_statement_line_fk FOREIGN KEY (tenant_id, statement_line_id)
    REFERENCES bank_statement_line (tenant_id, id),
  CONSTRAINT receipt_return_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- A receipt's returns, newest first (UC-SAL-008's `returns`), the live return of a page of receipts (the receipt's shape, UC-SAL-007),
-- the returns that count at a date (UC-SAL-006), the void's lock of the live return (UC-SAL-012), and the receipt's foreign key.
CREATE INDEX receipt_return_receipt_idx ON receipt_return (tenant_id, receipt_id, created_at, id);
-- BR-SAL-022: one live return per receipt.
CREATE UNIQUE INDEX receipt_return_live_key ON receipt_return (tenant_id, receipt_id) WHERE status = 'REGISTRADA';
-- The foreign keys (a statement line's or an account's change).
CREATE INDEX receipt_return_statement_line_idx ON receipt_return (tenant_id, statement_line_id) WHERE statement_line_id IS NOT NULL;
CREATE INDEX receipt_return_credit_account_idx ON receipt_return (tenant_id, credit_account_id);

ALTER TABLE receipt DROP CONSTRAINT receipt_status_ck;
ALTER TABLE receipt ADD CONSTRAINT receipt_status_ck CHECK (status IN ('CONTABILIZADO', 'ANULADO', 'DEVUELTO')) NOT VALID;
ALTER TABLE receipt VALIDATE CONSTRAINT receipt_status_ck;

-- 2 ---------------------------------------------------------------------------------------------------------------
CREATE FUNCTION receipt_return_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own  text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
  r    record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    -- The receipt FOR NO KEY UPDATE (the application holds it already; an owner's insert takes it first too), then read.
    SELECT number, status, form, amount, debit_account_id, receipt_date INTO r FROM public.receipt
     WHERE tenant_id = NEW.tenant_id AND id = NEW.receipt_id FOR NO KEY UPDATE;
    IF NEW.status <> 'REGISTRADA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'receipt_return: a return is inserted REGISTRADA at version 1 (BR-SAL-022)' USING ERRCODE = 'check_violation';
    END IF;
    IF r.form IS DISTINCT FROM 'CHEQUE' OR r.status IS DISTINCT FROM 'CONTABILIZADO' THEN
      RAISE EXCEPTION 'receipt_return: only a posted cheque receipt is returned (BR-SAL-022)' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.amount IS DISTINCT FROM r.amount OR NEW.credit_account_id IS DISTINCT FROM r.debit_account_id THEN
      RAISE EXCEPTION 'receipt_return: a return is of its receipt''s amount and credits the account the receipt debited (BR-SAL-022)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.return_date < r.receipt_date THEN
      RAISE EXCEPTION 'receipt_return: a return is not dated before its receipt % (BR-SAL-022)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'REGISTRADA' AND NEW.status = 'ANULADA') THEN
    RAISE EXCEPTION 'receipt_return: % to % is not a change of BR-SAL-022', OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'receipt_return: a void changes only its own columns (BR-SAL-022)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 OR NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_at IS DISTINCT FROM NEW.updated_at THEN
    RAISE EXCEPTION 'receipt_return: a void is recorded for its updater, the version up by one' USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded a return cannot void it (the receipt's own recorder may record the return, the user's decision).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'receipt_return: whoever recorded a return cannot void it (BR-APR-007)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER receipt_return_guard_tg BEFORE INSERT OR UPDATE ON receipt_return FOR EACH ROW EXECUTE FUNCTION receipt_return_guard();
CREATE TRIGGER receipt_return_no_delete_tg BEFORE DELETE ON receipt_return FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER receipt_return_no_truncate_tg BEFORE TRUNCATE ON receipt_return FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 3 ---------------------------------------------------------------------------------------------------------------
-- BR-SAL-022: a receipt is DEVUELTO exactly while a REGISTRADA return names it, as both stand at commit.
CREATE FUNCTION receipt_return_state_agrees(p_tenant uuid, p_receipt uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
BEGIN
  SELECT number, status INTO r FROM public.receipt WHERE tenant_id = p_tenant AND id = p_receipt;
  IF (r.status = 'DEVUELTO') IS DISTINCT FROM EXISTS (
       SELECT 1 FROM public.receipt_return t
        WHERE t.tenant_id = p_tenant AND t.receipt_id = p_receipt AND t.status = 'REGISTRADA') THEN
    RAISE EXCEPTION 'receipt %: it is DEVUELTO exactly while a registered return names it (BR-SAL-022)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The agreement of one return with its receipt, its entry, its statement line and its claim, as all stand at commit. [p_recorded]:
-- the event is the return's insert, so a line it was recorded from must be matched in this very transaction (BR-TRE-015). Writers:
-- no savepoint between a return's insert and its match (a row written in a subtransaction carries the subtransaction's xid, so the
-- xmin test below would refuse it).
CREATE FUNCTION receipt_return_agrees(p_tenant uuid, p_return uuid, p_recorded boolean) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  t  record;
  r  record;
  k  record;
BEGIN
  SELECT * INTO t FROM public.receipt_return WHERE tenant_id = p_tenant AND id = p_return;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'receipt_return %: an entry or a claim of a return needs its return (BR-JRN-014)', p_return
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT * INTO r FROM public.receipt WHERE tenant_id = t.tenant_id AND id = t.receipt_id;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = t.tenant_id AND e.id = t.entry_id AND e.origin = 'SALES' AND e.type = 'EG'
          AND e.document_type = 'RECEIPT_RETURN' AND e.document_id = t.id AND e.document_purpose = 'MAIN'
          AND e.entry_date = t.return_date AND e.total = t.amount AND e.reference = r.number
          AND e.line_count = r.application_count + 1
          AND e.status = CASE t.status WHEN 'REGISTRADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'receipt_return %: its entry must be its own, of its date and amount and the receipt''s number, posted while registered and voided once annulled (BR-JRN-014, BR-SAL-022)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-JRN-016, BR-SAL-022: line 1 credits the amount on the account the receipt debited, with no dimension; line n + 1 debits, on
  -- the account and the dimension values of the receipt's entry line n + 1 (the credit of application n), that line's amount.
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = t.tenant_id AND l.entry_id = t.entry_id)
       <> r.application_count + 1
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = t.tenant_id AND l.entry_id = t.entry_id
          AND NOT (
            (l.line_no = 1 AND l.credit = t.amount AND l.debit = 0 AND l.account_id = t.credit_account_id
             AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR EXISTS (
              SELECT 1 FROM public.journal_entry_line rl
               WHERE rl.tenant_id = r.tenant_id AND rl.entry_id = r.entry_id AND rl.line_no = l.line_no AND l.line_no > 1
                 AND rl.credit > 0 AND rl.debit = 0 AND l.debit = rl.credit AND l.credit = 0 AND l.account_id = rl.account_id
                 AND l.branch_id IS NOT DISTINCT FROM rl.branch_id AND l.cost_center_id IS NOT DISTINCT FROM rl.cost_center_id
                 AND l.business_line_id IS NOT DISTINCT FROM rl.business_line_id
                 AND l.project_id IS NOT DISTINCT FROM rl.project_id))) THEN
    RAISE EXCEPTION 'receipt_return %: its entry credits the amount on the receipt''s bank account first, and each debit copies the receipt''s credit line for the same application (BR-JRN-016, BR-SAL-022)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.bank_account b
        WHERE b.tenant_id = r.tenant_id AND b.id = r.bank_account_id AND b.has_movements AND b.ledger_account_id = t.credit_account_id) THEN
    RAISE EXCEPTION 'receipt_return %: the receipt''s bank account is marked as having movements and still names the account it credits (BR-TRE-008)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.receipt_return_state_agrees(t.tenant_id, t.receipt_id);
  -- BR-TRE-015: recorded from a line, matched with it alone in this transaction: a movement line of the receipt's bank account of
  -- the amount below zero, in an open statement, with line 1 of its entry alone, dated within the line's window.
  IF p_recorded AND t.statement_line_id IS NOT NULL AND NOT EXISTS (
       SELECT 1 FROM public.bank_statement_line l
         JOIN public.bank_match m ON m.tenant_id = l.tenant_id AND m.id = l.match_id
         JOIN public.bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id
         JOIN public.bank_match_item i ON i.tenant_id = m.tenant_id AND i.match_id = m.id
        WHERE l.tenant_id = t.tenant_id AND l.id = t.statement_line_id AND l.status = 'CONCILIADA' AND l.kind = 'MOVIMIENTO'
          AND l.bank_account_id = r.bank_account_id AND l.amount = -t.amount
          AND m.status = 'ACTIVA' AND m.xmin = pg_current_xact_id()::xid AND m.line_count = 1 AND m.item_count = 1
          AND i.entry_id = t.entry_id AND i.line_no = 1 AND s.status = 'ABIERTO'
          AND t.return_date >= l.line_date AND t.return_date >= make_date(s.year, s.month, 1)
          AND t.return_date < make_date(s.year, s.month, 1) + interval '1 month') THEN
    RAISE EXCEPTION 'receipt_return %: recorded from a statement line, it is matched with it when it is recorded, dated within the line''s window (BR-TRE-015)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-016: recorded from a line, it holds the line's claim for its entry, live while it is and released once voided; recorded
  -- without one, it holds none.
  SELECT x.statement_line_id, x.entry_id, x.status INTO k FROM public.bank_statement_line_claim x
   WHERE x.tenant_id = t.tenant_id AND x.document_type = 'RECEIPT_RETURN' AND x.document_id = t.id;
  IF (t.statement_line_id IS NULL AND FOUND)
     OR (t.statement_line_id IS NOT NULL AND (NOT FOUND
         OR (k.statement_line_id, k.entry_id, k.status)
            IS DISTINCT FROM (t.statement_line_id, t.entry_id, CASE t.status WHEN 'REGISTRADA' THEN 'ACTIVA' ELSE 'LIBERADA' END))) THEN
    RAISE EXCEPTION 'receipt_return %: recorded from a statement line, it holds the line''s claim while registered and releases it once annulled (BR-TRE-016)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION receipt_return_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.receipt_return_agrees(NEW.tenant_id, NEW.id, TG_OP = 'INSERT');
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER receipt_return_check_tg
  AFTER INSERT OR UPDATE ON receipt_return DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION receipt_return_check();

-- The journal's side: an entry naming a return is that return's entry, and agrees with it whenever it is inserted or changes state
-- (a void of the entry alone is refused at commit, BR-JRN-014; a return entry whose debit lines are not the receipt's credit lines is
-- refused, BR-JRN-016).
CREATE FUNCTION journal_entry_receipt_return_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.receipt_return t
                  WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.document_id AND t.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a cheque''s return is that return''s entry (BR-JRN-014, BR-JRN-016)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.receipt_return_agrees(NEW.tenant_id, NEW.document_id, false);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_receipt_return_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'RECEIPT_RETURN') EXECUTE FUNCTION journal_entry_receipt_return_check();

-- 4 ---------------------------------------------------------------------------------------------------------------
-- The claim's side for this type: a claim naming a return is that return's (its line, its entry), and their states agree.
CREATE FUNCTION bank_statement_line_claim_return_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.receipt_return t
                  WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.document_id AND t.statement_line_id = NEW.statement_line_id
                    AND t.entry_id = NEW.entry_id) THEN
    RAISE EXCEPTION 'bank_statement_line_claim %: it names a cheque''s return recorded from its line, with its entry (BR-TRE-016)',
      NEW.id USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.receipt_return_agrees(NEW.tenant_id, NEW.document_id, false);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER bank_statement_line_claim_return_tg
  AFTER INSERT OR UPDATE ON bank_statement_line_claim DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'RECEIPT_RETURN') EXECUTE FUNCTION bank_statement_line_claim_return_check();

-- Called by the trigger functions, which run as the application role.
GRANT EXECUTE ON FUNCTION receipt_return_state_agrees(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION receipt_return_agrees(uuid, uuid, boolean) TO bba_app;

-- 5 ---------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION receipt_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
  returned text[] := ARRAY['status', 'updated_at', 'updated_by', 'version'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'CONTABILIZADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'receipt %: a receipt is inserted CONTABILIZADO at version 1 (BR-SAL-020)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- BR-SAL-022 (10a-2): a cheque's return and its void, each in the transaction of the return's insert or void: the status,
  -- the update trace and the version only, and DEVUELTO exactly while a REGISTRADA return names the receipt (the return is
  -- inserted before the receipt turns DEVUELTO, and voided before it turns back).
  IF (OLD.status = 'CONTABILIZADO' AND NEW.status = 'DEVUELTO') OR (OLD.status = 'DEVUELTO' AND NEW.status = 'CONTABILIZADO') THEN
    IF (to_jsonb(NEW) - returned) IS DISTINCT FROM (to_jsonb(OLD) - returned) THEN
      RAISE EXCEPTION 'receipt %: a return or its void changes only the status (BR-SAL-022)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'receipt %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF (NEW.status = 'DEVUELTO') IS DISTINCT FROM EXISTS (
         SELECT 1 FROM public.receipt_return t WHERE t.tenant_id = OLD.tenant_id AND t.receipt_id = OLD.id AND t.status = 'REGISTRADA') THEN
      RAISE EXCEPTION 'receipt %: it is DEVUELTO exactly while a registered return names it (BR-SAL-022)', OLD.number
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
  -- BR-APR-007: whoever recorded the receipt cannot void it (voided_by is set exactly when ANULADO, receipt_void_ck).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'receipt %: whoever recorded a receipt cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE OR REPLACE FUNCTION receipt_entry_agrees(p_tenant uuid, p_receipt uuid) RETURNS void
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
          AND e.status = CASE r.status WHEN 'CONTABILIZADO' THEN 'POSTED' WHEN 'DEVUELTO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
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

CREATE OR REPLACE FUNCTION receipt_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a record;
BEGIN
  IF TG_TABLE_NAME = 'receipt_application' THEN
    PERFORM public.receipt_applications_agree(NEW.tenant_id, NEW.receipt_id);
    PERFORM public.sale_receipts_hold(NEW.tenant_id, NEW.sale_id);
    RETURN NULL;
  END IF;
  PERFORM public.receipt_applications_agree(NEW.tenant_id, NEW.id);
  PERFORM public.receipt_entry_agrees(NEW.tenant_id, NEW.id);
  -- BR-SAL-022 (10a-2): DEVUELTO exactly while a REGISTRADA return names it.
  PERFORM public.receipt_return_state_agrees(NEW.tenant_id, NEW.id);
  -- BR-SAL-017, BR-SAL-022 (UC-SAL-012 E7, E8): back to CONTABILIZADO, its applications count again, so each sale holds them
  -- (sale_receipts_hold, locking the sales in id order, as the application locks them).
  IF TG_OP = 'UPDATE' AND OLD.status = 'DEVUELTO' AND NEW.status = 'CONTABILIZADO' THEN
    FOR a IN SELECT x.sale_id FROM public.receipt_application x
              WHERE x.tenant_id = NEW.tenant_id AND x.receipt_id = NEW.id ORDER BY x.sale_id LOOP
      PERFORM public.sale_receipts_hold(NEW.tenant_id, a.sale_id);
    END LOOP;
  END IF;
  RETURN NULL;
END
$$;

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
    -- BR-CLI-005, BR-SAL-022 (10a-2): a returned cheque's receipt stops counting, and counts again at its return's void.
    ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'DEVUELTO' THEN
      delta := NEW.amount;
    ELSIF OLD.status = 'DEVUELTO' AND NEW.status = 'CONTABILIZADO' THEN
      delta := -NEW.amount;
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

-- ---- isolation and grants ------------------------------------------------------------------------------------------
ALTER TABLE receipt_return ENABLE ROW LEVEL SECURITY;
ALTER TABLE receipt_return FORCE ROW LEVEL SECURITY;
CREATE POLICY receipt_return_isolation ON receipt_return
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-SAL-011 inserts a return (status and version take their defaults); UC-SAL-012 voids it. Nothing deletes one. The receipt's
-- status column is already granted (UC-SAL-010).
GRANT SELECT ON receipt_return TO bba_app;
GRANT INSERT (id, tenant_id, receipt_id, return_date, amount, credit_account_id, reason, statement_line_id, entry_id, created_at,
  created_by, updated_at, updated_by) ON receipt_return TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON receipt_return TO bba_app;
