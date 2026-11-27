-- Bank statements and their reconciliation (increment 10a, stage 1). Owning module: treasury (package treasury.rec). Implements:
-- UC-TRE-009..013, UC-TRE-019..025; BR-TRE-009 (a statement per bank account and month, its lines, the opening line, the order of
-- months, lines discarded not deleted), BR-TRE-010 (a line imported once), BR-TRE-011 (what a line is matched with), BR-TRE-012
-- (the close and the reopening), BR-TRE-013 (a reconciled item is not voided), BR-TRE-008 (the first statement marks the bank
-- account; set by the application). After the ledger's V20261126130000__jrn_reconciliation (account_book_lines).
--
-- 1. bank_statement: one live statement (ABIERTO or CERRADO) per bank account and month; DESCARTADO leaves the sequence. The
--    account's first live statement carries the bank's opening balance (is_first); a later one needs the previous month's. A guard
--    keeps the transitions: ABIERTO to CERRADO with every frozen figure, by the updater, the previous CERRADO or none; CERRADO to
--    ABIERTO only with a reopening by another person and no later statement CERRADO or with a live match; ABIERTO to DESCARTADO
--    with no live line, no live match and no later statement. A check keeps the frozen equation of BR-TRE-012; a deferred check at
--    the close proves the lines' equation, the matches' POSTED entries and the frozen outstanding items.
-- 2. bank_statement_reopening: append-only, one per undone close, never by that close's closer.
-- 3. bank_match: a match made in an open statement; removed (DESHECHA), never deleted.
-- 4. bank_statement_line: the bank's lines, never edited: only matched, released by a removed match, or discarded.
-- 5. bank_match_item: the book items of a match (journal lines), with the match's state copied for the partial unique index.
-- 6. The match's deferred check: the sums, the shape, the lines of the account and of this or an earlier statement, the items on
--    the account's ledger account, not reversals, in the month, and POSTED when the match is made.
-- 7. bank_statement_outstanding: the frozen outstanding items of each close (UC-TRE-014 reads them), append-only.
-- 8. bank_statement_format: the CSV mapping last saved for a bank account (UC-TRE-009, UC-TRE-002 `statementFormat`).
-- 9. The reconciliation's guard on journal_entry (BR-TRE-013; ADR-0016, amendment 2): POSTED to VOIDED is refused while a line of
--    the entry is in a live match of a CERRADO statement. A trigger of this module on a lower module's table (db/CLAUDE.md): it
--    fires only on a change of status to VOIDED (a WHEN clause) and reads by entry id on bank_match_item_line_uq.
-- 10. bank_account_guard replaced: a bank account with a live statement keeps its ledger account (BR-TRE-008), the diff there.
--
-- Standard columns: bank_statement and bank_match carry the full set. Without it, each for its reason: bank_statement_line (a line
-- is never edited; its statement's version guards it; created_at and created_by only), bank_match_item (written once with its
-- match; only `active` follows the match), bank_statement_reopening and bank_statement_outstanding (append-only records with who
-- and when of their own), bank_statement_format (one row per bank account, replaced whole: version, updated_at, updated_by).
-- No delete grant on any of them. Money in cents (ADR-0005): a line's amount within ±1 000 000 000 000 (the journal line's cap), a
-- balance within ±100 000 000 000 000.

-- 1 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE bank_statement (
  id                        uuid        PRIMARY KEY,
  tenant_id                 uuid        NOT NULL REFERENCES tenant (id),
  bank_account_id           uuid        NOT NULL,
  year                      integer     NOT NULL CONSTRAINT bank_statement_year_ck CHECK (year BETWEEN 2000 AND 9999),
  month                     integer     NOT NULL CONSTRAINT bank_statement_month_ck CHECK (month BETWEEN 1 AND 12),
  status                    text        NOT NULL DEFAULT 'ABIERTO' CONSTRAINT bank_statement_status_ck
                                          CHECK (status IN ('ABIERTO', 'CERRADO', 'DESCARTADO')),
  is_first                  boolean     NOT NULL,
  opening_balance           bigint      CONSTRAINT bank_statement_opening_range_ck
                                          CHECK (opening_balance BETWEEN -100000000000000 AND 100000000000000),
  closing_balance           bigint      CONSTRAINT bank_statement_closing_range_ck
                                          CHECK (closing_balance BETWEEN -100000000000000 AND 100000000000000),
  book_balance              bigint      CONSTRAINT bank_statement_book_range_ck
                                          CHECK (book_balance BETWEEN -100000000000000 AND 100000000000000),
  outstanding_book_debits   bigint      CONSTRAINT bank_statement_book_debits_ck CHECK (outstanding_book_debits >= 0),
  outstanding_book_credits  bigint      CONSTRAINT bank_statement_book_credits_ck CHECK (outstanding_book_credits >= 0),
  outstanding_bank_credits  bigint      CONSTRAINT bank_statement_bank_credits_ck CHECK (outstanding_bank_credits >= 0),
  outstanding_bank_debits   bigint      CONSTRAINT bank_statement_bank_debits_ck CHECK (outstanding_bank_debits >= 0),
  close_count               integer     NOT NULL DEFAULT 0 CONSTRAINT bank_statement_close_count_ck CHECK (close_count >= 0),
  closed_at                 timestamptz,
  closed_by                 uuid,
  discarded_at              timestamptz,
  discarded_by              uuid,
  created_at                timestamptz NOT NULL DEFAULT now(),
  created_by                uuid,
  updated_at                timestamptz NOT NULL DEFAULT now(),
  updated_by                uuid,
  version                   bigint      NOT NULL DEFAULT 1,
  CONSTRAINT bank_statement_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT bank_statement_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  -- BR-TRE-009: the account's first statement has the bank's opening balance; a later one opens at the previous one's close.
  CONSTRAINT bank_statement_opening_ck CHECK (is_first = (opening_balance IS NOT NULL)),
  -- The frozen figures exist exactly while CERRADO (UC-TRE-013; a reopening clears them, their history stays in
  -- bank_statement_outstanding and the audit event).
  CONSTRAINT bank_statement_frozen_ck CHECK (
    (status = 'CERRADO') = (closing_balance IS NOT NULL)
    AND (closing_balance IS NULL) = (book_balance IS NULL)
    AND (closing_balance IS NULL) = (outstanding_book_debits IS NULL)
    AND (closing_balance IS NULL) = (outstanding_book_credits IS NULL)
    AND (closing_balance IS NULL) = (outstanding_bank_credits IS NULL)
    AND (closing_balance IS NULL) = (outstanding_bank_debits IS NULL)),
  -- BR-TRE-012: the book balance less the outstanding book items plus the outstanding bank lines is the bank's closing balance.
  CONSTRAINT bank_statement_equation_ck CHECK (
    status <> 'CERRADO'
    OR book_balance - outstanding_book_debits + outstanding_book_credits + outstanding_bank_credits - outstanding_bank_debits
       = closing_balance),
  -- The last close's who and when stay after a reopening (the shape's closedAt, closedBy).
  CONSTRAINT bank_statement_closed_ck CHECK ((close_count = 0) = (closed_at IS NULL) AND (closed_at IS NULL) = (closed_by IS NULL)),
  CONSTRAINT bank_statement_discarded_ck CHECK (
    (status = 'DESCARTADO') = (discarded_at IS NOT NULL) AND (discarded_at IS NULL) = (discarded_by IS NULL))
);

