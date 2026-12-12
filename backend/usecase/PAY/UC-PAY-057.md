### UC-PAY-057: List the supplier's regularisation notes

**Goal:** Find the notes, those a payment may still name included.

**Description:** Slice 14d-2 (BR-PAY-051). Filters `supplierId`, `kind`, `status` (repeatable), `from`, `to` (the note's date), `offsettable` (posted and with an open amount) and `q` (number or reason). Sort `noteDate`, `number`, `amount`; default `-noteDate`, then id.

| Field | Value |
|---|---|
| Primary Actor | Accountant or treasurer |
| Trigger | "Regularizaciones" |

**Preconditions:** Permission `supplier_invoice.read`.

**Postconditions (Success):** None.

**Rules:** BR-PAY-051, BR-PAY-052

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
