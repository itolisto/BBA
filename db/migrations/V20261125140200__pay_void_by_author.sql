-- Whoever recorded a supplier invoice, or prepared a supplier payment, cannot void it (BR-APR-007, Draft, the user's decision
-- 2026-11-25, "Refuse for every void"). Owning module: purchasing. Implements: UC-PAY-004 (E13), UC-PAY-010 (E9). The application
-- refuses it first (the voids of SupplierInvoiceService and SupplierPaymentService, `ledger.api.refuseVoidByAuthor`,
-- JRN_VOID_BY_AUTHOR); this is the database's half, for every writer, the owner role included (TC-PAY-004-15, TC-PAY-010-11).
--
-- supplier_invoice_guard, replaced (its second definition, after V20261123140200__pay_supplier_invoice, the text live before this
-- migration). The only change, one test added after the version's:
--
--   +  -- BR-APR-007: whoever recorded the invoice cannot void it (voided_by is set exactly when ANULADA, supplier_invoice_void_ck).
--   +  IF NEW.voided_by = OLD.created_by THEN
--   +    RAISE EXCEPTION 'supplier_invoice %: whoever recorded an invoice cannot void it (BR-APR-007)', OLD.number
--   +      USING ERRCODE = 'check_violation';
--   +  END IF;
--
-- supplier_payment_guard, replaced (its second definition, after V20261123160200__pay_supplier_payment, the text live before this
-- migration). The only change, one test added in the CONTABILIZADO to ANULADO branch, after the entry's:
--
--   +    -- BR-APR-007: whoever prepared the payment cannot void it (voided_by is set exactly when ANULADO, supplier_payment_void_ck).
--   +    IF NEW.voided_by = OLD.created_by THEN
--   +      RAISE EXCEPTION 'supplier_payment %: whoever prepared a payment cannot void it (BR-APR-007)', OLD.number
--   +        USING ERRCODE = 'check_violation';
--   +    END IF;
--
-- The preparer is the payment's created_by (the guard's insert branch already requires its round's SUBMIT by that person,
-- BR-PAY-017); its approver, who posted its entry, may void it. The documents already voided are not judged again: each guard runs
-- on the transition, and ANULADA / ANULADO are terminal. Replaced with CREATE OR REPLACE, which keeps the triggers (db/CLAUDE.md,
-- "Migrations").

CREATE OR REPLACE FUNCTION supplier_invoice_guard() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.status <> 'CONTABILIZADA' OR NEW.version <> 1 THEN
      RAISE EXCEPTION 'supplier_invoice %: an invoice is inserted CONTABILIZADA at version 1', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF OLD.status <> 'CONTABILIZADA' OR NEW.status <> 'ANULADA' THEN
    RAISE EXCEPTION 'supplier_invoice %: the only change is CONTABILIZADA to ANULADA (BR-PAY-011)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- The generated keys are not computed yet in a BEFORE trigger (NEW holds null); they follow the series and number, compared here.
  IF (to_jsonb(NEW) - ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version', 'dte_series_key',
                            'dte_number_key'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version',
                                             'dte_series_key', 'dte_number_key']) THEN
    RAISE EXCEPTION 'supplier_invoice %: a void changes only the status, its reason, who and when', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'supplier_invoice %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  -- BR-APR-007: whoever recorded the invoice cannot void it (voided_by is set exactly when ANULADA, supplier_invoice_void_ck).
  IF NEW.voided_by = OLD.created_by THEN
    RAISE EXCEPTION 'supplier_invoice %: whoever recorded an invoice cannot void it (BR-APR-007)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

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

  -- The generated key is not computed yet in a BEFORE trigger (NEW holds null); it follows the reference, compared here.
  IF (to_jsonb(NEW) - ARRAY['status', 'entry_id', 'void_reason', 'voided_at', 'voided_by', 'updated_at', 'updated_by', 'version',
                            'reference_key'])
     IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['status', 'entry_id', 'void_reason', 'voided_at', 'voided_by', 'updated_at',
                                             'updated_by', 'version', 'reference_key']) THEN
    RAISE EXCEPTION 'supplier_payment %: only the status, its entry, the void and the update trace change (BR-PAY-017)', OLD.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.version <> OLD.version + 1 THEN
    RAISE EXCEPTION 'supplier_payment %: version goes up by one', OLD.number USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.status = 'PENDIENTE_APROBACION' AND NEW.status = 'CONTABILIZADO' THEN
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
