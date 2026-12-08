\ir 000_guard.sql

-- The demo item catalogue (UC-INV-012..014, BR-INV-014; provenance: README.md). The classes and families follow the prototype's
-- constant `groups` (V136 L13371) in both companies, codes ours (1 to 6 letters). The classes name the prototype's accounts and
-- business lines (AB: inventory 113010201, cost 511010101, sales 411010101, line 05; SO: inventory 113010101, cost 511010201, line
-- 03; RE: inventory 113020101; IN: inventory 113020401; SV: none). **Provisional**: which accounts each class takes is the
-- accountant's question a-42, still open (review 4i); these are the manual's values (user rule of 2026-12-01: what waits for the
-- accountant is built with the manual's values and marked so). Naming them closes 113010101, 113020101, 113020401 and their groups
-- (same parent) to bank movements and expense lines (BR-INV-015). One family, SO/PRO "Promocionales", is inactive, so the screen
-- shows that state.
-- Since T-PRICE stage 4 the Souvenirs class names a sales account per branch (R-21 b, provisional; V231 L21486).
--
-- Idempotent and additive: a node whose path exists is left as it is, a class gets an account or a business line only while that
-- column is empty, and a demo product gets its class only while it has none.
-- The database sets each node's level and path from its parent (`item_class_insert_guard`).

CREATE FUNCTION pg_temp.seed_item_catalogue(t uuid, which int) RETURNS void
LANGUAGE plpgsql
AS $$
DECLARE
  n record;
  parent uuid;
  created uuid;
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  IF NOT EXISTS (SELECT 1 FROM product WHERE tenant_id = t) THEN
    RAISE EXCEPTION 'seed 120: run 090_demo_inventory.sql first';
  END IF;

  -- parent code (NULL for a class), code, name, active; classes first, so a family finds its parent.
  FOR n IN SELECT * FROM (VALUES
    (1, NULL, 'AB', 'Abarrotes', true),
    (2, NULL, 'SO', 'Souvenirs', true),
    (3, NULL, 'RE', 'Repuestos y llantas', true),
    (4, NULL, 'IN', 'Insumos y otros', true),
    (5, NULL, 'SV', 'Servicios', true),
    (10, 'AB', 'BEB', 'Bebidas', true),
    (11, 'AB', 'SNK', 'Golosinas y snacks', true),
    (12, 'AB', 'PAN', 'Panadería', true),
    (13, 'AB', 'ALI', 'Alimentos y carnes', true),
    (14, 'AB', 'DES', 'Despensa', true),
    (15, 'AB', 'LIM', 'Limpieza y cuidado personal', true),
    (16, 'AB', 'OTR', 'Otros', true),
    (20, 'SO', 'GOR', 'Gorras', true),
    (21, 'SO', 'ROP', 'Ropa', true),
    (22, 'SO', 'ACC', 'Accesorios', true),
    (23, 'SO', 'PRO', 'Promocionales', false),
    (24, 'SO', 'OTR', 'Otros', true),
    (30, 'RE', 'REP', 'Repuestos', true),
    (31, 'RE', 'LLA', 'Llantas', true),
    (32, 'RE', 'OTR', 'Otros', true),
    (40, 'IN', 'LAV', 'Lavandería', true),
    (41, 'IN', 'OFI', 'Oficina', true),
    (42, 'IN', 'OTR', 'Otros', true),
    (50, 'SV', 'TRA', 'Transporte', true),
    (51, 'SV', 'MEN', 'Mensajería', true),
    (52, 'SV', 'LAV', 'Lavandería', true),
    (53, 'SV', 'ARR', 'Arrendamientos', true),
    (54, 'SV', 'MAN', 'Mantenimiento', true),
    (55, 'SV', 'OTR', 'Otros servicios', true)
  ) AS v (ord, parent_code, code, name, active) ORDER BY v.ord
  LOOP
    CONTINUE WHEN EXISTS (
      SELECT 1 FROM item_class WHERE tenant_id = t AND path = coalesce(n.parent_code || '/', '') || n.code
    );
    parent := NULL;
    IF n.parent_code IS NOT NULL THEN
      SELECT id INTO parent FROM item_class WHERE tenant_id = t AND path = n.parent_code;
    END IF;
    -- A node starts active (BR-INV-014); one seeded inactive is taken out of use right after, only when this run created it.
    INSERT INTO item_class (tenant_id, code, name, parent_id) VALUES (t, n.code, n.name, parent) RETURNING id INTO created;
    IF NOT n.active THEN
      UPDATE item_class SET active = false, version = version + 1 WHERE id = created;
    END IF;
  END LOOP;

  -- The classes' accounts and business lines (provisional, a-42), each only where the node names none; one statement per column, so
  -- each update raises the node's version by one, as its guard requires.
  UPDATE item_class c SET inventory_account_id = a.id, version = c.version + 1
  FROM (VALUES ('AB', '113010201'), ('SO', '113010101'), ('RE', '113020101'), ('IN', '113020401')) AS v (path, code)
  JOIN account a ON a.tenant_id = t AND a.code = v.code
  WHERE c.tenant_id = t AND c.path = v.path AND c.inventory_account_id IS NULL;
  UPDATE item_class c SET cost_account_id = a.id, version = c.version + 1
  FROM (VALUES ('AB', '511010101'), ('SO', '511010201')) AS v (path, code)
  JOIN account a ON a.tenant_id = t AND a.code = v.code
  WHERE c.tenant_id = t AND c.path = v.path AND c.cost_account_id IS NULL;
  UPDATE item_class c SET sales_account_id = a.id, version = c.version + 1
  FROM (VALUES ('AB', '411010101')) AS v (path, code)
  JOIN account a ON a.tenant_id = t AND a.code = v.code
  WHERE c.tenant_id = t AND c.path = v.path AND c.sales_account_id IS NULL;
  UPDATE item_class c SET business_line_id = b.id, version = c.version + 1
  FROM (VALUES ('AB', '05'), ('SO', '03')) AS v (path, code)
  JOIN business_line b ON b.tenant_id = t AND b.code = v.code
  WHERE c.tenant_id = t AND c.path = v.path AND c.business_line_id IS NULL;

  -- T-PRICE stage 4 (R-21 b, provisional until the accountant answers): the Souvenirs class's sales account per branch, as V231's
  -- `ventasSouvenirPorSede` (L21486); 411010202 "Ventas Souv. Terminal" names no branch. Companies 1 and 4 only; a branch
  -- the class names already is kept.
  IF which IN (1, 4) THEN
    INSERT INTO item_class_branch_account (tenant_id, node_id, branch_id, sales_account_id)
    SELECT t, c.id, br.id, a.id
    FROM (VALUES ('0101', '411010201'), ('0201', '411010206'), ('0202', '411010207'), ('0301', '411010203'),
                 ('0302', '411010208'), ('0401', '411010204'), ('0402', '411010205'), ('0403', '411010209'),
                 ('0404', '411010210')) AS v (branch, code)
    JOIN item_class c ON c.tenant_id = t AND c.path = 'SO'
    JOIN branch br ON br.tenant_id = t AND br.code = v.branch
    JOIN account a ON a.tenant_id = t AND a.code = v.code
    ORDER BY v.branch
    ON CONFLICT (tenant_id, node_id, branch_id) DO NOTHING;
    -- The class, every branch and every account found: one missing from the company would otherwise be skipped silently.
    IF NOT EXISTS (SELECT 1 FROM item_class c WHERE c.tenant_id = t AND c.path = 'SO') THEN
      RAISE EXCEPTION 'seed 120: company % lacks the Souvenirs class (SO)', which;
    END IF;
    IF (SELECT count(*) FROM (VALUES ('0101', '411010201'), ('0201', '411010206'), ('0202', '411010207'),
          ('0301', '411010203'), ('0302', '411010208'), ('0401', '411010204'), ('0402', '411010205'), ('0403', '411010209'),
          ('0404', '411010210')) AS v (branch, code)
        JOIN branch br ON br.tenant_id = t AND br.code = v.branch
        JOIN account a ON a.tenant_id = t AND a.code = v.code) <> 9 THEN
      RAISE EXCEPTION 'seed 120: company % lacks a branch or an account of the Souvenirs branch sales accounts', which;
    END IF;
  END IF;

  -- The demo products on their families; a product that already has a class keeps it.
  UPDATE product p SET class_id = c.id, version = p.version + 1
  FROM (VALUES
    (1, 'AB-001', 'AB/BEB'), (1, 'AB-002', 'AB/SNK'), (1, 'AB-003', 'AB/DES'), (1, 'AB-004', 'AB/DES'), (1, 'AB-005', 'AB/DES'),
    (1, 'AB-009', 'AB/ALI'), (1, 'AB-010', 'AB/ALI'), (1, 'SV-001', 'SV/TRA'),
    (2, 'E2E-001', 'AB/BEB'), (2, 'E2E-002', 'AB/DES'), (2, 'E2E-003', 'SV/MAN')
  ) AS v (company, code, path)
  JOIN item_class c ON c.tenant_id = t AND c.path = v.path
  WHERE v.company = CASE WHEN which = 4 THEN 1 ELSE which END AND p.tenant_id = t AND p.code = v.code AND p.class_id IS NULL;
END
$$;

BEGIN;
SELECT pg_temp.seed_item_catalogue('0193a5c2-7d10-7001-8a00-000000000001', 1);
COMMIT;

BEGIN;
SELECT pg_temp.seed_item_catalogue('0193a5c2-7d10-7001-8a00-000000000002', 2);
COMMIT;

-- The practice company (T-PRICE, N-4 b): the same tree, its products on the first company's families.
BEGIN;
SELECT pg_temp.seed_item_catalogue('0193a5c2-7d10-7001-8a00-000000000004', 4);
COMMIT;
