-- Accounting periods, slice 13a (ADR-0023, accepted 2026-12-08). Owning module: ledger (ledger.per).
-- Implements: BR-PER-006 (the states FUTURE, OPEN, CLOSED), BR-PER-009 (a reopening requested and approved by another holder of
-- period.reopen, until reopen_until), BR-PER-003 as revised; the columns of BR-PER-007's forced close (slice 13b) are added now so
-- the period's shape changes once. UC-PER-001..006.
--
-- 1. accounting_period.status admits FUTURE ("Por abrir"): a month the calendar has not reached. UC-PER-002 inserts the months
--    after the current one FUTURE; the posting (UC-JRN-001 A-open) and the nightly job open them. The column keeps DEFAULT 'OPEN',
--    so the fixtures and seeds that insert periods keep open months.
-- 2. New columns: closed_with_pending, forced and pending_snapshot (a forced close, written by 13b), reopen_until and
--    reopen_request_id (an approved reopening, while open). accounting_period_closed_ck is restated (a forced close has no
--    closed_by and ties the forced and pending flags to CLOSED), and accounting_period_reopen_ck ties the reopening to OPEN.
-- 3. period_reopen_request: a request with its reason, its PERIOD_REOPEN round (subject id: the request's id; V20261209000000),
--    the period's version when it was asked (period_version), and its decision. One PENDIENTE request per period
--    (period_reopen_request_pending_uq). Never deleted.
-- 4. period_setting: the company's December limit (provisional a-60), read by 13b's forced close; no row means the default
--    (31 March of the next year). No endpoint yet.
-- 5. accounting_period_guard replaced (CREATE OR REPLACE, its trigger kept), for every role unless noted:
--    - a period never goes back to FUTURE, and a FUTURE one only opens (never closes);
--    - for every role but the owner (bba_owner, whose fixtures reopen months directly), CLOSED to OPEN only with an APROBADA
--      request of the period asked at the period's present version, naming the request's reopen_until: an approval answers the
--      close it was asked about, never a later one (a later close raises the version). No time is compared: the times are the
--      application's clock (db/CLAUDE.md), and a version says the same without one. The opening of a FUTURE month is not dated
--      by the database either: the application passes its clock's date.
-- 6. Backfill: the OPEN months after the current month of America/Guatemala with no journal entry become FUTURE, so the years
--    opened before 13a follow BR-PER-006. FORCE is lifted on accounting_period and journal_entry for that one statement (a
--    migration lists no tenants under forced RLS) and accounting_period_guard_tg is disabled for it (the guard refuses a return to
--    FUTURE); both are restored before the migration ends (db/CLAUDE.md, "Tenancy"). Tested on a scratch database
--    (PeriodStatesMigrationTest). The migration's own now() decides the current month: it runs once, with no application clock.
--    Like V20261207150300's backfill it writes no audit event and leaves updated_by NULL (the system's change).
--
-- Not guarded at commit: a PERIOD_REOPEN round closed by a direct step leaves its request PENDIENTE (the other subjects' rounds have
-- a deferred agreement check on approval_round; one here would be a ledger trigger on the engine's table, an exception db/CLAUDE.md
-- does not list). The application decides the round and its request in one transaction; the request's guard proves the other way.
--
-- Grants: bba_app updates the new columns of accounting_period (the reopening writes reopen_*, and clears the forced close's
-- columns); inserts requests and updates only their decision; inserts and updates period_setting.

-- ---- 1, 2. accounting_period ----------------------------------------------------------------------------------------------

ALTER TABLE accounting_period
  ADD COLUMN closed_with_pending boolean NOT NULL DEFAULT false,
  ADD COLUMN forced              boolean NOT NULL DEFAULT false,
  ADD COLUMN pending_snapshot    jsonb,
  ADD COLUMN reopen_until        timestamptz,
  ADD COLUMN reopen_request_id   uuid;

ALTER TABLE accounting_period DROP CONSTRAINT accounting_period_status_check;
ALTER TABLE accounting_period ADD CONSTRAINT accounting_period_status_ck
  CHECK (status IN ('FUTURE', 'OPEN', 'CLOSED')) NOT VALID;
ALTER TABLE accounting_period VALIDATE CONSTRAINT accounting_period_status_ck;

-- A closed period says when, and by whom unless the system forced it; an open or future one says neither and carries no forced
-- close's marks. Only a forced close leaves pending items (a person's close is refused while a blocking check fails, BR-PER-008).
ALTER TABLE accounting_period DROP CONSTRAINT accounting_period_closed_ck;
ALTER TABLE accounting_period ADD CONSTRAINT accounting_period_closed_ck CHECK (
  (status = 'CLOSED' AND closed_at IS NOT NULL AND (closed_by IS NOT NULL) <> forced AND (forced OR NOT closed_with_pending))
  OR (status IN ('OPEN', 'FUTURE') AND closed_at IS NULL AND closed_by IS NULL AND NOT forced AND NOT closed_with_pending
      AND pending_snapshot IS NULL)
) NOT VALID;
ALTER TABLE accounting_period VALIDATE CONSTRAINT accounting_period_closed_ck;

