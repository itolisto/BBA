### UC-PRL-053: Approve a pay change (a salary is typed back)

**Goal:** A second person approves a pay change, and from its date the new salary, concept, loan or fee is the one paid.

**Description:** T-PRL P3 (N-37; built 2026-12-15). At the change's version, while `PENDIENTE`, by a holder of `payroll_change.approve` who is not its proposer (the engine's `APPROVE` step of the `PAYROLL_CHANGE` round, BR-APR-002, an administrator included). For a `SUELDO` change the body carries the salary typed back, which must equal the proposed one (`PRL_CHANGE_CONFIRMATION_MISMATCH`); the other kinds take no body. Approval re-reads what the proposal read: the file `ACTIVO`, the minimum wage on the date (a salary), and the effective date by BR-PRL-042's rule, which moves it to the first later month whose live runs are all `BORRADOR` when a run has passed that stage since the proposal (A1; a moved date that a salary row of the file already holds refuses, E8). In one transaction, in this lock order: the change, its round, the file, then the insert (the engine's step, the change `APROBADO` with `resolved_by` and `resolved_at`):

- `SUELDO`: one `payroll_salary` row (`kind` `CAMBIO`, `valid_from` the date applied, the `support` as its reason), and the file's version goes one up (the salary is part of what a reader saw);
- `COMISION`, `BONO_EXTRA`, `INCENTIVO_PRODUCTIVIDAD`, `COTIZACION_INCENTIVO`, `CUOTA_ASOCIACION`: one `payroll_pay_concept` row (append-only, `valid_from`, `amount`, `change_id`; 0 ends the concept; for the opt-in the row carries the on or off state);
- `PRESTAMO`: one `payroll_loan` row `ACTIVO` with the principal, the instalment, a balance equal to the principal, the authorisation (the `support`) and the `change_id`. The loan's disbursement is outside payroll (BR-PRL-046): approving it records the debt, it pays nobody.

**Revision, V338 HR-3 stage B (2026-12-19; BR-PRL-042):** the approval is refused when the value in force before the date has moved since the proposal (`PRL_REQUEST_STALE`, `params.fields` `amount`: the salary, or the concept of the kind, read again at the change's own date and compared with the `previous_amount` the proposer saw; a loan and the opt-in have none), and the body takes an optional `note` (1 to 300 characters, one line: the approver's comment, kept in `decision_note`) next to the `salary` of a `SUELDO` change. Only a `PENDIENTE` change is approved: a draft or a returned one answers E3.

| Field | Value |
|---|---|
| Primary Actor | Finance manager or administrator (`payroll_change.approve`) |
| Trigger | "Aprobar" on a pending change, in "Autorizaciones" or on the file's tab |

**Preconditions:** Permission `payroll_change.approve`; the caller proposed no part of the change.

**Postconditions (Success):** The change `APROBADO` and its round `APPROVED`; the row it writes; an `audit_event` `payroll_pay_change.approve` with the kind, the amount, the date applied and, for a salary, the salary in force before.

**Entities:** `payroll_pay_change`, `payroll_salary` (written only by an approved `SUELDO` change; UC-PRL-003 still writes the first row), `payroll_pay_concept` (new: `payroll_employee_id`, `kind`, `valid_from`, `amount`, `change_id`; append-only, never updated or deleted), `payroll_loan` (new: `payroll_employee_id`, `principal`, `instalment`, `balance`, `authorisation`, `change_id`, `status` `ACTIVO` or `SALDADO`; check ⌈principal ÷ 24⌉ ≤ instalment ≤ ⌈principal ÷ 5⌉, `balance` between 0 and the principal).

**Rules:** BR-PRL-042, BR-PRL-043, BR-PRL-045, BR-PRL-046, BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-PRL-019, BR-APR-001, BR-APR-002, BR-PRL-078

**Prototype:** V270's approval of a pay change (L33672): the approver is another person and types the salary again (R-37's typed cut of a staff document is not taken, BR-PRL-047); ours also refuses the proposer in the database (the engine's step guard).

**Implementation Status:** Revised, backend implemented 2026-12-19 (V338 HR-3 stage B: the stale check and the comment; web built 2026-12-19 (V338 HR-3 stage C)): `PayChangeService.approve`; `PayChangeApiTest` TC-PRL-053-11 to -13. As built before it: backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: `changes/approve-dialog.ts` (the salary typed back) and `changes/change-actions.ts`; e2e TC-PRL-053-03, TC-PRL-053-10). `PayChangeService.approve`; `PayChangeApiTest` TC-PRL-053-01, -02, -03, -04, -05, -06, -08, -09; TC-PRL-053-07 in `PayrollConceptsRunApiTest`. The migration's guard lets `effective_from` move later together with the approval (A1). Web: "Aprobar" with an optional comment; the stale refusal is shown by its code and fields.

