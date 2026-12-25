-- The refund that pays a customer what is owed on a credit sale, T-REF stage 5b (2026-12-25; docs/decisions/lists/v344/T-REF.md "REF-B";
-- V344:Q3a to Q3h). Owning module: sales (sales.sal). Implements: BR-SAL-051, BR-SAL-052 and the refund side of BR-SAL-053;
-- UC-SAL-060 to UC-SAL-067; BR-APR-002, BR-APR-007, BR-TRE-018, BR-NUM-002 (RCL).
--
-- One refund pays one sale's payable, whole or in part, by cheque or transfer. PENDIENTE -> CONTABILIZADO (approval: its EG entry, payable
-- to bank, and its REEMBOLSO movement), RECHAZADO or RETIRADO; CONTABILIZADO -> ANULADO (the reversal and REEMBOLSO_ANULADO). Its amount
-- is at most what the sale's confirmed money calls for less the other live refunds (PENDIENTE and CONTABILIZADO), at the preparation and at
-- the approval, both under the sale's lock, which the guard takes itself. No database check ties a PENDIENTE amount to the payable: a
-- cheque's return takes the payable out from under it, and the approval is what checks again.
-- Holds of a live refund (BR-SAL-052): no receipt's or abono's void, no confirmation removed, no credit note's cancellation asked. A
-- cheque's return, a return's void and the certifier's answers are facts and are never held. The note's hold is a trigger of its own
-- rather than a restatement of sale_note_guard, so that a branch restating that guard cannot drop it.
--
-- Lock order (sales.sal, as built): a preparation takes the sale FOR NO KEY UPDATE, the customer FOR SHARE, the bank account FOR SHARE,
-- the bank reference's claim, the RCL counter, the engine's round, the insert. An approval: the refund FOR NO KEY UPDATE, the sale, the
-- customer FOR SHARE, the engine's step, the bank account (BankAccounts.markUsed), Postings.post, the payable's movement, the refund's
-- update. A rejection and a withdrawal: the refund, the engine's step, the claim's release, the update. A void: the refund, the sale,
-- the customer (Customers.lock), Postings.voidFor, the movement, a transfer's release, the update, then the sale's transfers. Every
-- writer of a sale's money takes the sale before the customer, so an approval and a return, a void or a note queue on the sale.
--
-- Restated, each whole from its newest text: customer_refund_movement_check (V20261224120000), receipt_guard (V20261225100000),
-- customer_note_guard (V20261213010000), approval_step_guard and approval_round_withdrawn_check (V20261219060700). CREATE OR REPLACE keeps
-- owner, grants and security attributes. journal_entry_line_account_guard already exempts the refund's debit (V20261224120000).
--
-- 1 ---------------------------------------------------------------------------------------------------------------------------------
CREATE TABLE customer_refund (
  id                      uuid        PRIMARY KEY,
  tenant_id               uuid        NOT NULL REFERENCES tenant (id),
  number                  text        COLLATE "C" NOT NULL CONSTRAINT customer_refund_number_ck CHECK (number ~ '^RCL-[0-9]{4}-[0-9]{6,}$'),
  customer_id             uuid        NOT NULL,
  sale_id                 uuid        NOT NULL,
  amount                  bigint      NOT NULL CONSTRAINT customer_refund_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  refund_date             date        NOT NULL CONSTRAINT customer_refund_date_ck CHECK (refund_date >= DATE '2026-01-01'),
  method                  text        NOT NULL CONSTRAINT customer_refund_method_ck CHECK (method IN ('CHEQUE', 'TRANSFERENCIA')),
  bank_account_id         uuid        NOT NULL,
  bank_ledger_account_id  uuid        NOT NULL,
  reference               text        NOT NULL CONSTRAINT customer_refund_reference_ck CHECK (
                                        char_length(reference) BETWEEN 1 AND 40 AND (method <> 'CHEQUE' OR reference ~ '^[0-9]{1,20}$')),
  -- The account the sale's first movement fixed, which the refund debits.
  payable_account_id      uuid        NOT NULL,
  -- The customer's legal name when the refund was prepared.
  payee_name              text        NOT NULL CONSTRAINT customer_refund_payee_ck CHECK (char_length(payee_name) BETWEEN 1 AND 250),
  -- Who had confirmed the sale's cheques when it was prepared: none of them approves it (V344:Q3h). The guard sets it.
  cheque_confirmers       uuid[]      NOT NULL DEFAULT '{}',
  status                  text        NOT NULL DEFAULT 'PENDIENTE' CONSTRAINT customer_refund_status_ck
                                        CHECK (status IN ('PENDIENTE', 'CONTABILIZADO', 'RECHAZADO', 'RETIRADO', 'ANULADO')),
  current_round_id        uuid        NOT NULL,
  approved_by             uuid,
  approved_at             timestamptz,
  entry_id                uuid,
  rejection_reason        text        CONSTRAINT customer_refund_rejection_reason_ck CHECK (char_length(rejection_reason) BETWEEN 1 AND 500),
  void_reason             text        CONSTRAINT customer_refund_void_reason_ck CHECK (char_length(void_reason) BETWEEN 1 AND 500),
  voided_at               timestamptz,
  voided_by               uuid,
  created_at              timestamptz NOT NULL DEFAULT now(),
  created_by              uuid        NOT NULL,
  updated_at              timestamptz NOT NULL DEFAULT now(),
  updated_by              uuid        NOT NULL,
  version                 bigint      NOT NULL DEFAULT 1,
  CONSTRAINT customer_refund_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT customer_refund_approval_ck CHECK (
    (status IN ('CONTABILIZADO', 'ANULADO')) = (entry_id IS NOT NULL)
    AND (entry_id IS NULL) = (approved_by IS NULL) AND (entry_id IS NULL) = (approved_at IS NULL)),
  CONSTRAINT customer_refund_rejected_ck CHECK ((status = 'RECHAZADO') = (rejection_reason IS NOT NULL)),
  CONSTRAINT customer_refund_void_ck CHECK (
    (status = 'ANULADO') = (void_reason IS NOT NULL) AND (void_reason IS NULL) = (voided_at IS NULL)
    AND (void_reason IS NULL) = (voided_by IS NULL)),
  CONSTRAINT customer_refund_sale_fk FOREIGN KEY (tenant_id, sale_id) REFERENCES sale (tenant_id, id),
  CONSTRAINT customer_refund_customer_fk FOREIGN KEY (tenant_id, customer_id) REFERENCES customer (tenant_id, id),
  CONSTRAINT customer_refund_bank_account_fk FOREIGN KEY (tenant_id, bank_account_id) REFERENCES bank_account (tenant_id, id),
  CONSTRAINT customer_refund_ledger_account_fk FOREIGN KEY (tenant_id, bank_ledger_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT customer_refund_payable_account_fk FOREIGN KEY (tenant_id, payable_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT customer_refund_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT customer_refund_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);
CREATE UNIQUE INDEX customer_refund_number_uq ON customer_refund (tenant_id, number);
-- A sale's live refunds: the ceiling, the holds, the sale's refunds (UC-SAL-060, UC-SAL-062, UC-SAL-063).
CREATE INDEX customer_refund_sale_idx ON customer_refund (tenant_id, sale_id);
-- UC-SAL-060's default order and date range; the treasury tray (UC-REP-025).
CREATE INDEX customer_refund_date_idx ON customer_refund (tenant_id, refund_date, number, id);
-- A customer's refunds (UC-SAL-060 by customer).
CREATE INDEX customer_refund_customer_idx ON customer_refund (tenant_id, customer_id);
-- The pending ones (UC-SAL-060 by status).
CREATE INDEX customer_refund_pending_idx ON customer_refund (tenant_id, refund_date, number, id) WHERE status = 'PENDIENTE';
CREATE UNIQUE INDEX customer_refund_entry_uq ON customer_refund (tenant_id, entry_id) WHERE entry_id IS NOT NULL;
CREATE UNIQUE INDEX customer_refund_round_uq ON customer_refund (tenant_id, current_round_id);
-- The other foreign keys' indexes.
CREATE INDEX customer_refund_bank_account_idx ON customer_refund (tenant_id, bank_account_id);
CREATE INDEX customer_refund_ledger_account_idx ON customer_refund (tenant_id, bank_ledger_account_id);
CREATE INDEX customer_refund_payable_account_idx ON customer_refund (tenant_id, payable_account_id);

ALTER TABLE customer_refund ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer_refund FORCE ROW LEVEL SECURITY;
CREATE POLICY customer_refund_isolation ON customer_refund
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());
GRANT SELECT ON customer_refund TO bba_app;
GRANT INSERT (id, tenant_id, number, customer_id, sale_id, amount, refund_date, method, bank_account_id, bank_ledger_account_id, reference,
  payable_account_id, payee_name, current_round_id, created_at, created_by, updated_at, updated_by) ON customer_refund TO bba_app;
GRANT UPDATE (status, approved_by, approved_at, entry_id, rejection_reason, void_reason, voided_at, voided_by, updated_at, updated_by,
  version) ON customer_refund TO bba_app;

-- 2 ---------------------------------------------------------------------------------------------------------------------------------
-- BR-SAL-052: refuses while a live refund stands on the sale, under the sale's lock, which every refund's insert and approval take.
CREATE FUNCTION customer_refund_hold(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  held text;
BEGIN
  -- A snapshot older than the lock would not see a refund committed meanwhile.
  IF current_setting('transaction_isolation') <> 'read committed' THEN
    RAISE EXCEPTION 'a refund''s holds are checked in a READ COMMITTED transaction only (BR-SAL-052)' USING ERRCODE = 'check_violation';
  END IF;
  PERFORM 1 FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale FOR NO KEY UPDATE;
  SELECT string_agg(f.number, ', ' ORDER BY f.number) INTO held FROM public.customer_refund f
   WHERE f.tenant_id = p_tenant AND f.sale_id = p_sale AND f.status IN ('PENDIENTE', 'CONTABILIZADO');
  IF held IS NOT NULL THEN
    RAISE EXCEPTION 'a live refund (%) stands on the sale (BR-SAL-052)', held USING ERRCODE = 'check_violation';
  END IF;
END
$$;
GRANT EXECUTE ON FUNCTION customer_refund_hold(uuid, uuid) TO bba_app;

-- BR-SAL-051, BR-SAL-053: what the refunds of a sale may add up to now, max(N + confirmed M + W + B - T, 0): T its total (0 once voided),
-- N its authorised credit notes, M the money received less the cheques not confirmed, W the IVA withheld, B its abonos.
CREATE FUNCTION customer_refund_ceiling(p_tenant uuid, p_sale uuid) RETURNS numeric
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT greatest(
    coalesce((SELECT sum(x.amount - CASE WHEN r.form = 'CHEQUE' AND r.funds_released_on IS NULL THEN x.amount - x.vat_withheld ELSE 0 END)
                FROM public.receipt_application x
                JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
               WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO'), 0)
    + coalesce((SELECT sum(a.amount) FROM public.customer_note_application a
                  JOIN public.customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id
                 WHERE a.tenant_id = p_tenant AND a.sale_id = p_sale AND n.status = 'CONTABILIZADA'), 0)
    + coalesce((SELECT sum(t.total) FROM public.sale_note t
                 WHERE t.tenant_id = p_tenant AND t.sale_id = p_sale AND t.type = 'NCV' AND t.refund_form = 'SALDO'
                   AND t.status = 'AUTORIZADA'), 0)
    - (SELECT CASE WHEN s.status = 'ANULADA' THEN 0 ELSE s.total END FROM public.sale s WHERE s.tenant_id = p_tenant AND s.id = p_sale),
    0)
$$;
GRANT EXECUTE ON FUNCTION customer_refund_ceiling(uuid, uuid) TO bba_app;

-- The refund's life (BR-SAL-051, BR-APR-002, BR-APR-007), for the owner too. It takes the sale's lock before it reads the sale's money.
CREATE FUNCTION customer_refund_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r          record;
  s          record;
  own        text[];
  trace      text[] := ARRAY['status', 'updated_at', 'updated_by', 'version'];
  confirmers uuid[];
  released   date;
  others     numeric;
  paying     boolean;
BEGIN
  SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'CUSTOMER_REFUND' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'customer_refund %: the round is not this refund''s', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  -- A snapshot older than the locks would miss a return, a void or a note committed meanwhile: at the preparation and the approval, and at
  -- a void, whose transfers give back only what is still due.
  IF current_setting('transaction_isolation') <> 'read committed' THEN
    RAISE EXCEPTION 'customer_refund %: written in a READ COMMITTED transaction only (BR-SAL-051)', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  -- What prepares or posts money is checked against the sale as it stands under its lock.
  paying := TG_OP = 'INSERT';
  IF TG_OP = 'UPDATE' THEN
    paying := OLD.status = 'PENDIENTE' AND NEW.status = 'CONTABILIZADO';
  END IF;
  IF paying THEN
    SELECT number, condition, customer_id INTO s FROM public.sale WHERE tenant_id = NEW.tenant_id AND id = NEW.sale_id FOR NO KEY UPDATE;
    IF NOT FOUND OR s.condition IS DISTINCT FROM 'CREDITO' OR s.customer_id IS DISTINCT FROM NEW.customer_id THEN
      RAISE EXCEPTION 'customer_refund %: a refund is of a credit sale and its customer (BR-SAL-051)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.sale_note t
                WHERE t.tenant_id = NEW.tenant_id AND t.sale_id = NEW.sale_id AND t.type = 'NCV'
                  AND t.fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE')) THEN
      RAISE EXCEPTION 'customer_refund %: none while a note of the sale waits for the certifier (BR-SAL-051)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT coalesce(sum(f.amount), 0) INTO others FROM public.customer_refund f
     WHERE f.tenant_id = NEW.tenant_id AND f.sale_id = NEW.sale_id AND f.id <> NEW.id AND f.status IN ('PENDIENTE', 'CONTABILIZADO');
    IF NEW.amount > public.customer_refund_ceiling(NEW.tenant_id, NEW.sale_id) - others THEN
      RAISE EXCEPTION 'customer_refund %: % is more than the sale''s confirmed money calls for less its other live refunds (BR-SAL-051, BR-SAL-053)',
        NEW.number, NEW.amount USING ERRCODE = 'check_violation';
    END IF;
    SELECT coalesce(array_agg(DISTINCT c.funds_confirmed_by), '{}'), max(c.funds_released_on) INTO confirmers, released
      FROM public.receipt_application x
      JOIN public.receipt c ON c.tenant_id = x.tenant_id AND c.id = x.receipt_id
     WHERE x.tenant_id = NEW.tenant_id AND x.sale_id = NEW.sale_id AND c.status = 'CONTABILIZADO' AND c.funds_confirmed_by IS NOT NULL;
    IF NEW.refund_date < released THEN
      RAISE EXCEPTION 'customer_refund %: dated on or after the day its cheques'' funds were released (BR-SAL-053)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;

  IF TG_OP = 'INSERT' THEN
    NEW.cheque_confirmers := confirmers;
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR r.status <> 'OPEN' OR r.number <> 1
       OR NEW.updated_by IS DISTINCT FROM NEW.created_by
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT')
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                         AND actor_id = NEW.created_by) THEN
      RAISE EXCEPTION 'customer_refund %: a new refund is PENDIENTE at version 1 with its first round, just submitted by its preparer (BR-SAL-051)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.refund_date > (NEW.created_at AT TIME ZONE 'America/Guatemala')::date THEN
      RAISE EXCEPTION 'customer_refund %: dated today or earlier (BR-SAL-051)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM public.bank_account b WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id
                    AND b.ledger_account_id = NEW.bank_ledger_account_id AND b.active AND b.currency = 'GTQ') THEN
      RAISE EXCEPTION 'customer_refund %: paid from an active bank account in GTQ (BR-SAL-051)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.payable_account_id IS DISTINCT FROM (
         SELECT m.account_id FROM public.customer_refund_movement m
          WHERE m.tenant_id = NEW.tenant_id AND m.sale_id = NEW.sale_id ORDER BY m.created_at, m.id LIMIT 1) THEN
      RAISE EXCEPTION 'customer_refund %: it debits the payable account the sale''s first movement fixed (BR-SAL-050)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.payee_name IS DISTINCT FROM (
         SELECT c.legal_name FROM public.customer c WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.customer_id) THEN
      RAISE EXCEPTION 'customer_refund %: its payee is the customer (BR-SAL-051)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF OLD.status = 'PENDIENTE' AND NEW.status = 'CONTABILIZADO' THEN
    own := trace || ARRAY['approved_by', 'approved_at', 'entry_id'];
    -- BR-APR-002, V344:Q3h: its round approved by the updater, who neither prepared it nor confirmed a cheque counted in it.
    IF r.status <> 'APPROVED' OR NEW.updated_by = NEW.created_by OR NEW.approved_by IS DISTINCT FROM NEW.updated_by
       OR NEW.approved_at IS DISTINCT FROM NEW.updated_at
       OR NEW.updated_by = ANY(OLD.cheque_confirmers) OR NEW.updated_by = ANY(confirmers)
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'APPROVE'
                         AND actor_id IS NOT DISTINCT FROM NEW.updated_by) THEN
      RAISE EXCEPTION 'customer_refund %: CONTABILIZADO only with its round approved by the updater, who neither prepared it nor confirmed a cheque counted in it (BR-APR-002, BR-SAL-053)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'RECHAZADO' THEN
    own := trace || ARRAY['rejection_reason'];
    IF r.status <> 'REJECTED' OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'REJECT'
            AND actor_id IS NOT DISTINCT FROM NEW.updated_by AND reason = NEW.rejection_reason) THEN
      RAISE EXCEPTION 'customer_refund %: RECHAZADO only with its round rejected by the updater, with the same reason (BR-APR-002)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'RETIRADO' THEN
    own := trace;
    IF r.status <> 'WITHDRAWN' OR NEW.updated_by IS DISTINCT FROM NEW.created_by OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'WITHDRAW'
            AND actor_id IS NOT DISTINCT FROM NEW.created_by) THEN
      RAISE EXCEPTION 'customer_refund %: RETIRADO only with its round withdrawn by its preparer (BR-SAL-051)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO' THEN
    own := trace || ARRAY['void_reason', 'voided_at', 'voided_by'];
    -- BR-APR-007, V344:Q3d: neither the preparer nor the approver voids it.
    IF NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_by = NEW.created_by OR NEW.voided_by = OLD.approved_by THEN
      RAISE EXCEPTION 'customer_refund %: voided by a person who neither prepared nor approved it (BR-APR-007)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'customer_refund %: % to % is not a change of BR-SAL-051', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'customer_refund %: only the status and the decision''s columns change (BR-SAL-051)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'customer_refund %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;
