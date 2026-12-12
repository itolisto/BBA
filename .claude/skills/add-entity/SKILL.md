---
name: add-entity
description: Use when a use case needs a new table (or new columns) in PostgreSQL and its JPA entity in a backend module. Writes the Flyway migration with tenant isolation, grants and justified indexes, the read model in the owning module, seeds when the demo needs rows, and gets the db-reviewer's review.
---

# Add an entity (table + JPA entity)

The rules are in `db/CLAUDE.md` (tenancy, standard columns, definer functions, indexes, counters, migrations) and `backend/CLAUDE.md` ("Modules", "Writing an endpoint"). This skill is the order of the steps. Worked example: `account` (`db/migrations/V20261113120400__coa_account.sql`, `backend/modules/ledger/.../coa/Account.kt`, `AccountRepository.kt`).

## Before

1. The use case exists and its "Entities" table names the table, its scope (tenant + RLS, or platform-level) and its **owning module**: the only module that writes it (`write-usecase` first if not).
2. Every column name and enum value is in `docs/domain/glossary.md` (add the term first).
3. Each query the use case runs is named; each will need an index or the reason it needs none.

## Steps

1. **Migration file** `db/migrations/V<yyyyMMddHHmmss>__<module>_<slug>.sql`, timestamp later than every migration on every branch. Header: the `UC-` and `BR-` ids it implements, and why any standard column is missing.
   A migration that restates an existing constraint, trigger or function starts from its latest migration (`grep -l "ADD CONSTRAINT <name>" db/migrations/* | sort | tail -1`; `CREATE OR REPLACE FUNCTION <name>` for a function). The register of cross-module agreement triggers is `db/SCHEMA_NOTES.md`.
2. **Table:** `id uuid PRIMARY KEY` (UUIDv7 from the application), `tenant_id uuid NOT NULL REFERENCES tenant(id)`, the columns, the standard columns (`created_at`, `created_by`, `updated_at`, `updated_by`, `version bigint NOT NULL DEFAULT 1`). Money `bigint` cents, quantities `bigint` thousandths. Unique constraints and same-module foreign keys include `tenant_id`. Values the database can derive (`account.level`, `family`) are generated columns. A one-way column (revoked, used) gets a trigger.
3. **Isolation:** `ENABLE` and `FORCE ROW LEVEL SECURITY`, one policy comparing `tenant_id` with `app_current_tenant()` for `USING` and `WITH CHECK`. Platform-level data that must be read before a tenant is bound goes in a table outside RLS reached only through a `SECURITY DEFINER` function (rules in `db/CLAUDE.md`).
4. **Grants:** `bba_app` gets exactly what the use cases need: column-level `UPDATE` when only some columns change, no `DELETE` unless a use case deletes.
5. **Indexes:** each named after the query it serves, leading with `tenant_id`, ending with the unique tiebreaker when it backs a sort. Record the plan (`EXPLAIN (ANALYZE, BUFFERS)` at projected volume) at the end of the migration or in the use case.
6. **Counts:** follow the use case's `**Counts:**` line; a stored counter needs its trigger, its row in `db/COUNTERS.md` and a test.
7. **Apply locally:** `docker compose up -d && docker compose wait migrate` (Flyway applies what is pending; `db/README.md`). An uncommitted migration edited after applying needs the local volume recreated (`db/README.md`); never edit a committed one.
8. **Entity** in the owning module, `internal`, in the use case's sub-package (`ledger.coa`): JPA mapping that `ddl-auto: validate` accepts; mark it read-only and write with conditional JPQL (`UPDATE ... WHERE id = :id AND version = :version`) when the write is guarded by `If-Match`. Repository `internal`; every list query has an explicit order ending in `id`.
9. **Seeds** only if the demo needs rows: a numbered file in `db/seeds/` that binds the tenant per statement, is idempotent, and only adds rows; data files in `db/seeds/data/`; document the source in `db/seeds/README.md`.
10. **Review:** run the `db-reviewer` agent on the migration and any SQL; apply its findings and have it confirm by running them.
11. **Tests:** the endpoint's `api` tests (`add-endpoint`) include tenant isolation as the non-owner role; a migration guard or trigger gets a test in the module's database tests.

## Checklist

- [ ] Owning module named in the use case; glossary terms exist
- [ ] Migration name, timestamp and header ids; no seed data in it
- [ ] `tenant_id`, RLS enabled and forced, policy with `USING` and `WITH CHECK`
- [ ] Grants are the minimum; definer functions follow `db/CLAUDE.md`
- [ ] Every index justified by a named query, with its plan recorded
- [ ] Entity `internal`, `validate` passes, list queries sorted to a unique key
- [ ] `db-reviewer` findings applied and confirmed
- [ ] `scripts/verify.sh` passes
