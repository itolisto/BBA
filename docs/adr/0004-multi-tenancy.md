# ADR-0004: Multi-tenancy strategy

- **Status:** Accepted
- **Date:** 2026-11-03
- **Deciders:** Mauricio Flores

## Context
BBA CORE is a multi-tenant SaaS; ASTRA is the first tenant. Accounting data must never leak across tenants. Expected scale: 10 to 100 tenants in the first two years. No tenant is expected to need its own restore point, data residency or contractual isolation. A tenant owns exactly one legal entity (one NIT, one set of books). The prototype's `ENT.companies` list (several companies in one install) is therefore not carried over.

## Options considered
1. Shared schema, `tenant_id` on every row, Postgres row-level security (RLS). Cheapest to run and migrate; isolation relies on discipline plus RLS; noisy neighbours.
2. Schema per tenant. Stronger isolation; migrations run N times; pooling is harder.
3. Database per tenant. Strongest isolation and residency; highest cost and operations load.

## Decision
Option 1, shared schema with RLS.

- Every tenant-owned table has `tenant_id NOT NULL`; primary keys stay surrogate ids, and every unique constraint and foreign key that crosses rows includes `tenant_id`.
- RLS is enabled and forced on every tenant-owned table. The policy compares `tenant_id` to `current_setting('app.tenant_id')`, set with `SET LOCAL` at the start of each transaction by the backend.
- The application connects with a role that does not own the tables and has no `BYPASSRLS`. Migrations run with a separate owner role.
- The tenant comes from the authenticated token, never from a request body, path or header the client controls.
- A resource id belonging to another tenant answers `404`, the same as a missing id.
- Cache keys (Redis), object keys (S3), queue messages and audit log entries carry the tenant.
- Numbering sequences (`BR-NUM-*`) are scoped per tenant and year.
- No `company_id` level: tenant and company are the same scope.

Escape hatch: if a contract ever demands isolation, a tenant can be moved to a dedicated database behind a tenant-to-datasource router. Not built now; revisit this ADR if it happens.

## Consequences
- Unblocks `db/` schema design and the permission model.
- Whole-database restore only: restoring one tenant means restoring a copy and extracting its rows. The architecture doc's PITR statements stay true at database level.
- Platform staff (cross-tenant support access) needs its own role, path and audit trail; to be designed in `UC-AUTH`.
- Every use case needs the tenant-isolation `api` test case (already required by `backend/usecase/README.md`).
- The prototype's multi-company structure (`ENT.companies`) is dropped; regions, agencies, branches and cost/profit centers remain inside the single company.
- `docs/architecture/arquitectura-tecnica.md` v1.1 adds §3.5, a security row, two FAQ entries and a roadmap item for tenancy.
