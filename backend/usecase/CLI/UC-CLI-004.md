### UC-CLI-004: Change a customer

**Goal:** The sales assistant corrects or updates a customer; a sensitive change goes through approval again.

**Description:** Changes any field of the body of UC-CLI-003. Which changes start a new round (BR-CLI-004): a change of `nit`, `creditEnabled`, `creditLimit`, `creditDays`, `vatExempt`, `exemptionDocument`, `exemptionValidUntil`, `vatWithholdingAgent` (since the security review of slice 14f, 2026-12-11), `segment`, `employeeCode` and `idKind` (T-AR, in place of slice 12d's `associate`), `receivablesAccountId`, `salesAccountId`, `vatDebitAccountId`, `defaultBranchId`, `costCenterId`, `businessLineId` or `projectId`, or `fiscalVerified` switched on (from `false` to `true`; switching it off is saved in place), from any status but INACTIVO and BLOQUEADO (where it is refused until the customer is reactivated, E6), and any change of a RECHAZADO customer. A new round sends the customer to PENDIENTE_VALIDACION (an ACTIVO one stops being usable by sales until it is approved again) with the editor as submitter; an open round is closed as `SUPERSEDED`. Any other change is saved in place; during an open round it is recorded as the editor's `EDIT` step, so the editor cannot validate or approve that round (BR-APR-002). A change of the NIT or of the legal name clears `fiscalVerified` unless the same change sets it (BR-CLI-011; the legal name since 2026-11-24); setting it again in that change is switching it back on, so it starts a round even when only the legal name changed (a legal name change alone is saved in place, the mark cleared). The dialog switches "Perfil fiscal verificado" off when the NIT or the legal name changes and says why; a person who checked the RTU again switches it back on, and the warning that the change restarts approval shows. The consumer final takes only `tradeName`, `contactName`, `phone`, `email` and `address`, in place (E7, BR-CLI-007). The dialog says before saving when the change will restart approval.

| Field | Value |
|---|---|
| Primary Actor | Sales assistant |
| Trigger | "Editar" on the customer's page, changes, "Guardar" |

**Preconditions:** Permissions `customer.read` and `customer.update`.

**Postconditions (Success):** The customer changed, `version` one higher; when a round starts, status PENDIENTE_VALIDACION and a new `OPEN` round with the editor's `SUBMIT`; an `audit_event` `customer.update` with the code and the changed fields before and after, and `restartsApproval` true or false.

**Rules:** BR-CLI-001, BR-CLI-002, BR-CLI-003, BR-CLI-004, BR-CLI-007, BR-CLI-011, BR-CLI-012, BR-CLI-013, BR-CLI-017, BR-SAL-007, BR-APR-002, BR-APR-005

**Prototype:** `bba29ClientForm` L6989, `bba29SaveClient` L6993, `sensitive29` L6975. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar" opens the dialog with the five sections; changes fields; a sensitive change (the fiscal mark switched on among them) shows "Este cambio envía el cliente a revisión de nuevo"; clicks "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/customers/{id}` with the changed fields and `If-Match: "<version>"` |
| 3 | System | Validates as UC-CLI-003 step 3, on the stored customer with the change applied |
| 4 | System | In one transaction: locks the customer where the id and the version match; clears the mark of BR-CLI-011; decides whether a round starts (a mark set again as the NIT or legal name changes counts as switching it on); updates the customer (status PENDIENTE_VALIDACION when a round starts); calls `Approvals.submit` or, during an open round, `Approvals.recordEdit`; inserts the `audit_event` |
| 5 | System | Answers `200` with the customer and the new `ETag` |
| 6 | Web | Shows "Se guardó el cliente." or "Se guardó el cliente y quedó pendiente de revisión." and refreshes the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.update` |
| 2 | Web | A user without it sees no "Editar" |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row matches the id and the version. Answers `412` with `params.current` |
| 2 | Web | Says someone else changed the customer, reloads it and keeps the dialog's values to apply again |

**E3: Invalid body, NIT used, unusable reference** (at Step 3) [api] `VALIDATION_FAILED` (BR-CLI-002, BR-CLI-003, BR-CLI-012, BR-SAL-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-003 E2 to E4, on the customer as it will be stored; `code`, `status`, `finalConsumer` and `associate` give `UNKNOWN_FIELD`; `legalName`, `nit` and `segment` cannot be `null` (`REQUIRED`); the other texts and references accept `null` (a `SOCIO`'s `employeeCode` not: `REQUIRED`). The code is asked only when the body sends `segment` or `employeeCode`: an associate the migration made `SOCIO` without a code (`V20261209001500__cli_customer_segment`) still saves its other fields, and gets its code from the roster batch (T-AR stage 3) or a change that sends it. T-AR: a customer that is `ANTERIOR` may be sent `ANTERIOR` again (no change); leaving it is a sensitive change, and going back to it is `NOT_ALLOWED_VALUE` on `segment`; an `ANTERIOR` customer keeps the credit it had until it is classified, may change its limit and days, but cannot switch credit on (`NOT_ALLOWED_VALUE` on `creditEnabled` with `params.segment` `ANTERIOR`; the user's decision 6, 2026-12-08); a change to `EMPLEADO` or `PUBLICO` of a customer on credit needs `creditEnabled` false in the same body |

**E4: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E5: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E6: A sensitive change of a stopped customer** (at Step 4) `CLI_STATUS_INVALID` (BR-CLI-004, BR-CLI-008)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is INACTIVO or BLOQUEADO and the change touches a field of BR-CLI-004. Answers `409` with `params.status`; nothing changes. A stopped customer comes back only through UC-CLI-009, with `customer.block` (as UC-SUP-004 E6). Other changes are saved in place |
| 2 | Web | The dialog says the customer must be reactivated first |

**E7: A fixed field of the consumer final** (at Step 4) `CLI_FINAL_CONSUMER_FIXED` (BR-CLI-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is the consumer final and the change touches any field but `tradeName`, `contactName`, `phone`, `email` and `address`. Answers `409` with `params.fields` (the body's fields refused); nothing changes |
| 2 | Web | The dialog of the consumer final offers only those five fields |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values. Answers `200` with the customer as it is: same `version`, no round, no `EDIT` step, no `audit_event`. The `If-Match` check still applies |

**A2: Resubmit a rejected customer** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a RECHAZADO customer, "Corregir y reenviar" opens the dialog with the rejection's reason above the sections |
| 2 | System | Any change starts round n + 1 (BR-CLI-004) |

**A3: Switching credit or the exemption off** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `{ "creditEnabled": false }` sets `creditLimit` and `creditDays` to 0; `{ "vatExempt": false }` clears `exemptionDocument` and `exemptionValidUntil` (BR-CLI-003, BR-SAL-007); both are sensitive changes |

#### API Endpoint

`PATCH /api/v1/customers/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "3"`

```json
{ "creditLimit": 7500000 }
```

**Sample Response** `200`, `ETag: "4"`: the customer with `status` `PENDIENTE_VALIDACION`, `round` `{ "number": 2, "status": "OPEN", "submittedBy": "<the caller>", "validatedBy": null }`.

**Error codes:** `CLI_STATUS_INVALID` (409), `CLI_FINAL_CONSUMER_FIXED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-004-01 | Sensitive change on screen | An active customer of the second demo company | Change its credit limit; the dialog warns; "Guardar" | "Pendiente de revisión"; the history shows round 2 opened by the assistant | | e2e |
| TC-CLI-004-02 | A change in place | An active customer, round 1 approved | `{ "phone": "2222-0000", "customerType": "FUNDACION" }` | `200`, `version` +1, still ACTIVO | Round 1 unchanged, no new step; `audit_event` `customer.update` with `restartsApproval` false | api |
| TC-CLI-004-03 | Each sensitive field restarts | An active customer per field; the three roles named | Each of the seventeen fields of BR-CLI-004 changed alone (since T-AR the segment with its code, the code, and the id kind with a person's CUI, in place of slice 12d's `associate`) (a receivables account beside its role's, the sales and IVA debit roles' own accounts, an active dimension value) | `200`, PENDIENTE_VALIDACION, round 2 `OPEN`, round 1 still `APPROVED`, each | `restartsApproval` true; `round.submittedBy` the editor | api |
| TC-CLI-004-04 | The fiscal mark: on restarts, off does not, the NIT clears it | Active customers with `fiscalVerified` true and false; an inactive one with it false | Off (in place); on; `nit` changed; `nit` with `"fiscalVerified": true`; on, on the inactive one | `200` still ACTIVO; `200` PENDIENTE_VALIDACION; `fiscalVerified` false and PENDIENTE_VALIDACION; `fiscalVerified` true and PENDIENTE_VALIDACION; `409 CLI_STATUS_INVALID` | BR-CLI-004, BR-CLI-011 | api |
| TC-CLI-004-05 | Edit during a round binds the editor | A customer under review, submitted by A | B changes `phone`; then B validates (UC-CLI-005) | `200` in place, round unchanged; then `422 APR_SEGREGATION_OF_DUTIES` with `params.role` `EDITOR` | The round holds SUBMIT by A and EDIT by B | api |
| TC-CLI-004-06 | Sensitive change during a round | A customer awaiting approval (round 1 validated) | Change `creditDays` | `200`, PENDIENTE_VALIDACION, round 1 `SUPERSEDED`, round 2 `OPEN` | | api |
| TC-CLI-004-07 | Rejected customer resubmitted | A rejected customer | `{ "address": "Corregida" }` | `200`, PENDIENTE_VALIDACION, round 2 `OPEN` | `restartsApproval` true | api |
| TC-CLI-004-08 | Stale and missing `If-Match` | A customer at version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED` | Customer unchanged; no audit event | api |
| TC-CLI-004-09 | Nothing changes | A customer at version 1 | `{}`; the stored phone again | `200`, `version` 1 | No audit event, no step | api |
| TC-CLI-004-10 | Not found, code, status and the flag refused | A customer of tenant A | `PATCH` as a user of B; `{ "code": "CLI-2026-000009" }`; `{ "status": "ACTIVO" }`; `{ "finalConsumer": true }` | `404`; `400` with `UNKNOWN_FIELD` three times | A's customer unchanged | api |
| TC-CLI-004-11 | A stopped customer keeps its stop | An inactive and a blocked customer | Change `creditLimit`; change `phone` | `409 CLI_STATUS_INVALID` with `params.status`; then `200`, still stopped | Only UC-CLI-009 lifts a stop | api |
| TC-CLI-004-12 | The merged record is checked | An active cash customer (limit 0, days 0); an exempt customer | `{ "creditEnabled": true }`; `{ "creditEnabled": true, "creditLimit": 100000, "creditDays": 15 }`; on the exempt one `{ "exemptionDocument": null }`; `{ "vatExempt": false }` | `400 OUT_OF_RANGE` on `creditLimit` and `creditDays`; `200` PENDIENTE_VALIDACION; `400 REQUIRED` on `exemptionDocument`; `200` with both exemption fields `null` | BR-CLI-003, BR-SAL-007 on PATCH | api |
| TC-CLI-004-14 | The legal name clears the fiscal mark in place | Active customers with `fiscalVerified` true; an inactive one | `legalName` changed; `legalName` with `"fiscalVerified": true`; `tradeName` changed; `legalName` on the inactive one | `200` still ACTIVO, round 1, `fiscalVerified` false, `restartsApproval` false; `200` PENDIENTE_VALIDACION, round 2, `fiscalVerified` true; `200`, `fiscalVerified` true; `200` still INACTIVO, `fiscalVerified` false | BR-CLI-011 as revised 2026-11-24 | api |
| TC-CLI-004-13 | The consumer final | The company's consumer final | `{ "phone": "2300-0000" }`; `{ "nit": "1234567" }`; `{ "creditEnabled": true, "creditLimit": 100, "creditDays": 1 }`; `{ "salesAccountId": "…", "legalName": "X" }`; `{ "segment": "SOCIO", "employeeCode": "E-9" }` (T-AR); `{ "vatWithholdingAgent": true }` (slice 14f) | `200` still ACTIVO with no round; `409 CLI_FINAL_CONSUMER_FIXED` with `params.fields` `["nit"]`, then the three credit fields, then both, then `segment` and `employeeCode`, then `vatWithholdingAgent` | Nothing changed by the refusals | api |
| TC-CLI-004-16 | The withholding agent mark is sensitive (BR-CLI-017, BR-CLI-004; slice 14f) | An active customer | `{ "vatWithholdingAgent": true }`; `{ "vatWithholdingAgent": "si" }` | `200` `PENDIENTE_VALIDACION`, round 2 open (`APPROVED`, `OPEN`), `vatWithholdingAgent` true; `400 VALIDATION_FAILED` | The audit event's `after` names the mark with `restartsApproval` true; the column true | api |
| TC-CLI-004-17 | The withholding agent mark on screen (BR-CLI-017, BR-CLI-004; slice 14f stage 4) | In the second demo company, a customer the spec requests, validates and approves | On its page, "Editar", switch "Agente de retención de IVA" on, "Guardar"; validated and approved again through the API | "Fiscal" reads "No"; the dialog's restart warning once the switch is on; "Pendiente de revisión" with "Sí" and round 2; "Activo" with "Sí" after the approval | The customer stays (never deleted) | e2e |
| TC-CLI-004-15 | A change of segment, code or id kind (T-AR) | An `ANTERIOR` customer on credit and two on cash; a `SOCIO`; an active `PERSONA` on a NIT of 8 digits | `ANTERIOR` again; `INSTITUCIONAL`; back to `ANTERIOR`; credit on for a cash `ANTERIOR` (refused), with `INSTITUCIONAL` (`200`); a new limit on the credit one (`200`, still `ANTERIOR`); a trade name on a `SOCIO` with no code, as the migration leaves one (`200`), then `SOCIO` sent again (`employeeCode` `REQUIRED`); `PUBLICO` alone on the credit one, then with `creditEnabled` false; `SOCIO` without a code, with another's code; `employeeCode` `null` on the `SOCIO`; `idKind` `CUI` alone; with a CUI; `customerType` `EMPRESA` while on the CUI | `200` same version; `200` PENDIENTE_VALIDACION, round 2; `400 NOT_ALLOWED_VALUE` on `segment`; `400 NOT_ALLOWED_VALUE` on `creditEnabled`, then `200` with limit 0; `400 REQUIRED`, `400 NOT_UNIQUE` on `employeeCode`; `400 REQUIRED`; `400 INVALID_FORMAT` on `nit`; `200` PENDIENTE_VALIDACION; `400 NOT_ALLOWED_VALUE` on `idKind` | The audit event carries the segment | api |
