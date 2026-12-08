-- Slice 13b stage 1: the posting date and the void across a closed month (ADR-0023, accepted 2026-12-08; ADR-0016 amendment 5;
-- ADR-0021 amendment 1). Owning module: ledger (ledger.jrn). Implements BR-JRN-018 (a late document posts in the current month),
-- BR-JRN-019 (a document's void across a closed month is dated today), BR-JRN-005 and BR-JRN-008 as revised; UC-JRN-001 A-late,
-- UC-JRN-004, and every module's posting and void through ledger.api.Postings.
--
-- 1. `journal_entry.document_date`: the date of the document a module's entry belongs to, written once at the insert by
--    `Postings.post` (bba_app's table-level INSERT; its column-level UPDATE grant does not name it) and frozen by
--    `journal_entry_void_only` (2). Null exactly for an entry without a document, a manual entry or a reversal
--    (`journal_entry_document_date_ck`, its own check: `journal_entry_document_ck` and the origin checks are rewritten whole by
--    the tracks that add document types, so this rule is kept apart from them). Never after the entry's own date.
--    Backfill: every document's entry gets its own date (until now an entry always took its document's date, ADR-0016). FORCE
--    is lifted on journal_entry for the statement and restored; `journal_entry_void_only_tg` refuses any change that is not a
--    void, so it is disabled by name for the statement and enabled again at once (the pattern of V20261207150300); nothing else
--    fires (`journal_entry_counterpart_date_tg` keeps the old value on an update that names no reversal; the reconciled guard and
--    the documents' deferred checks fire on UPDATE OF status). Flyway runs the file in one transaction as the owner. `version`,
--    `updated_at` and `updated_by` are not touched and no audit event is written: the column restates a fact the rows held.
-- 2. `journal_entry_insert_guard` and `journal_entry_void_only`, replaced from their live text (V20261207150200__jrn_entry_partner,
--    the text live until now; checked with pg_get_functiondef on a migrated database, 2026-12-08). The changes:
--    - insert guard, a new block before the reversal's: an insert of a document's entry that names no document date takes the
--      entry's own (an on-time posting, as every insert written before 13b: seeds, fixtures, other tracks' tests); then a document's entry is dated its document's date, or later when the
--      period of the document's date is CLOSED, read FOR SHARE (BR-JRN-018). A month reopened while the posting runs waits for
--      it; one closed afterwards changes nothing (the date was proved when it was written, so the agreement functions (3) compare
--      the document's date with the stored one and never re-read a period's state). The entry's own period is OPEN and holds its
--      date (the general tests above), so a later date is always in another, later month. A depreciation run's and an opening
--      load's entry is dated its document's date, never later (point 3; db-reviewer 2026-12-08, W3).
--    - insert guard and void-only guard, the reversal's date (BR-JRN-019): a reversal of an entry that is not MANUAL is dated as
--      its original, in its period, or later when its original's period is CLOSED, read FOR SHARE (ADR-0021's rule widened to any
--      original whose month is closed at the void, ADR-0021 amendment 1). A manual entry's rule is unchanged (on its date or
--      later). Every other test is copied unchanged.
--      -  OR (o.origin <> 'MANUAL' AND (o.entry_date <> NEW.entry_date OR o.period_id <> NEW.period_id)) THEN
--      +  OR (o.origin <> 'MANUAL' AND (o.entry_date <> NEW.entry_date OR o.period_id <> NEW.period_id)
--      +      AND NOT (NEW.entry_date > o.entry_date AND <o's period CLOSED>)) THEN
--      (the void-only guard the same with r and OLD), and `document_date` joins the void-only guard's frozen tuple.
-- 3. The agreement functions of the documents that may post late (BR-JRN-018), replaced from their live text with one change
--    each: `e.entry_date = <the document's date>` becomes `e.document_date = <the document's date>`. The ledger's insert guard (2)
--    proves how the entry's date relates to it. Their triggers and grants are kept (CREATE OR REPLACE). One migration for all of
--    them, as the 13 list's design says ("one migration, db-reviewer"): a function of an upper module replaced from a ledger
--    migration is a one-time exception, each function's text otherwise its module's. The two documents whose own rules keep
--    their posting in their month are not replaced and still compare `e.entry_date`: a depreciation run (dated its month's last
--    day, generated only for an open month, BR-AST-009) and an opening load of stock (a cut date in an open month, BR-INV-021);
--    their modules check the period strictly before they post (`Postings.checkPeriod`), and their agreement refuses at commit
--    any entry that a bug would post late. Their voids are dated by (2) like every other document's.
--
-- The lookup of a period by its month is `accounting_period_tenant_month_uq (tenant_id, year, month)`; no new index (the new
-- column is read only through the entry, by primary key). No new grant, trigger or definer function.

-- 1 -----------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry ADD COLUMN document_date date;

ALTER TABLE journal_entry NO FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry DISABLE TRIGGER journal_entry_void_only_tg;
UPDATE journal_entry SET document_date = entry_date WHERE document_type IS NOT NULL;
ALTER TABLE journal_entry ENABLE TRIGGER journal_entry_void_only_tg;
ALTER TABLE journal_entry FORCE ROW LEVEL SECURITY;

ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_document_date_ck CHECK (
  (document_date IS NULL) = (document_type IS NULL) AND (document_date IS NULL OR document_date <= entry_date)
) NOT VALID;
ALTER TABLE journal_entry VALIDATE CONSTRAINT journal_entry_document_date_ck;

COMMENT ON COLUMN journal_entry.document_date IS
  'The date of the entry''s document; the entry is dated it, or later when that date''s month was closed at the posting '
  '(BR-JRN-018). Written once by Postings.post.';

-- 2 -----------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.journal_entry_insert_guard()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  p record;
  o record;
BEGIN
  IF NEW.status <> 'POSTED' OR NEW.version <> 1 THEN
    RAISE EXCEPTION 'journal_entry: an entry is inserted POSTED at version 1';
  END IF;
  SELECT status, starts_on, ends_on INTO p
  FROM public.accounting_period
  WHERE id = NEW.period_id AND tenant_id = NEW.tenant_id
  FOR SHARE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'journal_entry: its period does not exist';
  END IF;
  IF p.status <> 'OPEN' THEN
    RAISE EXCEPTION 'journal_entry: its period is closed (BR-JRN-004)';
  END IF;
  IF NEW.entry_date NOT BETWEEN p.starts_on AND p.ends_on THEN
    RAISE EXCEPTION 'journal_entry: its date is outside its period';
  END IF;
  -- BR-JRN-018 (slice 13b): a document's entry is dated its document's date, or later when that date's month is closed. An insert
  -- of a document's entry that names no document date is an on-time posting, as every one before 13b (seeds, fixtures and the
  -- other tracks' inserts written before the column); Postings.post always names it.
  IF NEW.document_type IS NOT NULL AND NEW.document_date IS NULL THEN
    NEW.document_date := NEW.entry_date;
  END IF;
  IF NEW.document_date IS DISTINCT FROM NEW.entry_date AND NEW.document_type IS NOT NULL
     AND NOT (NEW.entry_date > NEW.document_date AND EXISTS (
       SELECT 1 FROM (SELECT d.status FROM public.accounting_period d
                       WHERE d.tenant_id = NEW.tenant_id AND d.year = extract(year FROM NEW.document_date)::int
                         AND d.month = extract(month FROM NEW.document_date)::int
                       FOR SHARE) locked
        WHERE locked.status = 'CLOSED')) THEN
    RAISE EXCEPTION 'journal_entry: a document''s entry is dated its document''s date, or later only when that month is closed (BR-JRN-018)';
  END IF;
  -- A depreciation run and an opening load of stock stay in their own month (ADR-0023 amendment 1, point 1): their agreement
  -- functions compare the entry's date, so the document's date is pinned to it here (db-reviewer 2026-12-08, W3).
  IF NEW.document_type IN ('DEPRECIATION_RUN', 'STOCK_OPENING') AND NEW.document_date <> NEW.entry_date THEN
    RAISE EXCEPTION 'journal_entry: a % entry is dated its document''s date (BR-JRN-018, ADR-0023 amendment 1)', NEW.document_type;
  END IF;
  IF NEW.origin = 'REVERSAL' THEN
    SELECT number, status, origin, entry_date, period_id, total, partner_kind, partner_id INTO o
    FROM public.journal_entry WHERE id = NEW.reversal_of AND tenant_id = NEW.tenant_id;
    IF NOT FOUND OR o.status <> 'POSTED' OR o.origin = 'REVERSAL' OR o.number <> NEW.reference
       OR o.total <> NEW.total OR (o.partner_kind, o.partner_id) IS DISTINCT FROM (NEW.partner_kind, NEW.partner_id)
       OR (o.origin = 'MANUAL' AND NEW.entry_date < o.entry_date)
       OR (o.origin <> 'MANUAL' AND (o.entry_date <> NEW.entry_date OR o.period_id <> NEW.period_id)
           AND NOT (NEW.entry_date > o.entry_date AND EXISTS (
             SELECT 1 FROM (SELECT d.status FROM public.accounting_period d
                             WHERE d.tenant_id = NEW.tenant_id AND d.id = o.period_id FOR SHARE) locked
              WHERE locked.status = 'CLOSED'))) THEN
      RAISE EXCEPTION 'journal_entry: a reversal reverses one posted entry that is not a reversal, with its total and partner, on its date and period (a manual entry: on its date or later; a document''s whose month is closed: later) (BR-JRN-005, BR-JRN-008, BR-JRN-019)';
    END IF;
  END IF;
  RETURN NEW;
END
$function$;

CREATE OR REPLACE FUNCTION public.journal_entry_void_only()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  r record;
BEGIN
  IF OLD.status <> 'POSTED' OR NEW.status <> 'VOIDED' THEN
    RAISE EXCEPTION 'journal_entry: the only change is POSTED to VOIDED (BR-JRN-005)';
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.number, NEW.type, NEW.origin, NEW.entry_date, NEW.period_id, NEW.concept, NEW.currency,
      NEW.total, NEW.line_count, NEW.reference, NEW.reversal_of, NEW.created_at, NEW.created_by, NEW.posting_seq,
      NEW.document_type, NEW.document_id, NEW.document_purpose, NEW.partner_kind, NEW.partner_id, NEW.document_date)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.number, OLD.type, OLD.origin, OLD.entry_date, OLD.period_id, OLD.concept, OLD.currency,
      OLD.total, OLD.line_count, OLD.reference, OLD.reversal_of, OLD.created_at, OLD.created_by, OLD.posting_seq,
      OLD.document_type, OLD.document_id, OLD.document_purpose, OLD.partner_kind, OLD.partner_id, OLD.document_date) THEN
    RAISE EXCEPTION 'journal_entry: a void changes only status, reason, reversal, version and update trace';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'journal_entry: version goes up by one';
  END IF;
  IF OLD.origin = 'REVERSAL' THEN
    RAISE EXCEPTION 'journal_entry: a reversal cannot be voided (BR-JRN-008)';
  END IF;
  -- BR-APR-007: whoever posted a manual entry cannot void it. A void names its voider in updated_by (NOT NULL; the table has
  -- no voided_by), so an owner's UPDATE that leaves the trace as it was is refused too.
  IF OLD.origin = 'MANUAL' AND NEW.updated_by = OLD.created_by THEN
    RAISE EXCEPTION 'journal_entry %: whoever posted a manual entry cannot void it (BR-APR-007)', OLD.number;
  END IF;
  -- BR-JRN-005, BR-JRN-008 (ADR-0021): a manual entry's reversal is dated on or after it, in its own date's period (held by the
  -- insert guard); any other entry's reversal has its date and period, or a later date when its period is closed (BR-JRN-019,
  -- slice 13b). The partner is the original's either way (BR-JRN-017).
  SELECT origin, reversal_of, entry_date, period_id, total, line_count, partner_kind, partner_id INTO r
  FROM public.journal_entry WHERE id = NEW.reversed_by AND tenant_id = OLD.tenant_id;
  IF NOT FOUND OR r.origin <> 'REVERSAL' OR r.reversal_of <> OLD.id OR r.total <> OLD.total
     OR r.line_count <> OLD.line_count OR (r.partner_kind, r.partner_id) IS DISTINCT FROM (OLD.partner_kind, OLD.partner_id)
     OR (OLD.origin = 'MANUAL' AND r.entry_date < OLD.entry_date)
     OR (OLD.origin <> 'MANUAL' AND (r.entry_date <> OLD.entry_date OR r.period_id <> OLD.period_id)
         AND NOT (r.entry_date > OLD.entry_date AND EXISTS (
           SELECT 1 FROM (SELECT d.status FROM public.accounting_period d
                           WHERE d.tenant_id = OLD.tenant_id AND d.id = OLD.period_id FOR SHARE) locked
            WHERE locked.status = 'CLOSED'))) THEN
    RAISE EXCEPTION 'journal_entry: the reversal named by a void must be this entry''s reversal (BR-JRN-005)';
  END IF;
  -- One direction is enough: both have line_count lines and line numbers are unique per entry. EXCEPT compares nulls as equal,
  -- so a line with no value of a kind matches a reversal's line with none.
  IF EXISTS (
       SELECT line_no, account_id, debit, credit, branch_id, cost_center_id, business_line_id, project_id
       FROM public.journal_entry_line
       WHERE tenant_id = OLD.tenant_id AND entry_id = OLD.id
       EXCEPT
       SELECT line_no, account_id, credit, debit, branch_id, cost_center_id, business_line_id, project_id
       FROM public.journal_entry_line
       WHERE tenant_id = OLD.tenant_id AND entry_id = NEW.reversed_by
     ) THEN
    RAISE EXCEPTION 'journal_entry: the reversal''s lines must mirror the entry''s (BR-JRN-005, BR-JRN-013)';
  END IF;
  RETURN NEW;
