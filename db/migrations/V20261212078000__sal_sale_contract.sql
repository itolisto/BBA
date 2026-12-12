-- A sale naming a service contract, and a pre-invoice's emission as a sale (slice 21b). Owning module: sales. Implements: UC-BIL-010,
-- UC-SAL-003 (rev. 21b: A16, E28), UC-SAL-004 (rev. 21b: A5), UC-SAL-046; BR-BIL-010, BR-BIL-011, BR-BIL-012, BR-BIL-004, BR-SAL-023
-- (as revised).
--
-- No table is added. Two columns, each frozen by the guards that already exist (`sale_guard` freezes every column it does not
-- list; `sale_line_guard` refuses any update), and two new agreement functions, each on its own so that no function of the sale's
-- (`sale_lines_agree`, `sale_cosignatures_agree`, `sale_insert_check`, `sale_entry_agrees`) is restated:
--
--   - `sale.contract_id`: the customer's own service contract a sale names (BR-BIL-012), a composite foreign key to partners'
--     `customer_contract`, which a contract's deletion therefore refuses (the application answers first through `ContractReferences`).
--   - `sale_line.contract_line_id`: the contract line a line sells, a composite foreign key to `customer_contract_line`. Not unique
--     per sale: a post's line and its extras line of one pre-invoice name the same contract line.
--   - `sale_contract_agrees(tenant, sale)`, deferred and run at the sale's insert (`sale_contract_tg`): a line names a contract line
--     only in a sale that names a contract; the contract is the sale customer's, in force on the sale's date, and the sale is an
--     ordinary sale (VENTA, no assets); each line naming one names a line of that contract in force on that date, its item, and
--     its list price is the line's rate in force on the sale's date (so `sale_cosignatures_agree` finds no price off the list price
--     and asks no co-signature, BR-SAL-023 as revised). Reads: the sale by key, its lines by key prefix (at most 50), the contract,
--     the contract lines and the latest rate by key.
--   - `billing_bill_sale_agrees(tenant, bill)`, deferred, run by `billing_bill_sale_tg` (on the pre-invoice when it becomes
--     `EMITIDA` or `ANULADA` and when its sale changes) and by `sale_billing_bill_tg` (on the sale when its status changes): an
--     emitted or annulled pre-invoice's sale is a credit sale of its customer and contract, dated its invoice date, of no discount,
--     with the pre-invoice's total and exactly its lines that bill something (contract line, quantity, rate, base, IVA), and the sale
--     is `EMITIDA` exactly while the pre-invoice is `EMITIDA`, `ANULADA` exactly when it is `ANULADA` (BR-BIL-011).
--
-- Lock order: unchanged. A pre-invoice's emission locks the pre-invoice, then the customer, then the sale's own locks (UC-BIL-010);
-- a void or a rejection locks the sale, then the pre-invoice found by `billing_bill_sale_uq`, then the customer.

ALTER TABLE sale
  ADD COLUMN contract_id uuid,
  ADD CONSTRAINT sale_contract_fk FOREIGN KEY (tenant_id, contract_id) REFERENCES customer_contract (tenant_id, id);

ALTER TABLE sale_line
  ADD COLUMN contract_line_id uuid,
  ADD CONSTRAINT sale_line_contract_line_fk FOREIGN KEY (tenant_id, contract_line_id) REFERENCES customer_contract_line (tenant_id, id);

-- UC-SAL-046's list (a contract's sales by date) and the foreign keys' indexes.
CREATE INDEX sale_contract_idx ON sale (tenant_id, contract_id, sale_date, id) WHERE contract_id IS NOT NULL;
CREATE INDEX sale_line_contract_line_idx ON sale_line (tenant_id, contract_line_id) WHERE contract_line_id IS NOT NULL;

GRANT INSERT (contract_id) ON sale TO bba_app;
GRANT INSERT (contract_line_id) ON sale_line TO bba_app;

-- ---- a sale naming a contract -------------------------------------------------------------------------------------------------

