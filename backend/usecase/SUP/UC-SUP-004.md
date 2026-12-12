### UC-SUP-004: Change a supplier

**Goal:** The purchasing assistant corrects or updates a supplier; a sensitive change goes through approval again.

**Description:** Changes any field of the supplier's shape but its code and status. Which changes start a new round (BR-SUP-001): a change of `nit`, `bankName`, `bankAccountType`, `bankAccountNumber`, `beneficiary`, `paymentMethod`, `creditLimit`, `creditDays`, `isrRegime`, `isrWithholdingMode`, `isrPaidDirectly`, `vatRegime`, `payablesAccountId` or `vatCreditAccountId` (the last six added by the user on 2026-11-23, security review of 6c-1, M2), or `bankVerified` or `fiscalVerified` switched on, from `false` to `true` (added by the user on 2026-11-24, security review of 6c-2, M1: a mark is what lets a supplier be validated and paid electronically, so setting one is checked by a second person; switching one off is saved in place), from any status but INACTIVO and BLOQUEADO (where it is refused until the supplier is reactivated, E6), and any change of a RECHAZADO supplier. A new round sends the supplier to PENDIENTE_VALIDACION (an ACTIVO one stops being usable until it is approved again) with the editor as submitter; an open round is closed as `SUPERSEDED`. Any other change is saved in place; during an open round it is recorded as the editor's `EDIT` step, so the editor cannot validate or approve that round (BR-APR-002). A change of the bank details or the payment method clears `bankVerified`, a change of the NIT, `legalName`, `isrRegime`, `isrWithholdingMode`, `isrPaidDirectly` or `vatRegime` clears `fiscalVerified` (the tax fields and the legal name since 2026-11-24), unless the same change sets the mark (BR-SUP-009); setting it again in that change is switching it back on, so it starts a round, even when the field that cleared it is the legal name (a legal name change alone is saved in place, the mark cleared). The dialog switches the mark off when one of those fields changes and says why; a person who checked again switches it back on, and the warning that the change restarts approval shows. The dialog says before saving when the change will restart approval. **Slice T-SUP** (designed 2026-12-08): `origin` is fixed (E3, `UNKNOWN_FIELD`, as `code` and `status`); a change of `country` or `foreignTaxId` is sensitive and clears "perfil fiscal verificado", as a NIT change does (BR-SUP-001 and BR-SUP-009, widened by the user 2026-12-08); the checks of UC-SUP-003 E2 to E4 on the country, the identifiers, `NO_APLICA` and the payables account are made against the stored origin on the locked row; `isrRegime` and `vatRegime` cannot be `null`.


**Revision 14b-5** (2026-12-11; BR-PAY-042, BR-SUP-001 as widened, conflict 3 of the 14-rest list): a change of `bankCode` is a bank detail like `bankName`: it starts a new round and clears "datos bancarios verificados" (BR-SUP-009).
| Field | Value |
|---|---|
| Primary Actor | Purchasing assistant |
| Trigger | "Editar" on the supplier's page, changes, "Guardar" |

**Preconditions:** Permissions `supplier.read` and `supplier.update`.

**Postconditions (Success):** The supplier changed, `version` one higher; when a round starts, status PENDIENTE_VALIDACION and a new `OPEN` round with the editor's `SUBMIT`; an `audit_event` `supplier.update` with the code and the changed fields before and after, and `restartsApproval` true or false.

**Rules:** BR-SUP-001, BR-SUP-003, BR-SUP-007, BR-SUP-009, BR-SUP-010, BR-SUP-022, BR-APR-002, BR-APR-005

**Revision, slice 14a (2026-12-10):** The same check on `isrWithheldAccountId` (BR-SUP-010 as revised), TC-SUP-003-16; an invoice's payment posts the withholding to the role's account whatever the supplier names (BR-PAY-018).

