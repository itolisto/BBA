-- The ISR withheld from salaries, paid to SAT (slice 20g, lane D4; hand-off of slice 14h, BR-TAX-026 as revised, provisional on N-9).
-- Owning module: purchasing (the payment to SAT's tables). Implements: UC-PAY-020 A1 (the tax type ISR_ASALARIADOS, debiting the role
-- ISR_SALARIES_WITHHELD that payroll's run credits, 211020203, BR-PRL-031), UC-PAY-026 (the list of types), BR-PAY-030, BR-TAX-026.
--
-- The tax type is a row of tax.api.TaxPaymentTypes (DatedTaxPaymentTypes, from 2026-01-01) and the database knows the same list twice, as
-- V20261211140100's header says ("A new tax type or tax role restates sat_payment_tax_type_ck and sat_payment_tax_line_agrees"):
--   1. sat_payment_tax_type_ck, restated from V20261211140100__pay_sat_payment_tax (its only definition: grep -l "sat_payment_tax_type_ck"
--      db/migrations gives that file), with 'ISR_ASALARIADOS';
--   2. sat_payment_tax_line_agrees, restated whole from the same file (its only definition: grep -l "FUNCTION sat_payment_tax_line_agrees"),
--      with 'ISR_SALARIES_WITHHELD' among the roles an IMPUESTO line's account may be named by. The role is already in
--      system_account_role_ck (V20261212000000), so nothing of that check is restated here.
-- TC-PAY-026-04 compares the three (the list, the constraint, the function). sat_payment holds a handful of rows per company: the ALTER takes
-- its ACCESS EXCLUSIVE lock until the migration commits; every existing row passes the wider check, which is validated.

ALTER TABLE sat_payment DROP CONSTRAINT sat_payment_tax_type_ck;
ALTER TABLE sat_payment ADD CONSTRAINT sat_payment_tax_type_ck
  CHECK (tax_type IN ('IVA', 'ISR_PAGAR', 'ISR_ANUAL', 'ISR_TRIMESTRAL', 'ISO', 'IVA_FACTURAS_ESPECIALES', 'ISR_ASALARIADOS')) NOT VALID;
ALTER TABLE sat_payment VALIDATE CONSTRAINT sat_payment_tax_type_ck;

CREATE OR REPLACE FUNCTION sat_payment_tax_line_agrees(p_tenant uuid, p_payment uuid, p_line_no integer) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  IF NOT EXISTS (
       SELECT 1 FROM public.sat_payment_line l
         JOIN public.sat_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id
        WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment AND l.line_no = p_line_no AND l.line_kind = 'IMPUESTO'
          AND p.kind = 'IMPUESTO' AND l.line_no <= p.line_count) THEN
    RAISE EXCEPTION 'sat_payment_line: a tax line is the one line of a payment of another tax (BR-PAY-030)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (
       SELECT 1 FROM public.sat_payment_line l
         JOIN public.system_account s ON s.tenant_id = l.tenant_id AND s.account_id = l.account_id
        WHERE l.tenant_id = p_tenant AND l.payment_id = p_payment AND l.line_no = p_line_no AND l.line_kind = 'IMPUESTO'
          AND s.role IN ('VAT_DEBIT', 'ISR_PAYABLE', 'ISR_ANNUAL_PAYABLE', 'ISR_PREPAYMENT', 'ISO_PAYABLE', 'VAT_SPECIAL_WITHHELD',
                         'ISR_SALARIES_WITHHELD')) THEN
    RAISE EXCEPTION 'sat_payment_line: a tax line debits an account one of the tax roles names (BR-PAY-030, BR-TAX-026)'
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;
