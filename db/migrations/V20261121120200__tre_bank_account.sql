-- The company's bank accounts. Owning module: treasury. Implements: UC-TRE-001..004; BR-TRE-002 (quetzales only for now; one
-- posting asset account per bank account; a number once per bank), BR-TRE-003 (never deleted, only deactivated).
--
-- The prototype has no bank-account master: a "bank account" there is a ledger account picked by its name (UseCase-TRE.md,
-- parity). Here a bank account names the posting account its movements are booked on, and no other bank account may name it.
-- Its balance and movements are that account's, read from the reports. Standard columns; the version goes up by one.

CREATE TABLE bank_account (
  id                 uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id          uuid        NOT NULL REFERENCES tenant (id),
  name               text        NOT NULL CONSTRAINT bank_account_name_ck
                                   CHECK (btrim(name) = name AND char_length(name) BETWEEN 1 AND 80 AND name !~ '[\x01-\x1f\x7f-\x9f]'),
  bank_name          text        NOT NULL CONSTRAINT bank_account_bank_name_ck
                                   CHECK (btrim(bank_name) = bank_name AND char_length(bank_name) BETWEEN 1 AND 80
                                          AND bank_name !~ '[\x01-\x1f\x7f-\x9f]'),
  account_type       text        NOT NULL CONSTRAINT bank_account_type_ck CHECK (account_type IN ('MONETARIA', 'AHORRO')),
  -- Digits, with spaces or dashes between them, as the bank prints it.
  account_number     text        NOT NULL CONSTRAINT bank_account_number_ck
                                   CHECK (account_number ~ '^[0-9]([0-9 -]{0,28}[0-9])?$'),
  currency           text        NOT NULL DEFAULT 'GTQ' CONSTRAINT bank_account_currency_ck CHECK (currency = 'GTQ'),
  ledger_account_id  uuid        NOT NULL,
  active             boolean     NOT NULL DEFAULT true,
  created_at         timestamptz NOT NULL DEFAULT now(),
  created_by         uuid,
  updated_at         timestamptz NOT NULL DEFAULT now(),
  updated_by         uuid,
  version            bigint      NOT NULL DEFAULT 1,
  CONSTRAINT bank_account_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT bank_account_ledger_account_fk FOREIGN KEY (tenant_id, ledger_account_id) REFERENCES account (tenant_id, id)
);

-- BR-TRE-002: among the active bank accounts, one per ledger account, and a number once per bank whatever the spaces and dashes
-- or the case of the bank's name. A closed (inactive) account frees both, so a reopened relationship can be registered again.
CREATE UNIQUE INDEX bank_account_ledger_account_uq ON bank_account (tenant_id, ledger_account_id) WHERE active;
CREATE UNIQUE INDEX bank_account_number_uq
  ON bank_account (tenant_id, lower(bank_name), translate(account_number, ' -', '')) WHERE active;
-- The foreign key to the ledger account.
CREATE INDEX bank_account_ledger_account_idx ON bank_account (tenant_id, ledger_account_id);
-- The default sort of UC-TRE-001.
CREATE INDEX bank_account_name_idx ON bank_account (tenant_id, name, id);

-- id, tenant and currency never change; the version goes up by one; the ledger account is a posting asset account (BR-TRE-002),
-- checked here as a last line behind the application's field errors.
CREATE FUNCTION bank_account_guard() RETURNS trigger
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
    IF NEW.ledger_account_id = OLD.ledger_account_id THEN
      RETURN NEW;
    END IF;
  END IF;
  SELECT role, family INTO a FROM public.account WHERE tenant_id = NEW.tenant_id AND id = NEW.ledger_account_id;
  IF a.role IS DISTINCT FROM 'POSTING' OR a.family IS DISTINCT FROM 'ASSET' THEN
    RAISE EXCEPTION 'bank_account %: the ledger account is a posting asset account (BR-TRE-002)', NEW.name
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER bank_account_guard_tg BEFORE INSERT OR UPDATE ON bank_account FOR EACH ROW EXECUTE FUNCTION bank_account_guard();
CREATE TRIGGER bank_account_no_delete_tg BEFORE DELETE ON bank_account FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER bank_account_no_truncate_tg BEFORE TRUNCATE ON bank_account FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE bank_account ENABLE ROW LEVEL SECURITY;
ALTER TABLE bank_account FORCE ROW LEVEL SECURITY;
CREATE POLICY bank_account_isolation ON bank_account
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON bank_account TO bba_app;
GRANT INSERT (id, tenant_id, name, bank_name, account_type, account_number, currency, ledger_account_id, active, created_at,
  created_by, updated_at, updated_by) ON bank_account TO bba_app;
GRANT UPDATE (name, bank_name, account_type, account_number, ledger_account_id, active, updated_at, updated_by, version)
  ON bank_account TO bba_app;

-- The bankName sort of UC-TRE-001 (db-reviewer 2026-11-21, W5).
CREATE INDEX bank_account_bank_idx ON bank_account (tenant_id, bank_name, name, id);