**Implementation Status (GEN-11):** Web 2026-12-22: the conflict step of the errors (`web/projects/areas/payroll/src/conflict/`).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/pay-changes/{id}/approve` with `If-Match` and, for a salary, `{salary}` |
| 2 | System | Locks the change, its round and the file, in that order; compares the version; checks the change `PENDIENTE` and the file `ACTIVO` |
| 3 | System | The engine's `APPROVE` step refuses the proposer |
| 4 | System | A salary: compares the salary typed back and checks the minimum wage on the date applied |
| 5 | System | Resolves the date applied again (BR-PRL-042); inserts the salary, concept or loan row; marks the change `APROBADO` |
| 6 | System | Writes the audit event; `200` with the change and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll_change.approve` |

**E2: Not found, stale, no version** (at Step 2) `RESOURCE_NOT_FOUND`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`; `412` with `params.current`; `428` |
| 2 | Web | Never an overwrite (GEN-9, GEN-11, case 3): the dialog reads the change (UC-PRL-052) again, shows it, lists what moved ("Antes" against "Ahora") and clears the typed salary, which is compared with the amount just read; a change that is no longer `PENDIENTE` (E3 included) leaves "Aprobar" disabled with the reason. A read that fails keeps the old version |

**E3: Not pending** (at Step 2) `PRL_CHANGE_STATUS_INVALID` (BR-PRL-042)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The change is not `PENDIENTE`: `BORRADOR`, `DEVUELTA`, `DESCARTADA`, `APROBADO` or `RECHAZADO` (a second approval included): `409`, `params.status` |

**E4: The proposer approves** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.step` `APPROVE`, `params.role` `SUBMITTER`; the database proves it too (the step guard of `approval_step`) |

**E5: The salary typed back differs** (at Step 4) `PRL_CHANGE_CONFIRMATION_MISMATCH` (BR-PRL-042)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The `salary` of the body is not the change's `amount`: `422`; nothing is written and the change stays `PENDIENTE` |

**E6: File ended** (at Step 2) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The file went to `BAJA` after the proposal: `409`, `params.status`; the change is rejected instead (UC-PRL-054) |

**E7: Below the minimum, no minimum** (at Step 4) `PRL_SALARY_BELOW_MINIMUM`, `PRL_LEGAL_PARAMETER_MISSING` (BR-PRL-020, BR-PRL-038)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The minimum on the date applied (which may have moved) is above the salary, or no row exists: `422`, `params.minimum`, `params.key` / `params.key`, `params.date` |

**E8: The date applied is taken** (at Step 5) `PRL_CHANGE_DATE_INVALID` (BR-PRL-042)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `SUELDO` whose date moved falls on a date the file has a salary from: `422`, `params.reason` `SALARY_DATE_TAKEN`; the change is rejected and proposed again |

**E9: A salary missing from the body** (at Step 4) `VALIDATION_FAILED` (BR-PRL-042)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `SUELDO` approved with no `salary` (`REQUIRED`), or any other kind with a field in the body (`UNKNOWN_FIELD`): `400` |

**E10: The value in force moved** (at Step 4) `PRL_REQUEST_STALE` (BR-PRL-042)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The salary (a `SUELDO`) or the concept of the kind in force before the change's date is not the one the proposer saw: `409`, `params.fields` `["amount"]`; nothing is written and the change stays `PENDIENTE` (it is returned or closed instead) |

#### Alternative Flows

**A1: The date moves at approval** (at Step 5): a run of the date's month passed `BORRADOR` since the proposal, so the row is written from the first later month whose live runs are all `BORRADOR`, and the change keeps the date applied (BR-PRL-042; provisional).

**A2: A concept ended** (at Step 5): an `amount` of 0 writes a concept row of 0, which ends it from the date; the loan of an approved `PRESTAMO` ends only by its balance.

#### API Endpoint