-- BR-TRE-009: one live statement per bank account and month (UC-TRE-009 finds the month's statement by it), and one live first.
CREATE UNIQUE INDEX bank_statement_month_uq ON bank_statement (tenant_id, bank_account_id, year, month) WHERE status <> 'DESCARTADO';
CREATE UNIQUE INDEX bank_statement_first_uq ON bank_statement (tenant_id, bank_account_id) WHERE is_first AND status <> 'DESCARTADO';
-- UC-TRE-010: the default sort (-period) and the year filter.
CREATE INDEX bank_statement_period_idx ON bank_statement (tenant_id, year, month, id);
-- UC-TRE-010's bankAccountId filter, the account's statements in order (UC-TRE-009, UC-TRE-024), and the foreign key.
CREATE INDEX bank_statement_account_idx ON bank_statement (tenant_id, bank_account_id, year, month, id);

-- 2 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE bank_statement_reopening (
  id            uuid        PRIMARY KEY,
  tenant_id     uuid        NOT NULL REFERENCES tenant (id),
  statement_id  uuid        NOT NULL,
  close_no      integer     NOT NULL CONSTRAINT bank_statement_reopening_close_no_ck CHECK (close_no >= 1),
  reopened_at   timestamptz NOT NULL,
  reopened_by   uuid        NOT NULL,
  reason        text        NOT NULL CONSTRAINT bank_statement_reopening_reason_ck
                              CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 500
                                     AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  CONSTRAINT bank_statement_reopening_tenant_id_uq UNIQUE (tenant_id, id),
  -- One reopening per close; serves the statement's history (UC-TRE-019 `reopenings`) and the foreign key.
  CONSTRAINT bank_statement_reopening_close_uq UNIQUE (tenant_id, statement_id, close_no),
  CONSTRAINT bank_statement_reopening_statement_fk FOREIGN KEY (tenant_id, statement_id) REFERENCES bank_statement (tenant_id, id)
);

-- 3 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE bank_match (
  id             uuid        PRIMARY KEY,
  tenant_id      uuid        NOT NULL REFERENCES tenant (id),
  statement_id   uuid        NOT NULL,
  status         text        NOT NULL DEFAULT 'ACTIVA' CONSTRAINT bank_match_status_ck CHECK (status IN ('ACTIVA', 'DESHECHA')),
  total          bigint      NOT NULL CONSTRAINT bank_match_total_ck CHECK (total <> 0),
  line_count     integer     NOT NULL CONSTRAINT bank_match_line_count_ck CHECK (line_count BETWEEN 1 AND 200),
  item_count     integer     NOT NULL CONSTRAINT bank_match_item_count_ck CHECK (item_count BETWEEN 1 AND 200),
  removed_at     timestamptz,
  removed_by     uuid,
  remove_reason  text        CONSTRAINT bank_match_remove_reason_ck
                               CHECK (btrim(remove_reason) = remove_reason AND char_length(remove_reason) BETWEEN 1 AND 500
                                      AND remove_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  created_at     timestamptz NOT NULL DEFAULT now(),
  created_by     uuid,
  updated_at     timestamptz NOT NULL DEFAULT now(),
  updated_by     uuid,
  version        bigint      NOT NULL DEFAULT 1,
  CONSTRAINT bank_match_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT bank_match_statement_fk FOREIGN KEY (tenant_id, statement_id) REFERENCES bank_statement (tenant_id, id),
  -- BR-TRE-011: one to one, one to many or many to one, never many to many.
  CONSTRAINT bank_match_shape_ck CHECK (line_count = 1 OR item_count = 1),
  CONSTRAINT bank_match_removed_ck CHECK (
    (status = 'DESHECHA') = (removed_at IS NOT NULL)
    AND (removed_at IS NULL) = (removed_by IS NULL) AND (removed_at IS NULL) = (remove_reason IS NULL))
);

-- A statement's live matches (the close, UC-TRE-013; a discard, UC-TRE-025; the guard of a reopening), and the foreign key.
CREATE INDEX bank_match_statement_idx ON bank_match (tenant_id, statement_id, status);

-- 4 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE bank_statement_line (
  id               uuid        PRIMARY KEY,
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  statement_id     uuid        NOT NULL,
  bank_account_id  uuid        NOT NULL,
  kind             text        NOT NULL CONSTRAINT bank_statement_line_kind_ck CHECK (kind IN ('MOVIMIENTO', 'SALDO_INICIAL')),
  batch_no         integer     NOT NULL CONSTRAINT bank_statement_line_batch_ck CHECK (batch_no >= 1),
  position         integer     NOT NULL CONSTRAINT bank_statement_line_position_ck CHECK (position BETWEEN 0 AND 3000),
  line_date        date        NOT NULL,
  -- A tab is allowed in the bank's texts (UC-TRE-009 E2), no other control character.
  description      text        CONSTRAINT bank_statement_line_description_ck
                                 CHECK (btrim(description) = description AND char_length(description) BETWEEN 1 AND 200
                                        AND description !~ '[\x01-\x08\x0a-\x1f\x7f-\x9f]'),
  reference        text        CONSTRAINT bank_statement_line_reference_ck
                                 CHECK (btrim(reference) = reference AND char_length(reference) BETWEEN 1 AND 40
                                        AND reference !~ '[\x01-\x08\x0a-\x1f\x7f-\x9f]'),
  amount           bigint      NOT NULL CONSTRAINT bank_statement_line_amount_ck
                                 CHECK (amount <> 0 AND amount BETWEEN -1000000000000 AND 1000000000000),
  balance          bigint      CONSTRAINT bank_statement_line_balance_ck CHECK (balance BETWEEN -100000000000000 AND 100000000000000),
  -- BR-TRE-010: date|amount|normalised reference|occurrence, computed by the application (the occurrence counts identical lines
  -- of one request); the database checks its date and amount.
  dedupe_key       text        NOT NULL CONSTRAINT bank_statement_line_dedupe_key_ck CHECK (char_length(dedupe_key) BETWEEN 1 AND 120),
  source           text        NOT NULL CONSTRAINT bank_statement_line_source_ck CHECK (source IN ('CSV', 'MANUAL', 'SYSTEM')),
  status           text        NOT NULL DEFAULT 'PENDIENTE' CONSTRAINT bank_statement_line_status_ck
                                 CHECK (status IN ('PENDIENTE', 'CONCILIADA', 'DESCARTADA')),
  match_id         uuid,
  discard_reason   text        CONSTRAINT bank_statement_line_discard_reason_ck
                                 CHECK (btrim(discard_reason) = discard_reason AND char_length(discard_reason) BETWEEN 1 AND 500
                                        AND discard_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  discarded_at     timestamptz,
  discarded_by     uuid,
  created_at       timestamptz NOT NULL DEFAULT now(),
  created_by       uuid,
  CONSTRAINT bank_statement_line_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT bank_statement_line_statement_fk FOREIGN KEY (tenant_id, statement_id) REFERENCES bank_statement (tenant_id, id),
  CONSTRAINT bank_statement_line_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT bank_statement_line_match_fk FOREIGN KEY (tenant_id, match_id) REFERENCES bank_match (tenant_id, id),
  -- The opening line is the system's, position 0 of its batch, so it sorts before the bank's lines of its date.
  CONSTRAINT bank_statement_line_opening_ck CHECK ((kind = 'SALDO_INICIAL') = (source = 'SYSTEM') AND (kind = 'SALDO_INICIAL') = (position = 0)),
  CONSTRAINT bank_statement_line_matched_ck CHECK ((status = 'CONCILIADA') = (match_id IS NOT NULL)),
  CONSTRAINT bank_statement_line_discarded_ck CHECK (
    (status = 'DESCARTADA') = (discard_reason IS NOT NULL)
    AND (discard_reason IS NULL) = (discarded_at IS NULL) AND (discard_reason IS NULL) = (discarded_by IS NULL)),
  -- The key starts with the line's date (ISO) and amount, written without a DateStyle-dependent cast.
  CONSTRAINT bank_statement_line_key_ck CHECK (
    kind = 'SALDO_INICIAL'
    OR (split_part(dedupe_key, '|', 1) = lpad(extract(year FROM line_date)::int::text, 4, '0') || '-'
          || lpad(extract(month FROM line_date)::int::text, 2, '0') || '-' || lpad(extract(day FROM line_date)::int::text, 2, '0')
        AND split_part(dedupe_key, '|', 2) = amount::text))
);

-- BR-TRE-010: a line once per bank account among the live lines (UC-TRE-009 E5 looks the request's keys up on it).
CREATE UNIQUE INDEX bank_statement_line_dedupe_uq ON bank_statement_line (tenant_id, bank_account_id, dedupe_key)
  WHERE status <> 'DESCARTADA';
-- One live opening line per statement (UC-TRE-009 A2 replaces it).
CREATE UNIQUE INDEX bank_statement_line_opening_uq ON bank_statement_line (tenant_id, statement_id)
  WHERE kind = 'SALDO_INICIAL' AND status <> 'DESCARTADA';
-- UC-TRE-020: the bank's order (date, batch, position); also the foreign key to the statement.
CREATE INDEX bank_statement_line_order_idx ON bank_statement_line (tenant_id, statement_id, line_date, batch_no, position, id);
-- UC-TRE-019, UC-TRE-020: the counts of a statement by status.
CREATE INDEX bank_statement_line_statement_idx ON bank_statement_line (tenant_id, statement_id, status);
-- UC-TRE-020 carried=true, UC-TRE-022, UC-TRE-013: the account's pending lines of earlier statements.
CREATE INDEX bank_statement_line_pending_idx ON bank_statement_line (tenant_id, bank_account_id, line_date, batch_no, position, id)
  WHERE status = 'PENDIENTE';
-- The foreign keys to the bank account and to the match (a match's lines: UC-TRE-023, the match's check).
CREATE INDEX bank_statement_line_account_idx ON bank_statement_line (tenant_id, bank_account_id);
CREATE INDEX bank_statement_line_match_idx ON bank_statement_line (tenant_id, match_id) WHERE match_id IS NOT NULL;

-- 5 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE bank_match_item (
  id          uuid    PRIMARY KEY,
  tenant_id   uuid    NOT NULL REFERENCES tenant (id),
  match_id    uuid    NOT NULL,
  entry_id    uuid    NOT NULL,
  line_no     integer NOT NULL,
  -- Copied from the journal line (debit less credit, and its date); the match's check proves the copy.
  amount      bigint  NOT NULL CONSTRAINT bank_match_item_amount_ck CHECK (amount <> 0),
  entry_date  date    NOT NULL,
  -- The match's state (ACTIVA), kept in step by bank_match_release_items, for the partial unique index below.
  active      boolean NOT NULL DEFAULT true,
  CONSTRAINT bank_match_item_tenant_id_uq UNIQUE (tenant_id, id),
  -- An item once per match; serves the match's items and the foreign key to the match.
  CONSTRAINT bank_match_item_match_uq UNIQUE (tenant_id, match_id, entry_id, line_no),
  CONSTRAINT bank_match_item_match_fk FOREIGN KEY (tenant_id, match_id) REFERENCES bank_match (tenant_id, id),
  CONSTRAINT bank_match_item_line_fk FOREIGN KEY (tenant_id, entry_id, line_no) REFERENCES journal_entry_line (tenant_id, entry_id, line_no)
);

-- BR-TRE-011: a book item in at most one live match. Also the reconciliation's lookups by entry: the void hold, the guard on
-- journal_entry (9), UC-TRE-021's anti-join.
CREATE UNIQUE INDEX bank_match_item_line_uq ON bank_match_item (tenant_id, entry_id, line_no) WHERE active;
-- The foreign key to the journal line (the removed matches' items too).
CREATE INDEX bank_match_item_line_idx ON bank_match_item (tenant_id, entry_id, line_no);

-- 7 ---------------------------------------------------------------------------------------------------------------
-- (Created before the guards that read it.)
CREATE TABLE bank_statement_outstanding (
  id                 uuid    PRIMARY KEY,
  tenant_id          uuid    NOT NULL REFERENCES tenant (id),
  statement_id       uuid    NOT NULL,
  close_no           integer NOT NULL CONSTRAINT bank_statement_outstanding_close_no_ck CHECK (close_no >= 1),
  kind               text    NOT NULL CONSTRAINT bank_statement_outstanding_kind_ck CHECK (kind IN ('BOOK', 'BANK')),
  entry_id           uuid,
  line_no            integer,
  entry_number       text,
  entry_date         date,
  reference          text,
  concept            text,
  statement_line_id  uuid,
  amount             bigint  NOT NULL CONSTRAINT bank_statement_outstanding_amount_ck CHECK (amount <> 0),
  CONSTRAINT bank_statement_outstanding_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT bank_statement_outstanding_statement_fk FOREIGN KEY (tenant_id, statement_id) REFERENCES bank_statement (tenant_id, id),
  CONSTRAINT bank_statement_outstanding_line_fk FOREIGN KEY (tenant_id, entry_id, line_no)
    REFERENCES journal_entry_line (tenant_id, entry_id, line_no),
  CONSTRAINT bank_statement_outstanding_statement_line_fk FOREIGN KEY (tenant_id, statement_line_id)
    REFERENCES bank_statement_line (tenant_id, id),
  CONSTRAINT bank_statement_outstanding_kind_refs_ck CHECK (
    (kind = 'BOOK' AND entry_id IS NOT NULL AND line_no IS NOT NULL AND entry_number IS NOT NULL AND entry_date IS NOT NULL
      AND statement_line_id IS NULL)
    OR (kind = 'BANK' AND statement_line_id IS NOT NULL AND entry_id IS NULL AND line_no IS NULL AND entry_number IS NULL
      AND entry_date IS NULL AND reference IS NULL AND concept IS NULL))
);

-- UC-TRE-014 (stage 2) reads a close's items by kind; the close's check sums them; the foreign key to the statement.
CREATE INDEX bank_statement_outstanding_close_idx ON bank_statement_outstanding (tenant_id, statement_id, close_no, kind);
-- An item frozen once per close (db-reviewer 2026-11-26, B2).
CREATE UNIQUE INDEX bank_statement_outstanding_book_uq ON bank_statement_outstanding (tenant_id, statement_id, close_no, entry_id, line_no)
  WHERE kind = 'BOOK';
CREATE UNIQUE INDEX bank_statement_outstanding_bank_uq ON bank_statement_outstanding (tenant_id, statement_id, close_no, statement_line_id)
  WHERE kind = 'BANK';
-- The foreign keys to the journal line and to the statement line.
CREATE INDEX bank_statement_outstanding_entry_idx ON bank_statement_outstanding (tenant_id, entry_id, line_no) WHERE entry_id IS NOT NULL;
CREATE INDEX bank_statement_outstanding_statement_line_idx ON bank_statement_outstanding (tenant_id, statement_line_id)
  WHERE statement_line_id IS NOT NULL;

-- 8 ---------------------------------------------------------------------------------------------------------------
CREATE TABLE bank_statement_format (
  id               uuid        PRIMARY KEY,
  tenant_id        uuid        NOT NULL REFERENCES tenant (id),
  bank_account_id  uuid        NOT NULL,
  format           jsonb       NOT NULL,
  version          bigint      NOT NULL DEFAULT 1,
  updated_at       timestamptz NOT NULL DEFAULT now(),
  updated_by       uuid,
  CONSTRAINT bank_statement_format_tenant_id_uq UNIQUE (tenant_id, id),
  -- One mapping per bank account (UC-TRE-009 saves it, UC-TRE-002 reads it); also the foreign key.
  CONSTRAINT bank_statement_format_account_uq UNIQUE (tenant_id, bank_account_id),
  CONSTRAINT bank_statement_format_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  -- The mapping's members (UC-TRE-009, "API Endpoint"), its required ones present; the application checks each value.
  CONSTRAINT bank_statement_format_shape_ck CHECK (
    CASE WHEN jsonb_typeof(format) = 'object' THEN
      format ?& ARRAY['dateColumn', 'dateFormat', 'decimalSeparator']
      AND (format - ARRAY['dateColumn', 'descriptionColumn', 'referenceColumn', 'amountColumn', 'debitColumn', 'creditColumn',
                          'balanceColumn', 'dateFormat', 'decimalSeparator', 'skipRows', 'headerRow', 'debitPositive']) = '{}'::jsonb
    ELSE false END)
);

-- ---- guards ---------------------------------------------------------------------------------------------------------

-- 1: the statement's transitions (BR-TRE-009, BR-TRE-012). For the owner too.
CREATE FUNCTION bank_statement_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  -- The statements of one bank account are locked in ascending month order (UseCase-TRE.md, "Lock order of 10a"): the rows of
  -- other months this guard depends on are read FOR SHARE, so a concurrent writer of them is waited for and read as it committed
  -- (db-reviewer 2026-11-26, B3).
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ABIERTO' OR NEW.version <> 1 OR NEW.close_count <> 0 THEN
      RAISE EXCEPTION 'bank_statement: a statement is inserted ABIERTO at version 1 (BR-TRE-009)' USING ERRCODE = 'check_violation';
    END IF;
    -- A live statement of the same month: the unique index refuses the row, or ON CONFLICT DO NOTHING skips it (W1).
    IF EXISTS (SELECT 1 FROM public.bank_statement s
                WHERE s.tenant_id = NEW.tenant_id AND s.bank_account_id = NEW.bank_account_id AND s.year = NEW.year
                  AND s.month = NEW.month AND s.status <> 'DESCARTADO') THEN
      RETURN NEW;
    END IF;
    -- BR-TRE-008: an active bank account is marked as having movements by its first statement, before it (W3); an inactive one
    -- without movements takes statements unmarked (UC-TRE-009 E3).
    IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                    WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND (b.has_movements OR NOT b.active)) THEN
      RAISE EXCEPTION 'bank_statement: an active bank account is marked as having movements by its first statement (BR-TRE-008)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.is_first THEN
      PERFORM 1 FROM public.bank_statement s
        WHERE s.tenant_id = NEW.tenant_id AND s.bank_account_id = NEW.bank_account_id AND s.status <> 'DESCARTADO' FOR SHARE;
      IF FOUND THEN
        RAISE EXCEPTION 'bank_statement: the first statement of a bank account is its earliest (BR-TRE-009)'
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      PERFORM 1 FROM public.bank_statement s
        WHERE s.tenant_id = NEW.tenant_id AND s.bank_account_id = NEW.bank_account_id AND s.status <> 'DESCARTADO'
          AND (s.year, s.month) = (SELECT extract(year FROM d)::int, extract(month FROM d)::int
                                     FROM (SELECT make_date(NEW.year, NEW.month, 1) - interval '1 month' AS d) AS p)
        FOR SHARE;
      IF NOT FOUND THEN
        RAISE EXCEPTION 'bank_statement: a later statement needs the previous month''s (BR-TRE-009)' USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    RETURN NEW;
  END IF;

  IF (NEW.id, NEW.tenant_id, NEW.bank_account_id, NEW.year, NEW.month, NEW.is_first, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.bank_account_id, OLD.year, OLD.month, OLD.is_first, OLD.created_at, OLD.created_by) THEN
    RAISE EXCEPTION 'bank_statement: its account, month and origin never change' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'bank_statement: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'DESCARTADO' THEN
    RAISE EXCEPTION 'bank_statement: a discarded statement never changes (BR-TRE-009)' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'CERRADO' AND NEW.status <> 'ABIERTO' THEN
    RAISE EXCEPTION 'bank_statement: a closed statement is only reopened; its frozen figures never change (BR-TRE-012)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'ABIERTO' AND OLD.status = 'ABIERTO' THEN
    IF (NEW.close_count, NEW.closed_at, NEW.closed_by) IS DISTINCT FROM (OLD.close_count, OLD.closed_at, OLD.closed_by) THEN
      RAISE EXCEPTION 'bank_statement: only a close records who closed it' USING ERRCODE = 'check_violation';
    END IF;
    -- UC-TRE-009 A2: the opening balance is corrected only with no live opening line (the old one discarded first, the new one
    -- inserted after and checked against the new balance by the line's guard) (W2).
    IF NEW.opening_balance IS DISTINCT FROM OLD.opening_balance AND EXISTS (
        SELECT 1 FROM public.bank_statement_line l
         WHERE l.tenant_id = NEW.tenant_id AND l.statement_id = NEW.id AND l.kind = 'SALDO_INICIAL' AND l.status <> 'DESCARTADA') THEN
      RAISE EXCEPTION 'bank_statement: the opening balance changes only with its opening line discarded (BR-TRE-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.status = 'CERRADO' THEN
    IF NEW.close_count <> OLD.close_count + 1 OR NEW.closed_by IS DISTINCT FROM NEW.updated_by
       OR NEW.closed_at IS DISTINCT FROM NEW.updated_at OR NEW.opening_balance IS DISTINCT FROM OLD.opening_balance THEN
      RAISE EXCEPTION 'bank_statement: a close counts itself and is recorded for its updater (BR-TRE-012)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT NEW.is_first THEN
      PERFORM 1 FROM public.bank_statement s
        WHERE s.tenant_id = NEW.tenant_id AND s.bank_account_id = NEW.bank_account_id AND s.status = 'CERRADO'
          AND (s.year, s.month) = (SELECT extract(year FROM d)::int, extract(month FROM d)::int
                                     FROM (SELECT make_date(NEW.year, NEW.month, 1) - interval '1 month' AS d) AS p)
        FOR SHARE;
      IF NOT FOUND THEN
        RAISE EXCEPTION 'bank_statement: the previous month is closed first (BR-TRE-012)' USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.status = 'ABIERTO' THEN -- from CERRADO: a reopening
    IF (NEW.close_count, NEW.closed_at, NEW.closed_by, NEW.opening_balance)
       IS DISTINCT FROM (OLD.close_count, OLD.closed_at, OLD.closed_by, OLD.opening_balance) THEN
      RAISE EXCEPTION 'bank_statement: a reopening keeps the last close''s record' USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM public.bank_statement_reopening r
         WHERE r.tenant_id = NEW.tenant_id AND r.statement_id = NEW.id AND r.close_no = OLD.close_count
           AND r.reopened_by = NEW.updated_by AND r.reopened_by IS DISTINCT FROM OLD.closed_by) THEN
      RAISE EXCEPTION 'bank_statement: a closed statement is reopened by another person than its closer, with a reason (BR-TRE-012)'
        USING ERRCODE = 'check_violation';
    END IF;
    PERFORM 1 FROM public.bank_statement s
      WHERE s.tenant_id = NEW.tenant_id AND s.bank_account_id = NEW.bank_account_id AND s.status <> 'DESCARTADO'
        AND (s.year, s.month) > (NEW.year, NEW.month)
      FOR SHARE;
    IF EXISTS (
        SELECT 1 FROM public.bank_statement s
         WHERE s.tenant_id = NEW.tenant_id AND s.bank_account_id = NEW.bank_account_id AND s.status <> 'DESCARTADO'
           AND (s.year, s.month) > (NEW.year, NEW.month)
           AND (s.status = 'CERRADO' OR EXISTS (
                 SELECT 1 FROM public.bank_match m WHERE m.tenant_id = s.tenant_id AND m.statement_id = s.id AND m.status = 'ACTIVA'))) THEN
      RAISE EXCEPTION 'bank_statement: only the last closed statement is reopened, with no later match (BR-TRE-012)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- ABIERTO to DESCARTADO (UC-TRE-025 A1).
  IF NEW.discarded_by IS DISTINCT FROM NEW.updated_by OR NEW.discarded_at IS DISTINCT FROM NEW.updated_at
     OR (NEW.close_count, NEW.closed_at, NEW.closed_by) IS DISTINCT FROM (OLD.close_count, OLD.closed_at, OLD.closed_by) THEN
    RAISE EXCEPTION 'bank_statement: a discard is recorded for its updater' USING ERRCODE = 'check_violation';
  END IF;
  PERFORM 1 FROM public.bank_statement s
    WHERE s.tenant_id = NEW.tenant_id AND s.bank_account_id = NEW.bank_account_id AND s.status <> 'DESCARTADO'
      AND (s.year, s.month) > (NEW.year, NEW.month)
    FOR SHARE;
  IF FOUND
     OR EXISTS (SELECT 1 FROM public.bank_statement_line l
                 WHERE l.tenant_id = NEW.tenant_id AND l.statement_id = NEW.id AND l.status <> 'DESCARTADA')
     OR EXISTS (SELECT 1 FROM public.bank_match m
                 WHERE m.tenant_id = NEW.tenant_id AND m.statement_id = NEW.id AND m.status = 'ACTIVA') THEN
    RAISE EXCEPTION 'bank_statement: a statement is discarded with no live line, no match and no later statement (BR-TRE-009)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER bank_statement_guard_tg BEFORE INSERT OR UPDATE ON bank_statement FOR EACH ROW EXECUTE FUNCTION bank_statement_guard();
CREATE TRIGGER bank_statement_no_delete_tg BEFORE DELETE ON bank_statement FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER bank_statement_no_truncate_tg BEFORE TRUNCATE ON bank_statement FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- The close, at commit (BR-TRE-012): the opening plus the live movement lines is the closing balance; every live match of the
-- statement names POSTED entries; the outstanding bank lines are exactly the account's pending lines up to this statement; the
-- frozen items of this close add up to the frozen totals. The book side is not compared with the ledger here: postings on the
-- account by other transactions are not held by the close, and each one changes the book balance and the outstanding book items
-- alike (UC-TRE-013, "Description"), so the application's equation (and bank_statement_equation_ck) is the check.
CREATE FUNCTION bank_statement_close_verify(p_tenant uuid, p_statement uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s record;
  opening bigint;
  lines bigint;
  t record;
BEGIN
  SELECT * INTO s FROM public.bank_statement WHERE tenant_id = p_tenant AND id = p_statement;
  IF s.status <> 'CERRADO' THEN
    RETURN; -- reopened again in the same transaction: nothing frozen to check
  END IF;
  IF s.is_first THEN
    opening := s.opening_balance;
  ELSE
    SELECT p.closing_balance INTO opening FROM public.bank_statement p
     WHERE p.tenant_id = s.tenant_id AND p.bank_account_id = s.bank_account_id AND p.status = 'CERRADO'
       AND (p.year, p.month) = (SELECT extract(year FROM d)::int, extract(month FROM d)::int
                                FROM (SELECT make_date(s.year, s.month, 1) - interval '1 month' AS d) AS x);
  END IF;
  SELECT coalesce(sum(l.amount), 0) INTO lines FROM public.bank_statement_line l
   WHERE l.tenant_id = s.tenant_id AND l.statement_id = s.id AND l.kind = 'MOVIMIENTO' AND l.status <> 'DESCARTADA';
  IF opening IS NULL OR opening + lines <> s.closing_balance THEN
    RAISE EXCEPTION 'bank_statement %: the opening plus the lines is the closing balance (BR-TRE-012)', s.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
      SELECT 1 FROM public.bank_match m
        JOIN public.bank_match_item i ON i.tenant_id = m.tenant_id AND i.match_id = m.id
        JOIN public.journal_entry e ON e.tenant_id = i.tenant_id AND e.id = i.entry_id
       WHERE m.tenant_id = s.tenant_id AND m.statement_id = s.id AND m.status = 'ACTIVA' AND e.status <> 'POSTED') THEN
    RAISE EXCEPTION 'bank_statement %: a match of a closed statement names posted entries only (BR-TRE-012)', s.id
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT coalesce(sum(l.amount) FILTER (WHERE l.amount > 0), 0) AS credits,
         coalesce(-sum(l.amount) FILTER (WHERE l.amount < 0), 0) AS debits INTO t
    FROM public.bank_statement_line l JOIN public.bank_statement ls ON ls.tenant_id = l.tenant_id AND ls.id = l.statement_id
   WHERE l.tenant_id = s.tenant_id AND l.bank_account_id = s.bank_account_id AND l.status = 'PENDIENTE'
     AND (ls.year, ls.month) <= (s.year, s.month);
  IF (t.credits, t.debits) IS DISTINCT FROM (s.outstanding_bank_credits, s.outstanding_bank_debits) THEN
    RAISE EXCEPTION 'bank_statement %: the outstanding bank lines are the account''s pending lines (BR-TRE-012)', s.id
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT coalesce(sum(o.amount) FILTER (WHERE o.kind = 'BOOK' AND o.amount > 0), 0) AS book_debits,
         coalesce(-sum(o.amount) FILTER (WHERE o.kind = 'BOOK' AND o.amount < 0), 0) AS book_credits,
         coalesce(sum(o.amount) FILTER (WHERE o.kind = 'BANK' AND o.amount > 0), 0) AS bank_credits,
         coalesce(-sum(o.amount) FILTER (WHERE o.kind = 'BANK' AND o.amount < 0), 0) AS bank_debits INTO t
    FROM public.bank_statement_outstanding o
   WHERE o.tenant_id = s.tenant_id AND o.statement_id = s.id AND o.close_no = s.close_count;
  IF (t.book_debits, t.book_credits, t.bank_credits, t.bank_debits)
     IS DISTINCT FROM (s.outstanding_book_debits, s.outstanding_book_credits, s.outstanding_bank_credits, s.outstanding_bank_debits) THEN
    RAISE EXCEPTION 'bank_statement %: the frozen outstanding items add up to the frozen totals (BR-TRE-012)', s.id
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION bank_statement_close_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.bank_statement_close_verify(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER bank_statement_close_tg
  AFTER UPDATE OF status ON bank_statement DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.status = 'CERRADO' AND OLD.status <> 'CERRADO') EXECUTE FUNCTION bank_statement_close_check();

GRANT EXECUTE ON FUNCTION bank_statement_close_verify(uuid, uuid) TO bba_app;

-- 2: a reopening undoes the statement's last close, by another person than its closer (BR-TRE-012); append-only.
CREATE FUNCTION bank_statement_reopening_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP <> 'INSERT' THEN
    RAISE EXCEPTION 'bank_statement_reopening: a reopening is never changed' USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
      SELECT 1 FROM public.bank_statement s
       WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.statement_id AND s.status = 'CERRADO' AND s.close_count = NEW.close_no
         AND s.closed_by IS DISTINCT FROM NEW.reopened_by) THEN
    RAISE EXCEPTION 'bank_statement_reopening: it undoes the last close of a closed statement, not by its closer (BR-TRE-012)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER bank_statement_reopening_guard_tg BEFORE INSERT OR UPDATE ON bank_statement_reopening
  FOR EACH ROW EXECUTE FUNCTION bank_statement_reopening_guard();
CREATE TRIGGER bank_statement_reopening_no_delete_tg BEFORE DELETE ON bank_statement_reopening
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER bank_statement_reopening_no_truncate_tg BEFORE TRUNCATE ON bank_statement_reopening
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 3: a match is made, or removed, only in an ABIERTO statement whose previous is CERRADO (or that is the account's first)
-- (BR-TRE-011); removing it is the only change.
CREATE FUNCTION bank_match_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s record;
BEGIN
  SELECT st.* INTO s FROM public.bank_statement st WHERE st.tenant_id = NEW.tenant_id AND st.id = NEW.statement_id;
  IF NOT s.is_first THEN
    PERFORM 1 FROM public.bank_statement p
      WHERE p.tenant_id = s.tenant_id AND p.bank_account_id = s.bank_account_id AND p.status = 'CERRADO'
        AND (p.year, p.month) = (SELECT extract(year FROM d)::int, extract(month FROM d)::int
                                   FROM (SELECT make_date(s.year, s.month, 1) - interval '1 month' AS d) AS x)
      FOR SHARE;
  END IF;
  IF s.status IS DISTINCT FROM 'ABIERTO' OR (NOT s.is_first AND NOT FOUND) THEN
    RAISE EXCEPTION 'bank_match: a match is made or removed in an open statement whose previous month is closed (BR-TRE-011)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ACTIVA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'bank_match: a match is inserted ACTIVA at version 1' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status <> 'ACTIVA' OR NEW.status <> 'DESHECHA' OR NEW.version <> OLD.version + 1
     OR NEW.removed_by IS DISTINCT FROM NEW.updated_by OR NEW.removed_at IS DISTINCT FROM NEW.updated_at THEN
    RAISE EXCEPTION 'bank_match: the only change is its removal, ACTIVA to DESHECHA, by its updater (BR-TRE-011)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.statement_id, NEW.total, NEW.line_count, NEW.item_count, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.statement_id, OLD.total, OLD.line_count, OLD.item_count, OLD.created_at, OLD.created_by) THEN
    RAISE EXCEPTION 'bank_match: a removal changes only the state, who, when and why' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER bank_match_guard_tg BEFORE INSERT OR UPDATE ON bank_match FOR EACH ROW EXECUTE FUNCTION bank_match_guard();
CREATE TRIGGER bank_match_no_delete_tg BEFORE DELETE ON bank_match FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER bank_match_no_truncate_tg BEFORE TRUNCATE ON bank_match FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- A removed match's items leave the partial unique index (5), so the same journal lines can be matched again.
CREATE FUNCTION bank_match_release_items() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  UPDATE public.bank_match_item SET active = false WHERE tenant_id = NEW.tenant_id AND match_id = NEW.id AND active;
  RETURN NULL;
END
$$;

CREATE TRIGGER bank_match_release_items_tg AFTER UPDATE OF status ON bank_match
  FOR EACH ROW WHEN (NEW.status = 'DESHECHA') EXECUTE FUNCTION bank_match_release_items();

-- 4: a line is never edited: inserted PENDIENTE into an open statement of its bank account and month; afterwards matched and
-- released only with a match of an open statement of its account (its own, or a later one for a carried line), or discarded
-- while its own statement is open (BR-TRE-009, BR-TRE-011).
CREATE FUNCTION bank_statement_line_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s record;
  m record;
BEGIN
  SELECT st.* INTO s FROM public.bank_statement st WHERE st.tenant_id = NEW.tenant_id AND st.id = NEW.statement_id;
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE' THEN
      RAISE EXCEPTION 'bank_statement_line: a line is inserted PENDIENTE' USING ERRCODE = 'check_violation';
    END IF;
    IF s.status IS DISTINCT FROM 'ABIERTO' OR s.bank_account_id <> NEW.bank_account_id
       OR NEW.line_date < make_date(s.year, s.month, 1)
       OR NEW.line_date >= make_date(s.year, s.month, 1) + interval '1 month' THEN
      RAISE EXCEPTION 'bank_statement_line: a line goes into an open statement of its bank account, dated in its month (BR-TRE-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.kind = 'SALDO_INICIAL' AND (NOT s.is_first OR NEW.amount IS DISTINCT FROM s.opening_balance
                                       OR NEW.line_date <> make_date(s.year, s.month, 1)) THEN
      RAISE EXCEPTION 'bank_statement_line: the opening line is the first statement''s opening balance, on its first day (BR-TRE-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF (NEW.id, NEW.tenant_id, NEW.statement_id, NEW.bank_account_id, NEW.kind, NEW.batch_no, NEW.position, NEW.line_date,
      NEW.description, NEW.reference, NEW.amount, NEW.balance, NEW.dedupe_key, NEW.source, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.statement_id, OLD.bank_account_id, OLD.kind, OLD.batch_no, OLD.position, OLD.line_date,
      OLD.description, OLD.reference, OLD.amount, OLD.balance, OLD.dedupe_key, OLD.source, OLD.created_at, OLD.created_by) THEN
    RAISE EXCEPTION 'bank_statement_line: a line is never edited (BR-TRE-009)' USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'PENDIENTE' AND NEW.status = 'CONCILIADA' THEN
    -- Only with its match, in the match's own transaction, so the match's commit-time check proves the line (B1).
    SELECT mm.status, ms.status AS statement_status, ms.bank_account_id, ms.year, ms.month,
           mm.xmin = pg_current_xact_id()::xid AS made_now INTO m
      FROM public.bank_match mm JOIN public.bank_statement ms ON ms.tenant_id = mm.tenant_id AND ms.id = mm.statement_id
     WHERE mm.tenant_id = NEW.tenant_id AND mm.id = NEW.match_id;
    IF m.status IS DISTINCT FROM 'ACTIVA' OR m.statement_status <> 'ABIERTO' OR m.bank_account_id <> NEW.bank_account_id
       OR (m.year, m.month) < (s.year, s.month) OR NOT m.made_now THEN
      RAISE EXCEPTION 'bank_statement_line: a line is matched by a live match of an open statement of its account, its own or a later one (BR-TRE-011)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status = 'CONCILIADA' AND NEW.status = 'PENDIENTE' THEN
    SELECT mm.status, ms.status AS statement_status INTO m
      FROM public.bank_match mm JOIN public.bank_statement ms ON ms.tenant_id = mm.tenant_id AND ms.id = mm.statement_id
     WHERE mm.tenant_id = OLD.tenant_id AND mm.id = OLD.match_id;
    IF m.status IS DISTINCT FROM 'DESHECHA' OR m.statement_status <> 'ABIERTO' THEN
      RAISE EXCEPTION 'bank_statement_line: a line leaves its match only when the match is removed in its open statement (BR-TRE-011)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status = 'PENDIENTE' AND NEW.status = 'DESCARTADA' THEN
    IF s.status <> 'ABIERTO' THEN
      RAISE EXCEPTION 'bank_statement_line: a line is discarded while its statement is open (BR-TRE-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  RAISE EXCEPTION 'bank_statement_line: % to % is not a change a line makes (BR-TRE-009, BR-TRE-011)', OLD.status, NEW.status
    USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER bank_statement_line_guard_tg BEFORE INSERT OR UPDATE ON bank_statement_line
  FOR EACH ROW EXECUTE FUNCTION bank_statement_line_guard();
CREATE TRIGGER bank_statement_line_no_delete_tg BEFORE DELETE ON bank_statement_line FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER bank_statement_line_no_truncate_tg BEFORE TRUNCATE ON bank_statement_line
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 5: an item is written once with its match; it leaves the unique index only when its match is removed.
CREATE FUNCTION bank_match_item_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    -- Only with its match, in the match's own transaction (the match's row written by it), so the match's commit-time check
    -- (bank_match_check_tg) proves every item; and only while the match's statement is open (db-reviewer 2026-11-26, B1).
    IF NOT NEW.active OR NOT EXISTS (
        SELECT 1 FROM public.bank_match m JOIN public.bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id
         WHERE m.tenant_id = NEW.tenant_id AND m.id = NEW.match_id AND m.status = 'ACTIVA' AND s.status = 'ABIERTO'
           AND m.xmin = pg_current_xact_id()::xid) THEN
      RAISE EXCEPTION 'bank_match_item: an item is inserted active with its match, into an open statement' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.match_id, NEW.entry_id, NEW.line_no, NEW.amount, NEW.entry_date)
     IS DISTINCT FROM (OLD.id, OLD.tenant_id, OLD.match_id, OLD.entry_id, OLD.line_no, OLD.amount, OLD.entry_date)
     OR NOT OLD.active OR NEW.active OR NOT EXISTS (
        SELECT 1 FROM public.bank_match m WHERE m.tenant_id = NEW.tenant_id AND m.id = NEW.match_id AND m.status = 'DESHECHA') THEN
    RAISE EXCEPTION 'bank_match_item: an item only leaves its match when the match is removed (BR-TRE-011)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER bank_match_item_guard_tg BEFORE INSERT OR UPDATE ON bank_match_item FOR EACH ROW EXECUTE FUNCTION bank_match_item_guard();
