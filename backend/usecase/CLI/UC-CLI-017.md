### UC-CLI-017: Approve a roster batch

**Goal:** The commercial manager approves a batch's validated members in one action.

**Description:** As UC-CLI-012 at the batch's approval (BR-CLI-014): the members PENDIENTE_APROBACION in their first round unchanged since their validation (version 2), whoever validated them, in bulk or alone. Each takes `Approvals.approve`, BR-CLI-010 checked again (as UC-CLI-006 E5), and its own status change and `audit_event` as UC-CLI-006.

| Field | Value |
|---|---|
| Primary Actor | Commercial manager |
| Trigger | "Aprobar lote" on the batch's page, then confirms |

**Preconditions:** Permission `customer.approve`.

**Postconditions (Success):** Each member acted on ACTIVO, its round `APPROVED` by the caller, `version` one higher, its `audit_event` `customer.approve`; one `audit_event` `customer_batch.approve` with the count acted on.

**Rules:** BR-CLI-014, BR-CLI-001, BR-CLI-010, BR-APR-002, BR-APR-005

**Prototype:** V231 `ClientesAR` (5-M). Deliberate differences: as UC-CLI-012.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | On the batch's page clicks "Aprobar lote"; the confirmation says how many members it acts on; confirms |
| 2 | Web | Sends `POST /api/v1/customer-batches/{id}/approve` with `If-Match` the batch's token |
| 3 | System | As UC-CLI-012 step 3, at the approval |
| 4 | System | As UC-CLI-012 step 4, with `Approvals.approve` |
| 5 | System | As UC-CLI-012 step 5 |
| 6 | Web | "N socios aprobados"; the members left out are listed |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` `customer.approve` |

**E2: No member at the step** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.step` `APPROVAL`; nothing changes |

**E3: A member not qualified** (at Step 3) `CLI_NOT_QUALIFIED` (BR-CLI-010)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-012 E3: the mark switched off or the exemption expired since the validation |

**E4: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The caller loaded the batch or validated a member acted on: `422` with `params.step` and `params.role`; nothing changes |

**E5: Stale or missing token, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-012 E5 |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customer-batches/{id}/approve` (no body): synchronous, as UC-CLI-012. **`If-Match` required:** the batch's token (UC-CLI-016).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Error codes:** `CLI_STATUS_INVALID` (409), `CLI_NOT_QUALIFIED` (422), `APR_SEGREGATION_OF_DUTIES` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-017-01 | Approve on screen | TC-CLI-012-01's batch | The commercial manager "Aprobar lote", confirms | 5 members "Activo" | A member's page shows its round validated and approved | e2e |
| TC-CLI-017-02 | Approved in bulk, one validated alone | A batch of 3: one member validated alone by B, the other two in bulk by B (`leftOut` the first, `STATUS`) | C approves | `200`, `acted` 3, each ACTIVO, each round APPROVED | 3 `customer.approve` | api |
| TC-CLI-017-03 | Segregation, the validator | A batch validated in bulk by D, who also holds `customer.approve` | D approves | `422 APR_SEGREGATION_OF_DUTIES` `VALIDATOR` | Nothing changed | api |
| TC-CLI-017-04 | Nothing at the step, permission | A batch at validation; then validated | C approves; then B approves | `409 CLI_STATUS_INVALID` `params.step` `APPROVAL`; `403` `customer.approve` | | api |
