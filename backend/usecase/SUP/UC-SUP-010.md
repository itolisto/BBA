### UC-SUP-010: List employees

**Goal:** See the company's employees, find one by code, name, CUI or NIT, and those whose bank details wait for verification.

**Description:** A paged list of the company's employees (BR-SUP-023), sorted by code by default, with the filters `q` (a contains-search, accents and case ignored, over the code and the name; over the CUI when `q` holds digits and over the NIT, normalised), `status` (repeatable) and `bankVerified`. Slice 14b stage 4.

| Field | Value |
|---|---|
| Primary Actor | Reader (`employee.read`) |
| Trigger | The menu entry "Empleados" (group "Nómina") |

**Preconditions:** Permission `employee.read`.

**Postconditions (Success):** none (a read).

**Rules:** BR-SUP-023, BR-APR-005

**Prototype:** V231 has no employee master (its payroll tab "Expedientes", `btPeoplePanel` L12685, lists a fixed demo roster, `BT_EMPLOYEES` L12597; its partner kind `EM` reads `ENT.employees`, L17134). Deliberate: a record of our own with the fields payroll needs (UC-SUP-010..015 note above).

**Counts:** `total`, a measured `count(*)` (above).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/employees?q=&status=&bankVerified=&page=&size=&sort=` |
| 2 | System | Runs the checks of "Every authenticated request"; parses the list parameters |
| 3 | System | Reads the page of the tenant's employees, `size + 1` rows, and the total |
| 4 | System | Answers `200` with `{ items, page: { size, hasNext, total } }` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `employee.read` |

**E2: Invalid parameters** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown parameter, `q` sent twice, over 50 characters or with a control character, a `status` outside its set, `bankVerified` other than `true` or `false` or sent twice: `400 QUERY_PARAM_INVALID` with `params.param`; a sort field other than `code` and `name`: `400 SORT_FIELD_INVALID`; `size` outside 1..200: `400 PAGE_SIZE_INVALID` |

#### Alternative Flows

**A1: No employee matches** (at Step 3): `200` with an empty `items` and `total` 0.

#### API Endpoint

`GET /api/v1/employees`: synchronous, offset paging (`page`, `size` up to 200, default 50). Sort: `code` (default, ascending) or `name`, with `-` for descending; the id breaks a tie. Filters: `q`, `status` (repeatable), `bankVerified`.

```json
{ "items": [ { "id": "0193…", "code": "EMP-2026-000001", "name": "Colaborador demo 1", "cui": "1000000000101", "nit": null,
  "status": "ACTIVO", "bankName": "Banco demo", "bankAccountType": "MONETARIA", "bankAccountNumber": "0001234567",
  "bankVerified": false, "user": null, "version": 1, "…": "…" } ],
  "page": { "size": 50, "hasNext": false, "total": 1 } }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-010-01 | Default order, a tie and the total | Three employees, two with one name | `GET`; `sort=name`; `sort=-code`; `size=1` | `200` | By code ascending; the two of one name by id; descending; `hasNext` true and `total` 3 | api |
| TC-SUP-010-02 | The filters | Employees active and inactive, verified and not, with and without a NIT | `q` a name without its accents; `q` part of a CUI; `q` a NIT with a hyphen; `q` a code; `status=INACTIVO`; `bankVerified=true` | `200` | Each finds its own; `total` follows the filters | api |
| TC-SUP-010-03 | Invalid parameters | none | `sort=cui`; `status=X`; `bankVerified=si`; `q` twice; `foo=1`; `size=201` | `400` | `SORT_FIELD_INVALID`; `QUERY_PARAM_INVALID` with `params.param` `status`, `bankVerified`, `q`, `foo`; `PAGE_SIZE_INVALID` | api |
| TC-SUP-010-04 | Tenant isolation and permission | Employees in companies A and B | `GET` as a user of B; as a user without `employee.read` | `200` with B's only; `403` | A's do not show; `params.permission` `employee.read` | api |
| TC-SUP-010-05 | The list on screen | Demo company, the accountant signed in | Open "Nómina" > "Empleados"; search a demo employee | The demo employees with their state of verification; the one searched | Column "Verificación" reads "Verificada" or "Por verificar" | e2e |

---
