### UC-SAL-027: List customer notes

**Goal:** A treasurer or accountant sees the customers' regularisation notes (cargos and abonos) with their state, to follow what waits for approval and what was posted.

**Description:** Designed and built with slice 15c (2026-12-12, BR-SAL-036). The company's notes, newest first, with the filters `status` (repeatable), `kind`, `customerId`, `from` and `to` (the note's date) and `q` (part of the NRC number). Each row carries the customer, the amount, the counter account, the round's state and, once posted, the entry; the applications are only in UC-SAL-028.

| Field | Value |
|---|---|
| Primary Actor | Treasurer, accountant, finance manager (holder of `receipt.read`) |
| Trigger | "Notas de cargo y abono" under Cuentas por cobrar (web stage, not built in this slice) |

**Preconditions:** Permission `receipt.read`.

**Postconditions (Success):** Nothing changes.

**Rules:** BR-SAL-036, BR-APR-005, BR-APR-008

**Revision UX-19 (designed 2026-12-21; the user's decision UX-19, "show, marked"; BR-APR-008; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional on the field's name and shape, Claude's recommendation, user pre-authorised 2026-12-21):** each item also answers `barred`: `null` when the session may act on it or it is not waiting for a decision the session holds the permission for, else `{ "role": "SUBMITTER" | "EDITOR" | "VALIDATOR" }`, the role BR-APR-002 bars the user as on that item's open round. The web shows the row marked ("Usted lo registró", "Usted lo modificó" or "Usted lo revisó") with no action; the server refuses the action as before. No parameter, filter or error changes.

**Prototype:** V231's partner memos (`ledgerNewPartnerMemo` L10908) have no list of their own (the 15c list).

**Counts:** none: an offset list with `hasNext`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | Web | Sends `GET /api/v1/customer-notes?status=&kind=&customerId=&from=&to=&q=&sort=&page=&size=` |
| 2 | System | Validates the query (E2) and, in one read-only transaction, reads the notes of the filter, sorted by `noteDate` (default descending), `number` or `amount`, then by number and id, descending |
| 3 | System | Answers `200` with `items` (the note's fields of UC-SAL-028 with `applications` null and `balance` null) and `hasNext` |

#### Error Flows

**E1: No permission** (at Step 1) `AUTH_FORBIDDEN` (BR-APR-005)

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | Answers `403` with `params.permission` = `receipt.read` |

**E2: A bad query** (at Step 2) [api] `QUERY_PARAM_INVALID`, `SORT_FIELD_INVALID`

| Step | Actor/System | Action |
|---|---|---|
| 1 | System | An unknown `status` or `kind`, a `customerId` that is not a UUID, a date that is not ISO or `from` after `to`, a `q` over 40 characters, a page or size out of range: `400 QUERY_PARAM_INVALID` with `params.field`; an unknown sort field: `400 SORT_FIELD_INVALID` |

#### API Endpoint

`GET /api/v1/customer-notes`: synchronous. `@RequiresPermission("receipt.read")`. Default sort `-noteDate`, whitelist `noteDate`, `number`, `amount`.

**Error codes:** `QUERY_PARAM_INVALID` (400), `SORT_FIELD_INVALID` (400), `AUTH_FORBIDDEN` (403).

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-SAL-027-01 | The list and its filters | Three notes of two customers, a cargo posted, an abono pending, a cargo rejected | No filter; `status=PENDIENTE`; `kind=ABONO`; `customerId`; `from`/`to`; `q` | `200` | Newest first, ties by number; each filter alone and together; `hasNext` false | api |
| TC-SAL-027-02 | Sort and bad query (E2) | As above | `sort=amount`, `sort=-number`, `sort=foo`, `status=X`, `from` after `to` | `200`, `200`, `400 SORT_FIELD_INVALID`, `400 QUERY_PARAM_INVALID` twice | The order follows the sort, the id breaking ties | api |
| TC-SAL-027-03 | Permission and tenancy (E1) | A note of company A | A reader without `receipt.read`; company B's reader | `403 AUTH_FORBIDDEN`; an empty list | `params.permission` `receipt.read`; no row of A in B | api |
| TC-SAL-027-04 | On screen | The demo's notes | The accountant opens the list | The rows with their state tags | | e2e (web stage) |
| TC-SAL-027-05 | A customer note the session requested | A note requested by a holder of `customer_note.approve` | The list and the page as the requester, another approver and a reader; approve and reject as the requester | `SUBMITTER` for the requester only; `422 APR_SEGREGATION_OF_DUTIES` | A posted note is not marked | api |
