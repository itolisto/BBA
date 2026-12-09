\ir 000_guard.sql

-- The prototype's dimension values and default account rules, in both demo tenants (provenance: README.md). Idempotent: a
-- value is added when its code is missing, and an account's default is set only while it has none. RLS is forced, so each
-- tenant is bound before its rows are written.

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

    -- REGION_BASE35 (prototype L10177-10182).
    INSERT INTO region (tenant_id, code, name)
    SELECT t, code, name FROM (VALUES
      ('01', 'Región Metropolitana'), ('02', 'Región Sur'), ('03', 'Región Occidente'), ('04', 'Región Nororiente')
    ) AS v (code, name)
    ORDER BY code
    ON CONFLICT (tenant_id, code) DO NOTHING;

    -- BRANCH_BASE35 (L10183-10193); the prototype gives no department, so it is the one each name points to (README.md).
    INSERT INTO branch (tenant_id, region_id, region_code, code, name, department)
    SELECT t, r.id, r.code, v.code, v.name, v.department
    FROM (VALUES
      ('0101', 'ASTRA Zona 12', 'GUA'), ('0201', 'Escuintla', 'ESC'), ('0202', 'Retalhuleu (Reu)', 'RET'),
      ('0301', 'Quetzaltenango', 'QUE'), ('0302', 'Huehuetenango', 'HUE'), ('0401', 'Teculután', 'ZAC'),
      ('0402', 'Izabal', 'IZA'), ('0403', 'Cobán', 'AVE'), ('0404', 'Petén', 'PET')
    ) AS v (code, name, department)
    JOIN region r ON r.tenant_id = t AND r.code = left(v.code, 2)
    ORDER BY v.code
    ON CONFLICT (tenant_id, code) DO NOTHING;

    -- ccBase (L10210-10217).
    INSERT INTO cost_center (tenant_id, code, name, owner)
    SELECT t, code, name, owner FROM (VALUES
      ('01', 'Administración', 'Gerencia / Administración'), ('02', 'Ventas', 'Gerencia Comercial'),
      ('03', 'Operaciones', 'Operaciones'), ('04', 'Recursos Humanos', 'Administración'),
      ('05', 'Logística', 'Operaciones'), ('06', 'Tecnología', 'Administración')
    ) AS v (code, name, owner)
    ORDER BY code
    ON CONFLICT (tenant_id, code) DO NOTHING;

    -- blBase (L10218-10226) and, from slice 18b, Corporativo. No project is seeded, as in the prototype.
    INSERT INTO business_line (tenant_id, code, name, legacy_code)
    SELECT t, code, name, legacy_code FROM (VALUES
      ('01', 'Transporte', 'LN-TRANS'), ('02', 'Mensajería', 'LN-MEN'), ('03', 'Souvenirs', 'LN-SOU'),
      ('04', 'Lavandería', 'LN-LAV'), ('05', 'Abarrotes', 'LN-TIE'), ('06', 'Rentas de Equipos y Maq.', 'LN-REQM'),
      ('07', 'Rentas Vehículos', 'LN-RVEH'),
      -- Slice 18b stage 3 (user, 2026-12-09): V231's matrix has a Corporativo column for the administrative cost no line owns.
      ('08', 'Corporativo', 'LN-CORP')
    ) AS v (code, name, legacy_code)
    ORDER BY code
    ON CONFLICT (tenant_id, code) DO NOTHING;

    -- META41 (L11378-11382): a default cost centre and business line for six accounts; sales and cost of sales require both.
    UPDATE account a
    SET default_cost_center_id = cc.id, default_business_line_id = bl.id,
        require_cost_center = a.require_cost_center OR v.required, require_business_line = a.require_business_line OR v.required,
        version = a.version + 1, updated_at = now()
    FROM (VALUES
      ('111010101', '01', '05', false), ('112010102', '02', '05', false), ('112010103', '02', '05', false),
      ('113010201', '03', '05', false), ('411010101', '02', '05', true), ('511010101', '03', '05', true)
    ) AS v (account_code, cost_center_code, business_line_code, required)
    JOIN cost_center cc ON cc.tenant_id = t AND cc.code = v.cost_center_code
    JOIN business_line bl ON bl.tenant_id = t AND bl.code = v.business_line_code
    WHERE a.tenant_id = t AND a.code = v.account_code AND a.default_cost_center_id IS NULL AND a.default_business_line_id IS NULL;
  END LOOP;
END
$$;

COMMIT;
