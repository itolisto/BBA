\ir 000_guard.sql

-- Demo people and their users (ADR-0011): synthetic names, addresses under example.test, and one generated
-- password for all of them. Nothing here comes from the prototype's demo users or passwords.
-- The password is in README.md of this directory. It opens only a database that carries bba.allow_seeds = on,
-- which is a local one. The hash is Argon2id, made with the backend's own encoder.
-- Idempotent.

\set demo_password_hash '$argon2id$v=19$m=19456,t=2,p=1$ygSt5XNDtOXLSUNh8r+BZA$WMLgBJJZ7o7894phdkrRhez7AXnmmy7qa8i8JhyxHqU'

BEGIN;

-- A person is one row for the whole platform (BR-AUTH-001); the table is outside tenant RLS.
INSERT INTO auth_identity (email, password_hash)
SELECT email, :'demo_password_hash'
FROM (VALUES
  ('admin@example.test'),
  ('contador@example.test'),
  ('auditor@example.test'),
  ('sinperfil@example.test'),
  ('inactivo@example.test'),
  ('admin2@example.test'),
  ('externo@example.test'),
  ('compras@example.test'),
  ('revisor@example.test'),
  ('logistica@example.test'),
  ('compras2@example.test'),
  ('revisor2@example.test'),
  ('logistica2@example.test'),
  ('tesoreria@example.test'),
  ('finanzas@example.test'),
  ('ventas@example.test'),
  ('revisorventas@example.test'),
  ('comercial@example.test'),
  ('ventas2@example.test'),
  ('revisorventas2@example.test'),
  ('comercial2@example.test'),
  ('cajero@example.test'),
  ('cajero2@example.test'),
  ('admin3@example.test'),
  ('operaciones3@example.test'),
  ('analista3@example.test'),
  ('gerencia3@example.test'),
  ('junta3@example.test'),
  ('presidencia3@example.test'),
  ('vicepresidencia3@example.test'),
  ('tesoreriajd3@example.test'),
  ('tesoreria3@example.test'),
  ('contador3@example.test'),
  ('auditor3@example.test'),
  ('direccion@example.test'),
  ('cajero4@example.test'),
  ('supervisor4@example.test'),
  ('precios4@example.test'),
  ('supervisor@example.test'),
  ('rrhh@example.test'),
  ('operaciones@example.test')) AS person (email)
ON CONFLICT (email) DO NOTHING;

