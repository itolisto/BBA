-- The run's roster fingerprint (slice HR-2 stage 2a of T-PRL-HR, V338 parity build, 2026-12-20). Owning module: payroll (package prl).
-- Implements: BR-PRL-076 (the run's steps check the control is confirmed and the roster the run was computed on is still the roster),
-- BR-PRL-030 (rev.), UC-PRL-017, 020, 021, 048, 022. Retires HR-1's stopgap of V20261219060600__prl_run_computed_at (BR-PRL-071,
-- `PRL_RUN_MOVEMENTS_CHANGED`): the column `computed_at` is dropped (its two column grants go with it; no function, view or trigger names it:
-- `payroll_run_guard` freezes only the columns it names, and `computed_at` was never one of them).
--
-- `payroll_run.roster_fingerprint` is the SHA-256 (64 lower-case hex characters) of the fortnight's roster (BR-PRL-075) the run's lines were
-- computed on. It is written only by the preparation and the recomputation of an `ORDINARIA` run or an `ANTICIPO` (the only kinds the gate
-- covers); a benefit run and a complementary run keep it null. Nullable: a run prepared before this migration has none, and the gate reads that
-- as a roster that changed, so such a draft is recomputed (on a confirmed control) before it can be submitted. No backfill (an update of a run
-- would need the guard's version step) and no index (the column is read with the run's own row).
--
-- Starting text: `payroll_run` as `V20261219050000__prl_run_lots_v338` and the later migrations left it; `payroll_run_guard` is not restated.
-- A separate small guard keeps the column honest, so the large run guard stays as it is: the fingerprint changes only by a recomputation of the
-- draft (BORRADOR to BORRADOR); every other move (the submission, the review, the approval, a return, the payment's moves) keeps it as it was, and
-- a new run is inserted `BORRADOR`. The trigger name sorts after `payroll_run_guard_tg`, so the run's own checks fire first.

ALTER TABLE payroll_run DROP COLUMN computed_at;

ALTER TABLE payroll_run ADD COLUMN roster_fingerprint text;

ALTER TABLE payroll_run ADD CONSTRAINT payroll_run_roster_fingerprint_ck CHECK (
  roster_fingerprint IS NULL OR (kind IN ('ORDINARIA', 'ANTICIPO') AND roster_fingerprint ~ '^[0-9a-f]{64}$'));

GRANT INSERT (roster_fingerprint) ON payroll_run TO bba_app;
GRANT UPDATE (roster_fingerprint) ON payroll_run TO bba_app;

CREATE FUNCTION payroll_run_roster_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.roster_fingerprint IS NOT NULL AND NEW.status <> 'BORRADOR' THEN
      RAISE EXCEPTION 'payroll_run %: a roster fingerprint is written by the preparation of a draft only (BR-PRL-076)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.roster_fingerprint IS DISTINCT FROM OLD.roster_fingerprint AND NOT (OLD.status = 'BORRADOR' AND NEW.status = 'BORRADOR') THEN
    RAISE EXCEPTION 'payroll_run %: the roster fingerprint changes only by a recomputation of the draft (BR-PRL-076)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_run_roster_guard_tg BEFORE INSERT OR UPDATE ON payroll_run
  FOR EACH ROW EXECUTE FUNCTION payroll_run_roster_guard();
