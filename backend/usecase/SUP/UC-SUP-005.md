### UC-SUP-005: Validate a supplier

**Goal:** The reviewer confirms that a requested supplier is complete and sends it for final approval.

**Description:** Moves a supplier from PENDIENTE_VALIDACION to PENDIENTE_APROBACION when it is qualified (BR-SUP-006) and the reviewer neither submitted nor edited the round (BR-APR-002).

| Field | Value |
|---|---|
| Primary Actor | Purchasing reviewer |
| Trigger | "Validar" on the supplier's page, then confirms |

**Preconditions:** Permissions `supplier.read` and `supplier.review`; the supplier is PENDIENTE_VALIDACION.

**Postconditions (Success):** Status PENDIENTE_APROBACION; the round's `VALIDATE` step by the reviewer; `version` one higher; an `audit_event` `supplier.validate`.

**Rules:** BR-SUP-003, BR-SUP-006, BR-APR-002, BR-APR-005

**Prototype:** `bba21Validate` L6828, `qualify27` L6825. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Validar"; a confirmation lists the marks and the accounts the supplier will use; confirms |
| 2 | Web | Sends `POST /api/v1/suppliers/{id}/validate` with `If-Match` |
| 3 | System | Locks the supplier where the id and the version match; checks it is PENDIENTE_VALIDACION and qualified |
| 4 | System | In one transaction: adds the `VALIDATE` step (`Approvals.validate`, which applies BR-APR-002), sets PENDIENTE_APROBACION, inserts the `audit_event` |
| 5 | System | Answers `200` with the supplier and the new `ETag` |
| 6 | Web | Shows "Se validó el proveedor." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.review` |

**E2: Not qualified** (at Step 3) `SUP_NOT_QUALIFIED` (BR-SUP-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.missing`, a list of `FISCAL_VERIFIED`, `LEGAL_DOCS`, `DUE_DILIGENCE`, `CONFLICT_OF_INTEREST`, `BANK_VERIFIED` (only for TRANSFERENCIA, ACH, ELECTRONICO), `DEBIT_ACCOUNT` (only when the usual purchase is not INVENTARIO) |
| 2 | Web | Says what is missing; the reviewer can reject it or the assistant complete it |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The reviewer submitted the round or edited the supplier during it. Answers `422` with `params.step` `VALIDATE` and `params.role` `SUBMITTER` or `EDITOR`; nothing changes |
| 2 | Web | "Validar" was already disabled with the reason; the answer is shown if it was not |

**E4: Wrong status** (at Step 3) `SUP_STATUS_INVALID` (BR-SUP-003)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier is not PENDIENTE_VALIDACION. Answers `409` with `params.status` |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |
| 2 | Web | On `412` reloads the supplier and asks again |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/suppliers/{id}/validate`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the supplier with `status` `PENDIENTE_APROBACION` and `round.validatedBy` the caller.

**Error codes:** `SUP_NOT_QUALIFIED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `SUP_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-005-01 | Validate on screen | A qualified supplier of the second demo company requested by the assistant | The reviewer opens it from "Por revisar", "Validar", confirms | The notice; "Pendiente de aprobación"; the history shows the validation | The supplier leaves "Por revisar" | e2e |
| TC-SUP-005-02 | Validated | A qualified supplier requested by A | B validates | `200`, PENDIENTE_APROBACION, `version` +1 | Round 1 has SUBMIT by A and VALIDATE by B; `audit_event` `supplier.validate` | api |
| TC-SUP-005-03 | Not qualified | A supplier paid by transfer, no marks, usual purchase GASTO, no debit account | Validate | `422 SUP_NOT_QUALIFIED` | `params.missing` holds the six codes; with CHEQUE and INVENTARIO, four | api |
| TC-SUP-005-04 | Submitter cannot validate | A supplier requested by the administrator | The administrator validates | `422 APR_SEGREGATION_OF_DUTIES`, `params.role` `SUBMITTER` | Nothing changed | api |
| TC-SUP-005-05 | Wrong status | An active supplier | Validate | `409 SUP_STATUS_INVALID`, `params.status` `ACTIVO` | | api |
| TC-SUP-005-06 | Stale version, no permission, not found | A supplier under review | `If-Match: "0"`; as the assistant; another tenant's id | `412`; `403` with `supplier.review`; `404` | | api |
| TC-SUP-005-07 | The database keeps the order and the segregation | As the owner role | A `VALIDATE` step by the submitter; an `APPROVE` before any `VALIDATE`; a second `VALIDATE`; a step on a closed round | The database refuses each | BR-APR-002 holds without the application (ADR-0017) | api |
