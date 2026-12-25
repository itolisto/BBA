### UC-TRE-040: Move an open item's expected date

**Goal:** The treasurer expects a receivable or a payable on another date than its due date.

| Field | Value |
|---|---|
| Primary Actor | Treasurer (`cash_flow_plan.update`) |
| Trigger | "Mover fecha" on a row behind a figure of the projection |

**Preconditions:** Permission `cash_flow_plan.update`; the document open; the moved date's version as `If-Match` (`"0"` for a document with none).

**Postconditions (Success):** the document's one moved date set with its reason; an audit event `cash_flow_expected_date.set` with the old and new dates.

**Rules:** BR-TRE-022, BR-SAL-050

**Prototype:** V231 `changeDate` L26343.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the new date and types the reason |
| 2 | Web | Sends `PUT /api/v1/cash-flow/expected-dates/{documentType}/{documentId}` with `If-Match` and `{ "expectedDate", "reason" }` |
| 3 | System | Asks the document's owner, `CashFlowOpenItems.open`, which locks it `FOR SHARE` and answers its number, due date and open balance (E3) |
| 4 | System | Locks the document's row of moved date, compares its version (0 when none) |
| 5 | System | Inserts or updates the row, writes the audit event; answers `200` with the moved date and its `ETag` |

#### Error Flows

**E1: Invalid body** `VALIDATION_FAILED` (400): `expectedDate` missing, not `YYYY-MM-DD` or before 2026-01-01; `reason` missing or above 500; an unknown field.

**E2: Unknown document** `RESOURCE_NOT_FOUND` (404): a `documentType` other than `SALE` or `SUPPLIER_INVOICE`, an id not a UUID, unknown or another company's, a cash sale or a waiting invoice (not an item of the projection).

**E3: Not open** `TRE_OPEN_ITEM_NOT_OPEN` (422) with `documentType`, `documentId` (BR-TRE-022: collected, paid or voided; a voided sale that owes again is open, BR-SAL-050).

**E4: Stale or missing version** `VERSION_CONFLICT` (412) with `params.current`; `VERSION_REQUIRED` (428).

#### API Endpoint

`PUT /api/v1/cash-flow/expected-dates/{documentType}/{documentId}`: synchronous. **`If-Match` required** (`"0"` for the first move). No `Idempotency-Key` (a `PUT`).

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `CSRF_TOKEN_INVALID` (403), `RESOURCE_NOT_FOUND` (404), `VALIDATION_FAILED` (400), `TRE_OPEN_ITEM_NOT_OPEN` (422), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-TRE-040-01 | Move a sale's and an invoice's date | An open credit sale; an open supplier invoice | `PUT` with `"0"`, then again with `"1"` | `200`, version 1 then 2; the number and due date answered | The `audit_event` with old and new; the projection places them on the moved date (TC-REP-027-02) | api |
| TC-TRE-040-02 | Not open, unknown | A sale collected in full; a cash sale; tenant B's invoice | `PUT` | `422 TRE_OPEN_ITEM_NOT_OPEN`; `404`; `404` | | api |
| TC-TRE-040-03 | Invalid, stale, permission | | No reason; `"0"` when a row exists; no `cash_flow_plan.update` | `400`; `412`; `403` | | api |
| TC-TRE-040-04 | "Mover fecha" on screen | An open credit sale due next week | From the projection's rows, "Mover fecha" to a later week with a reason | The sale's amount leaves its week and enters the other | | e2e |
