### UC-PRL-112: Propose a file change in one scope, with its reason (or save its draft)

**Goal:** Human resources ask to change an employee's labour file in one of five scopes; another person authorises it before it applies.

**Description:** V338 HR-3 stage A (V338:Q6, reversing N-37; labour items provisional, V338:Q7; ASTRA338 L38599-38709). Replaces the direct change of UC-PRL-006, which is retired (its endpoint removed 2026-12-19; its id never reused). The body names the `scope` and, for the fields it changes, the values the proposer saw (`before`) and the values asked (`after`), with the `support` (3 to 160 characters: why; optional for `LIBRO`). The scopes and their fields (BR-PRL-077):

| Scope | Fields (the JSON names of the file, UC-PRL-005) | Written on authorisation (UC-PRL-117) |
|---|---|---|
| `IDENTIDAD` | `givenNames`, `surnames`, `cui`, `birthDate`, `address`, `phone`, `igssNumber`, `licenceStatus`, `licenceNumber`, `employerIgssNumber` | the file; the employee record's name (`givenNames surnames`) and CUI; the company's settings' employer number |
| `CONTRATO` | `position`, `overtimeAllowed`, `productivityAllowed`, `isrMethod`, `scheme`, `frequency`, `hireDate`, `workCentre`, `activity`, `restWeekday` | the file |
| `PAGO` | `paymentMethod`, `bankName`, `bankAccountType`, `bankAccountNumber` | the file's method; the employee record's bank details |
| `ORGANIZACION` | `department`, `section`, `branchId`, `businessLineId`, `costCentreId`, `projectId` | the file |
| `LIBRO` | `nationality`, `gender` | the file |