-- A reopening's limit and its request go together, and only on an open month (the close clears them, UC-PER-003).
ALTER TABLE accounting_period ADD CONSTRAINT accounting_period_reopen_ck CHECK (
  (reopen_until IS NULL) = (reopen_request_id IS NULL) AND (reopen_until IS NULL OR status = 'OPEN')
) NOT VALID;
ALTER TABLE accounting_period VALIDATE CONSTRAINT accounting_period_reopen_ck;

GRANT UPDATE (closed_with_pending, forced, pending_snapshot, reopen_until, reopen_request_id) ON accounting_period TO bba_app;

-- ---- 3. period_reopen_request ---------------------------------------------------------------------------------------------

CREATE TABLE period_reopen_request (
  id             uuid        PRIMARY KEY,
  tenant_id      uuid        NOT NULL REFERENCES tenant (id),
  period_id      uuid        NOT NULL,
  status         text        NOT NULL DEFAULT 'PENDIENTE'
                             CONSTRAINT period_reopen_request_status_ck CHECK (status IN ('PENDIENTE', 'APROBADA', 'RECHAZADA')),
  reason         text        NOT NULL CONSTRAINT period_reopen_request_reason_ck CHECK (char_length(btrim(reason)) BETWEEN 1 AND 500),
  requested_by   uuid        NOT NULL,
  requested_at   timestamptz NOT NULL,
  -- Its PERIOD_REOPEN round, whose subject id is this request's id.
  round_id       uuid        NOT NULL,
  -- The period's version when the request was made (closed at that version); its approval reopens only that close.
  period_version bigint      NOT NULL,
  decided_by     uuid,
  decided_at     timestamptz,
  reject_reason  text        CONSTRAINT period_reopen_request_reject_reason_ck
                             CHECK (reject_reason IS NULL OR char_length(btrim(reject_reason)) BETWEEN 1 AND 500),
  -- An approval's limit: the start of the 8th day counting the approval's day, America/Guatemala (BR-PER-009).
  reopen_until   timestamptz,
  created_at     timestamptz NOT NULL DEFAULT now(),
  created_by     uuid        NOT NULL,
  updated_at     timestamptz NOT NULL DEFAULT now(),
  updated_by     uuid,
  version        bigint      NOT NULL DEFAULT 1,
  CONSTRAINT period_reopen_request_tenant_id_uq UNIQUE (tenant_id, id),
  -- One request per round; also the round's foreign-key index.
  CONSTRAINT period_reopen_request_round_uq UNIQUE (tenant_id, round_id),
  CONSTRAINT period_reopen_request_period_fk FOREIGN KEY (tenant_id, period_id) REFERENCES accounting_period (tenant_id, id),
  CONSTRAINT period_reopen_request_round_fk FOREIGN KEY (tenant_id, round_id) REFERENCES approval_round (tenant_id, id),
  -- A decision says who and when; a pending request says neither. A rejection has its reason, an approval its limit.
  CONSTRAINT period_reopen_request_decided_ck CHECK (
    (status = 'PENDIENTE' AND decided_by IS NULL AND decided_at IS NULL AND reject_reason IS NULL AND reopen_until IS NULL)
    OR (status = 'APROBADA' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND reject_reason IS NULL
        AND reopen_until IS NOT NULL)
    OR (status = 'RECHAZADA' AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND reject_reason IS NOT NULL
        AND reopen_until IS NULL)
  )
);

-- One pending request per period (BR-PER-009), and the lookup of a period's pending request (UC-PER-001's pendingReopen,
-- UC-PER-004 E5).
CREATE UNIQUE INDEX period_reopen_request_pending_uq ON period_reopen_request (tenant_id, period_id) WHERE status = 'PENDIENTE';
-- The period's foreign key (the guards read a request by its id, the primary key).
CREATE INDEX period_reopen_request_period_idx ON period_reopen_request (tenant_id, period_id);

ALTER TABLE accounting_period ADD CONSTRAINT accounting_period_reopen_request_fk
  FOREIGN KEY (tenant_id, reopen_request_id) REFERENCES period_reopen_request (tenant_id, id);
-- The reopening request's foreign key (a handful of rows per company: only open months carry one).
CREATE INDEX accounting_period_reopen_request_idx ON accounting_period (tenant_id, reopen_request_id)
  WHERE reopen_request_id IS NOT NULL;

ALTER TABLE period_reopen_request ENABLE ROW LEVEL SECURITY;
ALTER TABLE period_reopen_request FORCE ROW LEVEL SECURITY;

