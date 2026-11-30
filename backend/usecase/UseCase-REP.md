# UseCase-REP

## Module Overview

Management and tax reporting that is not one of the formal books and statements of `UseCase-FIN.md`. Every use case is a read. Backend module `reporting`, package `com.bbacore.reporting.rep`; web area `reporting`, menu group "Reportes": `/reportes/libro-de-compras` ("Libro de compras", UC-REP-001) and `/reportes/resultado-por-dimension` ("Resultado por dimensión", UC-REP-002; the menu entries "Resultado por región" and "Resultado por línea de negocio" open it with `?tipo=regions` or `?tipo=business-lines`). The module reads the tables of the modules below it with its own read-only SQL and writes none of them (`backend/CLAUDE.md`, "Modules": `reporting` only reads the modules below it).

Written 2026-11-28, slice 11a-1 (user, 2026-11-28): UC-REP-001, the purchases book, and UC-REP-002, the result by dimension. `UseCase-FIN.md`, "Common to every report", applies to both: the CSV through `Accept: text/csv`, the print layout, `report.export`, and the common error flows (`AUTH_FORBIDDEN` with `report.read`, `QUERY_PARAM_INVALID`).

**Why `reporting` serves the purchases book.** The precedent is the sales book. UC-SAL-005 is written in `UseCase-SAL.md`, but `reporting` serves it: it reads the `sale` table directly (`reporting.fin.SalesBook`), and its api tests live there. The inventory book (UC-INV-007) works the same way. The purchases book follows them. It reads `supplier_invoice` and `supplier_invoice_line` directly; the supplier's NIT and name are the invoice's copies (D3), so it does not read `supplier`. It needs no `purchasing.api` (the edge `reporting` → `purchasing` is in the module table; reads only). Its id is UC-REP-001 because this slice opens the module's file. The sales book keeps UC-SAL-005: ids are never moved.

Not written yet, with where each belongs:

