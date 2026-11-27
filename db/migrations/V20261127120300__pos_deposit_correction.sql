-- The corrections of a closed cash session's deposits (increment 10a-2, stage 1). Owning module: sales (package sales.pos).
-- Implements: UC-POS-010 (a correction: OTRA_CUENTA, FALTANTE or SOBRANTE, posted at once, optionally from a bank statement line and
-- matched with it), UC-POS-011 (its void by another person than its author and the session's cashier), UC-POS-006 E11 (a deposit with
-- a live correction is not voided); BR-POS-009, BR-POS-002, BR-APR-007, BR-TRE-008, BR-TRE-015, BR-TRE-016, BR-JRN-014. After the
-- ledger's V20261127120200__jrn_deposit_correction_type and treasury's V20261127120100__tre_statement_line_claim.
--
-- 1. cash_deposit_correction: one row per correction, its entry posted in the same transaction through ledger.api.Postings. The
--    accounts its entry names are stored as they were read at the record (debit_account_id, credit_account_id), as a deposit stores
--    its own: for OTRA_CUENTA the other bank account's ledger account and the deposit's debit_account_id; for FALTANTE the
--    CASH_DIFFERENCE role's account and the deposit's debit_account_id; for SOBRANTE the reverse. Standard columns.
-- 2. cash_deposit_correction_guard: an insert is REGISTRADA at version 1, of a PENDIENTE_CONCILIACION deposit of a CERRADA session
--    (the session read FOR SHARE, then the deposit FOR NO KEY UPDATE: the application's order, which an owner's insert takes too; an
--    owner's update locks its row first, db-reviewer 2026-11-27, I2),
--    its cash_session_id the deposit's, its created_by not the session's cashier (BR-POS-009), the accounts the kind says (the
--    CASH_DIFFERENCE role's account at that moment; the other bank account active, in GTQ, not the deposit's, its ledger account
--    the debit), and the bound of BR-POS-009: the deposit's credited (its amount, less its live OTRA_CUENTA and FALTANTE, plus its
--    live SOBRANTE) not below zero, its live overages not above its amount; an amount (FALTANTE, SOBRANTE) recorded from a statement
--    line only as the deposit's first live correction (UC-POS-010 E11; db-reviewer W1). The only change is REGISTRADA to ANULADA with the void's
--    columns, by its updater, who is neither its author (BR-APR-007) nor the session's cashier (BR-POS-009), and only while the void
--    keeps credited not below zero (an overage another correction relies on, UC-POS-011 E7); every other column frozen. No delete.
-- 3. The correction and its entry agree at commit (the document pattern of db/CLAUDE.md, "BBA addition"; the fourteenth trigger on a
--    lower module's table is journal_entry_cash_deposit_correction_tg): its own entry (SALES; TB, EG or IN by the kind;
--    CASH_DEPOSIT_CORRECTION, MAIN), of its date, its amount and the deposit's slip, posted while REGISTRADA and voided once ANULADA,
--    of two lines of the amount, line 1 the bank account whose statement shows the correction (the debit for OTRA_CUENTA and
--    SOBRANTE, the credit for FALTANTE), line 2 the other side, both with the session's branch and the correction's dimensions; for
--    OTRA_CUENTA the other bank account marked as having movements and still on the debited ledger account (BR-TRE-008). Recorded
--    from a statement line: at its insert, the line matched in this transaction with line 1 of its entry (and, for an amount, with
--    line 1 of the deposit's entry), in an open statement, dated within the line's window, the line of the bank account the kind
--    needs and of the amount it needs; and always the line's claim (treasury's bank_statement_line_claim, BR-TRE-016) for its entry,
--    ACTIVA while REGISTRADA, LIBERADA once ANULADA; without a line, no claim.
-- 4. The claim's side for this type: bank_statement_line_claim_correction_tg, a constraint trigger of this module on treasury's
--    claim table (WHEN the document type is CASH_DEPOSIT_CORRECTION; the fifteenth trigger on a lower module's table), so no live
--    claim names a correction that is not live and recorded from that line, whoever writes the claim. Treasury's own trigger on the
--    claim covers its two types; this migration owns the check of its own type because treasury's migrations do not read sales'
--    tables (ADR-0013). Treasury's V20261127120400__tre_claim_correction_type then lets the claim name this type.
-- 5. cash_deposit_guard, replaced (its third definition, base V20261126120000__pos_deposit_after_close): the void of a deposit is
--    refused while a REGISTRADA correction names it (UC-POS-006 E11). The diff, unified, old to new:
--      @@ the end of the UPDATE branch @@
--         IF status IS DISTINCT FROM 'ABIERTA' AND NOT (status = 'CERRADA' AND OLD.after_close) THEN
--           RAISE EXCEPTION 'cash_deposit: a deposit is voided only while its session is open (BR-POS-002)' USING ERRCODE = 'check_violation';
--         END IF;
--      +  -- BR-POS-009 (10a-2): a deposit with a live correction is not voided; its corrections are voided first (UC-POS-011).
--      +  IF EXISTS (SELECT 1 FROM public.cash_deposit_correction c
--      +              WHERE c.tenant_id = OLD.tenant_id AND c.cash_deposit_id = OLD.id AND c.status = 'REGISTRADA') THEN
--      +    RAISE EXCEPTION 'cash_deposit: a deposit with live corrections is not voided (BR-POS-009)' USING ERRCODE = 'check_violation';
--      +  END IF;
--         RETURN NEW;
--    The deposit's row is locked by the void's UPDATE before its BEFORE trigger runs, and a correction's insert takes the same row
--    FOR NO KEY UPDATE first, so each waits for the other and reads it committed (READ COMMITTED, a new snapshot per statement).
--
-- Lock order (UseCase-POS.md, "Deposit corrections", "Lock order"): a correction, the session FOR SHARE, the deposit FOR NO KEY
-- UPDATE, the bank accounts, treasury's statement and line, the posting, the match and the claim, the insert; its void, the session
-- FOR SHARE, the deposit FOR NO KEY UPDATE, the correction FOR NO KEY UPDATE, Postings.voidFor, the claim's release, the update.
--
-- Money in cents (ADR-0005): a correction's amount within 1 to 1 000 000 000 000, the journal line's cap.

-- 1 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE cash_deposit_correction (
  id                      uuid        PRIMARY KEY,
  tenant_id               uuid        NOT NULL REFERENCES tenant (id),
  cash_deposit_id         uuid        NOT NULL,
  -- The deposit's session (the guard checks it): its branch is the entry's, its cashier is barred.
  cash_session_id         uuid        NOT NULL,
  kind                    text        NOT NULL CONSTRAINT cash_deposit_correction_kind_ck
                                        CHECK (kind IN ('OTRA_CUENTA', 'FALTANTE', 'SOBRANTE')),
  amount                  bigint      NOT NULL CONSTRAINT cash_deposit_correction_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  target_bank_account_id  uuid,
  debit_account_id        uuid        NOT NULL,
  credit_account_id       uuid        NOT NULL,
  correction_date         date        NOT NULL CONSTRAINT cash_deposit_correction_date_ck CHECK (correction_date >= DATE '2026-01-01'),
  reason                  text        NOT NULL CONSTRAINT cash_deposit_correction_reason_ck
                                        CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 500
                                               AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  cost_center_id          uuid,
  business_line_id        uuid,
  project_id              uuid,
  statement_line_id       uuid,
  status                  text        NOT NULL DEFAULT 'REGISTRADA' CONSTRAINT cash_deposit_correction_status_ck
                                        CHECK (status IN ('REGISTRADA', 'ANULADA')),
  entry_id                uuid        NOT NULL,
  void_reason             text        CONSTRAINT cash_deposit_correction_void_reason_ck
                                        CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                               AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at               timestamptz,
  voided_by               uuid,
  created_at              timestamptz NOT NULL DEFAULT now(),
  created_by              uuid        NOT NULL,
  updated_at              timestamptz NOT NULL DEFAULT now(),
  updated_by              uuid,
  version                 bigint      NOT NULL DEFAULT 1,
  CONSTRAINT cash_deposit_correction_tenant_id_uq UNIQUE (tenant_id, id),
  -- One correction per entry (ADR-0016); also the entry's foreign key.
  CONSTRAINT cash_deposit_correction_entry_key UNIQUE (tenant_id, entry_id),
  -- BR-POS-009: the other bank account exactly for OTRA_CUENTA.
  CONSTRAINT cash_deposit_correction_target_ck CHECK ((kind = 'OTRA_CUENTA') = (target_bank_account_id IS NOT NULL)),
  CONSTRAINT cash_deposit_correction_accounts_ck CHECK (debit_account_id <> credit_account_id),
  CONSTRAINT cash_deposit_correction_void_ck CHECK (
    (status = 'REGISTRADA' AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADA' AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)),
  CONSTRAINT cash_deposit_correction_deposit_fk FOREIGN KEY (tenant_id, cash_deposit_id) REFERENCES cash_deposit (tenant_id, id),
  CONSTRAINT cash_deposit_correction_session_fk FOREIGN KEY (tenant_id, cash_session_id) REFERENCES cash_session (tenant_id, id),
  CONSTRAINT cash_deposit_correction_target_fk FOREIGN KEY (tenant_id, target_bank_account_id)
    REFERENCES bank_account (tenant_id, id),
  CONSTRAINT cash_deposit_correction_debit_account_fk FOREIGN KEY (tenant_id, debit_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT cash_deposit_correction_credit_account_fk FOREIGN KEY (tenant_id, credit_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT cash_deposit_correction_statement_line_fk FOREIGN KEY (tenant_id, statement_line_id)
    REFERENCES bank_statement_line (tenant_id, id),
  CONSTRAINT cash_deposit_correction_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id),
  CONSTRAINT cash_deposit_correction_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT cash_deposit_correction_business_line_fk FOREIGN KEY (tenant_id, business_line_id)
    REFERENCES business_line (tenant_id, id),
  CONSTRAINT cash_deposit_correction_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id)
);

-- A deposit's corrections, newest first on the session's page (UC-POS-002), its credited figure and live overages under its lock
-- (the guard, UC-POS-010 E8, UC-POS-011 E7), the deposit's void (UC-POS-006 E11), and the deposit's foreign key.
CREATE INDEX cash_deposit_correction_deposit_idx ON cash_deposit_correction (tenant_id, cash_deposit_id, created_at, id)
  INCLUDE (kind, amount, status);
-- The foreign keys (a change of an account's, a value's or a bank account's state; a session's corrections).
CREATE INDEX cash_deposit_correction_session_idx ON cash_deposit_correction (tenant_id, cash_session_id);
CREATE INDEX cash_deposit_correction_target_idx ON cash_deposit_correction (tenant_id, target_bank_account_id)
  WHERE target_bank_account_id IS NOT NULL;
CREATE INDEX cash_deposit_correction_statement_line_idx ON cash_deposit_correction (tenant_id, statement_line_id)
  WHERE statement_line_id IS NOT NULL;
CREATE INDEX cash_deposit_correction_debit_account_idx ON cash_deposit_correction (tenant_id, debit_account_id);
CREATE INDEX cash_deposit_correction_credit_account_idx ON cash_deposit_correction (tenant_id, credit_account_id);
CREATE INDEX cash_deposit_correction_cost_center_idx ON cash_deposit_correction (tenant_id, cost_center_id)
  WHERE cost_center_id IS NOT NULL;
CREATE INDEX cash_deposit_correction_business_line_idx ON cash_deposit_correction (tenant_id, business_line_id)
  WHERE business_line_id IS NOT NULL;
CREATE INDEX cash_deposit_correction_project_idx ON cash_deposit_correction (tenant_id, project_id) WHERE project_id IS NOT NULL;

-- 2 ---------------------------------------------------------------------------------------------------------------
-- BR-POS-009: what the deposit [p_deposit] still credits its own bank account now, and its live overages (cents). VOLATILE: the
-- callers lock the deposit first, in a statement of their own, and read this after.
CREATE FUNCTION cash_deposit_credited(p_tenant uuid, p_deposit uuid, OUT credited bigint, OUT overages bigint)
LANGUAGE sql
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT d.amount - coalesce(sum(c.amount) FILTER (WHERE c.kind IN ('OTRA_CUENTA', 'FALTANTE')), 0)
           + coalesce(sum(c.amount) FILTER (WHERE c.kind = 'SOBRANTE'), 0),
         coalesce(sum(c.amount) FILTER (WHERE c.kind = 'SOBRANTE'), 0)
    FROM public.cash_deposit d
    LEFT JOIN public.cash_deposit_correction c
      ON c.tenant_id = d.tenant_id AND c.cash_deposit_id = d.id AND c.status = 'REGISTRADA'
   WHERE d.tenant_id = p_tenant AND d.id = p_deposit
   GROUP BY d.amount
$$;

GRANT EXECUTE ON FUNCTION cash_deposit_credited(uuid, uuid) TO bba_app;

CREATE FUNCTION cash_deposit_correction_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own  text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
  s    record;
  d    record;
  t    record;
  b    record;
  diff uuid;
BEGIN
  -- The session FOR SHARE, then the deposit FOR NO KEY UPDATE (the application holds both already; an owner's insert takes them in
  -- the same order), then the deposit's figures read after the lock, in statements of their own.
  SELECT status, cashier_id INTO s FROM public.cash_session
   WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR SHARE;
  PERFORM 1 FROM public.cash_deposit WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_deposit_id FOR NO KEY UPDATE;
  SELECT cash_session_id, bank_account_id, debit_account_id, amount, status INTO d FROM public.cash_deposit
   WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_deposit_id;
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'REGISTRADA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_deposit_correction: a correction is inserted REGISTRADA at version 1 (BR-POS-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF d.cash_session_id IS DISTINCT FROM NEW.cash_session_id THEN
      RAISE EXCEPTION 'cash_deposit_correction: it names its deposit''s session (BR-POS-009)' USING ERRCODE = 'check_violation';
    END IF;
    IF s.status IS DISTINCT FROM 'CERRADA' OR d.status IS DISTINCT FROM 'PENDIENTE_CONCILIACION' THEN
      RAISE EXCEPTION 'cash_deposit_correction: only a live deposit of a closed session is corrected (BR-POS-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.created_by = s.cashier_id THEN
      RAISE EXCEPTION 'cash_deposit_correction: the session''s cashier does not correct its deposits (BR-POS-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.kind = 'OTRA_CUENTA' THEN
      SELECT ledger_account_id, active, currency INTO b FROM public.bank_account
       WHERE tenant_id = NEW.tenant_id AND id = NEW.target_bank_account_id;
      IF NEW.target_bank_account_id = d.bank_account_id OR b.active IS DISTINCT FROM true OR b.currency IS DISTINCT FROM 'GTQ'
         OR NEW.debit_account_id IS DISTINCT FROM b.ledger_account_id OR NEW.credit_account_id IS DISTINCT FROM d.debit_account_id THEN
        RAISE EXCEPTION 'cash_deposit_correction: OTRA_CUENTA debits another active bank account in GTQ and credits the deposit''s (BR-POS-009)'
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      SELECT account_id INTO diff FROM public.system_account WHERE tenant_id = NEW.tenant_id AND role = 'CASH_DIFFERENCE';
      IF diff IS NULL
         OR (NEW.kind = 'FALTANTE' AND (NEW.debit_account_id <> diff OR NEW.credit_account_id <> d.debit_account_id))
         OR (NEW.kind = 'SOBRANTE' AND (NEW.debit_account_id <> d.debit_account_id OR NEW.credit_account_id <> diff)) THEN
        RAISE EXCEPTION 'cash_deposit_correction: a shortage or an overage posts between the deposit''s bank account and the CASH_DIFFERENCE role''s account (BR-POS-009)'
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    -- UC-POS-010 E11 (db-reviewer 2026-11-27, W1): an amount corrected from a statement line is the deposit's first live correction
    -- (the line was matched with the deposit's whole amount less or plus this one), read under the deposit's lock.
    IF NEW.statement_line_id IS NOT NULL AND NEW.kind IN ('FALTANTE', 'SOBRANTE') AND EXISTS (
         SELECT 1 FROM public.cash_deposit_correction x
          WHERE x.tenant_id = NEW.tenant_id AND x.cash_deposit_id = NEW.cash_deposit_id AND x.status = 'REGISTRADA') THEN
      RAISE EXCEPTION 'cash_deposit_correction: an amount from a statement line is only the deposit''s first live correction (BR-POS-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO t FROM public.cash_deposit_credited(NEW.tenant_id, NEW.cash_deposit_id);
    IF (NEW.kind IN ('OTRA_CUENTA', 'FALTANTE') AND t.credited - NEW.amount < 0)
       OR (NEW.kind = 'SOBRANTE' AND t.overages + NEW.amount > d.amount) THEN
      RAISE EXCEPTION 'cash_deposit_correction: % above what the deposit still credits % or overages above its amount (BR-POS-009)',
        NEW.amount, t.credited USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'REGISTRADA' AND NEW.status = 'ANULADA') THEN
    RAISE EXCEPTION 'cash_deposit_correction: % to % is not a change of BR-POS-009', OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'cash_deposit_correction: a void changes only its own columns (BR-POS-009)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 OR NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_at IS DISTINCT FROM NEW.updated_at THEN
    RAISE EXCEPTION 'cash_deposit_correction: a void is recorded for its updater, the version up by one' USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007, BR-POS-009: neither its author nor the session's cashier voids it.
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'cash_deposit_correction: whoever recorded a correction cannot void it (BR-APR-007)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.voided_by = s.cashier_id THEN
    RAISE EXCEPTION 'cash_deposit_correction: the session''s cashier does not void its corrections (BR-POS-009)'
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-009: an overage's void leaves the deposit crediting zero or more (UC-POS-011 E7).
  IF OLD.kind = 'SOBRANTE' THEN
    SELECT * INTO t FROM public.cash_deposit_credited(NEW.tenant_id, NEW.cash_deposit_id);
    IF t.credited - OLD.amount < 0 THEN
      RAISE EXCEPTION 'cash_deposit_correction: the void of an overage would leave the deposit crediting % (BR-POS-009)',
        t.credited - OLD.amount USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER cash_deposit_correction_guard_tg BEFORE INSERT OR UPDATE ON cash_deposit_correction
  FOR EACH ROW EXECUTE FUNCTION cash_deposit_correction_guard();
CREATE TRIGGER cash_deposit_correction_no_delete_tg BEFORE DELETE ON cash_deposit_correction
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER cash_deposit_correction_no_truncate_tg BEFORE TRUNCATE ON cash_deposit_correction
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 3 ---------------------------------------------------------------------------------------------------------------
-- The agreement of one correction with its entry, its statement line and its claim, as all stand at commit. [p_recorded]: the event
-- is the correction's insert, so a line it was recorded from must be matched in this very transaction (BR-TRE-015).
CREATE FUNCTION cash_deposit_correction_agrees(p_tenant uuid, p_correction uuid, p_recorded boolean) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  c       record;
  d       record;
  k       record;
  branch  uuid;
  bank    uuid;
  credited_line1  boolean;
BEGIN
  SELECT * INTO c FROM public.cash_deposit_correction WHERE tenant_id = p_tenant AND id = p_correction;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'cash_deposit_correction %: an entry or a claim of a correction needs its correction (BR-JRN-014)', p_correction
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT slip_reference, entry_id, bank_account_id, amount INTO d FROM public.cash_deposit
   WHERE tenant_id = c.tenant_id AND id = c.cash_deposit_id;
  SELECT s.branch_id INTO branch FROM public.cash_session s WHERE s.tenant_id = c.tenant_id AND s.id = c.cash_session_id;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = c.tenant_id AND e.id = c.entry_id AND e.origin = 'SALES'
          AND e.type = CASE c.kind WHEN 'OTRA_CUENTA' THEN 'TB' WHEN 'FALTANTE' THEN 'EG' ELSE 'IN' END
          AND e.document_type = 'CASH_DEPOSIT_CORRECTION' AND e.document_id = c.id AND e.document_purpose = 'MAIN'
          AND e.entry_date = c.correction_date AND e.total = c.amount AND e.reference = d.slip_reference AND e.line_count = 2
          AND e.status = CASE c.status WHEN 'REGISTRADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'cash_deposit_correction %: its entry must be its own, of its kind''s type, date, amount and the deposit''s slip, posted while registered and voided once annulled (BR-JRN-014, BR-POS-009)',
      c.id USING ERRCODE = 'check_violation';
  END IF;
  -- Line 1 is the bank account whose statement shows the correction: the debit for OTRA_CUENTA and SOBRANTE, the credit for FALTANTE.
  credited_line1 := c.kind = 'FALTANTE';
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = c.tenant_id AND l.entry_id = c.entry_id) <> 2
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = c.tenant_id AND l.entry_id = c.entry_id
          AND NOT (
            l.branch_id IS NOT DISTINCT FROM branch AND l.cost_center_id IS NOT DISTINCT FROM c.cost_center_id
            AND l.business_line_id IS NOT DISTINCT FROM c.business_line_id AND l.project_id IS NOT DISTINCT FROM c.project_id
            AND ((l.line_no = 1 AND NOT credited_line1 AND l.account_id = c.debit_account_id AND l.debit = c.amount AND l.credit = 0)
                 OR (l.line_no = 1 AND credited_line1 AND l.account_id = c.credit_account_id AND l.credit = c.amount AND l.debit = 0)
                 OR (l.line_no = 2 AND NOT credited_line1 AND l.account_id = c.credit_account_id AND l.credit = c.amount AND l.debit = 0)
                 OR (l.line_no = 2 AND credited_line1 AND l.account_id = c.debit_account_id AND l.debit = c.amount AND l.credit = 0)))) THEN
    RAISE EXCEPTION 'cash_deposit_correction %: its entry puts the bank its statement shows on line 1 and the other side on line 2, of its amount, with the session''s branch and its dimensions (BR-POS-009)',
      c.id USING ERRCODE = 'check_violation';
  END IF;
  IF c.kind = 'OTRA_CUENTA' AND NOT EXISTS (
       SELECT 1 FROM public.bank_account b
        WHERE b.tenant_id = c.tenant_id AND b.id = c.target_bank_account_id AND b.has_movements
          AND b.ledger_account_id = c.debit_account_id) THEN
    RAISE EXCEPTION 'cash_deposit_correction %: the other bank account is marked as having movements and still names the account it debited (BR-TRE-008)',
      c.id USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-015: recorded from a line, matched with it in this transaction: the line of the bank account the kind needs, of the
  -- amount it needs (the correction's for OTRA_CUENTA; for an amount, the deposit's less a shortage or plus an overage, matched with
  -- the deposit's line 1 too), in an open statement, dated within the line's window.
  IF p_recorded AND c.statement_line_id IS NOT NULL THEN
    bank := CASE c.kind WHEN 'OTRA_CUENTA' THEN c.target_bank_account_id ELSE d.bank_account_id END;
    IF NOT EXISTS (
         SELECT 1 FROM public.bank_statement_line l
           JOIN public.bank_match m ON m.tenant_id = l.tenant_id AND m.id = l.match_id
           JOIN public.bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id
          WHERE l.tenant_id = c.tenant_id AND l.id = c.statement_line_id AND l.status = 'CONCILIADA' AND l.bank_account_id = bank
            AND l.kind = 'MOVIMIENTO'
            AND l.amount = CASE c.kind WHEN 'OTRA_CUENTA' THEN c.amount WHEN 'FALTANTE' THEN d.amount - c.amount
                                       ELSE d.amount + c.amount END
            AND m.status = 'ACTIVA' AND m.xmin = pg_current_xact_id()::xid AND m.line_count = 1
            AND m.item_count = CASE c.kind WHEN 'OTRA_CUENTA' THEN 1 ELSE 2 END AND s.status = 'ABIERTO'
            AND EXISTS (SELECT 1 FROM public.bank_match_item i
                         WHERE i.tenant_id = m.tenant_id AND i.match_id = m.id AND i.entry_id = c.entry_id AND i.line_no = 1)
            AND (c.kind = 'OTRA_CUENTA' OR EXISTS (
                   SELECT 1 FROM public.bank_match_item i
                    WHERE i.tenant_id = m.tenant_id AND i.match_id = m.id AND i.entry_id = d.entry_id AND i.line_no = 1))
            AND c.correction_date >= l.line_date AND c.correction_date >= make_date(s.year, s.month, 1)
            AND c.correction_date < make_date(s.year, s.month, 1) + interval '1 month') THEN
      RAISE EXCEPTION 'cash_deposit_correction %: recorded from a statement line, it is matched with it when it is recorded, dated within the line''s window (BR-TRE-015)',
        c.id USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  -- BR-TRE-016: recorded from a line, it holds the line's claim for its entry, live while it is and released once voided; recorded
  -- without one, it holds none.
  SELECT x.statement_line_id, x.entry_id, x.status INTO k FROM public.bank_statement_line_claim x
   WHERE x.tenant_id = c.tenant_id AND x.document_type = 'CASH_DEPOSIT_CORRECTION' AND x.document_id = c.id;
  IF (c.statement_line_id IS NULL AND FOUND)
     OR (c.statement_line_id IS NOT NULL AND (NOT FOUND
         OR (k.statement_line_id, k.entry_id, k.status)
            IS DISTINCT FROM (c.statement_line_id, c.entry_id, CASE c.status WHEN 'REGISTRADA' THEN 'ACTIVA' ELSE 'LIBERADA' END))) THEN
    RAISE EXCEPTION 'cash_deposit_correction %: recorded from a statement line, it holds the line''s claim while registered and releases it once annulled (BR-TRE-016)',
      c.id USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION cash_deposit_correction_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.cash_deposit_correction_agrees(NEW.tenant_id, NEW.id, TG_OP = 'INSERT');
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER cash_deposit_correction_check_tg
  AFTER INSERT OR UPDATE ON cash_deposit_correction DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION cash_deposit_correction_check();

-- The journal's side: an entry naming a correction is that correction's entry, and agrees with it whenever it is inserted or changes
-- state (a void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_cash_deposit_correction_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.cash_deposit_correction c
                  WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.document_id AND c.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a deposit correction is that correction''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.cash_deposit_correction_agrees(NEW.tenant_id, NEW.document_id, false);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_cash_deposit_correction_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'CASH_DEPOSIT_CORRECTION') EXECUTE FUNCTION journal_entry_cash_deposit_correction_check();

-- 4 ---------------------------------------------------------------------------------------------------------------
-- The claim's side for this type: a claim naming a correction is that correction's (its line, its entry), and their states agree.
CREATE FUNCTION bank_statement_line_claim_correction_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.cash_deposit_correction c
                  WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.document_id AND c.statement_line_id = NEW.statement_line_id
                    AND c.entry_id = NEW.entry_id) THEN
    RAISE EXCEPTION 'bank_statement_line_claim %: it names a deposit correction recorded from its line, with its entry (BR-TRE-016)',
      NEW.id USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.cash_deposit_correction_agrees(NEW.tenant_id, NEW.document_id, false);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER bank_statement_line_claim_correction_tg
  AFTER INSERT OR UPDATE ON bank_statement_line_claim DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'CASH_DEPOSIT_CORRECTION') EXECUTE FUNCTION bank_statement_line_claim_correction_check();

