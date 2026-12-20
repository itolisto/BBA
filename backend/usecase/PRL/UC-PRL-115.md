### UC-PRL-115: List file changes

**Goal:** Human resources and Gerencia see the file-change requests of the company: the ones waiting, returned, decided or kept as drafts.

**Description:** V338 HR-3 stage A (BR-PRL-077). A page of requests, each as UC-PRL-112 answers it without its revisions. Filters: `status` (several), `scope` (several) and `employeeId`; sort `createdAt`, `number` or `employeeCode`, `-` for descending; default `-createdAt`, then `id`. A bank account number is shown whole only to a holder of `employee.update`, `employee.verify`, `payroll.employee` or `payroll_change.approve`, and masked to `****` and its last four characters to any other reader (BR-SUP-023).

| Field | Value |
|---|---|
| Primary Actor | Human resources, Gerencia, a reader (`payroll.read`) |
| Trigger | "Cambios de sueldo y prestaciones" (the web stage); the file page's history |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** None (a read).

**Entities:** `payroll_file_change`, with the file's code.

**Rules:** BR-PRL-077

**Prototype:** V338's list of requests with their drafts and returned rows (ASTRA338 L38589-38709).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-3 stage A; web built 2026-12-19 (V338 HR-3 stage C)). `FileChangeController.list`, `FileChangeService.list`; `FileChangeApiTest` TC-PRL-115-01, -02. Web: the file page's card `FileChangesCard` and the page `/nomina/cambios` (`PayrollChangesPage`, filters by type and status, `?estado=`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/file-changes` with the filters, `page`, `size` and `sort` |
| 2 | System | Reads the page under the company's tenant; masks the account numbers the reader may not see (whole only to `employee.update` / `employee.verify` holders; the approver of a `PENDIENTE` request also sees its `after` number; a `before` number is masked for everyone else) |
| 3 | System | `200` with `items` and `page` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: A parameter that does not parse** (at Step 1) `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400`: a status or scope outside its values, an `employeeId` that is not a UUID, an unknown parameter or sort field |

#### Alternative Flows

None.

#### API Endpoint

`GET /api/v1/payroll/file-changes`: synchronous, paged as `API_CONVENTIONS.md` section 4.

```json
{ "items": [ { "id": "0193…", "number": "FI-2026-000001", "employeeCode": "EM-D01", "scope": "LIBRO", "status": "PENDIENTE", "revision": 1,
               "before": { "gender": "M" }, "after": { "gender": "F" }, "support": null, "version": 1 } ],
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-115-01 | Filters, sort and the permission | Requests in three scopes and four statuses of two employees; a request of company B; a user with no payroll permission | `GET` with `status`, `scope`, `employeeId`; `sort=number`; a bad status; an unknown sort; the user without permission | `200` per filter; `400`, `400`; `403` | Only the company's rows; the totals match; the default order is newest first; `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`; `params.permission` `payroll.read` | api |
| TC-PRL-115-02 | The account number is masked | A `PAGO` request with an account number | A reader with `payroll.read` only; the proposer with `payroll.employee`; a holder of `employee.update` | `200` | `****` and the last four characters for the first two; the whole number for the holder of `employee.update` or `employee.verify`, as the employee API shows it | api |
| TC-PRL-115-03 | The approver sees the new number of a pending request only | A `PENDIENTE` `PAGO` request that changes an account number in force | The approver (`payroll_change.approve`) reads it; then it is authorised and read again | `200` | While `PENDIENTE` the `after` number is whole for the approver and the `before` number (in force) is masked; after the decision both are masked for him; the audit event masks it for everyone | api |
