### UC-CLI-018: Reject a roster batch

**Goal:** The reviewer, or the commercial manager, rejects the members at their step of a batch with one reason.

**Description:** As UC-CLI-012 on the members at the step the body names (BR-CLI-014), without BR-CLI-010: `VALIDATION` for `customer.review`, `APPROVAL` for `customer.approve`. Each takes `Approvals.reject` with the reason and becomes RECHAZADO, as UC-CLI-007.

| Field | Value |
|---|---|
| Primary Actor | Sales reviewer (at validation); commercial manager (at approval) |
| Trigger | "Rechazar lote" on the batch's page, types the reason, confirms |

**Preconditions:** Permission `customer.review` (step `VALIDATION`) or `customer.approve` (step `APPROVAL`).

**Postconditions (Success):** Each member acted on RECHAZADO, its round REJECTED with the reason by the caller, `version` one higher, its `audit_event` `customer.reject` with the reason; one `audit_event` `customer_batch.reject` with the count acted on.

**Rules:** BR-CLI-014, BR-CLI-001, BR-APR-002, BR-APR-005

**Prototype:** V231 `ClientesAR`. Deliberate differences: as UC-CLI-012.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Rechazar lote", types the reason; the step is the one the page offers to the caller (validation for the reviewer, approval for the manager) |
| 2 | Web | Sends `POST /api/v1/customer-batches/{id}/reject` with `If-Match` and `{ step, reason }` |
| 3 | System | Checks the step's permission; then as UC-CLI-012 step 3 on the members at that step, without BR-CLI-010 |
| 4 | System | As UC-CLI-012 step 4, with `Approvals.reject` and the reason |
| 5 | System | As UC-CLI-012 step 5 |
| 6 | Web | "N socios rechazados" |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` `customer.review` (step `VALIDATION`) or `customer.approve` (step `APPROVAL`) |

**E2: No member at the step** (at Step 3) `CLI_STATUS_INVALID` (BR-CLI-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409` with `params.step`; nothing changes |

**E3: Segregation of duties** (at Step 4) `APR_SEGREGATION_OF_DUTIES` (BR-APR-002)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-012 E4 or UC-CLI-017 E4 by the step |

**E4: Stale or missing token, not found** (at Step 3) [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-CLI-012 E5 |

**E5: Invalid body** (at Step 3) `VALIDATION_FAILED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `step` `REQUIRED` or `NOT_ALLOWED_VALUE`; `reason` `REQUIRED` or `TOO_LONG` (500) |

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/customer-batches/{id}/reject` with `{ "step": "VALIDATION" | "APPROVAL", "reason": "…" }`: synchronous, as UC-CLI-012. **`If-Match` required:** the batch's token (UC-CLI-016).

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Error codes:** `CLI_STATUS_INVALID` (409), `APR_SEGREGATION_OF_DUTIES` (422), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-CLI-018-01 | Reject in bulk | A batch of 2 at validation | B rejects at `VALIDATION` with a reason; then C rejects at `APPROVAL` | `200`, both RECHAZADO; then `409 CLI_STATUS_INVALID` `params.step` `APPROVAL` | Each round REJECTED | api |
| TC-CLI-018-02 | Body and permission | A batch at validation | C rejects at `VALIDATION`; B sends `{ "step": "OTRO" }` | `403`; `400` `step` `NOT_ALLOWED_VALUE`, `reason` `REQUIRED` | | api |
| TC-CLI-018-03 | Segregation, the loader | A batch loaded by A, who also holds `customer.review` | A rejects at `VALIDATION` | `422 APR_SEGREGATION_OF_DUTIES` `SUBMITTER` | Nothing changed | api |

---
