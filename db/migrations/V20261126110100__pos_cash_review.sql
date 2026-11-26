-- The fix round of increment 7d (2026-11-26; the security review and the parity check, the user's decisions): the review of a large
-- cash difference, an orphaned session's close, the float kept out of deposits, a pending cancellation holding the close, and a
-- cash sale's debit. Owning module: sales (package sales.pos). Implements: UC-POS-005 (A5, A6), UC-POS-007 (review a close),
-- UC-POS-008 and UC-POS-009 (the company's cash-difference limit), UC-POS-004 (E3: the document cash); BR-POS-002 (M1 (a): the
-- float is not deposited), BR-POS-006 (L3: a pending cancellation holds the close), BR-POS-007 (M1 (b): a difference above the
-- limit waits for a second person's review), BR-POS-008 (a supervisor closes an orphaned session), BR-POS-004 (L6: a cash sale
-- debits the CASH role's account), BR-PER-005 (a session in review holds its period, through cash_session_review_idx).
--
-- What the database keeps (TC-POS-007-08, TC-POS-009-03, TC-POS-004-12, TC-POS-005-15, TC-POS-005-16 break each one as the owner):
-- - cash_setting: one row per company (cash_setting_tenant_key), a limit of 0 to 100 000 000 000 cents, inserted at version 1, the
--   version one higher on each change, its id, tenant and creation frozen, no delete. No row means 10000 cents (Q100.00), for every
--   company, also one created after the seeds: the guard below and the application read it with coalesce.
-- - cash_session: the status EN_REVISION; the close's columns set exactly when CERRADA or EN_REVISION; the entry exactly when
--   CERRADA with a difference; the review's three columns together, only when CERRADA, the reviewer neither the cashier nor who
--   counted (cash_session_reviewer_ck); cash_session_closed_by_ck dropped, its rule moved to the guard (BR-POS-008); the open index
--   widened to EN_REVISION.
-- - cash_session_guard (replaced): the changes ABIERTA to CERRADA or EN_REVISION (the limit decides which: |difference| <= limit
--   closes, above it waits; who counted is the cashier unless the cashier no longer operates), EN_REVISION to CERRADA (only the entry
--   and the review: the count stays as frozen) and EN_REVISION to ABIERTA (the checks discard the count), each written by neither
--   the cashier nor who counted (db-reviewer 2026-11-26, W1), a close written by who counted (I1); the totals and the pending
--   count checked only on leaving ABIERTA, so a void while in review is a void after the count (BR-POS-005).
-- - cash_session_totals (replaced): pending counts ANULACION_PENDIENTE too (L3).
-- - cash_deposit_insert_check (replaced): the cap is the document cash, without the float (M1 (a)).
-- - sale_insert_check (replaced): a CASH sale debits the CASH role's account (L6), beside the CARD clause.
--
-- Existing rows: none of the changed checks needs a backfill. A CERRADA session of the build of 7d satisfies the new close, entry
-- and review checks as it stands (no review columns, its entry exactly with a difference); the local and test databases hold no
-- session in another state (the dev database held none on 2026-11-26), and there is no production yet.
--
-- Lock order (UseCase-POS.md, "Lock order"): a close takes the session FOR NO KEY UPDATE, then the company's cash_setting row FOR
-- SHARE (here in the guard too, the same transaction), then, above the limit, the period of today shared (Postings.checkPeriod),
-- so a period close waits for it and then sees the session in review; UC-POS-009 takes the setting row FOR UPDATE and nothing
-- else. A review takes the session, then the posting's locks. No cycle: no holder of the setting or of a period waits for a session.
--
-- Replaced functions (CREATE OR REPLACE keeps their triggers and grants). The base is the text of V20261126100200__pos_cash_session,
-- live until this migration (pg_get_functiondef on the local database, 2026-11-26, agrees); the diffs, unified, old to new:
--
-- cash_session_totals:
--   @@ -1,4 +1,4 @@
--   -CREATE FUNCTION cash_session_totals(p_tenant uuid, p_session uuid,
--   +CREATE OR REPLACE FUNCTION cash_session_totals(p_tenant uuid, p_session uuid,
--      OUT cash_sales bigint, OUT cash_receipts bigint, OUT card_sales bigint, OUT deposits bigint, OUT pending bigint)
--    LANGUAGE sql
--    SET search_path = pg_catalog, public, pg_temp
--   @@ -14,5 +14,5 @@
--                   WHERE d.tenant_id = p_tenant AND d.cash_session_id = p_session AND d.status <> 'ANULADO'), 0)::bigint,
--        (SELECT count(*) FROM public.sale s
--          WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in IN ('CASH', 'CARD') AND s.status = 'EMITIDA'
--   -        AND s.fel_status = 'PENDIENTE')::bigint
--   +        AND s.fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE'))::bigint
--    $$;
--
-- cash_session_guard:
--   @@ -1,12 +1,17 @@
--   -CREATE FUNCTION cash_session_guard() RETURNS trigger
--   +CREATE OR REPLACE FUNCTION cash_session_guard() RETURNS trigger
--    LANGUAGE plpgsql
--    SET search_path = pg_catalog, public, pg_temp
--    AS $$
--    DECLARE
--      own text[] := ARRAY['status', 'cash_sales', 'cash_receipts', 'card_sales', 'deposits', 'expected_cash', 'counted_cash',
--                          'difference', 'close_notes', 'closed_at', 'closed_by', 'close_date', 'close_cost_center_id',
--   -                      'close_business_line_id', 'close_project_id', 'close_entry_id', 'updated_at', 'updated_by', 'version'];
--   +                      'close_business_line_id', 'close_project_id', 'close_entry_id', 'updated_at', 'updated_by', 'version',
--   +                      'reviewed_by', 'reviewed_at', 'review_reason'];
--   +  -- BR-POS-007: what a review's confirmation sets; everything else the count froze stays.
--   +  confirm text[] := ARRAY['status', 'close_entry_id', 'reviewed_by', 'reviewed_at', 'review_reason', 'updated_at', 'updated_by',
--   +                          'version'];
--      t   record;
--   +  lim bigint;
--    BEGIN
--      IF TG_OP = 'INSERT' THEN
--        IF NEW.status <> 'ABIERTA' OR NEW.version <> 1 THEN
--   @@ -15,16 +20,58 @@
--        END IF;
--        RETURN NEW;
--      END IF;
--   -  IF NOT (OLD.status = 'ABIERTA' AND NEW.status = 'CERRADA') THEN
--   +  -- BR-POS-001, BR-POS-007: a close (to CERRADA within the limit, to EN_REVISION above it), a review's confirmation
--   +  -- (EN_REVISION to CERRADA) or its rejection (EN_REVISION to ABIERTA, the count discarded by the table's checks).
--   +  IF NOT ((OLD.status = 'ABIERTA' AND NEW.status IN ('CERRADA', 'EN_REVISION'))
--   +          OR (OLD.status = 'EN_REVISION' AND NEW.status IN ('CERRADA', 'ABIERTA'))) THEN
--        RAISE EXCEPTION 'cash_session %: % to % is not a change of BR-POS-001', OLD.number, OLD.status, NEW.status
--          USING ERRCODE = 'check_violation';
--      END IF;
--   +  IF OLD.status = 'EN_REVISION' AND NEW.status = 'CERRADA'
--   +     AND ((to_jsonb(NEW) - confirm) IS DISTINCT FROM (to_jsonb(OLD) - confirm) OR NEW.reviewed_by IS NULL) THEN
--   +    RAISE EXCEPTION 'cash_session %: a review''s confirmation sets only its entry and its review, keeping the count (BR-POS-007)',
--   +      OLD.number USING ERRCODE = 'check_violation';
--   +  END IF;
--      IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
--        RAISE EXCEPTION 'cash_session %: a close changes only its own columns (BR-POS-006)', OLD.number USING ERRCODE = 'check_violation';
--      END IF;
--      IF NEW.version <> OLD.version + 1 THEN
--        RAISE EXCEPTION 'cash_session %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
--      END IF;
--   +  -- A review (BR-POS-007) changes no figure: the count froze them when the session left ABIERTA. Who reviews, confirming or
--   +  -- rejecting, is neither its cashier nor who counted it, and a confirmation names that person as its reviewer.
--   +  IF OLD.status = 'EN_REVISION' THEN
--   +    IF NEW.updated_by IS NULL OR NEW.updated_by = OLD.cashier_id OR NEW.updated_by = OLD.closed_by
--   +       OR (NEW.status = 'CERRADA' AND NEW.updated_by IS DISTINCT FROM NEW.reviewed_by) THEN
--   +      RAISE EXCEPTION 'cash_session %: its cashier or who counted it does not review it (BR-POS-007)', OLD.number
--   +        USING ERRCODE = 'check_violation';
--   +    END IF;
--   +    RETURN NEW;
--   +  END IF;
--   +  -- BR-POS-007: a close is not a review.
--   +  IF NEW.reviewed_by IS NOT NULL THEN
--   +    RAISE EXCEPTION 'cash_session %: a close carries no review (BR-POS-007)', OLD.number USING ERRCODE = 'check_violation';
--   +  END IF;
--   +  -- BR-POS-008: who counts is the cashier, unless the cashier is no longer an active user holding cash.operate; and who counts
--   +  -- is who writes the close.
--   +  IF NEW.closed_by IS DISTINCT FROM NEW.updated_by THEN
--   +    RAISE EXCEPTION 'cash_session %: the close is written by who counted it (BR-POS-008)', OLD.number USING ERRCODE = 'check_violation';
--   +  END IF;
--   +  IF NEW.closed_by IS DISTINCT FROM OLD.cashier_id AND public.cash_session_cashier_operates(OLD.tenant_id, OLD.cashier_id) THEN
--   +    RAISE EXCEPTION 'cash_session %: only its cashier closes it while the cashier can (BR-POS-008)', OLD.number
--   +      USING ERRCODE = 'check_violation';
--   +  END IF;
--   +  -- BR-POS-007: within the company's limit (10000 cents without a row) the close ends it; above it the close waits for review.
--   +  -- The setting's row is shared, so a change of the limit waits for the close, which read the same value; a company's first
--   +  -- setting committed between the application's read (no row: the default) and this one is refused here, failing closed (db-reviewer
--   +  -- 2026-11-26, I2: rare, the close is sent again).
--   +  SELECT difference_limit INTO lim FROM public.cash_setting WHERE tenant_id = OLD.tenant_id FOR SHARE;
--   +  lim := coalesce(lim, 10000);
--   +  IF (NEW.status = 'CERRADA') IS DISTINCT FROM (abs(NEW.difference) <= lim) THEN
--   +    RAISE EXCEPTION 'cash_session %: a difference of % against a limit of % closes as % (BR-POS-007)', OLD.number,
--   +      NEW.difference, lim, CASE WHEN abs(NEW.difference) <= lim THEN 'CERRADA' ELSE 'EN_REVISION' END
--   +      USING ERRCODE = 'check_violation';
--   +  END IF;
--      -- The UPDATE holds the session's row, which every writer of a counted document holds FOR SHARE: the sums are read after it.
--      SELECT * INTO t FROM public.cash_session_totals(OLD.tenant_id, OLD.id);
--      IF NEW.cash_sales IS DISTINCT FROM t.cash_sales OR NEW.cash_receipts IS DISTINCT FROM t.cash_receipts
--   @@ -32,9 +79,9 @@
--        RAISE EXCEPTION 'cash_session %: the close freezes the totals of its live documents (cash %, receipts %, card %, deposits %) (BR-POS-006)',
--          OLD.number, t.cash_sales, t.cash_receipts, t.card_sales, t.deposits USING ERRCODE = 'check_violation';
--      END IF;
--   -  -- BR-POS-006, BR-SAL-011: no close while a counted sale is still pending certification (UC-POS-005 E5).
--   +  -- BR-POS-006, BR-SAL-011: no close while a counted sale is still pending certification or cancellation (UC-POS-005 E5).
--      IF t.pending > 0 THEN
--   -    RAISE EXCEPTION 'cash_session %: % counted sale(s) still pending certification (BR-POS-006)', OLD.number, t.pending
--   +    RAISE EXCEPTION 'cash_session %: % counted sale(s) still pending certification or cancellation (BR-POS-006)', OLD.number, t.pending
--          USING ERRCODE = 'check_violation';
--      END IF;
--      RETURN NEW;
--
-- cash_deposit_insert_check:
--   @@ -1,4 +1,4 @@
--   -CREATE FUNCTION cash_deposit_insert_check() RETURNS trigger
--   +CREATE OR REPLACE FUNCTION cash_deposit_insert_check() RETURNS trigger
--    LANGUAGE plpgsql
--    SET search_path = pg_catalog, public, pg_temp
--    AS $$
--   @@ -13,9 +13,10 @@
--          USING ERRCODE = 'check_violation';
--      END IF;
--      SELECT * INTO t FROM public.cash_session_totals(NEW.tenant_id, NEW.cash_session_id);
--   -  IF NEW.amount > s.opening_float + t.cash_sales + t.cash_receipts - t.deposits THEN
--   -    RAISE EXCEPTION 'cash_deposit: % is above the expected cash % of session % (BR-POS-002)', NEW.amount,
--   -      s.opening_float + t.cash_sales + t.cash_receipts - t.deposits, s.number USING ERRCODE = 'check_violation';
--   +  -- BR-POS-002 (fix round 2026-11-26, M1 (a)): only the documents' cash is deposited, never the opening float.
--   +  IF NEW.amount > t.cash_sales + t.cash_receipts - t.deposits THEN
--   +    RAISE EXCEPTION 'cash_deposit: % is above the document cash % of session % (BR-POS-002)', NEW.amount,
--   +      t.cash_sales + t.cash_receipts - t.deposits, s.number USING ERRCODE = 'check_violation';
--      END IF;
--      IF NOT EXISTS (SELECT 1 FROM public.system_account a
--                      WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CASH' AND a.account_id = NEW.credit_account_id) THEN
--
-- sale_insert_check:
--   @@ -1,4 +1,4 @@
--   -CREATE FUNCTION sale_insert_check() RETURNS trigger
--   +CREATE OR REPLACE FUNCTION sale_insert_check() RETURNS trigger
--    LANGUAGE plpgsql
--    SET search_path = pg_catalog, public, pg_temp
--    AS $$
--   @@ -19,6 +19,13 @@
--        RAISE EXCEPTION 'sale %: a card sale debits the account the CARD_RECEIVABLES role names (BR-POS-003)', NEW.number
--          USING ERRCODE = 'check_violation';
--      END IF;
--   +  -- L6 (fix round 2026-11-26): a sale received in Caja debits the account the CASH role names now (BR-SAL-014, BR-POS-004).
--   +  IF NEW.received_in = 'CASH' AND NOT EXISTS (
--   +       SELECT 1 FROM public.system_account a
--   +        WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CASH' AND a.account_id = NEW.debit_account_id) THEN
--   +    RAISE EXCEPTION 'sale %: a sale received in Caja debits the account the CASH role names (BR-POS-004)', NEW.number
--   +      USING ERRCODE = 'check_violation';
--   +  END IF;
--      RETURN NEW;
--    END
--    $$;
--
-- Standard columns: cash_setting.

-- ---- cash_setting: the company's cash-difference limit (UC-POS-008, UC-POS-009, BR-POS-007) --------------------------------------

CREATE TABLE cash_setting (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  -- Cents: the absolute difference above which a close waits for review (BR-POS-007); 0 sends every difference to review; at most
  -- the count's own maximum (cash_session_counted_cash_ck).
  difference_limit  bigint      NOT NULL CONSTRAINT cash_setting_difference_limit_ck CHECK (difference_limit BETWEEN 0 AND 100000000000),
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  -- One row per company (UC-POS-009's first change inserts it ON CONFLICT DO NOTHING); the lookup of every read and of the close.
  CONSTRAINT cash_setting_tenant_key UNIQUE (tenant_id)
);

-- BR-POS-007, for the owner too: inserted at version 1; a change raises the version by one and keeps the row's id, tenant and
-- creation; no delete.
CREATE FUNCTION cash_setting_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_setting: a setting is inserted at version 1 (BR-POS-007)' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.id IS DISTINCT FROM OLD.id OR NEW.tenant_id IS DISTINCT FROM OLD.tenant_id OR NEW.created_at IS DISTINCT FROM OLD.created_at
     OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'cash_setting: id, tenant and creation never change' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'cash_setting: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER cash_setting_guard_tg BEFORE INSERT OR UPDATE ON cash_setting FOR EACH ROW EXECUTE FUNCTION cash_setting_guard();
CREATE TRIGGER cash_setting_no_delete_tg BEFORE DELETE ON cash_setting FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER cash_setting_no_truncate_tg BEFORE TRUNCATE ON cash_setting FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE cash_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE cash_setting FORCE ROW LEVEL SECURITY;
CREATE POLICY cash_setting_isolation ON cash_setting
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-POS-008 reads it; UC-POS-009 inserts the first row and changes it; the close and the session's guard share the row (FOR
-- SHARE needs the UPDATE grant). Nothing deletes it.
GRANT SELECT ON cash_setting TO bba_app;
GRANT INSERT (id, tenant_id, difference_limit, created_at, created_by, updated_at, updated_by) ON cash_setting TO bba_app;
GRANT UPDATE (difference_limit, updated_at, updated_by, version) ON cash_setting TO bba_app;

-- ---- cash_session: EN_REVISION and the review --------------------------------------------------------------------------------------

ALTER TABLE cash_session
  -- BR-POS-007: who confirmed a close in review, when and why (set exactly then; a rejection reopens the session and leaves them
  -- empty, its reason in the audit log).
  ADD COLUMN reviewed_by    uuid,
  ADD COLUMN reviewed_at    timestamptz,
  ADD COLUMN review_reason  text CONSTRAINT cash_session_review_reason_ck
                                 CHECK (btrim(review_reason) = review_reason AND char_length(review_reason) BETWEEN 1 AND 500);

ALTER TABLE cash_session DROP CONSTRAINT cash_session_status_ck;
ALTER TABLE cash_session ADD CONSTRAINT cash_session_status_ck CHECK (status IN ('ABIERTA', 'EN_REVISION', 'CERRADA'));

-- BR-POS-006, BR-POS-007: the close's figures exactly when counted (CERRADA, or EN_REVISION waiting for review); none of the
-- close's or the review's columns while ABIERTA (so a rejection discards the count). Was: CERRADA only, without the review.
ALTER TABLE cash_session DROP CONSTRAINT cash_session_close_ck;
ALTER TABLE cash_session ADD CONSTRAINT cash_session_close_ck CHECK (
  (status IN ('CERRADA', 'EN_REVISION') AND cash_sales IS NOT NULL AND cash_receipts IS NOT NULL AND card_sales IS NOT NULL
   AND deposits IS NOT NULL AND expected_cash IS NOT NULL AND counted_cash IS NOT NULL AND difference IS NOT NULL
   AND closed_at IS NOT NULL AND closed_by IS NOT NULL AND close_date IS NOT NULL)
  OR (status = 'ABIERTA' AND cash_sales IS NULL AND cash_receipts IS NULL AND card_sales IS NULL AND deposits IS NULL
      AND expected_cash IS NULL AND counted_cash IS NULL AND difference IS NULL AND close_notes IS NULL AND closed_at IS NULL
      AND closed_by IS NULL AND close_date IS NULL AND close_cost_center_id IS NULL AND close_business_line_id IS NULL
      AND close_project_id IS NULL AND close_entry_id IS NULL AND reviewed_by IS NULL AND reviewed_at IS NULL
      AND review_reason IS NULL));

-- The close's entry exactly when a CERRADA session has a difference: a session in review has posted nothing yet (BR-POS-007).
-- Was: whenever the difference is not zero.
ALTER TABLE cash_session DROP CONSTRAINT cash_session_entry_ck;
ALTER TABLE cash_session ADD CONSTRAINT cash_session_entry_ck
  CHECK ((close_entry_id IS NOT NULL) = (status = 'CERRADA' AND difference IS NOT NULL AND difference <> 0));

-- BR-POS-008: who counted is the cashier, or a supervisor while the cashier is orphaned, which a table check cannot see; the
-- session's guard checks it at the close instead (cash_session_cashier_operates). Was: closed_by = cashier_id.
ALTER TABLE cash_session DROP CONSTRAINT cash_session_closed_by_ck;

-- BR-POS-007: the three review columns together, only on a CERRADA session; the reviewer neither opened nor counted it.
ALTER TABLE cash_session ADD CONSTRAINT cash_session_review_ck CHECK (
  (reviewed_by IS NULL) = (reviewed_at IS NULL) AND (reviewed_by IS NULL) = (review_reason IS NULL)
  AND (reviewed_by IS NULL OR status = 'CERRADA'));
ALTER TABLE cash_session ADD CONSTRAINT cash_session_reviewer_ck
  CHECK (reviewed_by IS NULL OR (reviewed_by <> cashier_id AND reviewed_by <> closed_by));

-- BR-POS-001, BR-POS-007: one session per cashier and branch that is open or waits for review (a rejection reopens it, so a second
-- one could not exist then). Was: ABIERTA only. The lookup of the issuer's open session (status = 'ABIERTA') still uses it.
DROP INDEX cash_session_open_key;
CREATE UNIQUE INDEX cash_session_open_key ON cash_session (tenant_id, cashier_id, branch_id) WHERE status IN ('ABIERTA', 'EN_REVISION');

-- The period close's hold (BR-PER-005, CashSessionPeriodHolds): the sessions in review of a month by their close date.
CREATE INDEX cash_session_review_idx ON cash_session (tenant_id, close_date) WHERE status = 'EN_REVISION';

-- UC-POS-007 sets the review; UC-POS-005 A6 and UC-POS-007's rejection set the status the check allows.
GRANT UPDATE (reviewed_by, reviewed_at, review_reason) ON cash_session TO bba_app;

-- BR-POS-008: whether the cashier [p_user] is still an active user of the company whose profile grants cash.operate (the session's
-- guard: a supervisor closes the session only when not). Reads auth's tables, which the application role already reads; the
-- primary keys of app_user and profile_permission serve it.
CREATE FUNCTION cash_session_cashier_operates(p_tenant uuid, p_user uuid) RETURNS boolean
LANGUAGE sql STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT EXISTS (
    SELECT 1 FROM public.app_user u
      JOIN public.profile_permission p ON p.tenant_id = u.tenant_id AND p.profile_id = u.profile_id AND p.permission = 'cash.operate'
     WHERE u.tenant_id = p_tenant AND u.id = p_user AND u.active)
$$;

GRANT EXECUTE ON FUNCTION cash_session_cashier_operates(uuid, uuid) TO bba_app;

-- ---- the replaced functions (diffs in the header) --------------------------------------------------------------------------------

-- BR-POS-001, BR-POS-006 (L3): the totals of a session's live documents now, its sales still pending certification or cancellation.
CREATE OR REPLACE FUNCTION cash_session_totals(p_tenant uuid, p_session uuid,
  OUT cash_sales bigint, OUT cash_receipts bigint, OUT card_sales bigint, OUT deposits bigint, OUT pending bigint)
LANGUAGE sql
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT
    coalesce((SELECT sum(s.total) FROM public.sale s
               WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'CASH' AND s.status = 'EMITIDA'), 0)::bigint,
    coalesce((SELECT sum(r.amount) FROM public.receipt r
               WHERE r.tenant_id = p_tenant AND r.cash_session_id = p_session AND r.status = 'CONTABILIZADO'), 0)::bigint,
    coalesce((SELECT sum(s.total) FROM public.sale s
               WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in = 'CARD' AND s.status = 'EMITIDA'), 0)::bigint,
    coalesce((SELECT sum(d.amount) FROM public.cash_deposit d
               WHERE d.tenant_id = p_tenant AND d.cash_session_id = p_session AND d.status <> 'ANULADO'), 0)::bigint,
    (SELECT count(*) FROM public.sale s
      WHERE s.tenant_id = p_tenant AND s.cash_session_id = p_session AND s.received_in IN ('CASH', 'CARD') AND s.status = 'EMITIDA'
        AND s.fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE'))::bigint
$$;

-- BR-POS-001, BR-POS-006, BR-POS-007, BR-POS-008, for the owner too: the close, the review's confirmation and rejection.
CREATE OR REPLACE FUNCTION cash_session_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[] := ARRAY['status', 'cash_sales', 'cash_receipts', 'card_sales', 'deposits', 'expected_cash', 'counted_cash',
                      'difference', 'close_notes', 'closed_at', 'closed_by', 'close_date', 'close_cost_center_id',
                      'close_business_line_id', 'close_project_id', 'close_entry_id', 'updated_at', 'updated_by', 'version',
                      'reviewed_by', 'reviewed_at', 'review_reason'];
  -- BR-POS-007: what a review's confirmation sets; everything else the count froze stays.
  confirm text[] := ARRAY['status', 'close_entry_id', 'reviewed_by', 'reviewed_at', 'review_reason', 'updated_at', 'updated_by',
                          'version'];
  t   record;
  lim bigint;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ABIERTA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_session %: a session is inserted ABIERTA at version 1 (BR-POS-001)', NEW.number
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

-- BR-POS-002 (M1 (a)), at the insert: the deposit fits the documents' cash of the drawer.
CREATE OR REPLACE FUNCTION cash_deposit_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s  record;
  t  record;
BEGIN
  SELECT status, cashier_id, opening_float, number INTO s FROM public.cash_session
   WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR NO KEY UPDATE;
  IF s.status IS DISTINCT FROM 'ABIERTA' OR s.cashier_id IS DISTINCT FROM NEW.created_by THEN
    RAISE EXCEPTION 'cash_deposit: a deposit is made by the cashier of an open session (BR-POS-001, BR-POS-002)'
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT * INTO t FROM public.cash_session_totals(NEW.tenant_id, NEW.cash_session_id);
  -- BR-POS-002 (fix round 2026-11-26, M1 (a)): only the documents' cash is deposited, never the opening float.
  IF NEW.amount > t.cash_sales + t.cash_receipts - t.deposits THEN
    RAISE EXCEPTION 'cash_deposit: % is above the document cash % of session % (BR-POS-002)', NEW.amount,
      t.cash_sales + t.cash_receipts - t.deposits, s.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.system_account a
                  WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CASH' AND a.account_id = NEW.credit_account_id) THEN
    RAISE EXCEPTION 'cash_deposit: a deposit credits the account the CASH role names (BR-POS-002)' USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                  WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.ledger_account_id = NEW.debit_account_id
                    AND b.active AND b.currency = 'GTQ') THEN
    RAISE EXCEPTION 'cash_deposit: a deposit debits the ledger account of its active bank account in GTQ (BR-POS-002)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- BR-POS-003, BR-POS-004 (L6), at the insert of a sale: its session, and the account a card or a cash sale debits.
CREATE OR REPLACE FUNCTION sale_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s record;
BEGIN
  IF NEW.received_in IN ('CASH', 'CARD') THEN
    SELECT status, cashier_id, branch_id INTO s FROM public.cash_session
     WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR SHARE;
    IF s.status IS DISTINCT FROM 'ABIERTA' OR s.cashier_id IS DISTINCT FROM NEW.created_by OR s.branch_id IS DISTINCT FROM NEW.branch_id THEN
      RAISE EXCEPTION 'sale %: a sale received in cash or by card names an open cash session of its issuer at its branch (BR-POS-004)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.received_in = 'CARD' AND NOT EXISTS (
       SELECT 1 FROM public.system_account a
        WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CARD_RECEIVABLES' AND a.account_id = NEW.debit_account_id) THEN
    RAISE EXCEPTION 'sale %: a card sale debits the account the CARD_RECEIVABLES role names (BR-POS-003)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- L6 (fix round 2026-11-26): a sale received in Caja debits the account the CASH role names now (BR-SAL-014, BR-POS-004).
  IF NEW.received_in = 'CASH' AND NOT EXISTS (
       SELECT 1 FROM public.system_account a
        WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CASH' AND a.account_id = NEW.debit_account_id) THEN
    RAISE EXCEPTION 'sale %: a sale received in Caja debits the account the CASH role names (BR-POS-004)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
