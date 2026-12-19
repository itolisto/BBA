### UC-PRL-121: Change a pay change: complete a draft or correct a returned one, and send it

**Goal:** The proposer finishes a pay change saved as a draft, or corrects one Gerencia returned, and sends it for authorisation.

**Description:** V338 HR-3 stage B (BR-PRL-042, BR-PRL-078; ASTRA338 L35488, L38589). Only the proposer, a holder of `payroll.employee`, changes a `BORRADOR` or `DEVUELTA` pay change (another user, an administrator included, gets `AUTH_FORBIDDEN` with `params.reason` `NOT_PROPOSER`, so `proposed_by` never moves and the segregation of duties holds through every revision). The body is UC-PRL-051's with every field of the kind (the `kind` itself is fixed: it may be sent, and must equal the change's) plus `draft` (default `false`). With `draft: true` on a `BORRADOR` change the fields are saved in place at the same revision, with the checks a draft takes (the file `ACTIVO`, the date the 1st or the 16th and not before the hire; the rest waits for the send), and nothing else happens. Otherwise the change is sent: the file is locked and every check of the proposal is run again (UC-PRL-051 E2, E3, E5 to E8, with the date resolved by BR-PRL-042), the revision it leaves (its fields, status, note and round) is kept in `payroll_request_revision`, a new `PAYROLL_CHANGE` round of one step is opened with the proposer's `SUBMIT`, and the change becomes `PENDIENTE` at one revision more, its resolution cleared, with the value in force it sees now (`previous_amount`). A `DEVUELTA` change cannot go back to a draft (`draft: true` is `NOT_ALLOWED_VALUE`). The change keeps counting as the employee's one open change.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`), the proposer |
| Trigger | "Corregir y enviar" on a returned change; "Enviar" or "Guardar borrador" on a draft |

**Preconditions:** Permission `payroll.employee`; the caller proposed the change; the change `BORRADOR` or `DEVUELTA`; the version matches; the file `ACTIVO`.

**Postconditions (Success):** A draft saved in place (`audit_event` `payroll_pay_change.update`), or the change `PENDIENTE` at `revision` + 1 with a new `OPEN` round and the previous revision kept (`audit_event` `payroll_pay_change.send`).

**Entities:** `payroll_pay_change` (`revision`, `previous_amount`, `decision_note`), `payroll_request_revision`.

**Rules:** BR-PRL-042, BR-PRL-078

**Prototype:** V338's "Corregir y reenviar" of a returned change and the draft's completion (ASTRA338 L38589, L35488).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-3 stage B; web built 2026-12-19 (V338 HR-3 stage C)). `PayChangeController.update`, `PayChangeService.update`; `PayChangeApiTest` TC-PRL-121-01 to -05. Web: "Corregir" and "Completar" open `ChangeDialog` with `change`; `payroll.changes.spec.ts` TC-PRL-121-05.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `PUT /api/v1/payroll/pay-changes/{id}` with `If-Match` and the body |
| 2 | System | Locks the change; checks the caller is its proposer, the status `BORRADOR` or `DEVUELTA` and the version; locks the file and checks it `ACTIVO` |
| 3 | System | Validates the body by the kind; resolves the effective date; runs the checks of a proposal (minimum wage, the loan's instalment, the date taken) |
| 4 | System | Keeps the revision it leaves; opens the new `PAYROLL_CHANGE` round (`SUBMIT`); updates the change to `PENDIENTE`, `revision` + 1, with the value it sees (`previousAmount`); writes the audit event |
| 5 | System | `200` with the change and its `ETag` |

#### Error Flows

**E1: No permission, not the proposer** (at Steps 1, 2) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee`; or `params.reason` `NOT_PROPOSER` for another user, an administrator included |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PRL-042)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-051 E2, with `kind` different from the change's (`NOT_ALLOWED_VALUE`) and `draft` not a boolean (`INVALID_FORMAT`), or `true` on a `DEVUELTA` change (`NOT_ALLOWED_VALUE`): `400` |

