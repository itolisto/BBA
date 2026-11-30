-- The runs of the ledger's weekly balance check, stored (slice 11a-2, designed 2026-11-30, stage 1 built 2026-11-30). Owning module:
-- ledger (package ledger.jrn, the job BalanceCheck). Implements: UseCase-JRN.md, "The weekly balance check" (the user's decision of
-- 2026-11-30 that each run is stored); db/COUNTERS.md C-001 and C-002 (the stored balances and line counts the check compares with
-- the journal lines through account_period_balance_drift()); read by UC-REP-006 ("Verificación semanal", BR-REP-010) through
-- balance_check_run_latest_idx. Tests: TC-REP-006-03, the ledger's half (BalanceDatabaseTest).
--
-- One row per run of the check for one company: when it started (ran_at, the application's clock, never SQL now()), its result
-- (OK, DIFFERENCES or FAILED), the company's account_period_balance rows it compared (rows_checked) and how many rows the drift
-- function returned (differences). A FAILED run (a statement time-out, an error) is written in a second transaction of the same
-- company, with both figures null. The checks below tie the status to the figures, NULL-safe: every branch tests IS NOT NULL first.
--
-- Standard columns: no version, created_by or updated_*: a run is written once by the job (no user) and never edited, like
-- audit_event. History, not only the latest: about 52 rows a year per company, no purge (UseCase-JRN.md).
--
-- Append-only. The application role holds INSERT and SELECT only (no UPDATE, DELETE or TRUNCATE grant), so a stored result cannot be
-- rewritten. The triggers refuse an UPDATE, a DELETE and a TRUNCATE for the owner role too, as on the journal's lines and the
-- approval steps: the coordinator's call (2026-11-30) in the build brief of slice 11a-2 stage 1, where UseCase-JRN.md had "no
-- trigger"; the use case is revised in the same change. refuse_truncate() is V20261118100400's; the update and delete refusal is new
-- here. No definer function.
--
-- Tenancy: tenant_id NOT NULL, RLS enabled and forced, one policy on app_current_tenant() for USING and WITH CHECK (ADR-0004).
--
-- Index: balance_check_run_latest_idx (tenant_id, ran_at DESC, id DESC), the company's last run (UC-REP-006, LIMIT 1) and the history
-- newest first; it also serves the foreign key on tenant_id. At about 52 rows a year per company the read is one index probe; no
-- other query reads the table.

CREATE TABLE balance_check_run (
  id            uuid        PRIMARY KEY DEFAULT uuidv7(),
  tenant_id     uuid        NOT NULL REFERENCES tenant (id),
  ran_at        timestamptz NOT NULL,
  status        text        NOT NULL CONSTRAINT balance_check_run_status_ck CHECK (status IN ('OK', 'DIFFERENCES', 'FAILED')),
  rows_checked  bigint      CONSTRAINT balance_check_run_rows_ck CHECK (rows_checked >= 0),
  differences   integer     CONSTRAINT balance_check_run_differences_ck CHECK (differences >= 0),
  created_at    timestamptz NOT NULL DEFAULT now(),
  -- OK: both figures and no difference; DIFFERENCES: both figures and at least one; FAILED: neither figure.
  CONSTRAINT balance_check_run_figures_ck CHECK (
       (status = 'OK' AND rows_checked IS NOT NULL AND differences IS NOT NULL AND differences = 0)
    OR (status = 'DIFFERENCES' AND rows_checked IS NOT NULL AND differences IS NOT NULL AND differences > 0)
    OR (status = 'FAILED' AND rows_checked IS NULL AND differences IS NULL)
  )
);

ALTER TABLE balance_check_run ENABLE ROW LEVEL SECURITY;
ALTER TABLE balance_check_run FORCE ROW LEVEL SECURITY;

CREATE POLICY balance_check_run_isolation ON balance_check_run
  USING (tenant_id = app_current_tenant())
  WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT, INSERT ON balance_check_run TO bba_app;

CREATE INDEX balance_check_run_latest_idx ON balance_check_run (tenant_id, ran_at DESC, id DESC);

-- A stored run is never changed or removed, for the owner role too, short of disabling the trigger.
CREATE FUNCTION balance_check_run_refuse_change() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'balance_check_run: a stored run is never %', CASE TG_OP WHEN 'UPDATE' THEN 'updated' ELSE 'deleted' END
    USING ERRCODE = 'check_violation';
END
$$;

REVOKE ALL ON FUNCTION balance_check_run_refuse_change() FROM PUBLIC;

CREATE TRIGGER balance_check_run_append_only_tg
  BEFORE UPDATE OR DELETE ON balance_check_run
  FOR EACH ROW EXECUTE FUNCTION balance_check_run_refuse_change();
CREATE TRIGGER balance_check_run_no_truncate_tg
  BEFORE TRUNCATE ON balance_check_run
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();