END
$function$;

-- 3 -----------------------------------------------------------------------------------------------------------------
-- bank_movement_agrees: 1 comparison of e.entry_date changed to e.document_date; nothing else.
CREATE OR REPLACE FUNCTION public.bank_movement_agrees(p_tenant uuid, p_movement uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  m record;
  c record;
BEGIN
  SELECT * INTO m FROM public.bank_movement WHERE tenant_id = p_tenant AND id = p_movement;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'bank_movement %: an entry of a bank movement needs its movement (BR-TRE-006)', p_movement
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = m.tenant_id AND e.id = m.entry_id AND e.origin = 'TREASURY'
          AND e.document_type = 'BANK_MOVEMENT' AND e.document_id = m.id AND e.document_purpose = 'MAIN'
          AND e.document_date = m.movement_date AND e.total = m.amount
          AND e.type = CASE m.kind WHEN 'NOTA_DEBITO_BANCARIA' THEN 'EG' WHEN 'TRANSFERENCIA' THEN 'TB' ELSE 'IN' END
          AND e.status = CASE m.status WHEN 'REGISTRADO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'bank_movement %: its entry must be its own, posted while it is registered and voided once it is annulled (BR-TRE-006)',
      m.id USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry_line l JOIN public.bank_account b ON b.tenant_id = m.tenant_id AND b.id = m.bank_account_id
        WHERE l.tenant_id = m.tenant_id AND l.entry_id = m.entry_id AND l.line_no = 1 AND l.account_id = b.ledger_account_id
          AND CASE WHEN m.kind IN ('DEPOSITO', 'NOTA_CREDITO_BANCARIA') THEN l.debit ELSE l.credit END = m.amount) THEN
    RAISE EXCEPTION 'bank_movement %: line 1 of its entry is its bank account on the movement''s side (BR-TRE-006)', m.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       SELECT 1 FROM public.bank_account b
        WHERE b.tenant_id = m.tenant_id AND b.id IN (m.bank_account_id, m.destination_bank_account_id) AND NOT b.has_movements) THEN
    RAISE EXCEPTION 'bank_movement %: its bank accounts are marked as having movements (BR-TRE-002)', m.id
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-016: recorded from a line, it holds that line's claim for its entry, live while it is and released once voided;
  -- recorded without one, it holds none.
  SELECT k.statement_line_id, k.entry_id, k.status INTO c FROM public.bank_statement_line_claim k
   WHERE k.tenant_id = m.tenant_id AND k.document_type = 'BANK_MOVEMENT' AND k.document_id = m.id;
  IF (m.statement_line_id IS NULL AND FOUND)
     OR (m.statement_line_id IS NOT NULL AND (NOT FOUND
         OR (c.statement_line_id, c.entry_id, c.status)
            IS DISTINCT FROM (m.statement_line_id, m.entry_id, CASE m.status WHEN 'REGISTRADO' THEN 'ACTIVA' ELSE 'LIBERADA' END))) THEN
    RAISE EXCEPTION 'bank_movement %: recorded from a statement line, it holds the line''s claim while registered and releases it once annulled (BR-TRE-016)',
      m.id USING ERRCODE = 'check_violation';
  END IF;
