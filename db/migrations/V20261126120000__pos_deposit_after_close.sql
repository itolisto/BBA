-- A closed cash session's deposit (the user's decision 2026-11-26, "Deposit from a closed session"). Owning module: sales (package
-- sales.pos). Implements: UC-POS-004 A3 (a deposit from a closed session), UC-POS-006 A3 (the void of a deposit made after the close),
-- UC-POS-002 (`toDeposit`); BR-POS-002 as revised that day, BR-APR-007 (still: a deposit is never voided by its author).
--
-- What remains to deposit of a CERRADA session is the count above the float, counted_cash - opening_float (its documents' cash less
-- the deposits before the close, plus an overage or less a shortage: the cash that is there, never the float), less the deposits made
-- after the close and not voided (cash_session_to_deposit). A deposit made then is marked after_close by the insert check (the
-- application cannot set it: no grant); the close's frozen figures, deposits included, never change. EN_REVISION takes no deposit.
--
-- What the database keeps (TC-POS-004-13 and TC-POS-006-10 break each one as the owner role):
-- - cash_deposit.after_close: false for every deposit made so far (all were made while their session was open), set by
--   cash_deposit_insert_check from the session's status; frozen afterwards by cash_deposit_guard (every column but the void's).
-- - cash_deposit_insert_check (replaced): on a CERRADA session the amount is not above cash_session_to_deposit, read after the
--   session's FOR NO KEY UPDATE in a statement of its own; on an ABIERTA one as before (its cashier, the documents' cash).
-- - cash_deposit_guard (replaced): a void while the session is ABIERTA, as before, or while it is CERRADA for a deposit made after the
--   close; a deposit made before the close is in the frozen figures and is not voided.
--
-- Lock order (UseCase-POS.md, "Lock order"): unchanged; a closed session's deposit takes the session FOR NO KEY UPDATE, then the bank
-- account, then the posting, as an open session's does, and its void the session, the deposit, the entry.
--
-- Replaced functions (CREATE OR REPLACE keeps their triggers and grants). The bases: cash_deposit_insert_check as
-- V20261126110100__pos_cash_review left it, cash_deposit_guard as V20261126100200__pos_cash_session wrote it (both live until this
-- migration); the diffs, unified, old to new:
--
-- cash_deposit_insert_check:
--   @@ -8,13 +8,24 @@
--    BEGIN
--      SELECT status, cashier_id, opening_float, number INTO s FROM public.cash_session
--       WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR NO KEY UPDATE;
--   -  IF s.status IS DISTINCT FROM 'ABIERTA' OR s.cashier_id IS DISTINCT FROM NEW.created_by THEN
--   +  -- BR-POS-002 (2026-11-26, a closed session's deposit): a closed session takes, from anyone the application lets deposit (its
--   +  -- cashier, or who holds cash.read and cash.operate), at most what remains to deposit, and the deposit is marked as made after the
--   +  -- close; an open one only from its cashier, as before; a session in review none.
--   +  IF s.status = 'CERRADA' THEN
--   +    IF NEW.amount > coalesce(public.cash_session_to_deposit(NEW.tenant_id, NEW.cash_session_id), -1) THEN
--   +      RAISE EXCEPTION 'cash_deposit: % is above what remains to deposit % of closed session % (BR-POS-002)', NEW.amount,
--   +        public.cash_session_to_deposit(NEW.tenant_id, NEW.cash_session_id), s.number USING ERRCODE = 'check_violation';
--   +    END IF;
--   +    NEW.after_close := true;
--   +  ELSIF s.status IS DISTINCT FROM 'ABIERTA' OR s.cashier_id IS DISTINCT FROM NEW.created_by THEN
--        RAISE EXCEPTION 'cash_deposit: a deposit is made by the cashier of an open session (BR-POS-001, BR-POS-002)'
--          USING ERRCODE = 'check_violation';
--   +  ELSE
--   +    NEW.after_close := false;
--      END IF;
--      SELECT * INTO t FROM public.cash_session_totals(NEW.tenant_id, NEW.cash_session_id);
--      -- BR-POS-002 (fix round 2026-11-26, M1 (a)): only the documents' cash is deposited, never the opening float.
--   -  IF NEW.amount > t.cash_sales + t.cash_receipts - t.deposits THEN
--   +  IF s.status = 'ABIERTA' AND NEW.amount > t.cash_sales + t.cash_receipts - t.deposits THEN
--        RAISE EXCEPTION 'cash_deposit: % is above the document cash % of session % (BR-POS-002)', NEW.amount,
--          t.cash_sales + t.cash_receipts - t.deposits, s.number USING ERRCODE = 'check_violation';
--      END IF;
--
-- cash_deposit_guard:
--   @@ -1,4 +1,4 @@
--   -CREATE FUNCTION cash_deposit_guard() RETURNS trigger
--   +CREATE OR REPLACE FUNCTION cash_deposit_guard() RETURNS trigger
--    LANGUAGE plpgsql
--    SET search_path = pg_catalog, public, pg_temp
--    AS $$
--   @@ -27,7 +27,8 @@
--        RAISE EXCEPTION 'cash_deposit: whoever recorded a deposit cannot void it (BR-APR-007)' USING ERRCODE = 'check_violation';
--      END IF;
--      SELECT s.status INTO status FROM public.cash_session s WHERE s.tenant_id = OLD.tenant_id AND s.id = OLD.cash_session_id FOR SHARE;
--   -  IF status IS DISTINCT FROM 'ABIERTA' THEN
--   +  -- BR-POS-002 (2026-11-26): a deposit made after its session's close is voided while the session stays closed.
--   +  IF status IS DISTINCT FROM 'ABIERTA' AND NOT (status = 'CERRADA' AND OLD.after_close) THEN
--        RAISE EXCEPTION 'cash_deposit: a deposit is voided only while its session is open (BR-POS-002)' USING ERRCODE = 'check_violation';
--      END IF;
--      RETURN NEW;
--
-- Plans: the remainder sums a session's deposits through cash_deposit_session_idx (tenant, session, created_at, id) INCLUDE (amount,
-- status), reading after_close from the heap of the session's few deposits (a shift's handful); no new index.

