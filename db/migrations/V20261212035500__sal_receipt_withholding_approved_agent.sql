-- A withholding only from an approved agent (slice 14f, 2026-12-11; the security review of the stages 1 and 2 commit, follow-up).
-- Owning module: sales (sales.rec). Implements: BR-SAL-035 and BR-CLI-017 as revised (a receipt withholds IVA only for a customer
-- marked a withholding agent and ACTIVO, so a mark set or changed waits for its approval round, BR-CLI-004, before any receipt
-- withholds), UC-SAL-009 E14 (`SAL_VAT_WITHHOLDING_NOT_AGENT` with the customer's `status`, the application's check before this one).
--
-- receipt_insert_check is restated (CREATE OR REPLACE) from its newest text, V20261212035200__sal_receipt_vat_withheld; only the
-- agent's clause changes: the customer is also `ACTIVO`, read after taking it FOR SHARE (the application holds it FOR NO KEY UPDATE
-- already, so the lock adds no wait for it; a direct writer's concurrent change of the customer waits for this receipt). A receipt
-- without a withholding still does not depend on the customer's status (BR-SAL-017). The trigger and the grants are unchanged.

CREATE OR REPLACE FUNCTION receipt_insert_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  cs record;
BEGIN
  IF NEW.form = 'EFECTIVO' THEN
    IF NOT EXISTS (SELECT 1 FROM public.system_account s
                    WHERE s.tenant_id = NEW.tenant_id AND s.role = 'CASH' AND s.account_id = NEW.debit_account_id) THEN
      RAISE EXCEPTION 'receipt %: a cash receipt debits the account the CASH role names (BR-SAL-018)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
    -- BR-POS-004 (7d): a cash receipt names an open cash session of its recorder, read FOR SHARE.
    SELECT status, cashier_id INTO cs FROM public.cash_session
     WHERE tenant_id = NEW.tenant_id AND id = NEW.cash_session_id FOR SHARE;
    IF cs.status IS DISTINCT FROM 'ABIERTA' OR cs.cashier_id IS DISTINCT FROM NEW.created_by THEN
      RAISE EXCEPTION 'receipt %: a cash receipt names an open cash session of its recorder (BR-POS-004)', NEW.number
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NOT EXISTS (SELECT 1 FROM public.bank_account b
                     WHERE b.tenant_id = NEW.tenant_id AND b.id = NEW.bank_account_id AND b.ledger_account_id = NEW.debit_account_id
                       AND b.active AND b.currency = 'GTQ') THEN
    RAISE EXCEPTION 'receipt %: a bank receipt debits the ledger account of its active bank account in GTQ (BR-SAL-018)', NEW.number
      USING ERRCODE = 'check_violation';
  END IF;
  -- 14f (BR-SAL-035): a withholding debits the account the VAT_WITHHELD_RECEIVED role names now, and only an approved (ACTIVO)
  -- withholding agent's receipt withholds (the security review of 2026-12-11: the mark is a sensitive change, BR-CLI-004).
  IF NEW.vat_withheld > 0 THEN
    IF NOT EXISTS (SELECT 1 FROM public.system_account s
                    WHERE s.tenant_id = NEW.tenant_id AND s.role = 'VAT_WITHHELD_RECEIVED'
                      AND s.account_id = NEW.vat_withheld_account_id) THEN
      RAISE EXCEPTION 'receipt %: the IVA withheld is debited to the account the VAT_WITHHELD_RECEIVED role names (BR-SAL-035)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
    PERFORM 1 FROM public.customer c WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.customer_id FOR SHARE;
    IF NOT EXISTS (SELECT 1 FROM public.customer c
                    WHERE c.tenant_id = NEW.tenant_id AND c.id = NEW.customer_id AND c.vat_withholding_agent AND c.status = 'ACTIVO') THEN
      RAISE EXCEPTION 'receipt %: only an approved (ACTIVO) customer marked a withholding agent withholds IVA (BR-SAL-035)',
        NEW.number USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END
$$;
