### UC-SAL-069: Remove a cheque's confirmation

**Goal:** Treasury takes back a confirmation made by mistake (the wrong receipt or date).

**Description:** Removes the confirmation of a posted cheque receipt (BR-SAL-053), which counts as unconfirmed again. It posts no entry. While a live refund stands on one of its sales the removal will be refused (V344:Q3g); refunds are built in V344 T-REF part 5b, which adds that refusal here.

| Field | Value |
|---|---|
| Primary Actor | Treasurer |
| Trigger | "Quitar confirmación" on a confirmed cheque receipt's page, and confirms |

**Preconditions:** Permissions `receipt.confirm_cheque` and `bank.read`. The receipt is `CONTABILIZADO`, of form `CHEQUE`, and confirmed.

**Postconditions (Success):** The receipt's three confirmation columns empty, its `version` one higher; an `audit_event` `receipt.unconfirm_cheque` (INFO) with what the removed confirmation said (the date, who and when). No journal entry, no balance moved.

**Rules:** BR-SAL-053, BR-SAL-020, BR-APR-005

**Prototype:** none (V344:Q3f).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Quitar confirmación"; the confirmation names the receipt and says the cheque will count as unconfirmed again |
| 2 | Web | Sends `POST /api/v1/receipts/{id}/unconfirm-cheque` with `If-Match: "<version>"`, no body |
| 3 | System | In one transaction: requires `bank.read`; locks the receipt, checks it is a `CHEQUE` receipt, `CONTABILIZADO`, confirmed, then the version; locks its sales; empties the confirmation, raising the version; inserts the `audit_event` |
| 4 | System | Answers `200` with the receipt (`chequeConfirmation` `null`) and the new `ETag` |
| 5 | Web | Shows "Se quitó la confirmación del cheque de {REC}." and the page in its new state |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SAL-068 E1 |

**E2: Not found** (at Step 3) [api] `RESOURCE_NOT_FOUND` (ADR-0004)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | As UC-SAL-068 E2 |

**E3: Not a cheque** (at Step 3) [api] `SAL_RECEIPT_NOT_CHEQUE` (BR-SAL-053)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `422` with `params.form` |

**E4: Not posted** (at Step 3) `SAL_RECEIPT_STATUS_INVALID` (BR-SAL-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | A voided or returned receipt keeps its confirmation as history: `409` with `params.status`; nothing changes |

**E5: Not confirmed** (at Step 3) `SAL_CHEQUE_NOT_CONFIRMED` (BR-SAL-053)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `409`, also when two removals run at once and the other got there first |
| 2 | Web | Reloads the receipt |

**E6: Stale version** (at Step 3) `VERSION_CONFLICT`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `412` with `params.current`; a missing `If-Match` answers `428 VERSION_REQUIRED` |
| 2 | Web | Reloads the receipt |

#### Alternative Flows

**A1: The user cancels** (at Step 1)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Chooses "Cancelar". Nothing is sent |

**A2: Confirmed again with another date** (after Step 5)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Confirms the cheque again (UC-SAL-068) |

#### API Endpoint

`POST /api/v1/receipts/{id}/unconfirm-cheque`: synchronous, no body (an empty object is accepted). **`If-Match` required.** `Idempotency-Key` not used.

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`.

**Sample Response** `200`, `ETag: "3"`: the receipt with `"chequeConfirmation": null`.

**Error codes:** `SAL_RECEIPT_NOT_CHEQUE` (422), `SAL_RECEIPT_STATUS_INVALID` (409), `SAL_CHEQUE_NOT_CONFIRMED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-069-01 | Remove the confirmation and confirm again (A2) | A confirmed cheque receipt | `POST` unconfirm; then confirm with another date | `200`, `ETag: "3"`, `chequeConfirmation` `null`; `200`, `ETag: "4"` | No journal entry and no balance changed; one `audit_event` `receipt.unconfirm_cheque` with the removed date and person | api |
| TC-SAL-069-02 | What has no confirmation to remove (E3, E4, E5) | An unconfirmed cheque; a bank receipt; a voided and a returned confirmed cheque | `POST` each; a confirmed one with `If-Match: "1"`, without it, and with a field in the body | `409 SAL_CHEQUE_NOT_CONFIRMED`; `422 SAL_RECEIPT_NOT_CHEQUE`; `409 SAL_RECEIPT_STATUS_INVALID` twice; `412`, `428`, `400 UNKNOWN_FIELD` | Nothing changes | api |
| TC-SAL-069-03 | Permissions and tenant isolation (E1, E2) | A confirmed cheque of tenant A | As the accountant; without `bank.read`; as a user of B | `403` with `receipt.confirm_cheque`; with `bank.read`; `404` | Still confirmed | api |
| TC-SAL-069-20 | A live refund holds the confirmation (BR-SAL-052) | A confirmed cheque with a refund pending | Unconfirm; withdraw the refund; unconfirm | `409 SAL_HAS_REFUNDS`; `200` |  | api |
