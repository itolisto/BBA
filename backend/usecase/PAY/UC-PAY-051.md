### UC-PAY-051: List the suppliers' credit notes

**Goal:** Find a supplier's or an invoice's credit notes.

**Description:** Slice 14d-1. Offset paging, default `-noteDate` (then number and id, descending); sortable `noteDate`, `number`, `total`; filters `supplierId`, `invoiceId`, `status` (`CONTABILIZADA`, `ANULADA`), `from`, `to` (the note's date), `q` (the NCC number, the note's DTE number or the invoice's number).

| Field | Value |
|---|---|
| Primary Actor | Accountant, auditor |
| Trigger | A supplier's or an invoice's page (the screens are not built with this stage) |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-049

**Counts:** none.

**API Endpoint:** `GET /api/v1/supplier-credit-notes`; answers `200` with the list shape. An unknown sort field is `SORT_FIELD_INVALID`, a bad filter `QUERY_PARAM_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-051-01 | The list and the page | Notes of two suppliers | The list, by supplier and by invoice; the page; a stranger's id; the default order | `200`; `404` | Each note with its lines, figures and entry; newest first | api |
| TC-PAY-051-03 | On screen: the list's filters (slice W1) | A note on an invoice | The menu entry; `?factura=` and `?estado=ANULADA` | The note's row, then none | The row's status | e2e |