CREATE POLICY period_reopen_request_isolation ON period_reopen_request
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT, INSERT ON period_reopen_request TO bba_app;
GRANT UPDATE (status, decided_by, decided_at, reject_reason, reopen_until, updated_at, updated_by, version)
  ON period_reopen_request TO bba_app;

-- BR-PER-009, BR-APR-002, for every role. A request is inserted PENDIENTE at version 1 by its requester, for a CLOSED period at the
-- period's present version, with its own open PERIOD_REOPEN round submitted by the requester. A change decides it once: APROBADA only with its round APPROVED, RECHAZADA only with it
-- REJECTED, never by its requester; everything but the decision stays; the version goes up by one; a decided request never changes.
CREATE FUNCTION period_reopen_request_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p record;
  round_status text;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR NEW.created_by <> NEW.requested_by THEN
      RAISE EXCEPTION 'period_reopen_request: a request is inserted PENDIENTE at version 1 by its requester';
    END IF;
    SELECT status, version INTO p FROM public.accounting_period
     WHERE id = NEW.period_id AND tenant_id = NEW.tenant_id FOR SHARE;
    IF NOT FOUND OR p.status <> 'CLOSED' OR p.version <> NEW.period_version THEN
      RAISE EXCEPTION 'period_reopen_request: only a closed period is asked to reopen, at its present version (BR-PER-009)';
    END IF;
    SELECT status INTO round_status FROM public.approval_round
     WHERE id = NEW.round_id AND tenant_id = NEW.tenant_id AND subject_type = 'PERIOD_REOPEN' AND subject_id = NEW.id;
    IF round_status IS DISTINCT FROM 'OPEN' OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'SUBMIT' AND actor_id = NEW.requested_by) THEN
      RAISE EXCEPTION 'period_reopen_request: a request has its own open PERIOD_REOPEN round, submitted by its requester';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.period_id <> OLD.period_id OR NEW.reason <> OLD.reason
     OR NEW.requested_by <> OLD.requested_by OR NEW.requested_at <> OLD.requested_at OR NEW.round_id <> OLD.round_id
     OR NEW.period_version <> OLD.period_version
     OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'period_reopen_request: only the decision of a request changes';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'period_reopen_request: version goes up by one';
  END IF;
  IF OLD.status <> 'PENDIENTE' OR NEW.status = 'PENDIENTE' THEN
    RAISE EXCEPTION 'period_reopen_request: a pending request is decided once (BR-PER-009)';
  END IF;
  IF NEW.decided_by = NEW.requested_by THEN
    RAISE EXCEPTION 'period_reopen_request: its requester does not decide it (BR-APR-002)';
  END IF;
  SELECT status INTO round_status FROM public.approval_round WHERE id = NEW.round_id AND tenant_id = NEW.tenant_id;
  IF (NEW.status = 'APROBADA' AND round_status IS DISTINCT FROM 'APPROVED')
     OR (NEW.status = 'RECHAZADA' AND round_status IS DISTINCT FROM 'REJECTED')
     OR NOT EXISTS (
       SELECT 1 FROM public.approval_step
        WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND actor_id = NEW.decided_by
          AND kind = CASE NEW.status WHEN 'APROBADA' THEN 'APPROVE' ELSE 'REJECT' END) THEN
    RAISE EXCEPTION 'period_reopen_request: its decision is its round''s, by the same person (BR-APR-001)';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER period_reopen_request_guard_tg
  BEFORE INSERT OR UPDATE ON period_reopen_request
  FOR EACH ROW EXECUTE FUNCTION period_reopen_request_guard();
CREATE TRIGGER period_reopen_request_no_truncate_tg BEFORE TRUNCATE ON period_reopen_request
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
CREATE TRIGGER period_reopen_request_no_delete_tg BEFORE DELETE ON period_reopen_request
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();

-- ---- 4. period_setting ----------------------------------------------------------------------------------------------------

CREATE TABLE period_setting (
  id                    uuid        PRIMARY KEY,
  tenant_id             uuid        NOT NULL REFERENCES tenant (id),
  -- The day of the next year until which December stays open (provisional a-60); a valid day of its month in a leap year
  -- (13b reads 29 February as the 28th in other years).
  december_until_month  integer     NOT NULL DEFAULT 3 CONSTRAINT period_setting_month_ck CHECK (december_until_month BETWEEN 1 AND 12),
  december_until_day    integer     NOT NULL DEFAULT 31 CONSTRAINT period_setting_day_ck CHECK (december_until_day BETWEEN 1 AND 31),
  created_at            timestamptz NOT NULL DEFAULT now(),
  created_by            uuid        NOT NULL,
  updated_at            timestamptz NOT NULL DEFAULT now(),
  updated_by            uuid,
  version               bigint      NOT NULL DEFAULT 1,
  -- The CASE keeps make_date from raising on a month out of range: checks run in name order, this one before the month's.
  CONSTRAINT period_setting_date_ck CHECK (
    CASE WHEN december_until_month BETWEEN 1 AND 12
         THEN december_until_day <= extract(day FROM make_date(2000, december_until_month, 1) + interval '1 month' - interval '1 day')
         ELSE false END
  ),
  -- One row per company; the lookup of 13b's forced close.
  CONSTRAINT period_setting_tenant_key UNIQUE (tenant_id)
);

