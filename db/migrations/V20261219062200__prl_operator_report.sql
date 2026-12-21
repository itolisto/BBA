-- The operator's cards and report of a run (slice RUN-5, read-only half, of T-PRL-RUN, V338 parity build, 2026-12-20). Owning module: payroll
-- (package prl.operator). Implements: BR-PRL-062 (before a run is submitted its operator saves a card for each employee it pays and generates
-- the operator report on the current figures), BR-PRL-053 (every card saver, a replaced one too, is a maker of the run, recorded by
-- the guard; so is the report's generator, recorded by the application), UC-PRL-091 (a card), UC-PRL-092 (the report's generation), UC-PRL-093 (its reading). Source: docs/decisions/lists/v338/T-PRL-RUN.md, "RUN-5" (Entities);
-- ASTRA338 L35273-35329, L35927-35929. This migration creates two tables and restates nothing; it follows RUN-4's `062100`.
--
-- `payroll_run_card`. One live row per run and employee (a labour file): the employee's `stamp` at the moment the preparer saved it, and who and
-- when. A second save of the same employee REPLACES the row in place (UPDATE of `stamp`, `saved_by`, `saved_at`: the earlier saver is not kept
-- here, the audit event keeps both; but every saver, the earlier ones too, is a maker of the run and stays one, BR-PRL-053: the guard records them
-- in `payroll_run_maker` (source `CARD`) before the row changes, see below). `stamp` is the lowercase hexadecimal SHA-256 the
-- application computes from the employee's lines and monthly entry (UC-PRL-091 gives the text); whether a card is still current is never stored,
-- the application compares the stamp with the one computed now. A recomputation deletes and rewrites the run's lines and leaves the cards.
-- Not a resource and not append-only: no `version`, `created_*` or `updated_*` (`saved_by` and `saved_at` are its who and when, db/SCHEMA_NOTES.md,
-- "Tables without the full standard columns").
--
-- The guard (BEFORE INSERT OR UPDATE) proves what the application also keeps: the run is of the tenant (the foreign key), is an `ORDINARIA`
-- run in `BORRADOR` of a closing period (`Q2` or `MES`; an advance, a `Q1` run and every other kind have no card) and the employee has a line in
-- it; an update never moves the card to another run or file and never moves `saved_at` back. The run is read `FOR SHARE` (the application holds
-- it `FOR NO KEY UPDATE` after the period, so the guard is the last reader of rows it already holds); the period's kind never changes, so it is
-- read unlocked, which keeps the run-then-period order of the guard from reversing the application's period-then-run. A card is never deleted
-- (the table refuses DELETE and TRUNCATE through `refuse_delete` and `refuse_truncate`, which raise a plain exception, not a `check_violation`).
-- Segregation of duties in the database: on every INSERT and UPDATE the guard writes `payroll_run_maker (tenant_id, run_id, user_id, 'CARD')` for
-- `NEW.saved_by` and, on an UPDATE, for `OLD.saved_by` (`ON CONFLICT DO NOTHING`; the rows are never removed), so a card replaced by a direct
-- statement still leaves its earlier saver barred from reviewing, validating, approving or paying the run (the application records the same row at
-- the save). The role has INSERT on the table, so the guard needs no SECURITY DEFINER.
--
-- `payroll_operator_report`. Append-only except two columns set once: one row per revision of an `ORDINARIA` run or an `ANTICIPO`
-- (BR-PRL-081 covers the same two kinds), `revision` 1, 2, ... per run, `number` the run's number, `-OP` and the revision (V338 L35297), `stamp`
-- the SHA-256 (64 lowercase hex) of the run's lines, the files the roster leaves out and the personnel annex's fingerprint (UC-PRL-092 gives the
-- text), `generated_by` and `generated_at`, and `checked_by` and `checked_at`, set by the submission, both or neither, once. The report holds no
-- copy of the figures: UC-PRL-093 rebuilds what the reviewer reads from the run itself. A run returned to draft keeps its reports; the next
-- submission needs a new revision (the rows stay, V338 deletes them).
--
-- The guards: BEFORE INSERT takes the run `FOR NO KEY UPDATE` (so two inserts of one run serialise; the unique constraint is the second line)
-- and proves the kind, that the run is a `BORRADOR`, that `revision` is one more than the run's highest, the number, and that nothing is checked
-- yet. BEFORE UPDATE allows one change only: `checked_by` and `checked_at` from null to a value, on a run that has left `BORRADOR` (the
-- submission sets them after its status update) and by the report's own generator (`checked_by = generated_by`, the gate's `OTHER_AUTHOR`
-- rule: whoever submits must have generated the report); everything else, the stamp included, is frozen. DELETE and TRUNCATE are refused.
--
-- Indexes, each for a named query of UseCase-PRL.md:
--   - `payroll_run_card_employee_uq (tenant_id, run_id, payroll_employee_id)`: the card of an employee (UC-PRL-091's replacement), the run's
--     cards (UC-PRL-092 E8, UC-PRL-093, the makers of the submission), and the run's foreign key;
--   - `payroll_run_card_file_idx (tenant_id, payroll_employee_id)`: serves the labour file's foreign key only (every foreign key has an index, db/CLAUDE.md; no query reads it);
--   - `payroll_operator_report_run_uq (tenant_id, run_id, revision)`: the latest report of a run (`ORDER BY revision DESC LIMIT 1`, read
--     backwards, UC-PRL-092 and the submission's gate), the guard's highest revision, the next revision's uniqueness, and the run's foreign key.
-- A company submits a run a fortnight: a card per employee (hundreds) and a handful of reports, rewritten rarely; no plan beyond these indexes.
--
-- Lock order (backend/CLAUDE.md, "Payroll"): the period, the run `FOR NO KEY UPDATE`, then these rows. Neither table is read by a guard of
-- another table.

CREATE TABLE payroll_run_card (
  id                  uuid        PRIMARY KEY,
  tenant_id           uuid        NOT NULL REFERENCES tenant (id),
  run_id              uuid        NOT NULL,
  payroll_employee_id uuid        NOT NULL,
  stamp               text        NOT NULL CONSTRAINT payroll_run_card_stamp_ck CHECK (stamp ~ '^[0-9a-f]{64}$'),
  saved_by            uuid        NOT NULL,
  saved_at            timestamptz NOT NULL,
  CONSTRAINT payroll_run_card_employee_uq UNIQUE (tenant_id, run_id, payroll_employee_id),
  CONSTRAINT payroll_run_card_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id),
  CONSTRAINT payroll_run_card_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id)
);

