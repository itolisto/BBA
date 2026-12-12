# UseCase-REP

## Module Overview

Management and tax reporting that is not one of the formal books and statements of `UseCase-FIN.md`. Every use case is a read, except the budget's (UC-REP-012..015, slice 18c), which write only this module's own two tables. Backend module `reporting`, package `com.bbacore.reporting.rep`; web area `reporting`, menu group "Reportes": `/reportes/libro-de-compras` ("Libro de compras", UC-REP-001) and `/reportes/resultado-por-dimension` ("Resultado por dimensión", UC-REP-002; the menu entries "Resultado por región" and "Resultado por línea de negocio" open it with `?tipo=regions` or `?tipo=business-lines`); since slice 11a-2 (built 2026-11-30) `/reportes/junta-directiva` ("Junta directiva", UC-REP-005; since ADR-0024, 2026-12-08, at `/tableros/junta-directiva` in the boards' full-screen frame, the old address redirecting) and `/reportes/centro-de-control` ("Centro de control", UC-REP-006), and the home page at `/` ("Inicio", UC-REP-003 with the card "Por atender" of UC-REP-004; "Web" below). The module reads the tables of the modules below it with its own read-only SQL and writes none of them (`backend/CLAUDE.md`, "Modules": `reporting` only reads the modules below it).

Written 2026-11-28, slice 11a-1 (user, 2026-11-28): UC-REP-001, the purchases book, and UC-REP-002, the result by dimension. `UseCase-FIN.md`, "Common to every report", applies to both: the CSV through `Accept: text/csv`, the print layout, `report.export`, and the common error flows (`AUTH_FORBIDDEN` with `report.read`, `QUERY_PARAM_INVALID`).

Written 2026-11-30, slice 11a-2 (the user's approved list and decisions of 2026-11-30): UC-REP-003, the home page with the company's key figures; UC-REP-004, the work waiting for the person ("Por atender"), a card of the home page; UC-REP-005, the board view; UC-REP-006, the control centre. They replace the prototype's Inicio Ejecutivo, Panel de Control, Gerencia, Junta Directiva and Centro de Control (parity below). The key figures' definitions and levels are BR-REP-006 and BR-REP-007, Draft until the accountant answers question 11a-2-A ("Questions for the accountant"). Who sees what: BR-REP-008. "Common to every report" applies to UC-REP-005 and UC-REP-006 for the print and the common error flows; none of the four has a CSV (their figures are the statements' and the lists', each with its own CSV where it has one). With them, the ledger stores each run of its weekly check of the stored balances (`balance_check_run`, `UseCase-JRN.md`, "The weekly balance check"), which UC-REP-006 shows.

Written 2026-12-01, slice 11b "charts" (the user's approval of 2026-12-01): UC-REP-007, the results month by month (`GET /api/v1/reports/monthly-results`, `report.read`; BR-REP-011), and the charts of five built screens: the card "Ventas y resultado por mes" on "Inicio" (UC-REP-003) and on "Junta directiva" (UC-REP-005) from UC-REP-007, the years and the regions of the board (UC-REP-005), the result by dimension (UC-REP-002), and the buckets of the two agings (UC-SAL-006, UC-PAY-005). The charts are our own SVG components of `@bba/ui`, `bba-column-chart` and `bba-bar-chart`, with no library (ADR-0008, amendment of 2026-12-01; the design system's `components.md`); what every chart does and what each page shows: "Web of slice 11b". No endpoint other than UC-REP-007 changes: each chart draws figures its page already reads.

Written 2026-12-08, slice 18c "budgets" (the user's approval of the 18c list, 2026-12-08, every recommendation accepted): UC-REP-010..015, UC-REP-023 and UC-REP-024 (the list's discard and rejection, split from UC-REP-013 and UC-REP-015 because a use case has one operation), the budget of a fiscal year, an annual amount per budgetable result account with its twelve months, kept in versions another person approves and that then freeze (c-46 b, c-110 b, c-111 b; BR-REP-014..018). The first use cases of this module that write: `reporting` owns the budget's two tables and writes nothing else (decision 1; `backend/CLAUDE.md`, "Modules", and ADR-0013 amended). Their approval is the engine's subject `BUDGET`, one step (ADR-0017, amendment 7). Revised with it: UC-REP-004 (a line for the versions to approve), UC-REP-006 (the `BUDGET` rounds), UC-APR-001 (the budget's plan) and UC-COA-003's web (the account card shows the annual amount in force, read only, decision 2). Web: "Presupuestos" in "Reportes" (`/reportes/presupuestos`, `budget.read`), after "Junta directiva", and the version's page (`/reportes/presupuestos/{id}`). Slice 18d compares it with the books.

Written 2026-12-08, slice 18d "budget against actual" (the user's approval of the 18d list, 2026-12-08: decisions 1 and 3 as recommended, decision 2 changed to net sales on both sides of the board's tile): UC-REP-016, "Presupuesto y ejecución" (`GET /api/v1/reports/budget-execution`, `budget.read` and `report.read`; BR-REP-020), per account and month of a range of one year, the original, the budget in force, the actual and the variation; and the budget beside the actual on two built screens (c-112 b; BR-REP-021): the board's tile "Presupuesto de ventas netas" (UC-REP-005's `budget`) and the monthly results' budget of net sales and result (UC-REP-007's `budget`, drawn by the card "Ventas y resultado por mes" of "Inicio ejecutivo", UC-REP-003, and of the board). Every budget figure is `null` without `budget.read` (BR-REP-008 revised). Pure reads: no migration, no new permission or error code. UC-REP-017 is left spare: one account's months are UC-REP-016 with `accountId` (A2). Web: "Presupuesto y ejecución" in Reportería (`/reportes/presupuesto-y-ejecucion`), after "Presupuestos" ("Web of slice 18d").
Written 2026-12-08, slice 18b "the boards" (the user's answers of round 7 of the V231 review, N-16 a, F-1 b, F-2 a, F-3 b, F-4 c, R-16 b, R-17 a, R-18 c, and the 18b list's three decisions): the five boards of V231's full-screen frame, each over a year and an optional month (BR-REP-024). UC-REP-003 "Inicio ejecutivo" and UC-REP-005 "Junta directiva" are revised; UC-REP-008 "Panel de control" (`GET /api/v1/reports/panel`), UC-REP-009 "Gerencia" (`GET /api/v1/reports/management`) and UC-REP-018 "Rentabilidad por línea de negocio", the business-line matrix (`GET /api/v1/reports/business-line-matrix`, with its CSV), are new, all `report.read` but UC-REP-003, each part by its own code (BR-REP-008). UC-REP-002 gains `netSales` on its rows and totals, UC-REP-007 `grossProfit` and `operatingResult` on its months. The rules: BR-REP-012 (the Panel's four counts), BR-REP-013 (Gerencia's interpretations), BR-REP-023 (the matrix's 13 rows), BR-REP-024 (the period), and the revised BR-REP-005..008 and BR-INV-004. No table, no code, no permission. The menu's "Resultado por línea de negocio" opens the matrix since then. Profitability by customer is dropped (user, 2026-12-08, R-16 b): the matrix takes its rail slot. The Junta's budget card is 18d's, read as 18d built it (`rep.BudgetReads`, `BoardService.budget`; the port `BoardBudgetSource` this slice designed is not needed since 18d's merge, 2026-12-08). Ids UC-REP-010..017 are 18c..18e's.

**Why `reporting` serves the purchases book.** The precedent is the sales book. UC-SAL-005 is written in `UseCase-SAL.md`, but `reporting` serves it: it reads the `sale` table directly (`reporting.fin.SalesBook`), and its api tests live there. The inventory book (UC-INV-007) works the same way. The purchases book follows them. It reads `supplier_invoice` and `supplier_invoice_line` directly; the supplier's NIT and name are the invoice's copies (D3), so it does not read `supplier`. It needs no `purchasing.api` (the edge `reporting` → `purchasing` is in the module table; reads only). Its id is UC-REP-001 because this slice opens the module's file. The sales book keeps UC-SAL-005: ids are never moved.

Not written yet, with where each belongs:

- Deferred by the user (2026-11-28, again 2026-11-30 and 2026-12-01), with no slice yet: sparklines on the tiles of "Inicio", and the payroll's coverage bars (UC-PRL, UC-BIL, not started; the prototype's `btBillingPanel` L8564 is static); the cash flow statement (the prototype's reads legacy cash accounts that the V41 chart does not have, BR-TRE-001); the board's semáforo and a light on "Inicio" (c-112 c, not chosen by the user, 2026-12-07; the board's budget tile and the budget on the monthly charts are slice 18d's, UC-REP-005 and UC-REP-007; the semáforo exists only in the superseded `renderBoard` L2646-2647); a comparison of years before 2026 (no data before 2026-01-01: the board compares the years the company has opened from 2026, UC-REP-005).
- The balance sheet by dimension (the rest of the review's P8): deferred again by the user (2026-11-30), with no slice. Balance-sheet lines rarely carry a dimension, so such a statement would be mostly "Sin asignar"; it waits for the accountant's answer to question 11a-2-B. UC-REP-002 answers the result by dimension. The changes in equity by dimension, the income statement by dimension and the general ledgers by dimension were built by slice 18g (2026-12-12, BR-FIN-016, UC-FIN-003, UC-FIN-004, UC-FIN-006, UC-FIN-010) under the standing decision of 2026-12-11.
- The thresholds of the key figures as company settings (BR-REP-007): later, with the company profile; fixed for every company until then (user, 2026-11-30).
- A notice of low stock (an email or a message): later, with no slice. The count of products low at a branch is a line of "Por atender" (UC-REP-004, BR-INV-004).
- The Panel de Dirección (`corrPanelDireccion` L4480-4487): its monthly income columns are UC-REP-007 since slice 11b (2026-12-01; the table "Charts (slice 11b)"), and its budget columns the budget by month of UC-REP-007 since slice 18d (c-112 b); its "endeudamiento" (liabilities ÷ assets, at most 60 %) stays out (user, 2026-11-30 and 2026-12-01), with no slice.
- The legal folios: the folios SAT authorises for the purchases and sales books (SAT-7121) and those the Registro Mercantil authorises for the commercial books. They wait for the law to be researched (BR-REP-001, BR-REP-002). Until then each book's print shows its page numbers.
- A comparison of the purchases book with the DTEs received from SAT (the V46 note at L12319): later. The received DTEs are `integrations`' (UC-INT-001..006), and a DTE row already records which invoice recorded it.

## Entities

Read only, except the budget's two tables (slice 18c, below: "Slice 18c: the budget"). The books and reports read:

| Table | Owner | Used for |
|---|---|---|
| `supplier_invoice`, `supplier_invoice_line` | purchasing | The purchases book: the month's live invoices and their lines' bases by kind |
| `supplier` | partners | Not read by the book: the invoice carries its supplier's NIT and legal name as copied at recording (decision D3, `UseCase-PAY.md`, "What slice 11a-1 adds") |
| `journal_entry_line` | ledger | The result by dimension: the lines of families 4, 5 and 6 with their four dimensions |
| `account`, `accounting_period` | ledger | Each line's family and code for the sections of BR-FIN-004; the months of the range |
| `region`, `branch`, `cost_center`, `business_line`, `project` | org | The rows of the result by dimension; a line's region through its branch (BR-ORG-001) |

**Queries and the index that serves each:**

- **Purchases book, rows** (UC-REP-001): the tenant's invoices with `status = 'CONTABILIZADA'` and `invoice_date` in the month, ordered by `invoice_date, number, id`. Served by the existing `supplier_invoice_date_idx (tenant_id, invoice_date, number, id)`: a range scan of the month with the status checked on the row. A company records a few thousand invoices a year, so a month is a few hundred rows and few of them are voided. No new index. If the plan measured at build says otherwise, the fallback is a partial index `supplier_invoice_book_idx (tenant_id, invoice_date, number, id) WHERE status = 'CONTABILIZADA'`, the shape of `sale_book_idx`. Each page's lines are summed by kind per invoice through the primary key of `supplier_invoice_line` `(tenant_id, invoice_id, line_no)`. The supplier's NIT and name are the invoice's copies (D3): `supplier` is not read.
- **Purchases book, summary**: the same range with the same join to the lines, aggregated in SQL over the whole month.
- **Result by dimension** (UC-REP-002): the tenant's journal lines dated in the range (an entry's date lies in its period, so these are the lines of the range's periods) whose account is in families 4, 5 and 6, summed by the value of the chosen kind (the branch's region for `regions`) and by the section of BR-FIN-004 the account falls in. **The stored balances cannot answer it.** `account_period_balance` carries no dimension (ADR-0015 left statements by dimension, its P8, to the first report that needs them, "decide with the first report"), so the query reads the lines. No existing index serves it well. The four partial indexes of `V20261120170200__jrn_line_dimensions` have no period and leave out the lines with no value, which are exactly the "Sin asignar" row. `journal_entry_line_account_book_idx (tenant_id, account_id, entry_date, posting_seq, line_no) INCLUDE (entry_id)` gives one range per result account, but every line then needs a heap fetch for its amounts and dimensions. **The index this query needs:** `journal_entry_line_result_idx (tenant_id, period_id, account_id) INCLUDE (branch_id, cost_center_id, business_line_id, project_id, debit, credit)`. The range would be a list of period ids (the measured alternative, not built), and an index-only scan would read every line of those periods, the account joined to the chart (364 accounts) for its family. It is a new index on the hottest table, so it lands only if the measurement below says it must. **As built (no new index, user 2026-11-30):** the query reads the lines of the range's dates (an entry's date lies in its period, so these are exactly the periods' lines) joined to the chart for the family; the planner reads them through `journal_entry_line_account_book_idx` (one range of dates per result account) or with a sequential scan of `journal_entry_line`, by its own estimate. The measured figures and the decision: below.
- **Volume plan, measured at build** (as UC-FIN's was, `docs/reviews/2026-11-19-reports-sql.md`). Volume: three years of a busy tenant (360 000 entries, 720 000 lines; half of the lines on accounts of families 4 to 6; every result line on a branch, three in four on a cost centre and a business line, one in ten on a project; 9 branches in 4 regions, 6 cost centres, 7 business lines, 20 projects). Parallel workers off, as the application role, in `ReportPlanTest` (`scripts/verify.sh --full`). Measure:
  1. The read for a whole year, for one month and for each kind, first through `journal_entry_line_account_book_idx` (no new index), then through `journal_entry_line_result_idx`. The budget is the list budget of 60 ms (`docs/reviews/2026-11-19-reports-sql.md`).
  2. Only if the index is needed: the posting cost it adds, with `JournalPostingCostTest` (2-line and 500-line entries, 1, 8 and 32 posters), against ADR-0015's gate of +15 %. That gate is already exceeded for 500-line entries, which the user accepted on 2026-11-20.
  3. If the read fails its budget with the index too, or the index fails the posting gate: stored balances per account, period and value of each kind (ADR-0015's P8, option 1). They take one more upsert per line and kind, and they are an amendment to ADR-0015 that the user decides at build, not here.

  The measured figures and the choice go into the migration's header, if one is needed, and into this section.

  **Measured 2026-11-30 (slice 11a-1, stage 2).** `ReportPlanTest`, "the result by dimension and the purchases book" (`-PvolumeTests`; `EXPLAIN (ANALYZE, BUFFERS)`, warm, as the application role, tenant bound, parallel workers off), the volume above loaded by `RepVolume` (720 000 lines, 360 000 of them on families 4 to 6). The statement measured is the one the service runs: the lines of the range's dates (an entry's date lies in its period) joined to the chart, summed by the kind's column and the account.
  1. Through the existing indexes. A month, each kind: 3.8 to 6.2 ms (a nested loop over the 164 result accounts on `journal_entry_line_account_book_idx`). A whole year, each kind: 55 to 71 ms over four runs, the planner choosing a Seq Scan of `journal_entry_line` (the table held only this tenant's lines); with sequential scans off, the year through `journal_entry_line_account_book_idx` (a bitmap scan of the year's 240 000 lines, half of them balance-sheet lines dropped by the join) took 49 to 55 ms. The year fails the 60 ms budget under the planner's own choice and passes at 82 to 92 % of it when forced through the index.
  2. With `journal_entry_line_result_idx` (tenant_id, period_id, account_id) INCLUDE (branch_id, cost_center_id, business_line_id, project_id, debit, credit), migration written and not applied (parked outside `db/migrations`), the statement taking the range's period ids: a year 28 to 33 ms, a month 2.6 to 3.1 ms, an Index Only Scan with 0 heap fetches. Its posting cost, `JournalPostingCostTest`, three runs without the index and three with it (single runs vary by more than the gate): the medians of a 2-line entry within -7 % to +6 % at 1, 8 and 32 posters; of a 500-line entry +1 % to +5 % at 1 poster and -15 % to +14 % at 8 and 32 (noise as wide as the gate); the WAL of a 2-line entry +7 % to +8 %, of a 500-line entry +18 % (four dimensions) to +21 % (none).
  3. Not built: the stored balances per dimension (step 3, an amendment to ADR-0015).

  **Decision: no index (user, 2026-11-30).** The month is well inside budget; the year takes 55–71 ms, over the 60 ms list budget on some runs, accepted for a report read now and then; the index and its posting and WAL cost are recorded here for when a tenant's year read grows. The service runs the statement of 1; `ReportPlanTest` asserts the month and records the year without asserting it. The proposed migration was not added to `db/migrations`. The purchases book: the first page of a month 0.16 ms and the month's summary 2.4 ms at 1 250 invoices a month, both through `supplier_invoice_date_idx`, so no partial index.
- **Values of a kind**: the dimension table of the kind through its unique `(tenant_id, code)`. These are tens of rows (ADR-0015).

Each report reads one snapshot (`REPEATABLE READ`, read only), so its rows and its totals agree.

### Slice 11a-2: what the dashboards read

Still no table of this module. The weekly check's runs are the ledger's (`balance_check_run`, below), written by its job and only read here.

| Table | Owner | Used for |
|---|---|---|
| `account_period_balance` (C-001), `journal_entry_line`, `account`, `accounting_period` | ledger | The key figures at a date (UC-REP-003, UC-REP-005): the stored balances of whole months and the lines of the date's month up to the date; the years a company has opened (UC-REP-005); the periods and their state (UC-REP-006) |
| `system_account` | ledger | The account the role `CASH` names (BR-COA-007), for "Caja y bancos" |
| `balance_check_run` (new with 11a-2, built with stage 1: `V20261130120000__jrn_balance_check_run`) | ledger | The last run of the weekly check of the stored balances and, when it failed, the last completed one (UC-REP-006; `UseCase-JRN.md`, "The weekly balance check") |
| `approval_round`, `approval_step` | approval | Not read directly (since slice 11a-2 stage 1, the coordinator's call 2026-11-30, so segregation is decided by the engine's own rule): the open rounds at their next step, with the bar of segregation of duties for the person, come from `approval.api.Approvals.open` (below) (UC-REP-004, UC-REP-006) |
| `purchase_order` | purchasing | Not read directly: the orders at review and at authorisation one person may take, with the level-3 bar (BR-PUR-001), come from `purchasing.api.PurchaseOrderApprovals` (below) |
| `purchase_order_revision`, `supplier_invoice` (slice 12c, the lines of 2026-12-07) | purchasing | Not read directly: the pending revisions and the invoices waiting for an authorisation one person may take come from `purchasing.api.PurchaseOrderApprovals.revisions` and `purchasing.api.WaitingSupplierInvoices.toAuthorize` (below), each starting from the engine's open rounds of its subject type and reading its rows by primary key (a handful per company: one pending revision per order at most, BR-PUR-010; an invoice waits days, not months), and the order's pending revision through `purchase_order_revision_pending_uq` |
| `bank_account` | treasury | Every bank account's ledger account, for "Caja y bancos" |
| `bank_statement` | treasury | The statements still open (UC-REP-006) |
| `customer_balance` (C-005), `supplier_balance` (C-004) | sales, purchasing | Receivables and payables at today: not read directly. `sales.api` and `purchasing.api` answer the total (below) |
| `stock_balance` (C-003), `stock_movement`, `product` | inventory | The stock's value at a date (UC-REP-003), as the inventory book reads it (UC-INV-007); the products low at a branch (UC-REP-004, BR-INV-004) |
| `sale` | sales | Sales pending certification, rejected, or with their cancellation pending (UC-REP-004, UC-REP-006) |
| `cash_session` | sales | Closes in review (UC-REP-004, UC-REP-006) |
| `dte_import_row` | integrations | Not read directly: the rows with an alert come from `integrations.api` (below) |

**Reads through a lower module's `api`** (new with 11a-2, built with stages 1 and 2; listed in `backend/CLAUDE.md`, "Modules"). `reporting` reads tables directly as the books need (`backend/CLAUDE.md`); these figures each have one home elsewhere, so it asks their owner instead of copying the SQL:

- `sales.api.ReceivablesTotal.at(asOf, today)`: what customers owe at a date (`today` the caller's, read once per request since the fix round of 11a-2). At today, the sum of `customer_balance.balance` (C-005); before today, the total of UC-SAL-006's aging at that date (BR-SAL-021), by that use case's own statement. The two agree at today (TC-SAL-009-19 asserts it).
- `purchasing.api.PayablesTotal.at(asOf, today)`: what the company owes suppliers at a date (`today` as above). At today, the sum of `supplier_balance.balance` (C-004); before today, UC-PAY-005's total at that date (BR-PAY-007). They agree at today (TC-PAY-010-07).
- `integrations.api.ReceivedDteAlerts.byBatch()`: the batches with rows whose `alert` is set and how many, by UC-INT-003's analysis (BR-INT-004) run once over the candidate rows of the batches imported in the last 90 days (user, 2026-11-30: on or after today in Guatemala less 90 days, by the application's clock; the answer carries that first day, `since`, and an older batch is not read). A candidate is a row that can carry an alert, that is every row but a discarded one and a `REGISTRADA` one whose invoice is live and whose DTE SAT still shows valid (those analyse as `DESCARTADA` and `REGISTRADA`, which carry none; "The row analysis", `UseCase-INT.md`). So the candidates are the rows `PENDIENTE`, the rows with `sat_status` `ANULADO`, and the `REGISTRADA` rows whose invoice was voided (they analyse again, and may be a `DUPLICADA` that differs). The batch's own page counts the same rows (`counts.alert`, UC-INT-003). The voided invoices come from `purchasing.api.SupplierInvoices.voided(since)` (added at build; since the fix round of slice 11a-2, 2026-11-30, cut to the invoices voided at or after the window's first instant, the one the batches are read from: a window row's invoice is created by that row's own record, UC-INT-004 and UC-INT-005 recording it and linking it in one transaction after the batch's import, and the link needs it live at commit, so it was voided after the window opened; before the cut the read returned every voided invoice of the company since its start).
- `ledger.api.PeriodHolds` (since slice 11a-2 stage 2, Claude's choice at build): what holds each period's close (UC-REP-006 `periods.holds`) is asked of the holders the period close itself asks (sales' pending sales, its cash sessions in review), so the count is the refusal `PER_DOCUMENTS_PENDING` by construction (TC-REP-006-02), not a second copy of BR-PER-005 in `reporting`.
- Since 2026-12-07 (slice 12c's two lines, user): `purchasing.api.PurchaseOrderApprovals.revisions(actor, mayReview, mayApprove, mayApproveUnlimited)` and `purchasing.api.WaitingSupplierInvoices.toAuthorize(actor)`, built the same way and tested in `purchasing` against the endpoints (TC-REP-004-09, TC-REP-004-10).
- `approval.api.Approvals.open(types, actor)` and `purchasing.api.PurchaseOrderApprovals.pending(actor, mayApproveUnlimited)` (added at build, slice 11a-2 stage 1): the open rounds of the subjects at their next step, each with the reason segregation of duties bars the person from it (BR-APR-002), by the very rule the engine's steps apply, so `reporting` does not re-derive segregation in SQL; for purchase orders, the review and the authorisation counts with the level-3 bar of BR-PUR-001. Each subject's count was tested in its own module against what its endpoints accept from the person. They count segregation and the level only: an endpoint may still refuse a counted item for a fact of the document (a supplier or customer not qualified, an order's supplier not active), not of the person.

**Queries and the index that serves each** (each measured at build, below):

- **The key figures at a date** (UC-REP-003; UC-REP-005 at a year's end). A balance at `asOf` is the stored balances (C-001) of the periods before `asOf`'s month, through the primary key `(tenant_id, period_id, account_id)`, plus the lines of `asOf`'s month dated on or before `asOf`. The lines come one range per account through `journal_entry_line_account_book_idx (tenant_id, account_id, entry_date, posting_seq, line_no)`, as UC-REP-002's month (3.8 to 6.2 ms for 164 result accounts, measured 2026-11-30). When `asOf` is the last day of its month, no line is read. The result's sections take the periods of `asOf`'s year only (BR-FIN-007). Groups 11, 113 and 21 and the cash accounts take the periods of every year. No new index.
- **The cash accounts**: the account `system_account` names for `CASH` (its unique `(tenant_id, role)`), and the ledger accounts of every bank account, active or not, through `bank_account_ledger_account_idx`. Each account counts once: an inactive bank account may share a ledger account with an active one, since `bank_account_ledger_account_uq` holds only `WHERE active`.
- **The stock's value at a date**: at today, the sum of `stock_balance.value` (C-003; thousands of product and branch pairs at most). Before today, for each pair of `stock_balance`, the `balance_value` of its last movement dated on or before the date (the highest `sequence`), through `stock_movement_book_idx (tenant_id, product_id, branch_id, movement_date, sequence)`, one backward probe per pair. That is UC-INV-007's reading. No new index.
- **The open rounds and their next step** (UC-REP-004, UC-REP-006), read by `Approvals.open`: the tenant's rounds with `status = 'OPEN'` through `approval_round_one_open_uq (tenant_id, subject_type, subject_id) WHERE status = 'OPEN'`, their steps through `approval_step_round_idx (tenant_id, round_id, occurred_at, id)`, in one statement; a purchase order's status and level through its primary key, by `PurchaseOrderApprovals`. A company has tens of open rounds. No new index.
- **Cash closes in review**: `cash_session_review_idx (tenant_id, close_date) WHERE status = 'EN_REVISION'`.
- **Sales pending certification or cancellation**: `sale_fel_open_idx (tenant_id, sale_date) WHERE fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE')`; by month for a period's holds (UC-REP-006).
- **Sales rejected in the last 30 days**: `sale_date_idx (tenant_id, sale_date, number, id)` over the 30 days, the status checked on the row. A month of a busy tenant is thousands of sales, and a rejection is rare. If the plan measured at build fails its budget, the fallback is a partial index `sale_fel_rejected_idx (tenant_id, sale_date) WHERE fel_status = 'RECHAZADO'`.
- **Open statements**: a tenant-led index of `bank_statement` (designed on `bank_statement_period_idx (tenant_id, year, month, id)`; measured, the planner takes `bank_statement_month_uq`), the status checked on the row (a handful of accounts times the months not yet closed).
- **The received DTEs' candidates** (`integrations.api.ReceivedDteAlerts`): the batches of the 90-day window through `dte_import_batch_created_idx (tenant_id, created_at, id)`, then their rows `PENDIENTE` or `REGISTRADA` and annulled in SAT by `batch_id`, which `dte_import_row_batch_key (tenant_id, batch_id, position)` serves. The third kind is read from the voided supplier invoices (few) through `dte_import_row_invoice_key (tenant_id, invoice_id)`, kept to the window's batches. **Proposed, only if the measurement asks:** `dte_import_row_open_idx (tenant_id, batch_id, position) WHERE status = 'PENDIENTE' OR sat_status = 'ANULADO'`, in an `integrations` migration. The analysis itself is UC-INT-003's: 23 statements whatever the number of rows, 30 ms for 2 000 rows (TC-INT-003-10).

  **Measured at build** (slice 11a-2 stage 1, 2026-11-30; a volume test kept out of the suite, since its rows flip other plan tests of `integrations`' shared container; `EXPLAIN (ANALYZE, BUFFERS)`, warm, as the application role, parallel workers off). The 10b volume, 60 batches of 2 000 rows, the 20 newest imported every 4 days (inside the window) and the 40 older from 100 days back. With the design's distribution (200 rows `PENDIENTE` in each window batch, every other row `REGISTRADA` on its own invoice, one in a hundred voided; 4 440 candidates in the window): the whole read 51 to 65 ms, of which the analysis 52 to 66 ms (purchasing's `ReceivedDteChecks.check` 44 to 47 ms); the window's batches 0.02 ms; the open candidates 12.8 ms (the planner scans the table, the window being a third of its rows here) or 0.8 ms with `dte_import_row_open_idx`; the voided invoices' rows 1.5 ms; `SupplierInvoices.voided` 9.0 ms at 120 000 invoices. With every row `PENDIENTE` (36 000 candidates in the window): 183 to 193 ms, the open candidates 26 ms through `dte_import_row_batch_key` (the index changes nothing). Before the window, the same company read 108 000 candidates in 503 to 542 ms. So the window bounds the read by the last 90 days' imports, and at the design's volume the read alone is at or near the 60 ms budget of the whole request, the analysis being most of it; the partial index would save about 12 ms of the scan and is not added (the user's decision).
- **Products low at a branch** (BR-INV-004): `stock_balance` joined to `product` by its primary key, where `minimum > 0` and `quantity <= minimum`, counted by product. That is the rows of UC-INV-006 with `low=true`, a few thousand pairs at most. No new index.
- **The periods of the year**: `accounting_period`'s unique `(tenant_id, year, month)`.
- **The last balance check**: `balance_check_run_latest_idx (tenant_id, ran_at DESC, id DESC)`, new with the ledger's table (`UseCase-JRN.md`).

**Volume plan, measured at build** (as slice 11a-1's, `ReportPlanTest` under `scripts/verify.sh --full`, `EXPLAIN (ANALYZE, BUFFERS)`, warm, as the application role, parallel workers off). The budget is the list budget of 60 ms for each request as a whole.

1. UC-REP-003 at a mid-month `asOf` and at a month's end, on the volume of 11a-1 (720 000 lines), with 3 000 product and branch pairs and 500 000 stock movements (the stock at an earlier date), and the two agings at an earlier date as UC-SAL-006 and UC-PAY-005 measured them. Since slice 18b stage 3 (2026-12-09) the page reads a year and an optional month: the last month stays held to the 60 ms budget, and the year to today (about 76 ms on the busy tenant) is recorded in `ReportPlanTest`, not asserted (user, 2026-12-09).
2. UC-REP-004 for a person who holds every code: 200 open rounds, 50 000 sales a month with 20 rejected in the last 30 days (then the fallback index if it fails), 5 000 DTE candidates over 20 batches (then `dte_import_row_open_idx` if it fails), 3 000 stock pairs.
3. UC-REP-005 for a year (UC-REP-002's year read, measured at 55 to 71 ms and accepted by the user on 2026-11-30 for a report read now and then). The board adds four statements of stored balances to it, so the board may pass the 60 ms budget by as much as the year read does. That is recorded, not asserted.
4. UC-REP-006 with the same volume as 2.

The figures and any index the plans ask for go into this section and into the migration's header. A new index on `sale` or `dte_import_row` goes to the user before it lands, as 11a-1's did. Slice 13b's `sale_book_date_idx`
(the sales book's DTEs of a month by the day booked, `V20261209001100__sal_sale_book_date`; measured in UseCase-SAL.md, "Indexes")
was approved by the user on 2026-12-08 with ADR-0023 amendment 3.

**Measured 2026-11-30 (slice 11a-2, stage 2).** `ReportPlanTest`, "the dashboards at three years of a busy tenant" (`-PvolumeTests`; written to `build/dash-plans.txt`), the clock at 2026-11-17 (a mid-month date). Volume: `RepVolume` (720 000 lines, 15 000 supplier invoices) plus `DashVolume`: 1 000 products at 3 branches (3 000 pairs) with 500 000 movements, 100 000 cash sales over the 60 days before today (50 000 a month; 20 rejected in the last 30 days, 20 more 45 days ago, 30 pending, 5 with their cancellation pending) and 200 000 earlier ones back to 2026-01-02 (the year's history; a sale takes no earlier date), 200 open rounds (a fifth of each subject), 20 000 closed cash sessions and 10 in review, 20 received-DTE batches of 250 pending rows (5 000 candidates) from 50 suppliers. Each request's service timed whole, warm, five runs (min / median / max), for a person holding every code. Not loaded, so not in these figures: credit sales and receipts (the sales are cash sales, so the receivables aging at an earlier date read none; UC-SAL-006 measured its total at 5.2 ms over 6 000 credit sales, "The returned cheques"), the purchase orders behind the 40 open `PURCHASE_ORDER` rounds (their primary-key reads return nothing), and bank statements (none: the open statements' count read an empty table). The payables aging at an earlier date read the 15 000 invoices:
1. UC-REP-003 at today (mid-month): 10.6 / 11.2 / 13.3 ms; at the last month's end (the two agings, the receivables one over no credit sale, and the stock at a date): 19.0 / 19.9 / 21.0 ms; at an earlier mid-month date: 21.6 / 23.3 / 24.1 ms. Asserted under 60 ms. The month's lines by account 6.0 to 7.3 ms (`journal_entry_line_account_book_idx`; the volume spreads a month's lines evenly over the accounts, about 46 an account to the date, so an account with tens of thousands of lines in a month would cost more, db-reviewer W2, not measured), the stock at today 0.3 ms, the stock at an earlier date (UC-INV-007's total, one probe per pair) 10.0 to 12.7 ms.
2. UC-REP-004 with every code: 45.5 / 47.8 / 69.0 ms, recorded: the received DTEs' read alone was measured at 51 to 65 ms in stage 1 and is accepted (the card loads in its own request); without the DTE codes 10.0 / 12.1 / 12.5 ms, asserted. The rejected sales of 30 days 6.9 to 7.9 ms through the 30 days' range of `sale_date_idx` (51 676 sales, the state checked on the row), with or without sequential scans; with only the 60 days loaded, the planner had read the tenant's sales whole in 8.2 to 11.9 ms. Under a fifth of the budget (rule 3), so the fallback `sale_fel_rejected_idx` is not needed; it costs one heap fetch per sale of the 30 days, so a tenant selling twice as much would reach that fifth. The sales pending 0.03 ms (`sale_fel_open_idx`), the cash closes in review 0.01 ms (`cash_session_review_idx`), the products low 0.5 ms.
3. UC-REP-005 for the current year: 56.1 / 57.1 / 59.1 ms, and 44.7 / 45.1 / 49.3 ms on a run with 11a-1's volume cases in the same container, recorded, not asserted (UC-REP-002's year read, accepted by the user on 2026-11-30).
4. UC-REP-006 with every code: 39.8 / 42.9 / 49.1 ms, recorded (the received DTEs' read); without the DTE codes 13.7 / 14.2 / 14.8 ms, asserted. The periods, the last check, the cash sessions in review and the open statements each under 0.05 ms.

No new index: neither `sale_fel_rejected_idx` nor `dte_import_row_open_idx` is needed.

**Counts.** Every count of UC-REP-004 and UC-REP-006 is a `COUNT` over a bounded set, read when a person opens the home page or the control centre. `db/CLAUDE.md`, "Counters", rule 2 decides it: each is per person or per permission (the approvals a person may take now, the cash closes they did not open), so no counter can hold it. The sets are bounded by work not yet done: open rounds, sessions in review, sales waiting on the certifier, DTE candidates, low pairs. The one exception is the rejected sales, which are bounded by their 30-day window and are the company's, not one person's: rule 2 does not decide them, rule 3 does, their count measured under a fifth of the budget (below; db-reviewer 2026-11-30, W1). The money figures are stored balances (C-001, C-003, C-004, C-005), as rule 1 asks. The prototype's candidate "pending approvals per profile" (`db/COUNTERS.md`) is decided by this: an aggregate, not a counter.

Each of the four use cases reads one snapshot (`REPEATABLE READ`, read only), so its figures agree with each other. The calls to the lower modules' `api` (sales, purchasing, integrations, approval, ledger) run inside it.

### Slice 11b: what the monthly results read

Still no table of this module. UC-REP-007 reads what the key figures read (slice 11a-2, above): `account_period_balance` (C-001), `accounting_period`, `account` and, for the date's month only, `journal_entry_line`, all the ledger's.

**Queries and the index that serves each:**

- **A month's sections** (UC-REP-007). For each month m of the year Y of `asOf`, from January to `asOf`'s month: the stored balances of the period (Y, m) (C-001), through `FinData.balances(Y, m, m)`, the read UC-FIN-004 itself runs (`accounting_period`'s unique `(tenant_id, year, month)`, then `account_period_balance`'s primary key `(tenant_id, period_id, account_id)`; a few hundred rows per month); its range is that month alone, and `StatementService.income` cuts it into the sections of BR-FIN-004. For `asOf`'s month, when `asOf` is not its last day, the month's lines dated on or before `asOf` instead, as `FinData.balancesAt` reads them for UC-REP-003 (one range of dates per account through `journal_entry_line_account_book_idx (tenant_id, account_id, entry_date, posting_seq, line_no)`, 3.8 to 7.3 ms at the volume of 11a-1, measured 2026-11-30). So at most 12 reads of the stored balances and one read of a month's lines; no new index. The service may instead read the year's stored balances once and split them by period, provided each month still goes through `StatementService.income` alone (the same sums; the measurement below decides). **Since slice 18d (the db-reviewer's W1, 2026-12-08)** the whole months come from one statement, `FinData.monthsOfYear` (January to `asOf`'s month of Y's stored balances, by month), each month still cut by `StatementService.income` alone, the same sums; the measurement is under "Slice 18d".
- The months come in calendar order, a fixed order, not a list (at most twelve).

**Volume plan, measured at build** (as slice 11a-2's, `ReportPlanTest` under `scripts/verify.sh --full`, `EXPLAIN (ANALYZE, BUFFERS)`, warm, as the application role, parallel workers off), on `RepVolume` (three years of a busy tenant, 720 000 lines): UC-REP-007 at a mid-December `asOf` (eleven whole months and the lines of December to the date, the most a request reads) and at December 31 (twelve months of stored balances, no line). **Budget, proposed:** the list budget of 60 ms for the request as a whole, asserted, as UC-REP-003's at a mid-month date (21.6 to 24.1 ms for one read of the stored balances to a date and one month's lines, measured 2026-11-30). If the twelve reads fail it, the single read of the year's stored balances split by period is measured and kept; the figures and the choice go into this section. No index is proposed.

**Measured 2026-12-01 (slice 11b, backend).** `ReportPlanTest`, "the monthly results at three years of a busy tenant" (`-PvolumeTests`; written to `build/monthly-plans.txt`), the clock at 2026-12-31, on `RepVolume` (720 000 lines, 2024 to 2026) with 20 small tenants. The service timed whole, warm, five runs (min / median / max): at 2026-12-15 (eleven reads of a month's stored balances and December's lines to the 15th) 30.3 / 31.1 / 37.9 ms; at 2026-12-31 (twelve reads of a month's stored balances) 28.8 / 33.6 / 36.7 ms. Asserted under 60 ms on the median. One month's stored balances 3.1 ms (each read also sums the earlier years' rows, as `FinData.balances` does for UC-FIN-004), December's lines to the 15th 4.4 ms through `journal_entry_line_account_book_idx`. The twelve reads pass the budget, so they are kept; the single read of the year split by period is not needed. No new index, no new statement: the month's lines are `FinData.MONTH_LINES_SQL`, which UC-REP-003 runs.

**Counts:** none. UC-REP-007 counts nothing; its figures are sums of the stored balances (C-001), as rule 1 of `db/CLAUDE.md`, "Counters", asks, plus at most one month of lines.

UC-REP-007 reads one snapshot (`REPEATABLE READ`, read only), so its months and its totals agree.

### Slice 18c: the budget

Owner: **`reporting`**, package `reporting.rep` (decision 1 of the 18c list, user 2026-12-08). Its first tables and its first migration (`rep_`). Both are under RLS with `tenant_id` on every row, and every cross-row foreign key carries `tenant_id` (`db/CLAUDE.md`, "Tenancy").

| Table | Owner | Used for |
|---|---|---|
| `budget_version` (new) | reporting | A year's numbered version: `fiscal_year`, `number` (unique per tenant and year), `status` (`BORRADOR`, `EN_APROBACION`, `APROBADA`, `REEMPLAZADA`, `DESCARTADA`), `based_on_id` (the version in force it copied, `null` when there was none), `reason` (required when `based_on_id` is set: a check keyed on the copy, not on the number, since a year's version 1 may be discarded), `current_round_id` (`approval_round`), `created_by`, `created_at`, `discarded_by`, `discarded_at`, `superseded_at`, the standard columns and `version` (`If-Match`). Never deleted. A version's `approvedAt` in the answers is its current round's closing time |
| `budget_line` (new) | reporting | `(tenant_id, version_id, account_id)` primary key; `annual` and `m01`..`m12` (`bigint` cents, each ≥ 0, `annual` > 0) with the check `annual = m01 + … + m12` (BR-REP-014). Twelve columns, not a child table of months: a row check holds the sum, where a child table would need a deferred trigger. Written with its draft and replaced whole (no standard columns of its own: the version carries who changed it and when) |
| `account` | ledger | A line's account: code, name, status, budgetable flag, role (posting) and family, through `ledger.api.Accounts` for a new line's check, and read with the lines for UC-REP-011 |
| `accounting_period` | ledger | The closed months of a modification (BR-REP-018) |
| `approval_round`, `approval_step` | approval | A version's rounds, through `approval.api.Approvals` |

**Indexes:**
- `budget_version_year_number_uq (tenant_id, fiscal_year, number)`: the year's list (UC-REP-010, sorted by number) and the next number.
- `budget_version_open_uq (tenant_id, fiscal_year) WHERE status IN ('BORRADOR', 'EN_APROBACION')`: one version in the works per year (BR-REP-015).
- `budget_version_in_force_uq (tenant_id, fiscal_year) WHERE status = 'APROBADA'`: one version in force per year; also the read of the version in force.
- `budget_version_based_on_idx (tenant_id, based_on_id)`, `budget_version_round_idx (tenant_id, current_round_id)`: their foreign keys.
- `budget_line` primary key: a version's lines, and one account's line in a version (UC-REP-010's `accountId`, 18d's reads); `budget_line_account_idx (tenant_id, account_id)`: its foreign key to `account`.

**Guards** (database; each broken as the owner role: TC-REP-013-07 the line guard, the unique indexes, the reason check and the discard; TC-REP-015-06 the status tied to the round):
- `budget_version_guard`, the transitions (BR-REP-015, BR-REP-016): inserted only `BORRADOR`, with the next number of its year, copying the year's version in force whenever there is one (`based_on_id`, read `FOR SHARE`; db-reviewer 2026-12-08); `BORRADOR → EN_APROBACION` names an `OPEN` `BUDGET` round of the version submitted by its creator, and needs a line at least (UC-REP-014 E5, db-reviewer 2026-12-08); `EN_APROBACION → APROBADA` needs that round `APPROVED`, and `EN_APROBACION → BORRADOR` needs it `REJECTED`; `BORRADOR → DESCARTADA` by the creator or a holder of `budget.approve` (`discarded_by`); `APROBADA → REEMPLAZADA` only when a newer version of the year is `APROBADA` at commit (a deferred check); every other change of status, year, number, `based_on_id`, reason or creator refused.
- `budget_line_guard`: no insert, update or delete unless the version is `BORRADOR`; the account a `POSTING` account of families 4, 5 and 6. Whether the account is active and budgetable is the application's check, on new lines only (a copy keeps its lines, BR-REP-014).

**Lock order:** a creation takes the year's transaction-level advisory lock (`BudgetService.lockYear`), then the year's version in force `FOR SHARE`; a change, the version (`FOR NO KEY UPDATE`, `If-Match`), then its round (ADR-0017, "Lock order"); on an approval, then the year's advisory lock and the year's version in force, so a creation never reads the year between the old version replaced and the new one approved (db-reviewer 2026-12-08). The approval sets the version in force `REEMPLAZADA` before the new one `APROBADA`, since `budget_version_in_force_uq` is a partial unique index and cannot be deferred. After the year's lock, the approval reads the year's periods `FOR SHARE` (all twelve, open ones too) and checks BR-REP-018 again on them, so no month closes between its check and its commit (db-reviewer of stage 4, 2026-12-08); the period close takes no budget lock, so the order has no cycle.

**Audit:** `budget_version.create`, `.update`, `.discard`, `.submit`, `.approve`, `.reject`, each with the version's year and number; a CSV of a version writes `report.export`.

**Counts:** none stored. `lineCount` on UC-REP-010's items is a `COUNT` over a version's lines by the primary key: a year has a few versions of at most a few hundred lines (`db/CLAUDE.md`, "Counters", rule 5). The approval line of UC-REP-004 and the subject of UC-REP-006 count open rounds as the other subjects do.

**Volume:** a version holds at most one line per budgetable result account (V41 has 364 posting accounts, about half of them in families 4 to 6), so a version's lines and the year's list are read whole by their indexes; no plan is measured for 18c. 18d's reads (a year's version in force and its original, by their unique indexes, and their lines by the primary key) are measured with 18d.

### Slice 18d: what the budget against the actual reads

No table, column or index. `reporting` (`reporting.rep`) reads its own `budget_version` and `budget_line` (slice 18c) and the ledger's `account_period_balance` (C-001), `accounting_period` and `account`, as UC-FIN-004 and UC-REP-007 do. No journal line is read beyond UC-REP-007's own month of lines: UC-REP-016 takes whole months, and the board's `actual` is `kpis`' net sales, already computed.

**Queries and the index that serves each:**

- **The year's approved versions** (UC-REP-016, UC-REP-005's and UC-REP-007's `budget`): `budget_version` of the tenant and year with status `APROBADA` or `REEMPLAZADA`, by number: `budget_version_year_number_uq (tenant_id, fiscal_year, number)`, a handful of rows. The version in force is the `APROBADA` one, the original the lowest number (BR-REP-017).
- **A version's lines** with their accounts: `BudgetService.lines`, 18c's read, by `budget_line`'s primary key `(tenant_id, version_id, account_id)`; at most one line per budgetable result account, a few hundred.
- **The actual** (UC-REP-016): the range's months of Y's stored balances in one statement, `FinData.monthsOfYear` (`FinData.MONTHS_OF_YEAR_SQL`: `accounting_period` by its unique `(tenant_id, year, month)`, then `account_period_balance` by its primary key `(tenant_id, period_id, account_id)`, one row per account and month, ordered by month, code and id), each month's rows what `FinData.balances(Y, m, m)` gives for the income statement's accounts without the years before (since the db-reviewer's W1 on stage 2, 2026-12-08: the twelve calls of `balances` each summed every earlier year). UC-REP-007 reads its whole months the same way since then; its month cut by `asOf` still reads that month's lines. Each posting account goes to its section by the income statement's classifier (`StatementService`), one definition for the actual and the budget lines.

**Volume plan, measured at build** (`ReportPlanTest` under `scripts/verify.sh --full`, `-PvolumeTests`, warm, as the application role, on `RepVolume`, 720 000 lines over 2024 to 2026, with a 2026 budget in force and its original of a line per budgetable result account written through the guards' valid path): UC-REP-016 over January to December of 2026 (since W1 one read of the year's twelve months, the most it reads), and UC-REP-007 at a mid-December `asOf` with the budget. **Budget, proposed:** 60 ms for each request as a whole, asserted on the median, as UC-REP-007's. No index is proposed.

**Counts:** none. Every figure is a sum of stored balances (C-001) or of a version's lines.

Each answer reads one snapshot (`REPEATABLE READ`, read only), so the budget and the actual agree.

**Measured 2026-12-08 (slice 18d, backend).** `ReportPlanTest`, "the budget against the actual at three years of a busy tenant" (`-PvolumeTests`; written to `build/budget-execution-plans.txt`), the clock at 2026-12-31, on `RepVolume` (720 000 lines, 2024 to 2026) with 20 small tenants, a 2026 version in force and its original of 123 lines each (every posting account of families 4 to 6 of the V41 chart). The two new statements: the year's approved versions 0.03 ms through `budget_version_year_number_uq`, the account of `accountId` 0.02 ms through `account_tenant_id_uq`. The services timed whole, warm, five runs (min / median / max): UC-REP-016 over January to December 40.9 / 43.2 / 47.2 ms, with `accountId` 35.4 / 38.8 / 45.3 ms (it reads the same twelve months); UC-REP-007 with the budget at 2026-12-15 39.6 / 41.9 / 43.9 ms and at 2026-12-31 34.5 / 38.1 / 41.2 ms. Asserted under 60 ms on the median. The board is recorded, not asserted, as it always was (UC-REP-002's year read, accepted by the user on 2026-11-30): with its tile 59.1 / 66.8 / 70.6 ms, without it 63.2 / 75.0 / 88.3 ms in the same run, so the tile's two reads of a few lines do not show above the noise. The machine was shared with other sessions' builds (load average near 36) during this run; a run under heavier load (near 90) measured two to three times more for every request, the board without its tile included. No index is proposed; the twelve reads of a month were kept here, as UC-REP-007's (superseded by the W1 fix below: one read of the year's months for both).

**Measured again 2026-12-08 (slice 18d stage 2 fix, the db-reviewer's W1).** The same test with the one statement of the year's months, `FinData.MONTHS_OF_YEAR_SQL`: 2.8 ms for 2 928 rows (twelve months of the busy tenant's result and balance accounts; at this size the planner hashes `accounting_period`'s 12 periods and the account's 364 rows against a sequential scan of the tenant's balances, 8 784 rows over the three years; the keys that would serve it at size are the period's unique index and the balance's primary key, not measured: the plan with sequential scans disabled was not taken). The services, five runs (min / median / max): UC-REP-016 over January to December 18.1 / 26.8 / 43.2 ms (43.2 median before), with `accountId` 8.9 / 11.7 / 16.1 ms (38.8 before); UC-REP-007 with the budget at 2026-12-15 18.6 / 20.3 / 26.7 ms (41.9 before) and at 2026-12-31 9.7 / 20.8 / 36.4 ms (38.1 before). The board, recorded: 96.0 / 104.1 / 121.0 ms with its tile, 86.3 / 121.9 / 273.8 ms without (it still reads UC-REP-002's year). The machine's load average was near 54 to 78 during the run. **The 60 ms assertion (W2)** runs only under `-PvolumeTests` (`@Tag("volume")`, `test-conventions.gradle.kts`), never in the ordinary gate, so it is kept; on a machine loaded as above a run measured two to three times more, so a failure there is read against the load before the plan.
### Slice 18b: what the boards read

Still no table of this module, and no new index. The five boards read what the key figures read (slice 11a-2, above) through `reporting.fin.FinData` and `StatementService`, the matrix reads the lines UC-REP-002 reads, and the Panel's counts read four tables of other modules.

**Queries and the index that serves each:**

- **The range's results and the balances at its end** (UC-REP-003, UC-REP-005, UC-REP-008, UC-REP-009). `FinData.balancesBetween(from, to)`: the stored balances (C-001) of the range's whole months and of the year before them, plus the lines of a month cut at today, the read UC-FIN-001 runs between two dates (slice 18a). `StatementService.income` cuts the range into the sections of BR-FIN-004; `StatementService.sheet` the balances at the range's end into UC-FIN-005's totals and groups.
- **The matrix and the table by business line** (UC-REP-018; `byLine` of the four boards). UC-REP-002's statement for `kind=business-lines`, grouped by `(business_line_id, account_id)` instead of by the value and the code: the range's lines of `journal_entry_line`, joined to `account` by its primary key for families 4 to 6. No index leads with the date: a month is read account by account through `journal_entry_line_account_book_idx`, a year by a scan of the tenant's lines, as UC-REP-002's year read (db-reviewer 2026-12-08). Each account maps to its BR-REP-023 row by code in Kotlin. The business lines come from `business_line` by `(tenant_id, code)`.
- **Cash** (UC-REP-008, UC-REP-009). Every posting account under 111 (`account` by `(tenant_id, code)` with `code LIKE '111%'`), its balance at the range's end from the same `balancesBetween` read; replaces the 11a-2 read of the `CASH` role's account and the bank accounts' ledger accounts (F-1 b).
- **The Panel's counts** (UC-REP-008, BR-REP-012): the entries by `journal_entry_register_idx` `(tenant_id, entry_date, …)`; the sales `EMITIDA` by `sale_date_idx` `(tenant_id, sale_date, …)`; the low products, `stock_balance` grouped by product and joined to `product` (`kind = 'PRODUCTO'`, `minimum > 0`), a few thousand pairs read whole as UC-REP-004's `LOW_STOCK` reads them; the critical events through `audit.api.AuditCounts.critical(from, to)`, `audit`'s own statement over `audit_event_tenant_notable_idx` (partial, `severity <> 'INFO'`), the Guatemala day's bounds computed inside `audit` (UTC−6).

**Volume plan, measured at build** (as slice 11a-2's and 11b's, `ReportPlanTest` under `scripts/verify.sh --full`, `EXPLAIN (ANALYZE, BUFFERS)`, warm, as the application role, parallel workers off), on `RepVolume`: the matrix for the year and for one month, with and without `accounts=true`; the Panel's four counts for the year. **Budget, proposed at design:** the matrix's year read within UC-REP-002's accepted 55–71 ms (user, 2026-11-30); each count under 20 ms. **Not met for the year** (below), and **accepted by the user, 2026-12-08**, as UC-REP-002's year read was: the year views as measured (the Panel 174 ms, Gerencia 95 ms, the matrix 87 ms, the year's invoice count 68 ms), with no new index; to be revisited with the company's real data.

**Measured 2026-12-08 (slice 18b stage 2, `ReportPlanTest`, "the boards at three years of a busy tenant", `build/boards-plans.txt`), on a machine shared with other sessions at a load average of 30 to 90, so every time is an upper bound (the unchanged dashboards' and monthly results' requests measured 1.5 to 2 times their 11a-2 and 11b figures in the same runs).** Asserted under 60 ms and met: the matrix's lines of a month (4.6–15.6 ms, through `journal_entry_line_account_book_idx`), the business lines, the cash accounts, the entries of a month (0.7 ms) and of the year (12.7–18.0 ms), the invoices of a month (8.2–11.2 ms), the stock alerts (1.1 ms), and the critical events of a month (0.1–0.3 ms) and of the year (1.5–5.9 ms) over 360 000 audit events (`audit_event_tenant_notable_idx`). Recorded, not asserted: the matrix's lines of the year, a scan of the tenant's lines as UC-REP-002's year read (74.7–139.9 ms); the invoices of the year (69.2–110.1 ms, a scan of the year's sales for their status; the db-reviewer's partial index `sale (tenant_id, sale_date) WHERE status = 'EMITIDA'` would make it index-only; not added, the user 2026-12-08, above). Whole requests, medians: the Panel over the year to date 174–339 ms (the matrix's year read, UC-REP-007's months and the year's counts), over a month 74–80 ms before its month's results stopped reading the year's months, 33 ms (current month) and 65 ms (last month, the stock at a date) after; Gerencia over the year 95–159 ms, over a month 18–53 ms; the matrix over the year 78–117 ms (with the accounts 73–144 ms), over a month 6–19 ms. The last run (`--rerun-tasks`, load average about 20) passed its assertions. The year's boards are over the 60 ms list budget, as UC-REP-002's year read is, and the user accepted them as they are on 2026-12-08 (no index, no stored balance per business line; to be revisited with real data).

**Counts:** the Panel's four counts are `COUNT`s read when the board opens, not stored counters (`db/CLAUDE.md`, "Counters"): each is behind its own code and the entries' and the invoices' run over an arbitrary range, which no counter on a fixed dimension serves; the critical events are rare and read through a partial index; the stock alerts compare a sum with a minimum at today. Measured at build: every count under 20 ms but the year's invoices (69–110 ms on a loaded machine), which a partial index would serve; accepted without it by the user, 2026-12-08 (above). Everything else is a sum of stored balances or of lines.

Each board reads one snapshot (`REPEATABLE READ`, read only), so its figures agree with each other.

## Actors

| Actor | Description |
|---|---|
| Books reader | A user whose profile grants `report.read`: `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR`, `ADMIN` (`PERMISSIONS.md`), the holders of the sales book (UC-SAL-005) |
| Signed-in user | Any user of the company (`@AuthenticatedOnly`): the home page, "Inicio ejecutivo" since ADR-0024 (UC-REP-003), and the work waiting for them, "Por atender" (UC-REP-004), each part by the permission behind it (BR-REP-008) |
| Budget reader | A user whose profile grants `budget.read`: `ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR` (slice 18c) |
| Budget preparer | A holder of `budget.prepare` (`ADMIN`, `CONTADOR`): creates a version, writes its draft and submits it; only the draft's creator acts on it (BR-REP-016) |
| Budget approver | A holder of `budget.approve` (`ADMIN`, `FIN_GER`): approves or rejects a version they did not submit (BR-APR-002), and may discard another person's draft |

## Prototype parity

The rows below come from the prototype-scout inventory of 2026-11-28 (the purchases book, the results by region and by business line, the V46 register) and a second scout pass the same day (the reporting centre). The cited lines were read in the file. Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

**Libro de Compras**: `purchaseBook` L5272-5276, `purchaseBookRender` L5277-5287 (mapped as `bbaLibroCompras`, wrapper L6091-6092).

| Prototype (element and line) | Here | Status |
|---|---|---|
| Title "Libro de Compras", subtitle "Estructura basada en el formato de compras proporcionado para revisión contable y fiscal" (L5273) | UC-REP-001 | deliberate: the design system's page header, "Libro de compras", with no subtitle; the print layout carries the book's own heading |
| Filters "Desde" / "Hasta", default 2026-09-01 to 2026-09-30 (`reportToolbar` L5274) | UC-REP-001 (`year`, `month`) | deliberate: one month, the book's unit in law (BR-REP-002, a monthly summary), as the sales book; default the current month |
| Rows: every purchase dated in the range, newest first (L5279) | UC-REP-001, BR-REP-004 | deliberate: only live invoices; a voided one is left out (user, 2026-11-28), where the sales book lists an annulled DTE as "Anulada": a voided supplier invoice is the company's own correction of its records, an annulled sale DTE is a fact at SAT (confirmed by the user, 2026-11-28). An invoice falls in the month of its invoice (DTE) date. Chronological order: date ascending, then the internal number, then `id` |
| Heading "REGISTRO DE COMPRAS", "OPERACIÓN DEL MES · {from} AL {to}" (`reportHead` L5282); `reportHead`'s "Tipo Pol: TODOS LOS TIPOS", "Nivel: Detalle", "FOLIO" (L5193) | UC-REP-001 | same title and period line in the print layout; deliberate: no "Tipo Pol" or "Nivel" (they describe the journal, not this book; the sales book's choice); the folio is the printed page number, and the authorised folios are deferred: the law on authorised folios (BR-REP-001) |
| No "PRELIMINAR" mark on this book (the journal book's print has one, L12154) | UC-REP-001 (`preliminary: true`) | deliberate: "PRELIMINAR" on the screen and in the print until the accountant answers a-24, the book's format (BR-REP-002), like the journal book (user, 2026-11-28) |
| Column Fecha (L5281) | UC-REP-001 `invoiceDate` | same, shown `DD/MM/YYYY` |
| Column Tipo Doc., always "FACT" (L5281) | UC-REP-001 `dteType`, `dteTypeInferred` | deliberate: the DTE type the invoice stores (`FACT`, `FCAM`, `FPEQ`; decision D1, user 2026-11-28); a type the migration inferred is marked with an asterisk and a footnote |
| Column Serie, always "—" (L5281) | UC-REP-001 `dteSeries` | deliberate: the invoice's DTE series |
| Column Num Doc., `documento` or the internal number (L5281) | UC-REP-001 `dteNumber`, `number` | deliberate: the DTE number, and the internal `CMP` number beside it ("Interno", a link to the invoice for `supplier_invoice.read`), as the sales book's "Interno" |
| Column NIT, the supplier's or "—" (L5281) | UC-REP-001 `supplierNit` | deliberate: the supplier's NIT as the invoice copied it at recording (decision D3, user 2026-11-28), not the supplier's NIT now |
| Column Nombre Proveedor (L5281) | UC-REP-001 `supplierName` | deliberate: the legal name as copied at recording (decision D3) |
| Column No genera crédito, always "—" (L5281) | UC-REP-001 `noCredit` | deliberate: the total of a live invoice that claims no IVA credit and is not an `FPEQ`, its bases and IVA then 0 (decision D4, user 2026-11-28) |
| Column Peq. Contrib., always "—" (L5281) | UC-REP-001 `smallTaxpayer` | deliberate: the total of an `FPEQ` invoice, which never claims credit (BR-PAY-008 as revised), its bases and IVA 0 (decisions D1 and D4) |
| Column Compras: every base, the base `total/1.12` when none is stored (L5281) | UC-REP-001 `goodsBase` | deliberate: the bases of the invoice's `INVENTARIO` lines (user, 2026-11-28), as stored per line by BR-PAY-008; nothing is recomputed from the total. The `ACTIVO_FIJO` lines keep their own field `fixedAssetsBase` in the API and the CSV and are shown under "Compras" on screen until a-24 (decision D2, the coordinator's call, 2026-11-28) |
| Column Servicios, always "—" (L5281) | UC-REP-001 `servicesBase` | deliberate: the bases of the invoice's `GASTO` lines (user, 2026-11-28) |
| Column IVA, the stored IVA or total less base (L5281) | UC-REP-001 `vat` | same; deliberate: the invoice's stored IVA, 0 without credit (BR-PAY-008) |
| Column IDP, always "—" (L5281) | UC-REP-001 `idp` | since slice 17-rest stage 5 (2026-12-10; BR-TAX-024, BR-TAX-030 provisional on a-66): the invoice's IDP in a column of its own, out of the others, in the summary, the print and the CSV |
| Columns T.M. and I.TUR, always "—" (L5281) | none | deliberate: dropped. Neither is among the contents of the book that BR-REP-002 records from Reglamento IVA arts. 37-39, and no invoice records either tax. They come back only if the accountant's answer a-24 asks for them |
| Column Total (L5281) | UC-REP-001 `total` | same |
| Footer "TOTALES" with the base, IVA and total (L5285) | UC-REP-001 `summary` | same; deliberate: the month's summary of every column and the count of documents (BR-REP-002) |
| Empty "Sin compras en el período." (L5284) | UC-REP-001 A2 | same text (UI string) |
| Footer "ERP BBA CORE" (L5286) | UC-REP-001 | deliberate: not printed. The printed heading names the company and the foot carries "Página x / y", as the other books |
| Print only; the CSV disabled ("Exportación CSV deshabilitada en esta versión segura.", wrapper L6091-6092) | UC-REP-001 A1 | "Imprimir" same, through the books' print layout; deliberate: a CSV `libro-de-compras-<año>-<mes>.csv`, as the other books |
| No permission check, no log | UC-REP-001 | deliberate: `report.read` like the other books (BR-APR-005); a CSV download writes `report.export` |
| V46 `purchasesRegister` L12309-12320, unreachable: defined and exported on `BBA46` (L12353) but called nowhere, so neither the menu's "Libro de Compras" (`bbaLibroCompras` → `purchaseBook`, L5371) nor the V46 accounting-report page (reached through the keys `install()` L12351 remaps, `libroCompras` among them, which no menu entry names) renders it (prototype-scout, 2026-11-30). Its elements: "Tipo" from `tipoDte` or FACT, "Estado", "TOTAL · n DOCUMENTOS", pages of 20 rows with a page header "Del DD/MM/YYYY al DD/MM/YYYY · Quetzales GTQ · EMPRESA" and "FOLIO" (`pageHeader` L12154), the input "Folio inicial propuesto" (default 1), the filters "Fecha inicial" and "Fecha final", the page footer "Emisión: … · Impresión preliminar sujeta a autorización y verificación contable", the empty text "No hay documentos de compras en el período seleccionado." (L12315), the order date then number ascending, the note "Libro de compras PRELIMINAR. La distinción compras/servicios, el crédito fiscal admisible, documentos especiales y otros tributos deben verificarse contra DTE recibidos de SAT/INFILE…" (L12319) | UC-REP-001 | deliberate: unreachable, not ported as a screen. Its points are covered: "PRELIMINAR" (above, which also covers its page footer's "Impresión preliminar…"), the goods and services split by the line's kind, the credit from `vat_credit`, the count in the summary, no "Estado" column (only live invoices), its order (date then number ascending: the same), one month instead of a date range (BR-REP-002). "Folio inicial propuesto" and the folio header: deferred with the authorised folios (BR-REP-001). The comparison with SAT's received DTEs is deferred: a later reporting slice ("Not written yet") |

**Resultado por Región** `bbafRegion` L4081-4090 (`resultRegion`, L4289) and **Resultado por Línea de Negocio** `bbafBusinessLine` L4092-4100 (`resultBL`, L4290): one shape, one use case.

| Prototype (element and line) | Here | Status |
|---|---|---|
| Two screens, by region and by business line | UC-REP-002 (`kind`) | deliberate: one screen "Resultado por dimensión" with a kind picker (regions, branches, cost centres, business lines, projects; user, 2026-11-28); the menu keeps "Resultado por región" and "Resultado por línea de negocio" as entries that open it with the kind chosen |
| Title "Resultado por Región" / "Resultado por Línea de Negocio"; subtitle "Empresa · Ingresos, participación, costos, gastos y resultado · Enero–18 agosto 2026" / "Empresa · Participación y rentabilidad por línea · …" (L4089, L4100) | UC-REP-002 | deliberate: the title names the kind chosen; the print header shows the company and the range chosen |
| Fixed period from 2026-01-01 to `BBAF_DATE` (L4082, L4093) | UC-REP-002 (`from`, `to`) | deliberate: a range of months of one fiscal year, default January to the current month, the income statement's grammar, so that the totals agree with it to the cent (BR-REP-005) |
| Company `EMPRESA` in every filter (L4084, L4095) | all | deliberate: one company per tenant (ADR-0004) |
| One row per region (`ENT.regions`), its name; per business line, "code · name" (L4083, L4094, L4089, L4100) | UC-REP-002 | same, one row per value of the kind; deliberate: code and name for every kind; inactive values only when they have lines in the range; a "Sin asignar" row for the lines that carry no value of the kind (BR-REP-005, BR-DIM-002) |
| A line's business line guessed from its account's class when it has none, and its branch from its sale or purchase or else branch 1, so its region too (`dimsForPartida` L3953-3978, `branchMeta` L11457): the region result has no unassigned row | UC-REP-002 ("Sin asignar") | deliberate: no value is guessed (BR-DIM-002, the user's decision of increment 2); a line without a branch is in "Sin asignar" for `regions` and `branches` |
| Income '4*', cost '5*', expenses '6*,7*,8*', finance '9*'; result = income + fin − cost − exp (L4085-4086, L4096-4097) | UC-REP-002, BR-REP-005 | deliberate: the sections of BR-FIN-004 (V41 has no families 7, 8 or 9): income is net sales and other income, cost is family 5, expenses are the operating expenses, and the financial items (accounts under 6130101 and 6130102) are a column of their own, as the prototype's `fin` is a term of its own |
| Columns Ingresos, % participación (income ÷ total income, one decimal, "0.0" when the total is 0), Costos, Gastos, Resultado (L4089, L4100) | UC-REP-002 | same columns plus "Financieros"; deliberate: the share in basis points from the server (integers, no floating point), shown with one decimal; "—" when the total income is 0 |
| Footer "GRAN TOTAL" with "100.0%" (L4089, L4100) | UC-REP-002 `totals` | same; deliberate: the totals are the income statement's for the range (BR-REP-005). The prototype's "GRAN TOTAL" leaves out lines whose value is not in its lists (its loop over `ENT.*`); here "Sin asignar" keeps them, so the totals are the income statement's |
| "Imprimir / PDF" (`window.print()`, L4089, L4100) | UC-REP-002 | same through the print layout; deliberate: a CSV as well |
| No permission check, no log | UC-REP-002 | deliberate: `report.read` (BR-APR-005); a CSV download writes `report.export` |

**Centro de Reportería**: `reportCenter` L5307-5320 (`VISTAS.bbaReportes` L5373, the only definition). A static page of nine cards with a tag, a title, a description and a link. It reads no data, so it has no endpoint and no use case ("no use case without an endpoint"). The web's menu group "Reportes" does its job.

| Prototype (element and line) | Here | Status |
|---|---|---|
| Header "Centro de Reportería", "Reportes contables, fiscales, financieros y gerenciales organizados por propósito" (L5308) | the menu group "Reportes" (web) | deliberate: the menu lists the reports; no index page (no data, no endpoint) |
| Cards "Contabilidad": Libro Diario, Mayor General, Balance de Comprobación (L5310-5312) | UC-FIN-002, UC-FIN-003, UC-FIN-001 | same reports, menu entries under "Reportes" |
| Cards "Financiero": Balance General, Estado de Resultados (L5313-5314) | UC-FIN-005, UC-FIN-004 | same reports, menu entries |
| Card "Financiero": Flujo de Efectivo (L5315) | none | deferred: the cash flow statement, by the user (2026-11-28; BR-TRE-001) |
| Card "Fiscal": Libro de Compras (L5316) | UC-REP-001 | same, menu entry "Libro de compras" |
| Card "Fiscal": Libro de Ventas (L5317) | UC-SAL-005 | same, menu entry "Libro de ventas" (built) |
| Card "Gerencial": Resultado por Región (L5318); none for the business line | UC-REP-002 | same, menu entries "Resultado por región" and "Resultado por línea de negocio" |
| The tags Contabilidad, Financiero, Fiscal, Gerencial; the descriptions | none | deliberate: menu entries carry a label only (design system); the menu's order follows the tags |

**Deferred reports** (`docs/prototype-map.md`), for the record:

| Prototype (element and line) | Here | Status |
|---|---|---|
| Rentabilidad por Cliente `rbView` L4800 (static bars of `RB_CLIENTS`, a sketch) | none | dropped (user, 2026-12-08, R-16 b): the business-line matrix, UC-REP-018, takes its place; until then deferred by the user, 2026-11-28, 2026-11-30 and 2026-12-01 |
| Flujo de Efectivo `cashFlowView` L3829 | none | deferred: by the user, 2026-11-28 (no slice; legacy cash accounts, BR-TRE-001) |
| Budgets (`presupuestos` L4293, `bbafBudget` L4104; the account's "Presupuesto anual", UseCase-COA.md) | UC-REP-010..015 (slice 18c), UC-REP-016 (slice 18d) | answered by slices 18c and 18d: the parity table "Presupuestos (slice 18c)" against V231 |
| Charts in the dashboards | UC-REP-007; UC-REP-002, UC-REP-003, UC-REP-005, UC-SAL-006, UC-PAY-005 (web) | deliberate: built with slice 11b (user, 2026-12-01) as our own SVG components (ADR-0008, amendment of 2026-12-01); the prototype's own bars: the table "Charts (slice 11b)" below |
| Panel de Dirección `corrPanelDireccion` L4480-4487, "endeudamiento" = liabilities ÷ assets, at most 60 % | UC-REP-007 (its monthly income columns; table "Charts (slice 11b)") | deliberate: the monthly columns built with slice 11b (2026-12-01); the budget and the "endeudamiento" stay out (user, 2026-11-30), with no slice ("Not written yet") |

The five dashboards below come from the prototype-scout inventory of 2026-11-30 (in the coordinator's brief for slice 11a-2). Common to all five, and not repeated in each table:

| Prototype (element and line) | Here | Status |
|---|---|---|
| No permission check on any of the five in the final menu (only the Panel's three cards L3047-3050 behind `puede('reportes')`) | UC-REP-003..006 | deliberate: each tile, line or section only for the holder of the permission that shows its data (BR-REP-008); the board and the control centre need `report.read` |
| No log events | UC-REP-003..006 | same: reads write no audit event (the board's print is not an export) |
| Fixed dates: 2026 for the result, the balance and the cash; the Junta cuts at `BBAF_DATE` 2026-08-18; no date selector | UC-REP-003 (`asOf`), UC-REP-005 (`year`) | deliberate: the home page at a date, today by default; the board by year; the control centre at today |
| "Caja y bancos" from `cashBalance('1101,1102')` or `'1101*'`, the Junta's inventories from `'1104*'` and its finance from `'9*'`: always 0 under V41 (broken) | UC-REP-003 | deliberate: cash from the `CASH` role's account and the bank accounts' ledger accounts (user, 2026-11-30); the stock's value from the stock (C-003, the kardex at an earlier date); the financial items are the income statement's (BR-FIN-004) |
| Receivables from `S.ventas` (`EMITIDA` only on the Home; the Junta and the Centro do not filter by state) | UC-REP-003 | deliberate: the customers' balances (C-005), at an earlier date UC-SAL-006's aging (BR-SAL-021) |

**Inicio Ejecutivo** (`homeExecutive` L5624-5645, the landing after sign-in) **and the tiles of the two home dashboards**. Inicio's eight tiles are those below (L5630, L5638-5641). The Panel's four (L3042-3045: "Ventas acumuladas", "Resultado del ejercicio", "Cuentas por cobrar", "Inventario valorizado") are the same figures, and their tones are in the Panel's table; its own cards are there too (parity check of 2026-11-30).

| Prototype (element and line) | Here | Status |
|---|---|---|
| The landing after sign-in | the web's `/` (the shell's splash, no use case) | same since ADR-0024 (2026-12-08): V231's splash is the landing; until then "Inicio" (UC-REP-003) was, now "Inicio ejecutivo" at `/tableros/inicio-ejecutivo` |
| Tile "Ventas acumuladas": `S.ventas` `EMITIDA` total, all dates | UC-REP-003 `results.netSales` | deliberate: the income statement's net sales from January 1 to `asOf` (BR-REP-006, user 2026-11-30), not the sum of sale documents of every year |
| Tile "Resultado": `estadoResultados` 2026 with its margin | UC-REP-003 `results.result`, `netMarginBp` | same; deliberate: to `asOf`, the margin in basis points with its level (BR-REP-006, BR-REP-007) |
| Tile "Partidas contabilizadas": a count of non-draft entries, `ANULADA` included | none | deliberate: not in the approved list (user, 2026-11-30); the periods screen counts each month's entries (UC-PER-001) |
| Tile "Caja y bancos" | UC-REP-003 `cashAndBanks` | deliberate: the common row above; `bank.read` with `report.read` (fix round of slice 11a-2) |
| Tile "Cuentas por cobrar" | UC-REP-003 `receivables` | deliberate: the common row above; `sale.read` |
| Tile "Cuentas por pagar": `S.compras` saldo | UC-REP-003 `payables` | deliberate: the suppliers' balances (C-004), at an earlier date UC-PAY-005's aging (BR-PAY-007); `supplier_invoice.read` |
| Tile "Inventario valorizado": `valorInventario` | UC-REP-003 `inventory` | same figure (the stock's value); deliberate: at `asOf`; `stock.read` and `stock_cost.read`, before today also `report.read` (BR-REP-008) |
| Tile "Situación patrimonial": total assets only | UC-REP-003 `liquidity` | deliberate: current assets, inventories and current liabilities with the two ratios; the balance sheet (UC-FIN-005) is a link away |
| Cards and "Acceso rápido al entorno ejecutivo" opening Panel, Junta, Gerencia and Rentabilidad (`card()` L5584, L5632-5643) | UC-REP-003 | deliberate: Panel and Gerencia are merged into Inicio; "Junta directiva" and "Centro de control" are linked from Inicio's "Ver también" for `report.read` (fix round of slice 11a-2) and are entries of the "Reportes" menu; Rentabilidad por Cliente deferred (row above) |
| Hero (kicker "BBA CORE · ERP INTEGRADO", tagline, pills) and the tiles' captions, among them "Valor vinculado al mayor contable" under the inventory (L5630, L5638-5641) | UC-REP-003 | deliberate: not ported (static text); the page header is "Inicio" with the welcome; each tile's caption is its date ("Del {from} al {to}", "Al {fecha}", "{n} cuentas, al {fecha}", "Antigüedad al {fecha}"); the inventory tile is the stock's value and is not tied to the ledger's group 113 ("The tiles") |

**Panel de Control**: `VISTAS.panel` L3035-3053, titled "Resumen Ejecutivo".

| Prototype (element and line) | Here | Status |
|---|---|---|
| A second dashboard beside the Inicio | UC-REP-003 | deliberate: one home page replaces the Inicio, the Panel and Gerencia (user, 2026-11-28) |
| Title "Resumen Ejecutivo" | UC-REP-003 | deliberate: the page is "Inicio" |
| Card "Desempeño": ingresos, costos, gastos, utilidad o pérdida (behind `puede('reportes')`) | UC-REP-003 `results` | same: net sales, cost of sales, operating expenses and the result (BR-FIN-004), `report.read`; deliberate: the income statement (UC-FIN-004) is a link away for the rest |
| Card "Situación financiera": activo, pasivo, patrimonio, pasivo + patrimonio (behind `puede('reportes')`) | UC-REP-003 `liquidity` | deliberate: the current groups and the ratios; the totals are the balance sheet's (UC-FIN-005), a link away |
| "Control operativo", "Alertas de stock": a count from `alertasStock` L1296-1303 (minimum above 0 and the total across branches at or below it) | UC-REP-004 `LOW_STOCK` | deliberate: the active products low at one branch or more (BR-INV-004: per branch, never the total; an inactive product left out, user 2026-12-08), with a link to the low stock; only for who may buy or move stock (BR-REP-009) |
| "Control operativo", "Ventas con saldo": a count | UC-REP-003 `receivables` | deliberate: the amount owed, not a count; the receivables aging (UC-SAL-006) lists who owes it |
| "Control operativo", "Eventos críticos": a count of bitácora entries with severity CRITICO | none | deliberate: not in the approved list (user, 2026-11-30); the audit log filters by severity (UC-AUD-001), for `audit.read` |
| "Control operativo", "Disponibilidad": cash, broken under V41 | UC-REP-003 `cashAndBanks` | deliberate: the common row above |
| Stock alerts are a count only, with no list | UC-REP-004 | deliberate: the count opens the stock list with `bajo=1` (UC-INV-006) |
| "Resultado del ejercicio" green or red by sign, "Cuentas por cobrar" amber when not zero, "Utilidad" / "Pérdida" by sign, the subtitle "Información clave del ejercicio 2026" and "{n} documentos emitidos" (L3040-3051) | UC-REP-003 | deliberate: only the four figures of BR-REP-007 carry a level, in words; the result is labelled "Resultado" with its sign, the receivables have no tone, and the captions are dates |

**Gerencia**: `VISTAS.gerencia` L5585-5620.

| Prototype (element and line) | Here | Status |
|---|---|---|
| A third dashboard | UC-REP-003 | deliberate: merged into the home page (user, 2026-11-28) |
| "Liquidez corriente" = (cash + cxc + inv) ÷ max(total pasivo, 1), thresholds 1.2 / 0.9 | UC-REP-003 `liquidity.currentRatio` | deliberate: group 11 ÷ group 21 at `asOf` (BR-REP-006, user 2026-11-30), "—" when group 21 is 0 or below; same thresholds 1.20 / 0.90 (BR-REP-007) |
| "Prueba ácida" = (cash + cxc) ÷ total pasivo, thresholds 0.85 / 0.65 | UC-REP-003 `liquidity.quickRatio` | deliberate: (group 11 − group 113) ÷ group 21 (BR-REP-006); same thresholds (BR-REP-007) |
| "Margen bruto", thresholds 20 / 12 | UC-REP-003 `results.grossMarginBp` | same thresholds; deliberate: (net sales − cost of sales) ÷ net sales in basis points (BR-REP-006) |
| "Margen neto", thresholds 10 / 5 | UC-REP-003 `results.netMarginBp` | same thresholds; deliberate: result ÷ net sales in basis points |
| `metricClass` L5575, applied at L5598-5607 (good, warning, bad) | UC-REP-003 `level` | same three levels as codes `GOOD`, `WARNING`, `BAD`, decided by the server (BR-REP-007) |
| "Lectura financiera rápida" (L5611-5618) with links to the income statement and the balance sheet | UC-REP-003 | same links ("Ver estado de resultados", "Ver balance general"), shown with `report.read`; deliberate: its seven figures are the "Resultado del año" tiles, and the totals of assets, liabilities and equity are the balance sheet's, a link away |
| "Interpretación" column of "Indicadores gerenciales clave" (L5603-5609), the "x" after a ratio ("1.20x"), the subtitle, the top tiles' captions "{n} documentos emitidos" and "{n} alertas operativas activas", and the table's CxC and CxP rows | UC-REP-003, UC-REP-004 | deliberate: no interpretation text; a ratio reads "1.20"; the stock alerts are "Productos bajo el mínimo" in "Por atender"; CxC and CxP are the "Saldos" tiles, with no tone |
| "Imprimir / PDF" | UC-REP-003 A4 | same since 2026-12-08 (the user's decision, ADR-0024 stage 5c): "Inicio ejecutivo" prints through the boards' frame, with the legal name and NIT heading the paper; until then deliberate: the home page did not print |

**Junta Directiva**: `bbafBoard` L4053-4077, stats `bbafStats` L4042-4051, wrappers L4494-4495 and L4804.

| Prototype (element and line) | Here | Status |
|---|---|---|
| Header paragraph ("Visión ejecutiva de desempeño, liquidez, cartera, …") and meta line ("Empresa", "Corte {BBAF_DATE}", "22 departamentos", "{n} sucursales", L4063) | UC-REP-005 | deliberate: "Junta directiva {año}" and "Cifras al {fecha}"; the print heading names the company |
| Callout "Rentabilidad por Cliente" with "Abrir rentabilidad" (wrapper L4804) | none | dropped (user, 2026-12-08, R-16 b), with Rentabilidad por Cliente; until then deferred by the user, 2026-11-28 and 2026-11-30 |
| Cut at `BBAF_DATE` 2026-08-18 | UC-REP-005 | deliberate: a year, the current one by default; its figures as at its end, or today for the current year (user, 2026-11-30) |
| Tiles "Ingresos YTD" and "Resultado" | UC-REP-005 `years`, `kpis` | same; deliberate: net sales and the result (BR-REP-006) |
| Tiles "Caja" (broken), "CxC", "CxP", "Inventarios" (broken) | none | deliberate: the board is `report.read` and shows the books' figures; these four are the home page's, each by its own permission (UC-REP-003, BR-REP-008) |
| "Presupuesto ingresos" from `ENT.budgets`, with "variación" | UC-REP-005 `budget` (slice 18d) | deliberate: net sales on both sides (the user, 2026-12-08), the variation to the date's month, the execution and the original (BR-REP-021); V231's tile (L28904-28906) in the table "Presupuestos (slice 18c)" |
| "Cobertura": the number of branches, plus a hard-coded "8 regiones · 22 departamentos" | none | deliberate: dropped, hard-coded; the regions table lists the company's regions |
| Five-year cards (rev, result, margin), 2022-2026 | UC-REP-005 `years` | same three figures; deliberate: the years the company has opened, from 2026, up to five ending at the year chosen (user, 2026-11-30); a compare before 2026 deferred (no data) |
| "Participación de ingresos por región" (L4076): Región, Ingresos, Participación; regions sorted by income, descending; "0.0%" when the total is 0; "GRAN TOTAL" with "100.0%"; income from `'4*'` | UC-REP-005 `regions` | same "GRAN TOTAL" with "100.0 %"; deliberate: UC-REP-002's rows and order (by code, "Sin asignar" last), its income (net sales and other income) and its "Resultado" column; "—" for the share when the total income is 0 (BR-REP-005); not sorted by income |
| "Controles ejecutivos" (L4077): counts of entries ("Partidas 2022–2026"), sale documents, active suppliers, fixed assets and configured companies | none | deliberate: dropped. They count the masters and the books, not controls; the control centre shows the controls of BR-REP-010 (UC-REP-006). The static "Presupuesto cargado" and "OPERATIVO" are in the row below |
| Hard-coded "Presupuesto cargado" and "Estado del sistema: OPERATIVO" | none | deliberate: dropped (hard-coded text) |
| Finance `'9*'` (broken under V41) | UC-REP-005 `kpis.result` | deliberate: the financial items are inside the result (BR-FIN-004) |
| The semáforo, only in the superseded `renderBoard` L2646-2647 | none | deliberate: dropped; a light on the budget (c-112 c) was not chosen by the user (2026-12-07); the tile's variation carries its tone (UC-REP-005) |
| Print | UC-REP-005 A2 | same through the print layout |

**Centro de Control**: `controlCenter` L5350-5365.

| Prototype (element and line) | Here | Status |
|---|---|---|
| Title "Centro de Control y Auditoría", subtitle "Validaciones que un contador y auditor pueden revisar antes del cierre"; no print and no link (L5352) | UC-REP-006 | deliberate: "Centro de control" at today ("Al {fecha}"); prints through the reports' print layout; each count links its list |
| "Integridad del diario": every partida balanced, "Débitos = Créditos" or "Revisar descuadres" | UC-REP-006 `balanceCheck` | deliberate: the database refuses an unbalanced entry when it is written (BR-AUD-003), so the control shown is the weekly check of the stored balances against the lines, its last run and its result (BR-REP-010, user 2026-11-30) |
| "Período": static text "Septiembre 2026 · Abierto" | UC-REP-006 `periods` | deliberate: the twelve periods of the current year with their state and what holds each one's close (BR-PER-005), for `period.read` |
| Cards CxC and CxP | none | deliberate: on the home page, each by its permission (UC-REP-003) |
| A static card of four control principles | none | deliberate: not ported; the principles are enforced, not displayed (BR-APR-002, BR-APR-007, BR-JRN-001, ADR-0010) |
| No pending approvals, FEL pending, cash reviews, reconciliation or weekly check | UC-REP-006 | deliberate: added (user, 2026-11-30): the documents waiting for an outside party or a second person, each by its permission (BR-REP-010, BR-REP-008) |

**Charts (slice 11b)**: the prototype-scout inventory of 2026-11-30 (in the coordinator's brief for slice 11b). The prototype loads no chart library and draws no canvas: every visual is HTML `div`s.

| Prototype (element and line) | Here | Status |
|---|---|---|
| No chart library; bars drawn as sized `div`s | `bba-column-chart`, `bba-bar-chart` (`@bba/ui`) | deliberate: our own SVG components with a tooltip on hover and focus, keyboard focus, a "Ver tabla" view, both themes and print (ADR-0008, amendment of 2026-12-01; `prototype-audit.md`) |
| Panel de Dirección `corrPanelDireccion` L4480: eight pairs of monthly columns, January to August 2026, the real income (the journal's family 4 per month) beside the budget from `ENT.budgets`; its menu entry injected by `corrAddMenu` L4496-4499 | UC-REP-007; the card "Ventas y resultado por mes" on "Inicio" (UC-REP-003) and on "Junta directiva" (UC-REP-005) | deliberate: net sales per month (BR-FIN-004: family 41 less the discounts; other income is its own field, not mixed in) with the month's result as a line, January to the date, the last month cut at the date (BR-REP-011); no menu entry "Panel de Dirección" (its "endeudamiento", row above, stays out of scope); the budget columns are UC-REP-007's `budget` since slice 18d (c-112 b): the budgeted net sales beside each month and the budgeted result, not family 4 against a `'4*'` budget |
| Dead `svgBars` / `monthlySeries` L2626-2629: monthly revenue and profit, eight bars; its callers `renderBoard` L2646 and `renderCashFlow` L2685 are overridden | UC-REP-007 | deliberate: dead code, not ported as such; its two series, revenue and profit per month, are the monthly chart's net sales and result |
| Rentabilidad por Cliente `rbView` L4800: bars of the static `RB_CLIENTS` (a sketch) | none | dropped (user, 2026-12-08, R-16 b); until then deferred by the user (2026-11-28, 2026-11-30, 2026-12-01). The matrix's bars "Aporte al resultado operativo" are UC-REP-018's |
| Payroll coverage bars `btBillingPanel` L8564 (static) | none | deferred: payroll and batch billing (UC-PRL, UC-BIL, not started), by the user 2026-12-01 |
| Junta Directiva `bbafBoard` L4053: the year cards as text | UC-REP-005 | same cards; deliberate: a column chart of the years beside them, net sales and result per year (user, 2026-12-01) |
| Junta Directiva: "Participación de ingresos por región", a table with a % column (L4076) | UC-REP-005 | same table (its parity row above); deliberate: ranked horizontal bars of each region's income beside it, its share at the bar's end (user, 2026-12-01) |
| Resultado por Región L4081 and por Línea de Negocio L4092: tables only | UC-REP-002 | same table; deliberate: diverging horizontal bars of each value's result, "Sin asignar" included (user, 2026-12-01) |
| Inicio Ejecutivo L5624, Gerencia L5585, Panel de Control L3035: no chart | UC-REP-003 | deliberate: the card "Ventas y resultado por mes" for `report.read` (user, 2026-12-01) |
| Centro de Control L5350: no chart | UC-REP-006 | same: no chart |
| Payables aging: six cards in `apView` L3792, five in `detailView` L5786 (current, 1-30, 31-60, 61-90, +90), no chart | UC-PAY-005 | same tiles (its own parity table); deliberate: a column per bucket in order, from the answer's `totals` (user, 2026-12-01) |
| Receivables `VISTAS.cartera` L1933: no buckets, no chart | UC-SAL-006 | deliberate: the buckets were added with 7b-2 (its parity table); a column per bucket in order, from `totals`, as the payables (user, 2026-12-01) |

**Presupuestos (slice 18c)**: V231 (`docs/prototype3/ASTRA_V231.html`), from the 18c list's parity notes (2026-12-08; lines read there). The V136 rows above that deferred budgets are answered here.

| Prototype (element and line) | Here | Status |
|---|---|---|
| `ENT.budgets` rows {year, month, accounts as a pattern such as `'4*'`, region, agency, branch, costCenter, amount}, demo data (L10574-10576, L11649) | UC-REP-012..013, BR-REP-014 | deliberate: one amount per posting account and fiscal year with its twelve months, no pattern and no dimension (c-46 b) |
| The account card `openPlan41` (L20445; a44 L20358-20360): "Cuenta presupuestable", "Presupuesto anual {año}", "la distribución mensual se gestiona en Presupuestos", saved on the card with no permission check, approval or version (`a44SaveAccount` L20298) | UC-COA-004 (the flag), UC-COA-003's web (the amount), UC-REP-010 | same flag; deliberate: the amount read only on the card with a link to "Presupuestos", changed only through a version another person approves (c-111 b over c-110 b's capture on the card, decision 2) |
| The form "Nueva línea presupuestaria" (`budgetAdd` L10675: pattern, branch, cost centre) behind `VISTAS.presupuestos` L10673, reassigned at L11905 and L12298 (not live) | UC-REP-013 | deliberate: the version's grid, "Agregar cuenta" with the allowed accounts (c-46 b) |
| No approval and no versions anywhere in V231 | UC-REP-014, UC-REP-015, BR-REP-015..017 | deliberate: versions approved by another person, frozen, the original beside the version in force (c-111 b) |
| "Presupuesto y Ejecución" (`bbafBudget` L12109, render L12114-12130, wins at L12298; absent from the last menu `MENU22` L14399): income only (`'4*'`), Mes, Presupuesto, Real, Variación, %, filters for year, company and region, 2026 cut at August 18 | UC-REP-016 (slice 18d) | deliberate: per account and section of the income statement (c-112 b), whole months of one year, no region (c-46 b), the original beside the budget in force (BR-REP-017), the favourable tone (BR-REP-020); a menu entry in Reportería |
| The Junta tile (`tableros-astra`, `board()` L28898, L28904-28906): "Presupuesto de ingresos", `ENT.budgets` of `'4*'` for the year or the month filtered, "Sin presupuesto", "Ejecución {netSales ÷ target} %" | UC-REP-005 `budget` (slice 18d) | same: the execution and "Sin presupuesto"; deliberate: net sales against net sales (the user, 2026-12-08: V231 sets net sales against all of family 4), the variation to the date's month, the original (BR-REP-021) |
| The monthly series (`series()` L28893-28896: Período, Ventas netas, Utilidad bruta, Resultado operativo), no budget; the Panel de Dirección's budget columns (`corrPanelDireccion` L12485) gone (`VISTAS.direccion = VISTAS.gerencia`, L28992) | UC-REP-007 `budget` (slice 18d) | deliberate: our addition under c-112 b, the budgeted net sales and result beside the actual's |
| Budgets by region or branch (L11649, L12122) | none | deliberate: not ported (c-46 b: one amount per account and year, no dimension) |

## Web of slice 18c

Designed 2026-12-08 (the 18c list, "Design"), area `reporting`:

- **"Presupuestos"** (`/reportes/presupuestos?anio=`, `budget.read`) in `reporting.menu.ts` after "Junta directiva". The year's page lists its versions (UC-REP-010): number, status tag, "Basada en", reason, who and when, lines. Its actions: "Nuevo presupuesto" (no version in force) and "Modificar presupuesto" (one in force, with the reason in its dialog), for `budget.prepare`, while the year has no version in the works and is the current or the next one. `?estado=EN_APROBACION` (the link of UC-REP-004's line) opens the current or the next year, whichever has a version in approval.
- **The version's page** (`/reportes/presupuestos/{id}`, UC-REP-011): the grid of the accounts by section (code · name), "Anual", "Ene" … "Dic"; "Repartir en partes iguales" per line; "Agregar cuenta" with the account picker filtered to the budgetable active posting accounts of families 4, 5 and 6; in a modification the closed months' cells read only (`closedMonths`, BR-REP-018); "Guardar", "Enviar a aprobación", "Descartar"; "Aprobar" and "Rechazar" (with a reason), shown disabled with the reason for the version's submitter (BR-APR-002); the original's column when it differs; the rounds as `bba-stepper`; CSV and print.
- **The account card** (`ledger` area, UC-COA-003's web, decision 2): "Presupuesto anual {año}: Q… (versión n)", "Original: Q…" when it differs, and "Ver en Presupuestos"; "Sin presupuesto aprobado" when the year has none. Read through `@bba/api` (UC-REP-010 with `accountId`), hidden without `budget.read`; areas never import each other (`web/CLAUDE.md`, "Imports go").

## Web of slice 18d

Designed 2026-12-08 with the 18d list; built in its stage 3. Area `reporting`, through `@bba/api`.

- **"Presupuesto y ejecución"** (`/reportes/presupuesto-y-ejecucion?anio=&de=&a=`, UC-REP-016; as built, the months' parameters of the other reports on whole months, `MonthsPage`) in Reportería after "Presupuestos", shown only with both `budget.read` and `report.read`. The year (from 2026 to the next one) and the months; the version in force and the original's number; a table by section (Cuenta, Original only when it differs, Presupuesto, Real, Variación, Var. %), the variation in the status tones of `components.md` (favourable success, unfavourable error, not judged neutral) with its sign as text; each section's total and the result; "Sin presupuesto" rows in italics. A row opens its months (`accountId`, A2). "Sin presupuesto aprobado para {año}" with a link to "Presupuestos" (A1). "Imprimir" and "Descargar CSV". **As built (stage 3, 2026-12-08):** `budget-execution/budget-execution-page.ts`; the judgement is a column of its own, "Evaluación", a `bba-status-tag` "A favor" (success) or "En contra" (danger), empty when not judged, so it is never the colour alone and the amounts stay `text-primary`; a row's months open under it ("Ver meses", "Ocultar meses") from the same answer, every row carrying its months, so no request with `accountId` is made (A2 stays the API's); each section has a heading row and a "Total {sección}" row, the result is the table's foot; the version reads "Versión {n} en vigor, aprobada el {fecha}" and "Original: versión {m}".
- **The board's tile** "Presupuesto de ventas netas" (UC-REP-005 `budget`; named after decision 2, net sales on both sides): the annual amount, "Ejecución {x} %", "Variación al {mes}: Q…" in its tone, "Original: Q…" when it differs; "Sin presupuesto" when `versionNumber` is `null`; absent when `budget` is `null`. **As built (stage 3):** a card in "Indicadores al {fecha}" after "Liquidez" (`board/board-page.ts` `budgetFacts`), "Versión {n} en vigor" in its head; its facts "Presupuesto anual", "Ejecución", "Ventas netas reales", "Presupuesto a {mes}", "Variación a {mes}" with the tag "A favor" (success, at or above) or "En contra" (danger), and "Original" while a modification is in force; with no version, "Sin presupuesto" and the actual alone.
- **The monthly card** (`bba-monthly-card`, on "Inicio ejecutivo" and "Junta directiva"): when UC-REP-007 sends `budget`, the budgeted net sales as an outlined column beside each month's actual and the budgeted result as a dashed line, both in the legend and in "Ver tabla" ("Presupuesto ventas", "Presupuesto resultado"). The two series' styles go into the design system's `components.md` first. **As built (stage 3):** `bba-column-chart` gained a series `style`, `outlined` and `dashed`, and a second line (`components.md`, "Charts", series styles); each plan in its measure's colour (`chart-series-1`, `chart-series-2`), the style telling plan from actual; the series in the order net sales, its budget, result, its budget, drawn only when every month carries `budget` (`dashboards/monthly.ts` `monthlySeries`).
**V231's five boards** (slice 18b, 2026-12-08): `tableros-astra` L28790-28993 of `docs/prototype3/ASTRA_V231.html`, the prototype-scout inventory of 2026-12-08, and the 18b list's parity notes. Since then the tables "Inicio Ejecutivo", "Panel de Control", "Gerencia" and "Junta Directiva" above are V136's and V52's, kept for history: where they disagree, this one holds.

| Prototype (element and line) | Here | Status |
|---|---|---|
| Five boards full screen, the tabs "Inicio ejecutivo", "Panel de control", "Junta Directiva", "Gerencia", "Rentabilidad por línea de negocio" (L28966-28970), "Imprimir / PDF" and "Menú principal" | UC-REP-003, UC-REP-008, UC-REP-005, UC-REP-009, UC-REP-018 | same (N-16 a); the frame is ADR-0024's (`boards/board-layout.ts`) |
| The filter "Ejercicio" and "Período" ("Todo el ejercicio", Enero … Diciembre; `bounds` L28799-28803, L28960-28961) | BR-REP-024 (`year`, `month`) | same; deliberate: no year before 2026, a range after today refused |
| "Sin movimientos de resultados contabilizados en el período." | UC-REP-018 A1, and the boards' empty state | same |
| Inicio: tiles to the four boards with their descriptions; KPIs Ventas netas, Resultado operativo, Saldo de clientes, Saldo de proveedores; "Resumen por línea de negocio" (`home` L28938-28944) | UC-REP-003 | same; deliberate: each part by its code (BR-REP-008, decision 3 (a)) |
| Panel: Ventas netas with "{n} facturas emitidas", Cuentas por cobrar a clientes, Inventario contable, Caja y bancos (`panel` L28932-28937) | UC-REP-008 | same; deliberate: the receivables and the stock from their modules, not the ledger's 1120101 and 113 (F-2 a), so the stock tile is "Inventario valorizado" |
| Panel: "Actividad por línea de negocio", "Evolución de la operación" (Período, Ventas netas, Utilidad bruta, Resultado operativo) | UC-REP-008 `byLine`, `months` (UC-REP-007's months) | same |
| Panel: "Control operativo": Partidas del período, Facturas emitidas en el período, Alertas de existencias actuales (`alertasStock` L9252-9258), Eventos críticos en el período | UC-REP-008 `control`, BR-REP-012 | same (R-18 c); deliberate: the stock alert counts only products with a stock record (decision 2 (a)); each count by its code |
| Junta: KPIs Ventas netas, Resultado operativo, Margen operativo, Presupuesto de ingresos ("Ejecución {%}" or "Sin presupuesto") (`board` L28898-28910) | UC-REP-005 `results`, `budget` | same; same: the budget card is 18d's (`budget`, BR-REP-021), its label and its range to be settled in stage 3 ("Web of slice 18b", (6)) |
| Junta: "Desempeño por línea de negocio"; "Comparativo por ejercicio" (Ejercicio, Ventas netas, Resultado operativo, Margen; `year-4..year`, each cut by the month) | UC-REP-005 `byLine`, `years` | same; deliberate: the opened years from 2026, at most five |
| Junta: "Ingresos por región" (Región, Ventas netas, Participación; "Sin región asignada"), the region from the line's `dim.region` | UC-REP-005 `regions` (UC-REP-002 with `netSales`) | same figure (F-3 b); deliberate: the region through the branch (BR-ORG-001) |
| Gerencia: KPIs Liquidez corriente, Prueba ácida ("{x} veces", floats), Caja y bancos, Resultado antes de impuestos (`manager` L28926-28931) | UC-REP-009 | same; deliberate: integer basis points shown "1.20" (ADR-0005, BR-REP-006) |
| Gerencia: "Situación financiera al corte" (Activo, Pasivo, "Patrimonio y resultados acumulados" = assets − liabilities, CxC, CxP) | UC-REP-009 `position`, `receivables`, `payables` | same figure by construction (UC-FIN-005's equity with the results); deliberate: CxC and CxP from their modules (F-2 a) |
| Gerencia: "Resultados del período" (Ventas netas, Utilidad bruta, Margen bruto, Resultado operativo, Resultado antes de impuestos), no level, no text; links "Estado de resultados", "Balance general" | UC-REP-009 `results` | same; deliberate: adds the operating and the net margin (F-4 c) and keeps the levels with an interpretation (R-17 a, BR-REP-013) |
| Matrix: KPIs Ventas netas, Costo de ventas, Resultado operativo, Margen operativo; the 13 rows (`columns` L28835-28840); a column per line, "Sin línea asignada", "Total ASTRA" | UC-REP-018, BR-REP-023 | same; deliberate: "Total" (the company's name is in the frame's heading) |
| Matrix: the business line from the line, else the entry (L28814) | BR-REP-023 | deliberate: the line only, "Sin línea asignada" otherwise (BR-DIM-002; our entries carry no dimension) |
| Matrix: "Línea de negocio" ("Todas las líneas"), "Ver cuentas contables" / "Ocultar cuentas", "Cuentas con movimiento" | UC-REP-018 (`?linea=`, `accounts=true`) | same |
| Matrix: "Origen: Caja de prueba" (L28887) | none | deliberate: out, the boards read the books only (F-5, N-4 b) |
| Matrix: the bars "Aporte al resultado operativo" (`contributions` L28859), with no line chosen | UC-REP-018 | same; `bba-bar-chart` `diverging`, losses in `chart-negative` |
| Matrix: no CSV | UC-REP-018 A2 | deliberate: a CSV as every report of the module has (the 18b list) |
| Every figure read from the ledger by prefix: `cash` `b('111')`, `ar` `b('1120101')`, `ap` `-b('21101')`, stock `b('113')` (L28922) | UC-REP-008, UC-REP-009 | same for cash (all of 111, F-1 b, provisional for the accountant); deliberate for the rest (F-2 a) |
| No permission check on any board | BR-REP-008 | deliberate: each part by its code |
| `@page` landscape, 10 mm margins, table text 8 pt (L28645-28653) | each board's print (A2 or A3) | same |
| `LN-CORP` shown as "Corporativo" | the demo business line `08` "Corporativo" (`db/seeds/060_demo_dimensions.sql`) | same (N-16 a; demo only, the client confirms its lines) |
| "Rentabilidad por Cliente" (V136) | none | dropped (user, 2026-12-08, R-16 b): the matrix takes its rail slot |

## Web of slice 11a-2

Designed 2026-11-30; built 2026-11-30 with the slice's web stage (`add-screen`): as written, with the departures named in "Implementation Status".

- **"Inicio" at `/`** (until 2026-12-08: since ADR-0024 the landing is V231's splash, the shell's own, the figures are "Inicio ejecutivo" at `/tableros/inicio-ejecutivo` and "Por atender" a page at `/por-atender`, both served by `@bba/reporting` on the shell's paths). Until slice 11a-2 the shell's empty child route (`web/src/app/app.routes.ts`) loaded the shell's own `HomePage` (`web/src/app/home/home-page.ts`, deleted with the web stage). It showed a welcome line, the warning `web.home.noAccess` for a profile with no permission, and the card "Su sesión". The area `reporting` holds the home dashboards (`web/CLAUDE.md`, "Workspace layout"). So the home page became a page of `reporting`, exported by `@bba/reporting`'s `public-api.ts`, and since the web stage the shell's empty route loads it in place of the old `HomePage`. That was a one-time edit of the shell's route, since an area cannot own the root path. The shell's `HomePage` was retired, and its welcome line, its warning and "Su sesión" moved into the new page (UC-REP-003, step 5 and A1; as built, the warning's text kept under the area's own key `reporting.home.noAccess`, since an area's translations hold only its own namespace). Nothing else changes in the landing: sign-in still goes to `/` unless `?volver=` names another page, and the side menu's fixed "Inicio" link still points at `/`. The date is in the URL (`?fecha=`). The page asks UC-REP-003 and UC-REP-004 in parallel; a failure of one shows its error in its own card and leaves the other.
- **"Reportes" gains two entries**, both `report.read`: "Junta directiva" at `/reportes/junta-directiva` (`?anio=`; since ADR-0024 `/tableros/junta-directiva`, full screen with no rail, the old address redirecting) and "Centro de control" at `/reportes/centro-de-control`. The menu's order follows the prototype's tags: the books, the statements, the result by dimension, then these two.
- **Levels** are shown as status tags: `GOOD` "Sano", `WARNING` "Atención", `BAD` "Riesgo" (design system, status tag). An empty figure is "—".
- No CSV on the four pages. The board prints through the books' print layout. Charts were left out of slice 11a-2 (deferred by the user then) and were designed and built with slice 11b ("Web of slice 11b", below).

## Web of slice 11b

Designed 2026-12-01 (the user's approval of 2026-12-01). Built 2026-12-01: the column charts in stage 2 ("Ventas y resultado por mes" on "Inicio" and "Junta directiva", "Comparación de años", and the agings' "Antigüedad"), the bar charts in stage 3 ("Ingresos por región", "Resultado por {tipo}"). As built, a refetch keeps the drawing, undimmed, on the card "Ventas y resultado por mes" (its own request) and on the agings (their pages keep the answer while they read again); on the board and the result by dimension the report's loader shows the page's spinner while it reads again (another year, kind or range). `bba-progress`, which would show over a kept drawing (`states.md`, "Reloading"), is not built. The components and their contract are the design system's (`.claude/skills/design-system/references/components.md`, `bba-column-chart` and `bba-bar-chart`; the colours `chart-*` in `foundations.md`); the decision and the options weighed are ADR-0008's amendment of 2026-12-01.

**Every chart:**

- Sits in its own `bba-card` whose heading names what it plots, and draws only figures the page already has (UC-REP-007 is the one new read). Each chart is one SVG with `role="img"` and an accessible name (the card's heading and the cut), a legend when it has two series or more, and a tooltip on hover and on keyboard focus with the category, each series' name and its value (`bba-tooltip`'s look; values lead, names follow). The marks take one tab stop; the arrow keys move between categories, Home and End to the first and last.
- Has "Ver tabla", a toggle in the chart's own top row, beside the caption (the cut), that swaps the chart for a table of the very figures it draws (one row per category, one column per series, and a total row where the series add up), and back with "Ver gráfica". The table is the accessible equivalent; nothing is only in the tooltip.
- Money is integer cents from the API, formatted with `formatMoney` (es-GT, GTQ) in the ticks, the labels, the tooltip and the table; the ticks are round amounts in cents chosen by the component, compact ("Q 1.2 M") only on the axis. Floating point is used only for pixel geometry. A negative value is written with its sign ("-Q 1,234.00"); the axis spans below zero when a value is negative, with the zero line drawn; the sign is never only a colour.
- Colours are the chart tokens (`foundations.md`, "Chart colours"): gold, the status colours and debit/credit are never a series. One axis per chart (no second y-scale).
- The card owns its states: a skeleton while it loads (`bba-spinner` until `bba-skeleton` is built), its own `bba-error-state` with retry, and its empty state when every value is 0; a failure never holds up the rest of the page. A refetch keeps the previous drawing until the answer comes (as built, only where the card or the page keeps its answer: above).
- Prints with its page, on the light theme, where the page prints (the board, the result by dimension, the two agings); "Ver tabla" and the tooltip are not printed. "Inicio" did not print; "Inicio ejecutivo" prints since 2026-12-08 (the user's decision, UC-REP-003 A4), its card with it. As built, a chart whose table view is on prints that table in place of the drawing (the same figures; accepted in the fix round of slice 11b, parity L4).

**Each page:**

| Page | Chart | Data | Form and colours |
|---|---|---|---|
| "Inicio ejecutivo" (UC-REP-003; "Inicio" until ADR-0024) | Card "Ventas y resultado por mes", after the section "Resultado del año", only for `report.read` (the web neither shows it nor asks UC-REP-007 without it) | UC-REP-007 at the page's date, its own request beside UC-REP-003's and UC-REP-004's (no `asOf` at today, as UC-REP-003 step 2) | `bba-column-chart`: a column per month, January to the date's month ("ene" … "dic"; the last one "nov (al 17)" when cut, written "nov*" under its column as built in stage 3), "Ventas netas" in `chart-series-1`, and "Resultado" as a line with its points in `chart-series-2`, on one axis in GTQ. Caption "Del {01/01} al {fecha}" (with "· *nov: hasta el 17" when the last month is cut, stage 3). Table view: Mes, Ventas netas, Resultado, and "Total" equal to the tiles "Ventas netas" and "Resultado". The tag "Preliminar" (`bba-status-tag` `warning`) in the card's head while the answer's `preliminary` is `true`, as "Resultado del año" carries it; it prints with the card (fix round of slice 11b, the coordinator's decision of 2026-12-01) |
| "Junta directiva" (UC-REP-005) | The same card for the chosen year | UC-REP-007 with `asOf` December 31 of the year, or none for the current year (today), as the board's own `asOf`; its own request beside the board's | As on "Inicio" |
| "Junta directiva" | "Comparación de años", beside the year cards | The board's `years` | `bba-column-chart`, grouped: per year "Ventas netas" (`chart-series-1`) and "Resultado" (`chart-series-2`), one axis. Table view: Año, Ventas netas, Resultado |
| "Junta directiva" | "Ingresos por región", beside the regions table | The board's `regions.rows` | `bba-bar-chart` `ranked`: one bar per row ("Sin asignar" included) by `income`, largest first, one colour (`chart-series-1`, the income's colour on every chart; the regions are not ordered, so no ramp), its share at the bar's end ("80.0 %"; "—" when `incomeShareBp` is null). Empty state when the total income is 0. Table view: Región, Ingresos, % participación |
| "Resultado por dimensión" (UC-REP-002) | "Resultado por {tipo}", above the table | The answer's `rows` | `bba-bar-chart` `diverging`: one bar per row ("Sin asignar" included) by `result`, from the zero line, ranked from the highest result to the lowest (ties in the table's order), a profit in `chart-positive` to the right and a loss in `chart-negative` to the left, the amount at the bar's end; a row at 0 shows its label and no bar. Empty state when every result is 0 (A1 too). Table view: the value, Resultado |
| "Cuentas por cobrar" (UC-SAL-006), "Cuentas por pagar" (UC-PAY-005) | "Antigüedad", under the tiles | The answer's `totals` (the buckets over every row, six since T-AR, not the page; one customer's or supplier's with its filter, and the title names it) | `bba-column-chart`: one column per bucket in order (Corriente, 1–30, 31–60, 61–90, Más de 90, the tiles' labels), the ordinal ramp `chart-seq-1` (Corriente) to `chart-seq-5` (Más de 90). No chart when the answer is empty. Table view: Antigüedad, Saldo, and "Total" equal to the tile "Total por cobrar" or "Total por pagar" |

## Web of slice 18b

Designed 2026-12-08 (the 18b list; V231 `tableros-astra` L28790-28993, the measurements of `render/MEASUREMENTS.md` §2.4, the navy workspace).

- **The frame** (`web/src/app/boards/board-layout.ts`, ADR-0024): the tabs become V231's five, in its order: "Inicio ejecutivo" (`/tableros/inicio-ejecutivo`), "Panel de control" (`/tableros/panel-de-control`), "Junta Directiva" (`/tableros/junta-directiva`), "Gerencia" (`/tableros/gerencia`) and "Rentabilidad por línea de negocio" (`/tableros/lineas-de-negocio`), each shown to whoever may open it (`report.read`, but "Inicio ejecutivo", BR-REP-008). The routes are reporting's `BOARD_ROUTES`.
- **The filter** "Ejercicio" and "Período" ("Todo el ejercicio" and the twelve months) heads every board, in the URL as `?anio=` and `?mes=`, and is kept when the person moves between the tabs.
- **The rail:** the entries `control-panel`, `management` and `business-line-profitability` become built entries of `reporting.menu.ts` under the same ids, so their "Próximamente" goes with no second entry. "Resultado por línea de negocio" in "Reportería" opens the matrix; "Resultado por región" keeps UC-REP-002's page, whose kind selector still offers the business lines. "Inicio ejecutivo" shows to whoever reads one of its parts (`report.read`, `sale.read` or `supplier_invoice.read`; decision 3 (a)).
- **The pieces:** the KPI tiles (`bba-kpi-tile`, a left rule in the level's or the board's colour), the sections as `bba-card` with V231's navy title band, the tables with the navy head, the zebra rows and the total row; the matrix in the compact table; every amount `formatMoney`, every basis-point figure a percentage with one decimal ("20.0 %") and a ratio with two ("1.20"), "—" for `null`; a part `null` is left out, never shown as 0.
- **The table by business line** is one component shared by the four boards (`bba-business-line-table` in `reporting`), each line's name a link to the matrix with `?linea=` and the period.
- **Gerencia's interpretations** are the translation keys `reporting.management.reading.<figure>.<level>` (`currentRatio`, `quickRatio`, `grossMargin`, `netMargin` by `good`, `warning`, `bad`), one sentence each (BR-REP-013).
- **The charts** stay as built (slice 11b): "Ventas y resultado por mes" on "Inicio ejecutivo" and the Junta, "Comparación de años" (net sales and operating result) and "Ingresos por región" (net sales) on the Junta; new on the matrix, "Aporte al resultado operativo" (`bba-bar-chart` `diverging`).
- **Settled for stage 3** (the user's answers, 2026-12-09, to the six points raised at stage 2's report): (1) the Panel's chart "Ventas y resultado por mes" for a single month shows that month alone, the backend as built; (2) the tile is "Inventario valorizado" (the stock's value from inventory, F-2 a), no difference with the ledger's 113 shown; (3) the matrix's total column is "Total"; (4) the matrix page offers "Descargar CSV" (`GET /api/v1/reports/business-line-matrix` with `Accept: text/csv`); (5) `GET /api/v1/stock?low=true` leaves out inactive products, so the count of `LOW_STOCK` and the list's total agree (UC-INV-006 and its test revised; TC-REP-004-06 asserts the equality); (6) the Junta's budget card moves to V231's place among the top cards, follows the board's year and month, and keeps the label "Presupuesto de ventas netas". Reading of (6) built, to be confirmed by the user: for the whole year `annual` is the year's budget and `toDate` runs from January to the range's last month, that month whole; with a month chosen both are that month's budget alone, against that month's net sales (V231's card sums that month's rows, `board` L28904), so each side covers the same months, and the web names the row "Presupuesto del mes".
- **Next session (stage 3, the web):** UC-REP-003 and UC-REP-005 moved to a year and a month, with 18d's budget as built (no port: 18d is merged), its tile and the monthly card's budget moving to the year and month with them; the five tabs in `board-layout.ts`, the filter and the pages; the rail ids `control-panel`, `management` and `business-line-profitability`, and "Resultado por línea de negocio" opening the matrix; the Corporativo seed and `scripts/demo-data.py`; the e2e TC-REP-008-01 and 008-08, TC-REP-009-01 and TC-REP-018-01; the demo manual; screenshots in the light and dark themes; and BR-COA-007's stale back-reference.
- **Print:** each board prints landscape (`@page` landscape, 10 mm margins, the tables at 8 pt; V231 L28645-28653) through the frame's "Imprimir / PDF", on the light theme, with the company and its NIT, the board, the period and "PRELIMINAR"; the filter, the tabs, the links and the toggles are not on paper.

## Questions for the accountant (slice 11a-2)

Two questions for ASTRA's accountant. They are written here and are not yet on the answer page; the user puts them there.

- **11a-2-A, the key figures and their levels (BR-REP-006, BR-REP-007; (4) UC-REP-003, "The tiles").** (1) Are these the definitions you want: net sales as the income statement's; gross margin (net sales − cost of sales) ÷ net sales; net margin = result before ISR ÷ net sales; current ratio = Activo corriente (11) ÷ Pasivo corriente (21); quick ratio = (11 − Inventarios 113) ÷ 21? Should the margins divide by net sales only, as now, or by all income including other income (`OTHER_INCOME`), as the prototype's "Ingresos" (all of family 4)? The board's regions show UC-REP-002's income, net sales plus other income, so its "GRAN TOTAL" differs from the year card's "Ventas netas" by the other income. (2) The prototype divided by total liabilities (all of family 2), and its thresholds were set for that: are 1.20 / 0.90 for the current ratio and 0.85 / 0.65 for the quick ratio right for current liabilities only, and are 20 % / 12 % (gross) and 10 % / 5 % (net) right for ASTRA? (3) When the denominator is negative (returns above sales, current liabilities with a debit balance), we show "—": agreed? (4) Should "Caja y bancos" be the main cash account and the bank accounts, as now, or the whole group 111 "Caja y bancos", including the petty-cash funds (1110102)?
- **11a-2-B, statements by dimension.** The prototype filters the changes in equity by region, branch, cost centre and business line. Balance-sheet and equity lines rarely carry a dimension here (only the result accounts do), so a balance sheet or a statement of changes in equity by dimension would be almost all "Sin asignar". Do you need either? If you do, which accounts of families 1 to 3 should carry a dimension, and should the result of each region appear in its equity?

## Questions for the accountant (slice 18b)

Four flags of slice 18b for ASTRA's accountant (the 18b list's "Accountant flags"; the orchestrator numbers them a-NN on the answer page):

- **"Caja y bancos" is all of group 111** (11a-2-A(4); F-1 b, provisional): petty cash (1110102) included, and a bank account whose ledger account lies outside 111 left out.
- **The margins and the regions on net sales** (11a-2-A(1)/(2), F-3 b).
- **The operating margin's thresholds** (F-4 c: none until given), with BR-REP-007's own (11a-2-A(2)).
- **The matrix's splits** (BR-REP-023): goods are 41101 and services 41102, so 4110103 "VENTA DE ACTIVOS FIJOS" counts as goods while 19c credits 421010101; product cost is 51101 and service cost 51102, so 5110208 "COSTO EN NEGOCIACION DE ACTIVOS" counts as service cost, inside the operating result, while the sale's income (421010101) sits below it.

---

## Use Cases by Actor

### Books reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-REP-001 | Purchases book of a month | `GET /api/v1/reports/purchase-book` | `report.read` | BR-REP-002, BR-REP-004, BR-PAY-008, BR-APR-005 |
| UC-REP-002 | Result by dimension for a range of months | `GET /api/v1/reports/results-by-dimension` | `report.read` | BR-REP-005, BR-FIN-001, BR-FIN-004, BR-FIN-007, BR-DIM-002, BR-ORG-001, BR-APR-005 |
| UC-REP-005 | Board view of a year ("Junta directiva") | `GET /api/v1/reports/board` | `report.read` (the `budget` part also `budget.read`) | BR-REP-024, BR-REP-006, BR-REP-007, BR-REP-005, BR-REP-023, BR-FIN-004, BR-FIN-007, BR-APR-005, BR-REP-021, BR-REP-017, BR-REP-008 Stage 3 of slice 18b (2026-12-09): revised to the board's period, backend and web (`year`, `month`; `results`, `byLine`, `years` over the same window, `regions` with `netSales`; `kpis` and `asOf` left; the budget tile among the top cards, the month's alone with a month chosen: "Settled for stage 3", point 6). |
| UC-REP-006 | Control centre ("Centro de control") | `GET /api/v1/reports/controls` | `report.read` (each section also by its own code, BR-REP-008) | BR-REP-010, BR-REP-008, BR-PER-005, BR-SAL-010, BR-POS-007, BR-TRE-012, BR-INT-004, BR-APR-005 |
| UC-REP-007 | Results month by month ("Resultados mensuales") | `GET /api/v1/reports/monthly-results` | `report.read` (each month's `budget` also `budget.read`) | BR-REP-011, BR-FIN-001, BR-FIN-004, BR-FIN-007, BR-APR-005, BR-REP-021, BR-REP-008 |
| UC-REP-020 | Margins per family ("Márgenes por familia") | `GET /api/v1/reports/family-margins` | `report.read` and `stock_cost.read` | BR-REP-025, BR-SAL-015, BR-JRN-014, BR-APR-005 |
| UC-REP-021 | ABC profitability ("Rentabilidad ABC") | `GET /api/v1/reports/abc-profitability` | `report.read` and `stock_cost.read` | BR-REP-026, BR-SAL-015, BR-JRN-014, BR-INV-015, BR-APR-005 |
| UC-REP-008 | Panel de control | `GET /api/v1/reports/panel` | `report.read` (each part also by its own code, BR-REP-008) | BR-REP-012, BR-REP-024, BR-REP-006, BR-REP-008, BR-REP-023, BR-INV-004, BR-FIN-004, BR-FIN-007, BR-APR-005 |
| UC-REP-009 | Gerencia | `GET /api/v1/reports/management` | `report.read` (cash, receivables and payables also by their codes, BR-REP-008) | BR-REP-013, BR-REP-024, BR-REP-006, BR-REP-007, BR-REP-008, BR-REP-023, BR-FIN-004, BR-FIN-005, BR-FIN-007, BR-SAL-021, BR-PAY-007, BR-APR-005 |
| UC-REP-018 | Business-line matrix ("Rentabilidad por línea de negocio") | `GET /api/v1/reports/business-line-matrix` | `report.read` | BR-REP-023, BR-REP-024, BR-FIN-004, BR-FIN-001, BR-FIN-007, BR-DIM-002, BR-APR-005 |

### Budget Use Cases (slice 18c)

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-REP-010 | A year's budget versions, and the amount in force of one account | `GET /api/v1/budget-versions` | `budget.read` | BR-REP-015, BR-REP-017, BR-APR-005 |
| UC-REP-011 | See a budget version (lines, months, original, rounds; CSV, print) | `GET /api/v1/budget-versions/{id}` | `budget.read` | BR-REP-014, BR-REP-017, BR-REP-018, BR-APR-002, BR-APR-005 |
| UC-REP-012 | Create a budget version | `POST /api/v1/budget-versions` | `budget.prepare` (`Idempotency-Key`) | BR-REP-015, BR-REP-016, BR-REP-014, BR-APR-005 |
| UC-REP-013 | Change a draft's lines | `PUT /api/v1/budget-versions/{id}/lines` | `budget.prepare` (the draft's creator) | BR-REP-014, BR-REP-015, BR-REP-016, BR-REP-018, BR-COA-004, BR-APR-005 |
| UC-REP-014 | Submit a budget version for approval | `POST /api/v1/budget-versions/{id}/submit` | `budget.prepare` (the draft's creator) | BR-REP-015, BR-REP-016, BR-REP-018, BR-APR-001, BR-APR-002, BR-APR-005 |
| UC-REP-015 | Approve a budget version | `POST /api/v1/budget-versions/{id}/approve` | `budget.approve` | BR-REP-015, BR-REP-016, BR-REP-018, BR-APR-001, BR-APR-002, BR-APR-005 |
| UC-REP-023 | Discard a budget draft | `POST /api/v1/budget-versions/{id}/discard` | `budget.prepare` (the draft's creator) or `budget.approve` | BR-REP-015, BR-REP-016, BR-APR-005 |
| UC-REP-024 | Reject a budget version | `POST /api/v1/budget-versions/{id}/reject` | `budget.approve` | BR-REP-015, BR-REP-016, BR-APR-001, BR-APR-002, BR-APR-005 |
| UC-REP-016 | Budget against actual ("Presupuesto y ejecución"; CSV, print) | `GET /api/v1/reports/budget-execution` | `budget.read` and `report.read` | BR-REP-020, BR-REP-017, BR-REP-014, BR-FIN-004, BR-FIN-001, BR-FIN-007, BR-REP-008, BR-APR-005 |

### Signed-in user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-REP-003 | Home page with the company's key figures | `GET /api/v1/reports/dashboard` | signed in (`@AuthenticatedOnly`); each part by its own code (BR-REP-008) | BR-REP-006, BR-REP-007, BR-REP-008, BR-REP-023, BR-REP-024, BR-FIN-001, BR-FIN-004, BR-FIN-007, BR-SAL-021, BR-PAY-007, BR-APR-005 Stage 3 of slice 18b (2026-12-09): revised to the board's period, backend and web (`year`, `month`; `results`, `receivables`, `payables`, `byLine`; liquidity, cash and the stock's value left for the boards); `DashboardApiTest` and `DashboardGatesApiTest` revised, TC-REP-003-03, -06 and -08 reassigned. |
| UC-REP-004 | The work waiting for me ("Por atender") | `GET /api/v1/reports/pending` | signed in (`@AuthenticatedOnly`); each line by the codes that act on it (BR-REP-009) | BR-REP-009, BR-REP-008, BR-APR-002, BR-PUR-001, BR-PUR-002, BR-PUR-010, BR-PAY-021, BR-PAY-022, BR-POS-007, BR-SAL-013, BR-INT-004, BR-INV-004 |

### Treasury Use Cases (slice 14g)

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-REP-025 | The treasury tray ("Bandeja de Tesorería") | `GET /api/v1/reports/treasury-tray` | signed in (`@AuthenticatedOnly`); each kind by its document's read code, none of them `403` | BR-TRE-025, BR-REP-008, BR-APR-005 |
| UC-REP-027 | The cash flow, historical and projected ("Flujo de caja histórico y proyectado") | `GET /api/v1/reports/cash-flow-projection` | `cash_flow_plan.read` (each flow behind a figure by its source's code) | BR-TRE-024, BR-TRE-017, BR-TRE-021, BR-TRE-022, BR-TRE-023, BR-REP-008 |
| UC-REP-028 | The flows behind a projected figure | `GET /api/v1/reports/cash-flow-projection/items` | `cash_flow_plan.read` (each flow by its source's code) | BR-TRE-024, BR-REP-008 |

### Tax Use Cases (slice 14f)

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-REP-026 | IVA withheld from the company ("Retenciones de IVA recibidas") | `GET /api/v1/reports/vat-withheld` | `report.read` | BR-SAL-035, BR-TRE-014, BR-APR-005 |

---

## Use Cases

### UC-REP-001: Purchases book of a month

**Goal:** The accountant reads, prints or downloads the month's purchases book: every live supplier invoice of the month with its bases, its IVA and its total, and the month's summary.

**Description:** For one month, lists the supplier invoices that are `CONTABILIZADA` and dated in the month (BR-REP-004). A voided invoice (`ANULADA`) is left out (user, 2026-11-28). An invoice falls in the month of its invoice date, the DTE's date, not of its recording or its stock date (BR-INV-011). Since slice 13b (ADR-0023 amendment 3, accepted by the user 2026-12-08; provisional with Decision 3 until the accountant answers a-73) a closed month's book never changes: an invoice is booked in its entry's month, so one dated in a closed month and posted later (BR-JRN-018) is listed in the month it posts, showing its own date and the day booked; a void whose reversal falls after the invoice's book month (BR-JRN-019) leaves the invoice there as declared and adds a reversal row, every amount negated, in the month of the void. Rows come in chronological order: the day booked, then the invoice date, then the internal number (`CMP-YYYY-NNNNNN`), an invoice before its reversal, then `id`.

**Revision 14b stage 2 (BR-REP-004 as revised, BR-PAY-041; provisional until the accountant answers):** a `NOFEL` invoice (a non-FEL document typed with its support) is no row of the book, in any month, in the screen, the print and the CSV: it is not a DTE and gives no IVA credit, so it has no place in SAT's purchases book as today's format reads it.

Each row shows:
- the document: the DTE's type as the invoice stores it (D1; marked when the migration inferred it), series and number, and the internal number;
- the supplier: its NIT and legal name as the invoice copied them at recording (D3);
- the amounts: the bases of the goods lines (`INVENTARIO`), the services lines (`GASTO`) and the fixed-asset lines (`ACTIVO_FIJO`, a field of its own in the API and the CSV, shown under "Compras" on screen until a-24, D2), the IVA, the amount that gives no credit, the small taxpayer's amount, and the total.

The amounts as the invoice stores them (BR-PAY-008):

- **With IVA credit** (`vat_credit` true): each kind's base is the sum of its lines' `base`, `vat` is the invoice's `vat_total`, and `noCredit` and `smallTaxpayer` are 0.
- **Without IVA credit** (`vat_credit` false; D4): the IVA is part of the cost (BR-PAY-008), so the invoice's `total` goes in one place: `smallTaxpayer` when its type is `FPEQ`, else `noCredit`. The three bases and `vat` are 0, as the sales book's exempt sale has bases of 0 and its total in `exempt`.
- **The IDP** (since slice 17-rest stage 5; BR-TAX-024, BR-TAX-030): the invoice's `idp` in a column of its own, with or without IVA credit; without credit `noCredit` or `smallTaxpayer` is the total less the IDP. A reversal row negates it as the others.
- **Every row:** `goodsBase + servicesBase + fixedAssetsBase + vat + noCredit + smallTaxpayer + idp = total`.

A summary closes the month: the count of documents and the total of each column (BR-REP-002). The book is marked preliminary (`preliminary: true`, "PRELIMINAR" on the screen and in the print) until the accountant answers a-24, the book's format (user, 2026-11-28).

**What a later void does.** A void reverses the entry on the invoice's date, so it needs the invoice's period open (UC-PAY-004). An invoice voided while its month is still open leaves that month's book. While the month is closed, its book does not change; a reopened month (UC-PER-004) can lose a row again.

**Served by** `reporting`, which reads the purchasing tables directly, like the sales book (Module Overview); not `supplier` (D3).

**Decisions** (user, 2026-11-28, Claude's recommendations accepted; D2 the coordinator's call):

- **D1, the DTE type.** `supplier_invoice` stores a required `dte_type` (`FACT`, `FCAM`, `FPEQ`). UC-PAY-003 takes it in the body, UC-INT-004 prefills it from the row (read-only, checked against the row) and UC-INT-005 sets it from the row. An `FPEQ` never claims IVA credit (BR-PAY-008 as revised). The migration types the invoices recorded before: from their DTE row when one records them, else inferred and marked `dte_type_inferred`. The change, its migration and how the mark is shown: `UseCase-PAY.md`, "What slice 11a-1 adds".
- **D2, the fixed-asset lines:** their own field `fixedAssetsBase` in the API and the CSV, added into "Compras" on screen and in the print until a-24.
- **D3, the supplier's NIT and name:** copied onto the invoice at recording (`supplier_nit`, `supplier_name`), as a sale keeps its receiver; backfilled from the supplier's current values. The book shows the copy.
- **D4, an invoice without IVA credit:** its total in "No genera crédito", or in "Pequeño contribuyente" when `FPEQ`, with no base and no IVA (above).

This slice changes built use cases (UC-PAY-001..003, UC-INT-004, UC-INT-005), which keep their status; the test cases of those changes are TC-REP-001-07..14 below, as the changes of 6c-1 were written under UC-PAY-003.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens Reportes, Libro de compras, or changes the month |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-REP-002, BR-REP-004, BR-PAY-008, BR-PAY-009, BR-INT-005, BR-TAX-006, BR-APR-005, BR-TAX-024, BR-TAX-030

**Prototype:** `purchaseBook` L5272, `purchaseBookRender` L5277 (rows L5279-5281, columns L5283, footer L5285; wrapper L6091-6092). Deliberate differences: the parity table "Libro de Compras".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Libro de compras"; the current month is chosen |
| 2 | Web | Sends `GET /api/v1/reports/purchase-book?year=2026&month=11` |
| 3 | System | Validates the parameters. In one read-only transaction (one snapshot), reads the tenant's invoices booked in the month through `supplier_invoice_date_idx`, the late ones through `journal_entry_late_document_idx` and the reversal rows through `journal_entry_reversal_idx` (`PurchasesBookService.BOOK`), one page plus one row. Each comes with its lines' bases summed by kind, its DTE type and its supplier's copied NIT and name. Aggregates the month's summary in SQL over all of them |
| 4 | System | Answers `200` with the rows, `summary` and `preliminary: true` |
| 5 | Web | Shows "Libro de compras" with the tag "Preliminar", the pickers "Año" and "Mes" (`?anio=&mes=&pagina=`), and a strip with the month's count of documents, IVA and total (shown in the empty month too, A2). Then the table: Fecha, Tipo Doc., Serie, Número, Interno (CMP, a link to the invoice for `supplier_invoice.read`), NIT, Proveedor, No genera crédito, Peq. contrib., Compras (goods and fixed assets, D2), Servicios, IVA, IDP (since slice 17-rest stage 5), Total. An inferred type shows an asterisk, with the footnote "* Tipo de DTE inferido al migrar; verifíquelo contra el DTE" under the table. An amount of 0 shows as "—". The footer reads "TOTALES · {n} DOCUMENTOS" with the column totals. "Imprimir" and "Descargar CSV". The heading "REGISTRO DE COMPRAS", "OPERACIÓN DEL MES · {01/MM/AAAA} AL {fin}" and "PRELIMINAR" are the print layout's (A3), not the screen's |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report"):

**E1: Invalid month** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` when: `year` or `month` is missing or not an integer; `month` is outside 1 to 12; the month is before January 2026 (the first month an invoice can be dated, BR-PAY-009) or after the current one in `America/Guatemala`; or the request has an unknown parameter (`sort` included). A `size` outside 1 to 200 answers `400 PAGE_SIZE_INVALID` |

**E2: CSV too large** (at Step 3) [api] `FIN_EXPORT_TOO_LARGE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv`, the month holds more rows than one download allows (50 000, the books' cap). Answers `422` with `params.max`; writes no audit event |

#### Alternative Flows

**A1: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Descargar CSV" sends the same request with `Accept: text/csv` |
| 2 | System | Answers the whole month as `libro-de-compras-<año>-<mes>.csv` in the common format (Spanish headers, amounts as decimal text, the formula guard on text cells; "Activos fijos" and "Tipo inferido" (Sí / No) as columns of their own), with a first row "PRELIMINAR" while `preliminary`, then the header (Fecha, Tipo Doc., Tipo inferido, Serie, Número, Interno, NIT, Proveedor, No genera crédito, Peq. contrib., Compras, Activos fijos, Servicios, IVA, IDP (since slice 17-rest stage 5), Total; "Compras" the goods only, the fixed assets in their own column), and the summary as one last row "Totales" with "{n} documentos" under Proveedor, and writes `report.export` |

**A2: An empty month** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Sin compras en el período." with the summary at 0 |

**A3: Print** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Imprimir" |
| 2 | Web | A month of one page prints as shown. Otherwise the web reads every page of 200 from page 1, at most 5 000 rows (else "El rango es demasiado grande para imprimirlo desde la pantalla…" and no print). Each page is its own request and its own snapshot, so the web checks that the pages agree before printing: every page answered the same `summary`, no `invoiceId` repeats, and the rows number `summary.documentCount`. When they do not (an invoice recorded or voided while the pages were read shifts the offset pages, repeating or skipping a row), it reads again once from page 1; when they still do not, it says "Los documentos del mes cambiaron mientras se preparaba la impresión. Vuelva a intentarlo en un momento." and does not print (since the fix round of slice 11a-1, L2 of its security review; `readWholeMonth` and `pagesAgree` in `reporting`'s `shared/print-pages.ts`, unit spec) |
| 3 | Web | Prints the print layout with the heading "REGISTRO DE COMPRAS", "OPERACIÓN DEL MES · {01/MM/AAAA} AL {fin}" and "PRELIMINAR" and the month's summary |

#### API Endpoint

`GET /api/v1/reports/purchase-book`: synchronous, read-only.

- **Parameters:** `year`, `month` (both required). **Offset pagination** (`page`, `size`; default 50, at most 200). **Filter whitelist:** none beyond the month. **No sort parameter:** the order is the book's (invoice date, then the internal number, then `id`), served by `supplier_invoice_date_idx`. No `If-Match`, no `Idempotency-Key` (a read).
- **Row:** `{ invoiceId, invoiceDate, bookedOn, reversal, dteType, dteTypeInferred, dteSeries, dteNumber, number, supplierNit, supplierName, vatCredit, goodsBase, servicesBase, fixedAssetsBase, noCredit, smallTaxpayer, vat, idp, total }` (`idp` since slice 17-rest stage 5), amounts in cents; `supplierNit` and `supplierName` the invoice's copies; no supplier id (removed in the fix round of slice 11a-1, the user's decision on L3 of its security review, 2026-11-30: the screen never read it, and the sales book's row carries no customer id either). Each row satisfies `goodsBase + servicesBase + fixedAssetsBase + vat + noCredit + smallTaxpayer = total`. Since 13b `bookedOn` is the day the row is booked (the entry's date, the invoice date unless it posted late; a reversal row's void date) and `reversal` marks a reversal row, whose amounts are negated. The web shows under the date "Registrada el {fecha}" for a late invoice and "Anulada el {fecha}: reversión de un mes ya declarado" for a reversal row; the summary adds "Reversiones" when there are any; the CSV adds the columns "Registrada" and "Reversión" after "Interno".
- **`summary`:** `{ documentCount, reversalCount, goodsBase, servicesBase, fixedAssetsBase, noCredit, smallTaxpayer, vat, idp, total }` over the whole month, in every page; `documentCount` the invoices booked in the month, `reversalCount` the reversal rows, whose amounts are subtracted.
- **`preliminary`:** `true` until a-24 is answered.
- **Counts:** `summary` counts and sums the month's documents with an aggregate. It is justified: one month of one company, bounded (hundreds of rows), read when a person opens the book (`db/CLAUDE.md`, "Counters", rule 5). The rows are `hasNext`.

**Sample Response** `200`, shortened to one row

```json
{ "year": 2026, "month": 11, "preliminary": true,
  "items": [ { "invoiceId": "0193d0a1-…", "invoiceDate": "2026-11-12", "dteType": "FACT", "dteTypeInferred": false, "dteSeries": "A1B2C3D4", "dteNumber": "1234567890",
               "number": "CMP-2026-000041", "supplierNit": "12345678", "supplierName": "Distribuidora del Norte, S.A.",
               "vatCredit": true, "goodsBase": 100000, "servicesBase": 25000, "fixedAssetsBase": 0, "noCredit": 0, "smallTaxpayer": 0,
               "vat": 15000, "idp": 0, "total": 140000 } ],
  "summary": { "documentCount": 1, "goodsBase": 100000, "servicesBase": 25000, "fixedAssetsBase": 0, "noCredit": 0, "smallTaxpayer": 0, "vat": 15000, "idp": 0, "total": 140000 },
  "page": { "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400), `FIN_EXPORT_TOO_LARGE` (422).

#### Test Cases

The api tests of TC-REP-001-01..06 live in `reporting`, which serves the book. They record invoices through purchasing's API, as the inventory book's do (TC-PAY-003-27). TC-REP-001-07..14 test this slice's changes to UC-PAY-003, UC-INT-004 and UC-INT-005 and the migration: they live in `purchasing` (07..11; 14, an e2e case, in `web/e2e/pay.supplier-invoices.spec.ts`) and `integrations` (12, 13), the modules that implement them; built 2026-11-28 (stage 1), the book's halves of 09 and 11 with the book.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-001-01 | Book on screen | Invoices the spec records this month: one with goods and services lines and IVA credit, one without credit | Open "Libro de compras"; print | The two rows; the footer's count and totals; the tag "Preliminar" | The print layout shows "REGISTRO DE COMPRAS", the period and "PRELIMINAR"; a row's internal number opens the invoice | e2e |
| TC-REP-001-02 | Which invoices and their columns | This month: an invoice with an `INVENTARIO` and a `GASTO` line and IVA credit; one without credit; an `FPEQ`; one with an `ACTIVO_FIJO` line; a voided one. One dated last month and recorded this month (its stock date is this month's, BR-INV-011) | `GET /reports/purchase-book` for this month | `200` | The live invoices dated this month only: not the voided one, not the one dated last month (it is in last month's book although its stock entered this month). The first row has `goodsBase` and `servicesBase` from its lines' bases and `vat` its IVA. The one without credit has `noCredit` = its total, its bases and `vat` 0; an `FPEQ` has `smallTaxpayer` = its total and `noCredit` 0; the `ACTIVO_FIJO` line is in `fixedAssetsBase`. On every row the columns sum to `total`. Order by date, then number, then `id` (two on one date). `summary` is the sums of the rows, `documentCount` the rows. `preliminary` true | api |
| TC-REP-001-03 | A later void leaves the month | An invoice dated last month, whose period is still open | The book of last month; void the invoice (UC-PAY-004); the book again | The row, then no row | The summary drops by the invoice's amounts | api |
| TC-REP-001-04 | Paging, CSV and parameters | 120 live invoices this month | `size=50` pages 1 to 3; `Accept: text/csv`; no `month`; `month=13`; `year=2025&month=12`; next month; `sort=total`; `size=201` | Pages of 50, 50 and 20 with the same `summary` on each. The CSV has 120 rows, the "PRELIMINAR" row and the summary, and `report.export` is written. `400 QUERY_PARAM_INVALID` five times; `400 PAGE_SIZE_INVALID` | The CSV's amounts as decimal text; a supplier name starting with `=` prefixed (the common CSV rule); JSON without `Accept: text/csv`, and then no audit event | api |
| TC-REP-001-05 | CSV too large | A month over the cap (the cap lowered for the test) | `Accept: text/csv` | `422 FIN_EXPORT_TOO_LARGE` | `params.max`; no audit event | api |
| TC-REP-001-06 | Tenant isolation and no permission | Invoices in tenants A and B; a purchasing user (`COMPRAS_AUX`, no `report.read`) | `GET` as a reader of B; as the purchasing user | Only B's rows and summary; `403 AUTH_FORBIDDEN` with `params.permission` `report.read` | A's invoice ids never appear | api |
| TC-REP-001-07 | The DTE type is required (UC-PAY-003 E2, BR-PAY-009) | A `GENERAL_12` supplier | The sample request of UC-PAY-003 without `dteType`; with `"dteType": "NCRE"`; with `FCAM` | `400 VALIDATION_FAILED` with `REQUIRED` on `dteType`; `NOT_ALLOWED_VALUE` with `params.allowed` `FACT`, `FCAM`, `FPEQ`; `201` | The answer and UC-PAY-002 give `dteType` `FCAM` and `dteTypeInferred` false; the audit event's `after` has `dteType`; nothing saved for the refusals | api |
| TC-REP-001-08 | An `FPEQ` claims no IVA credit, recorded by hand (UC-PAY-003 E6, BR-PAY-008, BR-TAX-006) | A `GENERAL_12` supplier | `dteType` `FPEQ` with `vatCredit` true; then false | `422 PAY_VAT_CREDIT_NOT_ALLOWED` with `params.dteType` `FPEQ`; then `201` with IVA 0 | As the owner role, an invoice `FPEQ` with `vat_credit` true is refused by the invoice's check | api |
| TC-REP-001-09 | The supplier's NIT and name are copied at recording (D3) | A supplier with NIT N1 and name A | Record an invoice; change the supplier's name to B and its NIT to N2 (UC-SUP-004, then its approval); read the invoice and the book | `201`; `200` | The invoice and the book's row keep N1 and A, and the row carries no `supplierId` (since the fix round of slice 11a-1); the supplier's page shows N2 and B; as the owner role, a change of `supplier_nit`, `supplier_name`, `dte_type` or `dte_type_inferred` is refused by the status guard | api |
| TC-REP-001-10 | The migration types the invoices recorded before (D1) | The database at the migration before, as the owner role: an invoice a `REGISTRADA` row of type `FCAM` records; one of a row `FPEQ`; a hand-recorded one with IVA credit from a supplier now `PEQUENO`; one without credit from a `PEQUENO` supplier; one without credit from a `GENERAL_12` supplier | Run the migration | Each typed | `FCAM` and `FPEQ` with `dte_type_inferred` false; `FACT` inferred (it claimed credit); `FPEQ` inferred; `FACT` inferred; every invoice's `supplier_nit` and `supplier_name` its supplier's current values; the four columns `NOT NULL` after it | api |
| TC-REP-001-11 | The inferred mark is shown | An invoice the migration typed as inferred | UC-PAY-002; the book; its CSV | `200` | `dteTypeInferred` true on the invoice and the row; the CSV's "Tipo inferido" "Sí" | api |
| TC-REP-001-12 | A row's record carries the row's type (UC-INT-004 E4, BR-INT-005) | A `LISTA` row of type `FCAM` | Record it with `dteType` `FACT`; then `FCAM` | `422 INT_ROW_MISMATCH` with `params.field` `dteType` and `params.expected` `FCAM`; then `200` | The invoice's `dteType` is `FCAM`, not inferred; nothing saved for the refusal. Its database half (stage 2, migration `int_dte_row_invoice_type`): as the owner role, the row linked to a `FACT` invoice of its DTE is refused at commit by the agreement check (`UseCase-INT.md`, "Triggers and checks") | api |
| TC-REP-001-13 | A bulk record sets each type from its row (UC-INT-005) | Two ready rows, `FACT` and `FPEQ` | Record both in bulk | `200` | The invoices' `dteType` `FACT` and `FPEQ`, not inferred; the `FPEQ` without IVA credit; each copies its supplier's NIT and name | api |
| TC-REP-001-15 | A closed month's book never changes (slice 13b, ADR-0023 amendment 3) | October with an invoice, one voided within October and one kept; October closed | Record an invoice dated in October (it posts on 17/11); void an October invoice (reversed on 17/11); October's and November's books | October's answer identical to the one before the close; November: the late invoice (its own date, `bookedOn` 17/11) and the reversal row (`reversal`, every amount negated) | `documentCount` 1, `reversalCount` 1, the summary the rows' sum; the invoice voided within October in neither | api |
| TC-REP-001-16 | The IDP of a fuel purchase in its own column (slice 17-rest stage 5, BR-TAX-024, BR-TAX-030) | `FUEL_IDP` named; in November an invoice with IVA credit and IDP 47.00, one without credit and IDP 10.00, an `FPEQ` with IDP 5.00, one without IDP; one of October with IDP 20.00, October closed, then voided | November's book and its CSV | `200` | `idp` 4700, 1000, 500 and 0; `noCredit` 10 000 and `smallTaxpayer` 5000 (the totals less the IDP); the reversal row's `idp` −2000; every row's columns add up to its total, the summary to the rows, its `idp` 4200; the CSV's header "IVA", "IDP", "Total" and the row's 47.00 before its total | api |
| TC-REP-001-17 | A non-FEL document is not in the book (revision 14b stage 2) | A month with a `FACT` invoice and a `NOFEL` one | Read the book; its CSV | One row | The summary's counts and totals leave the `NOFEL` out | api |
| TC-REP-001-14 | The form's type (UC-PAY-003 on screen) | A `PEQUENO` supplier and a `GENERAL_12` one | Open "Registrar factura" with each; with the second choose "Factura pequeño contribuyente" | "Tipo de DTE" preselected "Factura pequeño contribuyente", then "Factura"; choosing the small taxpayer's turns "Crédito fiscal IVA" off and disables it | The invoice's page shows the type | e2e |

---

### UC-REP-002: Result by dimension for a range of months

**Goal:** The finance manager sees how much each region, branch, cost centre, business line or project earned and spent in a range of months, and its share of the income.

**Description:** For a kind of dimension and a range of whole months of one fiscal year (BR-FIN-007), the system reads the journal lines of the range on accounts of families 4, 5 and 6, posted and voided alike (BR-FIN-001: an entry and its reversal net to zero, as in the stored balances). It sums them by the line's value of the kind; for `regions` that is the region of the line's branch (BR-ORG-001).

Each row's columns are sums of the sections of BR-FIN-004 for its lines (Claude's choice, for the accountant with BR-FIN-004):

| Column | Sections of UC-FIN-004 | Sign |
|---|---|---|
| `netSales` ("Ventas netas", since slice 18b) | `NET_SALES`: family 41 less the discount accounts under 4110105 and 4110205 (BR-REP-005 as revised 2026-12-08, F-3 b: the Junta's regions show it) | credit less debit |
| `income` ("Ingresos") | `NET_SALES` + `OTHER_INCOME`: family 41 less the discount accounts under 4110105 and 4110205, plus family 4 outside 41 | credit less debit |
| `cost` ("Costos") | `COST_OF_SALES`: family 5 | debit less credit |
| `expenses` ("Gastos") | `OPERATING_EXPENSES`: family 6 without the accounts under 6130101 and 6130102 | debit less credit |
| `financial` ("Financieros") | `FINANCIAL_INCOME` − `FINANCIAL_EXPENSES`: the accounts under 6130102 (credit less debit) less those under 6130101 (debit less credit) | signed |
| `result` ("Resultado") | `income` − `cost` − `expenses` + `financial` = `RESULT_BEFORE_TAX` | signed |
| `incomeShareBp` ("% participación") | `income` × 10 000 ÷ the total income, rounded half away from zero (it differs from half up only for a negative income, a row of returns), in basis points; `null` when the total income is 0 | signed |

**Which rows.** There is one row for every active value of the kind, with zeros when it has no lines. There is one for an inactive value only when it has lines in the range (Claude's choice: the prototype lists every value, `ENT.regions` L4083). Then one row "Sin asignar" (`value: null`), always last and always present, holds the lines that carry no value of the kind (BR-REP-005). For regions and branches, those are the lines without a branch. No value is guessed (BR-DIM-002).

**The totals** are the sums of the rows. They equal UC-FIN-004's for the same range to the cent: `totals.result` is its `result`, and `totals.income`, `cost`, `expenses` and `financial` are its sections combined as above (BR-REP-005). The shares are rounded one by one and need not add to 10 000.

The report is preliminary, as the income statement is (BR-FIN-004 is Draft): `preliminary: true`.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens Reportes, Resultado por región (until slice 18b also por línea de negocio, which opened the same screen with that kind; since then that entry opens the matrix, UC-REP-018), changes the kind or the range |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-REP-005, BR-FIN-001, BR-FIN-004, BR-FIN-007, BR-DIM-002, BR-ORG-001, BR-APR-005

**Prototype:** `bbafRegion` L4081-4090, `bbafBusinessLine` L4092-4100. Deliberate differences: the parity table "Resultado por Región".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Resultado por región"; the kind is `regions` and the range January to the current month of the current year in `America/Guatemala` |
| 2 | Web | Sends `GET /api/v1/reports/results-by-dimension?kind=regions&from=2026-01&to=2026-11` |
| 3 | System | Validates the parameters. In one read-only transaction (one snapshot), checks that the range's year has periods (else A1), then reads the lines dated in the range (an entry's date lies in its period) on accounts of families 4 to 6, joined to the chart for the family. It sums them by the value of the kind (the branch's region for `regions`) and by the section of BR-FIN-004, with a null value for the lines without one (the index and the plan: "Entities"), and reads the kind's values |
| 4 | System | Builds a row per value (Description, "Which rows"), the "Sin asignar" row last, each row's result and share, and the totals |
| 5 | System | Answers `200` |
| 6 | Web | Shows the kind picker, the range and the tag "Preliminar". Then the table: the value's code and name (or "Sin asignar"), Ingresos, % participación (one decimal; "—" when `null`), Costos, Gastos, Financieros, Resultado (a negative result in the error tone), and the footer "GRAN TOTAL" with the totals and "100.0 %" when the total income is not 0. "Imprimir" and "Descargar CSV". Since slice 11b (designed 2026-12-01), above the table the chart "Resultado por {tipo}": diverging horizontal bars of each row's `result`, "Sin asignar" included, ranked from the highest to the lowest, with "Ver tabla" ("Web of slice 11b") |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md`:

**E1: Invalid kind or range** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` when: `kind` is missing or none of `regions`, `branches`, `cost-centers`, `business-lines`, `projects`; `from` or `to` is missing or not `YYYY-MM`; `from` is after `to`; the two are in different years (BR-FIN-007, as UC-FIN-004); or the request has an unknown parameter (`sort` included) |

#### Alternative Flows

**A1: A year not opened** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The range's year has no periods (a year before the first one opened, or after the current one), so nothing moved in it; the year is not otherwise bounded, unlike UC-REP-001's months (E1). Answers `200` with every active value and "Sin asignar" at zero, totals 0 and every share `null`, as a year not opened answers in UC-FIN-001 (A1) |

**A2: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv`, answers `resultado-por-<tipo>-<desde>-<hasta>.csv`, `<tipo>` a Spanish slug of the kind (`regiones`, `sucursales`, `centros-de-costo`, `lineas-de-negocio`, `proyectos`; the coordinator's call, 2026-11-30), `<desde>` and `<hasta>` as `YYYY-MM`, in the common format: the header (Código, Nombre, Ingresos, % participación, Costos, Gastos, Financieros, Resultado), one row per value (code, name, the columns, the share as a decimal percentage with two places, empty when `null`), "Sin asignar" with an empty code, and the totals row "Gran total" (its share 100.00 when the total income is not 0, else empty); no "PRELIMINAR" row. Writes `report.export` with the kind and the range. The file is at most the values of one kind (tens of rows), so it has no size cap |

#### API Endpoint

`GET /api/v1/reports/results-by-dimension`: synchronous, read-only, not paginated (the values of one kind, tens of rows, plus one).

- **Parameters:** `kind` (required: `regions`, `branches`, `cost-centers`, `business-lines`, `projects`, the path tokens of UC-DIM-001), `from`, `to` (`YYYY-MM`, required, same year). **Filter whitelist:** those three. **Sort:** fixed. The values come in code ascending (for branches the code, which begins with the region's), then `id`, and "Sin asignar" is last. No sort parameter. No `If-Match`, no `Idempotency-Key` (a read).
- **Row:** `{ value: { id, code, name, active } | null, netSales, income, cost, expenses, financial, result, incomeShareBp }`, amounts in cents; `value` `null` is "Sin asignar".
- **`totals`:** `{ netSales, income, cost, expenses, financial, result }`; `totals.netSales` equals UC-FIN-004's `NET_SALES` for the range (since slice 18b). The CSV keeps its columns.
- **`preliminary`:** `true` (BR-FIN-004 is Draft).
- **Counts:** none (no count of rows or lines). The rows are sums of journal lines aggregated in SQL (justified: the stored balances carry no dimension, and the plan is measured at build, "Entities"). A row has no count of lines.

**Sample Response** `200`, shortened

```json
{ "kind": "regions", "from": "2026-01", "to": "2026-11", "preliminary": true,
  "rows": [
    { "value": { "id": "0193a5c2-…", "code": "01", "name": "Región Metropolitana", "active": true },
      "income": 800000, "cost": 300000, "expenses": 200000, "financial": -5000, "result": 295000, "incomeShareBp": 8000 },
    { "value": null, "income": 200000, "cost": 50000, "expenses": 100000, "financial": 0, "result": 50000, "incomeShareBp": 2000 }
  ],
  "totals": { "income": 1000000, "cost": 350000, "expenses": 300000, "financial": -5000, "result": 345000 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The api tests live in `reporting`. They post entries through the ledger's API with dimensions on their lines, and sales and invoices through their modules' APIs.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-002-01 | Result by region on screen | Entries this year on branches of two regions, one entry with no branch | Open "Resultado por región"; then choose "Líneas de negocio" | The regions' rows and "Sin asignar", the totals and "GRAN TOTAL"; then the business lines' rows | The tag "Preliminar"; the kind and the range in the URL; print shows the company and the range | e2e |
| TC-REP-002-02 | Rows, columns and the unassigned row | This year: a sale on branch 0101, a cost of sales on 0101, an expense on 0201, a financial expense (under 6130101) on 0201, an income line with no branch, a sales discount on 0101 | `kind=branches` for the year to date | `200` | 0101's `income` is the sale less the discount, its `cost` the cost of sales. 0201's `expenses` excludes the financial expense, which is its `financial` (negative). The income with no branch is in "Sin asignar", last. Every active branch has a row, zero if it has no lines. `result` = income − cost − expenses + financial on each row | api |
| TC-REP-002-03 | The totals equal the income statement | The same, plus other income (family 42) and a voided expense entry | Each of the five kinds over the same range; then UC-FIN-004 for it | `200` | For every kind, `totals.result` equals UC-FIN-004's `result`; `totals.income` its `NET_SALES` + `OTHER_INCOME`; `totals.cost` its `COST_OF_SALES`; `totals.expenses` its `OPERATING_EXPENSES`; `totals.financial` its `FINANCIAL_INCOME` − `FINANCIAL_EXPENSES`, to the cent. The voided entry and its reversal net to zero in their row (BR-FIN-001) | api |
| TC-REP-002-04 | Region through the branch; values with no movement | Two regions, three branches (two in one region), a region with an inactive branch; an inactive cost centre with lines and another without | `kind=regions`; `kind=cost-centers` | The region's row sums its two branches' lines. The inactive cost centre with lines has a row (`active` false), the one without has none | Order by code, "Sin asignar" last; ids as tiebreak | api |
| TC-REP-002-05 | The share | Income on two values in the ratio 2 : 1; then a range with no income | `kind=business-lines`; the second range | `incomeShareBp` 6667 and 3333 (half away from zero), "Sin asignar" 0; then every share `null` | Integers only | api |
| TC-REP-002-06 | Only the range and one year | Lines in February and May; lines in 2025 | `from=2026-03&to=2026-05`; `from=2025-12&to=2026-01` | May's lines only; `400 QUERY_PARAM_INVALID` with `params.param` naming the range | 2025 never counts in 2026 (BR-FIN-007) | api |
| TC-REP-002-07 | Invalid parameters | none | No `kind`; `kind=agencies`; `from=2026-13`; `from` after `to`; `sort=result` | `400 QUERY_PARAM_INVALID` | `params.param` names each | api |
| TC-REP-002-08 | CSV | Entries this year | `Accept: text/csv` | One row per value, "Sin asignar", the totals row | Byte order mark; amounts and the share as decimal text; one `report.export` with the kind and the range | api |
| TC-REP-002-09 | Tenant isolation and no permission | Entries and values in tenants A and B; a user without `report.read` | `GET` as a reader of B; as the user | Only B's values and figures; `403 AUTH_FORBIDDEN` with `params.permission` `report.read` | A's values never appear, not even at zero | api |
| TC-REP-002-10 | The chart of the result (slice 11b) | As TC-REP-002-01, the entry on one region a loss (expenses above its income) | Open "Resultado por región"; move to a bar with the keyboard; "Ver tabla"; "Ver gráfica"; print | The diverging chart with one bar per row, "Sin asignar" included, the profits to the right and the loss to the left, highest first; the focused bar's tooltip gives its value and result; the table view lists each value with the same "Resultado" as the report's table | The loss reads "-Q …" in the tooltip and the table view; the chart prints with the page, "Ver tabla" does not | e2e |
| TC-REP-002-11 | Net sales by value (slice 18b) | Sales of goods and services with their discounts on business line 01; other income and an operating expense on 02; a line with no business line | `kind=business-lines`, the year to today | `200` | Each row's `netSales` is its family 41 less the discounts; `totals.netSales` equals UC-FIN-004's `NET_SALES` for the range; 02's other income is in `income`, not in `netSales` | api |

---

### UC-REP-003: Home page with the company's key figures

**Goal:** Whoever opens "Inicio ejecutivo" sees, for a year or one of its months, the company's figures their profile may read (net sales, the operating result, what customers owe and what the company owes, the activity of each business line) and reaches the other four boards from it.

**Description:** The board "Inicio ejecutivo" (`/tableros/inicio-ejecutivo`), the first tab of the boards' frame (ADR-0024), in the rail's "Tableros". The endpoint is `@AuthenticatedOnly`: every signed-in user gets an answer, and each part is in it only for a holder of the code that already shows its data elsewhere; otherwise the part is `null`, never zero (BR-REP-008; decision 3 (a) of the 18b list, user 2026-12-08). The rail's entry shows to whoever reads one of its parts (`report.read`, `sale.read` or `supplier_invoice.read`). "Por atender" is UC-REP-004, a page of its own.

**Revision 2026-12-08 (slice 18b, V231 round 7: N-16 a, F-2 a, F-4 c; the 18b list):** the page takes V231's content (`home` L28938-28944). The date `asOf` gives way to the board's period, a year and an optional month (BR-REP-024). Liquidity, cash and the stock's value leave this answer: the ratios and cash are on "Gerencia" (UC-REP-009), cash and the stock's value on "Panel de control" (UC-REP-008). The operating result and margin are new (BR-REP-006 as revised), and so is the table by business line (BR-REP-023).

**Revision 2026-12-08 (ADR-0024, the user's answer 1a to the V231 round 1):** until then this page was "Inicio", the landing after sign-in for every user (user, 2026-11-30), with the welcome, the card "Por atender" and "Su sesión". The landing is now V231's splash, which shows no figure. "Por atender" became its own page, the first entry of the menu for everyone, with the warning for a profile with no permission; "Su sesión" moved to "Mi cuenta". The welcome was dropped.

**Revision 2026-12-08 (ADR-0024 stage 5c, the user's decision):** "Inicio ejecutivo" prints, as V231's board does (A4).

**The parts.** Over the board's range (BR-REP-024: a year from 2026, the current one by default, and optionally one of its months; the results cut at today, the balances at the range's end):

| Part (`field`) | Shown to | Computed as | Date |
|---|---|---|---|
| Tiles to the four other boards ("Panel de control", "Junta Directiva", "Gerencia", "Rentabilidad por línea de negocio", each with V231's description) | `report.read`, the code each of them needs | none: links | |
| Ventas netas, Resultado operativo (`results.netSales`, `.operatingResult`; with them `costOfSales`, `grossProfit`, `operatingExpenses`, `result` and the three margins) | `report.read` | `NET_SALES` and `OPERATING_RESULT` of BR-FIN-004 over the range (BR-REP-006); the operating margin in basis points with no level (BR-REP-007) | the range |
| Saldo de clientes (`receivables`) | `sale.read` | What customers owe on their live credit sales less their receipts: C-005 at today, UC-SAL-006's total before (BR-SAL-021), through `sales.api.ReceivablesTotal` (F-2 a) | the range's end |
| Saldo de proveedores (`payables`) | `supplier_invoice.read`; before today also `payment.read`, UC-PAY-005's own code (else `null`) | What the company owes suppliers on their live invoices less their posted payments: C-004 at today, UC-PAY-005's total before (BR-PAY-007), through `purchasing.api.PayablesTotal` | the range's end |
| Resumen por línea de negocio (`byLine`) | `report.read` | UC-REP-008's by-line table (UC-REP-018's service cut to five columns, BR-REP-023) | the range |

Since slice 11b, one more card, not a part of this answer: "Ventas y resultado por mes" for `report.read` (UC-REP-007 at the range's end: January to the range's end, the last month cut at it); since slice 18d, for `budget.read`, each month's budgeted net sales and result beside them (BR-REP-021), drawn only when UC-REP-007 sends them, the last month's budget whole. It stays after the tiles (the 18b list leaves the charts as built; 18d adds the budget series to it).

`preliminary` is `true` while BR-FIN-004 and BR-REP-006 are Draft, and the screen tags the `report.read` parts "Preliminar". `todayOnly` is `true` when the range ends before today and the payables are `null` there while the session reads them at today (without `payment.read`); the page then says "Algunas cifras solo se muestran a la fecha de hoy.".

| Field | Value |
|---|---|
| Primary Actor | Signed-in user |
| Trigger | Opens "Inicio ejecutivo", or changes the year or the month |

**Preconditions:** Signed in.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-006, BR-REP-007, BR-REP-008, BR-REP-023, BR-REP-024, BR-FIN-001, BR-FIN-004, BR-FIN-007, BR-SAL-021, BR-PAY-007, BR-APR-005, BR-REP-021 (web: the budget on the monthly card)

**Prototype:** V231 `home` L28938-28944 in `tableros-astra` L28790-28993. Deliberate differences: the parity table "V231's five boards".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Inicio ejecutivo" from the rail ("Tableros") or the boards' tabs |
| 2 | Web | Sends `GET /api/v1/reports/dashboard`, with `?year=` and `?month=` as the filter "Ejercicio" and "Período" say (`?anio=`, `?mes=` in the URL; no parameter for the current year's whole) |
| 3 | System | Validates the parameters (BR-REP-024). In one read-only transaction (one snapshot), for each part the session's permissions allow (BR-REP-008), computes it as the table "The parts" says; a part the session may not read is not computed at all |
| 4 | System | Answers `200` |
| 5 | Web | Shows the filter, the four tiles to the boards (for `report.read`), the tiles "Ventas netas", "Resultado operativo", "Saldo de clientes" and "Saldo de proveedores" that came back, the card "Ventas y resultado por mes" (`report.read`) and "Resumen por línea de negocio" (Línea de negocio, Ventas netas, Costo de ventas, Gastos operativos, Resultado operativo, Margen, "Total"; each line's name opens the matrix filtered to it) |

#### Error Flows

**E1: Invalid period** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-REP-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` `year` when it is not an integer, is before 2026 or after the current year; `month` when it is not an integer from 1 to 12 or its month starts after today; the parameter's name for an unknown one (`asOf` included since the revision) |

**E2: Not signed in** [api] `AUTH_UNAUTHENTICATED`: `401`, as every authenticated request (UseCase-AUTH.md).

#### Alternative Flows

**A1: A user who may read none of the parts** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `200` with every part `null` (a cashier holding `sale.read` gets the receivables only, and so on) |
| 2 | Web | Shows the parts it got. With none, it says the profile reads none of the board's figures (`reporting.home.noFigures`). A user who reads none of its parts has no "Inicio ejecutivo" in the rail (opened by its address, the page says the same) |

**A2: A year not opened** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year has no periods: `results` and `byLine` at 0 with every margin `null`; the subledgers' parts answer as usual |

**A3: An earlier period** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks a past year or month |
| 2 | Web | Sends it and shows every part for that range; "Saldo de clientes" and "Saldo de proveedores" then say "Antigüedad al {fecha}", since they come from the agings at the range's end; with `todayOnly` the page says "Algunas cifras solo se muestran a la fecha de hoy." |

**A4: Print** (at Step 5; the user's decision of 2026-12-08, ADR-0024 stage 5c)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Imprimir / PDF" in the boards' frame (once the figures are in) |
| 2 | Web | Reads the company's legal name and NIT (UC-ORG-001; the name in the system while the profile cannot be read) and prints landscape (V231 L28645-28653): the heading (the company, its NIT, "Inicio ejecutivo", the period, "PRELIMINAR" while the answer is preliminary) and the parts on screen; the filter, the tiles to the boards and the links are not on paper |

#### API Endpoint

`GET /api/v1/reports/dashboard`: `@AuthenticatedOnly`, synchronous, read-only, not a list.

- **Parameters:** `year` (optional, integer, default the current year), `month` (optional, 1 to 12). Nothing else (`asOf` is refused since the revision). No `If-Match`, no `Idempotency-Key` (a read).
- **Answer:** `year`, `month` (or `null`), `from`, `to` (the range, `to` cut at today), `preliminary`, `todayOnly`, and four parts, each an object or `null` when the session may not read it (BR-REP-008; every field present, `API_CONVENTIONS.md` section 1):
  - `results`: `{ netSales, costOfSales, grossProfit, operatingExpenses, operatingResult, result, grossMarginBp, operatingMarginBp, netMarginBp }`, the shared shape of UC-REP-005 and UC-REP-009;
  - `receivables`, `payables`: `{ amount, source }`, `source` `STORED` (at today) or `AGING` (before);
  - `byLine`: UC-REP-008's table.

  Amounts in cents. Each margin is a figure `{ value, level }`: `value` an integer in basis points or `null`, `level` `GOOD`, `WARNING`, `BAD` or `null` (always `null` for the operating margin, BR-REP-007).
- **Counts:** none. The figures are stored balances (C-001, C-004, C-005) plus at most two months of lines; the by-line table is the matrix's read ("Entities", "Slice 18b").

**Sample Response** `200`, for a user with `report.read` and `sale.read` only

```json
{ "year": 2026, "month": null, "from": "2026-01-01", "to": "2026-12-08", "preliminary": true, "todayOnly": false,
  "results": { "netSales": 5000000, "costOfSales": 3200000, "grossProfit": 1800000, "operatingExpenses": 1100000,
               "operatingResult": 700000, "result": 690000, "grossMarginBp": { "value": 3600, "level": "GOOD" },
               "operatingMarginBp": { "value": 1400, "level": null }, "netMarginBp": { "value": 1380, "level": "GOOD" } },
  "receivables": { "amount": 450000, "source": "STORED" },
  "payables": null,
  "byLine": { "rows": [], "total": { "netSales": 5000000, "costOfSales": 3200000, "operatingExpenses": 1100000,
              "operatingResult": 700000, "operatingMarginBp": 1400 } } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The api tests live in `reporting`. They post through the modules' APIs (entries, sales, receipts, invoices, payments, transfers) and compare with the reports these figures repeat.

**Revision of slice 18b (stage 3, built 2026-12-09).** The cases below test the contract revised to the board's period (BR-REP-024): `year` and `month` in place of `asOf`, `results` over the range with the operating figures, `receivables`, `payables` and `byLine`. Liquidity (TC-REP-003-03), cash (TC-REP-003-06) and the stock's value (TC-REP-003-08) left "Inicio ejecutivo" for UC-REP-009 and UC-REP-008; their cases are UC-REP-009's and UC-REP-008's (`BoardsApiTest`), and the ids stay unused here, never reused.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-003-01 | "Inicio ejecutivo" on screen | The demo company with sales and invoices; signed in as `ADMIN` | Sign in; open "Inicio ejecutivo" from the menu; then choose a month in the filter | The landing is the splash (ADR-0024); "Inicio ejecutivo" has the filter "Ejercicio" and "Período", "Resultado del período", "Resultado por línea de negocio", "Cuentas por cobrar" and "Cuentas por pagar", the card "Ventas y resultado por mes" and the links to the other boards, and neither "Por atender" nor "Su sesión"; then the figures of that month | The tag "Preliminar"; the period in the URL (`?anio=`, `?mes=`) and carried to the other tabs; "Ver estado de resultados" opens UC-FIN-004 | e2e |
| TC-REP-003-02 | The results equal the income statement over the year to today and over a month | This year: sales, a discount, a cost of sales, an expense, a financial expense, other income, a voided expense entry; entries dated the 10th and the 20th of this month | No parameters; `month=3`; then the clock at the 15th, `month` this month | `200` | `netSales`, `costOfSales`, `operatingExpenses`, `operatingResult` and `result` equal UC-FIN-004's from January to this month, to the cent; for March, its March. At the 15th the range stops there and the cost of the 20th is not in. `byLine.total.netSales` equals `results.netSales`. The margins are the integer formulas of BR-REP-006 | api |
| TC-REP-003-03 | The year's results do not carry last year; a year not reached is refused | A sale last year; this year's capital entry | `GET`; `year` next year | `200`; `400` | `results.netSales` 0; `400 QUERY_PARAM_INVALID` naming `year` | api |
| TC-REP-003-04 | Basis points, empty figures and levels | Net sales of 3 with a gross profit of 2; then net returns above sales | `GET` each time | `200` | `grossMarginBp` 6667 (half away from zero); with net sales below 0 both margins `{ value: null, level: null }`; JSON numbers are integers | api |
| TC-REP-003-05 | Each part only for its reader (BR-REP-008) | Users with the seeded profiles `VENTAS_AUX`, `COMPRAS_AUX`, `LOG_GER`, `TESORERIA`, `FIN_GER`; a custom profile with `stock.read` only; a user with no permission | `GET` as each | `200` for every one | `VENTAS_AUX`: `receivables` only. `COMPRAS_AUX` and `LOG_GER`: `payables` only. `TESORERIA` and `FIN_GER`: `results`, `receivables`, `payables` and `byLine`. `stock.read` only: none. No permission: every part `null`, never 0 | api |
| TC-REP-003-06 | (Removed 2026-12-09: cash left "Inicio ejecutivo"; see UC-REP-008 and UC-REP-009, TC-REP-008-03) | | | | | |
| TC-REP-003-07 | Receivables and payables at today and at the end of an earlier month | Credit sales, a receipt and its void; supplier invoices; a receipt and an invoice dated after the end of last month; a `FIN_GER` user and a `LOG_GER` user (`supplier_invoice.read` without `payment.read`) | No parameters; then last month; as each | `200` | Today: the sum of the stored balances, equal to UC-SAL-006's and UC-PAY-005's totals, `source` `STORED`. At last month's end: their totals then, the later receipt not subtracted, `source` `AGING`. `LOG_GER`: `payables` today, `null` for last month, `todayOnly` true | api |
| TC-REP-003-08 | (Removed 2026-12-09: the stock's value left "Inicio ejecutivo"; see UC-REP-008, TC-REP-008-02) | | | | | |
| TC-REP-003-09 | A year not opened | A company whose year has no periods; then a company with last year's books and this year not opened | `GET` | `200` | `results` and `byLine` at 0, every margin `null`; the subledgers' parts as usual | api |
| TC-REP-003-10 | Invalid parameters | none | `year` 2025, next year, `x`, empty; `month` 0, 13, `x`, a month that starts after today; `asOf` (retired); `sort=amount`; no session | `400 QUERY_PARAM_INVALID` with `params.param` naming each; `401 AUTH_UNAUTHENTICATED` | No parameters answer the year to today | api |
| TC-REP-003-11 | Tenant isolation | Entries, sales and invoices in tenants A and B | `GET` as a `FIN_GER` of B | `200` | Every figure is B's; A's movements change none of them | api |
| TC-REP-003-12 | The monthly chart on "Inicio ejecutivo" (slice 11b) | The demo company with income this year; signed in as `FIN_GER`, then as a cashier (`CAJERO`, no `report.read`) | Open "Inicio ejecutivo"; move along the columns with the keyboard; "Ver tabla"; choose an earlier date; sign in as the cashier | `FIN_GER`: the card "Ventas y resultado por mes" with the tag "Preliminar" in its head, a column per month from January to the current month and the result's line; the focused month's tooltip gives its net sales and result; the table view's "Total" equals the tiles "Ventas netas" and "Resultado"; at the earlier date the months stop at that date's month, cut at the date, which marks it under its column ("dic*") and says where it stops in the caption ("*dic: hasta el 1"). The cashier: no card | No request to `/api/v1/reports/monthly-results` for the cashier; the chart's loading or failure leaves the tiles shown | e2e |
| TC-REP-003-13 | The budget on the monthly card (slice 18d) | The current year's version in force a modification of its original, made and approved in the spec (the e2e stack seeds no budget); signed in as `FIN_GER`, then as the treasurer (`report.read`, no `budget.read`) | Open "Inicio ejecutivo"; "Ver tabla" | The legend "Ventas netas", "Presupuesto ventas", "Resultado", "Presupuesto resultado"; outlined columns and one dashed line | The table's columns Mes, Ventas netas, Presupuesto ventas, Resultado, Presupuesto resultado, each month as UC-REP-007 answers it; the treasurer's card with the actual alone | e2e |

---

### UC-REP-004: The work waiting for me ("Por atender")

**Goal:** Whoever signs in sees, on "Por atender", how many things wait for them to act, and opens each list from its count.

**Description:** The page "Por atender" (`/por-atender`), the first entry of the menu for every signed-in user, with no permission (ADR-0024, the user's answer 1a, 2026-12-08; until then a card of the home page "Inicio", UC-REP-003). It also carries the warning for a user with no permission at all (`reporting.home.noAccess`), which the home page showed. The endpoint is `@AuthenticatedOnly`. Each line is a count with a link to the list where the work is done. A line is in the answer only for a person who can act on it, and its count holds only what that person may do now (BR-REP-009). Visibility follows BR-REP-008.

**The lines** (`kind`, in this order; an approval line's next step is the round's next one: `VALIDATE` while a two-step round has no validation, else `APPROVE`; segregation of duties by user id, BR-APR-002: whoever submitted the round or changed the object during it never counts it, nor, for the final approval, whoever validated it):

| `kind` | Shown to | Counts | `waiting` | Link (web) |
|---|---|---|---|---|
| `SUPPLIER_VALIDATION` | `supplier.review` and `supplier.read` | Open `SUPPLIER` rounds at `VALIDATE` the person did not submit or edit | Every open round at that step | `/socios/proveedores/aprobaciones/por-revisar` |
| `SUPPLIER_APPROVAL` | `supplier.approve` and `supplier.read` | Open `SUPPLIER` rounds at `APPROVE` the person did not submit, edit or validate | As above | `/socios/proveedores/aprobaciones/por-aprobar` |
| `CUSTOMER_VALIDATION`, `CUSTOMER_APPROVAL` | `customer.review`, `customer.approve`, each with `customer.read` | As for suppliers, on `CUSTOMER` rounds | As above | `/socios/clientes/aprobaciones/por-revisar`, `/por-aprobar` |
| `PURCHASE_ORDER_REVIEW` | `purchase_order.review` and `purchase_order.read` | Open `PURCHASE_ORDER` rounds of orders `PENDIENTE_REVISION` waiting for the review (a level-1 order's single step, or a two-step round's validation: level 3, or level 2 opened before R3) the person did not submit; since R3 (slice 12c) a level-2 order's single step is the authorisation's line (UseCase-PUR.md, "Who takes the next step") | As above | `/compras/ordenes?bandeja=revisar` (UC-PUR-001's `awaiting=REVIEW`) |
| `PURCHASE_ORDER_AUTHORIZATION` | `purchase_order.approve` and `purchase_order.read` | Open rounds of orders `PENDIENTE_AUTORIZACION`, and since R3 (slice 12c) of level-2 orders `PENDIENTE_REVISION` with a one-step round, the person did not submit or review (BR-PUR-002); a level-3 order only with `purchase_order.approve_unlimited` too (BR-PUR-001) | As above | `/compras/ordenes?bandeja=autorizar` (UC-PUR-001's `awaiting=AUTHORIZATION`) |
| `PURCHASE_ORDER_REVISION` | `purchase_order.read`, and `purchase_order.review` or `purchase_order.approve` (slice 12c, user 2026-12-07) | Pending revisions of approved orders (UC-PUR-011, BR-PUR-010) whose next step the person may take: the step by R3's table as the revision's own review and authorisation apply it (UC-PUR-012, UC-PUR-013), with `purchase_order.review` for the review, `purchase_order.approve` for the authorisation and, at level 3, `purchase_order.approve_unlimited` too (BR-PUR-001); never the proposer, nor the reviewer at the authorisation (BR-APR-002, BR-PUR-002). One line for both steps, as the one list shows them. From `purchasing.api.PurchaseOrderApprovals.revisions` | Every pending revision | `/compras/ordenes?bandeja=revisiones` (UC-PUR-001's `revision=PENDIENTE`) |
| `SUPPLIER_INVOICE_AUTHORIZATION` | `supplier_invoice.approve` and `supplier_invoice.read` (slice 12c, user 2026-12-07) | Supplier invoices `PENDIENTE_AUTORIZACION` (BR-PAY-021) the person did not record (BR-PAY-022), whose open round does not bar them (BR-APR-002: whoever compared it again submitted that round, UC-PAY-015) and whose order has no pending revision (UC-PAY-012 E9, BR-PUR-010). Known overcount: an invoice whose differences an approved revision changed still counts, though its authorisation is refused (`PAY_DIFFERENCES_CHANGED`) until the accountant compares it again (UC-PAY-014); no stored mark tells it apart, so the count would have to repeat the comparison (`docs/backlog.md`, B-002). A rejected difference (`DIFERENCIA_RECHAZADA`) waits for a revision or a discard, not for this person, and is not on the line (its own line: `docs/backlog.md`, B-001). From `purchasing.api.WaitingSupplierInvoices.toAuthorize` | Every invoice `PENDIENTE_AUTORIZACION` | `/compras/facturas?estado=PENDIENTE_AUTORIZACION` |
| `PAYMENT_APPROVAL` | `payment.approve` and `payment.read` | Open `PAYMENT` rounds (payments `PENDIENTE_APROBACION`) the person did not prepare | As above | `/compras/pagos?estado=PENDIENTE_APROBACION` |
| `BUDGET_APPROVAL` | `budget.approve` and `budget.read` (slice 18c, designed 2026-12-08) | Open `BUDGET` rounds (versions `EN_APROBACION`, BR-REP-015) the person did not submit (BR-APR-002, BR-REP-016: the submitter is the version's creator) | Every open `BUDGET` round | `/reportes/presupuestos?estado=EN_APROBACION` (the page opens the current or the next year, whichever has a version in approval; UC-REP-010) |
| `STOCK_TRANSFER_APPROVAL` | `stock_transfer.approve` and `stock_transfer.read` | Open `STOCK_TRANSFER` rounds (transfers `PENDIENTE`) the person did not request | As above | `/inventario/traslados?estado=PENDIENTE` |
| `FIXED_ASSET_MOVEMENT_APPROVAL` | `fixed_asset.move` and `fixed_asset.read` (slice 19b, BR-AST-016) | Open `FIXED_ASSET_MOVEMENT` rounds (movements `PENDIENTE`: transfers and write-offs) the person did not request | Every waiting movement | `/activos-fijos/movimientos?estado=PENDIENTE` |
| `STOCK_ADJUSTMENT_APPROVAL` | `stock_adjustment.approve` and `stock_adjustment.read` | Open `STOCK_ADJUSTMENT` rounds (adjustments `PENDIENTE`) the person did not request (slice 17-adj, user 2026-12-08) | As above | `/inventario/ajustes?estado=PENDIENTE` |
| `CASH_CLOSE_REVIEW` | `cash.read` and `cash.operate` | Sessions `EN_REVISION` whose cashier is not the person and that the person did not count (`closed_by`; BR-POS-007) | Every session in review | `/ventas/caja/sesiones?estado=EN_REVISION` |
| `BILLING_TO_REVIEW` | `billing.review` and `billing.read` (slice 21a, BR-BIL-009) | Pre-invoices `BORRADOR` the person neither generated nor changed (`generated_by`, `changed_by`), from `sales.api.BillsToReview` (no lock) | Every pre-invoice `BORRADOR` | `/ventas/facturacion-masiva?vista=pre-facturas&estado=BORRADOR` (UC-BIL-013's `status=BORRADOR`) |
| `PERIOD_CLOSE_DUE` | `period.close` and `period.read` (slice 13a, BR-PER-010, c-73 b) | 1 from the 20th of the month (America/Guatemala) while the previous month is `OPEN`, else 0; `since` is that month's first day | null | `/contabilidad/periodos?anio=<the previous month's year>` |
| `PERIOD_REOPEN_APPROVAL` | `period.reopen` and `period.read` (slice 13a, BR-PER-009) | Open `PERIOD_REOPEN` rounds (requests `PENDIENTE`) the person did not request | Every pending request | `/contabilidad/periodos` |
| `SALE_FEL_PENDING` | `sale.create` and `sale.read` | Sales `fel_status` `PENDIENTE` | null | `/ventas?fel=PENDIENTE` |
| `SALE_FEL_REJECTED` | `sale.create` and `sale.read` | Sales `fel_status` `RECHAZADO` dated within the last 30 days, `since` the first of them (BR-SAL-013: a rejection is final, so the window keeps the line from never clearing) | null | `/ventas?fel=RECHAZADO&desde={since}` |
| `SALE_VOID_PENDING` | `sale.void` and `sale.read` | Sales `fel_status` `ANULACION_PENDIENTE` (BR-SAL-012) | null | `/ventas?fel=ANULACION_PENDIENTE` |
| `DTE_ALERTS` | `dte_import.create`, `dte_import.read` and `supplier_invoice.read` | Received DTE rows whose `alert` is set (BR-INT-004) in the batches imported in the last 90 days (user, 2026-11-30), from `integrations.api.ReceivedDteAlerts`; `batches` lists each batch with alerts, newest import first, at most 5, with its count; `since` is the window's first day | null | each batch, `/integraciones/dte-recibidos/{id}?alerta=si`; for the batches imported before `since`, the import list (UC-INT-001, `/integraciones/dte-recibidos`, imported up to the day before `since`); the line's own text opens the import list (UC-INT-001) |
| `LOW_STOCK` | `stock.read`, and `purchase_order.create` or `stock_transfer.create` (who may buy or move stock) | Active products of kind `PRODUCTO` low (BR-INV-004) at a branch: UC-INV-006's `total` with `low=true` and no other filter, less the inactive products the list still shows (user, 2026-12-08: an inactive product is no alert), which counts a product low at any branch with a stock record (as built, 2026-11-30: the list's `total` does not cut by the branches its columns show, so neither does the count). Per branch still since slice 18b: the Panel's count on the total across branches is UC-REP-008's own (BR-REP-012, BR-INV-004 as revised 2026-12-08) | null | `/inventario/existencias?bajo=1` |

**The links and the counts.** A line needs the code that acts on it and the code that reads its list, so no count reaches someone who cannot open the list it counts (BR-REP-008); every seeded profile that holds an acting code holds the reading one. Each link opens a list screen that exists, with a filter it already reads (no new filter is needed). Every line except the approvals and the cash reviews counts exactly the rows its list shows. An approval line or a cash review line counts what the person may do. Its list shows every item at that step, including the ones segregation keeps from them, whose action the server refuses them with its code (`APR_SEGREGATION_OF_DUTIES`, `POS_REVIEW_SAME_PERSON`). So the answer carries `waiting` beside `count`, and the card says "{count} por {acción} · {waiting − count} esperan a otra persona" when the two differ. A filter "only what I may act on" on each approval list would close the gap. It is the smallest addition, and it is not proposed now: the gap is explained on the card, and seven lists would grow a filter for it.

| Field | Value |
|---|---|
| Primary Actor | Signed-in user |
| Trigger | Opens "Por atender" |

**Preconditions:** Signed in.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-009, BR-REP-008, BR-APR-002, BR-PUR-001, BR-PUR-002, BR-PUR-010, BR-PAY-021, BR-PAY-022, BR-REP-016, BR-POS-007, BR-SAL-013, BR-INT-004, BR-INV-004, BR-PRL-037, BR-BIL-009

**Revised with slices 20 and 21 (designed 2026-12-11):** the lines `PAYROLL_NOVELTIES_TO_VALIDATE` (`payroll.validate`, periods with rows or novedades not validated, whose contributors do not include the person; 20c's data, shown from 20d), `PAYROLL_RUN_APPROVAL` (`payroll.approve`), `PAYROLL_RUN_TO_PAY` (`payroll.pay`) and `BILLING_TO_REVIEW` (`billing.review`, 21a), read through the owners' `api` (BR-PRL-037).

**Revision, slice 16e (2026-12-12):** "Por atender" gains the line `IMPORT_CLOSE_APPROVAL`, "Cierres de importación por aprobar" (UC-PUR-028), for a holder of `import_file.approve` and `import_file.read`: the import files `CIERRE_SOLICITADO` whose close round the person did not request, counted by the approval engine like the payments to SAT (`Approvals.open`, subject `IMPORT_CLOSE`); it opens "Importaciones" filtered on the state (`/compras/importaciones?estado=CIERRE_SOLICITADO`). Tests: PendingApiTest and DashboardGatesApiTest.

**Revision, slice 14a (2026-12-10):** With slice 14a stage 3 "Por atender" gains the line `SAT_PAYMENT_APPROVAL`, "Pagos a SAT por aprobar" (UC-PAY-021), for a holder of `payment.approve`, the payments to SAT `PENDIENTE_APROBACION` that the person did not prepare; the control centre counts the open `SAT_PAYMENT` rounds among the rounds by subject.

**Prototype:** none (no pending-work item on any screen; checked again for the two lines of slice 12c, 2026-12-07: V136's "Inicio", `homeExecutive` L6016-6038, counts neither invoices waiting for an authorisation nor revised orders). The Panel's "Alertas de stock" (`alertasStock` L1296-1303) is its nearest element (parity table "Panel de Control").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | When the page "Por atender" opens, sends `GET /api/v1/reports/pending` |
| 2 | System | Validates that the request has no parameter |
| 3 | System | In one read-only transaction (one snapshot), for each line of "The lines" whose permissions the session holds, counts it ("Entities", the queries). An approval line counts the open rounds at its step and, among them, those the session's user may take (no `SUBMIT` or `EDIT` step of theirs; for `APPROVE` after a validation, no `VALIDATE` step of theirs; for a purchase order of level 3, the unlimited code; for a waiting supplier invoice, not its recorder and not while its order's revision is pending). A line the session may not act on is left out |
| 4 | System | Answers `200` with the lines in the order of the table, zero counts included |
| 5 | Web | Shows the page "Por atender" (a user with no permission at all also gets the warning) with each line whose count is above 0: its text ("Proveedores por revisar", "Proveedores por aprobar", "Clientes por revisar", "Clientes por aprobar", "Órdenes de compra por revisar", "Órdenes de compra por autorizar", "Revisiones de órdenes por aprobar", "Facturas de proveedor por autorizar", "Pagos por aprobar", "Presupuestos por aprobar", "Traslados por autorizar", "Ajustes de inventario por autorizar", "Cierres de caja por revisar", "Pre-facturas por revisar", "Ventas pendientes de certificar", "Ventas rechazadas por el certificador (últimos 30 días)", "Anulaciones de venta pendientes", "Filas de DTE recibidos con alerta", "Productos bajo el mínimo"), its count and its link. A DTE line links each batch (up to 5) by its import date. With every count at 0, or no line: "Nada por atender." |

#### Error Flows

**E1: A parameter** (at Step 2) [api] `QUERY_PARAM_INVALID`: `400` with `params.param` naming it; the endpoint takes none.

**E2: Not signed in** [api] `AUTH_UNAUTHENTICATED`: `401`.

#### Alternative Flows

**A1: Nothing the person can act on** (at Step 3): a user whose profile holds none of the codes above gets `200` with `lines: []`; the card says "Nada por atender."

#### API Endpoint

`GET /api/v1/reports/pending`: `@AuthenticatedOnly`, synchronous, read-only.

- **Parameters:** none. **Not paginated:** at most 19 lines (18 before slice 18c, 16 before slice 13a). **Sort:** fixed, the order of "The lines". No `If-Match`, no `Idempotency-Key`.
- **Line:** `{ kind, count, waiting, since, batches }`. `waiting` is set on the approval lines and `CASH_CLOSE_REVIEW`, else `null`. `since` (a date) is set on `SALE_FEL_REJECTED` (the first day of its 30 days) and on `DTE_ALERTS` (the first day of its 90 days), else `null`. `batches` is set on `DTE_ALERTS`: `[{ id, importedAt, dateFrom, dateTo, alerts }]`, else `null`. The web builds each link from `kind` and these fields; the API sends no route and no text.
- **Counts:** `COUNT`, justified (`db/CLAUDE.md`, "Counters", rule 2): per person (segregation and permissions decide what counts), over bounded sets ("Entities", "Counts"), read when the home page opens.

**Sample Response** `200`, for a user with `supplier.review` and `sale.create`

```json
{ "lines": [
    { "kind": "SUPPLIER_VALIDATION", "count": 2, "waiting": 3, "since": null, "batches": null },
    { "kind": "SALE_FEL_PENDING", "count": 1, "waiting": null, "since": null, "batches": null },
    { "kind": "SALE_FEL_REJECTED", "count": 0, "waiting": null, "since": "2026-10-31", "batches": null } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The api tests live in `reporting`. They create the documents through their modules' APIs, as different users of one company.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-004-01 | The page "Por atender" | A supplier requested by `COMPRAS_AUX`; a sale pending certification; signed in as `COMPRAS_REV` (supplier reviewer) | Open "Por atender" from the menu; click "Proveedores por revisar" | The page shows "Proveedores por revisar 1"; the link opens the approvals screen "Por revisar" with that supplier | A user with nothing to act on sees "Nada por atender." | e2e |
| TC-REP-004-02 | Supplier and customer approvals respect segregation (BR-APR-002) | A supplier submitted by U and changed during its round by V; U, V and W hold `supplier.review`, W and X `supplier.approve`, all `supplier.read` | `GET` as U, V and W; W validates (UC-SUP-005); `GET` as W and X; X approves | U and V: `SUPPLIER_VALIDATION` `count` 0, `waiting` 1. W: `count` 1. After W validates, W: `SUPPLIER_APPROVAL` `count` 0, `waiting` 1. X: `count` 1. The same for a customer (UC-CLI-005, UC-CLI-006) | The step a count holds succeeds for that user (X's approval `200`); the one it leaves out is refused (W's approval `422 APR_SEGREGATION_OF_DUTIES` with `role` `VALIDATOR`) | api |
| TC-REP-004-03 | Purchase orders by level (BR-PUR-001, BR-PUR-002) | A level-1 order and a level-3 order submitted by S; R reviews the level-3 one; approvers A (`purchase_order.approve`) and B (with `approve_unlimited`) | `GET` as R before and after; as A; as B | Before: R's `PURCHASE_ORDER_REVIEW` `count` 2. After: R's `count` 1 (the level-1 order). A: `PURCHASE_ORDER_AUTHORIZATION` `count` 0, `waiting` 1 (level 3). B: `count` 1 | S counts neither line | api |
| TC-REP-004-04 | Payments, transfers and stock adjustments | A payment prepared by P (who also holds `payment.approve`); a transfer requested by L (who also holds `stock_transfer.approve`); an adjustment requested by R (who also holds `stock_adjustment.approve`, since slice 17-adj) | `GET` as P, L, R and another approver of each | P: `PAYMENT_APPROVAL` `count` 0, `waiting` 1; L: `STOCK_TRANSFER_APPROVAL` `count` 0; R: `STOCK_ADJUSTMENT_APPROVAL` `count` 0; the others 1 each | | api |
| TC-REP-004-05 | Cash closes in review (BR-POS-007) | A session of cashier C closed above the limit by C; another of cashier D closed by supervisor S (UC-POS-005 A5); C, S and T hold `cash.read` and `cash.operate` | `GET` as C, S and T | C: `CASH_CLOSE_REVIEW` `count` 1 (D's), `waiting` 2. S: `count` 1 (C's). T: `count` 2 | A cashier with `cash.operate` only does not get the line | api |
| TC-REP-004-06 | Sales, DTE alerts and low stock | Sales pending, rejected yesterday, rejected 31 days ago, with cancellation pending; two batches with alerts (an annulled DTE recorded, a duplicate that differs) and one without; a batch with an alert imported 91 days ago; three products low at one branch, one low at two branches, one low at one branch while its total across branches is above its minimum, one with a minimum above 0 and no stock record anywhere, and one low at one branch but inactive | `GET` as `CONTADOR`; as `FIN_GER`; as `COMPRAS_AUX` | `CONTADOR`: `SALE_FEL_PENDING` 1, `SALE_FEL_REJECTED` 1 (`since` 30 days ago), `DTE_ALERTS` with each batch's count equal to UC-INT-003's `counts.alert`, newest first, the batch without alerts and the one imported 91 days ago absent, `since` 90 days ago. `FIN_GER`: `SALE_VOID_PENDING` 1. `COMPRAS_AUX`: `LOW_STOCK` 5, equal to UC-INV-006's `total` with `low=true` (which leaves out the inactive product, user 2026-12-09) | The 31-day-old rejection is not counted; the product with no stock record is not low, the inactive one is no alert (BR-INV-004) | api |
| TC-REP-004-07 | Lines only for who can act (BR-REP-008) | Every kind of waiting work; users with each seeded profile; a user with no permission | `GET` as each | `200` | Each profile gets exactly the lines of the table its codes allow, zero counts included (`AUDITOR`: none; `CAJERO`: the two sale lines); no permission: `lines` `[]` | api |
| TC-REP-004-08 | Tenant isolation and parameters | Pending work in tenants A and B | `GET` as a user of B; `GET ?x=1`; no session | B's counts only; `400 QUERY_PARAM_INVALID` with `params.param` `x`; `401` | A's batches never appear in `batches` | api |
| TC-REP-004-09 | Supplier invoices to authorise (BR-PAY-022, BR-PUR-010; slice 12c) | An invoice waiting, recorded by R who also holds `supplier_invoice.approve`; approver A; another company's waiting invoice | `purchasing.api.WaitingSupplierInvoices.toAuthorize` for A and R; A rejects the difference; a second invoice of the order waits; a revision of the order proposed, then withdrawn; the second invoice discarded | A: `count` 1, `waiting` 1; R: 0 and 1, and R's authorisation is refused `422 APR_SEGREGATION_OF_DUTIES` `SUBMITTER`. Rejected: 0 and 0. The second: A 1; under the revision A 0 and 1, and A's authorisation is refused `409 PAY_ORDER_UNDER_REVISION`; withdrawn, 1 again; a revision to the invoiced price approved: still 1 and 1, though A's authorisation is refused `409 PAY_DIFFERENCES_CHANGED` (the known overcount); discarded, 0 and 0 | Another company's invoice is never counted | api |
| TC-REP-004-10 | Order revisions to review or authorise (BR-PUR-001, BR-PUR-002, BR-PUR-010; slice 12c) | A level-1 revision proposed by P (who also holds `purchase_order.review`); a level-3 revision proposed by another buyer; reviewer R, approver M, director D (with `approve_unlimited`), administrator X | `PurchaseOrderApprovals.revisions` for each, around the review and the authorisation | Level 1: R `count` 1, `waiting` 1; P 0 and 1, and P's review is refused `SUBMITTER`; M 0 (a level-1 revision is the review's step); R reviews and it is applied: 0 and 0. Level 3: X 1 before its review, D 0; X reviews; X 0 (the validator), R 0, M 0 (no unlimited code; M's approval `403`); D 1, D approves: 0 and 0 | The step a count holds succeeds for that person; the one it leaves out is refused, except the approver's on a level-1 revision, which UC-PUR-013 would accept: like the order lines, R3's table gives that step to the review, a deliberate undercount (the tier-1 question of the approval plans, open with the user) | api |
| TC-REP-004-12 | The period lines (slice 13a, BR-PER-010, BR-PER-009) | The clock on the 19th, then the 20th, of a month whose previous month is open; a reopening requested by U; U and V hold `period.close`, `period.reopen` and `period.read`; W holds `period.read` only | `GET` as U, V and W on each day; close the previous month; `GET` as V | The 19th: `PERIOD_CLOSE_DUE` `count` 0; the 20th: 1 with `since` the previous month's first day. U: `PERIOD_REOPEN_APPROVAL` `count` 0, `waiting` 1; V: 1 and 1. W gets neither line. After the close: `PERIOD_CLOSE_DUE` 0 | V's approval succeeds; U's is refused `422 APR_SEGREGATION_OF_DUTIES` | api |
| TC-REP-004-13 | The period lines on the card (slice 13a) | A reopening requested by `admin@` | As `finanzas@` (FIN_GER): open "Por atender"; click "Reaperturas de período por aprobar" | The line shows 1 and opens the periods screen | Everything is put back (the request rejected) | e2e |
| TC-REP-004-14 | The assets' movements (slice 19b) | A movement requested by U; U and V hold `fixed_asset.move` and `fixed_asset.read`; W only `fixed_asset.read` | `GET` as U, V and W | U: `FIXED_ASSET_MOVEMENT_APPROVAL` `count` 0, `waiting` 1; V: 1 and 1; W: no line | | api |
| TC-REP-004-15 | Budget versions to approve (BR-REP-016, BR-APR-002; slice 18c) | A version submitted by U, who also holds `budget.approve`; approver A; a user with `budget.read` only; another company's version in approval | `GET` as U, A and the reader; A approves; `GET` as A | U: `BUDGET_APPROVAL` `count` 0, `waiting` 1; A: `count` 1, `waiting` 1; the reader: no line; after the approval A: 0 and 0 | U's approval is refused `422 APR_SEGREGATION_OF_DUTIES` `SUBMITTER` | api |
| TC-REP-004-16 | Pre-invoices to review (BR-BIL-009; slice 21a) | Two drafts generated by G, one of them changed by K; G, K and R hold `billing.review` and `billing.read`; a reader holds `billing.read` only; another company | `GET` as each | G: `BILLING_TO_REVIEW` 0 of 2; K: 1 of 2; R: 2 of 2; the reader: no line; the other company: 0 of 0 | | api |
| TC-REP-004-11 | The waiting invoice and the revision on the card | The demo company; an approved order (level 2) and an invoice above its price recorded by `contador@` | As `logistica@`: open "Por atender"; click "Facturas de proveedor por autorizar"; after the difference is rejected and `compras@` proposes a revision, click "Revisiones de órdenes por aprobar" | The lines show the API's counts; the links open the invoice list filtered *Por autorizar* and the order list's tray "Revisiones por aprobar", each with the document | Everything is put back (revision withdrawn, invoice discarded, order cancelled) | e2e |

---

### UC-REP-005: Board view of a year ("Junta directiva")

**Goal:** The finance manager prepares the board's view of a year or one of its months: its sales and operating result, each business line's part, how the years compare and where the sales came from by region, on screen and printed.

**Revision 2026-12-08 (slice 18b, V231 round 7: N-16 a, F-3 b, F-4 c; the 18b list):** the board takes V231's content (`board` L28898-28910). It reads a year and an optional month (BR-REP-024); with a month, each year's card shows that month. The cards are net sales, the operating result and margin, and the budget (18d's, as built: `budget`, BR-REP-021). The table by business line is new. The regions show their net sales (F-3 b). The ratios and margins with levels (`kpis`) leave for "Gerencia" (UC-REP-009).

**Description:** For a fiscal year Y (the current one by default) and an optional month m, over the board's range (BR-REP-024), the answer has these parts:

- **`results`:** UC-REP-003's results shape over the range: `netSales`, `operatingResult` and `operatingMarginBp` (no level, BR-REP-007) on the cards, with the other figures beside them.
- **`budget`** (the cards' "Presupuesto de ingresos", V231 L28900) (since slice 18d, BR-REP-021; only for a holder of `budget.read`, else `null`, BR-REP-008): the tile "Presupuesto de ventas netas". `annual`, the net sales of Y's budget in force (its lines of family 41 less those of the contra accounts under 4110105 and 4110205); `toDate`, the same from January to `asOf`'s month, that month whole (for a past year `asOf` is December 31, so `toDate` = `annual`); `actual`, `kpis.results.netSales`, which is Y's year card's `netSales` (0 when Y is not opened, A1) (net sales on both sides, the user's decision 2 of the 18d list; other income on neither); `variation` = `actual` − `toDate`; `executionBp` = `actual` ÷ `annual` in basis points, rounded half away from zero, `null` when `annual` is 0 or below; `original`, the original version's `annual`, `null` when the version in force is the original (BR-REP-017); `versionNumber`, the version in force's number. Read in the board's snapshot: the version in force when the read runs, so a modification approved later restates a past year's tile.
- **`byLine`:** UC-REP-008's table by business line, "Desempeño por línea de negocio".
- **`years`:** for each fiscal year the company has opened (it has periods, UC-PER-002) from 2026 up to Y, at most the last five: its net sales, its operating result and its operating margin (BR-REP-006), over the same window as Y's range: the whole year, or the month m of that year. A past year's window is whole; the current year's is cut at today. A year's figures are the income statement's (UC-FIN-004) over its window, from the stored balances, plus the current month's lines dated on or before today. "Comparativo por ejercicio".
- **`regions`:** UC-REP-002's answer for `kind=regions` over the range's whole months: January to December for a past year, January to the current month for the current one, or the month m alone. The rows are the regions and "Sin asignar" ("Sin región asignada" on this board), each with its net sales (`netSales`, BR-REP-005 as revised), its income and its share, and the totals. "Ingresos por región" shows Región, Ventas netas and Participación, the share of the net sales computed by the web from `netSales` over `totals.netSales` (the row's `incomeShareBp` is UC-REP-002's share of the income).

The current month's regions run to the month's end while the other parts stop at today, as before; the screen says "Cifras al {fecha}". Preliminary, as the statements are.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens "Junta Directiva" (the boards' tab), changes the year or the month, or prints |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-024, BR-REP-006, BR-REP-007, BR-REP-005, BR-REP-023, BR-FIN-004, BR-FIN-007, BR-APR-005, BR-REP-021, BR-REP-017, BR-REP-008 (the `budget` part only for `budget.read`)

**Prototype:** V231 `board` L28898-28910 in `tableros-astra` L28790-28993; before it `bbafBoard` L4053-4077, `bbafStats` L4042-4051 (V52). Deliberate differences: the parity tables "V231's five boards" and "Junta Directiva".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Junta Directiva"; the year is the current one in `America/Guatemala`, the whole year |
| 2 | Web | Sends `GET /api/v1/reports/board?year=2026` (and `&month=` with a month chosen) |
| 3 | System | Validates the parameters (BR-REP-024). In one read-only transaction (one snapshot), reads the company's opened years from 2026 to Y (`accounting_period`), keeps the last five, sums each year's window into the sections of BR-FIN-004, reads the range's results and the table by business line as UC-REP-008 does, runs UC-REP-002's statement for the regions over the range's whole months, and, for a holder of `budget.read`, reads Y's version in force and its original with their lines and computes `budget` (BR-REP-021, as slice 18d built it) |
| 4 | System | Answers `200` |
| 5 | Web | Shows the filter "Ejercicio" and "Período" (`?anio=`, `?mes=`), the tag "Preliminar", the cards "Ventas netas", "Resultado operativo", "Margen operativo" and, when `budget` came back, "Presupuesto de ingresos"; then "Desempeño por línea de negocio" (as UC-REP-008, each line's name opening the matrix), "Comparativo por ejercicio" (Ejercicio, Ventas netas, Resultado operativo, Margen; oldest first, "—" for an empty margin) and "Ingresos por región" (Región, Ventas netas, Participación; "Sin región asignada" last; "Total"). Since slice 11b, the charts: "Ventas y resultado por mes" for the range (UC-REP-007 at the range's end, a request of its own), "Comparación de años" beside the years (net sales and operating result per year), and "Ingresos por región" beside the regions (ranked bars of each row's net sales). The three print with the board. Since slice 18d (designed 2026-12-08), for a holder of `budget.read`, the tile "Presupuesto de ventas netas" (as built, a card in "Indicadores", after "Liquidez"): the annual amount, "Ejecución {x} %", "Variación al {mes}: Q…" in the success tone when at or above the budget to date and the error tone below, "Original: Q…" when it differs; the monthly card draws the budget (UC-REP-007) ("Web of slice 18d") |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report": `AUTH_FORBIDDEN` with `report.read`):

**E1: Invalid period** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-REP-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` `year` when it is not an integer, is before 2026, or is after the current year; `month` when it is not an integer from 1 to 12 or its month starts after today; with `params.param` naming it when the request has an unknown parameter |

#### Alternative Flows

**A1: A year not opened** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Y has no periods: `years` holds only the opened years before it (none before 2026), `regions` answers as UC-REP-002's A1 (every active region and "Sin asignar" at zero), `results` and `byLine` at zero with every margin `null` |

**A2: Print** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Imprimir / PDF" in the boards' frame (ADR-0024 stage 5b: the frame's button runs the board's own print) |
| 2 | Web | Prints landscape (V231 L28645-28653): the company, "Junta Directiva", the period, "PRELIMINAR", the cards and the sections; the filter and the links are not on paper; no request beyond the read |

**A3: The budget tile** (at Step 3; slice 18d, BR-REP-021, BR-REP-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `budget.read`, `budget` is `null` and nothing of the budget is read; the web shows no tile |
| 2 | System | With `budget.read` and no approved version for Y (none ever approved, only drafts, or a year with no periods), `budget` carries `actual` and `versionNumber` `null` with `annual`, `toDate`, `variation`, `executionBp` and `original` `null`; the web's tile says "Sin presupuesto" with the actual. So a `null` part means the person may not read it, never that there is no budget |

#### API Endpoint

`GET /api/v1/reports/board`: synchronous, read-only, not a list.

- **Parameters:** `year` (optional, integer, default the current year), `month` (optional, 1 to 12). **Filter whitelist:** those two. No sort, no pagination. No `If-Match`, no `Idempotency-Key`.
- **Answer:** `year`, `month` (or `null`), `from`, `to` (the range, `to` cut at today), `preliminary`, and:
  - `results`: UC-REP-003's shape;
  - `budget` (slice 18d): `{ versionNumber, annual, toDate, actual, variation, executionBp, original }`, cents and basis points, every field but `actual` nullable (A3), or `null` without `budget.read`;
  - `byLine`: UC-REP-008's table;
  - `years`: `[{ year, from, to, netSales, operatingResult, operatingMarginBp }]`, oldest first, `from` and `to` dates (`YYYY-MM-DD`), `operatingMarginBp` a figure with no level;
  - `regions`: UC-REP-002's answer for its whole months `{ kind, from, to, preliminary, rows, totals }` (`from`, `to` as `YYYY-MM`), with `netSales` on each row and in `totals`.
- **Counts:** none. Stored balances (C-001), at most one month of lines, and UC-REP-002's lines for the regions and the matrix's for the table by business line (their plans, "Entities"); the budget's two versions by their unique indexes and their lines by the primary key ("Slice 18d").

**Sample Response** `200`, shortened

```json
{ "year": 2026, "month": null, "from": "2026-01-01", "to": "2026-12-08", "preliminary": true,
  "results": { "netSales": 5000000, "costOfSales": 3200000, "grossProfit": 1800000, "operatingExpenses": 1100000,
               "operatingResult": 700000, "result": 690000, "grossMarginBp": { "value": 3600, "level": "GOOD" },
               "operatingMarginBp": { "value": 1400, "level": null }, "netMarginBp": { "value": 1380, "level": "GOOD" } },
  "budget": null,
  "byLine": { "rows": [], "total": { "netSales": 5000000, "costOfSales": 3200000, "operatingExpenses": 1100000,
              "operatingResult": 700000, "operatingMarginBp": 1400 } },
  "years": [ { "year": 2026, "from": "2026-01-01", "to": "2026-12-08", "netSales": 5000000, "operatingResult": 700000,
               "operatingMarginBp": { "value": 1400, "level": null } } ],
  "regions": { "kind": "regions", "from": "2026-01", "to": "2026-12", "preliminary": true,
               "rows": [ { "value": { "id": "0193a5c2-…", "code": "01", "name": "Región Metropolitana", "active": true },
                           "netSales": 4000000, "income": 4000000, "cost": 2500000, "expenses": 900000, "financial": 0,
                           "result": 600000, "incomeShareBp": 8000 } ],
               "totals": { "netSales": 5000000, "income": 5000000, "cost": 3200000, "expenses": 1100000, "financial": 0,
                           "result": 700000 } } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

**Revision of slice 18b.** The cases below test the contract of slice 11a-2 as built; slice 18b's stage 3 revises them with their tests (the period, the operating figures, `budget`, `byLine`, the years' window and the regions' net sales).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-005-01 | Board on screen and in print | The demo company's year with sales on branches of two regions; signed in as `FIN_GER` | Open "Junta directiva"; print | The year's card, the regions with "GRAN TOTAL", the key figures with their levels | The tag "Preliminar"; the year in the URL; the print layout shows the company, the year and "PRELIMINAR" | e2e |
| TC-REP-005-02 | The years, the range's results and a month chosen | Periods of 2026 and 2027 opened, the clock in November 2027; sales and costs in both | `year=2027`; `year=2026`; `year=2027&month=3`; `month=11` | `200` | `years` 2026 (January 1 to December 31) and 2027 (to today), each equal to UC-FIN-004's net sales and operating result over the window; `results` equal UC-REP-003's; with a month, each year's card is that month and the range the month's, the current month cut at today; `operatingMarginBp` has no level | api |
| TC-REP-005-03 | Regions equal the result by dimension | Income on branches of two regions and with no branch | `GET` | `200` | `regions` equals UC-REP-002's answer for `kind=regions` over the year's whole months: rows, shares and totals. Its `totals.income` equals the year card's `netSales` + `otherIncome` for a past year, and for the current year when no line is dated after today (a sale dated after today shows the difference: in the regions, not in the card) | api |
| TC-REP-005-04 | At most five years, from 2026 | Every year 2026 to 2032 opened, the clock in 2032 | `year=2032`; `year=2029` | `200` | 2028 to 2032; then 2026 to 2029 | api |
| TC-REP-005-05 | Parameters and a year not opened | 2026 opened; the clock in 2027, 2027 not opened | No parameters; `year=2025`; `year=2028`; `year=x`; `month=0`, `13`, `x`, a month starting after today; `sort=year` | No parameters give 2027 (A1: `years` holds 2026 only, `results` at 0); each other `400 QUERY_PARAM_INVALID` naming the parameter | api |
| TC-REP-005-06 | Permission and tenant isolation | Figures in tenants A and B; a user without `report.read` | `GET` as a reader of B; as the user | B's figures only; `403 AUTH_FORBIDDEN` with `params.permission` `report.read` | A's regions never appear | api |
| TC-REP-005-07 | The board's charts (slice 11b) | As TC-REP-005-01 | Open "Junta directiva"; "Ver tabla" on each chart; print | "Ventas y resultado por mes" with a column per month to the current one and the tag "Preliminar" in its head; "Comparación de años" with the year's net sales and result; "Ingresos por región" with a bar per region and "Sin asignar", the largest first | Each table view holds the figures of what it charts: the years' equal the year cards, the regions' income and share equal the regions table, the months' "Total" equals the year card's net sales and result; the three charts print with the board, the monthly card with its tag | e2e |
| TC-REP-005-08 | The budget tile on the board (slice 18d) | As TC-REP-003-13 | Open "Junta directiva" of the current year as `FIN_GER`; then as the treasurer | The card "Presupuesto de ventas netas" with "Versión {n} en vigor" | Its annual amount, execution, actual, budget and variation to the date's month, the judgement "A favor" or "En contra" and the original, each as UC-REP-005's `budget`; the treasurer's board without the card | e2e |
| TC-REP-005-09 | The tile's figures (slice 18d) | The clock on 2026-11-17; a version in force with a sales line of 1 200.00 a month, a discount line of 100.00 a month and an other-income line; sales, a discount and other income posted in several months and one sale dated after today | `GET` as a holder of `report.read` and `budget.read` | `200` | `annual` = 12 × (1 200.00 − 100.00); `toDate` = 11 × that (November whole); `actual` = the year card's `netSales`, the sale after today in neither; `variation` = `actual` − `toDate`; `executionBp` = `actual` ÷ `annual` rounded half away from zero; other income on neither side; `original` `null`, `versionNumber` 1 | api |
| TC-REP-005-10 | A past year, a modification and no version (slice 18d) | 2026 and 2027 opened, the clock in 2027; 2026's version 1 approved, then version 2 replacing it; 2027 with a draft only; a holder of `report.read` alone | `year=2026`; `year=2027`; `year=2026` as the holder of `report.read` alone | `200` | 2026: `toDate` = `annual` (December 31), version 2's figures with `original` version 1's annual; 2027: `versionNumber` and the budget figures `null`, `actual` the year card's; the holder of `report.read` alone: `budget` `null` | api |

---

### UC-REP-006: Control centre ("Centro de control")

**Goal:** The accountant, the finance manager or the auditor sees at a glance whether the books can be trusted and closed: the state of the year's periods, whether the stored balances still match the journal, and which documents wait for an outside party or a second person.

**Description:** At today in `America/Guatemala`, for the current year (BR-REP-010). The page needs `report.read`, and each section is also cut by the permission that shows its data (BR-REP-008; a section the person may not read is `null`):

| Section (`field`) | Shown to | Holds | From |
|---|---|---|---|
| Períodos (`periods`) | `period.read` (with `report.read`, the endpoint's: the holds are shown only here, user 2026-11-30; UC-PER-001's list carries none) | The twelve periods of the year (`month`, `status` `FUTURE`, `OPEN` or `CLOSED`, `closedAt`, since slice 13a `closedWithPending`, `forced` and `reopenUntil`) and, for each, `holds`: what would refuse its close now, since 13a the sum of the counts of the failing blocking checks of `ledger.api.PeriodCloseChecks` read with `lock = false` (BR-PER-008: the sales pending certification or cancellation and the cash sessions in review of BR-PER-005, the bank reconciliations, the open cash sessions, the balance check's differences, the waiting supplier invoices), the same checks as UC-PER-003's refusal `PER_DOCUMENTS_PENDING`; since 13a `null` for a `FUTURE` month and for a `CLOSED` one not `closedWithPending` (a "cerrado con pendientes" month shows its holds until they reach 0, c-71 a). A year not opened has `[]` | `accounting_period`; each check's own indexes (`UseCase-PER.md`, UC-PER-006, "Counts") |
| Verificación semanal (`balanceCheck`) | `report.read` | The last run of the ledger's weekly check of the stored balances (C-001) against the journal lines (`UseCase-JRN.md`, "The weekly balance check"): `ranAt`, `status` (`OK`, `DIFFERENCES`, `FAILED`), `rowsChecked`, `differences`, and `stale` (true when `ranAt` is more than eight days before now, by the application's clock). When that run is `FAILED`, also `lastCompleted`: the newest run that completed (`OK` or `DIFFERENCES`) with its `ranAt`, `status`, `rowsChecked` and `differences`, or `null` when none ever did (user, 2026-11-30: a failure does not hide the last known differences); `null` beside a completed run. `null` when it never ran for the company | `balance_check_run` (ledger), read directly |
| Ventas (`sales`) | `sale.read` | `felPending` (with `felPendingOldest`, the oldest sale date), `felRejected` (dated within the last 30 days, `since`), `voidPending` | `sale` |
| Cierres de caja (`cashReviews`) | `cash.read` | `count` of sessions `EN_REVISION`, `oldest` close date | `cash_session` |
| Conciliación bancaria (`bankStatements`) | `bank.read` | `open`: statements `ABIERTO`; `openBefore`: those of a month before the current one | `bank_statement` |
| DTE recibidos (`dteBatches`) | `dte_import.read` and `supplier_invoice.read` | `batches` with alerts and `alerts`, their rows with an alert, among the batches imported in the last 90 days (user, 2026-11-30), and `since`, the window's first day; the screen links the import list (UC-INT-001) for the older batches | `integrations.api.ReceivedDteAlerts` |
| Aprobaciones (`approvalRounds`) | per subject: `supplier.read`, `customer.read`, `purchase_order.read`, `payment.read`, `stock_transfer.read`, and since slice 18c (designed 2026-12-08) `budget.read` for `BUDGET`, and since slice 17-adj `stock_adjustment.read` for `STOCK_ADJUSTMENT` | For each subject the person may read, `{ subject, open, oldestOpenedAt }` over its open rounds; a subject the person may not read is left out of the list | `approval_round` |

A count here is the company's: it is not cut by segregation of duties. The work a person may act on is UC-REP-004.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens Reportes, Centro de control |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-010, BR-REP-008, BR-PER-005, BR-SAL-010, BR-POS-007, BR-TRE-012, BR-INT-004, BR-REP-015, BR-APR-005

**Prototype:** `controlCenter` L5350-5365. Deliberate differences: the parity table "Centro de Control".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Centro de control" |
| 2 | Web | Sends `GET /api/v1/reports/controls` |
| 3 | System | Validates that the request has no parameter. In one read-only transaction (one snapshot), reads each section the session's permissions allow ("Entities", the queries); the others are `null` (the approvals: only the subjects it may read) |
| 4 | System | Answers `200` |
| 5 | Web | Shows "Centro de control" with: "Períodos {año}" (a row per month with its state, "Cerrado el {fecha}", and "{n} documentos impiden el cierre" when `holds` is above 0, since 13a "Por abrir", "Cerrado por el sistema", "Con pendientes" and "Reabierto hasta {fecha}", linking to the periods screen, `/contabilidad/periodos?anio=`). "Verificación semanal de saldos": "Sin diferencias", "{n} saldos no coinciden con sus partidas" (error tone) or "La verificación no pudo completarse" (error tone), with "Última ejecución {fecha y hora}" and "{n} saldos revisados", plus a warning "La verificación no se ha ejecutado en más de 8 días" when `stale`, and "Aún no se ha ejecutado" when `null`. Under a failed run: "Última verificación completa: {fecha y hora}, {resultado}" ("Sin diferencias" or "{n} saldos no coinciden con sus partidas"), or "Ninguna verificación se ha completado todavía." when `lastCompleted` is `null`. Then "Documentos en espera": each count with the link of UC-REP-004's lines (sales by FEL state, cash sessions in review, `/tesoreria/conciliacion?estado=ABIERTO`, each DTE batch with `?alerta=si`, the approval lists by status); a count of 0 shows "Ninguno" |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report": `AUTH_FORBIDDEN` with `report.read`):

**E1: A parameter** (at Step 3) [api] `QUERY_PARAM_INVALID`: `400` with `params.param` naming it; the endpoint takes none.

#### Alternative Flows

**A1: The check never ran, or failed** (at Step 3): `balanceCheck` is `null` when the company has no run yet (a new company, or one with no user, which the job skips: `UseCase-JRN.md`); a run whose check failed (a time-out, an error) is `FAILED`, with `rowsChecked` and `differences` `null`, and beside it the last completed run (`lastCompleted`), so differences found earlier stay shown until a completed run replaces them; `lastCompleted` is `null` when no run ever completed.

#### API Endpoint

`GET /api/v1/reports/controls`: synchronous, read-only, not a list.

- **Parameters:** none. No `If-Match`, no `Idempotency-Key`.
- **Answer:** `year`, `today`, `periods`, `balanceCheck` (`{ ranAt, status, rowsChecked, differences, stale, lastCompleted }`, `lastCompleted` `{ ranAt, status, rowsChecked, differences }` or `null`), `sales`, `cashReviews`, `bankStatements`, `dteBatches`, `approvalRounds`, each as the table says, `null` when the session may not read it (`approvalRounds` is a list of the subjects it may read, possibly empty). `periods` comes in month order, and `approvalRounds` in the order `SUPPLIER`, `CUSTOMER`, `PURCHASE_ORDER`, `PAYMENT`, `STOCK_TRANSFER`, `BUDGET` (since slice 18c), `STOCK_ADJUSTMENT` (since slice 17-adj).
- **Counts:** `COUNT`, justified as UC-REP-004's ("Entities", "Counts"); the check's figures are stored by its run.

**Sample Response** `200`, shortened, for a `CONTADOR` (no `bank.read`)

```json
{ "year": 2026, "today": "2026-11-30",
  "periods": [ { "month": 10, "status": "CLOSED", "closedAt": "2026-11-05T22:10:00Z", "closedWithPending": false, "forced": false, "reopenUntil": null, "holds": null },
               { "month": 11, "status": "OPEN", "closedAt": null, "closedWithPending": false, "forced": false, "reopenUntil": null, "holds": 2 } ],
  "balanceCheck": { "ranAt": "2026-11-29T09:47:00Z", "status": "OK", "rowsChecked": 4218, "differences": 0, "stale": false,
                    "lastCompleted": null },
  "sales": { "felPending": 1, "felPendingOldest": "2026-11-30", "felRejected": 1, "since": "2026-10-31", "voidPending": 0 },
  "cashReviews": { "count": 1, "oldest": "2026-11-29" },
  "bankStatements": null,
  "dteBatches": { "batches": 1, "alerts": 2, "since": "2026-09-01" },
  "approvalRounds": [ { "subject": "SUPPLIER", "open": 2, "oldestOpenedAt": "2026-11-27T15:02:00Z" },
                      { "subject": "CUSTOMER", "open": 0, "oldestOpenedAt": null },
                      { "subject": "PURCHASE_ORDER", "open": 1, "oldestOpenedAt": "2026-11-30T14:20:00Z" },
                      { "subject": "PAYMENT", "open": 0, "oldestOpenedAt": null },
                      { "subject": "STOCK_TRANSFER", "open": 0, "oldestOpenedAt": null },
                      { "subject": "BUDGET", "open": 1, "oldestOpenedAt": "2026-11-30T16:00:00Z" },
                      { "subject": "STOCK_ADJUSTMENT", "open": 0, "oldestOpenedAt": null } ] }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The api tests live in `reporting`. The weekly check's own tests (its rows, its result, its failure, the grants) live in `ledger` with `BalanceDatabaseTest` and are named here (TC-REP-006-03), as 11a-1 named the changes it made to other modules.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-006-01 | Control centre on screen | The demo company, a run of the weekly check, a sale pending certification; signed in as `CONTADOR` | Open "Centro de control" | The periods of the year, "Sin diferencias" with the run's time, "Documentos en espera" with the sale | No "Conciliación bancaria" section (`CONTADOR` has no `bank.read`) | e2e |
| TC-REP-006-02 | Periods and what holds their close (BR-PER-005, BR-PER-008) | October closed; a sale of November pending certification; a session of November in review | `GET` | `200` | The twelve months with UC-PER-001's states; November `holds` 2, the other open months 0, October `null` (closed, not with pending); closing November is refused with `PER_DOCUMENTS_PENDING` (UC-PER-003) | api |
| TC-REP-006-07 | The states of 13a in the control centre | December `FUTURE`; the current month closed by the owner role with `closed_with_pending` and `forced` and a sale of it still pending; then a balance check with 3 differences | `GET`; the checks of the open month before | `200` | December `FUTURE` with `holds` `null`; the forced month `closedWithPending` true, `forced` true, `holds` 1; then `JRN_BALANCE_DIFFERENCES` with `count` 3 for a holder of `report.read`, the open month's `holds` 3 and the forced month's 4 | api |
| TC-REP-006-03 | The weekly check stored and shown (ledger and reporting) | A company with entries; another whose only run failed | No run: `GET`. Run the check (`BalanceCheck.run`); `GET`. Change a stored balance as the owner role; run; `GET`. Make the check fail (a statement time-out lowered for the test); run; `GET`. Move the clock nine days; `GET`. Then a completed run; `GET` | `balanceCheck` `null`; then `OK` with `rowsChecked` the company's `account_period_balance` rows and `differences` 0, `lastCompleted` `null`; then `DIFFERENCES` with 1; then `FAILED` with both figures `null` and `lastCompleted` the `DIFFERENCES` run (its time and its 1); then `stale` true; then `OK` with `lastCompleted` `null`. The other company: `FAILED` with `lastCompleted` `null` | Each run is a new row (four rows); `ranAt` is the clock's; as the application role an `UPDATE` or `DELETE` of a run is refused (no grant); a company with no user gets no row | api |
| TC-REP-006-04 | Each section by its permission (BR-REP-008) | Every kind of waiting document; users `CONTADOR`, `TESORERIA`, `AUDITOR`, `FIN_GER` | `GET` as each | `200` | `CONTADOR`: every section but `bankStatements` (`null`), the seven subjects (`BUDGET` since slice 18c, `STOCK_ADJUSTMENT` since slice 17-adj). `TESORERIA`: `periods` `null` (no `period.read`; `dteBatches` shown since slice T-SUP, which grants it `dte_import.read`), subjects `SUPPLIER`, `CUSTOMER`, `PAYMENT`. `AUDITOR`: every section, the seven subjects. `FIN_GER`: `dteBatches` `null`, subjects `PURCHASE_ORDER`, `PAYMENT`, `STOCK_TRANSFER`, `BUDGET`, `STOCK_ADJUSTMENT` (no `supplier.read` or `customer.read`) | api |
| TC-REP-006-05 | The waiting documents equal their lists | Sales pending, rejected (yesterday and 31 days ago) and with cancellation pending; two sessions in review; statements open for last month and this month; a batch with alerts; open rounds of each subject | `GET` as `ADMIN` | `200` | `sales` equals UC-SAL-001 filtered by `felStatus` (the rejected within 30 days); `cashReviews` UC-POS-001 with `status=EN_REVISION`; `bankStatements` `open` 2 and `openBefore` 1 (UC-TRE-010 with `status=ABIERTO`); `dteBatches` UC-INT-003's `counts.alert`; each subject's `open` its list with the pending statuses | api |
| TC-REP-006-06 | Permission, parameters and tenant isolation | Documents and runs in tenants A and B; a user without `report.read` | `GET` as a reader of B; `?year=2026`; as the user | B's figures and B's last run only; `400 QUERY_PARAM_INVALID` with `params.param` `year`; `403 AUTH_FORBIDDEN` with `params.permission` `report.read` | | api |
| TC-REP-006-08 | The budget's open rounds (slice 18c) | A version in approval | `GET` as a user with `report.read` and `budget.read`; as one with `report.read` only | `200` | With `budget.read`: `{ subject: "BUDGET", open: 1, oldestOpenedAt }`, its round's opening time; without it the subject is left out | api |

---

### UC-REP-007: Results month by month ("Resultados mensuales")

**Goal:** The finance manager and the board see how the year went month by month: each month's net sales, costs, expenses and result, adding up to the year's figures.

**Description:** At a date `asOf`, today in `America/Guatemala` by default, of fiscal year Y, the answer lists every month from January of Y to `asOf`'s month, in calendar order. Each month carries the sections of BR-FIN-004 over the entries dated in it on or before `asOf`, posted and voided alike (BR-FIN-001), computed as UC-FIN-004 computes them (BR-REP-011):

| Field | Sections of UC-FIN-004 | Sign |
|---|---|---|
| `netSales` | `NET_SALES`: family 41 less the discount accounts under 4110105 and 4110205 | credit less debit |
| `costOfSales` | `COST_OF_SALES`: family 5 | debit less credit |
| `operatingExpenses` | `OPERATING_EXPENSES`: family 6 without the accounts under 6130101 and 6130102 | debit less credit |
| `otherIncome` | `OTHER_INCOME`: family 4 outside 41 | credit less debit |
| `financial` | `FINANCIAL_INCOME` − `FINANCIAL_EXPENSES`, as UC-REP-002's column | signed |
| `result` | `RESULT_BEFORE_TAX` = `netSales` − `costOfSales` − `operatingExpenses` + `otherIncome` + `financial` | signed |
| `grossProfit` (since slice 18b) | `GROSS_PROFIT` = `netSales` − `costOfSales`, for the Panel's "Evolución de la operación" (UC-REP-008) | signed |
| `operatingResult` (since slice 18b) | `OPERATING_RESULT` = `grossProfit` − `operatingExpenses` | signed |

A month before `asOf`'s is whole: its figures are the stored balances of its period (C-001), so they equal UC-FIN-004 for that month alone. `asOf`'s month runs from its first day to `asOf`: when `asOf` is not the month's last day, its figures are the month's lines dated on or before `asOf`, as UC-REP-003 reads them, so an entry dated after `asOf` in the same month is not counted (`to` says where the month stops). **`totals`** are the sums of the months, which equal, section by section and to the cent, the income statement of January 1 of Y to `asOf`: UC-REP-003's `results` at the same `asOf` (`netSales`, `costOfSales`, `operatingExpenses`, `result`), and UC-FIN-004 from January to `asOf`'s month when `asOf` is that month's last day. A month's figures may be negative (returns above sales, a month of expenses with no sales): they are signed integers in cents, never clipped. Preliminary, as the income statement is (BR-FIN-004 is Draft).

**The budget** (since slice 18d, BR-REP-021; the "no budget series" of 2026-12-01 superseded by c-112 b): for a holder of `budget.read`, each month also carries `budget`, `{ netSales, result }`, that month's figures in Y's budget in force, the month whole even when `asOf` cuts the actual (the user's decision 1 of the 18d list): `netSales` its lines of family 41 less those of the contra accounts under 4110105 and 4110205, `result` its lines cut by the same sections as the actual (net sales − cost of sales − operating expenses + other income + financial income under 6130102 − financial expenses under 6130101), every line in its own direction (BR-REP-014); `totals.budget` is the months' sums. `budget` is `null` on every month and on the totals without `budget.read` (BR-REP-008) and when Y has no approved version (A3): the card draws the series only when it comes. Read in the same snapshot as the actual: the version in force when the read runs.

**The parameter is a date, not a year.** The approval of 2026-12-01 wrote `?year`. The parameter is `asOf` (the coordinator's call, 2026-12-01) because the chart sits on two pages that cut at a date: "Inicio" at its `?fecha=`, whose "Ventas netas" and "Resultado" run from January 1 to that date (UC-REP-003), and "Junta directiva" at its own `asOf`, December 31 of a past year or today for the current one (UC-REP-005). A year alone could not stop the current month at an earlier date of "Inicio", so the months would not add up to its tile. The year is `asOf`'s year; the board passes December 31 of the year it shows (or nothing, for today).

**Served by** `reporting` (package `reporting.rep`), with the income statement's own computation: `FinData.balances` for a month's stored balances, `FinData.balancesAt`'s reading of a month's lines for `asOf`'s month, and `StatementService.income` for the sections (`reporting.fin`, the helpers UC-REP-003 shares since commit a455d7d), so each figure has one definition ("Entities", "Slice 11b").

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens "Inicio ejecutivo" ("Inicio" until ADR-0024) or "Junta directiva" (the card "Ventas y resultado por mes"), changes the date or the year |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-011, BR-FIN-001, BR-FIN-004, BR-FIN-007, BR-APR-005, BR-REP-008 (the card of "Inicio ejecutivo" only for `report.read`; the budget only for `budget.read`), BR-REP-021

**Prototype:** `corrPanelDireccion` L4480 (the Panel de Dirección's monthly income and budget columns) and the dead `monthlySeries` L2626-2629. Deliberate differences: the parity table "Charts (slice 11b)".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Inicio ejecutivo" (or "Junta directiva") holding `report.read` |
| 2 | Web | Sends `GET /api/v1/reports/monthly-results`, with no `asOf` when the page's date is today (as UC-REP-003 step 2), else `?asOf=` with the page's date (on the board, December 31 of a past year) |
| 3 | System | Validates the parameter. In one read-only transaction (one snapshot), for each month of Y from January to `asOf`'s month, reads its stored balances (or, for `asOf`'s month cut before its end, its lines up to `asOf`) and cuts them into the sections of BR-FIN-004 with the income statement's code ("Entities") |
| 4 | System | Sums the months into `totals`; answers `200` |
| 5 | Web | Draws the card "Ventas y resultado por mes": a column of `netSales` per month and a line of `result`, one axis in GTQ, with "Ver tabla", and the tag "Preliminar" in its head while `preliminary` is `true` (UC-REP-003 and UC-REP-005; "Web of slice 11b"). Since slice 18d, when `budget` comes, the budgeted net sales as an outlined column beside each month's and the budgeted result as a dashed line, "Ver tabla" with their columns ("Web of slice 18d") |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report": `AUTH_FORBIDDEN` with `params.permission` `report.read`, BR-APR-005):

**E1: Invalid date** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` `asOf` when it is not a date `YYYY-MM-DD`, is before 2026-01-01, or is after today in `America/Guatemala` (as UC-REP-003 E1); with `params.param` naming it when the request has an unknown parameter (`year` and `sort` included) |

**E2: Not signed in** [api] `AUTH_UNAUTHENTICATED`: `401`, as every authenticated request (UseCase-AUTH.md).

#### Alternative Flows

**A1: A year not opened** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Y has no periods (a company that has not opened it), so nothing is posted in it. Answers `200` with every month from January to `asOf`'s month at zero and `totals` at zero, as UC-REP-003 answers its `results` (A2) and UC-REP-002 its rows (A1) |
| 2 | Web | The card shows its empty state "Sin ventas ni resultados registrados en {año}." (every value 0, "Web of slice 11b") |

**A2: An earlier date** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Inicio" at an earlier date (UC-REP-003 A3), or the board of a past year, sends `?asOf=` |
| 2 | System | The months stop at that date's month, cut at the date; a past year's December 31 gives the twelve whole months |

**A3: No budget** (at Step 3; slice 18d, BR-REP-021, BR-REP-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `budget.read` nothing of the budget is read, and every `budget` is `null`; with it, every `budget` is `null` too when Y has no approved version. A month the version in force does not budget (lines at 0 that month) carries `budget` with zeros |
| 2 | Web | Draws no budget series and no budget columns in "Ver tabla"; the board's tile says which case it is (UC-REP-005 A3) |

#### API Endpoint

`GET /api/v1/reports/monthly-results`: synchronous, read-only, not a list and not paginated (at most twelve months, in calendar order; no sort parameter). No `If-Match`, no `Idempotency-Key` (a read). No CSV: the income statement (UC-FIN-004) has one per range.

- **Parameters:** `asOf` (optional, `YYYY-MM-DD`, default today in `America/Guatemala`, from 2026-01-01 to today). **Filter whitelist:** `asOf`.
- **Answer:** `asOf`, `year` (`asOf`'s), `preliminary` (`true` while BR-FIN-004 is Draft), `months` and `totals`.
  - `months`: `[{ month, from, to, netSales, costOfSales, grossProfit, operatingExpenses, operatingResult, otherIncome, financial, result, budget }]`, January first; `month` is `YYYY-MM`, `from` the month's first day and `to` its last day, or `asOf` for `asOf`'s month (dates `YYYY-MM-DD`).
  - `totals`: `{ from, to, netSales, costOfSales, grossProfit, operatingExpenses, operatingResult, otherIncome, financial, result, budget }`, `from` January 1 of Y and `to` `asOf`.
  - `budget` (slice 18d): `{ netSales, result }` in cents, or `null` (A3).

  Amounts in cents, integers, signed as the table above says.
- **Counts:** none. The months are the stored balances (C-001) of at most eleven whole periods plus at most one month of lines ("Entities", "Slice 11b"); the budget, the version in force by its unique index and its lines by the primary key ("Slice 18d").

**Sample Response** `200`, `asOf` 2026-03-17, shortened

```json
{ "asOf": "2026-03-17", "year": 2026, "preliminary": true,
  "months": [
    { "month": "2026-01", "from": "2026-01-01", "to": "2026-01-31", "netSales": 1800000, "costOfSales": 1150000,
      "operatingExpenses": 400000, "otherIncome": 0, "financial": -5000, "result": 245000 },
    { "month": "2026-02", "from": "2026-02-01", "to": "2026-02-28", "netSales": 1200000, "costOfSales": 800000,
      "operatingExpenses": 450000, "otherIncome": 10000, "financial": 0, "result": -40000 },
    { "month": "2026-03", "from": "2026-03-01", "to": "2026-03-17", "netSales": 900000, "costOfSales": 560000,
      "operatingExpenses": 210000, "otherIncome": 0, "financial": -2000, "result": 128000 } ],
  "totals": { "from": "2026-01-01", "to": "2026-03-17", "netSales": 3900000, "costOfSales": 2510000,
              "operatingExpenses": 1060000, "otherIncome": 10000, "financial": -7000, "result": 333000 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The api tests live in `reporting`. They post entries through the ledger's API (manual entries on the result accounts, and their voids) and compare with the reports these figures repeat. The charts that draw this answer are tested through their pages: TC-REP-003-12 ("Inicio") and TC-REP-005-07 ("Junta directiva").

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-007-01 | The months add up to the income statement | This year, in January, February and April: sales, a sales discount, a cost of sales, an operating expense, a financial expense (under 6130101) and a financial income (under 6130102), other income (family 42); nothing in March; an entry of last year | `asOf` the last day of April; then UC-FIN-004 for January to April, and for each month alone | `200` with four months, March at zero | For each section, the sum of the months equals UC-FIN-004's for January to April to the cent: `netSales` its `NET_SALES`, `costOfSales` `COST_OF_SALES`, `operatingExpenses` `OPERATING_EXPENSES`, `otherIncome` `OTHER_INCOME`, `financial` `FINANCIAL_INCOME` − `FINANCIAL_EXPENSES`, `result` its `result`; each month equals UC-FIN-004 for that month alone; `totals` are the months' sums; every month's `result` = `netSales` − `costOfSales` − `operatingExpenses` + `otherIncome` + `financial`; last year's entry in no month (BR-FIN-007) | api |
| TC-REP-007-02 | The months add up to the home page's year | Entries in several months of this year (sales, a sales discount, a cost of sales, an operating expense, other income, a financial expense) and one of last year; a sale on the 3rd and a cost of sales on the 20th of this month; the clock on the 25th | `asOf` the 15th of this month; then UC-REP-003 at the same `asOf` | `200` | `totals.netSales`, `costOfSales`, `operatingExpenses` and `result` equal UC-REP-003's `results` at that date to the cent; `totals.from` January 1 | api |
| TC-REP-007-03 | The last month cut at the date | The clock on the 20th of March; entries dated March 10, March 15 and March 16 | `asOf=…-03-15`; then no `asOf`; then `asOf` the last day of February | `200` | At the 15th: three months, March's `to` the 15th, holding the entries of the 10th and the 15th, not the 16th's. With no `asOf`: today's date, March to the 20th, the 16th's entry counted. At February's end: two whole months, no March | api |
| TC-REP-007-04 | A month below zero | February: returns (a sales discount) and expenses above its sales | `asOf` the last day of February | `200` | February's `netSales` and `result` are negative integers; the totals still equal UC-FIN-004's; JSON numbers are integers | api |
| TC-REP-007-05 | A void and its reversal (BR-FIN-001) | An expense entry of January voided in February (the reversal on the entry's own date, UC-JRN-004); another expense entry of February; the clock on February's last day | `asOf` the last day of February (both months whole, read from their stored balances) | `200` | The voided entry and its reversal net to zero in January, as UC-FIN-004 for January counts them; February holds only its own expense | api |
| TC-REP-007-06 | A year not opened | A company with no period this year; another with last year's books and this year not opened | `GET` | `200` | Every month from January to today's month at zero, `totals` at zero (A1); last year's figures in none | api |
| TC-REP-007-07 | Invalid parameters | none | `asOf` tomorrow; `asOf=2025-12-31`; `asOf=2026-13-01`; `asOf=x`; `year=2026`; `sort=month` | `400 QUERY_PARAM_INVALID` six times | `params.param` `asOf` for the first four, then `year`, then `sort` | api |
| TC-REP-007-08 | Permission and session (BR-APR-005) | Users with each seeded profile; a user with no permission | `GET` as each; with no session | `200` for `ADMIN`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR`; `403 AUTH_FORBIDDEN` with `params.permission` `report.read` for every other profile and the user with none; `401 AUTH_UNAUTHENTICATED` | Exactly the holders of `report.read`, the same as UC-REP-003's `results` tile (TC-REP-003-05) | api |
| TC-REP-007-09 | Tenant isolation | Entries in tenants A and B in the same months | `GET` as a reader of B | `200` | Every month and total is B's; A's entries change none of them | api |
| TC-REP-007-10 | The budget by month (slice 18d) | A version in force with lines on a sale, a discount under 4110105, a cost of sales, an operating expense, other income, a financial expense under 6130101 and a financial income under 6130102, months set apart; the clock on 2026-11-17; then a modification approved | `asOf` 2026-11-15 as a holder of `report.read` and `budget.read`; then again after the modification | `200` | Each month's `budget.netSales` = its sale line − its discount line; `budget.result` = net sales − cost − expense + other income + financial income − financial expense; November whole though the actual stops at the 15th; `totals.budget` the months' sums; after the modification, the new version's figures for every month | api |
| TC-REP-007-11 | No budget (slice 18d) | Entries this year; a holder of `report.read` alone and one with `budget.read` too; the year with a draft only, then with a version approved | `GET` as each | `200` | `report.read` alone: every `budget` `null`, even with a version approved; with `budget.read` and a draft only: every `budget` `null`; the actual's figures identical in the four answers | api |
| TC-REP-007-12 | Each month's gross profit and operating result (slice 18b) | Sales, costs and an operating expense in March and April | `asOf` April 30 | `200` | Each month's `grossProfit` and `operatingResult` are UC-FIN-004's `GROSS_PROFIT` and `OPERATING_RESULT` for that month; the totals' equal them for January to April | api |

**As built (backend, 2026-12-01, slice 11b).** `reporting.rep.MonthlyResultsService` and `MonthlyResultsController` (`rep/MonthlyResults.kt`), `@RequiresPermission("report.read")`, no session argument; today read once per request by the controller and `asOf` checked by `RepQuery.asOf`, UC-REP-003's own check (the service refuses a date after today with the same `400 QUERY_PARAM_INVALID`, for a caller that skips the query; fix round of slice 11b, security I3). Each whole month is `FinData.balances(Y, m, m)` cut by `StatementService.income`; `asOf`'s month, when `asOf` is not its last day, is `FinData.monthLines(asOf)`, the read `FinData.balancesAt` already made, now a function of its own that `balancesAt` calls, so UC-REP-003 and this use case share one statement. `totals` are the months' sums. One read-only `REPEATABLE READ` transaction. The api tests TC-REP-007-01..09 are `rep.MonthlyResultsApiTest`; TC-REP-007-08 runs the twelve seeded profiles (`VENTAS_REV` and `COM_GER` with all their codes, the others from the tests' `Profiles`) and the user with no code, and checks the same holders read UC-REP-003's `results` tile. Measured at volume: "Entities", "Slice 11b". No departure from the use case.

---

### UC-REP-020: Margins per family ("Márgenes por familia")

**Goal:** The price manager sees, for a range of dates, how much each family of goods sold, what it cost and the margin it left, and what a target margin would make of it.

**Description:** For a range of dates (both included, at most 366 days, from 2026-01-01 to today in `America/Guatemala`) and optionally one branch, the live sales of goods (`PRODUCTO` lines) summed per family of the catalogue (BR-REP-025): the products sold, the quantity, the net sales (the lines' bases after their share of the header discount, net of IVA), the cost (the stock exits' value, BR-SAL-015), the gain and the weighted margin. A live sale is one `EMITIDA`: a voided sale is reversed on its own date (BR-JRN-014), so it counts nowhere, as in the books. The goods on a class with no family form a row of their class; the goods on no node, a last row. The totals add every row. The sales come from `sales.api.SaleLineFacts` (by product), placed on the catalogue by `reporting` ("Entities", T-PRICE stage 3). A target margin per family is the web's: the net sales that would have covered the same cost at it, `ceil(cost × 10 000 ÷ (10 000 − target))`, and the gain at it; "Revisar artículos" opens "Modificar precios" (UC-INV-041) with the family and the margin. Nothing is published here (UC-INV-042). Read only, CSV and print. T-PRICE stage 3. A sale counts on its own date (`sale_date`) while it is issued; since slice 13b the ledger and the sales book differ from this in two cases: a sale voided after its month closed stays in that month's books (its reversal dated today, BR-JRN-019) but no longer counts here, and a sale dated in a closed month is booked in the month it posts (ADR-0023 amendments 1 and 3) but counts here in its own. The same holds for UC-REP-021. Left as is, a management report rather than a book, until the user decides (asked with T-PRICE's merge, 2026-12-08).

**Dates (user, 2026-12-09):** the report counts a sale by its own date and leaves out a voided sale altogether, so a sale certified or voided in a later month (since slice 13b a document dated in a closed month posts today, BR-JRN-018, and a void across a closed month reverses today, BR-JRN-019) can differ from the books and the income statement, which take it in the month of its posting. The page says so under the filters ("Las ventas se cuentan por la fecha de su documento…", `inventory.pricing.report.dateNote`); `SaleLineFacts` is unchanged.

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | The tab "Márgenes por familia" of "Fijación de precios", or a change of the range or the branch |

**Preconditions:** Permissions `report.read` and `stock_cost.read` (a cost is shown).

**Postconditions (Success):** None (read only); a CSV writes `report.export`.

**Rules:** BR-REP-025, BR-SAL-015, BR-JRN-014, BR-APR-005

**Prototype:** V231 "Márgenes por familia" and its `stageFamilyPlan` (L25459-25467). Deliberate differences: the target margin's figures are computed on the family's cost as a whole, not line by line (the price of each line at its own cost differs from it by the rounding up of each price only); the staging goes to UC-INV-041's preview, which computes each product's price.

**Counts:** none: at most one row per family.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab, picks the range and the branch |
| 2 | Web | Sends `GET /api/v1/reports/family-margins?from=&to=&branchId=` |
| 3 | System | Checks `report.read` and `stock_cost.read`; validates the parameters; in one read-only transaction reads the range's sales by product (`SaleLineFacts.byProduct`), keeps the goods, places each product on its class and family, sums them |
| 4 | System | Answers `200` with the rows by class code, then family code, and the totals |
| 5 | Web | Shows the table; a target margin typed on a row shows the net sales and gain at it; "Revisar artículos" opens `?vista=modificar` with the family and the margin |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report"):

**E1: No `stock_cost.read`** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_cost.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `from` or `to` missing, not `YYYY-MM-DD`, before 2026-01-01 or after today: `params.param` names it; `from` after `to`, or more than 366 days: `from`; `branchId` not a UUID or not a branch of the company: `branchId`; an unknown parameter: its name |

#### Alternative Flows

**A1: No sales** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No rows; the totals at zero with `marginBp` null |

#### API Endpoint

`GET /api/v1/reports/family-margins`: synchronous, read only, not paginated. Parameters: `from`, `to` (required), `branchId`. `Accept: text/csv`: the same rows as a file.

**Sample Response** `200`

```json
{ "from": "2026-11-01", "to": "2026-11-30", "branch": null,
  "items": [ { "family": { "id": "…", "code": "AB/BEB", "name": "Bebidas" }, "klass": { "id": "…", "code": "AB", "name": "Abarrotes" },
    "products": 12, "quantity": 480000, "netSales": 535700, "cost": 384000, "gain": 151700, "marginBp": 2832 } ],
  "totals": { "family": null, "klass": null, "products": 12, "quantity": 480000, "netSales": 535700, "cost": 384000, "gain": 151700,
    "marginBp": 2832 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-020-01 | Per family | Goods in two families of one class, one on the class alone, one on no node, a service; sales of each, one voided, one at another branch | The month; then the first branch | A row per family, one for the class alone and one for no node, the service and the voided sale left out; net, cost, gain and margin; the totals; the branch's rows only | BR-REP-025 | api |
| TC-REP-020-02 | Faults | none | A user without `stock_cost.read`; no `to`; `from` after `to`; 367 days; `to` tomorrow; a bad branch; another company's branch; `sort` | `403`; `400` with the parameter each time | BR-APR-005 | api |
| TC-REP-020-03 | The CSV | A sale | `Accept: text/csv` | The rows and the totals; one `report.export` | | api |
| TC-REP-020-09 | A credit note is netted | 10 waters sold and 2 returned by an authorised credit note (refund to the balance) the same month | The range, all branches | Net sales, cost and gain are those of 8 waters; a note cancelled with its goods kept (BR-SAL-043) takes off the goods and their cost only (not tested: needs a stock-short rejection) | BR-REP-025, BR-SAL-043 | api |
| TC-REP-020-10 | A note whose sale is out of the range, and the branch filter | 10 waters sold two days ago, 2 returned by a note today | The range of today alone, all branches, each branch, the ABC report by item and family, the CSV | Net sales -2 000 and cost -1 400 (negative, no line of its own), the note's branch only, `200` everywhere | BR-REP-025, BR-REP-026 | api |

### UC-REP-021: ABC profitability ("Rentabilidad ABC")

**Goal:** The price manager sees which items, families, classes, business lines or suppliers bring the company's gain, and which bring none or lose.

**Description:** For a range of dates (as UC-REP-020) and optionally one branch, the live sales (goods and services) grouped by item, class, family, business line (the product's, else its nearest node's, BR-INV-015) or main supplier: the quantity, net sales, cost, gain, margin, the share of the positive gain and the class of BR-REP-026 (A, B, C, "Pérdida", "Sin aporte", "Sin costo"). Since slice 15d stage 6 the credit notes of the range are netted from the sales and the cost by the note's own date (BR-REP-025, BR-REP-026): the answer no longer carries `withoutNotes` and the screen's label "Sin notas de crédito" is gone; a note cancelled with its goods kept in stock (BR-SAL-043) nets the goods and their cost, not the revenue. Grouping by the customer's segment waits for T-AR's segments. Read only, CSV and print. T-PRICE stage 3.

**Dates (user, 2026-12-09):** the report counts a sale by its own date and leaves out a voided sale altogether, so a sale certified or voided in a later month (since slice 13b a document dated in a closed month posts today, BR-JRN-018, and a void across a closed month reverses today, BR-JRN-019) can differ from the books and the income statement, which take it in the month of its posting. The page says so under the filters ("Las ventas se cuentan por la fecha de su documento…", `inventory.pricing.report.dateNote`); `SaleLineFacts` is unchanged.

| Field | Value |
|---|---|
| Primary Actor | Price manager |
| Trigger | The tab "Rentabilidad ABC" of "Fijación de precios", or a change of the grouping, the range or the branch |

**Preconditions:** Permissions `report.read` and `stock_cost.read`.

**Postconditions (Success):** None (read only); a CSV writes `report.export`.

**Rules:** BR-REP-026, BR-SAL-015, BR-JRN-014, BR-INV-015, BR-APR-005

**Prototype:** V231 "Rentabilidad ABC": the groupings (L25016), the columns (L25309), the classes (L25354-25356), the notes allocated pro rata (L25326-25358). Deliberate differences: no brand (no product has one), the notes are netted by their own date, not pro rata to the sale (15d stage 6).

**Counts:** none: at most one row per product.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tab, picks the grouping, the range and the branch |
| 2 | Web | Sends `GET /api/v1/reports/abc-profitability?groupBy=&from=&to=&branchId=` |
| 3 | System | Checks `report.read` and `stock_cost.read`; validates the parameters; reads the range's sales by product, places each product on its group, sums them, classifies the groups (BR-REP-026) |
| 4 | System | Answers `200`: A, B and C by gain (largest first), then "Sin costo", "Sin aporte" and "Pérdida", each by code; the totals |

#### Error Flows

**E1: No `stock_cost.read`** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_cost.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-REP-020 E2, and `groupBy` missing or not one of `ITEM`, `CLASS`, `FAMILY`, `BUSINESS_LINE`, `SUPPLIER`: `groupBy` |

**E3: `groupBy=SUPPLIER` without `supplier.read`** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `supplier.read`: the main supplier's code and name are that code's (UC-INV-002 A3); the web offers the grouping only to a holder of it |

#### Alternative Flows

**A1: A product with no group** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Its sales join a group with no id ("Sin asignar" on screen): no class, family, business line or main supplier |

#### API Endpoint

`GET /api/v1/reports/abc-profitability`: synchronous, read only, not paginated. Parameters: `groupBy`, `from`, `to` (required), `branchId`. `Accept: text/csv`: the same rows as a file, with no note line since 15d stage 6.

**Sample Response** `200`

```json
{ "from": "2026-11-01", "to": "2026-11-30", "branch": null, "groupBy": "FAMILY",
  "items": [ { "group": { "id": "…", "code": "AB/BEB", "name": "Bebidas" }, "quantity": 480000, "netSales": 535700, "cost": 384000,
    "gain": 151700, "marginBp": 2832, "shareBp": 6100, "cumulativeBp": 6100, "abc": "A" } ],
  "totals": { "group": { "id": null, "code": null, "name": null }, "quantity": 480000, "netSales": 535700, "cost": 384000,
    "gain": 151700, "marginBp": 2832, "shareBp": 10000, "cumulativeBp": 10000, "abc": "" } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-021-01 | The classes | Items whose gains are 70 %, 20 %, 6 % and 4 % of the positive gain, one at no gain, one at a loss, one sold at no cost | `groupBy=ITEM` for the range | A, A, B, C in that order (the class goes by the gain before the group) with their shares and cumulative shares; then "Sin costo", "Sin aporte", "Pérdida"; `withoutNotes` true; the totals | BR-REP-026 | api |
| TC-REP-021-02 | The groupings | Goods in families of a class with a business line on the class, a supplier on one, a service | `CLASS`, `FAMILY`, `BUSINESS_LINE`, `SUPPLIER` | The sums per group, the business line inherited, the products with none in one group without id | BR-INV-015 | api |
| TC-REP-021-03 | Faults and the CSV | none | `groupBy=MARCA`; no `groupBy`; a user without `stock_cost.read`; `Accept: text/csv` | `400`; `400`; `403`; the file headed "SIN NOTAS DE CRÉDITO", one `report.export` | | api |
| TC-REP-021-04 | The workbench's reports on screen | A cash sale of the first demo company's snack this month (voided at the end); its administrator | "Márgenes por familia", then "Rentabilidad ABC" by family, then the break-even sheet | The snack's family with its net sales; the ABC table with its totals and "Sin notas de crédito"; the sheet opens | BR-REP-025, BR-REP-026 | e2e |

---

### UC-REP-010: A year's budget versions, and the amount in force of one account

**Goal:** Whoever reads the budget sees the versions of a fiscal year with their states, which one is in force and which is the original, and, for one account, its amount in force.

**Description:** The page "Presupuestos" (`/reportes/presupuestos?anio=`) and the account card (UC-COA-003's web, decision 2 of the 18c list) read it. The year's versions are a handful (one in the works and one in force at a time, BR-REP-015), so the list is not paged. With `accountId` the answer adds that account's amount in force and its original annual amount (BR-REP-017).

| Field | Value |
|---|---|
| Primary Actor | Budget reader |
| Trigger | Opens "Presupuestos", changes the year, or opens an account's card |

**Preconditions:** Permission `budget.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-015, BR-REP-017, BR-APR-005

**Prototype:** V231's account card "Presupuesto anual {año}" (`openPlan41` L20445, a44 L20358-20360); no list of versions anywhere (parity table "Presupuestos (slice 18c)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/budget-versions?year=2026` (the card adds `accountId`) |
| 2 | System | Validates the parameters: `year` four digits (default the current fiscal year, BR-FIN-007, `America/Guatemala`), `accountId` a UUID, `sort` from the whitelist |
| 3 | System | In one read-only transaction reads the tenant's versions of the year (`budget_version_year_number_uq`), the version in force (`status = 'APROBADA'`) and the original (the lowest `number` among `APROBADA` and `REEMPLAZADA`, BR-REP-017); with `accountId`, that account's line in the version in force and in the original (the primary key of `budget_line`) |
| 4 | System | Answers `200` |
| 5 | Web | Shows the list: "Versión", status tag, "Basada en", "Motivo", "Creada por", "Fecha", "Cuentas"; the header says "Vigente: versión n" and "Original: versión m" when they differ, or "Sin presupuesto" when the year has none approved. "Nuevo presupuesto" (no version in force) or "Modificar presupuesto" (one in force), for `budget.prepare`, while the year has no version in the works and is the current or the next one |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `budget.read`.

**E2: Invalid parameters** [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`: an unknown parameter, a year that does not parse, an `accountId` that is not a UUID answers `400` with `params.param`; an unknown sort field `400 SORT_FIELD_INVALID`.

#### Alternative Flows

**A1: No version** (at Step 3): `items` `[]`, `inForce` and `original` `null`; the page says "Sin presupuesto para {año}" with "Nuevo presupuesto" when allowed.

**A2: An account with no line** (at Step 3): `account.inForce` carries the version in force's number with `annual` 0 and twelve zeros; the card says "Sin presupuesto para esta cuenta en la versión n". With no version in force, `account.inForce` is `null` and the card says "Sin presupuesto aprobado". An `accountId` of no account of the company is answered as an account with no line (never another company's figures).

**A3: The original differs** (at Step 3): when the original is not the version in force, `account.original` carries its annual amount, and the card shows "Original: Q…" beside it.

#### API Endpoint

`GET /api/v1/budget-versions`: synchronous, read-only. **Parameters:** `year` (default the current fiscal year), `accountId` (optional), `sort` (whitelist `number`; default `-number`, newest version first; the number is unique per year, so no tie). **Not paginated:** a year's versions are few (bounded by BR-REP-015's states; each is a deliberate act). No `If-Match`, no `Idempotency-Key`.

**Sample Response** `200`

```json
{ "year": 2026,
  "inForce": { "id": "0193…", "number": 2, "approvedAt": "2026-03-02T16:10:00Z" },
  "original": { "id": "0193…", "number": 1 },
  "items": [
    { "id": "0193…", "number": 3, "status": "EN_APROBACION", "basedOn": { "id": "0193…", "number": 2 }, "reason": "Ajuste por nueva sucursal",
      "createdBy": { "id": "0193…", "name": "Contador Demo" }, "createdAt": "2026-06-01T15:00:00Z", "lineCount": 142, "version": 3 },
    { "id": "0193…", "number": 2, "status": "APROBADA", "basedOn": { "id": "0193…", "number": 1 }, "reason": "Reasignación de gastos",
      "createdBy": { "id": "0193…", "name": "Contador Demo" }, "createdAt": "2026-02-20T15:00:00Z", "lineCount": 140, "version": 4 },
    { "id": "0193…", "number": 1, "status": "REEMPLAZADA", "basedOn": null, "reason": null,
      "createdBy": { "id": "0193…", "name": "Contador Demo" }, "createdAt": "2025-11-10T15:00:00Z", "lineCount": 138, "version": 5 } ],
  "account": null }
```

With `accountId`: `"account": { "id": "0193…", "inForce": { "versionNumber": 2, "annual": 12000000, "months": [1000000, …] }, "original": { "versionNumber": 1, "annual": 11000000 } }` (`original` `null` when it is the version in force or there is none).

**Error codes:** `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-010-01 | The year's versions | Version 1 approved, version 2 approved (1 replaced), version 3 in approval, version 4 of the next year in draft | `GET ?year=2026` | `200`, versions 3, 2, 1 | `inForce` 2, `original` 1; `basedOn` and `reason` as stored; the next year's draft absent | api |
| TC-REP-010-02 | One account's amount | As above; account A in versions 1 and 2, account B only in 2, account C in none | `GET ?year=2026&accountId=A`, `B`, `C`, an unknown id | A: version 2's amount and months, `original.annual` version 1's; B: `original.annual` 0; C and the unknown id: `inForce.annual` 0, `original` 0 | A year with no version approved: `account.inForce` `null` | api |
| TC-REP-010-03 | Sort, parameters, permission | | `?sort=number`; `?sort=status`; `?year=x`; `?foo=1`; a user without `budget.read` | Ascending by number; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID` ×2; `403` | | api |
| TC-REP-010-04 | Tenant isolation | Versions in tenants A and B | `GET` as a user of B; `accountId` of A's account | B's versions only; A's account answers no figure | | api |

---

### UC-REP-011: See a budget version

**Goal:** Whoever reads the budget sees one version: its lines with their twelve months, the original beside it, and its approval rounds; prints it or downloads it.

**Description:** The version's page (`/reportes/presupuestos/{id}`). The lines are embedded, unpaged: they are bounded by the chart's budgetable posting accounts of families 4, 5 and 6 (at most a few hundred of V41's 364 accounts). Each line carries the account's section of the income statement (BR-FIN-004), by which the page groups them, and its own direction, `creditSide`, from the income statement's classifier (`reporting.fin.IncomeSection`): a section's totals on the page subtract a line whose direction differs from the section's (BR-REP-014, BR-REP-020: net sales less its contra accounts under 4110105 and 4110205, the financial items' income under 6130102 less their expenses under 6130101; the web takes the direction from the answer, never from the code; slice 18c fix, 2026-12-08). When the version is not the year's original, each line carries the original's amounts too (BR-REP-017). The rounds come from `approval.api.Approvals`. `closedMonths` lists the months of the year whose period is closed, so the page locks those cells of a modification (BR-REP-018).

| Field | Value |
|---|---|
| Primary Actor | Budget reader |
| Trigger | Opens a version from the year's list, or from a link |

**Preconditions:** Permission `budget.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-REP-014, BR-REP-017, BR-REP-018, BR-APR-002, BR-APR-005

**Prototype:** none (V231 has no version; parity table "Presupuestos (slice 18c)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/budget-versions/{id}` |
| 2 | System | In one read-only transaction reads the version, its lines with their accounts (code, name, status, budgetable flag, section, direction), the year's original and its lines when it is another version, its rounds, and the year's closed periods |
| 3 | System | Answers `200` with the version and its `ETag` |
| 4 | Web | Shows the header (year, number, status tag, "Basada en versión n", reason, who and when), the grid by section ("Cuenta" code · name, "Anual", "Ene" … "Dic", and "Original" when it differs), each section's totals, and the rounds as `bba-stepper`. A draft's creator with `budget.prepare` edits the grid (UC-REP-013); "Aprobar" and "Rechazar" show for `budget.approve` on a version in approval, disabled with the reason ("Usted envió esta versión") for its submitter (BR-APR-002) |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `budget.read`.

**E2: Not found** [api] `RESOURCE_NOT_FOUND`: `404` for an unknown id or another company's (ADR-0004).

#### Alternative Flows

**A1: CSV** (at Step 3) [api]: with `Accept: text/csv`, one row per line: "Sección", "Código", "Cuenta", "Anual", the twelve months, and "Original anual" when the version is not the original (`UseCase-FIN.md`, "Common to every report"); writes `report.export` with the version's id.

**A2: Print** (at Step 4): the books' print layout, "Presupuesto {año} · versión n" and its status, the original's column when it differs.

**A3: A line not yet saved** (at Step 4): a line added with "Agregar cuenta" (UC-REP-013) has no `creditSide` until the save answers, because the picker reads the chart of accounts (UC-COA-001), which carries no direction. The page shows the line in its section at once, by its code, but counts it in the section's totals only from the save's answer.

#### API Endpoint

`GET /api/v1/budget-versions/{id}`: synchronous, read-only; `ETag` with the version. Lines in a fixed order: the section's order of BR-FIN-004 (net sales, cost of sales, operating expenses, other income, financial items), then the account's code.

**Sample Response** `200`

```json
{ "id": "0193…", "year": 2026, "number": 2, "status": "APROBADA", "basedOn": { "id": "0193…", "number": 1 }, "reason": "Reasignación de gastos",
  "createdBy": { "id": "0193…", "name": "Contador Demo" }, "createdAt": "2026-02-20T15:00:00Z", "approvedAt": "2026-03-02T16:10:00Z",
  "original": { "id": "0193…", "number": 1 }, "closedMonths": [1, 2],
  "lines": [
    { "account": { "id": "0193…", "code": "411010101", "name": "Ventas locales", "status": "ACTIVE", "budgetable": true, "section": "NET_SALES", "creditSide": true },
      "annual": 12000000, "months": [1000000, 1000000, 1000000, 1000000, 1000000, 1000000, 1000000, 1000000, 1000000, 1000000, 1000000, 1000000],
      "original": { "annual": 11000000, "months": [916666, …, 916674] } } ],
  "rounds": [ { "id": "0193…", "number": 1, "status": "APPROVED", "stepCount": 1, "submittedBy": "0193…", "closedBy": "0193…", "closedAt": "2026-03-02T16:10:00Z", "reason": null } ],
  "version": 4 }
```

A line's `original` is `null` on the original itself, and `{ "annual": 0, "months": [0, …] }` for an account the original did not carry. `account.creditSide` is `true` for a credit-side account (gross sales, other income, a financial income under 6130102) and `false` for a debit-side one (a contra account of net sales, a cost, an expense, a financial expense under 6130101); the sections `NET_SALES`, `OTHER_INCOME` and `FINANCIAL_ITEMS` are on the credit side, the other two on the debit side.

**Error codes:** `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-011-01 | A version with its original | Versions 1 and 2 approved; 2 adds an account and changes another | `GET` version 2 | `200` | Lines by section, then code; each `original` as version 1 carries it, the new account's zeros; each line's `account.creditSide` (the sales `true`, the cost and the salaries `false`); the rounds; `closedMonths` the closed periods of the year | api |
| TC-REP-011-02 | The original itself; a rejected round | Version 1 in force; a draft rejected once and resubmitted | `GET` each | Version 1: every `original` `null`, `original` `null`; the draft: two rounds, the first `REJECTED` with its reason | | api |
| TC-REP-011-03 | CSV | Version 2 | `Accept: text/csv` | A file of the lines | Byte order mark; amounts as decimal text; one `report.export` audit event naming the version | api |
| TC-REP-011-04 | Tenant isolation and permission | A version in tenant A | `GET` A's id as a user of B; as a user of A without `budget.read` | `404`; `403` | | api |

---

### UC-REP-012: Create a budget version

**Goal:** The accountant starts a year's budget, or a modification of the budget in force.

**Description:** Creates a draft for a fiscal year (BR-REP-015). While the year has no version in force, the draft starts empty. While it has one, the draft is a modification: it copies every line of the version in force as it stands (accounts no longer budgetable or active included: a copy keeps its lines, BR-REP-014), names it (`basedOn`), and needs a reason. The number is the next of the year. A year has at most one version in the works.

| Field | Value |
|---|---|
| Primary Actor | Budget preparer |
| Trigger | "Nuevo presupuesto" or "Modificar presupuesto" on the year's page; types the reason for a modification |

**Preconditions:** Permission `budget.prepare`.

**Postconditions (Success):** A `budget_version` `BORRADOR` with the next number of the year, created by the caller, its lines copied when it is a modification; an `audit_event` `budget_version.create` with the year, the number, `basedOn` and the line count.

**Rules:** BR-REP-015, BR-REP-016, BR-REP-014, BR-APR-005

**Prototype:** none (parity table "Presupuestos (slice 18c)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Nuevo presupuesto" (or "Modificar presupuesto", types the reason) and confirms |
| 2 | Web | Sends `POST /api/v1/budget-versions` with `Idempotency-Key` and `{ year, reason }` |
| 3 | System | Validates the body; checks the year is the current fiscal year or the next (`America/Guatemala`) |
| 4 | System | Takes the year's transaction-level advisory lock, then locks the year's version in force `FOR SHARE` if there is one; checks the year has no version `BORRADOR` or `EN_APROBACION` |
| 5 | System | In one transaction: inserts the version with the next number of the year, `based_on_id` the version in force (or `null`), the reason; copies its lines; inserts the `audit_event` |
| 6 | System | Answers `201` with the version as UC-REP-011 shows it, `Location` and `ETag` |
| 7 | Web | Opens the version's page |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `budget.prepare`.

**E2: A version in the works** (at Step 4) `REP_BUDGET_VERSION_OPEN` (BR-REP-015): `409` with `params.versionId`, the draft or the version in approval; nothing is written. Two creations at once: the year's advisory lock (Step 4, "Lock order" under "Slice 18c") makes the second wait for the first, then it sees the first's draft and answers the same code with its id; `budget_version_open_uq` and the number's unique index stay as the database's line behind it.

**E3: Not the current or the next year** (at Step 3) `REP_BUDGET_YEAR_INVALID` (BR-REP-015): `422` with `params.year`.

**E4: Reason missing** (at Step 3) [api] `VALIDATION_FAILED` (BR-REP-015): a modification with no `reason`, or a reason under 5 or over 200 characters: `400` with `fieldErrors` `reason` `REQUIRED`, `TOO_SHORT` or `TOO_LONG`. An unknown field or a `year` that is not an integer: `VALIDATION_FAILED` with `UNKNOWN_FIELD` or `INVALID_FORMAT`.

#### Alternative Flows

**A1: The modification** (at Step 5): the copy keeps each line's annual amount and months; the reason is stored. A reason sent for a first version (no version in force) is stored too.

**A2: Replay** (at Step 2) [api]: the same `Idempotency-Key` with the same body answers the stored `201`; with another body `422 IDEMPOTENCY_KEY_REUSED`; without the header `400 VALIDATION_FAILED` naming it (`API_CONVENTIONS.md`, section on idempotency).

#### API Endpoint

`POST /api/v1/budget-versions`: synchronous. **`Idempotency-Key` required.** Body `{ "year": 2026, "reason": "Ajuste por nueva sucursal" }` (`reason` optional for a first version). `201` with the version (UC-REP-011's shape), `Location`, `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_VERSION_OPEN` (409), `REP_BUDGET_YEAR_INVALID` (422), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-012-01 | Prepare and submit on screen | The demo company; `contador@` (budget.prepare); the next year has no version | "Presupuestos", next year, "Nuevo presupuesto"; "Agregar cuenta" with an income and an expense account, an annual amount each; "Repartir en partes iguales"; "Guardar"; "Enviar a aprobación" | The draft is saved with twelve equal parts (December the rest), then "En aprobación" with its round | In `finally` the version is rejected by `finanzas@` and discarded by `contador@`, so the year is free again | e2e |
| TC-REP-012-02 | A first version starts empty | No version of the year | `POST { year }` | `201`, number 1, `BORRADOR`, no line, `basedOn` `null` | `audit_event` `budget_version.create`; `ETag` | api |
| TC-REP-012-03 | A modification copies the version in force | Version 1 approved with 3 lines, one of them on an account made inactive and not budgetable since | `POST { year, reason }`; without `reason` | `201`, number 2, the 3 lines as version 1's, `basedOn` 1; `400 VALIDATION_FAILED` `reason` `REQUIRED` | The inactive account's line is copied (BR-REP-014) | api |
| TC-REP-012-04 | One version in the works | A draft of the year; a version in approval of the next year | `POST` for each year; two `POST` at once for a free year | `409 REP_BUDGET_VERSION_OPEN` with `versionId` ×2; of the two at once one `201` and one `409` | | api |
| TC-REP-012-05 | The year | Today in 2026 | `year` 2025, 2028; 2027 | `422 REP_BUDGET_YEAR_INVALID` ×2; `201` | | api |
| TC-REP-012-06 | Idempotency, permission, tenant | | Replay; another body with the same key; no key; a user without `budget.prepare`; tenant B creates the year tenant A has in the works | Stored `201`; `422 IDEMPOTENCY_KEY_REUSED`; `400 VALIDATION_FAILED`; `403`; `201` in B | A's draft never blocks B | api |

---

### UC-REP-013: Change a draft's lines

**Goal:** The draft's creator writes the year's figures, account by account and month by month.

**Description:** `PUT …/lines` replaces the draft's whole set of lines, so the grid is saved at once. A line sent with its annual amount only gets twelve equal parts (BR-REP-014). A line on an account not in the draft before (a new line) is checked: a posting account, budgetable, active, of families 4, 5 or 6; a line the draft already had keeps its account whatever its state since (a copy keeps its lines). In a modification, every month whose period is closed keeps the amount in force (BR-REP-018). A draft no longer wanted is discarded (UC-REP-023); a draft of a past year can only be discarded.

| Field | Value |
|---|---|
| Primary Actor | Budget preparer (the draft's creator) |
| Trigger | "Guardar" on the version's grid |

**Preconditions:** Permission `budget.prepare`; the version is `BORRADOR` and the caller created it.

**Postconditions (Success):** The draft's lines are the set sent; `version` one higher; an `audit_event` `budget_version.update` with the counts of lines added, changed and removed.

**Rules:** BR-REP-014, BR-REP-015, BR-REP-016, BR-REP-018, BR-COA-004, BR-APR-005

**Prototype:** V231's "Cuenta presupuestable" and "Presupuesto anual" on the account card, saved there with no check (`a44SaveAccount` L20298); the form "Nueva línea presupuestaria" (`budgetAdd` L10675) not live (parity table).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Adds accounts ("Agregar cuenta", the picker filtered to the allowed accounts), types annual amounts, spreads them ("Repartir en partes iguales") or types months, clicks "Guardar" |
| 2 | Web | Sends `PUT /api/v1/budget-versions/{id}/lines` with `If-Match` and `{ lines: [{ accountId, annual, months? }] }` |
| 3 | System | Validates the body: each `accountId` once, `annual` an integer above 0, `months` absent or twelve integers of 0 or more |
| 4 | System | Locks the version `FOR NO KEY UPDATE` where the id and the version match; checks it is `BORRADOR`, the caller is its creator, and its year the current or the next one |
| 5 | System | Fills the months of a line sent without them (January to November the floor of annual ÷ 12, December the rest); checks each line's months add up to its annual; checks each new line's account (`ledger.api.Accounts`); for a modification, reads the year's closed periods and the version in force's lines and checks each closed month |
| 6 | System | In one transaction: deletes the lines not sent, updates the changed ones, inserts the new ones; raises the version; inserts the `audit_event` |
| 7 | System | Answers `200` with the version (UC-REP-011's shape) and its new `ETag` |
| 8 | Web | Shows "Se guardó el presupuesto." |

#### Error Flows

**E1: Not the creator** (at Step 4) `REP_BUDGET_NOT_DRAFT_CREATOR` (BR-REP-016): `403`; nothing changes. Without `budget.prepare`: `403 AUTH_FORBIDDEN`.

**E2: Not a draft** (at Step 4) `REP_BUDGET_STATUS_INVALID` (BR-REP-015): `409` with `params.status`.

**E3: A past year's draft** (at Step 4) `REP_BUDGET_YEAR_INVALID` (BR-REP-015): `422` with `params.year`; the draft can only be discarded (UC-REP-023).

**E4: An account the budget may not carry** (at Step 5) `REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` (BR-REP-014, BR-COA-004): a new line's account is a grouping account (`NOT_POSTING`), not budgetable (`NOT_BUDGETABLE`), inactive (`INACTIVE`) or outside families 4, 5 and 6 (`FAMILY`): `422` with `params.accountId` and `params.reason`, the first such line in the body's order. An `accountId` of no account of the company: `400 VALIDATION_FAILED` with `lines[n].accountId` `REFERENCE_NOT_FOUND`.

**E5: The months do not add up** (at Step 5) `REP_BUDGET_MONTHS_MISMATCH` (BR-REP-014): `422` with `params.accountId`, `params.annual` and `params.sum` (cents), the first such line.

**E6: Invalid amounts** (at Step 3) [api] `VALIDATION_FAILED` (BR-REP-014): an annual of 0 or less, a month below 0, `months` not of twelve, an account twice: `400` with the field codes (`lines[n].annual` `OUT_OF_RANGE`, `lines[n].months` `INVALID_FORMAT` (not twelve) or `lines[n].months[m]` `OUT_OF_RANGE`, `lines[n].accountId` `NOT_UNIQUE`); more than 1 000 lines, `lines` `OUT_OF_RANGE`.

**E7: A closed month changed** (at Step 5) `REP_BUDGET_PAST_MONTH_CHANGED` (BR-REP-018): in a modification, a line's month whose period is closed differs from the amount in force (0 for an account the version in force does not carry), or a line removed carried a month above 0 there: `422` with `params.accountId` and `params.month`, the first such month.

**E8: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412` with `params.current`; `428`; `404`.

#### Alternative Flows

**A1: Equal parts** (at Step 5): a line sent with `annual` 1 200 001 cents and no `months` stores eleven months of 100 000 and December 100 001. The web's "Repartir en partes iguales" sends no `months` for that line.

**A2: An empty set** (at Step 6): `lines: []` removes every line; the draft cannot be submitted until it has one (UC-REP-014 E5).

#### API Endpoint

`PUT /api/v1/budget-versions/{id}/lines`: synchronous. **`If-Match` required**; no `Idempotency-Key` (a replacement: repeating it gives the same set). Body `{ "lines": [ { "accountId": "0193…", "annual": 12000000 }, { "accountId": "0193…", "annual": 600000, "months": [50000, …] } ] }`, at most 1 000 lines. `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_NOT_DRAFT_CREATOR` (403), `REP_BUDGET_STATUS_INVALID` (409), `REP_BUDGET_YEAR_INVALID` (422), `REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` (422), `REP_BUDGET_MONTHS_MISMATCH` (422), `REP_BUDGET_PAST_MONTH_CHANGED` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-013-01 | The months' sum refused on screen | `contador@`'s draft of the next year with one line | Types a month so the twelve no longer add up to the annual; "Guardar" | The grid marks the line and says the months sum Q… against the annual Q…; nothing is saved | The draft is discarded in `finally` | e2e |
| TC-REP-013-02 | Save the whole set | A draft with lines on A and B | `PUT` with B changed, C new (annual only), A left out | `200` | A gone, B changed, C with equal parts and December the rest; `version` +1; `audit_event` `budget_version.update` with 1 added, 1 changed, 1 removed | api |
| TC-REP-013-03 | Accounts refused | Accounts: a group, a posting account not budgetable, an inactive one, a budgetable asset account | A new line on each | `422 REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` with `NOT_POSTING`, `NOT_BUDGETABLE`, `INACTIVE`, `FAMILY` | A copied line on an account made inactive since saves (BR-REP-014) | api |
| TC-REP-013-04 | Amounts | | Months adding to annual − 1; annual 0; a month −1; eleven months; an account twice | `422 REP_BUDGET_MONTHS_MISMATCH` with `annual`, `sum`; `400 VALIDATION_FAILED` ×4 with their field codes | | api |
| TC-REP-013-05 | Who changes, and when | A draft of U; a version in approval; a draft of a past year (created by a fixture) | `PUT` as V (`budget.prepare`); on the version in approval; on the past draft | `403 REP_BUDGET_NOT_DRAFT_CREATOR`; `409 REP_BUDGET_STATUS_INVALID`; `422 REP_BUDGET_YEAR_INVALID` | | api |
| TC-REP-013-06 | Closed months kept (BR-REP-018) | Version 1 in force; January and February closed; a modification | `PUT` changing B's March; changing B's February; adding D with 100 in January; removing E that carries January | `200`; `422 REP_BUDGET_PAST_MONTH_CHANGED` `month` 2; `month` 1; `month` 1 | | api |
| TC-REP-013-08 | Concurrency and tenant | | A stale `If-Match`; none; another company's id | `412`; `428`; `404` | | api |
| TC-REP-013-07 | The database's guards as the owner role (no round needed) | Versions in each state | As `bba_owner`: a line inserted, updated or deleted on a version not `BORRADOR`; a line on a group, on an asset account; months not adding up; an annual of 0; a version inserted other than `BORRADOR`; a change of its year, number, `based_on_id`, reason or creator; `DESCARTADA` by a user neither its creator nor a holder of `budget.approve`, or from a status other than `BORRADOR`; two drafts of one year; two versions in force; a reason missing on a copy | Each refused | Every write UC-REP-012, UC-REP-013 and UC-REP-023 make passes | api |

---

### UC-REP-014: Submit a budget version for approval

**Goal:** The draft's creator sends the year's figures to be approved by another person.

**Description:** Moves a draft from `BORRADOR` to `EN_APROBACION` and opens its approval round with the creator as submitter (`Approvals.submit`, subject `BUDGET`, one step: ADR-0017, amendment 7). A rejected version, back in draft, is submitted again in a new round. Once submitted its lines never change (BR-REP-015).

| Field | Value |
|---|---|
| Primary Actor | Budget preparer (the draft's creator) |
| Trigger | "Enviar a aprobación" on the draft's page, confirms |

**Preconditions:** Permission `budget.prepare`; the version is `BORRADOR` and the caller created it.

**Postconditions (Success):** Status `EN_APROBACION`; `current_round_id` names a new round, `OPEN`, `step_count` 1, with the `SUBMIT` step by the creator; `version` one higher; an `audit_event` `budget_version.submit` with the year, the number and the round's number.

**Rules:** BR-REP-015, BR-REP-016, BR-REP-018, BR-APR-001, BR-APR-002, BR-APR-005

**Prototype:** none (parity table "Presupuestos (slice 18c)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Enviar a aprobación"; the confirmation says who approves (`budget.approve`, never the submitter) and that the lines then freeze; confirms |
| 2 | Web | Sends `POST /api/v1/budget-versions/{id}/submit` with `If-Match` |
| 3 | System | Locks the version where the id and the version match; checks it is `BORRADOR`, the caller is its creator, its year the current or the next one, and it has a line |
| 4 | System | For a modification, checks the closed months again (BR-REP-018) |
| 5 | System | In one transaction: opens the round (`Approvals.submit`; the database sets its count, 1); sets `EN_APROBACION` and `current_round_id`; inserts the `audit_event` |
| 6 | System | Answers `200` with the version and its new `ETag` |
| 7 | Web | Shows "Se envió el presupuesto a aprobación." |

#### Error Flows

**E1: Not the creator** (at Step 3) `REP_BUDGET_NOT_DRAFT_CREATOR` (BR-REP-016): `403`. Without `budget.prepare`: `403 AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not a draft** (at Step 3) `REP_BUDGET_STATUS_INVALID` (BR-REP-015): `409` with `params.status`.

**E3: A past year** (at Step 3) `REP_BUDGET_YEAR_INVALID` (BR-REP-015): `422` with `params.year`.

**E4: A closed month changed** (at Step 4) `REP_BUDGET_PAST_MONTH_CHANGED` (BR-REP-018): a period closed since the draft was saved and the draft differs there: `422` with `params.accountId`, `params.month`; the creator corrects the draft.

**E5: No line** (at Step 3) `REP_BUDGET_EMPTY` (BR-REP-015): `422`.

**E6: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`; `428`; `404`.

#### Alternative Flows

**A1: The database ties the status to the round** (at Step 5) [api]: whoever writes it, `budget_version_guard` lets `EN_APROBACION` name only an `OPEN` `BUDGET` round of the version submitted by its creator (TC-REP-015-06).

#### API Endpoint

`POST /api/v1/budget-versions/{id}/submit`: synchronous, no body. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version: a second call finds it `EN_APROBACION` and answers `409`). `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_NOT_DRAFT_CREATOR` (403), `REP_BUDGET_STATUS_INVALID` (409), `REP_BUDGET_YEAR_INVALID` (422), `REP_BUDGET_PAST_MONTH_CHANGED` (422), `REP_BUDGET_EMPTY` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-014-01 | Submit | U's draft with lines | `POST …/submit` as U | `200 EN_APROBACION` | Round 1 `OPEN`, `stepCount` 1, submitted by U; `audit_event` `budget_version.submit`; a `PUT …/lines` now answers `409` | api |
| TC-REP-014-02 | Refusals | U's empty draft; U's draft of a past year; a version in approval | As V; as U on each | `403 REP_BUDGET_NOT_DRAFT_CREATOR`; `422 REP_BUDGET_EMPTY`; `422 REP_BUDGET_YEAR_INVALID`; `409` | | api |
| TC-REP-014-03 | A month closed after the save (BR-REP-018) | A modification saved with March changed; March then closed | `POST …/submit` | `422 REP_BUDGET_PAST_MONTH_CHANGED` `month` 3 | | api |
| TC-REP-014-04 | Resubmission after a rejection | A version rejected (UC-REP-015) | U changes a line and submits | `200`, round 2 `OPEN`; round 1 stays `REJECTED` | | api |
| TC-REP-014-05 | Concurrency and tenant | | A stale `If-Match`; none; another company's id | `412`; `428`; `404` | | api |

---

### UC-REP-015: Approve a budget version

**Goal:** A person other than the preparer approves the year's figures, which then are in force.

**Description:** One step after the submission (ADR-0017, amendment 7). The approval closes the round `APPROVED`, sets the version `APROBADA` and, when the year had a version in force, sets that one `REEMPLAZADA` first in the same transaction (the database checks the pair at commit; BR-REP-015). The rejection is UC-REP-024. The submitter never approves (BR-APR-002), the administrator bound like anyone.

| Field | Value |
|---|---|
| Primary Actor | Budget approver |
| Trigger | "Aprobar" on a version in approval |

**Preconditions:** Permission `budget.approve`; the version is `EN_APROBACION`; the caller did not submit its round.

**Postconditions (Success):** The round `APPROVED` with the `APPROVE` step by the caller; the version `APROBADA`; the previous version in force `REEMPLAZADA` with `superseded_at`; `version` one higher on each; an `audit_event` `budget_version.approve` (with the replaced version's number).

**Rules:** BR-REP-015, BR-REP-016, BR-REP-018, BR-APR-001, BR-APR-002, BR-APR-005

**Prototype:** none (parity table "Presupuestos (slice 18c)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar" and confirms (the confirmation names the version it replaces) |
| 2 | Web | Sends `POST /api/v1/budget-versions/{id}/approve` with `If-Match` |
| 3 | System | Locks the version `FOR NO KEY UPDATE` where the id and the version match, then its round (ADR-0017, "Lock order"), then the year's advisory lock (the one a creation takes, UC-REP-012) and the year's version in force; checks it is `EN_APROBACION` and its year the current or the next one |
| 4 | System | For a modification, checks the closed months again (BR-REP-018) |
| 5 | System | In one transaction: `Approvals.approve` (the engine refuses the submitter, BR-APR-002); sets the version in force `REEMPLAZADA`, then this one `APROBADA`; inserts the `audit_event` |
| 6 | System | Answers `200` with the version and its new `ETag` |
| 7 | Web | Shows "Se aprobó el presupuesto: es el vigente para {año}." |

#### Error Flows

**E1: Segregation of duties** (at Step 5) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-REP-016): the caller submitted the round: `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`; nothing changes. The web shows the actions disabled for the submitter with the reason (UC-REP-011). Without `budget.approve`: `403 AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not in approval** (at Step 3) `REP_BUDGET_STATUS_INVALID` (BR-REP-015): `409` with `params.status`.

**E3: A past year** (at Step 3) `REP_BUDGET_YEAR_INVALID` (BR-REP-015): `422` with `params.year`; the approver rejects it (UC-REP-024) so the creator can discard it.

**E4: A closed month changed** (at Step 4) `REP_BUDGET_PAST_MONTH_CHANGED` (BR-REP-018): a period closed since the submission and the version differs there: `422` with `params.accountId`, `params.month`; the approver rejects it (UC-REP-024) for its preparer to correct.

**E5: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`; `428`; `404`.

#### Alternative Flows

**A1: The first version of a year** (at Step 5): no version in force; the version becomes `APROBADA`, and is the year's original (BR-REP-017).

**A2: The database ties the status to the round** [api]: `budget_version_guard` lets `APROBADA` follow only an `APPROVED` round of the version, `BORRADOR` from `EN_APROBACION` only a `REJECTED` one, and `REEMPLAZADA` only when a newer version of the year is `APROBADA` at commit (TC-REP-015-06). The tie is one way, as a supplier payment's (ADR-0017, amendment 3): nothing of `reporting` sits on `approval_round`, so a round closed by direct SQL leaves its version `EN_APROBACION` until a writer of the version acts.

#### API Endpoint

`POST /api/v1/budget-versions/{id}/approve`: synchronous, no body. **`If-Match` required**; no `Idempotency-Key` (guarded by the version: a second call finds it `APROBADA` and answers `409`). `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `APR_SEGREGATION_OF_DUTIES` (422), `REP_BUDGET_STATUS_INVALID` (409), `REP_BUDGET_YEAR_INVALID` (422), `REP_BUDGET_PAST_MONTH_CHANGED` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-015-01 | Approve as another user on screen | A version in approval submitted by `admin@`, who holds both `budget.prepare` and `budget.approve` (prepared by the spec; `contador@` holds no `budget.approve` and sees no button, step 4 of UC-REP-011) | As `admin@`: the actions disabled with the reason; as `finanzas@` (budget.approve), from "Por atender": "Aprobar", confirms | The version shows "Aprobada" and is the year's version in force | The spec prepares its own version of the next year; an approved version is never deleted, so it stays approved on the spec's stack, which no other spec reads | e2e |
| TC-REP-015-02 | Segregation (BR-APR-002) | A version submitted by U, who also holds `budget.approve`; ADMIN U | Approve as U | `422 APR_SEGREGATION_OF_DUTIES` `role` `SUBMITTER` | | api |
| TC-REP-015-03 | The first approval and a replacement | Version 1 in approval; then version 2 copying it | Approve 1 as A; create, change, submit 2; approve 2 as A | 1 `APROBADA`; then 1 `REEMPLAZADA`, 2 `APROBADA` | The round `APPROVED` with `stepCount` 1; `audit_event`s; UC-REP-010's `inForce` 2, `original` 1 | api |
| TC-REP-015-04 | Refusals | A draft; a version of a past year in approval (fixture); a modification whose February closed after its submission | Approve each | `409 REP_BUDGET_STATUS_INVALID`; `422 REP_BUDGET_YEAR_INVALID`; `422 REP_BUDGET_PAST_MONTH_CHANGED` `month` 2 | The two in approval are then rejected with `200` (UC-REP-024) | api |
| TC-REP-015-05 | Concurrency, permission and tenant | | A stale `If-Match`; none; a user without `budget.approve`; another company's id | `412`; `428`; `403`; `404` | | api |
| TC-REP-015-06 | The status tied to the round, and the engine's `BUDGET` breaks, as the owner role (ADR-0017, amendment 7) | Versions in each state with their rounds | As `bba_owner`: a `BUDGET` round with `step_count` 2; a `VALIDATE` step on a `BUDGET` round; a `WITHDRAW` of one; a version set `EN_APROBACION` naming no round, a round not `OPEN`, another version's round, or a round another user submitted; `APROBADA` while its round is `OPEN`; `BORRADOR` from `EN_APROBACION` while the round is not `REJECTED`; `REEMPLAZADA` with no newer version of the year `APROBADA` at commit | Each refused | Every transition UC-REP-014 and UC-REP-015 make passes | api |

---

### UC-REP-016: Budget against actual ("Presupuesto y ejecución")

**Goal:** The finance manager and the accountant see, account by account and month by month, how the books compare with the budget the company approved, and where the difference is against them.

**Description:** For a range of whole months of one fiscal year Y (BR-FIN-007), the answer compares the year's budget in force (BR-REP-017), with the original beside it when they differ, with the actual of the books (BR-REP-020):

- **The actual** of an account and month is its movement in the month in the account's own direction, from the month's stored balances (C-001), posted and voided entries alike (BR-FIN-001): credit less debit for an account of a credit section of BR-FIN-004 (gross sales, other income, the financial income under 6130102), debit less credit for the rest (the contra accounts of net sales under 4110105 and 4110205, cost of sales, operating expenses, the financial expenses under 6130101). The budget is in the same direction (BR-REP-014).
- **The sections** are BR-FIN-004's, in the order of the version's page (UC-REP-011): `NET_SALES`, `COST_OF_SALES`, `OPERATING_EXPENSES`, `OTHER_INCOME`, `FINANCIAL_ITEMS`. Each account goes to its section by the income statement's own classifier (`StatementService`), the same for the actual and the budget lines, never by a copy of the prefixes.
- **The rows** of a section: every posting account with a line in the version in force or in the original, by code; then "Sin presupuesto" (`account: null`), always last and always present, with the actual of the section's accounts that have a line in neither, its budget 0.
- **A section's figures** sum its rows with the sign of BR-FIN-004: `NET_SALES` is its income accounts less its contra accounts and `FINANCIAL_ITEMS` its financial income less its financial expenses, both in the credit direction; the other three are plain sums. The "Sin presupuesto" row of a section is in the section's direction. **`result`** is `NET_SALES` − `COST_OF_SALES` − `OPERATING_EXPENSES` + `OTHER_INCOME` + `FINANCIAL_ITEMS`, the income statement's `RESULT_BEFORE_TAX`. So the actual of each section and of the result equals UC-FIN-004's for the same months to the cent (`NET_SALES`, `COST_OF_SALES`, `OPERATING_EXPENSES`, `OTHER_INCOME`, and `FINANCIAL_INCOME` − `FINANCIAL_EXPENSES`).
- **Each figure** (a row's month, a row's range, a section's month or range, the result's) carries `original` (the original version's amount, `null` when the version in force is the original or there is no approved version), `budget` (the version in force's, 0 without one), `actual`, `variation` (`actual` − `budget`), `variationBp` (the variation in basis points of `budget`'s absolute value, rounded half away from zero, `null` when `budget` is 0, as BR-FIN-010) and `favourable` (`true` when the actual is at or above the budget on the credit side, an income account, `NET_SALES`, `OTHER_INCOME`, `FINANCIAL_ITEMS` and the result, and at or below it on the debit side, a contra account, a cost, an expense, a financial expense; `null` on the "Sin presupuesto" rows and on every figure while the year has no approved version).
- **Which version:** the one in force when the read runs, whatever the months, so a modification approved later restates the comparison; its number is in the answer. The original stays beside it (BR-REP-017).

Preliminary, as the income statement is (BR-FIN-004 is Draft): `preliminary: true`.

| Field | Value |
|---|---|
| Primary Actor | Budget reader holding `report.read` |
| Trigger | Opens Reportería, "Presupuesto y ejecución", changes the year, the months or the account, prints or downloads |

**Preconditions:** Permissions `budget.read` and `report.read` (decision 3 of the 18d list: the actual is the books').

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-REP-020, BR-REP-017, BR-REP-014, BR-FIN-004, BR-FIN-001, BR-FIN-007, BR-REP-008, BR-APR-005

**Prototype:** V231 `bbafBudget` L12109 (render L12114-12130; wins for `VISTAS.presupuestos` at L12298). Deliberate differences: the parity table "Presupuestos (slice 18c)" and its rows of slice 18d.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Presupuesto y ejecución"; the year is the current one in `America/Guatemala` and the months January to the current one |
| 2 | Web | Sends `GET /api/v1/reports/budget-execution?year=2026&fromMonth=1&toMonth=11` |
| 3 | System | Checks both codes (E1) and the parameters (E2). In one read-only transaction (one snapshot): reads the year's approved versions (`APROBADA`, `REEMPLAZADA`) by number, the version in force and the original (BR-REP-017), and the lines of each; reads the range's months of the year's stored balances in one statement (`FinData.monthsOfYear`, each month what UC-FIN-004's read gives for that month alone; UC-REP-007 reads them so too); classifies every result account by the income statement's sections |
| 4 | System | Builds the rows, the sections' figures, the result and each figure's variation and judgement (Description); answers `200` |
| 5 | Web | Shows "Presupuesto y ejecución {año}" with the tag "Preliminar", the year and the months (`?anio=&de=&a=`), the version in force ("Versión {n}, aprobada el {fecha}") and the original's number when it differs. A table by section: Cuenta, Original (only when it differs), Presupuesto, Real, Variación, Var. %, the variation in the success tone when favourable and the error tone when not; each section's total and the result; the "Sin presupuesto" rows in italics. A row opens its months. "Imprimir" and "Descargar CSV" ("Web of slice 18d") |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report"):

**E1: No permission** [api] `AUTH_FORBIDDEN` (BR-APR-005, BR-REP-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` `budget.read` when the person lacks it, else `report.read` when they lack that |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` naming it when: `year` is not an integer, is before 2026 or after the next fiscal year (the years a version may exist for, BR-REP-015); `fromMonth` or `toMonth` is not an integer from 1 to 12; `fromMonth` is after `toMonth` (`params.param` `fromMonth`); `accountId` is not a UUID, or names no posting account of families 4, 5 and 6 of the company (another company's account answers the same, never its figures); or the request has an unknown parameter (`sort` included) |

**E3: Not signed in** [api] `AUTH_UNAUTHENTICATED`: `401`, as every authenticated request (UseCase-AUTH.md).

#### Alternative Flows

**A1: No approved version** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year has no version `APROBADA` (none ever approved, or only drafts): `version` and `original` `null`; each section holds only its "Sin presupuesto" row with the actual of all its accounts; every `budget` 0, every `original`, `variationBp` and `favourable` `null`. A year with no periods (the next one, or one not opened) answers the same actual at zero |
| 2 | Web | Says "Sin presupuesto aprobado para {año}" above the actual, with a link to "Presupuestos" |

**A2: One account** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Opening an account's months (step 5), or the account card's link, sends `accountId` |
| 2 | System | `sections` holds only that account's section with its one row (its line in either version, or a budget of 0 when neither carries it), no "Sin presupuesto" row; the section's figures are that row's, and `result` is `null` (only the whole report adds up to the income statement) |

**A3: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv`, answers `presupuesto-y-ejecucion-<año>-<desde>-<hasta>.csv` (`<desde>`, `<hasta>` the months as two digits) in the common format: the header (Sección, Código, Cuenta, Mes, Original, Presupuesto, Real, Variación, Var. %), one line per row and month in the screen's order ("Sin presupuesto" with an empty code), then each section's total per month ("Total {sección}") and the result per month ("Resultado"); the percentage as a decimal with two places, empty when `null`; "Original" empty when `null`; no "PRELIMINAR" line. With `accountId`, that account's lines only. Writes `report.export` with the year and the months. At most a few hundred accounts by twelve months, so no size cap |

**A4: Print** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Prints the company, "Presupuesto y ejecución {año}", the months, "PRELIMINAR", the version's number, and the table as shown; no request beyond the read |

#### API Endpoint

`GET /api/v1/reports/budget-execution`: synchronous, read-only, not a list and not paginated (a fixed order: the sections of BR-FIN-004, the accounts by code, "Sin presupuesto" last). No `If-Match`, no `Idempotency-Key`. CSV through `Accept: text/csv` (A3).

- **Parameters:** `year` (optional, integer, default the current fiscal year, from 2026 to the next one), `fromMonth` (optional, 1..12, default 1), `toMonth` (optional, 1..12, default the current month for the current year and 12 for any other), `accountId` (optional, UUID). **Filter whitelist:** those four. No sort.
- **Answer:** `year`, `fromMonth`, `toMonth`, `preliminary`, `version` (`{ id, number, approvedAt }` or `null`), `original` (`{ id, number }`, `null` when it is the version in force or there is none), `sections`, `result`.
  - A **figure:** `{ original, budget, actual, variation, variationBp, favourable }`, amounts in cents (signed integers), `original`, `variationBp` and `favourable` nullable. A **month:** a figure with `month` (`YYYY-MM`).
  - `sections`: `[{ key, rows, months, range }]`, `key` one of `NET_SALES`, `COST_OF_SALES`, `OPERATING_EXPENSES`, `OTHER_INCOME`, `FINANCIAL_ITEMS`; `rows`: `[{ account: { id, code, name, status, creditSide } | null, months, range }]` (`creditSide` the account's own direction, as UC-REP-011's lines carry it: the row's figures are in it); `months` the range's months in calendar order; `range` the figure over the whole range.
  - `result`: `{ months, range }`, `null` with `accountId` (A2).
- **Counts:** none. The actual is sums of the stored balances (C-001) of at most twelve months, the budget the lines of two versions ("Entities", "Slice 18d").

**Sample Response** `200`, shortened

```json
{ "year": 2026, "fromMonth": 1, "toMonth": 2, "preliminary": true,
  "version": { "id": "0193b1…", "number": 2, "approvedAt": "2026-03-02T16:00:00Z" },
  "original": { "id": "0193a7…", "number": 1 },
  "sections": [
    { "key": "NET_SALES",
      "rows": [
        { "account": { "id": "0193…", "code": "411010101", "name": "Ventas de servicios", "status": "ACTIVE", "creditSide": true },
          "months": [ { "month": "2026-01", "original": 1000000, "budget": 1100000, "actual": 1210000, "variation": 110000, "variationBp": 1000, "favourable": true },
                      { "month": "2026-02", "original": 1000000, "budget": 1100000, "actual": 990000, "variation": -110000, "variationBp": -1000, "favourable": false } ],
          "range": { "original": 2000000, "budget": 2200000, "actual": 2200000, "variation": 0, "variationBp": 0, "favourable": true } },
        { "account": null,
          "months": [ { "month": "2026-01", "original": 0, "budget": 0, "actual": 5000, "variation": 5000, "variationBp": null, "favourable": null }, … ],
          "range": { "original": 0, "budget": 0, "actual": 5000, "variation": 5000, "variationBp": null, "favourable": null } } ],
      "months": [ … ], "range": { "original": 2000000, "budget": 2200000, "actual": 2205000, "variation": 5000, "variationBp": 23, "favourable": true } } ],
  "result": { "months": [ … ], "range": { "original": 400000, "budget": 450000, "actual": 380000, "variation": -70000, "variationBp": -1556, "favourable": false } } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The api tests live in `reporting` (`rep.BudgetExecutionApiTest`). They post manual entries on the result accounts through the ledger's API, and write the budget's versions as the owner past their guards' valid path, as `BudgetFixture` does (the budget's own endpoints are 18c's tests).

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-016-01 | The report on screen | The current year's budget in force a modification of its original (the e2e stack seeds no budget: the spec makes and approves it, `approvedModification`); signed in as `FIN_GER`, then as the treasurer | Open "Presupuesto y ejecución"; open a row's months; print; download the CSV | The sections with their accounts, "Original" beside "Presupuesto", the variations in their tones, "Sin presupuesto" in italics, the result | The year and the months in the URL; the tag "Preliminar"; the print shows the company, the year and "PRELIMINAR"; the CSV downloads | e2e |
| TC-REP-016-02 | Agreement with the income statement | 2026: entries in January, February and April on an account of each of the seven sections of UC-FIN-004 (a sale, a sales discount under 4110105, a cost of sales, an operating expense, other income of family 42, a financial expense under 6130101, a financial income under 6130102), and a second operating expense on an account with no budget line; an expense entry voided; a version in force with lines on the seven first accounts; an entry of 2025 | `year=2026&fromMonth=1&toMonth=4`; then UC-FIN-004 for January to April and for each month alone | `200` | For every month and for the range: `NET_SALES`' actual equals UC-FIN-004's `NET_SALES`, `COST_OF_SALES`, `OPERATING_EXPENSES` and `OTHER_INCOME` theirs, `FINANCIAL_ITEMS` its `FINANCIAL_INCOME` − `FINANCIAL_EXPENSES`, the result its `result`, to the cent; the discount's row positive and subtracted in `NET_SALES`; the financial income's row credit less debit; each row's `account.creditSide` (sales and financial income `true`, the discount and the financial expense `false`); the voided entry and its reversal net to zero; 2025's entry in no figure | api |
| TC-REP-016-03 | The rows, the original and a modification | Version 1 approved with lines A and B; version 2 approved replacing it, with A changed, B removed and C added; actual on A, B, C and D (no line in either) | `GET` for the year | `200` | `version` 2 and `original` 1; rows A, B, C by code then "Sin presupuesto" holding D's actual; B's `budget` 0 and its `original` version 1's; A's `original` and `budget` differ month by month; in another company with version 1 alone in force, `original` `null` and every figure's `original` `null` | api |
| TC-REP-016-04 | Variation, basis points and favourable | A sales line of 1 000.00 a month and actual 1 100.00; a cost line of 500.00 and actual 550.00; an expense line with a month at 0 and actual 10.00 in it; a discount line of 100.00 and actual 80.00 | `GET` | `200` | Sales: variation 100.00, `variationBp` 1000, favourable; cost: 50.00, 1000, not favourable; the month at 0: `variationBp` `null`, `favourable` false; discount: −20.00, −2000, favourable (a contra account is a cost); a variation of 2 over a budget of 3 rounds to 6667 (half away from zero) | api |
| TC-REP-016-05 | No approved version | 2026 with a draft only, and actual in January; then 2027 (no periods) | `year=2026`; `year=2027` | `200` | `version` and `original` `null`; each section only its "Sin presupuesto" row with the actual; every `budget` 0, every `variationBp` and `favourable` `null`; 2027 all at zero, January to December | api |
| TC-REP-016-06 | One account | As TC-REP-016-03 | `accountId` of A; of D; of a group account; of an asset account; of another company's account | A: its section alone with its row, no "Sin presupuesto", `result` `null`; D: its row with `budget` 0; the other three `400 QUERY_PARAM_INVALID` with `params.param` `accountId` | Another company's figures never appear | api |
| TC-REP-016-07 | Parameters | The clock in November 2026 | No parameter; `year=2025`; `year=2028`; `year=x`; `fromMonth=0`; `toMonth=13`; `fromMonth=5&toMonth=4`; `accountId=x`; `sort=code` | No parameter: 2026, January to November; then `400 QUERY_PARAM_INVALID` eight times | `params.param` names each (`fromMonth` for the reversed range) | api |
| TC-REP-016-08 | Permission and session (BR-APR-005, BR-REP-008) | Users with each seeded profile; users with `budget.read` alone and `report.read` alone | `GET` as each; with no session | `200` for `ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR`; `403 AUTH_FORBIDDEN` with `params.permission` `budget.read` for `TESORERIA`, `VENTAS_AUX`, `CAJERO`, `COMPRAS_AUX`, `COMPRAS_REV`, `LOG_GER`, `report.read` alone and no permission, with `report.read` for `budget.read` alone; `401` with no session | The same refusals for the CSV | api |
| TC-REP-016-09 | CSV | As TC-REP-016-03, January to February | `Accept: text/csv`; then with `accountId` | One line per row and month, the sections' totals and the result per month | Byte order mark; amounts and the percentage as decimal text, "Original" empty when `null`; one `report.export` with the year and the months; with `accountId` that account's lines only | api |
| TC-REP-016-10 | Tenant isolation | Versions, lines and entries in tenants A and B | `GET` as a reader of B | `200` | B's version, rows and actual only; A's accounts appear in no row | api |

---

### UC-REP-023: Discard a budget draft

**Goal:** A draft no longer wanted is let go, so the year is free for another version.

**Description:** Ends a draft as `DESCARTADA`. Its creator may discard it, and so may a holder of `budget.approve`, so an absent creator's draft does not block the year (`budget_version_open_uq`; BR-REP-016). A discard decides nothing: it never approves, rejects or replaces anything, and the draft is kept, never deleted (BR-REP-015). A draft of any year may be discarded, a past year's included (its only way out). A version in approval is rejected first (UC-REP-024).

| Field | Value |
|---|---|
| Primary Actor | Budget preparer (the draft's creator), or budget approver |
| Trigger | "Descartar" on a draft's page, confirms |

**Preconditions:** The version is `BORRADOR`; the caller is its creator with `budget.prepare`, or holds `budget.approve`.

**Postconditions (Success):** Status `DESCARTADA`, `discarded_by`, `discarded_at`; `version` one higher; an `audit_event` `budget_version.discard` with the year and the number.

**Rules:** BR-REP-015, BR-REP-016, BR-APR-005

**Prototype:** none (parity table "Presupuestos (slice 18c)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Descartar"; the confirmation says the draft is kept as discarded and frees the year; confirms |
| 2 | Web | Sends `POST /api/v1/budget-versions/{id}/discard` with `If-Match` |
| 3 | System | Locks the version where the id and the version match; checks it is `BORRADOR`, and that the caller is its creator holding `budget.prepare` or holds `budget.approve` |
| 4 | System | In one transaction: sets `DESCARTADA`, `discarded_by`, `discarded_at`; inserts the `audit_event` |
| 5 | System | Answers `200` with the version and its new `ETag` |
| 6 | Web | Returns to the year's page: "Se descartó el borrador." |

#### Error Flows

**E1: Neither its creator nor an approver** (at Step 3) `REP_BUDGET_NOT_DRAFT_CREATOR` (BR-REP-016): a holder of `budget.prepare` who did not create the draft and does not hold `budget.approve`: `403`; nothing changes. Holding neither code: `403 AUTH_FORBIDDEN` with `params.permission` = `budget.prepare` (BR-APR-005). The endpoint is `@AuthenticatedOnly` and the service checks the two codes, the exception `PERMISSIONS.md` "Naming" allows when the permission depends on who acts.

**E2: Not a draft** (at Step 3) `REP_BUDGET_STATUS_INVALID` (BR-REP-015): `409` with `params.status`.

**E3: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`; `428`; `404`.

#### Alternative Flows

**A1: The database checks who discards** (at Step 4) [api]: `budget_version_guard` lets `DESCARTADA` follow only `BORRADOR`, with `discarded_by` the creator or a user holding `budget.approve` (TC-REP-013-07).

#### API Endpoint

`POST /api/v1/budget-versions/{id}/discard`: synchronous, no body. **`If-Match` required**; no `Idempotency-Key` (guarded by the version). `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_NOT_DRAFT_CREATOR` (403), `REP_BUDGET_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-023-01 | The discard | Drafts of U, one of them of a past year (fixture) | Discard as U; as V with `budget.prepare` only; as W with `budget.approve`; the past year's as U | `200 DESCARTADA`, and a new draft of the year may then be created; `403 REP_BUDGET_NOT_DRAFT_CREATOR`; `200`; `200` | `audit_event` `budget_version.discard`; `discarded_by` | api |
| TC-REP-023-02 | Refusals | A version in approval; an approved one | Discard each; a user with neither code; a stale `If-Match`; none; another company's id | `409 REP_BUDGET_STATUS_INVALID` ×2; `403 AUTH_FORBIDDEN`; `412`; `428`; `404` | | api |

---

### UC-REP-024: Reject a budget version

**Goal:** A person other than the preparer sends the year's figures back with a reason, for their creator to correct.

**Description:** One step after the submission (ADR-0017, amendment 7), the alternative to UC-REP-015. Closes the round `REJECTED` with its reason and returns the version to `BORRADOR`; its creator corrects it (UC-REP-013) and submits it again in a new round (UC-REP-014), or discards it (UC-REP-023). The submitter never rejects (BR-APR-002). No year check: a rejection only returns a version to its creator, so a past year's version in approval can be rejected and then discarded.

| Field | Value |
|---|---|
| Primary Actor | Budget approver |
| Trigger | "Rechazar" on a version in approval, types the reason, confirms |

**Preconditions:** Permission `budget.approve`; the version is `EN_APROBACION`; the caller did not submit its round.

**Postconditions (Success):** The round `REJECTED` with the `REJECT` step by the caller and its reason; the version `BORRADOR`; `version` one higher; an `audit_event` `budget_version.reject` with the reason.

**Rules:** BR-REP-015, BR-REP-016, BR-APR-001, BR-APR-002, BR-APR-005

**Prototype:** none (parity table "Presupuestos (slice 18c)").

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar", types the reason, confirms |
| 2 | Web | Sends `POST /api/v1/budget-versions/{id}/reject` with `If-Match` and `{ reason }` |
| 3 | System | Validates the reason; locks the version `FOR NO KEY UPDATE` where the id and the version match, then its round; checks it is `EN_APROBACION` |
| 4 | System | In one transaction: `Approvals.reject` with the reason (the engine refuses the submitter, BR-APR-002); sets `BORRADOR`; inserts the `audit_event` |
| 5 | System | Answers `200` with the version and its new `ETag` |
| 6 | Web | Shows the rejected round with its reason; the draft is editable again by its creator |

#### Error Flows

**E1: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002, BR-REP-016): the caller submitted the round: `422` with `params.step` `REJECT` and `params.role` `SUBMITTER`. Without `budget.approve`: `403 AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not in approval** (at Step 3) `REP_BUDGET_STATUS_INVALID` (BR-REP-015): `409` with `params.status`.

**E3: No reason** (at Step 3) [api] `VALIDATION_FAILED` (BR-REP-016): no `reason`, or under 5 or over 500 characters: `400` with `fieldErrors` `reason` `REQUIRED`, `TOO_SHORT` or `TOO_LONG`.

**E4: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`; `428`; `404`.

#### Alternative Flows

**A1: The database ties the status to the round** [api]: `budget_version_guard` lets `BORRADOR` follow `EN_APROBACION` only with the version's round `REJECTED` (TC-REP-015-06).

#### API Endpoint

`POST /api/v1/budget-versions/{id}/reject`: synchronous, body `{ "reason": "Revisar los gastos de personal" }`. **`If-Match` required**; no `Idempotency-Key` (guarded by the version). `200` with the version and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `APR_SEGREGATION_OF_DUTIES` (422), `REP_BUDGET_STATUS_INVALID` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-024-01 | Reject and resubmit | A version in approval submitted by U | Reject as A without a reason; with one; U changes a line and resubmits | `400 VALIDATION_FAILED`; `200 BORRADOR`, round `REJECTED` with the reason; a new round `OPEN` | `audit_event` `budget_version.reject` | api |
| TC-REP-024-02 | Refusals | A version submitted by U (also `budget.approve`); a draft | Reject as U; the draft; a user without `budget.approve`; a stale `If-Match`; another company's id | `422 APR_SEGREGATION_OF_DUTIES` `SUBMITTER`; `409`; `403`; `412`; `404` | | api |
### UC-REP-008: Panel de control

**Goal:** The finance manager sees, for a year or one of its months, the company's sales and what backs them (receivables, stock, cash), the activity of each business line, the months one by one, and four counts of the operation.

**Description:** The board "Panel de control" (`/tableros/panel-de-control`), the second tab of the boards' frame (ADR-0024). The page needs `report.read`; inside it each part is cut by the code that shows its data elsewhere (BR-REP-008), `null` otherwise. Over the board's range (BR-REP-024: a year from 2026, the current one by default, and optionally one month; cut at today):

| Part (`field`) | Shown to | Computed as | Date |
|---|---|---|---|
| Ventas netas (`netSales`) | `report.read` | `NET_SALES` of BR-FIN-004 over the range (BR-REP-006); its sub-line "{n} facturas emitidas" is `control.invoices` | the range |
| Cuentas por cobrar a clientes (`receivables`) | `sale.read` | What customers owe on their live credit sales less their receipts: C-005 at today, UC-SAL-006's total before (BR-SAL-021), through `sales.api.ReceivablesTotal` (F-2 a) | the range's end |
| Inventario valorizado (`inventory`) | `stock.read` and `stock_cost.read` (and `report.read` before today, which the page requires anyway) | The stock's value: C-003 at today, UC-INV-007's book total before (F-2 a) | the range's end |
| Caja y bancos (`cashAndBanks`) | `bank.read` and `report.read` | Every posting account under group 111, active or not, debit less credit; `accounts` is how many such accounts the chart has (F-1 b, provisional, the accountant's 11a-2-A(4); decision 1 of the 18b list: the boards and 18e read the same set) | the range's end |
| Actividad por línea de negocio (`byLine`) | `report.read` | UC-REP-018's table cut to five columns (below) | the range |
| Evolución de la operación (`months`) | `report.read` | Each month of the range (January to the range's end, or the month chosen): `netSales`, `grossProfit`, `operatingResult`, UC-REP-007's months (BR-REP-011), the last one cut at the range's end | the range |
| Control operativo (`control`) | each count by its own code (BR-REP-012): `entries` `journal.read`, `invoices` `sale.read`, `stockAlerts` `stock.read`, `criticalEvents` `audit.read` | The journal entries dated in the range (every type and status); the sales `EMITIDA` dated in the range; at today, the active products of kind `PRODUCTO` with a minimum above 0 and a stock record whose quantity summed over every branch is at or below it; the audit events `CRITICAL` whose Guatemala day falls in the range (read through `audit.api.AuditCounts`) | the range; the stock alerts at today |

**The by-line table** (`byLine`, shared by UC-REP-003, UC-REP-005, UC-REP-008 and UC-REP-009): one row per business line of UC-REP-018's columns (active, or inactive with lines in the range, by code) and "Sin línea asignada" last, each with `netSales`, `costOfSales`, `operatingExpenses`, `operatingResult` and `operatingMarginBp` (BR-REP-023 rows 4, 8, 10, 11 and 12), and `total`, the same five over the company (UC-FIN-004's sections to the cent). It is the matrix's own service, so the two never differ. It is `null` without `report.read`.

`preliminary` is `true` while BR-FIN-004 and BR-REP-006 are Draft.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens "Panel de control" (the boards' tab, the rail's "Tableros"), changes the year or the month, or prints |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-012, BR-REP-024, BR-REP-006, BR-REP-008, BR-REP-023, BR-INV-004, BR-FIN-004, BR-FIN-007, BR-APR-005

**Prototype:** V231 `panel` L28932-28937 in `tableros-astra` L28790-28993. Deliberate differences: the parity table "V231's five boards".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Panel de control" |
| 2 | Web | Sends `GET /api/v1/reports/panel?year=2026` (and `&month=` with a month chosen) |
| 3 | System | Validates the parameters (BR-REP-024). In one read-only transaction (one snapshot), reads the ledger's balances of the range and at its end (`FinData.balancesBetween`), cuts them with the income statement's code, and for each part the session may read computes it as the table says; a part it may not read is not computed |
| 4 | System | Answers `200` |
| 5 | Web | Shows the tiles "Ventas netas" ("{n} facturas emitidas" under it for `sale.read`), "Cuentas por cobrar a clientes", "Inventario valorizado" and "Caja y bancos", then "Actividad por línea de negocio" (Línea de negocio, Ventas netas, Costo de ventas, Gastos operativos, Resultado operativo, Margen; "Total" as the footer; each line's name opens the matrix filtered to it), "Evolución de la operación" (Período, Ventas netas, Utilidad bruta, Resultado operativo; a row per month, "Total" when there is more than one) and "Control operativo" (Partidas del período, Facturas emitidas en el período, Alertas de existencias actuales, Eventos críticos en el período; each only when it came back, the stock alerts linking the stock list and the critical events the audit log filtered by severity) |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md` ("Common to every report": `AUTH_FORBIDDEN` with `report.read`, BR-APR-005):

**E1: Invalid period** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-REP-024)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` `year` when it is not an integer, is before 2026 or after the current year; `month` when it is not an integer from 1 to 12 or its month starts after today; the parameter's name for an unknown one |

#### Alternative Flows

**A1: A year not opened** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year has no periods: the results, the months and the by-line table at zero, every margin `null`; the balances carry the earlier years (as UC-REP-003 A2); the counts count what exists (none, but a stock alert at today) |

**A2: Print** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Imprimir / PDF" in the boards' frame |
| 2 | Web | Prints landscape (V231 L28645-28653): the heading (the company, its NIT, "Panel de control", the period, "PRELIMINAR"), the tiles and the three sections; the filters and the links are not on paper |

#### API Endpoint

`GET /api/v1/reports/panel`: synchronous, read-only, not a list.

- **Parameters:** `year` (optional, integer, default the current year), `month` (optional, 1 to 12). **Filter whitelist:** those two. No sort. No `If-Match`, no `Idempotency-Key`.
- **Answer:** `year`, `month` (or `null`), `from`, `to` (the range, `to` cut at today), `preliminary`, `netSales`, `receivables` `{ amount, source }`, `inventory` `{ amount }`, `cashAndBanks` `{ amount, accounts }`, `byLine` `{ rows: [{ line: { id, code, name, active } | null, netSales, costOfSales, operatingExpenses, operatingResult, operatingMarginBp }], total: { netSales, costOfSales, operatingExpenses, operatingResult, operatingMarginBp } }`, `months` `[{ month, from, to, netSales, grossProfit, operatingResult }]` and `control` `{ entries, invoices, stockAlerts, criticalEvents }`; every part the session may not read `null` (BR-REP-008). Amounts in cents; margins in basis points or `null` (no level, BR-REP-007).
- **Counts:** the four counts of `control` are `COUNT`s read when the board opens (`db/CLAUDE.md`, "Counters", rule 2: each is behind its own code, and the entries' and invoices' over an arbitrary range): the entries through `journal_entry_register_idx` over the range's dates, the sales through `sale_date_idx`, the low products over `stock_balance` joined to `product` (a few thousand pairs), the critical events through `audit_event_tenant_notable_idx` (a partial index on the rare severities). Measured at build ("Entities", "Slice 18b").

**Sample Response** `200`, for `FIN_GER` (no `audit.read`), shortened

```json
{ "year": 2026, "month": null, "from": "2026-01-01", "to": "2026-12-08", "preliminary": true,
  "netSales": 5000000, "receivables": { "amount": 450000, "source": "STORED" }, "inventory": { "amount": 900000 },
  "cashAndBanks": { "amount": 1250000, "accounts": 14 },
  "byLine": { "rows": [ { "line": { "id": "0193a5c2-…", "code": "01", "name": "Transporte", "active": true },
                          "netSales": 3000000, "costOfSales": 1800000, "operatingExpenses": 600000, "operatingResult": 600000,
                          "operatingMarginBp": 2000 } ],
              "total": { "netSales": 5000000, "costOfSales": 3200000, "operatingExpenses": 1100000, "operatingResult": 700000,
                         "operatingMarginBp": 1400 } },
  "months": [ { "month": "2026-01", "from": "2026-01-01", "to": "2026-01-31", "netSales": 400000, "grossProfit": 150000,
                "operatingResult": 60000 } ],
  "control": { "entries": 312, "invoices": 140, "stockAlerts": 3, "criticalEvents": null } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

The api tests live in `reporting`. They post through the modules' APIs and compare with the reports these figures repeat.

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-008-01 | "Panel de control" on screen | The demo company with sales this year; signed in as `ADMIN` | Open the board from the rail; choose a month; print | The four tiles, "Actividad por línea de negocio" with "Corporativo" and "Total", "Evolución de la operación", "Control operativo" with its four counts; then the month's figures | The period in the URL; a line's name opens the matrix filtered to it; the print stub runs | e2e |
| TC-REP-008-02 | The figures equal their sources | This year: sales and costs on two business lines and one with none, an expense, a sale voided, a credit sale; stock at two branches; the clock mid-month | No month; then last month | `200` | `netSales` and `months` equal UC-FIN-004's and UC-REP-007's for the range; `byLine.total` equals UC-FIN-004's `NET_SALES`, `COST_OF_SALES`, `OPERATING_EXPENSES` and `OPERATING_RESULT`; `receivables` and `inventory` equal UC-REP-003's sources at the range's end; with a month, `months` holds that month only | api |
| TC-REP-008-03 | Cash is all of group 111 (F-1 b) | A movement on a petty-cash account (1110102), on a bank account's ledger account, on two accounts under 11102 that no bank account names, and on the cash account; one of them after the month chosen | `GET` | `200` | `cashAndBanks.amount` is the balance of every account under 111 at the range's end; `accounts` the chart's posting accounts under 111 | api |
| TC-REP-008-04 | The four counts (BR-REP-012) | In the range: three entries (one voided, so its reversal too) and one dated the month before; two sales `EMITIDA` and one `ANULADA`; a product at two branches whose total is at its minimum while one branch alone is below; a product with a minimum and no stock record; an inactive product under its minimum; one `CRITICAL` audit event in the range and one the day before the range in Guatemala but the same day in UTC | `GET` with the month | `200` | `entries` 4, `invoices` 2, `stockAlerts` 1 (the product with no record and the inactive one not counted), `criticalEvents` 1 | api |
| TC-REP-008-05 | Each count by its code (BR-REP-008) | A profile with `report.read` only; then with each of `journal.read`, `sale.read`, `stock.read`, `audit.read` | `GET` as each | `200` | With `report.read` alone every count, `receivables`, `inventory` and `cashAndBanks` are `null`, never 0; each code adds its own count only | api |
| TC-REP-008-06 | Invalid parameters | the clock on 2026-12-08 | `year=2025`; `year=2027`; `month=13`; `month=0`; `month=x`; `sort=year` | `400 QUERY_PARAM_INVALID` naming `year`, `year`, `month`, `month`, `month`, `sort` | No parameter gives the current year to today | api |
| TC-REP-008-07 | Permission and tenant isolation | Figures in tenants A and B; a user without `report.read` | `GET` as a reader of B; as the user | B's figures only; `403 AUTH_FORBIDDEN` with `params.permission` `report.read` | A's lines, sales, stock and events change nothing | api |
| TC-REP-008-08 | A profile lacking a count's code on screen | A user whose profile holds `report.read` but not `audit.read` | Open "Panel de control" | "Control operativo" without "Eventos críticos en el período" | No "0" shown in its place | e2e |

---

### UC-REP-009: Gerencia

**Goal:** The manager reads the company's liquidity, its margins and its financial position for a year or a month, each figure with its level and what that level means.

**Description:** The board "Gerencia" (`/tableros/gerencia`). The page needs `report.read`; cash, receivables and payables are also cut by their own codes (BR-REP-008). Over the board's range (BR-REP-024):

- **The tiles:** "Liquidez corriente" and "Prueba ácida" (`liquidity.currentRatio`, `.quickRatio`, with `currentAssets`, `inventories`, `currentLiabilities`: UC-REP-003's former liquidity, BR-REP-006, at the range's end), "Caja y bancos" (`cashAndBanks`, as UC-REP-008, `bank.read` and `report.read`) and "Resultado antes de impuestos" (`results.result`).
- **"Rentabilidad por línea de negocio":** `byLine`, as UC-REP-008.
- **"Situación financiera al corte"** (`position`): Activo (`assets`, UC-FIN-005's `totalAssets`), Pasivo (`liabilities`, its current and non-current liabilities), Patrimonio y resultados acumulados (`equity`, its equity groups plus the year's and the earlier years' results, so `assets` = `liabilities` + `equity` when the books balance), all at the range's end, `report.read` (BR-REP-013); then Cuentas por cobrar a clientes (`receivables`, `sale.read`) and Cuentas por pagar a proveedores (`payables`, `supplier_invoice.read`, before today also `payment.read`), as UC-REP-003's.
- **"Resultados del período"** (`results`): Ventas netas, Utilidad bruta, Margen bruto (with its level), Resultado operativo, Margen operativo (no level, BR-REP-007), Resultado antes de impuestos and Margen neto (with its level).
- **Each figure with a level** (the two ratios and the gross and net margins) shows its interpretation (BR-REP-013): a fixed text per figure and level in the web's translations (`reporting.management.reading.<figure>.<level>`), the level from the server. A figure with no level shows none.
- The links "Estado de resultados" (UC-FIN-004 for the range) and "Balance general" (UC-FIN-005 at the range's end's month), not printed.

`todayOnly` is `true` when the range ends before today and the payables (without `payment.read`) are `null` there although the session reads them at today, as UC-REP-003.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens "Gerencia", changes the year or the month, or prints |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-REP-013, BR-REP-024, BR-REP-006, BR-REP-007, BR-REP-008, BR-REP-023, BR-FIN-004, BR-FIN-005, BR-FIN-007, BR-SAL-021, BR-PAY-007, BR-APR-005

**Prototype:** V231 `manager` L28926-28931; V136 `VISTAS.gerencia` L5585-5620 (the interpretation column). Deliberate differences: the parity table "V231's five boards".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Gerencia" |
| 2 | Web | Sends `GET /api/v1/reports/management?year=2026` (and `&month=`) |
| 3 | System | Validates the parameters (BR-REP-024). In one read-only transaction, reads the ledger's balances of the range and at its end once, cuts them with the income statement's and the balance sheet's own code (`StatementService.income`, `StatementService.sheet`), computes the ratios and margins with their levels (BR-REP-006, BR-REP-007), and each part the session may read |
| 4 | System | Answers `200` |
| 5 | Web | Shows the four tiles (each ratio "1.20" with its level as a status tag and its interpretation under it), "Rentabilidad por línea de negocio", "Situación financiera al corte", "Resultados del período" (each level's interpretation beside its figure) and the two links |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md`:

**E1: Invalid period** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-REP-024): as UC-REP-008 E1.

#### Alternative Flows

**A1: A year not opened** (at Step 3): as UC-REP-008 A1; the ratios carry the earlier years' balances, `null` for a company with none.

**A2: An earlier range** (at Step 5): a past year or month; the receivables and payables then come from their agings at the range's end ("Antigüedad al {fecha}"), and with `todayOnly` the page says "Algunas cifras solo se muestran a la fecha de hoy." as UC-REP-003.

**A3: Print** (at Step 5): "Imprimir / PDF", landscape, as UC-REP-008 A2; the interpretations print, the links do not.

#### API Endpoint

`GET /api/v1/reports/management`: synchronous, read-only, not a list.

- **Parameters:** `year`, `month`, as UC-REP-008.
- **Answer:** `year`, `month`, `from`, `to`, `preliminary`, `todayOnly`, `liquidity` `{ currentAssets, inventories, currentLiabilities, currentRatio, quickRatio }`, `cashAndBanks`, `results` `{ netSales, costOfSales, grossProfit, operatingExpenses, operatingResult, result, grossMarginBp, operatingMarginBp, netMarginBp }` (each margin a figure `{ value, level }`, the operating margin's `level` always `null`), `byLine`, `position` `{ assets, liabilities, equity }`, `receivables`, `payables`. A part the session may not read is `null`.
- **Counts:** none. Stored balances (C-001) and at most two months of lines, the subledgers' totals through their owners.

**Sample Response** `200`, shortened

```json
{ "year": 2026, "month": 11, "from": "2026-11-01", "to": "2026-11-30", "preliminary": true, "todayOnly": false,
  "liquidity": { "currentAssets": 2600000, "inventories": 900000, "currentLiabilities": 2000000,
                 "currentRatio": { "value": 13000, "level": "GOOD" }, "quickRatio": { "value": 8500, "level": "GOOD" } },
  "cashAndBanks": { "amount": 1250000, "accounts": 14 },
  "results": { "netSales": 500000, "costOfSales": 320000, "grossProfit": 180000, "operatingExpenses": 110000,
               "operatingResult": 70000, "result": 68000, "grossMarginBp": { "value": 3600, "level": "GOOD" },
               "operatingMarginBp": { "value": 1400, "level": null }, "netMarginBp": { "value": 1360, "level": "GOOD" } },
  "byLine": { "rows": [], "total": { "netSales": 500000, "costOfSales": 320000, "operatingExpenses": 110000,
              "operatingResult": 70000, "operatingMarginBp": 1400 } },
  "position": { "assets": 6100000, "liabilities": 2400000, "equity": 3700000 },
  "receivables": { "amount": 450000, "source": "AGING" }, "payables": { "amount": 300000, "source": "AGING" } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-009-01 | "Gerencia" on screen | The demo company; signed in as `FIN_GER` | Open the board; choose last month | The four tiles with their levels and interpretations, the three sections, the links | The margin without a level shows no interpretation; "Estado de resultados" opens UC-FIN-004 | e2e |
| TC-REP-009-02 | The position equals the balance sheet | Balances on assets, liabilities and equity last year and this year; a result last year and this year | The month that just closed | `200` | `assets` equals UC-FIN-005's `totalAssets` at that month; `liabilities` + `equity` its `totalLiabilitiesAndEquity`; `equity` includes both years' results | api |
| TC-REP-009-03 | The results and their levels | Sales, costs, expenses, a financial expense and other income in the range | `GET` | `200` | `results` equal UC-FIN-004's `NET_SALES`, `GROSS_PROFIT`, `OPERATING_RESULT` and `RESULT_BEFORE_TAX`; the margins the integer formulas; `operatingMarginBp.level` `null` while its value is not; the ratios as UC-REP-003's former liquidity | api |
| TC-REP-009-04 | Who reads each part | `FIN_GER`; a profile with `report.read` only; one with `report.read` and `supplier_invoice.read` without `payment.read` | The current year; then last month | `200` | `FIN_GER`: every part. `report.read` only: `cashAndBanks`, `receivables`, `payables` `null`, never 0. Without `payment.read`: `payables` at today, `null` for last month with `todayOnly` true | api |
| TC-REP-009-05 | Permission, parameters and tenant isolation | Tenants A and B; a user without `report.read` | `GET` as a reader of B; `month=13`; as the user | B's figures only; `400 QUERY_PARAM_INVALID`; `403 AUTH_FORBIDDEN` | | api |
| TC-REP-009-06 | The payables count the suppliers from abroad (slice T-SUP) | A local supplier's posted invoice; an `EXTERIOR` supplier with a stored balance (its invoice cannot be recorded yet, `PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE`, so the fixture writes the balance row its trigger would) | `GET` at today, as a holder of `report.read` and `supplier_invoice.read` | `200` | `payables.amount` is both balances, `source` `STORED`, whatever the account (`SUPPLIERS` or `SUPPLIERS_FOREIGN`) the invoices credit (F-2 a); UC-REP-003's `payables` the same | api |

---

### UC-REP-018: Business-line matrix ("Rentabilidad por línea de negocio")

**Goal:** The finance manager sees, for a year or a month, each business line's sales, costs, expenses and operating result side by side, with the accounts behind them when asked, and which lines contribute to the result.

**Description:** The board "Rentabilidad por línea de negocio" (`/tableros/lineas-de-negocio`), the last tab of the frame and the rail's entry `business-line-profitability` (it takes the slot of customer profitability, dropped by the user, R-16 b); "Resultado por línea de negocio" in "Reportería" opens it too. Over the board's range (BR-REP-024), the journal lines on families 4, 5 and 6 are summed by business line and account in SQL and cut into BR-REP-023's 13 rows.

- **Columns:** each business line that is active, or inactive with lines in the range, by code then id; then "Sin línea asignada" (`line: null`, always present); then `total`.
- **Rows** (each column, `MatrixColumn`): `goodsSales`, `servicesSales`, `returnsAndDiscounts`, `netSales`, `productCost`, `serviceCost`, `otherCosts`, `costOfSales`, `grossProfit`, `operatingExpenses`, `operatingResult`, `operatingMarginBp`, `salesShareBp` (BR-REP-023). The `total` equals UC-FIN-004's sections for the range to the cent.
- **With `accounts=true`:** `accounts` lists every account with movement in the range, by code, with its BR-REP-023 row (`GOODS_SALES`, `SERVICES_SALES`, `RETURNS_AND_DISCOUNTS`, `PRODUCT_COST`, `SERVICE_COST`, `OTHER_COSTS`, `OPERATING_EXPENSES`; the financial accounts, below the operating result, are not listed), its amount per column in the row's sign, and its total. Without it, `accounts` is `null`.
- **The web:** the tiles Ventas netas, Costo de ventas, Resultado operativo, Margen operativo (the chosen line's, or the company's); the filter "Línea de negocio" ("Todas las líneas", or one line: its column alone, `?linea=`, a filter of the screen over the same answer); "Ver cuentas contables" / "Ocultar cuentas" (`?cuentas=1`, which asks `accounts=true`); the bars "Aporte al resultado operativo" (`bba-bar-chart` `diverging`, each line's operating result; only with "Todas las líneas"); CSV and print.

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens "Rentabilidad por línea de negocio" (the boards' tab, the rail, or a line's name on another board), changes the year, the month, the line or the accounts, downloads the CSV or prints |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-REP-023, BR-REP-024, BR-FIN-004, BR-FIN-001, BR-FIN-007, BR-DIM-002, BR-APR-005

**Prototype:** V231 `matrix` L28869-28891, `columns` L28835-28840, `contributions` L28859, `finance()` L20785-20797. Deliberate differences: the parity table "V231's five boards".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the board |
| 2 | Web | Sends `GET /api/v1/reports/business-line-matrix?year=2026` (with `&month=` and `&accounts=true` as chosen) |
| 3 | System | Validates the parameters. In one read-only transaction, reads the lines of the range on families 4 to 6 by business line and account (UC-REP-002's statement grouped by business line, `entry_date` between the range's days), the business lines, and maps each account to its row by code |
| 4 | System | Answers `200` |
| 5 | Web | Shows the tiles, the matrix (Concepto, a column per line with its code and name, "Sin línea asignada", "Total"; the sums' rows stressed), the accounts when asked ("Cuentas con movimiento", or "Sin movimientos en el período."), and the bars |

#### Error Flows

Beyond the common error flows of `UseCase-FIN.md`:

**E1: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-REP-024): as UC-REP-008 E1, and `params.param` `accounts` when it is neither `true` nor `false`.

#### Alternative Flows

**A1: A year not opened, or no movement** (at Step 3): every active line and "Sin línea asignada" at zero, the margins and shares `null`; the screen says "Sin movimientos de resultados contabilizados en el período.".

**A2: CSV** (at Step 2): with `Accept: text/csv`, answers `rentabilidad-por-linea-<año>[-<mes>].csv` in the common format: a header (Concepto, each line "{código} {nombre}", Sin línea asignada, Total), the 13 rows (the margin and the share as decimal percentages with two places, empty when `null`), and with `accounts=true` one row per account ("{código} {nombre}", its row's label). Writes `report.export` with the period. Tens of columns and rows: no cap.

**A3: Print** (at Step 5): "Imprimir / PDF", landscape, the heading with the company and the period, the tiles, the matrix and the accounts as on screen; the filters, the toggle and the bars are not on paper.

**A4: One line** (at Step 5): the user picks a line in "Línea de negocio": the tiles show that line, the matrix that column alone, without "Total" and the bars (as V231). The request does not change.

#### API Endpoint

`GET /api/v1/reports/business-line-matrix`: synchronous, read-only, not paginated (tens of columns and rows).

- **Parameters:** `year`, `month` as UC-REP-008; `accounts` (optional, `true` or `false`, default `false`). **Filter whitelist:** those three. No sort: the columns by code then id, "Sin línea asignada" last; the account rows by code.
- **Answer:** `year`, `month`, `from`, `to`, `preliminary`, `columns` `[{ line: { id, code, name, active } | null, figures: { goodsSales, servicesSales, returnsAndDiscounts, netSales, productCost, serviceCost, otherCosts, costOfSales, grossProfit, operatingExpenses, operatingResult, operatingMarginBp, salesShareBp } }]`, `total` (the same figures), `accounts` `[{ code, name, row, amounts: [one per column, in `columns`' order], total }]` or `null`.
- **Counts:** none. The lines aggregated in SQL by business line and account: UC-REP-002's year read, accepted at 55–71 ms (user, 2026-11-30), measured again at build for the matrix ("Entities", "Slice 18b").

**Sample Response** `200`, shortened

```json
{ "year": 2026, "month": null, "from": "2026-01-01", "to": "2026-12-08", "preliminary": true,
  "columns": [ { "line": { "id": "0193a5c2-…", "code": "01", "name": "Transporte", "active": true },
                 "figures": { "goodsSales": 0, "servicesSales": 3100000, "returnsAndDiscounts": 100000, "netSales": 3000000,
                              "productCost": 0, "serviceCost": 1800000, "otherCosts": 0, "costOfSales": 1800000,
                              "grossProfit": 1200000, "operatingExpenses": 600000, "operatingResult": 600000,
                              "operatingMarginBp": 2000, "salesShareBp": 6000 } },
               { "line": null, "figures": { "…": 0 } } ],
  "total": { "netSales": 5000000, "…": 0 },
  "accounts": null }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-018-01 | The matrix on screen | The demo company with sales on several lines and the Corporativo expenses; signed in as `FIN_GER` | Open the board; "Ver cuentas contables"; pick "Corporativo"; print | The 13 rows per line, "Sin línea asignada" and "Total"; the accounts; then the Corporativo column alone with its tiles | The bars "Aporte al resultado operativo" only with every line; the period and the line in the URL | e2e |
| TC-REP-018-02 | The rows and the lines (BR-REP-023) | This year: a goods sale and a services sale with a discount on line 01, a cost of goods and of services on 01, an operating expense on 02, a cost on a company account the test adds under 51103 (the V41 chart has none outside 51101 and 51102) and a financial expense on 02, an income line with no line, a voided expense | `GET` | `200` | Each row as BR-REP-023 says: the discount in row 3 and out of rows 1 and 2; the cost under 51103 in "other costs"; the financial expense nowhere; the voided entry and its reversal net to zero; the line-less income under "Sin línea asignada"; (1) + (2) − (3) = (4) on every column | api |
| TC-REP-018-03 | The total equals the income statement | The same | A whole month; the year to today | `200` | `total.netSales`, `costOfSales`, `operatingExpenses` and `operatingResult` equal UC-FIN-004's `NET_SALES`, `COST_OF_SALES`, `OPERATING_EXPENSES` and `OPERATING_RESULT` for the range, to the cent; the columns add up to `total`; the by-line table of UC-REP-008 for the same range equals the matrix's | api |
| TC-REP-018-04 | Margins and shares | Two lines' net sales in the ratio 2 : 1; a line with returns above its sales; then a range with no sales | `GET` | `200` | `salesShareBp` 6667 and 3333 (half away from zero); the margin of the line below zero `null`; with no sales every share and margin `null` | api |
| TC-REP-018-05 | The accounts | As TC-REP-018-02 | `accounts=true`; `accounts=false`; none | `200` | With `true`, one row per account with movement by code, each with its row and its amounts per column adding to its total, summing to its row; `null` otherwise | api |
| TC-REP-018-06 | Which columns | An active line without lines; an inactive line with lines in the range; an inactive one without | `GET` | `200` | The active one at zero, the inactive with lines (`active` false), not the inactive without; "Sin línea asignada" last | api |
| TC-REP-018-07 | CSV | Lines this year | `Accept: text/csv`, with and without `accounts=true` | The header, the 13 rows and the accounts | Byte order mark; one `report.export` with the period | api |
| TC-REP-018-08 | Parameters, permission and tenant isolation | Tenants A and B; a user without `report.read` | `accounts=yes`; `month=13`; as a reader of B; as the user | `400 QUERY_PARAM_INVALID` (`accounts`, `month`); B's lines only; `403 AUTH_FORBIDDEN` | A's business lines never appear | api |

---

### UC-REP-025: The treasury tray ("Bandeja de Tesorería")

**Goal:** The treasurer sees every payment and collection of a range of dates in one list, each linking to its document.

**Description:** Read only (BR-TRE-025, G-07 c-89 a, slice 14g). The kinds and the code each needs: supplier payments (`SUPPLIER_PAYMENT`, an advance's payment among them) and payments to SAT (`SAT_PAYMENT`, withholdings and other taxes) with `payment.read`; advance refunds (`ADVANCE_REFUND`) with `advance.read`; receipts (`RECEIPT`) and returned cheques (`RECEIPT_RETURN`, numbered by their receipt) with `receipt.read`; cash deposits (`CASH_DEPOSIT`, numbered by their slip), since slice 14e their confirmations (`CASH_DEPOSIT_CONFIRMATION`, UC-POS-021, numbered by the deposit's slip, read as UC-POS-023 reads the deposits), their corrections (`CASH_DEPOSIT_CORRECTION`) and cashiers' shortage repayments (`CASH_SHORTAGE_REPAYMENT`) with `cash.read`; card settlements (`CARD_SETTLEMENT`) and bank movements (`BANK_MOVEMENT`) with `bank.read`. A kind the session may not read is not listed (BR-REP-008's pattern). Each row: `kind`, `id`, `number`, `date`, `direction` (`ENTRADA`, `SALIDA`, or `TRASPASO` between the company's own cash and banks: a deposit, a correction to another account, a transfer), `amount` (cents: a supplier payment's amount to the bank, its ISR withheld apart; a settlement's net), `bankAccount` (`{ id, name }`, null for cash; a deposit in transit has none, since its cash goes to the transit account under 111, and names its intended bank as the destination the bank filter also matches; its confirmation is the bank's side: `ENTRADA` of the amount credited on the account credited, or, never credited (`NO_ACREDITADO`), `SALIDA` of the deposit's amount with no bank; it writes no bank movement, so nothing is listed twice; slice 14e), `party` (the supplier, the customer, "SAT", the card processor, or null), `status` (`PENDIENTE` for a payment awaiting approval, `CONTABILIZADO`, `RECHAZADO`, `ANULADO`), `documentStatus` (the document's own) and `linkId` (the page that shows it: the receipt of a returned cheque, the cash session of a deposit, its confirmation, its correction or a repayment, else the row's own id). The note refunds join with 15d.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (any of the codes above) |
| Trigger | Opens "Bandeja de Tesorería" |

**Preconditions:** At least one of `payment.read`, `advance.read`, `receipt.read`, `cash.read`, `bank.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-025, BR-REP-008, BR-APR-005

**Prototype:** V231 `opsView111` L26876 ("Movimientos emitidos"; its "+ Nuevo pago" not taken).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the tray; picks a range, kinds, a bank account, statuses |
| 2 | Web | Sends `GET /api/v1/reports/treasury-tray?from=2026-12-01&to=2026-12-31&kind=RECEIPT&page=1&size=50` |
| 3 | System | Keeps the kinds the session may read, reads each kind's range on its document's date in one `UNION ALL` (through the table's date index, but for `cash_deposit`, `cash_deposit_confirmation`, `cash_deposit_correction` and `receipt_return`, which have none on the date alone: slice 14e's `cash_deposit_status_date_idx` leads with the status, its plan for this read not yet measured), filters, sorts |
| 4 | System | Answers `200` with `items` and `page.hasNext` |

#### Alternative Flows

**A1: No range** the current month in `America/Guatemala`.

**A2: Kinds asked the session may not read** left out; none left answers an empty page.

#### Error Flows

**E1: Bad parameter** [api] `QUERY_PARAM_INVALID` (BR-APR-005): an unknown parameter; `from` or `to` not `YYYY-MM-DD` or before 2026-01-01 (`params.param` names it); `from` after `to` or a range of more than 366 days (`from`); a `kind` or `status` outside its values; `bankAccountId` not a UUID. A bad `sort` answers `SORT_FIELD_INVALID`, a bad `size` `PAGE_SIZE_INVALID`.

**E2: None of the codes** [api] `AUTH_FORBIDDEN` (403) (BR-TRE-025).

#### API Endpoint

`GET /api/v1/reports/treasury-tray`: synchronous, offset paged (`size` up to 200, default 50; `hasNext`, no total). Filters `from`, `to` (inclusive, the document's own date), `kind` (repeatable), `bankAccountId` (a transfer's destination matches too), `status` (repeatable, the common status). Sort `-date` (default: date newest first, then kind, number and id descending) or `date`. Access `@AuthenticatedOnly`, the codes checked by the service.

**Counts:** none (`hasNext`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-025-01 | Every kind for who reads them all | A posted supplier payment, a payment to SAT pending, a receipt, a cash deposit, a bank movement | `GET` over the month | Each row with its kind, direction, amount, bank account and status | The order by date desc then kind; `PENDIENTE` for the pending payment | api |
| TC-REP-025-02 | The gate | The same | A person with `receipt.read` alone; one with none of the codes | Only the receipts; `403` | | api |
| TC-REP-025-03 | Filters and bad parameters | | `kind=BANK_MOVEMENT`; `bankAccountId`; `status=ANULADO`; `from` after `to`; 400 days; `kind=X` | Each filter keeps its rows; `400 QUERY_PARAM_INVALID` naming each | | api |
| TC-REP-025-04 | The tray on screen | The demo's treasurer; a deposit of Q1,234.00 recorded through the API today, voided by the finance manager afterwards (BR-TRE-006) | "Bandeja de Tesorería" from the menu, then "Desde" 01/01/2026 | The deposit's row of kind `BANK_MOVEMENT` with its amount and its link to the movement's page | The filter in the URL (`desde=2026-01-01`), the row still shown | e2e |
| TC-REP-025-05 | A deposit in transit and its confirmation (slice 14e) | A deposit in transit of 40 000 never credited | The tray as `cash.read`; then `bankAccountId` of its intended bank | The deposit `TRASPASO` with no bank, its confirmation `SALIDA` 40 000; the bank filter lists the deposit alone (its destination) | | api |
| TC-REP-025-06 | A credited deposit's confirmation (slice 14e) | A deposit in transit of 25 000 credited in full from a statement line | `kind=CASH_DEPOSIT_CONFIRMATION`; `bankAccountId`; a holder of `bank.read` alone | `ENTRADA` 25 000 on the bank credited; under the bank, the deposit (its destination) and the confirmation; none for `bank.read` alone | | api |

### UC-REP-026: IVA withheld from the company ("Retenciones de IVA recibidas")

**Goal:** The accountant sees, prints and downloads the IVA the company's customers and card processors withheld from it in a month, to claim it against the month's IVA with each certificate.

**Description:** Read only (slice 14f stage 4, 2026-12-11; gap G-40; BR-SAL-035, BR-TRE-014; the 14f list taken under the user's standing decision of 2026-12-11). For one month, two sources in one list:

- **Receipts** (`RECEIPT`): each application of a live receipt (`CONTABILIZADO`) dated in the month that withholds IVA (`receipt_application.vat_withheld > 0`, BR-SAL-035): the receipt's date and REC number, the customer's legal name and NIT (or CUI, as the customer's `nit` holds it), the sale (its VTA number) and the certificate's number and date. A voided or returned receipt freed its withholding and is no row.
- **Card settlements** (`CARD_SETTLEMENT`): each live settlement (`REGISTRADA`) dated in the month with a withholding (`card_settlement.vat_withheld > 0`, BR-TRE-014): its date, the processor and its reference. A settlement has no certificate.

The date is the document's own (the receipt's, the settlement's), never its entry's: a document of a closed month posted later (BR-JRN-018) stays in its own month, as the books read their documents. Totals by source and in all close the month. Served by `reporting`, which reads `receipt`, `receipt_application`, `sale`, `customer` and `card_settlement` directly (backend/CLAUDE.md, "Modules").

| Field | Value |
|---|---|
| Primary Actor | Books reader |
| Trigger | Opens "Retenciones de IVA recibidas" (Contabilidad), or changes the month |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-SAL-035, BR-TRE-014, BR-APR-005

**Prototype:** none: V231 marks the agent (`agenteRetencion`) and suggests the withholding on a receipt (`vatCandidates122` L26696) but lists no withholding received; ours (the 14f list, "Retenciones de IVA recibidas" under Contabilidad > Impuestos).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Retenciones de IVA recibidas"; the current month is chosen |
| 2 | Web | Sends `GET /api/v1/reports/vat-withheld?month=2026-12` |
| 3 | System | Validates the month. In one read-only snapshot reads the month's withholding receipts, the receipt's own `vat_withheld > 0` matching the partial `receipt_vat_withheld_idx` (no plan measured: a month holds few rows), and its settlements through `card_settlement_date_idx`, in one `UNION ALL` |
| 4 | System | Answers `200` with `month`, `items` (by date, receipts before settlements on a day, then the reference, the document and the application's line) and `totals` |
| 5 | Web | Shows the pickers "Año" and "Mes" (`?anio=&mes=`), a strip with the totals "Cobros", "Liquidaciones de tarjeta" and "Total", and the table: Fecha, Origen, Documento, Agente, NIT, Factura, Constancia, Fecha constancia, IVA retenido; "Imprimir" and "Descargar CSV" |

#### Error Flows

**E1: Invalid month** (at Step 3) [api] `QUERY_PARAM_INVALID` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `400` with `params.param` `month` when it is missing, not `YYYY-MM`, before January 2026 or after the current month in `America/Guatemala`; an unknown parameter names itself |

#### Alternative Flows

**A1: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Descargar CSV" sends the same request with `Accept: text/csv` |
| 2 | System | Answers `retenciones-iva-recibidas-<YYYY-MM>.csv` in the common format, the rows and three total rows, and writes `report.export` (`report` `vat-withheld`, `year`, `month`) in the read's transaction |

**A2: An empty month** (at Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Sin retenciones de IVA en el mes." with the totals at 0 |

#### API Endpoint

`GET /api/v1/reports/vat-withheld`: synchronous, read-only, not paged (a month holds few rows: an agent's receipts and a processor's payouts).

- **Parameters:** `month` (`YYYY-MM`, required). No filter, sort or page.
- **Row:** `{ source, date, documentId, reference, party, partyTaxId, sale: { id, number } | null, certificateNumber, certificateDate, amount }`; `source` `RECEIPT` or `CARD_SETTLEMENT`; `reference` the receipt's number or the processor's reference; `party` the customer's legal name or the processor; the last four `null` for a settlement.
- **`totals`:** `{ receipts, cardSettlements, total }` (cents).
- **Counts:** none; the totals sum the month's rows the answer carries.

**Sample Response** `200`

```json
{ "month": "2026-12",
  "items": [ { "source": "RECEIPT", "date": "2026-12-08", "documentId": "0193…", "reference": "REC-2026-000012", "party": "Corporación Ejemplo, S.A.",
               "partyTaxId": "1234567", "sale": { "id": "0193…", "number": "VTA-2026-000101" }, "certificateNumber": "CR-001",
               "certificateDate": "2026-12-08", "amount": 180 },
             { "source": "CARD_SETTLEMENT", "date": "2026-12-08", "documentId": "0193…", "reference": "LIQ-77", "party": "VisaNet",
               "partyTaxId": null, "sale": null, "certificateNumber": null, "certificateDate": null, "amount": 300 } ],
  "totals": { "receipts": 180, "cardSettlements": 300, "total": 480 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-026-01 | The month's withholdings by source | An agent customer; in December a receipt withholding 1.80 and one withholding 1.50 voided; one of November; a card settlement withholding 3.00 | `GET ?month=2026-12`; `?month=2026-11`; the CSV | The receipt's row then the settlement's; totals 1.80, 3.00 and 4.80; November's row alone in November | The certificate, the sale and the processor's reference; the CSV holds both rows and the total; one `report.export` | api |
| TC-REP-026-02 | The month, the permission and another company | | `month` 2026-13, 2025-12, 2027-01, 2026-1, `diciembre`, missing; `page=1`; a user without `report.read`; another company | `400 QUERY_PARAM_INVALID` naming `month` (then `page`); `403`; no rows | | api |
| TC-REP-026-03 | The page | The demo's accountant; whatever the month holds | "Retenciones de IVA recibidas" from the menu | The totals strip as the API's answer; its first row, or "Sin retenciones de IVA en el mes." | "Descargar CSV" downloads `retenciones-iva-recibidas-<YYYY-MM>.csv` | e2e |

---

### UC-REP-027: The cash flow, historical and projected ("Flujo de caja histórico y proyectado")

**Goal:** The treasurer sees the cash of the past months, then the cash expected week by week or month by month, by rubro, against the minimum reserve, and tries scenarios.

**Description:** BR-TRE-024 (G-08 c-90 c, §5d, slice 14g). Nothing stored. `history` months (0 to 12, default 6) before the current one come from the cash-flow statement (UC-FIN-011, one call per year they span): inflow, outflow, net and closing per month. The projection starts from `openingCash`, the cash at today (every posting account under 111, F-1 b, `treasury.api.CashAccounts`, the balance at today as UC-REP-003 reads it), and places in `grain` periods (`WEEK`: 13 weeks from the Monday of today's week; `MONTH`: 12 months from the current one) the open items: credit sales' open balances at today (the receivables aging's formula, BR-SAL-021) as inflows; supplier invoices' open payables (`total - advance_applied - payments`, BR-PAY-007, BR-PAY-032), the ISR withheld still owed to SAT (`PENDIENTE_SAT`, `EN_PAGO_SAT`, on its due date, BR-TAX-025; its payment to SAT counted only through it), payments to SAT of another tax awaiting approval (on their date), advances awaiting payment (on their date) as outflows; and the planned commitments (BR-TRE-021) either way. A sale's or invoice's moved date (BR-TRE-022) replaces its due date. An item dated before today falls in the first period (overdue, also summed apart before the scenario); one after the horizon is left out. Each flow is classified by its counterpart account's effective rubro (BR-TRE-017: the sale's receivable account, the invoice's payables account (its supplier's own, else the role `SUPPLIERS` or, from abroad, `SUPPLIERS_FOREIGN`, BR-SUP-010), the withholding's account, the tax line's account, the role `ADVANCES`' account) or the commitment's; none is "Sin clasificar" (`rubro: null`). The scenario: `collectionPct` on every inflow cell and `paymentPct` on every outflow cell (0 to 200, default 100), half up, at read. Per period: inflow, outflow, net and the closing balance; `lowestClosing` is the lowest of the opening cash and every closing; `light` (BR-TRE-023): `ROJO` below zero, `AMARILLO` below the reserve, else `VERDE`. The totals count every source for `cash_flow_plan.read` (decision 5); the flows behind a cell, each by its source's read code, are UC-REP-028. Since slice 14e a deposit in transit is cash already held (the transit account is under 111, so `CashAccounts` counts it in the opening cash) and no source projects it again; its confirmation moves cash between two accounts under 111 and changes no figure.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager (`cash_flow_plan.read`) |
| Trigger | Opens "Flujo de caja histórico y proyectado" |

**Preconditions:** Permission `cash_flow_plan.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-024, BR-TRE-017, BR-TRE-021, BR-TRE-022, BR-TRE-023, BR-REP-008

**Prototype:** V231 `flow113` L26999, `flowModel` L26346, `baseSources111` L26322, `commitments111` L26923, stress L27049, `reserve110` L26382, `traffic110` L26383.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page; picks weeks or months and the percentages |
| 2 | Web | Sends `GET /api/v1/reports/cash-flow-projection?grain=WEEK&history=6&collectionPct=100&paymentPct=100` |
| 3 | System | In one repeatable-read snapshot: the history from UC-FIN-011, the cash at today, the open items, treasury's plans, the map |
| 4 | System | Places, classifies, scales, sums; answers `200` |

#### Alternative Flows

**A1: The flows behind a figure**: UC-REP-028, from a cell of the chart or the table.

#### Error Flows

**E1: Bad parameter** [api] `QUERY_PARAM_INVALID` (BR-APR-005): an unknown or repeated parameter, `grain` outside its values, `history` outside 0 to 12, a percentage outside 0 to 200 or not a whole number.

#### API Endpoint

`GET /api/v1/reports/cash-flow-projection`: synchronous, no paging.

**Counts:** none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

**Volume plan, measured 2026-12-11 (slice 14g stage 2).** `CashFlowProjectionPlanTest` (`-PvolumeTests`; written to `build/cash-flow-projection-plans.txt`), the clock at 2026-11-17, on `RepVolume` (720 000 lines, 15 000 supplier invoices, 12 929 of them open) and `DashVolume`, 6 000 of its certified sales turned into open credit sales due over the next year. Each read timed whole, warm, five runs (min / median / max), as the application role, parallel workers off:
1. The open credit sales at today 3.1 to 6.1 ms and the open invoices 6.5 to 9.5 ms (`EXPLAIN ANALYZE`, two runs, the second with each sorted by id). First written with a sublink per document (each one's collections or payments, and the invoice's payables account from its entry's lines), they took 19 and 35 to 73 ms, half of it JIT: costed per row, the sublinks crossed `jit_above_cost` (as `fin.SalesBook`'s summary did). Now each is one pass that sums the collections or payments once per document, and the invoice's payables account is its supplier's own, else its origin's role (BR-SUP-010).
2. The projection alone (13 weeks, no history): 32.1 / 34.3 / 46.7 ms, then 32.3 / 36.4 / 59.2 ms. A cell's flows (UC-REP-028, the overdue week): 23.9 / 25.3 / 29.4 ms, then 35.9 / 39.2 / 42.4 ms. Both medians asserted under the 60 ms list budget.
3. With the default 6 months of history: 79.6 / 84.7 / 99.2 ms, then 91.0 / 105.8 / 162.8 ms; 12 months by month with 12 of history: 101.1 / 114.8 / 139.1 ms, then 109.6 / 132.8 / 168.2 ms. The history is the cash-flow statement's months (UC-FIN-011, its year view accepted by the user at 57 to 63 ms, 2026-12-09), read in the same snapshot; recorded here and held only to twice the budget, as the boards' year read is (UC-REP-003). No index is proposed.
4. The treasury tray (UC-REP-025), its first page of 50, every kind: the month 2.1 / 2.8 / 3.1 ms (then 3.8 / 4.3 / 4.8), the year 0.5 / 2.2 / 2.3 ms (then 0.7 / 2.5 / 6.4), asserted under 60 ms; rerun after slice 14e's deposit confirmation joined the kinds: the month 2.6 / 2.9 / 3.3 ms, the year 0.5 / 2.2 / 2.5 ms, and the projection alone 31.1 / 34.3 / 41.7 ms, a cell's flows 24.4 / 27.6 / 31.2 ms, 6 months of history 88.2 / 93.5 / 104.8 ms, 12 by 12 106.1 / 120.9 / 134.9 ms, the open sales 4.3 ms and invoices 8.2 ms; but the volume holds none of the tray's documents (no receipts, payments, deposits or bank movements), so this measures the statement's shape, not its load: **not yet measured at volume** (db-reviewer 2026-12-11, W1). The filters sit outside the `UNION ALL`, so each page reads and sorts every readable kind's range (at most 366 days).
5. Likewise the open items were measured with every credit sale and most invoices open and no collection or payment: `collected` and `paid` sum the company's whole history of applications and payment lines on every read. **To measure with a paid history** (db-reviewer W3) before the figures of 1 and 2 are taken as the load's.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-027-01 | Each source in its period and rubro | Cash (and, since 14e, a part sent to the transit account), an open credit sale due next week partly collected, an open invoice due in two weeks, an advance awaiting payment, a payment to SAT of IVA awaiting approval, a commitment, a cancelled commitment, an overdue sale whose receipt was voided | `grain=WEEK` | Each in its week and its rubro's row; the overdue one in week 0 and in `overdueInflow`; the closing balances chain from `openingCash` | The open sales and invoices agree with `ReceivablesTotal` and `PayablesTotal` at today | api |
| TC-REP-027-02 | A moved date | The sale moved two weeks later (UC-TRE-040), then cleared | `grain=WEEK` | It leaves its week and enters the other; back after the clear | | api |
| TC-REP-027-03 | A fulfilled commitment leaves | The commitment closed `CUMPLIDO` | | Not counted | | api |
| TC-REP-027-04 | Scenarios and the light | A reserve above the lowest closing; then below; then no reserve | `collectionPct=50&paymentPct=150` | The cells scaled half up; `AMARILLO`, `VERDE`, `ROJO` when below zero | | api |
| TC-REP-027-05 | Months and history | Statement months before | `grain=MONTH&history=3` | Twelve months; three history months equal to UC-FIN-011's | | api |
| TC-REP-027-07 | Bad parameters, permission, tenant | Tenant B with a commitment | `grain=DAY`; `collectionPct=201`; no code; A's session | `400` each; `403`; B's never counted | | api |
| TC-REP-027-08 | The page | The demo's treasurer | Weeks, then months; the scenario; a figure's flows; "Mover fecha" | The chart, the table, the light | | e2e |

### UC-REP-028: The flows behind a projected figure

**Goal:** The treasurer sees which documents and commitments make up a figure of the projection, to check it or move a date.

**Description:** BR-TRE-024 (slice 14g; split from UC-REP-027, one operation per use case). The flows UC-REP-027 places in one cell (a period, optionally a rubro, or `NONE` for "Sin clasificar", and a direction), in the same snapshot and by the same rules, by expected date, source, number and id, at most 500 (`truncated`). Each with its source, number, party, amount (before the scenario), due and expected dates, `movedVersion` (the moved date's version for a sale or an invoice, 0 when not moved, for "Mover fecha", UC-TRE-040; absent for the other sources) and `overdue`. Each is listed only with its source's read code (sales `sale.read`, invoices `supplier_invoice.read`, withholdings and payments to SAT `payment.read`, advances `advance.read`, commitments `cash_flow_plan.read`; BR-REP-008); `hidden` counts the others.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager (`cash_flow_plan.read`) |
| Trigger | Clicks a figure of the projection (UC-REP-027 A1) |

**Preconditions:** Permission `cash_flow_plan.read`.

**Postconditions (Success):** none; a read.

**Rules:** BR-TRE-024, BR-REP-008

**Prototype:** V231 `flow113` L26999 (the drill-down of a cell).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks a figure of the chart or the table |
| 2 | Web | Sends `GET /api/v1/reports/cash-flow-projection/items?grain=WEEK&period=0&rubroId=<id>\|NONE&direction=ENTRADA` |
| 3 | System | Places the flows as UC-REP-027 does and keeps the cell's; lists those the session may read; answers `200` |

#### Alternative Flows

**A1: No rubro or direction**: every flow of the period.

#### Error Flows

**E1: Bad parameter** [api] `QUERY_PARAM_INVALID` (BR-APR-005): an unknown or repeated parameter, `grain` outside its values, `period` missing or outside the grain's, `rubroId` neither a UUID nor `NONE`, `direction` outside its values.

#### API Endpoint

`GET /api/v1/reports/cash-flow-projection/items`: synchronous, no paging (at most 500, `truncated`).

**Counts:** none.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-028-01 | The flows behind a figure, gated | An open sale and an open invoice in one cell | As a person with `cash_flow_plan.read` and `sale.read` only | The sale listed, the invoice `hidden`; `rubroId=NONE` lists nothing when every flow is classified | | api |
| TC-REP-028-02 | Bad parameters | | `period=13`; `rubroId=x` | `400` each | | api |
| TC-REP-028-03 | On the page | The demo's treasurer | A figure of the table | Its flows listed, "Mover fecha" on a sale | | e2e |

## Implementation Status

| UC | Status |
|---|---|
| UC-REP-001 | Implemented (backend and web). Web 2026-11-30 (slice 11a-1 stage 3): `/reportes/libro-de-compras` ("Libro de compras" in "Reportes", `report.read`), the month in the URL, pages of 50, print loading every page, CSV; e2e TC-REP-001-01 (`web/e2e/reporting.purchase-book.spec.ts`). The web leaves out nothing of the use case; a page past the end (a stale link) says so with a way back to page 1; the book prints on letter landscape (13 columns), as the sales book now does. Backend implemented (2026-11-30, slice 11a-1 stage 2: `reporting.rep.PurchasesBook`, `GET /api/v1/reports/purchase-book` and its CSV; api tests TC-REP-001-02..06 in `reporting` (`rep.PurchasesBookApiTest`, `rep.PurchasesBookCapApiTest`), with the book's halves of TC-REP-001-09 and 11; the row-invoice agreement check compares the row's type and the NIT the invoice copied, `V20261130100000__int_dte_row_invoice_type`, TC-REP-001-12). Designed 2026-11-28 (D1..D4 decided the same day). The changes to UC-PAY-001..003, UC-INT-004 and UC-INT-005 built 2026-11-28 (stage 1; `UseCase-PAY.md`, "What slice 11a-1 adds"): TC-REP-001-07..14 built. Fix round of slice 11a-1 (2026-11-30): the row no longer carries `supplierId` (the user's decision on L3; TC-REP-001-09 asserts its absence), and the print checks that the pages it read agree (A3, L2, Claude's call on the coordinator's brief) |
| UC-REP-002 | Implemented (backend and web). Revision of slice 18b designed 2026-12-08: built in its stages 2 (backend) and 3 (web); its backend built 2026-12-08 (stage 2: `netSales` on each row and in the totals, the CSV unchanged; TC-REP-002-11 in `rep.BusinessLineMatrixApiTest`). Fix round of slice 11b (2026-12-01, parity C6): TC-REP-002-10 compares every row of the chart's table with the report's own row. Slice 11b (designed 2026-12-01, web built 2026-12-01, stage 3): the chart "Resultado por {tipo}" above the table (step 6), a card headed with the page's title and captioned with its range, `bba-bar-chart` `diverging` over the answer's `rows` by `result` (each value by its name, "Sin asignar" by its words), "Ver tabla" with the value's column and "Resultado"; it follows the kind and the range and prints above the table, kept whole on its sheet; e2e TC-REP-002-10 in `web/e2e/reporting.results-by-dimension.spec.ts` (a real loss: an expense entry on branch 0201 posted and voided by the spec). As built beyond the text: the zero line lies where the values put it, not at the middle (with no loss it is the bars' left edge); a refetch (another kind or range) shows the page's spinner as before, the drawing is not kept (the report's `Loader`; no `bba-progress` exists to show over it). Web 2026-11-30 (slice 11a-1 stage 3): `/reportes/resultado-por-dimension` with the kind in `?tipo=` and the range in `?anio=&de=&a=`; the menu entries "Resultado por región" and "Resultado por línea de negocio" open it with their kind (a menu entry may carry a query since then, `bba-sidenav`); print and CSV; e2e TC-REP-002-01 (`web/e2e/reporting.results-by-dimension.spec.ts`). The web leaves out nothing of the use case; when the total income is 0 a note says the share is not computed. Backend implemented (2026-11-30, slice 11a-1 stage 2: `reporting.rep.ResultsByDimension`, `GET /api/v1/reports/results-by-dimension` and its CSV; api tests TC-REP-002-02..09 in `rep.ResultsByDimensionApiTest`; no new index, user 2026-11-30, the plan in "Entities"). Designed 2026-11-28 |
| UC-REP-003 | Implemented (backend and web). Slice 18d: the budget on the monthly card designed 2026-12-08 (stage 1), web built 2026-12-08 (stage 3: the outlined column and the dashed line, "Web of slice 18d"; e2e TC-REP-003-13 in `web/e2e/reporting.budget-execution.spec.ts`; TC-REP-003-12 now reads the card's series from the answer, the budget's included when the year has one in force). Revision of slice 18b designed 2026-12-08 (the period, V231's content): built with its page in stage 3. Web 2026-12-08 (ADR-0024, V231 stage 3): the page moved from `/` to "Inicio ejecutivo", `/tableros/inicio-ejecutivo` (`home/executive-home-page.ts`), without the welcome, "Por atender" or "Su sesión". Fix round of slice 11b (2026-12-01, parity C5 and C7): the card "Ventas y resultado por mes" carries the tag "Preliminar" in its head from the answer's `preliminary` (the coordinator's decision), and TC-REP-003-12 asserts it and, at the earlier date, the cut month's "dic*" under its column and its caption. Slice 11b (designed 2026-12-01, web built 2026-12-01, stage 2): the card "Ventas y resultado por mes" from UC-REP-007 for `report.read` (step 5, "The tiles"), `bba-monthly-card` of `dashboards/monthly-card.ts` (shared with the board), after "Resultado del año" and outside the tiles' region, so neither waits on the other; its request is UC-REP-007 with no `asOf` at today (`DashboardsApi.monthly`, the date as `dashboardQuery` sends it); its own spinner, `bba-error-state` with retry and empty text "Sin ventas ni resultados registrados en {año}."; a refetch keeps the previous drawing until the answer comes; month labels "ene" … "dic", the month cut at the date "dic (al 1)" (`dashboards/monthly.ts`, `monthLabel`), since stage 3 "dic*" under its column with "*dic: hasta el 1" in the caption (`monthAxisLabel`, `cutOf`; the tooltip and the table keep "dic (al 1)"); e2e TC-REP-003-12 in `web/e2e/reporting.home.spec.ts` (as the test case says, `FIN_GER` and the cashier; one income entry today and one on the earlier date the spec moves to, posted by `CONTADOR` and voided by `FIN_GER` as in TC-REP-003-01; the chart's failure reached with `page.route`). Fix round of slice 11a-2 (2026-11-30, security review L1 and I1, parity P1 and C1): the stock's value before today needs `report.read` too (`rep.Part.INVENTORY_AT_DATE`), "Caja y bancos" only with `report.read` as well as `bank.read` (`rep.Part.CASH_AND_BANKS`), both the user's decisions (the second as the coordinator read L1); `todayOnly` and the note "Algunas cifras solo se muestran a la fecha de hoy." at an earlier date that hides a tile of today (`dashboards/params.ts`, `showTodayOnly`); today read once per request by the controller and passed to the gates and to `ReceivablesTotal.at` and `PayablesTotal.at`, so a gate and its figure agree at midnight; the web sends no `asOf` at today (`dashboards/params.ts`, `dashboardQuery`); "Ver también" with "Junta directiva" and "Centro de control" for `report.read`; the gate matrix `rep.DashboardGatesApiTest` covers each decision. Web 2026-11-30 (slice 11a-2 web stage): "Inicio" at `/`, a page of `@bba/reporting` (`home/home-page.ts`) the shell's root route loads, the shell's own home page retired (its welcome, the warning `noAccess`, now `reporting.home.noAccess`, and "Su sesión" moved onto it); the date in `?fecha=` (a date the API would refuse falls back to today, never sent); the tiles in `bba-kpi-tile`s, which since then take projected content (a level's status tag, a link; `components.md`); the margins and ratios from basis points with their level as a status tag ("Sano", "Atención", "Riesgo") and "—" with no value; the tiles and the card "Por atender" two requests with their own loading and error states; e2e TC-REP-003-01 and the alternative A1 (a cashier, a user with no profile) in `web/e2e/reporting.home.spec.ts`. Departure from the test case: the income is one manual entry the spec posts as `CONTADOR` and `FIN_GER` voids in `finally` (`e2e/support/income.ts`), not sales, so the spec leaves the demo company's figures as it found them. As built beyond the text: each tile's caption is its date ("Del {from} al {to}" under "Resultado del año", "Al {fecha}" under "Liquidez", "{n} cuentas, al {fecha}" on "Caja y bancos", "Al {fecha}" or "Antigüedad al {fecha}" on the other balances); the stock tile's link reads "Ver existencias"; the four subledger tiles sit under a heading "Saldos" (the use case names none); the date picker is hidden when no tile came back (A1: the page is then the welcome, "Por atender" and "Su sesión"); the payables tile links the aging only for `payment.read`. Backend implemented (2026-11-30, slice 11a-2 stage 2: `reporting.rep.DashboardService`, `GET /api/v1/reports/dashboard`; the key figures by `rep.KeyFigures` over `FinData.balancesAt` and the statements' own cuts, `StatementService.income` and `StatementService.sheet`, so they are UC-FIN-004's and UC-FIN-005's at a month's end; the receivables and payables through `sales.api.ReceivablesTotal` and `purchasing.api.PayablesTotal`; the stock before today through the inventory book's own total, `InventoryBookService.totalValue`; the one gate of BR-REP-008 (`rep.mayRead` over the table `rep.Part`) and its matrix (`rep.DashboardGatesApiTest`); api tests TC-REP-003-02..11 in `rep.DashboardApiTest`, the edges of BR-REP-007 in `rep.ThresholdTest`; the plan in "Entities"). Designed 2026-11-30 (slice 11a-2) |
| UC-REP-004 | Implemented (backend and web). Slice 21a (2026-12-11): the line `BILLING_TO_REVIEW` (`rep.Part.BILLING_TO_REVIEW`, `billing.review` and `billing.read`, read through `sales.api.BillsToReview`), backend built (TC-REP-004-16), its label and link (`dashboards/links.ts`) with it; the page it opens is 21a's web stage. Slice 17-adj (2026-12-08, the user's decision): the line `STOCK_ADJUSTMENT_APPROVAL`, backend and web implemented. Slice 18c: the line `BUDGET_APPROVAL` (`rep.Part.BUDGET_APPROVAL`, `budget.approve` and `budget.read`), backend implemented (stage 4, TC-REP-004-15 in `rep.BudgetDecisionApiTest`), its label and link (`dashboards/links.ts`) with it; on screen since the web stage (2026-12-08, stage 5): the link opens "Presupuestos" in the current or the next year, whichever has a version in approval (TC-REP-015-01 follows it). Slice 19b stage 3: the line `FIXED_ASSET_MOVEMENT_APPROVAL` (TC-REP-004-15), backend and web. Slice 18b (2026-12-08): `LOW_STOCK` stays per branch and, since stage 2, leaves out an inactive product (BR-INV-004 as revised, user 2026-12-08; TC-REP-004-06), so it may count fewer products than the stock list its line opens shows. Slice 13a: the period lines `PERIOD_CLOSE_DUE` and `PERIOD_REOPEN_APPROVAL`, backend (stage 2) and web (stage 3) implemented. Web 2026-12-08 (ADR-0024, V231 stage 3): the card became the page "Por atender", `/por-atender` (`home/pending-page.ts`), first in the menu, with the no-access warning. Revision 2026-12-07 (user, after slice 12c): the lines `PURCHASE_ORDER_REVISION` and `SUPPLIER_INVOICE_AUTHORIZATION`, backend and web (TC-REP-004-09..11). Web 2026-11-30 (slice 11a-2 web stage): the card "Por atender" of "Inicio" (`home/pending-card.ts`), its own request; each line with a count above 0, its link built from `kind` (`dashboards/links.ts`, the lists of "The lines"), "{n} esperan a otra persona" when `waiting` exceeds `count`, the DTE line's batches ("Lote importado el {fecha}: {n}", `?alerta=si`) and the import list up to the day before `since` (`?hasta=`); "Nada por atender." otherwise; e2e TC-REP-004-01 in `web/e2e/reporting.home.spec.ts`. Departure from the test case: its supplier is the demo company's seeded one requested by `COMPRAS_AUX` (`db/seeds/080_demo_suppliers.sql`), so the spec writes nothing; the sale pending certification of its preconditions is not created, since `COMPRAS_REV` holds no sale code and its line would not be on that card (and the e2e stack's simulated certifier certifies every sale at once). The `session` argument the stage 2 controllers first leaked into the OpenAPI snapshot as a query parameter is hidden (`@Parameter(hidden = true)`, fixed with the web stage). Backend implemented (2026-11-30, slice 11a-2 stage 2: `reporting.rep.PendingService`, `GET /api/v1/reports/pending`; the approval lines from `approval.api.Approvals.open` and `purchasing.api.PurchaseOrderApprovals`, the DTE line from `integrations.api.ReceivedDteAlerts`; api tests TC-REP-004-02..08 in `rep.PendingApiTest`: the supplier and customer rounds, the purchase orders and the cash closes checked against the endpoints that act on them; the payment and transfer rounds and the sessions in review written as the owner, those endpoints' agreement with the engine's count being stage 1's tests; the plan in "Entities"). Designed 2026-11-30 (slice 11a-2). Slice 14a stage 3 (2026-12-10): the line `SAT_PAYMENT_APPROVAL`, backend implemented (tests `PendingApiTest`), its web link and label (`links.ts`, `/compras/pagos-sat`, whose screen is at stage 4) |
| UC-REP-005 | Implemented (backend and web). Slice 18d: `budget` and A3 designed 2026-12-08 (stage 1), backend implemented 2026-12-08 (stage 2: `BoardService.budget` through `rep.BudgetReads`, the gate `rep.Part.BUDGET_FIGURES`, `budget.read` with `report.read`; TC-REP-005-09 and TC-REP-005-10 in `rep.BudgetBesideActualApiTest`, the matrix in `rep.DashboardGatesApiTest`); web built 2026-12-08 (stage 3: the card "Presupuesto de ventas netas" in "Indicadores", "Web of slice 18d"; e2e TC-REP-005-08 in `web/e2e/reporting.budget-execution.spec.ts`). Revision of slice 18b designed 2026-12-08 (the period, V231's content): built with its page in stage 3. Web 2026-12-08 (ADR-0024, V231 stage 4): the board opens full screen in the boards' frame (`web/src/app/boards/board-layout.ts`: the company, the tabs "Inicio ejecutivo" and "Junta directiva", "Menú principal" back to the splash), at `/tableros/junta-directiva`; `/reportes/junta-directiva` redirects. Stage 5b (the user's answer, 2026-12-08): the frame shows the board's title "Junta directiva {año}", the page's only `h1`, and "Imprimir / PDF", which runs the board's own print (A2, the legal name and NIT on paper); the page's own "Imprimir" is gone (one print path), the tag "Preliminar" stays under the frame; e2e "ADR-0024 The boards full screen" clicks it with the print dialog stubbed. Fix round of slice 11b (2026-12-01): the regions chart's empty text writes the range in lowercase mid-sentence ("Sin ingresos en enero a …", parity C4); the monthly card's tag "Preliminar", asserted on screen and in print by TC-REP-005-07 (C5). Slice 11b (designed 2026-12-01): the charts "Ventas y resultado por mes" (UC-REP-007), "Comparación de años" and "Ingresos por región" (step 5; TC-REP-005-07). Built 2026-12-01 (stage 3): "Ingresos por región" beside the regions table from lg (the table the wider, 3 : 2), below it under lg and on paper, a card captioned with the regions' months, `bba-bar-chart` `ranked` in `chart-series-1` over `regions.rows` by `income`, the share at each bar's end ("—" with no share), its empty state "Sin ingresos en {meses}." when the total income is 0; "Ver tabla" with Región, Ingresos, % participación in the chart's order; e2e TC-REP-005-07 now asserts its bands, its table view against the regions table and its print. The month cut by `asOf` reads "dic*" under its column, the caption saying "*dic: hasta el 1" (the full "dic (al 1)" stays in the tooltip, the names and the table; stage 2 had dropped "nov" for it at 768 px and on paper). Built 2026-12-01 (stage 2): "Ventas y resultado por mes" (`bba-monthly-card`, UC-REP-007 at December 31 of a past year or with no `asOf` for the current one, `boardMonthlyAsOf`) after the section "Comparación de años", outside the board's region; "Comparación de años" drawn beside the year cards from lg, a card headed "Ventas netas y resultado por año" with the caption "Cifras al {fecha}", no total row, not drawn when no year is open; both print with the board, each kept whole on a sheet; e2e TC-REP-005-07 in `web/e2e/reporting.board.spec.ts` for these two (the regions' part comes with `bba-bar-chart`). Web 2026-11-30 (slice 11a-2 web stage): `/reportes/junta-directiva` ("Junta directiva" in "Reportes", `report.read`), the year in `?anio=` (written into the URL when the page opens without it; a year the API would refuse falls back to the current one), "Cifras al {fecha}", the year cards oldest first, the regions table "Ingresos por región (ventas netas y otros ingresos), {meses}" with "Sin asignar" last and "GRAN TOTAL" ("100.0 %" only with income), "Indicadores al {fecha}" with each level as a status tag; "Imprimir" through the reports' print layout (company, "Junta directiva {año}", the cut, "PRELIMINAR"), no CSV (`bba-report-header` gained `withCsv`); e2e TC-REP-005-01 in `web/e2e/reporting.board.spec.ts`. As built beyond the text: the cards under a heading "Comparación de años", with "Ningún año abierto hasta {año}." when none is (A1); `kpis` as two cards, "Resultados del {from} al {to}" and "Liquidez al {fecha}", the levels first; the tag "Inactiva" on an inactive region; "Cifras al {fecha}" as the print heading's range. Departure from the test case: the income is one manual entry the spec posts on branches of regions 01 and 02 and voids in `finally`, not sales, so the spec leaves the demo company's figures as it found them. Backend implemented (2026-11-30, slice 11a-2 stage 2: `reporting.rep.BoardService`, `GET /api/v1/reports/board`; a past year's card from UC-FIN-004's cut over its stored balances, the current year's and `kpis` from UC-REP-003's figures, the regions from `ResultsByDimensionService` itself; api tests TC-REP-005-02..06 in `rep.BoardApiTest`; the year read recorded, not asserted, "Entities"). Designed 2026-11-30 (slice 11a-2) |
| UC-REP-006 | Implemented (backend and web). Slice 17-adj (2026-12-08, the user's decision): the subject `STOCK_ADJUSTMENT` among the approvals, backend and web implemented. Slice 18c: the subject `BUDGET` among the open rounds (`rep.Part.ROUNDS_BUDGET`, `budget.read`), backend implemented (stage 4, TC-REP-006-08 in `rep.BudgetDecisionApiTest`), its label and link with it. Slice 13a: the periods' states `FUTURE`, closed with pending and forced, backend (stage 2) and web (stage 3) implemented. Fix round of slice 11a-2 (2026-11-30, security review L1, L2): `balanceCheck.lastCompleted` beside a failed run and "Última verificación completa" on screen (the user's decision; TC-REP-006-03 extended); the periods' holds gated on `period.read` with `report.read` (`rep.Part.PERIODS`, as the endpoint already required). Web 2026-11-30 (slice 11a-2 web stage): `/reportes/centro-de-control` ("Centro de control" in "Reportes", `report.read`): "Períodos {año}" (each month's state, "Cerrado el {fecha}", "{n} documentos impiden el cierre" linking to `/contabilidad/periodos?anio=`; "—" for an open month with nothing holding it; a year not opened says so), "Verificación semanal de saldos" (its status as a tag, "Última ejecución", "{n} saldos revisados", a warning banner when `stale`, "Aún no se ha ejecutado" when `null`), "Documentos en espera" (each count, "Ninguno" at 0, the oldest date, and the lists of UC-REP-004's lines); each section shown only when the answer has it; "Imprimir" through the reports' print layout (the overview applies the common print to this page; step 5 names no button), no CSV; e2e TC-REP-006-01 in `web/e2e/reporting.controls.spec.ts`. As built beyond the text: "Al {fecha}" as the subtitle and the print range; "Ver períodos" in the periods' head; "La verificación corre cada domingo; todavía no hay una ejecución para la empresa." when the check never ran; the subjects read "Proveedores en aprobación", "Clientes en aprobación", "Órdenes de compra en aprobación", "Pagos por aprobar" and "Traslados por autorizar"; the DTE row counts rows, with "En {n} lotes importados desde el {fecha}" under it; "Documentos en espera" is left out when the answer has none of its sections. Departures: the DTE line links the import list from the window's first day (`?desde=`) and before it (`?hasta=`), not each batch, since `dteBatches` carries counts and no batch ids; each approval subject opens its approval list: suppliers and customers their approvals screen ("Por revisar" first), purchase orders both pending statuses (`?estado=PENDIENTE_REVISION,PENDIENTE_AUTORIZACION`), payments `PENDIENTE_APROBACION`, transfers `PENDIENTE`. The e2e spec patches the real answer with `page.route` for two states the e2e stack cannot reach: a run of the weekly check (it runs only on its Sunday schedule) and a sale pending certification (the simulated certifier certifies every sale at once). Backend implemented (2026-11-30, slice 11a-2 stage 2: `reporting.rep.ControlsService`, `GET /api/v1/reports/controls`; the periods' holds from `ledger.api.PeriodHolds`, the period close's own holders; the last run of `balance_check_run` read directly; the open rounds from `approval.api.Approvals.open`, not cut by segregation; api tests TC-REP-006-02..06 in `rep.ControlsApiTest`, the check's states as stored runs (its ledger half, TC-REP-006-03, is `BalanceDatabaseTest`, stage 1), stale just under and just over eight days; the plan in "Entities"). Designed 2026-11-30 (slice 11a-2); `balance_check_run` built with stage 1. Slice 14a stage 3 (2026-12-10): the subject `SAT_PAYMENT` among the approvals, backend implemented (tests `ControlsApiTest`), its web link and label (the screen at stage 4) |
| UC-REP-007 | Implemented (backend and web). Slice 18d: each month's `budget` and A3 designed 2026-12-08 (stage 1), backend implemented 2026-12-08 (stage 2: the version in force's lines read once in the request's snapshot, `rep.BudgetReads`, gated by `rep.Part.BUDGET_FIGURES`; TC-REP-007-10 and TC-REP-007-11 in `rep.BudgetBesideActualApiTest`), drawn by the card since stage 3 (UC-REP-003, UC-REP-005). Revision of slice 18b designed 2026-12-08: built in its stages 2 (backend) and 3 (web); its backend built 2026-12-08 (stage 2: `grossProfit` and `operatingResult` on each month and in the totals; TC-REP-007-12 in `rep.BusinessLineMatrixApiTest`). Fix round of slice 11b (2026-12-01): step 5's tag "Preliminar" from `preliminary` (parity C5, the coordinator's decision; TC-REP-003-12, TC-REP-005-07); TC-REP-007-05 reads February at its last day, so both months come from their stored balances (parity C1); the service's own guard on a date after today answers `400 QUERY_PARAM_INVALID` like `RepQuery.asOf` (security I3). Web 2026-12-01 (slice 11b stage 2): step 5 is the card of UC-REP-003 and UC-REP-005, `bba-monthly-card` (`web/projects/areas/reporting/src/dashboards/monthly-card.ts`) through `DashboardsApi.monthly`, tested through their pages (TC-REP-003-12, TC-REP-005-07); A1's empty text through the chart's `emptyTitle`; the month cut by `asOf` is "dic*" on the axis with "*dic: hasta el 1" in the caption (stage 3, `axisLabels` of `bba-column-chart`). Backend 2026-12-01 (slice 11b: `reporting.rep.MonthlyResultsService`, `GET /api/v1/reports/monthly-results`; api tests TC-REP-007-01..09 in `rep.MonthlyResultsApiTest`; at volume 31.1 ms at a mid-December date and 33.6 ms at December 31, medians, "Entities", "Slice 11b"; "As built" under the use case). Designed 2026-12-01 (slice 11b, the user's approval of 2026-12-01; the parameter `asOf` the coordinator's call): the income statement's own computation month by month (BR-REP-011); its charts are UC-REP-003's and UC-REP-005's |
| UC-REP-020 | Implemented: backend 2026-12-08 (T-PRICE stage 3: `sales.api.SaleLineFacts`, `JdbcSaleLineFacts`, `reporting.rep.ProductProfitService`, `ProductProfitApiTest`); web 2026-12-08 (the tab "Márgenes por familia" of "Fijación de precios", `?vista=familias`, `family-margins.ts`; the target margin and "Revisar artículos" to UC-INV-041) |
| UC-REP-021 | Implemented: backend 2026-12-08 (T-PRICE stage 3, with UC-REP-020); web 2026-12-08 (the tab "Rentabilidad ABC", `?vista=abc`, `abc-profitability.ts`, labelled "Sin notas de crédito"); the grouping by the customer's segment waits for T-AR |
| UC-REP-010 | Implemented (backend and web). Web 2026-12-08 (slice 18c stage 5): "Presupuestos", `/reportes/presupuestos` (`budgets/budgets-page.ts`, `budget.read`; the menu entry closes Reportería, `group: 'reports'`, V231 having none), the year and a status in the URL (`?anio=&estado=`; with a status and no year it opens the current year, or the next one when only the next has a version in that state: UC-REP-004's link), the summary "Vigente" and "Original" ("Sin presupuesto aprobado para {año}"), the versions with their tags (`components.md`, tone table, "Budget version"), and "Nuevo presupuesto" or "Modificar presupuesto" (with its reason) for `budget.prepare` in the current or the next year with none in the works; the account card reads it with `accountId` (UC-COA-003 A1). Backend implemented (2026-12-08, slice 18c stages 2 and 4: `reporting.rep.BudgetService`, `BudgetController`, migration `rep_budget_version`). TC-REP-010-01 and TC-REP-010-02 (an approved version) in `BudgetRoundApiTest`, the rounds written as the owner. Designed 2026-12-08, slice 18c |
| UC-REP-011 | Implemented (backend and web). Web 2026-12-08 (slice 18c stage 5): the version's page `/reportes/presupuestos/{id}` (`budgets/budget-version-page.ts`): its data, the rounds as `bba-stepper`, the grid by section with "Anual", the twelve months, each section's total and "Original anual" when the version is not the original; the closed months of a modification marked and fixed (BR-REP-018); "Descargar CSV" and "Imprimir" through `bba-report-header` (its `CsvRequest` now takes a whole path outside `/api/v1/reports/`). Backend implemented (2026-12-08, slice 18c stages 2 and 4: `reporting.rep.BudgetService`, `BudgetController`, migration `rep_budget_version`; `rounds` from `Approvals.history` of the `BUDGET` subject since stage 4). TC-REP-011-01 and TC-REP-011-02 in `BudgetRoundApiTest`, the rounds written as the owner. Designed 2026-12-08, slice 18c |
| UC-REP-012 | Implemented (backend and web). Web 2026-12-08 (slice 18c stage 5): "Nuevo presupuesto" and "Modificar presupuesto" on the year's page, one `Idempotency-Key` per intention; e2e TC-REP-012-01 (`web/e2e/reporting.budget.spec.ts`). Backend implemented (2026-12-08, slice 18c stage 2: `reporting.rep.BudgetService`, `BudgetController`, migration `rep_budget_version`). TC-REP-012-03 and the part of TC-REP-012-04 with a version in approval in `BudgetRoundApiTest`, the rounds written as the owner. Designed 2026-12-08, slice 18c |
| UC-REP-013 | Implemented (backend and web). Web 2026-12-08 (slice 18c stage 5): the draft's grid for its creator ("Agregar cuenta" with the active budgetable posting accounts of families 4 to 6 read through UC-COA-002, "Repartir en partes iguales", "Quitar", "Guardar" with the version on screen as `If-Match`); a line whose months do not add up to its annual amount is marked and nothing is sent, a line with its annual amount and no month typed gets its equal parts on screen before the save, and a new line of a modification keeps the closed months at 0; e2e TC-REP-013-01. Backend implemented (2026-12-08, slice 18c stage 2: `reporting.rep.BudgetService`, `BudgetController`, migration `rep_budget_version`). TC-REP-013-06 and the round's parts of TC-REP-013-05 and TC-REP-013-07 in `BudgetRoundApiTest`, the rounds written as the owner. Designed 2026-12-08, slice 18c |
| UC-REP-014 | Implemented (backend and web). Web 2026-12-08 (slice 18c stage 5): "Enviar a aprobación" on the version's page, off while the grid has unsaved changes; e2e within TC-REP-012-01. Backend implemented (2026-12-08, slice 18c stage 4: `reporting.rep.BudgetService`, `BudgetController`, `BudgetApprovalPlans`, the engine's subject `BUDGET` (migration `apr_budget_subject`); `POST /api/v1/budget-versions/{id}/submit`, `submitBudgetVersion`). TC-REP-014-01..05 in `rep.BudgetDecisionApiTest`. Designed 2026-12-08, slice 18c |
| UC-REP-015 | Implemented (backend and web). Web 2026-12-08 (slice 18c stage 5): "Aprobar" for `budget.approve`, disabled with "Usted envió esta versión…" for its submitter; e2e TC-REP-015-01, reached from "Por atender". Departure from the test case: the submitter who sees the buttons disabled is `admin@`, not `contador@`, who holds no `budget.approve` and so sees no button (UC-REP-011 step 4). Backend implemented (2026-12-08, slice 18c stage 4: `reporting.rep.BudgetService`, `BudgetController`, `BudgetApprovalPlans`, the engine's subject `BUDGET` (migration `apr_budget_subject`); `POST /api/v1/budget-versions/{id}/approve`, `approveBudgetVersion`). TC-REP-015-02..06 in `rep.BudgetDecisionApiTest`; TC-REP-015-06 breaks as the owner role the engine's `BUDGET` round (two steps, a validation, a withdrawal) and a version set `EN_APROBACION` with no round, another version's round or a closed one, the other transitions being TC-REP-013-07's. Designed 2026-12-08, slice 18c |
| UC-REP-023 | Implemented (backend and web). Web 2026-12-08 (slice 18c stage 5): "Descartar" on a draft for its creator or a holder of `budget.approve`, confirmed ("Conservar borrador"). Backend implemented (2026-12-08, slice 18c stage 2: `reporting.rep.BudgetService`, `BudgetController`, migration `rep_budget_version`). The part of TC-REP-023-02 with a version in approval or approved in `BudgetRoundApiTest`, the rounds written as the owner. Designed 2026-12-08, slice 18c; split from the list's UC-REP-013, one operation per use case |
| UC-REP-024 | Implemented (backend and web). Web 2026-12-08 (slice 18c stage 5): "Rechazar" with a required reason (at most 500 characters), disabled for the submitter. Backend implemented (2026-12-08, slice 18c stage 4: `reporting.rep.BudgetService`, `BudgetController`, `BudgetApprovalPlans`, the engine's subject `BUDGET` (migration `apr_budget_subject`); `POST /api/v1/budget-versions/{id}/reject`, `rejectBudgetVersion`, body `BudgetRejectRequest`). TC-REP-024-01 and TC-REP-024-02 in `rep.BudgetDecisionApiTest`. Designed 2026-12-08, slice 18c; split from the list's UC-REP-015, one operation per use case |
| UC-REP-016 | Implemented (backend and web). Backend 2026-12-08 (slice 18d stage 2: `reporting.rep.BudgetExecutionService`, `BudgetExecutionExport` and `BudgetExecutionController` in `rep/BudgetExecution.kt`; `budget.read` by the annotation and `report.read` checked first in the controller, before the parameters; the sections cut by `fin.IncomeSection`, the income statement's classifier, which `StatementService.income` and 18c's `BudgetSection` now use too; api tests TC-REP-016-02..10 in `rep.BudgetExecutionApiTest`). Web 2026-12-08 (stage 3): "Presupuesto y ejecución" in Reportería after "Presupuestos" (`budget.read` with `report.read`, the route guarded by both), `budget-execution/budget-execution-page.ts`, as "Web of slice 18d" says; e2e TC-REP-016-01 in `web/e2e/reporting.budget-execution.spec.ts`, with TC-REP-005-08 and TC-REP-003-13, the three making the current year's modification through the API. |
| UC-REP-008 | Implemented (backend and web). Web 2026-12-09 (slice 18b stage 3): "Panel de control" at `/tableros/panel-de-control` in the boards' frame (`PanelPage`, `boards.routes.ts`, `report.read`), the year and an optional month; e2e TC-REP-008-01, TC-REP-008-08. Backend implemented 2026-12-08 (slice 18b stage 2: `reporting.rep.PanelService`, `GET /api/v1/reports/panel`; the range of BR-REP-024 by `rep.BoardRange`, the figures by `rep.BoardFigures` over `FinData.balancesBetween` and the statements' own cuts; the counts of BR-REP-012 by `PanelService`'s statements and `audit.api.AuditCounts` (the audit log's owner counts its critical events); api tests TC-REP-008-02..07 in `rep.BoardsApiTest`, the parts' gates in `rep.DashboardGatesApiTest`; the plans in "Entities"). Designed 2026-12-08 (slice 18b stage 1) |
| UC-REP-009 | Implemented (backend and web). Web 2026-12-09 (slice 18b stage 3): "Gerencia" at `/tableros/gerencia` in the boards' frame (`ManagementPage`, `boards.routes.ts`, `report.read`), the year and an optional month; e2e TC-REP-009-01. Backend implemented 2026-12-08 (slice 18b stage 2: `reporting.rep.ManagementService`, `GET /api/v1/reports/management`; the range of BR-REP-024 by `rep.BoardRange`, the figures by `rep.BoardFigures` over `FinData.balancesBetween` and the statements' own cuts; the receivables and payables through `sales.api.ReceivablesTotal` and `purchasing.api.PayablesTotal`, which count every supplier whatever its origin (slice T-SUP); api tests TC-REP-009-02..06 in `rep.BoardsApiTest`; the plans in "Entities"). Designed 2026-12-08 (slice 18b stage 1) |
| UC-REP-018 | Implemented (backend and web). Web 2026-12-09 (slice 18b stage 3): the business-line matrix with its column "Total" and "Descargar CSV" at `/tableros/lineas-de-negocio` in the boards' frame (`MatrixPage`, `boards.routes.ts`, `report.read`), the year and an optional month; e2e TC-REP-018-01. Backend implemented 2026-12-08 (slice 18b stage 2: `reporting.rep.BusinessLineMatrixService`, `GET /api/v1/reports/business-line-matrix`; the range of BR-REP-024 by `rep.BoardRange`, the figures by `rep.BoardFigures` over `FinData.balancesBetween` and the statements' own cuts; its CSV by `rep.BusinessLineMatrixExport`; the table by business line of the boards is the matrix cut to five figures (`byLine`); api tests TC-REP-018-02..08 in `rep.BusinessLineMatrixApiTest`; the plans in "Entities"). Designed 2026-12-08 (slice 18b stage 1) |
| UC-REP-025 | Implemented, 2026-12-11 (slice 14g stage 2: `reporting.rep`, `TreasuryTray.kt` (`TreasuryTrayService`), `TreasuryPlanningController`; TC-REP-025-01..03 and, since the merge of slice 14e, TC-REP-025-05 and TC-REP-025-06 in `rep.TreasuryTrayApiTest`); web implemented 2026-12-11 (stage 3: the `treasury` area's "Bandeja de Tesorería", `planning/tray-page.ts`, route `/tesoreria/bandeja`, menu entry `treasury-tray`; e2e `treasury.cash-flow-plan.spec.ts`). Designed 2026-12-11, slice 14g |
| UC-REP-027 | Implemented, 2026-12-11 (slice 14g stage 2: `reporting.rep`, `CashFlowProjection.kt` (`CashFlowProjectionService`), `TreasuryPlanningController`; TC-REP-027-01..07 in `rep.CashFlowProjectionApiTest`; the volume plan in `rep.CashFlowProjectionPlanTest`); web implemented 2026-12-11 (stage 3: the `treasury` area's "Flujo de caja histórico y proyectado", `planning/projection-page.ts` with `commitment-dialog.ts` and `plan-dialogs.ts`, route `/tesoreria/flujo-de-caja`, rail entry `cash-flow` in place of its "Próximamente"; e2e `treasury.cash-flow-plan.spec.ts`). Designed 2026-12-11, slice 14g |
| UC-REP-028 | Implemented, 2026-12-11 (slice 14g stage 2: `reporting.rep`, `CashFlowProjectionService.items`, `TreasuryPlanningController`; TC-REP-028-01, TC-REP-028-02 in `rep.CashFlowProjectionApiTest`); web implemented 2026-12-11 (stage 3: the `treasury` area's "Flujo de caja histórico y proyectado", `planning/projection-page.ts` with `commitment-dialog.ts` and `plan-dialogs.ts`, route `/tesoreria/flujo-de-caja`, rail entry `cash-flow` in place of its "Próximamente"; e2e `treasury.cash-flow-plan.spec.ts`). Designed 2026-12-11, slice 14g, split from UC-REP-027 |
| UC-REP-026 | Implemented (backend and web), 2026-12-11 (slice 14f stage 4: `reporting.rep`, `VatWithheldReport.kt` (`VatWithheldService`, `VatWithheldExport`, `VatWithheldController`), `RepQuery.yearMonth`; TC-REP-026-01, TC-REP-026-02 in `rep.VatWithheldApiTest`; the page `/reportes/retenciones-iva-recibidas`, `vat-withheld/`, TC-REP-026-03 in `rep.vat-withheld.spec.ts`) |

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-REP-001, UC-REP-002, UC-REP-005, UC-REP-006, UC-REP-007, UC-REP-008, UC-REP-009, UC-REP-010..016, UC-REP-018, UC-REP-020, UC-REP-021, UC-REP-023, UC-REP-024, UC-REP-025, UC-REP-026, UC-REP-027, UC-REP-028 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-REP-001..009, UC-REP-010..016, UC-REP-018, UC-REP-020, UC-REP-021, UC-REP-023, UC-REP-024, UC-REP-025, UC-REP-026, UC-REP-027, UC-REP-028 |
| `INT_ROW_MISMATCH` | 422 | UC-REP-001 (TC-REP-001-12: `field` `dteType`, raised by UC-INT-004) |
| `PAY_VAT_CREDIT_NOT_ALLOWED` | 422 | UC-REP-001 (TC-REP-001-08: `dteType` `FPEQ`, raised by UC-PAY-003) |
| `VALIDATION_FAILED` | 400 | UC-REP-001 (TC-REP-001-07, raised by UC-PAY-003); UC-REP-012, UC-REP-013, UC-REP-024 |
| `FIN_EXPORT_TOO_LARGE` | 422 | UC-REP-001 |
| `PAGE_SIZE_INVALID` | 400 | UC-REP-001, UC-REP-025 |
| `QUERY_PARAM_INVALID` | 400 | UC-REP-001..009, UC-REP-010, UC-REP-016, UC-REP-018, UC-REP-020, UC-REP-021, UC-REP-025, UC-REP-026, UC-REP-027, UC-REP-028 |
| `APR_SEGREGATION_OF_DUTIES` | 422 | UC-REP-004 (TC-REP-004-02: the step a count leaves out, raised by UC-SUP-006); UC-REP-015 E1, UC-REP-024 E1 |
| `REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` | 422 | UC-REP-013 |
| `REP_BUDGET_EMPTY` | 422 | UC-REP-014 |
| `REP_BUDGET_MONTHS_MISMATCH` | 422 | UC-REP-013 |
| `REP_BUDGET_NOT_DRAFT_CREATOR` | 403 | UC-REP-013, UC-REP-014, UC-REP-023 |
| `REP_BUDGET_PAST_MONTH_CHANGED` | 422 | UC-REP-013, UC-REP-014, UC-REP-015 |
| `REP_BUDGET_STATUS_INVALID` | 409 | UC-REP-013, UC-REP-014, UC-REP-015, UC-REP-023, UC-REP-024 |
| `REP_BUDGET_VERSION_OPEN` | 409 | UC-REP-012 |
| `REP_BUDGET_YEAR_INVALID` | 422 | UC-REP-012..015 |
| `RESOURCE_NOT_FOUND` | 404 | UC-REP-011, UC-REP-013..015, UC-REP-023, UC-REP-024 |
| `SORT_FIELD_INVALID` | 400 | UC-REP-010, UC-REP-025 |
| `VERSION_CONFLICT`, `VERSION_REQUIRED` | 412, 428 | UC-REP-013..015, UC-REP-023, UC-REP-024 |
| `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS` | 422, 409 | UC-REP-012 |
| `PER_DOCUMENTS_PENDING` | 409 | UC-REP-006 (TC-REP-006-02: a period whose `holds` is above 0, raised by UC-PER-003) |

No new code: the books' codes serve both; the codes the changes to UC-PAY-003 and UC-INT-004 raise are theirs, with a new `params` value each (`ERROR_CODES.md`). Slice 11a-2 adds none either: its four reads refuse only a parameter (`QUERY_PARAM_INVALID`) and, for the board and the control centre, the missing `report.read`; a hidden tile, line or section is `null`, not an error (BR-REP-008). Slice 11b adds none: UC-REP-007 refuses a parameter (`QUERY_PARAM_INVALID`) and the missing `report.read`, as the board does.

Slice 18b adds no code: its five boards refuse only a parameter (`QUERY_PARAM_INVALID`, BR-REP-024) and, but for UC-REP-003, the missing `report.read`; a part the session may not read is `null` (BR-REP-008).

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `report.read` | UC-REP-026 and its CSV (slice 14f); UC-REP-020, UC-REP-021 (with `stock_cost.read`, T-PRICE stage 3); UC-REP-001, UC-REP-002, and their CSV downloads; since slice 18b UC-REP-008, UC-REP-009 and UC-REP-018 (and its CSV), each part also by its own code (BR-REP-008), and in UC-REP-003 `results` and `byLine`; UC-REP-005, UC-REP-006, UC-REP-007 (since slice 11b, the card "Ventas y resultado por mes" of "Inicio ejecutivo" and of the board); the tiles `results` and `liquidity` of UC-REP-003, and in it `cashAndBanks` (with `bank.read`) and `inventory` before today (with `stock.read` and `stock_cost.read`); UC-REP-016 with `budget.read` (slice 18d) | `ADMIN`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR` |
| `budget.read` | UC-REP-010, UC-REP-011 (and its CSV), UC-COA-003's card amount; the `BUDGET` subject of UC-REP-006 (slice 18c); UC-REP-016 (with `report.read`, and its CSV), UC-REP-005's `budget` and UC-REP-007's `budget` (slice 18d) | `ADMIN`, `CONTADOR`, `FIN_GER`, `AUDITOR` |
| `budget.prepare` | UC-REP-012, UC-REP-013, UC-REP-014, UC-REP-023 (the draft's creator only, BR-REP-016) | `ADMIN`, `CONTADOR` |
| `budget.approve` | UC-REP-015, UC-REP-024; the discard of another person's draft (UC-REP-023); UC-REP-004's line `BUDGET_APPROVAL` (with `budget.read`) | `ADMIN`, `FIN_GER` |
| `cash_flow_plan.read` | UC-REP-027, UC-REP-028 (slice 14g; the code is treasury's, `PERMISSIONS.md`, "TRE") | `ADMIN`, `TESORERIA`, `CONTADOR`, `FIN_GER` |
| none (`@AuthenticatedOnly`), slice 14g | UC-REP-025: each kind by its document's read code (`payment.read`, `advance.read`, `receipt.read`, `cash.read`, `bank.read`), `403` with none (BR-TRE-025) | every profile holding one of them |
| none (`@AuthenticatedOnly`) | UC-REP-003, UC-REP-004: every signed-in user; each tile, line or section by the code that shows its data, the tables of UC-REP-003 ("The tiles"), UC-REP-004 ("The lines") and UC-REP-006 (BR-REP-008) | every profile |

The internal number's link to the invoice (UC-REP-001) is shown only for `supplier_invoice.read`, which every seeded profile holding `report.read` holds (`PERMISSIONS.md`, "Seeded profiles"). `report.read` itself shows suppliers' NITs, legal names and invoice numbers (the purchases book) and dimension values' codes and names (the result by dimension) to whoever holds it, even without `supplier_invoice.read`, `supplier.read` or `dimension.read` (the user, 2026-11-30, L3 of the security review of slice 11a-1; `PERMISSIONS.md`). No new permission. Audit actions written: `report.export` (`UseCase-FIN.md`, "Common to every report").

Slice 11a-2 adds no permission (`PERMISSIONS.md`, "REP"), nor does slice 11b: UC-REP-007 is `report.read`, the code of the year's results it breaks down by month (BR-REP-008: the books' figures). The home page answers every signed-in user; what each part needs is in its use case. Three choices go beyond the user's list, accepted as the coordinator's calls (2026-11-30): the inventory value needs `stock_cost.read` besides `stock.read`, the code that shows every stock value; the payables before today need `payment.read` too; and the control centre's sections are each cut by their own code under `report.read`, so a `TESORERIA` user does not see the periods and a `CONTADOR` user does not see the bank statements (BR-REP-008). The user's decisions of 2026-11-30 (security review of slice 11a-2, L1): the stock's value before today needs `report.read` too; "Caja y bancos" needs `report.read` as well as `bank.read` (the coordinator's reading of L1: nothing widened); the periods' holds are shown only in the control centre, under `report.read`. What still goes beyond a source screen is named in BR-REP-008.

Slice 18b adds no permission either: the three new boards are `report.read`, the code of the books' figures they show; the Panel's counts are shown by the read codes of what they count (`journal.read`, `sale.read`, `stock.read`, `audit.read`, BR-REP-012), and cash, receivables and payables keep their 11a-2 gates (BR-REP-008).
