# UseCase-FIN

## Module Overview

The books and the financial statements of a tenant, read from the journal: the trial balance, the journal book, the general ledger, and three statements (income, balance sheet, changes in equity). Every use case is a read. Backend module `reporting`, package `reporting.fin`; web area `reporting`. The module reads the ledger's tables with its own read-only SQL and writes none of them (`backend/CLAUDE.md`, "Modules": one owner per table, and `reporting` is the top, read-only module of ADR-0013).

Written 2026-11-19 from the user's decisions of 2026-11-18: all four kinds of report; screen, print layout and CSV; `report.read` for everything; the year closes by computation; balances are stored (`account_period_balance`, `db/COUNTERS.md` C-001).

Decisions taken while writing, to confirm (each differs from the prototype or from the list approved on 2026-11-18):

- **Whole months for the statements.** The income statement and the changes in equity take `from` and `to` as `YYYY-MM`, both in one fiscal year, and the balance sheet the end of a month, because they are answered from the stored balance per period. The prototype took any two dates. The trial balance takes any dates of one fiscal year since slice 18a (B4, user 2026-12-01: it named the trial balance only; BR-FIN-003 as revised), read from the stored balances plus the lines of at most two months cut by its ends. The journal book and the general ledger take any dates.
- **The general ledger, one account or many.** UC-FIN-003 reads one account per request (`accountId`), paged by cursor with a running balance. Since slice 18a UC-FIN-010 reads every account, or a range of codes, one block per account (B4 and the §5d default; BR-FIN-011): what the approved list of 2026-11-18 had asked for and what this file left "to confirm".
- **One fiscal year per general-ledger request**: a balance that runs across a year end would carry income and expenses into the next year, against BR-FIN-007. The journal book has no balance and may cross a year end.
- **The books cover at most 366 days per request**, like the register's search.
- **CSV size.** A CSV of a book over 50 000 lines is refused (`FIN_EXPORT_TOO_LARGE`); the async export of `API_CONVENTIONS.md` section 9 arrives when a tenant needs more. A whole year of every account outgrows it (the volume test holds about 240 000 lines a year): the user kept the limit with slice 18a (2026-12-07), and the general ledger's refusal tells the user to narrow the dates or the codes. The asynchronous export comes with the legal books and their folios (BR-REP-001), which need the year printed whole.
- **Comparatives** (slice 18a, c-44 c, c-113 a; BR-FIN-010): the income statement and the balance sheet show beside them a period the user picks, with the variation in Q and in %; by default the same months a year earlier and December of the year before (V136's defaults), shown by default and removable. No comparative on the trial balance or the changes in equity (c-113 a, not b).
- **Income statement rows.** The prototype names the rows inside each subtotal: goods apart from services, the costs of products, of services and other costs, "Gastos de operación (612)" apart from other family-6 expenses (`resultRows` L12162-12179). Here each section lists its accounts at level 5, so the split shows in the codes but has no row or sum of its own. For ASTRA's accountant with BR-FIN-004 (review 2026-11-20, P9).
- **Statements are preliminary**, as in the prototype ("PRELIMINAR"): the composition rules BR-FIN-004..006 are Draft until ASTRA's accountant reviews them, and every statement answer says `"preliminary": true`.

Not written yet, with where each belongs:

- A year-end closing entry: not needed by these reports (BR-FIN-007); if the accountant wants one in the books it is a new use case here.
- The legal books in the format SAT authorises (folios, authorised sheets): a later reporting slice, after the law is researched (`docs/domain/guatemala.md`; BR-REP-001, BR-REP-002; `UseCase-REP.md`, "Not written yet").
- The cash-flow statement (UC-FIN-011, UC-FIN-012, with the map in `UseCase-TRE.md`, UC-TRE-026..031) is built (slice 18e, 2026-12-09) and so are the budgets (slices 18c, 18d, `UseCase-REP.md`): see the Implementation Status. The comparisons between periods are written with slice 18a (UC-FIN-004, UC-FIN-005; BR-FIN-010): until 2027 the default comparative reads "Sin datos" (no data before 2026-01-01).
- Filters by dimension: built. The result by dimension is UC-REP-002 (slice 11a-1); the general ledgers, the income statement and the changes in equity take the four filters since slice 18g, and the trial balance, the journal book and the balance sheet since slice F1-2 (N-49, N-50, BR-FIN-016 revised); the actual by account × cost centre × business line × month is `DimensionActuals` (slice F1-1, BR-FIN-018). Accountant question 11a-2-B (which equity accounts should carry a dimension) stays open.
- Dimensions on the books: the two general ledgers show each line's branch and business line (slice 18g); the journal book lists the matching lines under a filter (slice F1-2); the entry's detail shows them (UC-JRN-003). V270's practice journal merged into the books (`includePayroll`, `bookDocuments`, "Libro de consulta"; `astra-v46-libs-auditoria-js` L20791-20797, L20823, L20836-20846) is demo-only and left out.
- Server-made PDF: not chosen (2026-11-18); the browser prints the print layout.

## Entities

Read only. No table of this module.

| Table | Owner | Used for |
|---|---|---|
| `account_period_balance` | ledger | Debits and credits of each account per period: the trial balance and the three statements; also the number of the lines, read by the chart of accounts (UC-COA-002, UC-COA-003) |
| `journal_entry`, `journal_entry_line` | ledger | The journal book and the general ledger |
| `account`, `accounting_period` | ledger | Codes, names, levels, families; the months of a year |

Queries and the index that serves each: the balances of a year by `account_period_balance` primary key `(tenant_id, period_id, account_id)`; since slice 18a the balances between two dates (`FinData.balancesBetween`, the trial balance and the general ledger of many accounts: the stored months, plus the lines of at most two months cut by `from` or `to`, one range of `journal_entry_line_account_book_idx` per account with a stored balance in that month), the line counts of the range's months (`line_count`, the general ledger's pages) and whether a compared period has a line (`line_count` > 0, the comparatives' "no data"), each by the same primary key; the lines of a page of the general ledger of many accounts, one statement with one range of `journal_entry_line_account_book_idx` per account (`LATERAL ... LIMIT`), so no sort spans the year; the opening balance of one account by `account_period_balance_account_idx`; the journal book by `journal_entry_book_uq` `(tenant_id, entry_date, posting_seq)`, with the lines by `journal_entry_line_entry_uq`; the general ledger by `journal_entry_line_account_book_idx` `(tenant_id, account_id, entry_date, posting_seq, line_no)`, which holds its whole order (a line carries its entry's posting order); the entry a cursor names by `journal_entry_tenant_number_uq` or `journal_entry_register_idx`.

