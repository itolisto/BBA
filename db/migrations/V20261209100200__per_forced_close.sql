-- The forced close and its warnings, slice 13b stage 3 (ADR-0023, accepted 2026-12-08). Owning module: ledger (ledger.per).
-- Implements: BR-PER-007 (the system closes a month two back, a reopening past its limit and December past its date, marking it
-- forced and, with what failed, closed_with_pending and pending_snapshot), BR-PER-009 (only the approval sets a reopening's limit
-- and only a close clears it), BR-PER-010 (the warning emails, sent once each). UC-PER-003 A3 (the system's forced close) and A4
-- (the warnings), UseCase-PER.md "The nightly pass".
--
-- 1. accounting_period_guard replaced (CREATE OR REPLACE, its trigger kept). What V20261209000100 checked stays; for every role but
--    the owner (bba_owner, whose fixtures write periods directly, as for the reopening there) it adds:
--    - a forced close is the system's: it names no person (closed_by and updated_by NULL; a person's close sets both);
--    - reopen_until and reopen_request_id change only when the month reopens (CLOSED to OPEN, the approval, checked there) or
--      closes (OPEN to CLOSED, which clears both: accounting_period_reopen_ck then holds them NULL); never while it stays open;
--    - forced, closed_with_pending and pending_snapshot change only with a close (OPEN to CLOSED) or a reopening (CLOSED to OPEN,
--      which clears them: accounting_period_closed_ck); a person's close sets none of them (closed_by set, forced false, the check
--      already ties them) and pending_snapshot comes only with a forced close;
--    - a CLOSED month is not written while it stays CLOSED: the forced close writes only OPEN months, so a pending reopening
--      request (asked at the closed month's version, BR-PER-009) is never outlived by a change of that version (UseCase-PER.md's
--      open point of 13a, closed here).
-- 2. accounting_period_insert_guard (new, BEFORE INSERT; db-reviewer 2026-12-08): the guard above fires on updates only, and
--    bba_app may insert periods (UC-PER-002). For every role but the owner a new period is OPEN or FUTURE and carries nothing of a
--    close or a reopening, so no insert sets a reopening's limit or a forced close's marks without their paths.
-- 3. period_close_warning: one row per company, month and kind of warning (DAY_20, LAST_DAY) once its emails are queued
--    (BR-PER-010). The job inserts it with ON CONFLICT DO NOTHING in the transaction that queues the emails, so two passes, or one
--    run again after a restart, queue them once. Append-only: no update or delete grant, and a guard refuses both. Without the
--    standard columns (db/CLAUDE.md): a marker row written once by the job, keyed by what it deduplicates (as item_code_counter),
--    with created_at only; the job is the system, so there is no person for created_by.
--
-- The forced close's candidates (`status = 'OPEN' AND (starts_on < :previous OR reopen_until <= :now)` of one company, oldest
-- first) are read through accounting_period_tenant_month_uq (tenant_id, year, month): a company has 12 to 60 periods, so no new
-- index. No backfill: the rows of 13a hold no reopening outside an approval, and no forced close was written before this slice.

