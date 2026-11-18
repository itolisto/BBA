-- Journal entries and their lines. Owning module: ledger (ledger.jrn).
-- Implements: BR-JRN-001 (balance), BR-JRN-002 (two lines, one side each), BR-JRN-004 (open period), BR-JRN-005
-- (a void is a reversal; posted lines never change), BR-JRN-007 (integer cents), BR-JRN-010 (size limits),
-- BR-NUM-001 (the number); UC-JRN-001..004.
--
-- The backend checks all of this first and answers with a code. The database checks it again, because a posted
-- entry is the books and a bug must not be able to leave it wrong:
--   * every committed entry has at least two lines, its debits equal its credits, and both equal its stored total
--     and line count (a deferred constraint trigger, fired by the entry insert AND by any line insert, so a line
--     appended to a posted entry later fails at commit);
--   * an entry is inserted only into an existing, open period that contains its date (a guard that takes the
--     period row FOR SHARE, as the application does);
--   * lines are append-only for every role (no UPDATE or DELETE privilege, and triggers that refuse both even for
--     the owner);
--   * an entry changes in one way only: POSTED to VOIDED, with its reason and its reversal, one version up;
--   * a reversal exists only together with the void of its original: same date, period and total, lines mirrored,
--     the original is not itself a reversal, and an entry can be reversed once (a partial unique index);
--   * the number's prefix is the type and its year is the year of the date; line numbers run 1 to n without gaps.
--
-- An amount is at most 10,000,000,000.00 (1,000,000,000,000 cents) so that 500 lines cannot overflow a bigint and
-- every figure stays exact in the web's numbers.

CREATE TABLE journal_entry (
  id           uuid        PRIMARY KEY,
  tenant_id    uuid        NOT NULL REFERENCES tenant (id),
  number       text        NOT NULL CHECK (number ~ '^[A-Z]{2,4}-[0-9]{4}-[0-9]{6,}$'),
  type         text        NOT NULL CHECK (type IN ('DI', 'AJ')),
  origin       text        NOT NULL CHECK (origin IN ('MANUAL', 'REVERSAL')),
  entry_date   date        NOT NULL,
  period_id    uuid        NOT NULL,
  concept      text        CHECK (length(concept) BETWEEN 1 AND 200),
  status       text        NOT NULL CHECK (status IN ('POSTED', 'VOIDED')),
  currency     text        NOT NULL CHECK (currency = 'GTQ'),
  total        bigint      NOT NULL CHECK (total > 0 AND total <= 500000000000000),
  line_count   integer     NOT NULL CHECK (line_count BETWEEN 2 AND 500),
  reference    text        CHECK (length(reference) <= 30),
  reversal_of  uuid,
  reversed_by  uuid,
  void_reason  text        CHECK (length(void_reason) BETWEEN 1 AND 500),
  created_at   timestamptz NOT NULL,
  created_by   uuid        NOT NULL,
  updated_at   timestamptz NOT NULL,
  updated_by   uuid        NOT NULL,
  version      bigint      NOT NULL DEFAULT 1,
  -- The number says what the entry is: TIPO-YYYY-NNNNNN with the type and the year of the date (BR-NUM-001).
  CONSTRAINT journal_entry_number_ck CHECK (number LIKE type || '-' || extract(year FROM entry_date)::int::text || '-%'),
  -- Serves the lookup by number and the register sorted by number.
  CONSTRAINT journal_entry_tenant_number_uq UNIQUE (tenant_id, number),
  CONSTRAINT journal_entry_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT journal_entry_period_fk FOREIGN KEY (tenant_id, period_id) REFERENCES accounting_period (tenant_id, id),
  CONSTRAINT journal_entry_reversal_of_fk FOREIGN KEY (tenant_id, reversal_of) REFERENCES journal_entry (tenant_id, id),
  CONSTRAINT journal_entry_reversed_by_fk FOREIGN KEY (tenant_id, reversed_by) REFERENCES journal_entry (tenant_id, id),
  -- A reversal says what it reverses, by id and by number, and is of type AJ; nothing else carries either.
  CONSTRAINT journal_entry_reversal_ck CHECK (
    (origin = 'REVERSAL' AND type = 'AJ' AND reversal_of IS NOT NULL AND reference IS NOT NULL AND reversal_of <> id)
    OR (origin <> 'REVERSAL' AND reversal_of IS NULL AND reference IS NULL)
  ),
  -- A voided entry says why and by which reversal; a posted one says neither.
  CONSTRAINT journal_entry_void_ck CHECK (
    (status = 'POSTED' AND void_reason IS NULL AND reversed_by IS NULL)
    OR (status = 'VOIDED' AND void_reason IS NOT NULL AND reversed_by IS NOT NULL)
  )
);

