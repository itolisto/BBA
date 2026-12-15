### UC-REP-041: List a year's reservations

**Goal:** Finance sees what is set aside, where, for which document and whether it still counts.

**Description:** *V270, N-28 (T-BUD B3).* Lists the year's budget reservations with their cell, month, amount, reference, document, status and two derived facts: `settled` (its document is posted and not voided, or its order is `FACTURADA`) and `counted`, the amount that counts as Comprometido now (BR-REP-033; 0 when released or settled, an order's amount less what its invoices billed in the cell). A holder of `budget.read` sees all; a holder of `budget_reservation.create` without it sees only the reservations they created. Paged, newest first.

| Field | Value |
|---|---|
| Primary Actor | Budget reader or the creator of reservations |
| Trigger | "Reservas y compromisos" (`budget-reservations`) |

**Preconditions:** Permission `budget.read` or `budget_reservation.create`; `year` defaults to the current fiscal year.

**Postconditions (Success):** none.

**Rules:** BR-REP-033, BR-APR-005

**Prototype:** V270 `directExpense` L31541-31571 (the reservation and its settling by reference) and the budget manual's OC-001 flow (p. 5, 10); the list is ours.

**Counts:** none; the year's rows through `budget_reservation_year_idx` (tenant, year, status), at most hundreds a year.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens "Reservas y compromisos", picks the year |
| 2 | Web | Sends `GET /api/v1/budget-reservations?year=2026&status=PENDIENTE&size=50` |
| 3 | System | Reads the page (size + 1 rows), the cells' accounts and dimensions, and the state of the named documents (`purchasing.api.BudgetDocuments`: posted and live, an order's billed base by cell) |
| 4 | System | Answers `200` with the page, each row with `settled` and `counted` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` `budget.read`.

**E2: Invalid parameters** [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`, `PAGE_SIZE_INVALID` (BR-REP-033): a `year` out of range, a `month` outside 1 to 12, a `status` that is not `PENDIENTE` or `LIBERADA`, `documentType` of an unknown kind, an unknown sort field, a size above the maximum: `400`.

#### Alternative Flows

**A1: A creator without `budget.read`** (at Step 3): only the reservations they created.

#### API Endpoint

`GET /api/v1/budget-reservations`: a list (`API_CONVENTIONS.md`, section 5). Filters: `year`, `month`, `status`, `documentType`, `documentId`. Sort whitelist: `createdAt` (default, descending, then `id`), `month`, `amount`, `reference`; the last key is always the id. `200` with `{ items, page }`; each item `{ id, year, month, cell: { account, costCenter, businessLine }, amount, reference, document: { type, id, number } | null, status, settled, counted, createdBy, createdAt, releasedBy, releasedAt, version }`.

**Error codes:** `AUTH_UNAUTHENTICATED` (401), `AUTH_FORBIDDEN` (403), `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `PAGE_SIZE_INVALID` (400)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-041-01 | The list, settled and counted | A reservation with no document, one naming a posted invoice, one released, one naming a partly invoiced order | `GET` the year | Four rows; `counted` the amount, 0, 0 and the order's amount less the invoiced base | `settled`, `counted`, the document's `number` | api |
| TC-REP-041-02 | Visibility | A creator with `budget_reservation.create` only; a user with `budget.read` | `GET` each | The creator sees their own; the reader all | | api |
| TC-REP-041-03 | Default order and a tie | Two reservations of one instant | `GET` | Newest first, the id breaks the tie | | api |
| TC-REP-041-04 | Invalid sort and filters, no permission | A user with neither code | `sort=oops`; `status=OTRO`; `month=13`; `GET` as the user | `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; `403 AUTH_FORBIDDEN` | `params.param` | api |
| TC-REP-041-05 | Tenant isolation | A reservation of another company | `GET` | Not in the page | | api |
| TC-REP-041-06 | The page "Reservas y compromisos" on screen | A reader with `budget.read` and no `budget_reservation.create` | Open the page | The list shows, with no "Reservar" form and no "Liberar" | `reserve-form`, `release` | e2e |

---