CREATE TRIGGER customer_refund_guard_tg BEFORE INSERT OR UPDATE ON customer_refund
  FOR EACH ROW EXECUTE FUNCTION customer_refund_guard();
CREATE TRIGGER customer_refund_no_delete_tg BEFORE DELETE ON customer_refund FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER customer_refund_no_truncate_tg BEFORE TRUNCATE ON customer_refund FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- At commit: the refund, its entry, its movements and its bank reference agree (BR-JRN-014, BR-TRE-018).
CREATE FUNCTION customer_refund_agrees(p_tenant uuid, p_refund uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  f     record;
  sl    record;
  live  bigint;
  named bigint;
BEGIN
  SELECT * INTO f FROM public.customer_refund WHERE tenant_id = p_tenant AND id = p_refund;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'customer_refund: an entry or a movement of a refund needs its refund (BR-JRN-014)' USING ERRCODE = 'check_violation';
  END IF;
  -- A live refund holds its bank reference; a voided cheque keeps its number, a voided transfer and an undecided one's end free theirs.
  -- The claim is of the refund's own account, method and reference, and the only live one of the refund.
  SELECT count(*), count(*) FILTER (WHERE b.bank_account_id = f.bank_account_id AND b.voucher_kind = f.method
                                      AND b.reference_key = public.bank_reference_key(f.method, f.reference))
    INTO live, named FROM public.bank_reference b
   WHERE b.tenant_id = p_tenant AND b.document_type = 'CUSTOMER_REFUND' AND b.document_id = f.id AND b.released_at IS NULL;
  IF live <> named
     OR named <> (CASE WHEN f.status IN ('PENDIENTE', 'CONTABILIZADO') OR (f.status = 'ANULADO' AND f.method = 'CHEQUE')
                       THEN 1 ELSE 0 END) THEN
    RAISE EXCEPTION 'customer_refund %: its bank reference is claimed while it lives, and by a cheque for good (BR-TRE-018)', f.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.customer_refund_movement m
       WHERE m.tenant_id = p_tenant AND m.document_type = 'CUSTOMER_REFUND' AND m.document_id = f.id AND m.kind = 'REEMBOLSO'
         AND m.sale_id = f.sale_id AND m.amount = -f.amount AND m.account_id = f.payable_account_id AND m.entry_id = f.entry_id
         AND m.event_date = f.refund_date)
     <> (CASE WHEN f.status IN ('CONTABILIZADO', 'ANULADO') THEN 1 ELSE 0 END)
     OR (SELECT count(*) FROM public.customer_refund_movement m
          WHERE m.tenant_id = p_tenant AND m.document_type = 'CUSTOMER_REFUND' AND m.document_id = f.id AND m.kind = 'REEMBOLSO_ANULADO'
            AND m.sale_id = f.sale_id AND m.amount = f.amount)
        <> (CASE WHEN f.status = 'ANULADO' THEN 1 ELSE 0 END) THEN
    RAISE EXCEPTION 'customer_refund %: a posted refund has its movement, and a voided one the movement that gives it back (BR-SAL-051)',
      f.number USING ERRCODE = 'check_violation';
  END IF;
  IF f.status IN ('PENDIENTE', 'RECHAZADO', 'RETIRADO') THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = p_tenant AND e.document_type = 'CUSTOMER_REFUND' AND e.document_id = f.id) THEN
      RAISE EXCEPTION 'customer_refund %: a refund not approved has no entry (BR-SAL-051)', f.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  SELECT l.branch_id, l.cost_center_id, l.business_line_id, l.project_id INTO sl
    FROM public.sale s JOIN public.journal_entry_line l ON l.tenant_id = s.tenant_id AND l.entry_id = s.entry_id AND l.line_no = 1
   WHERE s.tenant_id = p_tenant AND s.id = f.sale_id;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = p_tenant AND e.id = f.entry_id AND e.origin = 'SALES' AND e.type = 'EG'
          AND e.document_type = 'CUSTOMER_REFUND' AND e.document_id = f.id AND e.document_purpose = 'MAIN'
          AND e.document_date = f.refund_date AND e.total = f.amount AND e.line_count = 2
          AND e.status = CASE f.status WHEN 'CONTABILIZADO' THEN 'POSTED' ELSE 'VOIDED' END)
     OR (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = p_tenant AND l.entry_id = f.entry_id) <> 2
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = p_tenant AND l.entry_id = f.entry_id
          AND NOT ((l.line_no = 1 AND l.debit = f.amount AND l.credit = 0 AND l.account_id = f.payable_account_id
                    AND l.branch_id IS NOT DISTINCT FROM sl.branch_id AND l.cost_center_id IS NOT DISTINCT FROM sl.cost_center_id
                    AND l.business_line_id IS NOT DISTINCT FROM sl.business_line_id AND l.project_id IS NOT DISTINCT FROM sl.project_id)
                   OR (l.line_no = 2 AND l.credit = f.amount AND l.debit = 0 AND l.account_id = f.bank_ledger_account_id
                       AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL))) THEN
    RAISE EXCEPTION 'customer_refund %: its entry debits the payable and credits its bank''s ledger account for its amount, posted while it stands (BR-SAL-051, BR-JRN-014)',
      f.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;
