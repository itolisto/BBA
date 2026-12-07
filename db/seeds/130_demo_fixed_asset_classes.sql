\ir 000_guard.sql

-- The fixed-asset classes of both demo companies and three opening assets of the first (UC-AST-001, UC-AST-006, BR-AST-001,
-- BR-AST-008; provenance: README.md). **Provisional**: the classes, their accounts and their rates are the accountant's question
-- a-69 (answer a, assumed until answered): the nine own-property classes of the V41 chart, each with its asset account
-- 121010101-109, its accumulated account 121010185-193 and its expense account 612010144-152 (data/chart_of_accounts_v41.csv), at the
-- maximum rate of the ISR law, art. 28 (BR-TAX-013). No land, plantation or own-machinery class (no V41 account); leased equipment
-- (1210201) is not a class. The codes are ours.
--
-- The three opening assets (company 1) give the screens a register and a book to show: loaded as UC-AST-006 loads them, with their
-- accumulated depreciation through December 2025, so their first month is January 2026 (open in 050_demo_periods.sql). Their codes
-- come from the AF counter of 2026, as the opening load takes them.
--
-- Idempotent and additive: a class whose code exists is left as it is; an asset whose previous code exists is not loaded again.

CREATE FUNCTION pg_temp.seed_fixed_asset_classes(t uuid, which int) RETURNS void
LANGUAGE plpgsql
AS $$
DECLARE
  a record;
  n bigint;
  k record;
  v_branch uuid;
  v_center uuid;
  v_line uuid;
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  IF NOT EXISTS (SELECT 1 FROM account WHERE tenant_id = t AND code = '121010101') THEN
    RAISE EXCEPTION 'seed 130: run 040_demo_chart.sql first';
  END IF;

  INSERT INTO fixed_asset_class (tenant_id, code, name, rate_bp, asset_account_id, accumulated_account_id, expense_account_id)
  SELECT t, v.code, v.name, v.rate, aa.id, ac.id, ae.id
  FROM (VALUES
    (1, 'INM', 'Inmuebles', 500, '121010101', '121010185', '612010144'),
    (2, 'MOB', 'Mobiliario y equipo', 2000, '121010102', '121010186', '612010145'),
    (3, 'COMP', 'Equipo de computación', 3333, '121010103', '121010187', '612010146'),
    (4, 'HERR', 'Herramientas', 2500, '121010104', '121010188', '612010147'),
    (5, 'LAV', 'Equipo de lavandería', 2000, '121010105', '121010189', '612010148'),
    (6, 'CAM', 'Camiones de transporte', 2000, '121010106', '121010190', '612010149'),
    (7, 'MOTO', 'Motocicletas', 2000, '121010107', '121010191', '612010150'),
    (8, 'VEH', 'Vehículos', 2000, '121010108', '121010192', '612010151'),
    (9, 'OTR', 'Otros depreciables', 1000, '121010109', '121010193', '612010152')
  ) AS v (ord, code, name, rate, asset_code, accumulated_code, expense_code)
  JOIN account aa ON aa.tenant_id = t AND aa.code = v.asset_code
  JOIN account ac ON ac.tenant_id = t AND ac.code = v.accumulated_code
  JOIN account ae ON ae.tenant_id = t AND ae.code = v.expense_code
  ORDER BY v.ord
  ON CONFLICT (tenant_id, code) DO NOTHING;

  IF which <> 1 THEN
    RETURN;
  END IF;

  FOR a IN SELECT * FROM (VALUES
    (1, 'ANT-0001', 'Pick-up Toyota Hilux 2023', 'VEH', 'MR0FB8CD5P0123456', 'Gerencia de operaciones', 'FAC A-1182',
        DATE '2023-03-15', 28500000::bigint, DATE '2023-04-01', DATE '2025-12-01', 15675000::bigint, '0101', '03', '01'),
    (2, 'ANT-0002', 'Servidor de archivos Dell PowerEdge', 'COMP', 'SN7Q2K9', 'Tecnología', 'FAC 33-0912',
        DATE '2024-06-20', 4200000::bigint, DATE '2024-07-01', DATE '2025-12-01', 2099790::bigint, '0101', '06', NULL),
    (3, 'ANT-0003', 'Escritorios y sillas de recepción', 'MOB', NULL, 'Administración', NULL,
        DATE '2025-01-10', 1850000::bigint, DATE '2025-01-01', DATE '2025-12-01', 369996::bigint, '0201', '01', NULL)
  ) AS v (ord, previous_code, description, class_code, serial, custodian, reference, acquired, cost, start_month, through,
          accumulated, branch_code, cost_center_code, business_line_code)
  ORDER BY v.ord
  LOOP
    CONTINUE WHEN EXISTS (SELECT 1 FROM fixed_asset WHERE tenant_id = t AND previous_code = a.previous_code);
    -- Every reference is resolved before the number is taken, so a missing one never spends an AF number (BR-NUM-002).
    SELECT id, asset_account_id, rate_bp INTO k FROM fixed_asset_class WHERE tenant_id = t AND code = a.class_code;
    SELECT id INTO v_branch FROM branch WHERE tenant_id = t AND code = a.branch_code;
    SELECT id INTO v_center FROM cost_center WHERE tenant_id = t AND code = a.cost_center_code;
    SELECT id INTO v_line FROM business_line WHERE tenant_id = t AND code = a.business_line_code;
    IF k.id IS NULL OR v_branch IS NULL OR v_center IS NULL OR (a.business_line_code IS NOT NULL AND v_line IS NULL) THEN
      RAISE EXCEPTION 'seed 130: % names a class or dimension that is missing (run 060_demo_dimensions.sql first)', a.previous_code;
    END IF;
    INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES (t, 'AF', 2026, 1)
    ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1
    RETURNING last_value INTO n;
    INSERT INTO fixed_asset (tenant_id, code, previous_code, description, serial, custodian, origin, reference, acquisition_date,
      cost, asset_account_id, class_id, rate_bp, branch_id, cost_center_id, business_line_id, start_month, opening_accumulated,
      depreciated_through)
    VALUES (t, 'AF-2026-' || lpad(n::text, 6, '0'), a.previous_code, a.description, a.serial, a.custodian, 'CARGA_INICIAL',
      a.reference, a.acquired, a.cost, k.asset_account_id, k.id, k.rate_bp, v_branch, v_center, v_line, a.start_month, a.accumulated,
      a.through);
  END LOOP;
END
$$;

BEGIN;
SELECT pg_temp.seed_fixed_asset_classes('0193a5c2-7d10-7001-8a00-000000000001', 1);
COMMIT;

BEGIN;
SELECT pg_temp.seed_fixed_asset_classes('0193a5c2-7d10-7001-8a00-000000000002', 2);
COMMIT;
