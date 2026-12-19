\ir 000_guard.sql

-- The cash-flow rubros and the default map of accounts to them, in the four demo companies (slice 18e, UC-TRE-026..031,
-- BR-TRE-017; provenance: README.md). PROVISIONAL: the rubros are V231's thirteen (`categories113`, L27005: code = its id in capitals,
-- name = its label as written, activity OP, INV or FIN), plus "Otros cobros y pagos de operación", which V231 has no word for; the
-- map is a default for the V41 groups that the accountant reviews with question a-67 (UseCase-FIN.md, "Questions for the accountant
-- (slice 18e)"). A company that is not seeded has no rubro and no map: every cash movement then falls to "Sin clasificar".
-- Left unmapped on purpose, so they show in "Sin clasificar": 113 Inventarios, 11202, 11203, 11204, 2110201, 2110203, 21103, 23.
-- The association (tenant ...0003) is left out: its own chart has no V41 groups to map (T-ASOC S1, ADR-0030); no rubro, so every cash
-- movement of it falls to "Sin clasificar" until its accountant maps them.
-- The cash (group 111) is never mapped (the database refuses it). Only adds: a rubro that has the code or the name (whatever the case), an
-- inactive rubro, or an account that already has a rubro of its own, is left as it is.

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

    INSERT INTO cash_flow_rubro (tenant_id, code, name, activity)
    SELECT t, v.code, v.name, v.activity
    FROM (VALUES
      ('NOMINA',            'Salarios y prestaciones',              'OPERACION'),
      ('ALQUILER',          'Arrendamientos',                       'OPERACION'),
      ('SERVICIOS',         'Servicios y gastos fijos',             'OPERACION'),
      ('COMBUSTIBLE',       'Combustible',                          'OPERACION'),
      ('IMPUESTOS',         'Impuestos',                            'OPERACION'),
      ('PROVEEDORES',       'Proveedores / compras',                'OPERACION'),
      ('IMPORTACIONES',     'Importaciones previstas',              'OPERACION'),
      ('INTERESES',         'Intereses de financiamiento',          'FINANCIAMIENTO'),
      ('PRESTAMO',          'Capital de préstamo',                  'FINANCIAMIENTO'),
      ('EQUIPO',            'Inversión prevista',                   'INVERSION'),
      ('COBROS',            'Cobros previstos',                     'OPERACION'),
      ('FINANCIACION',      'Financiamiento previsto',              'FINANCIAMIENTO'),
      ('OTROS',             'Otros compromisos',                    'OPERACION'),
      ('OTROS_OPERACION',   'Otros cobros y pagos de operación',    'OPERACION')
    ) AS v (code, name, activity)
    ON CONFLICT DO NOTHING;

    -- An account takes its rubro for itself and, when it groups, for every account under it that has none of its own.
    INSERT INTO account_cash_flow_rubro (tenant_id, account_id, rubro_id)
    SELECT t, a.id, r.id
    FROM (VALUES
      ('11201',     'COBROS'),
      ('21101',     'PROVEEDORES'),
      ('2110202',   'IMPUESTOS'),
      ('12',        'EQUIPO'),
      ('13',        'EQUIPO'),
      ('221',       'PRESTAMO'),
      ('613010101', 'INTERESES'),
      ('3',         'FINANCIACION'),
      ('4',         'OTROS_OPERACION'),
      ('5',         'OTROS_OPERACION'),
      ('6',         'OTROS_OPERACION')
    ) AS m (account_code, rubro_code)
    JOIN account a ON a.tenant_id = t AND a.code = m.account_code
    JOIN cash_flow_rubro r ON r.tenant_id = t AND r.code = m.rubro_code AND r.active
    ON CONFLICT DO NOTHING;
  END LOOP;
END
$$;

COMMIT;