-- Serves the register's default sort and its date range (UC-JRN-002): newest first, number as the tie-break.
CREATE INDEX journal_entry_register_idx ON journal_entry (tenant_id, entry_date DESC, number DESC);
-- Foreign-key indexes.
CREATE INDEX journal_entry_period_idx ON journal_entry (tenant_id, period_id);
CREATE INDEX journal_entry_reversed_by_idx ON journal_entry (tenant_id, reversed_by) WHERE reversed_by IS NOT NULL;
-- An entry is reversed once, even when two voids race (UC-JRN-004, E4). It also serves the reversal_of foreign key.
CREATE UNIQUE INDEX journal_entry_one_reversal_uq ON journal_entry (tenant_id, reversal_of) WHERE reversal_of IS NOT NULL;

CREATE TABLE journal_entry_line (
  id           uuid    PRIMARY KEY DEFAULT uuidv7(),
  tenant_id    uuid    NOT NULL REFERENCES tenant (id),
  entry_id     uuid    NOT NULL,
  line_no      integer NOT NULL CHECK (line_no BETWEEN 1 AND 500),
  account_id   uuid    NOT NULL,
  description  text    CHECK (length(description) BETWEEN 1 AND 200),
  debit        bigint  NOT NULL CHECK (debit BETWEEN 0 AND 1000000000000),
  credit       bigint  NOT NULL CHECK (credit BETWEEN 0 AND 1000000000000),
  -- One side, and an amount: BR-JRN-002.
  CONSTRAINT journal_entry_line_side_ck CHECK ((debit > 0 AND credit = 0) OR (debit = 0 AND credit > 0)),
  -- Serves the lines of one entry in order (UC-JRN-003) and the entry foreign key.
  CONSTRAINT journal_entry_line_entry_uq UNIQUE (tenant_id, entry_id, line_no),
  CONSTRAINT journal_entry_line_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id),
  CONSTRAINT journal_entry_line_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id)
);

-- Serves the register's filter by account (UC-JRN-002) and the account foreign key.
CREATE INDEX journal_entry_line_account_idx ON journal_entry_line (tenant_id, account_id, entry_id);

ALTER TABLE journal_entry ENABLE ROW LEVEL SECURITY;
ALTER TABLE journal_entry FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE journal_entry_line FORCE ROW LEVEL SECURITY;

CREATE POLICY journal_entry_isolation ON journal_entry
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());
CREATE POLICY journal_entry_line_isolation ON journal_entry_line
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT, INSERT ON journal_entry TO bba_app;
GRANT UPDATE (status, void_reason, reversed_by, updated_at, updated_by, version) ON journal_entry TO bba_app;
GRANT SELECT, INSERT ON journal_entry_line TO bba_app;

-- ---- guards ----------------------------------------------------------------------------------------------------

-- Lines are append-only; an entry is never deleted or truncated (the application role has neither privilege; this holds for the
-- owner role too, short of disabling the trigger).
CREATE FUNCTION journal_refuse_change() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION '%: a posted record is never % (BR-JRN-005)', TG_TABLE_NAME, lower(TG_OP);
END
$$;

CREATE TRIGGER journal_entry_line_append_only_tg
  BEFORE UPDATE OR DELETE ON journal_entry_line
  FOR EACH ROW EXECUTE FUNCTION journal_refuse_change();
CREATE TRIGGER journal_entry_no_delete_tg
  BEFORE DELETE ON journal_entry
  FOR EACH ROW EXECUTE FUNCTION journal_refuse_change();
CREATE TRIGGER journal_entry_no_truncate_tg
  BEFORE TRUNCATE ON journal_entry
  FOR EACH STATEMENT EXECUTE FUNCTION journal_refuse_change();
CREATE TRIGGER journal_entry_line_no_truncate_tg
  BEFORE TRUNCATE ON journal_entry_line
  FOR EACH STATEMENT EXECUTE FUNCTION journal_refuse_change();

