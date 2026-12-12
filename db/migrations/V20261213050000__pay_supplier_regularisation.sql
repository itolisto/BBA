-- A supplier's regularisation note (REG) and the offsets against a payment, slice 14d-2 (2026-12-12; gap G-23; c-69 c, c-84 a, decision
-- 12 of the 14-rest list, taken under the user's standing decision of 2026-12-11). Owning module: purchasing. Implements: UC-PAY-054..059
-- (request, approve, reject, list, see, void), UC-PAY-008..010 as revised (the lines COMPENSACION and REGULARIZACION), UC-PAY-005,
-- UC-PAY-030 as revised (an ABONO note in the aging, the statement and the supplier's balance); BR-PAY-051, BR-PAY-052, BR-PAY-018,
-- BR-PAY-006 and BR-PAY-007 as revised, BR-APR-007, BR-JRN-014, BR-JRN-015. After V20261212000000__reg_v231_codes (the subject
-- SUPPLIER_REGULARISATION, origin PURCHASING with type AJ and the document type: none restated here) and
-- V20261212077100__pay_supplier_credit_note (the role SUPPLIER_DEBIT_BALANCES and the credit note whose debit balance an offset spends).
--
-- 1. supplier_regularisation: a note of kind CARGO (the supplier owes us: Dr the role SUPPLIER_DEBIT_BALANCES's account, Cr the account
--    the requester chose) or ABONO (we owe the supplier: Dr the chosen account, Cr the supplier's payables account). Requested
--    PENDIENTE_APROBACION in a one-step SUPPLIER_REGULARISATION round, posted when another person approves it (type AJ, origin
--    PURCHASING, document SUPPLIER_REGULARISATION), RECHAZADA when rejected, ANULADA when a person other than its requester voids it.
--    The chosen account passes supplier_payment_adjustment_proof (V20261212020000: BR-PAY-043's test) at the request and again at the
--    approval, never at the void. side_account_id, the supplier-side account, is fixed at the approval (the role's, or the supplier's
--    own payables account, else the role SUPPLIERS's) and is the line the offsets and the payment copy.
-- 2. supplier_payment_line gains the kinds COMPENSACION (a CARGO note's or a credit note's debit balance, the entry's credit on the
--    source's debit account, the bank amount lower by it) and REGULARIZACION (an ABONO note applied: the entry's debit copies the note's
--    credit line, the payment's total includes it, C-004 reads it as today). Both only on a payment with an APLICACION line.
-- 3. Restated whole from main's newest text: supplier_payment_lines_agree and supplier_payment_entry_agrees (V20261212020000),
--    supplier_payment_check (V20261211160200), supplier_balance_write (SECURITY DEFINER, V20261212077100) and supplier_balance_drift
--    (V20261212077100).
-- 4. supplier_regularisation_agrees (the note's agreement at commit: its entry, its lines, what live payments hold of it) and
--    supplier_credit_note_offset_agrees (what live payments hold of a credit note's debit balance, and the credit note's void refused
--    while one holds it), run by each side's deferred trigger and by supplier_payment_check for each source a payment names.
--
-- Lock order (UseCase-PAY.md, "The payments' lock order"): a payment locks its sources (the regularisation notes, then the credit notes,
-- each in id order) before its invoices, so it agrees with the credit note's void (note, invoice, supplier) and the note's own void
-- (note, supplier). RLS and FORCE on the table. The grants name the columns the application writes. No new definer function, no backfill.

-- ---- 1. the note ------------------------------------------------------------------------------------------------------------------

CREATE TABLE supplier_regularisation (
  id                uuid        PRIMARY KEY,
  tenant_id         uuid        NOT NULL REFERENCES tenant (id),
  -- BR-NUM-002 as widened (14-rest conflict 1): REG-YYYY-NNNNNN, the year of its date.
  number            text        COLLATE "C" NOT NULL CONSTRAINT supplier_regularisation_number_ck CHECK (number ~ '^REG-[0-9]{4}-[0-9]{6,}$'),
  supplier_id       uuid        NOT NULL,
  kind              text        NOT NULL CONSTRAINT supplier_regularisation_kind_ck CHECK (kind IN ('CARGO', 'ABONO')),
  note_date         date        NOT NULL CONSTRAINT supplier_regularisation_date_ck CHECK (note_date >= DATE '2026-01-01'),
  branch_id         uuid        NOT NULL,
  -- BR-PAY-043's account: the one credited by a CARGO note, debited by an ABONO.
  account_id        uuid        NOT NULL,
  cost_center_id    uuid,
  business_line_id  uuid,
  project_id        uuid,
  amount            bigint      NOT NULL CONSTRAINT supplier_regularisation_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  reason            text        NOT NULL CONSTRAINT supplier_regularisation_reason_ck
                                  CHECK (btrim(reason) = reason AND char_length(reason) BETWEEN 1 AND 500 AND reason !~ '[\x01-\x1f\x7f-\x9f]'),
  status            text        NOT NULL DEFAULT 'PENDIENTE_APROBACION' CONSTRAINT supplier_regularisation_status_ck
                                  CHECK (status IN ('PENDIENTE_APROBACION', 'CONTABILIZADA', 'RECHAZADA', 'ANULADA')),
  current_round_id  uuid        NOT NULL,
  -- Set with the approval: the supplier-side account (CARGO: the role SUPPLIER_DEBIT_BALANCES's; ABONO: the supplier's payables).
  side_account_id   uuid,
  entry_id          uuid,
  void_reason       text        CONSTRAINT supplier_regularisation_void_reason_ck
                                  CHECK (btrim(void_reason) = void_reason AND char_length(void_reason) BETWEEN 1 AND 500
                                         AND void_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  voided_at         timestamptz,
  voided_by         uuid,
  created_at        timestamptz NOT NULL DEFAULT now(),
  created_by        uuid        NOT NULL,
  updated_at        timestamptz NOT NULL DEFAULT now(),
  updated_by        uuid,
  version           bigint      NOT NULL DEFAULT 1,
  CONSTRAINT supplier_regularisation_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT supplier_regularisation_number_key UNIQUE (tenant_id, number),
  CONSTRAINT supplier_regularisation_entry_key UNIQUE (tenant_id, entry_id),
  CONSTRAINT supplier_regularisation_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM note_date)::integer),
  -- The entry and the supplier-side account exist exactly once the note is posted.
  CONSTRAINT supplier_regularisation_entry_ck CHECK (
    (status IN ('PENDIENTE_APROBACION', 'RECHAZADA') AND entry_id IS NULL AND side_account_id IS NULL)
    OR (status IN ('CONTABILIZADA', 'ANULADA') AND entry_id IS NOT NULL AND side_account_id IS NOT NULL)),
  -- BR-APR-007: voided by another person than its requester.
  CONSTRAINT supplier_regularisation_void_ck CHECK (
    (status <> 'ANULADA' AND void_reason IS NULL AND voided_at IS NULL AND voided_by IS NULL)
    OR (status = 'ANULADA' AND void_reason IS NOT NULL AND voided_at IS NOT NULL AND voided_by IS NOT NULL AND voided_by <> created_by)),
  CONSTRAINT supplier_regularisation_supplier_fk FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier (tenant_id, id),
  CONSTRAINT supplier_regularisation_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT supplier_regularisation_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT supplier_regularisation_side_account_fk FOREIGN KEY (tenant_id, side_account_id) REFERENCES account (tenant_id, id),
  CONSTRAINT supplier_regularisation_cost_center_fk FOREIGN KEY (tenant_id, cost_center_id) REFERENCES cost_center (tenant_id, id),
  CONSTRAINT supplier_regularisation_business_line_fk FOREIGN KEY (tenant_id, business_line_id) REFERENCES business_line (tenant_id, id),
  CONSTRAINT supplier_regularisation_project_fk FOREIGN KEY (tenant_id, project_id) REFERENCES project (tenant_id, id),
  CONSTRAINT supplier_regularisation_round_fk FOREIGN KEY (tenant_id, current_round_id) REFERENCES approval_round (tenant_id, id),
  CONSTRAINT supplier_regularisation_entry_fk FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entry (tenant_id, id)
);

-- UC-PAY-057's default sort (date, then number, newest first; the id) and its filters; the supplier's notes (the balance, the aging, the
-- statement); the tray of notes waiting for approval (UC-REP-004); the foreign keys.
CREATE INDEX supplier_regularisation_date_idx ON supplier_regularisation (tenant_id, note_date, number, id);
CREATE INDEX supplier_regularisation_supplier_idx ON supplier_regularisation (tenant_id, supplier_id, kind, note_date) INCLUDE (status, amount);
CREATE INDEX supplier_regularisation_pending_idx ON supplier_regularisation (tenant_id, created_at, id) WHERE status = 'PENDIENTE_APROBACION';
CREATE INDEX supplier_regularisation_round_idx ON supplier_regularisation (tenant_id, current_round_id);
CREATE INDEX supplier_regularisation_branch_idx ON supplier_regularisation (tenant_id, branch_id);
CREATE INDEX supplier_regularisation_account_idx ON supplier_regularisation (tenant_id, account_id);
CREATE INDEX supplier_regularisation_side_account_idx ON supplier_regularisation (tenant_id, side_account_id) WHERE side_account_id IS NOT NULL;
CREATE INDEX supplier_regularisation_cost_center_idx ON supplier_regularisation (tenant_id, cost_center_id) WHERE cost_center_id IS NOT NULL;
CREATE INDEX supplier_regularisation_business_line_idx ON supplier_regularisation (tenant_id, business_line_id) WHERE business_line_id IS NOT NULL;
CREATE INDEX supplier_regularisation_project_idx ON supplier_regularisation (tenant_id, project_id) WHERE project_id IS NOT NULL;

-- ---- 2. its guard -----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION supplier_regularisation_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  r      record;
  closer uuid;
  s      record;
  want   uuid;
BEGIN
  -- No row (an unknown round) leaves every field of r null, which the checks below refuse.
  SELECT subject_type, subject_id, status, number INTO r FROM public.approval_round
   WHERE tenant_id = NEW.tenant_id AND id = NEW.current_round_id;
  IF r.subject_type IS DISTINCT FROM 'SUPPLIER_REGULARISATION' OR r.subject_id IS DISTINCT FROM NEW.id THEN
    RAISE EXCEPTION 'supplier_regularisation %: the round is not this note''s', NEW.number USING ERRCODE = 'check_violation';
  END IF;

  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'PENDIENTE_APROBACION' OR NEW.version <> 1 OR NEW.entry_id IS NOT NULL OR NEW.side_account_id IS NOT NULL THEN
      RAISE EXCEPTION 'supplier_regularisation %: a note is requested PENDIENTE_APROBACION at version 1, with no entry (BR-PAY-051)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-051: its first round, open, just submitted by whoever requested the note.
    IF r.status IS DISTINCT FROM 'OPEN' OR r.number IS DISTINCT FROM 1
       OR NOT EXISTS (SELECT 1 FROM public.approval_step
                       WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'SUBMIT' AND actor_id = NEW.created_by)
       OR EXISTS (SELECT 1 FROM public.approval_step
                   WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind <> 'SUBMIT') THEN
      RAISE EXCEPTION 'supplier_regularisation %: a new note names its first round, open and just submitted by its requester (BR-PAY-051)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-051: a supplier of the company that is local (one from abroad has its own payables role and no invoices until slice 16).
    IF NOT EXISTS (SELECT 1 FROM public.supplier sp WHERE sp.tenant_id = NEW.tenant_id AND sp.id = NEW.supplier_id AND sp.origin = 'LOCAL') THEN
      RAISE EXCEPTION 'supplier_regularisation %: a note is for a local supplier (BR-PAY-051)', NEW.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-043's test, as an adjustment line's: an active posting account no bank account or system role holds, the dimensions it
    -- requires given, each value active (read FOR SHARE).
    IF NOT public.supplier_payment_adjustment_proof(NEW.tenant_id, NEW.account_id, NEW.branch_id, NEW.cost_center_id,
                                                    NEW.business_line_id, NEW.project_id) THEN
      RAISE EXCEPTION 'supplier_regularisation %: its account is an active posting account no bank account or system role holds, with the dimensions it requires, all active (BR-PAY-043, BR-PAY-051)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF (to_jsonb(NEW) - ARRAY['status', 'entry_id', 'side_account_id', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by',
                            'version'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'entry_id', 'side_account_id', 'void_reason', 'voided_at', 'voided_by',
                                             'updated_at', 'updated_by', 'version']) THEN
    RAISE EXCEPTION 'supplier_regularisation %: only the status, its entry, its supplier-side account, the void and the update trace change (BR-PAY-051)',
      OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'supplier_regularisation %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'CONTABILIZADA' THEN
    IF r.status IS DISTINCT FROM 'APPROVED' THEN
      RAISE EXCEPTION 'supplier_regularisation %: CONTABILIZADA only with its round approved (BR-PAY-051)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-002, BR-APR-007: approved by another person than its requester (V231 does not bar the requester; we do).
    SELECT actor_id INTO closer FROM public.approval_step
     WHERE tenant_id = NEW.tenant_id AND round_id = NEW.current_round_id AND kind = 'APPROVE';
    IF closer IS NULL OR closer = OLD.created_by OR closer IS DISTINCT FROM NEW.updated_by THEN
      RAISE EXCEPTION 'supplier_regularisation %: approved, and posted, by another person than its requester (BR-APR-002, BR-PAY-051)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-PAY-043 again at the approval, and only there (a later deactivation never blocks a void).
    IF NOT public.supplier_payment_adjustment_proof(NEW.tenant_id, NEW.account_id, NEW.branch_id, NEW.cost_center_id,
                                                    NEW.business_line_id, NEW.project_id) THEN
      RAISE EXCEPTION 'supplier_regularisation %: its account is posted only while an active posting account no bank account or system role holds, with the dimensions it requires, all active (BR-PAY-043, BR-PAY-051)',
        OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- The supplier-side account: the role's (CARGO) or the supplier's payables account, else the role SUPPLIERS's (ABONO).
    IF NEW.kind = 'CARGO' THEN
      SELECT sa.account_id INTO want FROM public.system_account sa
       WHERE sa.tenant_id = NEW.tenant_id AND sa.role = 'SUPPLIER_DEBIT_BALANCES';
    ELSE
      SELECT coalesce(sp.payables_account_id, (SELECT sa.account_id FROM public.system_account sa
                                                 WHERE sa.tenant_id = NEW.tenant_id AND sa.role = 'SUPPLIERS')) INTO want
        FROM public.supplier sp WHERE sp.tenant_id = NEW.tenant_id AND sp.id = NEW.supplier_id;
    END IF;
    IF want IS NULL OR NEW.side_account_id IS DISTINCT FROM want OR NEW.entry_id IS NULL THEN
      RAISE EXCEPTION 'supplier_regularisation %: it posts on the supplier-side account its kind names (BR-PAY-051)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'RECHAZADA' THEN
    IF r.status IS DISTINCT FROM 'REJECTED' OR NEW.entry_id IS NOT NULL OR NEW.side_account_id IS NOT NULL THEN
      RAISE EXCEPTION 'supplier_regularisation %: RECHAZADA only with its round rejected (BR-PAY-051)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
    IF NEW.entry_id IS DISTINCT FROM OLD.entry_id OR NEW.side_account_id IS DISTINCT FROM OLD.side_account_id THEN
      RAISE EXCEPTION 'supplier_regularisation %: a void keeps its entry and its supplier-side account (BR-PAY-051)', OLD.number
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.voided_by IS DISTINCT FROM NEW.updated_by OR NEW.voided_at IS DISTINCT FROM NEW.updated_at THEN
      RAISE EXCEPTION 'supplier_regularisation %: a void is recorded for its updater (BR-PAY-051)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
    -- BR-APR-007: whoever requested the note cannot void it.
    IF NEW.voided_by = OLD.created_by THEN
      RAISE EXCEPTION 'supplier_regularisation %: whoever requested a note cannot void it (BR-APR-007)', OLD.number USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    RAISE EXCEPTION 'supplier_regularisation %: % to % is not a change of BR-PAY-051', OLD.number, OLD.status, NEW.status
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER supplier_regularisation_guard_tg BEFORE INSERT OR UPDATE ON supplier_regularisation
  FOR EACH ROW EXECUTE FUNCTION supplier_regularisation_guard();
CREATE TRIGGER supplier_regularisation_no_delete_tg BEFORE DELETE ON supplier_regularisation FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER supplier_regularisation_no_truncate_tg BEFORE TRUNCATE ON supplier_regularisation FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- 3. the payment's lines -------------------------------------------------------------------------------------------------------

ALTER TABLE supplier_payment_line DROP CONSTRAINT supplier_payment_line_kind_ck;
ALTER TABLE supplier_payment_line DROP CONSTRAINT supplier_payment_line_target_ck;
ALTER TABLE supplier_payment_line
  ADD COLUMN regularisation_id uuid,
  ADD COLUMN credit_note_id    uuid,
  ADD CONSTRAINT supplier_payment_line_kind_ck
    CHECK (kind IN ('APLICACION', 'ANTICIPO', 'AJUSTE', 'COMPENSACION', 'REGULARIZACION')) NOT VALID,
  -- V20261212020000's target check with the two new kinds. COMPENSACION names a CARGO note or a credit note (exactly one);
  -- REGULARIZACION an ABONO note; no other kind names either.
  ADD CONSTRAINT supplier_payment_line_target_ck CHECK (
    (kind = 'APLICACION' AND invoice_id IS NOT NULL AND advance_id IS NULL
       AND account_id IS NULL AND side IS NULL AND description IS NULL
       AND branch_id IS NULL AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL
       AND regularisation_id IS NULL AND credit_note_id IS NULL)
    OR (kind = 'ANTICIPO' AND advance_id IS NOT NULL AND invoice_id IS NULL AND isr_suggested = 0 AND isr_amount = 0
       AND account_id IS NULL AND side IS NULL AND description IS NULL
       AND branch_id IS NULL AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL
       AND regularisation_id IS NULL AND credit_note_id IS NULL)
    OR (kind = 'AJUSTE' AND invoice_id IS NULL AND advance_id IS NULL AND isr_suggested = 0 AND isr_amount = 0
       AND account_id IS NOT NULL AND side IS NOT NULL AND description IS NOT NULL
       AND regularisation_id IS NULL AND credit_note_id IS NULL)
    OR (kind = 'COMPENSACION' AND invoice_id IS NULL AND advance_id IS NULL AND isr_suggested = 0 AND isr_amount = 0
       AND account_id IS NULL AND side IS NULL AND description IS NULL
       AND branch_id IS NULL AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL
       AND (regularisation_id IS NULL) <> (credit_note_id IS NULL))
    OR (kind = 'REGULARIZACION' AND invoice_id IS NULL AND advance_id IS NULL AND isr_suggested = 0 AND isr_amount = 0
       AND account_id IS NULL AND side IS NULL AND description IS NULL
       AND branch_id IS NULL AND cost_center_id IS NULL AND business_line_id IS NULL AND project_id IS NULL
       AND regularisation_id IS NOT NULL AND credit_note_id IS NULL)) NOT VALID,
  ADD CONSTRAINT supplier_payment_line_regularisation_fk FOREIGN KEY (tenant_id, regularisation_id)
    REFERENCES supplier_regularisation (tenant_id, id),
  ADD CONSTRAINT supplier_payment_line_credit_note_fk FOREIGN KEY (tenant_id, credit_note_id)
    REFERENCES supplier_credit_note (tenant_id, id);
ALTER TABLE supplier_payment_line VALIDATE CONSTRAINT supplier_payment_line_kind_ck;
ALTER TABLE supplier_payment_line VALIDATE CONSTRAINT supplier_payment_line_target_ck;

-- The holds read a source's live lines by source (the foreign keys' indexes, partial: only these kinds carry them).
CREATE INDEX supplier_payment_line_regularisation_idx ON supplier_payment_line (tenant_id, regularisation_id) WHERE regularisation_id IS NOT NULL;
CREATE INDEX supplier_payment_line_credit_note_idx ON supplier_payment_line (tenant_id, credit_note_id) WHERE credit_note_id IS NOT NULL;

GRANT INSERT (regularisation_id, credit_note_id) ON supplier_payment_line TO bba_app;

-- V20261212020000's definition with the two kinds: total adds the REGULARIZACION lines (what the payment applies to payables, which
-- C-004 and the holds read as before); bank_amount takes the COMPENSACION lines off; the lines run by kind (debits, then the credits:
-- adjustment credits and offsets); an offset or an ABONO application only with an invoice application beside it (V231 offsetEligible125).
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
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'APLICACION'), 0) AS applied,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'REGULARIZACION'), 0) AS regularised,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'COMPENSACION'), 0) AS offsets,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'ANTICIPO'), 0) AS advances,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'AJUSTE' AND l.side = 'DEBITO'), 0) AS adj_debits,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'AJUSTE' AND l.side = 'CREDITO'), 0) AS adj_credits,
         coalesce(sum(l.isr_amount), 0) AS isr,
         coalesce(bool_and(CASE l.kind
                             WHEN 'APLICACION' THEN i.supplier_id = p.supplier_id AND i.invoice_date <= p.payment_date
                             WHEN 'ANTICIPO' THEN a.supplier_id = p.supplier_id AND a.kind IN ('PROVEEDOR', 'IMPORTACION')
                                                  AND a.advance_date <= p.payment_date
                             -- BR-PAY-051, BR-PAY-052: a note of the payment's supplier, of the kind the line spends, dated on or before it.
                             WHEN 'REGULARIZACION' THEN coalesce(r.supplier_id = p.supplier_id AND r.kind = 'ABONO'
                                                                 AND r.note_date <= p.payment_date, false)
                             WHEN 'COMPENSACION' THEN
                               CASE WHEN l.regularisation_id IS NOT NULL
                                    THEN coalesce(r.supplier_id = p.supplier_id AND r.kind = 'CARGO' AND r.note_date <= p.payment_date, false)
                                    ELSE coalesce(c.supplier_id = p.supplier_id AND c.note_date <= p.payment_date, false) END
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
           FROM (SELECT l.line_no, CASE WHEN l.kind IN ('APLICACION', 'ANTICIPO', 'REGULARIZACION') THEN 0
                                        WHEN l.kind = 'AJUSTE' AND l.side = 'DEBITO' THEN 1 ELSE 2 END AS cls
                   FROM public.supplier_payment_line l WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment) c) d
        WHERE d.prev > d.cls) THEN
    RAISE EXCEPTION 'supplier_payment %: the lines run by kind: invoices, advances and ABONO applications, adjustment debits, then adjustment credits and offsets (BR-PAY-043, BR-PAY-052)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF s.applied + s.regularised <> p.total::numeric THEN
    RAISE EXCEPTION 'supplier_payment %: its total is not its lines'' sum (the APLICACION and REGULARIZACION lines, BR-PAY-006)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF s.isr <> p.isr_total::numeric THEN
    RAISE EXCEPTION 'supplier_payment %: its isr_total is not its lines'' ISR (BR-PAY-026)', p.number USING ERRCODE = 'check_violation';
  END IF;
  IF p.bank_amount::numeric <> s.applied + s.regularised - s.isr + s.advances + s.adj_debits - s.adj_credits - s.offsets THEN
    RAISE EXCEPTION 'supplier_payment %: its bank amount is its total less the ISR plus its advances and adjustment debits less its adjustment credits and offsets (BR-PAY-018, BR-PAY-043, BR-PAY-045, BR-PAY-052)',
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