CREATE TRIGGER bank_match_item_no_delete_tg BEFORE DELETE ON bank_match_item FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER bank_match_item_no_truncate_tg BEFORE TRUNCATE ON bank_match_item FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 6: the match, at commit, as its rows stand then (BR-TRE-011). A live match: its lines and items add up to its total and its
-- counts; its lines are of its statement's bank account and of this or an earlier statement; its items are journal lines on the
-- account's ledger account, not of a reversal, dated on or before the statement's month end, copied exactly, and (when the match
-- is made) of a POSTED entry. A removed match: no line names it and no item of it is active.
CREATE FUNCTION bank_match_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  m record;
  s record;
  lines record;
  items record;
BEGIN
  SELECT * INTO m FROM public.bank_match WHERE tenant_id = NEW.tenant_id AND id = NEW.id;
  SELECT st.*, b.ledger_account_id, (make_date(st.year, st.month, 1) + interval '1 month' - interval '1 day')::date AS month_end
    INTO s
    FROM public.bank_statement st JOIN public.bank_account b ON b.tenant_id = st.tenant_id AND b.id = st.bank_account_id
   WHERE st.tenant_id = m.tenant_id AND st.id = m.statement_id;
  IF m.status = 'DESHECHA' THEN
    IF EXISTS (SELECT 1 FROM public.bank_statement_line l WHERE l.tenant_id = m.tenant_id AND l.match_id = m.id)
       OR EXISTS (SELECT 1 FROM public.bank_match_item i WHERE i.tenant_id = m.tenant_id AND i.match_id = m.id AND i.active) THEN
      RAISE EXCEPTION 'bank_match %: a removed match holds no line and no live item (BR-TRE-011)', m.id
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  SELECT count(*) AS n, coalesce(sum(l.amount), 0) AS total,
         count(*) FILTER (WHERE l.bank_account_id <> s.bank_account_id
                            OR (ls.year, ls.month) > (s.year, s.month)) AS foreign_lines
    INTO lines
    FROM public.bank_statement_line l JOIN public.bank_statement ls ON ls.tenant_id = l.tenant_id AND ls.id = l.statement_id
   WHERE l.tenant_id = m.tenant_id AND l.match_id = m.id;
  SELECT count(*) AS n, coalesce(sum(i.amount), 0) AS total,
         count(*) FILTER (WHERE NOT i.active OR jl.account_id <> s.ledger_account_id OR i.amount <> jl.debit - jl.credit
                            OR i.entry_date <> jl.entry_date OR jl.entry_date > s.month_end OR e.origin = 'REVERSAL'
                            OR (TG_OP = 'INSERT' AND e.status <> 'POSTED')) AS wrong_items
    INTO items
    FROM public.bank_match_item i
    JOIN public.journal_entry_line jl ON jl.tenant_id = i.tenant_id AND jl.entry_id = i.entry_id AND jl.line_no = i.line_no
    JOIN public.journal_entry e ON e.tenant_id = i.tenant_id AND e.id = i.entry_id
   WHERE i.tenant_id = m.tenant_id AND i.match_id = m.id;
  IF lines.n <> m.line_count OR items.n <> m.item_count OR lines.total <> m.total OR items.total <> m.total THEN
    RAISE EXCEPTION 'bank_match %: its lines and its items add up to its total (BR-TRE-011)', m.id USING ERRCODE = 'check_violation';
  END IF;
  IF lines.foreign_lines > 0 THEN
    RAISE EXCEPTION 'bank_match %: its lines are of its bank account and of this or an earlier statement (BR-TRE-011)', m.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF items.wrong_items > 0 THEN
    RAISE EXCEPTION 'bank_match %: its items are live lines on the bank account''s ledger account in the month (BR-TRE-011)', m.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER bank_match_check_tg
  AFTER INSERT OR UPDATE ON bank_match DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION bank_match_check();

