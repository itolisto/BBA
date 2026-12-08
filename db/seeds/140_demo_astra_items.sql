\ir 000_guard.sql

-- The client's item master in the first demo company (slice 12g; V231 round 6, N-2, accepted by the user 2026-12-08; provenance:
-- README.md). The rows are those `scripts/catalogue-seed.py` writes to data/astra_items.csv from the frozen prototype V231: the
-- 2,574 goods whose load status is not blocked, with their code, barcode, name, unit and review note, on the families and
-- subfamilies of data/astra_item_nodes.csv (codes proposed by Claude, a family named as one of 120's keeping 120's code). No price,
-- cost or stock comes from the file: each good is for purchase, not for sale, with its tier from 0 at 0 ("Sin precio",
-- BR-INV-024) as UC-INV-036 creates it (the owner's seed writes no creation history row, BR-INV-025's exemption). The second
-- company, where the e2e specs change data, gets nothing.
--
-- Idempotent and additive: a node whose path exists is reused, and the seed stops if it now carries another name (a node renamed
-- in the first company stops a second run, as the import refuses it); a product whose code or barcode exists is skipped (ON
-- CONFLICT DO NOTHING, counted in the notice). Nothing is created under an inactive node: the 7 rows of SO/PRO "Promocionales", which 120
-- seeds inactive, are left out and counted in a notice. Run from this directory: \copy reads the file relative to where psql was
-- started (the compose seed service starts it here).

BEGIN;

CREATE TEMP TABLE seed_astra_item (
  codigo text PRIMARY KEY, codigo_barras text, nombre text NOT NULL, unidad text, tipo text NOT NULL, estado_carga text,
  nota_revision text, clase text NOT NULL, familia_codigo text NOT NULL, familia text NOT NULL, subfamilia_codigo text NOT NULL,
  subfamilia text NOT NULL
) ON COMMIT DROP;

\copy seed_astra_item FROM 'data/astra_items.csv' WITH (FORMAT csv, HEADER true)

DO $$
DECLARE
  t uuid := '0193a5c2-7d10-7001-8a00-000000000001';
  families int;
  subfamilies int;
  products int;
  held int;
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  IF EXISTS (
    SELECT 1 FROM (SELECT DISTINCT clase FROM seed_astra_item) c
    WHERE NOT EXISTS (SELECT 1 FROM item_class n WHERE n.tenant_id = t AND n.path = c.clase)
  ) THEN
    RAISE EXCEPTION 'seed 140: a class of the file is missing; run 120_demo_item_catalogue.sql first';
  END IF;

  -- A node the file names that exists under another name is the import's refusal (INV_IMPORT_NODE_NAME_MISMATCH, BR-INV-033):
  -- the seed stops rather than put the items on a node that means something else.
  SELECT count(*) INTO held
  FROM (
    SELECT DISTINCT s.clase || '/' || s.familia_codigo AS path, s.familia AS name FROM seed_astra_item s
    UNION
    SELECT DISTINCT s.clase || '/' || s.familia_codigo || '/' || s.subfamilia_codigo, s.subfamilia FROM seed_astra_item s
  ) wanted
  JOIN item_class n ON n.tenant_id = t AND n.path = wanted.path AND n.name <> wanted.name;
  IF held > 0 THEN
    RAISE EXCEPTION 'seed 140: % nodes of data/astra_item_nodes.csv exist under another name', held;
  END IF;

  -- The families missing under an active class (the database sets each node's level and path from its parent).
  INSERT INTO item_class (tenant_id, code, name, parent_id)
  SELECT t, w.code, w.name, w.parent_id
  FROM (
    SELECT DISTINCT s.clase || '/' || s.familia_codigo AS path, s.familia_codigo AS code, s.familia AS name, c.id AS parent_id
    FROM seed_astra_item s
    JOIN item_class c ON c.tenant_id = t AND c.path = s.clase AND c.active
    WHERE NOT EXISTS (SELECT 1 FROM item_class f WHERE f.tenant_id = t AND f.path = s.clase || '/' || s.familia_codigo)
  ) w
  ORDER BY w.path;
  GET DIAGNOSTICS families = ROW_COUNT;

  -- The subfamilies missing under an active family.
  INSERT INTO item_class (tenant_id, code, name, parent_id)
  SELECT t, w.code, w.name, w.parent_id
  FROM (
    SELECT DISTINCT s.clase || '/' || s.familia_codigo || '/' || s.subfamilia_codigo AS path, s.subfamilia_codigo AS code,
      s.subfamilia AS name, f.id AS parent_id
    FROM seed_astra_item s
    JOIN item_class f ON f.tenant_id = t AND f.path = s.clase || '/' || s.familia_codigo AND f.active
    WHERE NOT EXISTS (
      SELECT 1 FROM item_class n WHERE n.tenant_id = t AND n.path = s.clase || '/' || s.familia_codigo || '/' || s.subfamilia_codigo
    )
  ) w
  ORDER BY w.path;
  GET DIAGNOSTICS subfamilies = ROW_COUNT;

  -- The goods on their active subfamilies, each with its tier from 0 at 0; a code or barcode already there is skipped.
  WITH created AS (
    INSERT INTO product (tenant_id, code, name, barcode, kind, unit, minimum, class_id, review_note, purchasable, sellable, consumable,
      purchase_presentation, units_per_presentation)
    SELECT t, s.codigo, s.nombre, NULLIF(s.codigo_barras, ''), 'PRODUCTO', coalesce(NULLIF(s.unidad, ''), 'unidad'), 0, n.id,
      NULLIF(s.nota_revision, ''), true, false, false, 'UNIDAD', 1
    FROM seed_astra_item s
    JOIN item_class n ON n.tenant_id = t AND n.path = s.clase || '/' || s.familia_codigo || '/' || s.subfamilia_codigo AND n.active
    ORDER BY s.codigo
    ON CONFLICT DO NOTHING
    RETURNING id
  )
  INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price)
  SELECT t, created.id, 0, 0 FROM created;
  GET DIAGNOSTICS products = ROW_COUNT;

  SELECT count(*) INTO held
  FROM seed_astra_item s
  WHERE NOT EXISTS (
    SELECT 1 FROM item_class n
    WHERE n.tenant_id = t AND n.path = s.clase || '/' || s.familia_codigo || '/' || s.subfamilia_codigo AND n.active
  );
  RAISE NOTICE 'seed 140: % families, % subfamilies and % products created; % rows under an inactive node left out; % skipped as existing',
    families, subfamilies, products, held, (SELECT count(*) FROM seed_astra_item) - held - products;
END
$$;

COMMIT;
