### UC-PRL-018: List runs

**Goal:** Who prepares, approves or pays payroll finds its runs.

**Description:** Slice 20d. Offset-paged list: number, period, kind, frequency, status (`BORRADOR`, `EN_APROBACION`, `APROBADA`, `PAGADA`, `ANULADA`, `DESCARTADA`), totals, preparer. Filters `status`, `kind`, `periodId`, `year`; default sort `-number`, then id.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.read`) |
| Trigger | Opens "Planillas" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-030

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/runs` |
| 2 | System | `200` with the page |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: Invalid query** (at Step 1) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

#### API Endpoint

`GET /api/v1/payroll/runs`: synchronous; offset paging; sortable `number`, `periodStart`.

**Counts:** `COUNT` (a few dozen runs a year).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-018-01 | Default order and filters | Three runs | Default; `status=APROBADA` | `200` | | api |
| TC-PRL-018-02 | Invalid sort | none | `sort=foo` | `400` | | api |

---
