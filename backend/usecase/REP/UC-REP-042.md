### UC-REP-042: Reserve an amount on a cell

**Goal:** The accountant sets an amount aside on a budget cell, for a document that is coming or by hand, so that it counts as committed until it posts.

**Description:** *V270, N-28 (T-BUD B3).* Creates a `PENDIENTE` reservation on a cell and a month: `year`, `month`, the cell (`accountId`, optional `costCenterId` and `businessLineId`), `amount`, a `reference` unique in the year and optionally the document it is for (`type` and `id`: a supplier invoice, an expense report, a petty-cash voucher or a purchase order). It counts as Comprometido (BR-REP-028) until a person releases it or its document settles it (BR-REP-033). It takes the year's advisory lock, so the floor of an approval (BR-REP-032) sees it. It blocks no posting and refuses nothing else (R-24).

| Field | Value |
|---|---|
| Primary Actor | Accountant (`budget_reservation.create`) |
| Trigger | "Reservar" on "Reservas y compromisos" |

**Preconditions:** Permission `budget_reservation.create`; the year from the current fiscal year −3 to +5 with a version in force.

**Postconditions (Success):** A `budget_reservation` row `PENDIENTE`, version 1; an `audit_event` `budget_reservation.create` with the year, month, cell, amount, reference and document.

**Rules:** BR-REP-033, BR-REP-014, BR-REP-028, BR-APR-005