Every report reads one snapshot (`REPEATABLE READ`), so its opening, lines and totals agree with each other. The stored balances these statements read are checked against the lines every week, and each run is stored since slice 11a-2 (built 2026-11-30): `UseCase-JRN.md`, "The weekly balance check"; the last run is shown by the control centre (UC-REP-006). The SQL was reviewed on 2026-11-19; the findings, what was done and the plans measured at three years of a busy tenant (0.2 to 8 ms per query, asserted by `ReportPlanTest`, a volume test) are in `docs/reviews/2026-11-19-reports-sql.md`. Slice 18a's statements are measured by the same test on the same busy tenant with its heavy day (stage 2, 2026-12-07, warm): the stored part of `balancesBetween` 0.9 ms; a cut month's lines 10.3 ms (March) and 13.5 ms (September, with the 10 000 lines of the heavy day), each through `journal_entry_line_account_book_idx`; whether a compared period has a line 0.03 ms; whole requests (median of 5) the trial balance of 10 March to 20 September 28 ms and of the whole year 5 ms, the income statement of January to November with 2025's 16 ms, the balance sheet of November with December 2025 8 ms. The general ledger of every account (stage 3, same tenant, a busier machine): a page's lines 0.6 ms from the start of the account on every entry, 1.0 ms in the middle of its year, 0.6 ms inside the day of 10 000 lines, 10 ms for 2 lines of every other posting account at once, each through `journal_entry_line_account_book_idx` with the only sort over the page's own rows; the stored line counts of the year 0.5 ms; whole pages (median of 5) 23 ms for the year's first page and its second, 46 ms for 10 March to 20 September; its CSV (stage 4): the count that stops at the limit over every posting account for the year 8.7 ms through the same index, and the read of March and April, 40 120 lines under the limit, 128 to 147 ms. No index was added.

**The actual by dimension** (slice F1-1, 2026-12-14; BR-FIN-018, ADR-0029; no use case, no endpoint, no table): `reporting.fin.DimensionActuals` (internal, `cells(year, fromMonth, toMonth, families, filter)`) answers the journal lines of a fiscal year by account, cost centre, business line and month in one statement over `journal_entry_line` joined to its period and its account, as a `DimensionCell` (`accountId`, `costCenterId`, `businessLineId`, `month`, `debit`, `credit`, `closingDebit`, `closingCredit`, cents): the operations apart from the closing lines (`closing`, BR-JRN-020), the two sums the balance trigger and `account_period_balance_drift` make, so for every account and month the cells add up to the stored balance. A line with no cost centre or business line is the cell whose id is null (the web labels it "Sin asignar", BR-DIM-002); the optional `families` (`ASSET`..`EXPENSE`) and the dimension filter narrow the grid, and the filter never selects a null cell. The account's direction is the caller's (BR-REP-014). T-BUD's slice B1 reads it for the budget's available figure and its execution report; the statements' and books' filters (BR-FIN-016) read the same lines through `FinData`, since they take a region, a branch and any dates. Measured at three years of a busy tenant (`ReportPlanTest`, 720 000 lines, 32 472 cells of families 4 to 6 in 2026, whole requests, warm, median of 5; recorded and not asserted past a second): a year of every family 200 ms, a year of families 4 to 6 151 ms, one month of families 4 to 6 60 ms, a year of one business line 19 ms. No index is proposed here: the parked `journal_entry_line_result_idx` is T-BUD's to measure against its budget (`docs/decisions/pending.md`).

