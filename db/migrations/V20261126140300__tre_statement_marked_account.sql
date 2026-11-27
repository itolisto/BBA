-- A bank statement only on a bank account that has movements (increment 10a, stage 2; the user's decision of 2026-11-26 on stage
-- 1's follow-ups). Owning module: treasury. Implements: UC-TRE-009 (E11: an inactive bank account that never had a movement takes
-- no statement, TRE_BANK_ACCOUNT_INACTIVE), UC-TRE-004 (E6 back to its meaning before 10a: only movements freeze the ledger
-- account); BR-TRE-008 (the first statement of an active account marks it as having movements), BR-TRE-002.
--
-- Stage 1 let an inactive bank account without movements take statements unmarked, and so had bank_account_guard keep the ledger
-- account of any account with a live statement (V20261126130100, section 10). Now every live statement's bank account has
-- has_movements (an active one is marked by its first statement, an inactive unmarked one is refused), so has_movements alone
-- freezes the ledger account and the extra clause is reverted.
--
-- 1. bank_statement_guard, replaced (its second definition, after V20261126130100__tre_bank_statement). The only change, in the
--    INSERT branch, the bank account's test:
--
--   -    -- BR-TRE-008: an active bank account is marked as having movements by its first statement, before it (W3); an inactive one
--   -    -- without movements takes statements unmarked (UC-TRE-009 E3).
--   -    IF NOT EXISTS (SELECT 1 FROM public.bank_account b
--   -                    WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND (b.has_movements OR NOT b.active)) THEN
--   -      RAISE EXCEPTION 'bank_statement: an active bank account is marked as having movements by its first statement (BR-TRE-008)'
--   +    -- BR-TRE-008: a bank account is marked as having movements before its first statement (an active one by that statement,
--   +    -- W3); an inactive one that never had a movement takes no statement (UC-TRE-009 E11, since 10a stage 2).
--   +    IF NOT EXISTS (SELECT 1 FROM public.bank_account b
--   +                    WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.has_movements) THEN
--   +      RAISE EXCEPTION 'bank_statement: a statement is taken by a bank account with movements, an active one marked by its first (BR-TRE-008)'
--
-- 2. bank_account_guard, restored to its third definition (V20261123110000__tre_bank_ledger_controlled, the text live before
--    V20261126130100). The only change, in the UPDATE branch after the has_movements test of a ledger account's change:
--
--   -    IF EXISTS (SELECT 1 FROM public.bank_statement s
--   -                WHERE s.tenant_id = OLD.tenant_id AND s.bank_account_id = OLD.id AND s.status <> 'DESCARTADO') THEN
--   -      RAISE EXCEPTION 'bank_account %: a bank account with a bank statement keeps its ledger account (BR-TRE-008)', OLD.name
--   -        USING ERRCODE = 'check_violation';
--   -    END IF;
--
-- Both replaced with CREATE OR REPLACE, which keeps their triggers and grants (db/CLAUDE.md, "Migrations"). Existing rows: a live
-- statement of an unmarked account would keep its ledger account only by the application from now on; before this migration the
-- local database held none (checked 2026-11-26), and stage 1 was never deployed elsewhere.

