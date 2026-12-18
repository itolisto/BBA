### UC-PRL-068: List applications (Treasury's queue: `AUTORIZADA`)

**Goal:** Finance, human resources and Treasury see the benefit applications by status, and Treasury works from the `AUTORIZADA` ones.

**Description:** T-PRL P4 (N-41; built 2026-12-15). The company's benefit applications, each with its employee, benefit, cycle, amount, date, reference, status, the people who proposed, approved, rejected, paid and voided it, and what each step needs (the `version` that the `If-Match` of UC-PRL-069, UC-PRL-070 and UC-PRL-072 needs, and `nettedRunId`, which tells the screen that a paid application can no longer be voided). The web uses it three ways: "Autorizaciones" (`status=PENDIENTE`), "Lotes de nómina" (`status=AUTORIZADA`, oldest first: the queue Treasury pays) and the file's tab (with `employeeId`). A holder of `payroll.pay` sees the list without `payroll.read`, as the batches (UC-PRL-050).

| Field | Value |
|---|---|
| Primary Actor | Payroll reader or Treasury (`payroll.read` or `payroll.pay`) |
| Trigger | Opens "Autorizaciones" or "Lotes de nómina", or a file's tab |

**Preconditions:** Permission `payroll.read` or `payroll.pay`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-050

**Prototype:** V270's list of requests and applications by status (L33840-33893); the queue for Treasury is N-42's list of batches extended.

**Implementation Status:** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/benefit-applications` with the filters |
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
| 1 | System | A status, benefit, id or date that is not one (`QUERY_PARAM_INVALID`), a field outside the whitelist (`SORT_FIELD_INVALID`), a `size` above 200 (`PAGE_SIZE_INVALID`): `400` |

#### API Endpoint

`GET /api/v1/payroll/benefit-applications`: synchronous; offset paging (`page`, `size`); filters `status` (repeatable: `PENDIENTE`, `AUTORIZADA`, `PAGADA`, `RECHAZADA`, `ANULADA`), `benefit` (`AGUINALDO`, `BONO14`, `INDEMNIZACION`), `employeeId`, `dateFrom`, `dateTo` (the application's `date`); default sort `createdAt` descending then `id` descending; sortable `createdAt`, `date`, `amount`, `employeeCode`, each with `id` as its last key.

```json
{ "items": [ { "id": "0193…", "employee": { "id": "0193…", "code": "G-0101" }, "benefit": "AGUINALDO", "cycleStart": "2026-12-01",
               "amount": 50000, "date": "2027-03-01", "reference": "Solicitud escrita, 2027-02-26", "status": "AUTORIZADA",
               "proposedBy": "0193…", "approvedBy": "0193…", "approvedAt": "2027-03-02T15:00:00Z", "paidBy": null, "payment": null,
               "nettedRunId": null, "version": 2, "createdAt": "2027-03-01T15:00:00Z" } ],
  "page": { "size": 50, "hasNext": false } }
```

**Counts:** `none (hasNext)`. Index: `payroll_benefit_application (tenant_id, status, application_date, id)` serves the queue and the filter by status; the file's tab reads by `(tenant_id, payroll_employee_id)` (the table's foreign key index).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-068-01 | The default order, a tie | Three applications, two created at the same instant | Default | `200` | Newest first, the tie broken by `id` descending; no row repeated between pages of size 2 | api |
| TC-PRL-068-02 | The queue and the filters | Applications of every status; two benefits; two employees | `status=AUTORIZADA&sort=date`; `status=PENDIENTE&status=AUTORIZADA`; `benefit`; `employeeId`; `dateFrom`, `dateTo` | `200` | Each narrows; the queue oldest first by `date`; `version` and `nettedRunId` present | api |
| TC-PRL-068-03 | Invalid sort, filter and page; no permission; another tenant | A user with `payroll.validate` alone; a user with `payroll.pay` only; an application of company B | `sort=foo`; `status=OTRO`; `size=500`; GET each | `400`, `400`, `400`, `403`; `200` for the payer; none of B's | `SORT_FIELD_INVALID`, `QUERY_PARAM_INVALID`, `PAGE_SIZE_INVALID`; `params.permission` `payroll.read` | api |
| TC-PRL-068-04 | On screen | Treasury; an authorised application | "Lotes de nómina" | The application in the queue to pay | | e2e |

---
