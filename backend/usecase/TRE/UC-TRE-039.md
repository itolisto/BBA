### UC-TRE-039: Close a commitment

**Goal:** The treasurer closes a commitment: fulfilled by a real document, so it leaves the projection, or cancelled.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.update`) |
| Trigger | "Marcar cumplido" or "Cancelar" on a planned commitment |

**Preconditions:** Permission `cash_flow_plan.update`; the commitment `PLANIFICADO`; its version as `If-Match`.

**Postconditions (Success):** `CUMPLIDO` with the document's type, id and number, or `CANCELADO` with the reason; who and when; an audit event `cash_flow_commitment.close`.

**Rules:** BR-TRE-021, BR-SAL-050

**Prototype:** V231 `replacePlan`/`confirmReplace` L26344-26345.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Marcar cumplido", picks the kind of document and the document |
| 2 | Web | Sends `POST /api/v1/cash-flow/commitments/{id}/close` with `If-Match` and `{ "status": "CUMPLIDO", "documentType", "documentId" }` |
| 3 | System | Locks the commitment, compares the version, checks it planned (E3) |
| 4 | System | Asks the document's owner whether it is a live document of the company (`CashFlowOpenItems.live`; a bank movement is treasury's own) (E4) |
| 5 | System | Writes the close with the document's number, and the audit event; answers `200` |

#### Alternative Flows

**A1: Cancel** `{ "status": "CANCELADO", "reason" }`: closed with the reason (1 to 500).

#### Error Flows

**E1: Invalid body** `VALIDATION_FAILED` (400): `status` not `CUMPLIDO` or `CANCELADO`; for `CUMPLIDO`, `documentType` outside `SALE`, `RECEIPT`, `SUPPLIER_INVOICE`, `SUPPLIER_PAYMENT`, `SAT_PAYMENT`, `ADVANCE_REFUND`, `BANK_MOVEMENT` or `documentId` not a UUID, and `reason` sent (`UNKNOWN_FIELD`); for `CANCELADO`, `reason` missing or above 500 and a document sent.

**E2: Stale or missing version, unknown id** as UC-TRE-038 E2.

**E3: Not planned** `TRE_COMMITMENT_STATUS_INVALID` (409) with `status`.

**E4: No such live document** `VALIDATION_FAILED` (400) with `documentId` `REFERENCE_NOT_FOUND`: unknown, another company's, voided, rejected or awaiting approval. A voided sale that owes again (BR-SAL-050) is live.

#### API Endpoint

`POST /api/v1/cash-flow/commitments/{id}/close`: synchronous. **`If-Match` required.** No `Idempotency-Key` (the version makes a repeat a `412`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `TRE_COMMITMENT_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-039-01 | Fulfilled by a bank movement | A planned commitment; a live bank movement | `CUMPLIDO` with the movement | `200`, the document with the movement's reference as number | The `audit_event`; the projection no longer counts it (TC-REP-027-03) | api |
| TC-TRE-039-02 | Fulfilled by a sale, a supplier payment | A live credit sale; a posted supplier payment; a voided payment | Each | `200`; the voided one `400 REFERENCE_NOT_FOUND` | | api |
| TC-TRE-039-03 | Cancel; closed twice | | `CANCELADO` with a reason; then a second close | `200`; `409 TRE_COMMITMENT_STATUS_INVALID` | | api |
| TC-TRE-039-04 | Invalid body, tenant | Tenant B's movement | `CUMPLIDO` with `reason`; `CANCELADO` without; B's movement | `400` each; `400 REFERENCE_NOT_FOUND` | | api |