**Prototype:** `bba37SupplierForm` L7629, `saveSupplier` L7616-7628 (every save restarts, BR-SUP-004 superseded). Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Editar" opens the dialog with the four tabs; changes fields; a sensitive change (a verification mark switched on among them) shows "Este cambio envía el proveedor a revisión de nuevo"; clicks "Guardar" |
| 2 | Web | Sends `PATCH /api/v1/suppliers/{id}` with the changed fields and `If-Match: "<version>"` |
| 3 | System | Validates as UC-SUP-003 step 3 |
| 4 | System | In one transaction: locks the supplier where the id and the version match; decides whether a round starts; clears the marks of BR-SUP-009; updates the supplier (status PENDIENTE_VALIDACION when a round starts); calls `Approvals.submit` or, during an open round, `Approvals.recordEdit`; inserts the `audit_event` |
| 5 | System | Answers `200` with the supplier and the new `ETag` |
| 6 | Web | Shows "Se guardó el proveedor." or "Se guardó el proveedor y quedó pendiente de revisión." and refreshes the page |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.update` |
| 2 | Web | A user without it sees no "Editar" |

**E2: Stale version** (at Step 4) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | No row matches the id and the version. Answers `412` with `params.current` |
| 2 | Web | Says someone else changed the supplier, reloads it and keeps the dialog's values to apply again |

**E3: Invalid body, NIT used, unusable reference** (at Step 3) [api] `VALIDATION_FAILED` (BR-SUP-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SUP-003 E2 to E4; `code` and `status` give `UNKNOWN_FIELD`; `legalName` and `nit` cannot be `null` (`REQUIRED`); the other texts and references accept `null`. Since slice T-SUP: `origin` gives `UNKNOWN_FIELD`; `isrRegime` and `vatRegime` cannot be `null`; for an EXTERIOR supplier `foreignTaxId` and `country` cannot be `null` and `nit` must stay `null`, for a LOCAL one `nit` cannot be `null` and `foreignTaxId` must stay `null` (BR-SUP-022) |

**E4: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `404` for an unknown id, another tenant's, or not a UUID |

**E5: Missing `If-Match`** (at Step 3) [api] `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `428` |

