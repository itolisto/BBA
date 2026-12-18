### UC-PRL-067: Request a cash application against the cycle's balance

**Goal:** Human resources request that part of an employee's aguinaldo, Bono 14 or severance balance be paid in cash before its run.

**Description:** T-PRL P4 (N-41, T-PRL D-2; built 2026-12-15). For a labour file of the company (`ACTIVO` or `BAJA`), by a holder of `payroll.employee`. The body names the `benefit` (`AGUINALDO`, `BONO14` or `INDEMNIZACION`; **`VACACION` has no cash application**: its days taken are paid as salary and charged to the vacation provision by the run, which is V270's "goce", one path, BR-PRL-049, BR-PRL-050), the `amount` in cents (above 0), the `date` of the application (an ISO date, not after today and not before the cycle's start) and a `reference` (3 to 160 characters, one line: the employee's written request). The cycle is derived from the date (BR-PRL-048): the aguinaldo's cycle starts on the last 1 December on or before the date, Bono 14's on the last 1 July, severance's on the hire date; the answer carries it as `cycleStart`. The application is recorded `PENDIENTE` at version 1. **The amount is capped at the cycle's balance at the date (UC-PRL-060) less the cycle's other `AUTORIZADA` applications** (`PRL_BENEFIT_BALANCE_EXCEEDED`, with `params.available`): a `PENDIENTE` application reserves nothing, and the cap is checked again when it is approved and when it is paid (UC-PRL-069, UC-PRL-071). Lock order: the file `FOR SHARE`, then the insert.

**Severance at any time (T-PRL D-2, the user's decision of 2026-12-14, against the recommendation; provisional; open conflict #41 on BR-PRL-013, `backend/rules/README.md`, whose text is unchanged).** A severance application may be requested whatever the file's status, while the employee still works, as V270 does (L33869). Three things stand, each also in BR-PRL-050: (i) the application is capped at the account's accrued balance, as above; (ii) the future finiquito (UC-PRL-036..040, reserved) nets the payments made earlier against BR-PRL-013's amount (the finiquito's own use case settles how; until it exists, nothing nets a severance application, and the payments stay as `applied` in the account); (iii) the IGSS and ISR treatment of a payment made while the employee works is provisional: this build's payment posts no contribution and no ISR withholding (UC-PRL-071), and the labour reviewer and the tax reviewer confirm it (c-15, `docs/decisions/pending.md`).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Solicitar aplicación" in the file's tab "Prestaciones" |

**Preconditions:** Permission `payroll.employee`.

**Postconditions (Success):** A `payroll_benefit_application` `PENDIENTE` at version 1 with `proposed_by` the caller; an `audit_event` `payroll_benefit_application.create` with the benefit, cycle, amount and date.

**Entities:** `payroll_benefit_application` (new, migration `prl_benefit_accounts`: `payroll_employee_id`, `benefit`, `cycle_start`, `amount` 1 to 1 000 000 000 cents, `application_date` (wire name `date`), `reference`, `status`, `proposed_by`, `approved_by`, `approved_at`, `rejected_by`, `rejected_at`, `reject_reason`, `paid_by`, `paid_at`, `bank_account_id`, `payment_kind`, `payment_reference`, `payment_date`, `entry_id`, `voided_by`, `voided_at`, `void_reason`, `netted_run_id`, standard columns; the checks of each status, that the approver and the rejecter differ from the proposer, the payer from both, the voider from the payer, `cycle_start <= application_date`).

**Rules:** BR-PRL-050, BR-PRL-048

**Prototype:** V270's request (L33840-33893): the benefit, the amount, the date and the reference; "cash" for every benefit but vacation (L33869); the date is no longer bound to the sample month (L33843).

**Implementation Status:** Built 2026-12-15 (T-PRL P4 stage 2, backend; web built the same day against hand-written models until the snapshot is regenerated, e2e specs written, run green with the whole suite on 2026-12-18 (releases 0.231.9 and 0.231.10)).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/employees/{id}/benefit-applications` with `Idempotency-Key` and the body |
| 2 | System | Reads the file and locks it `FOR SHARE`; validates the body; derives the cycle |
| 3 | System | Computes the cycle's balance at the date and the other `AUTORIZADA` applications; checks the amount |
| 4 | System | Inserts the application `PENDIENTE`; writes the audit event |
| 5 | System | `201` with the application and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Not a file of the company** (at Step 2) `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A file of another company, or not a UUID: `404` |

**E3: Invalid body** (at Step 2) `VALIDATION_FAILED` (BR-PRL-050)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing (`REQUIRED`); `benefit` `VACACION` or another value (`NOT_ALLOWED_VALUE`); `amount` not above 0 or above 1 000 000 000 (`OUT_OF_RANGE`); `date` after today or before the cycle's start (`OUT_OF_RANGE`); `reference` outside 3 to 160 characters or with a control character (`TOO_SHORT`, `TOO_LONG`, `INVALID_FORMAT`); an unknown field (`UNKNOWN_FIELD`). `400`, nothing written |

**E4: Above the balance** (at Step 3) `PRL_BENEFIT_BALANCE_EXCEEDED` (BR-PRL-050, BR-PRL-048)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The amount exceeds the cycle's balance at the date less its other `AUTORIZADA` applications, severance included whatever the file's status (T-PRL D-2, i): `422`, `params.available` and `params.requested` (cents); nothing written |

#### Alternative Flows

**A1: The same request again** (at Step 1): the stored answer of the `Idempotency-Key`.

**A2: Several applications of one cycle** (at Step 3): requests do not reserve balance until approved, so two can be pending whose sum exceeds the balance; the second to be approved is refused (UC-PRL-069, E5).

#### API Endpoint

`POST /api/v1/payroll/employees/{id}/benefit-applications`: synchronous. **`Idempotency-Key` required.**

```json
{ "benefit": "INDEMNIZACION", "amount": 250000, "date": "2027-03-01", "reference": "Solicitud escrita del trabajador, 2027-02-26" }
```

```json
{ "id": "0193…", "employee": { "id": "0193…", "code": "G-0101" }, "benefit": "INDEMNIZACION", "cycleStart": "2026-02-01",
  "amount": 250000, "date": "2027-03-01", "reference": "Solicitud escrita del trabajador, 2027-02-26", "status": "PENDIENTE",
  "proposedBy": "0193…", "approvedBy": null, "approvedAt": null, "rejectedBy": null, "rejectedAt": null, "rejectReason": null,
  "paidBy": null, "paidAt": null, "bankAccountId": null, "payment": null, "voidedBy": null, "voidedAt": null, "voidReason": null,
  "nettedRunId": null, "version": 1, "createdAt": "2027-03-01T15:00:00Z" }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_BENEFIT_BALANCE_EXCEEDED` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-067-01 | An aguinaldo application, then the same request again | An aguinaldo account with a balance of Q3,000.00 at the date | An application of Q1,000.00; the same key again | `201` both | `PENDIENTE`, `version` 1, `cycleStart` the last 1 December; the replay the same id; `audit_event` `payroll_benefit_application.create`; the balance unchanged (a request reserves nothing) | api |
| TC-PRL-067-02 | The cycles | Dates on 2027-06-30 and 2027-07-01; a hire on 2026-02-01 | A Bono 14 application on each date; a severance one | `201` | `cycleStart` 2026-07-01 then 2027-07-01; severance's the hire date | api |
| TC-PRL-067-03 | Severance at any time (T-PRL D-2) | An `ACTIVO` file with a severance balance of Q2,500.00; a `BAJA` file with Q500.00 | A severance application of Q2,000.00 on the first; of Q600.00 on the second | `201`, `422` | `201` for the active file (no `BAJA` is needed); `PRL_BENEFIT_BALANCE_EXCEEDED` with `params.available` 50 000 and `params.requested` 60 000 for the second: the cap, not the file's status, is the limit | api |
| TC-PRL-067-04 | The cap and the reserved balance | A balance of Q1,000.00 and an `AUTORIZADA` application of Q700.00 | Request Q400.00; Q300.00 | `422`, `201` | `available` 30 000 on the refusal; nothing written by it | api |
| TC-PRL-067-05 | Vacation has none; every field error | none | `benefit` `VACACION`; `amount` 0; `date` tomorrow; a date before the cycle; a reference of 2 characters; `foo` | `400 VALIDATION_FAILED` | `NOT_ALLOWED_VALUE` on `benefit`, `OUT_OF_RANGE`, `TOO_SHORT`, `UNKNOWN_FIELD`, all at once | api |
| TC-PRL-067-06 | The database's checks | Owner SQL | An aguinaldo application with a cycle start of 2026-12-02; `amount` 0; a date before its cycle's start; an approver equal to the proposer | Refused each | The check's own text; nothing commits | api |
| TC-PRL-067-07 | No permission, another tenant | A user with `payroll.read` only; a file of company B | POST each | `403`, `404` | `params.permission` `payroll.employee`; `RESOURCE_NOT_FOUND` | api |
| TC-PRL-067-08 | On screen | Human resources; a file with a balance | "Solicitar aplicación", severance, an amount above the balance; then within it | The refusal says what is available; then the application "Pendiente" in the tab | `PRL_BENEFIT_BALANCE_EXCEEDED` | e2e |

---
