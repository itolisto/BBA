-- Slice 14f stage 2: the IVA a card processor withholds from a payout (BR-TRE-014 as revised, BR-SAL-035; c-50 a provisional, a-34
-- unanswered). Owning module: treasury (treasury.card). UC-TRE-015..018 as revised.
--
-- A settlement may carry the IVA the processor withheld: `vat_withheld` (cents, 0 or more) with the account the role
-- VAT_WITHHELD_RECEIVED names at the record (`vat_withheld_account_id`, exactly when above 0). The bank receives the gross less the
-- commission less the withholding: `net = gross - fee - vat_withheld`, above zero. The entry: line 1 Dr the bank the net, then the
-- commission's debit (CARD_FEES) when above 0, then the withholding's debit (VAT_WITHHELD_RECEIVED) when above 0, and the gross's credit
-- to CARD_RECEIVABLES last, every line with the settlement's dimensions. The payout line's match is still line 1, of the net.
--
-- Restated, each from main's newest definition:
--   1. `card_settlement_fee_ck` (inline in V20261126140200) dropped, and added again as `fee >= 0` alone; the bound moves to the new
--      `card_settlement_amounts_ck`: `fee + vat_withheld < gross`. `card_settlement_net_ck` (V20261126140200) restated:
--      `net = gross - fee - vat_withheld`. Each added NOT VALID, then validated (existing rows: vat_withheld 0).
--   2. `card_settlement_guard()` (its fourth definition; base V20261127120100__tre_statement_line_claim, section 5), by
--      CREATE OR REPLACE, its trigger kept, two changes:
--        + at the insert, the withholding's account is the one VAT_WITHHELD_RECEIVED names (beside CARD_RECEIVABLES and CARD_FEES);
--        + the void's frozen row list gains `vat_withheld` and `vat_withheld_account_id`.
--      The list named `card_settlement_check` for the role clause; it only calls the agreement, so the insert's role checks stay in
--      the guard where CARD_FEES's is (departure, reported).
--   3. `card_settlement_entry_agrees(uuid, uuid, boolean)` (V20261209000800__tre_card_settlement_later_void), by CREATE OR REPLACE,
--      its triggers and grant kept: the line count `2 + (fee > 0) + (vat_withheld > 0)`, the withholding's line after the
--      commission's (or at 2), on the settlement's withholding account, debit the withholding; the gross's credit last. Everything
--      else as its source (13b's `document_date`, the void across a closed month, the claim of BR-TRE-016).
--
-- An application of TRE_SYSTEM_ACCOUNT_MISSING (`role` VAT_WITHHELD_RECEIVED) and TRE_SETTLEMENT_VAT_WITHHELD_TOO_HIGH answer first.
-- Indexes: the withholding account's foreign key (partial: only the withholding settlements carry one). UC-REP-026 reads a month's
-- settlements that withhold by `card_settlement_date_idx` (tenant, date, id) with the filter, a handful a month.
-- Grants: INSERT on the two columns. No new trigger, table or definer function.

-- 1 -------------------------------------------------------------------------------------------------------------------------------
ALTER TABLE card_settlement
  ADD COLUMN vat_withheld bigint NOT NULL DEFAULT 0,
  ADD COLUMN vat_withheld_account_id uuid;

ALTER TABLE card_settlement
  DROP CONSTRAINT card_settlement_fee_ck,
  DROP CONSTRAINT card_settlement_net_ck,
  ADD CONSTRAINT card_settlement_fee_ck CHECK (fee >= 0) NOT VALID,
  ADD CONSTRAINT card_settlement_vat_withheld_ck CHECK (vat_withheld >= 0) NOT VALID,
  -- BR-TRE-014: the net above zero.
  ADD CONSTRAINT card_settlement_amounts_ck CHECK (fee + vat_withheld < gross) NOT VALID,
  ADD CONSTRAINT card_settlement_net_ck CHECK (net = gross - fee - vat_withheld) NOT VALID,
  -- The withholding's account exactly when there is a withholding line.
  ADD CONSTRAINT card_settlement_vat_withheld_account_ck CHECK ((vat_withheld > 0) = (vat_withheld_account_id IS NOT NULL)) NOT VALID,
  ADD CONSTRAINT card_settlement_vat_withheld_account_fk FOREIGN KEY (tenant_id, vat_withheld_account_id)
    REFERENCES account (tenant_id, id) NOT VALID;

ALTER TABLE card_settlement VALIDATE CONSTRAINT card_settlement_fee_ck;
ALTER TABLE card_settlement VALIDATE CONSTRAINT card_settlement_vat_withheld_ck;
ALTER TABLE card_settlement VALIDATE CONSTRAINT card_settlement_amounts_ck;
ALTER TABLE card_settlement VALIDATE CONSTRAINT card_settlement_net_ck;
ALTER TABLE card_settlement VALIDATE CONSTRAINT card_settlement_vat_withheld_account_ck;
ALTER TABLE card_settlement VALIDATE CONSTRAINT card_settlement_vat_withheld_account_fk;

-- The withholding account's foreign key (a change of the account's state reads it).
CREATE INDEX card_settlement_vat_withheld_account_idx ON card_settlement (tenant_id, vat_withheld_account_id)
  WHERE vat_withheld_account_id IS NOT NULL;

