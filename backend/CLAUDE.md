# backend

Kotlin on Spring Boot, Gradle multi-module (ADR-0003, ADR-0013). Every module is registered; code exists in `kernel`, `platform`, `audit`, `auth`, `org`, `tax`, `numbering`, `approval`, `ledger`, `partners`, `inventory`, `treasury`, `purchasing`, `sales`, `integrations` and `reporting` (sign-in, users and the audit log, dimensions, the IVA rate and the sales' dated parameters, chart of accounts, periods, journal and the posting of other modules, number series, the approval engine, suppliers, customers, stock and transfers, bank accounts and bank movements, purchase orders, supplier invoices and payables, supplier payments with their approval and void, sale invoices with their FEL certification and void, the customers' receipts and the receivables aging, the cash sessions with their deposits and close (since 7d), the simulated FEL certifier, books and statements, the sales book), and the other feature modules are still empty. Commands: `README.md`. Base package `com.bbacore`, confirmed 2026-11-16 (a module is `com.bbacore.<module>`, `test-support` is `com.bbacore.testsupport`).

Lives here today: `usecase/` (functionality + endpoints, format in its README) and `rules/` (business rules, protocol in its README). Both are the contract for everything built later and travel with this directory if it becomes its own repo.

Decided: integer cents and thousandths (ADR-0005); shared-schema multi-tenancy with RLS, tenant from the token, one company per tenant (ADR-0004). Session in httpOnly cookies set by this API: 15 min access token, refresh token with 4 h idle and 8 h absolute limits, CSRF checks on non-GET (ADR-0006). Audit log (ADR-0010). Wire contract: `API_CONVENTIONS.md` (ADR-0009).

**The wire contract has one home: `API_CONVENTIONS.md`** (ids, JSON types, list shape, filters, `If-Match`, `Idempotency-Key`, async jobs, files, error envelope). This file keeps only the rules for writing the code behind it.

## Modules

One deployable, about 20 Gradle modules (decision and reasons: ADR-0013). Modules live in `modules/<name>`, the boot jar in `app`, convention plugins in `buildSrc`, versions in `gradle/libs.versions.toml`. A use-case prefix is a sub-package of its module (`ledger.coa`, `ledger.jrn`).

| Module | Prefixes | May depend on |
|---|---|---|
| `kernel` | pure Kotlin: `Money`, `Quantity`, ids, `ErrorCode` interface, page and sort types | nothing |
| `platform` | RLS tenant binding, security filter chain, permission check, error envelope, lists, `If-Match`, idempotency, jobs, files | kernel |
| `audit` | AUD | kernel, platform |
| `auth` | AUTH | kernel, platform, audit |
| `test-support` | tests only | kernel, platform, auth |
| `org` | ORG, DIM | base |
| `tax` | TAX and the legal parameters (ADR-0012) | base |
| `numbering` | NUM | base |
| `approval` | APR | base |
| `ledger` | COA, PER, JRN, exchange-rate lookup | base, org, numbering, approval |
| `partners` | SUP, CLI | base, org, tax, numbering, approval, ledger |
| `inventory` | INV | base, org, numbering, approval, ledger |
| `treasury` | TRE | base, org, ledger |
| `payroll` | PRL | base, org, tax, ledger, partners |
| `purchasing` | PUR, PAY | base, org, tax, numbering, approval, ledger, partners, inventory, treasury |
| `sales` | SAL, BIL, POS | base, org, tax, numbering, approval, ledger, partners, inventory, treasury, payroll |
| `assets` | AST | base, org, tax, approval, ledger, purchasing |
| `integrations` | INT | base, tax, ledger, purchasing, sales |
| `reporting` | FIN, REP | base, org, tax, numbering, approval, ledger, partners, inventory, treasury, payroll, purchasing, sales, assets, integrations |
| `app` | `main`, wiring, cross-module tests | all |

base = kernel, platform, audit, auth.

