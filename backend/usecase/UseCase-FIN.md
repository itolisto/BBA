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
- Filters by dimension (region, agency, branch, cost centre, business line): the prototype's changes in equity has them and they change its figures (`equityView` L3823, `getFinalFilters` L3692). Lines carry dimensions since 2026-11-20 (ADR-0015); how a statement is answered by dimension (P8) is decided with the first report that needs it, in increment 11 (approved 2026-11-20), and a line with no value there needs an "unassigned" row (BR-DIM-002). That report is UC-REP-002, the result by dimension (designed 2026-11-28 and built 2026-11-30, slice 11a-1; read from the lines with no new index, the plan measured, BR-REP-005); the balance sheet and the changes in equity by dimension were moved to slice 11a-2 (user, 2026-11-28) and deferred again by the user when it was designed (2026-11-30): balance-sheet lines rarely carry a dimension, and they wait for the accountant's answer to question 11a-2-B (`UseCase-REP.md`).
- Dimensions on the books: the winning journal book and general ledger show none (`diaryViewV6` L5228, `renderMayor41` L11763, also `renderDI` L12239 and `renderMA` L12267), so none here. The only export with a branch, cost centre and business line, `ledgerExportDaily` L2888, belongs to a chain the winning views replaced. The entry's detail shows them (UC-JRN-003).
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
| "Alcance": "Cuenta seleccionada" or "Todas las cuentas" (L12927; `renderMA` L12865) | UC-FIN-003, UC-FIN-010 | same since slice 18a ("Una cuenta", "Todas las cuentas"); deliberate: a third scope, "Rango de cuentas" (§5d default, BR-FIN-011) |
| "Todas las cuentas": every posting account with an opening or a movement, by code (L12865, L12868, L12870) | UC-FIN-010 | same (BR-FIN-011), any status |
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
| Trial balance: the seven columns, deeper accounts added into their ancestor, a row only with something in it, "TOTALES GENERALES", the three checks, "ADVERTENCIA: EXISTE DESCUADRE" (`renderBC` L12813-12832) | UC-FIN-001 | same |
| Income statement arithmetic and subtotals (`renderER` L12775-12780), "No se calcula ISR" (L12778) | UC-FIN-004 | same |
| Income statement named rows inside the subtotals (`resultRows` L12756-12772) | UC-FIN-004 | deferred: ASTRA's accountant (review P9) |
| Comparative column: the same dates a year earlier (`statementCompare` L12754, `lastYear` L12673), "Comparativo (Q)" or "Comparativo sin datos" (L12777), "—" for a figure it lacks, the note "la columna anterior se muestra sin cifras, no como un saldo cero" (L12755) | UC-FIN-004 | same since slice 18a (c-44 c, c-113 a; BR-FIN-010): the same months a year earlier by default, "Sin datos" and "—"; deliberate: a period the user picks or removes, and the variation in Q and in % (V136 shows none) |
| Balance sheet comparative at 31 December of the year before (L12785), "Año anterior (Q)" or "Anterior sin datos" (L12808); its result line from January to December of that year (L12787) | UC-FIN-005 | same since slice 18a (BR-FIN-010): December of the year before by default; deliberate: any earlier month-end the user picks or removes, and the variation |
| Balance sheet groups 11; 12 and 13; 21; 22 and 23; 3 (L12790); "Resultado del ejercicio no trasladado al patrimonio" (L12803); "TOTAL ACTIVO", "TOTAL PASIVO + PATRIMONIO + RESULTADO", "DIFERENCIA DE CUADRE" (L12804-12807) | UC-FIN-005 | same; deliberate: the result of earlier years is its own line of equity |
| Changes in equity: "Saldo patrimonial inicial", "Aportes, retiros y movimientos directos", "Resultado integral del período", "PATRIMONIO AL CIERRE" (V52 L3826-3827) | UC-FIN-006 | same; deliberate: earlier years' results are in the opening |
| Changes in equity filters by company, region, agency, branch, cost centre and business line (V52 L3823, L3689-3692) | UC-REP-002 (the result by dimension) | the period result by dimension is UC-REP-002 (built 2026-11-30, slice 11a-1, review P8); the changes in equity by dimension, deferred by the user (2026-11-28 and 2026-11-30), is built since slice 18g (2026-12-12) with the four filters of BR-FIN-016, under the standing decision of 2026-12-11 (the user may put the deferral back; accountant question 11a-2-B stays open) |
| Cash flow by activity and month (V52 L3829-3836; V231 `cashFlowView` L11834, `cashFlowRender` L11837-11839) | UC-FIN-011, UC-FIN-012 | deliberate: the cash is group 111 (F-1 b), not the legacy 110101..110104; each movement is classified by its counterpart through the map of accounts to rubros (BR-TRE-001 revised, BR-TRE-017, BR-FIN-013; provisional on a-67), where the prototype classified by document type, origin and concept; an opening entry apart ("Saldos de apertura"), never financing; "Sin clasificar" apart (BR-FIN-014); a column per month and the figures open the entries behind them |
| V231 menu "Flujo de caja histórico y proyectado" and the report centre's card "Flujo de Efectivo" (L14399, L13303, `VISTAS.flujo` L27050: Treasury's dashboard) | none | deliberate (c-114 a): the statement is its own screen among the statements; the planning is slice 14g's, on the same map |

---

## Use Cases by Actor

### Accounting user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-FIN-001 | Trial balance for any dates of one fiscal year | `GET /api/v1/reports/trial-balance` | `report.read` | BR-FIN-001, BR-FIN-002, BR-FIN-003, BR-FIN-007, BR-APR-005 |
| UC-FIN-002 | Journal book | `GET /api/v1/reports/journal-book` | `report.read` | BR-FIN-001, BR-FIN-002, BR-APR-005 |
| UC-FIN-003 | General ledger of an account | `GET /api/v1/reports/general-ledger` | `report.read` | BR-FIN-001, BR-FIN-002, BR-FIN-007, BR-APR-005 |
| UC-FIN-004 | Income statement with a comparative | `GET /api/v1/reports/income-statement` | `report.read` | BR-FIN-004, BR-FIN-007, BR-FIN-010, BR-APR-005 |
| UC-FIN-005 | Balance sheet with a comparative | `GET /api/v1/reports/balance-sheet` | `report.read` | BR-FIN-005, BR-FIN-007, BR-FIN-010, BR-APR-005 |
| UC-FIN-006 | Changes in equity | `GET /api/v1/reports/equity-changes` | `report.read` | BR-FIN-006, BR-FIN-007, BR-APR-005 |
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

### UC-FIN-001: Trial balance

**Goal:** The user sees, for any range of dates within one fiscal year, every account's opening balance, movements and closing balance, and whether the books balance.

**Description:** One row per account at the chosen level (1 to 6, default 4): a deeper account is added into its ancestor at that level; a posting account above that level shows as itself. Rows with nothing in any column are left out. Voided entries and their reversals both count (BR-FIN-001), so gross movements include them. The range is any two dates of one fiscal year (B4, user 2026-12-01; BR-FIN-003 as revised with slice 18a): until slice 18a it was whole months.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Balanza de comprobación, or changes the range or the level |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-001, BR-FIN-002, BR-FIN-003, BR-FIN-007, BR-APR-005

**Prototype:** V136 `renderBC` L12813-12832 (two dates; columns Código / Cuenta, Inicial deudor, Inicial acreedor, Debe, Haber, Final deudor, Final acreedor; opening from 1900-01-01 with no year reset). Deliberate differences: the range stays in one fiscal year; the year reset of BR-FIN-007 with the row of prior years' results.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the trial balance; the range is the year to date (1 January to today of the current year in `America/Guatemala`), with quick choices for this month, the year to date and a month |
| 2 | Web | Sends `GET /api/v1/reports/trial-balance?from=2026-01-01&to=2026-11-19&level=4` |
| 3 | System | Reads the stored balances of the tenant's periods and the lines of at most two months cut by `from` or `to` (`FinData.balancesBetween`): before `from` for the opening (BR-FIN-007; the days of `from`'s month before it included), from `from` to `to` for the movements |
| 4 | System | Adds each account into its row at the level, computes each row's opening and closing as a debtor or a creditor balance, the row of prior years' results, the totals and the three checks |
| 5 | System | Answers `200` |
| 6 | Web | Shows the table with totals, and a warning banner when a check fails |

#### Error Flows

