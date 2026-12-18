-- Pay changes, standing concepts, loans, the IGSS opt-in and staff documents (slice P3 of track T-PRL, 2026-12-14). Owning module: payroll
-- (package prl). Implements: BR-PRL-042 (a pay change is proposed and approved by another holder of payroll_change.approve, through a
-- one-step PAYROLL_CHANGE round; one pending change per employee; its date is the 1st or the 16th), BR-PRL-043 (the approved change writes
-- the standing concept or the loan; an amount of 0 ends a concept), BR-PRL-046 (the loan: its instalment is at least a 24th and at most a
-- 5th of the principal, rounded up), BR-PRL-046 too (a loan's balance goes down at a run's close and is restored by its void), BR-PRL-045 (the IGSS
-- opt-in of the incentive, R-38), BR-PRL-047 (a staff document is recorded by one person and resolved by another), BR-PRL-023 (the period's
-- validator sees the documents' days), BR-PRL-026 and BR-PRL-030 (the lines' kinds and the totals). UC-PRL-051..059. Source:
-- docs/decisions/lists/v270/T-PRL.md, P3, "Entities" and "Design"; user-approved.
-- After V20261214570000 (A3, slice 20f removed), whose text of every object restated here is the starting point. The registration migration of the orchestrator
-- (V20261214000000) already admits the approval subject PAYROLL_CHANGE with one step and the roles PAYROLL_COMMISSIONS, EMPLOYEE_LOANS and
-- ASSOCIATION_FEES_PAYABLE; nothing of the ledger's, the approval's or the bank reference's checks is restated here.
--
-- The change. `payroll_pay_change` holds a proposal: SUELDO, COMISION, BONO_EXTRA, INCENTIVO_PRODUCTIVIDAD, COTIZACION_INCENTIVO, PRESTAMO or
-- CUOTA_ASOCIACION, for one file, from a date that is the 1st or the 16th (`payroll_pay_change_effective_ck`), with its support (3 to 160
-- characters). `amount` is the monthly figure (the loan's instalment for a PRESTAMO, 0 for a COTIZACION_INCENTIVO, whose answer is `opt_in`);
-- `principal` is a loan's and nothing else's; `agreement` and `indicator` are the productivity incentive's and nothing else's
-- (`payroll_pay_change_shape_ck`). At most ONE change per file is PENDIENTE (`payroll_pay_change_pending_uq`).
-- Its guard follows the customer note's (V20261213010000): a new change is PENDIENTE at version 1, for an ACTIVO file, with its own OPEN
-- PAYROLL_CHANGE round (subject id = the change's id, round number 1, one step, the SUBMIT of the proposer); it turns APROBADO only with that
-- round APPROVED by the resolver, RECHAZADO only with it REJECTED by the resolver with the same reason, and the resolver is never the
-- proposer (the engine bars it too: a CHECK as well as the guard). The effective date alone may also move later, with the approval (a run passed BORRADOR since the proposal, UC-PRL-053 A1). A change cannot be withdrawn (the round has no WITHDRAW for this
-- subject) and, once resolved, never changes. Every column but the decision's and that later-moving date is frozen, nothing deletes. A rejected proposal is final: a
-- new proposal is a new row with a new round. The reason is stored trimmed (the CHECK), and
-- it is the very text the round's REJECT step carries, which the guard compares: the application trims it once and sends both.
--
-- The standing concept. `payroll_pay_concept` is append-only, like `payroll_salary` (never updated, deleted or truncated): the concept in
-- force at a date is the row of the greatest `valid_from` on or before it (the index `payroll_pay_concept_file_from_uq` serves it). Its kinds
-- are COMISION, BONO_EXTRA, INCENTIVO_PRODUCTIVIDAD, COTIZACION_INCENTIVO and, a choice of this migration the list did not settle,
-- CUOTA_ASOCIACION: the association fee is a standing monthly deduction of a file as the commission is a standing earning, and without a row
-- of its own the run could not read "the fee in force". An `amount` of 0 ends the concept. DESIGN CALL, the opt-in: the IGSS opt-in of the
-- incentive (R-38) is the column `opt_in` (boolean, set exactly for COTIZACION_INCENTIVO, whose `amount` is 0): money stays money and a flag
-- is not read as a quantity; the application reads "the opt-in in force at the period's end" as the latest COTIZACION_INCENTIVO row's
-- `opt_in` on or before that date (no row: not opted in). A row is written only by an approved change: its guard demands that change exists, is
-- APROBADO, and carries the same file, kind, amount, date and opt-in (`payroll_pay_concept_change_uq`: one concept per change).
-- The salary: `payroll_salary` keeps its guard and table as built (V20261211170200). The rule "written only by an approved SUELDO change"
-- is the APPLICATION's, not the database's: opening a file (UC-PRL-003) writes the INGRESO directly, the salary endpoint of UC-PRL-007 writes
-- CAMBIO rows directly today, `payroll_salary` has no `change_id`, and seed 170 and the labour-file tests insert salaries as bare rows. The
-- code stage routes UC-PRL-007's change through a SUELDO change that, once APROBADO, inserts the CAMBIO row in the same transaction.
--
-- The loan. `payroll_loan` is created by the application in the transaction that approves a PRESTAMO change; its guard requires that
-- approved change (same file, principal = the change's, instalment = the change's amount), the opening balance = the principal, ACTIVO,
-- version 1 (`payroll_loan_change_uq`: one loan per change). The instalment bounds are a CHECK, in integer arithmetic: ceil(principal / 24) <=
-- instalment <= ceil(principal / 5), written (principal + 23) / 24 and (principal + 4) / 5 (BR-PRL-046), also on the change itself. After it
-- only `balance` and `status` move: the application lowers the balance when a run is CLOSED and restores it when the run is voided; the
-- table proves 0 <= balance <= principal and that SALDADO is exactly balance = 0. `balance` is document state (what the loan still owes), not a
-- counter of COUNTERS.md: the application only ever writes it as one atomic conditional update, `UPDATE payroll_loan SET balance = balance - :x
-- WHERE balance >= :x` at a close and `balance = balance + :x` at a void, never a read followed by a write. NOT enforced by the database (the application's, kept
-- simple on purpose): that a CERRADA run's PRESTAMO_ABONO lines equal the balance movement, and that a run's loan line never exceeds the
-- balance at the close; the loan's own `authorisation` is free text of 3 to 160 characters, not tied to the change's support.
--
-- The staff document. `payroll_staff_document`: CONTRATO, PERMISO_CON_GOCE, AUSENCIA_SIN_GOCE or SUSPENSION for a file, from a date to a date,
-- `days` in thousandths (above 0 and at most the calendar days the range spans, a half-day being 500; the count of working days is the
-- application's), a reference. No approval round: the DATABASE requires the recorder to differ from the resolver (BR-PRL-047,
-- `payroll_staff_document_sod_ck`), a PENDIENTE document turns APROBADO or RECHAZADO (with its reason) once, by its resolver, and never changes
-- again; only the decision's columns change.
-- An absence kind (AUSENCIA_SIN_GOCE, SUSPENSION) does not overlap another live document of the same file and kind: the guard checks it on
-- insert, and the application serialises recorders by locking the file first.
--
-- The run's lines. `payroll_run_line.concept` gains COMISION, BONO_EXTRA, INCENTIVO_PRODUCTIVIDAD (earnings), PRESTAMO_ABONO and
-- CUOTA_ASOCIACION (deductions: positive amounts inside `deductions`, so net = gross - deductions holds as before; `payroll_run_line_sign_ck`
-- is unchanged, only AUSENCIA is negative). The concept check is restated whole from V20261214570000 (every earlier value kept; DESCUENTO_TIENDA, which V20261214570000 removed with slice 20f, is gone;
-- ANTICIPO and ANTICIPO_APLICADO included). The database classifies the concepts in three functions, each restated whole from
-- V20261214570000 (A3's text, without slice 20f) with the new concepts in their classes: `payroll_run_totals_agree` (gross, deductions, the concepts an ORDINARIA run
-- holds: the five new ones are ordinary-run concepts, every other kind still refuses them), `payroll_payment_cheques_agree` and
-- `payroll_payment_agrees` (the net per employee and per branch, cost centre and business line). `payroll_run_entry_agrees` needs no change:
-- the entry's total is still gross + employer cost + provisions, which already counts the commissions, and the loans' and fees' credit lines
-- carry no proof of their own (the roles EMPLOYEE_LOANS and ASSOCIATION_FEES_PAYABLE are the application's, ledger-side).
--
-- Lock orders. Approving a change: the change, its round, the file, then the insert of the concept or the loan (the guards read the file and
-- the change FOR SHARE, as `payroll_salary_guard` does). Closing a run: the run, then the employees' loans in id order.
--
-- Tables without `version` and `updated_*`: `payroll_pay_concept` is written once and never changed (its guard refuses an update), so its row
-- carries its own who and when, as `payroll_salary` does (db/SCHEMA_NOTES.md, "Tables without the full standard columns"). The other three
-- have the full standard columns.
--
-- Indexes, each for a named query of UseCase-PRL.md:
--   - `payroll_pay_change_file_idx (tenant_id, payroll_employee_id, effective_from, id)`: UC-PRL-052's changes of a file newest first, and the
--     file's foreign key;
--   - `payroll_pay_change_pending_uq (tenant_id, payroll_employee_id) WHERE status = 'PENDIENTE'`: the one pending change per file, and the
--     "Por atender" tray's pending changes (the handful in flight; `payroll_pay_change_status_idx` is not needed beyond it);
--   - `payroll_pay_change_round_uq (tenant_id, round_id)`: one change per round, and the round's foreign key;
--   - `payroll_pay_concept_file_from_uq (tenant_id, payroll_employee_id, kind, valid_from)`: the concept in force on a date and the file's
--     history; also the file's foreign key;
--   - `payroll_pay_concept_change_uq (tenant_id, change_id)`: one concept per change, and the change's foreign key;
--   - `payroll_loan_file_idx (tenant_id, payroll_employee_id, id)`: UC-PRL-055's loans of a file, and the file's foreign key;
--   - `payroll_loan_active_idx UNIQUE (tenant_id, payroll_employee_id) WHERE status = 'ACTIVO'`: at most one ACTIVO loan per employee
--     (BR-PRL-046) and the run's read of the active loans, which the close locks in loan-id order
--     (the close's lock order);
--   - `payroll_loan_change_uq (tenant_id, change_id)`: one loan per change, and the change's foreign key;
--   - `payroll_staff_document_file_idx (tenant_id, payroll_employee_id, date_from, id)`: UC-PRL-057's documents of a file and the period
--     validator's read of the documents overlapping its period; also the file's foreign key;
--   - `payroll_staff_document_pending_idx (tenant_id, date_from, id) WHERE status = 'PENDIENTE'`: the approvals tray's pending documents.
-- A company has hundreds of files; changes, loans and documents are a few a month at the launch tenant, so no plan beyond the indexes above.

-- ---- the pay change ------------------------------------------------------------------------------------------------------------------

CREATE TABLE payroll_pay_change (
  id                   uuid        PRIMARY KEY,
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  payroll_employee_id  uuid        NOT NULL,
  kind                 text        NOT NULL CONSTRAINT payroll_pay_change_kind_ck
                                     CHECK (kind IN ('SUELDO', 'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'COTIZACION_INCENTIVO',
                                                     'PRESTAMO', 'CUOTA_ASOCIACION')),
  -- Cents a month (the instalment of a loan; 0 for COTIZACION_INCENTIVO, and the way a concept ends for the others).
  amount               bigint      NOT NULL CONSTRAINT payroll_pay_change_amount_ck CHECK (amount BETWEEN 0 AND 1000000000),
  -- A loan's principal, cents; null for every other kind.
  principal            bigint      CONSTRAINT payroll_pay_change_principal_ck CHECK (principal BETWEEN 1 AND 1000000000),
  -- The IGSS opt-in of the incentive (R-38): set for COTIZACION_INCENTIVO only.
  opt_in               boolean,
  effective_from       date        NOT NULL CONSTRAINT payroll_pay_change_effective_ck CHECK (extract(day FROM effective_from) IN (1, 16)),
  support              text        NOT NULL CONSTRAINT payroll_pay_change_support_ck
                                     CHECK (btrim(support) = support AND char_length(support) BETWEEN 3 AND 160 AND support !~ '[\x01-\x1f\x7f-\x9f]'),
  agreement            text        CONSTRAINT payroll_pay_change_agreement_ck
                                     CHECK (btrim(agreement) = agreement AND char_length(agreement) BETWEEN 3 AND 160 AND agreement !~ '[\x01-\x1f\x7f-\x9f]'),
  indicator            text        CONSTRAINT payroll_pay_change_indicator_ck
                                     CHECK (btrim(indicator) = indicator AND char_length(indicator) BETWEEN 3 AND 160 AND indicator !~ '[\x01-\x1f\x7f-\x9f]'),
  status               text        NOT NULL DEFAULT 'PENDIENTE' CONSTRAINT payroll_pay_change_status_ck
                                     CHECK (status IN ('PENDIENTE', 'APROBADO', 'RECHAZADO')),
  round_id             uuid        NOT NULL,
  proposed_by          uuid        NOT NULL,
  resolved_by          uuid,
  resolved_at          timestamptz,
  reject_reason        text        CONSTRAINT payroll_pay_change_reason_ck
                                     CHECK (btrim(reject_reason) = reject_reason AND char_length(reject_reason) BETWEEN 1 AND 500),
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid        NOT NULL,
  updated_at           timestamptz NOT NULL DEFAULT now(),
  updated_by           uuid,
  version              bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_pay_change_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_pay_change_round_uq UNIQUE (tenant_id, round_id),
  -- Which columns each kind carries (BR-PRL-042, BR-PRL-045, BR-PRL-046).
  CONSTRAINT payroll_pay_change_shape_ck CHECK (
    (kind = 'SUELDO' AND amount BETWEEN 1 AND 100000000 AND principal IS NULL AND opt_in IS NULL AND agreement IS NULL AND indicator IS NULL)
    OR (kind IN ('COMISION', 'BONO_EXTRA', 'CUOTA_ASOCIACION') AND principal IS NULL AND opt_in IS NULL AND agreement IS NULL AND indicator IS NULL)
    OR (kind = 'INCENTIVO_PRODUCTIVIDAD' AND principal IS NULL AND opt_in IS NULL AND agreement IS NOT NULL AND indicator IS NOT NULL)
    OR (kind = 'COTIZACION_INCENTIVO' AND amount = 0 AND principal IS NULL AND opt_in IS NOT NULL AND agreement IS NULL AND indicator IS NULL)
    OR (kind = 'PRESTAMO' AND principal IS NOT NULL AND amount >= (principal + 23) / 24 AND amount <= (principal + 4) / 5
        AND opt_in IS NULL AND agreement IS NULL AND indicator IS NULL)),
  -- The decision's columns, by status; the resolver is never the proposer (BR-PRL-042, BR-APR-001).
  CONSTRAINT payroll_pay_change_decision_ck CHECK (
    (status = 'PENDIENTE' AND resolved_by IS NULL AND resolved_at IS NULL AND reject_reason IS NULL)
    OR (status = 'APROBADO' AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL AND reject_reason IS NULL)
    OR (status = 'RECHAZADO' AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL AND reject_reason IS NOT NULL)),
  CONSTRAINT payroll_pay_change_sod_ck CHECK (resolved_by IS NULL OR resolved_by <> proposed_by),
  CONSTRAINT payroll_pay_change_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id),
  CONSTRAINT payroll_pay_change_round_fk FOREIGN KEY (tenant_id, round_id) REFERENCES approval_round (tenant_id, id)
);

-- UC-PRL-052: the file's changes, newest first (also the file's foreign key).
CREATE INDEX payroll_pay_change_file_idx ON payroll_pay_change (tenant_id, payroll_employee_id, effective_from, id);
-- V270 L33672: at most one pending change per file; also the tray of the pending changes.
CREATE UNIQUE INDEX payroll_pay_change_pending_uq ON payroll_pay_change (tenant_id, payroll_employee_id) WHERE status = 'PENDIENTE';

CREATE FUNCTION payroll_pay_change_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f_status text;
  f_hire   date;
  r        record;
  own      text[] := ARRAY['status', 'resolved_by', 'resolved_at', 'reject_reason', 'effective_from', 'updated_at', 'updated_by', 'version'];
BEGIN
  SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id FOR SHARE;
  IF r.subject_type IS DISTINCT FROM 'PAYROLL_CHANGE' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'payroll_pay_change %: the round is not this change''s', NEW.id USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    -- BR-PRL-042: a new change is pending with its first round, just submitted by its proposer, for an active file.
    SELECT f.status, f.hire_date INTO f_status, f_hire
      FROM public.payroll_employee f WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id FOR SHARE;
    IF f_status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'payroll_pay_change %: only an active file takes a change (BR-PRL-042)', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.effective_from < f_hire THEN
      RAISE EXCEPTION 'payroll_pay_change %: no change before the hire (BR-PRL-042)', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR r.status <> 'OPEN' OR r.number <> 1
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind <> 'SUBMIT')
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'SUBMIT'
                         AND actor_id = NEW.proposed_by) THEN
      RAISE EXCEPTION 'payroll_pay_change %: a new change is PENDIENTE at version 1 with its first round, just submitted by its proposer (BR-PRL-042)',
        NEW.id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'payroll_pay_change %: only the status and the decision''s columns change (BR-PRL-042)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_pay_change %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  -- The date applied may move later at approval (a run passed BORRADOR since the proposal, BR-PRL-042), never earlier.
  IF NEW.effective_from < OLD.effective_from OR (NEW.effective_from <> OLD.effective_from AND NEW.status <> 'APROBADO') THEN
    RAISE EXCEPTION 'payroll_pay_change %: the date moves later and only with the approval (BR-PRL-042)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'PENDIENTE' THEN
    RAISE EXCEPTION 'payroll_pay_change %: a resolved change never changes (BR-PRL-042)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status = 'APROBADO' THEN
    -- The round approved by the resolver, who is not the proposer (the CHECK also bars it).
    IF r.status <> 'APPROVED' OR NEW.updated_by IS DISTINCT FROM NEW.resolved_by OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'APPROVE'
            AND actor_id IS NOT DISTINCT FROM NEW.resolved_by) THEN
      RAISE EXCEPTION 'payroll_pay_change %: APROBADO only with its round approved by the resolver, who did not propose it (BR-PRL-042)',
        OLD.id USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.status = 'RECHAZADO' THEN
    IF r.status <> 'REJECTED' OR NEW.updated_by IS DISTINCT FROM NEW.resolved_by OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'REJECT'
            AND actor_id IS NOT DISTINCT FROM NEW.resolved_by AND reason = NEW.reject_reason) THEN
      RAISE EXCEPTION 'payroll_pay_change %: RECHAZADO only with its round rejected by the resolver, with the same reason (BR-PRL-042)',
        OLD.id USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'payroll_pay_change %: a pending change turns APROBADO or RECHAZADO only (BR-PRL-042)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_pay_change_guard_tg BEFORE INSERT OR UPDATE ON payroll_pay_change
  FOR EACH ROW EXECUTE FUNCTION payroll_pay_change_guard();