## How a year opens (BR-FIN-007)

No closing entry is posted. For a range inside fiscal year Y:

- An account of families 1, 2 and 3 (assets, liabilities, equity) opens with everything posted before the range, in any year.
- An account of families 4, 5 and 6 (income, costs, expenses) opens with what was posted earlier **in year Y only**: every year starts them at zero.
- The net result of all the years before Y (income less costs and expenses) appears once, as "Resultados de ejercicios anteriores": a line of equity in the balance sheet and in the changes in equity, and a row of its own in the trial balance, so the opening still balances.

## Actors

| Actor | Description |
|---|---|
| Accounting user | A user whose profile grants `report.read` |


## Prototype parity

Re-cited to V136, the frozen reference since 2026-12-01, with slice 18a (2026-12-07), from the prototype-scout's inventory of its winning definitions; the rows still citing V52 say so (the changes in equity and the cash flow, not re-read). Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

One prototype screen holds the books and two statements: the IIFE of V136 L12660-12953, whose `install()` (L12945) maps the views "resultados", "balance", "comprobacion", "diario", "mayor" and the two registers to it and runs again after every menu build (L12952); nothing later reassigns them. A selector "Informe contable" (L12923) switches the report. Changes in equity is V52 `equityView` L3822; cash flow V52 `cashFlowView` L3829.