-- Called by the trigger functions, which run as the application role.
GRANT EXECUTE ON FUNCTION cash_deposit_correction_agrees(uuid, uuid, boolean) TO bba_app;

-- 5 ---------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION cash_deposit_guard() RETURNS trigger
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

-- ---- isolation and grants ------------------------------------------------------------------------------------------
ALTER TABLE cash_deposit_correction ENABLE ROW LEVEL SECURITY;
ALTER TABLE cash_deposit_correction FORCE ROW LEVEL SECURITY;
CREATE POLICY cash_deposit_correction_isolation ON cash_deposit_correction
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-POS-010 inserts a correction (status and version take their defaults); UC-POS-011 voids it. Nothing deletes one.
GRANT SELECT ON cash_deposit_correction TO bba_app;
GRANT INSERT (id, tenant_id, cash_deposit_id, cash_session_id, kind, amount, target_bank_account_id, debit_account_id,
  credit_account_id, correction_date, reason, cost_center_id, business_line_id, project_id, statement_line_id, entry_id, created_at,
  created_by, updated_at, updated_by) ON cash_deposit_correction TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON cash_deposit_correction TO bba_app;

-- Writers: no savepoint between a correction's insert and its match (a row written in a subtransaction carries the subtransaction's
-- xid, so the match's guards and this check's xmin test would refuse it).