-- The users: a person inside one company, with a profile there (BR-AUTH-005).
--   externo@example.test is a user of both companies, with a different profile in each: sign-in asks which.
--   sinperfil@example.test has no profile, so no permissions (BR-APR-006).
--   compras, revisor and logistica (and their twins in the second company) are the three people a supplier's approval
--   needs (BR-APR-002, UC-SUP).
--   ventas, revisorventas and comercial (and their twins in the second company) are the three people a customer's approval
--   needs (BR-APR-002, UC-CLI).
--   tesoreria and finanzas record and void the bank movements (UC-TRE-007, UC-TRE-008: the treasurer records, the finance
--   manager voids).
--   cajero and cajero2 (one per company, increment 7d) sell and collect cash at the counter through their own cash sessions
--   (UC-POS, profile CAJERO).
--   inactivo@example.test is inactive: sign-in refuses it like a wrong password (BR-AUTH-004).
--   direccion@example.test is ADMIN in the first company and in the Asociación Solidarista (V338's `bba` moving between ASTRA and the
--   Asociación, T-UI U2, UC-AUTH-020): the person who shows "Cambiar empresa"; sign-in asks which company, then the switch asks the password again.
--   admin3, contador3 and auditor3 are the Asociación Solidarista's (slice 23a): its own people, so no demo user of the
--   first two companies is asked to choose a company at sign-in.
--   operaciones3, analista3, gerencia3, junta3, presidencia3, vicepresidencia3, tesoreriajd3 and tesoreria3 are the association's
--   member-services people (T-ASOC S1, S4, ADR-0030; profiles in 025_demo_asoc_profiles.sql): presidencia3 and tesoreriajd3 are the two
--   different people whose signatures a release takes (admin3 signs once and is refused the second). A credit takes three distinct people
--   (BR-ASO-017): operaciones3 quotes, analista3 analyses (both ASO_OPERACIONES), gerencia3 approves up to the limit and junta3 above it.
--   cajero4, supervisor4 and precios4 are the practice company's (T-PRICE, N-4 b): the cashier sells at the counter, the
--   supervisor co-signs a price off the list (SUPERVISOR_TIENDA since slice 15b, D8; COM_GER before), the price manager sets
--   prices (FIN_GER, `sale_price.update`).
--   supervisor is the first company's store supervisor (slice 15b, D8, SUPERVISOR_TIENDA): co-signs a price or a discount at the
--   seller's screen and, as a second person, reviews a cashier's close (UC-POS-007).
--   rrhh and operaciones are the first company's human resources (RRHH) and jefatura de operaciones (OPE_JEF), slice 20a: human
--   resources keep the labour files and prepare the runs, the jefatura validates the period's novedades (BR-PRL-023, BR-PRL-030).
CREATE TEMP TABLE seed_user (
  tenant_id uuid NOT NULL, email text NOT NULL, name text NOT NULL, profile_code text, active boolean NOT NULL
) ON COMMIT DROP;
INSERT INTO seed_user (tenant_id, email, name, profile_code, active) VALUES
  ('0193a5c2-7d10-7001-8a00-000000000001', 'admin@example.test',     'Administradora Demo', 'ADMIN',    true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'contador@example.test',  'Usuario Contador',    'CONTADOR', true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'auditor@example.test',   'Usuario Auditor',     'AUDITOR',  true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'sinperfil@example.test', 'Usuario Sin Perfil',  NULL,       true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'inactivo@example.test',  'Usuario Inactivo',    'CONTADOR', false),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'externo@example.test',   'Contadora Externa',   'AUDITOR',  true),
  ('0193a5c2-7d10-7001-8a00-000000000002', 'admin2@example.test',    'Administrador Otra',  'ADMIN',    true),
  ('0193a5c2-7d10-7001-8a00-000000000002', 'externo@example.test',   'Contadora Externa',   'ADMIN',    true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'compras@example.test',   'Compras Demo',        'COMPRAS_AUX', true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'revisor@example.test',   'Revisor Demo',        'COMPRAS_REV', true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'logistica@example.test', 'Logística Demo',      'LOG_GER',  true),
  ('0193a5c2-7d10-7001-8a00-000000000002', 'compras2@example.test',  'Compras Otra',        'COMPRAS_AUX', true),
  ('0193a5c2-7d10-7001-8a00-000000000002', 'revisor2@example.test',  'Revisor Otra',        'COMPRAS_REV', true),
  ('0193a5c2-7d10-7001-8a00-000000000002', 'logistica2@example.test', 'Logística Otra',     'LOG_GER',  true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'tesoreria@example.test', 'Tesorería Demo',      'TESORERIA', true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'finanzas@example.test',  'Finanzas Demo',       'FIN_GER',  true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'ventas@example.test',    'Ventas Demo',         'VENTAS_AUX', true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'revisorventas@example.test', 'Revisor Ventas Demo', 'VENTAS_REV', true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'comercial@example.test', 'Comercial Demo',      'COM_GER',  true),
  ('0193a5c2-7d10-7001-8a00-000000000002', 'ventas2@example.test',   'Ventas Otra',         'VENTAS_AUX', true),
  ('0193a5c2-7d10-7001-8a00-000000000002', 'revisorventas2@example.test', 'Revisor Ventas Otra', 'VENTAS_REV', true),
  ('0193a5c2-7d10-7001-8a00-000000000002', 'comercial2@example.test', 'Comercial Otra',     'COM_GER',  true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'cajero@example.test',    'Cajera Demo',         'CAJERO',   true),
  ('0193a5c2-7d10-7001-8a00-000000000002', 'cajero2@example.test',   'Cajero Otra',         'CAJERO',   true),
  ('0193a5c2-7d10-7001-8a00-000000000003', 'admin3@example.test',    'Administradora Asociación', 'ADMIN', true),
  ('0193a5c2-7d10-7001-8a00-000000000003', 'contador3@example.test', 'Contador Asociación', 'CONTADOR', true),
  ('0193a5c2-7d10-7001-8a00-000000000003', 'auditor3@example.test',  'Auditora Asociación', 'AUDITOR',  true),
  ('0193a5c2-7d10-7001-8a00-000000000003', 'operaciones3@example.test', 'Operaciones Asociación', 'ASO_OPERACIONES', true),
  ('0193a5c2-7d10-7001-8a00-000000000003', 'analista3@example.test', 'Analista de Crédito Asociación', 'ASO_OPERACIONES', true),
  ('0193a5c2-7d10-7001-8a00-000000000003', 'gerencia3@example.test', 'Gerencia Asociación', 'ASO_GERENCIA', true),
  ('0193a5c2-7d10-7001-8a00-000000000003', 'junta3@example.test', 'Junta Directiva Asociación', 'ASO_JUNTA', true),
  ('0193a5c2-7d10-7001-8a00-000000000003', 'presidencia3@example.test', 'Presidencia Asociación', 'ASO_PRESIDENCIA', true),
  ('0193a5c2-7d10-7001-8a00-000000000003', 'vicepresidencia3@example.test', 'Vicepresidencia Asociación', 'ASO_VICEPRESIDENCIA', true),
  ('0193a5c2-7d10-7001-8a00-000000000003', 'tesoreriajd3@example.test', 'Tesorería de Junta Asociación', 'ASO_TESORERIA_JD', true),
  ('0193a5c2-7d10-7001-8a00-000000000003', 'tesoreria3@example.test', 'Tesorería Asociación', 'TESORERIA', true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'direccion@example.test', 'Dirección Demo',      'ADMIN',    true),
  ('0193a5c2-7d10-7001-8a00-000000000003', 'direccion@example.test', 'Dirección Demo',      'ADMIN',    true),
  ('0193a5c2-7d10-7001-8a00-000000000004', 'cajero4@example.test',   'Cajera Práctica',     'CAJERO',   true),
  ('0193a5c2-7d10-7001-8a00-000000000004', 'supervisor4@example.test', 'Supervisor Práctica', 'SUPERVISOR_TIENDA', true),
  ('0193a5c2-7d10-7001-8a00-000000000004', 'precios4@example.test',  'Precios Práctica',    'FIN_GER',  true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'supervisor@example.test', 'Supervisora de Tienda Demo', 'SUPERVISOR_TIENDA', true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'rrhh@example.test',      'Recursos Humanos Demo', 'RRHH',  true),
  ('0193a5c2-7d10-7001-8a00-000000000001', 'operaciones@example.test', 'Jefatura Operaciones Demo', 'OPE_JEF', true);

-- RLS is forced, so each tenant's users are written with that tenant bound. The trigger on app_user fills
-- the platform-level list of who is a user where.
DO $$
DECLARE
  t uuid;
BEGIN
  FOR t IN SELECT DISTINCT tenant_id FROM seed_user ORDER BY tenant_id
  LOOP
    PERFORM set_config('app.tenant_id', t::text, true);

    -- The demo users have accepted: they sign in from the start (UC-AUTH-010 is how a real user gets there).
    INSERT INTO app_user (tenant_id, identity_id, name, email, profile_id, active, invited_at, accepted_at)
    SELECT t, i.id, s.name, s.email, p.id, s.active, now(), now()
    FROM seed_user s
    JOIN auth_identity i ON i.email = s.email
    LEFT JOIN profile p ON p.tenant_id = t AND p.code = s.profile_code
    WHERE s.tenant_id = t
    ON CONFLICT (tenant_id, identity_id) DO NOTHING;
  END LOOP;
END
$$;

COMMIT;
