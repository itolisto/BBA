### UC-INV-022: Void an opening load

**Goal:** Undo a mistaken load, so it can be loaded again correctly.

**Description:** Voids the whole load, with a reason, by a person other than its recorder, while no movement follows any of its lines at its branch (BR-INV-022, a-59 b provisional): the entry is reversed on its own date (BR-JRN-014) and each line leaves the stock with an `ANULACION_APERTURA` dated the cut date at its value. Slice 12f (decisions 1, 2 and 5 a of the approved list).

| Field | Value |
|---|---|
| Primary Actor | Logistics manager |
| Trigger | A load's page › "Anular", a reason, confirmed |

**Preconditions:** Permission `stock_opening.void`. The load is `CONTABILIZADA`; the user did not record it.

**Postconditions (Success):** The load `ANULADA` with `void_reason`, `voided_at`, `voided_by`, `version` + 1; its entry `VOIDED` with an `RV` reversal; one `ANULACION_APERTURA` per line; an `audit_event` `stock_opening.void` (INFO) with the number, the reason and the reversal's number.

**Rules:** BR-INV-022, BR-APR-007, BR-JRN-014, BR-INV-009, BR-APR-005

**Prototype:** none (V136 has no void of a load; a-59's fact).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | "Anular", types the reason, confirms |
| 2 | Web | Sends `POST /api/v1/stock-openings/{id}/void` with `If-Match` the version read |
| 3 | System | Checks `stock_opening.void`; validates the reason (1 to 500 characters, one line) |
| 4 | System | In one transaction: locks the load `FOR NO KEY UPDATE`; checks the version, the status `CONTABILIZADA` and that the user is not its recorder |
| 5 | System | Voids the load's entry through `ledger.api.Postings.voidFor` (the reversal on the entry's date, in its open month; every `EntryVoidHolds` asked) |
| 6 | System | Locks the products `FOR NO KEY UPDATE` in id order; checks each line's `APERTURA` is still the last movement of its product at the branch |
| 7 | System | Inserts one `ANULACION_APERTURA` per line, dated the cut date (the trigger values it at its `APERTURA`); marks the load `ANULADA`; writes the audit event |
| 8 | System | Answers `200` with the load and its `ETag` |

#### Error Flows

**E1: No permission** (at Step 3) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `403` with `params.permission` = `stock_opening.void` |

**E2: Not found** (at Step 4) `RESOURCE_NOT_FOUND` [api]

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `404`: no such load, or another company's |

**E3: The recorder voids** (at Step 4) `JRN_VOID_BY_AUTHOR` (BR-APR-007)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `422` with `params.document` = `STOCK_OPENING`; the administrator included |

**E4: Not live** (at Step 4) `INV_OPENING_STATUS_INVALID` (BR-INV-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.status` (`ANULADA`) |

**E5: The stock moved** (at Step 6) `INV_OPENING_MOVED` (BR-INV-022)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `409` with `params.product` (code, the first in id order): a movement of any document follows its `APERTURA` at the branch; nothing is written and the reversal's number is not used |

**E6: Invalid reason; stale version** (at Steps 3, 4) `VALIDATION_FAILED`, `VERSION_CONFLICT`, `VERSION_REQUIRED`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | `400` `REQUIRED`, `TOO_LONG` or `INVALID_FORMAT` (a line break or another control character: one line, as the database's check) on `reason`; `412` with `params.current`; no `If-Match` `428` |

**E7: The ledger refuses** (at Step 5) `JRN_PERIOD_CLOSED`, `TRE_ENTRY_RECONCILED` (BR-JRN-014)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | The ledger's or a holder's answer, unchanged: the entry's month is closed (slice 13 decides that case, c-75 a), or the entry is in a closed bank reconciliation Since slice 13b the entry's closed month alone no longer refuses: the reversal is dated today in the current month (UC-JRN-004 A4, BR-JRN-019); `JRN_PERIOD_CLOSED` then names the current month, closed too. |

#### API Endpoint

`POST /api/v1/stock-openings/{id}/void`: synchronous. **`If-Match` required.** Body: `reason` (1 to 500 characters, one line).

**Headers Required:** `Content-Type: application/json`, `If-Match`, `X-XSRF-TOKEN`.

**Sample Request** `If-Match: "1"`

```json
{ "reason": "Cantidades del conteo equivocadas" }
```

**Sample Response** `200`, `ETag: "2"`: the load (UC-INV-020's shape) `ANULADA`, its entry `VOIDED` with `reversalNumber`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `JRN_VOID_BY_AUTHOR` (422), `INV_OPENING_STATUS_INVALID` (409), `INV_OPENING_MOVED` (409), `JRN_PERIOD_CLOSED` (409), `TRE_ENTRY_RECONCILED` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `SERVICE_UNAVAILABLE` (503).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-INV-022-01 | Void by another person | A load of two lines by user A | User B voids it | `200` | `ANULADA` with reason and person; the entry `VOIDED`, an `RV` reversal on the cut date; two `ANULACION_APERTURA` dated the cut date at the lines' values; stock back to 0; audit event | api |
| TC-INV-022-02 | The recorder; twice | A load by A | A voids; B voids twice | `422` `JRN_VOID_BY_AUTHOR` with `document` `STOCK_OPENING`; `200`; `409` `INV_OPENING_STATUS_INVALID` | | api |
| TC-INV-022-03 | The stock moved | A load, then a transfer out of one of its products | B voids | `409` `INV_OPENING_MOVED` | `product`; nothing written, no RV number used | api |
| TC-INV-022-04 | Faults; another company | none | No reason; a line break; 501 characters; `"7"`; no `If-Match`; another company's id; a user without `stock_opening.void` | `400`; `400` `INVALID_FORMAT`; `400`; `412`; `428`; `404`; `403` | | api |
| TC-INV-022-07 | Across a closed month (BR-INV-021, BR-JRN-019; ADR-0023 amendment 1, points 1 and 2) | A load cut on the 10th of last month; that month closed | Record another load cut that day; void the first as another person | `409 JRN_PERIOD_CLOSED` with that month; the void `200`, its reversal dated today, the original entry `VOIDED` on the cut date, the `ANULACION_APERTURA` on the cut date | One load only | api |
| TC-INV-022-05 | The database refuses what the service would | Owner role | A load set `ANULADA` by its recorder; an `ANULACION_APERTURA` of a live load; a voided load without its exits; the load's entry voided alone | Each refused | The trigger's refusal | api |
| TC-INV-022-06 | Void a load on screen (stage 4) | A load recorded by another demo user | "Anular", a reason, confirm | The load "Anulada" with the reversal's number | | e2e |
