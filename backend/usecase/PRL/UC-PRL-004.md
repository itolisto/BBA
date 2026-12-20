### UC-PRL-004: List labour files

**Goal:** Human resources find a file by code, name, status, scheme, frequency or branch.

**Description:** Slice 20a. Offset-paged list of the company's files with the employee's partner code and name (from `partners.api.Employees.byIds`), the scheme, frequency, position, branch, hire and termination dates, status and the salary in force today. Filters: `q` (the file's code, or the employee's name or `EMP-` code), `status`, `scheme`, `frequency` (each repeatable), `branchId`. Sort `employeeCode` (default), `hireDate`; the tiebreaker is the id.

**Revision, V338 PRL-0 (built 2026-12-19; BR-PRL-070).** Each item also carries `givenNames` and `surnames` (`null` while empty), so the name column shows `surnames, givenNames` when both are set and the partner's name otherwise. No new filter or sort.

| Field | Value |
|---|---|
| Primary Actor | Payroll reader (`payroll.read`) |
| Trigger | Opens "Expedientes" |

**Preconditions:** Permission `payroll.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-PRL-019, BR-PRL-070

**Implementation Status (V338 HR-1 stage 3):** Revised 2026-12-19: the list's status filter and column carry the two Alta states (`ALTA_REGISTRADA`, `ALTA_RETIRADA`) besides `ACTIVO` and `BAJA`; a `BAJA` file is reached only through an authorised Baja (UC-PRL-101, UC-PRL-022).

**Prototype:** "Expedientes" table (parity table).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `GET /api/v1/payroll/employees?status=ACTIVO&page=1&size=50` |
| 2 | System | Reads the page and its total; the employees' names in one call |
| 3 | System | `200` with the items and the page |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.read` |

**E2: Invalid query** (at Step 1) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A filter value outside its set, `q` over 50 characters, `branchId` not a UUID: `400 QUERY_PARAM_INVALID`; an unknown sort field: `400 SORT_FIELD_INVALID` |

#### API Endpoint

`GET /api/v1/payroll/employees`: synchronous; offset paging (`page`, `size` up to 200, default 50); filters `q`, `status`, `scheme`, `frequency`, `branchId`; sortable `employeeCode`, `hireDate` (`-` for descending), default `employeeCode`, then id.

**Counts:** `COUNT` (justified: hundreds of files per company, the page's total on one index).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-004-01 | Default order with a tie, filters | Three files, two with one hire date | Default; `sort=hireDate`; `status=BAJA`; `q` by name | `200` | By code; by hire date then id; only the terminated; the one named; `total` | api |
| TC-PRL-004-02 | Invalid sort and filter | none | `sort=salary`; `scheme=X` | `400` | `SORT_FIELD_INVALID`; `QUERY_PARAM_INVALID` `params.param` `scheme` | api |
| TC-PRL-004-03 | Another tenant | Files in company B | Company A lists | `200` | None of B's | api |
| TC-PRL-004-04 | On screen | Human resources signed in | "Expedientes" | The demo files with their salary | | e2e |
| TC-PRL-004-05 | The frequency filter on screen (T-PRL P2) | A file paid in two halves | "Expedientes", the frequency filter "Mensual con anticipo quincenal" | Only the files of that frequency | `?frecuencia=MENSUAL_ANTICIPO`; the demo's A-0002 and the new file, no guard | e2e |
| TC-PRL-004-06 | The names (V338 PRL-0) | A file with `givenNames` and `surnames`; one with none | `sort=employeeCode` | `200` | The first item answers both names; the second has none | api |

---
