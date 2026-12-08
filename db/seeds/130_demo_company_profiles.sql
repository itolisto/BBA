\ir 000_guard.sql

-- The company profile of each demo tenant (UC-ORG-001..004, slice 23a): synthetic legal names, NITs and addresses, never the
-- prototype's or a real company's; the legal name of the first company is the name the printed books' heading shows today
-- ("Empresa Demo, S.A.", which the browser tests read). The FEL establishments 1 and 2 of the first company and 1 of the second,
-- and their branches pointing to them: 0101 to establishment 1 and 0201 to 2 in the first company, 0101 to 1 in the second; the
-- other branches point to none (allowed, the user's decision 6 of 2026-12-07). The Asociación Solidarista gets its profile only.
-- Idempotent: a profile or an establishment already there is kept, and a branch is pointed only while it points to none
-- (its version goes up by one, as the dimensions' guard asks). RLS is forced, so each tenant is bound before its rows.

BEGIN;

CREATE TEMP TABLE seed_company (
  tenant_id uuid PRIMARY KEY, legal_name text NOT NULL, trade_name text, nit text NOT NULL, fiscal_address text NOT NULL,
  dte_email text
) ON COMMIT DROP;

INSERT INTO seed_company VALUES
  ('0193a5c2-7d10-7001-8a00-000000000001', 'Empresa Demo, S.A.', 'Empresa Demo', '10000011',
   '6a avenida 1-23 zona 12, Ciudad de Guatemala', 'dte@example.test'),
  ('0193a5c2-7d10-7001-8a00-000000000002', 'Otra Empresa Demo, S.A.', NULL, '20000022',
   '10a calle 4-56 zona 1, Ciudad de Guatemala', NULL),
  ('0193a5c2-7d10-7001-8a00-000000000003', 'Asociación Solidarista Demo', 'Solidarista Demo', '30000033',
   '3a avenida 7-89 zona 9, Ciudad de Guatemala', NULL),
  ('0193a5c2-7d10-7001-8a00-000000000004', 'Empresa de práctica', 'Práctica', '40000044',
   '1a calle 1-01 zona 1, Ciudad de Guatemala', NULL);

CREATE TEMP TABLE seed_establishment (
  tenant_id uuid NOT NULL, code integer NOT NULL, name text NOT NULL, address text NOT NULL, department text,
  branch_code text NOT NULL
) ON COMMIT DROP;

INSERT INTO seed_establishment VALUES
  ('0193a5c2-7d10-7001-8a00-000000000001', 1, 'Casa matriz Zona 12', '6a avenida 1-23 zona 12, Ciudad de Guatemala', 'GUA', '0101'),
  ('0193a5c2-7d10-7001-8a00-000000000001', 2, 'Agencia Escuintla', '4a calle 2-10 zona 1, Escuintla', 'ESC', '0201'),
  ('0193a5c2-7d10-7001-8a00-000000000002', 1, 'Oficina central', '10a calle 4-56 zona 1, Ciudad de Guatemala', 'GUA', '0101'),
  ('0193a5c2-7d10-7001-8a00-000000000004', 1, 'Tienda de práctica', '1a calle 1-01 zona 1, Ciudad de Guatemala', 'GUA', '0101');

DO $$
DECLARE
  t uuid;
BEGIN
  FOR t IN SELECT tenant_id FROM seed_company ORDER BY tenant_id
  LOOP
    PERFORM set_config('app.tenant_id', t::text, true);

    INSERT INTO company_profile (tenant_id, legal_name, trade_name, nit, fiscal_address, dte_email)
    SELECT tenant_id, legal_name, trade_name, nit, fiscal_address, dte_email FROM seed_company WHERE tenant_id = t
    ON CONFLICT (tenant_id) DO NOTHING;

    INSERT INTO fel_establishment (tenant_id, code, name, address, department)
    SELECT tenant_id, code, name, address, department FROM seed_establishment WHERE tenant_id = t
    ORDER BY code
    ON CONFLICT (tenant_id, code) DO NOTHING;

    UPDATE branch b
    SET establishment_id = e.id, version = b.version + 1, updated_at = now()
    FROM seed_establishment s
    JOIN fel_establishment e ON e.tenant_id = s.tenant_id AND e.code = s.code
    WHERE s.tenant_id = t AND b.tenant_id = t AND b.code = s.branch_code AND b.establishment_id IS NULL;
  END LOOP;
END
$$;

COMMIT;
