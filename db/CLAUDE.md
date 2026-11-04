# db

PostgreSQL schema and migrations. **Not started** (design phase; see root `CLAUDE.md`).

Tenancy (ADR-0004): `tenant_id NOT NULL` on every tenant-owned table, RLS enabled and forced, app role without `BYPASSRLS`, unique constraints and cross-row foreign keys include `tenant_id`. Money columns are `bigint` cents, quantities `bigint` thousandths (ADR-0005). The schema is derived from `backend/usecase/` entities, not from the prototype state objects.

Sorting: every sortable field of a list endpoint needs an index that starts with `tenant_id` and ends with the unique tiebreaker column, so the stable order from `backend/CLAUDE.md` ("Lists always have a sort") is cheap.

Split-ready: keep this directory free of `../` references except root contract docs.