| Prototype (element and line) | Here | Status |
|---|---|---|
| "Informe contable": seven reports in one screen (L12923, names L12915), including the sales and purchases registers | one menu entry per report | deliberate: one screen each; the two registers are UC-SAL-005 and UC-REP-001 (both built) |
| "Fecha inicial", "Fecha final": any two dates (L12924-12925; "Rango de fechas inválido", L12916) | UC-FIN-002, UC-FIN-003, UC-FIN-010 | same (at most 366 days; the two ledgers within one fiscal year, BR-FIN-007) |
| The same two dates for the trial balance (`renderBC` L12813) | UC-FIN-001 | same since slice 18a (B4); deliberate: within one fiscal year (BR-FIN-007) |
| The same two dates for the income statement (`renderER` L12775) | UC-FIN-004, UC-FIN-006 | deliberate: whole months of one year (stored balances; B4 named the trial balance only) |
| "Fecha de corte": any date, for the balance sheet (L12924) | UC-FIN-005 | deliberate: the end of a month |
| "Nivel de presentación" 1 to 6 ("Nivel 1 · Resumen", "Nivel 6 · Movimientos"), default 4 (L12926, L12664), for the trial balance and the balance sheet | UC-FIN-001, UC-FIN-005 | same; deliberate: only the rows of that level (the prototype lists every level down to it) |
| "Cuenta de movimiento" (L12927) | UC-FIN-003 | same |
| "Alcance": "Cuenta seleccionada" or "Todas las cuentas" (L12927; `renderMA` L12865); V338: "Todas las cuentas" (`@all`), "Con saldo o movimiento" (`@activity`) or one account (`majorChoice337` ASTRA338 L21791-21794, L21907) | UC-FIN-003, UC-FIN-010, A6 | V338 wins since 2026-12-19: "Una cuenta", "Todas las cuentas" (every posting account, an idle one as "Sin movimiento"), "Con saldo o movimiento" (the former "Todas las cuentas") and, deliberate, "Rango de cuentas" (§5d default, BR-FIN-011); deliberate: the default stays "Con saldo o movimiento" (V338 opens on "Todas las cuentas", L21793), a chart of idle blocks spending the 5 000-row limit for nothing |
| "Todas las cuentas": every posting account with an opening or a movement, by code (L12865, L12868, L12870) | UC-FIN-010 | same since slice 18a under the name "Con saldo o movimiento" (BR-FIN-011), any status; V338's "Todas las cuentas" is A6 |
| "Folio inicial propuesto" (L12928), folios of 7 digits (L12748, L12936), 28 units a page for the books (L12834, L12866), 19 to 24 rows for the statements (L12777, L12808, L12828) | pages by cursor | deliberate; legal folios: deferred: the law on authorised folios (BR-REP-001; a later reporting slice) |
| "Validación de movimientos" box over each report (L12933-12934, `audit` L12718-12737) | none | deliberate: the database refuses each of those faults when the entry is written (BR-AUD-003) |
| Page header: company, title, "… · Quetzales GTQ · EMPRESA", folio, "Página n / N", "PRELIMINAR — no habilitado"; footer "Emisión: …" (`pageHeader` L12748, `paper` L12749) | the print layout | same except the folio (the legal folios later, BR-REP-001) |
| NIC 1 / NIIF 18 note on the statements (L12755, L12937) | none | deliberate: not ported; "Preliminar" stays (BR-FIN-005: the framework is not researched) |
| "Imprimir vista preliminar" (`window.print`, L12935) | print | same; deliberate: a CSV as well |
| Posted and voided entries both count (`postings` L12690) | all | same (BR-FIN-001) |
| Openings summed from 1900 with no year reset (`FIRST` L12674; `renderBC` L12813, `renderMA` L12862) | all | deliberate: income, costs and expenses open each year at zero (BR-FIN-007) |
| Only the company `EMPRESA` (L12692) | all | deliberate: one company per tenant |
| Journal book (`renderDI` L12833-12859, `journalRecords` L12832): entry header "fecha · PARTIDA n · tipo" | UC-FIN-002 | same: number, date, concept, state |
| Journal book columns Fecha, Cuenta, Descripción, Concepto / Referencia, Débitos, Créditos (`renderDI`) | UC-FIN-002 | deliberate: Código, Cuenta, Descripción, Debe, Haber; the date, concept and reference are in the entry header |
| Journal book "SUMAS IGUALES · n" after each entry (`renderDI`) | UC-FIN-002 | same (since 2026-11-20, review P6); the number is in the entry's header |
| Order by date, then the order the entries were created (`postings` L12687-12698) | UC-FIN-002, UC-FIN-003, UC-FIN-010 | same (since 2026-11-20, review P7) |
| A voided entry and its reversal shown unmarked | UC-FIN-002 | deliberate: "Anulada" and "Reversión de" |
| General ledger: Fecha, Partida, Explicación, Debe, Haber, Saldo (L12883); a block per account "CÓDIGO · NOMBRE" (L12872); "SALDO ANTERIOR" (L12873); "TOTALES … · SALDO FINAL" (L12880) | UC-FIN-003, UC-FIN-010 | same |
| "(CONTINUACIÓN) · SALDO TRASLADADO" when an account runs past a page (L12876) | UC-FIN-010 | same: a block continued on the next page carries the balance brought forward; UC-FIN-003 has no such row (one account, the running balance continues across pages) |
| A signed balance, debit positive (L12877, `Q` L12668) | UC-FIN-003, UC-FIN-010 | same |
| V338 "Detalle": "Con saldo o movimiento" / "Todas las cuentas" in the trial balance (`renderBC` ASTRA338 L21733-21750, L21880, L21906; `leaf()` L21530) | UC-FIN-001, A5 | V338 wins since 2026-12-19: `accounts=ALL` adds every posting account, any status, with zeros; deliberate: the default stays the rows with something in them |
| Trial balance: the seven columns, deeper accounts added into their ancestor, a row only with something in it, "TOTALES GENERALES", the three checks, "ADVERTENCIA: EXISTE DESCUADRE" (`renderBC` L12813-12832) | UC-FIN-001 | same |
| Income statement arithmetic and subtotals (`renderER` L12775-12780), "No se calcula ISR" (L12778) | UC-FIN-004 | same |
| Income statement named rows inside the subtotals (`resultRows` L12756-12772) | UC-FIN-004 | deferred: ASTRA's accountant (review P9) |
| Comparative column: the same dates a year earlier (`statementCompare` L12754, `lastYear` L12673), "Comparativo (Q)" or "Comparativo sin datos" (L12777), "—" for a figure it lacks, the note "la columna anterior se muestra sin cifras, no como un saldo cero" (L12755) | UC-FIN-004 | same since slice 18a (c-44 c, c-113 a; BR-FIN-010): the same months a year earlier by default, "Sin datos" and "—"; deliberate: a period the user picks or removes, and the variation in Q and in % (V136 shows none) |
| Balance sheet comparative at 31 December of the year before (L12785), "Año anterior (Q)" or "Anterior sin datos" (L12808); its result line from January to December of that year (L12787) | UC-FIN-005 | same since slice 18a (BR-FIN-010): December of the year before by default; deliberate: any earlier month-end the user picks or removes, and the variation |
| Balance sheet groups 11; 12 and 13; 21; 22 and 23; 3 (L12790); "Resultado del ejercicio no trasladado al patrimonio" (L12803); "TOTAL ACTIVO", "TOTAL PASIVO + PATRIMONIO + RESULTADO", "DIFERENCIA DE CUADRE" (L12804-12807) | UC-FIN-005 | same; deliberate: the result of earlier years is its own line of equity |
| Changes in equity: "Saldo patrimonial inicial", "Aportes, retiros y movimientos directos", "Resultado integral del período", "PATRIMONIO AL CIERRE" (V52 L3826-3827) | UC-FIN-006 | same; deliberate: earlier years' results are in the opening |
| Changes in equity filters by company, region, agency, branch, cost centre and business line (V52 L3823, L3689-3692) | UC-REP-002 (the result by dimension) | the period result by dimension is UC-REP-002 (built 2026-11-30, slice 11a-1, review P8); the changes in equity by dimension, deferred by the user (2026-11-28 and 2026-11-30), is built since slice 18g (2026-12-12) with the four filters of BR-FIN-016, under the standing decision of 2026-12-11 (the user may put the deferral back; accountant question 11a-2-B stays open) |
| V270: the trial balance, the journal book and the balance sheet filtered by line and cost centre (`accountingFilters` L20821-20826, `filteredRows` L20802-20812, `renderBC`/`renderBG`; `astra-v46-libs-auditoria-js` L20789-20848) | UC-FIN-001, UC-FIN-002, UC-FIN-005 | same since slice F1-2 (N-49, BR-FIN-016 revised); deliberate: all four filters, matched by id (V270 matches id, code or legacy code, `aliasSet` L20798-20801), the scope shown by the filter bar and the banner of the filtered figures (V270's header text, `scopeLabel` L20817-20820), and no mismatch warning under a filter (V270 warns, L20970-20973, L20992, L21021) |
| V270: a reversal's dimensions rebuilt from its original at read time (L20808-20810) | UC-FIN-002 | same result: the reversal stores them when it posts and the database guards them (BR-JRN-013) |
| V270: the list "Ver cuentas de gastos de operación", N.º de cuenta, Descripción de la cuenta, Gasto del período (`integration` L20827-20832, `renderER` L20941) | UC-FIN-004 | same since slice F1-2 (N-50, BR-FIN-019); deliberate: always available, collapsed, where V270 shows it only under a filter or the payroll practice book; no comparative column |
| V270: the payroll practice journal merged into the books (`includePayroll`, `bookDocuments`, "Libro de consulta") | none | deliberate: demo-only |
| Cash flow by activity and month (V52 L3829-3836; V231 `cashFlowView` L11834, `cashFlowRender` L11837-11839) | UC-FIN-011, UC-FIN-012 | deliberate: the cash is group 111 (F-1 b), not the legacy 110101..110104; each movement is classified by its counterpart through the map of accounts to rubros (BR-TRE-001 revised, BR-TRE-017, BR-FIN-013; provisional on a-67), where the prototype classified by document type, origin and concept; an opening entry apart ("Saldos de apertura"), never financing; "Sin clasificar" apart (BR-FIN-014); a column per month and the figures open the entries behind them |
| V231 menu "Flujo de caja histórico y proyectado" and the report centre's card "Flujo de Efectivo" (L14399, L13303, `VISTAS.flujo` L27050: Treasury's dashboard) | none | deliberate (c-114 a): the statement is its own screen among the statements; the planning is slice 14g's, on the same map |

