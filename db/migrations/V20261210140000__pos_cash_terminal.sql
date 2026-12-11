-- Slice 15b stage 1 (2026-12-10; c-42, c-93 a; D1, user 2026-12-10): the cash terminals, one open session per terminal, the
-- terminal picked at the opening. Owning module: sales (package sales.pos). Implements: UC-POS-012..014 (the terminals), UC-POS-003
-- (an opening names a terminal), UC-POS-007 (a rejection reopens the session on its terminal); BR-POS-010 (new), BR-POS-001 as
-- revised (a session EN_REVISION frees its terminal and its cashier's branch).
--
-- What the database keeps (TC-POS-012-05 and TC-POS-003-16 break each one as the owner):
-- - cash_terminal: a branch's terminal, its code (^[A-Z0-9-]{1,20}$) unique per branch, its name (1 to 60, trimmed, no control
--   characters), ACTIVA or INACTIVA; inserted ACTIVA at version 1; the id, tenant, branch, code and creation frozen; the version one
--   up on every change; never deleted or truncated. Deactivated only while no session ABIERTA or EN_REVISION holds it, read after
--   the update's own lock on the terminal, which an opening's FOR SHARE (below) and the application's FOR NO KEY UPDATE conflict
--   with, so a deactivation and an opening on that terminal serialise.
-- - cash_session.terminal_id: nullable for the sessions opened before this slice (they close as before); a new session names an
--   ACTIVA terminal of its own branch (the guard, at the insert, the terminal read FOR SHARE); frozen afterwards (not among the
--   guard's own columns).
-- - cash_session_terminal_open_key: at most one ABIERTA session per terminal (BR-POS-010), also when two openings, or an opening
--   and a review's rejection, run at once.
-- - cash_session_open_key (replaced): one ABIERTA session per cashier and branch, as before V20261126110100 widened it to
--   EN_REVISION (D1: a close waiting for review no longer keeps its cashier from opening another session at the branch). A
--   rejection that would reopen a session while its cashier holds another ABIERTA session at the branch, or while another session
--   holds its terminal, is refused by these two indexes; the application answers both first (POS_SESSION_ALREADY_OPEN,
--   POS_TERMINAL_BUSY) under the terminal's lock and the advisory lock per cashier and branch, which serialise every opening and
--   rejection that could meet either index, so a late unique violation is unreachable through it: the indexes are the backstop
--   for direct SQL (db-reviewer 2026-12-10).
--
-- Existing rows: none of the changes needs a backfill. A session opened before this slice keeps no terminal; the narrower open
-- index holds wherever the wider one held.
--
-- Lock order (UseCase-POS.md, "Lock order", revised): an opening takes the branch FOR SHARE, then the terminal FOR NO KEY UPDATE
-- (the guard re-reads it FOR SHARE in the same transaction), then the CAJ counter, then inserts. A review's rejection takes the
-- session FOR NO KEY UPDATE, then its terminal FOR NO KEY UPDATE. UC-POS-014 takes the terminal FOR NO KEY UPDATE and reads the
-- sessions without a lock. No holder of a terminal waits for an existing session's row, so no cycle.
--
-- Replaced function (CREATE OR REPLACE keeps its trigger and grants). The base is the text of V20261126110100__pos_cash_review
-- (line 341), live until this migration: no later migration replaces cash_session_guard (grep of db/migrations, 2026-12-10). The
-- diff, unified, old to new:
--
-- cash_session_guard:
--   @@ -11,6 +11,7 @@
--      t   record;
--      lim bigint;
--   +  term record;
--    BEGIN
--      IF TG_OP = 'INSERT' THEN
--        IF NEW.status <> 'ABIERTA' OR NEW.version <> 1 THEN
--   @@ -18,6 +19,20 @@
--            USING ERRCODE = 'check_violation';
--        END IF;
--   +    -- BR-POS-010 (slice 15b): a new session names an active terminal of its own branch, shared until the commit so that a
--   +    -- deactivation waits for the opening and then sees the session.
--   +    IF NEW.terminal_id IS NULL THEN
--   +      RAISE EXCEPTION 'cash_session %: a session is opened on a terminal (BR-POS-010)', NEW.number
--   +        USING ERRCODE = 'check_violation';
--   +    END IF;
--   +    SELECT branch_id, status INTO term FROM public.cash_terminal
--   +     WHERE tenant_id = NEW.tenant_id AND id = NEW.terminal_id FOR SHARE;
--   +    IF NOT FOUND OR term.status <> 'ACTIVA' OR term.branch_id <> NEW.branch_id THEN
--   +      RAISE EXCEPTION 'cash_session %: its terminal is an active terminal of its branch (BR-POS-010)', NEW.number
--   +        USING ERRCODE = 'check_violation';
--   +    END IF;
--        RETURN NEW;
--      END IF;

-- ---- cash_terminal --------------------------------------------------------------------------------------------------------------

CREATE TABLE cash_terminal (
  id          uuid        PRIMARY KEY,
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  branch_id   uuid        NOT NULL,
  -- BR-POS-010: the code people read on the till, unique per branch.
  code        text        COLLATE "C" NOT NULL CONSTRAINT cash_terminal_code_ck CHECK (code ~ '^[A-Z0-9-]{1,20}$'),
  name        text        NOT NULL CONSTRAINT cash_terminal_name_ck
                            CHECK (btrim(name) = name AND char_length(name) BETWEEN 1 AND 60 AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  status      text        NOT NULL DEFAULT 'ACTIVA' CONSTRAINT cash_terminal_status_ck CHECK (status IN ('ACTIVA', 'INACTIVA')),
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid        NOT NULL,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid,
  version     bigint      NOT NULL DEFAULT 1,
  CONSTRAINT cash_terminal_tenant_id_uq UNIQUE (tenant_id, id),
  -- BR-POS-010's uniqueness (POS_TERMINAL_CODE_TAKEN); UC-POS-012's branch filter and the branch's foreign key.
  CONSTRAINT cash_terminal_branch_code_uq UNIQUE (tenant_id, branch_id, code),
  CONSTRAINT cash_terminal_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id)
);

-- UC-POS-012's default sort (code, then id) over the company's terminals. Its other sortable field, name, has no index: a company has
-- a few terminals per branch, so the sort reads them all (db-reviewer 2026-12-10).
CREATE INDEX cash_terminal_code_idx ON cash_terminal (tenant_id, code, id);

-- BR-POS-010, for the owner too: inserted ACTIVA at version 1; the id, tenant, branch, code and creation frozen; the version one up
-- on every change; deactivated only while no session ABIERTA or EN_REVISION holds it.
CREATE FUNCTION cash_terminal_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ACTIVA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_terminal %: a terminal is inserted ACTIVA at version 1 (BR-POS-010)', NEW.code
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.id IS DISTINCT FROM OLD.id OR NEW.tenant_id IS DISTINCT FROM OLD.tenant_id OR NEW.branch_id IS DISTINCT FROM OLD.branch_id
     OR NEW.code IS DISTINCT FROM OLD.code OR NEW.created_at IS DISTINCT FROM OLD.created_at
     OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'cash_terminal %: its id, tenant, branch, code and creation never change (BR-POS-010)', OLD.code
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'cash_terminal %: version goes up by one', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  -- The update holds the terminal's row, which an opening holds FOR SHARE until its commit: the sessions are read after it.
  IF OLD.status = 'ACTIVA' AND NEW.status = 'INACTIVA'
     AND EXISTS (SELECT 1 FROM public.cash_session s
                  WHERE s.tenant_id = OLD.tenant_id AND s.terminal_id = OLD.id AND s.status IN ('ABIERTA', 'EN_REVISION')) THEN
    RAISE EXCEPTION 'cash_terminal %: a session holds it (BR-POS-010)', OLD.code USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER cash_terminal_guard_tg BEFORE INSERT OR UPDATE ON cash_terminal FOR EACH ROW EXECUTE FUNCTION cash_terminal_guard();
CREATE TRIGGER cash_terminal_no_delete_tg BEFORE DELETE ON cash_terminal FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER cash_terminal_no_truncate_tg BEFORE TRUNCATE ON cash_terminal FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE cash_terminal ENABLE ROW LEVEL SECURITY;
ALTER TABLE cash_terminal FORCE ROW LEVEL SECURITY;
CREATE POLICY cash_terminal_isolation ON cash_terminal
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-POS-012 reads; UC-POS-013 inserts (the status takes its default); UC-POS-014 changes the name and the status. The UPDATE grant
-- also lets an opening lock the terminal. Nothing deletes it.
GRANT SELECT ON cash_terminal TO bba_app;
GRANT INSERT (id, tenant_id, branch_id, code, name, created_at, created_by, updated_at, updated_by) ON cash_terminal TO bba_app;
GRANT UPDATE (name, status, updated_at, updated_by, version) ON cash_terminal TO bba_app;

-- ---- cash_session: the terminal ---------------------------------------------------------------------------------------------------

-- BR-POS-010: the terminal a session was opened on; null for a session opened before slice 15b.
ALTER TABLE cash_session ADD COLUMN terminal_id uuid;
ALTER TABLE cash_session ADD CONSTRAINT cash_session_terminal_fk FOREIGN KEY (tenant_id, terminal_id) REFERENCES cash_terminal (tenant_id, id);

-- The terminal's foreign key; UC-POS-001's terminal filter (by opened at, then id); UC-POS-014's check of the sessions holding it.
CREATE INDEX cash_session_terminal_idx ON cash_session (tenant_id, terminal_id, opened_at, id) WHERE terminal_id IS NOT NULL;
-- BR-POS-010: one ABIERTA session per terminal; also UC-POS-012's `free` filter.
CREATE UNIQUE INDEX cash_session_terminal_open_key ON cash_session (tenant_id, terminal_id) WHERE status = 'ABIERTA';

-- BR-POS-001 as revised (D1): one ABIERTA session per cashier and branch; a session EN_REVISION no longer counts. The lookup of
-- the issuer's open session (status = 'ABIERTA', UC-SAL-003, UC-SAL-009) still uses it.
DROP INDEX cash_session_open_key;
CREATE UNIQUE INDEX cash_session_open_key ON cash_session (tenant_id, cashier_id, branch_id) WHERE status = 'ABIERTA';

-- UC-POS-003 names the terminal.
GRANT INSERT (terminal_id) ON cash_session TO bba_app;

-- ---- the replaced function (diff in the header) ---------------------------------------------------------------------------------

-- BR-POS-001, BR-POS-006, BR-POS-007, BR-POS-008, BR-POS-010, for the owner too: the opening, the close, the review's confirmation
-- and rejection.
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