-- An entry changes in one way: POSTED to VOIDED, one version up, everything that identifies it unchanged.
CREATE FUNCTION journal_entry_void_only() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
BEGIN
  IF OLD.status <> 'POSTED' OR NEW.status <> 'VOIDED' THEN
    RAISE EXCEPTION 'journal_entry: the only change is POSTED to VOIDED (BR-JRN-005)';
  END IF;
  IF (NEW.id, NEW.tenant_id, NEW.number, NEW.type, NEW.origin, NEW.entry_date, NEW.period_id, NEW.concept, NEW.currency,
      NEW.total, NEW.line_count, NEW.reference, NEW.reversal_of, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.number, OLD.type, OLD.origin, OLD.entry_date, OLD.period_id, OLD.concept, OLD.currency,
      OLD.total, OLD.line_count, OLD.reference, OLD.reversal_of, OLD.created_at, OLD.created_by) THEN
    RAISE EXCEPTION 'journal_entry: a void changes only status, reason, reversal, version and update trace';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'journal_entry: version goes up by one';
  END IF;
  IF OLD.origin = 'REVERSAL' THEN
    RAISE EXCEPTION 'journal_entry: a reversal cannot be voided (BR-JRN-008)';
  END IF;
  -- The reversal is already there and is this entry's mirror: same date, period and total, same accounts in the same
  -- order with debit and credit swapped (BR-JRN-005). It was inserted earlier in the same transaction.
  SELECT origin, reversal_of, entry_date, period_id, total, line_count INTO r
  FROM public.journal_entry WHERE id = NEW.reversed_by AND tenant_id = OLD.tenant_id;
  IF NOT FOUND OR r.origin <> 'REVERSAL' OR r.reversal_of <> OLD.id OR r.entry_date <> OLD.entry_date
     OR r.period_id <> OLD.period_id OR r.total <> OLD.total OR r.line_count <> OLD.line_count THEN
    RAISE EXCEPTION 'journal_entry: the reversal named by a void must be this entry''s reversal (BR-JRN-005)';
  END IF;
  IF EXISTS (
       (SELECT line_no, account_id, debit, credit FROM public.journal_entry_line WHERE entry_id = OLD.id
        EXCEPT SELECT line_no, account_id, credit, debit FROM public.journal_entry_line WHERE entry_id = NEW.reversed_by)
     ) OR EXISTS (
       (SELECT line_no, account_id, credit, debit FROM public.journal_entry_line WHERE entry_id = NEW.reversed_by
        EXCEPT SELECT line_no, account_id, debit, credit FROM public.journal_entry_line WHERE entry_id = OLD.id)
     ) THEN
    RAISE EXCEPTION 'journal_entry: the reversal''s lines must mirror the entry''s (BR-JRN-005)';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER journal_entry_void_only_tg
  BEFORE UPDATE ON journal_entry
  FOR EACH ROW EXECUTE FUNCTION journal_entry_void_only();

-- An entry is born POSTED at version 1, into an existing, open period that contains its date (BR-JRN-004, BR-PER-004);
-- a reversal reverses a posted entry that is not a reversal, with the same date, period and total (BR-JRN-005,
-- BR-JRN-008). FOR SHARE on the period is what the application's own posting does too: a close takes the row
-- exclusively and waits for us.
CREATE FUNCTION journal_entry_insert_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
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
  IF NEW.origin = 'REVERSAL' THEN
    SELECT number, status, origin, entry_date, period_id, total INTO o
    FROM public.journal_entry WHERE id = NEW.reversal_of AND tenant_id = NEW.tenant_id;
    IF NOT FOUND OR o.status <> 'POSTED' OR o.origin = 'REVERSAL' OR o.number <> NEW.reference
       OR o.entry_date <> NEW.entry_date OR o.period_id <> NEW.period_id OR o.total <> NEW.total THEN
      RAISE EXCEPTION 'journal_entry: a reversal reverses one posted entry that is not a reversal, with its date, period and total';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER journal_entry_insert_guard_tg
  BEFORE INSERT ON journal_entry
  FOR EACH ROW EXECUTE FUNCTION journal_entry_insert_guard();

-- At commit, every entry touched in the transaction is complete and balanced (BR-JRN-001, BR-JRN-002): at least two
-- lines numbered 1 to n, debits equal credits, both equal to the stored total, the count equal to the stored line
-- count; and a reversal comes with the void of its original. It runs for the entry insert and for every line insert
-- (so a line appended later is caught). It keeps no state between runs, so nothing a session sets can skip it; the
-- price is that a 500-line entry is read 500 times at commit: measured with `JournalPostRaceApiTest` on 2026-11-17, a
-- 500-line entry posts in about 80 ms and is voided in about 70 ms, with the counter row held throughout (lock timeout 5 s).
CREATE FUNCTION journal_entry_complete() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  -- The same function serves both tables, and PL/pgSQL refuses a field the row does not have: read it through jsonb.
  v_entry uuid := (CASE TG_TABLE_NAME WHEN 'journal_entry' THEN to_jsonb(NEW) ->> 'id' ELSE to_jsonb(NEW) ->> 'entry_id' END)::uuid;
  e record;
  s record;