-- 1 ---------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION bank_statement_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  -- The statements of one bank account are locked in ascending month order (UseCase-TRE.md, "Lock order of 10a"): the rows of
  -- other months this guard depends on are read FOR SHARE, so a concurrent writer of them is waited for and read as it committed
  -- (db-reviewer 2026-11-26, B3).
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ABIERTO' OR NEW.version <> 1 OR NEW.close_count <> 0 THEN
      RAISE EXCEPTION 'bank_statement: a statement is inserted ABIERTO at version 1 (BR-TRE-009)' USING ERRCODE = 'check_violation';
    END IF;
    -- A live statement of the same month: the unique index refuses the row, or ON CONFLICT DO NOTHING skips it (W1).
    IF EXISTS (SELECT 1 FROM public.bank_statement s
                WHERE s.tenant_id = NEW.tenant_id AND s.bank_account_id = NEW.bank_account_id AND s.year = NEW.year
                  AND s.month = NEW.month AND s.status <> 'DESCARTADO') THEN
      RETURN NEW;
    END IF;
    -- BR-TRE-008: a bank account is marked as having movements before its first statement (an active one by that statement,
    -- W3); an inactive one that never had a movement takes no statement (UC-TRE-009 E11, since 10a stage 2).
    IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                    WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.has_movements) THEN
      RAISE EXCEPTION 'bank_statement: a statement is taken by a bank account with movements, an active one marked by its first (BR-TRE-008)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.is_first THEN
      PERFORM 1 FROM public.bank_statement s
        WHERE s.tenant_id = NEW.tenant_id AND s.bank_account_id = NEW.bank_account_id AND s.status <> 'DESCARTADO' FOR SHARE;
      IF FOUND THEN
        RAISE EXCEPTION 'bank_statement: the first statement of a bank account is its earliest (BR-TRE-009)'
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      PERFORM 1 FROM public.bank_statement s
        WHERE s.tenant_id = NEW.tenant_id AND s.bank_account_id = NEW.bank_account_id AND s.status <> 'DESCARTADO'
          AND (s.year, s.month) = (SELECT extract(year FROM d)::int, extract(month FROM d)::int
                                     FROM (SELECT make_date(NEW.year, NEW.month, 1) - interval '1 month' AS d) AS p)
        FOR SHARE;
      IF NOT FOUND THEN
        RAISE EXCEPTION 'bank_statement: a later statement needs the previous month''s (BR-TRE-009)' USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    RETURN NEW;
  END IF;

  IF (NEW.id, NEW.tenant_id, NEW.bank_account_id, NEW.year, NEW.month, NEW.is_first, NEW.created_at, NEW.created_by)
     IS DISTINCT FROM
     (OLD.id, OLD.tenant_id, OLD.bank_account_id, OLD.year, OLD.month, OLD.is_first, OLD.created_at, OLD.created_by) THEN
    RAISE EXCEPTION 'bank_statement: its account, month and origin never change' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'bank_statement: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'DESCARTADO' THEN
    RAISE EXCEPTION 'bank_statement: a discarded statement never changes (BR-TRE-009)' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'CERRADO' AND NEW.status <> 'ABIERTO' THEN
    RAISE EXCEPTION 'bank_statement: a closed statement is only reopened; its frozen figures never change (BR-TRE-012)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'ABIERTO' AND OLD.status = 'ABIERTO' THEN
    IF (NEW.close_count, NEW.closed_at, NEW.closed_by) IS DISTINCT FROM (OLD.close_count, OLD.closed_at, OLD.closed_by) THEN
      RAISE EXCEPTION 'bank_statement: only a close records who closed it' USING ERRCODE = 'check_violation';
    END IF;
    -- UC-TRE-009 A2: the opening balance is corrected only with no live opening line (the old one discarded first, the new one
    -- inserted after and checked against the new balance by the line's guard) (W2).
    IF NEW.opening_balance IS DISTINCT FROM OLD.opening_balance AND EXISTS (
        SELECT 1 FROM public.bank_statement_line l
         WHERE l.tenant_id = NEW.tenant_id AND l.statement_id = NEW.id AND l.kind = 'SALDO_INICIAL' AND l.status <> 'DESCARTADA') THEN
      RAISE EXCEPTION 'bank_statement: the opening balance changes only with its opening line discarded (BR-TRE-009)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.status = 'CERRADO' THEN
    IF NEW.close_count <> OLD.close_count + 1 OR NEW.closed_by IS DISTINCT FROM NEW.updated_by
       OR NEW.closed_at IS DISTINCT FROM NEW.updated_at OR NEW.opening_balance IS DISTINCT FROM OLD.opening_balance THEN
      RAISE EXCEPTION 'bank_statement: a close counts itself and is recorded for its updater (BR-TRE-012)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT NEW.is_first THEN
      PERFORM 1 FROM public.bank_statement s
        WHERE s.tenant_id = NEW.tenant_id AND s.bank_account_id = NEW.bank_account_id AND s.status = 'CERRADO'
          AND (s.year, s.month) = (SELECT extract(year FROM d)::int, extract(month FROM d)::int
                                     FROM (SELECT make_date(NEW.year, NEW.month, 1) - interval '1 month' AS d) AS p)
        FOR SHARE;
      IF NOT FOUND THEN
        RAISE EXCEPTION 'bank_statement: the previous month is closed first (BR-TRE-012)' USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.status = 'ABIERTO' THEN -- from CERRADO: a reopening
    IF (NEW.close_count, NEW.closed_at, NEW.closed_by, NEW.opening_balance)
       IS DISTINCT FROM (OLD.close_count, OLD.closed_at, OLD.closed_by, OLD.opening_balance) THEN
      RAISE EXCEPTION 'bank_statement: a reopening keeps the last close''s record' USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM public.bank_statement_reopening r
         WHERE r.tenant_id = NEW.tenant_id AND r.statement_id = NEW.id AND r.close_no = OLD.close_count
           AND r.reopened_by = NEW.updated_by AND r.reopened_by IS DISTINCT FROM OLD.closed_by) THEN
      RAISE EXCEPTION 'bank_statement: a closed statement is reopened by another person than its closer, with a reason (BR-TRE-012)'
        USING ERRCODE = 'check_violation';
    END IF;
    PERFORM 1 FROM public.bank_statement s
      WHERE s.tenant_id = NEW.tenant_id AND s.bank_account_id = NEW.bank_account_id AND s.status <> 'DESCARTADO'
        AND (s.year, s.month) > (NEW.year, NEW.month)
      FOR SHARE;
    IF EXISTS (
        SELECT 1 FROM public.bank_statement s
         WHERE s.tenant_id = NEW.tenant_id AND s.bank_account_id = NEW.bank_account_id AND s.status <> 'DESCARTADO'
           AND (s.year, s.month) > (NEW.year, NEW.month)
           AND (s.status = 'CERRADO' OR EXISTS (
                 SELECT 1 FROM public.bank_match m WHERE m.tenant_id = s.tenant_id AND m.statement_id = s.id AND m.status = 'ACTIVA'))) THEN
      RAISE EXCEPTION 'bank_statement: only the last closed statement is reopened, with no later match (BR-TRE-012)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- ABIERTO to DESCARTADO (UC-TRE-025 A1).
  IF NEW.discarded_by IS DISTINCT FROM NEW.updated_by OR NEW.discarded_at IS DISTINCT FROM NEW.updated_at
     OR (NEW.close_count, NEW.closed_at, NEW.closed_by) IS DISTINCT FROM (OLD.close_count, OLD.closed_at, OLD.closed_by) THEN
    RAISE EXCEPTION 'bank_statement: a discard is recorded for its updater' USING ERRCODE = 'check_violation';
  END IF;
  PERFORM 1 FROM public.bank_statement s
    WHERE s.tenant_id = NEW.tenant_id AND s.bank_account_id = NEW.bank_account_id AND s.status <> 'DESCARTADO'
      AND (s.year, s.month) > (NEW.year, NEW.month)
    FOR SHARE;
  IF FOUND
     OR EXISTS (SELECT 1 FROM public.bank_statement_line l
                 WHERE l.tenant_id = NEW.tenant_id AND l.statement_id = NEW.id AND l.status <> 'DESCARTADA')
     OR EXISTS (SELECT 1 FROM public.bank_match m
                 WHERE m.tenant_id = NEW.tenant_id AND m.statement_id = NEW.id AND m.status = 'ACTIVA') THEN
    RAISE EXCEPTION 'bank_statement: a statement is discarded with no live line, no match and no later statement (BR-TRE-009)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;


