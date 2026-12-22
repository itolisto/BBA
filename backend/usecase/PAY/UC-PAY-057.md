### UC-PAY-057: List the supplier's regularisation notes

**Goal:** Find the notes, those a payment may still name included.

**Description:** Slice 14d-2 (BR-PAY-051). Filters `supplierId`, `kind`, `status` (repeatable), `from`, `to` (the note's date), `offsettable` (posted and with an open amount) and `q` (number or reason). Sort `noteDate`, `number`, `amount`; default `-noteDate`, then id.

| Field | Value |
|---|---|
| Primary Actor | Accountant or treasurer |
| Trigger | "Regularizaciones" |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-051, BR-PAY-052, BR-APR-008

**Revision UX-19 (designed 2026-12-21; the user's decision UX-19, "show, marked"; BR-APR-008; backend built 2026-12-21 (track `api-queues`), web adoption pending; provisional on the field's name and shape, Claude's recommendation, user pre-authorised 2026-12-21):** each item also answers `barred`: `null` when the session may act on it or it is not waiting for a decision the session holds the permission for, else `{ "role": "SUBMITTER" | "EDITOR" | "VALIDATOR" }`, the role BR-APR-002 bars the user as on that item's open round. The web shows the row marked ("Usted lo registró", "Usted lo modificó" or "Usted lo revisó") with no action; the server refuses the action as before. No parameter, filter or error changes.

**Counts:** none.

**API Endpoint:** `GET /api/v1/supplier-regularisations`; the list shape of `API_CONVENTIONS.md`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Opens the list |
| 2 | System | Answers the page with each note's `held` and `open` |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `VALIDATION_FAILED` (a kind or status outside the values), `SORT_FIELD_INVALID`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-057-01 | Filters | Three notes | Kind, status, offsettable, bad kind, bad sort | `200` / `400` | ids | api |
| TC-PAY-057-02 | The default order and a tie | Three notes of one date | The list, sorted by number | Newest number first, then by number | ids | api |
| TC-PAY-057-03 | On screen: the list's filters (slice W1) | A pending CARGO and a pending ABONO | `?tipo=CARGO`, `?estado=PENDIENTE_APROBACION&tipo=ABONO`, `?estado=CONTABILIZADA&tipo=ABONO` | Only the notes that match | The rows | e2e |
| TC-PAY-057-04 | A regularisation note the session requested | A note requested by a holder of `supplier_regularisation.approve` | The list and the page as the requester, another approver and a requester without the code; approve and reject as the requester | `SUBMITTER` for the requester only; `422 APR_SEGREGATION_OF_DUTIES` | A posted note is not marked | api |
