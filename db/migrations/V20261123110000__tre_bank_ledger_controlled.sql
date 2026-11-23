-- A bank account's ledger account is not a controlled account, in both directions. Owning module: treasury. Implements:
-- BR-TRE-007 (UC-TRE-003 E3, UC-TRE-004 E3, UC-COA-007 E6); security review of 2026-11-23, finding M1.
--
-- 1. bank_account_guard (V20261122100100) also refuses, on insert and on a change of the ledger account (the only times it
--    reaches the account checks), a ledger account named by a system role other than BANK or in the group (same parent) of
--    the account the RECEIVABLES, SUPPLIERS or INVENTORY role names. A bank account with movements never changes its ledger
--    account, so no existing row is frozen by the new check; the seeded ones (111020101, the bank role's, and 111020102)
--    pass it.
-- 2. system_account_bank_guard: a role other than BANK cannot name a bank account's ledger account (active or not), and the
--    RECEIVABLES, SUPPLIERS or INVENTORY role cannot name an account in the group of one. A trigger of the treasury module on
--    a ledger table, like the agreement checks of ADR-0016 (db/CLAUDE.md, "Tenancy and data types"): the ledger cannot name
--    bank_account. The application answers the same refusal first (COA_ACCOUNT_HELD, through ledger.api.AccountHolds).
--
-- Neither check locks the other side: a role set and a bank account created at the same moment can both pass (the race noted
-- for BR-TRE-005, db-reviewer I3, 2026-11-22); each is caught the next time either row changes. Both functions are redefined
-- or created in this versioned migration because triggers depend on them (db/CLAUDE.md, "Migrations").

-- 1 ---------------------------------------------------------------------------------------------------------------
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

-- 2 ---------------------------------------------------------------------------------------------------------------
CREATE FUNCTION system_account_bank_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.account_id IS NULL OR NEW.role = 'BANK' THEN
    RETURN NEW;
  END IF;
  IF EXISTS (SELECT 1 FROM public.bank_account b WHERE b.tenant_id = NEW.tenant_id AND b.ledger_account_id = NEW.account_id)
     OR (NEW.role IN ('RECEIVABLES', 'SUPPLIERS', 'INVENTORY') AND EXISTS (
       SELECT 1 FROM public.bank_account b
         JOIN public.account l ON l.tenant_id = b.tenant_id AND l.id = b.ledger_account_id
         JOIN public.account a ON a.tenant_id = NEW.tenant_id AND a.id = NEW.account_id
        WHERE b.tenant_id = NEW.tenant_id AND l.parent_id = a.parent_id)) THEN
    RAISE EXCEPTION 'system_account %: the account is held by a bank account (BR-TRE-007)', NEW.role
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER system_account_bank_guard_tg
  BEFORE INSERT OR UPDATE OF account_id, role ON system_account
  FOR EACH ROW EXECUTE FUNCTION system_account_bank_guard();

-- Cost: a role changes rarely (UC-COA-007); a bank account is created or relinked rarely (UC-TRE-003/004). Lookups use
-- bank_account_ledger_account_idx (tenant_id, ledger_account_id) and account_parent_idx (tenant_id, parent_id); bank_account holds a
-- handful of rows per company.