-- V20261212020000's definition with the two kinds. D is the payment's debit lines (every line but the adjustment credits and the
-- offsets); k the lines with ISR. A REGULARIZACION line (a debit at its own number) copies the credit line of its note's entry; a
-- COMPENSACION line (a credit at its number + k) credits the account its source debited, with the source's branch.
CREATE OR REPLACE FUNCTION public.supplier_payment_entry_agrees(p_tenant uuid, p_payment uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  p     record;
  k     integer;
  adv   bigint;
  adjd  bigint;
  dn    integer;
BEGIN
  SELECT * INTO p FROM public.supplier_payment WHERE tenant_id = p_tenant AND id = p_payment;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_payment %: an entry of a supplier payment needs its payment (BR-JRN-014)', p_payment
      USING ERRCODE = 'check_violation';
  END IF;
  IF p.status IN ('PENDIENTE_APROBACION', 'RECHAZADO') THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = p.tenant_id AND e.document_type = 'SUPPLIER_PAYMENT' AND e.document_id = p.id) THEN
      RAISE EXCEPTION 'supplier_payment %: a % payment has no entry (BR-PAY-018)', p.number, p.status
        USING ERRCODE = 'check_violation';
    END IF;
    IF EXISTS (SELECT 1 FROM public.isr_withholding w
                WHERE w.tenant_id = p.tenant_id AND w.source_type = 'SUPPLIER_PAYMENT' AND w.source_id = p.id) THEN
      RAISE EXCEPTION 'supplier_payment %: a % payment has no withholding (BR-PAY-005)', p.number, p.status
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  SELECT count(*) FILTER (WHERE l.isr_amount > 0),
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'ANTICIPO'), 0),
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'AJUSTE' AND l.side = 'DEBITO'), 0),
         count(*) FILTER (WHERE NOT (l.kind = 'COMPENSACION' OR (l.kind = 'AJUSTE' AND l.side = 'CREDITO')))
    INTO k, adv, adjd, dn
    FROM public.supplier_payment_line l WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = p.tenant_id AND e.id = p.entry_id AND e.origin = 'PURCHASING' AND e.type = 'EG'
          AND e.document_type = 'SUPPLIER_PAYMENT' AND e.document_id = p.id AND e.document_purpose = 'MAIN'
          AND e.document_date = p.payment_date AND e.total = p.total + adv + adjd AND e.reference = p.number
          AND e.line_count = p.line_count + k + 1
          AND e.status = CASE p.status WHEN 'CONTABILIZADO' THEN 'POSTED' ELSE 'VOIDED' END) THEN
    RAISE EXCEPTION 'supplier_payment %: its entry must be its own, of its date and total, posted while it is posted and voided once it is annulled (BR-JRN-014, BR-PAY-018)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = p.tenant_id AND l.entry_id = p.entry_id)
       <> p.line_count + k + 1
     OR EXISTS (
       SELECT 1 FROM public.journal_entry_line l
        WHERE l.tenant_id = p.tenant_id AND l.entry_id = p.entry_id
          AND NOT (
            (l.line_no = p.line_count + k + 1 AND l.debit = 0 AND l.credit = p.bank_amount AND l.account_id = p.bank_ledger_account_id
             AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR EXISTS (
              -- Slice 14c-1 part b: the invoice entry's first credit line, its payables (BR-PAY-012, BR-JRN-015).
              SELECT 1 FROM public.supplier_payment_line pl
                JOIN public.supplier_invoice i ON i.tenant_id = pl.tenant_id AND i.id = pl.invoice_id
                JOIN public.journal_entry_line il ON il.tenant_id = i.tenant_id AND il.entry_id = i.entry_id
                 AND il.line_no = (SELECT min(c.line_no) FROM public.journal_entry_line c
                                    WHERE c.tenant_id = i.tenant_id AND c.entry_id = i.entry_id AND c.credit > 0)
               WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.line_no = l.line_no AND pl.kind = 'APLICACION'
                 AND l.debit = pl.amount AND l.credit = 0 AND il.credit >= pl.amount AND il.account_id = l.account_id
                 AND il.branch_id IS NOT DISTINCT FROM l.branch_id AND il.cost_center_id IS NOT DISTINCT FROM l.cost_center_id
                 AND il.business_line_id IS NOT DISTINCT FROM l.business_line_id
                 AND il.project_id IS NOT DISTINCT FROM l.project_id)
            OR EXISTS (
              -- BR-PAY-045: an ANTICIPO line debits the account the advance lives on, with its branch.
              SELECT 1 FROM public.supplier_payment_line pl
                JOIN public.advance a ON a.tenant_id = pl.tenant_id AND a.id = pl.advance_id
               WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.line_no = l.line_no AND pl.kind = 'ANTICIPO'
                 AND l.debit = pl.amount AND l.credit = 0 AND l.account_id = a.account_id AND l.branch_id = a.branch_id
                 AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR EXISTS (
              -- Slice 14d-2 (BR-PAY-051, BR-JRN-015): a REGULARIZACION line copies the credit line of its ABONO note's entry, the
              -- supplier-side line, with its account and dimensions.
              SELECT 1 FROM public.supplier_payment_line pl
                JOIN public.supplier_regularisation r ON r.tenant_id = pl.tenant_id AND r.id = pl.regularisation_id
                JOIN public.journal_entry_line rl ON rl.tenant_id = r.tenant_id AND rl.entry_id = r.entry_id AND rl.credit > 0
               WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.line_no = l.line_no AND pl.kind = 'REGULARIZACION'
                 AND r.kind = 'ABONO' AND l.debit = pl.amount AND l.credit = 0 AND rl.credit >= pl.amount
                 AND rl.account_id = l.account_id AND rl.branch_id IS NOT DISTINCT FROM l.branch_id
                 AND rl.cost_center_id IS NOT DISTINCT FROM l.cost_center_id
                 AND rl.business_line_id IS NOT DISTINCT FROM l.business_line_id AND rl.project_id IS NOT DISTINCT FROM l.project_id)
            OR EXISTS (
              -- BR-PAY-043: an adjustment copies nothing; its entry line is pinned to the line's account, side and dimensions. A
              -- debit sits at its own number, a credit after the ISR credits, k lines on.
              SELECT 1 FROM public.supplier_payment_line pl
               WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.kind = 'AJUSTE'
                 AND l.account_id = pl.account_id
                 AND l.branch_id IS NOT DISTINCT FROM pl.branch_id AND l.cost_center_id IS NOT DISTINCT FROM pl.cost_center_id
                 AND l.business_line_id IS NOT DISTINCT FROM pl.business_line_id AND l.project_id IS NOT DISTINCT FROM pl.project_id
                 AND ((pl.side = 'DEBITO' AND l.line_no = pl.line_no AND l.debit = pl.amount AND l.credit = 0)
                      OR (pl.side = 'CREDITO' AND l.line_no = pl.line_no + k AND l.credit = pl.amount AND l.debit = 0)))
            OR EXISTS (
              -- Slice 14d-2 (BR-PAY-052): a COMPENSACION line credits the account its source debited (a CARGO note's supplier-side
              -- account, a credit note's debit-balance account) with the source's branch and no other dimension, k lines on.
              SELECT 1 FROM public.supplier_payment_line pl
                LEFT JOIN public.supplier_regularisation r ON r.tenant_id = pl.tenant_id AND r.id = pl.regularisation_id
                LEFT JOIN public.supplier_credit_note c ON c.tenant_id = pl.tenant_id AND c.id = pl.credit_note_id
               WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.kind = 'COMPENSACION'
                 AND l.line_no = pl.line_no + k AND l.credit = pl.amount AND l.debit = 0
                 AND l.account_id = coalesce(r.side_account_id, c.debit_account_id) AND l.branch_id = coalesce(r.branch_id, c.branch_id)
                 AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL)
            OR EXISTS (
              -- The ISR credit: the r-th line with ISR credits its withholding's account at line D + r.
              SELECT 1 FROM (
                SELECT pl.line_no, pl.isr_amount, row_number() OVER (ORDER BY pl.line_no) AS r
                  FROM public.supplier_payment_line pl
                 WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.isr_amount > 0) x
                JOIN public.isr_withholding w ON w.tenant_id = p.tenant_id AND w.source_type = 'SUPPLIER_PAYMENT'
                                              AND w.source_id = p.id AND w.line_no = x.line_no
               WHERE l.line_no = dn + x.r AND l.debit = 0 AND l.credit = x.isr_amount AND l.account_id = w.account_id
                 AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL))) THEN
    RAISE EXCEPTION 'supplier_payment %: each debit of its entry copies the payables credit of the entry of the invoice it pays or of the ABONO note it applies, debits its advance''s account or is its adjustment, each offset credits the account its source debited, each ISR withheld is credited to its withholding''s account, and its last line credits the bank''s ledger account for the bank amount (BR-JRN-015, BR-PAY-018, BR-PAY-043, BR-PAY-045, BR-PAY-052)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-PAY-005: exactly one withholding per line with ISR, of that line's figures, in the state of the payment.
  IF (SELECT count(*) FROM public.isr_withholding w
       WHERE w.tenant_id = p.tenant_id AND w.source_type = 'SUPPLIER_PAYMENT' AND w.source_id = p.id) <> k
     OR EXISTS (
       SELECT 1 FROM public.supplier_payment_line pl
         JOIN public.supplier_invoice i ON i.tenant_id = pl.tenant_id AND i.id = pl.invoice_id
        WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.isr_amount > 0
          AND NOT EXISTS (
            SELECT 1 FROM public.isr_withholding w
             WHERE w.tenant_id = p.tenant_id AND w.source_type = 'SUPPLIER_PAYMENT' AND w.source_id = p.id AND w.line_no = pl.line_no
               AND w.amount = pl.isr_amount AND w.suggested = pl.isr_suggested AND w.base = i.isr_base
               AND w.supplier_id = p.supplier_id AND w.invoice_id = pl.invoice_id AND w.withholding_date = p.payment_date
               AND (CASE p.status WHEN 'CONTABILIZADO' THEN w.status IN ('PENDIENTE_SAT', 'EN_PAGO_SAT', 'PAGADA_SAT')
                                  ELSE w.status = 'ANULADA' END))) THEN
    RAISE EXCEPTION 'supplier_payment %: a posted payment has one withholding for each line with ISR, annulled once the payment is voided (BR-PAY-005)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.bank_account b
                  WHERE b.tenant_id = p.tenant_id AND b.id = p.bank_account_id AND b.has_movements
                    AND b.ledger_account_id = p.bank_ledger_account_id) THEN
    RAISE EXCEPTION 'supplier_payment %: its bank account is marked as having movements and still names the account it credited (BR-TRE-008)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
END
$function$;

-- ---- 4. the agreements of the note and of the credit note's debit balance -------------------------------------------------------------

-- BR-PAY-051: a note's entry (posted while live, voided once void, its two lines as its kind says) and BR-PAY-052: what the live
-- payments hold of it is of its kind, its supplier and no more than its amount. Locks the note, so two transactions that change what it
-- holds serialise on it (the application took the same lock first). Run by the note's own deferred trigger, the journal's and
-- supplier_payment_check for each note a payment names.
CREATE FUNCTION supplier_regularisation_agrees(p_tenant uuid, p_note uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n  record;
  s  record;
BEGIN
  SELECT * INTO n FROM public.supplier_regularisation WHERE tenant_id = p_tenant AND id = p_note FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_regularisation %: it does not exist (BR-PAY-051)', p_note USING ERRCODE = 'check_violation';
  END IF;
  -- Its entry: none while pending or rejected; otherwise AJ of its date, amount and number, posted while live and voided once void.
  IF n.status IN ('PENDIENTE_APROBACION', 'RECHAZADA') THEN
    IF EXISTS (SELECT 1 FROM public.journal_entry e
                WHERE e.tenant_id = n.tenant_id AND e.document_type = 'SUPPLIER_REGULARISATION' AND e.document_id = n.id) THEN
      RAISE EXCEPTION 'supplier_regularisation %: a % note has no entry (BR-PAY-051)', n.number, n.status USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    IF NOT EXISTS (
         SELECT 1 FROM public.journal_entry e
          WHERE e.tenant_id = n.tenant_id AND e.id = n.entry_id AND e.origin = 'PURCHASING' AND e.type = 'AJ'
            AND e.document_type = 'SUPPLIER_REGULARISATION' AND e.document_id = n.id AND e.document_purpose = 'MAIN'
            AND e.document_date = n.note_date AND e.total = n.amount AND e.reference = n.number AND e.line_count = 2
            AND e.status = CASE n.status WHEN 'CONTABILIZADA' THEN 'POSTED' ELSE 'VOIDED' END) THEN
      RAISE EXCEPTION 'supplier_regularisation %: its entry must be its own, AJ, of its date, amount and number, posted while live and voided once void (BR-JRN-014, BR-PAY-051)',
        n.number USING ERRCODE = 'check_violation';
    END IF;
    -- Line 1 debits and line 2 credits, each for the amount: a CARGO note debits the supplier-side account (the branch only) and
    -- credits the chosen account (its dimensions); an ABONO note debits the chosen account and credits the supplier-side one.
    IF (SELECT count(*) FROM public.journal_entry_line l WHERE l.tenant_id = n.tenant_id AND l.entry_id = n.entry_id) <> 2
       OR NOT EXISTS (
         SELECT 1 FROM public.journal_entry_line d
           JOIN public.journal_entry_line c ON c.tenant_id = d.tenant_id AND c.entry_id = d.entry_id AND c.line_no = 2
          WHERE d.tenant_id = n.tenant_id AND d.entry_id = n.entry_id AND d.line_no = 1
            AND d.debit = n.amount AND d.credit = 0 AND c.credit = n.amount AND c.debit = 0
            AND CASE n.kind
                  WHEN 'CARGO' THEN d.account_id = n.side_account_id AND d.branch_id = n.branch_id
                                    AND d.cost_center_id IS NULL AND d.business_line_id IS NULL AND d.project_id IS NULL
                                    AND c.account_id = n.account_id AND c.branch_id = n.branch_id
                                    AND c.cost_center_id IS NOT DISTINCT FROM n.cost_center_id
                                    AND c.business_line_id IS NOT DISTINCT FROM n.business_line_id
                                    AND c.project_id IS NOT DISTINCT FROM n.project_id
                  ELSE d.account_id = n.account_id AND d.branch_id = n.branch_id
                       AND d.cost_center_id IS NOT DISTINCT FROM n.cost_center_id
                       AND d.business_line_id IS NOT DISTINCT FROM n.business_line_id
                       AND d.project_id IS NOT DISTINCT FROM n.project_id
                       AND c.account_id = n.side_account_id AND c.branch_id = n.branch_id
                       AND c.cost_center_id IS NULL AND c.business_line_id IS NULL AND c.project_id IS NULL
                END) THEN
      RAISE EXCEPTION 'supplier_regularisation %: its entry debits and credits what its kind says, for its amount, on its accounts and branch (BR-JRN-014, BR-PAY-051)',
        n.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  -- What live payments hold: lines of the kind this note's kind allows, of its supplier, on or after its date, only while it is posted,
  -- and together no more than its amount.
  SELECT count(*) AS live, coalesce(sum(l.amount), 0) AS held,
         coalesce(bool_and((n.kind = 'CARGO' AND l.kind = 'COMPENSACION') OR (n.kind = 'ABONO' AND l.kind = 'REGULARIZACION')), true) AS kinds,
         coalesce(bool_and(p.supplier_id = n.supplier_id AND p.payment_date >= n.note_date), true) AS theirs
    INTO s
    FROM public.supplier_payment_line l
    JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
   WHERE l.tenant_id = n.tenant_id AND l.regularisation_id = n.id AND p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO');
  IF s.live > 0 AND n.status <> 'CONTABILIZADA' THEN
    RAISE EXCEPTION 'supplier_regularisation %: a % note is held by no pending or posted payment (BR-PAY-051, BR-PAY-052)', n.number, n.status
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.kinds OR NOT s.theirs OR s.held > n.amount THEN
    RAISE EXCEPTION 'supplier_regularisation %: its pending and posted payments hold % of %, each by the line its kind allows and of its supplier (BR-PAY-052)',
      n.number, s.held, n.amount USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION supplier_regularisation_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.supplier_regularisation_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER supplier_regularisation_check_tg
  AFTER INSERT OR UPDATE ON supplier_regularisation DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION supplier_regularisation_check();

-- The journal's side: an entry naming a note is that note's entry, and agrees with it whenever it is inserted or changes state (a
-- void of the entry alone is refused at commit, BR-JRN-014).
CREATE FUNCTION journal_entry_supplier_regularisation_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM public.supplier_regularisation n WHERE n.tenant_id = NEW.tenant_id AND n.id = NEW.document_id AND n.entry_id = NEW.id) THEN
    RAISE EXCEPTION 'journal_entry %: an entry of a supplier regularisation note is that note''s entry (BR-JRN-014)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  PERFORM public.supplier_regularisation_agrees(NEW.tenant_id, NEW.document_id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER journal_entry_supplier_regularisation_tg
  AFTER INSERT OR UPDATE OF status ON journal_entry DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.document_type = 'SUPPLIER_REGULARISATION') EXECUTE FUNCTION journal_entry_supplier_regularisation_check();

-- BR-PAY-052: what live payments hold of a credit note's debit balance is lines of the kind COMPENSACION, of its supplier, on or after its
-- date, only while the note is live, and together no more than its debit amount. Run by the credit note's void (a note that a live
-- payment holds is not voided) and by supplier_payment_check for each credit note a payment names.
CREATE FUNCTION supplier_credit_note_offset_agrees(p_tenant uuid, p_note uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n  record;
  s  record;
BEGIN
  SELECT number, supplier_id, status, note_date, debit_amount INTO n FROM public.supplier_credit_note
   WHERE tenant_id = p_tenant AND id = p_note FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'supplier_credit_note %: it does not exist (BR-PAY-052)', p_note USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) AS live, coalesce(sum(l.amount), 0) AS held,
         coalesce(bool_and(l.kind = 'COMPENSACION' AND p.supplier_id = n.supplier_id AND p.payment_date >= n.note_date), true) AS theirs
    INTO s
    FROM public.supplier_payment_line l
    JOIN public.supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
   WHERE l.tenant_id = p_tenant AND l.credit_note_id = p_note AND p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO');
  IF s.live > 0 AND n.status <> 'CONTABILIZADA' THEN
    RAISE EXCEPTION 'supplier_credit_note %: a voided note is held by no pending or posted payment, which offsets its debit balance (BR-PAY-049, BR-PAY-052)',
      n.number USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.theirs OR s.held > n.debit_amount THEN
    RAISE EXCEPTION 'supplier_credit_note %: its pending and posted payments offset % of a debit balance of %, each by a COMPENSACION line of its supplier (BR-PAY-052)',
      n.number, s.held, n.debit_amount USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION supplier_credit_note_offset_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.supplier_credit_note_offset_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER supplier_credit_note_offset_tg
  AFTER UPDATE OF status ON supplier_credit_note DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (OLD.status IS DISTINCT FROM NEW.status) EXECUTE FUNCTION supplier_credit_note_offset_check();

