-- Accounting periods. Owning module: ledger (ledger.per).
-- Implements: BR-PER-001 (the twelve calendar months), BR-PER-002 and BR-PER-003 (close and reopen), BR-PER-004
-- (a year is opened explicitly); UC-PER-001..004.
--
-- starts_on and ends_on are computed from year and month by the database, so they cannot drift from them.
-- The application role may update only what a close or a reopen changes. It needs an UPDATE privilege for
-- SELECT ... FOR SHARE too, which is how a posting holds its period open while it runs (UC-JRN-001, step 8): a
-- close takes the row exclusively, so it waits for postings in flight and later postings see it closed.
-- A period is never deleted (no DELETE privilege).

CREATE TABLE accounting_period (
  id          uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  year        integer     NOT NULL CHECK (year BETWEEN 2000 AND 2999),
  month       integer     NOT NULL CHECK (month BETWEEN 1 AND 12),
  starts_on   date        NOT NULL GENERATED ALWAYS AS (make_date(year, month, 1)) STORED,
  ends_on     date        NOT NULL GENERATED ALWAYS AS ((make_date(year, month, 1) + interval '1 month' - interval '1 day')::date) STORED,
  status      text        NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'CLOSED')),
  closed_at   timestamptz,
  closed_by   uuid,
  created_at  timestamptz NOT NULL DEFAULT now(),
  created_by  uuid,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  updated_by  uuid,
  version     bigint      NOT NULL DEFAULT 1,
  -- Serves the list of a year in month order and the lookup of the period of a date (UC-PER-001, UC-JRN-001).
  CONSTRAINT accounting_period_tenant_month_uq UNIQUE (tenant_id, year, month),
  CONSTRAINT accounting_period_tenant_id_uq UNIQUE (tenant_id, id),
  -- A closed period says when and by whom; an open one says neither.
  CONSTRAINT accounting_period_closed_ck CHECK (
    (status = 'CLOSED' AND closed_at IS NOT NULL AND closed_by IS NOT NULL)
    OR (status = 'OPEN' AND closed_at IS NULL AND closed_by IS NULL)
  )
);

ALTER TABLE accounting_period ENABLE ROW LEVEL SECURITY;
ALTER TABLE accounting_period FORCE ROW LEVEL SECURITY;

CREATE POLICY accounting_period_isolation ON accounting_period
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT, INSERT ON accounting_period TO bba_app;
GRANT UPDATE (status, closed_at, closed_by, updated_at, updated_by, version) ON accounting_period TO bba_app;

-- Which month it is, and its dates, never change; the guard holds even for the owner role.
CREATE FUNCTION accounting_period_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.year <> OLD.year OR NEW.month <> OLD.month THEN
    RAISE EXCEPTION 'accounting_period: id, tenant, year and month never change';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER accounting_period_guard_tg
  BEFORE UPDATE ON accounting_period
  FOR EACH ROW EXECUTE FUNCTION accounting_period_guard();
