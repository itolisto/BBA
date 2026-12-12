### UC-CLI-005: Validate a customer

**Goal:** The reviewer confirms that a requested customer is complete and sends it for final approval.

**Description:** Moves a customer from PENDIENTE_VALIDACION to PENDIENTE_APROBACION when it is qualified (BR-CLI-010) and the reviewer neither submitted nor edited the round (BR-APR-002).

| Field | Value |
|---|---|
| Primary Actor | Sales reviewer |
| Trigger | "Validar" on the customer's page, then confirms |

**Preconditions:** Permissions `customer.read` and `customer.review`; the customer is PENDIENTE_VALIDACION.

**Postconditions (Success):** Status PENDIENTE_APROBACION; the round's `VALIDATE` step by the reviewer; `version` one higher; an `audit_event` `customer.validate`.

**Rules:** BR-CLI-001, BR-CLI-010, BR-APR-002, BR-APR-005

**Prototype:** `bba29ReviewClient` L6997, `qualify29` L6974. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Validar"; a confirmation lists the credit terms, the exemption and the accounts the customer will use; confirms |
| 2 | Web | Sends `POST /api/v1/customers/{id}/validate` with `If-Match` |
| 3 | System | Locks the customer where the id and the version match; checks it is PENDIENTE_VALIDACION and qualified |
| 4 | System | In one transaction: adds the `VALIDATE` step (`Approvals.validate`, which applies BR-APR-002), sets PENDIENTE_APROBACION, inserts the `audit_event` |
| 5 | System | Answers `200` with the customer and the new `ETag` |
| 6 | Web | Shows "Se validó el cliente." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.review` |

**E2: Not qualified** (at Step 3) `CLI_NOT_QUALIFIED` (BR-CLI-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.missing`, a list of `FISCAL_VERIFIED` (the mark is off) and `EXEMPTION_EXPIRED` (an exempt customer whose `exemptionValidUntil` is before today in Guatemala) |
| 2 | Web | Says what is missing; the reviewer can reject it or the assistant complete it |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The reviewer submitted the round or edited the customer during it. Answers `422` with `params.step` `VALIDATE` and `params.role` `SUBMITTER` or `EDITOR`; nothing changes |
| 2 | Web | "Validar" was already disabled with the reason; the answer is shown if it was not |

**E4: Wrong status** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer is not PENDIENTE_VALIDACION (the consumer final is ACTIVO). Answers `409` with `params.status` |

**E5: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |
| 2 | Web | On `412` reloads the customer and asks again |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customers/{id}/validate`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "2"`: the customer with `status` `PENDIENTE_APROBACION` and `round.validatedBy` the caller.

**Error codes:** `CLI_NOT_QUALIFIED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `CLI_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-005-01 | Validate on screen | A qualified customer of the second demo company requested by the assistant | The reviewer opens it from "Por revisar", "Validar", confirms | The notice; "Pendiente de aprobación"; the history shows the validation | The customer leaves "Por revisar" | e2e |
| TC-CLI-005-02 | Validated | A qualified customer requested by A | B validates | `200`, PENDIENTE_APROBACION, `version` +1 | Round 1 has SUBMIT by A and VALIDATE by B; `audit_event` `customer.validate` | api |
| TC-CLI-005-03 | Not qualified | An exempt customer without the mark whose validity ended yesterday; one with the mark, exempt until today | Validate each | `422 CLI_NOT_QUALIFIED` with `params.missing` `FISCAL_VERIFIED` and `EXEMPTION_EXPIRED`; the second `200` | The clock is moved by the test | api |
| TC-CLI-005-04 | Submitter cannot validate | A customer requested by the administrator | The administrator validates | `422 APR_SEGREGATION_OF_DUTIES`, `params.role` `SUBMITTER` | Nothing changed | api |
| TC-CLI-005-05 | Wrong status | An active customer; the consumer final | Validate each | `409 CLI_STATUS_INVALID`, `params.status` `ACTIVO` | | api |
| TC-CLI-005-06 | Stale version, no permission, not found | A customer under review | `If-Match: "0"`; as the assistant; another tenant's id | `412`; `403` with `customer.review`; `404` | | api |
| TC-CLI-005-07 | The database keeps the order, the segregation and the step count | As the owner role | A `CUSTOMER` round with `step_count` 1; a `VALIDATE` step by the submitter; an `APPROVE` before any `VALIDATE`; a step on a closed round | The database refuses each | ADR-0017, amendment 4; TC-SUP-005-07 keeps passing | api |