GRANT INSERT (vat_withheld, vat_withheld_account_id) ON card_settlement TO bba_app;

-- 2 -------------------------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION card_settlement_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'REGISTRADA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'card_settlement: a settlement is inserted REGISTRADA at version 1' USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                    WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.active AND b.currency = 'GTQ') THEN
      RAISE EXCEPTION 'card_settlement: a settlement is paid into an active bank account in GTQ (BR-TRE-014)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-TRE-014: the accounts the roles name at the record (the agreement compares the entry with these, now and at the void).
    IF NOT EXISTS (SELECT 1 FROM public.system_account s
                    WHERE s.tenant_id = NEW.tenant_id AND s.role = 'CARD_RECEIVABLES' AND s.account_id = NEW.receivable_account_id)
       OR (NEW.fee_account_id IS NOT NULL AND NOT EXISTS (
             SELECT 1 FROM public.system_account s
              WHERE s.tenant_id = NEW.tenant_id AND s.role = 'CARD_FEES' AND s.account_id = NEW.fee_account_id)) THEN
      RAISE EXCEPTION 'card_settlement: it credits the account CARD_RECEIVABLES names and debits the one CARD_FEES names (BR-TRE-014)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- Slice 14f (BR-TRE-014 as revised, BR-SAL-035): the processor's IVA withheld on the account VAT_WITHHELD_RECEIVED names.
    IF NEW.vat_withheld_account_id IS NOT NULL AND NOT EXISTS (
         SELECT 1 FROM public.system_account s
          WHERE s.tenant_id = NEW.tenant_id AND s.role = 'VAT_WITHHELD_RECEIVED' AND s.account_id = NEW.vat_withheld_account_id) THEN
      RAISE EXCEPTION 'card_settlement: it debits the IVA withheld to the account VAT_WITHHELD_RECEIVED names (BR-TRE-014)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-TRE-015: recorded from a payout line of its bank account whose amount is the net (the line is never edited). BR-TRE-016
    -- (one live posting per line, of any kind) is the line's claim (bank_statement_line_claim_line_uq, and the agreement).
    IF NOT EXISTS (SELECT 1 FROM public.bank_statement_line l
                    WHERE l.tenant_id = NEW.tenant_id AND l.id = NEW.statement_line_id AND l.bank_account_id = NEW.bank_account_id
                      AND l.kind = 'MOVIMIENTO' AND l.amount = NEW.net) THEN
      RAISE EXCEPTION 'card_settlement: it is recorded from a payout line of its bank account whose amount is its net (BR-TRE-015)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status <> 'REGISTRADA' OR NEW.status <> 'ANULADA' THEN
    RAISE EXCEPTION 'card_settlement: the only change is REGISTRADA to ANULADA (BR-TRE-014)' USING ERRCODE = 'check_violation';
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.bank_account_id, NEW.settlement_date, NEW.processor, NEW.processor_reference, NEW.gross, NEW.fee,
      NEW.net, NEW.concept, NEW.branch_id, NEW.cost_center_id, NEW.business_line_id, NEW.project_id, NEW.statement_line_id,
      NEW.receivable_account_id, NEW.fee_account_id, NEW.entry_id, NEW.created_at, NEW.created_by, NEW.vat_withheld,
      NEW.vat_withheld_account_id)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.bank_account_id, OLD.settlement_date, OLD.processor, OLD.processor_reference, OLD.gross, OLD.fee,
      OLD.net, OLD.concept, OLD.branch_id, OLD.cost_center_id, OLD.business_line_id, OLD.project_id, OLD.statement_line_id,
      OLD.receivable_account_id, OLD.fee_account_id, OLD.entry_id, OLD.created_at, OLD.created_by, OLD.vat_withheld,
      OLD.vat_withheld_account_id) THEN
    RAISE EXCEPTION 'card_settlement: a void changes only the state, its reason, who and when' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 OR NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_at IS DISTINCT FROM NEW.updated_at THEN
    RAISE EXCEPTION 'card_settlement: a void is recorded for its updater, the version up by one' USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded the settlement cannot void it (voided_by is set exactly when ANULADA, card_settlement_void_ck).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'card_settlement: whoever recorded it cannot void it (BR-APR-007)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 3 -------------------------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.card_settlement_entry_agrees(p_tenant uuid, p_settlement uuid, p_recorded boolean)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  c record;
  k record;
  lines integer;
  f integer;
  w integer;
