### UC-SUP-011: See an employee

**Goal:** See one employee with its bank details, who set them and who verified them.

**Description:** The employee's shape (above). Slice 14b stage 4.

| Field | Value |
|---|---|
| Primary Actor | Reader (`employee.read`) |
| Trigger | A row of the list |

**Preconditions:** Permission `employee.read`.

**Postconditions (Success):** none (a read).

**Rules:** BR-SUP-023, BR-APR-005

**Prototype:** V231's "Abrir ficha" (`btShowEmployee` L12721) shows a fixed roster's masked DPI and account. Deliberate: the record's own page, the account shown whole to who changes or verifies it (the payee's details must be checked against the bank's), masked as V231's for a reader alone (BR-SUP-023, decided 2026-12-11).

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/employees/{id}` |
| 2 | System | Runs the checks of "Every authenticated request"; reads the employee under RLS |
| 3 | System | Answers `200` with the employee and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `employee.read` |

**E2: Not found** (at Step 2) [api] `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An id of another company, an unknown id or one that is not a UUID: `404` |

#### Alternative Flows

**A1: The linked user is gone from the company** (at Step 2): `user.name` is `null`, the id kept.

#### API Endpoint

`GET /api/v1/employees/{id}`: synchronous; `ETag` the version.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `RESOURCE_NOT_FOUND` (404).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-011-01 | The employee, and the api other modules read | An employee with bank details and a linked user | `GET` as a reader | `200` | Every field of the shape, the account number masked (`****4567`); `ETag` `"1"`; `user.name` the user's; `bankDetailsSetBy` its creator; `partners.api.Employees` reads the number whole | api |
| TC-SUP-011-03 | The account number whole only for who changes or verifies it | An employee with bank details | `GET` the page and the list as a reader, as a holder of `employee.update`, as a holder of `employee.verify`; a status change by a holder of `employee.block` without either; a verification; a change of the number; an employee without details | `200` each | Masked `****` and the last four for the reader and in the status change's answer; whole for the other two, in the verification's and the change's answers; `null` without details | api |
| TC-SUP-011-02 | Not found and permission | Another company's employee | `GET` it; `GET /abc`; as a user without `employee.read` | `404`; `404`; `403` | | api |

---