**E6: A sensitive change of a stopped supplier** (at Step 4) `SUP_STATUS_INVALID` (BR-SUP-001, BR-SUP-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier is INACTIVO or BLOQUEADO and the change touches a field of BR-SUP-001. Answers `409` with `params.status`; nothing changes. A stopped supplier comes back only through UC-SUP-009, with `supplier.block`; a change that started a round would take it out of its stop without that permission (security review of 2026-11-21). Other changes are saved in place |
| 2 | Web | The dialog says the supplier must be reactivated first |

#### Alternative Flows

**A1: Nothing changes** (at Step 4) [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The body is `{}` or repeats the stored values. Answers `200` with the supplier as it is: same `version`, no round, no `EDIT` step, no `audit_event`. The `If-Match` check still applies |

**A2: Resubmit a rejected supplier** (at Step 4)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On a RECHAZADO supplier, "Corregir y reenviar" opens the dialog with the rejection's reason above the tabs |
| 2 | System | Any change starts round n + 1 (BR-SUP-001) |

#### API Endpoint

`PATCH /api/v1/suppliers/{id}`: synchronous, JSON merge patch. **`If-Match` required.** `Idempotency-Key` not used (guarded by the version).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "3"`

```json
{ "bankAccountNumber": "000-765432-1" }
```

**Sample Response** `200`, `ETag: "4"`: the supplier with `status` `PENDIENTE_VALIDACION`, `bankVerified` false, `round` `{ "number": 2, "status": "OPEN", "submittedBy": "<the caller>", "validatedBy": null }`.

**Error codes:** `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `VALIDATION_FAILED` (400), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-004-01 | Sensitive change on screen | An active supplier of the second demo company | Change its account number; the dialog warns; "Guardar" | "Pendiente de revisión"; the history shows round 2 opened by the assistant | "Datos bancarios verificados" unmarked | e2e |
| TC-SUP-004-02 | A change in place | An active supplier, round 1 approved | `{ "phone": "2222-0000", "products": "Papel" }` | `200`, `version` +1, still ACTIVO | Round 1 unchanged, no new step; `audit_event` `supplier.update` with `restartsApproval` false | api |
| TC-SUP-004-03 | Each sensitive field restarts | An active supplier per field | Each of the eight fields of BR-SUP-001 before 2026-11-23 (NIT, the four bank details, payment method, credit limit and days) changed alone; the other six are TC-SUP-004-12 | `200`, PENDIENTE_VALIDACION, round 2 `OPEN`, round 1 still `APPROVED` | `restartsApproval` true; `round.submittedBy` the editor | api |
| TC-SUP-004-04 | Marks cleared | An active supplier with both marks | Change `bankName`; change `nit`; change `nit` with `"fiscalVerified": true` | `bankVerified` false; `fiscalVerified` false; `fiscalVerified` true | BR-SUP-009 | api |
| TC-SUP-004-05 | Edit during a round binds the editor | A supplier under review, submitted by A | B changes `phone`; then B validates (UC-SUP-005) | `200` in place, round unchanged; then `422 APR_SEGREGATION_OF_DUTIES` with `params.role` `EDITOR` | The round holds SUBMIT by A and EDIT by B | api |
| TC-SUP-004-06 | Sensitive change during a round | A supplier awaiting approval (round 1 validated) | Change `creditDays` | `200`, PENDIENTE_VALIDACION, round 1 `SUPERSEDED`, round 2 `OPEN` | The validator of round 1 may validate round 2 if they did not submit it | api |
| TC-SUP-004-07 | Rejected supplier resubmitted | A rejected supplier | `{ "description": "Corregido" }` | `200`, PENDIENTE_VALIDACION, round 2 `OPEN` | `restartsApproval` true | api |
| TC-SUP-004-08 | Stale and missing `If-Match` | A supplier at version 2 | `If-Match: "1"`; no header | `412 VERSION_CONFLICT` with `params.current` 2; `428 VERSION_REQUIRED` | Supplier unchanged; no audit event | api |
| TC-SUP-004-09 | Nothing changes | A supplier at version 1 | `{}`; the stored phone again | `200`, `version` 1 | No audit event, no step | api |
| TC-SUP-004-10 | Not found, code and status refused | A supplier of tenant A | `PATCH` as a user of B; `{ "code": "PRV-2026-000009" }`; `{ "status": "ACTIVO" }` | `404`; `400` with `UNKNOWN_FIELD` twice | A's supplier unchanged | api |
| TC-SUP-004-11 | A stopped supplier keeps its stop | An inactive and a blocked supplier | Change `bankAccountNumber`; change `phone` | `409 SUP_STATUS_INVALID` with `params.status`; then `200`, still stopped | Only UC-SUP-009 lifts a stop | api |
| TC-SUP-004-12 | Each tax field and account restarts | An active supplier per field; the roles `SUPPLIERS` and `VAT_CREDIT` named | Each of `isrRegime`, `vatRegime`, `isrWithholdingMode`, `isrPaidDirectly`, `payablesAccountId` (an account beside the role's), `vatCreditAccountId` (the role's own account, since 2026-11-24 the only one allowed) changed alone; then `debitAccountId` | `200`, PENDIENTE_VALIDACION, round 2 `OPEN`, round 1 still `APPROVED`, each; the debit account `200` still ACTIVO | `restartsApproval` true for the six; the fields added to BR-SUP-001 on 2026-11-23 | api |
| TC-SUP-004-13 | A verification mark switched on restarts, switched off does not | Active suppliers with both marks; a supplier under review with `bankVerified` false; an inactive supplier with `bankVerified` true | For each mark: `false` (in place), then `true`; `"bankVerified": true` on the one under review; on the inactive one `"bankVerified": false`, then `true` | Off: `200`, still ACTIVO, round 1; on: `200`, PENDIENTE_VALIDACION, round 2 `OPEN` submitted by the editor; under review: round 2; inactive: `200` still INACTIVO, then `409 SUP_STATUS_INVALID` with `params.status` | `restartsApproval` true for each switch on; BR-SUP-001 as revised 2026-11-24 | api |
| TC-SUP-004-14 | A tax field clears the fiscal mark | Active suppliers with `fiscalVerified` true | Each of `isrRegime`, `isrWithholdingMode`, `isrPaidDirectly`, `vatRegime` changed alone; each with `"fiscalVerified": true` in the same change; `creditDays` | `fiscalVerified` false and PENDIENTE_VALIDACION; `fiscalVerified` true and PENDIENTE_VALIDACION; `fiscalVerified` true | BR-SUP-009 as revised 2026-11-24 | api |
| TC-SUP-004-15 | The legal name clears the fiscal mark in place | Active suppliers with `fiscalVerified` true | `legalName` changed; `legalName` with `"fiscalVerified": true`; `tradeName` changed | `200` still ACTIVO, round 1, `fiscalVerified` false, `restartsApproval` false; `200` PENDIENTE_VALIDACION, round 2, `fiscalVerified` true; `200`, `fiscalVerified` true | BR-SUP-009 as revised 2026-11-24 | api |
| TC-SUP-004-16 | The origin never changes, the country and the foreign tax id restart (E3, BR-SUP-022, BR-SUP-001, BR-SUP-009; slice T-SUP) | An active EXTERIOR supplier with `fiscalVerified` true; an active LOCAL one | `origin` on each; EXTERIOR: `nit`, `foreignTaxId` null, `country` `GT`, then `country` `MX` alone, then `foreignTaxId` another's; LOCAL: `nit` null, `foreignTaxId`, `vatRegime` `NO_APLICA` | `400` `UNKNOWN_FIELD` on `origin`; `400` `NOT_ALLOWED_VALUE`, `REQUIRED`, `NOT_ALLOWED_VALUE`; `200` PENDIENTE_VALIDACION, round 2, `fiscalVerified` false; `400` `NOT_UNIQUE`; `400` `REQUIRED`, `NOT_ALLOWED_VALUE`, `NOT_ALLOWED_VALUE` | `restartsApproval` true for the country | api |