-- 7: the frozen items of a close are written with it and never change.
CREATE FUNCTION bank_statement_outstanding_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP <> 'INSERT' THEN
    RAISE EXCEPTION 'bank_statement_outstanding: a frozen item never changes (BR-TRE-012)' USING ERRCODE = 'check_violation';
  END IF;
  -- Only in the transaction of the close itself (the statement's row last written by it), so the close's commit-time check
  -- (bank_statement_close_tg) sees every item frozen with it and nothing is added later (db-reviewer 2026-11-26, B2).
  IF NOT EXISTS (
      SELECT 1 FROM public.bank_statement s
       WHERE s.tenant_id = NEW.tenant_id AND s.id = NEW.statement_id AND s.status = 'CERRADO' AND s.close_count = NEW.close_no
         AND s.xmin = pg_current_xact_id()::xid) THEN
    RAISE EXCEPTION 'bank_statement_outstanding: the items are frozen by the close they belong to, in its transaction (BR-TRE-012)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER bank_statement_outstanding_guard_tg BEFORE INSERT OR UPDATE ON bank_statement_outstanding
  FOR EACH ROW EXECUTE FUNCTION bank_statement_outstanding_guard();
CREATE TRIGGER bank_statement_outstanding_no_delete_tg BEFORE DELETE ON bank_statement_outstanding
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER bank_statement_outstanding_no_truncate_tg BEFORE TRUNCATE ON bank_statement_outstanding
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 8: one row per bank account; the version goes up by one.
CREATE FUNCTION bank_statement_format_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'bank_statement_format: a mapping is inserted at version 1' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.bank_account_id) IS DISTINCT FROM (OLD.id, OLD.tenant_id, OLD.bank_account_id)
     OR NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'bank_statement_format: only the mapping changes, its version up by one' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER bank_statement_format_guard_tg BEFORE INSERT OR UPDATE ON bank_statement_format
  FOR EACH ROW EXECUTE FUNCTION bank_statement_format_guard();