ALTER TABLE period_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE period_setting FORCE ROW LEVEL SECURITY;

CREATE POLICY period_setting_isolation ON period_setting
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT, INSERT ON period_setting TO bba_app;
GRANT UPDATE (december_until_month, december_until_day, updated_at, updated_by, version) ON period_setting TO bba_app;

-- For every role: inserted at version 1; a change raises the version by one and keeps the row's id, tenant and creation.
CREATE FUNCTION period_setting_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.version <> 1 THEN
      RAISE EXCEPTION 'period_setting: inserted at version 1';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
    RAISE EXCEPTION 'period_setting: id, tenant and creation never change';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'period_setting: version goes up by one';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER period_setting_guard_tg
  BEFORE INSERT OR UPDATE ON period_setting
  FOR EACH ROW EXECUTE FUNCTION period_setting_guard();
CREATE TRIGGER period_setting_no_delete_tg BEFORE DELETE ON period_setting FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER period_setting_no_truncate_tg BEFORE TRUNCATE ON period_setting FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- 5. accounting_period_guard -------------------------------------------------------------------------------------------

-- Which month it is never changes, and the version goes up by one (V20261118100400). Since 13a: a period never goes back to
-- FUTURE and a FUTURE one only opens (BR-PER-006); a closed one reopens, for every role but the owner, only with the approved
-- request of BR-PER-009 that answers this close.
CREATE OR REPLACE FUNCTION accounting_period_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
BEGIN
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.year <> OLD.year OR NEW.month <> OLD.month THEN
    RAISE EXCEPTION 'accounting_period: id, tenant, year and month never change';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'accounting_period: version goes up by one';
  END IF;
  IF NEW.status = 'FUTURE' AND OLD.status <> 'FUTURE' THEN
    RAISE EXCEPTION 'accounting_period: a period never goes back to FUTURE (BR-PER-006)';
  END IF;
  IF OLD.status = 'FUTURE' AND NEW.status = 'CLOSED' THEN
    RAISE EXCEPTION 'accounting_period: a FUTURE period only opens (BR-PER-006)';
  END IF;
  IF OLD.status = 'CLOSED' AND NEW.status = 'OPEN' AND current_user <> 'bba_owner' THEN
    SELECT status, period_id, period_version, reopen_until INTO r FROM public.period_reopen_request
     WHERE id = NEW.reopen_request_id AND tenant_id = NEW.tenant_id;
    IF NOT FOUND OR r.status <> 'APROBADA' OR r.period_id <> NEW.id OR r.period_version <> OLD.version
       OR r.reopen_until IS DISTINCT FROM NEW.reopen_until THEN
      RAISE EXCEPTION 'accounting_period: a closed period reopens only by an approved request that answers its close (BR-PER-009)';
    END IF;
  END IF;
  IF NEW.reopen_request_id IS DISTINCT FROM OLD.reopen_request_id AND NEW.reopen_request_id IS NOT NULL
     AND NOT (OLD.status = 'CLOSED' AND NEW.status = 'OPEN') THEN
    RAISE EXCEPTION 'accounting_period: a reopening request is named only when it reopens the period (BR-PER-009)';
  END IF;
  RETURN NEW;
END
$$;

-- ---- 6. Backfill ----------------------------------------------------------------------------------------------------------

ALTER TABLE accounting_period NO FORCE ROW LEVEL SECURITY;
ALTER TABLE journal_entry NO FORCE ROW LEVEL SECURITY;
ALTER TABLE accounting_period DISABLE TRIGGER accounting_period_guard_tg;

UPDATE accounting_period p
   SET status = 'FUTURE', version = p.version + 1, updated_at = now(), updated_by = NULL
 WHERE p.status = 'OPEN'
   AND p.starts_on > date_trunc('month', (now() AT TIME ZONE 'America/Guatemala'))::date
   AND NOT EXISTS (SELECT 1 FROM journal_entry e WHERE e.tenant_id = p.tenant_id AND e.period_id = p.id);

ALTER TABLE accounting_period ENABLE TRIGGER accounting_period_guard_tg;
ALTER TABLE journal_entry FORCE ROW LEVEL SECURITY;
ALTER TABLE accounting_period FORCE ROW LEVEL SECURITY;
