-- The payment reference of a sale received by card or on a bank account (slice 15b stage 2). Owning module: sales. Implements:
-- BR-POS-011 (new: a sale received by card or on a bank account carries the voucher's authorisation or the transfer's reference,
-- decided by its form on the server, user decisions c-40 and D2 of 2026-12-10: a fixed-asset sale received on a bank account too),
-- UC-SAL-003 (`receivedIn.reference`), UC-SAL-001 and UC-SAL-002 (`paymentReference`), UC-TRE-021 (the bank-received sale's
-- reference among the book items). After V20261210140000__pos_cash_terminal.
--
-- 1. sale  `payment_reference` (1 to 30 of letters, digits, dashes, slashes and spaces, trimmed: a deposit slip's shape,
--          `cash_deposit_slip_reference_ck`), set only at the insert. `sale_payment_reference_ck` keeps its shape and allows it only
--          on a sale received by card or on a bank account (`received_in` `CARD` or `BANK_ACCOUNT`; stage 3 adds `MIXED`). Its
--          presence on a new card or bank sale is `sale_insert_check`'s, not a constraint's: the sales issued before carry none (the
--          precedent of 7d's cash session). Added NOT VALID, then validated: every row is null.
-- 2. sale_insert_check is replaced (`CREATE OR REPLACE` from V20261209004200's text, its trigger kept): a new sale received by card
--          or on a bank account names its reference. Everything else is as it was.
--
-- No index: the reference is read with its sale (by primary key, and in the bank reconciliation's book items by id); 14b's registry
-- of bank references (c-82 c) may index it later. No uniqueness (D2). Grants: the application inserts the new column; `sale_guard`
-- compares whole rows, so it is frozen with the sale.

ALTER TABLE sale ADD COLUMN payment_reference text;
ALTER TABLE sale ADD CONSTRAINT sale_payment_reference_ck CHECK (
  payment_reference IS NULL
  OR (payment_reference ~ '^[A-Za-z0-9/ -]{1,30}$' AND btrim(payment_reference) = payment_reference
      AND coalesce(received_in IN ('CARD', 'BANK_ACCOUNT'), false))) NOT VALID;
ALTER TABLE sale VALIDATE CONSTRAINT sale_payment_reference_ck;

-- 2 ---------------------------------------------------------------------------------------------------------------------------
-- Diff against V20261209004200__sal_sale_fixed_asset_line.sql (line 63), the live text:
--   +  IF NEW.received_in IN ('CARD', 'BANK_ACCOUNT') AND NEW.payment_reference IS NULL THEN
--   +    RAISE EXCEPTION 'sale %: a sale received by card or on a bank account names its payment reference (BR-POS-011)', ...
--   +  END IF;
CREATE OR REPLACE FUNCTION sale_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s record;
  seg text;
BEGIN
  SELECT segment INTO seg FROM public.customer WHERE tenant_id = NEW.tenant_id AND id = NEW.customer_id;
  IF NEW.condition = 'CREDITO' AND NOT NEW.asset_sale AND (seg = 'SOCIO') IS DISTINCT FROM (NEW.cash_session_id IS NOT NULL) THEN
    RAISE EXCEPTION 'sale %: a credit sale to a SOCIO names its issuer''s open cash session, and one to any other customer names none (BR-POS-004)',
      NEW.number USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.discount_segment IS NOT NULL AND seg IS DISTINCT FROM NEW.discount_segment THEN
    RAISE EXCEPTION 'sale %: its segment discount is the one of its customer''s segment (BR-SAL-024)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.received_in IN ('CASH', 'CARD') OR NEW.cash_session_id IS NOT NULL THEN
    SELECT status, cashier_id, branch_id INTO s FROM public.cash_session
     WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR SHARE;
    IF s.status IS DISTINCT FROM 'ABIERTA' OR s.cashier_id IS DISTINCT FROM NEW.created_by OR s.branch_id IS DISTINCT FROM NEW.branch_id THEN
      RAISE EXCEPTION 'sale %: a sale counted in a cash session names an open cash session of its issuer at its branch (BR-POS-004)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  IF NEW.received_in = 'CARD' AND NOT EXISTS (
       SELECT 1 FROM public.system_account a
        WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CARD_RECEIVABLES' AND a.account_id = NEW.debit_account_id) THEN
    RAISE EXCEPTION 'sale %: a card sale debits the account the CARD_RECEIVABLES role names (BR-POS-003)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- L6 (fix round 2026-11-26): a sale received in Caja debits the account the CASH role names now (BR-SAL-014, BR-POS-004).
  IF NEW.received_in = 'CASH' AND NOT EXISTS (
       SELECT 1 FROM public.system_account a
        WHERE a.tenant_id = NEW.tenant_id AND a.role = 'CASH' AND a.account_id = NEW.debit_account_id) THEN
    RAISE EXCEPTION 'sale %: a sale received in Caja debits the account the CASH role names (BR-POS-004)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- Slice 15b stage 2 (BR-POS-011; c-40, D2): a new sale received by card or on a bank account names its payment reference, an asset
  -- sale's too. The sales issued before keep none, so this is the insert's check, not a constraint.
  IF NEW.received_in IN ('CARD', 'BANK_ACCOUNT') AND NEW.payment_reference IS NULL THEN
    RAISE EXCEPTION 'sale %: a sale received by card or on a bank account names its payment reference (BR-POS-011)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

GRANT INSERT (payment_reference) ON sale TO bba_app;
