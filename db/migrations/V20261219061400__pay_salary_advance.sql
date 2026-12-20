-- The extraordinary salary advance (T-TRE stage 2, V338:Q16 a; 2026-12-19). Owning module: purchasing (the edge purchasing -> payroll,
-- ADR-0013). Implements: UC-PAY-071 (prepare it), UC-PAY-072 (a late reference on its payment, stage 3, no schema of its own),
-- UC-PAY-073 (who is eligible), the revisions of UC-PAY-060..064, UC-PAY-048, UC-PAY-061 and UC-PAY-068; BR-PAY-053, BR-PAY-054
-- (Draft), BR-PAY-044, BR-PAY-045, BR-PAY-029, BR-NUM-002.
--
-- 1. advance: a fourth kind, SUELDO, an employee's advance with a discount_date (the day payroll may recover it from: on or after the
--    advance date, at most a year later; set exactly for SUELDO and frozen, the guard freezes every column but the status, the account
--    and the cancellation). advance_party_ck treats SUELDO as EMPLEADO (an employee, no supplier); LIQUIDADO is allowed for both.
-- 2. salary_advance_decision: payroll's choice for an advance in a run (DESCONTAR: deduct all of it; DIFERIR: defer it with a reason),
--    one live row per advance and run and one DESCONTAR claim per advance (partial unique indexes: the database, not the application,
--    is what keeps two runs from counting an advance). Rows are written by payroll's calls through payroll.api.SalaryAdvances,
--    implemented by purchasing: inserted VIGENTE on a PAGADO SUELDO advance for a BORRADOR run; VIGENTE -> LIBERADA (the run is
--    discarded or voided, or payroll replaces its set), VIGENTE <-> LIQUIDADA (the entry that pays the net posts or is voided; DESCONTAR
--    only), VIGENTE DESCONTAR <-> DIFERIR (payroll changes its mind, in the draft run: the guard reads the run FOR SHARE as at the
--    insert; a release, a settlement and an unsettle skip that check on purpose, payroll makes them after the run left BORRADOR).
--    Nothing deletes one. A DIFERIR row is a record, not a claim.
-- 3. advance_guard (live text: V20261213400000) restated: PAGADO <-> LIQUIDADO for SUELDO too.
-- 4. advance_balance (live text: V20261213400000) restated: a settled SUELDO advance holds nothing.
-- 5. advance_agrees (live text: V20261213950000) restated whole: a SUELDO advance is paid by one payment holding that line alone,
--    never applied by an invoice (refused as before: its kind is not in the list), refunded or settled by an expense report; LIQUIDADO
--    exactly while one decision is LIQUIDADA, with its balance 0; a decision VIGENTE or LIQUIDADA keeps it paid, so the payment is not
--    voided and the advance not cancelled while payroll counts it. The invoice's, the refund's and the expense report's own triggers all
--    end in advance_agrees, so they need no restatement here (db-reviewer, T-TRE stage 2).
-- 6. supplier_payment_lines_agree (live text: V20261213700100) restated whole: an employee's payment pays a SUELDO advance, alone, by
--    cheque, ACH or electronic transfer, dated the advance's. supplier_payment_guard (live text: V20261211160200) restated whole: a
--    late reference is refused while a DESCONTAR decision is VIGENTE or LIQUIDADA (UC-PAY-072, BR-PAY-054), on top of BR-PAY-029.
--
-- Lock order (UC-PAY-071, UC-PAY-072, payroll.api.SalaryAdvances): a preparation takes the employee, the branch FOR SHARE, the bank
-- FOR SHARE, the claim, the ANT and PAG counters, the approval round, then inserts; payroll's calls hold the run FOR NO KEY UPDATE
-- first (the guard reads it FOR SHARE, last), take the advances FOR NO KEY UPDATE in id order, then their decisions (advance_agrees takes the advance after the decision row it was called for, so the application
-- locks the advance first); a late reference takes the payment, then the advance, the claim read, the entry, the registry.

-- ---- 1. the advance's new kind ----------------------------------------------------------------------------------------------------

ALTER TABLE advance
  DROP CONSTRAINT advance_kind_ck,
  DROP CONSTRAINT advance_party_ck,
  DROP CONSTRAINT advance_liquidated_ck,
  ADD COLUMN discount_date date;

ALTER TABLE advance
  ADD CONSTRAINT advance_kind_ck CHECK (kind IN ('PROVEEDOR', 'IMPORTACION', 'EMPLEADO', 'SUELDO')),
  -- Exactly one party: an employee for EMPLEADO and SUELDO, a supplier otherwise.
  ADD CONSTRAINT advance_party_ck CHECK (
    (kind IN ('EMPLEADO', 'SUELDO') AND employee_id IS NOT NULL AND supplier_id IS NULL)
    OR (kind NOT IN ('EMPLEADO', 'SUELDO') AND supplier_id IS NOT NULL AND employee_id IS NULL)),
  -- LIQUIDADO is an employee advance's settlement: by an expense report (EMPLEADO, 14c-2) or by payroll (SUELDO, BR-PAY-054).
  ADD CONSTRAINT advance_liquidated_ck CHECK (status <> 'LIQUIDADO' OR kind IN ('EMPLEADO', 'SUELDO')),
  -- BR-PAY-053: the day payroll may recover a salary advance from, on or after its date and at most a year later.
  ADD CONSTRAINT advance_discount_date_ck CHECK (
    (kind = 'SUELDO') = (discount_date IS NOT NULL)
    AND (discount_date IS NULL OR (discount_date >= advance_date AND discount_date <= advance_date + 365)));

