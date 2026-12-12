### UC-PAY-056: Reject a supplier's regularisation note

**Goal:** A note that does not proceed is closed with a reason.

**Description:** Slice 14d-2 (BR-PAY-051). The approver rejects; the note is `RECHAZADA`, final, with no entry.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Rechazar" |

**Preconditions:** Permission `supplier_regularisation.approve`; not the requester.

**Postconditions (Success):** The note `RECHAZADA`; one `audit_event` `supplier_regularisation.reject`.

**Rules:** BR-PAY-051, BR-APR-002

**Counts:** none.

**API Endpoint:** `POST /api/v1/supplier-regularisations/{id}/reject` with `{ "reason": "..." }` and `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Rejects with a reason |
| 2 | System | Locks the note, checks status and version, rejects the round, sets the status, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `APR_SEGREGATION_OF_DUTIES`. **E3** `PAY_REGULARISATION_STATUS_INVALID`. **E4** `VALIDATION_FAILED` (reason). **E5** `VERSION_CONFLICT`, `VERSION_REQUIRED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-056-01 | A rejected note posts nothing | A pending note | Reject, then approve | `200`, then `409` | status, no entry, balance | api |
| TC-PAY-056-02 | The requester cannot reject its own note; another supplier's note is outside the aging | Two suppliers | Reject by the requester; the aging and the statement of the first | `422`, one note only | totals, open documents | api |
| TC-PAY-056-03 | On screen: reject a note with a reason (slice W1) | A pending ABONO | The finance manager rejects with a reason | `RECHAZADA` | The reason in the banner, no actions left | e2e |