**Prototype:** V270 `directExpense` L31541-31571 (reserve, post and settle by reference); its automatic reserve-post-settle is not ported, the reservation is manual (N-28).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Picks the year, month, account, centre and line, types the amount and the reference, optionally names a document, "Reservar" |
| 2 | Web | Sends `POST /api/v1/budget-reservations` with `Idempotency-Key` |
| 3 | System | Validates the body and the year; takes the year's advisory lock; reads the version in force |
| 4 | System | Checks the cell (BR-REP-014: a posting account on the debit side, dimensions active) and the document (it exists: `purchasing.api.BudgetDocuments`) |
| 5 | System | Inserts the reservation (the reference is unique per company and year) and the `audit_event` |
| 6 | System | Answers `201` with the reservation, `Location` and `ETag` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` `budget_reservation.create`.

**E2: Invalid body** (at Step 3) [api] `VALIDATION_FAILED`: `year`, `month`, `cell.accountId`, `amount`, `reference` absent (`REQUIRED`); not the type (`INVALID_FORMAT`); `month` outside 1 to 12, `amount` outside 1 to 3 000 000 000 000, `reference` outside 1 to 80 characters (`OUT_OF_RANGE`, `TOO_LONG`); `document` with only one of its parts; an unknown field (`UNKNOWN_FIELD`): `400`.

**E3: A year out of range** (at Step 3) `REP_BUDGET_YEAR_INVALID` (BR-REP-015): `422` with `params.year`, `params.min`, `params.max`.

**E4: No version in force** (at Step 3) `REP_BUDGET_NO_VERSION_IN_FORCE` (BR-REP-033): `409` with `params.year`.

**E5: The cell cannot be used** (at Step 4) `REP_BUDGET_RESERVATION_CELL_INVALID` (BR-REP-033, BR-REP-014): `422` with `params.field` (`accountId`, `costCenterId`, `businessLineId`) and `params.reason`: `NOT_FOUND`, `INACTIVE`, `NOT_POSTING`, `NOT_DEBIT_SIDE` (an account that budgets credits).

**E6: The document does not exist** (at Step 4) `RESOURCE_NOT_FOUND` (ADR-0004): `404`, the same for another company's document.

**E7: The reference is taken** (at Step 5) `REP_BUDGET_RESERVATION_REFERENCE_TAKEN` (BR-REP-033): `409` with `params.reference`; the reference is compared without case and surrounding spaces.

**E8: Missing, replayed or reused key** (at Step 2) [api] `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REUSED`, `IDEMPOTENCY_IN_PROGRESS`.

#### Alternative Flows

**A1: A posted document** (at Step 4): the reservation is created and is settled at once (BR-REP-033): it counts nothing; a void of the document brings it back.

**A2: Same key** [api]: the `Idempotency-Key` answers the same reservation again.

#### API Endpoint

`POST /api/v1/budget-reservations`: synchronous, `Idempotency-Key` required. Body `{ "year": 2026, "month": 12, "cell": { "accountId": "…", "costCenterId": "…", "businessLineId": null }, "amount": 150000, "reference": "OC-2026-000041", "document": { "type": "PURCHASE_ORDER", "id": "…" } }`; `document` is optional. `201` with UC-REP-041's row, `Location`, `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `VALIDATION_FAILED` (400), `REP_BUDGET_YEAR_INVALID` (422), `REP_BUDGET_NO_VERSION_IN_FORCE` (409), `REP_BUDGET_RESERVATION_CELL_INVALID` (422), `RESOURCE_NOT_FOUND` (404), `REP_BUDGET_RESERVATION_REFERENCE_TAKEN` (409), `IDEMPOTENCY_KEY_REUSED` (422), `IDEMPOTENCY_IN_PROGRESS` (409)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-042-01 | Reserve and count | A version in force with the cell | `POST` a reservation of 1 500.00 with no document; `GET` UC-REP-040 | `201`; Comprometido 1 500.00 in its month | `audit_event` `budget_reservation.create` | api |
| TC-REP-042-02 | Settle by the document and void back | An invoice naming the reservation, posted, then voided | UC-REP-041 after each step | Settled and `counted` 0 while posted; `counted` the amount again after the void | The Real holds the invoice, Comprometido does not | api |
| TC-REP-042-03 | An order's reservation | An approved order of 5 000.00 in the cell, one invoice of 2 000.00 base posted | `POST` naming the order; list | `counted` 3 000.00; after the order is `FACTURADA`, settled | Never below 0 | api |
| TC-REP-042-04 | The same reference twice | A reservation with reference `R-1` | `POST` `R-1`, ` r-1 `, and `R-1` in another year | `409 REP_BUDGET_RESERVATION_REFERENCE_TAKEN` twice; `201` in the other year | `params.reference` | api |
| TC-REP-042-05 | The cell and the year | A credit account, an inactive centre, a header account, another company's account; no version; a year 2000 | `POST` each | `422 REP_BUDGET_RESERVATION_CELL_INVALID` with `params.reason` (`NOT_DEBIT_SIDE`, `INACTIVE`, `NOT_POSTING`, and `NOT_FOUND` for another company's account, as E5 says); `409 REP_BUDGET_NO_VERSION_IN_FORCE`; `422 REP_BUDGET_YEAR_INVALID` | | api |
| TC-REP-042-06 | Invalid body, permission, replay | A user with `budget.read` only | An amount 0; no reference; a document with no id; `POST` as the reader; the same key twice, then with another body | `400 VALIDATION_FAILED`; `403` with `params.permission` `budget_reservation.create`; the stored `201`; `422 IDEMPOTENCY_KEY_REUSED` | | api |
| TC-REP-042-07 | The floor sees a reservation | A cell of 10 000.00 with 4 000.00 posted and 3 000.00 reserved | A segment that lowers it to 6 000.00 approved | `422 REP_BUDGET_BELOW_FLOOR` with `floor` 7 000.00 | BR-REP-032 | api |
| TC-REP-042-08 | Reserve on screen | A budgeted cell | "Reservar" with an amount and a reference; open the list | The row shows `PENDIENTE` and the cell's Comprometido rises | | e2e |
| TC-REP-042-09 | Reserve, post, void | An approved order of two units billed 10 000.00 of base each; a reservation of 20 000.00 naming it in a cell of 1 000 000.00 | UC-REP-040 at the start, after the reservation, after the first invoice is posted, after its void, after the release | Available 1 000 000.00, 980 000.00, 980 000.00 (Real 10 000.00, Comprometido 10 000.00), 980 000.00 (Real 0, Comprometido 20 000.00), then 1 000 000.00 | The invoice only moves base from Comprometido to the Real (BR-REP-033) | api |

---
