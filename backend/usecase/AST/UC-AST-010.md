### UC-AST-010: Asset book at a date against the ledger

**Goal:** The accountant and the auditor see the valued register of the assets at a date, and whether each class agrees with its ledger accounts; whoever else reads the assets sees the register side only.

**Description:** At a date (today by default): each asset acquired on or before it and not `ANULADO` (a voided asset is out at every date), nor written off on or before it (since slice 19b stage 2 a `BAJA` asset counts until the day before its `disposedOn`, the date its write-off's entry credits its account), `PENDIENTE` ones included (since stage 2: their invoice posted their cost to the class's asset account, so leaving them out would show a difference; each row carries its `status`), with its cost, its accumulated depreciation (the opening amount and, since stage 4, its live depreciation of the months whose last day, the date its entry carries, is on or before the date) and its book value, grouped by class in class code order and asset code order; per class the totals beside the ledger's balances at the date of the class's asset account (debits less credits) and accumulated depreciation account (credits less debits, shown positive), read through `ledger.api.AccountLines.balance`, and the differences: `costDifference` = the book's cost less the asset account's balance, `accumulatedDifference` = the book's accumulated less the accumulated account's balance (BR-AST-012). Every class is listed, with or without assets, so a ledger balance with no asset shows. A difference is shown, never blocking (decision 5): until the go-live's opening-balances import posts the opening assets' balances the classes differ by them, and the class accounts take other postings too (decision 2 no). An opening asset's loaded amount counts at any date on or after its acquisition (the book is for dates from the company's start). Read in one snapshot (repeatable read). The same report as a CSV file with `Accept: text/csv`; the web prints it. **The ledger's side is for `report.read` only** (user decision 2026-12-07): `fixed_asset.read` is enough for the book, but the class accounts' balances and the differences (`assetBalance`, `accumulatedBalance`, `costDifference`, `accumulatedDifference`, per class and in the totals) are in the answer, JSON and CSV, only when the caller also holds `report.read`; without it they are omitted, `ledgerShown` is `false`, and the ledger is not read (A2). LOG_GER, who holds `fixed_asset.read` and not `report.read`, sees no ledger balance.

| Field | Value |
|---|---|
| Primary Actor | Asset reader |
| Trigger | Opens "Libro de activos fijos", or changes its date |

**Preconditions:** Permission `fixed_asset.read`; the ledger's side also `report.read`.

**Postconditions (Success):** none for the JSON; for the CSV an `audit_event` `report.export` (the report, the date), with or without `report.read`.

**Rules:** BR-AST-012