CREATE TRIGGER bank_statement_format_no_delete_tg BEFORE DELETE ON bank_statement_format FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER bank_statement_format_no_truncate_tg BEFORE TRUNCATE ON bank_statement_format
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- 9 ---------------------------------------------------------------------------------------------------------------
-- BR-TRE-013 (ADR-0016, amendment 2): an entry with a line in a live match of a CERRADO statement is not voided, by a person or by
-- the system; the application answers TRE_ENTRY_RECONCILED first, through ledger.api.EntryVoidHolds. Every void, of a document or
-- a manual entry, passes through this update of journal_entry.status. One lookup by entry id (bank_match_item_line_idx, or the
-- partial bank_match_item_line_uq).
CREATE FUNCTION journal_entry_reconciled_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF EXISTS (
      SELECT 1 FROM public.bank_match_item i
        JOIN public.bank_match m ON m.tenant_id = i.tenant_id AND m.id = i.match_id
        JOIN public.bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id
       WHERE i.tenant_id = NEW.tenant_id AND i.entry_id = NEW.id AND i.active AND s.status = 'CERRADO') THEN
    RAISE EXCEPTION 'journal_entry %: a line of it is matched in a closed bank reconciliation, reopened first (BR-TRE-013)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER journal_entry_reconciled_tg BEFORE UPDATE OF status ON journal_entry
  FOR EACH ROW WHEN (OLD.status = 'POSTED' AND NEW.status = 'VOIDED') EXECUTE FUNCTION journal_entry_reconciled_guard();

