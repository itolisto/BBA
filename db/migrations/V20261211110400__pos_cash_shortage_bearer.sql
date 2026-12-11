-- Slice 15b stage 4 (2026-12-11; c-52 a provisional, c-94 b, c-43; D4 and D7, user 2026-12-10): who bears a cash session's
-- shortage, and the account each difference posts to. Owning module: sales (package sales.pos). Implements: UC-POS-005 (a shortage
-- within the limit is the company's; an overage credits CASH_OVERAGE), UC-POS-007 (a confirmed shortage names its bearer),
-- UC-POS-001 and UC-POS-002 (the bearer shown and filtered); BR-POS-013 (new), BR-POS-006 and BR-POS-007 as revised.
--
-- What the database keeps (TC-POS-005-18 and TC-POS-007-12 break each one as the owner):
-- - cash_session.shortage_bearer: CASHIER or COMPANY, set exactly when the session is CERRADA with a shortage
--   (cash_session_shortage_bearer_ck); a close within the limit writes COMPANY (D4: the guard), a review's confirmation either one
--   (D7: the reviewer's choice, BR-POS-013); frozen afterwards (among the guard's own and confirm columns, and CERRADA is final).
-- - cash_session_entry_agrees (replaced): line 2 of the close's entry is the account of the role the difference posts to:
--   CASH_SHORTAGE_RECEIVABLE for a shortage the cashier bears, CASH_DIFFERENCE for one the company bears, CASH_OVERAGE for an
--   overage. Only that role and CASH are read and required, so a close names no role it does not post to.
--
-- Existing rows. A session CERRADA with a shortage before this migration posted it to CASH_DIFFERENCE: it is the company's, so the
-- backfill writes COMPANY on each, which the new check needs and the replaced agreement reads (line 2 on CASH_DIFFERENCE). The one
-- UPDATE reaches every tenant: FORCE row level security is lifted on cash_session for it and restored, and the triggers that would
-- refuse or re-check the change are disabled by name for that statement and enabled again (db/CLAUDE.md, "Tenancy"):
-- cash_session_guard_tg (a CERRADA session is final) and cash_session_check_tg (deferred; at commit it would re-read the roles with
-- no tenant bound). The version is not raised: no person changed the session (the precedent of V20261209001600). Tested on a
-- scratch database migrated to the version before (TC-POS-005-19). A session CERRADA with an overage before this migration keeps
-- line 2 on CASH_DIFFERENCE, which the replaced agreement would refuse: nothing re-checks it, because a CERRADA session is never
-- updated (the guard admits no change from CERRADA) and its close entry never changes state (BR-POS-006, journal_entry_cash_session
-- refuses its void). A later backfill of cash_session that touches such a row disables cash_session_check_tg as this one does.
--
-- Replaced functions (CREATE OR REPLACE keeps their triggers and grants), each from its live text, the diff old to new:
--
-- cash_session_guard, from V20261211110000__pos_cash_terminal.sql (line 160), live until this migration:
--   own:     + 'shortage_bearer'
--   confirm: + 'shortage_bearer'
--   + after the limit's check (BR-POS-007): IF NEW.status = 'CERRADA' AND NEW.difference < 0 AND NEW.shortage_bearer IS DISTINCT
--     FROM 'COMPANY' THEN RAISE ... (BR-POS-013, D4)
--
-- cash_session_entry_agrees, from V20261209000700__jrn_posting_date.sql (line 463), live until this migration (13b's document_date
-- kept):
--   - diff uuid;                                + line_role text; line uuid;
--   - the CASH_DIFFERENCE role read alone       + line_role by sign and bearer (CASH_SHORTAGE_RECEIVABLE, CASH_DIFFERENCE,
--                                                 CASH_OVERAGE), that role's account read
--   - IF cash IS NULL OR diff IS NULL OR cash = diff   + IF cash IS NULL OR line IS NULL OR cash = line (the message names the role)
--   - (l.line_no = 2 AND l.account_id = diff ...)      + (l.line_no = 2 AND l.account_id = line ...)
--   - its last message names "the cash-difference account"  + "the account of its difference's role" and BR-POS-013
--
-- Grants: UPDATE (shortage_bearer) to the application, which writes it at the close and at the confirmation. No trigger on another
-- module's table; no new definer function; no index (the sessions list's filter on the bearer reads the rows its other conditions
-- select: a company holds a few sessions a day; stage 5's partial index on the cashier's borne shortages serves CASHIER).

-- 1 ---------------------------------------------------------------------------------------------------------------------------
ALTER TABLE cash_session ADD COLUMN shortage_bearer text
  CONSTRAINT cash_session_shortage_bearer_value_ck CHECK (shortage_bearer IN ('CASHIER', 'COMPANY'));