BEGIN
  SELECT total, line_count, origin, reversal_of INTO e FROM public.journal_entry WHERE id = v_entry;
  SELECT count(*) AS n, coalesce(sum(debit), 0) AS debits, coalesce(sum(credit), 0) AS credits,
         coalesce(min(line_no), 0) AS first_no, coalesce(max(line_no), 0) AS last_no
    INTO s FROM public.journal_entry_line WHERE entry_id = v_entry;
  IF e.total IS NULL OR s.n < 2 OR s.n <> e.line_count OR s.first_no <> 1 OR s.last_no <> s.n
     OR s.debits <> s.credits OR s.debits <> e.total THEN
    RAISE EXCEPTION 'journal_entry %: its lines do not match its total and line count, or do not balance (BR-JRN-001)', v_entry;
  END IF;
  IF e.origin = 'REVERSAL' AND NOT EXISTS (
       SELECT 1 FROM public.journal_entry WHERE id = e.reversal_of AND status = 'VOIDED' AND reversed_by = v_entry) THEN
    RAISE EXCEPTION 'journal_entry %: a reversal exists only together with the void of its original (BR-JRN-005)', v_entry;
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_complete_tg
  AFTER INSERT ON journal_entry
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION journal_entry_complete();
CREATE CONSTRAINT TRIGGER journal_entry_line_complete_tg
  AFTER INSERT ON journal_entry_line
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION journal_entry_complete();

-- Plans (db/CLAUDE.md, "Indexes"): EXPLAIN (ANALYZE, BUFFERS) as bba_app with the tenant bound, 2026-11-17, from
-- `JournalIndexPlanTest` (backend/modules/ledger): one busy tenant with a year of 120 000 entries and 240 000 lines,
-- next to 20 small tenants; PostgreSQL 18. The test asserts the indexes below, so a change that stops one of them
-- serving its query fails there.
--
--   Register, default sort, first page (`WHERE tenant_id = $1 AND entry_date BETWEEN ... ORDER BY entry_date DESC,
--   number DESC, id DESC LIMIT 51`): Limit -> Incremental Sort (Presorted Key: entry_date, number) -> Index Scan
--   using journal_entry_register_idx. 52 rows read for 51 returned, 64 buffers, 0.26 ms. One month: the same plan, 0.16 ms.
--   Register by number: Index Scan using journal_entry_tenant_number_uq, 52 rows read, 0.05 ms.
--   Lookup by number: Index Scan using journal_entry_tenant_number_uq, 0.03 ms.
--   Lines of one entry: Index Scan using journal_entry_line_entry_uq, 0.06 ms.
--   Period of a date: Index Scan using accounting_period_tenant_month_uq, 0.02 ms.
--
--   Register filtered by one account (the heavy case): Nested Loop Semi Join, driven by journal_entry_register_idx in
--   date order, probing journal_entry_line_account_idx (an Index Only Scan, one search per entry). The account of the
--   test is on about 0.4% of the entries, so the page needed about 69 000 entries read: 42 ms, 277 000 buffers, with two
--   parallel workers. A busier account finds its 51 entries sooner; a rarer one is driven from the line index instead.
--   The index has no entry date, so the worst case is a mid-frequency account over a whole year. 42 ms is inside the
--   60 ms budget, so no column is copied onto the lines (they would need the date of an entry that never changes, which
--   is possible, but a copy to keep right). Decide again with pg_stat_statements after the first production month, or when
--   a tenant posts more than about 500 000 entries a year.
--
--   Register text search (`q`, `lower(number) LIKE '%q%' OR lower(concept) LIKE '%q%'`): no index serves it, on purpose. It runs
--   inside the tenant and the date range (a year by default) and stops at the page, so it is bounded by one tenant's year;
--   no plan was measured. Revisit with pg_stat_statements, then a trigram index if it shows.
--
-- Indexes that serve no query of their own: journal_entry_period_idx, journal_entry_reversed_by_idx and
-- journal_entry_one_reversal_uq exist for their foreign keys and for the one-reversal rule (db/CLAUDE.md: every foreign
-- key has an index).
