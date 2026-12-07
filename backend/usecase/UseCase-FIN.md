# UseCase-FIN

## Module Overview

The books and the financial statements of a tenant, read from the journal: the trial balance, the journal book, the general ledger, and three statements (income, balance sheet, changes in equity). Every use case is a read. Backend module `reporting`, package `reporting.fin`; web area `reporting`. The module reads the ledger's tables with its own read-only SQL and writes none of them (`backend/CLAUDE.md`, "Modules": one owner per table, and `reporting` is the top, read-only module of ADR-0013).

Written 2026-11-19 from the user's decisions of 2026-11-18: all four kinds of report; screen, print layout and CSV; `report.read` for everything; the year closes by computation; balances are stored (`account_period_balance`, `db/COUNTERS.md` C-001).

Decisions taken while writing, to confirm (each differs from the prototype or from the list approved on 2026-11-18):

- **Whole months for the trial balance and the statements.** They take `from` and `to` as `YYYY-MM`, both in one fiscal year, because they are answered from the stored balance per period. The prototype took any two dates. The journal book and the general ledger still take any dates.
- **One account per general-ledger request** (`accountId`), where the approved list had a range of accounts: one account pages by cursor with a running balance; a range of accounts is a print job for later.
- **One fiscal year per general-ledger request**: a balance that runs across a year end would carry income and expenses into the next year, against BR-FIN-007. The journal book has no balance and may cross a year end.
- **The books cover at most 366 days per request**, like the register's search.
- **CSV size.** A CSV of a book over 50 000 lines is refused (`FIN_EXPORT_TOO_LARGE`); the async export of `API_CONVENTIONS.md` section 9 arrives when a tenant needs more.
- **Income statement rows.** The prototype names the rows inside each subtotal: goods apart from services, the costs of products, of services and other costs, "Gastos de operación (612)" apart from other family-6 expenses (`resultRows` L12162-12179). Here each section lists its accounts at level 5, so the split shows in the codes but has no row or sum of its own. For ASTRA's accountant with BR-FIN-004 (review 2026-11-20, P9).
- **Statements are preliminary**, as in the prototype ("PRELIMINAR"): the composition rules BR-FIN-004..006 are Draft until ASTRA's accountant reviews them, and every statement answer says `"preliminary": true`.

Not written yet, with where each belongs:

- A year-end closing entry: not needed by these reports (BR-FIN-007); if the accountant wants one in the books it is a new use case here.
- The legal books in the format SAT authorises (folios, authorised sheets): a later reporting slice, after the law is researched (`docs/domain/guatemala.md`; BR-REP-001, BR-REP-002; `UseCase-REP.md`, "Not written yet").
- Cash flow statement, budgets, comparisons between years: deferred by the user on 2026-11-28, with no slice yet (`UseCase-REP.md`, "Not written yet"; no data before 2026-01-01 to compare with).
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