GRANT INSERT (discount_date) ON advance TO bba_app;

-- ---- 2. payroll's decision on an advance in a run ---------------------------------------------------------------------------------

CREATE TABLE salary_advance_decision (
  id             uuid        PRIMARY KEY,
  tenant_id      uuid        NOT NULL REFERENCES tenant (id),
  advance_id     uuid        NOT NULL,
  payroll_run_id uuid        NOT NULL,
  -- The run's number, copied (NOM-YYYY-NNNNNN): what a screen and an error say without reading payroll's table.
  run_number     text        COLLATE "C" NOT NULL CONSTRAINT salary_advance_decision_run_number_ck CHECK (run_number ~ '^NOM-[0-9]{4}-[0-9]{6,7}$'),
  decision       text        NOT NULL CONSTRAINT salary_advance_decision_decision_ck CHECK (decision IN ('DESCONTAR', 'DIFERIR')),
  reason         text        CONSTRAINT salary_advance_decision_reason_ck
                               CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 3 AND 160 AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  status         text        NOT NULL DEFAULT 'VIGENTE' CONSTRAINT salary_advance_decision_status_ck
                               CHECK (status IN ('VIGENTE', 'LIBERADA', 'LIQUIDADA')),
  -- The entry that paid the net and settled the advance; set exactly while LIQUIDADA.
  entry_id       uuid,
  decided_by     uuid        NOT NULL,
  decided_at     timestamptz NOT NULL,
  released_by    uuid,
  released_at    timestamptz,
  settled_by     uuid,
  settled_at     timestamptz,
  created_at     timestamptz NOT NULL DEFAULT now(),
  created_by     uuid        NOT NULL,
  updated_at     timestamptz NOT NULL DEFAULT now(),
  updated_by     uuid,
  version        bigint      NOT NULL DEFAULT 1,
  CONSTRAINT salary_advance_decision_tenant_id_uq UNIQUE (tenant_id, id),
  -- A reason exactly for a deferral (BR-PAY-054).
  CONSTRAINT salary_advance_decision_reason_for_ck CHECK ((decision = 'DIFERIR') = (reason IS NOT NULL)),
  CONSTRAINT salary_advance_decision_settled_ck CHECK (
    (status = 'LIQUIDADA') = (entry_id IS NOT NULL) AND (status = 'LIQUIDADA') = (settled_at IS NOT NULL)
    AND (settled_at IS NULL) = (settled_by IS NULL) AND (status <> 'LIQUIDADA' OR decision = 'DESCONTAR')),
  CONSTRAINT salary_advance_decision_released_ck CHECK (
    (status = 'LIBERADA') = (released_at IS NOT NULL) AND (released_at IS NULL) = (released_by IS NULL)),
  CONSTRAINT salary_advance_decision_advance_fk FOREIGN KEY (tenant_id, advance_id) REFERENCES advance (tenant_id, id),
  CONSTRAINT salary_advance_decision_run_fk FOREIGN KEY (tenant_id, payroll_run_id) REFERENCES payroll_run (tenant_id, id),
  CONSTRAINT salary_advance_decision_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- One live row of an advance in a run (and the foreign key to the advance: an advance's decisions, advance_agrees, UC-PAY-072's read).
CREATE UNIQUE INDEX salary_advance_decision_live_uq ON salary_advance_decision (tenant_id, advance_id, payroll_run_id)
  WHERE status <> 'LIBERADA';
-- BR-PAY-054: one run at a time counts an advance; a DIFERIR row is a record, not a claim.
CREATE UNIQUE INDEX salary_advance_decision_claim_uq ON salary_advance_decision (tenant_id, advance_id)
  WHERE decision = 'DESCONTAR' AND status <> 'LIBERADA';
-- An advance's decisions, whatever their state (advance_agrees' read, UC-PAY-072's claim read) and the foreign key to the advance.
CREATE INDEX salary_advance_decision_advance_idx ON salary_advance_decision (tenant_id, advance_id);
-- A run's decisions (SalaryAdvances.open, decide, release, settle) and the foreign key to the run.
CREATE INDEX salary_advance_decision_run_idx ON salary_advance_decision (tenant_id, payroll_run_id);
-- The entry's settled decisions (SalaryAdvances.unsettle) and the foreign key to the entry.
CREATE INDEX salary_advance_decision_entry_idx ON salary_advance_decision (tenant_id, entry_id) WHERE entry_id IS NOT NULL;

CREATE FUNCTION salary_advance_decision_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a  record;
  r  record;
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'VIGENTE' OR NEW.version <> 1 OR NEW.entry_id IS NOT NULL OR NEW.released_at IS NOT NULL THEN
      RAISE EXCEPTION 'salary_advance_decision: inserted VIGENTE at version 1, with no entry and no release (BR-PAY-054)'
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT kind, status INTO a FROM public.advance WHERE tenant_id = NEW.tenant_id AND id = NEW.advance_id;
    IF a.kind IS DISTINCT FROM 'SUELDO' OR a.status IS DISTINCT FROM 'PAGADO' THEN
      RAISE EXCEPTION 'salary_advance_decision: a decision is taken on a paid salary advance (BR-PAY-054)'
        USING ERRCODE = 'check_violation';
    END IF;
    -- The run held FOR SHARE (payroll has it already when it decides): it cannot leave BORRADOR under this insert.
    SELECT number, status INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.payroll_run_id FOR SHARE;
    IF r.status IS DISTINCT FROM 'BORRADOR' OR r.number IS DISTINCT FROM NEW.run_number THEN
      RAISE EXCEPTION 'salary_advance_decision: a decision is taken in a draft run, under its own number (BR-PAY-054)'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (to_jsonb(NEW) - ARRAY['decision', 'reason', 'status', 'entry_id', 'decided_by', 'decided_at', 'released_by', 'released_at',
                            'settled_by', 'settled_at', 'updated_at', 'updated_by', 'version'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['decision', 'reason', 'status', 'entry_id', 'decided_by', 'decided_at', 'released_by',
                                             'released_at', 'settled_by', 'settled_at', 'updated_at', 'updated_by', 'version']) THEN
    RAISE EXCEPTION 'salary_advance_decision: only the decision, its state and the update trace change (BR-PAY-054)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'salary_advance_decision: version goes up by one' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'VIGENTE' AND NEW.status = 'VIGENTE' THEN
    -- Payroll changes its mind inside the draft run: DESCONTAR <-> DIFERIR, the reason following (salary_advance_decision_reason_for_ck).
    IF NEW.decision = OLD.decision AND NEW.reason IS NOT DISTINCT FROM OLD.reason THEN
      RAISE EXCEPTION 'salary_advance_decision: a change of a live decision changes it (BR-PAY-054)' USING ERRCODE = 'check_violation';
    END IF;
    -- ... and only while the run is still a draft under the number the decision names (held FOR SHARE, as the insert does).
    SELECT number, status INTO r FROM public.payroll_run WHERE tenant_id = NEW.tenant_id AND id = NEW.payroll_run_id FOR SHARE;
    IF r.status IS DISTINCT FROM 'BORRADOR' OR r.number IS DISTINCT FROM NEW.run_number THEN
      RAISE EXCEPTION 'salary_advance_decision: a live decision is changed in a draft run only (BR-PAY-054)' USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'VIGENTE' AND NEW.status IN ('LIBERADA', 'LIQUIDADA')
        OR OLD.status = 'LIQUIDADA' AND NEW.status = 'VIGENTE' THEN
    IF NEW.decision <> OLD.decision OR NEW.reason IS DISTINCT FROM OLD.reason THEN
      RAISE EXCEPTION 'salary_advance_decision: a release or a settlement keeps the decision (BR-PAY-054)'
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'salary_advance_decision: % to % is not a transition of BR-PAY-054', OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER salary_advance_decision_guard_tg BEFORE INSERT OR UPDATE ON salary_advance_decision
  FOR EACH ROW EXECUTE FUNCTION salary_advance_decision_guard();
CREATE TRIGGER salary_advance_decision_no_delete_tg BEFORE DELETE ON salary_advance_decision FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER salary_advance_decision_no_truncate_tg BEFORE TRUNCATE ON salary_advance_decision
  FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

ALTER TABLE salary_advance_decision ENABLE ROW LEVEL SECURITY;
ALTER TABLE salary_advance_decision FORCE ROW LEVEL SECURITY;
CREATE POLICY salary_advance_decision_isolation ON salary_advance_decision
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT ON salary_advance_decision TO bba_app;
GRANT INSERT (id, tenant_id, advance_id, payroll_run_id, run_number, decision, reason, decided_by, decided_at, created_at, created_by,
  updated_at, updated_by) ON salary_advance_decision TO bba_app;
GRANT UPDATE (decision, reason, status, entry_id, decided_by, decided_at, released_by, released_at, settled_by, settled_at, updated_at,
  updated_by, version) ON salary_advance_decision TO bba_app;

-- ---- 3. the open balance ----------------------------------------------------------------------------------------------------------

-- V20261213400000's definition: a settled salary advance holds nothing (the whole amount was recovered through the payroll entry).
CREATE OR REPLACE FUNCTION advance_balance(p_tenant uuid, p_advance uuid) RETURNS bigint
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT (CASE WHEN a.status = 'PAGADO' OR (a.status = 'LIQUIDADO' AND a.kind <> 'SUELDO') THEN a.amount ELSE 0 END
          - coalesce((SELECT sum(i.advance_applied - i.advance_isr) FROM public.supplier_invoice i
                       WHERE i.tenant_id = a.tenant_id AND i.advance_id = a.id AND i.status = 'CONTABILIZADA'), 0)
          - coalesce((SELECT sum(r.amount) FROM public.advance_refund r
                       WHERE r.tenant_id = a.tenant_id AND r.advance_id = a.id AND r.status = 'CONTABILIZADO'), 0)
          - coalesce((SELECT sum(x.total) FROM public.expense_report x
                       WHERE x.tenant_id = a.tenant_id AND x.advance_id = a.id AND x.status = 'CONTABILIZADO'), 0))::bigint
    FROM public.advance a
   WHERE a.tenant_id = p_tenant AND a.id = p_advance
$$;

-- ---- 4. the restated functions ------------------------------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION advance_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE_PAGO' OR NEW.version <> 1 OR NEW.account_id IS NOT NULL OR NEW.cancel_reason IS NOT NULL THEN
      RAISE EXCEPTION 'advance %: inserted PENDIENTE_PAGO at version 1, with no account and no cancellation (BR-PAY-045)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- c-27 a: an order's advance is of the order's supplier.
    IF NEW.purchase_order_id IS NOT NULL AND NOT EXISTS (
         SELECT 1 FROM public.purchase_order o
          WHERE o.tenant_id = NEW.tenant_id AND o.id = NEW.purchase_order_id AND o.supplier_id = NEW.supplier_id) THEN
      RAISE EXCEPTION 'advance %: its purchase order is of its supplier (BR-PAY-045)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF (to_jsonb(NEW) - ARRAY['status', 'account_id', 'cancel_reason', 'cancelled_at', 'cancelled_by', 'updated_at', 'updated_by',
                            'version'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'account_id', 'cancel_reason', 'cancelled_at', 'cancelled_by', 'updated_at',
                                             'updated_by', 'version']) THEN
    RAISE EXCEPTION 'advance %: only the status, its account, the cancellation and the update trace change (BR-PAY-045)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'advance %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT ((OLD.status = 'PENDIENTE_PAGO' AND NEW.status = 'PAGADO')
          OR (OLD.status = 'PAGADO' AND NEW.status = 'PENDIENTE_PAGO')
          OR (OLD.status = 'PENDIENTE_PAGO' AND NEW.status = 'CANCELADO')
          OR (OLD.status = 'PAGADO' AND NEW.status = 'LIQUIDADO' AND NEW.kind IN ('EMPLEADO', 'SUELDO'))
          OR (OLD.status = 'LIQUIDADO' AND NEW.status = 'PAGADO')) THEN
    RAISE EXCEPTION 'advance %: % to % is not a transition of BR-PAY-045', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  -- The account is set once, by the first payment's approval (PENDIENTE_PAGO to PAGADO from none), and never changes afterwards.
  IF NEW.account_id IS DISTINCT FROM OLD.account_id
     AND NOT (OLD.account_id IS NULL AND OLD.status = 'PENDIENTE_PAGO' AND NEW.status = 'PAGADO') THEN
    RAISE EXCEPTION 'advance %: the account it lives on is set once, by its first payment''s approval (BR-PAY-045)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-018 as revised (UC-PAY-009 E15, E16): the ledger exempts a payment's debits, which copy their invoices' credits
  -- (BR-JRN-015); an advance's debit copies nothing, so its payment (PENDIENTE_PAGO to PAGADO) needs the account the advance lives on
  -- to be an active posting account that requires no dimension, and the first one the account the role ADVANCES names then. Checked
  -- at this transition only, so a later deactivation never blocks a void.
  IF OLD.status = 'PENDIENTE_PAGO' AND NEW.status = 'PAGADO' THEN
    IF NOT EXISTS (
         SELECT 1 FROM public.account ac
          WHERE ac.tenant_id = NEW.tenant_id AND ac.id = NEW.account_id AND ac.status = 'ACTIVE' AND ac.role = 'POSTING'
            AND NOT ac.require_cost_center AND NOT ac.require_business_line AND NOT ac.require_project) THEN
      RAISE EXCEPTION 'advance %: paid only onto an active posting account that requires no dimension (BR-PAY-018)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.account_id IS NULL AND NOT EXISTS (
         SELECT 1 FROM public.system_account r
          WHERE r.tenant_id = NEW.tenant_id AND r.role = 'ADVANCES' AND r.account_id = NEW.account_id) THEN
      RAISE EXCEPTION 'advance %: its first payment puts it on the account the role ADVANCES names (BR-PAY-045)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- V20261213950000's definition with the salary advance's clauses (T-TRE stage 2): its payment alone, its decisions, no refund and no