CREATE INDEX payroll_run_card_file_idx ON payroll_run_card (tenant_id, payroll_employee_id);

CREATE TABLE payroll_operator_report (
  id           uuid        PRIMARY KEY,
  tenant_id    uuid        NOT NULL REFERENCES tenant (id),
  run_id       uuid        NOT NULL,
  revision     integer     NOT NULL CONSTRAINT payroll_operator_report_revision_ck CHECK (revision BETWEEN 1 AND 1000),
  number       text        COLLATE "C" NOT NULL CONSTRAINT payroll_operator_report_number_ck CHECK (number ~ '^NOM-[0-9]{4}-[0-9]{6,7}-OP[0-9]{1,4}$'),
  stamp        text        NOT NULL CONSTRAINT payroll_operator_report_stamp_ck CHECK (stamp ~ '^[0-9a-f]{64}$'),
  generated_by uuid        NOT NULL,
  generated_at timestamptz NOT NULL,
  checked_by   uuid,
  checked_at   timestamptz,
  CONSTRAINT payroll_operator_report_checked_ck CHECK ((checked_by IS NULL) = (checked_at IS NULL)),
  CONSTRAINT payroll_operator_report_run_uq UNIQUE (tenant_id, run_id, revision),
  CONSTRAINT payroll_operator_report_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id)
);

-- ---- the card's guard -----------------------------------------------------------------------------------------------------------

CREATE FUNCTION payroll_run_card_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
  p record;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.run_id <> OLD.run_id OR NEW.payroll_employee_id <> OLD.payroll_employee_id THEN
      RAISE EXCEPTION 'payroll_run_card: a card''s run and file never change (BR-PRL-062)' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.saved_at < OLD.saved_at THEN
      RAISE EXCEPTION 'payroll_run_card: a new save does not move saved_at back (BR-PRL-062)' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  SELECT kind, status, period_id INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.run_id FOR SHARE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_run_card: the run does not exist' USING ERRCODE = 'foreign_key_violation';
  END IF;
  -- BR-PRL-053: every saver of a card is a maker of the run, and a replaced card keeps its earlier saver as one (never removed).
  INSERT INTO public.payroll_run_maker (tenant_id, run_id, user_id, source, created_at)
    VALUES (NEW.tenant_id, NEW.run_id, NEW.saved_by, 'CARD', now()) ON CONFLICT DO NOTHING;
  IF TG_OP = 'UPDATE' THEN
    INSERT INTO public.payroll_run_maker (tenant_id, run_id, user_id, source, created_at)
      VALUES (OLD.tenant_id, OLD.run_id, OLD.saved_by, 'CARD', now()) ON CONFLICT DO NOTHING;
  END IF;
  IF r.kind <> 'ORDINARIA' THEN
    RAISE EXCEPTION 'payroll_run_card: only an ordinary run has cards (BR-PRL-062)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT kind INTO p FROM public.payroll_period WHERE tenant_id = NEW.tenant_id AND id = r.period_id;
  IF p.kind IS NULL OR p.kind NOT IN ('Q2', 'MES') THEN
    RAISE EXCEPTION 'payroll_run_card: only a run of a closing period (Q2 or MES) has cards (BR-PRL-062)' USING ERRCODE = 'check_violation';
  END IF;
  IF r.status <> 'BORRADOR' THEN
    RAISE EXCEPTION 'payroll_run_card: a card is written only while the run is a draft (BR-PRL-062)' USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.payroll_run_line l
                  WHERE l.tenant_id = NEW.tenant_id AND l.run_id = NEW.run_id AND l.payroll_employee_id = NEW.payroll_employee_id) THEN
    RAISE EXCEPTION 'payroll_run_card: the employee has no line in the run (BR-PRL-062)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_run_card_guard_tg BEFORE INSERT OR UPDATE ON payroll_run_card
  FOR EACH ROW EXECUTE FUNCTION payroll_run_card_guard();