-- 10 --------------------------------------------------------------------------------------------------------------
-- BR-TRE-008, BR-TRE-009 (db-reviewer 2026-11-26, second pass, W1): an inactive bank account without movements takes statements
-- without being marked (UC-TRE-009 E3), so a live statement keeps the account's ledger account too, whatever has_movements says;
-- otherwise its matches and book items would point at the old account. UC-TRE-004 answers TRE_BANK_ACCOUNT_HAS_MOVEMENTS first.
--
-- bank_account_guard, replaced (its fourth definition, after V20261123110000__tre_bank_ledger_controlled, the text live before
-- this migration). The only change, in the UPDATE branch after the has_movements test of a ledger account's change:
--
--   +    IF EXISTS (SELECT 1 FROM public.bank_statement s
--   +                WHERE s.tenant_id = OLD.tenant_id AND s.bank_account_id = OLD.id AND s.status <> 'DESCARTADO') THEN
--   +      RAISE EXCEPTION 'bank_account %: a bank account with a bank statement keeps its ledger account (BR-TRE-008)', OLD.name
--   +        USING ERRCODE = 'check_violation';
--   +    END IF;
--
-- Replaced with CREATE OR REPLACE, which keeps its trigger (db/CLAUDE.md, "Migrations"). Cost: one probe of bank_statement_account_idx
-- on a change of a bank account's ledger account, a rare write.
CREATE OR REPLACE FUNCTION bank_account_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a record;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.currency <> OLD.currency THEN
      RAISE EXCEPTION 'bank_account %: id, tenant and currency never change', OLD.name USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'bank_account %: version goes up by one', OLD.name USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.has_movements AND NOT NEW.has_movements THEN
      RAISE EXCEPTION 'bank_account %: has_movements is never unset (BR-TRE-002)', OLD.name USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.ledger_account_id = OLD.ledger_account_id THEN
      RETURN NEW;
    END IF;
    IF OLD.has_movements THEN
      RAISE EXCEPTION 'bank_account %: a bank account with movements keeps its ledger account (BR-TRE-002)', OLD.name
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.bank_statement s
                WHERE s.tenant_id = OLD.tenant_id AND s.bank_account_id = OLD.id AND s.status <> 'DESCARTADO') THEN
      RAISE EXCEPTION 'bank_account %: a bank account with a bank statement keeps its ledger account (BR-TRE-008)', OLD.name
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.has_movements THEN
    RAISE EXCEPTION 'bank_account %: a new bank account has no movements', NEW.name USING ERRCODE = 'check_violation';
  END IF;
  SELECT role, family INTO a FROM public.account WHERE tenant_id = NEW.tenant_id AND id = NEW.ledger_account_id;
  IF a.role IS DISTINCT FROM 'POSTING' OR a.family IS DISTINCT FROM 'ASSET' THEN
    RAISE EXCEPTION 'bank_account %: the ledger account is a posting asset account (BR-TRE-002)', NEW.name
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-007: not named by a system role other than the bank's, and not beside the receivables, suppliers or inventory account.
  IF EXISTS (
       SELECT 1 FROM public.system_account s
        WHERE s.tenant_id = NEW.tenant_id AND s.account_id = NEW.ledger_account_id AND s.role <> 'BANK')
     OR EXISTS (
       SELECT 1 FROM public.system_account s
         JOIN public.account r ON r.tenant_id = s.tenant_id AND r.id = s.account_id
         JOIN public.account l ON l.tenant_id = NEW.tenant_id AND l.id = NEW.ledger_account_id
        WHERE s.tenant_id = NEW.tenant_id AND s.role IN ('RECEIVABLES', 'SUPPLIERS', 'INVENTORY') AND r.parent_id = l.parent_id) THEN
    RAISE EXCEPTION 'bank_account %: the ledger account is not a controlled account (BR-TRE-007)', NEW.name
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- isolation and grants ------------------------------------------------------------------------------------------
ALTER TABLE bank_statement ENABLE ROW LEVEL SECURITY;
ALTER TABLE bank_statement FORCE ROW LEVEL SECURITY;
CREATE POLICY bank_statement_isolation ON bank_statement
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE bank_statement_reopening ENABLE ROW LEVEL SECURITY;
ALTER TABLE bank_statement_reopening FORCE ROW LEVEL SECURITY;
CREATE POLICY bank_statement_reopening_isolation ON bank_statement_reopening
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE bank_match ENABLE ROW LEVEL SECURITY;
ALTER TABLE bank_match FORCE ROW LEVEL SECURITY;
CREATE POLICY bank_match_isolation ON bank_match
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE bank_statement_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE bank_statement_line FORCE ROW LEVEL SECURITY;
CREATE POLICY bank_statement_line_isolation ON bank_statement_line
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE bank_match_item ENABLE ROW LEVEL SECURITY;
ALTER TABLE bank_match_item FORCE ROW LEVEL SECURITY;
CREATE POLICY bank_match_item_isolation ON bank_match_item
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE bank_statement_outstanding ENABLE ROW LEVEL SECURITY;
ALTER TABLE bank_statement_outstanding FORCE ROW LEVEL SECURITY;
CREATE POLICY bank_statement_outstanding_isolation ON bank_statement_outstanding
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE bank_statement_format ENABLE ROW LEVEL SECURITY;
ALTER TABLE bank_statement_format FORCE ROW LEVEL SECURITY;
CREATE POLICY bank_statement_format_isolation ON bank_statement_format
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON bank_statement TO bba_app;
GRANT INSERT (id, tenant_id, bank_account_id, year, month, is_first, opening_balance, created_at, created_by, updated_at, updated_by)
  ON bank_statement TO bba_app;