-- ---- 1. accounting_period_guard -------------------------------------------------------------------------------------------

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
  IF current_user <> 'bba_owner' THEN
    -- Since slice 13b: a reopening's limit is set by the approval and cleared by a close, never moved in between.
    IF (NEW.reopen_until, NEW.reopen_request_id) IS DISTINCT FROM (OLD.reopen_until, OLD.reopen_request_id)
       AND NOT (OLD.status = 'CLOSED' AND NEW.status = 'OPEN')
       AND NOT (OLD.status = 'OPEN' AND NEW.status = 'CLOSED') THEN
      RAISE EXCEPTION 'accounting_period: a reopening''s limit is set by its approval and cleared by a close (BR-PER-009)';
    END IF;
    -- The forced close's marks come with a close and go with a reopening.
    IF (NEW.forced, NEW.closed_with_pending, NEW.pending_snapshot) IS DISTINCT FROM
         (OLD.forced, OLD.closed_with_pending, OLD.pending_snapshot)
       AND NOT (OLD.status = 'OPEN' AND NEW.status = 'CLOSED')
       AND NOT (OLD.status = 'CLOSED' AND NEW.status = 'OPEN') THEN
      RAISE EXCEPTION 'accounting_period: a forced close''s marks are written only by the close (BR-PER-007)';
    END IF;
    IF NEW.pending_snapshot IS NOT NULL AND NOT NEW.forced THEN
      RAISE EXCEPTION 'accounting_period: only a forced close keeps what was pending (BR-PER-007)';
    END IF;
    IF NEW.forced AND NOT OLD.forced AND (NEW.closed_by IS NOT NULL OR NEW.updated_by IS NOT NULL OR NEW.pending_snapshot IS NULL) THEN
      RAISE EXCEPTION 'accounting_period: a forced close is the system''s and keeps what it found (BR-PER-007)';
    END IF;
    IF OLD.status = 'CLOSED' AND NEW.status = 'CLOSED' THEN
      RAISE EXCEPTION 'accounting_period: a closed period is not written while it stays closed (BR-PER-007, BR-PER-009)';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- ---- 2. accounting_period_insert_guard ------------------------------------------------------------------------------------

CREATE FUNCTION accounting_period_insert_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF current_user <> 'bba_owner' AND (NEW.status NOT IN ('OPEN', 'FUTURE') OR NEW.closed_at IS NOT NULL
     OR NEW.closed_by IS NOT NULL OR NEW.forced OR NEW.closed_with_pending OR NEW.pending_snapshot IS NOT NULL
     OR NEW.reopen_until IS NOT NULL OR NEW.reopen_request_id IS NOT NULL) THEN
    RAISE EXCEPTION 'accounting_period: a new period is open or future, with nothing of a close or a reopening (BR-PER-006, BR-PER-007, BR-PER-009)';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER accounting_period_insert_guard_tg BEFORE INSERT ON accounting_period
  FOR EACH ROW EXECUTE FUNCTION accounting_period_insert_guard();

-- ---- 3. period_close_warning ----------------------------------------------------------------------------------------------

CREATE TABLE period_close_warning (
  tenant_id  uuid        NOT NULL REFERENCES tenant (id),
  period_id  uuid        NOT NULL,
  kind       text        NOT NULL CONSTRAINT period_close_warning_kind_ck CHECK (kind IN ('DAY_20', 'LAST_DAY')),
  -- The job's clock, not the database's (db/CLAUDE.md): the day it was sent for.
  sent_on    date        NOT NULL,
  -- How many holders of period.close the emails went to (0 when the company had none).
  recipients integer     NOT NULL CONSTRAINT period_close_warning_recipients_ck CHECK (recipients >= 0),
  created_at timestamptz NOT NULL DEFAULT now(),
  -- One row per company, month and kind: the job's idempotency, and the period's foreign-key index (it starts with tenant, period).
  CONSTRAINT period_close_warning_pkey PRIMARY KEY (tenant_id, period_id, kind),
  CONSTRAINT period_close_warning_period_fk FOREIGN KEY (tenant_id, period_id) REFERENCES accounting_period (tenant_id, id)
);

ALTER TABLE period_close_warning ENABLE ROW LEVEL SECURITY;
ALTER TABLE period_close_warning FORCE ROW LEVEL SECURITY;

CREATE POLICY period_close_warning_isolation ON period_close_warning
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT, INSERT ON period_close_warning TO bba_app;

CREATE FUNCTION period_close_warning_written_once() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'period_close_warning: a warning is written once (BR-PER-010)';
END
$$;

CREATE TRIGGER period_close_warning_no_update_tg BEFORE UPDATE ON period_close_warning
  FOR EACH ROW EXECUTE FUNCTION period_close_warning_written_once();
CREATE TRIGGER period_close_warning_no_delete_tg BEFORE DELETE ON period_close_warning
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER period_close_warning_no_truncate_tg BEFORE TRUNCATE ON period_close_warning
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