CREATE TRIGGER payroll_pay_change_no_delete_tg BEFORE DELETE ON payroll_pay_change FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_pay_change_no_truncate_tg BEFORE TRUNCATE ON payroll_pay_change FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the standing concept ----------------------------------------------------------------------------------------------------------

CREATE TABLE payroll_pay_concept (
  id                   uuid        PRIMARY KEY,
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  payroll_employee_id  uuid        NOT NULL,
  kind                 text        NOT NULL CONSTRAINT payroll_pay_concept_kind_ck
                                     CHECK (kind IN ('COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'COTIZACION_INCENTIVO', 'CUOTA_ASOCIACION')),
  valid_from           date        NOT NULL CONSTRAINT payroll_pay_concept_from_ck CHECK (extract(day FROM valid_from) IN (1, 16)),
  -- Cents a month; 0 ends the concept (and is the only amount of COTIZACION_INCENTIVO, whose answer is opt_in).
  amount               bigint      NOT NULL CONSTRAINT payroll_pay_concept_amount_ck CHECK (amount BETWEEN 0 AND 1000000000),
  opt_in               boolean,
  change_id            uuid        NOT NULL,
  -- Written once, with its approved change: creation is its whole trace.
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid,
  CONSTRAINT payroll_pay_concept_opt_ck CHECK ((kind = 'COTIZACION_INCENTIVO') = (opt_in IS NOT NULL) AND (kind <> 'COTIZACION_INCENTIVO' OR amount = 0)),
  CONSTRAINT payroll_pay_concept_file_from_uq UNIQUE (tenant_id, payroll_employee_id, kind, valid_from),
  CONSTRAINT payroll_pay_concept_change_uq UNIQUE (tenant_id, change_id),
  CONSTRAINT payroll_pay_concept_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id),
  CONSTRAINT payroll_pay_concept_change_fk FOREIGN KEY (tenant_id, change_id) REFERENCES payroll_pay_change (tenant_id, id)
);

CREATE FUNCTION payroll_pay_concept_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  c        record;
  f_status text;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'payroll_pay_concept %: a concept is never changed (BR-PRL-043)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  -- Shared, so the change is not resolved again while the concept is written (the application holds the change, its round and the file).
  SELECT k.payroll_employee_id, k.kind, k.status, k.amount, k.effective_from, k.opt_in INTO c FROM public.payroll_pay_change k
   WHERE k.tenant_id = NEW.tenant_id AND k.id = NEW.change_id FOR SHARE;
  IF NOT FOUND OR c.status <> 'APROBADO' OR c.payroll_employee_id <> NEW.payroll_employee_id OR c.kind <> NEW.kind
     OR c.amount <> NEW.amount OR c.effective_from <> NEW.valid_from OR c.opt_in IS DISTINCT FROM NEW.opt_in THEN
    RAISE EXCEPTION 'payroll_pay_concept: written only by an approved change of the same file, kind, amount, date and opt-in (BR-PRL-043)'
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT f.status INTO f_status FROM public.payroll_employee f
   WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id FOR SHARE;
  IF f_status IS DISTINCT FROM 'ACTIVO' THEN
    RAISE EXCEPTION 'payroll_pay_concept: only an active file takes a concept (BR-PRL-043)' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_pay_concept_guard_tg BEFORE INSERT OR UPDATE ON payroll_pay_concept
  FOR EACH ROW EXECUTE FUNCTION payroll_pay_concept_guard();
CREATE TRIGGER payroll_pay_concept_no_delete_tg BEFORE DELETE ON payroll_pay_concept FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_pay_concept_no_truncate_tg BEFORE TRUNCATE ON payroll_pay_concept FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the loan ---------------------------------------------------------------------------------------------------------------------------

CREATE TABLE payroll_loan (
  id                   uuid        PRIMARY KEY,
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  payroll_employee_id  uuid        NOT NULL,
  -- Cents.
  principal            bigint      NOT NULL CONSTRAINT payroll_loan_principal_ck CHECK (principal BETWEEN 1 AND 1000000000),
  instalment           bigint      NOT NULL,
  -- What is still owed: lowered by a run's close, restored by its void.
  balance              bigint      NOT NULL,
  authorisation        text        NOT NULL CONSTRAINT payroll_loan_authorisation_ck
                                     CHECK (btrim(authorisation) = authorisation AND char_length(authorisation) BETWEEN 3 AND 160
                                            AND authorisation !~ '[\x01-\x1f\x7f-\x9f]'),
  change_id            uuid        NOT NULL,
  status               text        NOT NULL DEFAULT 'ACTIVO' CONSTRAINT payroll_loan_status_ck CHECK (status IN ('ACTIVO', 'SALDADO')),
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid,
  updated_at           timestamptz NOT NULL DEFAULT now(),
  updated_by           uuid,
  version              bigint      NOT NULL DEFAULT 1,
  -- BR-PRL-046: ceil(principal / 24) <= instalment <= ceil(principal / 5), in integers.
  CONSTRAINT payroll_loan_instalment_ck CHECK (instalment >= (principal + 23) / 24 AND instalment <= (principal + 4) / 5),
  CONSTRAINT payroll_loan_balance_ck CHECK (balance BETWEEN 0 AND principal),
  CONSTRAINT payroll_loan_settled_ck CHECK ((status = 'SALDADO') = (balance = 0)),
  CONSTRAINT payroll_loan_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_loan_change_uq UNIQUE (tenant_id, change_id),
  CONSTRAINT payroll_loan_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id),
  CONSTRAINT payroll_loan_change_fk FOREIGN KEY (tenant_id, change_id) REFERENCES payroll_pay_change (tenant_id, id)
);

