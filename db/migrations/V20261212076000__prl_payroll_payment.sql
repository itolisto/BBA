-- The payment of a payroll run (slice 20e, lane D of the parity sprint). Owning module: payroll (package prl). Implements: UC-PRL-026,
-- UC-PRL-029 (and the reads UC-PRL-027, UC-PRL-028, which write nothing); BR-PRL-033, BR-PRL-032, BR-APR-007, BR-JRN-014, BR-JRN-018,
-- BR-JRN-019, BR-TRE-008, BR-TRE-013, BR-SUP-023; ADR-0016 amendment 6. The registration migration V20261212000000 already admits the
-- document PAYROLL_PAYMENT (origin PAYROLL, type EG, purpose MAIN); nothing of it is restated here.
--
-- `payroll_payment`: one payment of an approved run, from an active GTQ bank account, for the run's whole net, dated on or after the run's
-- period end; `PAGADO` while it stands, `ANULADO` once voided (a run voided of its payment may be paid again, so a run has any number of
-- annulled payments and at most one live one, `payroll_payment_live_uq`). Its entry EG debits SALARIES_PAYABLE, one line per branch, cost
-- centre and business line the run's own lines carry (the dimensions the run's entry PL credited it with: the payment cancels the
-- liability where it was raised) and credits the bank's ledger account with the net, no dimension. Full standard columns; `created_by` is
-- the recorder, frozen (BR-APR-007: the payment's void is never its recorder's).
--
-- The proof does not read the run's entry PL nor its lines: a run's entry holds at most 500 lines (BR-PRL-031), a limit this payment must
-- not lean on. It reads only the run's own figures (`net`) and the run's lines (`payroll_run_line`, the net per dimension).
--
-- The database keeps every invariant for every writer, `bba_owner` included (TC-PRL-026..029 break each one):
--   - payroll_payment_guard: a payment is inserted `PAGADO` at version 1 on a run that is `APROBADA` right now (read FOR SHARE), for its
--     net, on or after its period end, from an active bank account (FOR SHARE; `bank_account_currency_ck` keeps every account GTQ today), only while every employee of the run has verified bank
--     details (BR-SUP-023, BR-PAY-015's test on the partner; read without a lock here, the service locks the employees first); the only change is the void, `PAGADO` to `ANULADO` by someone other than its
--     recorder, while the run is still `PAGADA` (the run goes back to `APROBADA` after it, in the same transaction).
--   - payroll_run_guard (restated whole from V20261212040000, the newest text: grep -lE "FUNCTION (public\.)?payroll_run_guard\(" gives that
--     file): `APROBADA` to `PAGADA` needs the run's live payment of its whole net, `PAGADA` to `APROBADA` needs its payment voided and none
--     live; both keep the entry and the approver. `PAGADA` to `ANULADA` stays refused (a paid run is not voided, BR-PRL-032).
--   - payroll_run_payment_agrees (deferred, on the run through `payroll_run_check`, restated from V20261212040000): a run is `PAGADA` if and
--     only if it has exactly one live payment.
--   - payroll_payment_agrees (deferred, on the payment and on its entry): the payment's amount is the run's net and its run `PAGADA` while
--     it is `PAGADO`; its entry is its own EG (origin PAYROLL, document PAYROLL_PAYMENT, dated the payment's date, referencing the run's
--     number, of the amount, no partner, POSTED while the payment stands, VOIDED once annulled); one credit line on the bank account's
--     ledger account for the amount with no dimension, and debit lines on one account, no project, whose dimensions and amounts are the net
--     of the run's lines per branch, cost centre and business line (gross concepts less the worker's IGSS, ISR and store deductions).
--     The account those debits name is the role SALARIES_PAYABLE's at the posting: the proof does not read the role, so a later remap
--     never blocks a void (as the IDP line of V20261210130100).
--
-- Lock order (UseCase-PRL.md): the period `FOR NO KEY UPDATE`, then the run, then the employees in id order (their bank details), then the
-- bank account (`markUsed`), then the posting, then the payment; the void takes the period, the run, the posting's void, then the payment.
--
-- Indexes, each for a named query: `payroll_payment_tenant_id_uq (tenant_id, id)` the target of the entry's document id;
-- `payroll_payment_live_uq` one live payment per run (the run's page, the guard's and the check's reads); `payroll_payment_run_idx
-- (tenant_id, run_id, created_at)` the run's payments in order, and the run's foreign key; `payroll_payment_bank_idx (tenant_id,
-- bank_account_id)` the bank account's foreign key; `payroll_payment_entry_uq` one payment per entry (and the entry's foreign key). A run
-- has a handful of payments over its life.

CREATE TABLE payroll_payment (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  run_id            uuid        NOT NULL,
  bank_account_id   uuid        NOT NULL,
  payment_date      date        NOT NULL,
  -- Cents: the run's whole net.
  amount            bigint      NOT NULL CONSTRAINT payroll_payment_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  status            text        NOT NULL CONSTRAINT payroll_payment_status_ck CHECK (status IN ('PAGADO', 'ANULADO')),
  entry_id          uuid        NOT NULL,
  void_reason       text        CONSTRAINT payroll_payment_void_reason_ck
                                  CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                         AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at         timestamptz,
  voided_by         uuid,
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT payroll_payment_void_ck CHECK (
    (status = 'ANULADO') = (void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL)
    AND (status = 'ANULADO' OR (void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL))),
  CONSTRAINT payroll_payment_void_author_ck CHECK (voided_by IS NULL OR voided_by <> created_by),
  CONSTRAINT payroll_payment_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT payroll_payment_run_fk FOREIGN KEY (tenant_id, run_id) REFERENCES payroll_run (tenant_id, id),
  CONSTRAINT payroll_payment_bank_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT payroll_payment_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

CREATE UNIQUE INDEX payroll_payment_live_uq ON payroll_payment (tenant_id, run_id) WHERE status = 'PAGADO';
CREATE INDEX payroll_payment_run_idx ON payroll_payment (tenant_id, run_id, created_at);
CREATE INDEX payroll_payment_bank_idx ON payroll_payment (tenant_id, bank_account_id);
CREATE UNIQUE INDEX payroll_payment_entry_uq ON payroll_payment (tenant_id, entry_id);

-- ---- guards ------------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION payroll_payment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r      record;
  active boolean;
  bad    integer;
BEGIN
  -- The run, held FOR SHARE: a void or a change of it waits for this write, and this write waits for it.
  SELECT number, status, net, period_end INTO r FROM public.payroll_run
   WHERE tenant_id = NEW.tenant_id AND id = NEW.run_id FOR SHARE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment: its run does not exist' USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PAGADO' OR NEW.version <> 1 OR r.status <> 'APROBADA' THEN
      RAISE EXCEPTION 'payroll_payment of %: inserted PAGADO at version 1 on an APROBADA run (BR-PRL-033)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.amount <> r.net OR NEW.payment_date < r.period_end THEN
      RAISE EXCEPTION 'payroll_payment of %: the run''s whole net, dated on or after its period''s end (BR-PRL-033)', r.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT b.active INTO active FROM public.bank_account b WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id FOR SHARE;
    IF active IS DISTINCT FROM true THEN
      RAISE EXCEPTION 'payroll_payment of %: paid from an active bank account (BR-TRE-008)', r.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-SUP-023, BR-PAY-015: every employee of the run has verified bank details (the partner's flag, which a change of the details clears).
    SELECT count(*) INTO bad
      FROM (SELECT DISTINCT l.payroll_employee_id FROM public.payroll_run_line l
             WHERE l.tenant_id = NEW.tenant_id AND l.run_id = NEW.run_id) f
      JOIN public.payroll_employee pe ON pe.tenant_id = NEW.tenant_id AND pe.id = f.payroll_employee_id
      JOIN public.employee e ON e.tenant_id = pe.tenant_id AND e.id = pe.employee_id
     WHERE NOT e.bank_verified;
    IF bad > 0 THEN
      RAISE EXCEPTION 'payroll_payment of %: % employees have no verified bank details (BR-PRL-033, BR-SUP-023)', r.number, bad
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.run_id <> OLD.run_id OR NEW.bank_account_id <> OLD.bank_account_id
     OR NEW.payment_date <> OLD.payment_date OR NEW.amount <> OLD.amount OR NEW.entry_id <> OLD.entry_id
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_payment of %: its run, account, date, amount, entry and recorder never change', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_payment of %: version goes up by one', r.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status <> 'PAGADO' OR NEW.status <> 'ANULADO' THEN
    RAISE EXCEPTION 'payroll_payment of %: its only change is the void, PAGADO to ANULADO (UC-PRL-029)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded a payment cannot void it, the owner role included.
  IF NEW.voided_by IS NOT DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_payment of %: whoever recorded a payment cannot void it (BR-APR-007)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF r.status <> 'PAGADA' THEN
    RAISE EXCEPTION 'payroll_payment of %: voided while its run is PAGADA, which then goes back to APROBADA (BR-PRL-033)', r.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER payroll_payment_guard_tg BEFORE INSERT OR UPDATE ON payroll_payment
  FOR EACH ROW EXECUTE FUNCTION payroll_payment_guard();
CREATE TRIGGER payroll_payment_no_delete_tg BEFORE DELETE ON payroll_payment FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER payroll_payment_no_truncate_tg BEFORE TRUNCATE ON payroll_payment FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- payroll_run_guard, restated whole from V20261212040000__prl_payroll_run (the newest text): two branches added, APROBADA to PAGADA and back.
CREATE OR REPLACE FUNCTION payroll_run_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p  record;
  r  record;
  a  record;
BEGIN
  -- The period, held FOR SHARE: a reopening of it (which takes it FOR NO KEY UPDATE) waits for this write, and this write waits for it.
  SELECT novelty_status, validated_by, validated_at, kind, end_date INTO p FROM public.payroll_period
   WHERE tenant_id = NEW.tenant_id AND id = NEW.period_id FOR SHARE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_run %: its period does not exist', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.period_end <> p.end_date OR (p.kind = 'MES') <> (NEW.frequency = 'MENSUAL') THEN
    RAISE EXCEPTION 'payroll_run %: its end date and frequency are its period''s (BR-PRL-021)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'BORRADOR' OR NEW.version <> 1 OR NEW.round_id IS NOT NULL OR NEW.entry_id IS NOT NULL OR NEW.submitted_by IS NOT NULL
       OR NEW.approved_by IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a run is inserted BORRADOR at version 1, with no round and no entry (BR-PRL-030)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF p.novelty_status <> 'VALIDADO' OR p.validated_by IS DISTINCT FROM NEW.validated_by OR p.validated_at IS DISTINCT FROM NEW.validated_at THEN
      RAISE EXCEPTION 'payroll_run %: a run copies the validation of its period, which must be VALIDADO (BR-PRL-030)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.prepared_by = NEW.validated_by THEN
      RAISE EXCEPTION 'payroll_run %: whoever validated the novedades does not prepare the run (BR-PRL-030)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.number <> OLD.number OR NEW.period_id <> OLD.period_id
     OR NEW.kind <> OLD.kind OR NEW.frequency <> OLD.frequency OR NEW.prepared_by <> OLD.prepared_by
     OR NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
    RAISE EXCEPTION 'payroll_run %: its number, period, kind, frequency, preparer and creation never change', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'payroll_run %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'BORRADOR' THEN
    -- A recomputation: the period is validated now, and the run takes that validation.
    IF p.novelty_status <> 'VALIDADO' OR p.validated_by IS DISTINCT FROM NEW.validated_by OR p.validated_at IS DISTINCT FROM NEW.validated_at
       OR NEW.validated_by = NEW.prepared_by OR NEW.updated_by IS DISTINCT FROM NEW.prepared_by THEN
      RAISE EXCEPTION 'payroll_run %: recomputed by its preparer, on its period''s current validation (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.submitted_by IS DISTINCT FROM OLD.submitted_by OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a recomputation changes the figures only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- Every other move keeps the figures and the stamp as they were.
  IF NEW.gross <> OLD.gross OR NEW.deductions <> OLD.deductions OR NEW.net <> OLD.net OR NEW.employer_cost <> OLD.employer_cost
     OR NEW.provisions <> OLD.provisions OR NEW.employee_count <> OLD.employee_count OR NEW.line_count <> OLD.line_count
     OR NEW.validated_by <> OLD.validated_by OR NEW.validated_at <> OLD.validated_at OR NEW.pending_keys <> OLD.pending_keys THEN
    RAISE EXCEPTION 'payroll_run %: a run''s figures and validation change only by a recomputation of its draft (BR-PRL-030)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;

  -- The round, its submitter and the approval's time are set by their own move only.
  IF NOT (OLD.status = 'BORRADOR' AND NEW.status = 'EN_APROBACION') AND NEW.submitted_by IS DISTINCT FROM OLD.submitted_by THEN
    RAISE EXCEPTION 'payroll_run %: its submitter is set by its submission only', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT (OLD.status = 'EN_APROBACION' AND NEW.status = 'APROBADA') AND NEW.approved_at IS DISTINCT FROM OLD.approved_at THEN
    RAISE EXCEPTION 'payroll_run %: its approval''s time is set by its approval only', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status IN ('APROBADA', 'PAGADA', 'ANULADA') AND NEW.round_id IS DISTINCT FROM OLD.round_id THEN
    RAISE EXCEPTION 'payroll_run %: a decided run keeps its round', OLD.number USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.status = 'BORRADOR' AND NEW.status = 'EN_APROBACION' THEN
    IF p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at THEN
      RAISE EXCEPTION 'payroll_run %: its period was reopened or validated again since it was computed (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT subject_type, subject_id, status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    IF r.subject_type IS DISTINCT FROM 'PAYROLL' OR r.subject_id IS DISTINCT FROM NEW.id OR r.status IS DISTINCT FROM 'OPEN'
       OR NEW.round_id IS NOT DISTINCT FROM OLD.round_id
       OR NOT EXISTS (SELECT 1 FROM public.approval_step s WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.round_id
                       AND s.kind = 'SUBMIT' AND s.actor_id = NEW.submitted_by) THEN
      RAISE EXCEPTION 'payroll_run %: submitted on a new PAYROLL round of its own, open and submitted by its submitter (BR-PRL-030)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.entry_id IS NOT NULL OR NEW.approved_by IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a submission has no entry and no approver', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'EN_APROBACION' AND NEW.status = 'APROBADA' THEN
    IF p.novelty_status <> 'VALIDADO' OR p.validated_by <> NEW.validated_by OR p.validated_at <> NEW.validated_at THEN
      RAISE EXCEPTION 'payroll_run %: its period was reopened or validated again since it was computed (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.entry_id IS NULL THEN
      RAISE EXCEPTION 'payroll_run %: approved on its own round, with its entry (BR-PRL-030)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    SELECT s.actor_id INTO a FROM public.approval_step s
     WHERE s.tenant_id = NEW.tenant_id AND s.round_id = NEW.round_id AND s.kind = 'APPROVE' ORDER BY s.id LIMIT 1;
    IF r.status IS DISTINCT FROM 'APPROVED' OR a.actor_id IS DISTINCT FROM NEW.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: APROBADA only with its round approved by its approver (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.approved_by = NEW.prepared_by OR NEW.approved_by = NEW.validated_by THEN
      RAISE EXCEPTION 'payroll_run %: its approver is neither its preparer nor its period''s validator (BR-PRL-030)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'EN_APROBACION' AND NEW.status = 'BORRADOR' THEN
    SELECT status INTO r FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id;
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR r.status IS DISTINCT FROM 'REJECTED' OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: back to BORRADOR only with its round rejected (BR-PRL-030)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'BORRADOR' AND NEW.status = 'DESCARTADA' THEN
    IF NEW.round_id IS DISTINCT FROM OLD.round_id OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'payroll_run %: a discard changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'ANULADA' THEN
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a void keeps its entry and its approval', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-007: whoever prepared a run cannot void it, the owner role included.
    IF NEW.voided_by IS NOT DISTINCT FROM OLD.prepared_by THEN
      RAISE EXCEPTION 'payroll_run %: whoever prepared a run cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'APROBADA' AND NEW.status = 'PAGADA' THEN
    -- Slice 20e (BR-PRL-033): paid by its one live payment, of its whole net, recorded before this move (the payment's own guard read the
    -- run APROBADA and its figures, and its entry is proved at commit).
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a payment changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id
                    AND y.status = 'PAGADO' AND y.amount = NEW.net) THEN
      RAISE EXCEPTION 'payroll_run %: PAGADA only with its live payment of its whole net (BR-PRL-033)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PAGADA' AND NEW.status = 'APROBADA' THEN
    -- Slice 20e (UC-PRL-029): back to APROBADA only once its payment is voided, none live.
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.approved_by IS DISTINCT FROM OLD.approved_by THEN
      RAISE EXCEPTION 'payroll_run %: a payment''s void changes the status only', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id AND y.status = 'PAGADO')
       OR NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.run_id = NEW.id
                       AND y.status = 'ANULADO') THEN
      RAISE EXCEPTION 'payroll_run %: back to APROBADA only with its payment voided (BR-PRL-033)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'payroll_run %: % to % is not a transition of BR-PRL-030', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- the checks at commit ------------------------------------------------------------------------------------------------------------

-- A run is PAGADA if and only if it has exactly one live payment (BR-PRL-033).
CREATE FUNCTION payroll_run_payment_agrees(p_tenant uuid, p_run uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r record;
  n integer;
BEGIN
  SELECT number, status INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = p_run;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment: its run % does not exist', p_run USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) INTO n FROM public.payroll_payment y WHERE y.tenant_id = p_tenant AND y.run_id = p_run AND y.status = 'PAGADO';
  IF (r.status = 'PAGADA') <> (n = 1) OR n > 1 THEN
    RAISE EXCEPTION 'payroll_run %: PAGADA exactly while it has one live payment (BR-PRL-033)', r.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- The payment and its entry (BR-PRL-033, BR-JRN-014). Reads the run's figures and lines, never its entry PL.
CREATE FUNCTION payroll_payment_agrees(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  y      record;
  r      record;
  bank   uuid;
  s      record;
BEGIN
  SELECT * INTO y FROM public.payroll_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'payroll_payment %: an entry of a payroll payment needs its payment (BR-JRN-014)', p_payment
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT number, status, net INTO r FROM public.payroll_run WHERE tenant_id = p_tenant AND id = y.run_id;
  IF y.amount <> r.net OR (y.status = 'PAGADO' AND r.status <> 'PAGADA') THEN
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
         count(*) FILTER (WHERE credit > 0 AND debit = 0 AND account_id = bank AND credit = y.amount AND branch_id IS NULL
                           AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL) AS bank_lines,
         count(*) FILTER (WHERE debit > 0 AND credit = 0 AND project_id IS NULL) AS debit_lines,
         coalesce(sum(debit), 0) AS debits, coalesce(sum(credit), 0) AS credits,
         count(DISTINCT account_id) FILTER (WHERE debit > 0) AS debit_accounts
    INTO s
    FROM public.journal_entry_line WHERE tenant_id = y.tenant_id AND entry_id = y.entry_id;
  IF s.bank_lines <> 1 OR s.n <> s.bank_lines + s.debit_lines OR s.debit_accounts <> 1 OR s.debits <> y.amount OR s.credits <> y.amount THEN
    RAISE EXCEPTION 'payroll_payment of %: one credit on the bank account''s ledger account for the net with no dimension, and debits on one account with no project (BR-PRL-033)',
      r.number USING ERRCODE = 'check_violation';
  END IF;
  -- The debits carry the dimensions the run's own lines do, each for the net of the lines there: gross concepts less the worker's IGSS,
  -- the ISR and the store deductions (the run's entry credited SALARIES_PAYABLE so).
  IF EXISTS (
       WITH run_net AS MATERIALIZED (
          SELECT branch_id, cost_centre_id AS cost_center_id, business_line_id,
                 sum(CASE WHEN concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION',
                                           'BONIFICACION', 'AGUINALDO_PAGO', 'BONO14_PAGO', 'AJUSTE') THEN amount
                          WHEN concept IN ('IGSS_LABORAL', 'ISR', 'DESCUENTO_TIENDA') THEN -amount ELSE 0 END) AS net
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

CREATE FUNCTION payroll_payment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.payroll_payment_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER payroll_payment_check_tg
  AFTER INSERT OR UPDATE ON payroll_payment DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION payroll_payment_check();

-- payroll_run_check, restated whole from V20261212040000__prl_payroll_run (the newest text): the run's side of the payment's proof added.
CREATE OR REPLACE FUNCTION payroll_run_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.payroll_run_totals_agree(NEW.tenant_id, NEW.id);
  PERFORM public.payroll_run_entry_agrees(NEW.tenant_id, NEW.id);
  PERFORM public.payroll_run_payment_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

-- The journal's side: an entry naming a payroll payment is that payment's entry, and agrees with it whenever it is inserted or changes state.
CREATE FUNCTION journal_entry_payroll_payment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.payroll_payment y WHERE y.tenant_id = NEW.tenant_id AND y.id = NEW.document_id AND y.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a payroll payment is that payment''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.payroll_payment_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_payroll_payment_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'PAYROLL_PAYMENT') EXECUTE FUNCTION journal_entry_payroll_payment_check();

-- Called by the trigger functions above, which run as the application role.
GRANT EXECUTE ON FUNCTION payroll_run_payment_agrees(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION payroll_payment_agrees(uuid, uuid) TO bba_app;

-- ---- isolation and grants ----------------------------------------------------------------------------------------------------------

ALTER TABLE payroll_payment ENABLE ROW LEVEL SECURITY;
ALTER TABLE payroll_payment FORCE ROW LEVEL SECURITY;
CREATE POLICY payroll_payment_isolation ON payroll_payment
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PRL-026 inserts the payment; UC-PRL-029 voids it. Nothing deletes one.
GRANT SELECT ON payroll_payment TO bba_app;
GRANT INSERT (id, tenant_id, run_id, bank_account_id, payment_date, amount, status, entry_id, created_at, created_by, updated_at, updated_by)
  ON payroll_payment TO bba_app;
GRANT UPDATE (status, void_reason, voided_at, voided_by, updated_at, updated_by, version) ON payroll_payment TO bba_app;
