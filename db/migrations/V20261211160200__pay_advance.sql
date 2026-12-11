-- Supplier and import advances and their payment by a supplier payment's ANTICIPO line, slice 14c-1 part a (2026-12-11; gap G-19;
-- c-25 a, c-27 a, R-4 b, R-6, decision 7 of the 14-rest list). Owning module: purchasing. Implements: UC-PAY-027..029, UC-PAY-040
-- (an advance: list, see, record, cancel), UC-PAY-007..010 as revised (a payment's line of kind ANTICIPO pays an advance whole;
-- the payment's void gives it back); BR-PAY-045 (new), BR-PAY-006, BR-PAY-012, BR-PAY-018, BR-PAY-019 as revised, BR-NUM-002 as
-- widened (ANT). After the ledger's V20261211160000__coa_advances_role.
--
-- 1. advance: one row per advance (ANT-YYYY-NNNNNN), PROVEEDOR or IMPORTACION of a supplier (EMPLEADO of an employee is 14c-2's,
--    its columns here so that stage adds no column; it restates advance_agrees and advance_balance, which hold an EMPLEADO advance
--    PENDIENTE_PAGO until then), a branch, a date, an amount in GTQ (USD waits for slice 16b), a purpose, an
--    optional purchase order of the supplier (c-27 a). Status PENDIENTE_PAGO, PAGADO (its payment posted), LIQUIDADO (an employee
--    advance settled, 14c-2) or CANCELADO (cancelled unpaid). account_id is the account the advance lives on: null until its first
--    payment is approved, then the role ADVANCES's account at that moment, never changed again, so a later move of the role
--    (UC-COA-007) leaves every posted line of the advance agreeing with it. The open balance is never stored (advance_balance).
-- 2. advance_guard: inserted PENDIENTE_PAGO at version 1 with no account and no cancellation, its order (if any) the supplier's;
--    afterwards only the status, the account (once, from null), the cancellation and the update trace change, version one up; the
--    transitions PENDIENTE_PAGO -> PAGADO (with an account), PAGADO -> PENDIENTE_PAGO (a payment's void), PENDIENTE_PAGO -> CANCELADO
--    (with the reason, who and when). The payment (PENDIENTE_PAGO -> PAGADO) needs an active posting account that requires no
--    dimension, the first one the account the role ADVANCES names (the ledger's exemption of a payment's debits covers copies only,
--    BR-JRN-015; db-reviewer 2026-12-11, W1). The order is read without a lock: its supplier never changes. No delete, no truncate.
-- 3. advance_balance(tenant, advance): what the advance still holds, in cents: its amount once PAGADO or LIQUIDADO, else 0. The
--    later parts of 14c-1 restate it (applications, ISR to recover, refunds). Invoker SQL.
-- 4. supplier_payment_line gains kind (APLICACION, every existing line, by the column's default: no UPDATE, so the line guard never
--    fires; ANTICIPO) and advance_id; invoice_id is required exactly on APLICACION, advance_id exactly on ANTICIPO; an ANTICIPO line
--    withholds nothing. supplier_payment_line_advance_idx serves the advance's payments (the holds, UC-PAY-028) and the foreign key.
-- 5. supplier_payment.total (the gross applied to payables, C-004 and BR-PAY-013 read it as before) may be 0 for a payment of
--    advances only (supplier_payment_total_ck restated 0 to 1e12); bank_amount stops being generated (DROP EXPRESSION keeps every
--    stored value) and is written at the insert: total - isr_total + the ANTICIPO lines, proved by supplier_payment_lines_agree,
--    from 1 to 1e12 (supplier_payment_bank_amount_ck restated with the ledger's line limit, BR-JRN-012).
-- 6. supplier_payment_guard (live text: V20261211130100) restated whole: bank_amount leaves the columns the frozen comparison skips
--    (it is no longer computed after the BEFORE trigger), so it is frozen as every column the guard does not name.
-- 7. supplier_payment_lines_agree (live text: V20261210100200) restated whole: an ANTICIPO line names an advance of the payment's
--    supplier (PROVEEDOR or IMPORTACION) dated on or before the payment, carries no ISR; total is the APLICACION lines' sum,
--    bank_amount as in 5.
-- 8. supplier_payment_entry_agrees (live text: V20261210100200) restated whole: the entry's total is the payment's total plus its
--    ANTICIPO lines (its debits); line n of an ANTICIPO line debits the advance's account for the line's amount with the advance's
--    branch and no other dimension (the line guard exempts a payment's debits, BR-JRN-015; this check pins the line to the advance,
--    and advance_guard the advance's account to a sound one).
-- 9. advance_agrees(tenant, advance), the advance's check at commit, locking it FOR NO KEY UPDATE (the application holds it):
--    at most one live (PENDIENTE_APROBACION or CONTABILIZADO) payment line names it, for its whole amount, of its supplier;
--    PAGADO or LIQUIDADO exactly while one posted payment's line names it; CANCELADO with no live line; the balance at least 0
--    (BR-PAY-045). Run by the advance's own deferred trigger and by supplier_payment_check for each advance a payment names.
-- 10. supplier_payment_check (live text: V20261123160200) restated whole: a line's insert checks its invoice's holds only for an
--    APLICACION line and its advance for an ANTICIPO one; a payment's insert or change of status checks its advances whatever the
--    status (a rejection or a void must leave each advance PENDIENTE_PAGO); a late reference checks none.
-- 11. supplier_balance_write (live text: V20261207234400) restated whole: a payment of total 0 (advances alone) writes nothing.
--
-- Lock order (UseCase-PAY.md, "The payments' lock order", slice 14c-1): the supplier is always taken before any of its advances, so a
-- payment's preparation (invoices, supplier, advances in id order, bank account, counter), its approval (payment, round, invoices,
-- supplier, advances, bank account, posting), its void (payment, invoices, supplier, advances, withholdings, the entry's void) and an
-- invoice applying an advance (order, supplier, advance, counters) never wait on one another in a cycle; an advance's cancel locks
-- the advance alone. A payment's rejection (payment, round) locks its advances at commit, through supplier_payment_check, after
-- everything it holds; no writer of an advance waits on a payment's round, so no cycle (db-reviewer 2026-12-11, W3). The 14-rest list placed the advance before the supplier at the approval; that order would cycle with the
-- invoice's, so the supplier comes first everywhere (recorded in UseCase-PAY.md).
--
-- RLS and FORCE on advance as every table. The grants name the columns the application writes. No new definer function.

-- ---- 1. the advance -------------------------------------------------------------------------------------------------------------

CREATE TABLE advance (
  id                 uuid        PRIMARY KEY,
  tenant_id          uuid        NOT NULL REFERENCES tenant (id),
  -- BR-NUM-002 as widened (decision 7): ANT-YYYY-NNNNNN, the year of its date.
  number             text        COLLATE "C" NOT NULL CONSTRAINT advance_number_ck CHECK (number ~ '^ANT-[0-9]{4}-[0-9]{6,}$'),
  kind               text        NOT NULL CONSTRAINT advance_kind_ck CHECK (kind IN ('PROVEEDOR', 'IMPORTACION', 'EMPLEADO')),
  supplier_id        uuid,
  employee_id        uuid,
  branch_id          uuid        NOT NULL,
  advance_date       date        NOT NULL CONSTRAINT advance_date_ck CHECK (advance_date >= DATE '2026-01-01'),
  -- GTQ only until slice 16b brings the foreign currency and its rate.
  currency           text        NOT NULL DEFAULT 'GTQ' CONSTRAINT advance_currency_ck CHECK (currency = 'GTQ'),
  amount             bigint      NOT NULL CONSTRAINT advance_amount_ck CHECK (amount BETWEEN 1 AND 1000000000000),
  purpose            text        NOT NULL CONSTRAINT advance_purpose_ck
                                   CHECK (btrim(purpose) = purpose AND char_length(purpose) BETWEEN 1 AND 500
                                          AND purpose !~ '[\x01-\x1f\x7f-\x9f]'),
  -- c-27 a: the order whose invoices apply it.
  purchase_order_id  uuid,
  -- The account it lives on, fixed at its first payment's approval (the role ADVANCES's then); null before.
  account_id         uuid,
  status             text        NOT NULL DEFAULT 'PENDIENTE_PAGO' CONSTRAINT advance_status_ck
                                   CHECK (status IN ('PENDIENTE_PAGO', 'PAGADO', 'LIQUIDADO', 'CANCELADO')),
  cancel_reason      text        CONSTRAINT advance_cancel_reason_ck
                                   CHECK (btrim(cancel_reason) = cancel_reason AND char_length(cancel_reason) BETWEEN 1 AND 500
                                          AND cancel_reason !~ '[\x01-\x1f\x7f-\x9f]'),
  cancelled_at       timestamptz,
  cancelled_by       uuid,
  created_at         timestamptz NOT NULL DEFAULT now(),
  created_by         uuid        NOT NULL,
  updated_at         timestamptz NOT NULL DEFAULT now(),
  updated_by         uuid,
  version            bigint      NOT NULL DEFAULT 1,
  CONSTRAINT advance_tenant_id_uq UNIQUE (tenant_id, id),
  CONSTRAINT advance_number_key UNIQUE (tenant_id, number),
  CONSTRAINT advance_number_year_ck CHECK (substr(number, 5, 4)::integer = extract(year FROM advance_date)::integer),
  -- Exactly one party: an employee for EMPLEADO, a supplier otherwise.
  CONSTRAINT advance_party_ck CHECK (
    (kind = 'EMPLEADO' AND employee_id IS NOT NULL AND supplier_id IS NULL)
    OR (kind <> 'EMPLEADO' AND supplier_id IS NOT NULL AND employee_id IS NULL)),
  CONSTRAINT advance_order_ck CHECK (purchase_order_id IS NULL OR kind = 'PROVEEDOR'),
  -- LIQUIDADO is an employee advance's settlement (14c-2); a supplier advance at balance 0 stays PAGADO ("Liquidado" on screen).
  CONSTRAINT advance_liquidated_ck CHECK (status <> 'LIQUIDADO' OR kind = 'EMPLEADO'),
  CONSTRAINT advance_account_ck CHECK (status NOT IN ('PAGADO', 'LIQUIDADO') OR account_id IS NOT NULL),
  CONSTRAINT advance_cancel_ck CHECK (
    (status = 'CANCELADO') = (cancel_reason IS NOT NULL)
    AND (cancel_reason IS NULL) = (cancelled_at IS NULL) AND (cancel_reason IS NULL) = (cancelled_by IS NULL)),
  CONSTRAINT advance_supplier_fk FOREIGN KEY (tenant_id, supplier_id) REFERENCES supplier (tenant_id, id),
  CONSTRAINT advance_employee_fk FOREIGN KEY (tenant_id, employee_id) REFERENCES employee (tenant_id, id),
  CONSTRAINT advance_branch_fk FOREIGN KEY (tenant_id, branch_id) REFERENCES branch (tenant_id, id),
  CONSTRAINT advance_order_fk FOREIGN KEY (tenant_id, purchase_order_id) REFERENCES purchase_order (tenant_id, id),
  CONSTRAINT advance_account_fk FOREIGN KEY (tenant_id, account_id) REFERENCES account (tenant_id, id)
);

-- UC-PAY-027's default sort (the date, then the number, newest first; the id), its date filter.
CREATE INDEX advance_date_idx ON advance (tenant_id, advance_date, number, id);
-- UC-PAY-027's amount sort.
CREATE INDEX advance_amount_idx ON advance (tenant_id, amount, id);
-- A supplier's advances (UC-PAY-027's filter, UC-PAY-003's open advances under the supplier's lock), and the foreign key.
CREATE INDEX advance_supplier_idx ON advance (tenant_id, supplier_id, advance_date, id) WHERE supplier_id IS NOT NULL;
-- The foreign keys of the employee (14c-2), the branch, the order (c-27 a: an order's advance) and the account.
CREATE INDEX advance_employee_idx ON advance (tenant_id, employee_id) WHERE employee_id IS NOT NULL;
CREATE INDEX advance_branch_idx ON advance (tenant_id, branch_id);
CREATE INDEX advance_order_idx ON advance (tenant_id, purchase_order_id) WHERE purchase_order_id IS NOT NULL;
CREATE INDEX advance_account_idx ON advance (tenant_id, account_id) WHERE account_id IS NOT NULL;

-- ---- 2. its guard -----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION advance_guard() RETURNS trigger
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
          OR (OLD.status = 'PENDIENTE_PAGO' AND NEW.status = 'CANCELADO')) THEN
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

CREATE TRIGGER advance_guard_tg BEFORE INSERT OR UPDATE ON advance FOR EACH ROW EXECUTE FUNCTION advance_guard();
CREATE TRIGGER advance_no_delete_tg BEFORE DELETE ON advance FOR EACH ROW EXECUTE FUNCTION refuse_delete();
CREATE TRIGGER advance_no_truncate_tg BEFORE TRUNCATE ON advance FOR EACH STATEMENT EXECUTE FUNCTION refuse_truncate();

-- ---- 3. the open balance (BR-PAY-045) -------------------------------------------------------------------------------------------

-- What the advance still holds: its amount once paid. The later parts of 14c-1 restate it with the applications, the ISR to recover
-- and the refunds. Invoker: it reads under the caller's tenant binding.
CREATE FUNCTION advance_balance(p_tenant uuid, p_advance uuid) RETURNS bigint
LANGUAGE sql
STABLE
SET search_path = pg_catalog, public, pg_temp
AS $$
  SELECT CASE WHEN a.status IN ('PAGADO', 'LIQUIDADO') THEN a.amount ELSE 0 END
    FROM public.advance a
   WHERE a.tenant_id = p_tenant AND a.id = p_advance
$$;

-- ---- 4. the payment's line kinds --------------------------------------------------------------------------------------------------

ALTER TABLE supplier_payment_line
  ADD COLUMN kind text NOT NULL DEFAULT 'APLICACION' CONSTRAINT supplier_payment_line_kind_ck CHECK (kind IN ('APLICACION', 'ANTICIPO')),
  ADD COLUMN advance_id uuid,
  ALTER COLUMN invoice_id DROP NOT NULL,
  -- BR-PAY-006 as revised: an invoice exactly on an APLICACION line, an advance exactly on an ANTICIPO line, which withholds nothing.
  ADD CONSTRAINT supplier_payment_line_target_ck CHECK (
    (kind = 'APLICACION' AND invoice_id IS NOT NULL AND advance_id IS NULL)
    OR (kind = 'ANTICIPO' AND advance_id IS NOT NULL AND invoice_id IS NULL AND isr_suggested = 0 AND isr_amount = 0)),
  -- An advance once per payment.
  ADD CONSTRAINT supplier_payment_line_advance_uq UNIQUE (tenant_id, payment_id, advance_id),
  ADD CONSTRAINT supplier_payment_line_advance_fk FOREIGN KEY (tenant_id, advance_id) REFERENCES advance (tenant_id, id);

-- An advance's payments (the holds at preparation and approval, advance_agrees, UC-PAY-028), and the foreign key's index.
CREATE INDEX supplier_payment_line_advance_idx ON supplier_payment_line (tenant_id, advance_id) INCLUDE (payment_id, amount)
  WHERE advance_id IS NOT NULL;

GRANT INSERT (kind, advance_id) ON supplier_payment_line TO bba_app;

-- ---- 5. the payment's total and bank amount ---------------------------------------------------------------------------------------

ALTER TABLE supplier_payment DROP CONSTRAINT supplier_payment_total_ck;
ALTER TABLE supplier_payment ADD CONSTRAINT supplier_payment_total_ck CHECK (total BETWEEN 0 AND 1000000000000) NOT VALID;
ALTER TABLE supplier_payment VALIDATE CONSTRAINT supplier_payment_total_ck;
-- Every stored value stays (total - isr_total for each existing payment, which has no ANTICIPO line).
ALTER TABLE supplier_payment ALTER COLUMN bank_amount DROP EXPRESSION;
ALTER TABLE supplier_payment ALTER COLUMN bank_amount SET NOT NULL;
-- V20261210100200's check (at least 1) with the ledger's line limit (BR-JRN-012): total - ISR + advances may now pass the total's.
ALTER TABLE supplier_payment DROP CONSTRAINT supplier_payment_bank_amount_ck;
ALTER TABLE supplier_payment ADD CONSTRAINT supplier_payment_bank_amount_ck CHECK (bank_amount BETWEEN 1 AND 1000000000000) NOT VALID;
ALTER TABLE supplier_payment VALIDATE CONSTRAINT supplier_payment_bank_amount_ck;
GRANT INSERT (bank_amount) ON supplier_payment TO bba_app;

-- ---- 6. the payment's guard -------------------------------------------------------------------------------------------------------

-- V20261211130100's definition with bank_amount frozen (no longer among the columns the comparison skips).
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

-- ---- 7. the lines and the amounts -------------------------------------------------------------------------------------------------

-- V20261210100200's definition with the ANTICIPO lines: total is the APLICACION lines' sum, bank_amount the total less the ISR plus
-- the ANTICIPO lines (BR-PAY-006, BR-PAY-045); an ANTICIPO line names an advance of the payment's supplier dated on or before it.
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
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'APLICACION'), 0) AS applied,
         coalesce(sum(l.amount) FILTER (WHERE l.kind = 'ANTICIPO'), 0) AS advances,
         coalesce(sum(l.isr_amount), 0) AS isr,
         coalesce(bool_and(CASE l.kind
                             WHEN 'APLICACION' THEN i.supplier_id = p.supplier_id AND i.invoice_date <= p.payment_date
                             WHEN 'ANTICIPO' THEN a.supplier_id = p.supplier_id AND a.kind IN ('PROVEEDOR', 'IMPORTACION')
                                                  AND a.advance_date <= p.payment_date
                           END), false) AS theirs,
         coalesce(bool_and(l.kind = 'ANTICIPO' OR i.isr_mode IS NOT NULL OR (l.isr_suggested = 0 AND l.isr_amount = 0)), false)
           AS isr_ok
    INTO s
    FROM public.supplier_payment_line l
    LEFT JOIN public.supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id
    LEFT JOIN public.advance a ON a.tenant_id = l.tenant_id AND a.id = l.advance_id
   WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment;
  IF s.n <> p.line_count OR s.hi IS DISTINCT FROM p.line_count::integer THEN
    RAISE EXCEPTION 'supplier_payment %: % lines, numbered up to %, but line_count is % (BR-PAY-006)', p.number, s.n, s.hi,
      p.line_count USING ERRCODE = 'check_violation';
  END IF;
  IF s.applied <> p.total::numeric THEN
    RAISE EXCEPTION 'supplier_payment %: its total is not its lines'' sum (the APLICACION lines, BR-PAY-006)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF s.isr <> p.isr_total::numeric THEN
    RAISE EXCEPTION 'supplier_payment %: its isr_total is not its lines'' ISR (BR-PAY-026)', p.number USING ERRCODE = 'check_violation';
  END IF;
  IF p.bank_amount::numeric <> s.applied - s.isr + s.advances THEN
    RAISE EXCEPTION 'supplier_payment %: its bank amount is its total less the ISR plus its advances (BR-PAY-018, BR-PAY-045)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.isr_ok THEN
    RAISE EXCEPTION 'supplier_payment %: a line carries ISR only on an invoice with a withholding mode (BR-PAY-025)', p.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT s.theirs THEN
    RAISE EXCEPTION 'supplier_payment %: each line pays an invoice of its supplier or an advance of it, dated on or before it (BR-PAY-006, BR-PAY-045)',
      p.number USING ERRCODE = 'check_violation';
  END IF;
