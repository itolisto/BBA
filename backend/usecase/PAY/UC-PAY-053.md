### UC-PAY-053: Void a supplier's credit note

**Goal:** A note recorded by mistake is undone: its entry reversed, its returns put back in the stock at the value they left at, the invoice's payable given back.

**Description:** Slice 14d-1 (BR-PAY-049, BR-APR-007, BR-JRN-019, BR-INV-009). Another person than its recorder voids it; the reversal is dated on the entry's date while its month is open, else today (BR-JRN-019); the stock goes back today (`ANULACION_DEVOLUCION_COMPRA` for each return, valued by its mirror).

| Field | Value |
|---|---|
| Primary Actor | Finance manager or accountant |
| Trigger | "Anular nota" on the note (the screens are not built with this stage) |

**Preconditions:** Permission `supplier_invoice.void`; not the note's recorder.

**Postconditions (Success):** The note `ANULADA` with its reason, who and when; its entry `VOIDED` with its reversal; the returns undone; the invoice's `credit_applied` down by what the note applied; one `audit_event` `supplier_credit_note.void` (CRITICAL).

**Rules:** BR-PAY-049, BR-APR-007, BR-JRN-019, BR-INV-009

**Counts:** none.

**API Endpoint:** `POST /api/v1/supplier-credit-notes/{id}/void` with `{ "reason": "..." }` and `If-Match`; answers `200` with the note and `ETag`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Clicks "Anular nota", types the reason, confirms |
| 2 | Web | Sends the request |
| 3 | System | Validates the body; locks the note `FOR NO KEY UPDATE` (E2); refuses its recorder (E4); checks it `CONTABILIZADA` (E3) at the version sent (E5) |
| 4 | System | Locks the invoice, then its supplier; reverses the entry (`Postings.voidFor`, E6); puts the returns back in the stock (E7) |
| 5 | System | Sets the note `ANULADA`; lowers the invoice's `credit_applied` by what the note applied; inserts the `audit_event`; answers `200` |

#### Error Flows

**E1: No permission** `AUTH_FORBIDDEN` (BR-APR-005).

**E2: Not found** `RESOURCE_NOT_FOUND` (404); an invalid body [api] `VALIDATION_FAILED`.

**E3: Already voided** `PAY_CREDIT_NOTE_STATUS_INVALID` (409) with `params.status`.

**E4: The recorder voids it** `JRN_VOID_BY_AUTHOR` (422) with `params.document` `SUPPLIER_CREDIT_NOTE` (BR-APR-007); the database refuses it too (`supplier_credit_note_guard`).

**E5: Stale or missing version** [api] `VERSION_CONFLICT` (412), `VERSION_REQUIRED` (428).

**E6: The ledger or the reconciliation refuses** `JRN_PERIOD_CLOSED`, `TRE_ENTRY_RECONCILED` (409, BR-TRE-013).

**E7: The stock moved before today's date** `INV_MOVEMENT_BEFORE_LAST` (409) (BR-INV-009).

**E8 (slice 14d-2): A payment offsets its debit balance** (under the note's lock) `PAY_NOTE_HELD` (409) with `params.note` and `params.payment`: a pending or posted payment holds the note by a `COMPENSACION` line (BR-PAY-052); the payment is voided or rejected first.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-053-01 | Another person voids it, once | A note with a return, recorded by a person holding both permissions | That person voids their own; another voids it; again | `422 JRN_VOID_BY_AUTHOR`; `200`; `409 PAY_CREDIT_NOTE_STATUS_INVALID` | `ANULADA`, entry `VOIDED` with its reversal, the stock back at the value it left at, the invoice's payable back; the audit event CRITICAL | api |
| TC-PAY-053-03 | On screen: void a note (slice W1) | A posted note recorded by the accountant | The finance manager voids it with a reason | `ANULADA` with its reversal | The banner's reason, the reversal's link, no void left | e2e |
| TC-PAY-004-30 | An invoice with a live note is not voided until the note is | A posted invoice with a live note | Void the invoice; void the note; void the invoice | `409 PAY_CREDIT_NOTE_IN_USE`; `200`; `200` | Nothing changed by the refusal | api |
| TC-PAY-004-90 | The void of a cost after the close (slice 16e-a, BR-PUR-024) | A late cost with stock on hand; a second one after which the stock moved | Another person voids the first; voids the second | `200`, the entry reversed and an `ANULACION_COSTO_POSTERIOR` movement at the late cost's value, the stock value back; then `409 PAY_STOCK_MOVED` | Nothing written by the refusal | api |
| TC-PAY-004-91 | A purchase before a late cost is not voided under it (slice 16e-a) | A purchase of the file's product, then a late cost | Void the purchase; void the late cost; void the purchase | `409 PAY_STOCK_MOVED`; `200`; `200` | The late cost's movement is not an undone kind | api |
| TC-PAY-004-92 | The void of an invoice that applied an import advance gives it back, though the leftover was detached (slice 16f-a) | An applied advance, its leftover detached | Void the invoice | `200`; the advance's balance is whole again | Nothing drifts | api |