END
$function$;

-- card_settlement_entry_agrees: 1 comparison of e.entry_date changed to e.document_date; nothing else.
CREATE OR REPLACE FUNCTION public.card_settlement_entry_agrees(p_tenant uuid, p_settlement uuid, p_recorded boolean)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  c record;
  k record;
  lines integer;
BEGIN
  SELECT * INTO c FROM public.card_settlement WHERE tenant_id = p_tenant AND id = p_settlement;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'card_settlement %: an entry of a card settlement needs its settlement (BR-JRN-014)', p_settlement
      USING ERRCODE = 'check_violation';
  END IF;
  lines := CASE WHEN c.fee > 0 THEN 3 ELSE 2 END;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = c.tenant_id AND e.id = c.entry_id AND e.origin = 'TREASURY' AND e.type = 'IN'
          AND e.document_type = 'CARD_SETTLEMENT' AND e.document_id = c.id AND e.document_purpose = 'MAIN'
          AND e.document_date = c.settlement_date AND e.total = c.gross AND e.reference = c.processor_reference
          AND e.line_count = lines
          AND e.status = CASE c.status WHEN 'REGISTRADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'card_settlement %: its entry must be its own, of its date, gross and reference, posted while registered and voided once annulled (BR-TRE-014, BR-JRN-014)',
      c.processor_reference USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = c.tenant_id AND l.entry_id = c.entry_id) <> lines
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
         JOIN public.bank_account b ON b.tenant_id = c.tenant_id AND b.id = c.bank_account_id
        WHERE l.tenant_id = c.tenant_id AND l.entry_id = c.entry_id
          AND NOT (
            l.branch_id IS NOT DISTINCT FROM c.branch_id AND l.cost_center_id IS NOT DISTINCT FROM c.cost_center_id
            AND l.business_line_id IS NOT DISTINCT FROM c.business_line_id AND l.project_id IS NOT DISTINCT FROM c.project_id
            AND ((l.line_no = 1 AND l.account_id = b.ledger_account_id AND l.debit = c.net AND l.credit = 0)
                 OR (l.line_no = 2 AND lines = 3 AND l.account_id = c.fee_account_id AND l.debit = c.fee AND l.credit = 0)
                 OR (l.line_no = lines AND l.account_id = c.receivable_account_id AND l.credit = c.gross AND l.debit = 0)))) THEN
    RAISE EXCEPTION 'card_settlement %: its entry debits the net to the bank on line 1, the commission to CARD_FEES on line 2 and credits the gross to CARD_RECEIVABLES last, with its dimensions (BR-TRE-014)',
      c.processor_reference USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.bank_account b WHERE b.tenant_id = c.tenant_id AND b.id = c.bank_account_id AND b.has_movements) THEN
    RAISE EXCEPTION 'card_settlement %: its bank account is marked as having movements (BR-TRE-008)', c.processor_reference
      USING ERRCODE = 'check_violation';
  END IF;
  IF p_recorded AND NOT EXISTS (
       SELECT 1 FROM public.bank_statement_line l
         JOIN public.bank_match m ON m.tenant_id = l.tenant_id AND m.id = l.match_id
         JOIN public.bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id
         JOIN public.bank_match_item i ON i.tenant_id = m.tenant_id AND i.match_id = m.id
        WHERE l.tenant_id = c.tenant_id AND l.id = c.statement_line_id AND l.status = 'CONCILIADA' AND m.status = 'ACTIVA'
          AND m.xmin = pg_current_xact_id()::xid AND m.line_count = 1 AND m.item_count = 1
          AND i.entry_id = c.entry_id AND i.line_no = 1 AND s.status = 'ABIERTO'
          AND c.settlement_date >= l.line_date AND c.settlement_date >= make_date(s.year, s.month, 1)
          AND c.settlement_date < make_date(s.year, s.month, 1) + interval '1 month') THEN
    RAISE EXCEPTION 'card_settlement %: it is matched with its payout line when it is recorded, dated within the line''s window (BR-TRE-015)',
      c.processor_reference USING ERRCODE = 'check_violation';
  END IF;
  IF c.status = 'ANULADA' AND EXISTS (
       SELECT 1 FROM public.bank_match_item i
        WHERE i.tenant_id = c.tenant_id AND i.entry_id = c.entry_id AND i.line_no = 1 AND i.active) THEN
    RAISE EXCEPTION 'card_settlement %: its void removes the match of its entry (UC-TRE-018)', c.processor_reference
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-016: it holds its payout line's claim for its entry, live while it is and released once voided.
  SELECT x.statement_line_id, x.entry_id, x.status INTO k FROM public.bank_statement_line_claim x
   WHERE x.tenant_id = c.tenant_id AND x.document_type = 'CARD_SETTLEMENT' AND x.document_id = c.id;
  IF NOT FOUND OR (k.statement_line_id, k.entry_id, k.status)
                  IS DISTINCT FROM (c.statement_line_id, c.entry_id, CASE c.status WHEN 'REGISTRADA' THEN 'ACTIVA' ELSE 'LIBERADA' END) THEN
    RAISE EXCEPTION 'card_settlement %: it holds its payout line''s claim while registered and releases it once annulled (BR-TRE-016)',
      c.processor_reference USING ERRCODE = 'check_violation';
  END IF;