-- 2 ---------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION bank_account_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a record;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.currency <> OLD.currency THEN
      RAISE EXCEPTION 'bank_account %: id, tenant and currency never change', OLD.name USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'bank_account %: version goes up by one', OLD.name USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.has_movements AND NOT NEW.has_movements THEN
      RAISE EXCEPTION 'bank_account %: has_movements is never unset (BR-TRE-002)', OLD.name USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.ledger_account_id = OLD.ledger_account_id THEN
      RETURN NEW;
    END IF;
    IF OLD.has_movements THEN
      RAISE EXCEPTION 'bank_account %: a bank account with movements keeps its ledger account (BR-TRE-002)', OLD.name
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.has_movements THEN
    RAISE EXCEPTION 'bank_account %: a new bank account has no movements', NEW.name USING ERRCODE = 'check_violation';
  END IF;
  SELECT role, family INTO a FROM public.account WHERE tenant_id = NEW.tenant_id AND id = NEW.ledger_account_id;
  IF a.role IS DISTINCT FROM 'POSTING' OR a.family IS DISTINCT FROM 'ASSET' THEN
    RAISE EXCEPTION 'bank_account %: the ledger account is a posting asset account (BR-TRE-002)', NEW.name
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-TRE-007: not named by a system role other than the bank's, and not beside the receivables, suppliers or inventory account.
  IF EXISTS (
       SELECT 1 FROM public.system_account s
        WHERE s.tenant_id = NEW.tenant_id AND s.account_id = NEW.ledger_account_id AND s.role <> 'BANK')
     OR EXISTS (
       SELECT 1 FROM public.system_account s
         JOIN public.account r ON r.tenant_id = s.tenant_id AND r.id = s.account_id
         JOIN public.account l ON l.tenant_id = NEW.tenant_id AND l.id = NEW.ledger_account_id
        WHERE s.tenant_id = NEW.tenant_id AND s.role IN ('RECEIVABLES', 'SUPPLIERS', 'INVENTORY') AND r.parent_id = l.parent_id) THEN
    RAISE EXCEPTION 'bank_account %: the ledger account is not a controlled account (BR-TRE-007)', NEW.name
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

