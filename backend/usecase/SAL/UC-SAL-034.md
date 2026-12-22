### UC-SAL-034: List the sales' fiscal notes

**Goal:** A seller or accountant follows the credit notes of the sales, with their state and the DTE's.

**Description:** Designed and built with slice 15d stage 2 (2026-12-12, BR-SAL-038). The company's notes, newest first, with the filters `type`, `status` (repeatable), `saleId`, `customerId`, `branchId`, `from` and `to` (the note's date). Each row carries the sale, the customer, the totals, the DTE's state and, once authorised, the entry's number.

| Field | Value |
|---|---|
| Primary Actor | Seller, accountant, finance manager (holder of `sale.read`) |
| Trigger | "Notas de crédito y débito" (web stage, not built in this slice) |

**Preconditions:** Permission `sale.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-038, BR-APR-005, BR-APR-008

**Revision UX-19 (designed 2026-12-21; the user's decision UX-19, "show, marked"; BR-APR-008; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional on the field's name and shape, Claude's recommendation, user pre-authorised 2026-12-21):** each item also answers `barred`: `null` when the session may act on it or it is not waiting for a decision the session holds the permission for, else `{ "role": "SUBMITTER" | "EDITOR" | "VALIDATOR" }`, the role BR-APR-002 bars the user as on that item's open round. The web shows the row marked ("Usted lo registró", "Usted lo modificó" or "Usted lo revisó") with no action; the server refuses the action as before. No parameter, filter or error changes.

**Counts:** none: an offset list with `hasNext`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/sale-notes?type=&status=&saleId=&customerId=&branchId=&from=&to=&sort=&page=&size=` |
| 2 | System | Validates the query (E2) and, in one read-only transaction, reads the notes, sorted by `noteDate` (default descending), `number` or `total`, then by number and id, descending |
| 3 | System | Answers `200` with `items` and `hasNext` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005): `403` with `params.permission` = `sale.read`.

**E2: A bad query** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`: an unknown `type` or `status`, a value that is not a UUID or an ISO date, `from` after `to`, a page or size out of range: `400 QUERY_PARAM_INVALID`; an unknown sort field: `400 SORT_FIELD_INVALID`.

#### API Endpoint

`GET /api/v1/sale-notes`: synchronous. `@RequiresPermission("sale.read")`. Default sort `-noteDate`, whitelist `noteDate`, `number`, `total`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-034-01 | The list, its filters and sorts, the bad query and the permission | Two notes on one sale, one authorised | No filter; `status`; `saleId` and `type`; `sort=total`; `sort=color`; `status=X`; a reader without `sale.read` | `200`; `400 SORT_FIELD_INVALID`; `400 QUERY_PARAM_INVALID`; `403` | The default order; each filter; another company's note answers `404` | api |
| TC-SAL-034-02 | On screen | The demo's notes | The accountant opens the list | The rows with their state tags | | e2e (web stage) |
| TC-SAL-034-03 | A sale note the session requested | A pending note requested by a holder of `sale_note.authorize` | The list and the page as the requester, another authoriser and a reader; authorise and reject as the requester | `SUBMITTER` for the requester only; `422 APR_SEGREGATION_OF_DUTIES` | An authorised note is not marked | api |
