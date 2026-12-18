### UC-REP-043: Release a reservation

**Goal:** A reservation that is no longer needed gives its amount back to the cell's Disponible.

**Description:** *V270, N-28 (T-BUD B3).* Sets a `PENDIENTE` reservation `LIBERADA` (final), by its creator or a holder of `budget.approve` (BR-REP-033). It does not need the reservation to be settled; a settled one may be released, which only keeps it from counting again if its document is voided later. It takes the year's advisory lock.

| Field | Value |
|---|---|
| Primary Actor | The reservation's creator, or a budget approver |
| Trigger | "Liberar" on "Reservas y compromisos" |

**Preconditions:** The reservation is `PENDIENTE`; the caller created it or holds `budget.approve`.

**Postconditions (Success):** The reservation `LIBERADA` with `released_by` and `released_at`, its version raised; an `audit_event` `budget_reservation.release`.

**Rules:** BR-REP-033, BR-APR-005

**Prototype:** V270 `directExpense` L31541-31571 (the reservation and its release by reference).

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Liberar" and confirms |
| 2 | Web | Sends `POST /api/v1/budget-reservations/{id}/release` with `If-Match` |
| 3 | System | Locks the reservation, checks who the caller is and the status, takes the year's advisory lock |
| 4 | System | Sets it `LIBERADA` and writes the `audit_event` |
| 5 | System | Answers `200` with the reservation and `ETag` |

#### Error Flows

**E1: Neither its creator nor an approver** (at Step 3) `AUTH_FORBIDDEN` (BR-REP-033): `403` with `params.permission` `budget.approve`.

**E2: Not open** (at Step 3) `REP_BUDGET_RESERVATION_NOT_OPEN` (BR-REP-033): `409` with `params.status` `LIBERADA`.

**E3: Stale or missing version, not found** [api] `VERSION_CONFLICT`, `VERSION_REQUIRED`, `RESOURCE_NOT_FOUND`: `412`; `428`; `404` (another company's id too).

#### Alternative Flows

None.

#### API Endpoint

`POST /api/v1/budget-reservations/{id}/release`: synchronous, no body, **`If-Match` required**. `200` with UC-REP-041's row and `ETag`.

**Error codes:** `AUTH_FORBIDDEN` (403), `REP_BUDGET_RESERVATION_NOT_OPEN` (409), `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428), `RESOURCE_NOT_FOUND` (404)

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-REP-043-01 | Release | A reservation by one accountant; another accountant; an approver | The other accountant; the creator; again; the approver on a second reservation; no `If-Match`; a stale one | `403` with `params.permission` `budget.approve`; `200` `LIBERADA`; `409 REP_BUDGET_RESERVATION_NOT_OPEN`; `200`; `428`; `412` | Comprometido falls back; two `audit_event`s `budget_reservation.release` | api |
| TC-REP-043-02 | The database keeps it | A `LIBERADA` reservation | An update of it, a delete, a change of its amount, as the owner role | Refused by `budget_reservation_guard` | | api |
| TC-REP-043-03 | Tenant isolation | A reservation of another company | `POST` release | `404 RESOURCE_NOT_FOUND` | | api |
| TC-REP-043-04 | Release on screen | A `PENDIENTE` reservation by the accountant | "Liberar" on its row and confirm | The row leaves "Pendiente", shows `LIBERADA` counting 0.00 and the cell's Comprometido goes back | `counted`, `committed` | e2e |

---
