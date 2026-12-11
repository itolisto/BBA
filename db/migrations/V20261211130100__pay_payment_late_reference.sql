-- An ACH or electronic supplier payment's bank reference and lot completed after posting, slice 14b stage 1 (BR-PAY-029 as widened,
-- BR-PAY-006, BR-PAY-016; R-23 c, N-15; UC-PAY-008 as revised, UC-PAY-025); and the BancaSAT reference's uniqueness handed to the
-- bank reference registry (BR-TRE-018, BR-PAY-027 as revised; decision 14 of the 14-rest list). Owning module: purchasing.
--
-- 1. supplier_payment.reference is nullable for ACH and ELECTRONICO (supplier_payment_reference_required_ck: a CHEQUE and a legacy
--    TRANSFERENCIA keep it required), and so is the generated reference_key that follows it (supplier_payment_cheque_uq names
--    cheques only, which always have one: kept as is, BR-PAY-016). New columns: bank_lot (the bank's lot, 1 to 40 of BR-PAY-006's
--    characters), reference_set_at and reference_set_by (who completed or changed the reference after posting). The new checks hold
--    for every existing row (each has a reference, and none of the new columns), so PostgreSQL's re-check of a CHECK on every later
--    UPDATE never refuses a row written before.
-- 2. supplier_payment_insert_check (live text: V20261124100000) is restated whole: a cheque's number is checked when it is null too
--    (a nullable reference would let `NEW.reference !~ ...` pass as NULL), and a payment is inserted with no lot and no late
--    reference (both are UC-PAY-025's).
-- 3. supplier_payment_guard (live text: V20261210100200) is restated whole: the reference, its key, the lot and reference_set_* join
--    the columns the frozen-columns comparison leaves out, and a clause of its own lets them change only on a CONTABILIZADO ACH or
--    ELECTRONICO payment whose status stays CONTABILIZADO, with reference_set_at and reference_set_by written and the entry and the
--    void untouched (BR-PAY-029; sat_payment_guard's clause, V20261210100500). A cheque's number never changes (BR-PAY-016).
--    supplier_payment_entry_agrees (live text: V20261210100200) compares the entry's reference with the payment's number, never with
--    the bank reference, so a late change keeps the agreement.
-- 4. sat_payment_reference_uq is dropped: a BancaSAT reference is unique per bank account among the live claims of bank_reference
--    (V20261211130000), which a void now frees too (BR-TRE-018 as c-82 c reads; the payment's own index counted a voided payment).
--
-- Lock order (UC-PAY-025): the payment FOR NO KEY UPDATE, then its entry FOR NO KEY UPDATE (ledger.api.Postings.lockEntry), then the
-- reconciliation's read of its match, then the registry's claim. A match takes the entry FOR SHARE (AccountLines.lock), so it and a
-- change of the reference serialise on the entry; a void locks the payment before the entry, the same order.

-- 1 ---------------------------------------------------------------------------------------------------------------
ALTER TABLE supplier_payment ALTER COLUMN reference DROP NOT NULL;
ALTER TABLE supplier_payment ALTER COLUMN reference_key DROP NOT NULL;

ALTER TABLE supplier_payment
  ADD COLUMN bank_lot text CONSTRAINT supplier_payment_bank_lot_ck
    CHECK (bank_lot ~ '^[A-Za-z0-9/ -]{1,40}$' AND btrim(bank_lot) = bank_lot),
  ADD COLUMN reference_set_at timestamptz,
  ADD COLUMN reference_set_by uuid,
  -- BR-PAY-006: a cheque's number and a transfer's reference are given at preparation; an ACH or electronic one may follow.
  ADD CONSTRAINT supplier_payment_reference_required_ck CHECK (reference IS NOT NULL OR method IN ('ACH', 'ELECTRONICO')),
  -- BR-PAY-029: set together, only on an ACH or electronic payment, with its reference; the lot only with a late reference.
  ADD CONSTRAINT supplier_payment_reference_set_ck CHECK (
    (reference_set_at IS NULL) = (reference_set_by IS NULL)
    AND (reference_set_at IS NULL OR (method IN ('ACH', 'ELECTRONICO') AND reference IS NOT NULL))
    AND (bank_lot IS NULL OR reference_set_at IS NOT NULL));

-- 2 ---------------------------------------------------------------------------------------------------------------
-- V20261124100000's definition, the cheque's clause null-safe, and the late columns empty at the insert.
CREATE OR REPLACE FUNCTION supplier_payment_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.method = 'CHEQUE' AND (NEW.reference IS NULL OR NEW.reference !~ '^[0-9]{1,20}$') THEN
    RAISE EXCEPTION 'supplier_payment %: a cheque number is 1 to 20 digits (BR-PAY-016)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.payee_fingerprint IS NULL THEN
    RAISE EXCEPTION 'supplier_payment %: a payment keeps the fingerprint of the payee it was prepared for (BR-PAY-020)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.bank_lot IS NOT NULL OR NEW.reference_set_at IS NOT NULL OR NEW.reference_set_by IS NOT NULL THEN
    RAISE EXCEPTION 'supplier_payment %: the lot and a late reference are given after posting (BR-PAY-029)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

-- 3 ---------------------------------------------------------------------------------------------------------------
-- V20261210100200's definition with the reference's columns left out of the frozen comparison and compared by a clause of their own.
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

  -- The generated columns are not computed yet in a BEFORE trigger (NEW holds null); they follow the reference and isr_total,
  -- which are compared (isr_total) or compared by the clause below (the reference), so they are left out.
  IF (to_jsonb(NEW) - ARRAY['status', 'entry_id', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version',
                            'reference', 'reference_key', 'bank_lot', 'reference_set_at', 'reference_set_by', 'bank_amount'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'entry_id', 'void_reason', 'voided_at', 'voided_by', 'updated_at',
                                             'updated_by', 'version', 'reference', 'reference_key', 'bank_lot', 'reference_set_at',
                                             'reference_set_by', 'bank_amount']) THEN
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

GRANT UPDATE (reference, bank_lot, reference_set_at, reference_set_by) ON supplier_payment TO bba_app;

-- 4 ---------------------------------------------------------------------------------------------------------------
DROP INDEX sat_payment_reference_uq;
