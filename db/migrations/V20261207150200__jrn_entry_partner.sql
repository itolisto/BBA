-- One partner per manual entry (BR-JRN-017, Draft; slice 12e, user 2026-12-07: c-17 a, c-68 a, c-69 c, a-56 b) and a manual entry's
-- reversal on a later date (BR-JRN-005 and BR-JRN-008 as revised, D6; ADR-0021). Owning module: ledger (ledger.jrn). Implements:
-- UC-JRN-001 (the partner), UC-JRN-002 (the filter by partner), UC-JRN-003 (shown), UC-JRN-004 (the reversal's date and partner).
--
-- 1. `journal_entry.partner_kind` (`CUSTOMER`, `SUPPLIER`; `EMPLOYEE` with 14b) and `partner_id`: both null or both set, and set
--    only on a MANUAL entry or its REVERSAL (`journal_entry_partner_ck`). No foreign key: the partner tables belong to `partners`,
--    above `ledger`, and a customer or supplier is never deleted (no DELETE grant); the application checks the partner under its
--    lock (`ledger.api.PartnerDirectory`, implemented by `partners`, `FOR SHARE` until the commit). The partner informs and filters
--    only: no balance reads it (c-69 c).
-- 2. The same two columns on `journal_entry_line`, copied from the entry by `journal_entry_line_copy_entry` (replaced, its fourth
--    definition after V20261120110000__jrn_posting_order, the text live until now; the only change: the two columns read and
--    assigned), whatever the caller sent, as the date, period, number and posting order are.
-- 3. `journal_entry_insert_guard`, replaced (its second definition, after V20261117110300__jrn_journal_entry, the text live until
--    now). Only the reversal's test changes: its total and partner equal its original's always; its date and period equal the
--    original's unless the original's origin is MANUAL, whose reversal is dated on or after the original's date, in the period of its
--    own date (the guard's general tests above already hold every entry to an open period that contains its date):
--      -  SELECT number, status, origin, entry_date, period_id, total INTO o
--      +  SELECT number, status, origin, entry_date, period_id, total, partner_kind, partner_id INTO o
--      -     OR o.entry_date <> NEW.entry_date OR o.period_id <> NEW.period_id OR o.total <> NEW.total THEN
--      +     OR o.total <> NEW.total OR (o.partner_kind, o.partner_id) IS DISTINCT FROM (NEW.partner_kind, NEW.partner_id)
--      +     OR (o.origin = 'MANUAL' AND NEW.entry_date < o.entry_date)
--      +     OR (o.origin <> 'MANUAL' AND (o.entry_date <> NEW.entry_date OR o.period_id <> NEW.period_id)) THEN
--    A document's entry (every other origin) keeps the original's date and period (ADR-0016; 13b revises it with its own ADR).
-- 4. `journal_entry_void_only`, replaced (its seventh definition, after V20261125140000__jrn_manual_void_by_author, the text live
--    until now). Two changes: the partner columns join those a void cannot touch; and the reversal the void names is held to the
--    date rule of 3, with the original's partner:
--      -  NEW.document_type, NEW.document_id, NEW.document_purpose)       (and the OLD row the same)
--      +  NEW.document_type, NEW.document_id, NEW.document_purpose, NEW.partner_kind, NEW.partner_id)
--      -  SELECT origin, reversal_of, entry_date, period_id, total, line_count INTO r
--      +  SELECT origin, reversal_of, entry_date, period_id, total, line_count, partner_kind, partner_id INTO r
--      -  IF NOT FOUND OR r.origin <> 'REVERSAL' OR r.reversal_of <> OLD.id OR r.entry_date <> OLD.entry_date
--      -     OR r.period_id <> OLD.period_id OR r.total <> OLD.total OR r.line_count <> OLD.line_count THEN
--      +  IF NOT FOUND OR r.origin <> 'REVERSAL' OR r.reversal_of <> OLD.id OR r.total <> OLD.total
--      +     OR r.line_count <> OLD.line_count OR (r.partner_kind, r.partner_id) IS DISTINCT FROM (OLD.partner_kind, OLD.partner_id)
--      +     OR (OLD.origin = 'MANUAL' AND r.entry_date < OLD.entry_date)
--      +     OR (OLD.origin <> 'MANUAL' AND (r.entry_date <> OLD.entry_date OR r.period_id <> OLD.period_id)) THEN
--    Every other test is unchanged, BR-APR-007's included. The mirrored lines carry their entry's partner (2), so the comparison of
--    the lines is unchanged.
-- 5. `journal_entry_line_account_guard`, replaced (its seventh definition, after V20261127140200__jrn_receipt_return_line_exemption,
--    the text live until now). Add-only: its three blocks are copied byte for byte, and with them the exemptions of BR-JRN-015 and
--    BR-JRN-016 (six predicates over the supplier payment's debit lines, the receipt's credit lines and the cheque return's debit
--    lines); a fourth block is added before `RETURN NULL`: a line of a MANUAL entry on an account with a partner kind (BR-COA-008)
--    carries a partner of that kind. Only MANUAL: a module's posting carries no partner (D2) and passes, on its receivable and
--    payable accounts too; a reversal copies its original's lines and partner, posted perhaps before the account was flagged. The
--    application checks the same first, under the shared lock it takes on the accounts (`JRN_PARTNER_REQUIRED`,
--    `JRN_PARTNER_KIND_MISMATCH`), so a change of an account's partner kind (UC-COA-004) waits for a posting in flight. The block
--    joins as the first block does, over the statement's inserted lines; the join drops every entry that is not MANUAL at once.
--    Like blocks 1 and 2 it reads `account` without a lock: a change of the kind by direct SQL racing a posting can pass both; the
--    application's path holds the accounts `FOR SHARE` (db-reviewer note, 2026-12-07). The kinds `CUSTOMER`, `SUPPLIER` are
--    listed here and in `account_partner_kind_ck` (V20261207150000); `EMPLOYEE` (14b) widens both together.
-- 6. `journal_entry_partner_idx (tenant_id, partner_id, entry_date DESC, number DESC) WHERE partner_id IS NOT NULL`: the register
--    filtered by partner (UC-JRN-002), in the register's own order; small, since only manual entries and their reversals carry a
--    partner. Its plan is measured by `JournalIndexPlanTest`. The lines' index the 12e list names for the general ledger by partner
--    (UC-FIN-003, `(tenant_id, partner_id, entry_date, posting_seq)`) comes with that read and is measured with it: no index before
--    its query (db/CLAUDE.md, "Indexes").
--
-- Columns added without a default: no rewrite. `bba_app` already inserts every column of both tables (table-level INSERT) and
-- updates only the columns of a void (column-level UPDATE), so the partner is written at the insert only. The functions keep their
-- triggers, owners and grants (CREATE OR REPLACE).

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry ADD COLUMN partner_kind text, ADD COLUMN partner_id uuid;
ALTER TABLE journal_entry ADD CONSTRAINT journal_entry_partner_ck CHECK (
  (partner_kind IS NULL AND partner_id IS NULL)
  OR (partner_kind IN ('CUSTOMER', 'SUPPLIER') AND partner_id IS NOT NULL AND origin IN ('MANUAL', 'REVERSAL'))
);

