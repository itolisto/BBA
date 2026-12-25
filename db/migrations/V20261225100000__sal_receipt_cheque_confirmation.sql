-- A customer's cheque confirmed as paid (V344 T-REF part 5a). Owning module: sales (package sales.rec). Implements: UC-SAL-068
-- (treasury confirms that the bank released a cheque receipt's funds, with that day), UC-SAL-069 (the confirmation is removed),
-- UC-SAL-012 (a voided return clears it), UC-SAL-007 A2 (the cheques waiting); BR-SAL-053, BR-SAL-022. The user's decisions
-- V344:Q3f, V344:Q3g.
--
-- 1. receipt gains funds_released_on, funds_confirmed_at and funds_confirmed_by: all three null or all three set, set only on a
--    CHEQUE receipt, the day between the receipt's date and the day of the confirmation in Guatemala. The bound is taken from
--    funds_confirmed_at, the application's clock, never from now() (db/CLAUDE.md, "Times the application decides on").
--    funds_confirmed_by carries no foreign key, as created_by. Every receipt recorded before starts unconfirmed. No entry: a
--    confirmation posts nothing.
-- 2. receipt_guard, restated whole (its fourth definition; base V20261127140100__sal_receipt_return, the live text), only adding:
--    +  an inserted receipt carries no confirmation;
--    +  a CONTABILIZADO receipt whose confirmation changes: the three columns, the update trace and the version only, from none
--       to one (by its updater, at its update) or from one to none, never one for another;
--    +  DEVUELTO back to CONTABILIZADO (the return's void) may change the confirmation columns, and leaves them null, so a
--       receipt never applies again as confirmed: the cheque is confirmed again.
--    CONTABILIZADO to DEVUELTO and the void freeze the three columns with the rest (to_jsonb), so a returned or annulled receipt
--    keeps the confirmation it had, as its history.
--    receipt_balance_tg and receipt_cash_session_lock_tg are UPDATE OF status, so a confirmation fires neither; receipt_check_tg
--    runs at commit as on any update.
-- 3. receipt_cheque_waiting_idx serves UC-SAL-007 A2 (the receipts list's cheques waiting for confirmation, default sort
--    -receiptDate, then number and id).
--    EXPLAIN (ANALYZE, BUFFERS), 30 000 receipts of one tenant, first page of 51: Index Scan Backward using
--    receipt_cheque_waiting_idx (Index Cond tenant_id), 54 shared buffers, 0.07 ms.

ALTER TABLE receipt
  ADD COLUMN funds_released_on  date,
  ADD COLUMN funds_confirmed_at timestamptz,
  ADD COLUMN funds_confirmed_by uuid;

ALTER TABLE receipt
  ADD CONSTRAINT receipt_funds_confirmation_ck CHECK (
    (funds_released_on IS NULL AND funds_confirmed_at IS NULL AND funds_confirmed_by IS NULL)
    OR (form = 'CHEQUE' AND funds_released_on IS NOT NULL AND funds_confirmed_at IS NOT NULL AND funds_confirmed_by IS NOT NULL)),
  ADD CONSTRAINT receipt_funds_released_on_ck CHECK (
    funds_released_on >= receipt_date AND funds_released_on <= (funds_confirmed_at AT TIME ZONE 'America/Guatemala')::date);

GRANT UPDATE (funds_released_on, funds_confirmed_at, funds_confirmed_by) ON receipt TO bba_app;

CREATE INDEX receipt_cheque_waiting_idx ON receipt (tenant_id, receipt_date, number, id)
  WHERE form = 'CHEQUE' AND status = 'CONTABILIZADO' AND funds_confirmed_at IS NULL;

CREATE OR REPLACE FUNCTION receipt_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
  returned text[] := ARRAY['status', 'updated_at', 'updated_by', 'version'];
  confirmation text[] := ARRAY['funds_released_on', 'funds_confirmed_at', 'funds_confirmed_by'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'CONTABILIZADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'receipt %: a receipt is inserted CONTABILIZADO at version 1 (BR-SAL-020)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.funds_released_on IS NOT NULL OR NEW.funds_confirmed_at IS NOT NULL OR NEW.funds_confirmed_by IS NOT NULL THEN
      RAISE EXCEPTION 'receipt %: a receipt is inserted with its cheque unconfirmed (BR-SAL-053)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- BR-SAL-022 (10a-2): a cheque's return and its void, each in the transaction of the return's insert or void: the status,
  -- the update trace and the version only, and DEVUELTO exactly while a REGISTRADA return names the receipt (the return is
  -- inserted before the receipt turns DEVUELTO, and voided before it turns back).
  IF (OLD.status = 'CONTABILIZADO' AND NEW.status = 'DEVUELTO') OR (OLD.status = 'DEVUELTO' AND NEW.status = 'CONTABILIZADO') THEN
    IF NEW.status = 'CONTABILIZADO' THEN
      -- BR-SAL-053: the return's void clears the confirmation, never sets or keeps one.
      IF NEW.funds_released_on IS NOT NULL OR NEW.funds_confirmed_at IS NOT NULL OR NEW.funds_confirmed_by IS NOT NULL THEN
        RAISE EXCEPTION 'receipt %: a voided return leaves the cheque unconfirmed (BR-SAL-053)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
      returned := returned || confirmation;
    END IF;
    IF (to_jsonb(NEW) - returned) IS DISTINCT FROM (to_jsonb(OLD) - returned) THEN
      RAISE EXCEPTION 'receipt %: a return or its void changes only the status (BR-SAL-022)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'receipt %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF (NEW.status = 'DEVUELTO') IS DISTINCT FROM EXISTS (
         SELECT 1 FROM public.receipt_return t WHERE t.tenant_id = OLD.tenant_id AND t.receipt_id = OLD.id AND t.status = 'REGISTRADA') THEN
      RAISE EXCEPTION 'receipt %: it is DEVUELTO exactly while a registered return names it (BR-SAL-022)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- BR-SAL-053: a posted cheque receipt's funds are confirmed, or the confirmation is removed.
  IF OLD.status = 'CONTABILIZADO' AND NEW.status = 'CONTABILIZADO'
     AND (NEW.funds_released_on, NEW.funds_confirmed_at, NEW.funds_confirmed_by)
         IS DISTINCT FROM (OLD.funds_released_on, OLD.funds_confirmed_at, OLD.funds_confirmed_by) THEN
    IF (to_jsonb(NEW) - (confirmation || ARRAY['updated_at', 'updated_by', 'version']))
       IS DISTINCT FROM (to_jsonb(OLD) - (confirmation || ARRAY['updated_at', 'updated_by', 'version'])) THEN
      RAISE EXCEPTION 'receipt %: a confirmation changes only its own columns (BR-SAL-053)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'receipt %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.funds_confirmed_at IS NOT NULL AND NEW.funds_confirmed_at IS NOT NULL THEN
      RAISE EXCEPTION 'receipt %: a confirmation is removed and made again, never changed (BR-SAL-053)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.funds_confirmed_at IS NOT NULL
       AND (NEW.funds_confirmed_by, NEW.funds_confirmed_at) IS DISTINCT FROM (NEW.updated_by, NEW.updated_at) THEN
      RAISE EXCEPTION 'receipt %: a confirmation is made by the person who writes it, when it is written (BR-SAL-053)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO') THEN
    RAISE EXCEPTION 'receipt %: % to % is not a change of BR-SAL-020', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'receipt %: a void changes only its own columns (BR-SAL-020)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'receipt %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded the receipt cannot void it (voided_by is set exactly when ANULADO, receipt_void_ck).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'receipt %: whoever recorded a receipt cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
