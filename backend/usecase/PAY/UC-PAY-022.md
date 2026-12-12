### UC-PAY-022: Reject a payment to SAT

**Goal:** A finance manager who did not prepare the payment turns it down with the reason, returning its withholdings to pending.

**Description:** Moves a `PENDIENTE_APROBACION` payment to `RECHAZADO` with a reason (1 to 500 characters), closing the round `REJECTED` (the preparer cannot reject, BR-APR-002). Nothing is posted; its withholdings return to `PENDIENTE_SAT`; it keeps its `PSA` number (BR-NUM-002). Terminal: the treasurer prepares a new one.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Rechazar" on a pending payment's page, writes the reason, confirms |

**Preconditions:** Permissions `payment.read` and `payment.approve`; the payment is `PENDIENTE_APROBACION`.

**Postconditions (Success):** `RECHAZADO`; round `REJECTED` with the `REJECT` step and its reason; the withholdings `PENDIENTE_SAT` with no payment named; an `audit_event` `sat_payment.reject` (WARNING).

**Rules:** BR-PAY-027, BR-APR-002, BR-NUM-002

**Prototype:** none.

**Lock order:** the payment, its round, the withholdings in id order.

**Revision 14b stage 1** (2026-12-11, BR-TRE-018): the rejection releases the payment's BancaSAT reference, if it has one, in the bank reference registry.

**Revision 14h** (2026-12-11, BR-PAY-030): a payment of the kind `IMPUESTO` names no withholding, so its rejection moves none (lock order: the payment, its round).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Rechazar"; writes "Motivo del rechazo" (required, up to 500 characters); confirms |
| 2 | Web | Sends `POST /api/v1/sat-payments/{id}/reject` with `{ "reason": "…" }` and `If-Match` |
| 3 | System | Validates the body; locks the payment; checks it is `PENDIENTE_APROBACION`, then the version |
| 4 | System | `Approvals.reject`; sets `RECHAZADO`; returns the withholdings to `PENDIENTE_SAT`; audit event |
| 5 | System | Answers `200` with the payment and the new `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (`payment.approve`). **E2: No reason** `VALIDATION_FAILED` (`REQUIRED`, `TOO_LONG`, `UNKNOWN_FIELD`). **E3: Segregation of duties** `APR_SEGREGATION_OF_DUTIES` (`step` `REJECT`, `role` `SUBMITTER`). **E4: Wrong status** `PAY_SAT_PAYMENT_STATUS_INVALID` (409). **E5: Stale or missing version, not found** [api].

#### Alternative Flows

none.

#### API Endpoint

`POST /api/v1/sat-payments/{id}/reject`: synchronous. **`If-Match` required.** Body `{ "reason": "…" }`.

**Sample Response** `200`, `ETag: "2"`: the payment `RECHAZADO` with its round and the reason.

**Error codes:** `VALIDATION_FAILED` (400), `APR_SEGREGATION_OF_DUTIES` (422), `PAY_SAT_PAYMENT_STATUS_INVALID` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-022-01 | Reject on screen | A pending payment to SAT | The finance manager rejects with a reason | "Rechazado" with the reason | The withholdings show "Pendiente por enterar" again | e2e |
| TC-PAY-022-02 | Rejected, withholdings freed, number kept | A pending payment of two withholdings | B rejects; then a new payment of the month | `200 RECHAZADO`; `201` | Withholdings `PENDIENTE_SAT` with no payment named; round `REJECTED` with the reason; `sat_payment.reject` WARNING; no entry; the `PSA` series' value unchanged by the rejection; the new payment takes the next number and the reference of the rejected one can be used again | api |
| TC-PAY-022-04 | Another tax rejected (revision 14h) | A pending IVA payment | B rejects | `200 RECHAZADO` | No entry, no withholding touched; `sat_payment.reject` | api |
| TC-PAY-022-03 | Refusals | A payment prepared by A; a posted payment | A rejects; `{}`, a blank reason and 501 characters; the posted one; `If-Match: "0"`; none; another tenant's id; as the treasurer | `422 APR_SEGREGATION_OF_DUTIES`; `400` twice; `409`; `412`; `428`; `404`; `403` | Nothing changes after each | api |

---
