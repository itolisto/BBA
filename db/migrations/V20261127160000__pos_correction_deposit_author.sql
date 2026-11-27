-- A deposit's author does not correct it, and a correction is never dated before its deposit (fix round of increment 10a-2, the
-- user's decision of 2026-11-27 on the security review's H1; the review's owner-only parity note on the date). Owning module: sales
-- (package sales.pos). Implements: BR-POS-009 as revised, UC-POS-010 (E5 with params.role DEPOSIT_AUTHOR, E12), after
-- V20261127120300__pos_deposit_correction.
--
-- cash_deposit_correction_guard, replaced (its second definition; base V20261127120300__pos_deposit_correction, unchanged since, as
-- the live definition on the development database was diffed before this file): the insert branch also refuses a correction whose
-- created_by is the deposit's created_by (whoever recorded the deposit, its cashier or, after the close, a supervisor, BR-POS-002),
-- and one whose correction_date is before the deposit's deposit_date (the application already dates it so: today, or from a line the
-- later of the line's window start and the deposit's date). Only the record is in scope: the void already bars the correction's
-- author and the session's cashier. The deposit's row is locked FOR NO KEY UPDATE above, so the new read sees it committed. Nothing
-- else changes: no grant (a trigger function), no trigger, no policy. The diff, unified, old to new:
--   @@ DECLARE @@
--      b    record;
--   +  a    record;
--      diff uuid;
--   @@ the INSERT branch, after the cashier's check @@
--         RAISE EXCEPTION 'cash_deposit_correction: the session''s cashier does not correct its deposits (BR-POS-009)'
--           USING ERRCODE = 'check_violation';
--       END IF;
--   +   -- BR-POS-009 (the user's decision of 2026-11-27, security review H1): the deposit's author does not correct it either, and a
--   +   -- correction is never dated before its deposit (UC-POS-010 E5, E12); the deposit's row is locked above.
--   +   SELECT created_by, deposit_date INTO a FROM public.cash_deposit
--   +    WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_deposit_id;
--   +   IF NEW.created_by = a.created_by THEN
--   +     RAISE EXCEPTION 'cash_deposit_correction: whoever recorded a deposit does not correct it (BR-POS-009)'
--   +       USING ERRCODE = 'check_violation';
--   +   END IF;
--   +   IF NEW.correction_date < a.deposit_date THEN
--   +     RAISE EXCEPTION 'cash_deposit_correction: a correction is never dated before its deposit (BR-POS-009)'
--   +       USING ERRCODE = 'check_violation';
--   +   END IF;
--       IF NEW.kind = 'OTRA_CUENTA' THEN
--   (and CREATE FUNCTION becomes CREATE OR REPLACE FUNCTION, which keeps its owner and its trigger)

CREATE OR REPLACE FUNCTION cash_deposit_correction_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  own  text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
  s    record;
  d    record;
  t    record;
  b    record;
  a    record;
  diff uuid;
BEGIN
  -- The session FOR SHARE, then the deposit FOR NO KEY UPDATE (the application holds both already; an owner's insert takes them in
  -- the same order), then the deposit's figures read after the lock, in statements of their own.
  SELECT status, cashier_id INTO s FROM public.cash_session
   WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR SHARE;
  PERFORM 1 FROM public.cash_deposit WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_deposit_id FOR NO KEY UPDATE;
  SELECT cash_session_id, bank_account_id, debit_account_id, amount, status INTO d FROM public.cash_deposit
   WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_deposit_id;
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'REGISTRADA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'cash_deposit_correction: a correction is inserted REGISTRADA at version 1 (BR-POS-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF d.cash_session_id IS DISTINCT FROM NEW.cash_session_id THEN
      RAISE EXCEPTION 'cash_deposit_correction: it names its deposit''s session (BR-POS-009)' USING ERRCODE = 'check_violation';
    END IF;
    IF s.status IS DISTINCT FROM 'CERRADA' OR d.status IS DISTINCT FROM 'PENDIENTE_CONCILIACION' THEN
      RAISE EXCEPTION 'cash_deposit_correction: only a live deposit of a closed session is corrected (BR-POS-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.created_by = s.cashier_id THEN
      RAISE EXCEPTION 'cash_deposit_correction: the session''s cashier does not correct its deposits (BR-POS-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-POS-009 (the user's decision of 2026-11-27, security review H1): the deposit's author does not correct it either, and a
    -- correction is never dated before its deposit (UC-POS-010 E5, E12); the deposit's row is locked above.
    SELECT created_by, deposit_date INTO a FROM public.cash_deposit
     WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_deposit_id;
    IF NEW.created_by = a.created_by THEN
      RAISE EXCEPTION 'cash_deposit_correction: whoever recorded a deposit does not correct it (BR-POS-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.correction_date < a.deposit_date THEN
      RAISE EXCEPTION 'cash_deposit_correction: a correction is never dated before its deposit (BR-POS-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.kind = 'OTRA_CUENTA' THEN
      SELECT ledger_account_id, active, currency INTO b FROM public.bank_account
       WHERE tenant_id = NEW.tenant_id AND id = NEW.target_bank_account_id;
      IF NEW.target_bank_account_id = d.bank_account_id OR b.active IS DISTINCT FROM true OR b.currency IS DISTINCT FROM 'GTQ'
         OR NEW.debit_account_id IS DISTINCT FROM b.ledger_account_id OR NEW.credit_account_id IS DISTINCT FROM d.debit_account_id THEN
        RAISE EXCEPTION 'cash_deposit_correction: OTRA_CUENTA debits another active bank account in GTQ and credits the deposit''s (BR-POS-009)'
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      SELECT account_id INTO diff FROM public.system_account WHERE tenant_id = NEW.tenant_id AND role = 'CASH_DIFFERENCE';
      IF diff IS NULL
         OR (NEW.kind = 'FALTANTE' AND (NEW.debit_account_id <> diff OR NEW.credit_account_id <> d.debit_account_id))
         OR (NEW.kind = 'SOBRANTE' AND (NEW.debit_account_id <> d.debit_account_id OR NEW.credit_account_id <> diff)) THEN
        RAISE EXCEPTION 'cash_deposit_correction: a shortage or an overage posts between the deposit''s bank account and the CASH_DIFFERENCE role''s account (BR-POS-009)'
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    -- UC-POS-010 E11 (db-reviewer 2026-11-27, W1): an amount corrected from a statement line is the deposit's first live correction
    -- (the line was matched with the deposit's whole amount less or plus this one), read under the deposit's lock.
    IF NEW.statement_line_id IS NOT NULL AND NEW.kind IN ('FALTANTE', 'SOBRANTE') AND EXISTS (
         SELECT 1 FROM public.cash_deposit_correction x
          WHERE x.tenant_id = NEW.tenant_id AND x.cash_deposit_id = NEW.cash_deposit_id AND x.status = 'REGISTRADA') THEN
      RAISE EXCEPTION 'cash_deposit_correction: an amount from a statement line is only the deposit''s first live correction (BR-POS-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO t FROM public.cash_deposit_credited(NEW.tenant_id, NEW.cash_deposit_id);
    IF (NEW.kind IN ('OTRA_CUENTA', 'FALTANTE') AND t.credited - NEW.amount < 0)
       OR (NEW.kind = 'SOBRANTE' AND t.overages + NEW.amount > d.amount) THEN
      RAISE EXCEPTION 'cash_deposit_correction: % above what the deposit still credits % or overages above its amount (BR-POS-009)',
        NEW.amount, t.credited USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'REGISTRADA' AND NEW.status = 'ANULADA') THEN
    RAISE EXCEPTION 'cash_deposit_correction: % to % is not a change of BR-POS-009', OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'cash_deposit_correction: a void changes only its own columns (BR-POS-009)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 OR NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_at IS DISTINCT FROM NEW.updated_at THEN
    RAISE EXCEPTION 'cash_deposit_correction: a void is recorded for its updater, the version up by one' USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007, BR-POS-009: neither its author nor the session's cashier voids it.
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'cash_deposit_correction: whoever recorded a correction cannot void it (BR-APR-007)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.voided_by = s.cashier_id THEN
    RAISE EXCEPTION 'cash_deposit_correction: the session''s cashier does not void its corrections (BR-POS-009)'
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-POS-009: an overage's void leaves the deposit crediting zero or more (UC-POS-011 E7).
  IF OLD.kind = 'SOBRANTE' THEN
    SELECT * INTO t FROM public.cash_deposit_credited(NEW.tenant_id, NEW.cash_deposit_id);
    IF t.credited - OLD.amount < 0 THEN
      RAISE EXCEPTION 'cash_deposit_correction: the void of an overage would leave the deposit crediting % (BR-POS-009)',
        t.credited - OLD.amount USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;