Queries and the index that serves each: the balances of a year by `account_period_balance` primary key `(tenant_id, period_id, account_id)`; the opening balance of one account by `account_period_balance_account_idx`; the journal book by `journal_entry_book_uq` `(tenant_id, entry_date, posting_seq)`, with the lines by `journal_entry_line_entry_uq`; the general ledger by `journal_entry_line_account_book_idx` `(tenant_id, account_id, entry_date, posting_seq, line_no)`, which holds its whole order (a line carries its entry's posting order); the entry a cursor names by `journal_entry_tenant_number_uq` or `journal_entry_register_idx`.

Every report reads one snapshot (`REPEATABLE READ`), so its opening, lines and totals agree with each other. The stored balances these statements read are checked against the lines every week, and each run is stored since slice 11a-2 (built 2026-11-30): `UseCase-JRN.md`, "The weekly balance check"; the last run is shown by the control centre (UC-REP-006). The SQL was reviewed on 2026-11-19; the findings, what was done and the plans measured at three years of a busy tenant (0.2 to 8 ms per query, asserted by `ReportPlanTest`, a volume test) are in `docs/reviews/2026-11-19-reports-sql.md`.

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

From the inventories of the prototype's winning definitions made for the coverage review of 2026-11-20 (`docs/reviews/2026-11-20-prototype-coverage.md`); the lines behind its findings were re-read in the file, the others come from the inventories (confirm a line before citing it in a rule). Status: `same`, `deliberate: <reason>` or `deferred: <what it waits for>` (format: `README.md`, "Prototype parity").

One prototype screen holds the books and two statements: the IIFE of L12066-12359 (`install()` L12351 maps the menu's views to it), with a selector "Informe contable". Changes in equity is `equityView` L3822; cash flow `cashFlowView` L3829.

| Prototype (element and line) | Here | Status |
|---|---|---|
| "Informe contable": seven reports in one screen (L12321), including "REGISTRO DE VENTAS" and "REGISTRO DE COMPRAS" | one menu entry per report | deliberate: one screen each; the two registers are UC-SAL-005 and UC-REP-001 (both built) |
| "Fecha inicial", "Fecha final": any two dates | UC-FIN-002, UC-FIN-003 | same (at most 366 days) |
| The same dates for the trial balance and the statements | UC-FIN-001, UC-FIN-004..006 | deliberate: whole months of one year (stored balances; to confirm) |
| "Nivel de presentación" 1 to 6, default 4, for the trial balance and the balance sheet (L12332, L12197) | UC-FIN-001, UC-FIN-005 | same; deliberate: only the rows of that level (the prototype lists every level down to it) |
| "Cuenta de movimiento" | UC-FIN-003 | same |
| "Alcance: Todas las cuentas" (L12333) | none | deliberate: one account per request (to confirm) |
| "Folio inicial propuesto", 28 units a page, "SUMA DEL FOLIO", "ACUMULADO" (L12240, L12263) | pages by cursor | deliberate; legal folios: deferred: the law on authorised folios (BR-REP-001; a later reporting slice) |
| "Validación de movimientos" box over each report (L12338-12340) | none | deliberate: the database refuses each of those faults when the entry is written (BR-AUD-003) |
| Page header: company, title, "Del … al … · Quetzales GTQ", folio, "Página n / N", "PRELIMINAR — no habilitado"; footer "Emisión: …" (L12154-12155) | the print layout | same except the folio (the legal folios later, BR-REP-001) |
| "Imprimir vista preliminar" (`window.print`) | print | same; deliberate: a CSV as well |
| Posted and voided entries both count (L12096) | all | same (BR-FIN-001) |
| Openings summed from 1900 with no year reset (L12220, L12268) | all | deliberate: income, costs and expenses open each year at zero (BR-FIN-007) |
| Only the company `EMPRESA` (L12090) | all | deliberate: one company per tenant |
| Journal book: entry header "fecha · PARTIDA n · tipo" (L12247) | UC-FIN-002 | same: number, date, concept, state |
| Journal book columns Fecha, Cuenta, Descripción, Concepto / Referencia, Débitos, Créditos | UC-FIN-002 | deliberate: Código, Cuenta, Descripción, Debe, Haber; the date, concept and reference are in the entry header |
| Journal book "SUMAS IGUALES · n" after each entry (L12256) | UC-FIN-002 | same (since 2026-11-20, review P6); the number is in the entry's header |
| Order by date, then the order the entries were created (L12103) | UC-FIN-002, UC-FIN-003 | same (since 2026-11-20, review P7) |
| A voided entry and its reversal shown unmarked | UC-FIN-002 | deliberate: "Anulada" and "Reversión de" |
| General ledger: Fecha, Partida, Explicación, Debe, Haber, Saldo; "SALDO ANTERIOR"; "TOTALES … · SALDO FINAL"; "SALDO TRASLADADO" at a page break (L12267-12290) | UC-FIN-003 | same, except the carried balance (pages by cursor) |
| A signed balance, debit positive (L12283) | UC-FIN-003 | same |
| Trial balance: the seven columns, deeper accounts added into their ancestor, a row only with something in it, "TOTALES GENERALES", the three checks, "ADVERTENCIA: EXISTE DESCUADRE" (L12219-12237, L12344) | UC-FIN-001 | same |
| Income statement arithmetic and subtotals (`finance()` L12109-12122), "No se calcula ISR" | UC-FIN-004 | same |
| Income statement named rows inside the subtotals (`resultRows` L12162-12179) | UC-FIN-004 | deferred: ASTRA's accountant (review P9) |
| Comparative column of the year before (L12160, L12191) | none | deferred: a year before in the books (no data before 2026-01-01; comparisons deferred by the user, 2026-11-28) |
| Balance sheet groups 11; 12 and 13; 21; 22 and 23; 3; "Resultado del ejercicio no trasladado"; both totals; "DIFERENCIA DE CUADRE" (L12196-12213) | UC-FIN-005 | same; deliberate: the result of earlier years is its own line of equity |
| Balance sheet "Fecha de corte": any date | UC-FIN-005 | deliberate: the end of a month |
| Changes in equity: "Saldo patrimonial inicial", "Aportes, retiros y movimientos directos", "Resultado integral del período", "PATRIMONIO AL CIERRE" (L3826-3827) | UC-FIN-006 | same; deliberate: earlier years' results are in the opening |
| Changes in equity filters by company, region, agency, branch, cost centre and business line (L3823, L3689-3692) | UC-REP-002 (the result by dimension) | deliberate: the period result by dimension is UC-REP-002 (built 2026-11-30, slice 11a-1, review P8); deferred: the changes in equity by dimension, by the user (2026-11-28, again 2026-11-30 with slice 11a-2: the accountant's question 11a-2-B; `UseCase-REP.md`, "Not written yet") |
| Cash flow by activity and month (L3829-3836) | none | deferred: the cash flow statement, by the user (2026-11-28, no slice; it reads legacy cash accounts the V41 chart lacks, BR-TRE-001) |

---

## Use Cases by Actor

### Accounting user Use Cases

| UC ID | Use Case | Endpoint | Permission | Rules |
|---|---|---|---|---|
| UC-FIN-001 | Trial balance | `GET /api/v1/reports/trial-balance` | `report.read` | BR-FIN-001, BR-FIN-002, BR-FIN-003, BR-FIN-007, BR-APR-005 |
| UC-FIN-002 | Journal book | `GET /api/v1/reports/journal-book` | `report.read` | BR-FIN-001, BR-FIN-002, BR-APR-005 |
| UC-FIN-003 | General ledger of an account | `GET /api/v1/reports/general-ledger` | `report.read` | BR-FIN-001, BR-FIN-002, BR-FIN-007, BR-APR-005 |
| UC-FIN-004 | Income statement | `GET /api/v1/reports/income-statement` | `report.read` | BR-FIN-004, BR-FIN-007, BR-APR-005 |
| UC-FIN-005 | Balance sheet | `GET /api/v1/reports/balance-sheet` | `report.read` | BR-FIN-005, BR-FIN-007, BR-APR-005 |
| UC-FIN-006 | Changes in equity | `GET /api/v1/reports/equity-changes` | `report.read` | BR-FIN-006, BR-FIN-007, BR-APR-005 |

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

**Goal:** The user sees, for a range of months, every account's opening balance, movements and closing balance, and whether the books balance.

**Description:** One row per account at the chosen level (1 to 6, default 4): a deeper account is added into its ancestor at that level; a posting account above that level shows as itself. Rows with nothing in any column are left out. Voided entries and their reversals both count (BR-FIN-001), so gross movements include them.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Balanza de comprobación, or changes the range or the level |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-001, BR-FIN-002, BR-FIN-003, BR-FIN-007, BR-APR-005

**Prototype:** `renderBC` L12219 (columns Código/Cuenta, Inicial deudor, Inicial acreedor, Debe, Haber, Final deudor, Final acreedor; opening from 1900-01-01 with no year reset). Deliberate differences: whole months; the year reset of BR-FIN-007 with the row of prior years' results.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the trial balance; the range is January to the current month of the current year in `America/Guatemala` |
| 2 | Web | Sends `GET /api/v1/reports/trial-balance?from=2026-01&to=2026-11&level=4` |
| 3 | System | Reads the stored balances of the tenant's periods: before the range for the opening (BR-FIN-007), inside it for the movements |
| 4 | System | Adds each account into its row at the level, computes each row's opening and closing as a debtor or a creditor balance, the row of prior years' results, the totals and the three checks |
| 5 | System | Answers `200` |
| 6 | Web | Shows the table with totals, and a warning banner when a check fails |

#### Error Flows

**E1: Invalid range or level** [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `from` or `to` not `YYYY-MM`, `from` after `to`, the two in different years, or `level` outside 1 to 6 answers `400` with `params.param` |

#### Alternative Flows

**A1: A year not opened** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The year has no periods, so nothing moved in it: answers `200` with the balances carried from earlier years as opening and closing, and no rows at all for a tenant with no earlier year (the periods screen opens a year, UC-PER-002) |

**A2: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | With `Accept: text/csv` answers the rows and the totals as a file and writes `report.export` |

#### API Endpoint

`GET /api/v1/reports/trial-balance`: synchronous, not paginated (at most the chart, 364 accounts today). Parameters: `from`, `to` (`YYYY-MM`, required, same year), `level` (1 to 6, default 4).

**Counts:** stored balances (C-001); no count of lines.

**Sample Response** `200`, shortened

```json
{
  "from": "2026-01", "to": "2026-11", "level": 4,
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
| TC-FIN-001-01 | Trial balance on screen | Entries this year | Open the trial balance | Rows with opening, movements and closing, and totals | No warning when the books balance; the level changes the rows | e2e |
| TC-FIN-001-02 | Movements and closing | Entries in March and April | `from=2026-03&to=2026-04` | The accounts of those entries | Debit and credit per row; closing as debtor or creditor; totals; the three checks true | api |
| TC-FIN-001-03 | Opening | Entries in January and March | `from=2026-03&to=2026-03` | March's movements with January's in the opening | Opening debtor or creditor per row | api |
| TC-FIN-001-04 | The year reset | Income and expenses in 2025, entries in 2026 | `from=2026-01&to=2026-03` | Income and expense accounts open at zero; the row of prior years' results holds 2025's result; balance-sheet accounts carry 2025 | Opening still balances | api |
| TC-FIN-001-05 | Levels | Entries on two accounts under one group | `level=3`, `level=6` | One row for the group at 3; the two accounts at 6 | Same movement totals at every level; the closing balances at each (a debtor and a creditor account under one group net into its row) | api |
| TC-FIN-001-06 | Voided entries count | An entry and its void | The month of both | Both sides of each account carry the original and the reversal | Closing nets to zero (BR-FIN-001) | api |
| TC-FIN-001-07 | Invalid parameters | none | `from=2026-13`; `from` after `to`; two years; `level=7`; no `from` | `400 QUERY_PARAM_INVALID` | `params.param` | api |
| TC-FIN-001-08 | CSV | Entries this year | `Accept: text/csv` | A file with a header row, the rows and the totals | Byte order mark; amounts as decimal text; one `report.export` audit event with the parameters | api |
| TC-FIN-001-09 | No permission | User without `report.read` | `GET` | `403 AUTH_FORBIDDEN` | `params.permission` is `report.read` | api |
| TC-FIN-001-10 | Tenant isolation | Entries in tenants A and B | `GET` as a user of B | Only B's figures | | api |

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

**Rules:** BR-FIN-001, BR-FIN-002, BR-FIN-007, BR-APR-005

**Prototype:** `renderMA` L12267 (columns Fecha, Partida, Explicación, Debe, Haber, Saldo; one account or all; "SALDO ANTERIOR" from 1900 with no year reset). Deliberate differences: one account per request; the year reset; pages by cursor.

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

---

### UC-FIN-004: Income statement

**Goal:** The user sees the result of a range of months.

**Description:** Net sales, cost of sales, gross profit, operating expenses, operating result, other income, financial items and the result before ISR (BR-FIN-004), with the accounts of each section at level 5 as detail. No ISR is computed. Preliminary.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Estado de resultados, or changes the range |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-004, BR-FIN-007, BR-APR-005

**Prototype:** `renderER` L12181, `resultRows` L12162, `finance` L12109-12119. Deliberate differences: whole months; the sections are computed so that their result always equals income less costs and expenses of the range (the figure the other two statements use).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the income statement; the range is January to the current month |
| 2 | Web | Sends `GET /api/v1/reports/income-statement?from=2026-01&to=2026-11` |
| 3 | System | Sums the stored balances of the range for families 4, 5 and 6 into the sections of BR-FIN-004 |
| 4 | System | Answers `200` with each section's amount, its detail rows and the result |
| 5 | Web | Shows the statement with a "Preliminar" tag |

#### Error Flows

**E1: Invalid range** [api] `QUERY_PARAM_INVALID`: as UC-FIN-001 E1, without `level`.

#### Alternative Flows

**A1: CSV** (at Step 2): with `Accept: text/csv`, one row per section and detail row; writes `report.export`.

#### API Endpoint

`GET /api/v1/reports/income-statement`: synchronous, not paginated. Parameters: `from`, `to` (`YYYY-MM`, required, same year).

**Counts:** stored balances (C-001).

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

**Sample Response** `200`, shortened

```json
{
  "from": "2026-01", "to": "2026-11", "preliminary": true,
  "sections": [
    { "key": "GROSS_SALES", "amount": 500000, "rows": [ { "code": "4110101", "name": "VENTAS DE ABARROTES", "amount": 500000 } ] },
    { "key": "NET_SALES", "amount": 500000, "rows": [] }
  ],
  "result": 120000
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-004-01 | Income statement on screen | Sales and expenses this year | Open the statement | The sections with their amounts and the result | A "Preliminar" tag | e2e |
| TC-FIN-004-02 | Sections | A sale, a discount, a cost, an expense, other income and a financial expense | The range of all | Each section's amount | `NET_SALES`, `GROSS_PROFIT`, `OPERATING_RESULT` and `result` follow BR-FIN-004; an account under 6130102 is financial income, not a negative expense | api |
| TC-FIN-004-03 | The result is income less costs and expenses | The same | The range | `result` equals credits less debits of families 4, 5 and 6 | The same figure as UC-FIN-005's `yearResult` for the year to date | api |
| TC-FIN-004-04 | Only the range | Sales in February and May | `from=2026-03&to=2026-05` | May only | | api |
| TC-FIN-004-05 | Invalid parameters, permission, tenant | none | Two years; no permission; tenant B | `400`, `403`, B's figures only | | api |
| TC-FIN-004-06 | CSV | Sales this year | `Accept: text/csv` | Sections and detail rows | `report.export` written | api |

---

### UC-FIN-005: Balance sheet

**Goal:** The user sees assets, liabilities and equity at the end of a month, and whether they balance.

**Description:** Five groups (BR-FIN-005) with their accounts at the chosen level as detail (1 to 6, default 4, as the trial balance and the prototype's "Nivel de presentación", L12197; since 2026-11-20, review P3), then two computed lines of equity: the result of the year to date, and the result of the years before (BR-FIN-007). The difference between assets and liabilities plus equity is shown and flagged. Preliminary.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Balance general, or changes the month |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-005, BR-FIN-007, BR-APR-005

**Prototype:** `renderBG` L12190 (groups 11, 12-13, 21, 22-23, 3; "Resultado del ejercicio no trasladado"; a difference line). Deliberate differences: as of the end of a month; prior years' results are their own line of equity instead of showing as a difference.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the balance sheet; the month is the current one and the level 4 |
| 2 | Web | Sends `GET /api/v1/reports/balance-sheet?asOf=2026-11&level=4` |
| 3 | System | Sums the stored balances up to that month: all years for families 1 to 3, the year to date for the result, the years before for the prior results |
| 4 | System | Answers `200` with the groups, the two result lines, the totals, the difference and `balanced` |
| 5 | Web | Shows assets on one side and liabilities and equity on the other, a "Preliminar" tag, and a warning when it does not balance |

#### Error Flows

**E1: Invalid month or level** [api] `QUERY_PARAM_INVALID`: `asOf` missing or not `YYYY-MM`, or `level` not 1 to 6 (`params.param` names it).

#### Alternative Flows

**A1: CSV** (at Step 2): with `Accept: text/csv`, one row per group, detail row and total; writes `report.export`.

#### API Endpoint

`GET /api/v1/reports/balance-sheet`: synchronous, not paginated. Parameters: `asOf` (`YYYY-MM`, required), `level` (1 to 6, default 4: each detail row is an account of that level with its descendants added in, as UC-FIN-001).

**Counts:** stored balances (C-001).

**Groups** (`key`): `CURRENT_ASSETS` (11), `NON_CURRENT_ASSETS` (12, 13), `CURRENT_LIABILITIES` (21), `NON_CURRENT_LIABILITIES` (22, 23), `EQUITY` (3). Assets are debit less credit; liabilities and equity credit less debit.

**Sample Response** `200`, shortened

```json
{
  "asOf": "2026-11", "level": 3, "preliminary": true,
  "groups": [ { "key": "CURRENT_ASSETS", "amount": 250000, "rows": [ { "code": "111", "name": "EFECTIVO Y EQUIVALENTES", "amount": 250000 } ] } ],
  "yearResult": 120000, "priorYearsResult": 30000,
  "totalAssets": 250000, "totalLiabilitiesAndEquity": 250000, "difference": 0, "balanced": true
}
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-FIN-005-01 | Balance sheet on screen | Entries this year | Open the balance sheet; then choose level 6 | Groups, the result lines, totals; then the posting accounts as rows | No warning when it balances; the level is in the URL and the totals do not change | e2e |
| TC-FIN-005-02 | Groups and balance | A capital contribution, a purchase on credit, a sale | The month of the last | Each group's amount | `totalAssets` equals `totalLiabilitiesAndEquity`; `yearResult` is the sale less its cost | api |
| TC-FIN-005-03 | Prior years | A profit in 2025, entries in 2026 | `asOf=2026-03` | `priorYearsResult` is 2025's result; `yearResult` only 2026's | Still balanced, with no closing entry | api |
| TC-FIN-005-04 | As of a month | Entries in March and May | `asOf=2026-04` | March only | | api |
| TC-FIN-005-05 | Invalid parameters, permission, tenant | none | `asOf=2026`; no permission; tenant B | `400`, `403`, B's figures only | | api |
| TC-FIN-005-06 | CSV | Entries this year | `Accept: text/csv` | Groups, detail rows, totals | `report.export` written | api |
| TC-FIN-005-07 | Level | Entries this year | `level` 2, 3, 6; then 0, 7 and `x` | The detail rows are accounts of that level | Groups and totals the same at every level; `400 QUERY_PARAM_INVALID` with `params.param` `level`; the CSV follows the level | api |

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

**Rules:** BR-FIN-006, BR-FIN-007, BR-APR-005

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

The web (area `reporting`, routes under `/reportes`) keeps every filter in the URL, names a range the API would refuse instead of asking for it, and prints through the print layout of the design system. What it leaves out: printing a book loads the pages not yet on screen first and refuses past about 5 000 rows (the CSV is the way for more); the general ledger needs `account.read` to choose an account (a user without it sees why).

## Error Codes Used

| Code | HTTP | Used by |
|---|---|---|
| `AUTH_FORBIDDEN` | 403 | UC-FIN-001..006 |
| `AUTH_UNAUTHENTICATED` | 401 | UC-FIN-001..006 |
| `CURSOR_INVALID` | 400 | UC-FIN-002, UC-FIN-003 |
| `FIN_EXPORT_TOO_LARGE` | 422 | UC-FIN-002, UC-FIN-003 |
| `PAGE_SIZE_INVALID` | 400 | UC-FIN-002, UC-FIN-003 |
| `QUERY_PARAM_INVALID` | 400 | UC-FIN-001..006 |
| `RESOURCE_NOT_FOUND` | 404 | UC-FIN-003 |

## Permissions Summary

| Permission | Use cases | Profiles |
|---|---|---|
| `report.read` | UC-FIN-001..006, and their CSV downloads | `ADMIN`, `CONTADOR`, `TESORERIA`, `FIN_GER`, `AUDITOR` |

Audit actions written by this module (ADR-0010): `report.export`.