GRANT EXECUTE ON FUNCTION customer_refund_agrees(uuid, uuid) TO bba_app;

CREATE FUNCTION customer_refund_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.customer_refund_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER customer_refund_check_tg AFTER INSERT OR UPDATE OF status ON customer_refund DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION customer_refund_check();

-- A claim released or added by hand: the refund that it names refuses at commit, or its absence does. Deferred, as a preparation claims
-- before the refund's insert, and a rejection, a withdrawal and a transfer's void release before they write the refund's status.
CREATE FUNCTION bank_reference_customer_refund_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.customer_refund_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER bank_reference_customer_refund_tg AFTER INSERT OR UPDATE ON bank_reference DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'CUSTOMER_REFUND') EXECUTE FUNCTION bank_reference_customer_refund_check();

CREATE FUNCTION journal_entry_customer_refund_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.customer_refund f
                  WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.document_id AND f.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: a refund''s entry is the one its refund names (BR-JRN-014)', NEW.number USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.customer_refund_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER journal_entry_customer_refund_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'CUSTOMER_REFUND') EXECUTE FUNCTION journal_entry_customer_refund_check();

-- BR-SAL-052: the cancellation of a credit note is not asked while a live refund stands on its sale. The certifier's rejection of a note
-- still pending is a fact and passes. A debit note moves nothing of the sale's figures.
CREATE FUNCTION sale_note_refund_hold() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.customer_refund_hold(NEW.tenant_id, NEW.sale_id);
  RETURN NEW;
