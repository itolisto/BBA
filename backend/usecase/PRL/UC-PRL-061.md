### UC-PRL-061: Record an opening balance

**Goal:** Human resources record the balance of a benefit account that payroll takes over, so that the account starts from what the company already owes the employee.

**Description:** T-PRL P4 (N-41; built 2026-12-15). For a labour file of the company (`ACTIVO` or `BAJA`), by a holder of `payroll.employee`. The body names the `benefit` (`AGUINALDO`, `BONO14`, `VACACION`, `INDEMNIZACION`), the `cycleStart`, the `amount` in cents (0 to 10 000 000.00 quetzales) and a `reference` (3 to 160 characters, one line, no control characters; the document that supports the figure, such as the closing of the books). `cycleStart` is a cycle start of the benefit (BR-PRL-048): 1 December of a year for the aguinaldo, 1 July for Bono 14, a date on or after the hire date for vacation (the hire anniversary in the cycle; the application reads the anniversary, the database keeps only the lower bound) and the hire date itself for severance. `days` (thousandths of a day, 0 to 1 000 000) is given for `VACACION` and refused for the other benefits. The opening is recorded `PENDIENTE` at version 1, and another holder of `payroll_change.approve` approves or rejects it (UC-PRL-062, UC-PRL-063). **It posts nothing:** the ledger already holds the provision the figure stands for (the opening load of the books); the account only learns the balance, so that the first 20h run or application finds it (BR-PRL-036, BR-PRL-050). One live opening (`PENDIENTE` or `APROBADO`) per employee, benefit and cycle: a second is refused (`PRL_OPENING_EXISTS`); a rejected one frees the cycle. An approved opening is never changed or undone: a mistaken figure is corrected by an opening of another cycle only when the cycle was wrong, otherwise the labour reviewer and the accountant settle it with a manual entry (a gap, to the orchestrator: no use case undoes an approved opening).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Registrar saldo de apertura" in the file's tab "Prestaciones" |

**Preconditions:** Permission `payroll.employee`.

**Postconditions (Success):** A `payroll_benefit_opening` `PENDIENTE` at version 1 with `recorded_by` the caller; an `audit_event` `payroll_benefit_opening.create` with the benefit, cycle, amount and days.

**Entities:** `payroll_benefit_opening` (new, migration `prl_benefit_accounts`: `payroll_employee_id`, `benefit`, `cycle_start`, `amount` 0 to 1 000 000 000 cents, `days`, `reference`, `status`, `recorded_by`, `resolved_by`, `resolved_at`, `reject_reason`, standard columns; checks: the cycle starts of the aguinaldo and Bono 14, `days` exactly for `VACACION`, the resolver differs from the recorder, a unique index of one live opening per file, benefit and cycle).

**Rules:** BR-PRL-048

**Prototype:** V270's opening of the benefit accounts (L33843; its date is no longer fixed at 2026-10-31, an opening carries its own cycle).

**Implementation Status:** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/employees/{id}/benefit-openings` with `Idempotency-Key` and the body |
| 2 | System | Reads the file (`{id}` is the labour file's id) and locks it `FOR SHARE`; validates the body against the file's hire date |
| 3 | System | Reads the live opening of the benefit and cycle; inserts the opening `PENDIENTE`; writes the audit event |
| 4 | System | `201` with the opening and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Not a file of the company** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A file of another company, or not a UUID: `404` |

**E3: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-048)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing (`REQUIRED`); `benefit` not one of the four (`NOT_ALLOWED_VALUE`); `cycleStart` not a cycle start of the benefit or before the hire date (`NOT_ALLOWED_VALUE`, `OUT_OF_RANGE`); `amount` negative or above the limit (`OUT_OF_RANGE`); `days` missing for `VACACION` (`REQUIRED`) or given for another benefit (`NOT_ALLOWED_VALUE`); `reference` outside 3 to 160 characters or with a control character (`TOO_SHORT`, `TOO_LONG`, `INVALID_FORMAT`); an unknown field (`UNKNOWN_FIELD`). `400`, nothing written |

**E4: A live opening exists** (at Step 3) `PRL_OPENING_EXISTS` (BR-PRL-048)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The employee has a `PENDIENTE` or `APROBADO` opening for the benefit and cycle: `409`, `params.opening` (its id); the unique index proves it for two requests at once |

#### Alternative Flows

**A1: The same request again** (at Step 1): the stored answer of the `Idempotency-Key`.

**A2: After a rejection** (at Step 3): the cycle is free again, so a corrected opening is recorded as a new row (the rejected one stays as history).

#### API Endpoint

`POST /api/v1/payroll/employees/{id}/benefit-openings`: synchronous. **`Idempotency-Key` required.**

```json
{ "benefit": "VACACION", "cycleStart": "2026-02-01", "amount": 180000, "days": 6250, "reference": "Cierre contable 2026-11" }
```

```json
{ "id": "0193…", "employeeId": "0193…", "benefit": "VACACION", "cycleStart": "2026-02-01", "amount": 180000, "days": 6250,
  "reference": "Cierre contable 2026-11", "status": "PENDIENTE", "recordedBy": "0193…", "resolvedBy": null, "resolvedAt": null,
  "rejectReason": null, "version": 1, "createdAt": "2026-12-15T15:00:00Z" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_OPENING_EXISTS` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-061-01 | An opening recorded, then the same request again | An `ACTIVO` file | An aguinaldo opening from 2026-12-01 of Q8,333.34; the same key again | `201` both | `PENDIENTE`, `version` 1, `recordedBy` the caller; the replay the same id; `audit_event` `payroll_benefit_opening.create`; no journal entry written; the balance of UC-PRL-060 unchanged until it is approved | api |
| TC-PRL-061-02 | The vacation days | A file hired 2025-02-01 | A `VACACION` opening with `days` 6 250; one with no `days`; an aguinaldo opening with `days` | `201`, `400`, `400` | `REQUIRED` and `NOT_ALLOWED_VALUE` on `days`; nothing written by the refusals | api |
| TC-PRL-061-03 | Every field error | none | `benefit` `X`; `cycleStart` 2026-12-02 for the aguinaldo; 2026-07-02 for Bono 14; a severance cycle other than the hire date; a date before the hire; `amount` -1; a reference of 2 characters; `foo` | `400 VALIDATION_FAILED` | Each field's code at once | api |
| TC-PRL-061-04 | A live opening exists | An `APROBADO` opening; a `PENDIENTE` one; a `RECHAZADO` one | Record the same benefit and cycle each time | `409`, `409`, `201` | `PRL_OPENING_EXISTS` with `params.opening`; the rejected one frees the cycle; two requests at once give one `201` and one `409` | api |
| TC-PRL-061-05 | The database's checks | Owner SQL | Insert a Bono 14 opening from 2026-08-01; a vacation opening with no days; an aguinaldo opening with days; set `resolved_by` to `recorded_by`; a second live opening | Refused each | The check's own text; nothing commits | api |
| TC-PRL-061-06 | No permission, another tenant | A user with `payroll.read` only; a file of company B | POST each | `403`, `404` | `params.permission` `payroll.employee`; `RESOURCE_NOT_FOUND` | api |
| TC-PRL-061-07 | On screen | Human resources; a file | "Prestaciones", "Registrar saldo de apertura", the fields | The opening listed "Pendiente" in the tab | | e2e |

---