END
$function$;

-- cash_deposit_correction_agrees: 1 comparison of e.entry_date changed to e.document_date; nothing else.
CREATE OR REPLACE FUNCTION public.cash_deposit_correction_agrees(p_tenant uuid, p_correction uuid, p_recorded boolean)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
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
          AND e.document_date = c.correction_date AND e.total = c.amount AND e.reference = d.slip_reference AND e.line_count = 2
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
$function$;

-- cash_deposit_entry_agrees: 1 comparison of e.entry_date changed to e.document_date; nothing else.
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
$function$;

-- cash_session_entry_agrees: 1 comparison of e.entry_date changed to e.document_date; nothing else.
CREATE OR REPLACE FUNCTION public.cash_session_entry_agrees(p_tenant uuid, p_session uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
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
          AND e.document_date = s.close_date AND e.total = amount AND e.reference = s.number AND e.line_count = 2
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
$function$;

-- receipt_entry_agrees: 1 comparison of e.entry_date changed to e.document_date; nothing else.
CREATE OR REPLACE FUNCTION public.receipt_entry_agrees(p_tenant uuid, p_receipt uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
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
          AND e.document_date = r.receipt_date AND e.total = r.amount AND e.reference = r.number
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
$function$;

-- receipt_return_agrees: 1 comparison of e.entry_date changed to e.document_date; nothing else.
CREATE OR REPLACE FUNCTION public.receipt_return_agrees(p_tenant uuid, p_return uuid, p_recorded boolean)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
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
          AND e.document_date = t.return_date AND e.total = t.amount AND e.reference = r.number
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
$function$;

-- sale_entry_agrees: 2 comparisons of e.entry_date changed to e.document_date; nothing else.
CREATE OR REPLACE FUNCTION public.sale_entry_agrees(p_tenant uuid, p_sale uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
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
          AND e.document_date = s.sale_date AND e.total = s.total AND e.reference = s.number AND e.status = state)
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
          AND e.document_date = s.sale_date AND e.total = cost AND e.reference = s.number AND e.status = state)) THEN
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
$function$;

