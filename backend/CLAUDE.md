# backend

Kotlin on Spring Boot, Gradle multi-module (ADR-0003, ADR-0013). Every module is registered and every feature module holds code: `kernel`, `platform`, `audit`, `auth`, `org`, `tax`, `numbering`, `approval`, `ledger`, `partners`, `inventory`, `treasury`, `payroll`, `purchasing`, `sales`, `assets`, `association`, `integrations` and `reporting`. What each module's use cases cover: `usecase/`; what was built when: `docs/status.md`. Commands: `README.md`. Base package `com.bbacore`, confirmed 2026-11-16 (a module is `com.bbacore.<module>`, `test-support` is `com.bbacore.testsupport`).

Lives here today: `usecase/` (functionality + endpoints, format in its README) and `rules/` (business rules, protocol in its README). Both are the contract for everything built later and travel with this directory if it becomes its own repo.

Decided: integer cents and thousandths (ADR-0005); shared-schema multi-tenancy with RLS, tenant from the token, one company per tenant (ADR-0004). Session in httpOnly cookies set by this API: 15 min access token, refresh token with 4 h idle and 8 h absolute limits, CSRF checks on non-GET (ADR-0006). Audit log (ADR-0010). Wire contract: `API_CONVENTIONS.md` (ADR-0009).

**The wire contract has one home: `API_CONVENTIONS.md`** (ids, JSON types, list shape, filters, `If-Match`, `Idempotency-Key`, async jobs, files, error envelope). This file keeps only the rules for writing the code behind it.

## Modules

One deployable, about 20 Gradle modules (decision and reasons: ADR-0013). Modules live in `modules/<name>`, the boot jar in `app`, convention plugins in `buildSrc`, versions in `gradle/libs.versions.toml`. A use-case prefix is a sub-package of its module (`ledger.coa`, `ledger.jrn`).