END
$$;

-- ---- 8. the payment's entry -------------------------------------------------------------------------------------------------------

-- V20261210100200's definition with the ANTICIPO lines: the entry's total is the payment's total plus its advances; line n of an
-- ANTICIPO line debits the advance's account for its amount, with the advance's branch and no other dimension.
CREATE OR REPLACE FUNCTION public.supplier_payment_entry_agrees(p_tenant uuid, p_payment uuid)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'pg_catalog', 'public', 'pg_temp'
AS $function$
DECLARE
  p    record;
  k    integer;
  adv  bigint;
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
  SELECT count(*) FILTER (WHERE l.isr_amount > 0), coalesce(sum(l.amount) FILTER (WHERE l.kind = 'ANTICIPO'), 0) INTO k, adv
    FROM public.supplier_payment_line l WHERE l.tenant_id = p.tenant_id AND l.payment_id = p.id;
  IF NOT EXISTS (
       SELECT 1 FROM public.journal_entry e
        WHERE e.tenant_id = p.tenant_id AND e.id = p.entry_id AND e.origin = 'PURCHASING' AND e.type = 'EG'
          AND e.document_type = 'SUPPLIER_PAYMENT' AND e.document_id = p.id AND e.document_purpose = 'MAIN'
          AND e.document_date = p.payment_date AND e.total = p.total + adv AND e.reference = p.number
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
              SELECT 1 FROM public.supplier_payment_line pl
                JOIN public.supplier_invoice i ON i.tenant_id = pl.tenant_id AND i.id = pl.invoice_id
                JOIN public.journal_entry_line il ON il.tenant_id = i.tenant_id AND il.entry_id = i.entry_id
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
              -- The ISR credit: the r-th line with ISR credits its withholding's account at line p.line_count + r.
              SELECT 1 FROM (
                SELECT pl.line_no, pl.isr_amount, row_number() OVER (ORDER BY pl.line_no) AS r
                  FROM public.supplier_payment_line pl
                 WHERE pl.tenant_id = p.tenant_id AND pl.payment_id = p.id AND pl.isr_amount > 0) x
                JOIN public.isr_withholding w ON w.tenant_id = p.tenant_id AND w.source_type = 'SUPPLIER_PAYMENT'
                                              AND w.source_id = p.id AND w.line_no = x.line_no
               WHERE l.line_no = p.line_count + x.r AND l.debit = 0 AND l.credit = x.isr_amount AND l.account_id = w.account_id
                 AND l.branch_id IS NULL AND l.cost_center_id IS NULL AND l.business_line_id IS NULL AND l.project_id IS NULL))) THEN
    RAISE EXCEPTION 'supplier_payment %: each debit of its entry copies a credit line of the entry of the invoice it pays or debits its advance''s account, each ISR withheld is credited to its withholding''s account, and its last line credits the bank''s ledger account for the bank amount (BR-JRN-015, BR-PAY-018, BR-PAY-045)',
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