-- supplier_invoice_entry_agrees: 1 comparison of e.entry_date changed to e.document_date; nothing else.
CREATE OR REPLACE FUNCTION public.supplier_invoice_entry_agrees(p_tenant uuid, p_invoice uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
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
          AND e.document_date = i.invoice_date AND e.total = i.total AND e.reference = i.number
          AND e.status = CASE i.status WHEN 'CONTABILIZADA' THEN 'POSTED' ELSE 'VOIDED' END)
     OR (SELECT sum(l.credit) FROM public.journal_entry_line l WHERE l.tenant_id = i.tenant_id AND l.entry_id = i.entry_id)
        IS DISTINCT FROM i.total::numeric THEN
    RAISE EXCEPTION 'supplier_invoice %: its entry must be its own, of its date and total, posted while it is recorded and voided once it is annulled (BR-JRN-014, BR-PAY-012)',
      i.number USING ERRCODE = 'check_violation';
  END IF;
END
$function$;

-- supplier_payment_entry_agrees: 1 comparison of e.entry_date changed to e.document_date; nothing else.
CREATE OR REPLACE FUNCTION public.supplier_payment_entry_agrees(p_tenant uuid, p_payment uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  p  record;
BEGIN
  SELECT * INTO p FROM public.supplier_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_payment %: an entry of a supplier payment needs its payment (BR-JRN-014)', p_payment
      USING ERRCODE = 'check_violation';
  END IF;
  IF p.status IN ('PENDIENTE_APROBACION', 'RECHAZADO') THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = p.tenant_id AND e.document_type = 'SUPPLIER_PAYMENT' AND e.document_id = p.id) THEN
      RAISE EXCEPTION 'supplier_payment %: a % payment has no entry (BR-PAY-018)', p.number, p.status
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = p.tenant_id AND e.id = p.entry_id AND e.origin = 'PURCHASING' AND e.type = 'EG'
          AND e.document_type = 'SUPPLIER_PAYMENT' AND e.document_id = p.id AND e.document_purpose = 'MAIN'
          AND e.document_date = p.payment_date AND e.total = p.total AND e.reference = p.number
          AND e.line_count = p.line_count + 1
          AND e.status = CASE p.status WHEN 'CONTABILIZADO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'supplier_payment %: its entry must be its own, of its date and total, posted while it is posted and voided once it is annulled (BR-JRN-014, BR-PAY-018)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = p.tenant_id AND l.entry_id = p.entry_id)
       <> p.line_count + 1
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = p.tenant_id AND l.entry_id = p.entry_id
          AND NOT (
            (l.line_no = p.line_count + 1 AND l.debit = 0 AND l.credit = p.total AND l.account_id = p.bank_ledger_account_id
             AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR EXISTS (
              SELECT 1 FROM public.supplier_payment_line pl
                JOIN public.supplier_invoice i ON i.tenant_id = pl.tenant_id AND i.id = pl.invoice_id
                JOIN public.journal_entry_line il ON il.tenant_id = i.tenant_id AND il.entry_id = i.entry_id
               WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.line_no = l.line_no
                 AND l.debit = pl.amount AND l.credit = 0 AND il.credit >= pl.amount AND il.account_id = l.account_id
                 AND il.branch_id IS NOT DISTINCT FROM l.branch_id AND il.cost_center_id IS NOT DISTINCT FROM l.cost_center_id
                 AND il.business_line_id IS NOT DISTINCT FROM l.business_line_id
                 AND il.project_id IS NOT DISTINCT FROM l.project_id))) THEN
    RAISE EXCEPTION 'supplier_payment %: each debit of its entry copies a credit line of the entry of the invoice it pays, and its last line credits the bank''s ledger account for the total (BR-JRN-015, BR-PAY-018)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                  WHERE b.tenant_id = p.tenant_id AND b.id = p.bank_account_id AND b.has_movements
                    AND b.ledger_account_id = p.bank_ledger_account_id) THEN
    RAISE EXCEPTION 'supplier_payment %: its bank account is marked as having movements and still names the account it credited (BR-TRE-008)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
END
$function$;