---

## Use Cases by Actor

### Accounting user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-FIN-001 | Trial balance for any dates of one fiscal year | `GET /api/v1/reports/trial-balance` | `report.read` | BR-FIN-001, BR-FIN-002, BR-FIN-003, BR-FIN-007, BR-FIN-015, BR-FIN-016, BR-APR-005 |
| UC-FIN-002 | Journal book | `GET /api/v1/reports/journal-book` | `report.read` (+ `journal.read` for the links) | BR-FIN-001, BR-FIN-002, BR-FIN-016, BR-JRN-024, BR-APR-005 |
| UC-FIN-003 | General ledger of an account | `GET /api/v1/reports/general-ledger` | `report.read` | BR-FIN-001, BR-FIN-002, BR-FIN-007, BR-APR-005 |
| UC-FIN-004 | Income statement with a comparative | `GET /api/v1/reports/income-statement` | `report.read` | BR-FIN-004, BR-FIN-007, BR-FIN-010, BR-FIN-016, BR-FIN-017, BR-FIN-019, BR-APR-005 |
| UC-FIN-005 | Balance sheet with a comparative | `GET /api/v1/reports/balance-sheet` | `report.read` | BR-FIN-005, BR-FIN-007, BR-FIN-010, BR-FIN-015, BR-FIN-016, BR-APR-005 |
| UC-FIN-006 | Changes in equity | `GET /api/v1/reports/equity-changes` | `report.read` | BR-FIN-006, BR-FIN-007, BR-FIN-015, BR-FIN-016, BR-APR-005 |
| UC-FIN-010 | General ledger of every account or a range of codes ("Mayor general") | `GET /api/v1/reports/general-ledger-book` | `report.read` | BR-FIN-011, BR-FIN-001, BR-FIN-002, BR-FIN-007, BR-APR-005 |
| UC-FIN-011 | Cash-flow statement | `GET /api/v1/reports/cash-flow` | `report.read` | BR-FIN-012, BR-FIN-013, BR-FIN-014, BR-TRE-001, BR-TRE-017, BR-FIN-001, BR-FIN-007, BR-APR-005 |
| UC-FIN-012 | The cash movements behind a figure | `GET /api/v1/reports/cash-flow/lines` | `report.read` | BR-FIN-013, BR-FIN-014, BR-FIN-012, BR-TRE-017, BR-APR-005 |

---

## Common to every report

**Amounts** are integer cents. **Signs:** a row carries debits and credits, or an `amount` in the natural sign of its group (assets, costs and expenses: debit less credit; liabilities, equity and income: credit less debit).

