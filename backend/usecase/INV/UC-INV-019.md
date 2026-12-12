### UC-INV-019: List the opening loads

**Goal:** See the opening loads of stock the company has recorded, live and voided.

**Description:** Lists the loads (BR-INV-021) with their number, branch, cut date, counter account, lines, total and status, newest cut date first. Slice 12f.

| Field | Value |
|---|---|
| Primary Actor | Reader (with costs) |
| Trigger | "Inventarios" › "Carga inicial" |

**Preconditions:** Permission `stock_cost.read` (a load's lines are values at cost).

**Postconditions (Success):** None (a read).

**Rules:** BR-INV-021, BR-APR-005

**Prototype:** V136 has no list of loads: a load is one item (`INV60` `opening()`, L13417), seen only on the kardex.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Carga inicial", may filter by branch, status and cut dates |
| 2 | Web | Sends `GET /api/v1/stock-openings` with the filters |
| 3 | System | Checks `stock_cost.read`; reads the page of loads of the tenant, newest cut date first |
| 4 | System | Answers `200` with the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_cost.read` |

**E2: Invalid query** (at Step 3) `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID` [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: a filter that is not a date, a status or an id; `from` after `to`; a sort field outside the whitelist; a size outside 1..200 |

#### API Endpoint

`GET /api/v1/stock-openings`: synchronous, offset pagination (`page`, `size`, default 50, at most 200). Filter whitelist: `branchId`, `status` (`CONTABILIZADA`, `ANULADA`), `from`, `to` (the cut date, ISO). Default sort `-cutDate,-number`; sortable `cutDate`, `number` (the last key the number, unique). Served by `stock_opening (tenant_id, cut_date DESC, number DESC)`.

**Counts:** none (`hasNext`): a company records a few dozen loads once.

**Sample Response** `200`

```json
{ "items": [ { "id": "0194…", "number": "INI-2026-000002", "branch": { "id": "…", "code": "SUC-02", "name": "Zona 10" },
  "cutDate": "2026-12-01", "counterAccount": { "id": "…", "code": "311010101", "name": "Capital social" },
  "costCenter": null, "lineCount": 3, "total": 1250000, "status": "CONTABILIZADA", "source": "CSV",
  "createdAt": "2026-12-08T15:00:00Z", "createdBy": { "id": "…", "name": "Ana López" } } ],
  "page": { "number": 0, "size": 50, "hasNext": false } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-019-01 | Default order with a tie; filters | Three loads: two on one cut date, one voided | No query; `status=ANULADA`; `branchId`; `from`/`to` | `200` | Cut date descending, then number descending; each filter narrows | api |
| TC-INV-019-02 | Invalid sort; no permission; another company | A load of another company | `sort=total`; a user with `stock.read` only; the list | `400` `SORT_FIELD_INVALID`; `403`; `200` | The other company's load is absent | api |
| TC-INV-019-03 | The list on screen (stage 4) | A load the spec records on fresh goods of the second company | "Inventarios" › "Carga inicial" | The load with its number, branch, cut date and total | | e2e |
