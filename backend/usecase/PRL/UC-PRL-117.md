### UC-PRL-117: Authorise a file change (values in force checked unchanged)

**Goal:** Gerencia authorises a file change another person proposed, and it applies at once.

**Description:** V338 HR-3 stage A (BR-PRL-077; ASTRA338 L38680-38695). A holder of `payroll_change.approve` other than the proposer, an administrator included (BR-APR-002), approves the request's `OPEN` round (the engine's bar). In one transaction, locking in this order: the request, its round, the file, the employee record (`partners.api.Employees.lock`), the settings row. The values in force are read again: a field whose `before` is no longer the value in force is stale (`PRL_REQUEST_STALE`), and the change is refused while a run locks it (`PRL_FILE_CHANGE_RUN_LOCKED`, as UC-PRL-112 E7, today's date). Then the change is written: the file's columns (`LabourFileService.applyPatch`) (the minimum wage of BR-PRL-020 on a work centre or activity); for `IDENTIDAD`, the employee record's name (`givenNames surnames`) and CUI through `Employees.updateIdentity`, and the company's employer IGSS number to `payroll_settings`; for `PAGO`, the bank details through `Employees.setBank` as the proposer (so the employee record names the proposer as who set them) and then `Employees.verifyBank` as the approver, which verifies them unless BR-SUP-023 bars it (the approver is the employee's own linked user, or the employee is `INACTIVO`): then they stay unverified and the answer says so (`bankVerified` false). The request becomes `AUTORIZADA` with the approver, the time and the optional `note` (a comment, up to 300 characters). The run reads the new values at its next computation; nothing is recomputed.

| Field | Value |
|---|---|
| Primary Actor | Finance manager (Gerencia, `payroll_change.approve`) |
| Trigger | "Autorizar" on a pending request |

**Preconditions:** Permission `payroll_change.approve`; the request `PENDIENTE`; its file `ACTIVO`; the version matches; the approver is not the proposer.

**Postconditions (Success):** The request `AUTORIZADA`, its round `APPROVED`; the file (and the employee record or the settings) carrying the new values; an `audit_event` `payroll_file_change.approve`, plus the file's `payroll_employee.update` and the employee record's `employee.update` (and `employee.verify_bank`).

**Entities:** `payroll_file_change`, `payroll_employee`, `payroll_settings`; the employee record through `partners.api.Employees` (new methods `updateIdentity(id, name, cui, actor)`, `setBank(id, details, actor)`, `verifyBank(id, actor)`; HR-1 adds `register`).

**Rules:** BR-PRL-077, BR-PRL-019, BR-PRL-020, BR-PRL-070, BR-SUP-023, BR-APR-001, BR-APR-002

**Prototype:** V338's "Autorizar" of a request, which checks the values again and applies them (ASTRA338 L38680-38709).

**Implementation Status:** Backend implemented 2026-12-19 (V338 HR-3 stage A; web built 2026-12-19 (V338 HR-3 stage C)). `FileChangeController.approve`, `FileChangeService.approve`; `Employees.updateIdentity`, `setBank`, `verifyBank` (`JdbcEmployees`, `EmployeeService`); `FileChangeApiTest` TC-PRL-117-01 to -08. Web: "Aprobar" with an optional comment (`CommentDialog`); `payroll.files.spec.ts` TC-PRL-117-01.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | `POST /api/v1/payroll/file-changes/{id}/approve` with `If-Match` and an optional `{ "note": … }` |
| 2 | System | Locks the request; checks `PENDIENTE` and the version |
| 3 | System | Approves the round (the proposer is barred, an administrator included) |
| 4 | System | Locks the file; checks it `ACTIVO`; reads the values in force: stale or run locked are refused |
| 5 | System | Writes the file; for `IDENTIDAD` the employee record and the settings; for `PAGO` the bank details and their verification |
| 6 | System | Sets `AUTORIZADA`; writes the audit event; `200` with the request |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403`, `params.permission` `payroll_change.approve` |

**E2: Invalid note, or the employee record refuses the identity** (at Steps 1, 5) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A `note` over 300 characters or with a control character (`TOO_LONG`, `INVALID_FORMAT`); a CUI another employee has (`NOT_UNIQUE` on `after.cui`); the file's own validations of UC-PRL-003 failing on values that were valid when proposed (`400`); the transaction is undone and the request stays `PENDIENTE` |

**E3: Not pending** (at Step 2) `PRL_FILE_CHANGE_STATUS_INVALID` (BR-PRL-078)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` |

**E4: The proposer** (at Step 3) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422`, `params.step` `APPROVE`, `params.role` `SUBMITTER`; an administrator included |

**E5: Version conflict, not found** (at Steps 1, 2) `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428` with no `If-Match`; `404` for a request that is not the company's, another tenant's included |

**E6: File ended** (at Step 4) `PRL_EMPLOYEE_NOT_ACTIVE` (BR-PRL-019)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`, `params.status` `BAJA`; the request stays `PENDIENTE` (Gerencia may close it, UC-PRL-119) |

**E7: The values moved** (at Step 4) `PRL_REQUEST_STALE` (BR-PRL-077)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A field's value in force is not the request's `before`: `409`, `params.fields`; nothing applied, the round stays `OPEN`; Gerencia returns it (UC-PRL-118) |

**E8: A run is past `BORRADOR`** (at Step 4) `PRL_FILE_CHANGE_RUN_LOCKED` (BR-PRL-077)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-112 E7: `409`, `params.run` |

**E9: Below the minimum** (at Step 5) `PRL_SALARY_BELOW_MINIMUM`, `PRL_LEGAL_PARAMETER_MISSING` (BR-PRL-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-PRL-112 E8: `422` |

#### Alternative Flows

**A1: The bank details stay unverified** (at Step 5): the approver does not hold `employee.verify`, or the approved change carried no account number (the approver did not see the whole new number), or the approver is the employee's own linked user, or the employee record is `INACTIVO`: the details are written and `bankVerified` stays false until UC-SUP-014 (BR-SUP-023).

**A2: The employer's IGSS number** (at Step 5): an `IDENTIDAD` request carrying `employerIgssNumber` writes `payroll_settings.employer_igss_number` (version + 1) and the settings' audit event.

#### API Endpoint

`POST /api/v1/payroll/file-changes/{id}/approve`: synchronous. **`If-Match` required.** The body is optional.

```json
{ "note": "Acta de traslado revisada" }
```

The answer is UC-PRL-112's with `status` `AUTORIZADA`, `decidedBy`, `decidedAt` and `decisionNote`; for `PAGO` it carries `bankVerified`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `APR_SEGREGATION_OF_DUTIES` (422), `PRL_FILE_CHANGE_STATUS_INVALID` (409), `PRL_EMPLOYEE_NOT_ACTIVE` (409), `PRL_REQUEST_STALE` (409), `PRL_FILE_CHANGE_RUN_LOCKED` (409), `PRL_SALARY_BELOW_MINIMUM` (422), `PRL_LEGAL_PARAMETER_MISSING` (422).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PRL-117-01 | `IDENTIDAD` applies at once | A `PENDIENTE` request changing the names, the CUI, the phone, the IGSS affiliation and the employer's number | Another holder of `payroll_change.approve` authorises it | `200` | `AUTORIZADA`, round `APPROVED` with the approver's `APPROVE` step; the file's names, phone and affiliation, the employee record's name (`givenNames surnames`) and CUI, the settings' number changed; `audit_event` `payroll_file_change.approve`; the version of the file + 1 | api |
| TC-PRL-117-02 | `CONTRATO` and the minimum wage | A request changing `position` and `overtimeAllowed`; one changing the work centre, authorised after the year turned so that no minimum is loaded for the day | Authorise each | `200`; `422` | The file's columns changed; `PRL_LEGAL_PARAMETER_MISSING` with `params.key` (the minimum is looked up again at the authorisation; a salary below it is `PRL_SALARY_BELOW_MINIMUM`, as TC-PRL-112-08), the request still `PENDIENTE` and the file unchanged | api |
| TC-PRL-117-03 | `PAGO`: set by the proposer, verified by an approver who holds `employee.verify` | A request with a method and the three bank fields; the employee not linked to the approver | Authorise it | `200` | The file's method and the employee record's bank details changed; `bankDetailsSetBy` the proposer, `bankVerified` true, `bankVerifiedBy` the approver; `audit_event` `employee.verify_bank` | api |
| TC-PRL-117-04 | The bank details stay unverified | A `PAGO` request; the approver is the employee's linked user | Authorise it | `200` | Details written, `bankVerified` false; the request `AUTORIZADA` | api |
| TC-PRL-117-05 | `ORGANIZACION` and `LIBRO` | One request of each | Authorise each | `200` | The file's department and branch, and nationality and gender, changed | api |
| TC-PRL-117-06 | The proposer never authorises | A request proposed by a user who also holds `payroll_change.approve`; one by an administrator | The proposer; the administrator, each on their own request | `422`, `422` | `APR_SEGREGATION_OF_DUTIES` with `params.role` `SUBMITTER`; the request `PENDIENTE`, the round `OPEN`; the database refuses `AUTORIZADA` with the proposer as decider written by the owner role | api |
| TC-PRL-117-07 | The values moved, a run locks it | A request whose `phone` was changed after it (as the owner role); a `LIBRO` request while a run is `EN_REVISION`; an identity request with a CUI another employee has | Authorise each | `409`, `409`, `400` | `PRL_REQUEST_STALE` with `params.fields`; `PRL_FILE_CHANGE_RUN_LOCKED` with `params.run`; `NOT_UNIQUE` on `after.cui`; each request still `PENDIENTE` with its round `OPEN`, nothing applied | api |
| TC-PRL-117-08 | The refusals | An `AUTORIZADA` request; a request of a `BAJA` file; a request of company B; a user with `payroll.read` only; a stale version; no `If-Match` | Authorise each | `409`, `409`, `404`, `403`, `412`, `428` | `PRL_FILE_CHANGE_STATUS_INVALID` with `params.status`; `PRL_EMPLOYEE_NOT_ACTIVE`; `RESOURCE_NOT_FOUND`; `params.permission` `payroll_change.approve`; `VERSION_CONFLICT`; `VERSION_REQUIRED` | api |
| TC-PRL-117-09 | Verified only when the change carried the account number, and only by a holder of `employee.verify` | `PAGO` requests: one setting the three details, one changing the account number, one changing the bank name alone | Authorise the first as an approver without `employee.verify`; the second and third as one with it | `200` | The first leaves `bankVerified` false; the second verifies it; the third (no account number in the change) leaves it false | api |
| TC-PRL-117-10 | The method, the flags, the names and the extra fields apply, clear and change nothing twice (moved from TC-PRL-006-06, -08, -09) | An active file | Authorise `PAGO` `paymentMethod` `CHEQUE`, then propose it again; `IDENTIDAD` `address` and `birthDate`, then `address` `null`; `CONTRATO` the permissions and the ISR method; the names, then both `null`; `licenceNumber`, then `licenceStatus` `NO` with the number `null` | `200` each; `422` for the repeat | The file shows each value and the cleared ones are absent; the version up once for the method, one `payroll_employee.update` event with before and after; `PRL_FILE_CHANGE_NO_CHANGE` | api |