**E1: Invalid range or level** [api] `QUERY_PARAM_INVALID` (BR-FIN-003, BR-FIN-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `from` or `to` missing or not a real `YYYY-MM-DD` (`params.param` names it), `from` after `to` (`from`), the two in different years (`to`), or `level` outside 1 to 6 (`level`) answers `400` |

#### Alternative Flows

**A1: A year not opened** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year has no periods, so nothing moved in it: answers `200` with the balances carried from earlier years as opening and closing, and no rows at all for a tenant with no earlier year (the periods screen opens a year, UC-PER-002) |

**A2: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv` answers the rows and the totals as a file and writes `report.export` |

**A3: An old link in months** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | A link of the month form (`?anio=2026&de=3&a=4`) opens as the dates of those months, 1 March to 30 April; the API takes dates only |

#### API Endpoint

`GET /api/v1/reports/trial-balance`: synchronous, not paginated (at most the chart, 364 accounts today). Parameters: `from`, `to` (`YYYY-MM-DD`, required, `from` ≤ `to`, one fiscal year), `level` (1 to 6, default 4). The month form (`YYYY-MM`) left the API with slice 18a.

**Counts:** stored balances (C-001) for the whole months; the lines of at most two months cut by `from` or `to`, one range of `journal_entry_line_account_book_idx` per account with a stored balance in that month. From a first day to a last day of a month it reads no line and answers what the month form answered.

**Sample Response** `200`, shortened

```json
{
  "from": "2026-01-01", "to": "2026-11-19", "level": 4,
  "rows": [
    { "accountId": "0193a5c2-8a00-7b10-9c01-0000000000a1", "code": "11101", "name": "CAJA", "family": "ASSET", "level": 4,
      "openingDebit": 0, "openingCredit": 0, "debit": 0, "credit": 12500, "closingDebit": 0, "closingCredit": 12500 }
  ],
  "priorYearsResult": { "openingDebit": 0, "openingCredit": 0, "closingDebit": 0, "closingCredit": 0 },
  "totals": { "openingDebit": 0, "openingCredit": 0, "debit": 12500, "credit": 12500, "closingDebit": 12500, "closingCredit": 12500 },
  "balanced": { "opening": true, "period": true, "closing": true }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-001-01 | Trial balance on screen | Entries this year | Open the trial balance; choose "Este mes"; open an old link `?anio=&de=&a=` | Rows with opening, movements and closing, and totals | No warning when the books balance; the level changes the rows; the dates are in the URL; the old link shows the dates of its months | e2e |
| TC-FIN-001-02 | Movements and closing | Entries in March and April | `from=2026-03-01&to=2026-04-30` | The accounts of those entries | Debit and credit per row; closing as debtor or creditor; totals; the three checks true | api |
| TC-FIN-001-03 | Opening | Entries in January and March | `from=2026-03-01&to=2026-03-31` | March's movements with January's in the opening | Opening debtor or creditor per row | api |
| TC-FIN-001-04 | The year reset | Income and expenses in 2025, entries in 2026 | `from=2026-01-01&to=2026-03-31` | Income and expense accounts open at zero; the row of prior years' results holds 2025's result; balance-sheet accounts carry 2025 | Opening still balances | api |
| TC-FIN-001-05 | Levels | Entries on two accounts under one group | `level=3`, `level=6` | One row for the group at 3; the two accounts at 6 | Same movement totals at every level; the closing balances at each (a debtor and a creditor account under one group net into its row) | api |
| TC-FIN-001-06 | Voided entries count | An entry and its void | The month of both | Both sides of each account carry the original and the reversal | Closing nets to zero (BR-FIN-001) | api |
| TC-FIN-001-07 | Invalid parameters | none | `from=2026-13-01`; `from=2026-03` (the month form); `from` after `to`; two years; `level=7`; no `from` | `400 QUERY_PARAM_INVALID` | `params.param` | api |
| TC-FIN-001-08 | CSV | Entries this year | `Accept: text/csv` | A file with a header row, the rows and the totals | Byte order mark; amounts as decimal text; one `report.export` audit event with the parameters | api |
| TC-FIN-001-09 | No permission | User without `report.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `report.read` | api |
| TC-FIN-001-10 | Tenant isolation | Entries in tenants A and B | `GET` as a user of B | Only B's figures | | api |
| TC-FIN-001-11 | A range cut in two months | Entries on 5 and 20 March and on 10 and 25 April | `from=2026-03-10&to=2026-04-15` | Movements of 20 March and 10 April; 5 March in the opening; 25 April nowhere | The three checks true; a range of whole months answers the same figures as the stored balances alone (`balances`) | api |
| TC-FIN-001-12 | One day | Entries on 9, 10 and 11 March | `from=2026-03-10&to=2026-03-10` | The movements of 10 March; 9 March in the opening | Closing is opening plus the day | api |
| TC-FIN-001-13 | From the 2nd of January | Entries on 1 and 2 January, and income in 2025 | `from=2026-01-02&to=2026-01-31` | 1 January in the opening, the income account's included; 2025's income only in the row of prior years' results | The opening still balances | api |

---

### UC-FIN-002: Journal book

**Goal:** The user reads every entry of a date range in order, with its lines.

**Description:** The entries from the oldest to the newest: by date and, inside a day, in the order they were posted, as in the prototype (`postings` L12103); each with its lines; voided entries and their reversals are both there (BR-FIN-001). A reversal comes after its original, on the original's date (or, for a manual entry's, on a later date chosen at its void, ADR-0021), whatever its number sorts as (user decision 2026-11-20, review P7). Pages follow a cursor.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Libro diario, or changes the range |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-001, BR-FIN-002, BR-APR-005

**Prototype:** `renderDI` L12239 with `journalRecords` L12238 (columns Fecha, Cuenta, Descripción, Concepto/Referencia, Débitos, Créditos; totals per folio and cumulative). Deliberate differences: pages by cursor instead of folios; the range is at most 366 days.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the journal book; the range is the current month |
| 2 | Web | Sends `GET /api/v1/reports/journal-book?from=2026-11-01&to=2026-11-30` |
| 3 | System | Reads one page of entries in date and posting order and their lines, and the totals of the whole range |
| 4 | System | Answers `200` with the page and `nextCursor` when more follow |
| 5 | Web | Shows each entry as a block (number, date, concept, reference, state) with its lines and a closing row "Sumas iguales" with the entry's `total` on both sides (as the prototype's "SUMAS IGUALES", L12256), and "Cargar más" while a next page exists. A reversal is named from `reversalOf` ("Reversión de" and the number in `reference`) |

#### Error Flows

**E1: Invalid range or cursor** [api] `QUERY_PARAM_INVALID`, `CURSOR_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A date that does not parse, `from` after `to`, or a range over 366 days answers `400 QUERY_PARAM_INVALID`; a cursor this endpoint did not give, or gave for another range (for the general ledger: another account or range), answers `400 CURSOR_INVALID`; `size` outside 1 to 200 answers `400 PAGE_SIZE_INVALID` |

**E2: CSV too large** [api] `FIN_EXPORT_TOO_LARGE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv`, the range holds more than 50 000 lines: answers `422` with `params.max`; nothing is written |

#### Alternative Flows

**A1: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv` answers every line of the range (one row per line, with its entry's number, date, concept, reference and state) and writes `report.export` |

#### API Endpoint

`GET /api/v1/reports/journal-book`: synchronous. Pagination mode **cursor** (`cursor`, `size`; default 50 entries, at most 200): the journal is an unbounded table (`db/CLAUDE.md`, "Queries"). A page also ends before the entry that would take it past 5 000 lines, so it may hold fewer entries than `size` and still have a next page. Parameters: `from`, `to` (dates, required, at most 366 days). Sort: date ascending, then the order entries were posted, fixed. The posting order is `journal_entry.posting_seq`, taken from one database sequence when the entry is inserted (one sequence for every company, where the plan of 2026-11-20 said one per company: only its order inside a company is used, no answer shows it, and a cursor names its entry by number, so the value tells a company nothing about another). When drafts exist (UC-APR) it must be taken when a draft is posted.

**Counts:** `totals` of the range: the whole months inside it from the stored balances (C-001), the days of a month cut by `from` or `to` summed from the entries (at most two partial months per request). No count of entries.

**Sample Response** `200`, shortened

```json
{
  "items": [
    { "id": "0193b2a4-5c00-7d20-8e02-000000000101", "number": "DI-2026-000001", "type": "DI", "date": "2026-11-12",
      "concept": "Pago en efectivo a proveedor local", "status": "POSTED", "reference": "FAC-4471", "reversalOf": null, "total": 12500,
      "lines": [
        { "lineNo": 1, "accountCode": "211010101", "accountName": "Proveedores Locales", "description": "Factura 4471", "debit": 12500, "credit": 0 },
        { "lineNo": 2, "accountCode": "111010101", "accountName": "Caja Tienda", "description": null, "debit": 0, "credit": 12500 }
      ] }
  ],
  "page": { "size": 50, "hasNext": false },
  "totals": { "debit": 12500, "credit": 12500 }
}
```

**Error codes:** `FIN_EXPORT_TOO_LARGE` (422), `QUERY_PARAM_INVALID` (400), `CURSOR_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-002-01 | Journal book on screen | Entries this month, one voided, with a reference | Open the journal book | Entries oldest first, each with its lines and its sums | The voided entry and its reversal both show, the entry with its reference, the reversal after it; totals of the range | e2e |
| TC-FIN-002-02 | Order and lines | Entries on three dates, two on one date | `GET` the range | Date ascending, then posting order: a reversal after its original | Lines in `lineNo` order with account code and name; `totals`, also for a range cut inside a month; JSON unless `text/csv` is asked for, and then no audit event | api |
| TC-FIN-002-03 | Pages by cursor | Five entries | `size=2`, then each `nextCursor` | 2, 2, 1 entries | No entry repeated or skipped; `hasNext` false at the end; a cursor used with another range is `CURSOR_INVALID`; a page stops at its line limit (lowered for the test) | api |
| TC-FIN-002-04 | Invalid parameters | none | No `from`; range of 367 days; `cursor=abc`; `size=201` | `400` | `QUERY_PARAM_INVALID`, `CURSOR_INVALID`, `PAGE_SIZE_INVALID` | api |
| TC-FIN-002-05 | CSV | Entries with a concept that starts with `=` | `Accept: text/csv` | One row per line | The concept is prefixed with an apostrophe; `report.export` written | api |
| TC-FIN-002-06 | CSV too large | A range over the cap (the cap lowered for the test) | `Accept: text/csv` | `422 FIN_EXPORT_TOO_LARGE` | `params.max`; no audit event | api |
| TC-FIN-002-07 | No permission | User without `report.read` | `GET` | `403 AUTH_FORBIDDEN` | | api |
| TC-FIN-002-08 | Tenant isolation | Entries in tenants A and B | `GET` as a user of B | Only B's entries | | api |
| TC-FIN-002-09 | Reference and reversal link | A manual entry with a reference; another voided | `GET` the range; then `Accept: text/csv` | `200` | The manual entry has its `reference` and no `reversalOf`; the reversal has `reversalOf` the voided entry's id and its number as `reference`; the CSV has a "Referencia" column after "Concepto" | api |
| TC-FIN-002-10 | Posting order inside a day | Three entries on one day, the second voided after the third was posted | `size=1` and each `nextCursor` | Four pages | The entries in the order they were posted, the reversal last; a cursor naming an entry the tenant does not have is `CURSOR_INVALID` | api |

---

### UC-FIN-003: General ledger of an account

**Goal:** The user follows one account through a date range: every movement and the balance after it.

**Description:** The opening balance of the account at `from` (BR-FIN-007 for families 4 to 6), then its lines in date and posting order (as the journal book) with a running balance, and the totals. The balance is debit less credit: negative means a creditor balance. Pages follow a cursor; the running balance continues across pages.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Libro mayor, chooses an account, or changes the range |

**Preconditions:** Permission `report.read`. The account picker of the web reads the chart, so the screen also needs `account.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-001, BR-FIN-002, BR-FIN-007, BR-FIN-016, BR-APR-005

**Revised by slice 18g (BR-FIN-016, V231 `renderMA41` L20439):** each line carries `branch` and `businessLine` (`{code, name}` or null, shown "Sin asignar"), and four optional filters `regionId`, `branchId`, `costCenterId` and `businessLineId` keep the lines of that value: "Saldo anterior", the running balance and the totals are then those of the matching lines (read from the journal, not the stored balances), the answer says `filtered: true` (absent otherwise), a filter naming another company's value is `404 RESOURCE_NOT_FOUND`, one that is not an id `400 QUERY_PARAM_INVALID`, and a cursor is bound to the filter it was made with (`CURSOR_INVALID` otherwise). The CSV gains "Sucursal" and "Línea de negocio". Unfiltered answers are unchanged.

**Prototype:** V136 `renderMA` L12861-12884 (columns Fecha, Partida, Explicación, Debe, Haber, Saldo; "Cuenta seleccionada" or "Todas las cuentas", L12927; "SALDO ANTERIOR" from 1900 with no year reset). Deliberate differences: one account per request (every account or a range of codes is UC-FIN-010); the year reset; pages by cursor.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses an account; the range is January to today of the current year |
| 2 | Web | Sends `GET /api/v1/reports/general-ledger?accountId=...&from=2026-01-01&to=2026-11-19` |
| 3 | System | Reads the account under RLS, its opening balance (stored balances of the periods before the month of `from`, plus the lines of that month before `from`), one page of its lines, and the totals of the range |
| 4 | System | Answers `200` with the lines and the balance after each |
| 5 | Web | Shows "Saldo anterior", the lines with their running balance, the totals and the closing balance; "Cargar más" while a next page exists |

#### Error Flows

**E1: Account not found** [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `accountId` does not exist or belongs to another tenant: `404`, the same in both cases |

**E2: Invalid parameters** [api] `QUERY_PARAM_INVALID`, `CURSOR_INVALID`, `PAGE_SIZE_INVALID`, `FIN_EXPORT_TOO_LARGE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-FIN-002 E1 and E2; a missing or malformed `accountId`, or a range that crosses a year end (BR-FIN-007), is `400 QUERY_PARAM_INVALID` |

#### Alternative Flows

**A1: A grouping account** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A grouping account has no lines of its own: answers `200` with an opening of zero and no lines. The web's picker offers posting accounts only |

**A2: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv` answers the opening, every line of the range with its balance, and the totals, and writes `report.export` |

#### API Endpoint

`GET /api/v1/reports/general-ledger`: synchronous. Pagination mode **cursor** (`cursor`, `size`; default 100 lines, at most 200). Parameters: `accountId` (required), `from`, `to` (dates, required, both in one fiscal year). Sort: date ascending, number ascending, line ascending, fixed.

**Counts:** the opening comes from the stored balances (C-001) plus at most one month of the account's lines; `totals` the same way as UC-FIN-002 (whole months stored, cut months summed from the account's lines). The running balance of a later page starts from the cursor, which carries the balance after its last row, so no page sums the lines before it. An entry posted between two page loads leaves the later pages one posting behind `totals` until the first page is read again.

**Sample Response** `200`, shortened

```json
{
  "account": { "id": "0193a5c2-8a00-7b10-9c01-0000000000a7", "code": "111010101", "name": "Caja Tienda" },
  "from": "2026-01-01", "to": "2026-11-19", "opening": 0,
  "items": [
    { "entryId": "0193b2a4-5c00-7d20-8e02-000000000101", "number": "DI-2026-000001", "date": "2026-11-12", "lineNo": 2,
      "description": "Pago en efectivo a proveedor local", "debit": 0, "credit": 12500, "balance": -12500 }
  ],
  "page": { "size": 100, "hasNext": false },
  "totals": { "debit": 0, "credit": 12500, "closing": -12500 }
}
```

**Error codes:** `RESOURCE_NOT_FOUND` (404), `FIN_EXPORT_TOO_LARGE` (422), `QUERY_PARAM_INVALID` (400), `CURSOR_INVALID` (400), `PAGE_SIZE_INVALID` (400), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-003-01 | General ledger on screen | Entries on the cash account | Choose the account | Opening, lines with running balance, totals | The last balance equals the closing | e2e |
| TC-FIN-003-02 | Running balance | Three entries on an account | `GET` the range | Lines in order | `balance` after each line; `totals.closing` is the opening plus debits less credits | api |
| TC-FIN-003-03 | Opening in the middle of a month | Entries on 5 and 20 March | `from=2026-03-10` | The entry of 20 March | `opening` holds the entry of 5 March | api |
| TC-FIN-003-04 | The year reset | An expense account with lines in 2025 and 2026; a cash account likewise | `from=2026-01-01` for each | The expense account opens at zero; cash carries 2025 | | api |
| TC-FIN-003-05 | Pages keep the balance | Five lines | `size=2` and each `nextCursor` | 2, 2, 1 lines | The balance of each page continues the one before; a cursor used with another account is `CURSOR_INVALID` | api |
| TC-FIN-003-06 | Unknown account, another tenant's | Account of tenant A | Random id; A's id as a user of B | `404 RESOURCE_NOT_FOUND` for both | Same body | api |
| TC-FIN-003-07 | Invalid parameters | none | No `accountId`; `accountId=abc`; range of 367 days; December to January | `400 QUERY_PARAM_INVALID` | `params.param` | api |
| TC-FIN-003-08 | CSV | Entries on an account | `Accept: text/csv` | Opening row, lines, totals | `report.export` written | api |
| TC-FIN-003-09 | No permission | User without `report.read` | `GET` | `403 AUTH_FORBIDDEN` | | api |
| TC-FIN-003-10 | Posting order inside a day | The same entries, on the cash account | `size=1` and each `nextCursor` | Four pages | The lines in the order their entries were posted, the reversal's last | api |
| TC-FIN-003-11 | By branch (slice 18g, BR-FIN-016) | Four sales lines in March, three with a branch and a business line, one with none | The account's ledger with and without `branchId`; April with the branch | Each line has `branch` and `businessLine` (null for the one with none); the filtered ledger holds the branch's line only, `filtered: true`, "Saldo anterior" of April is the branch's March | Unfiltered answer unchanged and without `filtered`; the CSV has the two columns and "0102 · Sucursal 0102" | api |
| TC-FIN-003-12 | By branch on screen (slice 18g) | An entry with no branch | Open the general ledger of every account; choose a branch | The columns "Sucursal" and "Línea de negocio" with "Sin asignar" on the entry's line; with the branch, the banner says the figures are the filtered lines' and the entry is gone | The choice is in the URL | e2e |

---

### UC-FIN-010: General ledger of every account or a range of codes ("Mayor general")

**Goal:** The user follows every account, or the accounts of a range of codes, through a date range: one block per account with its balance brought forward, every movement with the balance after it, and its totals.

**Description:** The accounts are every posting account whose code is in the range, in any status, that has an opening other than zero at `from` (BR-FIN-007) or a line in the range (BR-FIN-011), by code. Each block holds "Saldo anterior", the account's lines in date and posting order (as UC-FIN-003) with the running balance (debit less credit: negative is a creditor balance), then its totals and closing balance. An account that runs past a page goes on in the next page's first block, marked `continued`, with the balance carried ("saldo trasladado"). The range of dates lies within one fiscal year. A range of codes (`accountFrom`, `accountTo`, both optional) takes the codes from `accountFrom` up to `accountTo`; an `accountTo` that is a grouping code takes that group's descendants too (`111` takes every code under 111). UC-FIN-003 stays the ledger of one account. Decided by B4 (user, 2026-12-01) and the §5d default (the range of codes, the print and the CSV, 2026-12-06).

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Libro mayor, and chooses the scope "Todas las cuentas" or "Rango de cuentas", or changes the range or the codes |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-011, BR-FIN-016, BR-FIN-001, BR-FIN-002, BR-FIN-007, BR-APR-005

**Revised by slice 18g (BR-FIN-016, V231 `renderMayor41` L20439):** as UC-FIN-003, each line carries `branch` and `businessLine` and the four filters `regionId`, `branchId`, `costCenterId` and `businessLineId` apply to every block: the accounts shown are those with an opening other than zero or a line among the matching lines, each block's opening, running balance, totals and closing are the matching lines', the answer says `filtered: true`, and the cursor is bound to the filter. The stored line counts that size a page stay an upper bound. The CSV gains "Sucursal" and "Línea de negocio" and carries the filter in its `report.export` event.

**Prototype:** V136 `renderMA` L12861-12884 with "Alcance: Todas las cuentas" (L12927): a block "CÓDIGO · NOMBRE" per account with an opening or a movement, "SALDO ANTERIOR", the lines, "TOTALES … · SALDO FINAL", and "(CONTINUACIÓN) · SALDO TRASLADADO" at a page break of 28 units. Deliberate differences: the range of codes; pages by cursor (the legal folios later, BR-REP-001); the year reset (BR-FIN-007); every status.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses the scope "Todas las cuentas" (or "Rango de cuentas" and the two codes); the range is January 1 to today of the current year |
| 2 | Web | Sends `GET /api/v1/reports/general-ledger-book?from=2026-01-01&to=2026-11-19` (with `accountFrom=111&accountTo=112` for a range) |
| 3 | System | In one `REPEATABLE READ` snapshot, reads every posting account's opening at `from` and movements of the range (`FinData.balancesBetween`), keeps the accounts in the codes that have an opening other than zero or a line, takes them by code from the cursor, and picks the page's accounts by the stored line counts of the range's months until `size` lines |
| 4 | System | Reads the page's lines in one statement, one range of `journal_entry_line_account_book_idx` per account, and the accounts' statuses; computes each line's running balance |
| 5 | System | Answers `200` with one block per account, the last one continued when it runs past the page, and `nextCursor` when more follow |
| 6 | Web | Shows each block as "{código} · {nombre}" ("Inactiva" for an inactive account), "Saldo anterior", the lines, then "Totales · saldo final"; a continued block reads "(continuación) · saldo trasladado"; "Cargar más" while a next page exists |

#### Error Flows

**E1: Invalid parameters** [api] `QUERY_PARAM_INVALID`, `CURSOR_INVALID`, `PAGE_SIZE_INVALID` (BR-FIN-007, BR-FIN-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `from` or `to` missing or not a real date (`params.param` names it), `from` after `to` (`from`), a range across a year end (`to`, BR-FIN-007), `accountFrom` or `accountTo` not 1 to 9 digits (it), `accountFrom` above `accountTo` and not starting with it (`accountFrom`), or an unknown parameter answers `400 QUERY_PARAM_INVALID`; a cursor this endpoint did not give, or gave for other dates or codes, or naming an entry the tenant does not have, answers `400 CURSOR_INVALID`; `size` outside 1 to 200 answers `400 PAGE_SIZE_INVALID` with `params.max` |

**E2: CSV too large** [api] `FIN_EXPORT_TOO_LARGE` (BR-FIN-011)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv`, the accounts of the range hold more than 50 000 lines in it (counted only as far as the limit): answers `422` with `params.max`; nothing is written. The web says to narrow the dates or the codes (user, 2026-12-07) |

#### Alternative Flows

**A1: An account that runs past the page** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The page's last block stops at `size` lines with `totals` `null`; the next page's first block is the same account, `continued` true, its `opening` the balance after the last line shown, and its totals once it ends |

**A2: An account with only an opening** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A block with no lines, its totals zero and its closing the opening; it counts as one line of the page. An account with no opening and no line in the range is left out |

**A3: Nothing in the range** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No account of the codes has an opening or a line: `200` with no items and no next page |

**A4: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv` answers, account by account, an opening row ("Saldo anterior"), its lines with their balance and a totals row ("Totales"), columns Código, Cuenta, Fecha, Partida, Descripción, Debe, Haber, Saldo, and writes `report.export` with the dates and the codes |

**A5: Print** (at Step 6)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Loads every page before printing, up to the books' limit of about 5 000 rows (`PRINT_MAX_ROWS`); past it, refuses and says to narrow the dates or the codes or to download the CSV |

#### API Endpoint

`GET /api/v1/reports/general-ledger-book`: synchronous. Pagination mode **cursor** (`cursor`, `size`; `size` counts lines: default 100, at most 200; an account with an opening and no line counts as one). Parameters: `from`, `to` (dates, required, `from` ≤ `to`, one fiscal year), `accountFrom`, `accountTo` (optional, `^[0-9]{1,9}$`). An account is in the range when `code >= accountFrom` and (`code <= accountTo` or `code` starts with `accountTo`), compared as text in byte order (`COLLATE "C"`; codes are digits). Sort: account code, then date, posting order and line ascending, fixed. No filter beyond the codes; no partner column (slice 12e adds the partner to the books).

A page takes the accounts by code from the cursor and counts each by the stored line counts of the range's months (an upper bound of its lines in the range), so it holds at most `size` lines, may hold fewer and still have a next page, and always holds at least one line or one finished block. The cursor carries the last block's account code, whether it finished, and for an unfinished block the date, entry number and line of its last line and the balance after it; it is bound to `from`, `to`, `accountFrom` and `accountTo`. An entry posted between two page loads leaves the later pages one posting behind the first page's figures, as UC-FIN-003.

**Counts:** the openings and the totals from the stored balances (C-001) and the lines of at most two months cut by `from` or `to` (`FinData.balancesBetween`); the page's size from the stored line counts (`line_count`); no count of lines except the CSV's, which stops at the limit.

**Sample Response** `200`, shortened

```json
{
  "from": "2026-01-01", "to": "2026-11-19", "accountFrom": "111", "accountTo": "112",
  "items": [
    { "account": { "id": "0193a5c2-8a00-7b10-9c01-0000000000a7", "code": "111010101", "name": "Caja Tienda", "status": "ACTIVE" },
      "continued": false, "opening": 60000,
      "lines": [
        { "entryId": "0193b2a4-5c00-7d20-8e02-000000000101", "number": "DI-2026-000001", "date": "2026-11-12", "lineNo": 2,
          "description": "Pago en efectivo a proveedor local", "debit": 0, "credit": 12500, "balance": 47500 }
      ],
      "totals": { "debit": 0, "credit": 12500, "closing": 47500 } },
    { "account": { "id": "0193a5c2-8a00-7b10-9c01-0000000000b2", "code": "111020101", "name": "Banco Industrial", "status": "ACTIVE" },
      "continued": false, "opening": 0, "lines": [ "…" ], "totals": null }
  ],
  "page": { "size": 100, "hasNext": true, "nextCursor": "Z2VuZXJhbC1sZWRnZXItYm9vay…" }
}
```

`accountFrom` and `accountTo` are `null` when not given.

**Error codes:** `QUERY_PARAM_INVALID` (400), `CURSOR_INVALID` (400), `PAGE_SIZE_INVALID` (400), `FIN_EXPORT_TOO_LARGE` (422), `AUTH_FORBIDDEN` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-010-01 | Every account on screen | Entries this year | "Libro mayor", scope "Todas las cuentas"; then "Rango de cuentas" 111 to 112 | A block per account with "Saldo anterior", its lines and "Totales · saldo final"; then only the accounts under 111 and 112 | The scope and the codes are in the URL; each block's last balance is its closing | e2e |
| TC-FIN-010-02 | Blocks and order | Entries on three accounts, one voided; a fourth account with only an opening; a fifth with nothing | `GET` the year | Four blocks by code | Opening, lines in date and posting order with the running balance, totals and closing per block; the entry and its reversal both lines (BR-FIN-001); the opening-only block has no lines and its closing is its opening; the fifth account absent | api |
| TC-FIN-010-03 | A range of codes | Entries on accounts under 111, 112 and 211 | `accountFrom=111&accountTo=112`; `accountFrom=112010102`; `accountTo=111`; `accountFrom=111020101&accountTo=111` | The accounts of each range | A grouping `accountTo` takes its descendants; `accountFrom` alone runs to the last code; `accountTo` alone from the first | api |
| TC-FIN-010-04 | Openings and the year reset | An expense account and a cash account with lines in 2025 and 2026; lines on 5 March | `from=2026-01-01`; `from=2026-03-10` | The expense account opens 2026 at zero, cash carries 2025; from 10 March the opening holds 5 March | | api |
| TC-FIN-010-05 | Pages and the carried balance | Five lines on one account, three on another, one with only an opening | `size=2` and each `nextCursor` | Every line once, in order | A block that runs past a page has `totals` `null`, and the next page's first block is it again with `continued` and the balance carried as `opening`; the opening-only block counts as one; a cursor used with other dates or codes is `CURSOR_INVALID` | api |
| TC-FIN-010-06 | An inactive account | An account with lines, then inactivated | `GET` the year | Its block is there | `account.status` is `INACTIVE` | api |
| TC-FIN-010-07 | Invalid parameters | none | No `from`; December to January; `accountFrom=abc`; `accountTo=1234567890`; `accountFrom=112&accountTo=111`; `size=201`; `cursor=abc`; `accountId=…` | `400` | `QUERY_PARAM_INVALID` with `params.param`, `PAGE_SIZE_INVALID`, `CURSOR_INVALID` | api |
| TC-FIN-010-08 | CSV | Entries on two accounts | `Accept: text/csv`; then over the cap (lowered for the test) | Per account an opening row, its lines and a totals row; then `422 FIN_EXPORT_TOO_LARGE` | `report.export` written with the dates and codes; `params.max` and no audit event when refused | api |
| TC-FIN-010-09 | No permission | User without `report.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `report.read` | api |
| TC-FIN-010-10 | Tenant isolation | Entries in tenants A and B | `GET` as a user of B | Only B's accounts and lines | | api |
| TC-FIN-010-11 | Nothing in the range | A tenant with no entries; a range of codes with none | `GET` | `200` with no items | `hasNext` false | api |
| TC-FIN-010-12 | By branch (slice 18g, BR-FIN-016) | Lines on three branches in March and April | The book with and without `branchId`; a cursor of the unfiltered book used with the filter | Only the accounts with lines of the branch, `filtered: true`; the cursor is `CURSOR_INVALID` | Each block's totals are the branch's; each line carries `branch`; the CSV has the two columns | api |

---

### UC-FIN-004: Income statement

**Goal:** The user sees the result of a range of months and, beside it, the result of another period with the variation.

**Description:** Net sales, cost of sales, gross profit, operating expenses, operating result, other income, financial items and the result before ISR (BR-FIN-004), with the accounts of each section at level 5 as detail. No ISR is computed. Preliminary. Since slice 18a, a comparative column for a range of months of one fiscal year that ends before the statement's starts (BR-FIN-010; c-44 c, c-113 a): computed by the same sections, with the variation in Q and in % of the comparative's absolute value, or "no data" when that period has no journal line.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Estado de resultados, or changes the range or the comparative |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-004, BR-FIN-007, BR-FIN-010, BR-FIN-016, BR-FIN-017, BR-APR-005

**Revised by slice 18g (BR-FIN-016, BR-FIN-017):** four optional filters `regionId`, `branchId`, `costCenterId` and `businessLineId` (all together, ANDed) read the journal lines they keep instead of the stored balances; the comparative column is filtered alike; the answer says `filtered: true` (absent otherwise), and its result for one value equals UC-REP-002's row for it (BR-REP-005). A filter naming another company's value is `404 RESOURCE_NOT_FOUND`; one that is not an id, `400 QUERY_PARAM_INVALID`. Each section of gross sales, cost of sales and operating expenses also carries `groups`, the named rows of BR-FIN-017 (`GOODS_SALES`, `SERVICE_INCOME`, `OTHER_SALES`; `PRODUCT_COSTS`, `SERVICE_COSTS`, `OTHER_COSTS`; `OPERATING_612`, `OTHER_EXPENSES`; "the rest" only when not zero), which add up to the section and, with a comparative, carry their own `compare`. The sections' amounts are unchanged. The CSV lists the named rows before the section's accounts.

**Prototype:** V136 `renderER` L12775-12780, `resultRows` L12756-12772, `statementCompare` L12754 (the same dates a year earlier, "Comparativo sin datos" and the note of L12755). Deliberate differences: whole months; the sections are computed so that their result always equals income less costs and expenses of the range (the figure the other two statements use); the comparative's period chosen by the user, and the variation (V136 shows none).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the income statement; the range is January to the current month, and "Comparar con" the same months a year earlier (on by default, changeable, removable) |
| 2 | Web | Sends `GET /api/v1/reports/income-statement?from=2026-01&to=2026-11&compareFrom=2025-01&compareTo=2025-11` |
| 3 | System | Sums the stored balances of the range for families 4, 5 and 6 into the sections of BR-FIN-004 |
| 4 | System | With a comparative, in the same snapshot: whether the compared months hold any journal line (`line_count`), and their stored balances summed into the same sections (BR-FIN-010); each row present in either column shows in both |
| 5 | System | Answers `200` with each section's amount, its detail rows and the result, each with its comparison when one was asked |
| 6 | Web | Shows the statement with a "Preliminar" tag and the columns Actual, Comparativo, Variación and Var. %; without data the comparative's head reads "Sin datos" and its cells "—" |

#### Error Flows

**E1: Invalid range or comparative** [api] `QUERY_PARAM_INVALID` (BR-FIN-007, BR-FIN-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-FIN-001 E1 in months (`from`, `to` as `YYYY-MM`), without `level`; and `compareFrom` or `compareTo` not `YYYY-MM` (it), only one of them (the missing one), `compareFrom` after `compareTo` (`compareFrom`), the two in different years (`compareTo`), or `compareTo` not before `from` (`compareTo`): `400` with `params.param` |

#### Alternative Flows

**A1: CSV** (at Step 2): with `Accept: text/csv`, one row per section and detail row; with a comparative, the columns "Comparativo", "Variación" and "Variación %" after "Importe" (the percentage with two decimals; empty cells without data or on a zero base); writes `report.export` with the comparative's months.

**A2: No data in the compared period** (at Step 4) [BR-FIN-010]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No journal line in the compared months: `comparative.hasData` is false and every comparative figure (`amount`, `variation`, `variationBp`) is `null`, never zero. An entry and its void in those months are data: their figures are zero |

**A3: Without a comparative** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `compareFrom` and `compareTo` the answer is the one before slice 18a: no `comparative` and no `compare` on any section or row |

#### API Endpoint

`GET /api/v1/reports/income-statement`: synchronous, not paginated. Parameters: `from`, `to` (`YYYY-MM`, required, same year); `compareFrom`, `compareTo` (`YYYY-MM`, both or neither, same year, `compareTo` before `from`).

**Counts:** stored balances (C-001); "no data" from the stored `line_count` of the compared months, not from their amounts.

**The comparison** (BR-FIN-010), only when asked: the answer gains `comparative` {`from`, `to`, `hasData`, `result`}, and every section and row a `compare` object {`amount`, `variation`, `variationBp`}: the comparative amount, the variation (current less comparative) and the variation in basis points of the comparative's absolute value (`(amount - comparative) × 10 000 / |comparative|`, rounded half away from zero; `null` when the comparative is zero). `comparative.result` compares `result`. A row only in the comparative carries `amount` 0; a row only in the current period a comparative `amount` of 0 (with data). Without data all three figures are `null`.

**Sections** (`key`, in order; `amount` in the natural sign of the section):

| Key | Holds | Sign |
|---|---|---|
| `GROSS_SALES` | Family 41 without the discount accounts 4110105 and 4110205 | credit less debit |
| `SALES_DISCOUNTS` | Accounts under 4110105 and 4110205 | debit less credit |
| `NET_SALES` | `GROSS_SALES` less `SALES_DISCOUNTS` | computed |
| `COST_OF_SALES` | Family 5 | debit less credit |
| `GROSS_PROFIT` | `NET_SALES` less `COST_OF_SALES` | computed |
| `OPERATING_EXPENSES` | Family 6 without 6130101 and 6130102 | debit less credit |
| `OPERATING_RESULT` | `GROSS_PROFIT` less `OPERATING_EXPENSES` | computed |
| `OTHER_INCOME` | Family 4 outside 41 (42 today) | credit less debit |
| `FINANCIAL_INCOME` | Accounts under 6130102 | credit less debit |
| `FINANCIAL_EXPENSES` | Accounts under 6130101 | debit less credit |
| `RESULT_BEFORE_TAX` | `OPERATING_RESULT` plus `OTHER_INCOME` plus `FINANCIAL_INCOME` less `FINANCIAL_EXPENSES` | computed |

**Sample Response** `200`, shortened (with a comparative; without one, no `comparative` and no `compare`)

```json
{
  "from": "2026-01", "to": "2026-11", "preliminary": true,
  "sections": [
    { "key": "GROSS_SALES", "amount": 500000, "compare": { "amount": 400000, "variation": 100000, "variationBp": 2500 },
      "rows": [ { "code": "4110101", "name": "VENTAS DE ABARROTES", "amount": 500000,
                  "compare": { "amount": 400000, "variation": 100000, "variationBp": 2500 } } ] },
    { "key": "NET_SALES", "amount": 500000, "compare": { "amount": 400000, "variation": 100000, "variationBp": 2500 }, "rows": [] }
  ],
  "result": 120000,
  "comparative": { "from": "2025-01", "to": "2025-11", "hasData": true,
                   "result": { "amount": -30000, "variation": 150000, "variationBp": 50000 } }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-004-01 | Income statement on screen | Sales and expenses this year | Open the statement; then compare with months of this year; then remove the comparative | The sections with their amounts and the result; the comparative a year earlier reads "Sin datos" with "—"; then the columns Comparativo, Variación and Var. % with figures; then one column | A "Preliminar" tag; the comparative is in the URL | e2e |
| TC-FIN-004-02 | Sections | A sale, a discount, a cost, an expense, other income and a financial expense | The range of all | Each section's amount | `NET_SALES`, `GROSS_PROFIT`, `OPERATING_RESULT` and `result` follow BR-FIN-004; an account under 6130102 is financial income, not a negative expense | api |
| TC-FIN-004-03 | The result is income less costs and expenses | The same | The range | `result` equals credits less debits of families 4, 5 and 6 | The same figure as UC-FIN-005's `yearResult` for the year to date | api |
| TC-FIN-004-04 | Only the range | Sales in February and May | `from=2026-03&to=2026-05` | May only | | api |
| TC-FIN-004-05 | Invalid parameters, permission, tenant | none | Two years; no permission; tenant B | `400`, `403`, B's figures only | | api |
| TC-FIN-004-06 | CSV | Sales this year | `Accept: text/csv` | Sections and detail rows | `report.export` written | api |
| TC-FIN-004-07 | The comparative | Sales and expenses in 2025 and in 2026, an account only in 2025, a section zero in 2025 | `from=2026-01&to=2026-03&compareFrom=2025-01&compareTo=2025-03`; then `Accept: text/csv` | Each section, row and the result with its comparison | Amounts as BR-FIN-004 for 2025's months; variation and basis points rounded half away from zero; `variationBp` `null` on a zero comparative; the 2025-only row shows with `amount` 0; the CSV has "Comparativo", "Variación", "Variación %" and its audit event the comparative's months | api |
| TC-FIN-004-08 | No data | Nothing in 2025; then an entry and its void in March 2025 | The same | `hasData` false, every comparative figure `null`; then `hasData` true with zeros | | api |
| TC-FIN-004-09 | Without a comparative | Entries this year | `from`, `to` only | The answer before slice 18a | No `comparative` key and no `compare` key anywhere | api |
| TC-FIN-004-10 | Invalid comparative | none | `compareFrom` alone; `compareTo=2025-13`; `compareFrom=2025-05&compareTo=2025-03`; two years; `compareTo` equal to `from` | `400 QUERY_PARAM_INVALID` | `params.param` as E1 | api |
| TC-FIN-004-11 | By dimension (slice 18g, BR-FIN-016) | Lines on two regions, three branches, a cost centre and two business lines, and a line with none | The statement with `branchId`, `regionId`, `businessLineId`, `costCenterId`, two together, and a comparative | `filtered: true`; the result of each filter is that of the matching lines, the region's that of its branches, two filters ANDed, the comparative filtered alike | The branch's result equals UC-REP-002's row for it; an unfiltered answer is unchanged and has no `filtered` | api |
| TC-FIN-004-12 | The named rows (BR-FIN-017) | Sales of goods, a service cost, a 612 expense and another family-6 expense | `GET` | `groups` on gross sales, cost of sales and operating expenses | Each section's groups add up to its amount; "the rest" rows only when not zero; the sections' amounts are unchanged | api |
| TC-FIN-004-13 | Bad filters | Another company's branch | `branchId` of another company; `branchId=no`; `projectId` | `404 RESOURCE_NOT_FOUND`; `400 QUERY_PARAM_INVALID` for the others | UC-FIN-006 answers the same | api |
| TC-FIN-004-14 | By dimension on screen, the named rows (slice 18g) | The demo company | Open the income statement; choose a branch; reload; choose "Todas" | The named rows "Ventas de bienes y productos", "Ingresos por servicios y arrendamientos" and "Gastos de operación (612)"; with a branch the banner of the filtered figures and `sucursal=` in the URL, kept on reload and removed by "Todas" | | e2e |

---

### UC-FIN-005: Balance sheet

**Goal:** The user sees assets, liabilities and equity at the end of a month, whether they balance, and beside them another month-end with the variation.

**Description:** Five groups (BR-FIN-005) with their accounts at the chosen level as detail (1 to 6, default 4, as the trial balance and the prototype's "Nivel de presentación", L12926; since 2026-11-20, review P3), then two computed lines of equity: the result of the year to date, and the result of the years before (BR-FIN-007). The difference between assets and liabilities plus equity is shown and flagged. Preliminary. Since slice 18a, a comparative column at the end of an earlier month (BR-FIN-010; c-44 c, c-113 a), computed by the same groups inside its own fiscal year, with the variation, or "no data" when no journal line exists up to it.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Balance general, or changes the month or the comparative |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-005, BR-FIN-007, BR-FIN-010, BR-APR-005

**Prototype:** V136 `renderBG` L12784-12812 (groups 11, 12-13, 21, 22-23, 3; "Resultado del ejercicio no trasladado al patrimonio"; a difference line; the comparative at 31 December of the year before, "Anterior sin datos"). Deliberate differences: as of the end of a month; prior years' results are their own line of equity instead of showing as a difference; the comparative's month chosen by the user, and the variation.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the balance sheet; the month is the current one, the level 4, and "Comparar con" December of the year before (on by default, changeable, removable) |
| 2 | Web | Sends `GET /api/v1/reports/balance-sheet?asOf=2026-11&level=4&compareAsOf=2025-12` |
| 3 | System | Sums the stored balances up to that month: all years for families 1 to 3, the year to date for the result, the years before for the prior results |
| 4 | System | With a comparative, in the same snapshot: whether any journal line exists up to `compareAsOf` (`line_count`), and the same sums at its end, inside its own fiscal year (BR-FIN-010); each row present in either column shows in both |
| 5 | System | Answers `200` with the groups, the two result lines, the totals, the difference and `balanced`, each with its comparison when one was asked |
| 6 | Web | Shows assets on one side and liabilities and equity on the other, a "Preliminar" tag, a warning when it does not balance, and the columns Actual, Comparativo, Variación and Var. % ("Sin datos" and "—" without data) |

#### Error Flows

**E1: Invalid month, level or comparative** [api] `QUERY_PARAM_INVALID` (BR-FIN-010): `asOf` missing or not `YYYY-MM`, `level` not 1 to 6, or `compareAsOf` not `YYYY-MM` or not before `asOf` (`params.param` names it).

#### Alternative Flows

**A1: CSV** (at Step 2): with `Accept: text/csv`, one row per group, detail row and total; with a comparative, the columns "Comparativo", "Variación" and "Variación %" after "Importe"; writes `report.export` with `compareAsOf`.

**A2: No data up to the compared month** (at Step 4) [BR-FIN-010]: `comparative.hasData` false and every comparative figure `null`, as UC-FIN-004 A2.

**A3: Without a comparative** (at Step 2): without `compareAsOf` the answer is the one before slice 18a.

#### API Endpoint

`GET /api/v1/reports/balance-sheet`: synchronous, not paginated. Parameters: `asOf` (`YYYY-MM`, required), `level` (1 to 6, default 4: each detail row is an account of that level with its descendants added in, as UC-FIN-001), `compareAsOf` (`YYYY-MM`, optional, before `asOf`, in any earlier year).

**Counts:** stored balances (C-001); "no data" from the stored `line_count` up to `compareAsOf`.

**Groups** (`key`): `CURRENT_ASSETS` (11), `NON_CURRENT_ASSETS` (12, 13), `CURRENT_LIABILITIES` (21), `NON_CURRENT_LIABILITIES` (22, 23), `EQUITY` (3). Assets are debit less credit; liabilities and equity credit less debit.

**The comparison** (BR-FIN-010), only when asked: every group and row gains `compare` {`amount`, `variation`, `variationBp`} as UC-FIN-004, and the answer `comparative` {`asOf`, `hasData`, `yearResult`, `priorYearsResult`, `totalAssets`, `totalLiabilitiesAndEquity`, `difference`}, each line a `compare` object of its own.

**Sample Response** `200`, shortened (with a comparative and no data)

```json
{
  "asOf": "2026-11", "level": 3, "preliminary": true,
  "groups": [ { "key": "CURRENT_ASSETS", "amount": 250000, "compare": { "amount": null, "variation": null, "variationBp": null },
                "rows": [ { "code": "111", "name": "EFECTIVO Y EQUIVALENTES", "amount": 250000,
                            "compare": { "amount": null, "variation": null, "variationBp": null } } ] } ],
  "yearResult": 120000, "priorYearsResult": 30000,
  "totalAssets": 250000, "totalLiabilitiesAndEquity": 250000, "difference": 0, "balanced": true,
  "comparative": { "asOf": "2025-12", "hasData": false,
                   "yearResult": { "amount": null, "variation": null, "variationBp": null }, "…": "…" }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-005-01 | Balance sheet on screen | Entries this year | Open the balance sheet; then choose level 6; then compare with a month of this year; then remove the comparative | Groups, the result lines, totals; then the posting accounts as rows; the comparative at December of the year before reads "Sin datos"; then figures and variations; then one column | No warning when it balances; the level and the comparative are in the URL and the totals do not change | e2e |
| TC-FIN-005-02 | Groups and balance | A capital contribution, a purchase on credit, a sale | The month of the last | Each group's amount | `totalAssets` equals `totalLiabilitiesAndEquity`; `yearResult` is the sale less its cost | api |
| TC-FIN-005-03 | Prior years | A profit in 2025, entries in 2026 | `asOf=2026-03` | `priorYearsResult` is 2025's result; `yearResult` only 2026's | Still balanced, with no closing entry | api |
| TC-FIN-005-04 | As of a month | Entries in March and May | `asOf=2026-04` | March only | | api |
| TC-FIN-005-05 | Invalid parameters, permission, tenant | none | `asOf=2026`; no permission; tenant B | `400`, `403`, B's figures only | | api |
| TC-FIN-005-06 | CSV | Entries this year | `Accept: text/csv` | Groups, detail rows, totals | `report.export` written | api |
| TC-FIN-005-07 | Level | Entries this year | `level` 2, 3, 6; then 0, 7 and `x` | The detail rows are accounts of that level | Groups and totals the same at every level; `400 QUERY_PARAM_INVALID` with `params.param` `level`; the CSV follows the level | api |
| TC-FIN-005-08 | The comparative | Entries in 2025 and 2026 | `asOf=2026-03&compareAsOf=2025-12`; then `Accept: text/csv` | Each group, row and computed line with its comparison | The comparative equals the balance sheet `asOf=2025-12` (its own fiscal year: 2025's result is its `yearResult`, the years before its prior results); a row in one column only shows in both; the CSV has the three columns | api |
| TC-FIN-005-09 | No data | Entries only from 2026 | `asOf=2026-03&compareAsOf=2025-12` | `hasData` false, every comparative figure `null` | Never zero | api |
| TC-FIN-005-10 | Invalid comparative, unchanged answer | Entries this year | `compareAsOf=2026-03` with `asOf=2026-03`; `compareAsOf=2026-13`; then no `compareAsOf` | `400 QUERY_PARAM_INVALID` with `params.param` `compareAsOf`; then the answer before slice 18a | No `comparative` and no `compare` key without the parameter | api |

---

### UC-FIN-006: Changes in equity

**Goal:** The user sees how equity moved in a range of months.

**Description:** Opening equity, the direct movements of the accounts of family 3, the result of the range, and closing equity (BR-FIN-006). Opening equity holds family 3 before the range, the prior years' results and the result of the year before the range. Preliminary.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Cambios en el patrimonio, or changes the range |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-006, BR-FIN-007, BR-FIN-016, BR-APR-005

**Revised by slice 18g (BR-FIN-016, V231 `equityView` L11827):** the same four optional filters: the opening, the movements of the equity accounts and the period result read only the matching lines, the answer says `filtered: true`, and equity accounts rarely carry a dimension (accountant flag 11a-2-B), so a filtered answer is often only the result. Errors as UC-FIN-004.

**Prototype:** `equityView` L3822, `equityRender` L3825. Deliberate differences: whole months; prior years' results are in the opening (BR-FIN-007).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the statement; the range is January to the current month |
| 2 | Web | Sends `GET /api/v1/reports/equity-changes?from=2026-01&to=2026-11` |
| 3 | System | Computes the opening, the movements of family 3 by account at level 3, the result of the range and the closing |
| 4 | System | Answers `200` |
| 5 | Web | Shows the four parts with a "Preliminar" tag |

#### Error Flows

**E1: Invalid range** [api] `QUERY_PARAM_INVALID`: as UC-FIN-001 E1, without `level`.

#### Alternative Flows

**A1: CSV** (at Step 2): with `Accept: text/csv`, one row per part and movement; writes `report.export`.

#### API Endpoint

`GET /api/v1/reports/equity-changes`: synchronous, not paginated. Parameters: `from`, `to` (`YYYY-MM`, required, same year).

**Counts:** stored balances (C-001).

**Sample Response** `200`

```json
{
  "from": "2026-01", "to": "2026-11", "preliminary": true,
  "openingEquity": 1030000,
  "movements": [ { "code": "311", "name": "PATRIMONIO", "amount": 0 } ],
  "periodResult": 120000,
  "closingEquity": 1150000
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-006-01 | Changes in equity on screen | Entries this year | Open the statement | Opening, movements, result, closing | A "Preliminar" tag | e2e |
| TC-FIN-006-02 | The four parts | A capital contribution in February, a sale in March | `from=2026-02&to=2026-03` | The contribution as a movement, the sale in the result | `closingEquity` is the opening plus movements plus result | api |
| TC-FIN-006-03 | Agrees with the balance sheet | The same | The year to March | `closingEquity` equals the balance sheet's equity group plus its two result lines as of March | | api |
| TC-FIN-006-04 | Invalid parameters, permission, tenant | none | Two years; no permission; tenant B | `400`, `403`, B's figures only | | api |
| TC-FIN-006-05 | CSV | Entries this year | `Accept: text/csv` | The four parts and the movements | `report.export` written | api |
| TC-FIN-006-06 | By dimension (slice 18g, BR-FIN-016) | Capital lines with and without a branch, and results on two regions | `GET` with `branchId` and with `regionId` | `filtered: true`; only the matching lines | The period result is the income statement's for the same filter | api |

### UC-FIN-011: Cash-flow statement ("Estado de flujo de efectivo")

**Goal:** The user sees where the company's cash came from and went, month by month, by activity and rubro.

**Description:** The direct method (BR-TRE-001, provisional on the accountant's a-67): for each month of a range of one fiscal year, the opening cash, the inflows and outflows of the operating, investing and financing activities, each by rubro, the cash with no rubro ("Sin clasificar"), the cash of opening entries ("Saldos de apertura"), the net change and the closing cash (BR-FIN-012). A cash movement is classified by its counterpart accounts' rubros (BR-FIN-013, BR-TRE-017), gross by line. The cash is every posting account under group 111, in any status (`treasury.api.CashAccounts`, F-1 b). Nothing is stored: the statement reads the stored balances (C-001) for the opening and the closing, and the journal's lines for the classification, so a change of the map restates every statement. Preliminary.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, "Flujo de efectivo", or changes the year or the months |

**Preconditions:** Permission `report.read` (list 18e, decision 2: as the balance sheet, which shows the cash to the same permission).

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-012, BR-FIN-013, BR-FIN-014, BR-TRE-001, BR-TRE-017, BR-FIN-001, BR-FIN-007, BR-APR-005

**Prototype:** V231 `cashFlowView` L11834, `cashFlowRender` L11837-11839 (the legacy cash accounts 110101..110104; AF or ACTIVOS investing, AP, CI, "capital" or "préstamo" financing). Deliberate differences: the cash of group 111, classified by the counterpart through the map; the AP opening apart, never financing.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the statement; the range is January to the current month of the current year |
| 2 | Web | Sends `GET /api/v1/reports/cash-flow?year=2026&fromMonth=1&toMonth=11` |
| 3 | System | Reads the cash accounts and the map, the cash's stored balances up to the range (the opening of each month) and, in one statement, the other lines of every entry with cash lines in the range, summed by month, opening flag and account |
| 4 | System | Classifies each account's sums by its effective rubro and activity, adds the months up, and checks opening plus net change against the stored closing |
| 5 | System | Answers `200` |
| 6 | Web | Shows the months as columns, the activities with their rubros folded, "Sin clasificar" and "Saldos de apertura", the opening and the closing rows, and the check "Cuadra con Caja y bancos"; each figure opens UC-FIN-012 |

#### Error Flows

**E1: Invalid parameters** [api] `QUERY_PARAM_INVALID` (BR-FIN-012): an unknown parameter, a parameter twice, a `year` that is not a whole number from 2000 to 2100, a month outside 1 to 12, or `fromMonth` after `toMonth` answers `400` with `params.param`.

#### Alternative Flows

**A1: CSV** (at Step 2): with `Accept: text/csv`, a file of rows `Mes, Línea, Actividad, Rubro, Entradas, Salidas, Neto`: for each month its opening row, each rubro's row under its activity, the activity's net, "Sin clasificar", "Saldos de apertura", the net change and the closing; the title row names "Estado de flujo de efectivo (método directo) · PRELIMINAR". Writes `report.export`.

**A2: Defaults:** without `year` the current year (Guatemala date), without `fromMonth` January, without `toMonth` the current month of the current year (December of any other year).

**A3: Print:** the web prints the screen through its print layout: the title, the method, the company, the range and "PRELIMINAR".

#### API Endpoint

`GET /api/v1/reports/cash-flow`: synchronous, not paginated. Parameters: `year`, `fromMonth`, `toMonth` (all optional, A2). One snapshot (`REPEATABLE READ`), so the opening, the lines and the closing agree.

**Counts:** stored balances (C-001) for the opening and the closing; the classification reads the cash accounts' lines through `journal_entry_line_account_book_idx` and their entries' other lines through `journal_entry_line_entry_uq`, measured on the 720 000-line volume (`ReportPlanTest`, `build/cash-flow-plans.txt`, 2026-12-09, warm, median of five). With a tenth of the entries on the cash, a year (UC-FIN-011, January to December) takes 57-63 ms (at the 60 ms budget), a month 7 ms and a page of movements (UC-FIN-012, its entries and its totals) 8-13 ms, the plan the same with sequential scans off. With every entry on the cash (the worst case, 120 000 cash entries a year) the year takes about 410-425 ms, a month 35-43 ms, a page of movements of an activity or of "Sin clasificar" 70-78 ms and one of "Saldos de apertura" 35 ms: the year and those two pages are over the budget, recorded and not fixed with a stored sum (the slice brief); the cost is the 120 000 entries' counterpart lines read once each (`journal_entry_line_entry_uq`, one lookup an entry), and, for a page, the entries and the figure's totals each reading them. The entries are bounded to the range (`journal_entry_book_uq`), so the cost follows the range's cash entries, not the company's total. The stored opening and closing (`account_period_balance`) take 0.1 ms. **Accepted by the user on 2026-12-09:** the year view as measured (57-63 ms typical, 410-425 ms in the worst case, every entry on the cash), recorded here and not asserted by a test; the volume test keeps asserting the month and the page.

**Sample Response** `200` (one month)

```json
{
  "year": 2026, "fromMonth": 11, "toMonth": 11, "preliminary": true, "method": "DIRECT",
  "cashAccounts": [ { "id": "0193a5c2-7d10-7001-8a00-0000000a0101", "code": "111010101", "name": "Caja general" } ],
  "months": [
    {
      "month": 11, "opening": 1000000,
      "activities": [
        { "activity": "OPERACION", "inflow": 500000, "outflow": 350000, "net": 150000,
          "rubros": [ { "rubroId": "0193a5c2-7d10-7001-8a00-0000000c0011", "code": "COBROS", "name": "Cobros previstos",
                        "inflow": 500000, "outflow": 0, "net": 500000 } ] },
        { "activity": "INVERSION", "inflow": 0, "outflow": 0, "net": 0, "rubros": [] },
        { "activity": "FINANCIAMIENTO", "inflow": 0, "outflow": 0, "net": 0, "rubros": [] }
      ],
      "unclassified": { "inflow": 0, "outflow": 20000, "net": -20000 },
      "openingEntries": { "inflow": 0, "outflow": 0, "net": 0 },
      "netChange": 130000, "closing": 1130000, "balanced": true
    }
  ],
  "totals": { "opening": 1000000, "activities": [], "unclassified": { "inflow": 0, "outflow": 20000, "net": -20000 },
              "openingEntries": { "inflow": 0, "outflow": 0, "net": 0 }, "netChange": 130000, "closing": 1130000 }
}
```

Amounts are cents; an inflow and an outflow are never negative (`net` is inflow less outflow). `balanced` is opening plus net change equal to the closing read from the stored balances, which the trial balance and "Caja y bancos" show; it is `false` only when the books and the lines disagree, which the weekly balance check also looks for. `totals.opening` is the first month's, `totals.closing` the last month's, and `totals.activities` merges the months' rubros.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-011-01 | The statement on screen | Cash sales, a supplier payment and a loan in the year | Open "Flujo de efectivo" | The months with the three activities, the check "Cuadra con Caja y bancos", a "Preliminar" tag | Print layout | e2e |
| TC-FIN-011-02 | It agrees with the trial balance and "Inicio" | Entries in three months across a year end | `year`, `fromMonth`, `toMonth` over them | Each month's closing equals the cash accounts' balance in the trial balance at the month's end and the tile at that date | Opening plus net change is the closing; `balanced` true; every account under 111 counted, a petty-cash fund and a bank account outside the `CASH` and bank roles included | api |
| TC-FIN-011-03 | Opening entries apart | An AP entry with cash, voided in a later month | The range | The AP's cash in `openingEntries` in its month, its reversal's in its own month, also there | Neither in the three activities; the totals still agree | api |
| TC-FIN-011-04 | What is left out | A transfer from a bank to the petty-cash fund; an entry with no cash line; a mixed entry whose cash nets to zero | The range | None of them in any figure | The closing agrees | api |
| TC-FIN-011-05 | Unclassified | A company with no map; a map that leaves one account out | The range | The cash of the unmapped accounts in `unclassified`; the rest by rubro | The net change includes it | api |
| TC-FIN-011-06 | Gross by line | A payment of 1,000 with 100 withheld: debit to the supplier, credit 900 to the bank, credit 100 to the tax withheld | The range | An outflow of 1,000 under the supplier's rubro and an inflow of 100 under the tax's, the activity net 900 out | Nothing prorated | api |
| TC-FIN-011-07 | A change of the map restates | A month classified; the map then changed | The same range | The new rubros and activity, the same net change | | api |
| TC-FIN-011-08 | The month of the entry's own date | An entry on the last day of a month and one on the first of the next | The range | Each in the month of its date (a document posted late keeps the entry's date the ledger gave it, BR-JRN-018) | The opening of the second month is the closing of the first; the closing agrees | api |
| TC-FIN-011-09 | Invalid parameters, permission, tenant | Tenant B has cash | A month 13; `fromMonth` after `toMonth`; no `report.read`; B's session | `400`; `403`; B's figures only | | api |
| TC-FIN-011-10 | CSV | Entries this year | `Accept: text/csv` | The rows of A1 | `report.export` written | api |

### UC-FIN-012: The cash movements behind a figure

**Goal:** The user opens a figure of the cash-flow statement and sees the entries that make it up.

**Description:** The entries of one month whose cash lines net to something and whose counterpart lines fall in one bucket of the statement: an activity, "Sin clasificar" or "Saldos de apertura", optionally one rubro and one direction. Each entry shows its date, number, concept, its cash amount and its counterpart lines with their rubro, and the amount it contributes to the figure. The totals are the figure itself.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Clicks a figure of the statement; opens "Sin clasificar" from the map's warning |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-013, BR-FIN-014, BR-FIN-012, BR-TRE-017, BR-APR-005

**Prototype:** none: the prototype's statement shows no entries behind a figure.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks a figure |
| 2 | Web | Sends `GET /api/v1/reports/cash-flow/lines?year=2026&month=11&bucket=OPERACION&rubroId=...&direction=IN` |
| 3 | System | Finds the accounts of the bucket (and rubro) through the map, and the month's entries with cash whose lines on those accounts qualify |
| 4 | System | Answers a page of entries in date and posting order, with the figure's totals |
| 5 | Web | Shows them in a side panel, with a link to each entry |

#### Error Flows

**E1: Invalid parameters** [api] `QUERY_PARAM_INVALID` (BR-FIN-013): an unknown or repeated parameter, a missing `year`, `month` or `bucket`, a `bucket` outside `OPERACION`, `INVERSION`, `FINANCIAMIENTO`, `SIN_CLASIFICAR`, `SALDOS_APERTURA`, a `rubroId` that is not a UUID or is given with `SIN_CLASIFICAR` or `SALDOS_APERTURA`, a `direction` outside `IN`, `OUT`; a `size` over 200 answers `PAGE_SIZE_INVALID`; a cursor not from this query `CURSOR_INVALID`.

**E2: Too large for a CSV** `FIN_EXPORT_TOO_LARGE` (422) with `params.max` (50 000 lines): as the books.

#### Alternative Flows

**A1: CSV** (at Step 2): with `Accept: text/csv`, one row per counterpart line of every entry (`Fecha, Partida, Concepto, Monto de caja, Código, Cuenta, Rubro, Entrada, Salida`); writes `report.export`.

#### API Endpoint

`GET /api/v1/reports/cash-flow/lines`: synchronous. **Pagination: cursor**, default `size` 50, at most 200; sorted by entry date, posting order and entry id (a fixed order, no sort parameter). Filters: `bucket` (required), `rubroId`, `direction` (`IN` an inflow, `OUT` an outflow). Parameters `year` and `month` required.

**Counts:** none (`hasNext`); the totals are the figure's own aggregate.

**Sample Response** `200`

```json
{
  "year": 2026, "month": 11, "bucket": "OPERACION", "rubroId": null, "direction": null,
  "totals": { "entries": 1, "inflow": 100000, "outflow": 0, "net": 100000 },
  "items": [
    { "entryId": "0193a5c2-7d10-7001-8a00-0000000e0001", "number": "IN-2026-000012", "type": "IN", "date": "2026-11-03",
      "concept": "Cobro de factura", "status": "POSTED", "cashAmount": 100000, "amount": 100000,
      "counterparts": [ { "lineNo": 2, "accountId": "0193a5c2-7d10-7001-8a00-0000000a0201", "code": "112010107",
                          "name": "Clientes locales (provisional)", "rubro": { "id": "0193a5c2-7d10-7001-8a00-0000000c0011",
                          "code": "COBROS", "name": "Cobros previstos" }, "inflow": 100000, "outflow": 0, "inBucket": true } ] }
  ],
  "page": { "size": 50, "hasNext": false, "nextCursor": null }
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400), `CURSOR_INVALID` (400), `FIN_EXPORT_TOO_LARGE` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-012-01 | The entries behind a figure | A month with receipts and payments under two rubros | A rubro of an activity, then `direction` | The entries with a counterpart line of that rubro; each counterpart's `inBucket` | `totals` equal the statement's figure for the rubro and direction to the cent | api |
| TC-FIN-012-02 | The opening bucket | An AP entry and its later void | `bucket=SALDOS_APERTURA` | Both entries, each in its own month | The reversal follows its original | api |
| TC-FIN-012-03 | Sin clasificar | One counterpart with no rubro | `bucket=SIN_CLASIFICAR` | The entry, its unmapped line `inBucket`, its rubro null | The statement's `unclassified` | api |
| TC-FIN-012-04 | Pages and order | More entries than a page, two on one date | `size=2` and the cursor | Date, posting order; no entry repeated or skipped | A cursor of another query: `CURSOR_INVALID`; the default order has a tie | api |
| TC-FIN-012-05 | Invalid parameters | none | A bucket `OTRO`; `rubroId` with `SIN_CLASIFICAR`; `direction=X`; `size=500`; a month 0 | `QUERY_PARAM_INVALID`; `PAGE_SIZE_INVALID` | | api |
| TC-FIN-012-06 | CSV and its size | Entries in the month | `Accept: text/csv`; a limit forced low | The rows of A1; `FIN_EXPORT_TOO_LARGE` | `report.export` written | api |
| TC-FIN-012-07 | Permission and tenant | Tenant B has cash | No `report.read`; B's session | `403`; B's entries only | | api |

---

## Implementation Status

| UC | Status |
|---|---|
| UC-FIN-001 | Implemented (backend and web) |
| UC-FIN-002 | Implemented (backend and web) |
| UC-FIN-003 | Implemented (backend and web) |
| UC-FIN-004 | Implemented (backend and web) |
| UC-FIN-005 | Implemented (backend and web) |
| UC-FIN-006 | Implemented (backend and web) |
| UC-FIN-010 | Implemented (backend and web) |
| UC-FIN-011 | Implemented (backend and web), 2026-12-09 (slice 18e: package `reporting.fin`, `CashFlowService`; the page `/reportes/flujo-de-efectivo`) |
| UC-FIN-012 | Implemented (backend and web), 2026-12-09 (slice 18e: the side panel of the statement's page) |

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
| `RESOURCE_NOT_FOUND` | 404 | UC-FIN-003 |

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
