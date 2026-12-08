\ir 000_guard.sql

-- The customers of the demo companies (provenance: README.md). Each company gets its consumer final first, through the
-- migration's own function, as the company's creation will (BR-CLI-007; it takes CLI number 1 of the year). The first company
-- also gets six synthetic customers in the statuses the screens show, each through real approval rounds by the three sales users
-- of 030 (BR-APR-002), so the database's guards accept them; their codes come from the company's CLI series like any other
-- (BR-NUM-002). Since slice 12d two of them are associates (BR-SAL-024: the associate discount at the till). Since track T-AR
-- (BR-CLI-013) each customer has its segment, and the two associates are the segment SOCIO: two invented persons (type PERSONA) with
-- invented employee codes, Lucía Morales Ejemplo (active, since T-AR stage 2 on credit, Q5,000 at 30 days: an associate's credit at
-- the counter, BR-SAL-004; until T-AR the company "Distribuidora El Quetzal, S.A." on the same NIT)
-- and Carlos Ruiz Ejemplo (awaiting approval; until T-AR "Farmacia La Salud"). The roster of the company's real associates is never
-- seeded: it comes only through the client's own load (T-AR's roster batch). The others: two INSTITUCIONAL (the hotel, the foundation) and
-- the builder awaiting validation INSTITUCIONAL too; Comercial San Andrés (blocked) and, since T-AR, Panadería La Espiga (active,
-- cash) are ANTERIOR, as the migration leaves the customers from before (the owner alone may write it, customer_segment_guard), so
-- the "Pendiente de clasificar" tile and T-AR's clean-up have rows; and since T-AR one EMPLEADO, Jorge Castillo Ejemplo
-- (active, cash), identified by an invented CUI (BR-CLI-002 as revised), so a sale's DTE receiver can be a CUI. Since T-AR stage 4
-- the hotel has two institutional contracts (BR-CLI-016), and Ferretería El Clavo Ejemplo (active, cash, ANTERIOR) is kept for the
-- clean-up's e2e test alone (TC-CLI-014-01, which puts it back): no other spec and no demo script uses it. Idempotent: a
-- customer whose NIT exists is left as it is, and no number is taken for it.

BEGIN;

DO $$
DECLARE
  t uuid;