END
$$;
CREATE TRIGGER sale_note_refund_hold_tg BEFORE UPDATE OF fel_status ON sale_note
  FOR EACH ROW WHEN (NEW.type = 'NCV' AND NEW.fel_status = 'ANULACION_PENDIENTE' AND OLD.fel_status IS DISTINCT FROM 'ANULACION_PENDIENTE')
  EXECUTE FUNCTION sale_note_refund_hold();

-- 3 ---------------------------------------------------------------------------------------------------------------------------------
-- Restatements.

-- customer_refund_movement_check, from V20261224120000: the refund's two kinds, and the refund that moves back what it paid.
CREATE OR REPLACE FUNCTION customer_refund_movement_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n   record;
  on_ date;
BEGIN
  IF NEW.kind IN ('REEMBOLSO', 'REEMBOLSO_ANULADO') THEN
    -- T-REF stage 5b (BR-SAL-051): a refund's movement is what its entry, or its reversal, took from the payable.
    SELECT sale_id, amount, payable_account_id, entry_id INTO n FROM public.customer_refund
     WHERE tenant_id = NEW.tenant_id AND id = NEW.document_id;
    IF NOT FOUND OR n.sale_id <> NEW.sale_id OR abs(NEW.amount) <> n.amount OR NEW.account_id <> n.payable_account_id
       OR (NEW.kind = 'REEMBOLSO' AND NEW.entry_id IS DISTINCT FROM n.entry_id)
       OR (NEW.kind = 'REEMBOLSO_ANULADO' AND NOT EXISTS (SELECT 1 FROM public.journal_entry e
                                                          WHERE e.tenant_id = NEW.tenant_id AND e.id = NEW.entry_id
                                                            AND e.reversal_of = n.entry_id AND e.entry_date = NEW.event_date)) THEN
      RAISE EXCEPTION 'customer_refund_movement: a refund''s movement is what its entry, or its reversal, moved out of the payable (BR-SAL-051)'
        USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.customer_refund_agrees(NEW.tenant_id, NEW.document_id);
    -- A refund is never dated before the payable: from its date on, by entry date and by event date, the payable holds it.
    IF NEW.kind = 'REEMBOLSO' THEN
      SELECT entry_date INTO on_ FROM public.journal_entry WHERE tenant_id = NEW.tenant_id AND id = NEW.entry_id;
      IF EXISTS (
           SELECT 1 FROM (
             SELECT e.entry_date AS day, sum(sum(m.amount)) OVER (ORDER BY e.entry_date) AS held
               FROM public.customer_refund_movement m
               JOIN public.journal_entry e ON e.tenant_id = m.tenant_id AND e.id = m.entry_id
              WHERE m.tenant_id = NEW.tenant_id AND m.sale_id = NEW.sale_id GROUP BY e.entry_date) d
            WHERE d.day >= on_ AND d.held < 0)
         OR EXISTS (
           SELECT 1 FROM (
             SELECT m.event_date AS day, sum(sum(m.amount)) OVER (ORDER BY m.event_date) AS held
               FROM public.customer_refund_movement m
              WHERE m.tenant_id = NEW.tenant_id AND m.sale_id = NEW.sale_id GROUP BY m.event_date) d
            WHERE d.day >= NEW.event_date AND d.held < 0) THEN
        RAISE EXCEPTION 'customer_refund_movement: a refund is dated no earlier than the payable it pays (BR-SAL-051)'
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  ELSIF NEW.kind IN ('NOTA', 'NOTA_ANULADA') THEN
    SELECT sale_id, entry_id, refund_payable_amount INTO n FROM public.sale_note WHERE tenant_id = NEW.tenant_id AND id = NEW.document_id;
    IF NOT FOUND OR n.sale_id <> NEW.sale_id OR abs(NEW.amount) <> n.refund_payable_amount
       OR (NEW.kind = 'NOTA' AND NEW.entry_id IS DISTINCT FROM n.entry_id)
       OR (NEW.kind = 'NOTA_ANULADA' AND NOT EXISTS (SELECT 1 FROM public.journal_entry e
                                                      WHERE e.tenant_id = NEW.tenant_id AND e.id = NEW.entry_id AND e.reversal_of = n.entry_id)) THEN
      RAISE EXCEPTION 'customer_refund_movement: a note''s movement is what its entry, or its reversal, moved to the payable (BR-SAL-050)'
        USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.sale_note_entry_agrees(NEW.tenant_id, NEW.document_id);
  ELSE
    -- The document that caused a transfer is of the sale.
    IF NOT (CASE NEW.document_type
              WHEN 'RECEIPT' THEN EXISTS (SELECT 1 FROM public.receipt_application x
                                           WHERE x.tenant_id = NEW.tenant_id AND x.receipt_id = NEW.document_id AND x.sale_id = NEW.sale_id)
              WHEN 'RECEIPT_RETURN' THEN EXISTS (SELECT 1 FROM public.receipt_return t
                                                   JOIN public.receipt_application x
                                                     ON x.tenant_id = t.tenant_id AND x.receipt_id = t.receipt_id
                                                  WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.document_id AND x.sale_id = NEW.sale_id)
              WHEN 'CUSTOMER_NOTE' THEN EXISTS (SELECT 1 FROM public.customer_note_application a
                                                 WHERE a.tenant_id = NEW.tenant_id AND a.note_id = NEW.document_id AND a.sale_id = NEW.sale_id)
              WHEN 'SALE_NOTE' THEN EXISTS (SELECT 1 FROM public.sale_note t
                                             WHERE t.tenant_id = NEW.tenant_id AND t.id = NEW.document_id AND t.sale_id = NEW.sale_id)
              -- A voided refund's payable that is no longer owed moves back.
              WHEN 'CUSTOMER_REFUND' THEN EXISTS (SELECT 1 FROM public.customer_refund f
                                                   WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.document_id AND f.sale_id = NEW.sale_id
                                                     AND f.status = 'ANULADO')
              ELSE false END) THEN
      RAISE EXCEPTION 'customer_refund_movement: a transfer is caused by a document of its sale (BR-SAL-050)' USING ERRCODE = 'check_violation';
    END IF;
    PERFORM public.customer_refund_transfer_agrees(NEW.tenant_id, NEW.id);
  END IF;
  PERFORM public.sale_refund_movements_agree(NEW.tenant_id, NEW.sale_id);
  RETURN NULL;