-- 2 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE journal_entry_line ADD COLUMN partner_kind text, ADD COLUMN partner_id uuid;

CREATE OR REPLACE FUNCTION journal_entry_line_copy_entry() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  e record;
BEGIN
  SELECT entry_date, period_id, number, posting_seq, partner_kind, partner_id INTO e
    FROM public.journal_entry WHERE tenant_id = NEW.tenant_id AND id = NEW.entry_id;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'journal_entry_line: its entry does not exist';
  END IF;
  NEW.entry_date := e.entry_date;
  NEW.period_id := e.period_id;
  NEW.entry_number := e.number;
  NEW.posting_seq := e.posting_seq;
  NEW.partner_kind := e.partner_kind;
  NEW.partner_id := e.partner_id;
  RETURN NEW;
END
$$;

-- 3 ---------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION journal_entry_insert_guard() RETURNS trigger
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
    SELECT number, status, origin, entry_date, period_id, total, partner_kind, partner_id INTO o
    FROM public.journal_entry WHERE id = NEW.reversal_of AND tenant_id = NEW.tenant_id;
    IF NOT FOUND OR o.status <> 'POSTED' OR o.origin = 'REVERSAL' OR o.number <> NEW.reference
       OR o.total <> NEW.total OR (o.partner_kind, o.partner_id) IS DISTINCT FROM (NEW.partner_kind, NEW.partner_id)
       OR (o.origin = 'MANUAL' AND NEW.entry_date < o.entry_date)
       OR (o.origin <> 'MANUAL' AND (o.entry_date <> NEW.entry_date OR o.period_id <> NEW.period_id)) THEN
      RAISE EXCEPTION 'journal_entry: a reversal reverses one posted entry that is not a reversal, with its total and partner, on its date and period (a manual entry: on its date or later) (BR-JRN-005, BR-JRN-008)';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- 4 ---------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION journal_entry_void_only() RETURNS trigger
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
      NEW.total, NEW.line_count, NEW.reference, NEW.reversal_of, NEW.created_at, NEW.created_by, NEW.posting_seq,
      NEW.document_type, NEW.document_id, NEW.document_purpose, NEW.partner_kind, NEW.partner_id)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.number, OLD.type, OLD.origin, OLD.entry_date, OLD.period_id, OLD.concept, OLD.currency,
      OLD.total, OLD.line_count, OLD.reference, OLD.reversal_of, OLD.created_at, OLD.created_by, OLD.posting_seq,
      OLD.document_type, OLD.document_id, OLD.document_purpose, OLD.partner_kind, OLD.partner_id) THEN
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
  -- insert guard); any other entry's reversal has its date and period. The partner is the original's either way (BR-JRN-017).
  SELECT origin, reversal_of, entry_date, period_id, total, line_count, partner_kind, partner_id INTO r
  FROM public.journal_entry WHERE id = NEW.reversed_by AND tenant_id = OLD.tenant_id;
  IF NOT FOUND OR r.origin <> 'REVERSAL' OR r.reversal_of <> OLD.id OR r.total <> OLD.total
     OR r.line_count <> OLD.line_count OR (r.partner_kind, r.partner_id) IS DISTINCT FROM (OLD.partner_kind, OLD.partner_id)
     OR (OLD.origin = 'MANUAL' AND r.entry_date < OLD.entry_date)
     OR (OLD.origin <> 'MANUAL' AND (r.entry_date <> OLD.entry_date OR r.period_id <> OLD.period_id)) THEN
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
$$;