BEGIN
  FOR t IN SELECT id FROM (VALUES
    ('0193a5c2-7d10-7001-8a00-000000000001'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000002'::uuid),
    ('0193a5c2-7d10-7001-8a00-000000000004'::uuid)) AS demo (id) ORDER BY id
  LOOP
    PERFORM set_config('app.tenant_id', t::text, true);
    PERFORM customer_final_consumer_create(t);
  END LOOP;
END
$$;

DO $$
DECLARE
  t constant uuid := '0193a5c2-7d10-7001-8a00-000000000001';
  assistant uuid;
  reviewer uuid;
  manager uuid;
  s record;
  cid uuid;
  rid uuid;
  num bigint;
  yr int := extract(year FROM (now() AT TIME ZONE 'America/Guatemala'))::int;
BEGIN
  PERFORM set_config('app.tenant_id', t::text, true);
  SELECT u.id INTO assistant FROM app_user u WHERE u.tenant_id = t AND u.email = 'ventas@example.test';
  SELECT u.id INTO reviewer FROM app_user u WHERE u.tenant_id = t AND u.email = 'revisorventas@example.test';
  SELECT u.id INTO manager FROM app_user u WHERE u.tenant_id = t AND u.email = 'comercial@example.test';
  IF assistant IS NULL OR reviewer IS NULL OR manager IS NULL THEN
    RAISE EXCEPTION 'seed 110: run 030_demo_users.sql first';
  END IF;

  FOR s IN SELECT * FROM (VALUES
    -- nit, legal name, trade name, type, credit limit (cents, 0 for cash), credit days, exemption document, final status, order,
    -- segment, employee code (invented); a NIT, or a CUI of 13 digits for a person (invented, its department code 99 no real CUI has)
    ('56781234', 'Corporación Hotelera del Lago, S.A.', 'Hotel del Lago', 'EMPRESA', 5000000, 30, NULL, 'ACTIVO', 1,
      'INSTITUCIONAL', NULL),
    ('4455667K', 'Lucía Morales Ejemplo', NULL, 'PERSONA', 500000, 30, NULL, 'ACTIVO', 2, 'SOCIO', 'DEMO-0001'),
    ('77889900', 'Fundación Educativa Maya', NULL, 'FUNDACION', 1500000, 45, 'SAT-EX-2026-0158', 'ACTIVO', 3, 'INSTITUCIONAL', NULL),
    ('31415926', 'Constructora Altiplano, S.A.', 'Altiplano', 'EMPRESA', 10000000, 60, NULL, 'PENDIENTE_VALIDACION', 4,
      'INSTITUCIONAL', NULL),
    ('27182818', 'Carlos Ruiz Ejemplo', NULL, 'PERSONA', 0, 0, NULL, 'PENDIENTE_APROBACION', 5, 'SOCIO', 'DEMO-0002'),
    ('16180339', 'Comercial San Andrés', NULL, 'OTRO', 2500000, 30, NULL, 'BLOQUEADO', 6, 'ANTERIOR', NULL),
    ('14142135', 'Panadería La Espiga', 'La Espiga', 'EMPRESA', 0, 0, NULL, 'ACTIVO', 7, 'ANTERIOR', NULL),
    ('0123456789999', 'Jorge Castillo Ejemplo', NULL, 'PERSONA', 0, 0, NULL, 'ACTIVO', 8, 'EMPLEADO', NULL),
    ('11235813', 'Ferretería El Clavo Ejemplo', 'El Clavo', 'EMPRESA', 0, 0, NULL, 'ACTIVO', 9, 'ANTERIOR', NULL)
  ) AS v (nit, legal_name, trade_name, customer_type, credit_limit, credit_days, exemption_document, final_status, ord, segment,
    employee_code)
  ORDER BY ord
  LOOP
    CONTINUE WHEN EXISTS (SELECT 1 FROM customer WHERE tenant_id = t AND nit = s.nit);

    cid := uuidv7();
    rid := uuidv7();
    INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at)
    VALUES (rid, t, 'CUSTOMER', cid, 1, now() - interval '10 days');
    INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at)
    VALUES (t, rid, 'SUBMIT', assistant, now() - interval '10 days');

    INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES (t, 'CLI', yr, 1)
    ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1
    RETURNING last_value INTO num;

    INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, trade_name, nit, id_kind, customer_type,
      contact_name, email, phone, address, fiscal_verified, credit_enabled, credit_limit, credit_days, vat_exempt, exemption_document,
      exemption_valid_until, segment, employee_code, created_by, updated_by)
    VALUES (cid, t, format('CLI-%s-%s', yr, lpad(num::text, 6, '0')), 'PENDIENTE_VALIDACION', rid, s.legal_name, s.trade_name,
      s.nit, CASE WHEN length(s.nit) = 13 THEN 'CUI' ELSE 'NIT' END, s.customer_type, 'Contacto ' || coalesce(s.trade_name, s.legal_name),
      'compras' || s.ord || '@cliente.example.test',
      '2300-000' || s.ord, 'Zona ' || s.ord || ', Ciudad de Guatemala', s.final_status <> 'PENDIENTE_VALIDACION',
      s.credit_limit > 0, s.credit_limit, s.credit_days, s.exemption_document IS NOT NULL, s.exemption_document,
      CASE WHEN s.exemption_document IS NOT NULL THEN make_date(yr + 1, 12, 31) END, s.segment, s.employee_code, assistant,
      assistant);

    CONTINUE WHEN s.final_status = 'PENDIENTE_VALIDACION';
    INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at)
    VALUES (t, rid, 'VALIDATE', reviewer, now() - interval '9 days');
    UPDATE customer SET status = 'PENDIENTE_APROBACION', updated_by = reviewer, version = version + 1 WHERE tenant_id = t AND id = cid;

    CONTINUE WHEN s.final_status = 'PENDIENTE_APROBACION';
    INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at)
    VALUES (t, rid, 'APPROVE', manager, now() - interval '8 days');
    UPDATE customer SET status = 'ACTIVO', updated_by = manager, version = version + 1 WHERE tenant_id = t AND id = cid;

    CONTINUE WHEN s.final_status = 'ACTIVO';
    UPDATE customer SET status = 'BLOQUEADO', stop_reason = 'Cheques rechazados en revisión.',
      stopped_at = now() - interval '2 days', stopped_by = manager, updated_by = manager, version = version + 1
    WHERE tenant_id = t AND id = cid;
  END LOOP;

  -- T-AR stage 4 (BR-CLI-016): the hotel's two institutional contracts (invented), on the demo's business lines 07 and 06. Only
  -- while the hotel is INSTITUCIONAL: on a database seeded before T-AR it kept the segment ANTERIOR the migration gave it, and the
  -- contract's guard would refuse the insert (and with it this whole seed).
  INSERT INTO customer_contract (id, tenant_id, customer_id, reference, business_line_id, unit, valid_from, valid_to, created_by,
    updated_by)
  SELECT uuidv7(), t, c.id, v.reference, bl.id, v.unit, make_date(yr, 1, 1), make_date(yr, 12, 31), assistant, assistant
  FROM (VALUES ('CT-HOTEL-01', '07', 'Vehículo P-123ABC'), ('CT-HOTEL-02', '06', 'Generador eléctrico G-02')) AS v (reference, line, unit)
  JOIN customer c ON c.tenant_id = t AND c.nit = '56781234' AND c.segment = 'INSTITUCIONAL'
  JOIN business_line bl ON bl.tenant_id = t AND bl.code = v.line
  ORDER BY v.reference
  ON CONFLICT (tenant_id, customer_id, lower(reference)) DO NOTHING;
END
$$;

COMMIT;
