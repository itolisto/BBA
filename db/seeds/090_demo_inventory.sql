\ir 000_guard.sql

-- Demo products, their opening stock and one pending transfer (provenance: README.md). The first company's products follow the
-- prototype's POS demo (DEMO_PRODUCTS38, L10766-10779: codes AB-..., price and cost in cents) plus a service; the second
-- company's three products are the stock the e2e specs move. Synthetic names. Since slice 12d the first company also has three
-- branch prices (BR-INV-024), each with its history row (BR-INV-025) by the finance manager, on products no e2e spec sells there:
-- the adobada at 0101 below its base price, the oil and the rice at Escuintla (0201). The practice company (T-PRICE, N-4 b) gets
-- the first company's products, stock and branch prices (`which` 4 reads company 1's rows), the prices by its price manager.
--
-- The stock enters as APERTURA movements through the real trigger, so balances, sequence and average cost are the database's
-- (BR-INV-001). The pending transfer goes through a real one-step round (ADR-0017 amended), submitted by the purchasing
-- assistant of 030. Idempotent: an existing product code is left as it is with its tiers, a product and branch that already
-- has a movement gets no opening, and the transfer is added only while the company has none.

-- One transaction per company: the check of a product's tiers runs at commit, under the company bound then.
CREATE FUNCTION pg_temp.seed_inventory(t uuid, which int) RETURNS void
LANGUAGE plpgsql
AS $$
DECLARE
  p record;
  o record;
  pid uuid;
  bid uuid;
  assistant uuid;
  rid uuid;
  tid uuid;
  num bigint;
  bp record;
  manager uuid;
  cost bigint;
  yr int := extract(year FROM (now() AT TIME ZONE 'America/Guatemala'))::int;
