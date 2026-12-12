-- Inactivating and reactivating an account (BR-COA-009, Draft; slice T1-inact, G-01; c-109 c, user 2026-12-07). Owning module: ledger
-- (ledger.coa). Implements: UC-COA-008 (inactivate), UC-COA-009 (reactivate), UC-COA-002 and UC-COA-003 (the status and its reason).
--
-- Until now only the seeds set `status` to INACTIVE: the application role could not update it. This migration gives it the column,
-- with the reason a person typed, and a guard that keeps the rule for every writer of the row that follows the lock protocol of
-- the use case below (the application takes the account `FOR NO KEY UPDATE`; a writer that skips it, or a data fix with no tenant
-- bound, which reads no children and no balances under RLS, is not stopped). A void's reversal may still land on an inactivated
-- account (the line guard skips the active check for reversals), so the zero balance holds at the inactivation, not for ever
-- (BR-COA-009, UC-COA-008 A2):
--   * a posting account of families 1 to 3 is inactivated only at a zero balance, counted over every period (a line dated in a later
--     month included) from the stored balances of `account_period_balance`; a result account (families 4 to 6) at any balance;
--   * a grouping account is inactivated only when every child is inactive (a child is reactivated only under an active parent, so
--     no group inactivated from now on holds an active descendant; seeded rows predate the guard and may not follow it);
--   * an inactive account is reactivated only under an active parent.
-- `account_system_role_guard` (V20261120180000) already keeps an account a system role names active. The other holds of BR-COA-009
-- (an item, a catalogue node, a bank account, a supplier's or customer's own account, an asset class) are asked by the application
-- through ledger.api.AccountInactivationHolds before it writes; a table of another module is not read here.
--
-- Lock order of the use case: the account `FOR NO KEY UPDATE` (this UPDATE takes it too), which conflicts with the `FOR SHARE` that a
-- posting takes on every account of its lines, so a posting and an inactivation of one account wait for each other; then the holds;
-- then this guard reads the balance, after the posting that held the lock has committed its stored balances (the trigger of
-- V20261119100000 is part of that statement).
--
-- `status_reason` is null for an active account and for a seeded inactive one; the check ties it to INACTIVE and bounds it. The
-- guard reads NEW.code, not the generated `family` column, which is not yet computed in a BEFORE trigger.

ALTER TABLE account ADD COLUMN status_reason text;

ALTER TABLE account ADD CONSTRAINT account_status_reason_ck CHECK (
  status_reason IS NULL OR (status = 'INACTIVE' AND btrim(status_reason) = status_reason AND char_length(status_reason) BETWEEN 1 AND 500)
);

GRANT UPDATE (status, status_reason, updated_at, updated_by, version) ON account TO bba_app;

CREATE FUNCTION account_status_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  parent_status text;
  net bigint;
BEGIN
  IF NEW.status = OLD.status THEN
    RETURN NEW;
  END IF;
  IF NEW.status = 'INACTIVE' THEN
    IF NEW.role = 'GROUP' THEN
      IF EXISTS (
        SELECT 1 FROM public.account c WHERE c.tenant_id = NEW.tenant_id AND c.parent_id = NEW.id AND c.status = 'ACTIVE'
      ) THEN
        RAISE EXCEPTION 'account %: a grouping account is inactivated when every sub-account is inactive (BR-COA-009)', NEW.code
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF left(NEW.code, 1) IN ('1', '2', '3') THEN
      SELECT coalesce(sum(b.debit), 0) - coalesce(sum(b.credit), 0) INTO net
      FROM public.account_period_balance b
      WHERE b.tenant_id = NEW.tenant_id AND b.account_id = NEW.id;
      IF net <> 0 THEN
        RAISE EXCEPTION 'account %: a balance-sheet account is inactivated at a zero balance (BR-COA-009)', NEW.code
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  ELSE
    -- Locked shared, so the parent cannot be inactivated between this check and the commit.
    SELECT p.status INTO parent_status FROM public.account p WHERE p.tenant_id = NEW.tenant_id AND p.id = NEW.parent_id FOR SHARE;
    IF NEW.parent_id IS NOT NULL AND parent_status IS DISTINCT FROM 'ACTIVE' THEN
      RAISE EXCEPTION 'account %: an account is reactivated under an active parent (BR-COA-009)', NEW.code
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER account_status_guard_tg
  BEFORE UPDATE OF status ON account
  FOR EACH ROW EXECUTE FUNCTION account_status_guard();
