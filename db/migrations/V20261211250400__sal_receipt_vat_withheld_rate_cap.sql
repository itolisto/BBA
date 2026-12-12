-- The ceiling of the IVA a customer withholds (slice 14f, 2026-12-11; the security review of the stages 1 and 2 commit). Owning module:
-- sales (sales.rec). Implements: BR-SAL-035 as revised (a withholding at most the IVA agents' rate times its sale's IVA, rounded half
-- up, never above that IVA), UC-SAL-009 E16 (`SAL_VAT_WITHHOLDING_ABOVE_RATE`, the application's check before this backstop).
--
-- sale_receipts_hold is restated (CREATE OR REPLACE) from its newest text, V20261211250200__sal_receipt_vat_withheld; only its last
-- check changes: the live withholding of a sale is at most round_half_up(vat_total x 1 500 / 10 000), the rate of 15 % in force from
-- 2026-01-01 (tax's DatedWithholdingParameters.VAT_WITHHOLDINGS, BR-TAX-011, a-39 a provisional). The legal parameters have no store
-- yet (ADR-0012), so the rate is written here, for every date; a new dated rate restates this function in the same change and must
-- keep each receipt's cap at the rate of its own date (for instance by storing the rate on the application row), since this function
-- runs again when a returned cheque's return is voided (db-reviewer 2026-12-11: a lowered rate would otherwise refuse that void).
-- Integer arithmetic on non-negative cents:(v x 1 500 + 5 000) div 10 000 is the half-up rounding the application uses. The function's trigger and callers
-- (receipt_application_check_tg, receipt_check for a receipt back to CONTABILIZADO, V20261127140100) are unchanged.
--
-- The agent mark on customer (V20261211250100, whose header says "not a sensitive change") is a sensitive change since the same review
-- (BR-CLI-004, BR-CLI-017 as revised): that is the application's approval round, which no database object enforces for any customer
-- field, so nothing changes in the schema for it.

CREATE OR REPLACE FUNCTION sale_receipts_hold(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s     record;
  held  numeric;
  w     record;
  cap   bigint;
BEGIN
  SELECT number, status, fel_status, total, vat_total INTO s FROM public.sale
   WHERE tenant_id = p_tenant AND id = p_sale FOR NO KEY UPDATE;
  SELECT coalesce(sum(x.amount), 0) INTO held
    FROM public.receipt_application x
    JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
   WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO';
  IF held > 0 AND (s.status IS DISTINCT FROM 'EMITIDA' OR s.fel_status IS DISTINCT FROM 'CERTIFICADO') THEN
    RAISE EXCEPTION 'sale %: a % / % sale has a posted receipt (BR-SAL-011, BR-SAL-017)', s.number, s.status, s.fel_status
      USING ERRCODE = 'check_violation';
  END IF;
  IF held > s.total THEN
    RAISE EXCEPTION 'sale %: its posted receipts apply % of a total of % (BR-SAL-017)', s.number, held, s.total
      USING ERRCODE = 'check_violation';
  END IF;
  -- 14f (BR-SAL-035): at most one live receipt withholds the sale's IVA, and never more than 15 % of it, half up (the security review
  -- of 2026-12-11; before it, the whole IVA).
  SELECT count(*) AS n, coalesce(sum(x.vat_withheld), 0) AS withheld INTO w
    FROM public.receipt_application x
    JOIN public.receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id
   WHERE x.tenant_id = p_tenant AND x.sale_id = p_sale AND r.status = 'CONTABILIZADO' AND x.vat_withheld > 0;
  IF w.n > 1 THEN
    RAISE EXCEPTION 'sale %: % posted receipts withhold its IVA; at most one does (BR-SAL-035)', s.number, w.n
      USING ERRCODE = 'check_violation';
  END IF;
  cap := (s.vat_total * 1500 + 5000) / 10000;
  IF w.withheld > cap THEN
    RAISE EXCEPTION 'sale %: its IVA withheld % is above 15 %% of its IVA %, % (BR-SAL-035)', s.number, w.withheld, s.vat_total, cap
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;