**Prototype:** `assetBookView` (V136 L4239-4240).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Libro de activos fijos"; the date is today (Guatemala) |
| 2 | Web | Sends `GET /api/v1/fixed-assets/book?date=2026-12-07` |
| 3 | System | Reads the classes, the assets at the date and, for a holder of `report.read`, each class's two ledger balances, in one snapshot |
| 4 | System | Answers `200` with `ledgerShown`, the classes, their assets and the totals |
| 5 | Web | Shows the indicators "Costo capitalizado", "Depreciación acumulada", "Valor neto en libros"; per class a heading with its rate and its assets ("Código", "Activo", "Fecha de adquisición", "Tasa", "Costo", "Depreciación acumulada", "Valor en libros"), its subtotal, and, when `ledgerShown`, "Según contabilidad" (the two accounts' balances) with "Diferencia" marked when not zero; the grand totals; "Imprimir" and "Descargar CSV" |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `fixed_asset.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `date` not `YYYY-MM-DD` or given twice, or an unknown parameter: `400` with `params.param` |

#### Alternative Flows

**A1: CSV** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Descargar CSV" |
| 2 | Web | `GET` the same path and date with `Accept: text/csv` (`FileDownload`) |
| 3 | System | Answers the file `libro-activos-fijos-YYYY-MM-DD.csv`: a heading row with the date, then one row per asset (class, code, previous code, description, acquisition date, rate, cost, accumulated, book value), one subtotal row and, for a holder of `report.read`, one "Según contabilidad" row and one "Diferencia" row per class, and the totals (the ledger's two total rows also only with `report.read`; the file's labels, "Subtotal", "Según contabilidad", "Diferencia", "Total", are Spanish written by the server, as every report's CSV: `backend/CLAUDE.md`, "Errors are codes, not text"); writes the `audit_event` `report.export` |

**A2: Without `report.read`** (at Step 3) (user decision 2026-12-07)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Reads no ledger balance; answers `ledgerShown` `false` and omits `assetBalance`, `accumulatedBalance`, `costDifference` and `accumulatedDifference` from every class and from the totals; the CSV has no "Según contabilidad" nor "Diferencia" row; the `report.export` audit is written as in A1 |
| 2 | Web | Shows the register side only (each class with its assets and subtotal, the totals), no "Según contabilidad" nor "Diferencia" row, and a note that the comparison with the ledger needs the reports' permission. The JSON still names each class's two accounts (`assetAccount`, `accumulatedAccount`): which accounts a class uses is its configuration (UC-AST-001), not a ledger figure |

#### API Endpoint

`GET /api/v1/fixed-assets/book`: synchronous; JSON by default, the CSV with `Accept: text/csv` (the CSV handler is left out of the OpenAPI document, as the books'). Parameters: `date` (optional, default today in Guatemala). `ledgerShown` says whether the ledger's four fields are in the answer (A2). Unpaged: every class and its assets (hundreds), ordered by class code, then asset code.

**Counts:** none (the totals are sums of the rows read).

**Sample Response** `200`, shortened to one class

```json
{ "date": "2026-12-07", "ledgerShown": true,
  "classes": [
    { "class": { "id": "…", "code": "COMP", "name": "Equipo de computación", "rateBp": 3333 },
      "assets": [ { "id": "…", "code": "AF-2026-000002", "previousCode": "ANT-0002", "description": "Servidor de archivos Dell PowerEdge",
                    "acquisitionDate": "2024-06-20", "rateBp": 3333, "cost": 4200000, "accumulated": 2099790, "bookValue": 2100210 } ],
      "cost": 4200000, "accumulated": 2099790, "bookValue": 2100210,
      "assetAccount": { "id": "…", "code": "121010103", "name": "Equipo de Computación" }, "assetBalance": 0,
      "accumulatedAccount": { "id": "…", "code": "121010187", "name": "Depreciación acumulada Eq. de Compu. en prop." },
      "accumulatedBalance": 0, "costDifference": 4200000, "accumulatedDifference": 2099790 } ],
  "totals": { "cost": 4200000, "accumulated": 2099790, "bookValue": 2100210, "assetBalance": 0, "accumulatedBalance": 0,
              "costDifference": 4200000, "accumulatedDifference": 2099790 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-AST-010-01 | The book on screen | The seeded assets of the first demo company; the auditor | Open "Libro de activos fijos"; "Descargar CSV" | The three classes with assets, their subtotals and "Según contabilidad" with the differences marked; the file downloads | The totals read Q345,500.00 cost | e2e |
| TC-AST-010-02 | Body and the ledger | Two COMP assets and one MOB asset; a manual entry debiting 121010103 and crediting 121010187; a user with `fixed_asset.read` and `report.read` | `GET ?date=` today | `200`, nine classes in code order | COMP's assets in code order, its totals, `assetBalance` the debit, `accumulatedBalance` the credit (positive), the differences; MOB's balances 0 and the difference its totals; the grand totals | api |
| TC-AST-010-03 | The date | An asset acquired after D; an `ANULADO` asset; an entry dated after D | `GET ?date=D` | The later asset and the voided one are absent; the later entry is not in the balances | Without `date`, today in Guatemala (a clock at 05:00 UTC on 1 January answers 31 December) | api |
| TC-AST-010-04 | CSV and audit | The assets of TC-AST-010-02 | `Accept: text/csv` | `200`, `text/csv`, `libro-activos-fijos-<date>.csv` | The asset, subtotal, ledger and total rows; amounts as decimal text; one `audit_event` `report.export` with the report and the date | api |
| TC-AST-010-05 | Invalid parameters | none | `date=07/12/2026`; `date` twice; `date=2026-02-30`; `classId=x` | `400 QUERY_PARAM_INVALID` each | | api |
| TC-AST-010-06 | No permission and tenant isolation | Tenants A and B with assets | As a user without `fixed_asset.read`; as B | `403 AUTH_FORBIDDEN`; only B's assets and B's balances | | api |
| TC-AST-010-08 | The depreciation at the date (stage 4) | Opening assets; June's run | The book at 2026-06-29 and at 2026-06-30 | The accumulated totals without June's run, then with it | Covered by TC-AST-007-01 | api |
| TC-AST-010-07 | Without `report.read` (A2) | The assets and entry of TC-AST-010-02; a user with `fixed_asset.read` only | `GET ?date=`; the same with `Accept: text/csv` | `200`, `ledgerShown` `false`, the assets, subtotals and totals; no `assetBalance`, `accumulatedBalance`, `costDifference` nor `accumulatedDifference` in any class nor in the totals; the CSV without "Según contabilidad" nor "Diferencia" rows | The `report.export` event written | api |
| TC-AST-010-09 | A written-off asset (slice 19b stage 2) | Two COMP assets; June generated; the second written off on 2026-06-15 | The book at 2026-06-14 and at 2026-06-15 | Both assets; then only the first | | api |

---