END
$$;

-- receipt_guard, from V20261225100000: the holds of a live refund in the void's and the confirmation's removal.
CREATE OR REPLACE FUNCTION receipt_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  held record;
  own text[] := ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version'];
  returned text[] := ARRAY['status', 'updated_at', 'updated_by', 'version'];
  confirmation text[] := ARRAY['funds_released_on', 'funds_confirmed_at', 'funds_confirmed_by'];
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'CONTABILIZADO' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'receipt %: a receipt is inserted CONTABILIZADO at version 1 (BR-SAL-020)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.funds_released_on IS NOT NULL OR NEW.funds_confirmed_at IS NOT NULL OR NEW.funds_confirmed_by IS NOT NULL THEN
      RAISE EXCEPTION 'receipt %: a receipt is inserted with its cheque unconfirmed (BR-SAL-053)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- BR-SAL-022 (10a-2): a cheque's return and its void, each in the transaction of the return's insert or void: the status,
  -- the update trace and the version only, and DEVUELTO exactly while a REGISTRADA return names the receipt (the return is
  -- inserted before the receipt turns DEVUELTO, and voided before it turns back).
  IF (OLD.status = 'CONTABILIZADO' AND NEW.status = 'DEVUELTO') OR (OLD.status = 'DEVUELTO' AND NEW.status = 'CONTABILIZADO') THEN
    IF NEW.status = 'CONTABILIZADO' THEN
      -- BR-SAL-053: the return's void clears the confirmation, never sets or keeps one.
      IF NEW.funds_released_on IS NOT NULL OR NEW.funds_confirmed_at IS NOT NULL OR NEW.funds_confirmed_by IS NOT NULL THEN
        RAISE EXCEPTION 'receipt %: a voided return leaves the cheque unconfirmed (BR-SAL-053)', OLD.number
          USING ERRCODE = 'check_violation';
      END IF;
      returned := returned || confirmation;
    END IF;
    IF (to_jsonb(NEW) - returned) IS DISTINCT FROM (to_jsonb(OLD) - returned) THEN
      RAISE EXCEPTION 'receipt %: a return or its void changes only the status (BR-SAL-022)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'receipt %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF (NEW.status = 'DEVUELTO') IS DISTINCT FROM EXISTS (
         SELECT 1 FROM public.receipt_return t WHERE t.tenant_id = OLD.tenant_id AND t.receipt_id = OLD.id AND t.status = 'REGISTRADA') THEN
      RAISE EXCEPTION 'receipt %: it is DEVUELTO exactly while a registered return names it (BR-SAL-022)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  -- BR-SAL-053: a posted cheque receipt's funds are confirmed, or the confirmation is removed.
  IF OLD.status = 'CONTABILIZADO' AND NEW.status = 'CONTABILIZADO'
     AND (NEW.funds_released_on, NEW.funds_confirmed_at, NEW.funds_confirmed_by)
         IS DISTINCT FROM (OLD.funds_released_on, OLD.funds_confirmed_at, OLD.funds_confirmed_by) THEN
    IF (to_jsonb(NEW) - (confirmation || ARRAY['updated_at', 'updated_by', 'version']))
       IS DISTINCT FROM (to_jsonb(OLD) - (confirmation || ARRAY['updated_at', 'updated_by', 'version'])) THEN
      RAISE EXCEPTION 'receipt %: a confirmation changes only its own columns (BR-SAL-053)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.version <> OLD.version + 1 THEN
      RAISE EXCEPTION 'receipt %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.funds_confirmed_at IS NOT NULL AND NEW.funds_confirmed_at IS NOT NULL THEN
      RAISE EXCEPTION 'receipt %: a confirmation is removed and made again, never changed (BR-SAL-053)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.funds_confirmed_at IS NOT NULL
       AND (NEW.funds_confirmed_by, NEW.funds_confirmed_at) IS DISTINCT FROM (NEW.updated_by, NEW.updated_at) THEN
      RAISE EXCEPTION 'receipt %: a confirmation is made by the person who writes it, when it is written (BR-SAL-053)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- T-REF stage 5b (BR-SAL-052): no confirmation is removed while a live refund stands on a sale of the receipt.
    IF NEW.funds_confirmed_at IS NULL THEN
      FOR held IN SELECT DISTINCT x.sale_id FROM public.receipt_application x
                   WHERE x.tenant_id = OLD.tenant_id AND x.receipt_id = OLD.id AND x.sale_id IS NOT NULL ORDER BY x.sale_id LOOP
        PERFORM public.customer_refund_hold(OLD.tenant_id, held.sale_id);
      END LOOP;
    END IF;
    RETURN NEW;
  END IF;
  IF NOT (OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO') THEN
    RAISE EXCEPTION 'receipt %: % to % is not a change of BR-SAL-020', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'receipt %: a void changes only its own columns (BR-SAL-020)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'receipt %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded the receipt cannot void it (voided_by is set exactly when ANULADO, receipt_void_ck).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'receipt %: whoever recorded a receipt cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- T-REF stage 5b (BR-SAL-052): nor while a live refund stands on a sale it applies to. A cheque's return, a fact of the bank, is
  -- the branch above and is never held.
  FOR held IN SELECT DISTINCT x.sale_id FROM public.receipt_application x
               WHERE x.tenant_id = OLD.tenant_id AND x.receipt_id = OLD.id AND x.sale_id IS NOT NULL ORDER BY x.sale_id LOOP
    PERFORM public.customer_refund_hold(OLD.tenant_id, held.sale_id);
  END LOOP;
  RETURN NEW;
END
$$;

-- customer_note_guard, from V20261213010000: the hold of a live refund in the void.
CREATE OR REPLACE FUNCTION customer_note_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r         record;
  own       text[] := ARRAY['status', 'receivable_account_id', 'entry_id', 'rejection_reason', 'void_reason', 'voided_at', 'voided_by',
                            'updated_at', 'updated_by', 'version'];
  approver  uuid;
  held      record;
BEGIN
  SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'CUSTOMER_NOTE' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'customer_note %: the round is not this note''s', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    -- BR-SAL-036: a new note is pending with its first round, just submitted by its requester.
    IF NEW.status <> 'PENDIENTE' OR NEW.version <> 1 OR r.status <> 'OPEN' OR r.number <> 1
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT')
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT'
                         AND actor_id = NEW.created_by) THEN
      RAISE EXCEPTION 'customer_note %: a new note is PENDIENTE at version 1 with its first round, just submitted by its requester (BR-SAL-036)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF (to_jsonb(NEW) - own) IS DISTINCT FROM (to_jsonb(OLD) - own) THEN
    RAISE EXCEPTION 'customer_note %: only the status and the decision''s columns change (BR-SAL-036)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'customer_note %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'PENDIENTE' AND NEW.status = 'CONTABILIZADA' THEN
    -- The approval posts it: its round approved by the updater, who is not the requester.
    IF r.status <> 'APPROVED' OR NEW.updated_by IS NOT DISTINCT FROM NEW.created_by OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'APPROVE'
            AND actor_id IS NOT DISTINCT FROM NEW.updated_by) THEN
      RAISE EXCEPTION 'customer_note %: CONTABILIZADA only with its round approved by the updater, who did not request it (BR-SAL-036)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'RECHAZADA' THEN
    IF r.status <> 'REJECTED' OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'REJECT'
            AND actor_id IS NOT DISTINCT FROM NEW.updated_by AND reason = NEW.rejection_reason) THEN
      RAISE EXCEPTION 'customer_note %: RECHAZADA only with its round rejected by the updater, with the same reason (BR-SAL-036)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE' AND NEW.status = 'RETIRADA' THEN
    -- Amendment 5 of ADR-0017 as extended: the requester withdraws their own pending note.
    IF r.status <> 'WITHDRAWN' OR NEW.updated_by IS DISTINCT FROM NEW.created_by OR NOT EXISTS (
         SELECT 1 FROM public.approval_step
          WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'WITHDRAW'
            AND actor_id IS NOT DISTINCT FROM NEW.created_by) THEN
      RAISE EXCEPTION 'customer_note %: RETIRADA only with its round withdrawn by its requester (BR-SAL-036)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
    -- BR-APR-007: neither the requester nor the approver voids it.
    SELECT actor_id INTO approver FROM public.approval_step
     WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'APPROVE';
    IF NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_by = NEW.created_by OR NEW.voided_by IS NOT DISTINCT FROM approver THEN
      RAISE EXCEPTION 'customer_note %: voided by a person who neither requested nor approved it (BR-SAL-036, BR-APR-007)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- T-REF stage 5b (BR-SAL-052): no abono is voided while a live refund stands on a sale it applies to.
    FOR held IN SELECT DISTINCT a.sale_id FROM public.customer_note_application a
                 WHERE a.tenant_id = OLD.tenant_id AND a.note_id = OLD.id AND a.sale_id IS NOT NULL ORDER BY a.sale_id LOOP
      PERFORM public.customer_refund_hold(OLD.tenant_id, held.sale_id);
    END LOOP;
  ELSE
    RAISE EXCEPTION 'customer_note %: % to % is not a change of BR-SAL-036', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- approval_step_guard, from V20261219060700: CUSTOMER_REFUND among the rounds that take a WITHDRAW step.
