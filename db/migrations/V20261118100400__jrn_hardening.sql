-- Hardening after the reviews of 2026-11-18 (docs/reviews/2026-11-18-plain-sql.md). Until now these rules lived only in
-- the application; a future module that writes the journal directly, or a bug, could break them. Owning module: ledger
-- (journal, periods), numbering (counters), platform (idempotency keys).
-- Implements: BR-JRN-003 and BR-JRN-011 (manual lines use active posting accounts), BR-JRN-009 (no account that needs a
-- dimension, which a line cannot carry yet), BR-NUM-001 (a number is the one the counter just gave), the standard columns
-- (a period's version goes up by one), and keeps whole tables from being emptied by TRUNCATE, even by the owner.
--
-- A reversal's lines are not checked: a void must stay possible after its account was deactivated (BR-JRN-008).

-- A manual entry's line uses an active posting account that requires no dimension.
CREATE FUNCTION journal_entry_line_account_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_origin text;
  a record;
BEGIN
  SELECT origin INTO v_origin FROM public.journal_entry WHERE tenant_id = NEW.tenant_id AND id = NEW.entry_id;
  IF v_origin = 'REVERSAL' THEN
    RETURN NEW;
  END IF;
  SELECT role, status, require_cost_center OR require_business_line OR require_project AS dimension INTO a
  FROM public.account WHERE tenant_id = NEW.tenant_id AND id = NEW.account_id;
  IF a.role <> 'POSTING' OR a.status <> 'ACTIVE' OR a.dimension THEN
    RAISE EXCEPTION 'journal_entry_line: a manual entry uses active posting accounts that need no dimension (BR-JRN-003, BR-JRN-011, BR-JRN-009)';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER journal_entry_line_account_guard_tg
  BEFORE INSERT ON journal_entry_line
  FOR EACH ROW EXECUTE FUNCTION journal_entry_line_account_guard();

-- An entry's number is the one its counter has just given in this tenant, type and year: TIPO-YYYY-NNNNNN with NNNNNN equal
-- to the counter's last value. Taking the number and inserting the entry happen in one transaction (the counter row stays
-- locked until commit), so nobody else can take that value in between, and the unique number refuses a second use of it.
CREATE FUNCTION journal_entry_number_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_last bigint;
BEGIN
  SELECT last_value INTO v_last FROM public.number_sequence
  WHERE tenant_id = NEW.tenant_id AND type = NEW.type AND year = extract(year FROM NEW.entry_date)::int;
  IF v_last IS NULL OR NEW.number <> NEW.type || '-' || extract(year FROM NEW.entry_date)::int || '-' || lpad(v_last::text, 6, '0') THEN
    RAISE EXCEPTION 'journal_entry: its number must be the one its counter has just given (BR-NUM-001)';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER journal_entry_number_guard_tg
  BEFORE INSERT ON journal_entry
  FOR EACH ROW EXECUTE FUNCTION journal_entry_number_guard();

-- A period's version goes up by exactly one on every change (standard columns, If-Match).
CREATE OR REPLACE FUNCTION accounting_period_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.year <> OLD.year OR NEW.month <> OLD.month THEN
    RAISE EXCEPTION 'accounting_period: id, tenant, year and month never change';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'accounting_period: version goes up by one';
  END IF;
  RETURN NEW;
END
$$;

-- No table of the books is emptied in one statement. Rows of a counter or a period are never deleted (no grant, and these
-- triggers for the owner); idempotency keys are deleted row by row by the purge, so only TRUNCATE is refused there.
CREATE FUNCTION refuse_truncate() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION '%: never truncated', TG_TABLE_NAME;
END
$$;

CREATE FUNCTION refuse_delete() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION '%: a row is never deleted', TG_TABLE_NAME;
END
$$;

CREATE TRIGGER number_sequence_no_truncate_tg BEFORE TRUNCATE ON number_sequence FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
CREATE TRIGGER number_sequence_no_delete_tg BEFORE DELETE ON number_sequence FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER accounting_period_no_truncate_tg BEFORE TRUNCATE ON accounting_period FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
CREATE TRIGGER accounting_period_no_delete_tg BEFORE DELETE ON accounting_period FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER idempotency_key_no_truncate_tg BEFORE TRUNCATE ON idempotency_key FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
