### UC-PRL-051: Propose a pay change

**Goal:** Human resources propose a new salary, a pay concept, a loan or an association fee for an employee; another person approves it before it is paid.

**Description:** T-PRL P3 (N-37, N-38, R-38, R-43; built 2026-12-15). Replaces UC-PRL-007 (retired): every salary after the file's first (UC-PRL-003 still sets that one) and every concept now enters through a change that a holder of `payroll_change.approve`, other than the proposer, approves (UC-PRL-053) or rejects (UC-PRL-054). The body names the `kind`: `SUELDO` (a monthly salary), `COMISION`, `BONO_EXTRA`, `INCENTIVO_PRODUCTIVIDAD` (monthly amounts, BR-PRL-043), `COTIZACION_INCENTIVO` (the opt-in, BR-PRL-045), `PRESTAMO` (a loan) or `CUOTA_ASOCIACION` (an association fee), the `effectiveFrom` date, the `support` (3 to 160 characters: why, and for a loan or a fee the reference of the written authorisation, BR-PRL-046) and the fields of the kind:

| Kind | Fields | Rule of the amount |
|---|---|---|
| `SUELDO` | `amount`: the monthly salary, 1 to 100 000 000 cents | not below the minimum wage in force on the effective date (BR-PRL-020, BR-PRL-017, BR-PRL-038) |
| `COMISION`, `BONO_EXTRA` | `amount`: 0 to 100 000 000 cents a month | 0 ends the concept, and only when one is in force |
| `INCENTIVO_PRODUCTIVIDAD` | `amount`, as above, with `agreement` and `indicator` (3 to 160 characters each, both required) | 0 ends it; the two texts are kept with the change |
| `COTIZACION_INCENTIVO` | `optIn`: `true` or `false`; no `amount` | the opt-in in force changes from the date (BR-PRL-045) |
| `PRESTAMO` | `principal` 1 to 100 000 000 cents and `amount`: the monthly instalment | ⌈principal ÷ 24⌉ ≤ instalment ≤ ⌈principal ÷ 5⌉ (BR-PRL-046); no other `ACTIVO` loan of the employee |
| `CUOTA_ASOCIACION` | `amount`: 0 to 100 000 000 cents a month | 0 ends the fee |

A field the kind does not take is refused. The effective date is the 1st or the 16th of a month (BR-PRL-042): when a live run of the file's frequency whose period lies in that month is already past `BORRADOR`, the change takes effect on the 1st of the first later month whose live runs are all still `BORRADOR` (or that has none), and the answer's `effectiveFrom` is the date applied (A2). The employee has at most one `PENDIENTE` change; the previous value is paid until the change is approved; a change is not withdrawn (ADR-0017 amendment 20). In one transaction: the file locked, a `PAYROLL_CHANGE` round of one step opened with its `SUBMIT` step, the change inserted `PENDIENTE` with the round, the audit event. The file itself is not changed, so its version stays.

**Revision, V338 HR-3 stage B (2026-12-19; BR-PRL-042, BR-PRL-078, V338:Q6):** the body takes `draft` (default `false`). With `draft: true` the change is saved as a `BORRADOR` with no round and no effect: the file is `ACTIVO`, the date is the 1st or the 16th and not before the hire, and the shape of the kind is valid; the other checks of the proposal (the date's resolution, the minimum wage, the loan's instalment and uniqueness, a date already taken) wait until the draft is sent (UC-PRL-121). A change is no longer "never withdrawn": its proposer may discard a draft (UC-PRL-122), Gerencia may return a pending change (UC-PRL-120) or close it "No autorizada" (UC-PRL-054), and the proposer corrects a returned change or completes a draft (UC-PRL-121). The employee has at most one open change, counting a draft, a pending change and a returned one (E4). The change records the value in force before its date that the proposer saw (`previous_amount`: the salary, or the concept of the kind; none for a loan or the opt-in), which the approval checks again (UC-PRL-053 E10).

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Proponer cambio" on the file's tab "Cambios de pago" |