-- ---- 9. the advance's check at commit ---------------------------------------------------------------------------------------------

-- BR-PAY-045: the advance's status follows its one live payment line, and its open balance is at least 0. Locks the advance, so two
-- transactions that change what it holds serialise on it (the application took the same lock first).
CREATE FUNCTION advance_agrees(p_tenant uuid, p_advance uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  a        record;
  s        record;
  balance  bigint;
BEGIN
  SELECT number, kind, supplier_id, amount, status INTO a FROM public.advance
   WHERE tenant_id = p_tenant AND id = p_advance FOR NO KEY UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'advance %: it does not exist', p_advance USING ERRCODE = 'check_violation';
  END IF;
  SELECT count(*) FILTER (WHERE p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO')) AS live,
         count(*) FILTER (WHERE p.status = 'CONTABILIZADO') AS posted,
         coalesce(bool_and(l.amount = a.amount AND p.supplier_id IS NOT DISTINCT FROM a.supplier_id)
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
  balance := public.advance_balance(p_tenant, p_advance);
  IF balance < 0 THEN
    RAISE EXCEPTION 'advance %: its open balance is % (BR-PAY-045)', a.number, balance USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION advance_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.advance_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER advance_check_tg
  AFTER INSERT OR UPDATE ON advance DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION advance_check();

-- ---- 10. the payment's check ------------------------------------------------------------------------------------------------------

-- V20261123160200's definition with the line kinds: a line's insert checks its invoice's holds (APLICACION) or its advance
-- (ANTICIPO); a payment's insert or change checks its lines and its entry, its invoices' holds while it holds amounts, and its
-- advances whatever its status (a rejection or a void puts each back to PENDIENTE_PAGO).
CREATE OR REPLACE FUNCTION supplier_payment_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  v_id uuid;
BEGIN
  IF TG_TABLE_NAME = 'supplier_payment_line' THEN
    PERFORM public.supplier_payment_lines_agree(NEW.tenant_id, NEW.payment_id);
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
  IF NEW.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') THEN
    FOR v_id IN SELECT invoice_id FROM public.supplier_payment_line
                 WHERE tenant_id = NEW.tenant_id AND payment_id = NEW.id AND invoice_id IS NOT NULL ORDER BY invoice_id LOOP
      PERFORM public.supplier_invoice_payments_hold(NEW.tenant_id, v_id);
    END LOOP;
  END IF;
  -- Only an insert or a change of status can move an advance's agreement: a late reference (BR-PAY-029) locks no advance.
  IF TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM NEW.status THEN
    FOR v_id IN SELECT advance_id FROM public.supplier_payment_line
                 WHERE tenant_id = NEW.tenant_id AND payment_id = NEW.id AND advance_id IS NOT NULL ORDER BY advance_id LOOP
      PERFORM public.advance_agrees(NEW.tenant_id, v_id);
    END LOOP;
  END IF;
  RETURN NULL;
END
$$;

-- ---- 11. the supplier's balance (C-004) -------------------------------------------------------------------------------------------

-- V20261207234400's definition, with one change: a payment of advances alone (total 0) moves no payable, so it writes nothing (its
-- supplier may have no balance row yet, never having had a posted invoice). SECURITY DEFINER and the search path are restated, since
-- CREATE OR REPLACE replaces the whole definition; the owner and the revoked PUBLIC grant are kept.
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
  -- An invoice owes its total from its posting: its insert as CONTABILIZADA, or a waiting invoice becoming CONTABILIZADA.
  IF (TG_OP = 'INSERT' AND NEW.status = 'CONTABILIZADA')
     OR (TG_OP = 'UPDATE' AND OLD.status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') AND NEW.status = 'CONTABILIZADA') THEN
    INSERT INTO public.supplier_balance (tenant_id, supplier_id, balance) VALUES (NEW.tenant_id, NEW.supplier_id, NEW.total)
    ON CONFLICT (tenant_id, supplier_id) DO UPDATE SET balance = public.supplier_balance.balance + EXCLUDED.balance;
  ELSIF TG_OP = 'UPDATE' AND OLD.status = 'CONTABILIZADA' AND NEW.status = 'ANULADA' THEN
    UPDATE public.supplier_balance SET balance = balance - OLD.total
     WHERE tenant_id = OLD.tenant_id AND supplier_id = OLD.supplier_id;
    GET DIAGNOSTICS n = ROW_COUNT;
    IF n <> 1 THEN
      RAISE EXCEPTION 'supplier_balance: no balance for the supplier of a voided invoice' USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NULL;
END
$$;

-- ---- isolation and grants ---------------------------------------------------------------------------------------------------------

ALTER TABLE advance ENABLE ROW LEVEL SECURITY;
ALTER TABLE advance FORCE ROW LEVEL SECURITY;
CREATE POLICY advance_isolation ON advance
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

-- UC-PAY-029 inserts (the status and the version take their defaults); UC-PAY-009 pays it (status, account), UC-PAY-010 gives it
-- back, UC-PAY-040 cancels it. Nothing deletes one.
GRANT SELECT ON advance TO bba_app;
GRANT INSERT (id, tenant_id, number, kind, supplier_id, employee_id, branch_id, advance_date, currency, amount, purpose,
  purchase_order_id, created_at, created_by, updated_at, updated_by) ON advance TO bba_app;
GRANT UPDATE (status, account_id, cancel_reason, cancelled_at, cancelled_by, updated_at, updated_by, version) ON advance TO bba_app;

-- Called by the trigger functions above, which run as the application role; advance_balance also by the application's reads.
GRANT EXECUTE ON FUNCTION advance_balance(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION advance_agrees(uuid, uuid) TO bba_app;
