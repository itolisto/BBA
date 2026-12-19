### UC-FIN-001: Trial balance

**Goal:** The user sees, for any range of dates within one fiscal year, every account's opening balance, movements and closing balance, and whether the books balance.

**Description:** One row per account at the chosen level (1 to 6, default 4): a deeper account is added into its ancestor at that level; a posting account above that level shows as itself. Rows with nothing in any column are left out, unless `accounts=ALL` asks for every account (A5). Voided entries and their reversals both count (BR-FIN-001), so gross movements include them. The range is any two dates of one fiscal year (B4, user 2026-12-01; BR-FIN-003 as revised with slice 18a): until slice 18a it was whole months. Since slice F1-2 it takes the four dimension filters (N-49, BR-FIN-016 revised): only the lines they keep count, "Resultados de ejercicios anteriores" is computed from the matching result lines and the "Cierre" columns are empty (BR-FIN-015 revised), and the answer says `filtered`.

| Field | Value |
|---|---|
| Primary Actor | Accounting user |
| Trigger | Opens Reportes, Balanza de comprobación, or changes the range or the level |

**Preconditions:** Permission `report.read`.

**Postconditions (Success):** none; a read (a CSV download writes `report.export`).

**Rules:** BR-FIN-001, BR-FIN-002, BR-FIN-003, BR-FIN-007, BR-FIN-015, BR-FIN-016, BR-APR-005

**Prototype:** V338 `renderBC` ASTRA338 L21733-21750: "Detalle" "Con saldo o movimiento" / "Todas las cuentas" (L21880, L21906), every official posting account, inactive ones included, zero rows included (`leaf()` L21530, L21736); here A5, with "Con saldo o movimiento" the default. V136 `renderBC` L12813-12832 (two dates; columns Código / Cuenta, Inicial deudor, Inicial acreedor, Debe, Haber, Final deudor, Final acreedor; opening from 1900-01-01 with no year reset). Deliberate differences: the range stays in one fiscal year; the year reset of BR-FIN-007 with the row of prior years' results. The filters of V270 (`astra-v46-libs-auditoria-js` L20789-20848: `accountingFilters` L20821-20826, `filteredRows` L20802-20812) are here the four of BR-FIN-016, matched by id; V270's practice journal merged into the books (`includePayroll`, "Libro de consulta") is left out, being demo-only.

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

**A4: By dimension** (at Step 2) [BR-FIN-016, BR-FIN-015]

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | The filter bar adds `regionId`, `branchId`, `costCenterId` and `businessLineId` (`?region=&sucursal=&centro=&linea=` in the URL), any together |
| 2 | System | Reads the journal lines the filters keep (`FinData.balancesBetween` with the filter; no balance is stored per dimension), the closing entry's lines left out on both sides, and answers `filtered: true`. The opening, movements and closing, the row of prior years' results and the three checks are those of the matching lines |
| 3 | Web | Shows the banner of the filtered figures in place of "ADVERTENCIA: EXISTE DESCUADRE": the other dimensions' lines are absent by design, so a check that fails is no mismatch |

**A5: Every account** (at Step 2) (V338, C-FIN2; BR-FIN-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Detalle" offers "Con saldo o movimiento" (default) and "Todas las cuentas" (`?detalle=todas`); the second sends `accounts=ALL` |
| 2 | System | Adds every posting account of the tenant, in any status, that has no figure, with zeros, so that each account of the level a posting account reaches shows as a row, and every posting account above the level shows as itself. A grouping account with no posting account under it shows nothing. The totals and the three checks are those of the default answer; under a dimension filter the same rows come with the filtered figures. The CSV takes the parameter and its `report.export` event carries it |
| 3 | System | An `accounts` value other than `WITH_ACTIVITY` and `ALL` answers `400 QUERY_PARAM_INVALID` with `params.param` `accounts` |

#### API Endpoint

`GET /api/v1/reports/trial-balance`: synchronous, not paginated (at most the chart, 364 accounts today). Parameters: `from`, `to` (`YYYY-MM-DD`, required, `from` ≤ `to`, one fiscal year), `level` (1 to 6, default 4), `accounts` (`WITH_ACTIVITY`, the default, or `ALL`, A5); `regionId`, `branchId`, `costCenterId`, `businessLineId` (ids, optional, all together; since slice F1-2). The month form (`YYYY-MM`) left the API with slice 18a. Another company's value answers `404 RESOURCE_NOT_FOUND`, a value that is not an id `400 QUERY_PARAM_INVALID` (`params.param`). The CSV takes the same parameters and its `report.export` event carries them.

**Counts:** stored balances (C-001) for the whole months; the lines of at most two months cut by `from` or `to`, one range of `journal_entry_line_account_book_idx` per account with a stored balance in that month. From a first day to a last day of a month it reads no line and answers what the month form answered. With a filter the lines the filter keeps are read, no balance being stored per dimension (`FILTERED_BALANCES_SQL`, the dimension indexes of `journal_entry_line`, ADR-0015); measured in "Entities" of `UseCase-FIN.md`.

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

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `RESOURCE_NOT_FOUND` (404).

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
| TC-FIN-001-14 | By dimension (slice F1-2, BR-FIN-016, BR-FIN-015) | Lines on two regions, three branches and two business lines and lines with none; and a closed year (2025) whose result lines carry a branch | The trial balance with `branchId`, `regionId`, `businessLineId`, two together, a range cut by dates, another company's value, a value that is not an id, `Accept: text/csv`; and the closed year's, before and after its closing entry | `filtered: true` and the matching lines' figures; a region keeps its branches' lines; two filters ANDed; `404 RESOURCE_NOT_FOUND`; `400 QUERY_PARAM_INVALID`; after the closing entry the row of prior years' results and every total are the same to the cent and the "Cierre" columns are empty; an unfiltered answer has no `filtered` and is unchanged | The movement equals the filtered income statement's result; the CSV holds only matching accounts and its `report.export` carries the ids | api |
| TC-FIN-001-15 | By dimension on screen (slice F1-3, BR-FIN-016) | The demo company; an entry with no dimensions | Open the trial balance; choose a branch; reload; download the CSV; choose "Todas" | The banner of the filtered figures and `sucursal=` in the URL, no warning of a mismatch, kept on reload; the CSV request carries `branchId`; "Todas" removes the banner and the parameter | | e2e |

---
| TC-FIN-001-16 | Every account (V338, C-FIN2, BR-FIN-003) | Books with entries; one account never used, one inactive; a branch | `accounts=ALL` at levels 4 and 6; with `branchId`; the CSV; `accounts=ACTIVE` | `200`; the CSV; `400 QUERY_PARAM_INVALID` (`accounts`) | The default's rows plus zero rows (the idle account, the inactive one with its status, a level-4 group with only idle accounts); totals and checks equal the default's; under the branch the same rows with zero figures; the event carries `ALL` | api |
| TC-FIN-001-17 | "Detalle: Todas las cuentas" on screen | The demo company | Choose "Todas las cuentas"; reload | More rows, some with zeros; `?detalle=todas` in the URL; "Con saldo o movimiento" goes back | The totals do not change | e2e |
