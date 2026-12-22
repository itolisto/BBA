### UC-PAY-051: List the suppliers' credit notes

**Goal:** Find a supplier's or an invoice's credit notes.

**Description:** Slice 14d-1. Offset paging, default `-noteDate` (then number and id, descending); sortable `noteDate`, `number`, `total`; filters `supplierId`, `invoiceId`, `status` (`CONTABILIZADA`, `ANULADA`), `from`, `to` (the note's date), `q` (the NCC number, the note's DTE number or the invoice's number).

| Field | Value |
|---|---|
| Primary Actor | Accountant, auditor |
| Trigger | A supplier's or an invoice's page (the screens are not built with this stage) |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-049, BR-APR-008

**Revision UX-19 (designed 2026-12-21; the user's decision UX-19, "show, marked"; BR-APR-008; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional on the field's name and shape, Claude's recommendation, user pre-authorised 2026-12-21):** each item also answers `barred`: `null` when the session may act on it or it is not waiting for a decision the session holds the permission for, else `{ "role": "SUBMITTER" | "EDITOR" | "VALIDATOR" }`, the role BR-APR-002 bars the user as on that item's open round. The web shows the row marked ("Usted lo registró", "Usted lo modificó" or "Usted lo revisó") with no action; the server refuses the action as before. No parameter, filter or error changes.

**Counts:** none.

**API Endpoint:** `GET /api/v1/supplier-credit-notes`; answers `200` with the list shape. An unknown sort field is `SORT_FIELD_INVALID`, a bad filter `QUERY_PARAM_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-051-01 | The list and the page | Notes of two suppliers | The list, by supplier and by invoice; the page; a stranger's id; the default order | `200`; `404` | Each note with its lines, figures and entry; newest first | api |
| TC-PAY-051-03 | On screen: the list's filters (slice W1) | A note on an invoice | The menu entry; `?factura=` and `?estado=ANULADA` | The note's row, then none | The row's status | e2e |
| TC-PAY-051-04 | A credit note is never marked | A posted credit note | The list | Each item has `barred` `null` (a credit note waits for no decision; the bar on its void is BR-APR-007) | No item is marked | api |