CREATE OR REPLACE FUNCTION approval_step_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r_status   text;
  r_type     text;
  steps      integer;
  submitter  uuid;
  validator  uuid;
  is_editor  boolean;
  has_steps  boolean;
BEGIN
  SELECT status, subject_type, step_count INTO r_status, r_type, steps
    FROM public.approval_round WHERE tenant_id = NEW.tenant_id AND id = NEW.round_id FOR UPDATE;
  IF r_status IS DISTINCT FROM 'OPEN' THEN
    RAISE EXCEPTION 'approval_step: the round is not open' USING ERRCODE = 'check_violation';
  END IF;
  SELECT EXISTS (SELECT 1 FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id),
         (SELECT actor_id FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'SUBMIT'),
         (SELECT actor_id FROM public.approval_step WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'VALIDATE'),
         EXISTS (SELECT 1 FROM public.approval_step
                  WHERE tenant_id = NEW.tenant_id AND round_id = NEW.round_id AND kind = 'EDIT' AND actor_id = NEW.actor_id)
    INTO has_steps, submitter, validator, is_editor;

  IF NEW.kind = 'SUBMIT' THEN
    IF has_steps THEN
      RAISE EXCEPTION 'approval_step: a round is submitted once, first' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF submitter IS NULL THEN
    RAISE EXCEPTION 'approval_step: the round has no submission' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.kind = 'EDIT' THEN
    RETURN NEW;
  END IF;
  IF NEW.kind = 'WITHDRAW' THEN
    IF r_type NOT IN ('SUPPLIER_INVOICE', 'PURCHASE_ORDER_REVISION', 'CUSTOMER_NOTE', 'SALE_NOTE', 'PAYROLL', 'CUSTOMER_REFUND') THEN
      RAISE EXCEPTION 'approval_step: a % round is not withdrawn', r_type USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NEW.actor_id = submitter OR is_editor THEN
    RAISE EXCEPTION 'approval_step: who submitted or changed the round cannot % it (BR-APR-002)', lower(NEW.kind)
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.kind = 'VALIDATE' THEN
    IF steps = 1 THEN
      RAISE EXCEPTION 'approval_step: a one-step % round has no validation', r_type USING ERRCODE = 'check_violation';
    END IF;
    IF validator IS NOT NULL THEN
      RAISE EXCEPTION 'approval_step: the round is already validated' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.kind = 'APPROVE' AND steps = 2 THEN
    IF validator IS NULL THEN
      RAISE EXCEPTION 'approval_step: approval comes after validation' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.actor_id = validator THEN
      RAISE EXCEPTION 'approval_step: the validator cannot approve (BR-APR-002)' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;