CREATE TRIGGER payroll_run_card_no_delete_tg BEFORE DELETE ON payroll_run_card
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_run_card_no_truncate_tg BEFORE TRUNCATE ON payroll_run_card
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the report's guards --------------------------------------------------------------------------------------------------------

CREATE FUNCTION payroll_operator_report_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r       record;
  highest integer;
BEGIN
  IF TG_OP = 'INSERT' THEN
    SELECT number, kind, status INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.run_id FOR NO KEY UPDATE;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'payroll_operator_report: the run does not exist' USING ERRCODE = 'foreign_key_violation';
    END IF;
    IF r.kind NOT IN ('ORDINARIA', 'ANTICIPO') THEN
      RAISE EXCEPTION 'payroll_operator_report: only an ordinary run or an advance has an operator report (BR-PRL-062)' USING ERRCODE = 'check_violation';
    END IF;
    IF r.status <> 'BORRADOR' THEN
      RAISE EXCEPTION 'payroll_operator_report: a report is generated only while the run is a draft (BR-PRL-062)' USING ERRCODE = 'check_violation';
    END IF;
    SELECT coalesce(max(o.revision), 0) INTO highest FROM public.payroll_operator_report o WHERE o.tenant_id = NEW.tenant_id AND o.run_id = NEW.run_id;
    IF NEW.revision IS DISTINCT FROM highest + 1 THEN
      RAISE EXCEPTION 'payroll_operator_report: the revision is one more than the run''s highest (BR-PRL-062)' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.number IS DISTINCT FROM r.number || '-OP' || NEW.revision::text THEN
      RAISE EXCEPTION 'payroll_operator_report: the number is the run''s number, -OP and the revision (BR-PRL-062)' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.checked_by IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_operator_report: a new report is not checked yet (BR-PRL-062)' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- UPDATE: the checked columns are set once, by the submission, on a run that has left its draft; nothing else changes.
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.run_id <> OLD.run_id OR NEW.revision <> OLD.revision
     OR NEW.number <> OLD.number OR NEW.stamp <> OLD.stamp OR NEW.generated_by <> OLD.generated_by OR NEW.generated_at <> OLD.generated_at THEN
    RAISE EXCEPTION 'payroll_operator_report: a report is kept as it was generated; only its check is set (BR-PRL-062)' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.checked_by IS NOT NULL OR NEW.checked_by IS NULL THEN
    RAISE EXCEPTION 'payroll_operator_report: the check is set once (BR-PRL-062)' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.checked_by IS DISTINCT FROM OLD.generated_by THEN
    RAISE EXCEPTION 'payroll_operator_report: a report is checked by the user who generated it (BR-PRL-062)' USING ERRCODE = 'check_violation';
  END IF;
  SELECT status INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.run_id FOR SHARE;
  IF NOT FOUND OR r.status = 'BORRADOR' THEN
    RAISE EXCEPTION 'payroll_operator_report: a report is checked by the submission, once the run has left its draft (BR-PRL-062)'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_operator_report_guard_tg BEFORE INSERT OR UPDATE ON payroll_operator_report
  FOR EACH ROW EXECUTE FUNCTION payroll_operator_report_guard();
CREATE TRIGGER payroll_operator_report_no_delete_tg BEFORE DELETE ON payroll_operator_report
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_operator_report_no_truncate_tg BEFORE TRUNCATE ON payroll_operator_report
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- row-level security and grants ------------------------------------------------------------------------------------------------

ALTER TABLE payroll_run_card ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_run_card FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_run_card_isolation ON payroll_run_card
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE payroll_operator_report ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_operator_report FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_operator_report_isolation ON payroll_operator_report
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-091 inserts a card and replaces it (three columns); UC-PRL-092 inserts a report and the submission sets its two checked columns.
-- Nothing deletes.
GRANT SELECT ON payroll_run_card TO bba_app;
GRANT INSERT (id, tenant_id, run_id, payroll_employee_id, stamp, saved_by, saved_at) ON payroll_run_card TO bba_app;
GRANT UPDATE (stamp, saved_by, saved_at) ON payroll_run_card TO bba_app;
GRANT SELECT ON payroll_operator_report TO bba_app;
GRANT INSERT (id, tenant_id, run_id, revision, number, stamp, generated_by, generated_at) ON payroll_operator_report TO bba_app;
GRANT UPDATE (checked_by, checked_at) ON payroll_operator_report TO bba_app;