`POST /api/v1/payroll/pay-changes/{id}/approve`: synchronous. **`If-Match` required** (the change's version, read with the list or `GET`); `Idempotency-Key` not used (the version guards a second call: it finds the change `APROBADO` and answers E3).

```json
{ "salary": 450000, "note": "Conforme con el acuerdo firmado" }
```

`note` is optional for every kind; the other kinds take no `salary`.

The answer is UC-PRL-051's shape with `status` `APROBADO`, `resolvedBy`, `resolvedAt` and the `effectiveFrom` applied.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_CHANGE_STATUS_INVALID` (409), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_CHANGE_CONFIRMATION_MISMATCH` (422), `PRL_SALARY_BELOW_MINIMUM` (422), `PRL_LEGAL_PARAMETER_MISSING` (422), `PRL_CHANGE_DATE_INVALID` (422), `PRL_REQUEST_STALE` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-053-01 | A salary approved | A pending raise from 2027-02-01; another holder of `payroll_change.approve` | Approve with the salary typed back | `200` | `APROBADO`; a `payroll_salary` row `CAMBIO` from the date, with the `support` as its reason; the file's version one up; the round `APPROVED`; `audit_event` `payroll_pay_change.approve` with the salary before and after; the run of February reads the raise | api |
| TC-PRL-053-02 | The typed salary differs | A pending raise | Approve with another amount; with no body | `422`, `400` | `PRL_CHANGE_CONFIRMATION_MISMATCH`; `REQUIRED` on `salary`; the change `PENDIENTE`, no salary row | api |
| TC-PRL-053-03 | The proposer | The proposer holds `payroll_change.approve` (an administrator among them) | Approve | `422` | `APR_SEGREGATION_OF_DUTIES` with `role` `SUBMITTER`; the change `PENDIENTE`; the owner role writing `APROBADO` over an `OPEN` round is refused by the guard | api |
| TC-PRL-053-04 | A concept, an opt-in, a fee | Pending changes of each kind, one at a time | Approve each | `200` | One `payroll_pay_concept` row each with `change_id`; an amount of 0 ends the concept; the table refuses an update and a delete | api |
| TC-PRL-053-05 | A loan | A pending `PRESTAMO` of Q12,000.00 at Q500.00 | Approve | `200` | One `payroll_loan` `ACTIVO` with `balance` 1 200 000, the authorisation and `change_id`; no entry posted (the disbursement is outside payroll); the owner role writing an instalment below ⌈principal ÷ 24⌉ is refused by the check | api |
| TC-PRL-053-06 | Not pending, stale, no permission | An approved change; a stale version; a holder of `payroll.employee` only | Approve each | `409`, `412`, `403` | `PRL_CHANGE_STATUS_INVALID` with `params.status`; `params.permission` `payroll_change.approve` | api |
| TC-PRL-053-07 | The date moves at approval | A commission proposed from 2027-02-01; the February run submitted since | Approve | `200` | The concept row from 2027-03-01; the change's `effectiveFrom` 2027-03-01 | api |
| TC-PRL-053-08 | The minimum moved, the file ended | A raise proposed above the minimum; a `BAJA` file | Approve each | `422`, `409` | `PRL_SALARY_BELOW_MINIMUM` or `PRL_LEGAL_PARAMETER_MISSING`; `PRL_EMPLOYEE_NOT_ACTIVE` | api |
| TC-PRL-053-09 | Another tenant, concurrent approvals | A change of company B; two approvals of one change at once | Approve | `404`; one `200` and one `409` or `412` | One salary row only | api |
| TC-PRL-053-10 | On screen | A finance manager; a change proposed by human resources | "Aprobar", the salary typed back | The change "Aprobado"; the file's salary and history show it | | e2e |
| TC-PRL-053-11 | The value moved since the proposal | A pending raise and a pending commission change, each with its `previous_amount`; the owner role inserts a salary row and a concept row dated between the seen row and the change's date | Approve each | `409`, `409` | `PRL_REQUEST_STALE` with `params.fields` `["amount"]`; nothing written, the changes still `PENDIENTE`; a change whose value did not move is approved (TC-PRL-053-01) | api |
| TC-PRL-053-12 | A comment | A pending raise | Approve with a `note`; with a 301-character `note`; with a control character in it | `200`, `400`, `400` | `decisionNote` the trimmed comment; `TOO_LONG`, `INVALID_FORMAT` on `note`; the comment is not checked as a return's note (a short "ok" is kept) | api |
| TC-PRL-053-13 | A draft or a returned change is not approved | A draft; a returned change; a discarded one | Approve each | `409` ×3 | `PRL_CHANGE_STATUS_INVALID` with `params.status` `BORRADOR`, `DEVUELTA`, `DESCARTADA`; no row written | api |
| TC-PRL-053-14 | Changed while approving (GEN-11) | The dialog open; the change returned, corrected and sent again, then closed | Aprobar; the old salary; Aprobar after the close | The new amount shown and the typed salary cleared; then "ya no está pendiente" with "Aprobar" disabled | No overwrite offered; nothing approved | e2e |

---
