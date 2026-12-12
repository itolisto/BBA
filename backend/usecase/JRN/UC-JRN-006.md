### UC-JRN-006: Void a year's closing

**Goal:** A third holder voids a posted closing, reversing every entry.

**Description:** Only while December is `OPEN` (BR-JRN-022) and by a holder who is neither the requester nor the approver (BR-APR-007 widened; `JRN_VOID_BY_AUTHOR` with `document` `YEAR_CLOSE`). Every part's entry is reversed on 31 December through `Postings.voidFor`; the reversals' lines are closing lines too, so every reader is as before the closing and the year's result accounts take postings again (BR-JRN-021). Slice 22.

| Field | Value |
|---|---|
| Primary Actor | Accounting user (a third holder) |
| Trigger | Clicks "Anular cierre" on a posted closing |

**Preconditions:** Permission `year_close.post`; the closing `CONTABILIZADO`; December `OPEN`.

**Postconditions (Success):** The closing `ANULADO` with `voidReason`, `voidedBy`, `voidedAt`; each part's entry `VOIDED` with its reversal `RV`; an `audit_event` `year_close.void` (`CRITICAL`).

**Rules:** BR-JRN-020, BR-JRN-021, BR-JRN-022, BR-APR-007, BR-FIN-015, BR-AUD-002, BR-APR-005

**Prototype:** none.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular cierre", writes the reason and confirms |
| 2 | Web | Sends `POST /api/v1/year-closes/{id}/void` with `{ "reason": "..." }`, `If-Match` and `X-XSRF-TOKEN` |
| 3 | System | Locks the closing and the year's periods, checks the status and the author, reverses every part's entry, updates the closing and writes the audit event |
| 4 | System | Answers `200` with the closing |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` |

**E2: No reason** (at Step 3) `VALIDATION_FAILED` (BR-APR-001)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` |

**E3: Not posted** (at Step 3) `PER_YEAR_CLOSE_STATUS_INVALID` (BR-JRN-020)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` |

**E4: The requester or the approver voids** (at Step 3) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.document` `YEAR_CLOSE` |

**E5: December is closed** (at Step 3) `PER_DECEMBER_CLOSED` (BR-JRN-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409`; reopen December first |

#### Alternative Flows

#### API Endpoint

`POST /api/v1/year-closes/{id}/void`: synchronous. **`If-Match` required.**

**Headers Required:** `If-Match`, `X-XSRF-TOKEN`, `Content-Type: application/json`.

**Sample Request**

```json
{ "reason": "Faltaba un asiento de ajuste" }
```

**Sample Response** `200`, `ETag: "3"`: the closing with `"status": "ANULADO"`.

**Error codes:** `JRN_VOID_BY_AUTHOR` (422), `PER_YEAR_CLOSE_STATUS_INVALID` (409), `PER_DECEMBER_CLOSED` (409), `VALIDATION_FAILED` (400), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `AUTH_UNAUTHENTICATED` (401)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-JRN-006-01 | Void | A posted closing | `POST void` by a third holder | `200` `ANULADO` | The `CI` entry `VOIDED`; one `RV` dated 2025-12-31 with closing lines; no drift; a result line posts again and a new closing can be requested | api |
| TC-JRN-006-02 | Neither the requester nor the approver | A posted closing | `void` by each | `422 JRN_VOID_BY_AUTHOR` | `document` `YEAR_CLOSE`; past the application the database refuses it too (TC-JRN-020-03) | api |
| TC-JRN-006-03 | The closing's guard past the application | A pending then posted closing | As the owner: the requester decides; a post without parts; a changed column; a delete; the requester or the approver voids | Each refused by `year_close_guard` | BR-JRN-020, BR-APR-002, BR-APR-007 | api |
| TC-JRN-006-04 | December open for the void | A posted closing; December closed | As the owner, void the closing; then through the API | `December is open`; `409` | BR-JRN-022 | api |
