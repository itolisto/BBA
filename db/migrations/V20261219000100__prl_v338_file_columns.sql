-- V338 labour-file columns (slice PRL-0 of T-PRL-HR, 2026-12-19). Owning module: payroll. Implements: UC-PRL-003 (open a file),
-- UC-PRL-004, UC-PRL-005 (list and file show them), UC-PRL-006 (the patch takes them, until HR-3 retires it); BR-PRL-070 (the file's
-- contract permissions, ISR method, names and licence status), BR-PRL-019 (the Statement). Docs: docs/decisions/lists/v338/T-PRL-HR.md
-- "PRL-0"; prototype references ASTRA338 L37226-37232, L37393, L37396, L38307-38308, L38607-38608, L38646-38647.
--
-- `payroll_employee` gains, all on the table that already holds RLS and the file's guard (`payroll_employee_guard`, which freezes
-- id, tenant, employee and creation and bars any change to a BAJA file; it does not freeze these columns):
--   - `overtime_allowed`, `productivity_allowed` (boolean NOT NULL): V338's "Conceptos sujetos a autorizacion". Every existing file
--     keeps what it pays today, so the columns are added NOT NULL DEFAULT true (a constant default: no rewrite, no row update, so the
--     guard does not fire, a BAJA file included) and the default is then set to false, V338's unchecked box, for new files.
--   - `isr_method` (text NOT NULL DEFAULT 'AUTOMATICO'): AUTOMATICO (projected by the system, BR-PRL-028) or OPERADOR (typed monthly).
--   - `given_names`, `surnames` (text, both or neither): trimmed one-line texts of 1 to 120 characters; null on existing files.
--   - `licence_status` (text, SI or NO, nullable): NO admits no `licence_number` (a licence number needs status SI or none stated).
-- No new table, no new index (no query filters by these columns: UC-PRL-004's name column reads them for display only), no trigger.
-- Every new column is added with its CHECK in the same statement (a column's own check on a new nullable or defaulted column validates
-- against an empty or constant column, so it needs no NOT VALID); the two cross-column checks are NOT VALID, then VALIDATE.
-- Grants: the application role holds column-level INSERT and UPDATE on this table, so each new column is granted explicitly.

ALTER TABLE payroll_employee
  ADD COLUMN overtime_allowed      boolean NOT NULL DEFAULT true,
  ADD COLUMN productivity_allowed  boolean NOT NULL DEFAULT true,
  ADD COLUMN isr_method            text    NOT NULL DEFAULT 'AUTOMATICO'
    CONSTRAINT payroll_employee_isr_method_ck CHECK (isr_method IN ('AUTOMATICO', 'OPERADOR')),
  ADD COLUMN given_names           text
    CONSTRAINT payroll_employee_given_names_ck
    CHECK (btrim(given_names) = given_names AND char_length(given_names) BETWEEN 1 AND 120 AND given_names !~ '[\x01-\x1f\x7f-\x9f]'),
  ADD COLUMN surnames              text
    CONSTRAINT payroll_employee_surnames_ck
    CHECK (btrim(surnames) = surnames AND char_length(surnames) BETWEEN 1 AND 120 AND surnames !~ '[\x01-\x1f\x7f-\x9f]'),
  ADD COLUMN licence_status        text
    CONSTRAINT payroll_employee_licence_status_ck CHECK (licence_status IN ('SI', 'NO'));

-- From here a new file starts with both permissions off (every existing file kept true above).
ALTER TABLE payroll_employee
  ALTER COLUMN overtime_allowed     SET DEFAULT false,
  ALTER COLUMN productivity_allowed SET DEFAULT false;

ALTER TABLE payroll_employee ADD CONSTRAINT payroll_employee_names_ck
  CHECK ((given_names IS NULL) = (surnames IS NULL)) NOT VALID;
ALTER TABLE payroll_employee VALIDATE CONSTRAINT payroll_employee_names_ck;
ALTER TABLE payroll_employee ADD CONSTRAINT payroll_employee_licence_status_number_ck
  CHECK (licence_status IS DISTINCT FROM 'NO' OR licence_number IS NULL) NOT VALID;
ALTER TABLE payroll_employee VALIDATE CONSTRAINT payroll_employee_licence_status_number_ck;

GRANT INSERT (overtime_allowed, productivity_allowed, isr_method, given_names, surnames, licence_status) ON payroll_employee TO bba_app;
GRANT UPDATE (overtime_allowed, productivity_allowed, isr_method, given_names, surnames, licence_status) ON payroll_employee TO bba_app;