-- expense report; every writer that checks an advance (the invoice, the refund, the report, the payment) refuses a SUELDO one here.
CREATE OR REPLACE FUNCTION advance_agrees(p_tenant uuid, p_advance uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a        record;
  s        record;
  v        record;
  f        record;
  balance  bigint;
  x        record;
  d        record;
BEGIN
  SELECT number, kind, supplier_id, employee_id, branch_id, advance_date, purchase_order_id, amount, status INTO a FROM public.advance
   WHERE tenant_id = p_tenant AND id = p_advance FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'advance %: it does not exist', p_advance USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) FILTER (WHERE p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')) AS live,
         count(*) FILTER (WHERE p.status = 'CONTABILIZADO') AS posted,
         coalesce(bool_and(l.amount = a.amount AND p.supplier_id IS NOT DISTINCT FROM a.supplier_id
                           AND p.employee_id IS NOT DISTINCT FROM a.employee_id)
                    FILTER (WHERE p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')), true) AS whole
    INTO s
    FROM public.supplier_payment_line l
    JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
   WHERE l.tenant_id = p_tenant AND l.advance_id = p_advance;
  IF s.live > 1 THEN
    RAISE EXCEPTION 'advance %: one payment pays it, not % (BR-PAY-045)', a.number, s.live USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.whole THEN
    RAISE EXCEPTION 'advance %: its payment is of its supplier and pays its whole amount (BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF (a.status IN ('PAGADO', 'LIQUIDADO')) <> (s.posted = 1) THEN
    RAISE EXCEPTION 'advance %: it is % but % posted payment pays it (BR-PAY-045)', a.number, a.status, s.posted
      USING ERRCODE = 'check_violation';
  END IF;
  IF a.status = 'CANCELADO' AND s.live > 0 THEN
    RAISE EXCEPTION 'advance %: a cancelled advance has no pending or posted payment (BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 14c-1 part b (BR-PAY-032): the invoices that name it, in any status (each one's figures are frozen once inserted).
  SELECT count(*) AS named, count(*) FILTER (WHERE i.status = 'CONTABILIZADA') AS applied,
         coalesce(bool_and((a.kind = 'EMPLEADO' OR i.supplier_id IS NOT DISTINCT FROM a.supplier_id) AND i.branch_id = a.branch_id
                           AND (a.kind <> 'EMPLEADO' OR i.status <> 'CONTABILIZADA' OR i.advance_applied = i.total)
                           AND i.invoice_date >= a.advance_date
                           AND (a.purchase_order_id IS NULL OR i.purchase_order_id IS NOT DISTINCT FROM a.purchase_order_id)), true) AS fits,
         -- Slice 16f-a (BR-PAY-032, BR-PUR-021): an import advance goes only on an invoice of a file it was attached to (any attachment,
         -- live or since detached: the leftover's detach follows the application and this check runs again at every void and refund),
         -- never on a cost after the close; any other advance only on an invoice that belongs to no file.
         coalesce(bool_and(CASE WHEN a.kind = 'IMPORTACION'
                                THEN i.import_file_id IS NOT NULL AND NOT i.late_cost
                                     AND EXISTS (SELECT 1 FROM public.import_file_advance ia
                                                  WHERE ia.tenant_id = i.tenant_id AND ia.file_id = i.import_file_id
                                                    AND ia.advance_id = p_advance)
                                ELSE i.import_file_id IS NULL END), true) AS fits_file
    INTO v
    FROM public.supplier_invoice i
   WHERE i.tenant_id = p_tenant AND i.advance_id = p_advance;
  IF v.named > 0 AND a.kind NOT IN ('PROVEEDOR', 'EMPLEADO', 'IMPORTACION') THEN
    RAISE EXCEPTION 'advance %: an invoice applies a supplier''s, an employee''s or an import''s advance only, not one of kind % (BR-PAY-032)',
      a.number, a.kind USING ERRCODE = 'check_violation';
  END IF;
  IF NOT v.fits_file THEN
    RAISE EXCEPTION 'advance %: an import advance goes on an invoice of the file it was attached to, and no other advance on a file''s invoice (BR-PAY-032, BR-PUR-021)',
      a.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT v.fits THEN
    RAISE EXCEPTION 'advance %: an invoice that applies it is of its supplier and branch, dated on or after it, and of its order when it has one (BR-PAY-032)',
      a.number USING ERRCODE = 'check_violation';
  END IF;
  IF v.applied > 0 AND a.status NOT IN ('PAGADO', 'LIQUIDADO') THEN
    RAISE EXCEPTION 'advance %: a posted invoice applies it, so it stays paid (BR-PAY-032, BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 14c-1 part c (BR-PAY-031): a live refund keeps it PAGADO and names the posted payment that pays it, so that payment is not
  -- voided while the refund lives.
  SELECT count(*) AS live,
         coalesce(bool_and(EXISTS (
           SELECT 1 FROM public.supplier_payment_line l
             JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
            WHERE l.tenant_id = r.tenant_id AND l.advance_id = r.advance_id AND p.id = r.payment_id AND p.status = 'CONTABILIZADO')),
           true) AS paid
    INTO f
    FROM public.advance_refund r
   WHERE r.tenant_id = p_tenant AND r.advance_id = p_advance AND r.status = 'CONTABILIZADO';
  IF f.live > 0 AND (a.status NOT IN ('PAGADO', 'LIQUIDADO') OR NOT f.paid) THEN
    RAISE EXCEPTION 'advance %: a live refund keeps it paid by the posted payment the refund names (BR-PAY-031, BR-PAY-045)', a.number
      USING ERRCODE = 'check_violation';
  END IF;
  balance := public.advance_balance(p_tenant, p_advance);
  IF balance < 0 THEN
    RAISE EXCEPTION 'advance %: its open balance is % (BR-PAY-045)', a.number, balance USING ERRCODE = 'check_violation';
  END IF;
  IF a.kind = 'SUELDO' THEN
    -- T-TRE stage 2 (BR-PAY-053, BR-PAY-054): a salary advance is paid by one employee payment holding that line alone, is recovered
    -- by payroll and never by an invoice (refused above), a refund or an expense report; LIQUIDADO exactly while one decision of a run
    -- is LIQUIDADA, with its balance 0; a decision VIGENTE or LIQUIDADA keeps it paid (the payment is not voided, the advance not
    -- cancelled while payroll counts it).
    IF f.live > 0 OR EXISTS (SELECT 1 FROM public.advance_refund r WHERE r.tenant_id = p_tenant AND r.advance_id = p_advance) THEN
      RAISE EXCEPTION 'advance %: a salary advance is not refunded (BR-PAY-053)', a.number USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.expense_report r WHERE r.tenant_id = p_tenant AND r.advance_id = p_advance) THEN
      RAISE EXCEPTION 'advance %: a salary advance is settled by payroll, not by an expense report (BR-PAY-054)', a.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.supplier_payment_line l
                 JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
                WHERE l.tenant_id = p_tenant AND l.advance_id = p_advance AND p.line_count > 1) THEN
      RAISE EXCEPTION 'advance %: the payment of a salary advance holds that one line alone (BR-PAY-053)', a.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT count(*) FILTER (WHERE s2.status = 'LIQUIDADA') AS settled,
           count(*) FILTER (WHERE s2.status IN ('VIGENTE', 'LIQUIDADA')) AS live
      INTO d FROM public.salary_advance_decision s2 WHERE s2.tenant_id = p_tenant AND s2.advance_id = p_advance;
    IF (a.status = 'LIQUIDADO') <> (d.settled = 1) THEN
      RAISE EXCEPTION 'advance %: it is % but % decisions settle it (BR-PAY-054)', a.number, a.status, d.settled
        USING ERRCODE = 'check_violation';
    END IF;
    IF d.settled > 0 AND balance <> 0 THEN
      RAISE EXCEPTION 'advance %: a settled salary advance holds nothing, not % (BR-PAY-054)', a.number, balance
        USING ERRCODE = 'check_violation';
    END IF;
    IF d.live > 0 AND a.status NOT IN ('PAGADO', 'LIQUIDADO') THEN
      RAISE EXCEPTION 'advance %: a decision of a run keeps it paid (BR-PAY-054)', a.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  -- Slice 14c-2 (BR-PAY-047): LIQUIDADO exactly while one posted expense report names the advance and its balance is 0 (every
  -- application, refund and void after it would leave the balance above 0 or below it); a live report keeps the advance paid.
  SELECT count(*) FILTER (WHERE r.status = 'CONTABILIZADO') AS posted,
         count(*) FILTER (WHERE r.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')) AS live
    INTO x FROM public.expense_report r WHERE r.tenant_id = p_tenant AND r.advance_id = p_advance;
  IF (a.status = 'LIQUIDADO') <> (x.posted = 1) THEN
    RAISE EXCEPTION 'advance %: it is % but % posted expense reports settle it (BR-PAY-047)', a.number, a.status, x.posted
      USING ERRCODE = 'check_violation';
  END IF;
  IF x.posted > 0 AND balance <> 0 THEN
    RAISE EXCEPTION 'advance %: a posted expense report settles it at balance 0, not % (BR-PAY-047)', a.number, balance
      USING ERRCODE = 'check_violation';
  END IF;
  IF x.live > 0 AND a.status NOT IN ('PAGADO', 'LIQUIDADO') THEN
    RAISE EXCEPTION 'advance %: a pending or posted expense report keeps it paid (BR-PAY-047)', a.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- V20261213700100's definition with the salary advance: an employee's payment pays a SUELDO advance too, alone, by a medium that leaves a
-- bank trace, on the advance's date (BR-PAY-053).
CREATE OR REPLACE FUNCTION supplier_payment_lines_agree(p_tenant uuid, p_payment uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  p  record;
  s  record;
BEGIN
  SELECT * INTO p FROM public.supplier_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_payment_line: its payment % does not exist', p_payment USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS n, max(l.line_no) AS hi,
         count(*) FILTER (WHERE l.kind = 'AJUSTE') AS adjustments,
         count(*) FILTER (WHERE l.kind = 'APLICACION') AS invoice_lines,
         count(*) FILTER (WHERE l.kind = 'ANTICIPO') AS advance_lines,
         count(*) FILTER (WHERE l.kind = 'FONDO') AS fund_lines,
         count(*) FILTER (WHERE l.kind = 'ANTICIPO' AND a.kind = 'SUELDO') AS salary_lines,
         coalesce(bool_and(l.kind <> 'ANTICIPO' OR a.kind <> 'SUELDO' OR a.advance_date = p.payment_date), true) AS salary_dated,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'APLICACION'), 0) AS applied,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'REGULARIZACION'), 0) AS regularised,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'COMPENSACION'), 0) AS offsets,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'ANTICIPO'), 0) AS advances,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'FONDO'), 0) AS funds,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'AJUSTE' AND l.side = 'DEBITO'), 0) AS adj_debits,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'AJUSTE' AND l.side = 'CREDITO'), 0) AS adj_credits,
         coalesce(sum(l.isr_amount), 0) AS isr,
         coalesce(bool_and(CASE l.kind
                             WHEN 'APLICACION' THEN coalesce(i.supplier_id = p.supplier_id AND i.invoice_date <= p.payment_date, false)
                             -- BR-PAY-044: a supplier's payment pays a supplier's or an import's advance, an employee's an employee's.
                             WHEN 'ANTICIPO' THEN coalesce(
                               ((p.payee_kind = 'SUPPLIER' AND a.supplier_id = p.supplier_id AND a.kind IN ('PROVEEDOR', 'IMPORTACION'))
                                OR (p.payee_kind = 'EMPLOYEE' AND a.employee_id = p.employee_id AND a.kind IN ('EMPLEADO', 'SUELDO')))
                               AND a.advance_date <= p.payment_date, false)
                             -- BR-PAY-051, BR-PAY-052: a note of the payment's supplier, of the kind the line spends, dated on or before it.
                             WHEN 'REGULARIZACION' THEN coalesce(r.supplier_id = p.supplier_id AND r.kind = 'ABONO'
                                                                 AND r.note_date <= p.payment_date, false)
                             WHEN 'COMPENSACION' THEN
                               CASE WHEN l.regularisation_id IS NOT NULL
                                    THEN coalesce(r.supplier_id = p.supplier_id AND r.kind = 'CARGO' AND r.note_date <= p.payment_date, false)
                                    ELSE coalesce(c.supplier_id = p.supplier_id AND c.note_date <= p.payment_date, false) END
                             -- BR-PAY-048: a fund's restoring line goes to an employee payee, who is the fund's custodian while the
                             -- payment is pending (the posting's own checks are petty_cash_fund_payment_agrees').
                             WHEN 'FONDO' THEN coalesce(p.payee_kind = 'EMPLOYEE' AND (p.status <> 'PENDIENTE_APROBACION'
                               OR (fd.status = 'ACTIVO' AND emp.user_id IS NOT NULL AND emp.user_id = fd.custodian_user_id)), false)
                             ELSE true
                           END), false) AS theirs,
         coalesce(bool_and(l.kind <> 'APLICACION' OR i.isr_mode IS NOT NULL OR (l.isr_suggested = 0 AND l.isr_amount = 0)), false)
           AS isr_ok
    INTO s
    FROM public.supplier_payment_line l
    LEFT JOIN public.supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id
    LEFT JOIN public.advance a ON a.tenant_id = l.tenant_id AND a.id = l.advance_id
    LEFT JOIN public.supplier_regularisation r ON r.tenant_id = l.tenant_id AND r.id = l.regularisation_id
    LEFT JOIN public.supplier_credit_note c ON c.tenant_id = l.tenant_id AND c.id = l.credit_note_id
    LEFT JOIN public.petty_cash_fund fd ON fd.tenant_id = l.tenant_id AND fd.id = l.fund_id
    LEFT JOIN public.employee emp ON emp.tenant_id = p.tenant_id AND emp.id = p.employee_id
   WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment;
  IF s.n <> p.line_count OR s.hi IS DISTINCT FROM p.line_count::integer THEN
    RAISE EXCEPTION 'supplier_payment %: % lines, numbered up to %, but line_count is % (BR-PAY-006)', p.number, s.n, s.hi,
      p.line_count USING ERRCODE = 'check_violation';
  END IF;
  IF s.adjustments > 30 OR s.adjustments = s.n THEN
    RAISE EXCEPTION 'supplier_payment %: at most 30 adjustment lines, and a payment is not made of adjustments alone (BR-PAY-043)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-052: an offset or an ABONO application rides on a payment that applies at least one invoice.
  IF s.invoice_lines = 0 AND (s.offsets > 0 OR s.regularised > 0) THEN
    RAISE EXCEPTION 'supplier_payment %: an offset or an ABONO application needs a line applying an invoice (BR-PAY-052)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- The entry's order: the debits (invoices, advances, ABONO applications), then the adjustment debits, then the credits (the
  -- adjustment credits and the offsets); a line's place in the entry follows from its own number.
  IF EXISTS (
       SELECT 1 FROM (
         SELECT c.cls, lag(c.cls) OVER (ORDER BY c.line_no) AS prev
           FROM (SELECT l.line_no, CASE WHEN l.kind IN ('APLICACION', 'ANTICIPO', 'REGULARIZACION', 'FONDO') THEN 0
                                        WHEN l.kind = 'AJUSTE' AND l.side = 'DEBITO' THEN 1 ELSE 2 END AS cls
                   FROM public.supplier_payment_line l WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment) c) d
        WHERE d.prev > d.cls) THEN
    RAISE EXCEPTION 'supplier_payment %: the lines run by kind: invoices, advances, fund restorations and ABONO applications, adjustment debits, then adjustment credits and offsets (BR-PAY-043, BR-PAY-052)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-044: an employee is paid advances and adjustments only, at least one advance (no invoice, note or offset).
  IF p.payee_kind = 'EMPLOYEE' AND (s.advance_lines + s.fund_lines = 0 OR s.n <> s.advance_lines + s.fund_lines + s.adjustments) THEN
    RAISE EXCEPTION 'supplier_payment %: an employee is paid by advance, fund and adjustment lines only, at least one advance or fund (BR-PAY-044, BR-PAY-048)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-053: the payment of a salary advance holds that one line alone, by cheque, ACH or electronic transfer, dated the advance's.
  IF s.salary_lines > 0 AND (s.n <> 1 OR p.method NOT IN ('CHEQUE', 'ACH', 'ELECTRONICO') OR NOT s.salary_dated) THEN
    RAISE EXCEPTION 'supplier_payment %: the payment of a salary advance holds that line alone, by cheque, ACH or electronic transfer, dated the advance''s (BR-PAY-053)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF s.applied + s.regularised <> p.total::numeric THEN
    RAISE EXCEPTION 'supplier_payment %: its total is not its lines'' sum (the APLICACION and REGULARIZACION lines, BR-PAY-006)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF s.isr <> p.isr_total::numeric THEN
    RAISE EXCEPTION 'supplier_payment %: its isr_total is not its lines'' ISR (BR-PAY-026)', p.number USING ERRCODE = 'check_violation';
  END IF;
  IF p.bank_amount::numeric <> s.applied + s.regularised - s.isr + s.advances + s.funds + s.adj_debits - s.adj_credits - s.offsets THEN
    RAISE EXCEPTION 'supplier_payment %: its bank amount is its total less the ISR plus its advances, fund restorations and adjustment debits less its adjustment credits and offsets (BR-PAY-018, BR-PAY-043, BR-PAY-045, BR-PAY-048, BR-PAY-052)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.isr_ok THEN
    RAISE EXCEPTION 'supplier_payment %: a line carries ISR only on an invoice with a withholding mode (BR-PAY-025)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.theirs THEN
    RAISE EXCEPTION 'supplier_payment %: each line pays an invoice of its supplier, an advance or a note of it, dated on or before the payment (BR-PAY-006, BR-PAY-045, BR-PAY-052)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- V20261211160200's definition with the second freeze of a late reference: the one payroll holds (BR-PAY-054).
