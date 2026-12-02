\ir 000_guard.sql

-- The demo item catalogue (UC-INV-012..014, BR-INV-014; provenance: README.md). The classes and families follow the prototype's
-- constant `groups` (V136 L13371) in both companies, codes ours (1 to 6 letters). No node names an account or a business line
-- yet: which accounts each class takes is the accountant's question a-42, still open (review 4i), so every effective account is
-- the system role's. One family, SO/PRO "Promocionales", is inactive, so the screen shows that state.
--
-- Idempotent and additive: a node whose path exists is left as it is, and a demo product gets its class only while it has none.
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

  -- The demo products on their families; a product that already has a class keeps it.
  UPDATE product p SET class_id = c.id, version = p.version + 1
  FROM (VALUES
    (1, 'AB-001', 'AB/BEB'), (1, 'AB-002', 'AB/SNK'), (1, 'AB-003', 'AB/DES'), (1, 'AB-004', 'AB/DES'), (1, 'AB-005', 'AB/DES'),
    (1, 'AB-009', 'AB/ALI'), (1, 'AB-010', 'AB/ALI'), (1, 'SV-001', 'SV/TRA'),
    (2, 'E2E-001', 'AB/BEB'), (2, 'E2E-002', 'AB/DES'), (2, 'E2E-003', 'SV/MAN')
  ) AS v (company, code, path)
  JOIN item_class c ON c.tenant_id = t AND c.path = v.path
  WHERE v.company = which AND p.tenant_id = t AND p.code = v.code AND p.class_id IS NULL;
END
$$;

BEGIN;
SELECT pg_temp.seed_item_catalogue('0193a5c2-7d10-7001-8a00-000000000001', 1);
COMMIT;

BEGIN;
SELECT pg_temp.seed_item_catalogue('0193a5c2-7d10-7001-8a00-000000000002', 2);
COMMIT;