CREATE FUNCTION sale_contract_agrees(p_tenant uuid, p_sale uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  s    record;
  c    record;
  l    record;
  cl   record;
  paid bigint;
BEGIN
  SELECT id, number, customer_id, sale_date, contract_id, kind, asset_sale INTO s
    FROM public.sale WHERE tenant_id = p_tenant AND id = p_sale;
  IF NOT FOUND THEN
    RETURN;
  END IF;
  IF s.contract_id IS NULL THEN
    IF EXISTS (SELECT 1 FROM public.sale_line WHERE tenant_id = p_tenant AND sale_id = p_sale AND contract_line_id IS NOT NULL) THEN
      RAISE EXCEPTION 'sale %: a line names a contract line only in a sale that names a contract (BR-BIL-012)', s.number
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN;
  END IF;
  SELECT customer_id, valid_from, valid_to INTO c FROM public.customer_contract WHERE tenant_id = p_tenant AND id = s.contract_id;
  IF NOT FOUND OR c.customer_id <> s.customer_id
     OR (c.valid_from IS NOT NULL AND s.sale_date < c.valid_from) OR (c.valid_to IS NOT NULL AND s.sale_date > c.valid_to) THEN
    RAISE EXCEPTION 'sale %: its contract is its customer''s and in force on the sale''s date (BR-BIL-012)', s.number
      USING ERRCODE = 'check_violation';
  END IF;
  IF s.kind <> 'VENTA' OR s.asset_sale THEN
    RAISE EXCEPTION 'sale %: a sale naming a contract is an ordinary sale (BR-BIL-012)', s.number USING ERRCODE = 'check_violation';
  END IF;
  FOR l IN SELECT line_no, product_id, list_price, contract_line_id FROM public.sale_line
            WHERE tenant_id = p_tenant AND sale_id = p_sale AND contract_line_id IS NOT NULL ORDER BY line_no LOOP
    SELECT contract_id, product_id, valid_from, valid_to INTO cl
      FROM public.customer_contract_line WHERE tenant_id = p_tenant AND id = l.contract_line_id;
    -- BR-BIL-006: the rate in force is the latest one starting on or before the date.
    SELECT r.rate INTO paid FROM public.customer_contract_rate r
     WHERE r.tenant_id = p_tenant AND r.contract_line_id = l.contract_line_id AND r.valid_from <= s.sale_date
     ORDER BY r.valid_from DESC LIMIT 1;
    IF NOT FOUND OR cl.contract_id <> s.contract_id OR cl.product_id IS DISTINCT FROM l.product_id
       OR (cl.valid_from IS NOT NULL AND s.sale_date < cl.valid_from) OR (cl.valid_to IS NOT NULL AND s.sale_date > cl.valid_to)
       OR paid IS DISTINCT FROM l.list_price THEN
      RAISE EXCEPTION 'sale % line %: a contract line''s line is of its contract, in force, its item, listed at its rate (BR-BIL-012)',
        s.number, l.line_no USING ERRCODE = 'check_violation';
    END IF;
  END LOOP;
END
$$;

CREATE FUNCTION sale_contract_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.sale_contract_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER sale_contract_tg
  AFTER INSERT ON sale DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION sale_contract_check();

-- ---- a pre-invoice and its sale -----------------------------------------------------------------------------------------------

CREATE FUNCTION billing_bill_sale_agrees(p_tenant uuid, p_bill uuid) RETURNS void
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  b record;
  s record;
BEGIN
  SELECT id, status, sale_id, customer_id, contract_id, invoice_date, total INTO b
    FROM public.billing_bill WHERE tenant_id = p_tenant AND id = p_bill;
  IF NOT FOUND OR b.sale_id IS NULL THEN
    RETURN; -- billing_bill_sale_ck keeps the sale exactly with EMITIDA and ANULADA
  END IF;
  SELECT number, status, customer_id, contract_id, sale_date, condition, kind, asset_sale, total, discount INTO s
    FROM public.sale WHERE tenant_id = p_tenant AND id = b.sale_id;
  IF NOT FOUND OR s.customer_id <> b.customer_id OR s.contract_id IS DISTINCT FROM b.contract_id OR s.sale_date <> b.invoice_date
     OR s.condition <> 'CREDITO' OR s.kind <> 'VENTA' OR s.asset_sale OR s.discount <> 0 OR s.total <> b.total THEN
    RAISE EXCEPTION 'billing_bill %: its sale is a credit sale of its customer and contract, on its date, of its total (BR-BIL-010)',
      b.id USING ERRCODE = 'check_violation';
  END IF;
  IF (b.status = 'EMITIDA' AND s.status <> 'EMITIDA') OR (b.status = 'ANULADA' AND s.status <> 'ANULADA') THEN
    RAISE EXCEPTION 'billing_bill %: an emitted pre-invoice''s sale is live, an annulled one''s annulled (BR-BIL-011)', b.id
      USING ERRCODE = 'check_violation';
  END IF;
  -- The sale's lines are the pre-invoice's lines that bill something: contract line, quantity, rate, base and IVA, each way.
  IF EXISTS (
       (SELECT contract_line_id, quantity, unit_price, base, vat FROM public.sale_line
         WHERE tenant_id = p_tenant AND sale_id = b.sale_id
        EXCEPT ALL
        SELECT contract_line_id, billable_hours, rate, base, vat FROM public.billing_bill_line
         WHERE tenant_id = p_tenant AND bill_id = b.id AND amount > 0)
       UNION ALL
       (SELECT contract_line_id, billable_hours, rate, base, vat FROM public.billing_bill_line
         WHERE tenant_id = p_tenant AND bill_id = b.id AND amount > 0
        EXCEPT ALL
        SELECT contract_line_id, quantity, unit_price, base, vat FROM public.sale_line
         WHERE tenant_id = p_tenant AND sale_id = b.sale_id))
  THEN
    RAISE EXCEPTION 'billing_bill %: its sale''s lines are its lines that bill something (BR-BIL-010)', b.id
      USING ERRCODE = 'check_violation';
  END IF;
END
$$;

CREATE FUNCTION billing_bill_sale_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
BEGIN
  PERFORM public.billing_bill_sale_agrees(NEW.tenant_id, NEW.id);
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER billing_bill_sale_tg
  AFTER INSERT OR UPDATE OF status, sale_id ON billing_bill DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (NEW.sale_id IS NOT NULL) EXECUTE FUNCTION billing_bill_sale_check();

-- The sale's side: a status change of a sale some pre-invoice names (found by billing_bill_sale_uq) is checked against it, so a
-- sale cannot be voided or rejected while its pre-invoice stays EMITIDA.
CREATE FUNCTION sale_billing_bill_check() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public, pg_temp
AS $$
DECLARE
  bill uuid;
BEGIN
  SELECT id INTO bill FROM public.billing_bill WHERE tenant_id = NEW.tenant_id AND sale_id = NEW.id;
  IF FOUND THEN
    PERFORM public.billing_bill_sale_agrees(NEW.tenant_id, bill);
  END IF;
  RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER sale_billing_bill_tg
  AFTER UPDATE OF status ON sale DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW WHEN (OLD.status IS DISTINCT FROM NEW.status) EXECUTE FUNCTION sale_billing_bill_check();

GRANT EXECUTE ON FUNCTION sale_contract_agrees(uuid, uuid) TO bba_app;
GRANT EXECUTE ON FUNCTION billing_bill_sale_agrees(uuid, uuid) TO bba_app;
