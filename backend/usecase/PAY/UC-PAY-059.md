### UC-PAY-059: Void a supplier's regularisation note

**Goal:** A posted note recorded by mistake is undone by another person.

**Description:** Slice 14d-2 (BR-PAY-051, BR-APR-007, BR-JRN-019). The entry is reversed (dated as every void, BR-JRN-019), an `ABONO` leaves the supplier's payables, the note is `ANULADA` with its reason. Refused while a pending or posted payment holds it (BR-PAY-052); the payment's void or rejection frees it.

| Field | Value |
|---|---|
| Primary Actor | Finance manager |
| Trigger | "Anular" |

**Preconditions:** Permission `supplier_regularisation.void`; not the requester.

**Postconditions (Success):** The note `ANULADA`; its entry `VOIDED`; one `audit_event` `supplier_regularisation.void` (CRITICAL).

**Rules:** BR-PAY-051, BR-PAY-052, BR-APR-007, BR-JRN-019

**Counts:** none.

**API Endpoint:** `POST /api/v1/supplier-regularisations/{id}/void` with `{ "reason": "..." }` and `If-Match`; answers `200`.

#### Main Success Scenario (Basic Flow)

| Step | Actor/System | Action |
|---|---|---|
| 1 | User | Voids with a reason |
| 2 | System | Locks the note, refuses its requester (E2), checks the status (E3) and the holds (E4), locks the supplier, reverses the entry (E5), sets the status, audits |

#### Error Flows

**E1** `AUTH_FORBIDDEN`. **E2** `JRN_VOID_BY_AUTHOR` (422, `params.document` `SUPPLIER_REGULARISATION`). **E3** `PAY_REGULARISATION_STATUS_INVALID`. **E4** `PAY_NOTE_HELD` (409, `params.note`, `params.payment`). **E5** `JRN_PERIOD_CLOSED`, `TRE_ENTRY_RECONCILED`. **E6** `VERSION_CONFLICT`, `VERSION_REQUIRED`.

#### Test Cases

| TC ID | Scenario | Preconditions | Input | Expected Result | Assertions | Layer |
|---|---|---|---|---|---|---|
| TC-PAY-059-01 | A void by another person | A posted note | Void by the requester, by an approver, again | `422`, `200`, `409` | status, entry, balance | api |
| TC-PAY-059-02 | On screen: void a posted note (slice W1) | A posted CARGO requested by the accountant | The finance manager voids it with a reason; the accountant opens another posted note | `ANULADA` with its reversal; no void offered to the requester | The banner's reason, the reversal's link; no button for the accountant | e2e |
| TC-PAY-008-50 | A payment holds the note | A posted ABONO | Void while a payment is pending, posted, then voided | `409 PAY_NOTE_HELD`, then `200` | open, balance | api |
| TC-PAY-008-51 | A payment offsets a CARGO note | A posted CARGO | A payment with an offset | The bank amount is lowered; Cr 112040110 | lines, balance | api |
| TC-PAY-008-52 | What an offset needs | Notes and an invoice | Offsets with no invoice, above the open, of the wrong kind, bringing the bank to nothing | `422`, `400` | codes, field errors | api |
| TC-PAY-008-53 | A payment offsets a credit note's debit balance | A credit note on a paid invoice | A payment with a `creditNoteId` offset | The note is held, then free | lines, drift | api |
| TC-PAY-008-54 | On screen: the payment form offers a posted note (slice W1) | A posted CARGO of the seeded supplier | "Nuevo pago a proveedor", the supplier picked, the note ticked | The panel "Regularizaciones y notas de crédito" with the note, its amount at the open Q70.00 | The panel and the amount | e2e |
| TC-PAY-030-10 | The statement shows an ABONO note and its void | A posted note | The statement of the day | `REGULARISATION`, `REGULARISATION_VOID`, closing on C-004 | movements | api |
| TC-PAY-054-20 | The database's guards | | Owner SQL breaks | refused with the guard's text | messages | api |
