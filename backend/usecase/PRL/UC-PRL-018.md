### UC-PRL-018: List runs

**Goal:** Who prepares, reviews, approves, closes or pays payroll finds its runs.

**Description:** Slice 20d. Offset-paged list: number, period, kind, frequency, status (`BORRADOR`, `EN_REVISION`, `VALIDADA`, `APROBADA`, `CERRADA`, `PAGADA`, `ANULADA`, `DESCARTADA`; `EN_APROBACION` is dropped), totals, and the people who acted: preparer, reviewer, approver and closer (T-PRL P1, R-39; built 2026-12-14; slice 20d listed the preparer only). Filters `status`, `kind`, `periodId`, `year`; default sort `-number`, then id.

**T-PRL-RUN RUN-1 (2026-12-19).** The run's response gains its `lots` (number, status, amount), its `heldCases` (stage, employee), the recipients' snapshot count and the makers; the status `CERRADA` now also means a zero-net run, and a run is `APROBADA` while a lot is unpaid or a case open (BR-PRL-030, BR-PRL-051, BR-PRL-052). The close's fields stay for a legacy run.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (`payroll.read`) |
| Trigger | Opens "Planillas" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-030, BR-PRL-051, BR-PRL-052

**Implementation Status:** Built (T-PRL-RUN RUN-1, 2026-12-19; backend and web): the lots and cases on the run. Before RUN-1: Built (slice 20d, revised by T-PRL P1 on 2026-12-14): the eight statuses and the reviewer, approver and closer. `PayrollRunService.list`; TC-PRL-021-01, TC-PRL-049-01. Web built (T-PRL P1 stage 3, 2026-12-15): the runs page filters on the eight statuses (with "Todos" to clear a filter) and opens from "Por atender" with `?estado=`.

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
| TC-PRL-018-01 | Default order and filters | Three runs | Default; `status=CERRADA` | `200` | `reviewedBy`, `approvedBy`, `closedBy` on the closed run; `status=EN_APROBACION` answers `400` `QUERY_PARAM_INVALID` | api |
| TC-PRL-018-02 | Invalid sort | none | `sort=foo` | `400` | | api |

---
