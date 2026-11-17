\ir 000_guard.sql

-- Two demo tenants. The second one exists so that a person with users in two companies can be seeded
-- (BR-AUTH-005) and tenant isolation can be seen by hand. Idempotent.
-- RLS is forced, so even the owner inserts a tenant only with that tenant bound.

BEGIN;
SET LOCAL app.tenant_id = '0193a5c2-7d10-7001-8a00-000000000001';
INSERT INTO tenant (id, name)
VALUES ('0193a5c2-7d10-7001-8a00-000000000001', 'Empresa Demo, S.A.')
ON CONFLICT (id) DO NOTHING;
COMMIT;

BEGIN;
SET LOCAL app.tenant_id = '0193a5c2-7d10-7001-8a00-000000000002';
INSERT INTO tenant (id, name)
VALUES ('0193a5c2-7d10-7001-8a00-000000000002', 'Otra Empresa Demo, S.A.')
ON CONFLICT (id) DO NOTHING;
COMMIT;
