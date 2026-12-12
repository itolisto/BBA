-- Petty-cash funds, slice 14c-3 stage 1 (2026-12-12; gap G-09; c-108 c, decision 9 and 18 of the 14-rest list, taken under the user's
-- standing decision of 2026-12-11). Owning module: treasury. Implements: UC-TRE-032..035 (list, see, create, change or close a fund),
-- BR-TRE-019, BR-TRE-005 as widened (a fund's account is closed to a bank movement's other side and to a system role, as a bank's
-- ledger account is), BR-TRE-007. After V20261212000000__reg_v231_codes (nothing is registered for this stage: the fund's documents
-- reuse EXPENSE_REPORT and ADVANCE_REFUND, the payment line FONDO is purchasing's next migration).
--
-- 1. petty_cash_fund: a fund names an active posting account under 111 (the cash group) that no bank account and no system role holds
--    and no other fund names, that requires no dimension (a FONDO payment's debit copies nothing, as an advance's), a branch, the
--    company user who is its custodian, the authorised amount (cents) and its status ACTIVO or CERRADO. petty_cash_fund_guard: inserted
--    ACTIVO at version 1 on such an account; its account, branch and number never change; the custodian is an active user; CERRADO is
--    final and only at a ledger balance of 0 (purchasing's own migration adds the open-voucher and the amount clauses, on its tables).
-- 2. petty_cash_fund_balance(tenant, fund): the fund's ledger balance, from the journal's lines of its account (posted and voided
--    entries together: a voided entry and its reversal net to 0). An invoker function; every reader of a fund's balance calls it.
-- 3. The three closures of the fund's account (BR-TRE-005 as widened, BR-TRE-007), each a trigger on a table of the account's other
--    users, as bank_account's own ledger account is closed: system_account (a role cannot name a fund's account), bank_account (a bank
--    account's ledger account is not a fund's) and bank_movement (the other side of a movement is not a fund's account). The application
--    answers the same refusals first (ledger.api.AccountHolds, treasury's own checks).
--
-- Lock order: a fund is locked FOR NO KEY UPDATE by every writer of its documents, after the document's own row and the party, before the
-- posting (UseCase-PAY.md, "The payments' lock order"). RLS and FORCE. No new definer function, no backfill.

CREATE TABLE petty_cash_fund (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  name              text        NOT NULL CONSTRAINT petty_cash_fund_name_ck
                                  CHECK (btrim(name) = name AND char_length(name) BETWEEN 1 AND 120 AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  account_id        uuid        NOT NULL,
  branch_id         uuid        NOT NULL,
  custodian_user_id uuid        NOT NULL,
  amount            bigint      NOT NULL CONSTRAINT petty_cash_fund_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  status            text        NOT NULL DEFAULT 'ACTIVO' CONSTRAINT petty_cash_fund_status_ck CHECK (status IN ('ACTIVO', 'CERRADO')),
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT petty_cash_fund_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT petty_cash_fund_name_uq UNIQUE (tenant_id, name),
  CONSTRAINT petty_cash_fund_account_uq UNIQUE (tenant_id, account_id),
  CONSTRAINT petty_cash_fund_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT petty_cash_fund_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT petty_cash_fund_custodian_fk FOREIGN KEY (tenant_id, custodian_user_id) REFERENCES app_user (tenant_id, id)
);
-- UC-TRE-032's default sort (name, then id) is the unique name's index; the foreign keys' indexes.
CREATE INDEX petty_cash_fund_branch_idx ON petty_cash_fund (tenant_id, branch_id);
CREATE INDEX petty_cash_fund_custodian_idx ON petty_cash_fund (tenant_id, custodian_user_id);

-- ---- 2. the fund's ledger balance ---------------------------------------------------------------------------------------------------

CREATE FUNCTION petty_cash_fund_balance(p_tenant uuid, p_fund uuid) RETURNS bigint
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT coalesce(sum(l.debit - l.credit), 0)::bigint
    FROM public.petty_cash_fund f
    JOIN public.journal_entry_line l ON l.tenant_id = f.tenant_id AND l.account_id = f.account_id
    JOIN public.journal_entry e ON e.tenant_id = l.tenant_id AND e.id = l.entry_id AND e.status IN ('POSTED', 'VOIDED')
   WHERE f.tenant_id = p_tenant AND f.id = p_fund
$$;
GRANT EXECUTE ON FUNCTION petty_cash_fund_balance(uuid, uuid) TO bba_app;

-- ---- 1. its guard ----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION petty_cash_fund_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'ACTIVO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'petty_cash_fund %: inserted ACTIVO at version 1 (BR-TRE-019)', NEW.name USING ERRCODE = 'check_violation';
    END IF;
    -- BR-TRE-019: an active posting account of the cash group (code under 111) that requires no dimension, no bank account and no
    -- system role names; another fund's account is refused by the unique constraint.
    IF NOT EXISTS (
         SELECT 1 FROM public.account ac
          WHERE ac.tenant_id = NEW.tenant_id AND ac.id = NEW.account_id AND ac.status = 'ACTIVE' AND ac.role = 'POSTING'
            AND ac.code LIKE '111%' AND NOT ac.require_cost_center AND NOT ac.require_business_line AND NOT ac.require_project
            AND NOT EXISTS (SELECT 1 FROM public.bank_account b WHERE b.tenant_id = ac.tenant_id AND b.ledger_account_id = ac.id)
            AND NOT EXISTS (SELECT 1 FROM public.system_account sa WHERE sa.tenant_id = ac.tenant_id AND sa.account_id = ac.id)) THEN
      RAISE EXCEPTION 'petty_cash_fund %: its account is an active posting account under 111 that requires no dimension and no bank account or system role holds (BR-TRE-019)',
        NEW.name USING ERRCODE = 'check_violation';
    END IF;
    IF NOT coalesce((SELECT v.active FROM public.branch v WHERE v.tenant_id = NEW.tenant_id AND v.id = NEW.branch_id FOR SHARE), false) THEN
      RAISE EXCEPTION 'petty_cash_fund %: its branch is active (BR-TRE-019)', NEW.name USING ERRCODE = 'check_violation';
    END IF;
    IF NOT coalesce((SELECT u.active FROM public.app_user u WHERE u.tenant_id = NEW.tenant_id AND u.id = NEW.custodian_user_id FOR SHARE), false) THEN
      RAISE EXCEPTION 'petty_cash_fund %: its custodian is an active user of the company (BR-TRE-019)', NEW.name USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF (to_jsonb(NEW) - ARRAY['name', 'custodian_user_id', 'amount', 'status', 'updated_at', 'updated_by', 'version'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['name', 'custodian_user_id', 'amount', 'status', 'updated_at', 'updated_by', 'version']) THEN
    RAISE EXCEPTION 'petty_cash_fund %: its account, branch and creation never change (BR-TRE-019)', OLD.name USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'petty_cash_fund %: version goes up by one', OLD.name USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'CERRADO' THEN
    RAISE EXCEPTION 'petty_cash_fund %: a closed fund is final (BR-TRE-019)', OLD.name USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'CERRADO' AND public.petty_cash_fund_balance(OLD.tenant_id, OLD.id) <> 0 THEN
    RAISE EXCEPTION 'petty_cash_fund %: a fund closes at a ledger balance of 0 (BR-TRE-019)', OLD.name USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.custodian_user_id IS DISTINCT FROM OLD.custodian_user_id AND NOT coalesce(
       (SELECT u.active FROM public.app_user u WHERE u.tenant_id = NEW.tenant_id AND u.id = NEW.custodian_user_id FOR SHARE), false) THEN
    RAISE EXCEPTION 'petty_cash_fund %: its custodian is an active user of the company (BR-TRE-019)', OLD.name USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER petty_cash_fund_guard_tg BEFORE INSERT OR UPDATE ON petty_cash_fund FOR EACH ROW EXECUTE FUNCTION petty_cash_fund_guard();
CREATE TRIGGER petty_cash_fund_no_delete_tg BEFORE DELETE ON petty_cash_fund FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER petty_cash_fund_no_truncate_tg BEFORE TRUNCATE ON petty_cash_fund FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- 3. the closures of the fund's account ---------------------------------------------------------------------------------------------

-- A system role cannot name a fund's account (the mirror of system_account_bank_guard). Checks only the account a row newly names.
CREATE FUNCTION system_account_fund_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'UPDATE' AND NEW.account_id = OLD.account_id AND NEW.role = OLD.role THEN
    RETURN NEW;
  END IF;
  IF EXISTS (SELECT 1 FROM public.petty_cash_fund f WHERE f.tenant_id = NEW.tenant_id AND f.account_id = NEW.account_id) THEN
    RAISE EXCEPTION 'system_account %: a petty-cash fund holds the account, so no system role names it (BR-TRE-005, BR-TRE-019)', NEW.role
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER system_account_fund_guard_tg BEFORE INSERT OR UPDATE OF account_id, role ON system_account
  FOR EACH ROW EXECUTE FUNCTION system_account_fund_guard();

-- A bank account's ledger account is not a fund's.
CREATE FUNCTION bank_account_fund_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'UPDATE' AND NEW.ledger_account_id = OLD.ledger_account_id THEN
    RETURN NEW;
  END IF;
  IF EXISTS (SELECT 1 FROM public.petty_cash_fund f WHERE f.tenant_id = NEW.tenant_id AND f.account_id = NEW.ledger_account_id) THEN
    RAISE EXCEPTION 'bank_account %: its ledger account is a petty-cash fund''s (BR-TRE-005, BR-TRE-019)', NEW.name
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER bank_account_fund_guard_tg BEFORE INSERT OR UPDATE OF ledger_account_id ON bank_account
  FOR EACH ROW EXECUTE FUNCTION bank_account_fund_guard();

-- The other side of a bank movement is not a fund's account: cash reaches a bank through a document only (BR-TRE-005).
CREATE FUNCTION bank_movement_fund_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.counterpart_account_id IS NOT NULL AND EXISTS (
       SELECT 1 FROM public.petty_cash_fund f WHERE f.tenant_id = NEW.tenant_id AND f.account_id = NEW.counterpart_account_id) THEN
    RAISE EXCEPTION 'bank_movement %: the other side of a movement is not a petty-cash fund''s account (BR-TRE-005, BR-TRE-019)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER bank_movement_fund_guard_tg BEFORE INSERT ON bank_movement
  FOR EACH ROW EXECUTE FUNCTION bank_movement_fund_guard();

-- ---- tenancy and grants ----------------------------------------------------------------------------------------------------------------

ALTER TABLE petty_cash_fund ENABLE ROW LEVEL SECURITY;
ALTER TABLE petty_cash_fund FORCE ROW LEVEL SECURITY;
CREATE POLICY petty_cash_fund_isolation ON petty_cash_fund
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-TRE-034 inserts a fund (status and version take their defaults); UC-TRE-035 changes its name, custodian, amount and status.
GRANT SELECT ON petty_cash_fund TO bba_app;
GRANT INSERT (id, tenant_id, name, account_id, branch_id, custodian_user_id, amount, created_at, created_by, updated_at, updated_by)
  ON petty_cash_fund TO bba_app;
GRANT UPDATE (name, custodian_user_id, amount, status, updated_at, updated_by, version) ON petty_cash_fund TO bba_app;
