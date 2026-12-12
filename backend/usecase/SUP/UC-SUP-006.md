### UC-SUP-006: Approve a supplier

**Goal:** The logistics manager gives final approval, so purchases may use the supplier.

**Description:** Moves a supplier from PENDIENTE_APROBACION to ACTIVO when the approver is none of the round's submitter, its editors or its validator (BR-APR-002). The round closes as `APPROVED`.

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | "Aprobar" on the supplier's page, then confirms |

**Preconditions:** Permissions `supplier.read` and `supplier.approve`; the supplier is PENDIENTE_APROBACION.

**Postconditions (Success):** Status ACTIVO; the round `APPROVED` with the `APPROVE` step by the approver; `version` one higher; an `audit_event` `supplier.approve`.

**Rules:** BR-SUP-003, BR-SUP-006, BR-APR-002, BR-APR-005

**Prototype:** `bba21Approve` L6829. Deliberate differences: rows of "Prototype parity".

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Aprobar", confirms |
| 2 | Web | Sends `POST /api/v1/suppliers/{id}/approve` with `If-Match` |
| 3 | System | Locks the supplier where the id and the version match; checks it is PENDIENTE_APROBACION and still qualified (BR-SUP-006) |
| 4 | System | In one transaction: adds the `APPROVE` step (`Approvals.approve`, which applies BR-APR-002 and closes the round), sets ACTIVO, inserts the `audit_event` |
| 5 | System | Answers `200` with the supplier and the new `ETag` |
| 6 | Web | Shows "Se aprobó el proveedor. Ya puede usarse en compras." |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `supplier.approve` |

**E2: Wrong status** (at Step 3) `SUP_STATUS_INVALID` (BR-SUP-003)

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

**E5: No longer qualified** (at Step 3) `SUP_NOT_QUALIFIED` (BR-SUP-006)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The supplier fails BR-SUP-006 now, though it passed at validation: a mark was switched off in place during the round, or "perfil fiscal verificado" was cleared by a change of the legal name. Answers `422` with `params.missing` as UC-SUP-005 E2, before the step is written; nothing changes and the round stays open (security review of 7a, L2) |
| 2 | Web | Says what is missing; the approver can reject it, or the assistant correct it (switching a mark on again starts a new round) |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/suppliers/{id}/approve`: synchronous, no body. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "3"`: the supplier with `status` `ACTIVO` and `round.status` `APPROVED`.

**Error codes:** `SUP_NOT_QUALIFIED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `SUP_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SUP-006-01 | Approve on screen | A supplier of the second demo company requested by the assistant and validated by the reviewer | The logistics manager opens it from "Por aprobar", "Aprobar", confirms | The notice; "Activo" | The history shows three steps by three people | e2e |
| TC-SUP-006-02 | Approved | Requested by A, validated by B | C approves | `200`, ACTIVO | Round `APPROVED`, `closedAt` set; `audit_event` `supplier.approve` | api |
| TC-SUP-006-03 | Three people | Requested by A, validated by B | A approves; B approves; an editor E of the round approves | `422 APR_SEGREGATION_OF_DUTIES` with `SUBMITTER`, `VALIDATOR`, `EDITOR` | The administrator is bound too | api |
| TC-SUP-006-04 | Wrong status | A supplier under review | Approve | `409 SUP_STATUS_INVALID` | | api |
| TC-SUP-006-05 | Stale version, no permission | A supplier awaiting approval | `If-Match: "0"`; as the reviewer | `412`; `403` with `supplier.approve` | | api |
| TC-SUP-006-07 | Qualification checked again | Suppliers validated by B; then the assistant switches `fiscalVerified` off, changes the legal name, or switches `dueDiligenceDone` off (each in place) | C approves each | `422 SUP_NOT_QUALIFIED` with `params.missing` starting `FISCAL_VERIFIED`, `FISCAL_VERIFIED`, `DUE_DILIGENCE` | The round stays `OPEN`, no `APPROVE` step, no `audit_event` `supplier.approve` | api |
| TC-SUP-006-06 | The database keeps ACTIVO behind approval | As the owner role | Set a supplier under review to ACTIVO; set one awaiting approval to ACTIVO while its round is `OPEN` | The database refuses each | BR-SUP-003 holds without the application | api |
