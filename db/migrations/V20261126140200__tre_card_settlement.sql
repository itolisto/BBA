-- The card processors' settlements (increment 10a, stage 2). Owning module: treasury (package treasury.card). Implements:
-- UC-TRE-015..018; BR-TRE-014 (a settlement posts at once: the net to the bank, the commission to CARD_FEES, the gross out of
-- CARD_RECEIVABLES; voided by another person than its recorder), BR-TRE-015 (recorded only from its payout line, matched with it in
-- the same transaction), BR-TRE-008 (its bank account marked as having movements; set by the application), BR-APR-007,
-- BR-JRN-014. After the ledger's V20261126140000__coa_card_fees_role and V20261126140100__jrn_card_settlement_type.
--
-- 1. card_settlement: one row per payout, its entry posted in the same transaction through ledger.api.Postings. Standard columns;
--    the version goes up by one. The accounts its entry debits with the commission and credits with the gross are stored as the
--    roles CARD_FEES and CARD_RECEIVABLES named them at the record (receivable_account_id, fee_account_id), as a cash deposit
--    stores its accounts: the agreement below runs again at the void, and a role pointed at another account since must not turn
--    the void into a refusal. One live settlement per payout line (a partial unique index: a voided settlement frees its line, so
--    a corrected one can be recorded from it; departure from the design's plain unique index, recorded in UC-TRE-015).
-- 2. A guard: inserted REGISTRADA at version 1, into an active bank account in GTQ, with the roles' accounts of that moment and a
--    payout line of its bank account whose amount is the net; afterwards only a void changes it, REGISTRADA to ANULADA, by its
--    updater, who is not its recorder (BR-APR-007); every other column frozen. For the owner too.
-- 3. At commit, a settlement agrees with its entry: its own (TREASURY, IN, CARD_SETTLEMENT, MAIN), of its date, its gross and its
--    processor's reference, posted while REGISTRADA and voided once ANULADA; line 1 the debit of the net on the bank account's
--    ledger account, line 2 the debit of the commission on fee_account_id (none when the commission is 0), the last line the
--    credit of the gross on receivable_account_id, every line with the settlement's dimension values; its bank account marked
--    as having movements. On its insert, its payout line is matched in this transaction with line 1 of its entry, in an open
--    statement of the account, dated in that statement's month and not before the line (BR-TRE-015); once ANULADA, no
--    live match names its entry's line 1, the bank's (the void removes it in its own transaction: the caller's decision of 2026-11-26, recorded in
--    UC-TRE-018). The journal's side too: a constraint trigger on journal_entry, owned by this module's migration, runs the same
--    check when an entry of a card settlement is inserted or changes state, so a void of the entry alone is refused at commit and
--    no entry names a settlement that does not name it back (db/CLAUDE.md, "Tenancy and data types": the thirteenth trigger of a
--    module on a lower module's table). It fires only for entries whose document is a CARD_SETTLEMENT (a WHEN clause).
--
-- The gross's cap (the CARD_RECEIVABLES account's balance, UC-TRE-015 E5) is the application's, under the company's settlement
-- lock (pg_advisory_xact_lock): a balance is a sum over the ledger's lines, which no check here can hold without serialising every
-- posting on the account. Money in cents (ADR-0005): the gross within 1 to 1 000 000 000 000, the journal line's cap.

-- 1 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE card_settlement (
  id                     uuid        PRIMARY KEY,
  tenant_id              uuid        NOT NULL REFERENCES tenant (id),
  bank_account_id        uuid        NOT NULL,
  settlement_date        date        NOT NULL,
  processor              text        NOT NULL CONSTRAINT card_settlement_processor_ck
                                       CHECK (btrim(processor) = processor AND char_length(processor) BETWEEN 1 AND 80
                                              AND processor !~ '[\x01-\x1f\x7f-\x9f]'),
  processor_reference    text        NOT NULL CONSTRAINT card_settlement_reference_ck
                                       CHECK (btrim(processor_reference) = processor_reference
                                              AND char_length(processor_reference) BETWEEN 1 AND 30
                                              AND processor_reference !~ '[\x01-\x1f\x7f-\x9f]'),
  gross                  bigint      NOT NULL CONSTRAINT card_settlement_gross_ck CHECK (gross BETWEEN 1 AND 1000000000000),
  fee                    bigint      NOT NULL CONSTRAINT card_settlement_fee_ck CHECK (fee >= 0 AND fee < gross),
  net                    bigint      NOT NULL,
  concept                text        NOT NULL CONSTRAINT card_settlement_concept_ck
                                       CHECK (btrim(concept) = concept AND char_length(concept) BETWEEN 1 AND 200
                                              AND concept !~ '[\x01-\x1f\x7f-\x9f]'),
  branch_id              uuid,
  cost_center_id         uuid,
  business_line_id       uuid,
  project_id             uuid,
  statement_line_id      uuid        NOT NULL,
  receivable_account_id  uuid        NOT NULL,
  fee_account_id         uuid,
  status                 text        NOT NULL DEFAULT 'REGISTRADA' CONSTRAINT card_settlement_status_ck
                                       CHECK (status IN ('REGISTRADA', 'ANULADA')),
  entry_id               uuid        NOT NULL,
  void_reason            text        CONSTRAINT card_settlement_void_reason_ck
                                       CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                              AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at              timestamptz,
  voided_by              uuid,
  created_at             timestamptz NOT NULL DEFAULT now(),
  created_by             uuid,
  updated_at             timestamptz NOT NULL DEFAULT now(),
  updated_by             uuid,
  version                bigint      NOT NULL DEFAULT 1,
  CONSTRAINT card_settlement_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT card_settlement_entry_uq UNIQUE (tenant_id, entry_id),
  -- BR-TRE-014: the net is the gross less the commission, above zero (fee < gross).
  CONSTRAINT card_settlement_net_ck CHECK (net = gross - fee),
  -- The commission's account exactly when there is a commission line.
  CONSTRAINT card_settlement_fee_account_ck CHECK ((fee > 0) = (fee_account_id IS NOT NULL)),
  CONSTRAINT card_settlement_void_ck CHECK (
    (status = 'REGISTRADA' AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADA' AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)),
  CONSTRAINT card_settlement_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT card_settlement_statement_line_fk FOREIGN KEY (tenant_id, statement_line_id)
    REFERENCES bank_statement_line (tenant_id, id),
  CONSTRAINT card_settlement_receivable_account_fk FOREIGN KEY (tenant_id, receivable_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT card_settlement_fee_account_fk FOREIGN KEY (tenant_id, fee_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT card_settlement_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id),
  CONSTRAINT card_settlement_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT card_settlement_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT card_settlement_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT card_settlement_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id)
);

-- UC-TRE-016: the default sort (-date) and the date range; the amount sort; the bank account filter (and its foreign key).
CREATE INDEX card_settlement_date_idx ON card_settlement (tenant_id, settlement_date, id);
CREATE INDEX card_settlement_gross_idx ON card_settlement (tenant_id, gross, id);
CREATE INDEX card_settlement_account_idx ON card_settlement (tenant_id, bank_account_id, settlement_date, id);
-- BR-TRE-014, BR-TRE-015: one live settlement per payout line (UC-TRE-015 E8 reads it); the plain index serves the foreign key
-- for the voided ones too.
CREATE UNIQUE INDEX card_settlement_line_uq ON card_settlement (tenant_id, statement_line_id) WHERE status = 'REGISTRADA';
CREATE INDEX card_settlement_line_idx ON card_settlement (tenant_id, statement_line_id);
-- The other foreign keys (a change of an account's or a value's state, a delete of a dimension value: UC-DIM-004).
CREATE INDEX card_settlement_receivable_account_idx ON card_settlement (tenant_id, receivable_account_id);
CREATE INDEX card_settlement_fee_account_idx ON card_settlement (tenant_id, fee_account_id) WHERE fee_account_id IS NOT NULL;
CREATE INDEX card_settlement_branch_idx ON card_settlement (tenant_id, branch_id) WHERE branch_id IS NOT NULL;
CREATE INDEX card_settlement_cost_center_idx ON card_settlement (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX card_settlement_business_line_idx ON card_settlement (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;
CREATE INDEX card_settlement_project_idx ON card_settlement (tenant_id, project_id) WHERE project_id IS NOT NULL;

-- 2 ---------------------------------------------------------------------------------------------------------------
CREATE FUNCTION card_settlement_guard() RETURNS trigger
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
    -- BR-TRE-015: recorded from a payout line of its bank account whose amount is the net (the line is never edited).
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
      NEW.receivable_account_id, NEW.fee_account_id, NEW.entry_id, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.bank_account_id, OLD.settlement_date, OLD.processor, OLD.processor_reference, OLD.gross, OLD.fee,
      OLD.net, OLD.concept, OLD.branch_id, OLD.cost_center_id, OLD.business_line_id, OLD.project_id, OLD.statement_line_id,
      OLD.receivable_account_id, OLD.fee_account_id, OLD.entry_id, OLD.created_at, OLD.created_by) THEN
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

CREATE TRIGGER card_settlement_guard_tg BEFORE INSERT OR UPDATE ON card_settlement
  FOR EACH ROW EXECUTE FUNCTION card_settlement_guard();
CREATE TRIGGER card_settlement_no_delete_tg BEFORE DELETE ON card_settlement FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER card_settlement_no_truncate_tg BEFORE TRUNCATE ON card_settlement FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 3 ---------------------------------------------------------------------------------------------------------------
-- The agreement of one settlement with its entry, as both stand at commit. [p_recorded]: the event is the settlement's insert, so
-- its payout line must be matched in this very transaction with line 1 of its entry (BR-TRE-015).
CREATE FUNCTION card_settlement_entry_agrees(p_tenant uuid, p_settlement uuid, p_recorded boolean) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  c record;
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
          AND e.entry_date = c.settlement_date AND e.total = c.gross AND e.reference = c.processor_reference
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
END
$$;

-- Each event is checked at commit against the rows as they stand then.
CREATE FUNCTION card_settlement_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.card_settlement_entry_agrees(NEW.tenant_id, NEW.id, TG_OP = 'INSERT');
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER card_settlement_check_tg
  AFTER INSERT OR UPDATE ON card_settlement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION card_settlement_check();

-- The journal's side: an entry naming a settlement is that settlement's entry, and agrees with it whenever it is inserted or
-- changes state (a void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_card_settlement_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.card_settlement c
                  WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.document_id AND c.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a card settlement is that settlement''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.card_settlement_entry_agrees(NEW.tenant_id, NEW.document_id, false);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_card_settlement_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'CARD_SETTLEMENT') EXECUTE FUNCTION journal_entry_card_settlement_check();

-- Called by the two trigger functions, which run as the application role.
GRANT EXECUTE ON FUNCTION card_settlement_entry_agrees(uuid, uuid, boolean) TO bba_app;

-- ---- isolation and grants ------------------------------------------------------------------------------------------
ALTER TABLE card_settlement ENABLE ROW LEVEL SECURITY;
ALTER TABLE card_settlement FORCE ROW LEVEL SECURITY;
CREATE POLICY card_settlement_isolation ON card_settlement
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON card_settlement TO bba_app;
GRANT INSERT (id, tenant_id, bank_account_id, settlement_date, processor, processor_reference, gross, fee, net, concept, branch_id,
  cost_center_id, business_line_id, project_id, statement_line_id, receivable_account_id, fee_account_id, entry_id, created_at,
  created_by, updated_at, updated_by) ON card_settlement TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON card_settlement TO bba_app;

-- Writers: no savepoint between a settlement's insert and its match (a row written in a subtransaction carries the
-- subtransaction's xid, so the match's guards and this check's xmin test would refuse it).