**E3: Not a draft or returned** (at Step 2) `PRL_CHANGE_STATUS_INVALID` (BR-PRL-078)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E4: Version conflict, not found** (at Step 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` for a change that is not the company's, another tenant's included |

**E5: File ended** (at Step 2) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E6: A date that is not valid, below the minimum, the loan** (at Step 3) `PRL_CHANGE_DATE_INVALID`, `PRL_SALARY_BELOW_MINIMUM`, `PRL_LEGAL_PARAMETER_MISSING`, `PRL_LOAN_INSTALMENT_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-051 E5 to E8 (`422`); a draft is not checked for the minimum and the loan until it is sent |

#### Alternative Flows

**A1: Save the draft** (at Step 3): `draft: true` on a `BORRADOR` change saves the fields in place at the same revision, with no round and no revision kept; `200`.

#### API Endpoint

`PUT /api/v1/payroll/pay-changes/{id}`: synchronous. **`If-Match` required.**

```json
{ "amount": 450000, "effectiveFrom": "2027-02-01", "support": "Acuerdo firmado, ref. AC-2027-03", "draft": false }
```

The answer is UC-PRL-051's shape with `status` `PENDIENTE` (or `BORRADOR`), `revision`, and `resolvedBy`, `resolvedAt` and `rejectReason` cleared.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `PRL_CHANGE_STATUS_INVALID` (409), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_CHANGE_DATE_INVALID` (422), `PRL_SALARY_BELOW_MINIMUM` (422), `PRL_LEGAL_PARAMETER_MISSING` (422), `PRL_LOAN_INSTALMENT_INVALID` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-121-01 | Complete a draft and send it | A draft raise by the caller | PUT the fields with `draft` false | `200` | `PENDIENTE`, `revision` 2, a new `OPEN` round of one step with the caller's `SUBMIT`; one row of `payroll_request_revision` (revision 1, the draft's fields); `previousAmount` the salary in force; `audit_event` `payroll_pay_change.send`; a holder of `payroll_change.approve` may approve it | api |
| TC-PRL-121-02 | Correct a returned change | A change returned with a note | PUT corrected fields | `200` | `PENDIENTE`, `revision` 2, `rejectReason` null; the revision kept holds the old fields and the note; round 2 `OPEN`, round 1 still `REJECTED`; returned and corrected again: `revision` 3 and two kept rows; the employee still has one open change | api |
| TC-PRL-121-03 | Save a draft in place | A draft | PUT with `draft` true twice; `draft` true on a returned change | `200`, `200`, `400` | The fields saved, `revision` 1, no round, no revision row; `NOT_ALLOWED_VALUE` on `draft` | api |
| TC-PRL-121-04 | The refusals | A pending change; an approved one; a draft of another user (also an administrator); a stale version; no `If-Match`; a change of company B; a file that went to `BAJA`; a user with `payroll.read` only | PUT each | `409`, `409`, `403`, `412`, `428`, `404`, `409`, `403` | `PRL_CHANGE_STATUS_INVALID` with `params.status`; `params.reason` `NOT_PROPOSER`; `VERSION_CONFLICT`; `VERSION_REQUIRED`; `RESOURCE_NOT_FOUND`; `PRL_EMPLOYEE_NOT_ACTIVE`; `params.permission` `payroll.employee`; nothing changed | api |
| TC-PRL-121-05 | The send runs the proposal's checks | A returned salary change | PUT a salary below the minimum; a date that is not the 1st or the 16th; a `kind` other than the change's | `422`, `422`, `400` | `PRL_SALARY_BELOW_MINIMUM`; `PRL_CHANGE_DATE_INVALID`; `NOT_ALLOWED_VALUE` on `kind`; the change still `DEVUELTA` at its revision; the owner role writing `PENDIENTE` with no new round or no kept revision is refused by the guard | api |

---