**CSV.** The same endpoint with `Accept: text/csv` answers the whole report as a file (`Content-Disposition: attachment`), UTF-8 with a byte order mark, comma-separated, one header row. Amounts are written as exact decimal text (`1234.56`), dates as ISO. A text cell whose first character after any leading blanks is `=`, `+`, `-` or `@`, or that starts with a tab or a line break, is prefixed with an apostrophe so a spreadsheet never runs it as a formula (amounts are numbers and are not prefixed). The headers are in Spanish: a file the server makes for a person (`backend/CLAUDE.md`, "Errors are codes, not text", the open point on server-produced documents; Spanish until a locale is decided). Every download writes the `audit_event` `report.export` (entity type `report`; `after` holds the report's name and its parameters).

**Print.** The web prints the screen through its print layout (light theme, company and range in the header); no request beyond the read.

**Common error flows** (each use case lists only its own beyond these):

- **No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `report.read`.
- **Invalid parameters** [api] `QUERY_PARAM_INVALID`: an unknown parameter, a value that does not parse, or a range the use case does not take answers `400` with `params.param`.

---

## Use Cases

- [UC-FIN-001: Trial balance](FIN/UC-FIN-001.md)

- [UC-FIN-002: Journal book](FIN/UC-FIN-002.md)

- [UC-FIN-003: General ledger of an account](FIN/UC-FIN-003.md)

- [UC-FIN-010: General ledger of every account or a range of codes ("Mayor general")](FIN/UC-FIN-010.md)

- [UC-FIN-004: Income statement](FIN/UC-FIN-004.md)

- [UC-FIN-005: Balance sheet](FIN/UC-FIN-005.md)

- [UC-FIN-006: Changes in equity](FIN/UC-FIN-006.md)

- [UC-FIN-011: Cash-flow statement ("Estado de flujo de efectivo")](FIN/UC-FIN-011.md)

- [UC-FIN-012: The cash movements behind a figure](FIN/UC-FIN-012.md)

## Implementation Status

| UC | Status |
|---|---|
| UC-FIN-001 | Implemented (backend and web); A5 "Todas las cuentas" (`accounts=ALL`, `?detalle=todas`) built 2026-12-19 (V338 F2, C-FIN2; TC-FIN-001-16, TC-FIN-001-17) |
| UC-FIN-002 | Implemented (backend and web); A3 the entry links (gated on `journal.read`) and "Consultar partidas" built 2026-12-19 (V338 F1, C-FIN1; TC-FIN-002-13) |
| UC-FIN-003 | Implemented (backend and web) |
| UC-FIN-004 | Implemented (backend and web) |
| UC-FIN-005 | Implemented (backend and web) |
| UC-FIN-006 | Implemented (backend and web) |
| UC-FIN-010 | Implemented (backend and web); A6 "Todas las cuentas" (`accounts=ALL`, idle blocks) and the renamed "Con saldo o movimiento" built 2026-12-19 (V338 F2, C-FIN3; TC-FIN-010-13, TC-FIN-010-14) |
| UC-FIN-011 | Implemented (backend and web), 2026-12-09 (slice 18e: package `reporting.fin`, `CashFlowService`; the page `/reportes/flujo-de-efectivo`) |
| UC-FIN-012 | Implemented (backend and web), 2026-12-09 (slice 18e: the side panel of the statement's page) |

Slice F1-1 (2026-12-14, track T-FIN; BR-FIN-018): the actual by dimension, `reporting.fin.DimensionActuals` (backend only, no use case; "Entities"), with `DimensionActualsTest` and its volume figures in `ReportPlanTest`.

Slice F1-2 (2026-12-14, track T-FIN; N-49, N-50; BR-FIN-016, BR-FIN-015, BR-FIN-003, BR-FIN-005 revised, BR-FIN-019): backend of UC-FIN-001, UC-FIN-002 and UC-FIN-005 by dimension (`regionId`, `branchId`, `costCenterId`, `businessLineId` and `filtered`, CSVs alike; tests TC-FIN-001-14, TC-FIN-002-11, TC-FIN-005-11 in `DimensionBooksApiTest`), the closed-year fix of UC-FIN-006 (TC-FIN-006-07) and the 612 breakdown of UC-FIN-004 (`operatingExpenseAccounts`, TC-FIN-004-15). **The fix:** a filtered reader that counted the closing entry's lines lost a closed year's result, since the closing zeroes each result account by dimension and puts the net on the year result account in a line with no dimension, which a filter never matches; the filtered changes in equity of slice 18g had it (opening 0.00 instead of 600.00 for a branch in TC-FIN-006-07, which failed before the fix). Under a filter the readers use `PostingBalance.operationsOnly()`: the closing lines left out on both sides and the earlier years' result computed from the matching result lines; unfiltered readers are unchanged. The web follows in stage F1-3. **Counts** (`ReportPlanTest`, 720 000 lines, whole requests, warm, median of 5): the trial balance of 2026 at level 6 5 ms unfiltered and 20 ms for one business line; the balance sheet of December 5 ms unfiltered and 191 ms for one region with December 2025 as its comparative (every year up to `asOf` is read from the lines); the journal book's first page of 50 entries 3 ms unfiltered and 21 ms for one cost centre; the income statement of the year with its 612 breakdown 5 ms. Recorded, not asserted past a second; no index.

Slice F1-3 (2026-12-14, track T-FIN; web of UC-FIN-001, UC-FIN-002, UC-FIN-004, UC-FIN-005; N-49, N-50): the trial balance, the journal book and the balance sheet carry the dimension bar (`bba-dimension-filter`, `?region=&sucursal=&centro=&linea=`, passed to the CSV request too); a `filtered` answer shows the banner of the filtered figures and replaces the warnings of a mismatch ("La balanza no cuadra", "El balance no cuadra") and each entry's "Sumas iguales" of the journal book; a new filter reloads the journal book from its first page (a cursor of another filter is refused). The income statement shows "Ver cuentas de gastos de operación", a closed list of the 612 accounts with movement (`operatingExpenseAccounts`; native `<details>`, listed in the design system's catalogue). e2e: TC-FIN-001-15, TC-FIN-002-12, TC-FIN-004-16, TC-FIN-005-12.

Slice 18e web (built 2026-12-09, area `reporting`, `/reportes/flujo-de-efectivo`): the statement is a table of a column per month and one for the range, with the opening cash, the three activities with the rubros that had cash, "Sin clasificar" and "Saldos de apertura" when they hold any, the net change and the closing cash; the check "Cuadra con Caja y bancos" or, when a month's books and lines disagree, a notice naming the months; and a notice with the amount and a link to the map (`/tesoreria/rubros-de-flujo?vista=mapa&filtro=sin-rubro`) while cash has no rubro (BR-FIN-014). The switch "Entradas y salidas" (`?detalle=1`) adds each figure's inflows and outflows, the outflows negative; the year and the months are in the URL as in the other statements. A month's figure opens UC-FIN-012 in a side panel (`drawerSize`, the design system's `bba-drawer`): the figure's totals, the filter "Solo entradas" and "Solo salidas", the month's entries with their counterpart lines (the ones that make the figure plain, the others grey), "Cargar más" by fifty and the CSV; the range's own column opens nothing, since UC-FIN-012 answers one month. The entry's number links to it for whoever holds `journal.read`. The page prints landscape with the heading and the note "PRELIMINAR" (A3). The menu entry "Flujo de efectivo" (`cash-flow-statement`) closes Reportería, since V231 has none: its "Flujo de caja histórico y proyectado" opens Treasury's planning (slice 14g), which stays "Próximamente".