ALTER TABLE cash_deposit ADD COLUMN after_close boolean NOT NULL DEFAULT false;

-- BR-POS-002: what remains to deposit of a CERRADA session now (cents; may be below 0 when the count was below the float: nothing to
-- deposit); NULL for a session that is not CERRADA or not of the tenant. VOLATILE (the default): the callers lock the session first, in
-- a statement of their own, and read this after.
CREATE FUNCTION cash_session_to_deposit(p_tenant uuid, p_session uuid) RETURNS bigint
LANGUAGE sql
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT s.counted_cash - s.opening_float
         - coalesce((SELECT sum(d.amount) FROM public.cash_deposit d
                      WHERE d.tenant_id = s.tenant_id AND d.cash_session_id = s.id AND d.after_close AND d.status <> 'ANULADO'), 0)
    FROM public.cash_session s
   WHERE s.tenant_id = p_tenant AND s.id = p_session AND s.status = 'CERRADA'
$$;

GRANT EXECUTE ON FUNCTION cash_session_to_deposit(uuid, uuid) TO bba_app;

-- ---- the replaced functions (diffs in the header) ----------------------------------------------------------------------------------

-- BR-POS-002, at the insert: the deposit fits the drawer of an open session, or what remains to deposit of a closed one.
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
  -- BR-POS-002 (2026-11-26, a closed session's deposit): a closed session takes, from anyone the application lets deposit (its
  -- cashier, or who holds cash.read and cash.operate), at most what remains to deposit, and the deposit is marked as made after the
  -- close; an open one only from its cashier, as before; a session in review none.
  IF s.status = 'CERRADA' THEN
    IF NEW.amount > coalesce(public.cash_session_to_deposit(NEW.tenant_id, NEW.cash_session_id), -1) THEN
      RAISE EXCEPTION 'cash_deposit: % is above what remains to deposit % of closed session % (BR-POS-002)', NEW.amount,
        public.cash_session_to_deposit(NEW.tenant_id, NEW.cash_session_id), s.number USING ERRCODE = 'check_violation';
    END IF;
    NEW.after_close := true;
  ELSIF s.status IS DISTINCT FROM 'ABIERTA' OR s.cashier_id IS DISTINCT FROM NEW.created_by THEN
    RAISE EXCEPTION 'cash_deposit: a deposit is made by the cashier of an open session (BR-POS-001, BR-POS-002)'
      USING ERRCODE = 'check_violation';
  ELSE
    NEW.after_close := false;
  END IF;
  SELECT * INTO t FROM public.cash_session_totals(NEW.tenant_id, NEW.cash_session_id);
  -- BR-POS-002 (fix round 2026-11-26, M1 (a)): only the documents' cash is deposited, never the opening float.
  IF s.status = 'ABIERTA' AND NEW.amount > t.cash_sales + t.cash_receipts - t.deposits THEN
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

-- BR-POS-002, BR-APR-007, for the owner too: the void of a deposit, of an open session or made after a closed one's close.
CREATE OR REPLACE FUNCTION cash_deposit_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own     text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
  status  text;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE_CONCILIACION' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_deposit: a deposit is inserted PENDIENTE_CONCILIACION at version 1 (BR-POS-002)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'PENDIENTE_CONCILIACION' AND NEW.status = 'ANULADO') THEN
    RAISE EXCEPTION 'cash_deposit: % to % is not a change of BR-POS-002', OLD.status, NEW.status USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'cash_deposit: a void changes only its own columns (BR-POS-002)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'cash_deposit: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded the deposit cannot void it (voided_by is set exactly when ANULADO, cash_deposit_void_ck).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'cash_deposit: whoever recorded a deposit cannot void it (BR-APR-007)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT s.status INTO status FROM public.cash_session s WHERE s.tenant_id = OLD.tenant_id AND s.id = OLD.cash_session_id FOR SHARE;
  -- BR-POS-002 (2026-11-26): a deposit made after its session's close is voided while the session stays closed.
  IF status IS DISTINCT FROM 'ABIERTA' AND NOT (status = 'CERRADA' AND OLD.after_close) THEN
    RAISE EXCEPTION 'cash_deposit: a deposit is voided only while its session is open (BR-POS-002)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
