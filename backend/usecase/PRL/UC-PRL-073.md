### UC-PRL-073: List the opening balances (the pending ones to decide)

**Goal:** Finance sees the openings that wait for its decision, and human resources the ones it recorded, without opening each file.

**Description:** T-PRL P4 (N-41; added with the backend, stage 2). The company's opening balances of the benefit accounts (UC-PRL-061), each with its employee, benefit, cycle, amount, vacation days, reference, status, the people who recorded and resolved it and the `version` that the `If-Match` of UC-PRL-062 and UC-PRL-063 needs. The web uses it for "Autorizaciones" (`status=PENDIENTE`, oldest first) and for the file's tab (with `employeeId`); the stage-1 design left the first to a read of each file's UC-PRL-060, a gap this use case closes.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens "Autorizaciones", or a file's tab |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-048

**Prototype:** None: V270 keeps no opening balances; they are a decision of this design (N-41).

**Implementation Status:** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)); TC-PRL-073-04 in `payroll.files.spec.ts`, 2026-12-18).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/benefit-openings` with the filters |
| 2 | System | Reads the page in the order asked |
| 3 | System | `200` with the page |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: A bad filter, sort or page** (at Step 1) `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A status or an id that is not one (`QUERY_PARAM_INVALID`), a field outside the whitelist (`SORT_FIELD_INVALID`), a `size` above 200 (`PAGE_SIZE_INVALID`): `400` |

#### API Endpoint

`GET /api/v1/payroll/benefit-openings`: synchronous; offset paging (`page`, `size`); filters `status` (repeatable: `PENDIENTE`, `APROBADO`, `RECHAZADO`) and `employeeId`; default sort `createdAt` ascending then `id` (the oldest waits first); sortable `createdAt`, `amount`, `employeeCode`, each with `id` as its last key.

```json
{ "items": [ { "id": "0193…", "employeeId": "0193…", "employee": { "id": "0193…", "code": "G-0101" }, "benefit": "AGUINALDO",
               "cycleStart": "2026-12-01", "amount": 833334, "days": null, "reference": "Saldo al 30 de noviembre", "status": "PENDIENTE",
               "recordedBy": "0193…", "resolvedBy": null, "resolvedAt": null, "rejectReason": null, "version": 1,
               "createdAt": "2026-12-14T15:00:00Z" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Counts:** `none (hasNext)`. Index: the partial `payroll_benefit_opening_pending_idx (tenant_id, created_at, id) WHERE status = 'PENDIENTE'` serves the queue; the file's tab reads by `payroll_benefit_opening_live_uq`, which starts with `(tenant_id, payroll_employee_id)`; the other sorts and statuses read a page of a table of a few hundred rows a year.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-073-01 | The default order, a tie | Three openings, two created at the same instant | Default | `200` | Oldest first, the tie broken by `id` ascending; no row repeated between pages of size 2 | api |
| TC-PRL-073-02 | The queue and the filters | Openings of every status; two employees | `status=PENDIENTE`; `status=PENDIENTE&status=APROBADO`; `employeeId`; `sort=-amount` | `200` | Each narrows; `version` present; the largest amount first | api |
| TC-PRL-073-03 | Invalid sort, filter and page; no permission; another tenant | A user with `payroll.employee` alone; an opening of company B | `sort=foo`; `status=OTRO`; `size=500`; GET each | `400`, `400`, `400`, `403`; none of B's | `SORT_FIELD_INVALID`, `QUERY_PARAM_INVALID`, `PAGE_SIZE_INVALID`; `params.permission` `payroll.read` | api |
| TC-PRL-073-04 | On screen | Finance; a pending opening | "Autorizaciones" | The opening in the queue to decide | | e2e |

---