Slice T1-inact (2026-12-12, G-01; BR-COA-009): an inactivated account still appears in the books wherever it has an opening balance or movements, and the answer says so: every row of the trial balance (UC-FIN-001), every account row of the income statement and the balance sheet with their comparative (UC-FIN-004, UC-FIN-005) and the account block of the general ledger of one account (UC-FIN-003) carries `accountStatus` (`ACTIVE` or `INACTIVE`), shown as "Inactiva" beside the name. UC-FIN-010's account block already carried `status` and keeps that name. The figures, the selection of rows and the totals are unchanged: only the label is new.

Slice 18g (2026-12-12, G-03, G-04; BR-FIN-016, BR-FIN-017): the two general ledgers, the income statement and the changes in equity take `regionId`, `branchId`, `costCenterId` and `businessLineId` (UC-FIN-003, UC-FIN-004, UC-FIN-006, UC-FIN-010), the ledgers show each line's branch and business line, and the income statement's gross sales, cost of sales and operating expenses carry named rows. The decisions taken under the standing decision of 2026-12-11: all four filters on every reader (V231 puts only the business line on the income statement); no balance sheet by dimension; under a filter "Saldo anterior" follows the filter; the page sizing of UC-FIN-010 and the "has data" test of a filtered comparative still use the stored counts, an upper bound; the named rows' grouping is Claude's reading (provisional P9). **Counts:** a filtered answer reads the journal lines (no balance is stored per dimension, no new index), measured by `ReportPlanTest` at three years of a busy tenant (720 000 lines, whole requests, warm, median of 5): the income statement of January to November 17 ms for one business line (4 ms unfiltered) and 30 ms with 2025's comparative; the ledger of every account, the year's first page (100 lines) 17 ms for one branch and the CSV's read of March and April 28 ms; the changes in equity for one region 81 ms, over the 60 ms budget (the region goes through its branches), recorded, not asserted, as the result by dimension's year (user, 2026-11-30).

