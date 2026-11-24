# db

PostgreSQL schema, migrations and scripts. Started on 2026-11-13: role bootstrap, the tenant binding, `tenant`, `audit_event`, the tables of sign-in and sessions, and `account`. How to run them: `README.md`. The schema is derived from `backend/usecase/` entities, not from the prototype state objects. Each table has one owning backend module, the only one that writes it (`backend/CLAUDE.md`, "Modules"); foreign keys across modules are allowed.

Query, view, index, migration and script guidelines adapted from BIA-cxp (`~/Documents/BIAmx-cxp`, `AGENTS.md`, `docs/04-business-rules.md`, `docs/07-data-model.md`), without its Supabase-specific mechanisms. Items marked *BBA addition* are ours, not BIA-cxp's.

## Tenancy and data types

- Tenancy (ADR-0004): `tenant_id NOT NULL` on every tenant-owned table, RLS enabled and forced, app role without `BYPASSRLS`, unique constraints and cross-row foreign keys include `tenant_id`.
- Every policy compares with `app_current_tenant()`, which is NULL when no tenant is bound, so an unbound query sees and writes nothing. Forced RLS binds the owner too: seeds and data fixes set `SET LOCAL app.tenant_id` per tenant. No role has `BYPASSRLS`, and a `SECURITY DEFINER` function owned by the table owner does not read across tenants either (verified on PostgreSQL 18, 2026-11-13); data that must be read before a tenant is bound lives in a platform-level table outside RLS (ADR-0004, amended).
- Roles: `bba_owner` runs migrations and `bba_app` is the application. They are created by `bootstrap/010-roles.sh`, never by a migration, and no migration holds a password. Each migration grants `bba_app` exactly what the table or function needs; the only default privilege removes `PUBLIC`'s `EXECUTE` on the owner's functions. The first migration refuses to run unless `current_user` is `bba_owner` and neither role is superuser or `BYPASSRLS`. Statement, lock and idle-in-transaction timeouts are set on `bba_app` in the bootstrap (provisional values).
- A `SECURITY DEFINER` function always sets `search_path = pg_catalog, public, pg_temp`, names every table with its schema, uses no dynamic SQL, revokes `PUBLIC` in its own migration and is granted to `bba_app` explicitly. It takes one key in and returns that key's rows, so it cannot list or search. The exceptions are housekeeping (`auth_housekeeping_tenants()` lists tenant ids, nothing else, and the `auth_purge_*` and `outgoing_email_purge` functions delete by age in batches, refusing a cut-off that would reach live rows) and the email outbox's `outgoing_email_claim()`, which hands a sender a batch of due messages (ADR-0014). Two trigger functions are definers so that a table the application only reads follows the rows it writes: `account_period_balance_add()` (the ledger's stored balances, C-001) and `stock_movement_balance_write()` (the stock balances, C-003). A third since increment 6c-1, `supplier_balance_write()` (the suppliers' payables balances, C-004; `V20261123140200__pay_supplier_invoice`), because the credit limit and the stop of a supplier need an exact stored figure that no application write can drift (BR-PAY-003, BR-SUP-002); since increment 6c-2 (`V20261123160200__pay_supplier_payment`) the same function also follows the supplier payments' status (no new definer). They are listed here so a new one is a decision, not a habit.
- A data fix binds the tenant for each statement even as a superuser: a trigger such as the one that keeps `auth_membership` in step reads tenant tables as the owner, under forced RLS, and refuses the write otherwise.
- A migration cannot list the tenants: `tenant` is under forced RLS too, so `SELECT id FROM tenant` as the owner with no tenant bound returns nothing, silently (V20261118100000 did nothing for that reason). A migration that must reach every tenant's rows lifts FORCE on that one table for its statement and restores it in the same migration (`ALTER TABLE ... NO FORCE ROW LEVEL SECURITY`, the statement, `... FORCE ...`): Flyway's transaction keeps it invisible to every other session. A running job lists tenants from a platform-level table outside RLS through a definer function instead, never by lifting FORCE.
- A column that only moves one way (a revoked session, a used refresh token) is protected by a trigger, not only by the application's `WHERE`.
- *BBA addition:* a document that posts (ADR-0016) is kept in agreement with its journal entry by two deferred constraint triggers in the document module's own migration: one on the document's table, and one on `journal_entry` (`AFTER INSERT OR UPDATE OF status`, `WHEN (NEW.document_type = '<its type>')`, which also requires the document to name that very entry), both calling one check function, so neither the document nor its entry can change state alone and no entry names a document that does not name it back. It, the two guards below and the two supplier-invoice checks after them are the only triggers on a lower module's table that name an upper module's table; the first is `tre_bank_movement`. The second is `system_account_bank_guard` (BR-TRE-007, `tre_bank_ledger_controlled`): a system role cannot name an account a bank account holds; the application answers the same refusal first through `ledger.api.AccountHolds`. The third is `approval_round_purchase_order_tg` (ADR-0017, amendment 2; BR-PUR-001; `pur_purchase_order`): a `PURCHASE_ORDER` round takes its step count from its order's stored approval level and opens only for a draft order, whoever inserts it; the application cannot send the count at all (no grant on `approval_round.step_count`). Since increment 6c-1, in the purchasing migration `V20261123140200__pay_supplier_invoice` (UC-PAY-003, UC-PAY-004): the fourth is the supplier invoice's half of the document pattern above, `journal_entry_supplier_invoice_tg` on `journal_entry` (`WHEN (NEW.document_type = 'SUPPLIER_INVOICE')`), so an invoice's entry cannot change state without its invoice (BR-JRN-014); the fifth is `stock_movement_supplier_invoice_tg` on `stock_movement` (deferred, `WHEN (NEW.document_type = 'SUPPLIER_INVOICE')`), so a `COMPRA` exists only for a line of a live invoice with its product, branch, stock date, quantity and base, and an `ANULACION_COMPRA` only for a voided invoice, mirroring its `COMPRA` (BR-INV-011, BR-INV-012), whoever writes the movement. Since increment 6c-2, in the purchasing migration `V20261123160200__pay_supplier_payment` (UC-PAY-009, UC-PAY-010): the sixth is the supplier payment's half of the document pattern, `journal_entry_supplier_payment_tg` on `journal_entry` (`WHEN (NEW.document_type = 'SUPPLIER_PAYMENT')`), so a payment's entry cannot change state without its payment (BR-JRN-014), and it proves that each debit line of the entry copies its invoice's credit line, the only lines the ledger's line guard exempts from the active checks and, since 2026-11-24, the required-dimension check (BR-JRN-015, `V20261123160300__jrn_payment_line_exemption` and `V20261124100100__jrn_payment_required_dimension`, applied after the purchasing migration that proves it). The payment's round needs no trigger of its own: `PAYMENT` allows one step count, which the approval migration sets (ADR-0017, amendment 3).
- Times the application decides on (session and lock limits, the time of an audit event) are passed in from its clock. SQL `now()` is only the default of `created_at` and `updated_at`.
- The application binds the tenant with `set_config('app.tenant_id', :id, true)` (the `SET LOCAL` form) and never with a session-level `SET`, which would leave the tenant on a pooled connection.
- Money is `bigint` cents and quantities `bigint` thousandths (ADR-0005). Exchange rates are `numeric(18,6)`.
- Primary keys are `uuid`, version 7 (ADR-0009): generated by the application, or by `uuidv7()` on PostgreSQL 18 and later. Business numbers (`BR-NUM`) are separate columns.
- Standard columns on every persisted resource, matching `backend/API_CONVENTIONS.md`, section 3: `created_at`, `created_by`, `updated_at`, `updated_by` (`timestamptz`, UTC) and `version bigint NOT NULL DEFAULT 1`, increased by every update. Writes that carry `If-Match` use `UPDATE ... WHERE id = :id AND version = :version`.
- `idempotency_key` table (ADR-0009; created with UC-PER-002 and UC-JRN-001, migration `platform_idempotency_key`; purged nightly by the housekeeping job of `auth`, with the sessions and the sign-in lock rows): `(tenant_id, user_id, key)` unique, request hash, response status and body, created time; rows older than 24 h are purged by a job. Tenant-scoped and under RLS.
- `audit_event` (ADR-0010): append-only, written in the same transaction as the change; the application role has `INSERT` and `SELECT` only. It is an exception to the standard columns: an event is never edited, so it has no `version`, `created_by` or `updated_*`. The other tables without the full set, each for the reason in its migration header: `outgoing_email` (a queue row), `auth_link_token` and `auth_password_history` (rows written once by definer functions), `auth_identity`, `auth_membership`, `auth_sign_in_throttle`, `auth_session`, `auth_refresh_token`, `profile_permission`, `journal_entry_line` (lines are never updated), `number_sequence` (a counter row), `idempotency_key` (a stored response), `approval_round` (opened and closed with its times; its steps say who), `approval_step` (written once), `purchase_order_line` (replaced with its order as a whole and never updated; the order carries the version and who changed it), `supplier_invoice_line` (written once with its invoice) and `supplier_balance` (a counter row); since increment 6c-2, `supplier_payment_line` (written once with its payment).
- `created_by` and `updated_by` carry no foreign key: they are a trace, and the audit log is the record of who did what.
- `tenant.id` has no default: the id is generated first, bound, then inserted, because the policy needs the tenant bound before its row exists.
- Business dates are computed in the database in `America/Guatemala`, never derived from UTC.