-- approval_round_withdrawn_check, from V20261219060700: a refund's round is closed only with its refund.
CREATE OR REPLACE FUNCTION approval_round_withdrawn_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  withdrawer uuid;
BEGIN
  SELECT actor_id INTO withdrawer FROM public.approval_step
   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.id AND kind = 'WITHDRAW';
  IF NEW.subject_type = 'PURCHASE_ORDER_REVISION' AND NEW.status IN ('APPROVED', 'REJECTED') AND NOT EXISTS (
       SELECT 1 FROM public.purchase_order_revision
        WHERE tenant_id = NEW.tenant_id AND id = NEW.subject_id AND current_round_id = NEW.id
          AND status = CASE NEW.status WHEN 'APPROVED' THEN 'APROBADA' ELSE 'RECHAZADA' END) THEN
    RAISE EXCEPTION 'approval_round %: a purchase order revision''s round is % only with it (BR-PUR-010)', NEW.id, lower(NEW.status)
      USING ERRCODE = 'check_violation';
  END IF;
  -- T-REF stage 5b (BR-SAL-051): a refund's round is closed only with its refund.
  IF NEW.subject_type = 'CUSTOMER_REFUND' AND NEW.status IN ('APPROVED', 'REJECTED', 'WITHDRAWN') AND NOT EXISTS (
       SELECT 1 FROM public.customer_refund f
        WHERE f.tenant_id = NEW.tenant_id AND f.id = NEW.subject_id AND f.current_round_id = NEW.id
          AND CASE NEW.status WHEN 'APPROVED' THEN f.status IN ('CONTABILIZADO', 'ANULADO')
                              WHEN 'REJECTED' THEN f.status = 'RECHAZADO'
                              ELSE f.status = 'RETIRADO' AND f.created_by = withdrawer END) THEN
    RAISE EXCEPTION 'approval_round %: a customer refund''s round is % only with it, and withdrawn by its preparer (BR-SAL-051)', NEW.id,
      lower(NEW.status) USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.status <> 'WITHDRAWN' THEN
    RETURN NULL;
  END IF;
  -- BR-PAY-023: discarded by the withdrawer; posted by the withdrawer's comparison on that round; or waiting again on a newer open
  -- round the withdrawer submitted.
  IF NEW.subject_type = 'SUPPLIER_INVOICE' AND NOT EXISTS (
       SELECT 1 FROM public.supplier_invoice si
        WHERE si.tenant_id = NEW.tenant_id AND si.id = NEW.subject_id
          AND ((si.current_round_id = NEW.id AND si.status = 'DESCARTADA' AND si.discarded_by = withdrawer)
            OR (si.current_round_id = NEW.id AND si.status = 'CONTABILIZADA' AND si.posted_by = withdrawer)
            OR (si.current_round_id <> NEW.id AND si.status = 'PENDIENTE_AUTORIZACION' AND si.updated_by = withdrawer
                AND EXISTS (SELECT 1 FROM public.approval_round nr
                              JOIN public.approval_step ns ON ns.tenant_id = nr.tenant_id AND ns.round_id = nr.id AND ns.kind = 'SUBMIT'
                             WHERE nr.tenant_id = si.tenant_id AND nr.id = si.current_round_id AND nr.status = 'OPEN'
                               AND nr.subject_type = 'SUPPLIER_INVOICE' AND nr.subject_id = si.id AND ns.actor_id = withdrawer)))) THEN
    RAISE EXCEPTION 'approval_round %: a supplier invoice''s round is withdrawn only by its discard or its comparison (BR-PAY-023)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.subject_type = 'PURCHASE_ORDER_REVISION' AND NOT EXISTS (
       SELECT 1 FROM public.purchase_order_revision
        WHERE tenant_id = NEW.tenant_id AND id = NEW.subject_id AND current_round_id = NEW.id AND status = 'RETIRADA'
          AND created_by = withdrawer) THEN
    RAISE EXCEPTION 'approval_round %: a purchase order revision''s round is withdrawn only by its proposer, with it (BR-PUR-010)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.subject_type = 'PAYROLL' AND NOT EXISTS (
       SELECT 1 FROM public.payroll_run r
        WHERE r.tenant_id = NEW.tenant_id AND r.id = NEW.subject_id AND r.round_id = NEW.id AND r.kind = 'ANTICIPO' AND r.status = 'BORRADOR'
          AND r.prepared_by = withdrawer AND r.updated_by = withdrawer
          AND EXISTS (SELECT 1 FROM public.payroll_run_revision v WHERE v.tenant_id = r.tenant_id AND v.run_id = r.id AND v.round_id = NEW.id AND v.recalled_by = withdrawer)) THEN
    RAISE EXCEPTION 'approval_round %: a payroll round is withdrawn only by the recall of an advance by its preparer (BR-PRL-054)', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END
$$;
-- Its trigger of V20261207235100 fires on a withdrawal (and on a purchase order revision's decision); this one adds a refund's decision.
CREATE CONSTRAINT TRIGGER approval_round_customer_refund_tg
  AFTER UPDATE OF status ON approval_round DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.subject_type = 'CUSTOMER_REFUND' AND NEW.status IN ('APPROVED', 'REJECTED'))
  EXECUTE FUNCTION approval_round_withdrawn_check();
