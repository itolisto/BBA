-- The personnel annex of a run, frozen at its submission (slice HR-4 stage 1 of T-PRL-HR, V338 parity build, 2026-12-20). Owning module:
-- payroll (package prl.hr). Implements: BR-PRL-081 (submitting an `ORDINARIA` run or an `ANTICIPO` freezes its annex; the review and the
-- approval rebuild it and are refused when it differs), UC-PRL-126 (the stored annex of the latest submission), UC-PRL-021, UC-PRL-048 and
-- UC-PRL-022 (the three calls). Source: docs/decisions/lists/v338/T-PRL-HR.md, HR-4 "Entities"; ASTRA338 L35570-35598. Stamp from HR-4's
-- slot (RUN-3 holds `061500` and T-TRE `061700`), past main's latest at the final rebase. This migration creates one table and restates
-- nothing.
--
-- `payroll_run_annex`. Append-only, as `payroll_hr_declaration`: one row per submission of a run, never changed or deleted (the guard
-- refuses UPDATE and the table refuses DELETE and TRUNCATE), a resubmission after a return writing the next row. `submission` is 1, 2, ...
-- per run; `folio` is the run's number, `-R` and the submission (V338 L35597-35598); `annex` is the frozen object of UC-PRL-126 (names,
-- positions, salaries, recorders: no bank account, no CUI, no IGSS number, no proof); `fingerprint` is the SHA-256 of its canonical lines
-- (64 lower-case hex characters, computed by the application: the same text is rebuilt at the review and the approval and compared);
-- `created_by` and `created_at` are the submitter and the instant. No `version`, `updated_*`: an append-only record with its own who and
-- when (db/SCHEMA_NOTES.md, "Tables without the full standard columns").
--
-- The guard (BEFORE INSERT) proves what the application also keeps: the run is of the tenant (the foreign key), is an `ORDINARIA` run or an
-- `ANTICIPO` (a benefit or complementary run has no annex), the submission is one more than the run's highest, and the folio is the run's
-- number and the submission. It takes the run `FOR NO KEY UPDATE` first, as the run's services do, so two inserts of one run serialise
-- (the unique constraint is the second line). The run's own lock order is unchanged: the period, then the run, then this row.
--
-- Indexes, each for a named query of UseCase-PRL.md:
--   - `payroll_run_annex_run_uq (tenant_id, run_id, submission)`: the latest annex of a run (`ORDER BY submission DESC LIMIT 1`, read
--     backwards, UC-PRL-126, and the review's and approval's comparison), the guard's highest submission, the next submission's uniqueness,
--     and the run's foreign key.
-- A company submits a run a fortnight (a resubmission now and then): a handful of rows a year, no plan beyond this index.

CREATE TABLE payroll_run_annex (
  id          uuid        PRIMARY KEY,
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  run_id      uuid        NOT NULL,
  submission  integer     NOT NULL CONSTRAINT payroll_run_annex_submission_ck CHECK (submission BETWEEN 1 AND 1000),
  folio       text        NOT NULL CONSTRAINT payroll_run_annex_folio_ck CHECK (folio ~ '^NOM-[0-9]{4}-[0-9]{6,7}-R[0-9]{1,4}$'),
  annex       jsonb       NOT NULL CONSTRAINT payroll_run_annex_annex_ck
                            CHECK (jsonb_typeof(annex) = 'object' AND pg_column_size(annex) <= 8388608),
  fingerprint text        NOT NULL CONSTRAINT payroll_run_annex_fingerprint_ck CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
  created_by  uuid        NOT NULL,
  created_at  timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT payroll_run_annex_run_uq UNIQUE (tenant_id, run_id, submission),
  CONSTRAINT payroll_run_annex_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id)
);

-- ---- the guard ------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION payroll_run_annex_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r       record;
  highest integer;
BEGIN
  SELECT number, kind INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.run_id FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_run_annex: the run does not exist' USING ERRCODE = 'foreign_key_violation';
  END IF;
  IF r.kind NOT IN ('ORDINARIA', 'ANTICIPO') THEN
    RAISE EXCEPTION 'payroll_run_annex: only an ordinary run or an advance has an annex (BR-PRL-081)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT coalesce(max(a.submission), 0) INTO highest FROM public.payroll_run_annex a WHERE a.tenant_id = NEW.tenant_id AND a.run_id = NEW.run_id;
  IF NEW.submission IS DISTINCT FROM highest + 1 THEN
    RAISE EXCEPTION 'payroll_run_annex: the submission is one more than the run''s highest (BR-PRL-081)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.folio IS DISTINCT FROM r.number || '-R' || NEW.submission THEN
    RAISE EXCEPTION 'payroll_run_annex: the folio is the run''s number, -R and the submission (BR-PRL-081)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_run_annex_guard_tg BEFORE INSERT ON payroll_run_annex
  FOR EACH ROW EXECUTE FUNCTION payroll_run_annex_guard();

-- ---- append-only ------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION payroll_run_annex_refuse_update() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  RAISE EXCEPTION 'payroll_run_annex: an annex is kept as it was frozen; a resubmission is a new row (BR-PRL-081)' USING ERRCODE = 'check_violation';
END
$$;

CREATE TRIGGER payroll_run_annex_no_update_tg BEFORE UPDATE ON payroll_run_annex
  FOR EACH ROW EXECUTE FUNCTION payroll_run_annex_refuse_update();
CREATE TRIGGER payroll_run_annex_no_delete_tg BEFORE DELETE ON payroll_run_annex
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_run_annex_no_truncate_tg BEFORE TRUNCATE ON payroll_run_annex
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- row-level security and grants ------------------------------------------------------------------------------------------------

ALTER TABLE payroll_run_annex ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_run_annex FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_run_annex_isolation ON payroll_run_annex
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-021 freezes the annex; UC-PRL-126, UC-PRL-048 and UC-PRL-022 read it. Nothing updates or deletes.
GRANT SELECT ON payroll_run_annex TO bba_app;
GRANT INSERT (id, tenant_id, run_id, submission, folio, annex, fingerprint, created_by, created_at) ON payroll_run_annex TO bba_app;