GRANT UPDATE (status, opening_balance, closing_balance, book_balance, outstanding_book_debits, outstanding_book_credits,
  outstanding_bank_credits, outstanding_bank_debits, close_count, closed_at, closed_by, discarded_at, discarded_by, updated_at,
  updated_by, version) ON bank_statement TO bba_app;
GRANT SELECT ON bank_statement_reopening TO bba_app;
GRANT INSERT (id, tenant_id, statement_id, close_no, reopened_at, reopened_by, reason) ON bank_statement_reopening TO bba_app;
GRANT SELECT ON bank_match TO bba_app;
GRANT INSERT (id, tenant_id, statement_id, total, line_count, item_count, created_at, created_by, updated_at, updated_by)
  ON bank_match TO bba_app;
GRANT UPDATE (status, removed_at, removed_by, remove_reason, updated_at, updated_by, version) ON bank_match TO bba_app;
GRANT SELECT ON bank_statement_line TO bba_app;
GRANT INSERT (id, tenant_id, statement_id, bank_account_id, kind, batch_no, position, line_date, description, reference, amount,
  balance, dedupe_key, source, created_at, created_by) ON bank_statement_line TO bba_app;
GRANT UPDATE (status, match_id, discard_reason, discarded_at, discarded_by) ON bank_statement_line TO bba_app;
GRANT SELECT ON bank_match_item TO bba_app;
GRANT INSERT (id, tenant_id, match_id, entry_id, line_no, amount, entry_date) ON bank_match_item TO bba_app;
-- Only bank_match_release_items writes it, as the application role that removes the match.
GRANT UPDATE (active) ON bank_match_item TO bba_app;
GRANT SELECT ON bank_statement_outstanding TO bba_app;
GRANT INSERT (id, tenant_id, statement_id, close_no, kind, entry_id, line_no, entry_number, entry_date, reference, concept,
  statement_line_id, amount) ON bank_statement_outstanding TO bba_app;
