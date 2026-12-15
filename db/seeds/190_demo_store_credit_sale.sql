\ir 000_guard.sql

-- One credit sale of an associate for the monthly store-credit batch's e2e specs (V270 build, track T-AR slice A2, UC-SAL-050..059,
-- BR-SAL-046..048; provenance: README.md). The associate is the first company's SOCIO customer of 110 with the invented employee code
-- DEMO-0001 (no real associate's name or code is read or copied). The sale is a live, certified (CERTIFICADO) CREDITO sale dated
-- 2026-11-10, in an earlier open month than the December 2026 the specs run in, so that the December batch finds its first
-- instalments due: BR-SAL-046 makes the Abarrotes due whole in the month after the sale and starts the Souvenirs instalments there.
-- Two lines on two invented services (no stock) of the item classes AB (Abarrotes, Q1,500.00) and SO (Souvenirs, Q1,000.01), IVA
-- included at 12%, so the plan row below splits the total Q2,500.01 into groceries 150000, souvenirs 100001 and other 0 (cents).
--
-- It is made as the application makes a sale (SaleService, UC-SAL-003; ledger JournalService; SaleFel.certified): the cash session
-- the associate's credit sale must name (BR-POS-004: opened and closed here by the cashier, with nothing counted, so no session is
-- left open for the cash specs), the sale number VTA and the entry number VE from the counters, the sale entry (debit the RECEIVABLES
-- role's account, credit the SALES role's account per line, credit the VAT_DEBIT role's account), the sale and its lines inserted
-- PENDIENTE with an open CERTIFY outbox row and then certified (a DTE with an invented authorisation, `book_date` the entry's date,
-- the outbox row done), the customer's balance by its own trigger, and the plan row of sale_store_credit with no matrix, turn or
-- instalments (the emission of the batch stamps them). No sale_payroll_plan row is written: slice 20f's default plan would keep the
-- sale out of the batch (BR-SAL-048) until slice A3 removes it. No audit event is written (no seed writes one). Idempotent: nothing is
-- done while a sale of this note exists for the customer.
--
-- Not loadable before 110 (the customer), 030 (the cashier and the administrator), 050 (the periods), 060 (the branch), 070 (the
-- system accounts) and 120 (the item classes).

BEGIN;

DO $$
DECLARE
  t constant uuid := '0193a5c2-7d10-7001-8a00-000000000001';
  sale_day constant date := DATE '2026-11-10';
  note constant text := 'Compra a crédito de asociado (demo del lote de crédito de tienda)';
  cashier uuid;
  cust record;
  v_branch uuid;
  v_cc uuid;
  terminal_id uuid;
  period_id uuid;
  ab_class uuid;
  so_class uuid;
  line_bl_ab uuid;
  line_bl_so uuid;
  ab_product uuid;
  so_product uuid;
  receivables uuid;
  sales_account uuid;
  vat_account uuid;
  issuer record;
  estab record;
  v_session uuid := uuidv7();
  session_no text;
  v_sale uuid := uuidv7();
  sale_no text;
  v_entry uuid := uuidv7();
  entry_no text;
  n bigint;
  stamp timestamptz := TIMESTAMPTZ '2026-11-10 10:00:00-06';
  -- cents, IVA included; each line's base is round(amount * 10000 / 11200) and its IVA the rest (sale_lines_agree)
  ab_amount constant bigint := 150000;
  so_amount constant bigint := 100001;
  ab_base bigint;
  so_base bigint;
  total bigint;
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  SELECT id, legal_name, nit, id_kind, credit_enabled INTO cust FROM customer
   WHERE tenant_id = t AND employee_code = 'DEMO-0001' AND segment = 'SOCIO' AND status = 'ACTIVO';
  IF NOT FOUND THEN
    RAISE EXCEPTION 'seed 190: run 110_demo_customers.sql first (its active SOCIO customer DEMO-0001)';
  END IF;
  IF EXISTS (SELECT 1 FROM sale WHERE tenant_id = t AND customer_id = cust.id AND notes = note) THEN
    RETURN;
  END IF;

  SELECT u.id INTO cashier FROM app_user u WHERE u.tenant_id = t AND u.email = 'cajero@example.test';
  SELECT b.id INTO v_branch FROM branch b WHERE b.tenant_id = t AND b.code = '0101';
  SELECT c.id INTO v_cc FROM cost_center c WHERE c.tenant_id = t AND c.code = '02';
  SELECT c.id INTO terminal_id FROM cash_terminal c WHERE c.tenant_id = t AND c.branch_id = v_branch AND c.code = 'CAJA-01';
  SELECT p.id INTO period_id FROM accounting_period p WHERE p.tenant_id = t AND p.year = 2026 AND p.month = 11 AND p.status = 'OPEN';
  SELECT k.id, k.business_line_id INTO ab_class, line_bl_ab FROM item_class k WHERE k.tenant_id = t AND k.path = 'AB';
  SELECT k.id INTO so_class FROM item_class k WHERE k.tenant_id = t AND k.path = 'SO';
  SELECT bl.id INTO line_bl_so FROM business_line bl WHERE bl.tenant_id = t AND bl.code = '03';
  SELECT account_id INTO receivables FROM system_account WHERE tenant_id = t AND role = 'RECEIVABLES';
  SELECT account_id INTO sales_account FROM system_account WHERE tenant_id = t AND role = 'SALES';
  SELECT account_id INTO vat_account FROM system_account WHERE tenant_id = t AND role = 'VAT_DEBIT';
  IF cashier IS NULL OR v_branch IS NULL OR v_cc IS NULL OR terminal_id IS NULL OR period_id IS NULL OR ab_class IS NULL OR so_class IS NULL
     OR line_bl_so IS NULL OR receivables IS NULL OR sales_account IS NULL OR vat_account IS NULL THEN
    RAISE EXCEPTION 'seed 190: run 030, 050, 060, 070 and 120 first (cashier, branch 0101 with its till, November period, classes AB and SO)';
  END IF;

  -- The two invented services, one on each class (no stock, so the sale needs no stock movement or cost entry), each with its list
  -- price (the first tier, by the owner as in 090). Only while they do not exist.
  INSERT INTO product (tenant_id, code, name, category, kind, unit, class_id, business_line_id, purchasable)
  VALUES (t, 'SOC-AB-01', 'Canasta de abarrotes de asociado (demo)', 'Abarrotes', 'SERVICIO', 'servicio', ab_class, line_bl_ab, false)
  ON CONFLICT (tenant_id, code) DO NOTHING
  RETURNING id INTO ab_product;
  IF ab_product IS NOT NULL THEN
    INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES (t, ab_product, 0, ab_amount);
  ELSE
    SELECT id INTO ab_product FROM product WHERE tenant_id = t AND code = 'SOC-AB-01';
  END IF;
  INSERT INTO product (tenant_id, code, name, category, kind, unit, class_id, business_line_id, purchasable)
  VALUES (t, 'SOC-SO-01', 'Souvenir de asociado (demo)', 'Souvenirs', 'SERVICIO', 'servicio', so_class, line_bl_so, false)
  ON CONFLICT (tenant_id, code) DO NOTHING
  RETURNING id INTO so_product;
  IF so_product IS NOT NULL THEN
    INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES (t, so_product, 0, so_amount);
  ELSE
    SELECT id INTO so_product FROM product WHERE tenant_id = t AND code = 'SOC-SO-01';
  END IF;

  ab_base := round(ab_amount::numeric * 10000 / 11200)::bigint;
  so_base := round(so_amount::numeric * 10000 / 11200)::bigint;
  total := ab_amount + so_amount;

  -- The numbers, from the company's counters like any other (BR-NUM-002): the till's session, the sale, its entry.
  INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES (t, 'CAJ', 2026, 1)
  ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1 RETURNING last_value INTO n;
  session_no := format('CAJ-2026-%s', lpad(n::text, 6, '0'));
  INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES (t, 'VTA', 2026, 1)
  ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1 RETURNING last_value INTO n;
  sale_no := format('VTA-2026-%s', lpad(n::text, 6, '0'));
  INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES (t, 'VE', 2026, 1)
  ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1 RETURNING last_value INTO n;
  entry_no := format('VE-2026-%s', lpad(n::text, 6, '0'));

  -- The cashier's till opens for the day (a credit sale to a SOCIO is counted in its issuer's open session).
  INSERT INTO cash_session (id, tenant_id, number, branch_id, terminal_id, cashier_id, opening_date, opened_at, opening_float,
    created_at, created_by, updated_at, updated_by)
  VALUES (v_session, t, session_no, v_branch, terminal_id, cashier, sale_day, stamp - interval '1 hour', 0, stamp - interval '1 hour',
    cashier, stamp - interval '1 hour', cashier);

  -- The sale's entry: the debit of the total on the receivables, a credit per line on the sales account, the IVA (BR-SAL-014).
  INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, total, line_count,
    reference, document_type, document_id, document_purpose, document_date, created_at, created_by, updated_at, updated_by)
  VALUES (v_entry, t, entry_no, 'VE', 'SALES', sale_day, period_id, left('Venta ' || sale_no || ' · ' || cust.legal_name, 200),
    'POSTED', 'GTQ', total, 4, sale_no, 'SALE', v_sale, 'MAIN', sale_day, stamp, cashier, stamp, cashier);
  INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, description, debit, credit, branch_id, cost_center_id, business_line_id)
  VALUES
    (t, v_entry, 1, receivables, NULL, total, 0, v_branch, v_cc, line_bl_ab),
    (t, v_entry, 2, sales_account, 'Canasta de abarrotes de asociado (demo)', 0, ab_base, v_branch, v_cc, line_bl_ab),
    (t, v_entry, 3, sales_account, 'Souvenir de asociado (demo)', 0, so_base, v_branch, v_cc, line_bl_so),
    (t, v_entry, 4, vat_account, NULL, 0, (ab_amount - ab_base) + (so_amount - so_base), v_branch, v_cc, line_bl_ab);

  -- The sale, as the application inserts it: EMITIDA and PENDIENTE, with the certifier's request open in its outbox.
  SELECT nit, legal_name, trade_name, fiscal_address, dte_email INTO issuer FROM company_profile WHERE tenant_id = t;
  SELECT e.code, e.name, e.address INTO estab FROM branch b JOIN fel_establishment e ON e.tenant_id = b.tenant_id AND e.id = b.establishment_id
   WHERE b.tenant_id = t AND b.id = v_branch AND e.active;
  INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, due_date, stock_date,
    branch_id, cost_center_id, business_line_id, condition, cash_session_id, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, discount_kind, total,
    base_total, vat_total, goods_base, services_base, line_count, notes, entry_id, issuer_nit, issuer_legal_name, issuer_trade_name,
    issuer_fiscal_address, issuer_dte_email, establishment_code, establishment_name, establishment_address, created_at, created_by,
    updated_at, updated_by)
  VALUES (v_sale, t, sale_no, cust.id, cust.nit, cust.id_kind, cust.legal_name, sale_day, sale_day + 30, sale_day, v_branch, v_cc,
    line_bl_ab, 'CREDITO', v_session, receivables, false, 1200, total, 0, 'NONE', total, ab_base + so_base, total - ab_base - so_base, 0, ab_base + so_base, 2,
    note, v_entry, issuer.nit, issuer.legal_name, issuer.trade_name, issuer.fiscal_address, issuer.dte_email, estab.code, estab.name,
    estab.address, stamp, cashier, stamp, cashier);
  INSERT INTO sale_line (tenant_id, sale_id, line_no, product_id, product_kind, description, quantity, list_price, unit_price, discount,
    base, vat, cost)
  VALUES
    (t, v_sale, 1, ab_product, 'SERVICIO', 'Canasta de abarrotes de asociado (demo)', 1000, ab_amount, ab_amount, 0, ab_base,
      ab_amount - ab_base, NULL),
    (t, v_sale, 2, so_product, 'SERVICIO', 'Souvenir de asociado (demo)', 1000, so_amount, so_amount, 0, so_base,
      so_amount - so_base, NULL);
  INSERT INTO sale_fel_outbox (id, tenant_id, sale_id, action, attempts, next_attempt_at, created_at)
  VALUES (uuidv7(), t, v_sale, 'CERTIFY', 0, stamp, stamp);

  -- The simulated certifier's answer (SaleFel.certified): the DTE's authorisation (invented), the day it is booked (the entry's date
  -- while its month is open), and the outbox row settled.
  UPDATE sale SET fel_status = 'CERTIFICADO', fel_uuid = uuidv7(), fel_series = 'SIM' || upper(left(v_sale::text, 4)),
    fel_number = '190001', fel_certified_at = stamp + interval '1 minute', book_date = sale_day, updated_at = stamp + interval '1 minute',
    updated_by = cashier, version = version + 1
  WHERE tenant_id = t AND id = v_sale;
  UPDATE sale_fel_outbox SET done_at = stamp + interval '1 minute'
  WHERE tenant_id = t AND sale_id = v_sale AND action = 'CERTIFY' AND done_at IS NULL;

  -- The plan of the monthly path (UC-SAL-003 A20, BR-SAL-046): the split frozen at issue, the first month the one after the sale, the
  -- Souvenirs pending with no matrix, turn or instalments until an emission stamps them.
  INSERT INTO sale_store_credit (tenant_id, sale_id, customer_id, groceries, souvenirs, other, first_month, created_at, created_by,
    updated_at, updated_by)
  VALUES (t, v_sale, cust.id, ab_amount, so_amount, total - ab_amount - so_amount,
    (date_trunc('month', sale_day::timestamp) + interval '1 month')::date, stamp, cashier, stamp, cashier);

  -- The till closes with nothing counted: a credit sale adds nothing to the cash, so the count is the float and the difference nil
  -- (BR-POS-006, BR-POS-007: within the limit, closed at once), leaving no open session for the cash specs.
  UPDATE cash_session SET status = 'CERRADA', cash_sales = 0, cash_receipts = 0, card_sales = 0, deposits = 0, expected_cash = 0,
    counted_cash = 0, difference = 0, closed_at = stamp + interval '8 hours', closed_by = cashier, close_date = sale_day,
    shortage_repayments = 0, note_refunds = 0, updated_at = stamp + interval '8 hours', updated_by = cashier, version = version + 1
  WHERE tenant_id = t AND id = v_session;
END
$$;

COMMIT;