## Queries

- All values are bound parameters (JPA, or JdbcTemplate for report and keyset queries; ADR-0013). A client-supplied sort field is mapped from the endpoint's whitelist to a known column, never concatenated.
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

- Files `V<yyyyMMddHHmmss>__slug.sql`, forward-only. The slug starts with the module prefix in lowercase (`coa_account`, `auth_user`). The header cites the `BR-` and `UC-` ids it implements. The timestamp is later than the latest migration on every branch. The tool is Flyway (ADR-0007): SQL `V<timestamp>__slug.sql` files plus repeatable `R__` files for functions and views, run as its own deploy step with the owner role; the application never runs migrations and never holds owner credentials.
- No seed or demo data in migrations. Seeds live in `db/seeds/` (ADR-0011) and never run in production (`seeds/000_guard.sql` refuses unless the database carries `bba.allow_seeds = on`, set by the bootstrap for local databases only); they use synthetic users and generated passwords, never the prototype's. Provenance of seeded data: `seeds/README.md`.
- One current definition per function or view (a repeatable migration). Do not redefine one in a new file without recording it. Exception: a function that a policy, a trigger or a grant depends on is in a versioned migration (`app_current_tenant()`, the `auth_*` functions), because repeatable files run after every versioned one. It changes only through `CREATE OR REPLACE` in a new versioned migration, which keeps its grants.
- The text of a `RAISE EXCEPTION` in a guard is English for developers. It never reaches a client: the API answers `INTERNAL_ERROR` (`backend/CLAUDE.md`, "Errors are codes, not text").

## Scripts (`scripts/`)

- Data-load scripts: `--dry-run` prints a reconciliation report without writing; the real run is an idempotent upsert in batches; fail fast if credentials are missing. Load clean, deduplicated data and explain any gap with the report.
- Shell scripts: `set -euo pipefail`; names validated against `[a-z0-9-]+`; refuse to run from the wrong directory, with a dirty tree, or against production without an explicit flag. Python is run with `-I`.

Split-ready: keep this directory free of `../` references except root contract docs.