- Slice 11a-2: the home dashboard that merges the prototype's Inicio Ejecutivo, Panel de Control and Gerencia, the board view (Junta Directiva) and the control centre. Each waits until every KPI it shows has a written definition (user, 2026-11-28).
- Deferred by the user (2026-11-28), with no slice yet: charts (a chart library is not chosen), the cash flow statement (the prototype's reads legacy cash accounts that the V41 chart does not have, BR-TRE-001), budgets, profitability by customer (the prototype's is a static list), and the five-year comparison (no data before 2026-01-01).
- The legal folios: the folios SAT authorises for the purchases and sales books (SAT-7121) and those the Registro Mercantil authorises for the commercial books. They wait for the law to be researched (BR-REP-001, BR-REP-002). Until then each book's print shows its page numbers.
- A comparison of the purchases book with the DTEs received from SAT (the V46 note at L12319): later. The received DTEs are `integrations`' (UC-INT-001..006), and a DTE row already records which invoice recorded it.
- The balance sheet and the changes in equity by dimension (the rest of the review's P8, which the user moved to increment 11 on 2026-11-20): slice 11a-2 (user, 2026-11-28). UC-REP-002 answers the result by dimension.
- Stock alerts across the company and their notification (`UseCase-INV.md`): slice 11a-2, if a KPI definition names them (user, 2026-11-28).
- The control centre (`controlCenter` L5350) belongs here, in slice 11a-2: it reads the other modules' states, like the dashboards (the coordinator's call, 2026-11-28; the prototype map had it under the audit log's prefix).

## Entities

Read only. No table of this module.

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

## Actors

| Actor | Description |
|---|---|
| Books reader | A user whose profile grants `report.read`: `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR`, `ADMIN` (`PERMISSIONS.md`), the holders of the sales book (UC-SAL-005) |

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
| Column IDP, always "—" (L5281) | none | deferred: the accountant's answer a-13 (BR-TAX-024): no invoice records IDP. A received DTE with IDP is not recorded (UC-INT-003), and UC-PAY-003 has no IDP line |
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

**Dashboards and deferred reports** (`docs/prototype-map.md`), for the record. Each waits for a named slice:

| Prototype (element and line) | Here | Status |
|---|---|---|
| Inicio Ejecutivo `homeExecutive` L5624, Panel de Control L3035, Gerencia L5585 | none | deferred: 11a-2, one home dashboard, once each KPI has a written definition (user, 2026-11-28) |
| Junta Directiva L4804 | none | deferred: 11a-2, the board view (user, 2026-11-28) |
| Centro de Control `controlCenter` L5350 | none | deferred: 11a-2, the control centre, in reporting: it reads the other modules' states, like the dashboards (user and coordinator, 2026-11-28) |
| Rentabilidad por Cliente `rbView` L4800 (a static list) | none | deferred: by the user, 2026-11-28 (no slice) |
| Flujo de Efectivo `cashFlowView` L3829 | none | deferred: by the user, 2026-11-28 (no slice; legacy cash accounts, BR-TRE-001) |
| Budgets (`presupuestos` L4293, `bbafBudget` L4104; the account's "Presupuesto anual", UseCase-COA.md) | none | deferred: by the user, 2026-11-28 (no slice) |
| Charts in the dashboards | none | deferred: by the user, 2026-11-28 (a chart library is not chosen) |
| A five-year comparison | none | deferred: by the user, 2026-11-28 (no data before 2026-01-01) |

---

## Use Cases by Actor

### Books reader Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-REP-001 | Purchases book of a month | `GET /api/v1/reports/purchase-book` | `report.read` | BR-REP-002, BR-REP-004, BR-PAY-008, BR-APR-005 |
| UC-REP-002 | Result by dimension for a range of months | `GET /api/v1/reports/results-by-dimension` | `report.read` | BR-REP-005, BR-FIN-001, BR-FIN-004, BR-FIN-007, BR-DIM-002, BR-ORG-001, BR-APR-005 |

---

## Use Cases

### UC-REP-001: Purchases book of a month

**Goal:** The accountant reads, prints or downloads the month's purchases book: every live supplier invoice of the month with its bases, its IVA and its total, and the month's summary.

**Description:** For one month, lists the supplier invoices that are `CONTABILIZADA` and dated in the month (BR-REP-004). A voided invoice (`ANULADA`) is left out (user, 2026-11-28). An invoice falls in the month of its invoice date, the DTE's date, not of its recording or its stock date (BR-INV-011). Rows come in chronological order: the invoice date ascending, then the internal number (`CMP-YYYY-NNNNNN`), then `id`.

Each row shows:
- the document: the DTE's type as the invoice stores it (D1; marked when the migration inferred it), series and number, and the internal number;
- the supplier: its NIT and legal name as the invoice copied them at recording (D3);
- the amounts: the bases of the goods lines (`INVENTARIO`), the services lines (`GASTO`) and the fixed-asset lines (`ACTIVO_FIJO`, a field of its own in the API and the CSV, shown under "Compras" on screen until a-24, D2), the IVA, the amount that gives no credit, the small taxpayer's amount, and the total.

The amounts as the invoice stores them (BR-PAY-008):

- **With IVA credit** (`vat_credit` true): each kind's base is the sum of its lines' `base`, `vat` is the invoice's `vat_total`, and `noCredit` and `smallTaxpayer` are 0.
- **Without IVA credit** (`vat_credit` false; D4): the IVA is part of the cost (BR-PAY-008), so the invoice's `total` goes in one place: `smallTaxpayer` when its type is `FPEQ`, else `noCredit`. The three bases and `vat` are 0, as the sales book's exempt sale has bases of 0 and its total in `exempt`.
- **Every row:** `goodsBase + servicesBase + fixedAssetsBase + vat + noCredit + smallTaxpayer = total`.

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

**Rules:** BR-REP-002, BR-REP-004, BR-PAY-008, BR-PAY-009, BR-INT-005, BR-TAX-006, BR-APR-005

**Prototype:** `purchaseBook` L5272, `purchaseBookRender` L5277 (rows L5279-5281, columns L5283, footer L5285; wrapper L6091-6092). Deliberate differences: the parity table "Libro de Compras".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Libro de compras"; the current month is chosen |
| 2 | Web | Sends `GET /api/v1/reports/purchase-book?year=2026&month=11` |
| 3 | System | Validates the parameters. In one read-only transaction (one snapshot), reads the tenant's live invoices of the month through `supplier_invoice_date_idx`, one page plus one row. Each comes with its lines' bases summed by kind, its DTE type and its supplier's copied NIT and name. Aggregates the month's summary in SQL over all of them |
| 4 | System | Answers `200` with the rows, `summary` and `preliminary: true` |
| 5 | Web | Shows "Libro de compras" with the tag "Preliminar", the pickers "Año" and "Mes" (`?anio=&mes=&pagina=`), and a strip with the month's count of documents, IVA and total (shown in the empty month too, A2). Then the table: Fecha, Tipo Doc., Serie, Número, Interno (CMP, a link to the invoice for `supplier_invoice.read`), NIT, Proveedor, No genera crédito, Peq. contrib., Compras (goods and fixed assets, D2), Servicios, IVA, Total. An inferred type shows an asterisk, with the footnote "* Tipo de DTE inferido al migrar; verifíquelo contra el DTE" under the table. An amount of 0 shows as "—". The footer reads "TOTALES · {n} DOCUMENTOS" with the column totals. "Imprimir" and "Descargar CSV". The heading "REGISTRO DE COMPRAS", "OPERACIÓN DEL MES · {01/MM/AAAA} AL {fin}" and "PRELIMINAR" are the print layout's (A3), not the screen's |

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
| 2 | System | Answers the whole month as `libro-de-compras-<año>-<mes>.csv` in the common format (Spanish headers, amounts as decimal text, the formula guard on text cells; "Activos fijos" and "Tipo inferido" (Sí / No) as columns of their own), with a first row "PRELIMINAR" while `preliminary`, then the header (Fecha, Tipo Doc., Tipo inferido, Serie, Número, Interno, NIT, Proveedor, No genera crédito, Peq. contrib., Compras, Activos fijos, Servicios, IVA, Total; "Compras" the goods only, the fixed assets in their own column), and the summary as one last row "Totales" with "{n} documentos" under Proveedor, and writes `report.export` |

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
- **Row:** `{ invoiceId, invoiceDate, dteType, dteTypeInferred, dteSeries, dteNumber, number, supplierNit, supplierName, vatCredit, goodsBase, servicesBase, fixedAssetsBase, noCredit, smallTaxpayer, vat, total }`, amounts in cents; `supplierNit` and `supplierName` the invoice's copies; no supplier id (removed in the fix round of slice 11a-1, the user's decision on L3 of its security review, 2026-11-30: the screen never read it, and the sales book's row carries no customer id either). Each row satisfies `goodsBase + servicesBase + fixedAssetsBase + vat + noCredit + smallTaxpayer = total`.
- **`summary`:** `{ documentCount, goodsBase, servicesBase, fixedAssetsBase, noCredit, smallTaxpayer, vat, total }` over the whole month, in every page.
- **`preliminary`:** `true` until a-24 is answered.
- **Counts:** `summary` counts and sums the month's documents with an aggregate. It is justified: one month of one company, bounded (hundreds of rows), read when a person opens the book (`db/CLAUDE.md`, "Counters", rule 5). The rows are `hasNext`.

**Sample Response** `200`, shortened to one row

```json
{ "year": 2026, "month": 11, "preliminary": true,
  "items": [ { "invoiceId": "0193d0a1-…", "invoiceDate": "2026-11-12", "dteType": "FACT", "dteTypeInferred": false, "dteSeries": "A1B2C3D4", "dteNumber": "1234567890",
               "number": "CMP-2026-000041", "supplierNit": "12345678", "supplierName": "Distribuidora del Norte, S.A.",
               "vatCredit": true, "goodsBase": 100000, "servicesBase": 25000, "fixedAssetsBase": 0, "noCredit": 0, "smallTaxpayer": 0,
               "vat": 15000, "total": 140000 } ],
  "summary": { "documentCount": 1, "goodsBase": 100000, "servicesBase": 25000, "fixedAssetsBase": 0, "noCredit": 0, "smallTaxpayer": 0, "vat": 15000, "total": 140000 },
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
| TC-REP-001-14 | The form's type (UC-PAY-003 on screen) | A `PEQUENO` supplier and a `GENERAL_12` one | Open "Registrar factura" with each; with the second choose "Factura pequeño contribuyente" | "Tipo de DTE" preselected "Factura pequeño contribuyente", then "Factura"; choosing the small taxpayer's turns "Crédito fiscal IVA" off and disables it | The invoice's page shows the type | e2e |

---

### UC-REP-002: Result by dimension for a range of months

**Goal:** The finance manager sees how much each region, branch, cost centre, business line or project earned and spent in a range of months, and its share of the income.

**Description:** For a kind of dimension and a range of whole months of one fiscal year (BR-FIN-007), the system reads the journal lines of the range on accounts of families 4, 5 and 6, posted and voided alike (BR-FIN-001: an entry and its reversal net to zero, as in the stored balances). It sums them by the line's value of the kind; for `regions` that is the region of the line's branch (BR-ORG-001).

Each row's columns are sums of the sections of BR-FIN-004 for its lines (Claude's choice, for the accountant with BR-FIN-004):

| Column | Sections of UC-FIN-004 | Sign |
|---|---|---|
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
| Trigger | Opens Reportes, Resultado por región (or por línea de negocio, which opens the same screen with that kind), changes the kind or the range |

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
| 6 | Web | Shows the kind picker, the range and the tag "Preliminar". Then the table: the value's code and name (or "Sin asignar"), Ingresos, % participación (one decimal; "—" when `null`), Costos, Gastos, Financieros, Resultado (a negative result in the error tone), and the footer "GRAN TOTAL" with the totals and "100.0 %" when the total income is not 0. "Imprimir" and "Descargar CSV" |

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
- **Row:** `{ value: { id, code, name, active } | null, income, cost, expenses, financial, result, incomeShareBp }`, amounts in cents; `value` `null` is "Sin asignar".
- **`totals`:** `{ income, cost, expenses, financial, result }`.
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

---

## Implementation Status

| UC | Status |
|---|---|
| UC-REP-001 | Implemented (backend and web). Web 2026-11-30 (slice 11a-1 stage 3): `/reportes/libro-de-compras` ("Libro de compras" in "Reportes", `report.read`), the month in the URL, pages of 50, print loading every page, CSV; e2e TC-REP-001-01 (`web/e2e/reporting.purchase-book.spec.ts`). The web leaves out nothing of the use case; a page past the end (a stale link) says so with a way back to page 1; the book prints on letter landscape (13 columns), as the sales book now does. Backend implemented (2026-11-30, slice 11a-1 stage 2: `reporting.rep.PurchasesBook`, `GET /api/v1/reports/purchase-book` and its CSV; api tests TC-REP-001-02..06 in `reporting` (`rep.PurchasesBookApiTest`, `rep.PurchasesBookCapApiTest`), with the book's halves of TC-REP-001-09 and 11; the row-invoice agreement check compares the row's type and the NIT the invoice copied, `V20261130100000__int_dte_row_invoice_type`, TC-REP-001-12). Designed 2026-11-28 (D1..D4 decided the same day). The changes to UC-PAY-001..003, UC-INT-004 and UC-INT-005 built 2026-11-28 (stage 1; `UseCase-PAY.md`, "What slice 11a-1 adds"): TC-REP-001-07..14 built. Fix round of slice 11a-1 (2026-11-30): the row no longer carries `supplierId` (the user's decision on L3; TC-REP-001-09 asserts its absence), and the print checks that the pages it read agree (A3, L2, Claude's call on the coordinator's brief) |
| UC-REP-002 | Implemented (backend and web). Web 2026-11-30 (slice 11a-1 stage 3): `/reportes/resultado-por-dimension` with the kind in `?tipo=` and the range in `?anio=&de=&a=`; the menu entries "Resultado por región" and "Resultado por línea de negocio" open it with their kind (a menu entry may carry a query since then, `bba-sidenav`); print and CSV; e2e TC-REP-002-01 (`web/e2e/reporting.results-by-dimension.spec.ts`). The web leaves out nothing of the use case; when the total income is 0 a note says the share is not computed. Backend implemented (2026-11-30, slice 11a-1 stage 2: `reporting.rep.ResultsByDimension`, `GET /api/v1/reports/results-by-dimension` and its CSV; api tests TC-REP-002-02..09 in `rep.ResultsByDimensionApiTest`; no new index, user 2026-11-30, the plan in "Entities"). Designed 2026-11-28 |

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-REP-001, UC-REP-002 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-REP-001, UC-REP-002 |
| `INT_ROW_MISMATCH` | 422 | UC-REP-001 (TC-REP-001-12: `field` `dteType`, raised by UC-INT-004) |
| `PAY_VAT_CREDIT_NOT_ALLOWED` | 422 | UC-REP-001 (TC-REP-001-08: `dteType` `FPEQ`, raised by UC-PAY-003) |
| `VALIDATION_FAILED` | 400 | UC-REP-001 (TC-REP-001-07, raised by UC-PAY-003) |
| `FIN_EXPORT_TOO_LARGE` | 422 | UC-REP-001 |
| `PAGE_SIZE_INVALID` | 400 | UC-REP-001 |
| `QUERY_PARAM_INVALID` | 400 | UC-REP-001, UC-REP-002 |

No new code: the books' codes serve both; the codes the changes to UC-PAY-003 and UC-INT-004 raise are theirs, with a new `params` value each (`ERROR_CODES.md`).

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `report.read` | UC-REP-001, UC-REP-002, and their CSV downloads | `ADMIN`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR` |

The internal number's link to the invoice (UC-REP-001) is shown only for `supplier_invoice.read`, which every seeded profile holding `report.read` holds (`PERMISSIONS.md`, "Seeded profiles"). `report.read` itself shows suppliers' NITs, legal names and invoice numbers (the purchases book) and dimension values' codes and names (the result by dimension) to whoever holds it, even without `supplier_invoice.read`, `supplier.read` or `dimension.read` (the user, 2026-11-30, L3 of the security review of slice 11a-1; `PERMISSIONS.md`). No new permission. Audit actions written: `report.export` (`UseCase-FIN.md`, "Common to every report").
