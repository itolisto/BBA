-- Supplier payments: cheque numbers are digits, compared without leading zeros (BR-PAY-016, revised by the user 2026-11-24,
-- security review of 6c-2, L2), and a payment keeps the fingerprint of the payee it was prepared for, so that approval is tied to
-- the bank details the preparer saw (BR-PAY-020, security review of 6c-2, L1). Owning module: purchasing. Implements: UC-PAY-008
-- (E2, E8), UC-PAY-009 (E11). The payment table and its guards are V20261123160200__pay_supplier_payment, never edited.
--
-- reference_key, the generated column behind supplier_payment_cheque_uq, takes a new expression: a cheque whose reference is 1 to
-- 20 digits keys on its digits without leading zeros ("0" when every digit is a zero), so "0123" and "123" are one cheque number;
-- any other reference keys as before, upper-cased without spaces. Rows written before this migration with a cheque reference that
-- is not digits keep their old key (the second branch), so the rewrite cannot fail on them; two live cheque rows of one bank account
-- whose digits differ only in leading zeros would make the index rebuild fail, which is the duplicate the rule refuses (none in any
-- database this was applied to: the dev database held no cheque row, 2026-11-24). The application computes the same key
-- (SupplierPaymentService.keyOf). SET EXPRESSION rewrites the table and its indexes under an ACCESS EXCLUSIVE lock and fires no row
-- trigger.
--
-- The digits rule and the fingerprint's presence are checked on INSERT only (supplier_payment_insert_check), not by CHECK
-- constraints: PostgreSQL evaluates a CHECK again on every UPDATE of a row, even one added NOT VALID, so a row written before this
-- migration (a non-digit cheque, a null fingerprint) could then never be approved, rejected or voided. The reference and the
-- fingerprint never change after the insert (supplier_payment_guard freezes every column it does not name, so the new column
-- too), so checking the insert covers every row written from now on. The fingerprint's shape is a plain CHECK, which a null
-- passes: the rows before this migration have none, and the application skips the payee check for them (UC-PAY-009, E11).

ALTER TABLE supplier_payment ALTER COLUMN reference_key SET EXPRESSION AS (
  CASE WHEN method = 'CHEQUE' AND reference ~ '^[0-9]{1,20}$'
       THEN coalesce(nullif(ltrim(reference, '0'), ''), '0')
       ELSE upper(replace(reference, ' ', ''))
  END);

-- BR-PAY-020: the SHA-256, in lower-case hex, of the payee as UC-PAY-007 shows it at preparation (the beneficiary, or the legal
-- name when the supplier has none; the bank; the account type; the account number), written by the application, never changed.
ALTER TABLE supplier_payment ADD COLUMN payee_fingerprint text
  CONSTRAINT supplier_payment_payee_fingerprint_ck CHECK (payee_fingerprint ~ '^[0-9a-f]{64}$');

CREATE FUNCTION supplier_payment_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NEW.method = 'CHEQUE' AND NEW.reference !~ '^[0-9]{1,20}$' THEN
    RAISE EXCEPTION 'supplier_payment %: a cheque number is 1 to 20 digits (BR-PAY-016)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.payee_fingerprint IS NULL THEN
    RAISE EXCEPTION 'supplier_payment %: a payment keeps the fingerprint of the payee it was prepared for (BR-PAY-020)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END
$$;

CREATE TRIGGER supplier_payment_insert_check_tg BEFORE INSERT ON supplier_payment
  FOR EACH ROW EXECUTE FUNCTION supplier_payment_insert_check();

GRANT INSERT (payee_fingerprint) ON supplier_payment TO bba_app;