CREATE OR REPLACE FUNCTION supplier_payment_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r  record;
BEGIN
  -- No row (an unknown round) leaves every field of r null, which the checks below refuse.
  SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'PAYMENT' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'supplier_payment %: the round is not this payment''s', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE_APROBACION' OR NEW.version <> 1 OR NEW.entry_id IS NOT NULL THEN
      RAISE EXCEPTION 'supplier_payment %: a payment is inserted PENDIENTE_APROBACION at version 1, with no entry', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-017: its first round, open, just submitted by whoever prepared the payment.
    IF r.status IS DISTINCT FROM 'OPEN' OR r.number IS DISTINCT FROM 1
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                         AND actor_id = NEW.created_by)
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT') THEN
      RAISE EXCEPTION 'supplier_payment %: a new payment names its first round, open and just submitted by its preparer (BR-PAY-017)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-006, BR-PAY-018: an active bank account of the company, and the ledger account it names now.
    IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                    WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.active
                      AND b.ledger_account_id = NEW.bank_ledger_account_id) THEN
      RAISE EXCEPTION 'supplier_payment %: prepared from an active bank account, crediting its ledger account (BR-PAY-006, BR-PAY-018)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- The generated key is not computed yet in a BEFORE trigger (NEW holds null); it follows the reference, compared by the clause
  -- below, so it is left out. bank_amount is written at the insert (since 14c-1) and frozen as every column not named here.
  IF (to_jsonb(NEW) - ARRAY['status', 'entry_id', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version',
                            'reference', 'reference_key', 'bank_lot', 'reference_set_at', 'reference_set_by'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'entry_id', 'void_reason', 'voided_at', 'voided_by', 'updated_at',
                                             'updated_by', 'version', 'reference', 'reference_key', 'bank_lot', 'reference_set_at',
                                             'reference_set_by']) THEN
    RAISE EXCEPTION 'supplier_payment %: only the status, its entry, the void, a late reference and the update trace change (BR-PAY-017)',
      OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'supplier_payment %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-029: an ACH or electronic payment's reference and lot are given or changed only once it is posted, in a change of their
  -- own that records who and when; a cheque's number and a transfer's reference never change (BR-PAY-016).
  IF NEW.reference IS DISTINCT FROM OLD.reference OR NEW.bank_lot IS DISTINCT FROM OLD.bank_lot
     OR NEW.reference_set_at IS DISTINCT FROM OLD.reference_set_at OR NEW.reference_set_by IS DISTINCT FROM OLD.reference_set_by THEN
    IF NOT (OLD.status = 'CONTABILIZADO' AND NEW.status = 'CONTABILIZADO' AND OLD.method IN ('ACH', 'ELECTRONICO')
            AND NEW.reference IS NOT NULL AND NEW.reference_set_at IS NOT NULL AND NEW.reference_set_by IS NOT NULL) THEN
      RAISE EXCEPTION 'supplier_payment %: an ACH or electronic reference is completed or changed only on a posted payment, by a change of its own (BR-PAY-029)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-054: while a run of payroll counts the salary advance the payment pays (a DESCONTAR decision VIGENTE or LIQUIDADA), the
    -- reference stays as it was.
    IF EXISTS (SELECT 1 FROM public.supplier_payment_line pl
                 JOIN public.salary_advance_decision d ON d.tenant_id = pl.tenant_id AND d.advance_id = pl.advance_id
                WHERE pl.tenant_id = OLD.tenant_id AND pl.payment_id = OLD.id AND d.decision = 'DESCONTAR'
                  AND d.status IN ('VIGENTE', 'LIQUIDADA')) THEN
      RAISE EXCEPTION 'supplier_payment %: the reference of a payment of a salary advance that payroll counts is frozen (BR-PAY-054)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.status = OLD.status THEN
    -- Only a posted payment's reference changes with its status kept: the entry and the void stay.
    IF OLD.status <> 'CONTABILIZADO'
       OR NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.void_reason IS DISTINCT FROM OLD.void_reason
       OR NEW.voided_at IS DISTINCT FROM OLD.voided_at OR NEW.voided_by IS DISTINCT FROM OLD.voided_by
       OR NOT (NEW.reference IS DISTINCT FROM OLD.reference OR NEW.bank_lot IS DISTINCT FROM OLD.bank_lot
               OR NEW.reference_set_at IS DISTINCT FROM OLD.reference_set_at) THEN
      RAISE EXCEPTION 'supplier_payment %: % to % is not a transition of BR-PAY-017 or BR-PAY-019', OLD.number, OLD.status, NEW.status
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'CONTABILIZADO' THEN
    IF r.status IS DISTINCT FROM 'APPROVED' THEN
      RAISE EXCEPTION 'supplier_payment %: CONTABILIZADO only with its round approved (BR-PAY-017)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'RECHAZADO' THEN
    IF r.status IS DISTINCT FROM 'REJECTED' THEN
      RAISE EXCEPTION 'supplier_payment %: RECHAZADO only with its round rejected (BR-PAY-017)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO' THEN
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id THEN
      RAISE EXCEPTION 'supplier_payment %: a void keeps its entry (BR-PAY-019)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-007: whoever prepared the payment cannot void it (voided_by is set exactly when ANULADO, supplier_payment_void_ck).
    IF NEW.voided_by = OLD.created_by THEN
      RAISE EXCEPTION 'supplier_payment %: whoever prepared a payment cannot void it (BR-APR-007)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'supplier_payment %: % to % is not a transition of BR-PAY-017 or BR-PAY-019', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- ---- 5. the decision's check -----------------------------------------------------------------------------------------------------

-- A decision's insert or change checks its advance at commit (advance_agrees, which takes the advance FOR NO KEY UPDATE, held by the
-- application's call before any decision row).
CREATE FUNCTION salary_advance_decision_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.advance_agrees(NEW.tenant_id, NEW.advance_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER salary_advance_decision_check_tg
  AFTER INSERT OR UPDATE ON salary_advance_decision DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION salary_advance_decision_check();
