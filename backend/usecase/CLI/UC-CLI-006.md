### UC-CLI-006: Approve a customer

**Goal:** The commercial manager gives final approval, so sales may use the customer.

**Description:** Moves a customer from PENDIENTE_APROBACION to ACTIVO when it is still qualified (BR-CLI-010: the fiscal mark may have been switched off, or cleared by a change of the NIT or the legal name, in place during the round, and an exemption may have ended since the validation) and the approver is none of the round's submitter, its editors or its validator (BR-APR-002). The round closes as `APPROVED`.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager |
| Trigger | "Aprobar" on the customer's page, then confirms |

**Preconditions:** Permissions `customer.read` and `customer.approve`; the customer is PENDIENTE_APROBACION.

**Postconditions (Success):** Status ACTIVO; the round `APPROVED` with the `APPROVE` step by the approver; `version` one higher; an `audit_event` `customer.approve`.

**Rules:** BR-CLI-001, BR-CLI-010, BR-APR-002, BR-APR-005

**Prototype:** `bba29ApproveClient` L6998. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar", confirms |
| 2 | Web | Sends `POST /api/v1/customers/{id}/approve` with `If-Match` |
| 3 | System | Locks the customer where the id and the version match; checks it is PENDIENTE_APROBACION and still qualified |
| 4 | System | In one transaction: adds the `APPROVE` step (`Approvals.approve`, which applies BR-APR-002 and closes the round), sets ACTIVO, inserts the `audit_event` |
| 5 | System | Answers `200` with the customer and the new `ETag` |
| 6 | Web | Shows "Se aprobó el cliente. Ya puede usarse en ventas." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `customer.approve` |

**E2: Wrong status** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Not PENDIENTE_APROBACION. Answers `409` with `params.status` |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The approver submitted, edited or validated the round. Answers `422` with `params.step` `APPROVE` and `params.role` `SUBMITTER`, `EDITOR` or `VALIDATOR` |

**E4: Stale or missing version, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `412` with `params.current`; `428`; `404` |

**E5: No longer qualified** (at Step 3) `CLI_NOT_QUALIFIED` (BR-CLI-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The customer fails BR-CLI-010 now, though it passed at validation: the mark was switched off or cleared in place during the round, or its exemption ended since. Answers `422` with `params.missing` as UC-CLI-005 E2, before the step is written; nothing changes and the round stays open (security review of 7a, L2) |
| 2 | Web | Says what is missing; the approver can reject it, or the assistant correct it (switching the mark on again starts a new round) |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customers/{id}/approve`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "3"`: the customer with `status` `ACTIVO` and `round.status` `APPROVED`.

**Error codes:** `CLI_NOT_QUALIFIED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `CLI_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-006-01 | Approve on screen | A customer of the second demo company requested by the assistant and validated by the reviewer | The commercial manager opens it from "Por aprobar", "Aprobar", confirms | The notice; "Activo" | The history shows three steps by three people | e2e |
| TC-CLI-006-02 | Approved | Requested by A, validated by B | C approves | `200`, ACTIVO | Round `APPROVED`, `closedAt` set; `audit_event` `customer.approve` | api |
| TC-CLI-006-03 | Three people | Requested by A, validated by B | A approves; B approves; an editor E of the round approves | `422 APR_SEGREGATION_OF_DUTIES` with `SUBMITTER`, `VALIDATOR`, `EDITOR` | The administrator is bound too | api |
| TC-CLI-006-04 | Wrong status | A customer under review | Approve | `409 CLI_STATUS_INVALID` | | api |
| TC-CLI-006-05 | Stale version, no permission | A customer awaiting approval | `If-Match: "0"`; as the reviewer | `412`; `403` with `customer.approve` | | api |
| TC-CLI-006-07 | Qualification checked again | Customers validated by B; then the assistant switches the mark off, or changes the legal name (in place); an exempt customer until today, validated | C approves each; the next day (the clock moved; a new approver signs in) the exempt one | `422 CLI_NOT_QUALIFIED` with `params.missing` `FISCAL_VERIFIED`, twice; then `EXEMPTION_EXPIRED` | The round stays `OPEN`, no `APPROVE` step, no `audit_event` `customer.approve` | api |
| TC-CLI-006-06 | The database keeps ACTIVO behind approval | As the owner role | Set a customer under review to ACTIVO; set one awaiting approval to ACTIVO while its round is `OPEN` | The database refuses each | BR-CLI-001 holds without the application | api |