BEGIN
  SELECT * INTO c FROM public.card_settlement WHERE tenant_id = p_tenant AND id = p_settlement;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'card_settlement %: an entry of a card settlement needs its settlement (BR-JRN-014)', p_settlement
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 14f: the commission's line and the withholding's line, each only when above 0.
  f := CASE WHEN c.fee > 0 THEN 1 ELSE 0 END;
  w := CASE WHEN c.vat_withheld > 0 THEN 1 ELSE 0 END;
  lines := 2 + f + w;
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
                 OR (l.line_no = 2 AND f = 1 AND l.account_id = c.fee_account_id AND l.debit = c.fee AND l.credit = 0)
                 OR (l.line_no = 2 + f AND w = 1 AND l.account_id = c.vat_withheld_account_id AND l.debit = c.vat_withheld
                     AND l.credit = 0)
                 OR (l.line_no = lines AND l.account_id = c.receivable_account_id AND l.credit = c.gross AND l.debit = 0)))) THEN
    RAISE EXCEPTION 'card_settlement %: its entry debits the net to the bank on line 1, the commission to CARD_FEES, then the IVA withheld to VAT_WITHHELD_RECEIVED, and credits the gross to CARD_RECEIVABLES last, with its dimensions (BR-TRE-014)',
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
         JOIN public.bank_match m ON m.tenant_id = i.tenant_id AND m.id = i.match_id
         JOIN public.bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id
         JOIN public.journal_entry e ON e.tenant_id = i.tenant_id AND e.id = i.entry_id
         LEFT JOIN public.journal_entry r ON r.tenant_id = e.tenant_id AND r.id = e.reversed_by
        WHERE i.tenant_id = c.tenant_id AND i.entry_id = c.entry_id AND i.line_no = 1 AND i.active
          AND (s.status = 'CERRADO'
               AND r.entry_date > (make_date(s.year, s.month, 1) + interval '1 month' - interval '1 day')::date) IS NOT TRUE) THEN
    RAISE EXCEPTION 'card_settlement %: its void removes the match of its entry, unless a closed month before its reversal keeps it (UC-TRE-018, BR-TRE-013)',
      c.processor_reference USING ERRCODE = 'check_violation';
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
