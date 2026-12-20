### UC-SUP-012: Register an employee

**Goal:** Record an employee once, numbered `EMP`, so payroll and payments can name it.

**Description:** A holder of `employee.create` gives the name, the CUI, and optionally the NIT, the bank details and the company user who is the employee. The employee starts `ACTIVO`; its bank details, when given, are recorded as set by its creator and wait for another person's verification (UC-SUP-014, BR-SUP-023). Slice 14b stage 4.

| Field | Value |
|---|---|
| Primary Actor | Accountant (`employee.create`) |
| Trigger | "Nuevo empleado" on the list |

**Preconditions:** Permission `employee.create`.

**Postconditions (Success):** An `employee` row `ACTIVO`, `version` 1, its number taken from `numbering` (`EMP`, the business date's year); `bankDetailsSetBy` the creator when the details are given; `bankVerified` false; an `audit_event` `employee.create` (INFO) with the fields, the account number masked to its last four characters.

**Rules:** BR-SUP-023, BR-NUM-002, BR-APR-005

**Prototype:** V231's "Nuevo empleado" (`btNewEmployeeDemo` L12724) saves nothing ("Demostración: no se guardan datos reales."); its fields there (salary, bonus, base client, shift, hire date) are payroll's (slice 20). Deliberate: the record is real here, with the CUI, the NIT and the bank details payroll pays to.

**Counts:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `POST /api/v1/employees` with `Idempotency-Key` and the body |
| 2 | System | Runs the checks of "Every authenticated request"; reads the body field by field |
| 3 | System | Checks the bank details are all three or none, the CUI unused among the company's employees, and the user a user of the company that no other employee names |
| 4 | System | Takes the next `EMP` number of the year; inserts the employee (the database stamps who set the bank details); writes the audit event |
| 5 | System | Answers `201` with the employee, `Location` and `ETag` |

#### Error Flows

**E1: No permission** (at Step 2) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `employee.create` |

**E2: Invalid body** (at Steps 2-3) `VALIDATION_FAILED` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `name` or `cui` missing (`REQUIRED`); `name` over 200 (`TOO_LONG`) or with a line break or control character, `cui` not 13 digits, `nit` not a NIT (`INVALID_FORMAT`); `bankAccountType` other than `MONETARIA` and `AHORRO` (`NOT_ALLOWED_VALUE`); one or two of the three bank details without the others (`REQUIRED` on each missing one); `userId` not a UUID (`INVALID_FORMAT`); any other field (`UNKNOWN_FIELD`). One answer `400` with every error; nothing written, no number taken |

**E3: Taken** (at Step 3) `VALIDATION_FAILED` (BR-SUP-023)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The CUI is another employee's of the company: `NOT_UNIQUE` on `cui`; `userId` is not a user of the company: `REFERENCE_NOT_FOUND`; or another employee's user: `NOT_UNIQUE` on `userId`. `400`; nothing written (two requests at once: the unique index decides, the same answer) |

**E4: Idempotency** (at Step 1) [api] `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`, `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As `API_CONVENTIONS.md`, section 8: the key with another body `422`; the first still running `409`; no key `400` |

#### Alternative Flows

**A1: The same request again** (at Step 1): the stored answer, `201` with the same employee; no second number.

**A2: No bank details** (at Step 3): the employee is recorded without them; `bankDetailsSetBy` stays `null` until a change sets them (UC-SUP-013).

#### API Endpoint

`POST /api/v1/employees`: synchronous. **`Idempotency-Key` required.**

```json
{ "name": "Colaborador demo 1", "cui": "1000 00000 0101", "nit": "1234567-8",
  "bankName": "Banco demo", "bankAccountType": "MONETARIA", "bankAccountNumber": "0001234567", "userId": null }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-012-01 | Registered, then the same request again | none | A full body; the same key and body again | `201` both | `EMP-YYYY-000001`, `ACTIVO`, `version` 1, `Location` and `ETag`; the CUI and NIT normalised; `bankDetailsSetBy` the creator, `bankVerified` false; one `audit_event` `employee.create` with the account number `****4567`; the replay the same id, the counter at 1 | api |
| TC-SUP-012-02 | Every field error at once | none | No `name`; `cui` of 12 digits; `nit` `12A`; `bankAccountType` `CORRIENTE`; only `bankName`; `foo` | `400 VALIDATION_FAILED` | Errors on `name`, `cui`, `nit`, `bankAccountType`, `bankAccountNumber` (`REQUIRED`), `foo`; nothing written, no number taken | api |
| TC-SUP-012-03 | Taken CUI and user | An employee with a CUI and a user | Another with that CUI; with an unknown `userId`; with the first's user; without bank details | `400` three times, then `201` | `NOT_UNIQUE` on `cui`; `REFERENCE_NOT_FOUND` and `NOT_UNIQUE` on `userId`; the last with no bank details and `bankDetailsSetBy` `null` | api |
| TC-SUP-012-04 | Registered on screen | Demo company, the accountant signed in | "Nuevo empleado", the fields, "Guardar" | The employee's page | Its `EMP` number; "Por verificar" | e2e |
| TC-SUP-012-12 | `Employees.register` and `findByCui` for payroll's Alta (V338 HR-1; BR-PRL-072) | A company; the accountant as the actor | `register` a new employee with bank details; `findByCui` of its CUI, of an unused CUI, and from another company; `register` with the first CUI again; `register` with no bank details | The reference; the employee; none; none; a refusal; the reference | A reference `EMP-YYYY-000001`, `ACTIVO`, the bank details unverified and `bankDetailsSetBy` the actor, one `employee.create` audit event; `findByCui` answers the employee (its row locked `FOR NO KEY UPDATE`) or null, never another company's; the taken CUI is refused as `NOT_UNIQUE` on `cui`; no bank details leaves them empty | api |

---