-- V20261211160200's definition with the two sources: a line's insert checks the note or the credit note it names; a payment's insert or
-- change of status checks every source it names, in id order (the notes, then the credit notes), whatever its status (a rejection or a
-- void frees what it held).
CREATE OR REPLACE FUNCTION supplier_payment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_id uuid;
BEGIN
  IF TG_TABLE_NAME = 'supplier_payment_line' THEN
    PERFORM public.supplier_payment_lines_agree(NEW.tenant_id, NEW.payment_id);
    -- The notes first, then the invoice, then the advance: the order every writer of a payment takes (a note's void locks the note,
    -- then the supplier).
    IF NEW.regularisation_id IS NOT NULL THEN
      PERFORM public.supplier_regularisation_agrees(NEW.tenant_id, NEW.regularisation_id);
    END IF;
    IF NEW.credit_note_id IS NOT NULL THEN
      PERFORM public.supplier_credit_note_offset_agrees(NEW.tenant_id, NEW.credit_note_id);
    END IF;
    IF NEW.invoice_id IS NOT NULL THEN
      PERFORM public.supplier_invoice_payments_hold(NEW.tenant_id, NEW.invoice_id);
    END IF;
    IF NEW.advance_id IS NOT NULL THEN
      PERFORM public.advance_agrees(NEW.tenant_id, NEW.advance_id);
    END IF;
    RETURN NULL;
  END IF;
  PERFORM public.supplier_payment_lines_agree(NEW.tenant_id, NEW.id);
  PERFORM public.supplier_payment_entry_agrees(NEW.tenant_id, NEW.id);
  -- Only an insert or a change of status can move what an advance or a note holds: a late reference (BR-PAY-029) locks none.
  -- The notes first, in id order, then the invoices, then the advances (a note's void locks the note, then the supplier).
  IF TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM NEW.status THEN
    FOR v_id IN SELECT regularisation_id FROM public.supplier_payment_line
                 WHERE tenant_id = NEW.tenant_id AND payment_id = NEW.id AND regularisation_id IS NOT NULL ORDER BY regularisation_id LOOP
      PERFORM public.supplier_regularisation_agrees(NEW.tenant_id, v_id);
    END LOOP;
    FOR v_id IN SELECT credit_note_id FROM public.supplier_payment_line
                 WHERE tenant_id = NEW.tenant_id AND payment_id = NEW.id AND credit_note_id IS NOT NULL ORDER BY credit_note_id LOOP
      PERFORM public.supplier_credit_note_offset_agrees(NEW.tenant_id, v_id);
    END LOOP;
  END IF;
  IF NEW.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') THEN
    FOR v_id IN SELECT invoice_id FROM public.supplier_payment_line
                 WHERE tenant_id = NEW.tenant_id AND payment_id = NEW.id AND invoice_id IS NOT NULL ORDER BY invoice_id LOOP
      PERFORM public.supplier_invoice_payments_hold(NEW.tenant_id, v_id);
    END LOOP;
  END IF;
  IF TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM NEW.status THEN
    FOR v_id IN SELECT advance_id FROM public.supplier_payment_line
                 WHERE tenant_id = NEW.tenant_id AND payment_id = NEW.id AND advance_id IS NOT NULL ORDER BY advance_id LOOP
      PERFORM public.advance_agrees(NEW.tenant_id, v_id);
    END LOOP;
  END IF;
  RETURN NULL;
END
$$;

-- ---- 5. the supplier's balance (C-004) -------------------------------------------------------------------------------------------

-- V20261212077100's definition with one branch: an ABONO note owes the supplier its amount from its approval and gives it back when
-- it is voided (a CARGO note moves no payable: it is a debit balance, as a credit note's excess). SECURITY DEFINER and the search path
-- are restated, since CREATE OR REPLACE replaces the whole definition; the owner and the revoked PUBLIC grant are kept.
CREATE OR REPLACE FUNCTION supplier_balance_write() RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  n      bigint;
  delta  bigint;
BEGIN
  IF TG_TABLE_NAME = 'supplier_payment' THEN
    IF NEW.total = 0 THEN
      RETURN NULL;
    END IF;
    IF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'CONTABILIZADO' THEN
      delta := -NEW.total;
    ELSIF OLD.status = 'CONTABILIZADO' AND NEW.status = 'ANULADO' THEN
      delta := NEW.total;
    ELSE
      RETURN NULL;
    END IF;
    UPDATE public.supplier_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id AND supplier_id = NEW.supplier_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a payment' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  -- Slice 14d-1 (BR-PAY-049): a credit note takes its applied part off the balance when it posts and gives it back when it is voided.
  IF TG_TABLE_NAME = 'supplier_credit_note' THEN
    IF TG_OP = 'INSERT' THEN
      delta := -NEW.applied_to_invoice;
    ELSIF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
      delta := NEW.applied_to_invoice;
    ELSE
      RETURN NULL;
    END IF;
    IF delta = 0 THEN
      RETURN NULL;
    END IF;
    UPDATE public.supplier_balance SET balance = balance + delta
     WHERE tenant_id = NEW.tenant_id AND supplier_id = NEW.supplier_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a credit note' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
  END IF;
  -- Slice 14d-2 (BR-PAY-051): an ABONO note adds its amount to the balance when it is approved, and takes it off when it is voided; the
  -- supplier may have no balance row yet, so the first is an upsert.
  IF TG_TABLE_NAME = 'supplier_regularisation' THEN
    IF NEW.kind <> 'ABONO' THEN
      RETURN NULL;
    END IF;
    IF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'CONTABILIZADA' THEN
      INSERT INTO public.supplier_balance (tenant_id, supplier_id, balance) VALUES (NEW.tenant_id, NEW.supplier_id, NEW.amount)
      ON CONFLICT (tenant_id, supplier_id) DO UPDATE SET balance = public.supplier_balance.balance + EXCLUDED.balance;
    ELSIF OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
      UPDATE public.supplier_balance SET balance = balance - NEW.amount
       WHERE tenant_id = NEW.tenant_id AND supplier_id = NEW.supplier_id;
      GET DIAGNOSTICS n = ROW_COUNT;
      IF n <> 1 THEN
        RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a voided regularisation note' USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    RETURN NULL;
  END IF;
  -- An invoice owes its payable part from its posting: its insert as CONTABILIZADA, or a waiting invoice becoming CONTABILIZADA.
  IF (TG_OP = 'INSERT' AND NEW.status = 'CONTABILIZADA')
     OR (TG_OP = 'UPDATE' AND OLD.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') AND NEW.status = 'CONTABILIZADA') THEN
    INSERT INTO public.supplier_balance (tenant_id, supplier_id, balance)
    VALUES (NEW.tenant_id, NEW.supplier_id, NEW.total - NEW.advance_applied)
    ON CONFLICT (tenant_id, supplier_id) DO UPDATE SET balance = public.supplier_balance.balance + EXCLUDED.balance;
  ELSIF TG_OP = 'UPDATE' AND OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
    UPDATE public.supplier_balance SET balance = balance - (OLD.total - OLD.advance_applied)
     WHERE tenant_id = OLD.tenant_id AND supplier_id = OLD.supplier_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a voided invoice' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NULL;
END
$$;

CREATE TRIGGER supplier_regularisation_balance_tg AFTER UPDATE OF status ON supplier_regularisation
  FOR EACH ROW EXECUTE FUNCTION supplier_balance_write();

-- V20261212077100's definition with the ABONO notes the balance owes.
CREATE OR REPLACE FUNCTION supplier_balance_drift()
RETURNS TABLE (supplier_id uuid, stored_balance bigint, invoiced_balance numeric)
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  WITH stored AS (
    SELECT b.supplier_id, b.balance FROM public.supplier_balance b WHERE b.tenant_id = public.app_current_tenant()
  ), owed AS (
    SELECT x.supplier_id, sum(x.amount) AS balance FROM (
      SELECT i.supplier_id, i.total - i.advance_applied AS amount FROM public.supplier_invoice i
       WHERE i.tenant_id = public.app_current_tenant() AND i.status = 'CONTABILIZADA'
      UNION ALL
      SELECT p.supplier_id, -p.total FROM public.supplier_payment p
       WHERE p.tenant_id = public.app_current_tenant() AND p.status = 'CONTABILIZADO'
      UNION ALL
      SELECT n.supplier_id, -n.applied_to_invoice FROM public.supplier_credit_note n
       WHERE n.tenant_id = public.app_current_tenant() AND n.status = 'CONTABILIZADA'
      UNION ALL
      SELECT r.supplier_id, r.amount FROM public.supplier_regularisation r
       WHERE r.tenant_id = public.app_current_tenant() AND r.status = 'CONTABILIZADA' AND r.kind = 'ABONO'
    ) x
    GROUP BY x.supplier_id
  )
  SELECT coalesce(s.supplier_id, v.supplier_id), s.balance, v.balance
    FROM stored s FULL JOIN owed v ON v.supplier_id = s.supplier_id
   WHERE coalesce(s.balance, 0) <> coalesce(v.balance, 0)
   ORDER BY 1
$$;

-- ---- 6. grants and tenancy --------------------------------------------------------------------------------------------------------

-- Called by the trigger functions, which run as the application role.
GRANT EXECUTE ON FUNCTION supplier_regularisation_agrees(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION supplier_credit_note_offset_agrees(uuid, uuid) TO bba_app;

ALTER TABLE supplier_regularisation ENABLE ROW LEVEL SECURITY;
ALTER TABLE supplier_regularisation FORCE ROW LEVEL SECURITY;
CREATE POLICY supplier_regularisation_isolation ON supplier_regularisation
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PAY-054 inserts a note (status and version take their defaults); UC-PAY-055, 056 and 059 move its status. Nothing deletes one.
GRANT SELECT ON supplier_regularisation TO bba_app;
GRANT INSERT (id, tenant_id, number, supplier_id, kind, note_date, branch_id, account_id, cost_center_id, business_line_id, project_id,
  amount, reason, current_round_id, created_at, created_by, updated_at, updated_by) ON supplier_regularisation TO bba_app;
GRANT UPDATE (status, side_account_id, entry_id, void_reason, voided_at, voided_by, updated_at, updated_by, version)
  ON supplier_regularisation TO bba_app;