GRANT SELECT ON bank_statement_format TO bba_app;
GRANT INSERT (id, tenant_id, bank_account_id, format, updated_at, updated_by) ON bank_statement_format TO bba_app;
GRANT UPDATE (format, version, updated_at, updated_by) ON bank_statement_format TO bba_app;

-- Writers: no savepoint between a match's insert and its items and lines, nor between a close and its frozen items (a row written
-- in a subtransaction carries the subtransaction's xid, so the guards would refuse it: closed, never open); an owner's repair
-- writes them in one plain transaction, without SET CONSTRAINTS ... IMMEDIATE.
--
-- Review (db-reviewer 2026-11-26, first pass) applied before the first apply: B1, a match's items and lines are written only in
-- the match's own transaction (its row's xmin), so its commit-time check proves all of them; B2, the frozen items only in the
-- close's own transaction; B3, the statements of an account locked in ascending month order (the application takes the previous
-- month FOR SHARE before its own FOR NO KEY UPDATE, and the guards read the rows of other months they depend on FOR SHARE); W1, a
-- statement of a month that already has one returns from the guard so ON CONFLICT DO NOTHING arbitrates; W2, the opening balance
-- changes only with its opening line discarded; W3, an active bank account is marked used before its first statement (an inactive
-- one without movements takes statements unmarked, UC-TRE-009 E3); W5, the pending lines' index carries the bank's order; I2, I3,
-- I5, I6 and the unique frozen items. Second pass: W1, a live statement keeps the bank account's ledger account (bank_account_guard,
-- section 10); W2, a reopening locks only the later months.
--
-- Plans (ReconciliationIndexPlanTest, -PvolumeTests; EXPLAIN (ANALYZE, BUFFERS) as the application role, tenant bound, parallel
-- workers off, warm): one tenant, 50 000 entries in 2026 each with a line on the bank's ledger account, 40 % of them matched (20 000
-- live match items), November's statement with 3 000 lines, analysed.
--   account_book_lines is inlined in every caller (no Function Scan node).
--   UC-TRE-021 first page (unmatched, date order, LIMIT 51): Index Scan on journal_entry_line_account_book_idx, Nested Loop Anti Join
--     on bank_match_item_line_idx, no Sort; 0.26 ms. A deep page (OFFSET 10 000): the same plan, 27 ms. By amount: 5.9 ms.
--   UC-TRE-019 outstanding book totals over the account's 50 000 lines: Hash Anti Join, the lines read whole (half the tenant's
--     lines are the account's); 42 ms, inside the 60 ms budget. AccountLines.balance at the month end: 7.3 ms.
--   UC-TRE-022 candidate pairs (3 000 pending lines against the account's unmatched items by amount and window): hash joins; 9.2 ms.
--   With 22 earlier statements of the account (January 2025 to October 2026) of 3 000 lines each, one in ten still pending:
--   UC-TRE-020 a statement's lines in the bank's order, and UC-TRE-019's counts by status: 0.86 ms and 0.79 ms
--     (bank_statement_line_statement_idx and a top-N sort of the statement's 3 000 lines).
--   UC-TRE-020 carried=true (the 6 600 pending lines of the earlier statements first): BitmapOr on bank_statement_line_statement_idx
--     and a top-N sort; 3.3 ms.
--   UC-TRE-009 the duplicates of a request of 3 000 keys: bank_statement_line_dedupe_uq; 1.5 ms.
--   UC-TRE-013 and bank_statement_close_verify, the pending lines up to the statement: 2.7 ms. UC-TRE-010 the default page and its
--     count: 0.12 ms.
--   The void guard (journal_entry_reconciled_tg) and ReconciliationVoidHolds: an index probe by entry on bank_match_item_line_idx,
--     then the match and the statement by key; 0.03 ms, so a void is not measurably slower.
--   Not measured: the import's insert of 3 000 lines with the line guard (one statement lookup by key per line).