`before` and `after` carry the same fields; a field whose value is not changing is dropped from both. A field is validated as UC-PRL-003 validates it (a text's length, an enumeration, a date, a dimension that is an active value of the company, the cross-field shapes of BR-PRL-019 and BR-PRL-070); `null` clears an optional field and is refused on a required one. The three bank fields come together or not at all once merged with the employee's details (BR-SUP-023). `cui` is 13 digits (spaces and hyphens removed); `employerIgssNumber` is 1 to 20 digits. The request is `PENDIENTE` with its own `PAYROLL_FILE_CHANGE` round of one step, or `BORRADOR` with no round when `draft` is `true` (BR-PRL-078): a draft needs no `support`, takes no run lock and has no effect. The number `FI-YYYY-NNNNNN` (the year of the business date) is taken when the request is first saved, a draft included.

| Field | Value |
|---|---|
| Primary Actor | Human resources (`payroll.employee`) |
| Trigger | "Editar" on the file's page, one tab per scope |

**Preconditions:** Permission `payroll.employee`; an `ACTIVO` file with no open request in the scope (`BORRADOR`, `PENDIENTE` or `DEVUELTA`).

**Postconditions (Success):** A `payroll_file_change` `PENDIENTE` with its `OPEN` round, or `BORRADOR`; the file, the employee record and the settings unchanged; an `audit_event` `payroll_file_change.propose` (or `.draft`) with the scope and the fields (a bank account number masked, the CUI whole as the employee record shows it to a reader).

**Entities:** `payroll_file_change` (new, `V20261219046000__prl_file_changes`): `number`, `payroll_employee_id`, `scope`, `before`, `after` (jsonb, the changed fields only), `support`, `status` (`BORRADOR`, `PENDIENTE`, `DEVUELTA`, `AUTORIZADA`, `NO_AUTORIZADA`, `DESCARTADA`), `round_id`, `revision`, `decision_note`, `proposed_by`, `decided_by`, `decided_at`; one open request per employee and scope; one `PENDIENTE` change of the employer's IGSS number per company; a guard ties each status to its round.

**Rules:** BR-PRL-077, BR-PRL-078, BR-PRL-070, BR-PRL-019, BR-PRL-020, BR-APR-001

**Prototype:** V338's "Editar" with five tabs and one open request per employee and scope (ASTRA338 L38599-38709); the draft ("Guardar borrador") and the stale refusal of the seen values (L38635, L38641, L38651); the number `FI-0001` (L38665) is ours `FI-YYYY-NNNNNN` (BR-NUM-002, Open conflict #50).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-3 stage A; web built 2026-12-19 (V338 HR-3 stage C)). `FileChangeController.propose`, `FileChangeService.propose`; `FileChangeApiTest` TC-PRL-112-01 to -10. The approval plan `PayrollFileChangeApprovalPlans` (`PAYROLL_FILE_CHANGE`, ADR-0017 amendment 24) and the series `FI` with it. Web: "Editar" on the file's page opens `FileChangeDialog` (five scopes, before and after, support, "Guardar borrador" and "Enviar"); `web/e2e/payroll.files.spec.ts` TC-PRL-112-01, `web/e2e/payroll.changes.spec.ts` TC-PRL-112-03.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/employees/{id}/file-changes` with `Idempotency-Key` and the body |
| 2 | System | Locks the file; checks it `ACTIVO` and that the scope has no open request |
| 3 | System | Validates the body: the scope's fields, their values, `support` (BR-PRL-077, BR-PRL-070, BR-PRL-019) |
| 4 | System | Reads the values in force: a field whose seen value differs is stale; none changing is refused |
| 5 | System | Not a draft: checks the run lock (BR-PRL-077) and, for a work centre or activity, the minimum wage (BR-PRL-020) |
| 6 | System | Takes the number `FI`; a draft is inserted `BORRADOR`; otherwise opens the round (`SUBMIT`) and inserts the request `PENDIENTE`; writes the audit event |
| 7 | System | `201` with the request |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll.employee` |

**E2: Invalid body** (at Step 3) `VALIDATION_FAILED` (BR-PRL-077, BR-PRL-070, BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `scope` missing or unknown (`REQUIRED`, `NOT_ALLOWED_VALUE`); `before` or `after` missing, empty or not carrying the same fields (`REQUIRED`); a field the scope does not take (`UNKNOWN_FIELD` on `after.<field>`); a value invalid as UC-PRL-003 refuses it (`INVALID_FORMAT`, `TOO_LONG`, `NOT_ALLOWED_VALUE`, `OUT_OF_RANGE`, `REFERENCE_NOT_FOUND`, `REFERENCE_INACTIVE`, `REQUIRED` on a required field set to `null`); the bank details incomplete once merged; a `support` missing outside `LIBRO` and outside a draft (`REQUIRED`) or outside 3 to 160 characters (`TOO_SHORT`, `TOO_LONG`). `400` with every `fieldErrors` entry |

**E3: File ended** (at Step 2) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` `BAJA` |

**E4: A request is open** (at Step 2) `PRL_FILE_CHANGE_OPEN` (BR-PRL-077, BR-PRL-078)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The employee has a `BORRADOR`, `PENDIENTE` or `DEVUELTA` request in the scope, or, for `employerIgssNumber`, another `PENDIENTE` change of the company's number exists: `409`, `params.change` (its id) |

**E5: The seen values are not in force** (at Step 4) `PRL_REQUEST_STALE` (BR-PRL-077)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A value of `before` is not the one in force now: `409`, `params.fields` (their names); nothing is saved | The account number in force may be sent in its masked form (`****` and its last four characters), which matches when the last four do (BR-SUP-023; TC-PRL-112-11).

**E6: Nothing changes** (at Step 4) `PRL_FILE_CHANGE_NO_CHANGE` (BR-PRL-077)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Every field of `after` equals its value in force: `422` |

**E7: A run is past `BORRADOR`** (at Step 5) `PRL_FILE_CHANGE_RUN_LOCKED` (BR-PRL-077)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `CONTRATO` change of `overtimeAllowed`, `productivityAllowed` or `isrMethod`, or any `ORGANIZACION` or `LIBRO` change, while a live ordinary or advance run of the file's frequency whose period contains today is `EN_REVISION` or later: `409`, `params.run` (its id) |

**E8: Below the minimum** (at Step 5) `PRL_SALARY_BELOW_MINIMUM`, `PRL_LEGAL_PARAMETER_MISSING` (BR-PRL-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A new work centre or activity whose minimum wage on the day is above the salary in force: `422`, `params.minimum`, `params.key`; no minimum row for the day: `422`, `params.key`, `params.date` |

**E9: Not found, idempotency** (at Steps 1, 2) `RESOURCE_NOT_FOUND`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404` (not a file of the company, another tenant's included); `422`; `409`, as `API_CONVENTIONS.md`, section 8 |

#### Alternative Flows

**A1: The same request again** (at Step 1): the stored answer, `201`'s body, and no second request.

**A2: A draft** (at Step 3): `draft: true` validates the body as above but needs no `support`, takes no run lock and opens no round; the draft counts as the scope's open request (E4). It is completed by UC-PRL-113 or discarded by UC-PRL-114.

**A3: A field already as asked** (at Step 4): a field whose `after` equals its value in force is dropped; the request keeps the others (E6 only when none is left).

#### API Endpoint

`POST /api/v1/payroll/employees/{id}/file-changes`: synchronous. **`Idempotency-Key` required.** No `If-Match`: the request is a new row and the file's version does not move.

```json
{ "scope": "ORGANIZACION", "before": { "department": "Operaciones" }, "after": { "department": "Seguridad electrónica" },
  "support": "Traslado autorizado por la gerencia", "draft": false }
```

```json
{ "id": "0193…", "number": "FI-2026-000001", "employeeId": "0193…", "employeeCode": "EM-D01", "scope": "ORGANIZACION",
  "before": { "department": "Operaciones" }, "after": { "department": "Seguridad electrónica" },
  "support": "Traslado autorizado por la gerencia", "status": "PENDIENTE", "roundId": "0193…", "revision": 1,
  "decisionNote": null, "proposedBy": "0193…", "proposedAt": "2026-12-19T15:00:00Z", "decidedBy": null, "decidedAt": null, "version": 1 }
```

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_FILE_CHANGE_OPEN` (409), `PRL_REQUEST_STALE` (409), `PRL_FILE_CHANGE_NO_CHANGE` (422), `PRL_FILE_CHANGE_RUN_LOCKED` (409), `PRL_SALARY_BELOW_MINIMUM` (422), `PRL_LEGAL_PARAMETER_MISSING` (422), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-112-01 | A request in each scope | An active file | Propose `IDENTIDAD`, `CONTRATO`, `PAGO`, `ORGANIZACION` and `LIBRO` (the last without `support`) | `201` five times | `PENDIENTE`, `revision` 1, `number` `FI-YYYY-NNNNNN` in order, `roundId` an `OPEN` `PAYROLL_FILE_CHANGE` round of one step with its `SUBMIT` step by the proposer; the file, the employee record and the settings unchanged; `audit_event` `payroll_file_change.propose` | api |
| TC-PRL-112-02 | The body's shape | none | A scope unknown; a field of another scope; `before` and `after` with different fields; a `support` of 2 characters, and none outside `LIBRO`; a `phone` of 31 characters; a required field set to `null`; a dimension that is not the company's; the licence status `NO` with a number; a bank account number alone on a file with no bank details | `400` each | `fieldErrors`: `NOT_ALLOWED_VALUE`, `UNKNOWN_FIELD`, `REQUIRED`, `TOO_SHORT`, `REQUIRED`, `TOO_LONG`, `REQUIRED`, `REFERENCE_NOT_FOUND`, `NOT_ALLOWED_VALUE`, `REQUIRED`; nothing saved | api |
| TC-PRL-112-03 | The seen values are stale | A file whose `phone` another request has since changed | `before` with the old phone | `409` | `PRL_REQUEST_STALE`, `params.fields` `["phone"]`; no request, no number taken | api |
| TC-PRL-112-04 | Nothing changes | A file with a `phone` | `after` the same phone; `after` with one field as it is and one changed | `422`; `201` | `PRL_FILE_CHANGE_NO_CHANGE`; the second request carries the changed field only (A3) | api |
| TC-PRL-112-05 | One open request per employee and scope | A file with a `PENDIENTE` request in `PAGO` | Propose `PAGO` again; a draft of `PAGO`; `LIBRO`; after the first is returned, `PAGO` again; after it is closed, `PAGO` again | `409`, `409`, `201`, `409`, `201` | `PRL_FILE_CHANGE_OPEN` with `params.change`; a `DEVUELTA` and a `BORRADOR` count as open; the database refuses a second open row written by the owner role | api |
| TC-PRL-112-06 | A draft | An active file | `draft: true` with no `support`; the same with an invalid value | `201`; `400` | `BORRADOR`, `roundId` null, `revision` 1, a number taken; no `approval_round`; the file unchanged; `audit_event` `payroll_file_change.draft` | api |
| TC-PRL-112-07 | A run is past `BORRADOR` | A `QUINCENAL` file; its period's ordinary run `EN_REVISION` today | `ORGANIZACION`; `LIBRO`; `CONTRATO` with `overtimeAllowed`; `CONTRATO` with `position`; `IDENTIDAD`; a draft of `ORGANIZACION` | `409`, `409`, `409`, `201`, `201`, `201` | `PRL_FILE_CHANGE_RUN_LOCKED` with `params.run` the run's id; a run of another frequency or a `BORRADOR` run does not lock | api |
| TC-PRL-112-08 | The minimum wage | A file at the minimum of `CE1`, `NO_AGRICOLA`; a minimum for `CE2` above its salary; a date with no minimum row | `CONTRATO` to `CE2`; to `AGRICOLA` with no row | `422`, `422` | `PRL_SALARY_BELOW_MINIMUM` with `params.minimum`, `params.key`; `PRL_LEGAL_PARAMETER_MISSING` | api |
| TC-PRL-112-09 | Ended file, no permission, another tenant, replay | A `BAJA` file; a user with `payroll.read` only; a file of company B; the same key twice, then with another body | Propose each | `409`, `403`, `404`; the replay `201` with the same request; `422` | `PRL_EMPLOYEE_NOT_ACTIVE`; `params.permission` `payroll.employee`; one request for the key | api |
| TC-PRL-112-10 | The employer's IGSS number | A `PENDIENTE` `IDENTIDAD` change of `employerIgssNumber` on one file | The same field proposed on another file; a draft of it; `igssNumber` on a third file | `409`, `201`, `201` | `PRL_FILE_CHANGE_OPEN` with `params.change`; the database refuses a second `PENDIENTE` change of the number written by the owner role | api |
| TC-PRL-112-11 | A masked account number as `before` | A file whose bank account number is in force; a proposer without `employee.update` or `employee.verify` | Propose a `PAGO` change with `before.bankAccountNumber` as `****` and the last four characters; then with other last four characters | `201`; `409` `PRL_REQUEST_STALE` | The masked form of the number in force is accepted as the stale check's `before` (BR-SUP-023: the proposer cannot read it whole); any other value is stale | api |
| TC-PRL-112-12 | The shapes the direct change refused are refused on the request (moved from TC-PRL-006-06, -08, -09) | An active file | `paymentMethod` `null` and `OTRO`; `overtimeAllowed` and `isrMethod` `null`; `givenNames` alone; a 31-character `licenceNumber`; `licenceStatus` `NO` against a held number; a number on a file whose status is `NO`; a `hireDate` on or before the `birthDate` | `400` each | `after.<field>` with `REQUIRED`, `NOT_ALLOWED_VALUE`, `REQUIRED` on `after.surnames`, `TOO_LONG`, `NOT_ALLOWED_VALUE` on `licenceStatus`, `NOT_ALLOWED_VALUE` on `licenceNumber`, `OUT_OF_RANGE` on `hireDate`; no request saved | api |
| TC-PRL-112-13 | The frequency `MENSUAL_ANTICIPO` and the scheme `TURNOS` (moved from TC-PRL-006-07) | A `SALARIO_FIJO` file; a `TURNOS` file | `CONTRATO` `frequency` `MENSUAL_ANTICIPO` on the first, authorised; the same on the guard; `scheme` `TURNOS` on the first | `200`; `400`; `400` | The file's frequency and a version up once, one `payroll_employee.update` event with `MENSUAL_ANTICIPO`; `NOT_ALLOWED_VALUE` on `after.frequency`; on `after.scheme` | api |
| TC-PRL-112-14 | A guard's post keeps the file (moved from TC-PRL-006-05, `PostAssignmentApiTest`) | A `TURNOS` file paid from April with an open post from 2026-03-01 | `CONTRATO` `hireDate` 2026-03-15; `scheme` `SALARIO_FIJO` with `restWeekday` 7; then the same as direct SQL, a `BAJA` with the post open, and an overlapping assignment | `400` twice; the database refuses each | `after.hireDate` `OUT_OF_RANGE`, `after.scheme` `NOT_ALLOWED_VALUE` (BR-PRL-022); `23514` from the guards | api |
