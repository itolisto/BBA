-- Slice 12e stage 1b: the bank reconciliation with a manual entry's reversal dated after it (ADR-0021; user decision 2026-12-07,
-- conflict #13, option (a); BR-TRE-011 and BR-TRE-013 as revised; UC-TRE-011, UC-TRE-013, UC-JRN-004). The ledger's account_book_lines now answers a voided entry whose
-- reversal is dated after it, and that reversal, as book items (V20261207150300__jrn_later_reversal_book_lines). Three treasury
-- functions follow, each replaced by CREATE OR REPLACE from its only definition (V20261126130100__tre_bank_statement), its trigger
-- and grants kept; every other line is unchanged.
--
-- 1. bank_match_check (deferred, per match), the items' test. A reversal's line is an item when its original is dated before it
--    (it was refused always). When the match is made, a voided entry's line is an item when its reversal is dated after it and
--    either after the statement's month end (the match of a month before the reversal stays valid) or the same match holds a line
--    of that reversal (the entry and its own reversal matched together); otherwise refused as before:
--
--   -                            OR i.entry_date <> jl.entry_date OR jl.entry_date > s.month_end OR e.origin = 'REVERSAL'
--   -                            OR (TG_OP = 'INSERT' AND e.status <> 'POSTED')) AS wrong_items
--   +                            OR i.entry_date <> jl.entry_date OR jl.entry_date > s.month_end
--   +                            OR (e.origin = 'REVERSAL' AND NOT EXISTS (<its original dated before it>))
--   +                            OR (TG_OP = 'INSERT' AND e.status <> 'POSTED' AND NOT EXISTS (<its reversal dated after it, and
--   +                                  after the month end or with a line in this match>))) AS wrong_items
--
-- 2. bank_statement_close_verify (at a close), the matches' entries. A voided entry in a live match is accepted on the same terms
--    as in 1 (its reversal dated after it and after the statement's month end, or matched in the same match); otherwise the close is
--    refused as before (a reversal in the match's own month: the match is removed first, BR-TRE-013). Only the EXISTS and the
--    message change.
--
-- 3. journal_entry_reconciled_guard (BR-TRE-013), the void of an entry with a line in a live match of a CERRADO statement. Refused
--    as before, unless the reversal (NEW.reversed_by, inserted first in the void's transaction) is dated after that statement's
--    month end: the closed month keeps the entry as it matched it, and the reversal is a new book item of its own month. A void on
--    the entry's own date (every document's void, ADR-0016) is refused exactly as before. The application answers
--    TRE_ENTRY_RECONCILED first, through ledger.api.EntryVoidHolds, on the same terms.
--
-- The lookups are by primary key (journal_entry) and by bank_match_item_match_uq (tenant_id, match_id, entry_id, line_no), made only for a voided entry
-- or a reversal. No new index, no grant, no trigger, no definer function.

-- 1 -----------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION bank_match_check() RETURNS trigger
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
                            OR i.entry_date <> jl.entry_date OR jl.entry_date > s.month_end
                            OR (e.origin = 'REVERSAL' AND NOT EXISTS (
                                  SELECT 1 FROM public.journal_entry o
                                   WHERE o.tenant_id = e.tenant_id AND o.id = e.reversal_of AND o.entry_date < e.entry_date))
                            OR (TG_OP = 'INSERT' AND e.status <> 'POSTED' AND NOT EXISTS (
                                  SELECT 1 FROM public.journal_entry r
                                   WHERE r.tenant_id = e.tenant_id AND r.id = e.reversed_by AND r.entry_date > e.entry_date
                                     AND (r.entry_date > s.month_end
                                          OR EXISTS (SELECT 1 FROM public.bank_match_item ri
                                                      WHERE ri.tenant_id = m.tenant_id AND ri.match_id = m.id
                                                        AND ri.entry_id = r.id))))) AS wrong_items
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

-- 2 -----------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION bank_statement_close_verify(p_tenant uuid, p_statement uuid) RETURNS void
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
       WHERE m.tenant_id = s.tenant_id AND m.statement_id = s.id AND m.status = 'ACTIVA' AND e.status <> 'POSTED'
         AND NOT EXISTS (
             SELECT 1 FROM public.journal_entry r
              WHERE r.tenant_id = e.tenant_id AND r.id = e.reversed_by AND r.entry_date > e.entry_date
                AND (r.entry_date > (make_date(s.year, s.month, 1) + interval '1 month' - interval '1 day')::date
                     OR EXISTS (SELECT 1 FROM public.bank_match_item ri
                                 WHERE ri.tenant_id = m.tenant_id AND ri.match_id = m.id AND ri.entry_id = r.id AND ri.active)))) THEN
    RAISE EXCEPTION 'bank_statement %: a match of a closed statement names posted entries only, or a voided one whose reversal is dated after the month or matched with it (BR-TRE-012, BR-TRE-013)', s.id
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

-- 3 -----------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION journal_entry_reconciled_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF EXISTS (
      SELECT 1 FROM public.bank_match_item i
        JOIN public.bank_match m ON m.tenant_id = i.tenant_id AND m.id = i.match_id
        JOIN public.bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id
       WHERE i.tenant_id = NEW.tenant_id AND i.entry_id = NEW.id AND i.active AND s.status = 'CERRADO'
         AND NOT EXISTS (
             SELECT 1 FROM public.journal_entry r
              WHERE r.tenant_id = NEW.tenant_id AND r.id = NEW.reversed_by
                AND r.entry_date > (make_date(s.year, s.month, 1) + interval '1 month' - interval '1 day')::date)) THEN
    RAISE EXCEPTION 'journal_entry %: a line of it is matched in a closed bank reconciliation, reopened first (BR-TRE-013)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