| Module | Prefixes | May depend on |
|---|---|---|
| `kernel` | pure Kotlin: `Money`, `Quantity`, ids, `ErrorCode` interface, page and sort types | nothing |
| `platform` | RLS tenant binding, security filter chain, permission check, error envelope, lists, `If-Match`, idempotency, jobs, files, the XLSX writer and reader (`api.xlsx`) | kernel |
| `audit` | AUD | kernel, platform |
| `auth` | AUTH | kernel, platform, audit |
| `test-support` | tests only | kernel, platform, auth |
| `org` | ORG, DIM | base |
| `tax` | TAX and the legal parameters (ADR-0012) | base |
| `numbering` | NUM | base |
| `approval` | APR | base |
| `ledger` | COA, PER, JRN, the exchange rates (`ledger.fx`, INT's UC-INT-009/010, since slice 16a) | base, org, numbering, approval |
| `partners` | SUP, CLI | base, org, tax, numbering, approval, ledger |
| `inventory` | INV | base, org, tax, numbering, approval, ledger, partners |
| `treasury` | TRE | base, org, ledger |
| `payroll` | PRL | base, org, tax, numbering, approval, ledger, partners, treasury |
| `purchasing` | PUR, PAY | base, org, tax, numbering, approval, ledger, partners, inventory, treasury, payroll |
| `sales` | SAL, BIL, POS | base, org, tax, numbering, approval, ledger, partners, inventory, treasury, payroll |
| `assets` | AST | base, org, tax, numbering, approval, ledger, purchasing, sales |
| `association` | ASO | base, org, numbering, approval, ledger, treasury |
| `integrations` | INT | base, org, tax, ledger, purchasing, sales |
| `reporting` | FIN, REP | base, org, tax, numbering, approval, ledger, partners, inventory, treasury, payroll, purchasing, sales, assets, association, integrations |
| `app` | `main`, wiring, cross-module tests | all |

base = kernel, platform, audit, auth.

The architecture test reads this table (`app`, `ModuleDependencyTest`), so the third column holds only module names and three words: `nothing`, `base` (the line above) and `all` (every module except `test-support`). Notes on the table: `sales` depends on `payroll` for billed hours (`VerifiedHours`, UC-BIL); `reporting` only reads the modules below it, and writes only its own budget tables (`budget_version`, `budget_line`, `budget_warning_threshold`), which feed no posting.

- **Dependencies point down only**, declared `implementation`, never `api`, and only the edges in the table. A new edge is a change to this table first.
- **Public surface is the `api` package** of a module (interfaces, commands, read models, events). Every other declaration is `internal`: entities, repositories, services, controllers. Never import another module's repository or entity.
- **What a module offers the others:** its `api` package (KDoc first) and the guide `backend/MODULE_API.md` (read on demand).
- **Rules found across the modules' `api`:**
  - A cross-bean method takes no default arguments.
  - Another module moves stock only through `inventory.api.StockEntries`; the accounts and business line an item's line posts to come from the one resolver `inventory` owns, `ItemAccounts` (BR-INV-015).
  - `payroll` never reads `sales`: the edge `sales -> payroll` carries `payroll.api.VerifiedHours` (for read-write callers only; read before locking a customer) and `payroll.api.AttendanceHolds` (declared in `payroll`, implemented by `sales`).
  - `payroll` never reads `purchasing`: the edge `purchasing -> payroll` (V338:Q16, T-TRE) carries `payroll.api.SalaryAdvanceWindow` (declared and implemented by `payroll`, read by `purchasing`: may an employee receive an extraordinary salary advance on a date) and `payroll.api.SalaryAdvances` (declared in `payroll`, implemented by `purchasing`; with none wired payroll sees no advances). The edge is written in `purchasing`'s `build.gradle.kts` when its first code needs it (T-TRE stage 2).
  - When an upper module's implementation of an `api` interface is not wired (`purchasing.api.FixedAssetIntake`, `sales.api.FixedAssetSales`), the caller refuses the document that needs it, and its own tests wire a stub.
  - Every void of a document or a manual entry calls `ledger.api.refuseVoidByAuthor` (BR-APR-007, `JRN_VOID_BY_AUTHOR`); a record that posts no entry takes a document name of its own.
  - A document type whose lines copy another entry's lines declares it (`copiesDebits`, `copiesCredits`, `copiesAllLines`); only the copied lines are exempt from the active-account and required-dimension checks (BR-JRN-015, BR-JRN-016, BR-JRN-021).
  - A module that adds an approval subject type adds its plan to `approval.api.ApprovalPlans`.
  - Each upper module answers its own month's checks through `ledger.api.PeriodCloseChecks`, every one each time with its count, 0 when it passes (how: `usecase/UseCase-PER.md`, "The close checks").
  - **Every new table with `tenant_id` is claimed in its module's `export/<Module>ExportPart`, or `ExportCoverageTest` in `app` fails.** A job is a `JobHandler` registered by type and enqueued with `Jobs.enqueue` in the caller's transaction. A file's owner module declares each part's policy and serves its endpoints (`platform.api.files.FileStorage`, ADR-0019).
  - `reporting`'s dashboards take their figures from their owners' `api` and never copy their SQL, so each figure has one home; it reads the tables of the modules below directly only as the books need (the purchases book reads `supplier_invoice` and its lines, never `supplier`). A screen that combines modules is served by `reporting` so that no edge between feature modules is needed (`reporting.rep.IntegrationsCentre`: no `integrations -> treasury` edge). The company's cash is one set, `treasury.api.CashAccounts` (every posting account under 111), read by the home page, the boards and the cash-flow statement.
  - A reading rule for `reporting.fin`: every reader of operations (income statement, results by dimension, business-line matrix, monthly results) excludes closing lines (`NOT l.closing`), while the balance sheet, the trial balance (with its "Cierre" columns), the general ledger, the chart's balances and `AccountRepository.netBalance` count them. Under a dimension filter the balance sheet, the trial balance and the changes in equity leave the closing lines out (`PostingBalance.operationsOnly()`, BR-FIN-015): the closing's line to `YEAR_RESULT` carries no dimension, so earlier years open by computation (BR-FIN-007).
  - An employee's payment and advance are served at `/api/v1/employee-payments` and `/api/v1/employee-advances`, so the supplier endpoints never meet a row with no supplier (the table is shared, and the supplier lists filter `payee_kind = 'SUPPLIER'`).
  - **Lock orders** (several rows of one kind are locked in id order; a lock earlier in a list is taken before a later one):
    - A customer is locked (`Customers.lock` `FOR NO KEY UPDATE`, `share` `FOR SHARE`) before anything that references it; `partners.api.CustomerContracts.shareContracts` takes the contract `FOR SHARE`, never before the customer's write lock. A supplier is locked (`Suppliers.lock`) by every writer of its payables and every stop, shared before a product; the supplier before its advances everywhere.
    - Postings: an entry is locked with `Postings.lockEntry` (`FOR NO KEY UPDATE`) after the document and before the reconciliation; `Postings.checkVoid` locks the document's live entries `FOR NO KEY UPDATE`; a posting holds its period `FOR SHARE`. A purchase's products are locked in id order and each one's inventory account fixed (`ItemAccounts.fixInventory`) before the entry posts. The statements of an account are locked in ascending month order.
    - Year closing: the closing row, the year's periods `FOR NO KEY UPDATE` in month order, the posting. Cash deposit: the session, then the deposit. Profiles (`auth`): the company's user-change advisory lock, the profile row `FOR NO KEY UPDATE`, the users' rows.
    - Supplier invoice: the supplier, the advance it applies, the counters (a bulk takes every supplier first and the counters year by year); a foreign one: the supplier, the rate `FOR SHARE`, the counters; of an import file: the supplier, the rate `FOR SHARE`, the file `FOR SHARE`, the counters; an advance applied on a file's invoice: the file `FOR SHARE` before the advance. A rate's void: the rate `FOR UPDATE`, then `ExchangeRateHolds`. A payment's approval reads the role `ADVANCES` through `SystemAccounts.accountForShare`.
    - An advance's refund: the advance, the bank, the statement line, the account and branch `FOR SHARE`, the reference, the RAN number, the posting, the match. A payment to SAT of a DUCA: the DUCA, the bank `FOR SHARE`, the registry, the `PSA` counter.
    - Supplier credit note: the cited invoice `FOR NO KEY UPDATE`, the supplier, the NCC counter, the products, `Postings.post`, the inserts; its void: the note, the invoice, the supplier, `Postings.voidFor`, the stock undo; an invoice's void reads its live notes after the supplier lock, and a debit note's record reads its cited invoice unlocked under the supplier lock. Regularisation notes: a payment locks its sources (regularisation notes, then credit notes) before its invoices, supplier and advances; a note's approve and void: the note, the supplier, the posting; a payment's approve, void and reject in the same order.
    - Late cost after an import file's close: the invoice insert, the products (inside `StockEntries.onHand`), the ledger; its void: the invoice, `Postings.voidFor`, the stock. Import close approval: the file `FOR NO KEY UPDATE`, the round, the file's invoices, DUCA and attached advances `FOR SHARE`, the products, `Postings.post`, `StockEntries.importClose`; recording the DUCA: the stored rate and the role accounts `FOR SHARE`, post, insert; its void: the file, the DUCA, the reversal.
    - Employee advance and expense report: the employee where a supplier would be, then the advances; the report, its round, the advance, the posting. Petty cash: the fund after the document's own row, its party and its advances, before the posting; payments: the invoices, the employee, the advances, the funds, the posting; reports: the report, its round, the fund, its vouchers, the posting; a voucher's record and discard lock the fund.
    - Payroll (one order, `PayrollLotService.lockLotsOf`): the period `FOR NO KEY UPDATE`, the run `FOR NO KEY UPDATE`, the run's held cases one at a time, the run's lots in id order, a settlement's paid advances behind its carry `FOR SHARE`, the lines' employees (`Employees.lockAll`, id order), the `LOT` counter, the loans and applications, the bank account, the bank references, the posting, the row written. A lot's payment and void, a case's release and a return's lot drop take them so; a closed run's legacy payment (no lot): the period, the run, the entry, the payment. Contributions: the month's periods, the bank account (`markUsed`), the posting, the payment. A run's approval takes the run and the engine's step; a zero-net run closes with its PL entry after them; no run takes a lock on a sale or a customer.
    - Movements, entries: the period `FOR SHARE`, `payroll.employee-code:<tenant>` (Alta), the file or the personnel control `FOR UPDATE`, the movement, declaration, entry; approval: files, movements by id. Run create, recompute and an advance's cut hold the period `FOR NO KEY UPDATE`.
    - Billing: generation takes a transaction-level advisory lock, reads the contracts unlocked, then `VerifiedHours`, then the customers `FOR SHARE`, then the FM number, then writes (never `VerifiedHours` after a customer lock); an emission: the pre-invoice `FOR UPDATE`, `VerifiedHours.pendingDays`, the customer `FOR NO KEY UPDATE`, the contract `FOR SHARE`, the sale's own locks; a sale's void or the certifier's rejection: the sale, the pre-invoice it emitted, the customer.
    - Customer note: the note, its target sales, its target cargos, then the customer (a receipt: its debit notes in id order (`sales.rec.DebitNoteRows`), sales, cargos, the customer; a debit note's authorisation takes the note first); a fee's: the return, the movement `FOR SHARE`, the customer. Sale credit note's authorisation: the note, the sale, the customer, the approvals, the accounts, the products, the MAIN entry, the COST entry; its void's recorder: the note, the sale, the customer, the stock out, `Postings.voidFor`; a refund at a till: the sale, the customer, then the cash session `FOR NO KEY UPDATE`.
  - Association savings: the member `FOR NO KEY UPDATE`, then its savings rows (a record's create, and the balance check of BR-ASO-008, run under that lock); a void, keyed by the record, reads the member's id unlocked, locks the member, then re-reads the record `FOR UPDATE`, never the record first; the numbering's advisory lock comes after the member's.
  - Association loans: a quote takes the member `FOR SHARE` (the database's guard takes it too), then the company's loan advisory lock, then inserts; a change, a discard and the pagaré's issue take the loan `FOR NO KEY UPDATE` first, a change then the member `FOR SHARE`, the pagaré then the advisory lock; the credit's decision: the loan `FOR NO KEY UPDATE`, the member `FOR SHARE` (a favourable reception, an approval), the engine's round and step, the plan's instalments, then the advisory lock for `CT-` and `PG-`, then the loan's update; the release: the loan `FOR NO KEY UPDATE`, the member `FOR SHARE`, the pagaré's file row, the round `FOR SHARE`, the signature row (written before the engine is asked), the engine's step, and for the second signature the advisory lock for `PR-` and `SD-`, then the loan's update; the disbursement: the loan `FOR NO KEY UPDATE`, the member `FOR SHARE`, the bank account (`BankAccounts.markUsed`; its read and the receivable account's are unlocked), the bank reference's claim, the advisory lock for `DS-`, `Postings.post`, the disbursement's insert, then the loan's conditional update; its void: the loan id read unlocked, the loan `FOR NO KEY UPDATE`, the disbursement `FOR NO KEY UPDATE`, `Postings.voidFor`, a transfer's reference release, the disbursement's update, then the loan's update.
  - Advisory locks in use (`0x4242_` keys): `0001` housekeeping, `0002` the balance check, `0003` the period pass, `0E16` the Banguat fetch; the association's member numbering, `pg_advisory_xact_lock(hashtextextended('association.member:<tenant>', 0))` (`AssociationMemberService`, BR-ASO-003; conflict #55) and its savings' numbering, `pg_advisory_xact_lock(hashtextextended('association.saving:<tenant>', 0))` (`AssociationSavingService`, `AH-NNNNNN`, taken after the member's row lock; conflict #55) and its loans', `pg_advisory_xact_lock(hashtextextended('association.loan:<tenant>', 0))` (`LoanNumbers`, the folio `SC-`, the contract `CT-`, the pagaré `PG-NNNNNN`, the loan `PR-` and the order `SD-`, one lock for the six series (the disbursement's `DS-NNNNNN` too), taken after the member's and the loan's row locks; conflict #55); the company's `auth.user-changes:<tenant>` (profiles); the budget year's, `pg_advisory_xact_lock(hashtextextended('reporting.budget-year:<tenant>:<year>', 0))` (`BudgetService.lockYear`, not a `0x4242_` key), taken by a version's creation and approval, a segment's creation, replacement of its lines and approval, and a reservation's creation and release (a reservation's release: the reservation `FOR NO KEY UPDATE` first, then the year); and the transaction-level locks named above.
- **Same transaction goes down.** Posting, numbering, approval and `AuditWriter` are direct calls to a lower module. The open-period check lives only in `ledger` posting; a feature never repeats it.
- **Needing something from above:** declare an interface in your own `api` package and let the upper module implement it (`sales.api.FelCertifier`, implemented in `integrations`), or publish an event after commit.
- **No feature code in `kernel`, `platform` or `app`.** `test-support` never depends on a feature module.
- **One owner per table** (the "Entities" table of the use case); only the owner writes it. Others call the owner's `api`.
- **Error codes and permissions:** each module has its own enum implementing `kernel`'s `ErrorCode` and its own permission constants; generic codes live in `platform`. The registry test in `app` compares them with `ERROR_CODES.md` and `PERMISSIONS.md`.
- **Tests:** `api` tests live in the module they test, on the shared Testcontainers instance and the base class from `test-support` (do not declare your own container or `@DynamicPropertySource`). `app` holds only smoke, OpenAPI snapshot, architecture and registry tests.
- **Persistence:** JPA with `ddl-auto: validate` for a module's resources; `JdbcClient` for report and keyset queries, for the database functions and for rows that are not resources (sessions, tokens, the audit log, idempotency keys, number counters) and for append-only or guarded records whose writes need a lock order and a conditional update (accounting periods, the journal: `ledger.per`, `ledger.jrn`). The dimension values (`org.dim`) are five tables of one shape, one per kind for the database's sake (ADR-0015), served by one class with `JdbcClient` and table names taken from an enum, never from the client. A guarded record keeps its invariants in database triggers and checks as well, and its tests break each one. The plain SQL of the ledger, numbering, idempotency, the audit writer and the reports was reviewed for security and performance (`docs/reviews/2026-11-18-plain-sql.md`, `docs/reviews/2026-11-19-reports-sql.md`); the reports' and dashboards' SQL is measured at volume by `ReportPlanTest` (`UseCase-REP.md`, "Volume plan"), and every dashboard tile, line and section passes one permission gate, `reporting.rep.mayRead` (BR-REP-008). Every other module's stores (the list is in `MODULE_API.md`) are plain SQL too: each writes with a lock and a conditional update, and the stock's balances and costing are database triggers (`V20261121120100__inv_stock.sql`) every future writer shares.
- The architecture tests in `app` (`ModuleDependencyTest`, `ModuleEncapsulationTest`) fail on: an edge the table does not allow, an `api` dependency, a test that reaches a module above its own, a module missing from the table or from `settings.gradle.kts`, a file outside its module's package, a public declaration outside `api`, a Spring or JPA import in `kernel`, and a controller, service, repository or entity in `app`. `kernel` and `test-support` are public as a whole. Modules hold Kotlin only (a `src/main/java` directory fails the test), and a module dependency is always written `implementation(project(":modules:<name>"))`, the one form the test reads. "No feature code in `platform`" is only partly mechanical: Gradle keeps it from importing a feature module, the rest is review.
- Declare a dependency in a module's `build.gradle.kts` when the code first needs it, not in advance: an unused edge only makes more tests rerun.

## Writing an endpoint

The first slice is the pattern: `auth` (`AuthController`) and `ledger.coa` (`AccountController`). The pieces are in `platform`'s `api` package.

- **Access:** every controller method carries exactly one of `@RequiresPermission("<code>")`, `@AuthenticatedOnly` or `@PublicEndpoint`. The application does not start without it, or when the code is not declared by a `PermissionCode` enum that the module publishes through a `PermissionCatalog` bean. The checks run in the order of `usecase/UseCase-AUTH.md`, "Every authenticated request". The session is a `CurrentSession` parameter of the method.
- **Tenant:** a request with a session is already bound to its tenant, so a plain `@Transactional` method is enough (read-only for a read). Never set the tenant yourself. Code with no session (sign-in, a job) uses `TenantTransaction`. A change of one person that must reach each of their companies at once (a password reset or change, ADR-0004 as amended 2026-11-20; the company switch, UC-AUTH-020, which ends the session in one company and starts one in another) uses `TenantTransaction.executeAcross`, one transaction that binds each company in turn; nothing else does, and its steps write through `JdbcClient`. A query outside a transaction sees no rows. A query still names the tenant in its own condition: the indexes start with it, and it is a second line behind RLS.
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