CREATE INDEX payroll_loan_file_idx ON payroll_loan (tenant_id, payroll_employee_id, id);
-- BR-PRL-046: an employee has at most one ACTIVO loan; the run's read of it and the close's lock order (by id) use it.
CREATE UNIQUE INDEX payroll_loan_active_idx ON payroll_loan (tenant_id, payroll_employee_id) WHERE status = 'ACTIVO';

CREATE FUNCTION payroll_loan_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  c   record;
  own text[] := ARRAY['balance', 'status', 'updated_at', 'updated_by', 'version'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    SELECT k.payroll_employee_id, k.kind, k.status, k.amount, k.principal INTO c FROM public.payroll_pay_change k
     WHERE k.tenant_id = NEW.tenant_id AND k.id = NEW.change_id FOR SHARE;
    IF NOT FOUND OR c.status <> 'APROBADO' OR c.kind <> 'PRESTAMO' OR c.payroll_employee_id <> NEW.payroll_employee_id
       OR c.principal <> NEW.principal OR c.amount <> NEW.instalment THEN
      RAISE EXCEPTION 'payroll_loan: created only by an approved PRESTAMO change of the same file, principal and instalment (BR-PRL-043)'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.balance <> NEW.principal OR NEW.status <> 'ACTIVO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'payroll_loan: a new loan is ACTIVO at version 1 owing its whole principal (BR-PRL-046)' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'payroll_loan %: only the balance and the status change (BR-PRL-046)', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_loan %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_loan_guard_tg BEFORE INSERT OR UPDATE ON payroll_loan
  FOR EACH ROW EXECUTE FUNCTION payroll_loan_guard();
CREATE TRIGGER payroll_loan_no_delete_tg BEFORE DELETE ON payroll_loan FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_loan_no_truncate_tg BEFORE TRUNCATE ON payroll_loan FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- the staff document ---------------------------------------------------------------------------------------------------------

CREATE TABLE payroll_staff_document (
  id                   uuid        PRIMARY KEY,
  tenant_id            uuid        NOT NULL REFERENCES tenant (id),
  payroll_employee_id  uuid        NOT NULL,
  kind                 text        NOT NULL CONSTRAINT payroll_staff_document_kind_ck
                                     CHECK (kind IN ('CONTRATO', 'PERMISO_CON_GOCE', 'AUSENCIA_SIN_GOCE', 'SUSPENSION')),
  date_from            date        NOT NULL,
  date_to              date        NOT NULL,
  -- Thousandths of a day: above 0 and at most the calendar days the range spans.
  days                 bigint      NOT NULL,
  reference            text        NOT NULL CONSTRAINT payroll_staff_document_reference_ck
                                     CHECK (btrim(reference) = reference AND char_length(reference) BETWEEN 3 AND 160 AND reference !~ '[\x01-\x1f\x7f-\x9f]'),
  status               text        NOT NULL DEFAULT 'PENDIENTE' CONSTRAINT payroll_staff_document_status_ck
                                     CHECK (status IN ('PENDIENTE', 'APROBADO', 'RECHAZADO')),
  recorded_by          uuid        NOT NULL,
  resolved_by          uuid,
  resolved_at          timestamptz,
  reject_reason        text        CONSTRAINT payroll_staff_document_reason_ck
                                     CHECK (btrim(reject_reason) = reject_reason AND char_length(reject_reason) BETWEEN 1 AND 500),
  created_at           timestamptz NOT NULL DEFAULT now(),
  created_by           uuid        NOT NULL,
  updated_at           timestamptz NOT NULL DEFAULT now(),
  updated_by           uuid,
  version              bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_staff_document_range_ck CHECK (date_to >= date_from AND days > 0 AND days <= (date_to - date_from + 1)::bigint * 1000),
  CONSTRAINT payroll_staff_document_decision_ck CHECK (
    (status = 'PENDIENTE' AND resolved_by IS NULL AND resolved_at IS NULL AND reject_reason IS NULL)
    OR (status = 'APROBADO' AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL AND reject_reason IS NULL)
    OR (status = 'RECHAZADO' AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL AND reject_reason IS NOT NULL)),
  -- BR-PRL-047: who recorded a document does not resolve it.
  CONSTRAINT payroll_staff_document_sod_ck CHECK (resolved_by IS NULL OR resolved_by <> recorded_by),
  CONSTRAINT payroll_staff_document_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_staff_document_file_fk FOREIGN KEY (tenant_id, payroll_employee_id) REFERENCES payroll_employee (tenant_id, id)
);

CREATE INDEX payroll_staff_document_file_idx ON payroll_staff_document (tenant_id, payroll_employee_id, date_from, id);
CREATE INDEX payroll_staff_document_pending_idx ON payroll_staff_document (tenant_id, date_from, id) WHERE status = 'PENDIENTE';

CREATE FUNCTION payroll_staff_document_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f_status text;
  own      text[] := ARRAY['status', 'resolved_by', 'resolved_at', 'reject_reason', 'updated_at', 'updated_by', 'version'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    SELECT f.status INTO f_status FROM public.payroll_employee f
     WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.payroll_employee_id FOR SHARE;
    IF f_status IS DISTINCT FROM 'ACTIVO' THEN
      RAISE EXCEPTION 'payroll_staff_document %: only an active file takes a document (BR-PRL-047)', NEW.id USING ERRCODE = 'check_violation';
    END IF;
    -- UC-PRL-056: an absence kind does not overlap another live (PENDIENTE or APROBADO) document of the same file and kind.
    IF NEW.kind IN ('AUSENCIA_SIN_GOCE', 'SUSPENSION') AND NEW.status = 'PENDIENTE' AND EXISTS (
         SELECT 1 FROM public.payroll_staff_document d
          WHERE d.tenant_id = NEW.tenant_id AND d.payroll_employee_id = NEW.payroll_employee_id AND d.kind = NEW.kind
            AND d.status IN ('PENDIENTE', 'APROBADO') AND d.date_from <= NEW.date_to AND d.date_to >= NEW.date_from) THEN
      RAISE EXCEPTION 'payroll_staff_document %: an absence kind does not overlap a live document of the same file and kind (BR-PRL-047)', NEW.id
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR NEW.created_by IS DISTINCT FROM NEW.recorded_by THEN
      RAISE EXCEPTION 'payroll_staff_document %: a new document is PENDIENTE at version 1, recorded by its creator (BR-PRL-047)', NEW.id
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'payroll_staff_document %: only the status and the decision''s columns change (BR-PRL-047)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_staff_document %: version goes up by one', OLD.id USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'PENDIENTE' OR NEW.status = 'PENDIENTE' OR NEW.updated_by IS DISTINCT FROM NEW.resolved_by THEN
    RAISE EXCEPTION 'payroll_staff_document %: a pending document is resolved once, by its resolver (BR-PRL-047)', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_staff_document_guard_tg BEFORE INSERT OR UPDATE ON payroll_staff_document
  FOR EACH ROW EXECUTE FUNCTION payroll_staff_document_guard();
CREATE TRIGGER payroll_staff_document_no_delete_tg BEFORE DELETE ON payroll_staff_document FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_staff_document_no_truncate_tg BEFORE TRUNCATE ON payroll_staff_document FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- isolation and grants ---------------------------------------------------------------------------------------------------------

ALTER TABLE payroll_pay_change ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_pay_change FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_pay_change_isolation ON payroll_pay_change
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE payroll_pay_concept ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_pay_concept FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_pay_concept_isolation ON payroll_pay_concept
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE payroll_loan ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_loan FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_loan_isolation ON payroll_loan
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
ALTER TABLE payroll_staff_document ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_staff_document FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_staff_document_isolation ON payroll_staff_document
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-051 proposes a change and UC-PRL-053 resolves it (the status and the decision's columns) and, in the same transaction, writes the
-- concept and the loan; the close and the void of a run move a loan's balance and status; UC-PRL-057..059 record and resolve a document.
-- Nothing deletes; a concept is never updated (no grant).
GRANT SELECT ON payroll_pay_change TO bba_app;
GRANT INSERT (id, tenant_id, payroll_employee_id, kind, amount, principal, opt_in, effective_from, support, agreement, indicator, status,
  round_id, proposed_by, created_at, created_by, updated_at, updated_by) ON payroll_pay_change TO bba_app;
GRANT UPDATE (status, resolved_by, resolved_at, reject_reason, effective_from, updated_at, updated_by, version) ON payroll_pay_change TO bba_app;
GRANT SELECT ON payroll_pay_concept TO bba_app;
GRANT INSERT (id, tenant_id, payroll_employee_id, kind, valid_from, amount, opt_in, change_id, created_at, created_by)
  ON payroll_pay_concept TO bba_app;
GRANT SELECT ON payroll_loan TO bba_app;
GRANT INSERT (id, tenant_id, payroll_employee_id, principal, instalment, balance, authorisation, change_id, status, created_at, created_by,
  updated_at, updated_by) ON payroll_loan TO bba_app;
GRANT UPDATE (balance, status, updated_at, updated_by, version) ON payroll_loan TO bba_app;
GRANT SELECT ON payroll_staff_document TO bba_app;
GRANT INSERT (id, tenant_id, payroll_employee_id, kind, date_from, date_to, days, reference, status, recorded_by, created_at, created_by,
  updated_at, updated_by) ON payroll_staff_document TO bba_app;
GRANT UPDATE (status, resolved_by, resolved_at, reject_reason, updated_at, updated_by, version) ON payroll_staff_document TO bba_app;

-- ---- the lines --------------------------------------------------------------------------------------------------------------------------

-- The concept check, restated whole from V20261214570000__sal_drop_payroll_instalments (its newest text: V20261214510200's without DESCUENTO_TIENDA, ANTICIPO and ANTICIPO_APLICADO kept),
-- with the three new earnings and the two new deductions.
ALTER TABLE payroll_run_line DROP CONSTRAINT payroll_run_line_concept_ck;
ALTER TABLE payroll_run_line ADD CONSTRAINT payroll_run_line_concept_ck CHECK (concept IN (
  'SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION', 'BONIFICACION',
  'IGSS_LABORAL', 'ISR', 'IGSS_PATRONAL', 'INTECAP', 'IRTRA',
  'PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE', 'PROVISION_VACATION',
  'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO', 'ANTICIPO_APLICADO',
  'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'PRESTAMO_ABONO', 'CUOTA_ASOCIACION')) NOT VALID;
ALTER TABLE payroll_run_line VALIDATE CONSTRAINT payroll_run_line_concept_ck;

-- ---- the net and the totals, with the new concepts in their classes -------------------------------------------------------------------

-- payroll_payment_cheques_agree, restated whole from V20261214570000__sal_drop_payroll_instalments (its newest text): the employee's net on the run counts
-- the commission, the extra bonus and the productivity incentive as earnings and the loan's instalment and the association fee as deductions.
CREATE OR REPLACE FUNCTION payroll_payment_cheques_agree(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y       record;
  r       record;
  cheques bigint;
BEGIN
  SELECT * INTO y FROM public.payroll_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment_cheque: its payment % does not exist', p_payment USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, kind INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = y.run_id;
  SELECT coalesce(sum(amount), 0) INTO cheques FROM public.payroll_payment_cheque WHERE tenant_id = p_tenant AND payment_id = p_payment;
  IF y.amount <> y.transfer_amount + cheques OR (r.kind = 'ANTICIPO' AND cheques <> 0) THEN
    RAISE EXCEPTION 'payroll_payment of %: its amount is the transfer plus its cheques, an advance having none (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (
       WITH emp_net AS MATERIALIZED (
          SELECT payroll_employee_id,
                 sum(CASE WHEN concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO',
                                           'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO',
                                           'PRESTAMO_ABONO', 'CUOTA_ASOCIACION') THEN -amount ELSE 0 END) AS net
            FROM public.payroll_run_line WHERE tenant_id = p_tenant AND run_id = y.run_id GROUP BY payroll_employee_id)
       SELECT 1 FROM public.payroll_payment_cheque c
        WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment
          AND NOT EXISTS (SELECT 1 FROM emp_net n WHERE n.payroll_employee_id = c.payroll_employee_id AND n.net = c.amount)
       UNION ALL
       SELECT 1 FROM emp_net n
         JOIN public.payroll_employee pe ON pe.tenant_id = p_tenant AND pe.id = n.payroll_employee_id
        WHERE pe.payment_method = 'CHEQUE' AND n.net <> 0 AND r.kind <> 'ANTICIPO'
          AND NOT EXISTS (SELECT 1 FROM public.payroll_payment_cheque c
                           WHERE c.tenant_id = p_tenant AND c.payment_id = p_payment AND c.payroll_employee_id = n.payroll_employee_id)) THEN
    RAISE EXCEPTION 'payroll_payment of %: one cheque for each employee paid by cheque, of his net on the run (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- payroll_payment_agrees, restated whole from V20261214570000__sal_drop_payroll_instalments (its newest text): the net per line and centre counts the
-- commission, the extra bonus and the productivity incentive as earnings and the loan's instalment and the association fee as deductions
-- (the payment's entry debits SALARIES_PAYABLE for exactly that net). Every other proof is P2's.
CREATE OR REPLACE FUNCTION payroll_payment_agrees(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y      record;
  r      record;
  bank   uuid;
  s      record;
  expect bigint[];
  got    bigint[];
BEGIN
  SELECT * INTO y FROM public.payroll_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment %: an entry of a payroll payment needs its payment (BR-JRN-014)', p_payment
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, kind, status, net INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = y.run_id;
  IF y.amount <> r.net OR (y.status = 'PAGADO' AND r.status <> 'PAGADA') OR (r.kind = 'ANTICIPO' AND y.transfer_amount <> y.amount) THEN
    RAISE EXCEPTION 'payroll_payment of %: the run''s whole net, and its run PAGADA while it stands (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = y.tenant_id AND e.id = y.entry_id AND e.origin = 'PAYROLL' AND e.type = 'EG'
          AND e.document_type = 'PAYROLL_PAYMENT' AND e.document_id = y.id AND e.document_purpose = 'MAIN'
          AND e.document_date = y.payment_date AND e.reference = r.number AND e.total = y.amount AND e.partner_id IS NULL
          AND e.status = CASE y.status WHEN 'ANULADO' THEN 'VOIDED' ELSE 'POSTED' END) THEN
    RAISE EXCEPTION 'payroll_payment of %: its entry must be its own EG, dated the payment''s date, of the net, posted while the payment stands and voided once annulled (BR-PRL-033, BR-JRN-014)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  SELECT ledger_account_id INTO bank FROM public.bank_account WHERE tenant_id = y.tenant_id AND id = y.bank_account_id;
  SELECT count(*) AS n,
         count(*) FILTER (WHERE credit > 0 AND debit = 0 AND account_id = bank AND branch_id IS NULL
                           AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL) AS bank_lines,
         count(*) FILTER (WHERE debit > 0 AND credit = 0 AND project_id IS NULL) AS debit_lines,
         coalesce(sum(debit), 0) AS debits, coalesce(sum(credit), 0) AS credits,
         count(DISTINCT account_id) FILTER (WHERE debit > 0) AS debit_accounts
    INTO s
    FROM public.journal_entry_line WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id;
  IF s.n <> s.bank_lines + s.debit_lines OR s.debit_accounts <> 1 OR s.debits <> y.amount OR s.credits <> y.amount THEN
    RAISE EXCEPTION 'payroll_payment of %: credits on the bank account''s ledger account with no dimension, and debits on one account with no project (BR-PRL-033)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The bank's credit lines are one for the transfer total (when above 0) and one per cheque, each its own amount, so each bank
  -- movement is one book item (BR-TRE-011): the sorted amounts of the two sides are the same.
  SELECT coalesce(array_agg(v ORDER BY v), '{}') INTO expect
    FROM (SELECT y.transfer_amount AS v WHERE y.transfer_amount > 0
          UNION ALL
          SELECT c.amount FROM public.payroll_payment_cheque c WHERE c.tenant_id = y.tenant_id AND c.payment_id = y.id) x;
  SELECT coalesce(array_agg(credit ORDER BY credit), '{}') INTO got
    FROM public.journal_entry_line
   WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id AND credit > 0 AND debit = 0 AND account_id = bank AND branch_id IS NULL
     AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL;
  IF expect IS DISTINCT FROM got THEN
    RAISE EXCEPTION 'payroll_payment of %: one credit line on the bank account for the transfer total and one for each cheque (BR-PRL-033, BR-TRE-011)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The debits carry the dimensions the run's own lines do, each for the net of the lines there: gross concepts less the worker's IGSS,
  -- the ISR, the advance netted, the loan's instalment and the fee (the run's entry credited SALARIES_PAYABLE so).
  IF EXISTS (
       WITH run_net AS MATERIALIZED (
          SELECT branch_id, cost_centre_id AS cost_center_id, business_line_id,
                 sum(CASE WHEN concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO',
                                           'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO',
                                           'PRESTAMO_ABONO', 'CUOTA_ASOCIACION') THEN -amount ELSE 0 END) AS net
            FROM public.payroll_run_line WHERE tenant_id = y.tenant_id AND run_id = y.run_id
           GROUP BY branch_id, cost_centre_id, business_line_id),
       paid AS MATERIALIZED (
          SELECT branch_id, cost_center_id, business_line_id, sum(debit) AS net FROM public.journal_entry_line
           WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id AND debit > 0
           GROUP BY branch_id, cost_center_id, business_line_id)
       SELECT 1 FROM run_net a
        WHERE a.net <> 0 AND NOT EXISTS (SELECT 1 FROM paid p WHERE p.branch_id IS NOT DISTINCT FROM a.branch_id
                                           AND p.cost_center_id IS NOT DISTINCT FROM a.cost_center_id
                                           AND p.business_line_id IS NOT DISTINCT FROM a.business_line_id AND p.net = a.net)
       UNION ALL
       SELECT 1 FROM paid p
        WHERE NOT EXISTS (SELECT 1 FROM run_net a WHERE a.net <> 0 AND p.branch_id IS NOT DISTINCT FROM a.branch_id
                                           AND p.cost_center_id IS NOT DISTINCT FROM a.cost_center_id
                                           AND p.business_line_id IS NOT DISTINCT FROM a.business_line_id AND p.net = a.net)) THEN
    RAISE EXCEPTION 'payroll_payment of %: its debit lines are the run''s net per branch, cost centre and business line (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;

  -- The run's side, whichever row moved: a payment voided with its entry while its run stays PAGADA leaves the run unpaid in fact
  -- (db-reviewer 2026-12-12). The run's own check (PAGADA exactly while one live payment stands) is the same function.
  PERFORM public.payroll_run_payment_agrees(y.tenant_id, y.run_id);
END
$$;

-- payroll_run_totals_agree, restated whole from V20261214570000__sal_drop_payroll_instalments (its newest text). Moves of P3: COMISION, BONO_EXTRA and
-- INCENTIVO_PRODUCTIVIDAD count in gross, PRESTAMO_ABONO and CUOTA_ASOCIACION in deductions, so net = gross - deductions keeps holding; an
-- ORDINARIA run takes all five (it already takes every concept but the other kinds'), the other kinds' filters refuse them as before.
CREATE OR REPLACE FUNCTION payroll_run_totals_agree(p_tenant uuid, p_run uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
  s  record;
BEGIN
  SELECT * INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = p_run;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_run_line: its run % does not exist', p_run USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, count(DISTINCT payroll_employee_id) AS emp,
         coalesce(sum(amount) FILTER (WHERE concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES',
                                                         'VACACION', 'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE', 'ANTICIPO',
                                                         'COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD')), 0) AS gross,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO',
                                                         'PRESTAMO_ABONO', 'CUOTA_ASOCIACION')), 0) AS deductions,
         coalesce(sum(amount) FILTER (WHERE concept IN ('IGSS_PATRONAL', 'INTECAP', 'IRTRA')), 0) AS employer,
         coalesce(sum(amount) FILTER (WHERE concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14', 'PROVISION_SEVERANCE',
                                                         'PROVISION_VACATION')), 0) AS provisions,
         count(*) FILTER (WHERE NOT (CASE r.kind
                WHEN 'ORDINARIA' THEN concept NOT IN ('AJUSTE', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'ANTICIPO')
                WHEN 'ANTICIPO' THEN concept = 'ANTICIPO'
                WHEN 'COMPLEMENTARIA' THEN concept = 'AJUSTE'
                WHEN 'AGUINALDO' THEN concept IN ('AGUINALDO_PAGO', 'PROVISION_AGUINALDO')
                ELSE concept IN ('BONO14_PAGO', 'PROVISION_BONO14') END)) AS foreign_concepts
    INTO s
    FROM public.payroll_run_line WHERE tenant_id = r.tenant_id AND run_id = r.id;
  IF s.n <> r.line_count OR s.emp <> r.employee_count OR s.gross <> r.gross OR s.deductions <> r.deductions OR s.employer <> r.employer_cost
     OR s.provisions <> r.provisions THEN
    RAISE EXCEPTION 'payroll_run %: its figures are not its lines'' (BR-PRL-026, BR-PRL-030)', r.number USING ERRCODE = 'check_violation';
  END IF;
  IF s.foreign_concepts > 0 THEN
    RAISE EXCEPTION 'payroll_run %: a % run holds only the concepts of its kind (BR-PRL-030, BR-PRL-036)', r.number, r.kind
      USING ERRCODE = 'check_violation';
  END IF;
  IF r.status NOT IN ('BORRADOR', 'DESCARTADA') AND s.n = 0 THEN
    RAISE EXCEPTION 'payroll_run %: a run past its draft has lines (BR-PRL-030)', r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The advance netted (BR-PRL-021, BR-PRL-026): each ANTICIPO_APLICADO of the settlement is its employee's ANTICIPO of the advance it names,
  -- and each ANTICIPO of that advance is netted in full. A run that names no advance holds none.
  IF EXISTS (
       SELECT 1 FROM public.payroll_run_line l
        WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.concept = 'ANTICIPO_APLICADO'
          AND NOT (r.advance_run_id IS NOT NULL AND EXISTS (
                SELECT 1 FROM public.payroll_run_line a
                 WHERE a.tenant_id = r.tenant_id AND a.run_id = r.advance_run_id AND a.payroll_employee_id = l.payroll_employee_id
                   AND a.concept = 'ANTICIPO' AND a.amount = l.amount)))
     OR (r.advance_run_id IS NOT NULL AND EXISTS (
           SELECT 1 FROM public.payroll_run_line a
            WHERE a.tenant_id = r.tenant_id AND a.run_id = r.advance_run_id AND a.concept = 'ANTICIPO'
              AND NOT EXISTS (SELECT 1 FROM public.payroll_run_line l
                               WHERE l.tenant_id = r.tenant_id AND l.run_id = r.id AND l.payroll_employee_id = a.payroll_employee_id
                                 AND l.concept = 'ANTICIPO_APLICADO' AND l.amount = a.amount))) THEN
    RAISE EXCEPTION 'payroll_run %: its ANTICIPO_APLICADO lines are the advance it names, employee by employee and in full (BR-PRL-021, BR-PRL-026)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- A benefit run's provision line is only the shortfall of its employee's payment (BR-PRL-036): never more than it.
  IF r.kind IN ('AGUINALDO', 'BONO14') AND EXISTS (
       SELECT 1 FROM public.payroll_run_line
        WHERE tenant_id = r.tenant_id AND run_id = r.id
        GROUP BY payroll_employee_id
       HAVING coalesce(sum(amount) FILTER (WHERE concept IN ('PROVISION_AGUINALDO', 'PROVISION_BONO14')), 0)
              > coalesce(sum(amount) FILTER (WHERE concept IN ('AGUINALDO_PAGO', 'BONO14_PAGO')), 0)) THEN
    RAISE EXCEPTION 'payroll_run %: a provision line of a % run is the shortfall of its employee''s payment, at most that payment (BR-PRL-036)',
      r.number, r.kind USING ERRCODE = 'check_violation';
  END IF;
END
$$;