-- 5 ---------------------------------------------------------------------------------------------------------------
-- The definition of V20261127140200 with BR-JRN-017's block added after its three blocks; nothing else changes.
CREATE OR REPLACE FUNCTION journal_entry_line_account_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE a.role <> 'POSTING'
       OR (a.status <> 'ACTIVE'
           AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                    OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)))
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual entry uses active posting accounts (BR-JRN-003, BR-JRN-011, BR-JRN-015)';
  END IF;
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE ((a.require_cost_center AND n.cost_center_id IS NULL)
           OR (a.require_business_line AND n.business_line_id IS NULL)
           OR (a.require_project AND n.project_id IS NULL))
      AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
               OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
               OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0))
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line carries the dimensions its account requires (BR-JRN-013, BR-JRN-015)';
  END IF;
  -- Each kind: the distinct values of the checked lines that are not copied, locked shared in id order, then read. The locking
  -- select is aggregated over, never filtered from outside (db-reviewer, 2026-11-20). A statement inserts the lines of one tenant.
  IF coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.branch v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.branch_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.branch_id IS NOT NULL
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.cost_center v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.cost_center_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.cost_center_id IS NOT NULL
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.business_line v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.business_line_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.business_line_id IS NOT NULL
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false)
     OR coalesce((
    SELECT bool_or(NOT locked.active) FROM (
      SELECT v.active FROM public.project v
      WHERE (v.tenant_id, v.id) IN (
        SELECT n.tenant_id, n.project_id FROM new_lines n
        JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin <> 'REVERSAL'
        WHERE n.project_id IS NOT NULL
          AND NOT ((e.origin = 'PURCHASING' AND e.type = 'EG' AND e.document_type = 'SUPPLIER_PAYMENT' AND n.debit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'IN' AND e.document_type = 'RECEIPT' AND n.credit > 0)
                   OR (e.origin = 'SALES' AND e.type = 'EG' AND e.document_type = 'RECEIPT_RETURN' AND n.debit > 0)))
      ORDER BY v.id FOR SHARE
    ) locked), false) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line carries active dimension values only (BR-JRN-013, BR-JRN-015)';
  END IF;
  -- BR-JRN-017 (slice 12e): a line of a MANUAL entry on an account with a partner kind (BR-COA-008) carries a partner of that kind,
  -- copied from its entry by journal_entry_line_copy_entry. Its own block, for MANUAL entries only: a module's posting carries no
  -- partner (D2), and a reversal copies its original's whatever the account says now.
  IF EXISTS (
    SELECT 1 FROM new_lines n
    JOIN public.journal_entry e ON e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin = 'MANUAL'
    JOIN public.account a ON a.tenant_id = n.tenant_id AND a.id = n.account_id
    WHERE a.partner_kind IS NOT NULL AND n.partner_kind IS DISTINCT FROM a.partner_kind
  ) THEN
    RAISE EXCEPTION 'journal_entry_line: a manual line on an account with a partner kind names a partner of that kind (BR-JRN-017)';
  END IF;
  RETURN NULL;
END
$$;

-- 6 ---------------------------------------------------------------------------------------------------------------
CREATE INDEX journal_entry_partner_idx ON journal_entry (tenant_id, partner_id, entry_date DESC, number DESC)
  WHERE partner_id IS NOT NULL;