BEGIN
    PERFORM set_config('app.tenant_id', t::text, true);
    IF NOT EXISTS (SELECT 1 FROM branch WHERE tenant_id = t AND code = '0101') THEN
      RAISE EXCEPTION 'seed 090: run 060_demo_dimensions.sql first';
    END IF;

    -- code, name, category, kind, unit, minimum (units), base price (cents), cost (cents), volume tier (units, cents)
    FOR p IN SELECT * FROM (VALUES
      (1, 'AB-001', 'Agua pura 600 ml', 'Bebidas', 'PRODUCTO', 'unidad', 15, 450, 240, 24, 400),
      (1, 'AB-002', 'Risitos queso 45 g', 'Snacks', 'PRODUCTO', 'unidad', 15, 500, 265, NULL, NULL),
      (1, 'AB-003', 'Arroz blanco 1 lb', 'Granos', 'PRODUCTO', 'unidad', 20, 900, 620, 25, 850),
      (1, 'AB-004', 'Frijol negro 1 lb', 'Granos', 'PRODUCTO', 'unidad', 20, 1100, 780, NULL, NULL),
      (1, 'AB-005', 'Aceite vegetal 1 L', 'Abarrotes', 'PRODUCTO', 'unidad', 10, 2400, 1850, NULL, NULL),
      (1, 'AB-009', 'Longaniza por libra', 'Carnes', 'PRODUCTO', 'libra', 5, 3100, 2140, NULL, NULL),
      (1, 'AB-010', 'Carne adobada por libra', 'Carnes', 'PRODUCTO', 'libra', 5, 3950, 2870, NULL, NULL),
      (1, 'SV-001', 'Entrega a domicilio', 'Servicios', 'SERVICIO', 'servicio', 0, 2500, 0, NULL, NULL),
      (2, 'E2E-001', 'Café molido 400 g', 'Bebidas', 'PRODUCTO', 'unidad', 10, 4500, 3000, NULL, NULL),
      (2, 'E2E-002', 'Azúcar 2 lb', 'Abarrotes', 'PRODUCTO', 'unidad', 10, 1200, 800, NULL, NULL),
      (2, 'E2E-003', 'Mantenimiento de equipo', 'Servicios', 'SERVICIO', 'servicio', 0, 15000, 0, NULL, NULL)
    ) AS v (company, code, name, category, kind, unit, minimum, price, cost, tier_units, tier_price)
    WHERE v.company = CASE WHEN which = 4 THEN 1 ELSE which END ORDER BY v.code
    LOOP
      INSERT INTO product (tenant_id, code, name, category, kind, unit, minimum)
      VALUES (t, p.code, p.name, p.category, p.kind, p.unit, p.minimum * 1000)
      ON CONFLICT (tenant_id, code) DO NOTHING
      RETURNING id INTO pid;
      CONTINUE WHEN pid IS NULL;
      INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES (t, pid, 0, p.price);
      IF p.tier_units IS NOT NULL THEN
        INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price)
        VALUES (t, pid, p.tier_units * 1000, p.tier_price);
      END IF;
    END LOOP;

    -- Opening stock, units per branch, valued at the product's cost.
    FOR o IN SELECT * FROM (VALUES
      (1, 'AB-001', '0101', 120, 240), (1, 'AB-001', '0201', 40, 240), (1, 'AB-001', '0301', 10, 240),
      (1, 'AB-002', '0101', 120, 265), (1, 'AB-002', '0201', 30, 265),
      (1, 'AB-003', '0101', 80, 620), (1, 'AB-003', '0301', 12, 620),
      (1, 'AB-004', '0101', 80, 780),
      (1, 'AB-005', '0101', 36, 1850), (1, 'AB-005', '0201', 8, 1850),
      (1, 'AB-009', '0101', 25, 2140),
      (1, 'AB-010', '0101', 25, 2870),
      (2, 'E2E-001', '0101', 500, 3000), (2, 'E2E-001', '0201', 100, 3000),
      (2, 'E2E-002', '0101', 300, 800)
    ) AS v (company, code, branch, units, cost)
    WHERE v.company = CASE WHEN which = 4 THEN 1 ELSE which END ORDER BY v.code, v.branch
    LOOP
      SELECT id INTO pid FROM product WHERE tenant_id = t AND code = o.code;
      SELECT id INTO bid FROM branch WHERE tenant_id = t AND code = o.branch;
      CONTINUE WHEN EXISTS (SELECT 1 FROM stock_movement WHERE tenant_id = t AND product_id = pid AND branch_id = bid);
      INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in)
      VALUES (t, pid, bid, date '2026-01-02', 'APERTURA', o.units * 1000, o.units * o.cost);
    END LOOP;

  -- Slice 12d: branch prices (cents, IVA included), each written with its history row in this transaction (the guard checks both
  -- at commit); a product and branch that already has a price is left as it is.
  IF which IN (1, 4) THEN
    SELECT u.id INTO manager FROM app_user u
     WHERE u.tenant_id = t AND u.email = CASE WHEN which = 4 THEN 'precios4@example.test' ELSE 'finanzas@example.test' END;
    IF manager IS NULL THEN
      RAISE EXCEPTION 'seed 090: run 030_demo_users.sql first';
    END IF;
    FOR bp IN SELECT * FROM (VALUES
      ('AB-010', '0101', 3800, 'Precio de mostrador de la sucursal Zona 12'),
      ('AB-005', '0201', 2300, 'Precio competitivo en Escuintla'),
      ('AB-003', '0201', 950, 'Flete a Escuintla incluido en el precio')
    ) AS v (code, branch, price, reason) ORDER BY v.code
    LOOP
      SELECT id INTO pid FROM product WHERE tenant_id = t AND code = bp.code;
      SELECT id INTO bid FROM branch WHERE tenant_id = t AND code = bp.branch;
      CONTINUE WHEN EXISTS (SELECT 1 FROM product_branch_price WHERE tenant_id = t AND product_id = pid AND branch_id = bid);
      INSERT INTO product_branch_price (tenant_id, product_id, branch_id, unit_price, created_by, updated_by)
      VALUES (t, pid, bid, bp.price, manager, manager);
      SELECT CASE WHEN b.quantity > 0 THEN (b.value * 1000 + b.quantity / 2) / b.quantity END INTO cost
        FROM stock_balance b WHERE b.tenant_id = t AND b.product_id = pid AND b.branch_id = bid;
      INSERT INTO product_price_change (id, tenant_id, product_id, branch_id, before_prices, after_prices, reason, below_cost, avg_cost,
        changed_by, changed_at)
      VALUES (uuidv7(), t, pid, bid, '[]'::jsonb, jsonb_build_array(jsonb_build_object('fromQuantity', 0, 'unitPrice', bp.price)),
        bp.reason, false, cost, manager, now() - interval '3 days');
    END LOOP;
  END IF;

  -- Slice 20b (UC-CLI-023, BR-BIL-005): the first company's two services billed by contract, each with its own sales account
  -- (an item's account before the customer's own, R-21 b): the security service on the new provisional company sub-account
  -- 411020112 "Servicios de seguridad (provisional)" under 4110201 (V41 has none; the list's decision for 20-21), and the vehicle
  -- rental on V41's 411020103 "Arrendamiento de Vehiculos". Each has the base price every product has (BR-INV-006), the contract
  -- rate's figure; a contract's sale is billed at its own rate (BR-BIL-006).
  IF which = 1 THEN
    INSERT INTO account (tenant_id, code, name, parent_id, role)
    SELECT t, '411020112', 'Servicios de seguridad (provisional)', parent.id, 'POSTING'
    FROM account parent
    WHERE parent.tenant_id = t AND parent.code = '4110201'
    ON CONFLICT (tenant_id, code) DO NOTHING;
    FOR p IN SELECT * FROM (VALUES ('SV-ARR', 'Arrendamiento de vehículo', 'mes', '411020103', 350000::bigint),
                                   ('SV-SEG', 'Servicio de seguridad por hora', 'hora', '411020112', 4500::bigint))
             AS v (code, name, unit, account, price) ORDER BY v.code
    LOOP
      INSERT INTO product (tenant_id, code, name, category, kind, unit, minimum, purchasable, consumable, sales_account_id)
      SELECT t, p.code, p.name, 'Servicios', 'SERVICIO', p.unit, 0, false, false, a.id
      FROM account a WHERE a.tenant_id = t AND a.code = p.account
      ON CONFLICT (tenant_id, code) DO NOTHING
      RETURNING id INTO pid;
      CONTINUE WHEN pid IS NULL;
      INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES (t, pid, 0, p.price);
    END LOOP;
  END IF;

  -- One pending transfer in the first company: 24 bottles of water from ASTRA Zona 12 to Escuintla.
  IF which = 1 AND NOT EXISTS (SELECT 1 FROM stock_transfer WHERE tenant_id = t) THEN
    SELECT u.id INTO assistant FROM app_user u WHERE u.tenant_id = t AND u.email = 'compras@example.test';
    IF assistant IS NULL THEN
      RAISE EXCEPTION 'seed 090: run 030_demo_users.sql first';
    END IF;
    tid := uuidv7();
    rid := uuidv7();
    INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at)
    VALUES (rid, t, 'STOCK_TRANSFER', tid, 1, now() - interval '1 day');
    INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at)
    VALUES (t, rid, 'SUBMIT', assistant, now() - interval '1 day');
    INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES (t, 'TRA', yr, 1)
    ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1
    RETURNING last_value INTO num;
    INSERT INTO stock_transfer (id, tenant_id, number, requested_on, origin_branch_id, destination_branch_id, line_count,
      current_round_id, created_by, updated_by)
    SELECT tid, t, format('TRA-%s-%s', yr, lpad(num::text, 6, '0')), (now() AT TIME ZONE 'America/Guatemala')::date - 1,
           ob.id, db.id, 1, rid, assistant, assistant
    FROM branch ob, branch db
    WHERE ob.tenant_id = t AND ob.code = '0101' AND db.tenant_id = t AND db.code = '0201';
    INSERT INTO stock_transfer_line (tenant_id, transfer_id, line_no, product_id, quantity)
    SELECT t, tid, 1, pr.id, 24000 FROM product pr WHERE pr.tenant_id = t AND pr.code = 'AB-001';
  END IF;
END
$$;

BEGIN;
SELECT pg_temp.seed_inventory('0193a5c2-7d10-7001-8a00-000000000001', 1);
COMMIT;

BEGIN;
SELECT pg_temp.seed_inventory('0193a5c2-7d10-7001-8a00-000000000002', 2);
COMMIT;

BEGIN;
SELECT pg_temp.seed_inventory('0193a5c2-7d10-7001-8a00-000000000004', 4);
COMMIT;
