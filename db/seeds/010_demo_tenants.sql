\ir 000_guard.sql

-- Three demo tenants. The second one exists so that a person with users in two companies can be seeded
-- (BR-AUTH-005) and tenant isolation can be seen by hand. The third, the Asociación Solidarista (slice 23a, c-58 b), is
-- another kind of company on the same V41 chart; it is a demo seed, not a way to create a company (that is the onboarding
-- plan's), and its loans and savings are not built. The fourth, "Empresa de práctica" (T-PRICE, the user's answer N-4 b of
-- 2026-12-08), is a company to practise the till and the prices in: the first company's branches, catalogue, demo products,
-- stock and prices, its own cashier, supervisor and price manager, and nothing of the real catalogue (V231 round 6, N-2). A
-- practice company in production is a tenant created at go-live, never this seed (000_guard.sql, ADR-0022). Idempotent.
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

BEGIN;
SET LOCAL app.tenant_id = '0193a5c2-7d10-7001-8a00-000000000003';
INSERT INTO tenant (id, name)
VALUES ('0193a5c2-7d10-7001-8a00-000000000003', 'Asociación Solidarista Demo')
ON CONFLICT (id) DO NOTHING;
COMMIT;

BEGIN;
SET LOCAL app.tenant_id = '0193a5c2-7d10-7001-8a00-000000000004';
INSERT INTO tenant (id, name)
VALUES ('0193a5c2-7d10-7001-8a00-000000000004', 'Empresa de práctica')
ON CONFLICT (id) DO NOTHING;
COMMIT;