**Preconditions:** Permission `payroll.employee`; an `ACTIVO` file with no open change (a draft, a pending or a returned one).

**Postconditions (Success):** A `payroll_pay_change` `PENDIENTE` with its `OPEN` round; an `audit_event` `payroll_pay_change.propose` with the kind, the amount and the date (no salary in the log's text beyond what `payroll.read` already sees).

**Entities:** `payroll_pay_change` (new, T-PRL P3; V338 HR-3 stage B adds `revision`, `previous_amount`, `decision_note` and the statuses `BORRADOR`, `DEVUELTA`, `DESCARTADA`): `payroll_employee_id`, `kind`, `amount`, `principal`, `opt_in`, `effective_from` (a check: the 1st or the 16th), `support`, `agreement`, `indicator`, `status`, `round_id`, `proposed_by`, `resolved_by`, `resolved_at`, `reject_reason`; at most one open (`BORRADOR`, `PENDIENTE`, `DEVUELTA`) per employee; a guard ties `PENDIENTE` to an `OPEN` `PAYROLL_CHANGE` round and `APROBADO` to that round `APPROVED`.

**Rules:** BR-PRL-042, BR-PRL-043, BR-PRL-045, BR-PRL-046, BR-PRL-020, BR-PRL-017, BR-PRL-038, BR-PRL-019, BR-APR-001, BR-PRL-078, BR-PRL-070

**Prototype:** V270's pay changes with one pending per employee (L33672): ours takes the V270 kinds that the register approves (N-37, N-38, R-38, R-43); V270's overtime hours as a change (L33677) stay novedades (UC-PRL-014) and its sample floor of Q4,500 (L33681) is not taken, BR-PRL-017's minimum applies.

**Implementation Status:** Revised, backend implemented 2026-12-19 (V338 HR-3 stage B: the draft, the open change counting drafts and returned ones, `previous_amount`; web built 2026-12-19 (V338 HR-3 stage C)): `PayChangeService.propose`; `PayChangeApiTest` TC-PRL-051-10 to -14. As built before it: backend built 2026-12-15 (T-PRL P3 code stage; web built 2026-12-15, T-PRL P3 web stage: `changes/change-dialog.ts` from the tab or "Cambiar sueldo"; e2e TC-PRL-051-09 in `payroll.files.spec.ts`). `PayChangeController.propose`, `PayChangeService.propose`; `PayChangeApiTest` TC-PRL-051-01, -02, -03, -05, -06, -07, -08; TC-PRL-051-04 in `PayrollConceptsRunApiTest`. The ledger roles and the approval plan `PayrollChangeApprovalPlans` (`PAYROLL_CHANGE`) with it. A second change of the same concept and date answers `PRL_CHANGE_DATE_INVALID` with `reason` `CONCEPT_DATE_TAKEN` (a choice of the code stage). Web: "Guardar borrador" and the open-change count in `ChangeDialog`/`ChangesPanel`; `payroll.changes.spec.ts` TC-PRL-051-10. RUN-3 (2026-12-20): a productivity incentive above 0 for a file without the permission is refused (`PRL_CONCEPT_NOT_ALLOWED`, `PayChangeService.checkAmounts`); TC-PRL-051-16.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/employees/{id}/pay-changes` with `Idempotency-Key` and the body |
| 2 | System | Locks the file; checks it `ACTIVO` and that it has no `PENDIENTE` change |
| 3 | System | Validates the body by its kind; resolves the effective date (BR-PRL-042) |
| 4 | System | A salary: checks the minimum wage on the date; a loan: checks the instalment's range and that no loan is `ACTIVO` |
| 5 | System | Opens the `PAYROLL_CHANGE` round (`SUBMIT`); inserts the change; writes the audit event |
| 6 | System | `201` with the change |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PRL-042, BR-PRL-043, BR-PRL-045, BR-PRL-046)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field missing (`REQUIRED`: `kind`, `effectiveFrom`, `support`; `amount` but for `COTIZACION_INCENTIVO`; `agreement` and `indicator` for `INCENTIVO_PRODUCTIVIDAD`; `principal` for `PRESTAMO`; `optIn` for `COTIZACION_INCENTIVO`); an unknown `kind` (`NOT_ALLOWED_VALUE`); a field the kind does not take (`UNKNOWN_FIELD`); a text too short or too long (`TOO_SHORT`, `TOO_LONG`); an amount out of range (`OUT_OF_RANGE`), 0 for a concept that is not in force (`OUT_OF_RANGE` on `amount`), or a `PRESTAMO` while another loan of the employee is `ACTIVO` (`NOT_UNIQUE` on `kind`). `400` with every `fieldErrors` entry |

**E3: File ended** (at Step 2) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` `BAJA` |

**E4: A change is open** (at Step 2) `PRL_CHANGE_PENDING` (BR-PRL-042)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The employee has an open change, `BORRADOR`, `PENDIENTE` or `DEVUELTA` (V338 HR-3 stage B): `409`, `params.change` (its id). The previous value stays in force; the proposer completes, corrects or discards that change, or waits for its decision |

**E5: A date that is not valid** (at Step 3) `PRL_CHANGE_DATE_INVALID` (BR-PRL-042)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `effectiveFrom` is not the 1st or the 16th (`params.reason` `NOT_FIRST_OR_SIXTEENTH`), is before the file's `hireDate` (`BEFORE_HIRE`) or, for `SUELDO`, is a date the file already has a salary from (`SALARY_DATE_TAKEN`), or, for a concept, a date the file already has a change of that kind from (`CONCEPT_DATE_TAKEN`): `422` |

**E6: Below the minimum** (at Step 4) `PRL_SALARY_BELOW_MINIMUM` (BR-PRL-020, BR-PRL-017)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `SUELDO` below the minimum wage of the file's work centre and activity on the date applied: `422`, `params.minimum`, `params.key` |

**E7: No minimum wage for the date** (at Step 4) `PRL_LEGAL_PARAMETER_MISSING` (BR-PRL-038)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.key`, `params.date` |

**E8: The loan's instalment** (at Step 4) `PRL_LOAN_INSTALMENT_INVALID` (BR-PRL-046, BR-PRL-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The instalment is below ⌈principal ÷ 24⌉ or above ⌈principal ÷ 5⌉: `422`, `params.minimum`, `params.maximum` (cents) |

**E9: Not found, idempotency** (at Steps 1, 2) `RESOURCE_NOT_FOUND`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (not a file of the company, another tenant's included); `422`; `409`, as `API_CONVENTIONS.md`, section 8 |

#### Alternative Flows

**A1: The same request again** (at Step 1): the stored answer, `201`'s body, and no second change.

**A2: A run has moved past `BORRADOR`** (at Step 3): a live run of the file's frequency whose period lies in the month of `effectiveFrom` is `EN_REVISION` or later, so the date applied is the 1st of the first later month whose live runs are all `BORRADOR` or that has none (BR-PRL-042; provisional, taken in the T-PRL list). The answer carries it in `effectiveFrom`.

**A3: Ending a concept** (at Step 3): an `amount` of 0 on a `COMISION`, `BONO_EXTRA`, `INCENTIVO_PRODUCTIVIDAD` or `CUOTA_ASOCIACION` in force proposes its end from the date; once approved, no later run pays it. A loan ends by its balance reaching 0, never by a change.

**E10: Productivity for a file without the permission** (at Step 3) `PRL_CONCEPT_NOT_ALLOWED` (BR-PRL-043, BR-PRL-070)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An `INCENTIVO_PRODUCTIVIDAD` change above 0 for a file whose `productivityAllowed` is off: `422`, `params.concept`, `params.employees`. (The list's row also named `BONO_EXTRA`: it has no permission, BR-PRL-070 and V338's `entitlementFor` cover the hours and the productivity only)|

#### API Endpoint

`POST /api/v1/payroll/employees/{id}/pay-changes`: synchronous. **`Idempotency-Key` required.** No `If-Match`: the change is a new row and the file's version does not move.

```json
{ "kind": "COMISION", "amount": 150000, "effectiveFrom": "2027-02-01", "support": "Acuerdo de comisión del contrato de ventas" }
```

With `"draft": true` the answer is `201` with `status` `BORRADOR` and `roundId` null.

```json
{ "kind": "PRESTAMO", "principal": 1200000, "amount": 100000, "effectiveFrom": "2027-02-16", "support": "Autorización escrita firmada, ref. AUT-0042" }
```

```json
{ "id": "0193…", "employeeId": "0193…", "kind": "COMISION", "amount": 150000, "principal": null, "optIn": null,
  "effectiveFrom": "2027-02-01", "support": "Acuerdo de comisión del contrato de ventas", "agreement": null, "indicator": null,
  "status": "PENDIENTE", "roundId": "0193…", "proposedBy": "0193…", "proposedAt": "2027-01-20T15:00:00Z",
  "resolvedBy": null, "resolvedAt": null, "rejectReason": null, "previousAmount": null, "revision": 1, "decisionNote": null, "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_CHANGE_PENDING` (409, any open change), `PRL_CHANGE_DATE_INVALID` (422), `PRL_SALARY_BELOW_MINIMUM` (422), `PRL_LEGAL_PARAMETER_MISSING` (422), `PRL_LOAN_INSTALMENT_INVALID` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409), `PRL_CONCEPT_NOT_ALLOWED` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-051-01 | A commission, a raise, an opt-in | An active file with its opening salary | Propose each kind with valid fields | `201` three times (one after the other, each approved or rejected first) | `PENDIENTE`, `roundId` an `OPEN` `PAYROLL_CHANGE` round of one step with its `SUBMIT` step; the salary rows unchanged; the file's version unchanged; `audit_event` `payroll_pay_change.propose` with the actor, kind, amount and date | api |
| TC-PRL-051-02 | One pending change per employee | A file with a `PENDIENTE` change | Propose another | `409` | `PRL_CHANGE_PENDING` with `params.change`; the previous value still the one paid; the database refuses a second `PENDIENTE` row written by the owner role | api |
| TC-PRL-051-03 | Dates | A file hired 2027-01-10 with a salary from that date | `effectiveFrom` 2027-02-05; 2026-12-01; 2027-01-10 for `SUELDO` | `422`, `422`, `422` | `PRL_CHANGE_DATE_INVALID` with `params.reason` `NOT_FIRST_OR_SIXTEENTH`, `BEFORE_HIRE`, `SALARY_DATE_TAKEN` | api |
| TC-PRL-051-04 | The date moves to the next month | A `QUINCENAL` file; its `Q1` run of February `EN_REVISION`, its `Q2` run `BORRADOR` | A commission from 2027-02-16; from 2027-02-01 | `201` | `effectiveFrom` 2027-03-01 both times; a month whose runs are all `BORRADOR` keeps its date | api |
| TC-PRL-051-05 | The salary's minimum | A file at the minimum; a date with no minimum row | `SUELDO` below it; for a 2030 date | `422`, `422` | `PRL_SALARY_BELOW_MINIMUM` with `params.minimum`; `PRL_LEGAL_PARAMETER_MISSING` | api |
| TC-PRL-051-06 | A loan's instalment | A principal of Q12,000.00 | An instalment of Q499.99; of Q500.00 (then rejected); of Q2,400.00 (then approved); of Q2,400.01; a new loan while the approved one is `ACTIVO` | `422`, `201`, `201`, `422`, `400` | `PRL_LOAN_INSTALMENT_INVALID` with `params.minimum` 50 000 and `params.maximum` 240 000; the second loan `NOT_UNIQUE` on `kind` | api |
| TC-PRL-051-07 | The kind's fields | none | A productivity incentive with no `agreement`; a commission with `principal`; a concept at 0 with none in force; an unknown kind; a `support` of 2 characters | `400` each | `fieldErrors`: `REQUIRED`, `UNKNOWN_FIELD`, `OUT_OF_RANGE`, `NOT_ALLOWED_VALUE`, `TOO_SHORT` | api |
| TC-PRL-051-08 | Ended file, no permission, another tenant, replay | A `BAJA` file; a user with `payroll.read` only; a file of company B; the same key twice, then with another body | Propose each | `409`, `403`, `404`; the replay `201` with the same change; `422` | `PRL_EMPLOYEE_NOT_ACTIVE`; `params.permission` `payroll.employee`; one change for the key | api |
| TC-PRL-051-09 | On screen | Human resources signed in; a demo file | "Cambios de pago", "Proponer cambio", a commission, "Enviar" | The change in the tab as "Pendiente"; the previous value still shown | | e2e |
| TC-PRL-051-10 | Save a draft | An active file with its opening salary | Propose a raise with `draft` true | `201` | `BORRADOR`, `roundId` null, `revision` 1, `previousAmount` the salary in force; no round of the subject; no salary row; `audit_event` `payroll_pay_change.draft`; the owner role inserting `BORRADOR` with a round, or `PENDIENTE` with none, is refused by the guard | api |
| TC-PRL-051-11 | One open change counting drafts and returned ones | A file with a draft; then with a returned change; then with an approved, a closed and a discarded one | Propose another each time | `409`, `409`, `201` ×3 | `PRL_CHANGE_PENDING` with `params.change` of the draft and of the returned change; the database refuses a second open row written by the owner role (`payroll_pay_change_open_uq`) | api |
| TC-PRL-051-12 | The value seen is kept | A file with a salary and a commission in force | Propose a raise; a commission change; a first bonus; a loan; the opt-in | `201` ×5 | `previous_amount` is the salary, the commission, null, null, null; the check refuses a negative value, and a value on a loan, written by the owner role | api |
| TC-PRL-051-13 | A draft takes the day checks only | A file hired 2027-01-10 | A draft with `effectiveFrom` 2027-02-05; a draft below the minimum wage; a draft before the hire | `422`, `201`, `422` | `PRL_CHANGE_DATE_INVALID` (`NOT_FIRST_OR_SIXTEENTH`, `BEFORE_HIRE`); the below-minimum draft is saved and refused at the send (TC-PRL-121-05) | api |
| TC-PRL-051-14 | Drafts and returned changes do not block a run | A file with a draft pay change; a file with a returned one; a file with a pending one, each effective before the period's end | Submit the period's run | `409` | Only the file with the `PENDIENTE` change is named by `PRL_CHANGES_PENDING` (BR-PRL-042 stays: pending means `PENDIENTE` only) | api |
| TC-PRL-051-15 | The migration's backfill of the value a pending change saw | A database migrated to the version before `V20261219046100__prl_request_corrections`, with pending changes of every kind (a salary with a later one it does not see, concepts, a kind with none, a loan), a decided one and another company's | Migrate | Applied | Each pending change of SUELDO and of the concepts keeps the latest value in force before its date in `previous_amount`; the other kinds and the decided change keep none; another company's too; `FORCE ROW LEVEL SECURITY` is back on `payroll_pay_change`, `payroll_salary` and `payroll_pay_concept` and `payroll_pay_change_guard_tg` is enabled | api |
| TC-PRL-051-16 | Productivity for a file without the permission | A file with `productivityAllowed` off | `INCENTIVO_PRODUCTIVIDAD` above 0; an extra bonus; productivity 0 | `422` `PRL_CONCEPT_NOT_ALLOWED`; `201`; `201` | Nothing written for the first | api |

---
