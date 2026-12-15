-- Benefit accounts: opening balances, cash applications of aguinaldo, Bono 14 and severance, and the file's extra fields (slice P4 of track
-- T-PRL, 2026-12-15). Owning module: payroll (package prl). Implements: BR-PRL-048 (one account per employee, benefit and cycle; an opening
-- is recorded by one person and approved by another, and posts nothing), BR-PRL-049 (provisional: the vacation days an account holds),
-- BR-PRL-050 (a cash application: requested, approved by another, paid by a third from an active bank account, voided by someone other than
-- the payer, refused once a 20h run nets it), BR-PRL-036 (rev.: a 20h run pays the statutory amount less the cycle's PAGADA applications),
-- BR-PRL-019 (rev.: the file's extra fields), BR-APR-007, BR-TRE-008, BR-TRE-013. UC-PRL-060..063, UC-PRL-067..072; UC-PRL-003, 005, 006
-- (the fields) and 041 (the employer's IGSS number); UC-PRL-017 (20h nets). Source: docs/decisions/lists/v270/T-PRL.md, P4, "Entities",
-- "Rules" and "Design"; user-approved.
-- Nothing of the ledger's or the bank reference's checks is restated here: V20261214000000 (the orchestrator's registration) already admits
-- the document PAYROLL_BENEFIT_PAYMENT in `journal_entry_document_ck` (origin PAYROLL, type EG, purpose MAIN, as the other two payroll
-- payments) and in `bank_reference_document_kind_ck` (CHEQUE and TRANSFERENCIA); both are the newest text of those constraints.
--
-- The account is a read, with no movement table (BR-PRL-048): approved openings plus the provisions of the closed and paid runs, less 20h's
-- payment lines, the vacation lines and the PAGADA applications. The two tables below are its only stored inputs.
--
-- The opening. `payroll_benefit_opening`: a balance brought from before the system, AGUINALDO, BONO14, VACACION (cents AND days: `days`, in
-- thousandths of a day, exactly for VACACION) or INDEMNIZACION, for one file and the cycle that starts on `cycle_start` (aguinaldo on 1
-- December, Bono 14 on 1 July: `payroll_benefit_opening_cycle_ck`; the file's hire date for INDEMNIZACION, the guard; a vacation cycle on
-- or after the hire date, the guard; the hire anniversary itself is the application's, a leap-day hire having no fixed anniversary). It is
-- recorded PENDIENTE at version 1 by its creator (`recorded_by`), and turns APROBADO or RECHAZADO (with its trimmed reason) once, by a
-- resolver who is not its recorder (`payroll_benefit_opening_sod_ck`, BR-PRL-048: the database keeps it for every writer, the owner role
-- included); after that nothing changes. No approval round: as the staff document (V20261214580000), whose guard it follows, the pair is
-- recorded-by and resolved-by. At most ONE live (PENDIENTE or APROBADO) opening per file, benefit and cycle
-- (`payroll_benefit_opening_live_uq`); a rejected one frees the cycle. An opening posts nothing and never moves the provisions' accounts.
--
-- The application. `payroll_benefit_application`: a request to pay part of an AGUINALDO, BONO14 or INDEMNIZACION cycle's balance in cash
-- (vacation has no cash application: its days are charged to the vacation provision by the run, BR-PRL-050). PENDIENTE, then AUTORIZADA
-- (approved by another holder of payroll_change.approve) or RECHAZADA (with its reason, by someone who did not request it); AUTORIZADA, then
-- PAGADA (by a payer who is neither the requester nor the approver, `payroll_benefit_application_payer_ck`; from an ACTIVE bank account,
-- BR-TRE-008, read FOR SHARE as `payroll_payment_guard` does; with its voucher: `payment_kind` CHEQUE with a number of 1 to 20 digits or
-- TRANSFERENCIA with a reference of 3 to 40 characters, which the application claims in treasury's `bank_reference` registry as
-- `payroll_payment` does (the registry is the application's contract, as it is for the other payments; `payment_reference` here is the
-- voucher's text, as `payroll_payment.transfer_reference`); and with the entry that posted it, `entry_id`); PAGADA, then ANULADA (by
-- someone other than the payer, `payroll_benefit_application_void_ck`, BR-APR-007, BR-TRE-013; with its reason), and only while
-- `netted_run_id` is NULL. `payment_date` is the date of the payment's entry (on or after `application_date`).
-- The bank account of a payment must be active; its currency is GTQ by `bank_account_currency_ck`, so BR-PRL-050's "active GTQ account"
-- needs no second check here.
-- `netted_run_id` is written by the close of a 20h run (kind AGUINALDO or BONO14, the benefit's own) on the PAGADA applications it nets
-- (BR-PRL-036 rev.), and cleared when that run is voided: the guard reads the run FOR SHARE and sets it only on a PAGADA AGUINALDO or
-- BONO14 application whose run has the same kind, ends the application's cycle (its period_end is the day before the cycle's next
-- start) and is CERRADA or PAGADA, and clears it only once that run is ANULADA: the run's void updates the run first and then
-- clears the applications it netted, in the same transaction (lock order: the run, then the applications). A severance application is
-- never netted (no 20h run pays it). Exactly one of the transitions below moves per update, each with its own columns (`allowed` in
-- the guard); every other column is frozen. NOT enforced by the database: that the run holds a payment line of the employee (an
-- application that covers the statutory amount leaves no line, `payroll_run_line_amount_ck` refusing a zero amount) and that the
-- netted amounts add up to the run's payment lines (the application's, the 20h revision's).
-- NOT enforced by the database (the application's, as 20h's entitlement is): that the amount lies within the cycle's balance less the other
-- AUTORIZADA applications (BR-PRL-050), that an INDEMNIZACION application may be asked at any time, capped at the accrued balance (decision D-2,
-- provisional, conflict #41), the accrual of the vacation days (BR-PRL-049) and the posting itself.
-- DEFERRED to UC-PRL-071's migration, with the posting it proves: the agreement between a PAGADA application and its entry EG (the two
-- deferred triggers of db/CLAUDE.md, "document that posts", as `payroll_payment_check_tg` and `journal_entry_payroll_payment_tg`): the
-- debit lines are the benefit's PROVISION_* role on the employee's cost centre and business line and the credit is the bank's ledger
-- account, a shape the posting stage fixes. Until then `entry_id` is a foreign key to `journal_entry` and one entry per application.
--
-- `application_date` is the prototype's `date` (a column named `date` is legal but unfriendly to every tool).
--
-- The file's extra fields (N-44, read with payroll.read): `address`, `phone`, `department`, `section` (texts, not dimensions), `licence_number`,
-- `birth_date` (before the hire date), `gender` and `nationality`, all nullable, all trimmed, with the length checks the table's other texts
-- carry; `gender` is a free text of up to 20 characters (the table has no pattern to follow and the prototype's labels are Spanish words).
-- `payroll_employee_guard` freezes nothing of them; the column grants follow `payment_method`'s (V20261214510100). `partners`' `employee`
-- is untouched. `payroll_settings.employer_igss_number` is the company's employer number at IGSS: digits only, 1 to 20, as the file's own
-- `igss_number`.
--
-- Lock orders. Paying an application: the application, the bank account (FOR SHARE), the bank reference, the posting. Voiding: the
-- application, the posting's void. A 20h run's close: the run, then the employees' PAGADA applications (UPDATE netted_run_id; the preview
-- reads them FOR SHARE); the guard reads the run FOR SHARE, which the closer already holds.
--
-- Indexes, each for a named query of UseCase-PRL.md:
--   - `payroll_benefit_opening_live_uq (tenant_id, payroll_employee_id, benefit, cycle_start) WHERE status IN ('PENDIENTE','APROBADO')`:
--     UC-PRL-061's "one live opening per cycle", UC-PRL-060's read of a file's approved openings and the file's foreign key;
--   - `payroll_benefit_opening_pending_idx (tenant_id, created_at, id) WHERE status = 'PENDIENTE'`: the approvals tray (UC-PRL-062, 063);
--   - `payroll_benefit_application_file_idx (tenant_id, payroll_employee_id, benefit, cycle_start, id)`: UC-PRL-060's applications of a
--     cycle, UC-PRL-067's check of the other AUTORIZADA ones, 20h's read of the file's PAGADA ones and the file's foreign key;
--   - `payroll_benefit_application_tray_idx (tenant_id, status, application_date, id) WHERE status IN ('PENDIENTE','AUTORIZADA')`:
--     UC-PRL-068's list for the approvals tray (PENDIENTE) and Treasury's queue (AUTORIZADA);
--   - `payroll_benefit_application_bank_idx (tenant_id, bank_account_id) WHERE bank_account_id IS NOT NULL`: the bank account's foreign key;
--   - `payroll_benefit_application_entry_uq (tenant_id, entry_id) WHERE entry_id IS NOT NULL`: one application per entry and its foreign key;
--   - `payroll_benefit_application_netted_idx (tenant_id, netted_run_id) WHERE netted_run_id IS NOT NULL`: the run's foreign key and the
--     void of a run clearing the applications it netted.
-- A company has hundreds of files; openings are a one-time load and applications a few a year, so no plan beyond the indexes above.

-- ---- the opening ----------------------------------------------------------------------------------------------------------------------

CREATE TABLE payroll_benefit_opening (
  id                   uuid        PRIMARY KEY,
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  payroll_employee_id  uuid        NOT NULL,
  benefit              text        NOT NULL CONSTRAINT payroll_benefit_opening_benefit_ck
                                     CHECK (benefit IN ('AGUINALDO', 'BONO14', 'VACACION', 'INDEMNIZACION')),
  -- The first day of the cycle the balance belongs to.
  cycle_start          date        NOT NULL,
  -- Cents.
  amount               bigint      NOT NULL CONSTRAINT payroll_benefit_opening_amount_ck CHECK (amount BETWEEN 0 AND 1000000000),
  -- Thousandths of a day: the vacation account's days, and nothing else's.
  days                 bigint      CONSTRAINT payroll_benefit_opening_days_ck CHECK (days BETWEEN 0 AND 1000000),
  reference            text        NOT NULL CONSTRAINT payroll_benefit_opening_reference_ck
                                     CHECK (btrim(reference) = reference AND char_length(reference) BETWEEN 3 AND 160
                                            AND reference !~ '[\x01-\x1f\x7f-\x9f]'),
  status               text        NOT NULL DEFAULT 'PENDIENTE' CONSTRAINT payroll_benefit_opening_status_ck
                                     CHECK (status IN ('PENDIENTE', 'APROBADO', 'RECHAZADO')),
  recorded_by          uuid        NOT NULL,
  resolved_by          uuid,
  resolved_at          timestamptz,
  reject_reason        text        CONSTRAINT payroll_benefit_opening_reason_ck
                                     CHECK (btrim(reject_reason) = reject_reason AND char_length(reject_reason) BETWEEN 1 AND 500
                                            AND reject_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid        NOT NULL,
  updated_at           timestamptz NOT NULL DEFAULT now(),
  updated_by           uuid,
  version              bigint      NOT NULL DEFAULT 1,
  -- The cycles that start on a fixed day: aguinaldo on 1 December, Bono 14 on 1 July (BR-PRL-048).
  CONSTRAINT payroll_benefit_opening_cycle_ck CHECK (
    (benefit = 'AGUINALDO' AND extract(month FROM cycle_start) = 12 AND extract(day FROM cycle_start) = 1)
    OR (benefit = 'BONO14' AND extract(month FROM cycle_start) = 7 AND extract(day FROM cycle_start) = 1)
    OR benefit IN ('VACACION', 'INDEMNIZACION')),
  -- The days of the vacation account, exactly for VACACION.
  CONSTRAINT payroll_benefit_opening_days_shape_ck CHECK ((benefit = 'VACACION') = (days IS NOT NULL)),
  CONSTRAINT payroll_benefit_opening_decision_ck CHECK (
    (status = 'PENDIENTE' AND resolved_by IS NULL AND resolved_at IS NULL AND reject_reason IS NULL)
    OR (status = 'APROBADO' AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL AND reject_reason IS NULL)
    OR (status = 'RECHAZADO' AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL AND reject_reason IS NOT NULL)),
  -- BR-PRL-048: who recorded an opening does not resolve it.
  CONSTRAINT payroll_benefit_opening_sod_ck CHECK (resolved_by IS NULL OR resolved_by <> recorded_by),
  CONSTRAINT payroll_benefit_opening_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_benefit_opening_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id)
);

-- BR-PRL-048: one live opening per file, benefit and cycle; UC-PRL-060's read of the file's openings; the file's foreign key.
CREATE UNIQUE INDEX payroll_benefit_opening_live_uq ON payroll_benefit_opening (tenant_id, payroll_employee_id, benefit, cycle_start)
  WHERE status IN ('PENDIENTE', 'APROBADO');
-- UC-PRL-062, 063: the approvals tray.
CREATE INDEX payroll_benefit_opening_pending_idx ON payroll_benefit_opening (tenant_id, created_at, id) WHERE status = 'PENDIENTE';

CREATE FUNCTION payroll_benefit_opening_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f_hire date;
  own    text[] := ARRAY['status', 'resolved_by', 'resolved_at', 'reject_reason', 'updated_at', 'updated_by', 'version'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    -- The file, held FOR SHARE so its hire date does not move while the opening is written.
    SELECT f.hire_date INTO f_hire FROM public.payroll_employee f
     WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id FOR SHARE;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'payroll_benefit_opening %: its file does not exist', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    IF (NEW.benefit = 'INDEMNIZACION' AND NEW.cycle_start <> f_hire) OR (NEW.benefit = 'VACACION' AND NEW.cycle_start < f_hire) THEN
      RAISE EXCEPTION 'payroll_benefit_opening %: severance counts from the hire date and a vacation cycle starts on or after it (BR-PRL-048)',
        NEW.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR NEW.created_by IS DISTINCT FROM NEW.recorded_by THEN
      RAISE EXCEPTION 'payroll_benefit_opening %: a new opening is PENDIENTE at version 1, recorded by its creator (BR-PRL-048)', NEW.id
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'payroll_benefit_opening %: only the status and the decision''s columns change (BR-PRL-048)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_benefit_opening %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'PENDIENTE' OR NEW.status = 'PENDIENTE' OR NEW.updated_by IS DISTINCT FROM NEW.resolved_by THEN
    RAISE EXCEPTION 'payroll_benefit_opening %: a pending opening is resolved once, by its resolver, and never changes after (BR-PRL-048)',
      OLD.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_benefit_opening_guard_tg BEFORE INSERT OR UPDATE ON payroll_benefit_opening
  FOR EACH ROW EXECUTE FUNCTION payroll_benefit_opening_guard();
CREATE TRIGGER payroll_benefit_opening_no_delete_tg BEFORE DELETE ON payroll_benefit_opening FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_benefit_opening_no_truncate_tg BEFORE TRUNCATE ON payroll_benefit_opening
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the application ------------------------------------------------------------------------------------------------------------------

CREATE TABLE payroll_benefit_application (
  id                   uuid        PRIMARY KEY,
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  payroll_employee_id  uuid        NOT NULL,
  benefit              text        NOT NULL CONSTRAINT payroll_benefit_application_benefit_ck
                                     CHECK (benefit IN ('AGUINALDO', 'BONO14', 'INDEMNIZACION')),
  cycle_start          date        NOT NULL,
  -- Cents.
  amount               bigint      NOT NULL CONSTRAINT payroll_benefit_application_amount_ck CHECK (amount BETWEEN 1 AND 1000000000),
  application_date     date        NOT NULL,
  reference            text        NOT NULL CONSTRAINT payroll_benefit_application_reference_ck
                                     CHECK (btrim(reference) = reference AND char_length(reference) BETWEEN 3 AND 160
                                            AND reference !~ '[\x01-\x1f\x7f-\x9f]'),
  status               text        NOT NULL DEFAULT 'PENDIENTE' CONSTRAINT payroll_benefit_application_status_ck
                                     CHECK (status IN ('PENDIENTE', 'AUTORIZADA', 'PAGADA', 'RECHAZADA', 'ANULADA')),
  proposed_by          uuid        NOT NULL,
  approved_by          uuid,
  approved_at          timestamptz,
  rejected_by          uuid,
  rejected_at          timestamptz,
  reject_reason        text        CONSTRAINT payroll_benefit_application_reason_ck
                                     CHECK (btrim(reject_reason) = reject_reason AND char_length(reject_reason) BETWEEN 1 AND 500
                                            AND reject_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  paid_by              uuid,
  paid_at              timestamptz,
  bank_account_id      uuid,
  -- The voucher: a cheque's number (1 to 20 digits) or a transfer's reference (3 to 40 characters).
  payment_kind         text        CONSTRAINT payroll_benefit_application_kind_ck CHECK (payment_kind IN ('CHEQUE', 'TRANSFERENCIA')),
  payment_reference    text,
  -- The date of the payment's entry.
  payment_date         date,
  entry_id             uuid,
  voided_by            uuid,
  voided_at            timestamptz,
  void_reason          text        CONSTRAINT payroll_benefit_application_void_reason_ck
                                     CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                            AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  -- The 20h run that netted this application from its payment (BR-PRL-036 rev.); cleared when that run is voided.
  netted_run_id        uuid,
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid        NOT NULL,
  updated_at           timestamptz NOT NULL DEFAULT now(),
  updated_by           uuid,
  version              bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_benefit_application_cycle_ck CHECK (
    (benefit = 'AGUINALDO' AND extract(month FROM cycle_start) = 12 AND extract(day FROM cycle_start) = 1)
    OR (benefit = 'BONO14' AND extract(month FROM cycle_start) = 7 AND extract(day FROM cycle_start) = 1)
    OR benefit = 'INDEMNIZACION'),
  -- A benefit's cycle starts on or before the application's date.
  CONSTRAINT payroll_benefit_application_date_ck CHECK (cycle_start <= application_date),
  CONSTRAINT payroll_benefit_application_payment_date_ck CHECK (payment_date IS NULL OR payment_date >= application_date),
  CONSTRAINT payroll_benefit_application_voucher_ck CHECK (
    (payment_kind IS NULL AND payment_reference IS NULL)
    OR (payment_kind = 'CHEQUE' AND payment_reference ~ '^[0-9]{1,20}$')
    OR (payment_kind = 'TRANSFERENCIA' AND btrim(payment_reference) = payment_reference AND char_length(payment_reference) BETWEEN 3 AND 40
        AND payment_reference !~ '[\x01-\x1f\x7f-\x9f]')),
  -- What each status holds (BR-PRL-050); every other column of a status is NULL.
  CONSTRAINT payroll_benefit_application_stage_ck CHECK (
    (status = 'PENDIENTE'
       AND approved_by IS NULL AND approved_at IS NULL AND rejected_by IS NULL AND rejected_at IS NULL AND reject_reason IS NULL
       AND paid_by IS NULL AND paid_at IS NULL AND bank_account_id IS NULL AND payment_kind IS NULL AND payment_reference IS NULL
       AND payment_date IS NULL AND entry_id IS NULL AND voided_by IS NULL AND voided_at IS NULL AND void_reason IS NULL
       AND netted_run_id IS NULL)
    OR (status = 'AUTORIZADA'
       AND approved_by IS NOT NULL AND approved_at IS NOT NULL AND rejected_by IS NULL AND rejected_at IS NULL AND reject_reason IS NULL
       AND paid_by IS NULL AND paid_at IS NULL AND bank_account_id IS NULL AND payment_kind IS NULL AND payment_reference IS NULL
       AND payment_date IS NULL AND entry_id IS NULL AND voided_by IS NULL AND voided_at IS NULL AND void_reason IS NULL
       AND netted_run_id IS NULL)
    OR (status = 'RECHAZADA'
       AND approved_by IS NULL AND approved_at IS NULL AND rejected_by IS NOT NULL AND rejected_at IS NOT NULL AND reject_reason IS NOT NULL
       AND paid_by IS NULL AND paid_at IS NULL AND bank_account_id IS NULL AND payment_kind IS NULL AND payment_reference IS NULL
       AND payment_date IS NULL AND entry_id IS NULL AND voided_by IS NULL AND voided_at IS NULL AND void_reason IS NULL
       AND netted_run_id IS NULL)
    OR (status = 'PAGADA'
       AND approved_by IS NOT NULL AND approved_at IS NOT NULL AND rejected_by IS NULL AND rejected_at IS NULL AND reject_reason IS NULL
       AND paid_by IS NOT NULL AND paid_at IS NOT NULL AND bank_account_id IS NOT NULL AND payment_kind IS NOT NULL
       AND payment_reference IS NOT NULL AND payment_date IS NOT NULL AND entry_id IS NOT NULL
       AND voided_by IS NULL AND voided_at IS NULL AND void_reason IS NULL)
    OR (status = 'ANULADA'
       AND approved_by IS NOT NULL AND approved_at IS NOT NULL AND rejected_by IS NULL AND rejected_at IS NULL AND reject_reason IS NULL
       AND paid_by IS NOT NULL AND paid_at IS NOT NULL AND bank_account_id IS NOT NULL AND payment_kind IS NOT NULL
       AND payment_reference IS NOT NULL AND payment_date IS NOT NULL AND entry_id IS NOT NULL
       AND voided_by IS NOT NULL AND voided_at IS NOT NULL AND void_reason IS NOT NULL AND netted_run_id IS NULL)),
  -- Only a PAGADA aguinaldo or Bono 14 application is netted by a run; a severance one never is (also the stage check above).
  CONSTRAINT payroll_benefit_application_netted_ck CHECK (netted_run_id IS NULL OR benefit IN ('AGUINALDO', 'BONO14')),
  -- BR-PRL-050, BR-APR-007: the approver and the rejecter are not the requester; the payer is neither requester nor approver; the voider
  -- is not the payer. The database keeps them for every writer, the owner role included.
  CONSTRAINT payroll_benefit_application_approver_ck CHECK (approved_by IS NULL OR approved_by <> proposed_by),
  CONSTRAINT payroll_benefit_application_rejecter_ck CHECK (rejected_by IS NULL OR rejected_by <> proposed_by),
  CONSTRAINT payroll_benefit_application_payer_ck CHECK (
    paid_by IS NULL OR (paid_by <> proposed_by AND paid_by IS DISTINCT FROM approved_by)),
  CONSTRAINT payroll_benefit_application_void_ck CHECK (voided_by IS NULL OR voided_by IS DISTINCT FROM paid_by),
  CONSTRAINT payroll_benefit_application_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_benefit_application_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id),
  CONSTRAINT payroll_benefit_application_bank_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT payroll_benefit_application_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id),
  CONSTRAINT payroll_benefit_application_run_fk FOREIGN KEY (tenant_id, netted_run_id) REFERENCES payroll_run (tenant_id, id)
);

CREATE INDEX payroll_benefit_application_file_idx ON payroll_benefit_application (tenant_id, payroll_employee_id, benefit, cycle_start, id);
CREATE INDEX payroll_benefit_application_tray_idx ON payroll_benefit_application (tenant_id, status, application_date, id)
  WHERE status IN ('PENDIENTE', 'AUTORIZADA');
CREATE INDEX payroll_benefit_application_bank_idx ON payroll_benefit_application (tenant_id, bank_account_id) WHERE bank_account_id IS NOT NULL;
CREATE UNIQUE INDEX payroll_benefit_application_entry_uq ON payroll_benefit_application (tenant_id, entry_id) WHERE entry_id IS NOT NULL;
CREATE INDEX payroll_benefit_application_netted_idx ON payroll_benefit_application (tenant_id, netted_run_id) WHERE netted_run_id IS NOT NULL;

CREATE FUNCTION payroll_benefit_application_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f_hire  date;
  active  boolean;
  verified boolean;
  r       record;
  audit   text[] := ARRAY['updated_at', 'updated_by', 'version'];
  allowed text[];
BEGIN
  IF TG_OP = 'INSERT' THEN
    SELECT f.hire_date INTO f_hire FROM public.payroll_employee f
     WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id FOR SHARE;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'payroll_benefit_application %: its file does not exist', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.benefit = 'INDEMNIZACION' AND NEW.cycle_start <> f_hire THEN
      RAISE EXCEPTION 'payroll_benefit_application %: severance counts from the hire date (BR-PRL-048)', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR NEW.created_by IS DISTINCT FROM NEW.proposed_by THEN
      RAISE EXCEPTION 'payroll_benefit_application %: a new application is PENDIENTE at version 1, requested by its creator (BR-PRL-050)',
        NEW.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_benefit_application %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;

  -- The one transition of this update, with the columns it alone may move; every other column is frozen.
  IF NEW.status = OLD.status THEN
    -- The netting by a 20h run (BR-PRL-036 rev.): only netted_run_id moves, on a PAGADA application, from NULL to a run or back.
    IF OLD.status <> 'PAGADA' THEN
      RAISE EXCEPTION 'payroll_benefit_application %: % to % is not a transition (BR-PRL-050)', OLD.id, OLD.status, NEW.status
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.netted_run_id IS NOT DISTINCT FROM OLD.netted_run_id
       OR (NEW.netted_run_id IS NOT NULL AND OLD.netted_run_id IS NOT NULL) THEN
      RAISE EXCEPTION 'payroll_benefit_application %: a PAGADA application is netted by one run, which is cleared before another nets it (BR-PRL-050)',
        OLD.id USING ERRCODE = 'check_violation';
    END IF;
    allowed := ARRAY['netted_run_id'] || audit;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'AUTORIZADA' THEN
    allowed := ARRAY['status', 'approved_by', 'approved_at'] || audit;
    IF NEW.updated_by IS DISTINCT FROM NEW.approved_by THEN
      RAISE EXCEPTION 'payroll_benefit_application %: approved by its approver', OLD.id USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'RECHAZADA' THEN
    allowed := ARRAY['status', 'rejected_by', 'rejected_at', 'reject_reason'] || audit;
    IF NEW.updated_by IS DISTINCT FROM NEW.rejected_by THEN
      RAISE EXCEPTION 'payroll_benefit_application %: rejected by its rejecter', OLD.id USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'AUTORIZADA' AND NEW.status = 'PAGADA' THEN
    allowed := ARRAY['status', 'paid_by', 'paid_at', 'bank_account_id', 'payment_kind', 'payment_reference', 'payment_date', 'entry_id'] || audit;
    IF NEW.updated_by IS DISTINCT FROM NEW.paid_by THEN
      RAISE EXCEPTION 'payroll_benefit_application %: paid by its payer', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    -- BR-TRE-008: paid from an active bank account, held so it is not deactivated while the payment is written.
    SELECT b.active INTO active FROM public.bank_account b WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id FOR SHARE;
    IF active IS DISTINCT FROM true THEN
      RAISE EXCEPTION 'payroll_benefit_application %: paid from an active bank account (BR-TRE-008)', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    -- BR-SUP-023, BR-PAY-015 (as `payroll_payment_guard` for a run): a TRANSFERENCIA goes to an employee whose bank details are verified (the
    -- partner's flag, which a change of the details clears). A CHEQUE needs none.
    IF NEW.payment_kind = 'TRANSFERENCIA' THEN
      SELECT e.bank_verified INTO verified
        FROM public.payroll_employee pe
        JOIN public.employee e ON e.tenant_id = pe.tenant_id AND e.id = pe.employee_id
       WHERE pe.tenant_id = NEW.tenant_id AND pe.id = NEW.payroll_employee_id;
      IF verified IS DISTINCT FROM true THEN
        RAISE EXCEPTION 'payroll_benefit_application %: paid by transfer to an employee with no verified bank details (BR-SUP-023, BR-PAY-015)',
          OLD.id USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  ELSIF OLD.status = 'PAGADA' AND NEW.status = 'ANULADA' THEN
    allowed := ARRAY['status', 'voided_by', 'voided_at', 'void_reason'] || audit;
    IF NEW.updated_by IS DISTINCT FROM NEW.voided_by THEN
      RAISE EXCEPTION 'payroll_benefit_application %: voided by its voider', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PRL-050: once a 20h run nets the application, it stays (the run is voided first, which clears the netting).
    IF OLD.netted_run_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_benefit_application %: a run nets this application, so it is not voided (BR-PRL-050)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'payroll_benefit_application %: % to % is not a transition (BR-PRL-050)', OLD.id, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - allowed) IS DISTINCT FROM (to_jsonb(OLD) - allowed) THEN
    RAISE EXCEPTION 'payroll_benefit_application %: only the columns of its transition change (BR-PRL-050)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;

  IF NEW.status = OLD.status THEN
    -- The netting: the run is the benefit's own 20h run of this cycle, live and past its approval; it is cleared once that run is ANULADA.
    SELECT x.kind, x.status, x.period_end INTO r FROM public.payroll_run x
     WHERE x.tenant_id = NEW.tenant_id AND x.id = coalesce(NEW.netted_run_id, OLD.netted_run_id) FOR SHARE;
    IF NEW.netted_run_id IS NOT NULL THEN
      IF NOT FOUND OR r.kind IS DISTINCT FROM NEW.benefit OR r.status NOT IN ('CERRADA', 'PAGADA')
         OR r.period_end <> (NEW.cycle_start + interval '1 year' - interval '1 day')::date THEN
        RAISE EXCEPTION 'payroll_benefit_application %: netted only by a closed 20h run of its own benefit and cycle (BR-PRL-036)', OLD.id
          USING ERRCODE = 'check_violation';
      END IF;
    ELSIF NOT FOUND OR r.status <> 'ANULADA' THEN
      RAISE EXCEPTION 'payroll_benefit_application %: the netting is cleared when its run is voided (BR-PRL-036)', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_benefit_application_guard_tg BEFORE INSERT OR UPDATE ON payroll_benefit_application
  FOR EACH ROW EXECUTE FUNCTION payroll_benefit_application_guard();
CREATE TRIGGER payroll_benefit_application_no_delete_tg BEFORE DELETE ON payroll_benefit_application
  FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_benefit_application_no_truncate_tg BEFORE TRUNCATE ON payroll_benefit_application
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- isolation and grants -------------------------------------------------------------------------------------------------------------

ALTER TABLE payroll_benefit_opening ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_benefit_opening FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_benefit_opening_isolation ON payroll_benefit_opening
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE payroll_benefit_application ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_benefit_application FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_benefit_application_isolation ON payroll_benefit_application
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-061 records an opening and UC-PRL-062, 063 resolve it; UC-PRL-067 requests an application, UC-PRL-069, 070 resolve it, UC-PRL-071
-- pays it and UC-PRL-072 voids it, and the close and the void of a 20h run set and clear `netted_run_id`. Nothing deletes.
GRANT SELECT ON payroll_benefit_opening TO bba_app;
GRANT INSERT (id, tenant_id, payroll_employee_id, benefit, cycle_start, amount, days, reference, status, recorded_by, created_at, created_by,
  updated_at, updated_by) ON payroll_benefit_opening TO bba_app;
GRANT UPDATE (status, resolved_by, resolved_at, reject_reason, updated_at, updated_by, version) ON payroll_benefit_opening TO bba_app;
GRANT SELECT ON payroll_benefit_application TO bba_app;
GRANT INSERT (id, tenant_id, payroll_employee_id, benefit, cycle_start, amount, application_date, reference, status, proposed_by, created_at,
  created_by, updated_at, updated_by) ON payroll_benefit_application TO bba_app;
GRANT UPDATE (status, approved_by, approved_at, rejected_by, rejected_at, reject_reason, paid_by, paid_at, bank_account_id, payment_kind,
  payment_reference, payment_date, entry_id, voided_by, voided_at, void_reason, netted_run_id, updated_at, updated_by, version)
  ON payroll_benefit_application TO bba_app;

-- ---- the file's extra fields and the employer's IGSS number -----------------------------------------------------------------------------

ALTER TABLE payroll_employee
  ADD COLUMN address text CONSTRAINT payroll_employee_address_ck
    CHECK (btrim(address) = address AND char_length(address) BETWEEN 1 AND 200 AND address !~ '[\x01-\x1f\x7f-\x9f]'),
  ADD COLUMN phone text CONSTRAINT payroll_employee_phone_ck
    CHECK (btrim(phone) = phone AND char_length(phone) BETWEEN 1 AND 30 AND phone !~ '[\x01-\x1f\x7f-\x9f]'),
  ADD COLUMN department text CONSTRAINT payroll_employee_department_ck
    CHECK (btrim(department) = department AND char_length(department) BETWEEN 1 AND 80 AND department !~ '[\x01-\x1f\x7f-\x9f]'),
  ADD COLUMN section text CONSTRAINT payroll_employee_section_ck
    CHECK (btrim(section) = section AND char_length(section) BETWEEN 1 AND 80 AND section !~ '[\x01-\x1f\x7f-\x9f]'),
  ADD COLUMN licence_number text CONSTRAINT payroll_employee_licence_ck
    CHECK (btrim(licence_number) = licence_number AND char_length(licence_number) BETWEEN 1 AND 30 AND licence_number !~ '[\x01-\x1f\x7f-\x9f]'),
  ADD COLUMN birth_date date CONSTRAINT payroll_employee_birth_ck CHECK (birth_date >= DATE '1900-01-01'),
  ADD COLUMN gender text CONSTRAINT payroll_employee_gender_ck
    CHECK (btrim(gender) = gender AND char_length(gender) BETWEEN 1 AND 20 AND gender !~ '[\x01-\x1f\x7f-\x9f]'),
  ADD COLUMN nationality text CONSTRAINT payroll_employee_nationality_ck
    CHECK (btrim(nationality) = nationality AND char_length(nationality) BETWEEN 1 AND 60 AND nationality !~ '[\x01-\x1f\x7f-\x9f]');
-- Born before the hire (a CHECK over two columns of an existing table: added NOT VALID, then validated; every existing row holds NULL).
ALTER TABLE payroll_employee ADD CONSTRAINT payroll_employee_birth_hire_ck CHECK (birth_date IS NULL OR birth_date < hire_date) NOT VALID;
ALTER TABLE payroll_employee VALIDATE CONSTRAINT payroll_employee_birth_hire_ck;

GRANT INSERT (address, phone, department, section, licence_number, birth_date, gender, nationality) ON payroll_employee TO bba_app;
GRANT UPDATE (address, phone, department, section, licence_number, birth_date, gender, nationality) ON payroll_employee TO bba_app;

ALTER TABLE payroll_settings ADD COLUMN employer_igss_number text
  CONSTRAINT payroll_settings_employer_igss_ck CHECK (employer_igss_number ~ '^[0-9]{1,20}$');
GRANT INSERT (employer_igss_number) ON payroll_settings TO bba_app;
GRANT UPDATE (employer_igss_number) ON payroll_settings TO bba_app;
