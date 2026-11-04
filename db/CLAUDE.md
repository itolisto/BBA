# db

PostgreSQL schema, migrations and scripts. **Not started** (design phase; see root `CLAUDE.md`). The schema is derived from `backend/usecase/` entities, not from the prototype state objects.

Query, view, index, migration and script guidelines adapted from BIA-cxp (`~/Documents/BIAmx-cxp`, `AGENTS.md`, `docs/04-business-rules.md`, `docs/07-data-model.md`), without its Supabase-specific mechanisms. Items marked *BBA addition* are ours, not BIA-cxp's.

## Tenancy and data types

- Tenancy (ADR-0004): `tenant_id NOT NULL` on every tenant-owned table, RLS enabled and forced, app role without `BYPASSRLS`, unique constraints and cross-row foreign keys include `tenant_id`.
- Money is `bigint` cents and quantities `bigint` thousandths (ADR-0005). Exchange rates are `numeric(18,6)`.
- Business dates are computed in the database in `America/Guatemala`, never derived from UTC.

## Queries

- All values are bound parameters (JPA/jOOQ). A client-supplied sort field is mapped from the endpoint's whitelist to a known column, never concatenated.
- Ordering: `backend/CLAUDE.md`, "Lists always have a sort". `LIMIT`/offset only on a sorted query. *BBA addition:* keyset pagination for unbounded tables (journal lines, kardex, audit log); offset is fine for bounded, human-paged screens.
- Totals are aggregated in SQL, never summed from a limited read. Never load a whole table into memory with a large limit.
- Concurrency: no check-then-write on balances or counters. Use one atomic conditional `UPDATE ... WHERE`, or `SELECT ... FOR UPDATE` inside the transaction. Close and expire jobs are idempotent.
- *BBA addition:* `statement_timeout` and `lock_timeout` configured per connection role; explicit column lists in application queries, no `SELECT *`.

## Views

- Always `security_invoker = true`, so RLS applies as the calling user. A view run as its owner would bypass tenant isolation (ADR-0004).
- A view carries `tenant_id`, only projects and aggregates (no business decisions), and a sortable view follows the same sort rule.

## Indexes

- Every index is justified by a named query in a use case. Tenant-scoped tables lead with `tenant_id`; sortable fields end with the unique tiebreaker column so the stable order is cheap.
- *BBA addition:* every foreign key has an index. Prefer a partial or covering index over a counter when the aggregate stays cheap.
- Evidence: `EXPLAIN (ANALYZE, BUFFERS)` at projected 12-month volume, attached to the migration or the use case. After the first production month, review with `pg_stat_statements` and revise the thresholds below.

## Counters

When a count is worth storing instead of running `COUNT(*)`. The rule and the `**Counts:**` line in use cases: `backend/CLAUDE.md`, "Counts: stored counters over COUNT(*)". All thresholds are **provisional**.

- Inputs: reads per day, writes per day, rows now and in 12 months, latency budget (60 ms), exact vs approximate, scope, filters.
- Decide in this order, first match wins:
  1. Exact money or decision figures: store.
  2. Figures with arbitrary filters or per-user scope: aggregate.
  3. Aggregate p95 above 20% of the budget: store.
  4. Reads/writes above 50 and p95 above 5 ms: store.
  5. Otherwise: aggregate, with a partial or covering index.
- Never keep a counter on a row taking more than about 20 writes per second.
- Storage: in the owning row (for example `account_family.account_count`) or in a `<entity>_counter` table keyed by `(tenant_id, dimension...)`. Columns are `bigint NOT NULL DEFAULT 0 CHECK (n >= 0)`.
- Maintenance: triggers in the migrations, updating by delta (`n = n + :delta`) with rows locked in a fixed order, so every write path (bulk SAT imports, batch billing, manual SQL repairs) keeps them right. Migration order: add the column, backfill it, then add the trigger.
- Drift: a `reconcile_counters()` job recomputes every counter and logs any difference as an ops alert. It never repairs silently.
- Filtered totals use a bounded count (`count(*)` over a subquery with `LIMIT 1001`) and show "1,000+".
- A counter is never shown to a role whose RLS hides some of the counted rows.
- Every counter has a test and a row in the register `COUNTERS.md`.

## Migrations

- Files `V<yyyyMMddHHmmss>__slug.sql`, forward-only. The header cites the `BR-` and `UC-` ids it implements. The timestamp is later than the latest migration on every branch. The tool is ADR-0007 (Proposed).
- No seed or demo data in migrations. Seeds live in a separate location and never run in production.
- One current definition per function or view (a repeatable migration). Do not redefine one in a new file without recording it.

## Scripts (`scripts/`)

- Data-load scripts: `--dry-run` prints a reconciliation report without writing; the real run is an idempotent upsert in batches; fail fast if credentials are missing. Load clean, deduplicated data and explain any gap with the report.
- Shell scripts: `set -euo pipefail`; names validated against `[a-z0-9-]+`; refuse to run from the wrong directory, with a dirty tree, or against production without an explicit flag. Python is run with `-I`.

Split-ready: keep this directory free of `../` references except root contract docs.
