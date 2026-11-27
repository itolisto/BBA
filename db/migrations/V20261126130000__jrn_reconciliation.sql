-- The ledger's part of the bank reconciliation (increment 10a, stage 1). Owning module: ledger. Implements: UseCase-TRE.md, "What
-- 10a asks of the ledger" (UC-TRE-011, UC-TRE-013, UC-TRE-019, UC-TRE-021, UC-TRE-022); BR-TRE-011 (a bank account's book items are
-- the journal lines on its ledger account whose entry is POSTED and not a reversal).
--
-- account_book_lines(p_account, p_through): the lines of one account dated up to p_through whose entry is POSTED and not of origin
-- REVERSAL (a voided entry and its reversal fall on the same date and cancel out, so both are left out), with what the books show
-- of each. The one way an upper module's SQL (treasury's reconciliation) reads the ledger's lines, so the ledger keeps owning the
-- SQL of its tables while treasury anti-joins its own bank_match_item in one query (Claude's choice for the user, UseCase-TRE.md).
--
-- Security invoker (no new definer): RLS applies as the calling role, and the function also names the bound tenant in its own
-- condition, so the planner uses journal_entry_line_account_book_idx (tenant_id, account_id, entry_date, posting_seq, line_no) and an
-- unbound call returns nothing. LANGUAGE sql, STABLE, one SELECT, no SET clause: the planner inlines it into the caller's query
-- (a SET clause, a search_path included, keeps a SQL function from being inlined, so it would materialise every line of the
-- account before the caller's anti-join and LIMIT). Without a search_path of its own, every name is schema-qualified.
--
-- The card settlement's document type and the CARD_FEES role come with stage 2 (UC-TRE-015..018), in a migration of their own.
--
-- Plan: recorded with treasury's migration (V20261126130100__tre_bank_statement), which is where the function is called.

CREATE FUNCTION account_book_lines(p_account uuid, p_through date)
RETURNS TABLE (
  entry_id      uuid,
  line_no       integer,
  account_id    uuid,
  entry_date    date,
  posting_seq   bigint,
  debit         bigint,
  credit        bigint,
  description   text,
  entry_number  text,
  entry_type    text,
  origin        text,
  document_type text,
  document_id   uuid,
  reference     text,
  concept       text
)
LANGUAGE sql
STABLE
AS $$
  SELECT l.entry_id, l.line_no, l.account_id, l.entry_date, l.posting_seq, l.debit, l.credit, l.description,
         e.number, e.type, e.origin, e.document_type, e.document_id, e.reference, e.concept
    FROM public.journal_entry_line l
    JOIN public.journal_entry e ON e.tenant_id = l.tenant_id AND e.id = l.entry_id
   WHERE l.tenant_id = public.app_current_tenant()
     AND l.account_id = p_account
     AND l.entry_date <= p_through
     AND e.status = 'POSTED'
     AND e.origin <> 'REVERSAL'
$$;

REVOKE ALL ON FUNCTION account_book_lines(uuid, date) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION account_book_lines(uuid, date) TO bba_app;

COMMENT ON FUNCTION account_book_lines(uuid, date) IS
  'The book items of an account up to a date: lines whose entry is POSTED and not a reversal (BR-TRE-011). Invoker, tenant-bound, inlined.';