ALTER TABLE cash_session NO FORCE ROW LEVEL SECURITY;
ALTER TABLE cash_session DISABLE TRIGGER cash_session_guard_tg;
ALTER TABLE cash_session DISABLE TRIGGER cash_session_check_tg;
UPDATE cash_session SET shortage_bearer = 'COMPANY' WHERE status = 'CERRADA' AND difference < 0;
ALTER TABLE cash_session ENABLE TRIGGER cash_session_check_tg;
ALTER TABLE cash_session ENABLE TRIGGER cash_session_guard_tg;
ALTER TABLE cash_session FORCE ROW LEVEL SECURITY;

-- BR-POS-013: the bearer exactly when a CERRADA session has a shortage (none while ABIERTA or EN_REVISION, none on an overage or a
-- balanced close).
ALTER TABLE cash_session ADD CONSTRAINT cash_session_shortage_bearer_ck
  CHECK ((shortage_bearer IS NOT NULL) = (status = 'CERRADA' AND coalesce(difference, 0) < 0)) NOT VALID;
ALTER TABLE cash_session VALIDATE CONSTRAINT cash_session_shortage_bearer_ck;

-- 2 ---------------------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION cash_session_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[] := ARRAY['status', 'cash_sales', 'cash_receipts', 'card_sales', 'deposits', 'expected_cash', 'counted_cash',
                      'difference', 'close_notes', 'closed_at', 'closed_by', 'close_date', 'close_cost_center_id',
                      'close_business_line_id', 'close_project_id', 'close_entry_id', 'updated_at', 'updated_by', 'version',
                      'reviewed_by', 'reviewed_at', 'review_reason', 'shortage_bearer'];
  -- BR-POS-007: what a review's confirmation sets; everything else the count froze stays.
  confirm text[] := ARRAY['status', 'close_entry_id', 'reviewed_by', 'reviewed_at', 'review_reason', 'updated_at', 'updated_by',
                          'version', 'shortage_bearer'];
  t   record;
  lim bigint;
  term record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ABIERTA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_session %: a session is inserted ABIERTA at version 1 (BR-POS-001)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-POS-010 (slice 15b): a new session names an active terminal of its own branch, shared until the commit so that a
    -- deactivation waits for the opening and then sees the session.
    IF NEW.terminal_id IS NULL THEN
      RAISE EXCEPTION 'cash_session %: a session is opened on a terminal (BR-POS-010)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT branch_id, status INTO term FROM public.cash_terminal
     WHERE tenant_id = NEW.tenant_id AND id = NEW.terminal_id FOR SHARE;
    IF NOT FOUND OR term.status <> 'ACTIVA' OR term.branch_id <> NEW.branch_id THEN
      RAISE EXCEPTION 'cash_session %: its terminal is an active terminal of its branch (BR-POS-010)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- BR-POS-001, BR-POS-007: a close (to CERRADA within the limit, to EN_REVISION above it), a review's confirmation
  -- (EN_REVISION to CERRADA) or its rejection (EN_REVISION to ABIERTA, the count discarded by the table's checks).
  IF NOT ((OLD.status = 'ABIERTA' AND NEW.status IN ('CERRADA', 'EN_REVISION'))
          OR (OLD.status = 'EN_REVISION' AND NEW.status IN ('CERRADA', 'ABIERTA'))) THEN
    RAISE EXCEPTION 'cash_session %: % to % is not a change of BR-POS-001', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'EN_REVISION' AND NEW.status = 'CERRADA'
     AND ((to_jsonb(NEW) - confirm) IS DISTINCT FROM (to_jsonb(OLD) - confirm) OR NEW.reviewed_by IS NULL) THEN
    RAISE EXCEPTION 'cash_session %: a review''s confirmation sets only its entry and its review, keeping the count (BR-POS-007)',
      OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'cash_session %: a close changes only its own columns (BR-POS-006)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'cash_session %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- A review (BR-POS-007) changes no figure: the count froze them when the session left ABIERTA. Who reviews, confirming or
  -- rejecting, is neither its cashier nor who counted it, and a confirmation names that person as its reviewer.
  IF OLD.status = 'EN_REVISION' THEN
    IF NEW.updated_by IS NULL OR NEW.updated_by = OLD.cashier_id OR NEW.updated_by = OLD.closed_by
       OR (NEW.status = 'CERRADA' AND NEW.updated_by IS DISTINCT FROM NEW.reviewed_by) THEN
      RAISE EXCEPTION 'cash_session %: its cashier or who counted it does not review it (BR-POS-007)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- BR-POS-007: a close is not a review.
  IF NEW.reviewed_by IS NOT NULL THEN
    RAISE EXCEPTION 'cash_session %: a close carries no review (BR-POS-007)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-008: who counts is the cashier, unless the cashier is no longer an active user holding cash.operate; and who counts
  -- is who writes the close.
  IF NEW.closed_by IS DISTINCT FROM NEW.updated_by THEN
    RAISE EXCEPTION 'cash_session %: the close is written by who counted it (BR-POS-008)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.closed_by IS DISTINCT FROM OLD.cashier_id AND public.cash_session_cashier_operates(OLD.tenant_id, OLD.cashier_id) THEN
    RAISE EXCEPTION 'cash_session %: only its cashier closes it while the cashier can (BR-POS-008)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-007: within the company's limit (10000 cents without a row) the close ends it; above it the close waits for review.
  -- The setting's row is shared, so a change of the limit waits for the close, which read the same value; a company's first
  -- setting committed between the application's read (no row: the default) and this one is refused here, failing closed (db-reviewer
  -- 2026-11-26, I2: rare, the close is sent again).
  SELECT difference_limit INTO lim FROM public.cash_setting WHERE tenant_id = OLD.tenant_id FOR SHARE;
  lim := coalesce(lim, 10000);
  IF (NEW.status = 'CERRADA') IS DISTINCT FROM (abs(NEW.difference) <= lim) THEN
    RAISE EXCEPTION 'cash_session %: a difference of % against a limit of % closes as % (BR-POS-007)', OLD.number,
      NEW.difference, lim, CASE WHEN abs(NEW.difference) <= lim THEN 'CERRADA' ELSE 'EN_REVISION' END
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-013 (D4, slice 15b): a shortage that posts at the close, within the limit, is the company's; only a reviewer puts one on
  -- the cashier.
  IF NEW.status = 'CERRADA' AND NEW.difference < 0 AND NEW.shortage_bearer IS DISTINCT FROM 'COMPANY' THEN
    RAISE EXCEPTION 'cash_session %: a shortage closed within the limit is borne by the company (BR-POS-013)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- The UPDATE holds the session's row, which every writer of a counted document holds FOR SHARE: the sums are read after it.
  SELECT * INTO t FROM public.cash_session_totals(OLD.tenant_id, OLD.id);
  IF NEW.cash_sales IS DISTINCT FROM t.cash_sales OR NEW.cash_receipts IS DISTINCT FROM t.cash_receipts
     OR NEW.card_sales IS DISTINCT FROM t.card_sales OR NEW.deposits IS DISTINCT FROM t.deposits THEN
    RAISE EXCEPTION 'cash_session %: the close freezes the totals of its live documents (cash %, receipts %, card %, deposits %) (BR-POS-006)',
      OLD.number, t.cash_sales, t.cash_receipts, t.card_sales, t.deposits USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-006, BR-SAL-011: no close while a counted sale is still pending certification or cancellation (UC-POS-005 E5).
  IF t.pending > 0 THEN
    RAISE EXCEPTION 'cash_session %: % counted sale(s) still pending certification or cancellation (BR-POS-006)', OLD.number, t.pending
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 3 ---------------------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.cash_session_entry_agrees(p_tenant uuid, p_session uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  s          record;
  amount     bigint;
  cash       uuid;
  line_role  text;
  line       uuid;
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
  -- BR-POS-013: the role of line 2 by the difference's sign and, for a shortage, its bearer.
  line_role := CASE WHEN s.difference > 0 THEN 'CASH_OVERAGE'
                    WHEN s.shortage_bearer = 'CASHIER' THEN 'CASH_SHORTAGE_RECEIVABLE'
                    ELSE 'CASH_DIFFERENCE' END;
  SELECT account_id INTO cash FROM public.system_account WHERE tenant_id = s.tenant_id AND role = 'CASH';
  SELECT account_id INTO line FROM public.system_account WHERE tenant_id = s.tenant_id AND role = line_role;
  -- An unnamed role would make the line comparisons below NULL, and so vacuous; two roles on one account would post nothing.
  IF cash IS NULL OR line IS NULL OR cash = line THEN
    RAISE EXCEPTION 'cash_session %: its close entry needs the CASH and % roles on two different accounts (BR-POS-006, BR-POS-013, BR-COA-007)',
      s.number, line_role USING ERRCODE = 'check_violation';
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
                 OR (l.line_no = 2 AND l.account_id = line
                     AND (CASE WHEN s.difference < 0 THEN l.debit ELSE l.credit END) = amount
                     AND (CASE WHEN s.difference < 0 THEN l.credit ELSE l.debit END) = 0)))) THEN
    RAISE EXCEPTION 'cash_session %: its close entry moves the cash account on line 1 and the % account on line 2, with the session''s branch and the close''s dimensions (BR-POS-006, BR-POS-013)',
      s.number, line_role USING ERRCODE = 'check_violation';
  END IF;
END
$function$;

-- 4 ---------------------------------------------------------------------------------------------------------------------------
GRANT UPDATE (shortage_bearer) ON cash_session TO bba_app;