Slice 18a (designed and built 2026-12-07): UC-FIN-001 revised for any dates of one fiscal year, and UC-FIN-004 and UC-FIN-005 revised with their comparative, have their backend since stage 2 (the trial balance takes dates; the ledger's chart, the bank accounts' balances and the demo script ask for dates too). UC-FIN-010 has its backend since stage 3 (`GeneralLedgerBookService`). The screens came with stage 4: the trial balance's quick choices ("Este mes", "Del año a la fecha", a month) and its dates, a link in the old month form read as the days of its months; "Comparar con" on the income statement and the balance sheet (`?comparar=`, absent for the default, `no` to remove it) with the columns Comparativo, Variación and Var. %; and the general ledger's scope "Una cuenta", "Todas las cuentas" or "Rango de cuentas" (`?alcance=todas|rango&codigoDesde=&codigoHasta=`). Their e2e specs (TC-FIN-001-01, TC-FIN-004-01, TC-FIN-005-01 revised, TC-FIN-010-01 new) are written and were not run in the slice's build.

The web (area `reporting`, routes under `/reportes`) keeps every filter in the URL, names a range the API would refuse instead of asking for it, and prints through the print layout of the design system. What it leaves out: printing a book loads the pages not yet on screen first and refuses past about 5 000 rows (the CSV is the way for more); the general ledger needs `account.read` to choose an account (a user without it sees why).

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-FIN-001..006, UC-FIN-010..012 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-FIN-001..006, UC-FIN-010..012 |
| `CURSOR_INVALID` | 400 | UC-FIN-002, UC-FIN-003, UC-FIN-010, UC-FIN-012 |
| `FIN_EXPORT_TOO_LARGE` | 422 | UC-FIN-002, UC-FIN-003, UC-FIN-010, UC-FIN-012 |
| `PAGE_SIZE_INVALID` | 400 | UC-FIN-002, UC-FIN-003, UC-FIN-010, UC-FIN-012 |
| `QUERY_PARAM_INVALID` | 400 | UC-FIN-001..006, UC-FIN-010..012 |
| `RESOURCE_NOT_FOUND` | 404 | UC-FIN-001, UC-FIN-002, UC-FIN-003, UC-FIN-004..006, UC-FIN-010 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `report.read` | UC-FIN-001..006, UC-FIN-010..012, and their CSV downloads | `ADMIN`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR` |

Audit actions written by this module (ADR-0010): `report.export`.

## Questions for the accountant (slice 18e)

One card for ASTRA's accountant, a-67 (the user's answer on the 18e list: seeded provisional, sent with a-67 as one card; the orchestrator numbers the question on the answer page). The statement, its map and its default are provisional until it is answered (BR-TRE-001, BR-TRE-017).

- **The method and the map** (BR-TRE-001, BR-TRE-017, BR-FIN-013). The cash-flow statement is built by the direct method: each cash movement is classified by the account on the other side of the entry, through a rubro that has one activity (operating, investing, financing). Do you agree with the method, and with the default map the demo companies start from?

  | Account (V41) | Rubro (V231's wording) | Activity |
  |---|---|---|
  | 11201 Clientes | Cobros previstos | operating |
  | 21101 Proveedores | Proveedores / compras | operating |
  | 2110202 Impuestos por pagar (withholdings included) | Impuestos | operating |
  | 12, 13 non-current assets | Inversión prevista | investing |
  | 221 Pasivo no corriente (loans) | Capital de préstamo | financing |
  | 613010101 Intereses sobre Préstamos | Intereses de financiamiento | financing (V231 L27005) |
  | 3 Patrimonio | Financiamiento previsto | financing |
  | 4, 5, 6 otherwise | Otros cobros y pagos de operación | operating |

  Left unmapped on purpose, so that they show in "Sin clasificar" for you to decide: 113 Inventarios, 11202 Impuestos por cobrar, 11203 Empresas relacionadas, 11204 Otras cuentas por cobrar, 2110201 Cuentas por pagar (IGSS included), 2110203 Empresas relacionadas, 21103 Pasivos laborales and 23 Pasivo diferido. The rubros are the ones of the prototype's cash-flow planning, with its wording ("... previstos" fits a plan better than a statement of what happened: which names do you want?). Is interest paid financing (as the prototype has it) or operating?
- **The payables weakness** (BR-FIN-013). A payment to a supplier reads as operating even when the invoice bought a fixed asset, because the account on the other side is the supplier's. Two remedies, for you to choose later: a separate payables account for the suppliers of fixed assets (mapped as investing), or looking through the payment to the lines of the invoice it paid.
- **The transfer test and the cash** (BR-FIN-013, F-1 b). The cash is every posting account of group 111, petty-cash funds and "Depósitos en tránsito" included; so a transfer from a bank to a petty-cash fund nets to zero and is left out of the statement, and a bank account whose ledger account lies outside 111 is a counterpart, not cash. Is that what you want (it is also the answer to 11a-2-A(4), "Caja y bancos")?
- **Opening entries** (BR-FIN-013). The cash of an opening entry (class AP) and of its reversal is shown apart as "Saldos de apertura", never in financing, as the prototype's classifier did. Agree?
