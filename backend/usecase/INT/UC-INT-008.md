### UC-INT-008: List the received DTEs of one NIT

**Goal:** The user sees every DTE SAT says a supplier issued to the company, across batches, with its state and the invoice that records it.

**Description:** Slice T-SUP (designed 2026-12-08, the user's approved list; V231's tab "DTE SAT recibidos", `sat160`). Returns the received DTE rows of one issuer NIT whose issue date falls between two dates, from every batch, each analysed now as UC-INT-003 analyses a batch's rows (BR-INT-004, "Entities", "The row analysis"), newest first. The supplier's page shows it as its tab "DTE SAT recibidos" (UC-SUP-002 A5): `partners` cannot read `integrations`, so the web composes the tab from this endpoint. Slice 14b's A4 picker reuses it (`14-v231.md`). The visibility of a row's supplier, invoice and orders follows UC-INT-003 ("Implementation Status", **Visibility**).

| Field | Value |
|---|---|
| Primary Actor | Reader |
| Trigger | The tab "DTE SAT recibidos" of a LOCAL supplier's page |

**Preconditions:** Permission `dte_import.read`.

**Postconditions (Success):** none; a read (nothing is stored by the analysis).

**Rules:** BR-INT-004, BR-APR-005

**Prototype:** V231 `content` L27109 (`case 'sat160'`, rows from `dtesForNit160`). Deliberate differences: the parity rows of `UseCase-SUP.md`, "Prototype parity", V231.

**Counts:** `page.total` is a COUNT in memory over the analysed rows of the NIT in the range (justified: one supplier's DTEs of at most 366 days, tens to hundreds of rows, read through `dte_import_row_issuer_idx (tenant_id, issuer_nit, issue_date, id)`, new with slice T-SUP, when a person opens the tab).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/received-dtes?nit={nit}` with the range it shows |
| 2 | System | Checks `dte_import.read`; validates the parameters; normalises the NIT (BR-SUP-007) |
| 3 | System | Reads the tenant's rows of that issuer NIT in the range through `dte_import_row_issuer_idx`, with their batches; analyses them as UC-INT-003 does (`DteAnalysis`, a fixed number of set queries), filters by `status`, sorts and pages in memory |
| 4 | System | Answers `200` with `items` (the row's shape of UC-INT-003 plus `batch`) and `page` |
| 5 | Web | Shows Fecha, Serie / número DTE, Total, Estado, Vínculo contable, and the note "Las facturas vinculadas ya tienen un registro; no deben contabilizarse nuevamente. Para pagar saldos, use Tesorería." |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `dte_import.read` |
| 2 | Web | The supplier's page offers no tab "DTE SAT recibidos" without it |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `nit` missing or not shaped like a NIT once normalised, a `from` or `to` not a date, `from` after `to`, a range over 366 days, a `status` outside the states, an unknown parameter: `400 QUERY_PARAM_INVALID` with `params.param`; a sort outside the whitelist: `400 SORT_FIELD_INVALID`; `size` over 200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: No DTE of the NIT** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `200` with no items |
| 2 | Web | "No hay DTE recibidos de este proveedor en el período." |

**A2: A DTE discarded and imported again** (at Step 3)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Both rows are listed, the old one `DESCARTADA` with its reason (UC-INT-006, TC-INT-006-07) |

#### API Endpoint

`GET /api/v1/received-dtes`: synchronous. **Offset pagination** (`page`, `size` up to 200). Filter whitelist: `nit` (required), `from`, `to` (issue dates; default the 365 days up to today in Guatemala; at most 366 days), `status` (repeatable, the states of "The row analysis"). Sortable fields: `issueDate`, `total`; default `issueDate` descending, then the id descending. The rows of the range are read whole and sorted in memory (the bounded range is the exception to `backend/CLAUDE.md`, "Lists always have a sort"). Each item is the row's shape of UC-INT-003 plus `batch`: `{ id, fileName, importedAt }`.

**Sample Response** `200`, shortened to one item

```json
{ "items": [ { "id": "…", "version": 2, "position": 14, "issuer": { "nit": "45871236", "name": "Distribuidora La Económica, S.A." },
    "dteType": "FACT", "series": "A1B2C3D4", "number": "1234567890", "issueDate": "2026-11-20", "satStatus": "VIGENTE",
    "currency": "GTQ", "total": 112000, "status": "REGISTRADA", "invoice": { "id": "…", "number": "CMP-2026-000041", "status": "CONTABILIZADA" },
    "batch": { "id": "…", "fileName": "dte-recibidos-noviembre.csv", "importedAt": "2026-11-28T15:00:00Z" }, "…": "the other fields of the row's shape" } ],
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INT-008-01 | The rows of one NIT across batches | Two batches with rows of NIT A (one recorded, one discarded and imported again, one ready) and of NIT B | `nit` A written with a dash and a leading zero | `200` | Only A's rows, newest first, a tie by id; each with its batch; the recorded one with its invoice | api |
| TC-INT-008-02 | The analysis is UC-INT-003's | A row of NIT A `LISTA`; its supplier then blocked | `GET` before and after the block; `status=LISTA` | `LISTA`, then the blocked state; the filter keeps the matching rows | The state equals UC-INT-003's for the same row (BR-INT-004) | api |
| TC-INT-008-03 | The range | Rows of NIT A dated a year and a half ago and last month | No dates; `from` two years ago and `to` today; `from` after `to` | Last month's only; `400 QUERY_PARAM_INVALID` (over 366 days); `400` | | api |
| TC-INT-008-04 | Parameters, permission, isolation, visibility | Rows of NIT A in tenants A and B; a user without `dte_import.read`; a reader without `supplier_invoice.read` | No `nit`; `sort=issuer`; as that user; as a user of B; as that reader | `400 QUERY_PARAM_INVALID`; `400 SORT_FIELD_INVALID`; `403`; only B's rows; `invoice` `null` and `alert` `null` | | api |
| TC-INT-008-05 | The tab on screen | A seeded local supplier (La Económica); a batch the accountant imports | Open the supplier, the tab "DTE SAT recibidos" | `vista=dte-sat`; the note; the batch's rows of the supplier with their state (the linked invoice is TC-INT-008-01's) | The tab is absent for a user without `dte_import.read` (the purchasing assistant) and on an EXTERIOR supplier (the second company's administrator); the batch is cleaned in `finally` | e2e |

---