The architecture test reads this table (`app`, `ModuleDependencyTest`), so the third column holds only module names and three words: `nothing`, `base` (the line above) and `all` (every module except `test-support`). Notes on the table: `sales` depends on `payroll` for billed hours, which is still open (UC-BIL); `reporting` only reads the modules below it.

- **Dependencies point down only**, declared `implementation`, never `api`, and only the edges in the table. A new edge is a change to this table first.
- **Public surface is the `api` package** of a module (interfaces, commands, read models, events). Every other declaration is `internal`: entities, repositories, services, controllers. Never import another module's repository or entity.
- **What a module offers the others so far** (its `api` package): `ledger.api.Accounts` (an account by id, with its role, status, family, parent and the system roles that name it), `ledger.api.Postings` (ADR-0016: a module posts and voids its documents' entries in its own transaction, and reads their numbers, states and lines; callers `treasury`, the bank movements, `purchasing`, the supplier invoices and payments, and `sales`, the sale invoices, the receipts and (since 7d) a cash session's deposit and its close with a difference; a document type whose debit lines copy another entry's credit lines, the supplier payment's, is exempt from the active and the required-dimension checks on them, BR-JRN-015, and one whose credit lines copy another entry's debit line, the receipt's, from the same checks on those, BR-JRN-016), `ledger.api.SystemAccounts` (the account a system role names, BR-COA-007; callers `purchasing`, `sales`), `ledger.api.PeriodHolds` (implemented by an upper module whose documents of a period still wait for an outside party, asked by the period close, BR-PER-005: `sales`' sales pending certification or cancellation, and since the fix round of 7d its cash sessions whose close waits for review, `CashSessionPeriodHolds`), `ledger.api.Postings.checkPeriod` (the period of a date held shared and checked open without writing, for a document that will post on it later: a cash close waiting for review, UC-POS-005 A6), `auth.api.UserGrants` (whether another user of the company is active and holds a code now; caller `sales`, a cash session whose cashier can no longer close it, BR-POS-008), `ledger.api.AccountHolds` (implemented by an upper module that holds accounts a system role must not name: `treasury`'s bank accounts, BR-TRE-007), `org.api.Dimensions` (values by id, and every value of a kind: `all`), `approval.api.Approvals` (rounds and steps; a round's summary carries its step count, set by the database (ADR-0017, amendment 2), who submitted, validated and closed it, and a rejection's reason; `segregationOfDuties` builds the engine's refusal for a bar the subject adds, as purchasing does for a purchase order's validator), `partners.api.Suppliers` (a supplier by id, with its code, name, NIT and status, shared-locked on request; and `lock(id)`, the supplier with its regimes, credit terms and accounts locked `FOR NO KEY UPDATE`, which every writer of its payables and every stop takes, with its bank details for a payment; and `terms(id)`, the same read without a lock; caller `purchasing`), `partners.api.SupplierHolds` (implemented by an upper module that holds what the company owes a supplier, asked before a stop, BR-SUP-002, and for the balances and total the supplier list and page show, UC-SUP-001/002, given the session's permissions so the implementation decides who sees them: `purchasing`'s supplier invoices, `supplier_invoice.read`), `partners.api.SupplierAccounts` (whether an account may be a supplier's own payables or IVA credit account, BR-SUP-010, asked at the supplier's save and again by `purchasing` at the invoice's posting), `partners.api.CustomerHolds` (implemented by an upper module that holds what a customer owes, asked before a stop, BR-CLI-009, and for the balances and total the customer list and page show, UC-CLI-001/002: `sales`' credit sales less their receipts, from C-005, shown only for `sale.read`), `partners.api.Customers` (a customer by id; `lock(id)` `FOR NO KEY UPDATE` with its terms for a credit sale and `share(id)` `FOR SHARE` for a cash one, each taken before anything that references the customer; caller `sales`), `partners.api.CustomerAccounts` (BR-CLI-012, asked again by `sales` at the posting), `treasury.api.BankAccounts` (bank accounts by id, shared-locked on request; and `markUsed`, which marks a bank account as having movements under its lock only while it is active and on the ledger account the caller names, BR-TRE-008; callers `purchasing`, the supplier payments, and `sales`, a cash sale received on a bank account, a receipt into one and a cash session's deposit; and `active(currency)`, the active bank accounts of a currency by name, the accounts a cash session's deposit may name, since 7d), `inventory.api.Products` (a product by id, with its kind and active flag, shared-locked on request; first caller `purchasing`), `inventory.api.StockEntries` (the only way another module moves stock: a purchase's entries and their void, BR-INV-011, BR-INV-012, caller `purchasing`; a sale's exits and their return, BR-INV-013, caller `sales`), `inventory.api.Products.tierPrices` (the tier price of a quantity, BR-INV-006; caller `sales`), `tax.api.TaxRates` (the IVA rate in force on a date, BR-TAX-001; callers `purchasing`, `sales`), `tax.api.SalesParameters` (the consumer-final limit and the Draft DTE deadlines, ADR-0018; caller `sales`), `sales.api.FelCertifier` (ADR-0018: implemented in `integrations`, the simulated certifier under `dev` and `test` only) and `sales.api.FelOutboxJob` (the certification worker's run for one company and its purge), `integrations.api.SimulatedCertifier` (the simulated certifier's controls, for the tests of the modules above `integrations`), `ledger.api.Postings.checkVoid` (a void's period check without writing, UC-SAL-004), `ledger.api.refuseVoidByAuthor` (BR-APR-007: every void of a document or a manual entry refuses its author, `JRN_VOID_BY_AUTHOR`), `numbering.api.NumberSequences`, `audit.api.AuditWriter` and `ActorDirectory`. `reporting` reads the tables of the modules below it directly, as the books need: the inventory book (UC-INV-007) is served there with the other books, though its use case is INV.
- **Same transaction goes down.** Posting, numbering, approval and `AuditWriter` are direct calls to a lower module. The open-period check lives only in `ledger` posting; a feature never repeats it.
- **Needing something from above:** declare an interface in your own `api` package and let the upper module implement it (`sales.api.FelCertifier`, implemented in `integrations`), or publish an event after commit.
- **No feature code in `kernel`, `platform` or `app`.** `test-support` never depends on a feature module.
- **One owner per table** (the "Entities" table of the use case); only the owner writes it. Others call the owner's `api`.
- **Error codes and permissions:** each module has its own enum implementing `kernel`'s `ErrorCode` and its own permission constants; generic codes live in `platform`. The registry test in `app` compares them with `ERROR_CODES.md` and `PERMISSIONS.md`.
- **Tests:** `api` tests live in the module they test, on the shared Testcontainers instance and the base class from `test-support` (do not declare your own container or `@DynamicPropertySource`). `app` holds only smoke, OpenAPI snapshot, architecture and registry tests.
- **Persistence:** JPA with `ddl-auto: validate` for a module's resources; `JdbcClient` for report and keyset queries, for the database functions and for rows that are not resources (sessions, tokens, the audit log, idempotency keys, number counters) and for append-only or guarded records whose writes need a lock order and a conditional update (accounting periods, the journal: `ledger.per`, `ledger.jrn`). The dimension values (`org.dim`) are five tables of one shape, one per kind for the database's sake (ADR-0015), served by one class with `JdbcClient` and table names taken from an enum, never from the client. A guarded record keeps its invariants in database triggers and checks as well, and its tests break each one. The plain SQL of periods, the journal, numbering, idempotency and the audit writer was reviewed for security and performance on 2026-11-18 (user's condition for keeping it): `docs/reviews/2026-11-18-plain-sql.md`. The reports' SQL (`reporting.fin`) was reviewed on 2026-11-19: `docs/reviews/2026-11-19-reports-sql.md`. The suppliers (`partners.sup`) and the customers (`partners.cli`, which share `partners.common` with them), the stock and its transfers (`inventory.inv`), the bank accounts and bank movements (`treasury.tre`), the purchase orders (`purchasing.pur`), the supplier invoices, payables and payments (`purchasing.pay`) the sale invoices with their FEL outbox (`sales.sal`) the receipts with the receivables aging (`sales.rec`) and the cash sessions with their deposits (`sales.pos`, increment 7d; the expected cash computed under the session's lock by `cash_session_totals`) are plain SQL too: each writes with a lock and a conditional update, and the stock's balances and costing are database triggers (`V20261121120100__inv_stock.sql`) every future writer shares.
- The architecture tests in `app` (`ModuleDependencyTest`, `ModuleEncapsulationTest`) fail on: an edge the table does not allow, an `api` dependency, a test that reaches a module above its own, a module missing from the table or from `settings.gradle.kts`, a file outside its module's package, a public declaration outside `api`, a Spring or JPA import in `kernel`, and a controller, service, repository or entity in `app`. `kernel` and `test-support` are public as a whole. Modules hold Kotlin only (a `src/main/java` directory fails the test), and a module dependency is always written `implementation(project(":modules:<name>"))`, the one form the test reads. "No feature code in `platform`" is only partly mechanical: Gradle keeps it from importing a feature module, the rest is review.
- Declare a dependency in a module's `build.gradle.kts` when the code first needs it, not in advance: an unused edge only makes more tests rerun.

## Writing an endpoint

The first slice is the pattern: `auth` (`AuthController`) and `ledger.coa` (`AccountController`). The pieces are in `platform`'s `api` package.

- **Access:** every controller method carries exactly one of `@RequiresPermission("<code>")`, `@AuthenticatedOnly` or `@PublicEndpoint`. The application does not start without it, or when the code is not declared by a `PermissionCode` enum that the module publishes through a `PermissionCatalog` bean. The checks run in the order of `usecase/UseCase-AUTH.md`, "Every authenticated request". The session is a `CurrentSession` parameter of the method.
- **Tenant:** a request with a session is already bound to its tenant, so a plain `@Transactional` method is enough (read-only for a read). Never set the tenant yourself. Code with no session (sign-in, a job) uses `TenantTransaction`. A change of one person that must reach each of their companies at once (a password reset or change, ADR-0004 as amended 2026-11-20) uses `TenantTransaction.executeAcross`, one transaction that binds each company in turn; nothing else does, and its steps write through `JdbcClient`. A query outside a transaction sees no rows. A query still names the tenant in its own condition: the indexes start with it, and it is a second line behind RLS.
- **Body:** take the body as a `JsonNode` and read it with `JsonBody`, never by binding it to a class: a field the endpoint does not accept is refused, a merge patch tells absent from `null`, and every field error comes back in one answer. A request class named in the OpenAPI `@RequestBody` documents the body.
- **Lists:** one `ListSpec` per endpoint (sortable whitelist, default sort, filters, paged or not), parsed from the query string. Fetch `size + 1` rows and answer a `ListResponse`.
- **Concurrency:** `IfMatch.parse`, a conditional `UPDATE ... WHERE version = :version`, and `ETag` on the answer.
- **Errors:** throw `ApiException` with a code of the module's `ErrorCode` enum. It rolls the transaction back; a flow that must keep what it wrote (an audited failure) commits first and throws afterwards.
- **Audit:** `AuditWriter.write` inside the transaction of the change. It refuses to run outside one.
- **Time:** inject `java.time.Clock`. Never `Instant.now()`, and never SQL `now()` for a time the application decides on (a limit, an expiry): tests move the clock.
- **OpenAPI:** `@Tag(name = "<PREFIX>")`, an `operationId`, and the `UC` id in the summary. After changing an endpoint, regenerate the snapshot (`README.md`) and commit `openapi.json`.
- **Tests:** extend `AbstractApiTest` and use `TestClient`, which behaves like one browser (cookies with their paths, the XSRF header, its own network address). Name the test `TC-XXX-NNN ...`. Tests commit for real, create their own tenants, and write fixtures as the owner role.
- Settings shared by every deployment live in `modules/platform/src/main/resources/application.yml`, so a module's tests start with the application's configuration.

## Lists always have a sort

This is a code and API convention, not a business rule (it lives here, not in `rules/`).

- **Every query that can return more than one row has an explicit order**: list endpoints, internal lookups, exports, reports, batch jobs and queries that fill a cache. Never rely on insertion or physical order.
- **The last sort key is a unique column** (the id), so pages are stable: no row repeated or skipped between page 1 and page 2, even when the main key ties.
- **Every list endpoint documents its default sort** in its use case, and a **whitelist of sortable fields** (wire format: `API_CONVENTIONS.md`, section 5). An unknown field answers `SORT_FIELD_INVALID`. A client value is never concatenated into SQL; it maps to a known column.
- The default must be meaningful for the screen (for example accounts by code ascending, journal entries by date then number descending), not "by id".
- Sortable fields are backed by an index that starts with `tenant_id` (ADR-0004); see `db/CLAUDE.md`.
- Every list endpoint has an `api` test case for the default order (including a tie) and one for an invalid sort field.

## Errors are codes, not text

The API never sends text meant for a person, so the UI can be translated without touching the backend. The response shape and the generic field codes are in `API_CONVENTIONS.md`, section 11.

- No `message` field, and `params` carries machine values only, never formatted text or currency strings.
- Codes are stable, `UPPER_SNAKE_CASE`, prefixed by module (same prefixes as `usecase/`), never reused or renamed once released. The registry is `ERROR_CODES.md`; a new code goes there in the same change as the use case that raises it.
- HTTP status carries the class (400, 401, 403, 404, 409, ...); the code carries the reason. Business-rule violations name the rule in the registry (`BR-JRN-001`).
- Framework defaults must not leak text: Spring's `message`/`error` bodies, bean-validation messages and exception messages are mapped to codes in one exception handler (`server.error.include-message=never`).
- Success payloads also carry codes for states and types (enum values such as `PENDIENTE_REVISION`), never display labels.
- Log text for developers stays in English and is not part of the API.
- Documents and messages the server itself produces for people need a locale. Emails: decided by ADR-0014 (templates in the sending module's resources, Spanish only for now, rendered by `platform`). FEL/PDF printouts and exports: decide per use case; until then they are Spanish and flagged in the use case.

## Audit and tests

- Every write and state transition inserts an `audit_event` in the same transaction (ADR-0010); a failed insert fails the change. Never put passwords, tokens or whole sensitive documents in it.
- Test layers, local stack and the checks `scripts/verify.sh` runs: ADR-0011. `api` tests connect as the non-owner application role so RLS is exercised; test names carry the `TC` id of the use case.

## Counts: stored counters over COUNT(*)

Code and schema convention, not a business rule.

- **Default:** a count that is read often (badges, drawer counts, dashboard tiles, totals on a fixed dimension) is read from a counter column, not computed with `COUNT(*)` on each request.
- **Decide case by case** and write the decision in the use case (`**Counts:**` line), using the measured procedure and provisional thresholds in `db/CLAUDE.md`, "Counters". A counter is not a fit for arbitrary user-built filters or for a row under heavy concurrent writes.
- **Correctness:** the counter changes in the same transaction as the row it counts, with an atomic `UPDATE ... SET n = n + :delta`, never read-modify-write. Counters are tenant-scoped and under RLS (ADR-0004).
- **Paginated lists with arbitrary filters:** return `hasNext` (fetch `limit + 1`) instead of a total. Return a total only when a counter exists or a measured `COUNT` is acceptable.
- **Drift:** every counter has a reconciliation check that recomputes it and alerts on any difference (planned, `docs/harness.md`). Storage, triggers and the register: `db/CLAUDE.md`, `db/COUNTERS.md`.

Split-ready: keep this directory free of `../` references except root contract docs.
