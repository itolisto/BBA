### UC-INV-039: Purchases by supplier over a range of dates

**Goal:** The buyer or the accountant sees how much the company bought from each supplier in a range.

**Description:** One row per supplier with live supplier invoices dated in the range (BR-INV-035): the supplier (its NIT and name as its latest invoice of the range copied them, and its id), the number of invoices, their base, IVA and total as stored (BR-PAY-008), with the range's totals over every row; no balance (decision 6: UC-PAY-005 and UC-PAY-030 give it). Served by `reporting`. The page "Compras por proveedor" (`/reportes/compras/por-proveedor`), V231's "Reportes de compras", with "Descargar CSV".

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | Opens "Compras › Compras por proveedor", picks the range |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** none; a read (the CSV writes `report.export`).

**Rules:** BR-INV-035, BR-PAY-008, BR-APR-005

**Prototype:** V231 `report67` L21843 ("Reportes de compras", "Buscar proveedor"). Deliberate differences: rows of "Prototype parity", "Reportes de compras".

**Counts:** the summary's `supplierCount` aggregated in SQL over the range with the rows' rule (bounded by the company's suppliers); the page carries `hasNext`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the page; the range defaults to the current month to today |
| 2 | Web | Sends `GET /api/v1/reports/purchases-by-supplier?from=&to=` with the page |
| 3 | System | Validates the parameters (E2) |
| 4 | System | In one snapshot: the invoices `CONTABILIZADA` of the range grouped by supplier, ordered by total descending, then the supplier's name and id, one page plus one row; and the summary over every supplier of the range |
| 5 | System | Answers `200` with `from`, `to`, the rows, the summary and the page |
| 6 | Web | Shows the table: Proveedor (name and NIT), Facturas, Base, IVA, Total, and the totals row; a supplier's name searches the rows shown ("Buscar proveedor", in the page); empty: "Sin compras en este rango." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Without `supplier_invoice.read`: `403` with `params.permission` = `supplier_invoice.read` |

**E2: Invalid parameters** (at Step 3) [api] `QUERY_PARAM_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, a malformed date, `from` after `to`, a range longer than three years: `400 QUERY_PARAM_INVALID` with `params.param`; `size` above 200: `PAGE_SIZE_INVALID` |

**E3: The file is too large** (at Step 2 of A2) `FIN_EXPORT_TOO_LARGE`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | More rows than one download allows (the books' cap): `422` with `params.max` |

#### Alternative Flows

**A1: A voided or waiting invoice** (at Step 4) (BR-INV-035)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not counted: a supplier with only such invoices in the range is not listed |

**A2: As a file** (at Step 2)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | "Descargar CSV": the same `GET` with `Accept: text/csv` |
| 2 | System | Every row and the totals, `compras-por-proveedor-<desde>-<hasta>.csv`; an `audit_event` `report.export` (INFO) with `report` `purchases-by-supplier`, `from` and `to` |

#### API Endpoint

`GET /api/v1/reports/purchases-by-supplier`: synchronous, served by `reporting` (tag `INV`). Parameters `from`, `to` (ISO dates; default the first of the current month to today in Guatemala; at most three years apart), `page`, `size` (offset, up to 200, default 50). No sort parameter: total descending, the name, the supplier's id last. Item: `supplier` (`{ id, nit, name }`), `invoiceCount`, `base`, `vat`, `total` (cents). `summary`: `supplierCount`, `invoiceCount`, `base`, `vat`, `total`. `Accept: text/csv` for the file.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `PAGE_SIZE_INVALID` (400), `FIN_EXPORT_TOO_LARGE` (422).

**Plan (to measure at stage 2, `-PvolumeTests`):** three years of invoices grouped by supplier (`supplier_invoice_date_idx`); capped at a shorter range if it fails the 60 ms budget.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-039-01 | The report on screen | The first demo company; the accountant | Open "Compras por proveedor"; pick a range; "Descargar CSV" | The table and its totals; a file | The range in the URL | e2e |
| TC-INV-039-02 | The sums per supplier (BR-INV-035, A1) | Supplier S1 with two posted invoices and one voided in the range, one posted outside; S2 with one waiting invoice; S3 with one posted invoice whose name changed since (a new invoice copied the new name) | `GET` the range | `200` | S1 2 invoices with their base, IVA and total; S2 absent; S3 named as its latest invoice; total descending; the summary the sum of the rows | api |
| TC-INV-039-03 | Pages and file | 3 suppliers, two with the same total | `size=2`, `page=2`; `Accept: text/csv` | The tie by name; the CSV with every row and the totals | One `report.export` event | api |
| TC-INV-039-04 | Invalid parameters, permission and tenants | A user without `supplier_invoice.read`; invoices in tenant A | `from` after `to`; three years and a day; `foo=1`; `size=201`; as that user; as a user of B | `400 QUERY_PARAM_INVALID` three times; `400 PAGE_SIZE_INVALID`; `403`; `200` without A's suppliers | | api |
